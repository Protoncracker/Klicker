package com.protoncracker.klicker.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.protoncracker.klicker.app.ContactPulseRing
import com.protoncracker.klicker.app.ui.theme.KlickerOverlayTokens
import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import java.util.concurrent.CountDownLatch
import kotlin.math.sqrt

/**
 * Computes a window `LayoutParams.alpha` safe for `FLAG_NOT_TOUCHABLE` overlays on Android 12+
 * (API 31+). Android's InputDispatcher blocks cross-app touches when stacked non-touchable
 * overlays from the same UID exceed `maximumObscuringOpacityForTouch` (`1 - (1 - a1)(1 - a2)`).
 * Keeping each window at `1 - sqrt(1 - maxOpacity * 0.85f)` ensures two stacked overlays
 * (`TargetMarkerOverlay` + `ClickRippleOverlay`) remain strictly below the OS threshold.
 */
internal fun safeStackedPassThroughAlpha(context: Context): Float {
    val maxOpacity = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val im = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
        im?.maximumObscuringOpacityForTouch?.coerceIn(0.1f, 0.8f) ?: 0.8f
    } else {
        0.8f
    }
    val safeCombined = (maxOpacity * 0.85f).coerceIn(0.05f, 0.78f)
    return (1.0 - sqrt(1.0 - safeCombined.toDouble())).toFloat().coerceIn(0.05f, 0.48f)
}

/**
 * Full-screen `TYPE_APPLICATION_OVERLAY` (`FLAG_NOT_TOUCHABLE or FLAG_NOT_FOCUSABLE or
 * FLAG_LAYOUT_IN_SCREEN`) canvas that drains [ContactPulseRing] on `postOnAnimation` into a
 * pre-allocated 24-slot primitive pool with zero per-frame heap allocations.
 *
 * Honors `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` by skipping animation when reduced motion
 * is active.
 */
