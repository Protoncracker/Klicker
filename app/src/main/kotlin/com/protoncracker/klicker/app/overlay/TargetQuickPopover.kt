package com.protoncracker.klicker.app.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.ui.theme.KlickerOverlayTokens
import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import java.util.Locale
import java.util.concurrent.CountDownLatch
import kotlin.math.roundToInt

/**
 * Focusable `284dp`-wide floating card (`TYPE_APPLICATION_OVERLAY`) for inline editing of a single
 * target (`targetIndex != null`) or global session timing & humanizer settings (`targetIndex == null`).
 *
 * All visible strings come from `R.string.*` and all colors come from [KlickerOverlayTokens].
 */
public class TargetQuickPopover(
    private val context: Context,
    private val onApplyConfig: (RunConfig) -> Unit,
    private val onRemoveTarget: (Int) -> Unit,
    private val onDismissed: () -> Unit = {},
    private val onCloseController: (() -> Unit)? = null,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density
    private var popoverView: View? = null
    private var applyTokensFn: ((KlickerOverlayTokens) -> Unit)? = null
    private var tokens: KlickerOverlayTokens = KlickerOverlayTokens.resolve(
        themeMode = ThemeMode.System,
        systemDark = true,
    )

    @Volatile
    private var showing: Boolean = false

    /** `true` while the popover window is attached. */
    public val isShowing: Boolean
        get() = showing

    /**
     * Shows the popover for [config]. Pass `targetIndex = null` for global Quick Settings (including
     * Humanizer, Looping, and Smart Steps controls) or `0..N-1` for per-target / per-step editing.
     */
    public fun show(config: RunConfig, targetIndex: Int?): Result<Unit, McError> =
        onMain { showOnMain(config, targetIndex) }

    /**
     * Shows the Save / Close popover to save the current session as a named profile or close the overlay.
     */
    public fun showSaveClose(
        config: RunConfig,
        activeProfileName: String?,
        onSaveProfile: (String) -> Unit,
        onCloseController: () -> Unit,
    ): Result<Unit, McError> = onMain {
        showSaveCloseOnMain(config, activeProfileName, onSaveProfile, onCloseController)
    }

    /** Detaches the popover if attached. Idempotent. */
    public fun hide() {
        onMain {
            val view = popoverView
            popoverView = null
            applyTokensFn = null
            if (view != null) {
                try {
                    windowManager.removeViewImmediate(view)
                } catch (_: RuntimeException) {
                }
            }
            val wasShowing = showing
            showing = false
            if (wasShowing) onDismissed()
            Result.Ok(Unit)
        }
    }

    /** Updates [KlickerOverlayTokens] on the live popover if visible. */
    public fun applyOverlayTokens(newTokens: KlickerOverlayTokens) {
        tokens = newTokens
        onMain {
            applyTokensFn?.invoke(newTokens)
            Result.Ok(Unit)
        }
    }

    private fun showOnMain(config: RunConfig, targetIndex: Int?): Result<Unit, McError> {
        val card = PopoverCardView(context, config, targetIndex)
        card.applyTokens(tokens)
        return attachCard(card) { card.applyTokens(it) }
    }

    private fun showSaveCloseOnMain(
        @Suppress("UNUSED_PARAMETER") config: RunConfig,
        activeProfileName: String?,
        onSaveProfile: (String) -> Unit,
        onCloseController: () -> Unit,
    ): Result<Unit, McError> {
        val card = SaveCloseCardView(context, activeProfileName, onSaveProfile, onCloseController)
        card.applyTokens(tokens)
        return attachCard(card) { card.applyTokens(it) }
    }

    private fun attachCard(
        card: View,
        tokenApplier: (KlickerOverlayTokens) -> Unit,
    ): Result<Unit, McError> {
        val old = popoverView
        if (old != null) {
            popoverView = null
            applyTokensFn = null
            try {
                windowManager.removeViewImmediate(old)
            } catch (_: RuntimeException) {
            }
        }

        val params = WindowManager.LayoutParams(
            dp(CARD_WIDTH_DP),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }

        return try {
            windowManager.addView(card, params)
            popoverView = card
            applyTokensFn = tokenApplier
            showing = true
            Result.Ok(Unit)
        } catch (_: RuntimeException) {
            showing = false
            Result.Err(ErrPermission.OverlayMissing)
        }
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

    private fun dp(value: Int): Int = (value * density).toInt()

    private inner class PopoverCardView(
        context: Context,
        private val initialConfig: RunConfig,
        private val targetIndex: Int?,
    ) : ScrollView(context) {
        private val isStepEdit: Boolean = initialConfig.mode == ClickMode.Steps && targetIndex != null
        private val isContinuousMode: Boolean =
            initialConfig.mode != ClickMode.Replay && initialConfig.mode != ClickMode.Steps

        private val root = LinearLayout(context)
        private val titleText: TextView
        private val coordPill: TextView
        private var stepBadgeText: TextView? = null
        private val closeBtn: Button
        private val intervalLabel: TextView
        private val intervalInput: EditText
        private val unitToggleBtn: Button
        private val presetButtons = ArrayList<Button>(PRESET_MS.size)
        private val fastNoteText: TextView
        private val durationLabel: TextView
        private val durationInput: EditText

        // Global-mode Humanizer, Looping, and Smart Steps controls
        private var humanizerSection: LinearLayout? = null
        private var humanizerLabel: TextView? = null
        private var humanizerSwitch: Switch? = null
        private var radiusLabel: TextView? = null
        private var radiusInput: EditText? = null
        private var deviationLabel: TextView? = null
        private var deviationInput: EditText? = null

        private var loopSection: LinearLayout? = null
        private var loopForeverLabel: TextView? = null
        private var loopForeverSwitch: Switch? = null
        private var loopCountLabel: TextView? = null
        private var loopCountInput: EditText? = null
        private var smartStepsLabel: TextView? = null
        private var smartStepsSwitch: Switch? = null

        private var removeBtn: Button? = null
        private val doneBtn: Button

        private var unitInSeconds: Boolean = false

        init {
            isFocusable = true
            isFocusableInTouchMode = true

            root.orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            root.setPadding(pad, pad, pad, pad)
            addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            // 1. Header row
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            val editedStep = if (isStepEdit) initialConfig.steps.getOrNull(targetIndex!!) else null
            titleText = TextView(context).apply {
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                text = when {
                    isStepEdit -> context.getString(R.string.steps_step_title_fmt, targetIndex!! + 1)
                    targetIndex != null -> context.getString(R.string.target_popover_edit_title_fmt, targetIndex + 1)
                    else -> context.getString(R.string.target_popover_global_title)
                }
            }
            val ptX = editedStep?.x ?: (targetIndex?.let { initialConfig.points.getOrNull(it) } ?: initialConfig.points.firstOrNull())?.x
            val ptY = editedStep?.y ?: (targetIndex?.let { initialConfig.points.getOrNull(it) } ?: initialConfig.points.firstOrNull())?.y
            coordPill = TextView(context).apply {
                typeface = Typeface.MONOSPACE
                fontFeatureSettings = "tnum"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                if (ptX != null && ptY != null) {
                    text = String.format(Locale.US, "(%d, %d)", ptX, ptY)
                } else {
                    visibility = GONE
                }
            }
            titleColumn.addView(titleText)
            titleColumn.addView(coordPill)
            if (isStepEdit && editedStep != null) {
                val badge = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(2), 0, 0)
                    text = context.getString(
                        if (editedStep.smartTarget != null) {
                            R.string.steps_smart_locked_badge
                        } else {
                            R.string.steps_manual_badge
                        },
                    )
                }
                stepBadgeText = badge
                titleColumn.addView(badge)
            }
            headerRow.addView(
                titleColumn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )

            closeBtn = Button(context).apply {
                text = CLOSE_GLYPH
                contentDescription = context.getString(R.string.overlay_close)
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setPadding(0, 0, 0, 0)
                setOnClickListener { hide() }
            }
            headerRow.addView(closeBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
            root.addView(headerRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            // 2. Interval / Wait-before row + [ms | s] toggle
            intervalLabel = sectionLabel(
                if (isStepEdit) {
                    context.getString(R.string.steps_wait_before_ms_label)
                } else {
                    context.getString(R.string.target_popover_interval_label)
                },
            )
            root.addView(intervalLabel)

            val initialIntervalMs = if (isStepEdit && editedStep != null) {
                (editedStep.waitBeforeNanos / NANOS_PER_MS).coerceAtLeast(0L)
            } else {
                val initialPeriodNanos = if (targetIndex != null &&
                    initialConfig.pointPeriodsNanos.size == initialConfig.points.size
                ) {
                    initialConfig.pointPeriodsNanos[targetIndex]
                } else {
                    initialConfig.periodNanos
                }
                (initialPeriodNanos / NANOS_PER_MS).coerceAtLeast(1L)
            }

            val intervalRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            intervalInput = numericInput(initialIntervalMs.toString())
            intervalRow.addView(
                intervalInput,
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) },
            )
            unitToggleBtn = Button(context).apply {
                isAllCaps = false
                text = context.getString(R.string.unit_ms)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setOnClickListener { toggleUnit() }
            }
            intervalRow.addView(unitToggleBtn, LinearLayout.LayoutParams(dp(64), dp(48)))
            root.addView(intervalRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            // 3. Preset chips (25ms, 50ms, 100ms, 500ms)
            val presetRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            val msUnit = context.getString(R.string.unit_ms)
            for (idx in PRESET_MS.indices) {
                val preset = PRESET_MS[idx]
                val chip = Button(context).apply {
                    isAllCaps = false
                    typeface = Typeface.MONOSPACE
                    fontFeatureSettings = "tnum"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    text = String.format(Locale.US, "%d %s", preset, msUnit)
                    setPadding(dp(4), 0, dp(4), 0)
                    setOnClickListener {
                        unitInSeconds = false
                        unitToggleBtn.text = msUnit
                        intervalInput.setText(preset.toString())
                        updateFastIntervalNote()
                    }
                }
                val lp = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    if (idx < PRESET_MS.lastIndex) marginEnd = dp(4)
                }
                presetButtons.add(chip)
                presetRow.addView(chip, lp)
            }
            root.addView(presetRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            // 4. < 40ms note
            fastNoteText = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, dp(6), 0, 0)
                text = context.getString(R.string.target_popover_fast_interval_note)
            }
            root.addView(fastNoteText)
            intervalInput.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    updateFastIntervalNote()
                }
            })

            // 5. Hold duration row
            durationLabel = sectionLabel(context.getString(R.string.target_popover_duration_label))
            root.addView(durationLabel)
            val initialHoldNanos = if (isStepEdit && editedStep != null) {
                editedStep.holdDurationNanos
            } else {
                initialConfig.contactDurationNanos
            }
            val durationMs = (initialHoldNanos / NANOS_PER_MS).coerceAtLeast(MIN_DURATION_MS)
            durationInput = numericInput(durationMs.toString())
            durationInput.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    updateFastIntervalNote()
                }
            })
            root.addView(durationInput, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
            updateFastIntervalNote()

            // 6. Global-mode Humanizer section
            if (targetIndex == null) {
                val hSection = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(12), 0, 0)
                }
                val switchRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val hLabel = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                    text = context.getString(R.string.humanizer_enabled_label)
                }
                val hSwitch = Switch(context).apply {
                    isChecked = initialConfig.humanizer.enabled
                    minimumHeight = dp(48)
                }
                switchRow.addView(hLabel, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                switchRow.addView(hSwitch, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
                hSection.addView(switchRow)

                val fieldsRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(4), 0, 0)
                }
                val radCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val rLabel = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    text = context.getString(R.string.field_radius)
                }
                val rInput = numericInput(initialConfig.humanizer.radiusPx.toString())
                radCol.addView(rLabel)
                radCol.addView(rInput, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))

                val devCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val dLabel = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    text = context.getString(R.string.field_deviation)
                }
                val pct = (initialConfig.humanizer.intervalDeviationFraction * PERCENT_SCALE).roundToInt()
                val dInput = numericInput(pct.toString())
                devCol.addView(dLabel)
                devCol.addView(dInput, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))

                fieldsRow.addView(radCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
                fieldsRow.addView(devCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                hSection.addView(fieldsRow)

                humanizerSection = hSection
                humanizerLabel = hLabel
                humanizerSwitch = hSwitch
                radiusLabel = rLabel
                radiusInput = rInput
                deviationLabel = dLabel
                deviationInput = dInput
                root.addView(hSection)

                // 6b. Global-mode Looping + Smart Steps controls
                val lSection = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(10), 0, 0)
                }
                val isForever = initialConfig.repeatCount < 0 ||
                    (initialConfig.repeatCount == 0 && isContinuousMode)
                val loopRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val lfLabel = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                    text = context.getString(R.string.loop_forever_label)
                }
                val lcLabel = TextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    text = context.getString(R.string.loop_count_label)
                    setPadding(0, dp(4), 0, dp(2))
                }
                val initialCount = if (initialConfig.repeatCount > 0) initialConfig.repeatCount else 1
                val lcInput = numericInput(initialCount.toString()).apply {
                    isEnabled = !isForever
                    alpha = if (isForever) 0.45f else 1f
                }
                val lfSwitch = Switch(context).apply {
                    isChecked = isForever
                    minimumHeight = dp(48)
                    setOnCheckedChangeListener { _, checked ->
                        lcInput.isEnabled = !checked
                        lcInput.alpha = if (checked) 0.45f else 1f
                    }
                }
                loopRow.addView(lfLabel, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                loopRow.addView(lfSwitch, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
                lSection.addView(loopRow)
                lSection.addView(lcLabel)
                lSection.addView(lcInput, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))

                if (initialConfig.mode == ClickMode.Steps) {
                    val smartRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(6), 0, 0)
                    }
                    val sLabel = TextView(context).apply {
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        typeface = Typeface.DEFAULT_BOLD
                        text = context.getString(R.string.steps_smart_mode_label)
                    }
                    val sSwitch = Switch(context).apply {
                        isChecked = initialConfig.smartStepsEnabled
                        minimumHeight = dp(48)
                    }
                    smartRow.addView(sLabel, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    smartRow.addView(sSwitch, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
                    lSection.addView(smartRow)
                    smartStepsLabel = sLabel
                    smartStepsSwitch = sSwitch
                }

                loopSection = lSection
                loopForeverLabel = lfLabel
                loopForeverSwitch = lfSwitch
                loopCountLabel = lcLabel
                loopCountInput = lcInput
                root.addView(lSection)
            }

            // 7. Action buttons
            val actionsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(14), 0, 0)
            }
            val itemCount = if (initialConfig.mode == ClickMode.Steps) initialConfig.steps.size else initialConfig.points.size
            if (targetIndex != null && itemCount > 1) {
                val rm = Button(context).apply {
                    isAllCaps = false
                    text = context.getString(R.string.target_popover_remove)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setOnClickListener {
                        val idx = targetIndex
                        hide()
                        onRemoveTarget(idx)
                    }
                }
                removeBtn = rm
                actionsRow.addView(rm, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
            } else if (targetIndex == null && onCloseController != null) {
                val closeCtrl = Button(context).apply {
                    isAllCaps = false
                    text = context.getString(R.string.overlay_close)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setOnClickListener {
                        hide()
                        onCloseController.invoke()
                    }
                }
                removeBtn = closeCtrl
                actionsRow.addView(closeCtrl, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
            }
            doneBtn = Button(context).apply {
                isAllCaps = false
                typeface = Typeface.DEFAULT_BOLD
                text = context.getString(R.string.target_popover_done)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setOnClickListener { commitAndClose() }
            }
            actionsRow.addView(doneBtn, LinearLayout.LayoutParams(0, dp(48), 1f))
            root.addView(actionsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                hide()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                hide()
                return true
            }
            return super.onTouchEvent(event)
        }

        fun applyTokens(t: KlickerOverlayTokens) {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(CARD_RADIUS_DP).toFloat()
                setColor(t.surfaceArgb)
                setStroke(dp(1), t.borderArgb)
            }
            elevation = dp(12).toFloat()

            titleText.setTextColor(t.onSurfaceArgb)
            coordPill.setTextColor(t.targetReticleArgb)
            stepBadgeText?.setTextColor(
                if (initialConfig.steps.getOrNull(targetIndex ?: -1)?.smartTarget != null) {
                    t.readyArgb
                } else {
                    t.onSurfaceArgb
                },
            )
            intervalLabel.setTextColor(t.onSurfaceArgb)
            durationLabel.setTextColor(t.onSurfaceArgb)
            fastNoteText.setTextColor(t.warningArgb)

            val fieldBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(t.controlArgb)
                setStroke(dp(1), t.borderArgb)
            }
            for (input in listOfNotNull(intervalInput, durationInput, radiusInput, deviationInput, loopCountInput)) {
                input.setTextColor(t.onControlArgb)
                input.background = fieldBg.constantState?.newDrawable()?.mutate() ?: fieldBg
            }

            val chipBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(t.controlArgb)
                setStroke(dp(1), t.borderArgb)
            }
            for (btn in listOfNotNull(closeBtn, unitToggleBtn, removeBtn) + presetButtons) {
                btn.setTextColor(t.onControlArgb)
                btn.background = chipBg.constantState?.newDrawable()?.mutate() ?: chipBg
            }
            removeBtn?.setTextColor(t.emergencyStopArgb)

            doneBtn.setTextColor(t.onSurfaceArgb)
            doneBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(t.readyArgb)
                setStroke(dp(1), t.borderArgb)
            }
            // Ensure high contrast on the primary Done button against readyArgb.
            doneBtn.setTextColor(contrastTextFor(t.readyArgb, t.onSurfaceArgb, t.surfaceArgb))

            humanizerLabel?.setTextColor(t.onSurfaceArgb)
            radiusLabel?.setTextColor(t.onSurfaceArgb)
            deviationLabel?.setTextColor(t.onSurfaceArgb)
            loopForeverLabel?.setTextColor(t.onSurfaceArgb)
            loopCountLabel?.setTextColor(t.onSurfaceArgb)
            smartStepsLabel?.setTextColor(t.onSurfaceArgb)
        }

        private fun toggleUnit() {
            val currentMs = readIntervalMs()
            unitInSeconds = !unitInSeconds
            if (unitInSeconds) {
                unitToggleBtn.text = context.getString(R.string.unit_sec)
                val sec = (currentMs / MS_PER_SEC.toDouble()).coerceAtLeast(1.0).roundToInt()
                intervalInput.setText(sec.toString())
            } else {
                unitToggleBtn.text = context.getString(R.string.unit_ms)
                intervalInput.setText(currentMs.toString())
            }
            updateFastIntervalNote()
        }

        private fun readRawIntervalMs(): Long {
            val defaultVal = if (isStepEdit) 0L else DEFAULT_FALLBACK_MS
            val raw = intervalInput.text?.toString()?.trim()?.toLongOrNull() ?: defaultVal
            return if (unitInSeconds) raw * MS_PER_SEC else raw
        }

        private fun readRawDurationMs(): Long =
            durationInput.text?.toString()?.trim()?.toLongOrNull() ?: MIN_DURATION_MS

        private fun readIntervalMs(): Long =
            if (isStepEdit) {
                readRawIntervalMs().coerceAtLeast(0L)
            } else {
                readRawIntervalMs().coerceAtLeast(MIN_SAFE_INTERVAL_MS)
            }

        private fun updateFastIntervalNote() {
            val rawInterval = readRawIntervalMs()
            val rawDur = readRawDurationMs()
            if (isStepEdit) {
                if (rawDur < MIN_DURATION_MS || rawInterval < 0L) {
                    fastNoteText.text = context.getString(R.string.target_popover_safe_floor_note)
                    fastNoteText.visibility = VISIBLE
                } else {
                    fastNoteText.visibility = GONE
                }
                return
            }
            when {
                rawDur < MIN_DURATION_MS || rawInterval < MIN_SAFE_INTERVAL_MS || rawInterval <= rawDur -> {
                    fastNoteText.text = context.getString(R.string.target_popover_safe_floor_note)
                    fastNoteText.visibility = VISIBLE
                }
                rawInterval < FAST_INTERVAL_THRESHOLD_MS -> {
                    fastNoteText.text = context.getString(R.string.target_popover_fast_interval_note)
                    fastNoteText.visibility = VISIBLE
                }
                else -> {
                    fastNoteText.visibility = GONE
                }
            }
        }

        private fun commitAndClose() {
            val durationMs = readRawDurationMs().coerceAtLeast(MIN_DURATION_MS)
            val intervalMs = readIntervalMs()
            val newPeriodNanos = intervalMs * NANOS_PER_MS
            val newDurationNanos = durationMs * NANOS_PER_MS

            val updatedSteps = if (isStepEdit && targetIndex in initialConfig.steps.indices) {
                initialConfig.steps.toMutableList().apply {
                    val cur = this[targetIndex!!]
                    this[targetIndex] = cur.copy(
                        waitBeforeNanos = newPeriodNanos,
                        holdDurationNanos = newDurationNanos,
                    )
                }
            } else {
                initialConfig.steps
            }

            val updatedPeriods = if (targetIndex != null && initialConfig.mode == ClickMode.Multipoint) {
                val base = if (initialConfig.pointPeriodsNanos.size == initialConfig.points.size) {
                    initialConfig.pointPeriodsNanos.toMutableList()
                } else {
                    MutableList(initialConfig.points.size) { initialConfig.periodNanos }
                }
                if (targetIndex in base.indices) {
                    base[targetIndex] = newPeriodNanos
                }
                base
            } else {
                initialConfig.pointPeriodsNanos
            }

            val updatedHumanizer = if (targetIndex == null && humanizerSwitch != null) {
                val radiusPx = (radiusInput?.text?.toString()?.trim()?.toIntOrNull()
                    ?: initialConfig.humanizer.radiusPx).coerceAtLeast(0)
                val devPct = (deviationInput?.text?.toString()?.trim()?.toIntOrNull()
                    ?: (initialConfig.humanizer.intervalDeviationFraction * PERCENT_SCALE).roundToInt())
                    .coerceIn(0, PERCENT_MAX)
                HumanizerConfig(
                    enabled = humanizerSwitch?.isChecked ?: initialConfig.humanizer.enabled,
                    radiusPx = radiusPx,
                    intervalDeviationFraction = devPct / PERCENT_SCALE,
                    distribution = initialConfig.humanizer.distribution,
                )
            } else {
                initialConfig.humanizer
            }

            val updatedRepeatCount = if (targetIndex == null && loopForeverSwitch != null) {
                if (loopForeverSwitch!!.isChecked) {
                    if (isContinuousMode) 0 else -1
                } else {
                    (loopCountInput?.text?.toString()?.trim()?.toIntOrNull() ?: 1).coerceAtLeast(1)
                }
            } else {
                initialConfig.repeatCount
            }

            val updatedSmartSteps = if (targetIndex == null && smartStepsSwitch != null) {
                smartStepsSwitch!!.isChecked
            } else {
                initialConfig.smartStepsEnabled
            }

            val updatedRes = RunConfig.create(
                mode = initialConfig.mode,
                points = initialConfig.points,
                region = initialConfig.region,
                path = initialConfig.path,
                macro = initialConfig.macro,
                periodNanos = if (targetIndex == null) newPeriodNanos else initialConfig.periodNanos,
                contactDurationNanos = if (isStepEdit) initialConfig.contactDurationNanos else newDurationNanos,
                humanizer = updatedHumanizer,
                backendPreference = initialConfig.backendPreference,
                pointPeriodsNanos = updatedPeriods,
                pointPhasesNanos = initialConfig.pointPhasesNanos,
                perimeterStepPx = initialConfig.perimeterStepPx,
                repeatCount = updatedRepeatCount,
                steps = updatedSteps,
                smartStepsEnabled = updatedSmartSteps,
            )
            if (updatedRes is Result.Ok) {
                onApplyConfig(updatedRes.value)
            }
            hide()
        }

        private fun sectionLabel(labelText: String): TextView = TextView(context).apply {
            text = labelText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10), 0, dp(4))
        }

        private fun numericInput(initial: String): EditText = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setText(initial)
            setSelection(text.length)
        }

        private fun contrastTextFor(bgColor: Int, lightOption: Int, darkOption: Int): Int {
            val lum = Color.luminance(bgColor)
            return if (lum > LUMINANCE_THRESHOLD) darkOption else lightOption
        }
    }

    private inner class SaveCloseCardView(
        context: Context,
        activeProfileName: String?,
        private val onSaveProfile: (String) -> Unit,
        private val onCloseController: () -> Unit,
    ) : ScrollView(context) {
        private val root = LinearLayout(context)
        private val titleText: TextView
        private val closeBtn: Button
        private val nameLabel: TextView
        private val nameInput: EditText
        private val closeOverlayBtn: Button
        private val saveBtn: Button

        init {
            isFocusable = true
            isFocusableInTouchMode = true

            root.orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            root.setPadding(pad, pad, pad, pad)
            addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleText = TextView(context).apply {
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                text = context.getString(R.string.overlay_save_popover_title)
            }
            headerRow.addView(titleText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            closeBtn = Button(context).apply {
                text = CLOSE_GLYPH
                contentDescription = context.getString(R.string.overlay_close)
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setPadding(0, 0, 0, 0)
                setOnClickListener { hide() }
            }
            headerRow.addView(closeBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
            root.addView(headerRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

            nameLabel = TextView(context).apply {
                text = context.getString(R.string.overlay_save_popover_name_hint)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(10), 0, dp(4))
            }
            root.addView(nameLabel)

            nameInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                hint = context.getString(R.string.overlay_save_popover_name_hint)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                if (!activeProfileName.isNullOrBlank()) {
                    setText(activeProfileName)
                    setSelection(text.length)
                }
            }
            root.addView(nameInput, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))

            val actionsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(14), 0, 0)
            }
            closeOverlayBtn = Button(context).apply {
                isAllCaps = false
                text = context.getString(R.string.overlay_close)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setOnClickListener {
                    hide()
                    onCloseController()
                }
            }
            actionsRow.addView(closeOverlayBtn, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })

            saveBtn = Button(context).apply {
                isAllCaps = false
                typeface = Typeface.DEFAULT_BOLD
                text = context.getString(R.string.overlay_save_profile)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setOnClickListener {
                    val name = nameInput.text?.toString()?.trim().orEmpty()
                    if (name.isEmpty()) {
                        nameInput.requestFocus()
                        return@setOnClickListener
                    }
                    onSaveProfile(name)
                    Toast.makeText(context, R.string.overlay_profile_saved, Toast.LENGTH_SHORT).show()
                    hide()
                }
            }
            actionsRow.addView(saveBtn, LinearLayout.LayoutParams(0, dp(48), 1f))
            root.addView(actionsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                hide()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                hide()
                return true
            }
            return super.onTouchEvent(event)
        }

        fun applyTokens(t: KlickerOverlayTokens) {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(CARD_RADIUS_DP).toFloat()
                setColor(t.surfaceArgb)
                setStroke(dp(1), t.borderArgb)
            }
            elevation = dp(12).toFloat()

            titleText.setTextColor(t.onSurfaceArgb)
            nameLabel.setTextColor(t.onSurfaceArgb)
            nameInput.setTextColor(t.onControlArgb)
            nameInput.setHintTextColor(t.onSurfaceArgb and 0x00FFFFFF or 0x80000000.toInt())
            nameInput.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(t.controlArgb)
                setStroke(dp(1), t.borderArgb)
            }

            val chipBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(t.controlArgb)
                setStroke(dp(1), t.borderArgb)
            }
            closeBtn.setTextColor(t.onControlArgb)
            closeBtn.background = chipBg.constantState?.newDrawable()?.mutate() ?: chipBg

            closeOverlayBtn.setTextColor(t.emergencyStopArgb)
            closeOverlayBtn.background = chipBg.constantState?.newDrawable()?.mutate() ?: chipBg

            val lum = Color.luminance(t.readyArgb)
            saveBtn.setTextColor(if (lum > LUMINANCE_THRESHOLD) t.surfaceArgb else t.onSurfaceArgb)
            saveBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(t.readyArgb)
                setStroke(dp(1), t.borderArgb)
            }
        }
    }

    private companion object {
        private const val CARD_WIDTH_DP = 284
        private const val CARD_RADIUS_DP = 16
        private const val NANOS_PER_MS = 1_000_000L
        private const val MS_PER_SEC = 1000L
        private const val FAST_INTERVAL_THRESHOLD_MS = 40L
        private const val MIN_DURATION_MS = 1L
        private const val MIN_SAFE_INTERVAL_MS = 1L
        private const val DEFAULT_FALLBACK_MS = 50L
        private const val PERCENT_SCALE = 100.0
        private const val PERCENT_MAX = 100
        private const val LUMINANCE_THRESHOLD = 0.45f
        private const val CLOSE_GLYPH = "×"
        private val PRESET_MS = longArrayOf(25L, 50L, 100L, 500L)
    }
}
