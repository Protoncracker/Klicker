package com.protoncracker.klicker.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.ui.theme.KlickerOverlayTokens
import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import java.util.concurrent.CountDownLatch

/**
 * Owns one `48dp x 48dp` `TYPE_APPLICATION_OVERLAY` window per session target, centred on the
 * target's absolute screen pixel.
 *
 * Pass-through invariant: while [setRunningPassThrough] is `true`, every marker window carries
 * `FLAG_NOT_TOUCHABLE`, so injected contacts landing on a reticle reach the app beneath instead
 * of Klicker's own view. Callers MUST enable pass-through synchronously before `RunController.start()`.
 *
 * Threading: all window mutations happen on the main thread; public entry points marshal there.
 * Ownership: windows live until [hide]; listeners only retain primitive indices.
 */
public class TargetMarkerOverlay(
    private val context: Context,
    private val onTargetMoved: (index: Int, x: Int, y: Int) -> Unit,
    private val onTargetTapped: (index: Int) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density
    private val markers = ArrayList<MarkerView>(INITIAL_CAPACITY)
    private var tokens: KlickerOverlayTokens = KlickerOverlayTokens.resolve(
        themeMode = ThemeMode.System,
        systemDark = true,
    )

    @Volatile
    private var passThrough: Boolean = false

    /** `true` while at least one marker window is attached. Main-thread confined. */
    public val isShowing: Boolean
        get() = markers.isNotEmpty()

    /**
     * Attaches or re-positions one reticle per entry of [points] (index `0` renders label `1`).
     *
     * Inputs: [points] absolute screen pixels; empty list detaches every marker.
     * Returns: `Result.Ok(Unit)`, or `Result.Err(ErrPermission.OverlayMissing)` when [WindowManager] rejects a window.
     * Errors: [ErrPermission.OverlayMissing] — already-attached markers are rolled back on failure.
     * Side effects: adds/updates/removes marker windows; O(N) in the number of targets.
     * Invariants: newly added windows inherit the current pass-through state.
     */
    public fun show(points: List<Point>): Result<Unit, McError> = onMain { showOnMain(points) }

    /**
     * Detaches every marker window. Idempotent.
     *
     * Side effects: removes windows from [WindowManager]; never throws.
     */
    public fun hide() {
        onMain {
            for (i in markers.indices) removeSafely(markers[i])
            markers.clear()
            Result.Ok(Unit)
        }
    }

    /**
     * Toggles `FLAG_NOT_TOUCHABLE` on every marker window synchronously (blocking when called off-main).
     *
     * Inputs: [enabled] `true` while a run is Running/Stopping, `false` when editable.
     * Returns: nothing.
     * Errors: none; detached windows are ignored.
     * Side effects: `updateViewLayout` per marker; aborts any in-flight drag.
     * Invariants: when this returns with `enabled == true`, no marker can receive touches.
     */
    public fun setRunningPassThrough(enabled: Boolean) {
        passThrough = enabled
        onMain {
            for (i in markers.indices) {
                val marker = markers[i]
                marker.cancelDrag()
                applyTouchFlag(marker.params, enabled)
                marker.setRunningLook(enabled)
                try {
                    windowManager.updateViewLayout(marker, marker.params)
                } catch (_: RuntimeException) {
                }
            }
            Result.Ok(Unit)
        }
    }

    /** Applies resolved [KlickerOverlayTokens] to every reticle. Presentation-only. */
    public fun applyOverlayTokens(newTokens: KlickerOverlayTokens) {
        tokens = newTokens
        onMain {
            for (i in markers.indices) markers[i].applyTokens(newTokens)
            Result.Ok(Unit)
        }
    }

    private fun showOnMain(points: List<Point>): Result<Unit, McError> {
        while (markers.size > points.size) {
            removeSafely(markers.removeAt(markers.size - 1))
        }
        val half = sizePx() / 2
        for (i in points.indices) {
            val pt = points[i]
            val targetX = pt.x - half
            val targetY = pt.y - half
            if (i < markers.size) {
                val marker = markers[i]
                if (!marker.isDragging && (marker.params.x != targetX || marker.params.y != targetY)) {
                    marker.params.x = targetX
                    marker.params.y = targetY
                    try {
                        windowManager.updateViewLayout(marker, marker.params)
                    } catch (_: RuntimeException) {
                    }
                }
                continue
            }
            val marker = MarkerView(context, i, buildParams(targetX, targetY))
            marker.applyTokens(tokens)
            marker.setRunningLook(passThrough)
            try {
                windowManager.addView(marker, marker.params)
            } catch (_: RuntimeException) {
                for (j in markers.indices) removeSafely(markers[j])
                markers.clear()
                return Result.Err(ErrPermission.OverlayMissing)
            }
            markers.add(marker)
        }
        return Result.Ok(Unit)
    }

    private fun buildParams(x: Int, y: Int): WindowManager.LayoutParams {
        val size = sizePx()
        return WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            applyTouchFlag(this, passThrough)
        }
    }

    private fun applyTouchFlag(params: WindowManager.LayoutParams, notTouchable: Boolean) {
        params.flags = if (notTouchable) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        // Android 12+ InputDispatcher drops cross-app touches passing through FLAG_NOT_TOUCHABLE
        // overlays whose combined opacity exceeds maximumObscuringOpacityForTouch (typically 0.8f).
        params.alpha = if (notTouchable) safeStackedPassThroughAlpha(context) else 1.0f
    }

    private fun removeSafely(view: View) {
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: RuntimeException) {
        }
    }

    private fun sizePx(): Int = (MARKER_SIZE_DP * density).toInt()

    private inline fun onMain(crossinline block: () -> Result<Unit, McError>): Result<Unit, McError> {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var result: Result<Unit, McError> = Result.Ok(Unit)
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                result = block()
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

    /** Single reticle window. All drawing state is preallocated; `onDraw` allocates nothing. */
    private inner class MarkerView(
        context: Context,
        private val index: Int,
        val params: WindowManager.LayoutParams,
    ) : View(context) {
        private val label: String = (index + 1).toString()
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fontFeatureSettings = "tnum"
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, context.resources.displayMetrics)
        }
        private var ringArgb: Int = 0
        private var running: Boolean = false
        private var downRawX = 0f
        private var downRawY = 0f
        private var downParamX = 0
        private var downParamY = 0
        var isDragging: Boolean = false
            private set
        private var tracking = false

        init {
            contentDescription = context.getString(R.string.target_popover_edit_title_fmt, index + 1)
            isClickable = true
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        fun applyTokens(t: KlickerOverlayTokens) {
            ringArgb = t.targetReticleArgb
            haloPaint.color = OUTER_RIM_ARGB
            ringPaint.color = ringArgb
            tickPaint.color = ringArgb
            updateDiscColor()
            invalidate()
        }

        fun setRunningLook(isRunning: Boolean) {
            running = isRunning
            isClickable = !isRunning
            updateDiscColor()
            invalidate()
        }

        fun cancelDrag() {
            tracking = false
            isDragging = false
        }

        private fun updateDiscColor() {
            val discAlpha = if (running) DISC_ALPHA_RUNNING else DISC_ALPHA_IDLE
            val textAlpha = if (running) TEXT_ALPHA_RUNNING else TEXT_ALPHA_IDLE
            val ringAlpha = if (running) RING_ALPHA_RUNNING else RING_ALPHA_IDLE
            discPaint.color = FROSTED_DISC_RGB or (discAlpha shl ALPHA_SHIFT)
            textPaint.color = NUMERAL_INK_RGB or (textAlpha shl ALPHA_SHIFT)
            ringPaint.color = (ringArgb and RGB_MASK) or (ringAlpha shl ALPHA_SHIFT)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val scopeRadius = SCOPE_DIAMETER_DP * density * 0.5f
            val ringStroke = RING_STROKE_DP * density
            val ringRadius = scopeRadius - ringStroke * 0.5f

            // Translucent frosted disc: lets game content show through while keeping numeral razor-sharp.
            canvas.drawCircle(cx, cy, ringRadius - ringStroke * 0.4f, discPaint)

            // Crisp 1dp outer rim for contrast on pure-white backgrounds + vibrant accent ring.
            haloPaint.strokeWidth = ringStroke + HALO_EXTRA_DP * density
            canvas.drawCircle(cx, cy, ringRadius, haloPaint)
            ringPaint.strokeWidth = ringStroke
            canvas.drawCircle(cx, cy, ringRadius, ringPaint)

            val baseline = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(label, cx, baseline, textPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (passThrough || running) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    tracking = true
                    isDragging = false
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downParamX = params.x
                    downParamY = params.y
                    isPressed = true
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking) return false
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!isDragging && (dx * dx + dy * dy) > touchSlop.toFloat() * touchSlop) {
                        isDragging = true
                        isPressed = false
                    }
                    if (isDragging) {
                        params.x = downParamX + dx.toInt()
                        params.y = downParamY + dy.toInt()
                        try {
                            windowManager.updateViewLayout(this, params)
                        } catch (_: RuntimeException) {
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!tracking) return false
                    tracking = false
                    isPressed = false
                    val half = width / 2
                    if (isDragging) {
                        isDragging = false
                        onTargetMoved(index, params.x + half, params.y + half)
                    } else {
                        performClick()
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = isDragging
                    cancelDrag()
                    isPressed = false
                    if (wasDragging) onTargetMoved(index, params.x + width / 2, params.y + height / 2)
                    return true
                }
            }
            return false
        }

        override fun performClick(): Boolean {
            super.performClick()
            if (!passThrough && !running) onTargetTapped(index)
            return true
        }
    }

    private companion object {
        private const val INITIAL_CAPACITY = 8
        private const val MARKER_SIZE_DP = 44f
        private const val SCOPE_DIAMETER_DP = 30f
        private const val RING_STROKE_DP = 3.2f
        private const val HALO_EXTRA_DP = 1.6f
        private const val DISC_ALPHA_IDLE = 0xCC
        private const val DISC_ALPHA_RUNNING = 0x55
        private const val TEXT_ALPHA_IDLE = 0xFF
        private const val TEXT_ALPHA_RUNNING = 0xBB
        private const val RING_ALPHA_IDLE = 0xFF
        private const val RING_ALPHA_RUNNING = 0xCC
        private const val FROSTED_DISC_RGB = 0x00F1F5F9
        private const val NUMERAL_INK_RGB = 0x000F172A
        private const val OUTER_RIM_ARGB = 0x66000000
        private const val RGB_MASK = 0x00FFFFFF
        private const val ALPHA_SHIFT = 24
    }
}
