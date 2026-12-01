package com.protoncracker.klicker.app.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.protoncracker.klicker.app.permissions.PermissionCoordinator
import com.protoncracker.klicker.app.ui.theme.KlickerOverlayTokens
import com.protoncracker.klicker.app.ui.theme.KlickerThemeId
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig

/**
 * Non-interactive `SYSTEM_ALERT_WINDOW` visual overlay depicting the active [RunConfig]
 * geometry before execution begins.
 */
public class DryRunPreviewOverlay(
    private val context: Context,
    private val permissions: PermissionCoordinator,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var previewView: PreviewCanvasView? = null
    private var currentConfig: RunConfig? = null
    private var overlayTokens: KlickerOverlayTokens = KlickerOverlayTokens.forTheme(KlickerThemeId.ObsidianDark)

    @Volatile
    public var isVisible: Boolean = false
        private set

    /**
     * Updates the [KlickerOverlayTokens] used to render dry-run reticles, halos, regions, and badges.
     *
     * Inputs: [tokens] resolved ARGB overlay tokens.
     * Returns: nothing.
     * Errors: none.
     * Side effects: updates paints and invalidates the preview canvas if attached.
     * Invariants: safe from any thread.
     * Ownership/lifetime: [tokens] is immutable.
     */
    public fun applyOverlayTokens(tokens: KlickerOverlayTokens) {
        overlayTokens = tokens
        val action = Runnable {
            previewView?.applyTokens(tokens)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.post(action)
        }
    }

    /**
     * Displays the non-interactive target preview overlay for [config].
     *
     * Inputs: [config] validated or draft [RunConfig] whose points, region, path, and humanizer radius to draw.
     * Returns: `Result.Ok(Unit)` when shown, or `Result.Err(ErrPermission.OverlayMissing)` if permission is absent.
     * Errors: [ErrPermission.OverlayMissing] when `SYSTEM_ALERT_WINDOW` is missing or rejected by [WindowManager].
     * Side effects: attaches a `FLAG_NOT_TOUCHABLE` full-screen canvas view to [WindowManager].
     * Invariants: never intercepts touch input or blocks underlying apps.
     * Ownership/lifetime: [WindowManager] view is retained until [hide].
     */
    public fun show(config: RunConfig): Result<Unit, McError> {
        if (!permissions.canDrawOverlays()) {
            return Result.Err(ErrPermission.OverlayMissing)
        }
        currentConfig = config
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return showOnMainThread(config)
        }
        var result: Result<Unit, McError> = Result.Ok(Unit)
        val latch = java.util.concurrent.CountDownLatch(1)
        mainHandler.post {
            try {
                result = showOnMainThread(config)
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
     * Updates the rendered geometry of an active dry-run preview without re-attaching the window.
     *
     * Inputs: [config] updated [RunConfig] to render.
     * Returns: nothing.
     * Errors: none.
     * Side effects: invalidates the preview canvas on the main thread when visible.
     * Invariants: no-op on window attachment if [isVisible] is `false`.
     * Ownership/lifetime: retains reference to immutable [RunConfig].
     */
    public fun update(config: RunConfig) {
        currentConfig = config
        val action = Runnable {
            previewView?.setConfig(config)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.post(action)
        }
    }

    /**
     * Detaches the dry-run preview overlay from [WindowManager] if currently shown.
     *
     * Inputs: none.
     * Returns: nothing.
     * Errors: none.
     * Side effects: removes overlay view from [WindowManager] and sets [isVisible] to `false`.
     * Invariants: idempotent when already hidden.
     * Ownership/lifetime: releases view reference.
     */
    public fun hide() {
        val action = Runnable {
            val view = previewView
            previewView = null
            if (view != null) {
                try {
                    windowManager.removeViewImmediate(view)
                } catch (_: RuntimeException) {
                }
            }
            isVisible = false
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.post(action)
        }
    }

    private fun showOnMainThread(config: RunConfig): Result<Unit, McError> {
        val existing = previewView
        if (existing != null) {
            existing.applyTokens(overlayTokens)
            existing.setConfig(config)
            isVisible = true
            return Result.Ok(Unit)
        }
        val view = PreviewCanvasView(context).apply {
            applyTokens(overlayTokens)
            setConfig(config)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            alpha = safeStackedPassThroughAlpha(context)
        }
        return try {
            windowManager.addView(view, params)
            previewView = view
            isVisible = true
            Result.Ok(Unit)
        } catch (_: RuntimeException) {
            isVisible = false
            Result.Err(ErrPermission.OverlayMissing)
        }
    }

    private class PreviewCanvasView(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density
        private var config: RunConfig? = null
        private var tokens: KlickerOverlayTokens = KlickerOverlayTokens.forTheme(KlickerThemeId.ObsidianDark)

        private val pointFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = tokens.targetReticleArgb
        }
        private val pointRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
            color = tokens.targetReticleHaloArgb
        }
        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = tokens.surfaceArgb
        }
        private val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
            color = tokens.borderArgb
        }
        private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = tokens.onSurfaceArgb
            textAlign = Paint.Align.CENTER
            textSize = 12f * density
            isFakeBoldText = true
        }
        private val humanizerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            color = tokens.targetReticleArgb
            pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
        }
        private val regionFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = tokens.canvasFillArgb
        }
        private val regionStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
            color = tokens.canvasStrokeArgb
        }
        private val pathStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = tokens.warningArgb
        }
        private val pathNodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = tokens.warningArgb
        }
        private val androidPath = android.graphics.Path()

        fun applyTokens(newTokens: KlickerOverlayTokens) {
            tokens = newTokens
            pointFillPaint.color = newTokens.targetReticleArgb
            pointRingPaint.color = newTokens.targetReticleHaloArgb
            badgeBgPaint.color = newTokens.surfaceArgb
            badgeBorderPaint.color = newTokens.borderArgb
            badgeTextPaint.color = newTokens.onSurfaceArgb
            humanizerPaint.color = newTokens.targetReticleArgb
            regionFillPaint.color = newTokens.canvasFillArgb
            regionStrokePaint.color = newTokens.canvasStrokeArgb
            pathStrokePaint.color = newTokens.warningArgb
            pathNodePaint.color = newTokens.warningArgb
            invalidate()
        }

        fun setConfig(newConfig: RunConfig) {
            config = newConfig
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cfg = config ?: return
            val radiusPx = if (cfg.humanizer.enabled && cfg.humanizer.radiusPx > 0) {
                cfg.humanizer.radiusPx.toFloat()
            } else {
                0f
            }

            val region = cfg.region
            if (region != null) {
                val left = region.left.toFloat()
                val top = region.top.toFloat()
                val right = region.right.toFloat()
                val bottom = region.bottom.toFloat()
                canvas.drawRect(left, top, right, bottom, regionFillPaint)
                canvas.drawRect(left, top, right, bottom, regionStrokePaint)
                if (radiusPx > 0f) {
                    val cx = (left + right) * 0.5f
                    val cy = (top + bottom) * 0.5f
                    canvas.drawCircle(cx, cy, radiusPx, humanizerPaint)
                }
            }

            val path = cfg.path
            if (path != null && path.points.isNotEmpty()) {
                androidPath.reset()
                val pts = path.points
                androidPath.moveTo(pts[0].x.toFloat(), pts[0].y.toFloat())
                for (i in 1 until pts.size) {
                    androidPath.lineTo(pts[i].x.toFloat(), pts[i].y.toFloat())
                }
                canvas.drawPath(androidPath, pathStrokePaint)
                for (i in pts.indices) {
                    val px = pts[i].x.toFloat()
                    val py = pts[i].y.toFloat()
                    canvas.drawCircle(px, py, 5f * density, pathNodePaint)
                    if (radiusPx > 0f && (i == 0 || i == pts.lastIndex)) {
                        canvas.drawCircle(px, py, radiusPx, humanizerPaint)
                    }
                }
                drawIndexedPoint(canvas, pts[0].x.toFloat(), pts[0].y.toFloat(), 1, 0f)
                if (pts.size > 1) {
                    drawIndexedPoint(
                        canvas,
                        pts[pts.lastIndex].x.toFloat(),
                        pts[pts.lastIndex].y.toFloat(),
                        pts.size,
                        0f,
                    )
                }
            }

            val points = cfg.points
            for (i in points.indices) {
                val pt = points[i]
                drawIndexedPoint(canvas, pt.x.toFloat(), pt.y.toFloat(), i + 1, radiusPx)
            }
        }

        private fun drawIndexedPoint(
            canvas: Canvas,
            x: Float,
            y: Float,
            oneBasedIndex: Int,
            humanizerRadiusPx: Float,
        ) {
            if (humanizerRadiusPx > 0f) {
                canvas.drawCircle(x, y, humanizerRadiusPx, humanizerPaint)
            }
            val dotRadius = 10f * density
            canvas.drawCircle(x, y, dotRadius, pointFillPaint)
            canvas.drawCircle(x, y, dotRadius, pointRingPaint)

            val badgeRadius = 10f * density
            val badgeX = x + 12f * density
            val badgeY = y - 12f * density
            canvas.drawCircle(badgeX, badgeY, badgeRadius, badgeBgPaint)
            canvas.drawCircle(badgeX, badgeY, badgeRadius, badgeBorderPaint)
            val textOffsetY = badgeY - ((badgeTextPaint.descent() + badgeTextPaint.ascent()) * 0.5f)
            canvas.drawText(oneBasedIndex.toString(), badgeX, textOffsetY, badgeTextPaint)
        }
    }
}
