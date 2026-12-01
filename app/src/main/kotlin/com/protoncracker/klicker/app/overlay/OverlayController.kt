package com.protoncracker.klicker.app.overlay

import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import com.protoncracker.klicker.app.RunController
import com.protoncracker.klicker.app.cosmetics.Cosmetics
import com.protoncracker.klicker.app.diagnostics.EventRing
import com.protoncracker.klicker.app.permissions.PermissionCoordinator
import com.protoncracker.klicker.app.ui.UiPreferencesStore
import com.protoncracker.klicker.app.ui.theme.KlickerOverlayTokens
import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.RunState
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.StepItem
import com.protoncracker.klicker.store.Store
import com.protoncracker.klicker.store.StoreSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch

/**
 * Coordinates the `52dp` vertical floating rail (`OverlayHost`), draggable target reticles
 * (`TargetMarkerOverlay`), inline editor (`TargetQuickPopover`), zero-alloc live click ripples
 * (`ClickRippleOverlay`), and non-interactive dry-run preview (`DryRunPreviewOverlay`).
 */
public class OverlayController(
    private val context: Context,
    private val runController: RunController,
    private val permissions: PermissionCoordinator,
    private val cosmetics: Cosmetics,
    @Suppress("unused")
    private val store: Store,
    private val eventRing: EventRing,
    private val settingsFlow: StateFlow<StoreSettings>,
    private val profilesFlow: StateFlow<List<Profile>>,
    private val onPersistPosition: (Int, Int) -> Unit,
    private val onArmProfile: (String, Screen) -> Result<Unit, McError>,
    private val onError: (McError) -> Unit = {},
    private val uiPreferencesStore: UiPreferencesStore? = null,
    private val onQuickSaveProfile: (String, RunConfig) -> Result<Unit, McError> = { _, _ -> Result.Ok(Unit) },
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val previewOverlay = DryRunPreviewOverlay(context, permissions)
    private val targetMarkerOverlay = TargetMarkerOverlay(
        context = context,
        onTargetMoved = ::handleTargetMoved,
        onTargetTapped = ::handleTargetTapped,
    )
    private val quickPopover = TargetQuickPopover(
        context = context,
        onApplyConfig = ::handlePopoverApplyConfig,
        onRemoveTarget = ::handleRemoveTargetAt,
        onCloseController = { dismissSession() },
    )
    private val clickRippleOverlay = ClickRippleOverlay(
        context = context,
        pulseRing = runController.pulseRing,
    )

    private val _isShowingFlow = MutableStateFlow(false)
    private val _isPreviewShowingFlow = MutableStateFlow(false)
    private val _armedConfigFlow = MutableStateFlow<RunConfig?>(null)

    /** Observable state indicating whether the floating control overlay is attached. */
    public val isShowingFlow: StateFlow<Boolean> = _isShowingFlow.asStateFlow()

    /** Observable state indicating whether the dry-run preview overlay is attached. */
    public val isPreviewShowingFlow: StateFlow<Boolean> = _isPreviewShowingFlow.asStateFlow()

    /** Observable [RunConfig] currently armed for the active floating session / preview. */
    public val armedConfigFlow: StateFlow<RunConfig?> = _armedConfigFlow.asStateFlow()

    private var hostView: OverlayHost? = null
    private var hostLayoutParams: WindowManager.LayoutParams? = null
    private var observationJob: Job? = null

    private var sessionConfig: RunConfig? = null
    private var sessionScreen: Screen? = null
    private var sessionProfileId: String? = null
    private var targetsVisible: Boolean = true

    @Volatile
    private var visualCueEnabled: Boolean = uiPreferencesStore?.prefsFlow?.value?.visualCueEnabled ?: true

    @Volatile
    private var currentThemeMode: ThemeMode = uiPreferencesStore?.prefsFlow?.value?.themeMode ?: ThemeMode.System

    /**
     * Updates visual dispatch cue & live ripple preference when [UiPreferencesStore] is not injected.
     */
    public fun setVisualCueEnabled(enabled: Boolean) {
        visualCueEnabled = enabled
        runController.pulseRing.enabled = enabled
        if (!enabled) {
            clickRippleOverlay.hide()
        } else if (runController.snapshotFlow.value.state == RunState.Running && _isShowingFlow.value) {
            clickRippleOverlay.show()
        }
    }

    /**
     * Updates [ThemeMode] for all overlay windows when [UiPreferencesStore] is not injected.
     */
    public fun setThemeMode(mode: ThemeMode) {
        currentThemeMode = mode
        val action = Runnable { applyResolvedTokens(hostView) }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.post(action)
        }
    }

    /**
     * Validates and arms [config] for [screen], updates [armedConfigFlow], and attaches both
     * [OverlayHost] and draggable [TargetMarkerOverlay] reticles without auto-starting dispatch.
     *
     * Inputs: [config] target [RunConfig]; [screen] active display bounds; [profileId] optional profile ID.
     * Returns: `Result.Ok(Unit)` or `Result.Err(McError)` if overlay permission is absent or arming fails.
     * Errors: [ErrPermission.OverlayMissing] or validation/backend errors from [RunController.arm].
     * Side effects: arms [RunController], attaches floating rail and target markers.
     * Invariants: NEVER calls `runController.start()`.
     */
    public fun launchSession(
        config: RunConfig,
        screen: Screen,
        profileId: String? = null,
    ): Result<Unit, McError> {
        if (!permissions.canDrawOverlays()) {
            eventRing.recordWarn(TAG, "overlay_permission_missing")
            return Result.Err(ErrPermission.OverlayMissing)
        }
        val armRes = runController.arm(config, screen, profileId)
        if (armRes is Result.Err) {
            reportError(armRes.error)
            return armRes
        }
        sessionConfig = config
        sessionScreen = screen
        sessionProfileId = profileId
        targetsVisible = true
        _armedConfigFlow.value = config

        val showRes = show()
        if (showRes is Result.Err) {
            return showRes
        }
        val isRunning = runController.snapshotFlow.value.state == RunState.Running
        targetMarkerOverlay.setRunningPassThrough(isRunning)
        val markerPts = markerPointsFor(config)
        if (markerPts.isNotEmpty()) {
            targetMarkerOverlay.show(markerPts)
        } else {
            targetMarkerOverlay.hide()
        }
        mainHandler.post {
            hostView?.setTargetCount(markerPts.size)
            hostView?.setTargetsVisible(true)
        }
        eventRing.recordInfo(TAG, "session_launched")
        return Result.Ok(Unit)
    }

    /**
     * Stops any active run, disarms [RunController], and cleanly detaches the floating rail,
     * target markers, inline quick popover, live click ripples, and dry-run preview.
     *
     * Returns: `Result.Ok(Unit)` or `Result.Err(McError)` if stopping fails.
     */
    public fun dismissSession(): Result<Unit, McError> {
        val state = runController.snapshotFlow.value.state
        if (state == RunState.Running || state == RunState.Paused) {
            when (val stopRes = runController.stop()) {
                is Result.Err -> reportError(stopRes.error)
                is Result.Ok -> Unit
            }
        }
        val afterStopState = runController.snapshotFlow.value.state
        if (afterStopState == RunState.Armed || afterStopState == RunState.Failed) {
            runController.disarm()
        }
        sessionConfig = null
        sessionProfileId = null
        _armedConfigFlow.value = null
        return hide()
    }

    /**
     * Attaches the floating control overlay at the persisted, screen-clamped coordinates.
     */
    public fun show(): Result<Unit, McError> {
        if (!permissions.canDrawOverlays()) {
            eventRing.recordWarn(TAG, "overlay_permission_missing")
            return Result.Err(ErrPermission.OverlayMissing)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return showOnMainThread()
        }
        var result: Result<Unit, McError> = Result.Ok(Unit)
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                result = showOnMainThread()
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return Result.Err(ErrPermission.OverlayMissing)
        }
        return result
    }

    /**
     * Detaches the floating control overlay, target markers, quick popover, click ripples, and preview.
     */
    public fun hide(): Result<Unit, McError> {
        hidePreview()
        quickPopover.hide()
        targetMarkerOverlay.hide()
        clickRippleOverlay.hide()
        val action = Runnable {
            observationJob?.cancel()
            observationJob = null
            val view = hostView
            hostView = null
            hostLayoutParams = null
            if (view != null) {
                try {
                    windowManager.removeViewImmediate(view)
                } catch (_: RuntimeException) {
                }
            }
            _isShowingFlow.value = false
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.post(action)
        }
        return Result.Ok(Unit)
    }

    /** Detaches all overlay windows and cancels the controller coroutine scope. */
    public fun destroy() {
        hide()
        scope.cancel()
    }

    /** Sets the active [RunConfig] used by the dry-run preview overlay and session markers. */
    public fun setPreviewConfig(config: RunConfig?) {
        _armedConfigFlow.value = config
        if (config != null) {
            sessionConfig = config
        }
        if (config == null) {
            hidePreview()
        } else if (_isPreviewShowingFlow.value) {
            previewOverlay.update(config)
        }
    }

    /** Displays the non-interactive dry-run preview overlay for [config]. */
    public fun showPreview(config: RunConfig): Result<Unit, McError> {
        _armedConfigFlow.value = config
        return when (val res = previewOverlay.show(config)) {
            is Result.Err -> {
                _isPreviewShowingFlow.value = false
                hostView?.setPreviewActive(false)
                res
            }
            is Result.Ok -> {
                _isPreviewShowingFlow.value = true
                hostView?.setPreviewActive(true)
                res
            }
        }
    }

    /** Hides the dry-run preview overlay if currently displayed. */
    public fun hidePreview() {
        previewOverlay.hide()
        _isPreviewShowingFlow.value = false
        val updateHost = Runnable {
            hostView?.setPreviewActive(targetsVisible)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            updateHost.run()
        } else {
            mainHandler.post(updateHost)
        }
    }

    /** Toggles the dry-run preview overlay using [armedConfigFlow]. */
    public fun togglePreview(): Result<Unit, McError> {
        if (_isPreviewShowingFlow.value) {
            hidePreview()
            return Result.Ok(Unit)
        }
        val config = _armedConfigFlow.value ?: return Result.Err(ErrConfig.EmptyPointSet(1, 0))
        return showPreview(config)
    }

    /** Pulses a subtle visual dispatch cue on [OverlayHost] when dispatch rate is at or below 20 CPS. */
    public fun triggerDispatchCue(measuredCps: Double) {
        if (!measuredCps.isFinite() || measuredCps > MAX_CUE_CPS || !_isShowingFlow.value) {
            return
        }
        val host = hostView ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            host.pulseDispatchCue()
        } else {
            host.post { host.pulseDispatchCue() }
        }
    }

    private fun showOnMainThread(): Result<Unit, McError> {
        val existing = hostView
        val existingParams = hostLayoutParams
        if (existing != null && existingParams != null) {
            clampParamsToVisibleFrame(existingParams, existing)
            try {
                windowManager.updateViewLayout(existing, existingParams)
            } catch (_: RuntimeException) {
            }
            _isShowingFlow.value = true
            return Result.Ok(Unit)
        }

        val host = OverlayHost(
            context = context,
            onStart = ::handlePlayTapped,
            onPause = {
                when (val res = runController.pause()) {
                    is Result.Err -> reportError(res.error)
                    is Result.Ok -> Unit
                }
            },
            onResume = {
                targetMarkerOverlay.setRunningPassThrough(true)
                when (val res = runController.resume()) {
                    is Result.Err -> {
                        targetMarkerOverlay.setRunningPassThrough(false)
                        reportError(res.error)
                    }
                    is Result.Ok -> Unit
                }
            },
            onStop = {
                when (val res = runController.stop()) {
                    is Result.Err -> reportError(res.error)
                    is Result.Ok -> Unit
                }
            },
            onEmergencyStop = {
                when (val res = runController.emergencyStop(EMERGENCY_REASON_OVERLAY)) {
                    is Result.Err -> reportError(res.error)
                    is Result.Ok -> Unit
                }
            },
            onTogglePreview = {
                when (val res = togglePreview()) {
                    is Result.Err -> reportError(res.error)
                    is Result.Ok -> Unit
                }
            },
            onSelectProfile = { profileId ->
                when (val res = onArmProfile(profileId, currentScreen(context))) {
                    is Result.Err -> reportError(res.error)
                    is Result.Ok -> eventRing.recordInfo(TAG, "profile_armed")
                }
            },
            onDragDelta = { dx, dy ->
                val params = hostLayoutParams ?: return@OverlayHost
                val view = hostView ?: return@OverlayHost
                params.x += dx
                params.y += dy
                clampParamsToVisibleFrame(params, view)
                try {
                    windowManager.updateViewLayout(view, params)
                } catch (_: RuntimeException) {
                }
            },
            onDragEnd = {
                val params = hostLayoutParams ?: return@OverlayHost
                val view = hostView ?: return@OverlayHost
                clampAndSnapToEdge(params, view)
                try {
                    windowManager.updateViewLayout(view, params)
                } catch (_: RuntimeException) {
                }
                onPersistPosition(params.x, params.y)
            },
            onLayoutChanged = {
                val params = hostLayoutParams ?: return@OverlayHost
                val view = hostView ?: return@OverlayHost
                view.post {
                    val latestParams = hostLayoutParams ?: return@post
                    val latestView = hostView ?: return@post
                    clampParamsToVisibleFrame(latestParams, latestView)
                    try {
                        windowManager.updateViewLayout(latestView, latestParams)
                    } catch (_: IllegalArgumentException) {
                    } catch (_: RuntimeException) {
                    }
                }
            },
            onAddTarget = ::handleAddTarget,
            onRemoveTarget = { handleRemoveTargetLast() },
            onToggleTargets = ::handleToggleTargets,
            onQuickConfig = ::handleQuickConfig,
            onSaveClose = ::handleSaveClose,
            onClose = { dismissSession() },
        )

        val settings = settingsFlow.value
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = settings.overlayX
            y = if (settings.overlayX == 0 && settings.overlayY == 0) defaultOverlayY() else settings.overlayY
        }
        clampParamsToVisibleFrame(params, host)

        try {
            windowManager.addView(host, params)
        } catch (_: RuntimeException) {
            eventRing.recordWarn(TAG, "overlay_attach_failed")
            return Result.Err(ErrPermission.OverlayMissing)
        }

        hostView = host
        hostLayoutParams = params
        applyResolvedTokens(host)
        host.applyTheme(cosmetics.activeThemeFlow.value)
        val snapshot = runController.snapshotFlow.value
        val activeCfg = sessionConfig ?: _armedConfigFlow.value ?: runController.currentArmedConfig()
        host.renderSnapshot(snapshot)
        host.setTargetCount(activeCfg?.let { markerPointsFor(it).size } ?: 1)
        host.setTargetsVisible(targetsVisible)
        startObservers(host)
        _isShowingFlow.value = true
        eventRing.recordInfo(TAG, "overlay_shown")
        return Result.Ok(Unit)
    }

    private fun handlePlayTapped() {
        quickPopover.hide()
        val state = runController.snapshotFlow.value.state
        if (state == RunState.Idle || state == RunState.Failed) {
            val cfg = sessionConfig ?: _armedConfigFlow.value ?: runController.currentArmedConfig()
            if (cfg != null) {
                val screen = sessionScreen ?: currentScreen(context)
                when (val armRes = runController.arm(cfg, screen, sessionProfileId)) {
                    is Result.Err -> {
                        reportError(armRes.error)
                        return
                    }
                    is Result.Ok -> Unit
                }
            }
        }
        // Synchronously enforce touch pass-through BEFORE RunController.start() dispatches a single click.
        targetMarkerOverlay.setRunningPassThrough(true)
        when (val res = runController.start()) {
            is Result.Err -> {
                targetMarkerOverlay.setRunningPassThrough(false)
                reportError(res.error)
            }
            is Result.Ok -> Unit
        }
    }

    private fun handleAddTarget() {
        if (runController.snapshotFlow.value.state == RunState.Running) return
        val screen = sessionScreen ?: currentScreen(context)
        val base = currentEditableConfig(screen) ?: return
        val idx = if (base.mode == ClickMode.Steps) base.steps.size else base.points.size
        val density = context.resources.displayMetrics.density
        val offsetPx = (ADD_TARGET_OFFSET_DP * density).toInt() + ((idx % ADD_CASCADE_MOD) * (ADD_CASCADE_STEP_DP * density).toInt())
        val cx = (screen.width / 2 + offsetPx).coerceIn(0, screen.width - 1)
        val cy = (screen.height / 2 + offsetPx).coerceIn(0, screen.height - 1)

        if (base.mode == ClickMode.Steps) {
            val smartSig = if (base.smartStepsEnabled) {
                KlickerService.current()?.captureNodeSignatureAt(cx, cy)
            } else {
                null
            }
            val newStep = StepItem(
                x = cx,
                y = cy,
                waitBeforeNanos = DEFAULT_STEP_WAIT_NANOS,
                holdDurationNanos = DEFAULT_STEP_HOLD_NANOS,
                smartTarget = smartSig,
            )
            val rebuilt = RunConfig.create(
                mode = base.mode,
                points = base.points,
                region = base.region,
                path = base.path,
                macro = base.macro,
                periodNanos = base.periodNanos,
                contactDurationNanos = base.contactDurationNanos,
                humanizer = base.humanizer,
                backendPreference = base.backendPreference,
                pointPeriodsNanos = base.pointPeriodsNanos,
                pointPhasesNanos = base.pointPhasesNanos,
                perimeterStepPx = base.perimeterStepPx,
                repeatCount = base.repeatCount,
                steps = base.steps + newStep,
                smartStepsEnabled = base.smartStepsEnabled,
            )
            if (rebuilt is Result.Ok) {
                applyUpdatedSessionConfig(rebuilt.value, screen)
            } else if (rebuilt is Result.Err) {
                reportError(rebuilt.error)
            }
            return
        }

        val updatedPoints = base.points + Point(cx, cy)
        val newMode = if (base.mode == ClickMode.FreeRun && updatedPoints.size > 1) {
            ClickMode.Multipoint
        } else {
            base.mode
        }
        val updatedPeriods = if (base.pointPeriodsNanos.isNotEmpty()) {
            base.pointPeriodsNanos + base.periodNanos
        } else {
            emptyList()
        }
        val updatedPhases = if (base.pointPhasesNanos.isNotEmpty()) {
            base.pointPhasesNanos + 0L
        } else {
            emptyList()
        }
        val rebuilt = RunConfig.create(
            mode = newMode,
            points = updatedPoints,
            region = base.region,
            path = base.path,
            macro = base.macro,
            periodNanos = base.periodNanos,
            contactDurationNanos = base.contactDurationNanos,
            humanizer = base.humanizer,
            backendPreference = base.backendPreference,
            pointPeriodsNanos = updatedPeriods,
            pointPhasesNanos = updatedPhases,
            perimeterStepPx = base.perimeterStepPx,
            repeatCount = base.repeatCount,
            steps = base.steps,
            smartStepsEnabled = base.smartStepsEnabled,
        )
        if (rebuilt is Result.Ok) {
            applyUpdatedSessionConfig(rebuilt.value, screen)
        } else if (rebuilt is Result.Err) {
            reportError(rebuilt.error)
        }
    }

    private fun handleRemoveTargetLast() {
        val base = sessionConfig ?: _armedConfigFlow.value ?: runController.currentArmedConfig() ?: return
        val count = if (base.mode == ClickMode.Steps) base.steps.size else base.points.size
        if (count <= 1) return
        handleRemoveTargetAt(count - 1)
    }

    private fun handleRemoveTargetAt(index: Int) {
        if (runController.snapshotFlow.value.state == RunState.Running) return
        val screen = sessionScreen ?: currentScreen(context)
        val base = sessionConfig ?: _armedConfigFlow.value ?: runController.currentArmedConfig() ?: return

        if (base.mode == ClickMode.Steps) {
            if (base.steps.size <= 1 || index !in base.steps.indices) return
            val updatedSteps = base.steps.toMutableList().apply { removeAt(index) }
            val rebuilt = RunConfig.create(
                mode = base.mode,
                points = base.points,
                region = base.region,
                path = base.path,
                macro = base.macro,
                periodNanos = base.periodNanos,
                contactDurationNanos = base.contactDurationNanos,
                humanizer = base.humanizer,
                backendPreference = base.backendPreference,
                pointPeriodsNanos = base.pointPeriodsNanos,
                pointPhasesNanos = base.pointPhasesNanos,
                perimeterStepPx = base.perimeterStepPx,
                repeatCount = base.repeatCount,
                steps = updatedSteps,
                smartStepsEnabled = base.smartStepsEnabled,
            )
            if (rebuilt is Result.Ok) {
                applyUpdatedSessionConfig(rebuilt.value, screen)
            }
            return
        }

        if (base.points.size <= 1 || index !in base.points.indices) return
        val updatedPoints = base.points.toMutableList().apply { removeAt(index) }
        val newMode = if (base.mode == ClickMode.Multipoint && updatedPoints.size == 1) {
            ClickMode.FreeRun
        } else {
            base.mode
        }
        val updatedPeriods = if (newMode == ClickMode.FreeRun) {
            emptyList()
        } else if (base.pointPeriodsNanos.size == base.points.size) {
            base.pointPeriodsNanos.toMutableList().apply { removeAt(index) }
        } else {
            emptyList()
        }
        val updatedPhases = if (newMode == ClickMode.FreeRun) {
            emptyList()
        } else if (base.pointPhasesNanos.size == base.points.size) {
            base.pointPhasesNanos.toMutableList().apply { removeAt(index) }
        } else {
            emptyList()
        }
        val rebuilt = RunConfig.create(
            mode = newMode,
            points = updatedPoints,
            region = base.region,
            path = base.path,
            macro = base.macro,
            periodNanos = base.periodNanos,
            contactDurationNanos = base.contactDurationNanos,
            humanizer = base.humanizer,
            backendPreference = base.backendPreference,
            pointPeriodsNanos = updatedPeriods,
            pointPhasesNanos = updatedPhases,
            perimeterStepPx = base.perimeterStepPx,
            repeatCount = base.repeatCount,
            steps = base.steps,
            smartStepsEnabled = base.smartStepsEnabled,
        )
        if (rebuilt is Result.Ok) {
            applyUpdatedSessionConfig(rebuilt.value, screen)
        }
    }

    private fun handleToggleTargets() {
        targetsVisible = !targetsVisible
        hostView?.setTargetsVisible(targetsVisible)
        if (targetsVisible) {
            val cfg = sessionConfig ?: _armedConfigFlow.value ?: runController.currentArmedConfig()
            val markerPts = cfg?.let { markerPointsFor(it) }.orEmpty()
            if (markerPts.isNotEmpty()) {
                targetMarkerOverlay.show(markerPts)
            }
        } else {
            targetMarkerOverlay.hide()
        }
    }

    private fun handleQuickConfig() {
        if (runController.snapshotFlow.value.state == RunState.Running) return
        val screen = sessionScreen ?: currentScreen(context)
        val cfg = currentEditableConfig(screen) ?: return
        quickPopover.show(cfg, targetIndex = null)
    }

    private fun handleSaveClose() {
        if (runController.snapshotFlow.value.state == RunState.Running) return
        val screen = sessionScreen ?: currentScreen(context)
        val cfg = currentEditableConfig(screen) ?: return
        val activeName = sessionProfileId?.let { id ->
            profilesFlow.value.firstOrNull { it.id == id }?.name
        }
        quickPopover.showSaveClose(
            config = cfg,
            activeProfileName = activeName,
            onSaveProfile = { name ->
                when (val res = onQuickSaveProfile(name, cfg)) {
                    is Result.Err -> reportError(res.error)
                    is Result.Ok -> eventRing.recordInfo(TAG, "profile_quick_saved")
                }
            },
            onCloseController = { dismissSession() },
        )
    }

    private fun handleTargetMoved(index: Int, x: Int, y: Int) {
        val screen = sessionScreen ?: currentScreen(context)
        val base = sessionConfig ?: _armedConfigFlow.value ?: runController.currentArmedConfig() ?: return
        val clamped = Point(
            x.coerceIn(0, screen.width - 1),
            y.coerceIn(0, screen.height - 1),
        )

        if (base.mode == ClickMode.Steps) {
            if (index !in base.steps.indices) return
            val updatedSteps = base.steps.toMutableList().apply {
                val cur = this[index]
                val refreshedSig = if (base.smartStepsEnabled) {
                    KlickerService.current()?.captureNodeSignatureAt(clamped.x, clamped.y)
                } else {
                    cur.smartTarget
                }
                this[index] = cur.copy(x = clamped.x, y = clamped.y, smartTarget = refreshedSig)
            }
            val rebuilt = RunConfig.create(
                mode = base.mode,
                points = base.points,
                region = base.region,
                path = base.path,
                macro = base.macro,
                periodNanos = base.periodNanos,
                contactDurationNanos = base.contactDurationNanos,
                humanizer = base.humanizer,
                backendPreference = base.backendPreference,
                pointPeriodsNanos = base.pointPeriodsNanos,
                pointPhasesNanos = base.pointPhasesNanos,
                perimeterStepPx = base.perimeterStepPx,
                repeatCount = base.repeatCount,
                steps = updatedSteps,
                smartStepsEnabled = base.smartStepsEnabled,
            )
            if (rebuilt is Result.Ok) {
                applyUpdatedSessionConfig(rebuilt.value, screen)
            }
            return
        }

        if (index !in base.points.indices) return
        val updatedPoints = base.points.toMutableList().apply { set(index, clamped) }
        val rebuilt = RunConfig.create(
            mode = base.mode,
            points = updatedPoints,
            region = base.region,
            path = base.path,
            macro = base.macro,
            periodNanos = base.periodNanos,
            contactDurationNanos = base.contactDurationNanos,
            humanizer = base.humanizer,
            backendPreference = base.backendPreference,
            pointPeriodsNanos = base.pointPeriodsNanos,
            pointPhasesNanos = base.pointPhasesNanos,
            perimeterStepPx = base.perimeterStepPx,
            repeatCount = base.repeatCount,
            steps = base.steps,
            smartStepsEnabled = base.smartStepsEnabled,
        )
        if (rebuilt is Result.Ok) {
            applyUpdatedSessionConfig(rebuilt.value, screen)
        }
    }

    private fun handleTargetTapped(index: Int) {
        if (runController.snapshotFlow.value.state == RunState.Running) return
        val cfg = sessionConfig ?: _armedConfigFlow.value ?: runController.currentArmedConfig() ?: return
        val markerPts = markerPointsFor(cfg)
        if (index !in markerPts.indices) return
        quickPopover.show(cfg, targetIndex = index)
    }

    private fun handlePopoverApplyConfig(updated: RunConfig) {
        val screen = sessionScreen ?: currentScreen(context)
        applyUpdatedSessionConfig(updated, screen)
    }

    private fun applyUpdatedSessionConfig(config: RunConfig, screen: Screen) {
        val state = runController.snapshotFlow.value.state
        if (state == RunState.Idle || state == RunState.Armed || state == RunState.Failed) {
            when (val armRes = runController.arm(config, screen, sessionProfileId)) {
                is Result.Err -> {
                    reportError(armRes.error)
                    return
                }
                is Result.Ok -> Unit
            }
        }
        sessionConfig = config
        sessionScreen = screen
        _armedConfigFlow.value = config
        val markerPts = markerPointsFor(config)
        hostView?.setTargetCount(markerPts.size)
        if (targetsVisible && markerPts.isNotEmpty()) {
            targetMarkerOverlay.show(markerPts)
        }
        if (_isPreviewShowingFlow.value) {
            previewOverlay.update(config)
        }
    }

    private fun markerPointsFor(config: RunConfig): List<Point> =
        if (config.mode == ClickMode.Steps) {
            config.steps.map { Point(it.x, it.y) }
        } else {
            config.points
        }

    private fun currentEditableConfig(screen: Screen): RunConfig? {
        sessionConfig?.let { return it }
        _armedConfigFlow.value?.let { return it }
        runController.currentArmedConfig()?.let { return it }
        val center = Point(screen.width / 2, screen.height / 2)
        return when (val res = RunConfig.create(mode = ClickMode.FreeRun, points = listOf(center), periodNanos = DEFAULT_PERIOD_NANOS)) {
            is Result.Ok -> res.value
            is Result.Err -> null
        }
    }

    private fun startObservers(host: OverlayHost) {
        observationJob?.cancel()
        observationJob = scope.launch {
            launch {
                runController.snapshotFlow.collect { snapshot ->
                    host.renderSnapshot(snapshot)
                    val isRunningOrStopping = snapshot.state == RunState.Running || snapshot.state == RunState.Stopping
                    targetMarkerOverlay.setRunningPassThrough(isRunningOrStopping)
                    if (snapshot.state == RunState.Running && visualCueEnabled) {
                        clickRippleOverlay.show()
                    } else {
                        clickRippleOverlay.hide()
                    }
                }
            }
            launch {
                cosmetics.activeThemeFlow.collect { theme ->
                    applyResolvedTokens(host)
                    host.applyTheme(theme)
                }
            }
            launch {
                settingsFlow
                    .map { it.overlayX to it.overlayY }
                    .distinctUntilChanged()
                    .collect { (targetX, targetY) ->
                        val params = hostLayoutParams ?: return@collect
                        val resolvedY = if (targetX == 0 && targetY == 0) defaultOverlayY() else targetY
                        if (params.x != targetX || params.y != resolvedY) {
                            params.x = targetX
                            params.y = resolvedY
                            clampParamsToVisibleFrame(params, host)
                            try {
                                windowManager.updateViewLayout(host, params)
                            } catch (_: IllegalArgumentException) {
                            } catch (_: RuntimeException) {
                            }
                        }
                    }
            }
            if (uiPreferencesStore != null) {
                launch {
                    uiPreferencesStore.prefsFlow.collect { prefs ->
                        visualCueEnabled = prefs.visualCueEnabled
                        runController.pulseRing.enabled = prefs.visualCueEnabled
                        currentThemeMode = prefs.themeMode
                        applyResolvedTokens(host)
                        if (!prefs.visualCueEnabled) {
                            clickRippleOverlay.hide()
                        } else if (runController.snapshotFlow.value.state == RunState.Running) {
                            clickRippleOverlay.show()
                        }
                    }
                }
            }
            launch {
                runController.snapshotFlow
                    .map { it.state }
                    .distinctUntilChanged()
                    .collect { state ->
                        if (state == RunState.Running) {
                            var lastContactCount = runController.snapshotFlow.value.contactCount
                            while (isActive && runController.snapshotFlow.value.state == RunState.Running) {
                                runController.refreshMetrics()
                                val snap = runController.snapshotFlow.value
                                if (visualCueEnabled &&
                                    snap.state == RunState.Running &&
                                    snap.contactCount > lastContactCount &&
                                    snap.measuredCps <= MAX_CUE_CPS
                                ) {
                                    triggerDispatchCue(snap.measuredCps)
                                }
                                lastContactCount = snap.contactCount
                                delay(METRICS_POLL_MS)
                            }
                        }
                    }
            }
        }
    }

    private fun applyResolvedTokens(host: OverlayHost?) {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val systemDark = nightMask == Configuration.UI_MODE_NIGHT_YES
        val paletteId = cosmetics.activeThemeFlow.value.palette.id
        val tokens = KlickerOverlayTokens.resolve(
            themeMode = currentThemeMode,
            systemDark = systemDark,
            accentPaletteId = paletteId,
        )
        host?.applyOverlayTokens(tokens)
        previewOverlay.applyOverlayTokens(tokens)
        targetMarkerOverlay.applyOverlayTokens(tokens)
        quickPopover.applyOverlayTokens(tokens)
        clickRippleOverlay.applyOverlayTokens(tokens)
    }

    private fun defaultOverlayY(): Int {
        val density = context.resources.displayMetrics.density
        val statusBarHeightPx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
        } else {
            (DEFAULT_STATUS_BAR_DP * density).toInt()
        }
        val baseStatusPx = if (statusBarHeightPx > 0) statusBarHeightPx else (DEFAULT_STATUS_BAR_DP * density).toInt()
        return baseStatusPx + (16 * density).toInt()
    }

    private fun clampAndSnapToEdge(params: WindowManager.LayoutParams, view: OverlayHost) {
        val bounds = visibleFrameBounds(view)
        params.x = params.x.coerceIn(bounds.minX, bounds.maxX)
        params.y = params.y.coerceIn(bounds.minY, bounds.maxY)
        val snapThresholdPx = (EDGE_SNAP_DP * context.resources.displayMetrics.density).toInt()
        when {
            params.x - bounds.minX <= snapThresholdPx -> params.x = bounds.minX
            bounds.maxX - params.x <= snapThresholdPx -> params.x = bounds.maxX
        }
    }

    private fun clampParamsToVisibleFrame(params: WindowManager.LayoutParams, view: OverlayHost) {
        val bounds = visibleFrameBounds(view)
        params.x = params.x.coerceIn(bounds.minX, bounds.maxX)
        params.y = params.y.coerceIn(bounds.minY, bounds.maxY)
    }

    private fun visibleFrameBounds(view: OverlayHost): FrameBounds {
        val density = context.resources.displayMetrics.density
        val viewWidth = if (view.width > 0) view.width else (DEFAULT_OVERLAY_WIDTH_DP * density).toInt()
        val viewHeight = if (view.height > 0) view.height else (DEFAULT_OVERLAY_HEIGHT_DP * density).toInt()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
            val minX = insets.left
            val minY = insets.top
            val usableRight = bounds.width() - insets.right
            val usableBottom = bounds.height() - insets.bottom
            return FrameBounds(
                minX = minX,
                minY = minY,
                maxX = maxOf(minX, usableRight - viewWidth),
                maxY = maxOf(minY, usableBottom - viewHeight),
            )
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(dm)
        return FrameBounds(
            minX = 0,
            minY = 0,
            maxX = maxOf(0, dm.widthPixels - viewWidth),
            maxY = maxOf(0, dm.heightPixels - viewHeight),
        )
    }

    private fun reportError(error: McError) {
        eventRing.recordError(TAG, error::class.simpleName ?: "overlay_error")
        onError(error)
    }

    private data class FrameBounds(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int)

    public companion object {
        private const val TAG = "OverlayController"
        private const val EMERGENCY_REASON_OVERLAY = "overlay_emergency"
        private const val MAX_CUE_CPS = 20.0
        private const val METRICS_POLL_MS = 200L
        private const val DEFAULT_OVERLAY_WIDTH_DP = 52
        private const val DEFAULT_OVERLAY_HEIGHT_DP = 360
        private const val EDGE_SNAP_DP = 16
        private const val ADD_TARGET_OFFSET_DP = 36
        private const val ADD_CASCADE_STEP_DP = 24
        private const val ADD_CASCADE_MOD = 4
        private const val DEFAULT_STATUS_BAR_DP = 24
        private const val DEFAULT_PERIOD_NANOS = 50_000_000L
        private const val DEFAULT_STEP_WAIT_NANOS = 500_000_000L
        private const val DEFAULT_STEP_HOLD_NANOS = 10_000_000L

        /**
         * Resolves the current device display dimensions as a validated [Screen].
         */
        public fun currentScreen(context: Context): Screen {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val width: Int
            val height: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bounds = wm.currentWindowMetrics.bounds
                width = bounds.width()
                height = bounds.height()
            } else {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(dm)
                width = dm.widthPixels
                height = dm.heightPixels
            }
            return when (val created = Screen.create(width.toLong(), height.toLong())) {
                is Result.Ok -> created.value
                is Result.Err -> (Screen.create(1080L, 1920L) as Result.Ok).value
            }
        }
    }
}