public class ClickRippleOverlay(
    private val context: Context,
    private val pulseRing: ContactPulseRing,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rippleView: RippleCanvasView? = null
    private var tokens: KlickerOverlayTokens = KlickerOverlayTokens.resolve(
        themeMode = ThemeMode.System,
        systemDark = true,
    )

    @Volatile
    private var attached: Boolean = false

    /** `true` while the ripple canvas window is attached to [WindowManager]. */
    public val isShowing: Boolean
        get() = attached

    /**
     * Attaches the non-touchable full-screen ripple canvas and starts draining [pulseRing].
     *
     * Returns: `Result.Ok(Unit)` (including when reduced motion is enabled and attachment is skipped)
     * or `Result.Err(ErrPermission.OverlayMissing)` if [WindowManager] rejects the window.
     */
    public fun show(): Result<Unit, McError> {
        if (isReducedMotion()) {
            return Result.Ok(Unit)
        }
        return onMain { showOnMain() }
    }

    /**
     * Detaches the ripple canvas and clears active ripples. Idempotent.
     */
    public fun hide() {
        onMain {
            val view = rippleView
            rippleView = null
            if (view != null) {
                view.stopLoop()
                try {
                    windowManager.removeViewImmediate(view)
                } catch (_: RuntimeException) {
                }
            }
            attached = false
            Result.Ok(Unit)
        }
    }

    /** Updates the ripple & comet stroke colors from [KlickerOverlayTokens]. */
    public fun applyOverlayTokens(newTokens: KlickerOverlayTokens) {
        tokens = newTokens
        onMain {
            rippleView?.applyTokens(newTokens)
            Result.Ok(Unit)
        }
    }

    private fun showOnMain(): Result<Unit, McError> {
        val existing = rippleView
        if (existing != null) {
            existing.applyTokens(tokens)
            existing.startLoop()
            attached = true
            return Result.Ok(Unit)
        }
        val view = RippleCanvasView(context, pulseRing).apply {
            applyTokens(tokens)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            alpha = safeStackedPassThroughAlpha(context)
        }
        return try {
            windowManager.addView(view, params)
            rippleView = view
            attached = true
            view.startLoop()
            Result.Ok(Unit)
        } catch (_: RuntimeException) {
            attached = false
            Result.Err(ErrPermission.OverlayMissing)
        }
    }

    private fun isReducedMotion(): Boolean {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1.0f,
        )
        return scale == 0f
    }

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

    private class RippleCanvasView(
        context: Context,
        private val pulseRing: ContactPulseRing,
    ) : View(context) {
        private val density = context.resources.displayMetrics.density
        private val minRadiusPx = MIN_RADIUS_DP * density
        private val maxRadiusPx = MAX_RADIUS_DP * density
        private val flashRadiusPx = FLASH_RADIUS_DP * density
        private val ringStrokePx = RING_STROKE_DP * density
        private val haloStrokePx = HALO_STROKE_DP * density
        private val cometStrokePx = COMET_STROKE_DP * density

        // Pre-allocated 24-slot primitive animation pool (zero per-frame heap allocation).
        private val slotActive = BooleanArray(MAX_SLOTS)
        private val slotStartX = FloatArray(MAX_SLOTS)
        private val slotStartY = FloatArray(MAX_SLOTS)
        private val slotEndX = FloatArray(MAX_SLOTS)
        private val slotEndY = FloatArray(MAX_SLOTS)
        private val slotStartMs = LongArray(MAX_SLOTS)
        private var nextSlot = 0

        // Pre-allocated drain scratch buffers.
        private val drainXs = IntArray(DRAIN_BATCH)
        private val drainYs = IntArray(DRAIN_BATCH)
        private val drainEndXs = IntArray(DRAIN_BATCH)
        private val drainEndYs = IntArray(DRAIN_BATCH)

        private var lastReadSeq: Long = pulseRing.latestSeq()
        private var lastSpawnMs: Long = 0L
        private var runningLoop: Boolean = false

        private var reticleColor: Int = KlickerOverlayTokens.DEFAULT_RETICLE_ARGB
        private var haloColor: Int = KlickerOverlayTokens.DEFAULT_RETICLE_HALO_ARGB

        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        private val frameRunnable = object : Runnable {
            override fun run() {
                if (!runningLoop) return
                val now = SystemClock.uptimeMillis()
                drainNewPulses(now)
                val anyActive = expireAndCheckActive(now)
                if (anyActive) {
                    invalidate()
                }
                postOnAnimation(this)
            }
        }

        fun applyTokens(t: KlickerOverlayTokens) {
            reticleColor = t.targetReticleArgb
            haloColor = t.targetReticleHaloArgb
        }

        fun startLoop() {
            lastReadSeq = pulseRing.latestSeq()
            if (!runningLoop) {
                runningLoop = true
                postOnAnimation(frameRunnable)
            }
        }

        fun stopLoop() {
            runningLoop = false
            removeCallbacks(frameRunnable)
            for (i in 0 until MAX_SLOTS) {
                slotActive[i] = false
            }
            invalidate()
        }

        private fun drainNewPulses(nowMs: Long) {
            val latest = pulseRing.latestSeq()
            if (latest <= lastReadSeq) return
            val copied = pulseRing.copyFrom(
                fromSeq = lastReadSeq,
                outXs = drainXs,
                outYs = drainYs,
                outEndXs = drainEndXs,
                outEndYs = drainEndYs,
                maxOut = DRAIN_BATCH,
            )
            lastReadSeq = latest
            if (copied <= 0) return

            // Throttle visual spawns to <= 30/sec so high-CPS runs stay crisp and readable.
            for (i in 0 until copied) {
                if (nowMs - lastSpawnMs < MIN_SPAWN_INTERVAL_MS) {
                    break
                }
                val idx = nextSlot
                nextSlot = (nextSlot + 1) % MAX_SLOTS
                slotActive[idx] = true
                slotStartX[idx] = drainXs[i].toFloat()
                slotStartY[idx] = drainYs[i].toFloat()
                slotEndX[idx] = drainEndXs[i].toFloat()
                slotEndY[idx] = drainEndYs[i].toFloat()
                slotStartMs[idx] = nowMs
                lastSpawnMs = nowMs
            }
        }

        private fun expireAndCheckActive(nowMs: Long): Boolean {
            var any = false
            for (i in 0 until MAX_SLOTS) {
                if (!slotActive[i]) continue
                if (nowMs - slotStartMs[i] >= RIPPLE_DURATION_MS) {
                    slotActive[i] = false
                } else {
                    any = true
                }
            }
            return any
        }

        override fun onDraw(canvas: Canvas) {
            val nowMs = SystemClock.uptimeMillis()
            for (i in 0 until MAX_SLOTS) {
                if (!slotActive[i]) continue
                val elapsed = nowMs - slotStartMs[i]
                if (elapsed < 0L || elapsed >= RIPPLE_DURATION_MS) {
                    slotActive[i] = false
                    continue
                }
                val t = elapsed.toFloat() / RIPPLE_DURATION_MS.toFloat()
                val eased = 1f - (1f - t) * (1f - t)
                val alphaFactor = 1f - t

                val sx = slotStartX[i]
                val sy = slotStartY[i]
                val ex = slotEndX[i]
                val ey = slotEndY[i]

                if (sx != ex || sy != ey) {
                    // Swipe comet vector from (sx, sy) -> (ex, ey)
                    val curX = sx + (ex - sx) * eased
                    val curY = sy + (ey - sy) * eased
                    val tailT = (eased - COMET_TAIL_SPAN).coerceAtLeast(0f)
                    val tailX = sx + (ex - sx) * tailT
                    val tailY = sy + (ey - sy) * tailT

                    haloPaint.color = withAlpha(haloColor, alphaFactor)
                    haloPaint.strokeWidth = cometStrokePx + haloStrokePx
                    canvas.drawLine(tailX, tailY, curX, curY, haloPaint)

                    ringPaint.color = withAlpha(reticleColor, alphaFactor)
                    ringPaint.strokeWidth = cometStrokePx
                    canvas.drawLine(tailX, tailY, curX, curY, ringPaint)

                    flashPaint.color = withAlpha(reticleColor, alphaFactor)
                    canvas.drawCircle(curX, curY, flashRadiusPx, flashPaint)
                } else {
                    // Tap expanding dual ring (8dp -> 32dp) + brief center flash
                    val radius = minRadiusPx + (maxRadiusPx - minRadiusPx) * eased
                    haloPaint.color = withAlpha(haloColor, alphaFactor)
                    haloPaint.strokeWidth = ringStrokePx + haloStrokePx
                    canvas.drawCircle(sx, sy, radius, haloPaint)

                    ringPaint.color = withAlpha(reticleColor, alphaFactor)
                    ringPaint.strokeWidth = ringStrokePx
                    canvas.drawCircle(sx, sy, radius, ringPaint)

                    if (t < FLASH_CUTOFF_T) {
                        val flashAlpha = 1f - (t / FLASH_CUTOFF_T)
                        flashPaint.color = withAlpha(reticleColor, flashAlpha)
                        canvas.drawCircle(sx, sy, flashRadiusPx * (1f - 0.35f * t), flashPaint)
                    }
                }
            }
        }

        private fun withAlpha(argb: Int, factor: Float): Int {
            val baseAlpha = (argb ushr ALPHA_SHIFT) and BYTE_MASK
            val scaled = (baseAlpha * factor).toInt().coerceIn(0, BYTE_MASK)
            return (argb and RGB_MASK) or (scaled shl ALPHA_SHIFT)
        }
    }

    private companion object {
        private const val MAX_SLOTS = 24
        private const val DRAIN_BATCH = 64
        private const val RIPPLE_DURATION_MS = 260L
        private const val MIN_SPAWN_INTERVAL_MS = 33L // <= 30 visual spawns/sec
        private const val MIN_RADIUS_DP = 8f
        private const val MAX_RADIUS_DP = 32f
        private const val FLASH_RADIUS_DP = 4f
        private const val RING_STROKE_DP = 2.5f
        private const val HALO_STROKE_DP = 2f
        private const val COMET_STROKE_DP = 3.5f
        private const val COMET_TAIL_SPAN = 0.45f
        private const val FLASH_CUTOFF_T = 0.45f
        private const val ALPHA_SHIFT = 24
        private const val BYTE_MASK = 0xFF
        private const val RGB_MASK = 0x00FFFFFF
    }
}
