package com.protoncracker.klicker.app.ui

import android.content.Context
import androidx.compose.runtime.Immutable
import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.store.JsonValue
import com.protoncracker.klicker.store.JvmStoreFileSystem
import com.protoncracker.klicker.store.MiniJson
import com.protoncracker.klicker.store.StoreFile
import com.protoncracker.klicker.store.StoreFileSystem
import com.protoncracker.klicker.store.StoreKind
import com.protoncracker.klicker.store.TempHandle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Hardware panic-stop key triggers; defaults enable all three and at least one must remain enabled. */
@Immutable
public data class PanicKeysConfig(
    public val powerScreenOff: Boolean = true,
    public val volumeUp: Boolean = true,
    public val volumeDown: Boolean = true,
) {
    public val enabledCount: Int
        get() = (if (powerScreenOff) 1 else 0) + (if (volumeUp) 1 else 0) + (if (volumeDown) 1 else 0)

    public val hasAny: Boolean
        get() = powerScreenOff || volumeUp || volumeDown
}

/** Persisted UI and safety preferences stored atomically in `ui_prefs.klck`. */
@Immutable
public data class UiPreferences(
    public val themeMode: ThemeMode = ThemeMode.System,
    public val visualCueEnabled: Boolean = true,
    public val hapticCueEnabled: Boolean = false,
    public val panicKeys: PanicKeysConfig = PanicKeysConfig(),
)

