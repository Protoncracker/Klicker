package com.protoncracker.klicker.app.overlay

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.RunSnapshot
import com.protoncracker.klicker.app.cosmetics.ActiveCosmeticTheme
import com.protoncracker.klicker.app.cosmetics.CosmeticCatalogue
import com.protoncracker.klicker.app.cosmetics.HudFrameStyle
import com.protoncracker.klicker.app.cosmetics.IconPackStyle
import com.protoncracker.klicker.app.ui.theme.KlickerOverlayTokens
import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.RunState

/**
 * Slim `52dp` vertical icon-first floating rail (`Menu dobrado` when collapsed) styled dynamically
 * from [ActiveCosmeticTheme] and [KlickerOverlayTokens].
 *
 * Works safely in `WindowManager` from non-Activity contexts without requiring a `LifecycleOwner`.
 */
public class OverlayHost(
    context: Context,
    private val onStart: () -> Unit,
    private val onPause: () -> Unit,
    private val onResume: () -> Unit,
    private val onStop: () -> Unit,
    private val onEmergencyStop: () -> Unit,
    private val onTogglePreview: () -> Unit,
    private val onSelectProfile: (String) -> Unit,
    private val onDragDelta: (Int, Int) -> Unit,
    private val onDragEnd: () -> Unit,
    private val onLayoutChanged: () -> Unit = {},
    private val onAddTarget: () -> Unit = {},
    private val onRemoveTarget: () -> Unit = {},
    private val onToggleTargets: () -> Unit = {},
    private val onQuickConfig: () -> Unit = {},
    private val onSaveClose: () -> Unit = {},
    private val onClose: () -> Unit = {},
) : LinearLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var currentTheme: ActiveCosmeticTheme = CosmeticCatalogue.defaultTheme()
    private var overlayTokens: KlickerOverlayTokens = resolveTokens(ThemeMode.System, currentTheme.palette.id)
    private var currentState: RunState = RunState.Idle
    private var targetsVisible: Boolean = true
    private var targetCount: Int = 1
    private var isCollapsed: Boolean = false
    private var cueActive: Boolean = false
    private var cueStartUptimeMs: Long = 0L

    private val playPauseButton: OverlayIconButton
    private val addTargetButton: OverlayIconButton
    private val removeTargetButton: OverlayIconButton
    private val toggleTargetsButton: OverlayIconButton
    private val quickConfigButton: OverlayIconButton
    private val minimizeButton: OverlayIconButton
    private val saveCloseButton: OverlayIconButton

    private val cueClearRunnable = object : Runnable {
        override fun run() {
            if (!cueActive) return
            val elapsed = SystemClock.uptimeMillis() - cueStartUptimeMs
            if (elapsed >= CUE_DURATION_MS) {
                cueActive = false
                playPauseButton.setCuePulse(false)
            } else {
                postOnAnimation(this)
            }
        }
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val hPad = dp(SIDE_PADDING_DP)
        val vPad = dp(VERTICAL_PADDING_DP)
        setPadding(hPad, vPad, hPad, vPad)

        playPauseButton = OverlayIconButton(context, IconKind.Play, R.string.overlay_start).apply {
            setupPlayPauseTouch(this)
        }
        addTargetButton = OverlayIconButton(context, IconKind.Plus, R.string.overlay_add_target).apply {
            setupDraggableButtonTouch(this) { onAddTarget() }
        }
        removeTargetButton = OverlayIconButton(context, IconKind.Minus, R.string.overlay_remove_target).apply {
            setupDraggableButtonTouch(this) { onRemoveTarget() }
        }
        toggleTargetsButton = OverlayIconButton(context, IconKind.Eye, R.string.overlay_toggle_targets).apply {
            setupDraggableButtonTouch(this) { onToggleTargets() }
        }
        quickConfigButton = OverlayIconButton(context, IconKind.Sliders, R.string.overlay_quick_config).apply {
            setupDraggableButtonTouch(this) { onQuickConfig() }
        }
        minimizeButton = OverlayIconButton(context, IconKind.Minimize, R.string.overlay_collapse).apply {
            setupDraggableButtonTouch(this) { setCollapsed(!isCollapsed) }
        }
        saveCloseButton = OverlayIconButton(context, IconKind.Save, R.string.overlay_save_close).apply {
            setupDraggableButtonTouch(this) { onSaveClose() }
        }

        addView(playPauseButton, iconLayoutParams())
        addView(addTargetButton, iconLayoutParams())
        addView(removeTargetButton, iconLayoutParams())
        addView(toggleTargetsButton, iconLayoutParams())
        addView(quickConfigButton, iconLayoutParams())
        addView(minimizeButton, iconLayoutParams())
        addView(saveCloseButton, iconLayoutParams())

        applyTheme(currentTheme)
        updateVisibility()
    }

    /** Applies [KlickerOverlayTokens] to the rail shell and vector buttons. */
    public fun applyOverlayTokens(tokens: KlickerOverlayTokens) {
        overlayTokens = tokens
        applyTheme(currentTheme)
    }

    /**
     * Folds or expands the vertical rail (`Menu dobrado` translucent 2-icon micro-pill when `true`).
     * Invariant: `[Play/Stop]` and `[Expand/Move]` remain 1-tap reachable at all times.
     */
    public fun setCollapsed(collapsed: Boolean) {
        if (isCollapsed == collapsed) return
        isCollapsed = collapsed
        minimizeButton.setIconKind(if (collapsed) IconKind.Expand else IconKind.Minimize)
        minimizeButton.contentDescription = context.getString(
            if (collapsed) R.string.overlay_expand else R.string.overlay_collapse,
        )
        updateVisibility()
        onLayoutChanged()
    }

    /** Updates the current target count so the `−` button appears only when `count > 1`. */
    public fun setTargetCount(count: Int) {
        targetCount = count.coerceAtLeast(0)
        updateVisibility()
    }

    /** Updates the Eye / Eye-Off icon state for target visibility. */
    public fun setTargetsVisible(visible: Boolean) {
        targetsVisible = visible
        toggleTargetsButton.setIconKind(if (visible) IconKind.Eye else IconKind.EyeOff)
        updateButtonColors()
    }

    /** Applies the four-axis [ActiveCosmeticTheme] to the rail shell and icon buttons. */
    public fun applyTheme(theme: ActiveCosmeticTheme) {
        currentTheme = theme
        val surfaceColor = withAlpha(overlayTokens.surfaceArgb, SURFACE_TRANSLUCENT_ALPHA)
        val accentColor = theme.palette.accentColorArgb.toInt()
        val borderColor = if (theme.hudStyle.hudStyle == HudFrameStyle.Outlined) {
            withAlpha(accentColor, BORDER_ACCENT_ALPHA)
        } else {
            withAlpha(overlayTokens.borderArgb, BORDER_TRANSLUCENT_ALPHA)
        }

        val strokeWidthPx = if (theme.hudStyle.hudStyle == HudFrameStyle.Outlined) dp(2) else dp(1)
        elevation = when (theme.hudStyle.hudStyle) {
            HudFrameStyle.Elevated -> dp(10).toFloat()
            HudFrameStyle.Flat -> dp(1).toFloat()
            else -> dp(6).toFloat()
        }

        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(PILL_RADIUS_DP).toFloat()
            setColor(surfaceColor)
            setStroke(strokeWidthPx, borderColor)
        }

        val btnSize = buttonSizePx()
        playPauseButton.layoutParams = iconLayoutParams(sizePx = btnSize)
        addTargetButton.layoutParams = iconLayoutParams(sizePx = btnSize)
        removeTargetButton.layoutParams = iconLayoutParams(sizePx = btnSize)
        toggleTargetsButton.layoutParams = iconLayoutParams(sizePx = btnSize)
        quickConfigButton.layoutParams = iconLayoutParams(sizePx = btnSize)
        minimizeButton.layoutParams = iconLayoutParams(sizePx = btnSize)
        saveCloseButton.layoutParams = iconLayoutParams(sizePx = btnSize)

        updateButtonColors()
    }

    /** Updates button states and icons from [snapshot]. */
    public fun renderSnapshot(snapshot: RunSnapshot) {
        val prev = currentState
        currentState = snapshot.state
        val isRunning = snapshot.state == RunState.Running
        playPauseButton.setIconKind(if (isRunning) IconKind.Pause else IconKind.Play)
        playPauseButton.contentDescription = context.getString(
            when (snapshot.state) {
                RunState.Running -> R.string.overlay_stop
                RunState.Paused -> R.string.overlay_resume
                else -> R.string.overlay_start
            },
        )
        playPauseButton.isEnabled = snapshot.state != RunState.Stopping
        updateVisibility()
        updateButtonColors()
        if (prev != snapshot.state) {
            onLayoutChanged()
        }
    }

    /** Updates the target-visibility highlight for dry-run / marker preview compatibility. */
    public fun setPreviewActive(active: Boolean) {
        setTargetsVisible(active)
    }

    /** Retained for `OverlayController` compatibility; profile switching is handled via Quick Config. */
    @Suppress("UNUSED_PARAMETER")
    public fun renderProfiles(profiles: List<Profile>, activeProfileId: String?) {
        // Intentionally lightweight: the 52dp rail uses Quick Config popover instead of an inline drawer.
    }

    /** Triggers a brief, allocation-free visual dispatch cue around the primary Play/Pause button. */
    public fun pulseDispatchCue() {
        cueStartUptimeMs = SystemClock.uptimeMillis()
        if (!cueActive) {
            cueActive = true
            playPauseButton.setCuePulse(true)
            postOnAnimation(cueClearRunnable)
        }
    }

    private fun updateVisibility() {
        val isRunning = currentState == RunState.Running

        playPauseButton.visibility = VISIBLE
        addTargetButton.visibility = if (!isRunning && !isCollapsed) VISIBLE else GONE
        removeTargetButton.visibility = if (targetCount > 1 && !isRunning && !isCollapsed) VISIBLE else GONE
        toggleTargetsButton.visibility = if (!isCollapsed) VISIBLE else GONE
        quickConfigButton.visibility = if (!isRunning && !isCollapsed) VISIBLE else GONE
        minimizeButton.visibility = VISIBLE
        saveCloseButton.visibility = if (!isRunning && !isCollapsed) VISIBLE else GONE
    }

    private fun updateButtonColors() {
        val isRunning = currentState == RunState.Running
        val primaryTint = if (isRunning) overlayTokens.emergencyStopArgb else overlayTokens.readyArgb
        val primaryFill = withAlpha(primaryTint, PRIMARY_TINT_ALPHA)
        playPauseButton.setColors(
            fillArgb = primaryFill,
            strokeArgb = withAlpha(primaryTint, PRIMARY_STROKE_ALPHA),
            iconArgb = primaryTint,
        )

        val frameless = 0x00000000
        val neutralIcon = overlayTokens.onSurfaceArgb
        for (btn in arrayOf(addTargetButton, removeTargetButton, quickConfigButton, minimizeButton, saveCloseButton)) {
            btn.setColors(fillArgb = frameless, strokeArgb = frameless, iconArgb = neutralIcon)
        }

        val eyeIcon = if (targetsVisible) overlayTokens.targetReticleArgb else neutralIcon
        toggleTargetsButton.setColors(fillArgb = frameless, strokeArgb = frameless, iconArgb = eyeIcon)
    }

    private fun setupPlayPauseTouch(button: View) {
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false
        var stoppedOnDown = false
        button.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (currentState == RunState.Running) {
                        stoppedOnDown = true
                        dragging = false
                        v.isPressed = true
                        v.invalidate()
                        onStop()
                        true
                    } else {
                        stoppedOnDown = false
                        downRawX = event.rawX
                        downRawY = event.rawY
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        dragging = false
                        v.isPressed = true
                        v.invalidate()
                        true
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (stoppedOnDown) return@setOnTouchListener true
                    val totalDx = event.rawX - downRawX
                    val totalDy = event.rawY - downRawY
                    if (!dragging && (totalDx * totalDx + totalDy * totalDy) > touchSlop.toFloat() * touchSlop) {
                        dragging = true
                        v.isPressed = false
                        v.invalidate()
                    }
                    if (dragging) {
                        val dx = (event.rawX - lastRawX).toInt()
                        val dy = (event.rawY - lastRawY).toInt()
                        if (dx != 0 || dy != 0) {
                            lastRawX += dx
                            lastRawY += dy
                            onDragDelta(dx, dy)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    v.invalidate()
                    if (stoppedOnDown) {
                        stoppedOnDown = false
                        return@setOnTouchListener true
                    }
                    if (dragging) {
                        dragging = false
                        onDragEnd()
                    } else {
                        v.performClick()
                        when (currentState) {
                            RunState.Running -> onStop()
                            RunState.Paused -> onResume()
                            RunState.Stopping -> Unit
                            RunState.Idle, RunState.Armed, RunState.Failed -> onStart()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    v.invalidate()
                    if (stoppedOnDown) {
                        stoppedOnDown = false
                        return@setOnTouchListener true
                    }
                    if (dragging) {
                        dragging = false
                        onDragEnd()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun setupDraggableButtonTouch(button: View, onTap: () -> Unit) {
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false
        button.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    v.isPressed = true
                    v.invalidate()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val totalDx = event.rawX - downRawX
                    val totalDy = event.rawY - downRawY
                    if (!dragging && (totalDx * totalDx + totalDy * totalDy) > touchSlop.toFloat() * touchSlop) {
                        dragging = true
                        v.isPressed = false
                        v.invalidate()
                    }
                    if (dragging) {
                        val dx = (event.rawX - lastRawX).toInt()
                        val dy = (event.rawY - lastRawY).toInt()
                        if (dx != 0 || dy != 0) {
                            lastRawX += dx
                            lastRawY += dy
                            onDragDelta(dx, dy)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    v.invalidate()
                    if (dragging) {
                        dragging = false
                        onDragEnd()
                    } else {
                        v.performClick()
                        onTap()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    v.invalidate()
                    if (dragging) {
                        dragging = false
                        onDragEnd()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun buttonSizePx(): Int =
        if (currentTheme.iconPack.iconPack == IconPackStyle.AccessibilityLarge) dp(BUTTON_LARGE_DP) else dp(BUTTON_DP)

    private fun iconLayoutParams(
        sizePx: Int = buttonSizePx(),
    ): LayoutParams = LayoutParams(sizePx, sizePx).apply {
        bottomMargin = dp(ITEM_GAP_DP)
    }

    private fun resolveTokens(themeMode: ThemeMode, paletteId: String): KlickerOverlayTokens {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val systemDark = nightMask == Configuration.UI_MODE_NIGHT_YES
        return KlickerOverlayTokens.resolve(
            themeMode = themeMode,
            systemDark = systemDark,
            accentPaletteId = paletteId,
        )
    }

    private fun withAlpha(argb: Int, alpha: Int): Int =
        (argb and RGB_MASK) or ((alpha and BYTE_MASK) shl ALPHA_SHIFT)

    private fun dp(value: Int): Int = (value * density).toInt()

    private enum class IconKind {
        Play,
        Pause,
        Plus,
        Minus,
        Eye,
        EyeOff,
        Sliders,
        Minimize,
        Expand,
        Save,
    }

    /** Custom Canvas vector icon button (`48×48dp` default, `56×56dp` AccessibilityLarge). */
    private inner class OverlayIconButton(
        context: Context,
        private var kind: IconKind,
        contentDescResId: Int,
    ) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat().coerceAtLeast(1f)
        }
        private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val vectorPath = Path()
        private var cuePulsing: Boolean = false

        init {
            contentDescription = context.getString(contentDescResId)
            isClickable = true
            isFocusable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        fun setIconKind(newKind: IconKind) {
            if (kind != newKind) {
                kind = newKind
                invalidate()
            }
        }

        fun setColors(fillArgb: Int, strokeArgb: Int, iconArgb: Int) {
            bgPaint.color = fillArgb
            strokePaint.color = strokeArgb
            iconStrokePaint.color = iconArgb
            iconFillPaint.color = iconArgb
            invalidate()
        }

        fun setCuePulse(pulsing: Boolean) {
            if (cuePulsing != pulsing) {
                cuePulsing = pulsing
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = minOf(w, h) * 0.5f - dp(2)
            val corner = dp(BUTTON_CORNER_DP).toFloat()

            val bgAlpha = bgPaint.color ushr ALPHA_SHIFT
            if (bgAlpha > 0) {
                canvas.drawRoundRect(dp(2).toFloat(), dp(2).toFloat(), w - dp(2), h - dp(2), corner, corner, bgPaint)
            } else if (isPressed) {
                val prev = bgPaint.color
                bgPaint.color = withAlpha(iconFillPaint.color, PRESSED_HIGHLIGHT_ALPHA)
                canvas.drawRoundRect(dp(2).toFloat(), dp(2).toFloat(), w - dp(2), h - dp(2), corner, corner, bgPaint)
                bgPaint.color = prev
            }
            val strokeAlpha = strokePaint.color ushr ALPHA_SHIFT
            if (strokeAlpha > 0) {
                strokePaint.strokeWidth = if (cuePulsing || isPressed) 2.2f * density else 1.2f * density
                canvas.drawRoundRect(dp(2).toFloat(), dp(2).toFloat(), w - dp(2), h - dp(2), corner, corner, strokePaint)
            }

            val iconR = r * 0.48f
            iconStrokePaint.strokeWidth = 2.2f * density

            when (kind) {
                IconKind.Play -> {
                    vectorPath.reset()
                    val left = cx - iconR * 0.55f
                    val right = cx + iconR * 0.78f
                    vectorPath.moveTo(left, cy - iconR * 0.78f)
                    vectorPath.lineTo(right, cy)
                    vectorPath.lineTo(left, cy + iconR * 0.78f)
                    vectorPath.close()
                    canvas.drawPath(vectorPath, iconFillPaint)
                }
                IconKind.Pause -> {
                    val barW = iconR * 0.36f
                    val barH = iconR * 1.45f
                    val gap = iconR * 0.28f
                    canvas.drawRoundRect(cx - gap - barW, cy - barH * 0.5f, cx - gap, cy + barH * 0.5f, 2f * density, 2f * density, iconFillPaint)
                    canvas.drawRoundRect(cx + gap, cy - barH * 0.5f, cx + gap + barW, cy + barH * 0.5f, 2f * density, 2f * density, iconFillPaint)
                }
                IconKind.Plus -> {
                    canvas.drawLine(cx - iconR, cy, cx + iconR, cy, iconStrokePaint)
                    canvas.drawLine(cx, cy - iconR, cx, cy + iconR, iconStrokePaint)
                }
                IconKind.Minus -> {
                    canvas.drawLine(cx - iconR, cy, cx + iconR, cy, iconStrokePaint)
                }
                IconKind.Eye, IconKind.EyeOff -> {
                    vectorPath.reset()
                    vectorPath.moveTo(cx - iconR * 1.05f, cy)
                    vectorPath.quadTo(cx, cy - iconR * 0.9f, cx + iconR * 1.05f, cy)
                    vectorPath.quadTo(cx, cy + iconR * 0.9f, cx - iconR * 1.05f, cy)
                    canvas.drawPath(vectorPath, iconStrokePaint)
                    canvas.drawCircle(cx, cy, iconR * 0.32f, iconFillPaint)
                    if (kind == IconKind.EyeOff) {
                        canvas.drawLine(cx - iconR * 0.85f, cy + iconR * 0.75f, cx + iconR * 0.85f, cy - iconR * 0.75f, iconStrokePaint)
                    }
                }
                IconKind.Sliders -> {
                    val yTop = cy - iconR * 0.55f
                    val yMid = cy
                    val yBot = cy + iconR * 0.55f
                    canvas.drawLine(cx - iconR, yTop, cx + iconR, yTop, iconStrokePaint)
                    canvas.drawLine(cx - iconR, yMid, cx + iconR, yMid, iconStrokePaint)
                    canvas.drawLine(cx - iconR, yBot, cx + iconR, yBot, iconStrokePaint)
                    val knobR = 2.4f * density
                    canvas.drawCircle(cx - iconR * 0.35f, yTop, knobR, iconFillPaint)
                    canvas.drawCircle(cx + iconR * 0.35f, yMid, knobR, iconFillPaint)
                    canvas.drawCircle(cx - iconR * 0.15f, yBot, knobR, iconFillPaint)
                }
                IconKind.Minimize -> {
                    // Clean double-chevron pointing inward/up (collapse sidebar into micro-pill)
                    val wSpan = iconR * 0.72f
                    val hStep = iconR * 0.42f
                    canvas.drawLine(cx - wSpan, cy + hStep * 0.35f, cx, cy - hStep * 0.65f, iconStrokePaint)
                    canvas.drawLine(cx, cy - hStep * 0.65f, cx + wSpan, cy + hStep * 0.35f, iconStrokePaint)
                    canvas.drawLine(cx - wSpan, cy + hStep * 1.15f, cx, cy + hStep * 0.15f, iconStrokePaint)
                    canvas.drawLine(cx, cy + hStep * 0.15f, cx + wSpan, cy + hStep * 1.15f, iconStrokePaint)
                }
                IconKind.Expand -> {
                    // Clean double-chevron pointing outward/down (expand micro-pill back to full rail)
                    val wSpan = iconR * 0.72f
                    val hStep = iconR * 0.42f
                    canvas.drawLine(cx - wSpan, cy - hStep * 1.15f, cx, cy - hStep * 0.15f, iconStrokePaint)
                    canvas.drawLine(cx, cy - hStep * 0.15f, cx + wSpan, cy - hStep * 1.15f, iconStrokePaint)
                    canvas.drawLine(cx - wSpan, cy - hStep * 0.35f, cx, cy + hStep * 0.65f, iconStrokePaint)
                    canvas.drawLine(cx, cy + hStep * 0.65f, cx + wSpan, cy - hStep * 0.35f, iconStrokePaint)
                }
                IconKind.Save -> {
                    // Crisp floppy-disk icon with chamfered top-right corner, shutter slot, and label area.
                    val half = iconR * 0.85f
                    val cut = iconR * 0.36f
                    val left = cx - half
                    val right = cx + half
                    val top = cy - half
                    val bottom = cy + half
                    vectorPath.reset()
                    vectorPath.moveTo(left, top)
                    vectorPath.lineTo(right - cut, top)
                    vectorPath.lineTo(right, top + cut)
                    vectorPath.lineTo(right, bottom)
                    vectorPath.lineTo(left, bottom)
                    vectorPath.close()
                    canvas.drawPath(vectorPath, iconStrokePaint)

                    // Top shutter recess
                    val shutterL = cx - half * 0.45f
                    val shutterR = cx + half * 0.35f
                    val shutterB = top + half * 0.58f
                    canvas.drawRect(shutterL, top, shutterR, shutterB, iconStrokePaint)

                    // Bottom label box
                    val labelL = cx - half * 0.52f
                    val labelR = cx + half * 0.52f
                    val labelT = cy + half * 0.12f
                    canvas.drawRect(labelL, labelT, labelR, bottom, iconStrokePaint)
                }
            }
        }
    }

    private companion object {
        private const val SIDE_PADDING_DP = 2
        private const val VERTICAL_PADDING_DP = 4
        private const val BUTTON_DP = 44
        private const val BUTTON_LARGE_DP = 52
        private const val ITEM_GAP_DP = 2
        private const val PILL_RADIUS_DP = 16
        private const val BUTTON_CORNER_DP = 12
        private const val SURFACE_TRANSLUCENT_ALPHA = 0xB8
        private const val BORDER_TRANSLUCENT_ALPHA = 0x44
        private const val BORDER_ACCENT_ALPHA = 0xAA
        private const val PRIMARY_TINT_ALPHA = 0x33
        private const val PRIMARY_STROKE_ALPHA = 0xCC
        private const val PRESSED_HIGHLIGHT_ALPHA = 0x26
        private const val CUE_DURATION_MS = 90L
        private const val RGB_MASK = 0x00FFFFFF
        private const val BYTE_MASK = 0xFF
        private const val ALPHA_SHIFT = 24
    }
}
