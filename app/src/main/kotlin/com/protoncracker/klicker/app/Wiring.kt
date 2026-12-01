package com.protoncracker.klicker.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.protoncracker.klicker.R
import java.util.concurrent.Executors
import com.protoncracker.klicker.app.cosmetics.Cosmetics
import com.protoncracker.klicker.app.diagnostics.EventRing
import com.protoncracker.klicker.app.locale.LocaleController
import com.protoncracker.klicker.app.overlay.OverlayController
import com.protoncracker.klicker.app.permissions.GrantWatcher
import com.protoncracker.klicker.app.permissions.PermissionCoordinator
import com.protoncracker.klicker.app.recorder.Recorder
import com.protoncracker.klicker.app.resilience.HardwareSafetyGuard
import com.protoncracker.klicker.app.ui.UiPreferencesStore
import com.protoncracker.klicker.app.resilience.RunMarker
import com.protoncracker.klicker.backend.BackendRegistry
import com.protoncracker.klicker.backend.BackendSelection
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.a11y.AccessibilityBackend
import com.protoncracker.klicker.backend.a11y.ForegroundWatcher
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.backend.root.RootBackend
import com.protoncracker.klicker.backend.shizuku.ShizukuBackend
import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.ErrResilience
import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.RunState
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.TargetSpec
import com.protoncracker.klicker.store.ExportBundle
import com.protoncracker.klicker.store.JvmStoreFileSystem
import com.protoncracker.klicker.store.Store
import com.protoncracker.klicker.store.StoreSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Collections