/** Atomic KLCK1 store for [UiPreferences] backed by `ui_prefs.klck` (`.tmp -> fsync -> atomicReplace -> fsyncDir`). */
public class UiPreferencesStore(
    private val fs: StoreFileSystem,
    private val ioExecutor: Executor? = null,
) {
    private val lock = ReentrantLock()
    private val _prefsFlow = MutableStateFlow(loadInitial())

    public val prefsFlow: StateFlow<UiPreferences> = _prefsFlow.asStateFlow()

    /** Reloads [UiPreferences] from disk and updates [prefsFlow] on success. */
    public fun reload(): Result<UiPreferences, McError> = lock.withLock {
        val loaded = readInternal()
        if (loaded is Result.Ok) {
            _prefsFlow.value = loaded.value
        }
        loaded
    }

    /** Atomically writes [prefs] to `ui_prefs.klck` and updates [prefsFlow]. Rejects empty panic keys. */
    public fun update(prefs: UiPreferences): Result<Unit, McError> {
        if (!prefs.panicKeys.hasAny) {
            return Result.Err(ErrConfig.EmptyPointSet(required = 1, actual = 0))
        }
        return applyChange { prefs }
    }

    public fun setThemeMode(mode: ThemeMode): Result<Unit, McError> =
        applyChange { it.copy(themeMode = mode) }

    public fun setVisualCueEnabled(enabled: Boolean): Result<Unit, McError> =
        applyChange { it.copy(visualCueEnabled = enabled) }

    public fun setHapticCueEnabled(enabled: Boolean): Result<Unit, McError> =
        applyChange { it.copy(hapticCueEnabled = enabled) }

    /** Persists hardware panic-stop triggers; rejects disabling all triggers so at least one stays active. */
    public fun setPanicKeys(panicKeys: PanicKeysConfig): Result<Unit, McError> {
        if (!panicKeys.hasAny) {
            return Result.Err(ErrConfig.EmptyPointSet(required = 1, actual = 0))
        }
        return applyChange { it.copy(panicKeys = panicKeys) }
    }

    /** Cycles [ThemeMode] in order: System -> Dark -> Dim -> Light -> System. */
    public fun cycleThemeMode(): Result<Unit, McError> =
        applyChange { current ->
            val nextMode = when (current.themeMode) {
                ThemeMode.System -> ThemeMode.Dark
                ThemeMode.Dark -> ThemeMode.Dim
                ThemeMode.Dim -> ThemeMode.Light
                ThemeMode.Light -> ThemeMode.System
            }
            current.copy(themeMode = nextMode)
        }

    internal fun flushForTest() {
        val exec = ioExecutor ?: return
        val latch = CountDownLatch(1)
        exec.execute { latch.countDown() }
        latch.await()
    }

    private inline fun applyChange(transform: (UiPreferences) -> UiPreferences): Result<Unit, McError> {
        val exec = ioExecutor
        if (exec == null) {
            return lock.withLock {
                val current = when (val loaded = readInternal()) {
                    is Result.Err -> return loaded
                    is Result.Ok -> loaded.value
                }
                writeInternal(transform(current))
            }
        }
        val next = lock.withLock {
            val updated = transform(_prefsFlow.value)
            _prefsFlow.value = updated
            updated
        }
        exec.execute {
            lock.withLock {
                writeInternal(next, updateFlow = false)
            }
        }
        return Result.Ok(Unit)
    }

    private fun loadInitial(): UiPreferences =
        (readInternal() as? Result.Ok)?.value ?: UiPreferences()

    private fun readInternal(): Result<UiPreferences, McError> {
        val bytes = when (val raw = fs.readBytes(FILE_NAME)) {
            is Result.Err -> return raw
            is Result.Ok -> raw.value
        } ?: return Result.Ok(UiPreferences())

        val frame = when (val parsed = StoreFile.parse(bytes, kind = StoreKind.Settings, fileName = FILE_NAME)) {
            is Result.Err -> return parsed
            is Result.Ok -> parsed.value
        }
        return decodeJson(frame.body)
    }

    private fun writeInternal(prefs: UiPreferences, updateFlow: Boolean = true): Result<Unit, McError> {
        val jsonText = buildString {
            append('{')
            append('"').append(KEY_HAPTIC_CUE).append("\":").append(prefs.hapticCueEnabled).append(',')
            append('"').append(KEY_PANIC_POWER).append("\":").append(prefs.panicKeys.powerScreenOff).append(',')
            append('"').append(KEY_PANIC_VOL_DOWN).append("\":").append(prefs.panicKeys.volumeDown).append(',')
            append('"').append(KEY_PANIC_VOL_UP).append("\":").append(prefs.panicKeys.volumeUp).append(',')
            append('"').append(KEY_THEME_MODE).append("\":\"").append(prefs.themeMode.name).append("\",")
            append('"').append(KEY_VISUAL_CUE).append("\":").append(prefs.visualCueEnabled)
            append('}')
        }
        val parsedJson = when (val parsed = MiniJson.parse(jsonText, maxDepth = 8, fileName = FILE_NAME)) {
            is Result.Err -> return parsed
            is Result.Ok -> parsed.value
        }
        val encoded = when (val frame = StoreFile.encode(StoreKind.Settings, parsedJson, formatVersion = 1)) {
            is Result.Err -> return frame
            is Result.Ok -> frame.value
        }

        var handle: TempHandle? = null
        var closed = false
        var committed = false
        try {
            handle = when (val created = fs.createTemp(TEMP_FILE_NAME)) {
                is Result.Err -> return created
                is Result.Ok -> created.value
            }
            when (val wrote = fs.writeTemp(handle, encoded)) {
                is Result.Err -> return wrote
                is Result.Ok -> Unit
            }
            when (val synced = fs.fsyncTemp(handle)) {
                is Result.Err -> return synced
                is Result.Ok -> Unit
            }
            when (val closing = fs.closeTemp(handle)) {
                is Result.Err -> return closing
                is Result.Ok -> closed = true
            }
            when (val replaced = fs.atomicReplace(TEMP_FILE_NAME, FILE_NAME)) {
                is Result.Err -> return replaced
                is Result.Ok -> {
                    committed = true
                    if (updateFlow) {
                        _prefsFlow.value = prefs
                    }
                }
            }
            return when (fs.fsyncDir("")) {
                is Result.Err -> Result.Err(ErrStore.UncertainDurability(FILE_NAME, "fsync_dir"))
                is Result.Ok -> Result.Ok(Unit)
            }
        } finally {
            if (handle != null && !closed) {
                fs.closeTemp(handle)
            }
            if (!committed) {
                fs.deleteIfExists(TEMP_FILE_NAME)
            }
        }
    }

    private fun decodeJson(value: JsonValue): Result<UiPreferences, McError> {
        val obj = value as? JsonValue.ObjectValue ?: return Result.Err(ErrStore.BadJson(FILE_NAME, 0))
        val map = obj.values
        val modeRaw = when (val node = map[KEY_THEME_MODE]) {
            null -> ThemeMode.System.name
            is JsonValue.StringValue -> node.value
            else -> return Result.Err(ErrStore.BadJson(FILE_NAME, 0))
        }
        val themeMode = ThemeMode.entries.firstOrNull { it.name == modeRaw }
            ?: return Result.Err(ErrStore.BadJson(FILE_NAME, 0))

        val visualCue = when (val node = map[KEY_VISUAL_CUE]) {
            null -> true
            is JsonValue.BooleanValue -> node.value
            else -> return Result.Err(ErrStore.BadJson(FILE_NAME, 0))
        }
        val hapticCue = when (val node = map[KEY_HAPTIC_CUE]) {
            null -> false
            is JsonValue.BooleanValue -> node.value
            else -> return Result.Err(ErrStore.BadJson(FILE_NAME, 0))
        }
        val panicPower = when (val node = map[KEY_PANIC_POWER]) {
            null -> true
            is JsonValue.BooleanValue -> node.value
            else -> return Result.Err(ErrStore.BadJson(FILE_NAME, 0))
        }
        val panicVolUp = when (val node = map[KEY_PANIC_VOL_UP]) {
            null -> true
            is JsonValue.BooleanValue -> node.value
            else -> return Result.Err(ErrStore.BadJson(FILE_NAME, 0))
        }
        val panicVolDown = when (val node = map[KEY_PANIC_VOL_DOWN]) {
            null -> true
            is JsonValue.BooleanValue -> node.value
            else -> return Result.Err(ErrStore.BadJson(FILE_NAME, 0))
        }
        val panicKeys = PanicKeysConfig(
            powerScreenOff = panicPower,
            volumeUp = panicVolUp,
            volumeDown = panicVolDown,
        )
        if (!panicKeys.hasAny) {
            return Result.Err(ErrStore.BadJson(FILE_NAME, 0))
        }
        return Result.Ok(
            UiPreferences(
                themeMode = themeMode,
                visualCueEnabled = visualCue,
                hapticCueEnabled = hapticCue,
                panicKeys = panicKeys,
            ),
        )
    }

    public companion object {
        public const val FILE_NAME: String = "ui_prefs.klck"
        public const val TEMP_FILE_NAME: String = "ui_prefs.klck.tmp"

        private const val KEY_THEME_MODE: String = "themeMode"
        private const val KEY_VISUAL_CUE: String = "visualCueEnabled"
        private const val KEY_HAPTIC_CUE: String = "hapticCueEnabled"
        private const val KEY_PANIC_POWER: String = "panicPowerScreenOff"
        private const val KEY_PANIC_VOL_UP: String = "panicVolumeUp"
        private const val KEY_PANIC_VOL_DOWN: String = "panicVolumeDown"

        /** Creates a [UiPreferencesStore] rooted in Android's app-private `filesDir`. */
        public fun fromContext(context: Context): UiPreferencesStore {
            val ioExec = Executors.newSingleThreadExecutor { r ->
                Thread(r, "klicker-ui-prefs-io").apply { isDaemon = true }
            }
            return UiPreferencesStore(
                fs = JvmStoreFileSystem((context.applicationContext ?: context).filesDir.toPath()),
                ioExecutor = ioExec,
            )
        }
    }
}
