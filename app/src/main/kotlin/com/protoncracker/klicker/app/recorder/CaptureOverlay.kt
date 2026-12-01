package com.protoncracker.klicker.app.recorder

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.diagnostics.EventRing
import com.protoncracker.klicker.app.permissions.PermissionCoordinator
import com.protoncracker.klicker.app.ui.theme.KlickerOverlayTokens
import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.ErrRecord
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages the `SYSTEM_ALERT_WINDOW` capture overlay and floating control bar.
 *
 * Uses `FLAG_SEND_MOTION_EVENTS` on API 34+ when permitted, falling back to a touch-consuming
 * capture surface on API 29-33 or when passthrough flag attachment is refused.
 */
public class CaptureOverlay(
    private val context: Context,
    private val permissions: PermissionCoordinator,
    private val recorder: Recorder = Recorder(),
    private val eventRing: EventRing? = null,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val _isShowingFlow = MutableStateFlow(false)
    private val _isPassthroughFlow = MutableStateFlow(false)
    private val _capturedCountFlow = MutableStateFlow(0)

    /** Whether the capture overlay and its floating controls are currently displayed. */
    public val isShowingFlow: StateFlow<Boolean> = _isShowingFlow.asStateFlow()

    /** Whether touches currently pass through to the underlying app (`true` on supported API 34+ surfaces). */
    public val isPassthroughFlow: StateFlow<Boolean> = _isPassthroughFlow.asStateFlow()

    /** Live count of captured contacts during the active recording session. */
    public val capturedCountFlow: StateFlow<Int> = _capturedCountFlow.asStateFlow()

    private var captureSurfaceView: CaptureSurfaceView? = null
    private var controlBarView: LinearLayout? = null
    private var statusTextView: TextView? = null
    private var counterTextView: TextView? = null
    private var activeMacroId: String = ""
    private var activeMacroName: String = ""
    private var captureStartUptimeMs: Long = 0L
    private var activeCallback: ((Result<Macro, McError>) -> Unit)? = null
    private var overlayTokens: KlickerOverlayTokens = resolveSystemTokens()

    /**
     * Updates the [KlickerOverlayTokens] used by the capture control bar.
     *
     * Inputs: [tokens] resolved ARGB overlay tokens.
     * Returns: nothing.
     * Errors: none.
     * Side effects: stores [tokens] for the active or next capture session.
     * Invariants: `surfaceArgb` keeps `0xFA` (>= 98%) opacity over underlying apps.
     * Ownership/lifetime: [tokens] is immutable.
     */
    public fun applyOverlayTokens(tokens: KlickerOverlayTokens) {
        overlayTokens = tokens
    }

    private fun resolveSystemTokens(): KlickerOverlayTokens {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val systemDark = nightMask == Configuration.UI_MODE_NIGHT_YES
        return KlickerOverlayTokens.resolve(
            themeMode = ThemeMode.System,
            systemDark = systemDark,
        )
    }

    /**
     * Displays the capture overlay and starts recording contacts into [recorder].
     *
     * Inputs:
     * - [macroId]: validated identifier for the resulting [Macro].
     * - [macroName]: display name for the resulting [Macro].
     * - [onFinished]: callback invoked once when capture finishes, hits limit, or is cancelled.
     * Returns: `Result.Ok(Unit)` if capture started and overlay attached, or `Result.Err(McError)`.
     * Errors:
     * - [ErrPermission.OverlayMissing] if `SYSTEM_ALERT_WINDOW` is not granted or attachment fails.
     * - [ErrConfig] if screen dimensions cannot be resolved cleanly.
     * Side effects: attaches capture surface and control bar to [WindowManager]; starts [recorder].
     * Invariants: replaces any prior active capture cleanly before attaching new views.
     * Ownership/lifetime: overlay views are owned until [stopAndHide] or completion.
     */
    public fun startCapture(
        macroId: String,
        macroName: String,
        onFinished: (Result<Macro, McError>) -> Unit,
    ): Result<Unit, McError> {
        if (!permissions.canDrawOverlays()) {
            eventRing?.recordWarn(TAG, "overlay_missing")
            return Result.Err(ErrPermission.OverlayMissing)
        }
        val screen = when (val resolved = resolveScreen()) {
            is Result.Err -> return resolved
            is Result.Ok -> resolved.value
        }

        if (_isShowingFlow.value) {
            stopAndHide()
        }

        activeMacroId = macroId
        activeMacroName = macroName
        activeCallback = onFinished

        val nowUptimeMs = SystemClock.uptimeMillis()
        captureStartUptimeMs = nowUptimeMs
        val startNanos = nowUptimeMs * NANOS_PER_MILLI
        when (val startRes = recorder.start(screen, startNanos)) {
            is Result.Err -> return startRes
            is Result.Ok -> Unit
        }
        _capturedCountFlow.value = 0

        if (Looper.myLooper() == Looper.getMainLooper()) {
            return attachOverlayViews()
        }

        var attachResult: Result<Unit, McError> = Result.Ok(Unit)
        val latch = java.util.concurrent.CountDownLatch(1)
        mainHandler.post {
            try {
                attachResult = attachOverlayViews()
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            recorder.cancel()
            return Result.Err(ErrRecord.Aborted)
        }
        return attachResult
    }

    /**
     * Stops any active capture without saving and detaches all capture overlay windows.
     *
     * Inputs: none.
     * Returns: nothing.
     * Errors: none.
     * Side effects: cancels [recorder], clears flows, and removes views from [WindowManager].
     * Invariants: safe and idempotent when already hidden.
     * Ownership/lifetime: releases all view references held by this instance.
     */
    public fun stopAndHide() {
        val cb = activeCallback
        activeCallback = null
        recorder.cancel()
        if (cb != null) {
            cb(Result.Err(ErrRecord.Aborted))
        }
        detachViewsSafely()
    }

    private fun attachOverlayViews(): Result<Unit, McError> {
        val surface = CaptureSurfaceView(context)
        var passthroughEnabled = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val passthroughParams = createSurfaceLayoutParams(passthrough = true)
            try {
                windowManager.addView(surface, passthroughParams)
                passthroughEnabled = true
            } catch (_: SecurityException) {
                passthroughEnabled = false
            } catch (_: IllegalArgumentException) {
                passthroughEnabled = false
            } catch (_: UnsupportedOperationException) {
                passthroughEnabled = false
            } catch (_: WindowManager.BadTokenException) {
                recorder.cancel()
                activeCallback = null
                return Result.Err(ErrPermission.OverlayMissing)
            }
        }

        if (!passthroughEnabled) {
            val blockingParams = createSurfaceLayoutParams(passthrough = false)
            try {
                windowManager.addView(surface, blockingParams)
            } catch (_: RuntimeException) {
                recorder.cancel()
                activeCallback = null
                return Result.Err(ErrPermission.OverlayMissing)
            }
        }

        val controlBar = buildControlBar(passthroughEnabled)
        val barParams = createControlBarLayoutParams()
        try {
            windowManager.addView(controlBar, barParams)
        } catch (_: RuntimeException) {
            try {
                windowManager.removeViewImmediate(surface)
            } catch (_: RuntimeException) {
            }
            recorder.cancel()
            activeCallback = null
            return Result.Err(ErrPermission.OverlayMissing)
        }

        captureSurfaceView = surface
        controlBarView = controlBar
        _isPassthroughFlow.value = passthroughEnabled
        _isShowingFlow.value = true
        eventRing?.recordInfo(TAG, if (passthroughEnabled) "capture_passthrough" else "capture_blocking")
        return Result.Ok(Unit)
    }

    private fun createSurfaceLayoutParams(passthrough: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (passthrough && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            flags = flags or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
    }

    private fun createControlBarLayoutParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(48)
        }
    }

    private fun buildControlBar(passthrough: Boolean): LinearLayout {
        val tokens = overlayTokens
        val modeColor = if (passthrough) tokens.capturePassthroughArgb else tokens.captureConsumingArgb
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(tokens.surfaceArgb)
                setStroke(dp(1), modeColor)
            }
            elevation = dp(8).toFloat()
        }

        val statusView = TextView(context).apply {
            text = context.getString(
                if (passthrough) {
                    R.string.overlay_passthrough_on
                } else {
                    R.string.overlay_passthrough_fallback
                },
            )
            setTextColor(modeColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        statusTextView = statusView
        container.addView(statusView)

        val counterView = TextView(context).apply {
            text = context.getString(R.string.capture_counter_fmt, 0, 0.0)
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
            setTextColor(tokens.onSurfaceArgb)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(4), 0, dp(8))
        }
        counterTextView = counterView
        container.addView(counterView)

        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val minTargetPx = dp(48)
        val saveButton = Button(context).apply {
            val label = context.getString(R.string.capture_stop_save)
            text = label
            contentDescription = label
            minimumHeight = minTargetPx
            minimumWidth = minTargetPx
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(tokens.onControlArgb)
            background = pillButtonDrawable(fillColor = tokens.controlArgb, strokeColor = tokens.activeArgb)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { finishCapture(save = true) }
        }
        actionsRow.addView(saveButton)

        val spacer = View(context)
        actionsRow.addView(spacer, LinearLayout.LayoutParams(dp(8), 1))

        val cancelButton = Button(context).apply {
            val label = context.getString(R.string.capture_cancel)
            text = label
            contentDescription = label
            minimumHeight = minTargetPx
            minimumWidth = minTargetPx
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(tokens.onControlArgb)
            background = pillButtonDrawable(fillColor = tokens.controlArgb, strokeColor = tokens.borderArgb)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { finishCapture(save = false) }
        }
        actionsRow.addView(cancelButton)

        container.addView(actionsRow)
        return container
    }

    private fun pillButtonDrawable(fillColor: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }

    private fun finishCapture(save: Boolean) {
        val cb = activeCallback
        activeCallback = null
        val result: Result<Macro, McError> = if (save) {
            recorder.stop(activeMacroId, activeMacroName)
        } else {
            recorder.cancel()
            Result.Err(ErrRecord.Aborted)
        }
        detachViewsSafely()
        if (cb != null) {
            cb(result)
        }
    }

    private fun detachViewsSafely() {
        val detachAction = Runnable {
            val bar = controlBarView
            val surface = captureSurfaceView
            controlBarView = null
            captureSurfaceView = null
            statusTextView = null
            counterTextView = null
            if (bar != null) {
                try {
                    windowManager.removeViewImmediate(bar)
                } catch (_: RuntimeException) {
                }
            }
            if (surface != null) {
                try {
                    windowManager.removeViewImmediate(surface)
                } catch (_: RuntimeException) {
                }
            }
            _isPassthroughFlow.value = false
            _isShowingFlow.value = false
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            detachAction.run()
        } else {
            mainHandler.post(detachAction)
        }
    }

    private fun resolveScreen(): Result<Screen, McError> {
        val width: Int
        val height: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            width = bounds.width()
            height = bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            width = metrics.widthPixels
            height = metrics.heightPixels
        }
        return Screen.create(width.toLong(), height.toLong())
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private inner class CaptureSurfaceView(context: Context) : View(context) {
        init {
            val surface = overlayTokens.surfaceArgb
            setBackgroundColor(Color.argb(SURFACE_SCRIM_ALPHA, Color.red(surface), Color.green(surface), Color.blue(surface)))
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!recorder.isRecording) return false
            val eventNanos = event.eventTime * NANOS_PER_MILLI
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_POINTER_DOWN,
                -> {
                    recorder.onTouchDown(event.rawX, event.rawY, eventNanos)
                }
                MotionEvent.ACTION_MOVE -> {
                    recorder.onTouchMove(event.rawX, event.rawY, eventNanos)
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_POINTER_UP,
                MotionEvent.ACTION_CANCEL,
                -> {
                    val upResult = recorder.onTouchUp(event.rawX, event.rawY, eventNanos)
                    updateCount()
                    if (upResult is Result.Err && upResult.error is ErrRecord.LimitReached) {
                        finishCapture(save = true)
                    }
                    return true
                }
                MotionEvent.ACTION_OUTSIDE -> {
                    recorder.onTouchDown(event.rawX, event.rawY, eventNanos)
                    val upResult = recorder.onTouchUp(event.rawX, event.rawY, eventNanos)
                    updateCount()
                    if (upResult is Result.Err && upResult.error is ErrRecord.LimitReached) {
                        finishCapture(save = true)
                    }
                    return true
                }
            }
            updateCount()
            if (recorder.limitReached) {
                finishCapture(save = true)
            }
            return true
        }

        private fun updateCount() {
            val count = recorder.contactCount
            val elapsedSec = ((SystemClock.uptimeMillis() - captureStartUptimeMs).coerceAtLeast(0L)) / 1000.0
            if (_capturedCountFlow.value != count) {
                _capturedCountFlow.value = count
            }
            counterTextView?.text = context.getString(R.string.capture_counter_fmt, count, elapsedSec)
        }
    }

    private companion object {
        private const val TAG = "CaptureOverlay"
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val SURFACE_SCRIM_ALPHA = 13
    }
}