/** Explicit process-lifetime object graph connecting store, backends, control, permissions, overlay, cosmetics, and recorder. */
public class Wiring private constructor(
    context: Context,
    public val store: Store,
    public val registry: BackendRegistry,
    public val eventRing: EventRing,
    public val permissions: PermissionCoordinator,
    public val localeController: LocaleController,
    public val runMarker: RunMarker,
    public val runController: RunController,
    public val cosmetics: Cosmetics,
    public val recorder: Recorder,
    initialSettings: StoreSettings,
    initialProfiles: List<Profile>,
    initialMacros: List<Macro>,
    initialSelection: Result<BackendSelection, McError>,
    initialUnclean: ErrResilience.UncleanShutdown?,
) {
    private val appContext: Context = context.applicationContext ?: context
    private val storeLock = Any()
    private val harnessLock = Any()
    private val registryLock = Any()

    private val _profilesFlow: MutableStateFlow<List<Profile>> = MutableStateFlow(initialProfiles)
    public val profilesFlow: StateFlow<List<Profile>> = _profilesFlow.asStateFlow()

    private val _macrosFlow: MutableStateFlow<List<Macro>> = MutableStateFlow(initialMacros)
    public val macrosFlow: StateFlow<List<Macro>> = _macrosFlow.asStateFlow()

    private val _settingsFlow: MutableStateFlow<StoreSettings> = MutableStateFlow(initialSettings)
    public val settingsFlow: StateFlow<StoreSettings> = _settingsFlow.asStateFlow()

    private val _backendSelectionFlow: MutableStateFlow<Result<BackendSelection, McError>> =
        MutableStateFlow(initialSelection)
    public val backendSelectionFlow: StateFlow<Result<BackendSelection, McError>> =
        _backendSelectionFlow.asStateFlow()

    private val _uncleanShutdownFlow: MutableStateFlow<ErrResilience.UncleanShutdown?> =
        MutableStateFlow(initialUnclean)
    public val uncleanShutdownFlow: StateFlow<ErrResilience.UncleanShutdown?> =
        _uncleanShutdownFlow.asStateFlow()

    private val _harnessCountFlow: MutableStateFlow<Long> = MutableStateFlow(0L)
    public val harnessCountFlow: StateFlow<Long> = _harnessCountFlow.asStateFlow()

    private val _harnessRateCpsFlow: MutableStateFlow<Double> = MutableStateFlow(0.0)
    public val harnessRateCpsFlow: StateFlow<Double> = _harnessRateCpsFlow.asStateFlow()

    private val harnessWindowNanos = LongArray(HARNESS_WINDOW_CAPACITY)
    private var harnessWindowHead: Int = 0
    private var harnessWindowSize: Int = 0
    private var harnessLastTapNanos: Long = 0L

    @Volatile
    private var foregroundBindings: List<Pair<String, String>> = buildBindings(initialProfiles)

    public val grantWatcher: GrantWatcher = GrantWatcher(
        context = appContext,
        permissions = permissions,
        onCapabilityLost = { cap ->
            runController.onCapabilityLost(cap)
            reprobeBackendsAsync()
        },
        onCapabilityRegained = { cap ->
            eventRing.recordInfo(TAG, "capability_regained:${cap.name}")
            reprobeBackendsAsync()
        },
        eventRing = eventRing,
    )

    public val uiPreferencesStore: UiPreferencesStore = UiPreferencesStore.fromContext(appContext)

    public val overlayController: OverlayController = OverlayController(
        context = appContext,
        runController = runController,
        permissions = permissions,
        cosmetics = cosmetics,
        store = store,
        eventRing = eventRing,
        settingsFlow = settingsFlow,
        profilesFlow = profilesFlow,
        onPersistPosition = { x, y ->
            updateSettings(settingsFlow.value.copy(overlayX = x, overlayY = y))
            Unit
        },
        onArmProfile = { id, screen -> armProfile(id, screen) },
        onError = { err -> eventRing.recordError("Overlay", err.toString()) },
        uiPreferencesStore = uiPreferencesStore,
        onQuickSaveProfile = { name, config -> quickSaveProfile(name, config) },
    )

    private val foregroundListener = ForegroundWatcher.Listener { packageName ->
        val profileId = ForegroundWatcher.resolveProfileId(packageName, foregroundBindings)
            ?: return@Listener
        val snap = runController.snapshotFlow.value
        if (snap.state == RunState.Idle || snap.state == RunState.Armed) {
            if (snap.state == RunState.Idle || snap.activeProfileId != profileId) {
                armProfile(profileId, OverlayController.currentScreen(appContext))
            }
        }
    }

    public val hardwareSafetyGuard: HardwareSafetyGuard = HardwareSafetyGuard(
        context = appContext,
        currentState = { runController.snapshotFlow.value.state },
        onEmergencyStop = { reason -> runController.emergencyStop(reason) },
        onDisarm = { runController.disarm() },
        eventRing = eventRing,
        panicKeysProvider = { uiPreferencesStore.prefsFlow.value.panicKeys },
    )

    private val probeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "klicker-reprobe").apply { isDaemon = true }
    }

    init {
        if (initialUnclean != null) {
            eventRing.recordWarn(TAG, "unclean_shutdown:${initialUnclean.profileId ?: "none"}")
        }
        grantWatcher.startObserving()
        hardwareSafetyGuard.start()
        ForegroundWatcher.addListener(foregroundListener)
        KlickerService.setConnectionListener { _ ->
            if (runController.snapshotFlow.value.state != RunState.Running) {
                reprobeBackendsAsync()
            }
            grantWatcher.pollNow()
        }
        reprobeBackendsAsync()
    }

    /** Records a contact received by the in-app test harness and updates the observed live CPS rate.
     * Uses a zero-allocation 1-second rolling timestamp ring so rate reflects true instantaneous CPS
     * immediately without being dragged down by earlier idle pauses. */
    public fun recordHarnessContact() {
        val now = System.nanoTime()
        synchronized(harnessLock) {
            val nextCount = _harnessCountFlow.value + 1L
            if (harnessLastTapNanos != 0L && (now - harnessLastTapNanos) > HARNESS_IDLE_RESET_NANOS) {
                harnessWindowHead = 0
                harnessWindowSize = 0
            }
            harnessLastTapNanos = now

            // Evict samples older than the 1-second rolling window.
            val cutoff = now - HARNESS_ROLLING_WINDOW_NANOS
            while (harnessWindowSize > 0 && harnessWindowNanos[harnessWindowHead] < cutoff) {
                harnessWindowHead = (harnessWindowHead + 1) % HARNESS_WINDOW_CAPACITY
                harnessWindowSize--
            }

            // Append current sample, overwriting oldest if ring is full (> 1024 taps/s).
            val tail = (harnessWindowHead + harnessWindowSize) % HARNESS_WINDOW_CAPACITY
            harnessWindowNanos[tail] = now
            if (harnessWindowSize < HARNESS_WINDOW_CAPACITY) {
                harnessWindowSize++
            } else {
                harnessWindowHead = (harnessWindowHead + 1) % HARNESS_WINDOW_CAPACITY
            }

            val rate = if (harnessWindowSize < 2) {
                0.0
            } else {
                val oldest = harnessWindowNanos[harnessWindowHead]
                val span = (now - oldest).coerceAtLeast(HARNESS_MIN_SPAN_NANOS)
                ((harnessWindowSize - 1).toDouble() * NANOS_PER_SECOND) / span.toDouble()
            }
            _harnessCountFlow.value = nextCount
            _harnessRateCpsFlow.value = rate
        }
    }

    /** Resets the in-app harness contact counter and measured rate to zero.
     * Inputs: none. Returns: Unit. Errors: none. Side effects: resets harness flows. */
    public fun resetHarness() {
        synchronized(harnessLock) {
            harnessWindowHead = 0
            harnessWindowSize = 0
            harnessLastTapNanos = 0L
            _harnessCountFlow.value = 0L
            _harnessRateCpsFlow.value = 0.0
        }
    }

    /** Saves or replaces [profile] atomically in profiles.klck and updates [profilesFlow] on success.
     * Inputs: validated Profile.
     * Returns: Result.Ok(Unit) or ErrStore.* / AllocationFailed.
     * Side effects: writes profiles.klck; updates profilesFlow and foreground bindings only on Ok. */
    public fun saveProfile(profile: Profile): Result<Unit, McError> = synchronized(storeLock) {
        val current = _profilesFlow.value
        val updated = ArrayList<Profile>(current.size + 1)
        var replaced = false
        for (i in current.indices) {
            val item = current[i]
            if (item.id == profile.id) {
                updated.add(profile)
                replaced = true
            } else {
                updated.add(item)
            }
        }
        if (!replaced) {
            updated.add(profile)
        }
        val immutable = Collections.unmodifiableList(updated)
        val writeRes = store.writeProfiles(immutable)
        if (writeRes is Result.Ok) {
            _profilesFlow.value = immutable
            foregroundBindings = buildBindings(immutable)
        } else if (writeRes is Result.Err) {
            eventRing.recordError(TAG, "save_profile_failed:${writeRes.error}")
        }
        writeRes
    }

    /** Creates or updates a [Profile] by [name] with [config] from the floating overlay Save popover. */
    public fun quickSaveProfile(name: String, config: RunConfig): Result<Unit, McError> {
        val trimmed = name.trim()
        val existing = _profilesFlow.value.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
        val profileId = existing?.id ?: "profile_${System.currentTimeMillis()}"
        return when (val created = Profile.create(profileId, trimmed, config, existing?.targetSpec)) {
            is Result.Err -> created
            is Result.Ok -> saveProfile(created.value)
        }
    }

    /** Deletes the profile matching [profileId] atomically and updates [profilesFlow] on success.
     * Inputs: profile identifier.
     * Returns: Result.Ok(Unit) or ErrStore.* / AllocationFailed.
     * Side effects: writes profiles.klck on change. */
    public fun deleteProfile(profileId: String): Result<Unit, McError> = synchronized(storeLock) {
        val current = _profilesFlow.value
        val updated = ArrayList<Profile>(current.size)
        var removed = false
        for (i in current.indices) {
            val item = current[i]
            if (item.id == profileId) {
                removed = true
            } else {
                updated.add(item)
            }
        }
        if (!removed) {
            return@synchronized Result.Ok(Unit)
        }
        val immutable = Collections.unmodifiableList(updated)
        val writeRes = store.writeProfiles(immutable)
        if (writeRes is Result.Ok) {
            _profilesFlow.value = immutable
            foregroundBindings = buildBindings(immutable)
        } else if (writeRes is Result.Err) {
            eventRing.recordError(TAG, "delete_profile_failed:${writeRes.error}")
        }
        writeRes
    }

    /** Arms the stored profile matching [profileId] for [screen] without starting dispatch.
     * Inputs: profileId and target Screen.
     * Returns: Result.Ok(Unit) or ErrConfig / ErrBackend / ErrPermission / ErrStore.
     * Side effects: calls RunController.arm and records lastBoundProfileId when changed.
     * Invariants: never transitions RunState to Running. */
    public fun armProfile(profileId: String, screen: Screen): Result<Unit, McError> {
        val profiles = _profilesFlow.value
        var target: Profile? = null
        for (i in profiles.indices) {
            if (profiles[i].id == profileId) {
                target = profiles[i]
                break
            }
        }
        val profile = target ?: return Result.Err(ErrConfig.OutOfBounds(ConfigField.Profile, 0L, 0L))
        val armRes = runController.arm(profile.config, screen, profile.id)
        if (armRes is Result.Ok) {
            val curSettings = _settingsFlow.value
            if (curSettings.lastBoundProfileId != profile.id) {
                updateSettings(curSettings.copy(lastBoundProfileId = profile.id))
            }
        }
        return armRes
    }

    /** Saves [macro] atomically to macros/<id>.klck and updates [macrosFlow] on success.
     * Inputs: validated Macro.
     * Returns: Result.Ok(Unit) or ErrStore.* / AllocationFailed.
     * Side effects: writes macro file and updates macrosFlow only on Ok. */
    public fun saveMacro(macro: Macro): Result<Unit, McError> = synchronized(storeLock) {
        val writeRes = store.writeMacro(macro)
        if (writeRes is Result.Err) {
            eventRing.recordError(TAG, "save_macro_failed:${writeRes.error}")
            return@synchronized writeRes
        }
        val current = _macrosFlow.value
        val updated = ArrayList<Macro>(current.size + 1)
        var replaced = false
        for (i in current.indices) {
            val item = current[i]
            if (item.id == macro.id) {
                updated.add(macro)
                replaced = true
            } else {
                updated.add(item)
            }
        }
        if (!replaced) {
            updated.add(macro)
        }
        updated.sortBy { it.id }
        _macrosFlow.value = Collections.unmodifiableList(updated)
        writeRes
    }

    /** Deletes the macro matching [macroId] and removes it from [macrosFlow] on success.
     * Inputs: macro identifier.
     * Returns: Result.Ok(Unit) or ErrStore.Io.
     * Side effects: deletes macro file on Ok. */
    public fun deleteMacro(macroId: String): Result<Unit, McError> = synchronized(storeLock) {
        val delRes = store.deleteMacro(macroId)
        if (delRes is Result.Err) {
            eventRing.recordError(TAG, "delete_macro_failed:${delRes.error}")
            return@synchronized delRes
        }
        val current = _macrosFlow.value
        val updated = ArrayList<Macro>(current.size)
        for (i in current.indices) {
            val item = current[i]
            if (item.id != macroId) {
                updated.add(item)
            }
        }
        _macrosFlow.value = Collections.unmodifiableList(updated)
        delRes
    }

    /** Persists [settings] atomically and applies locale/preference updates on success.
     * Inputs: StoreSettings snapshot.
     * Returns: Result.Ok(Unit) or ErrStore.* / AllocationFailed.
     * Side effects: writes settings.klck, updates settingsFlow, and applies LocaleController override. */
    public fun updateSettings(settings: StoreSettings): Result<Unit, McError> = synchronized(storeLock) {
        val previous = _settingsFlow.value
        val writeRes = store.writeSettings(settings)
        if (writeRes is Result.Err) {
            eventRing.recordError(TAG, "update_settings_failed:${writeRes.error}")
            return@synchronized writeRes
        }
        _settingsFlow.value = settings
        if (previous.localeOverride != settings.localeOverride) {
            localeController.applyOverride(appContext, settings.localeOverride)
        }
        writeRes
    }

    /** Persists [preference], selects the matching backend via BackendRegistry, and updates [backendSelectionFlow].
     * Inputs: BackendPreference.
     * Returns: Result<BackendSelection, McError> (always preserves pin even when degraded).
     * Side effects: updates settings.klck and backendSelectionFlow. */
    public fun selectBackendPreference(preference: BackendPreference): Result<BackendSelection, McError> {
        val updatedSettings = _settingsFlow.value.copy(preferredBackend = preference)
        val saveRes = updateSettings(updatedSettings)
        if (saveRes is Result.Err) {
            return saveRes
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            probeExecutor.execute {
                val selection = synchronized(registryLock) {
                    registry.select(preference)
                }
                _backendSelectionFlow.value = selection
            }
            return _backendSelectionFlow.value
        }
        val selection = synchronized(registryLock) {
            registry.select(preference)
        }
        _backendSelectionFlow.value = selection
        return selection
    }

    /** Re-probes all registered backends asynchronously on a dedicated background thread so
     * AccessibilityService.onPerformGestureResult on the main looper is never blocked by latch.await(). */
    public fun reprobeBackendsAsync(onComplete: ((Result<BackendSelection, McError>) -> Unit)? = null) {
        probeExecutor.execute {
            val result = reprobeBackendsInternal()
            if (onComplete != null) {
                val mainLooper = try {
                    Looper.getMainLooper()
                } catch (_: Throwable) {
                    null
                }
                if (mainLooper != null) {
                    Handler(mainLooper).post { onComplete(result) }
                } else {
                    onComplete(result)
                }
            }
        }
    }

    /** Re-probes all registered backends and refreshes [backendSelectionFlow] using the saved preference.
     * When invoked on the main looper, dispatches to [reprobeBackendsAsync] to avoid blocking
     * AccessibilityService gesture callbacks and returns the current cached selection. */
    public fun reprobeBackends(): Result<BackendSelection, McError> {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            reprobeBackendsAsync()
            return _backendSelectionFlow.value
        }
        return reprobeBackendsInternal()
    }

    private fun reprobeBackendsInternal(): Result<BackendSelection, McError> {
        val outcome = synchronized(registryLock) {
            val reprobeRes = registry.reprobe()
            if (reprobeRes is Result.Err) {
                reprobeRes
            } else {
                registry.select(_settingsFlow.value.preferredBackend)
            }
        }
        _backendSelectionFlow.value = outcome
        return outcome
    }

    /** Dismisses the surfaced unclean-shutdown banner state.
     * Inputs: none. Returns: Unit. Errors: none. Side effects: sets uncleanShutdownFlow to null. */
    public fun dismissUncleanShutdown() {
        _uncleanShutdownFlow.value = null
    }

    /** Exports all saved profiles and macros as a KLCK1 bundle to a user-selected SAF [uri].
     * Inputs: Android Context and SAF destination Uri.
     * Returns: Result.Ok(Unit) or ErrStore.* / AllocationFailed.
     * Side effects: writes ExportBundle frame to the SAF stream. */
    public fun exportBundleToUri(context: Context, uri: Uri): Result<Unit, McError> {
        val bundle = ExportBundle(
            exportedAtEpochMillis = System.currentTimeMillis().coerceAtLeast(0L),
            profiles = _profilesFlow.value,
            macros = _macrosFlow.value,
        )
        val bytes = when (val encoded = store.exportBundle(bundle)) {
            is Result.Err -> return encoded
            is Result.Ok -> encoded.value
        }
        return try {
            val stream = context.contentResolver.openOutputStream(uri)
                ?: return Result.Err(ErrStore.Io(EXPORT_FILE_NAME, "open_output"))
            stream.use { out ->
                out.write(bytes)
                out.flush()
            }
            Result.Ok(Unit)
        } catch (_: OutOfMemoryError) {
            Result.Err(McError.AllocationFailed)
        } catch (_: IOException) {
            Result.Err(ErrStore.Io(EXPORT_FILE_NAME, "write"))
        } catch (_: SecurityException) {
            Result.Err(ErrStore.Io(EXPORT_FILE_NAME, "write_permission"))
        }
    }

    /** Imports and validates a bounded KLCK1 ExportBundle from a user-selected SAF [uri].
     * Inputs: Android Context and SAF source Uri.
     * Returns: Result.Ok(ExportBundle) or ErrStore.* / AllocationFailed.
     * Side effects: merges imported profiles and macros into Store and updates flows on success. */
    public fun importBundleFromUri(context: Context, uri: Uri): Result<ExportBundle, McError> {
        val bytes = try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return Result.Err(ErrStore.Io(IMPORT_FILE_NAME, "open_input"))
            stream.use { input ->
                readBoundedBytes(input, MAX_BUNDLE_FRAME_BYTES)
            }
        } catch (_: OutOfMemoryError) {
            return Result.Err(McError.AllocationFailed)
        } catch (_: IOException) {
            return Result.Err(ErrStore.Io(IMPORT_FILE_NAME, "read"))
        } catch (_: SecurityException) {
            return Result.Err(ErrStore.Io(IMPORT_FILE_NAME, "read_permission"))
        }

        val checkedBytes = when (bytes) {
            is Result.Err -> return bytes
            is Result.Ok -> bytes.value
        }
        val bundle = when (val imported = store.importBundle(checkedBytes, IMPORT_FILE_NAME)) {
            is Result.Err -> return imported
            is Result.Ok -> imported.value
        }

        synchronized(storeLock) {
            for (i in bundle.macros.indices) {
                val res = saveMacro(bundle.macros[i])
                if (res is Result.Err) return res
            }
            for (i in bundle.profiles.indices) {
                val res = saveProfile(bundle.profiles[i])
                if (res is Result.Err) return res
            }
        }
        return Result.Ok(bundle)
    }

    /** Restores overlay, re-arms last bound profile, and posts a readiness notification per settings flags.
     * Inputs: Android Context from BootReceiver.
     * Returns: Unit.
     * Errors: never throws; failures become ErrResilience.BootRestoreFailed recorded in EventRing.
     * Side effects: shows overlay if flagged, arms last bound profile if flagged, posts readiness notification if permitted.
     * Invariants: NEVER starts dispatch and NEVER launches an Activity. */
    public fun onBootCompleted(context: Context) {
        try {
            val settings = _settingsFlow.value
            if (settings.restoreOverlayAtBoot) {
                val showRes = overlayController.show()
                if (showRes is Result.Err) {
                    eventRing.recordError(TAG, ErrResilience.BootRestoreFailed("restore_overlay").toString())
                }
            }
            if (settings.rearmProfileAtBoot) {
                val profileId = settings.lastBoundProfileId
                if (!profileId.isNullOrBlank()) {
                    val armRes = armProfile(profileId, OverlayController.currentScreen(appContext))
                    if (armRes is Result.Err) {
                        eventRing.recordError(TAG, ErrResilience.BootRestoreFailed("rearm_profile").toString())
                    }
                }
            }
            if (permissions.hasNotificationPermission()) {
                postBootReadyNotification(context)
            }
        } catch (_: Throwable) {
            eventRing.recordError(TAG, ErrResilience.BootRestoreFailed("on_boot_completed").toString())
        }
    }

    @SuppressLint("MissingPermission")
    private fun postBootReadyNotification(context: Context) {
        val hasRuntimePermission = if (Build.VERSION.SDK_INT >= 33) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        if (!hasRuntimePermission) {
            return
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                BOOT_CHANNEL_ID,
                context.getString(R.string.boot_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            manager.createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(context, BOOT_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        builder
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.boot_ready_title))
            .setContentText(context.getString(R.string.boot_ready_body))
            .setAutoCancel(true)

        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (launchIntent != null) {
            val contentIntent = PendingIntent.getActivity(
                context,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentIntent(contentIntent)
        }
        manager.notify(BOOT_NOTIFICATION_ID, builder.build())
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): Result<ByteArray, McError> {
        val buffer = ByteArray(IO_BUFFER_SIZE)
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read.toLong()
            if (total > maxBytes.toLong()) {
                return Result.Err(ErrStore.Oversize(IMPORT_FILE_NAME, total))
            }
            out.write(buffer, 0, read)
        }
        return Result.Ok(out.toByteArray())
    }

    public companion object {
        private const val TAG: String = "Wiring"
        private const val BOOT_CHANNEL_ID: String = "klicker_boot_ready"
        private const val BOOT_NOTIFICATION_ID: Int = 1001
        private const val EXPORT_FILE_NAME: String = "bundle.klck"
        private const val IMPORT_FILE_NAME: String = "import.klck"
        private const val MAX_BUNDLE_FRAME_BYTES: Int = 1_048_576 + 11
        private const val IO_BUFFER_SIZE: Int = 8192
        private const val NANOS_PER_SECOND: Double = 1_000_000_000.0
        private const val HARNESS_WINDOW_CAPACITY: Int = 1024
        private const val HARNESS_ROLLING_WINDOW_NANOS: Long = 1_000_000_000L
        private const val HARNESS_IDLE_RESET_NANOS: Long = 1_500_000_000L
        private const val HARNESS_MIN_SPAN_NANOS: Long = 1_000_000L

        /** Constructs the complete process-lifetime Wiring graph from [context].
         * Inputs: Android Context.
         * Returns: initialized Wiring instance.
         * Errors: corrupt persisted files are surfaced in EventRing without overwriting disk files.
         * Side effects: initializes Store, probes initial selection, consumes RunMarker once, and starts observers. */
        public fun create(context: Context): Wiring {
            val appContext = context.applicationContext ?: context
            val eventRing = EventRing(redactSensitiveData = true)
            val store = when (val res = Store.create(JvmStoreFileSystem(appContext.filesDir.toPath()))) {
                is Result.Ok -> res.value
                is Result.Err -> error("Store.create failed: ${res.error}")
            }

            val initialSettings = when (val res = store.readSettings()) {
                is Result.Ok -> res.value
                is Result.Err -> {
                    eventRing.recordError(TAG, "read_settings_failed:${res.error}")
                    StoreSettings()
                }
            }
            val initialProfiles = when (val res = store.readProfiles()) {
                is Result.Ok -> res.value
                is Result.Err -> {
                    eventRing.recordError(TAG, "read_profiles_failed:${res.error}")
                    emptyList()
                }
            }
            val initialMacros = loadInitialMacros(store, eventRing)

            val runMarker = RunMarker(appContext)
            val uncleanReport = runMarker.consumeUncleanShutdown()
            val initialUnclean = if (uncleanReport.wasUnclean) {
                ErrResilience.UncleanShutdown(uncleanReport.interruptedProfileId)
            } else {
                null
            }

            val permissions = PermissionCoordinator(appContext)
            val localeController = LocaleController(initialSettings.localeOverride)
            if (initialSettings.localeOverride != null) {
                localeController.applyOverride(appContext, initialSettings.localeOverride)
            }

            val screen = OverlayController.currentScreen(appContext)
            val backends = ArrayList<ClickBackend>(3)
            backends.add(AccessibilityBackend())
            backends.add(ShizukuBackend())
            when (val rootRes = RootBackend.create(appContext, screen.width, screen.height)) {
                is Result.Ok -> backends.add(rootRes.value)
                is Result.Err -> eventRing.recordWarn(TAG, "root_backend_create_failed:${rootRes.error}")
            }

            val registry = when (val regRes = BackendRegistry.create(backends)) {
                is Result.Ok -> regRes.value
                is Result.Err -> error("BackendRegistry.create failed: ${regRes.error}")
            }
            val initialSelection = registry.select(initialSettings.preferredBackend)
            val runController = RunController(
                registry = registry,
                runMarker = runMarker,
                eventRing = eventRing,
            )
            val cosmetics = Cosmetics(store = store)
            val recorder = Recorder()

            return Wiring(
                context = appContext,
                store = store,
                registry = registry,
                eventRing = eventRing,
                permissions = permissions,
                localeController = localeController,
                runMarker = runMarker,
                runController = runController,
                cosmetics = cosmetics,
                recorder = recorder,
                initialSettings = initialSettings,
                initialProfiles = initialProfiles,
                initialMacros = initialMacros,
                initialSelection = initialSelection,
                initialUnclean = initialUnclean,
            )
        }

        private fun loadInitialMacros(store: Store, eventRing: EventRing): List<Macro> {
            val ids = when (val listed = store.listMacroIds()) {
                is Result.Ok -> listed.value
                is Result.Err -> {
                    eventRing.recordError(TAG, "list_macros_failed:${listed.error}")
                    return emptyList()
                }
            }
            val macros = ArrayList<Macro>(ids.size)
            for (i in ids.indices) {
                val id = ids[i]
                when (val readRes = store.readMacro(id)) {
                    is Result.Ok -> macros.add(readRes.value)
                    is Result.Err -> eventRing.recordError(TAG, "read_macro_failed:$id:${readRes.error}")
                }
            }
            return Collections.unmodifiableList(macros)
        }

        private fun buildBindings(profiles: List<Profile>): List<Pair<String, String>> {
            val bindings = ArrayList<Pair<String, String>>(profiles.size)
            for (i in profiles.indices) {
                val profile = profiles[i]
                val spec = profile.targetSpec
                if (spec is TargetSpec.ForegroundPackage) {
                    bindings.add(spec.packageName to profile.id)
                }
            }
            return Collections.unmodifiableList(bindings)
        }
    }
}
