package com.protoncracker.klicker.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.backend.BackendSelection
import com.protoncracker.klicker.engine.ModePlanners
import com.protoncracker.klicker.engine.RandomSource
import com.protoncracker.klicker.model.BackendId
import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen

private val presetTitleResIds: IntArray = intArrayOf(
    R.string.preset_reading_scroller,
    R.string.preset_hold_to_charge,
    R.string.preset_multi_zone_sweep,
    R.string.preset_burst_tapper,
)

private val presetDescResIds: IntArray = intArrayOf(
    R.string.preset_reading_scroller_desc,
    R.string.preset_hold_to_charge_desc,
    R.string.preset_multi_zone_sweep_desc,
    R.string.preset_burst_tapper_desc,
)

private val presetIconKinds: Array<KlickerIconKind> = arrayOf(
    KlickerIconKind.MoveDown,
    KlickerIconKind.Pause,
    KlickerIconKind.Modes,
    KlickerIconKind.Play,
)

private val modeIconKinds: Array<KlickerIconKind> = arrayOf(
    KlickerIconKind.Play,       // FreeRun
    KlickerIconKind.Modes,      // Multipoint
    KlickerIconKind.Check,      // Synchronous
    KlickerIconKind.Pause,      // LongClick
    KlickerIconKind.Recorder,   // Replay
    KlickerIconKind.MoveUp,     // SlidingClick
    KlickerIconKind.Backends,   // PerimeterClick
    KlickerIconKind.Harness,    // RegionClick
    KlickerIconKind.Steps,      // Steps
)

/** Per-mode configuration screen driven purely by ordinal-indexed modeUiSpecs (never a when chain). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
public fun ModeConfigScreen(
    wiring: Wiring,
    draft: DraftRunConfigState,
    selection: BackendSelection?,
    macros: List<Macro>,
    backendPreference: BackendPreference,
    screen: Screen,
    previewShowing: Boolean,
    onPickPoints: () -> Unit,
    onPickRegion: () -> Unit,
    onPickPath: () -> Unit,
    onSaveAsProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KlickerThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val fontScale = LocalDensity.current.fontScale
    val useSingleColumnPresets = config.screenWidthDp <= 380 && fontScale >= 1.15f
    val overlayShowing by wiring.overlayController.isShowingFlow.collectAsState()

    val spec = modeUiSpecs[draft.mode.ordinal]
    val caps = selection?.capabilities
    val validation = draft.validate(caps, screen, backendPreference)
    var previewError by remember { mutableStateOf<McError?>(null) }
    var launchError by remember { mutableStateOf<McError?>(null) }

    // Keep OverlayController's dry-run preview synchronized with live draft changes when enabled
    LaunchedEffect(
        previewShowing,
        draft.mode,
        draft.points,
        draft.region,
        draft.path,
        draft.macro,
        draft.humanizer,
        draft.steps.toList(),
        draft.smartStepsEnabled,
        draft.loopForever,
        draft.repeatCountText,
    ) {
        if (previewShowing) {
            when (val built = draft.buildRunConfig(backendPreference)) {
                is Result.Ok -> wiring.overlayController.setPreviewConfig(built.value)
                is Result.Err -> Unit
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        // Free built-in preset templates in 2x2 tactile grid (1x4 on narrow large-font displays)
        SectionCard {
            SectionHeader(title = stringResource(R.string.modes_presets_title))
            if (useSingleColumnPresets) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs)) {
                    ModePreset.entries.forEach { preset ->
                        PresetTile(
                            preset = preset,
                            selected = draft.activePreset == preset,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                draft.applyPreset(preset, screen)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs)) {
                    ModePreset.entries.chunked(2).forEach { rowPresets ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                        ) {
                            rowPresets.forEach { preset ->
                                PresetTile(
                                    preset = preset,
                                    selected = draft.activePreset == preset,
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        draft.applyPreset(preset, screen)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Mode selector
        SectionCard {
            SectionHeader(title = stringResource(R.string.modes_title))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            ) {
                ClickMode.entries.forEach { mode ->
                    val modeSpec = modeUiSpecs[mode.ordinal]
                    val isSelected = draft.mode == mode
                    Surface(
                        shape = Dimens.ShapeSm,
                        color = if (isSelected) scheme.primaryContainer else scheme.surfaceContainer,
                        contentColor = if (isSelected) scheme.onPrimaryContainer else scheme.onSurface,
                        border = BorderStroke(
                            Dimens.StrokeThin,
                            if (isSelected) scheme.primary else scheme.outlineVariant,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = Dimens.MinTouchTarget)
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (draft.mode != mode) {
                                        draft.loopForever = mode != ClickMode.Replay && mode != ClickMode.Steps
                                    }
                                    draft.mode = mode
                                    if (mode == ClickMode.Multipoint) {
                                        draft.syncMultipointSchedules(draft.points.size)
                                    }
                                },
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                        ) {
                            KlickerIcon(
                                kind = modeIconKinds[mode.ordinal],
                                tint = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                                contentDescription = null,
                                size = Dimens.IconSm,
                            )
                            Text(
                                text = stringResource(modeSpec.nameResId),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Text(
                text = stringResource(spec.descResId),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
        }

        // Mode-specific fields resolved via spec flags from ordinal table
        SectionCard {
            SectionHeader(title = stringResource(spec.nameResId))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .klickerExpandable(),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
            ) {
                if (spec.needsPoints) {
                    Text(
                        text = stringResource(R.string.mode_points_count_fmt, draft.points.size),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    KlickerPrimaryButton(
                        onClick = onPickPoints,
                        hapticType = HapticFeedbackType.TextHandleMove,
                    ) {
                        Text(text = stringResource(R.string.mode_pick_points_btn))
                    }
                }

                if (spec.needsSchedulePerPoint && draft.points.isNotEmpty()) {
                    draft.points.forEachIndexed { idx, _ ->
                        val periodStr = draft.pointPeriodsMsText.getOrNull(idx) ?: draft.periodMsText
                        val phaseStr = draft.pointPhasesMsText.getOrNull(idx) ?: "0"
                        val periodVal = periodStr.toLongOrNull() ?: 0L
                        val phaseVal = phaseStr.toLongOrNull() ?: 0L
                        val periodInvalid = periodStr.toLongOrNull()?.let { it <= 0L } ?: true
                        val phaseInvalid = phaseStr.toLongOrNull()?.let { it < 0L } ?: true

                        Text(
                            text = stringResource(
                                R.string.mode_point_schedule_fmt,
                                idx + 1,
                                periodVal,
                                phaseVal,
                            ),
                            style = KlickerTelemetryStyles.readout,
                        )
                        PairedNumericRow(
                            stacked = useSingleColumnPresets,
                            first = { fieldModifier ->
                                KlickerNumericField(
                                    value = periodStr,
                                    onValueChange = { draft.updatePointPeriod(idx, it) },
                                    labelResId = R.string.mode_period_ms_label,
                                    isError = periodInvalid,
                                    imeAction = ImeAction.Next,
                                    modifier = fieldModifier,
                                )
                            },
                            second = { fieldModifier ->
                                KlickerNumericField(
                                    value = phaseStr,
                                    onValueChange = { draft.updatePointPhase(idx, it) },
                                    labelResId = R.string.mode_phase_ms_label,
                                    isError = phaseInvalid,
                                    imeAction = ImeAction.Done,
                                    modifier = fieldModifier,
                                )
                            },
                        )
                    }
                }

                if (spec.needsRegion) {
                    val reg = draft.region
                    Text(
                        text = if (reg != null) {
                            stringResource(
                                R.string.mode_region_summary_fmt,
                                reg.left,
                                reg.top,
                                reg.right,
                                reg.bottom,
                            )
                        } else {
                            stringResource(R.string.mode_region_unset)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    KlickerPrimaryButton(
                        onClick = onPickRegion,
                        hapticType = HapticFeedbackType.TextHandleMove,
                    ) {
                        Text(text = stringResource(R.string.mode_pick_region_btn))
                    }
                }

                if (spec.needsPath) {
                    val p = draft.path
                    Text(
                        text = if (p != null) {
                            stringResource(R.string.mode_path_summary_fmt, p.size)
                        } else {
                            stringResource(R.string.mode_path_unset)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    KlickerPrimaryButton(
                        onClick = onPickPath,
                        hapticType = HapticFeedbackType.TextHandleMove,
                    ) {
                        Text(text = stringResource(R.string.mode_pick_path_btn))
                    }
                }

                if (spec.needsMacro) {
                    Text(
                        text = stringResource(R.string.mode_select_macro_label),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (macros.isEmpty()) {
                        Text(
                            text = stringResource(R.string.mode_no_macros_available),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    } else {
                        macros.forEach { macro ->
                            val isSelected = draft.macro?.id == macro.id
                            Surface(
                                shape = Dimens.ShapeSm,
                                color = if (isSelected) scheme.primaryContainer else scheme.surfaceContainer,
                                border = BorderStroke(
                                    Dimens.StrokeThin,
                                    if (isSelected) scheme.primary else scheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = Dimens.MinTouchTarget)
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            draft.macro = macro
                                        },
                                    ),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(Dimens.SpaceSm),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = null,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(
                                                R.string.mode_macro_selected_fmt,
                                                macro.name,
                                                macro.contacts.size,
                                            ),
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            text = stringResource(
                                                R.string.recorder_macro_meta_fmt,
                                                macro.contacts.size,
                                                macro.captureScreen.width,
                                                macro.captureScreen.height,
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = scheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Explicit rescale warning and factor + ReplayPlanner screen-changed refusal surfacing
                    val selectedMacro = draft.macro
                    if (selectedMacro != null) {
                        val cw = selectedMacro.captureScreen.width
                        val ch = selectedMacro.captureScreen.height
                        if (cw == screen.width && ch == screen.height) {
                            Text(
                                text = stringResource(R.string.mode_macro_same_screen),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.ready,
                            )
                        } else {
                            val sx = screen.width.toDouble() / cw.toDouble()
                            val sy = screen.height.toDouble() / ch.toDouble()
                            Text(
                                text = stringResource(
                                    R.string.mode_macro_rescale_warning_fmt,
                                    cw,
                                    ch,
                                    screen.width,
                                    screen.height,
                                    sx,
                                    sy,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.warning,
                            )
                        }
                        if (validation is Result.Ok && caps != null) {
                            val rnd = RandomSource.create(1L)
                            if (rnd is Result.Ok) {
                                val planRes = ModePlanners.plan(validation.value, caps, screen, rnd.value)
                                if (planRes is Result.Err) {
                                    Text(
                                        text = mcErrorText(planRes.error),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.danger,
                                    )
                                }
                            }
                        }
                    }
                }

                val periodInvalid = draft.periodMsText.toLongOrNull()?.let { it <= 0L } ?: true
                val durationInvalid = draft.contactDurationMsText.toLongOrNull()?.let { it <= 0L } ?: true
                val stepInvalid = draft.perimeterStepPxText.toIntOrNull()?.let { it <= 0 } ?: true

                if (spec.needsPeriod && spec.needsContactDuration) {
                    PairedNumericRow(
                        stacked = useSingleColumnPresets,
                        first = { fieldModifier ->
                            KlickerNumericField(
                                value = draft.periodMsText,
                                onValueChange = { draft.periodMsText = it },
                                labelResId = R.string.mode_period_ms_label,
                                isError = periodInvalid,
                                imeAction = ImeAction.Next,
                                modifier = fieldModifier,
                            )
                        },
                        second = { fieldModifier ->
                            KlickerNumericField(
                                value = draft.contactDurationMsText,
                                onValueChange = { draft.contactDurationMsText = it },
                                labelResId = R.string.mode_contact_duration_ms_label,
                                isError = durationInvalid,
                                imeAction = if (spec.needsPerimeterStep) ImeAction.Next else ImeAction.Done,
                                modifier = fieldModifier,
                            )
                        },
                    )
                } else {
                    if (spec.needsPeriod) {
                        KlickerNumericField(
                            value = draft.periodMsText,
                            onValueChange = { draft.periodMsText = it },
                            labelResId = R.string.mode_period_ms_label,
                            isError = periodInvalid,
                            imeAction = if (spec.needsPerimeterStep) ImeAction.Next else ImeAction.Done,
                        )
                    }
                    if (spec.needsContactDuration) {
                        KlickerNumericField(
                            value = draft.contactDurationMsText,
                            onValueChange = { draft.contactDurationMsText = it },
                            labelResId = R.string.mode_contact_duration_ms_label,
                            isError = durationInvalid,
                            imeAction = if (spec.needsPerimeterStep) ImeAction.Next else ImeAction.Done,
                        )
                    }
                }

                if (spec.needsPerimeterStep) {
                    KlickerNumericField(
                        value = draft.perimeterStepPxText,
                        onValueChange = { draft.perimeterStepPxText = it },
                        labelResId = R.string.mode_perimeter_step_px_label,
                        isError = stepInvalid,
                        imeAction = ImeAction.Done,
                    )
                }

                if (spec.needsSteps) {
                    SwitchRow(
                        title = stringResource(R.string.steps_smart_mode_label),
                        subtitle = stringResource(R.string.steps_smart_mode_desc),
                        checked = draft.smartStepsEnabled,
                        onCheckedChange = { draft.smartStepsEnabled = it },
                    )

                    if (draft.steps.isEmpty()) {
                        EmptyStateView(
                            iconKind = KlickerIconKind.Steps,
                            bodyResId = R.string.steps_empty_hint,
                        )
                    } else {
                        draft.steps.forEachIndexed { idx, step ->
                            val waitInvalid = step.waitBeforeMsText.toLongOrNull()?.let { it < 0L } ?: true
                            val holdInvalid = step.holdMsText.toLongOrNull()?.let { it <= 0L } ?: true
                            val maxX = (screen.width - 1).coerceAtLeast(0)
                            val maxY = (screen.height - 1).coerceAtLeast(0)
                            Surface(
                                shape = Dimens.ShapeSm,
                                color = scheme.surfaceContainer,
                                border = BorderStroke(Dimens.StrokeThin, scheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(Dimens.SpaceSm),
                                    verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(R.string.steps_step_title_fmt, idx + 1),
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                            Text(
                                                text = "(${step.x}, ${step.y})",
                                                style = KlickerTelemetryStyles.readout,
                                                color = scheme.onSurfaceVariant,
                                            )
                                        }
                                        StatusBadge(
                                            label = stringResource(
                                                if (step.smartTarget != null) {
                                                    R.string.steps_smart_locked_badge
                                                } else {
                                                    R.string.steps_manual_badge
                                                },
                                            ),
                                            containerColor = if (step.smartTarget != null) {
                                                colors.readyContainer
                                            } else {
                                                colors.neutralBadge
                                            },
                                            contentColor = if (step.smartTarget != null) {
                                                colors.onReadyContainer
                                            } else {
                                                colors.onNeutralBadge
                                            },
                                        )
                                        IconButton(
                                            onClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                if (idx in draft.steps.indices) {
                                                    draft.steps.removeAt(idx)
                                                }
                                            },
                                            modifier = Modifier.defaultMinSize(
                                                minWidth = Dimens.MinTouchTarget,
                                                minHeight = Dimens.MinTouchTarget,
                                            ),
                                        ) {
                                            KlickerIcon(
                                                kind = KlickerIconKind.Delete,
                                                tint = colors.danger,
                                                contentDescription = stringResource(R.string.action_delete),
                                            )
                                        }
                                    }

                                    PairedNumericRow(
                                        stacked = useSingleColumnPresets,
                                        first = { fieldModifier ->
                                            KlickerNumericField(
                                                value = step.x.toString(),
                                                onValueChange = { raw ->
                                                    val parsed = raw.trim().toIntOrNull()
                                                    if (parsed != null && idx in draft.steps.indices) {
                                                        draft.steps[idx] = step.copy(x = parsed.coerceIn(0, maxX))
                                                    }
                                                },
                                                labelResId = R.string.field_coord_x,
                                                imeAction = ImeAction.Next,
                                                modifier = fieldModifier,
                                            )
                                        },
                                        second = { fieldModifier ->
                                            KlickerNumericField(
                                                value = step.y.toString(),
                                                onValueChange = { raw ->
                                                    val parsed = raw.trim().toIntOrNull()
                                                    if (parsed != null && idx in draft.steps.indices) {
                                                        draft.steps[idx] = step.copy(y = parsed.coerceIn(0, maxY))
                                                    }
                                                },
                                                labelResId = R.string.field_coord_y,
                                                imeAction = ImeAction.Next,
                                                modifier = fieldModifier,
                                            )
                                        },
                                    )

                                    PairedNumericRow(
                                        stacked = useSingleColumnPresets,
                                        first = { fieldModifier ->
                                            KlickerNumericField(
                                                value = step.waitBeforeMsText,
                                                onValueChange = { raw ->
                                                    if (idx in draft.steps.indices) {
                                                        draft.steps[idx] = step.copy(waitBeforeMsText = raw)
                                                    }
                                                },
                                                labelResId = R.string.steps_wait_before_ms_label,
                                                isError = waitInvalid,
                                                imeAction = ImeAction.Next,
                                                modifier = fieldModifier,
                                            )
                                        },
                                        second = { fieldModifier ->
                                            KlickerNumericField(
                                                value = step.holdMsText,
                                                onValueChange = { raw ->
                                                    if (idx in draft.steps.indices) {
                                                        draft.steps[idx] = step.copy(holdMsText = raw)
                                                    }
                                                },
                                                labelResId = R.string.mode_contact_duration_ms_label,
                                                isError = holdInvalid,
                                                imeAction = ImeAction.Done,
                                                modifier = fieldModifier,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }

                    KlickerPrimaryButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            draft.steps.add(
                                DraftStep(
                                    x = screen.width / 2,
                                    y = screen.height / 2,
                                    waitBeforeMsText = "500",
                                    holdMsText = "10",
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = stringResource(R.string.steps_add_step))
                    }
                }
            }
        }

        // Looping configuration across all modes
        SectionCard {
            SectionHeader(title = stringResource(R.string.loop_section_title))
            SwitchRow(
                title = stringResource(R.string.loop_forever_label),
                checked = draft.loopForever,
                onCheckedChange = { draft.loopForever = it },
            )
            if (!draft.loopForever) {
                val loopInvalid = draft.repeatCountText.trim().toIntOrNull()?.let { it <= 0 } ?: true
                KlickerNumericField(
                    value = draft.repeatCountText,
                    onValueChange = { draft.repeatCountText = it },
                    labelResId = R.string.loop_count_label,
                    isError = loopInvalid,
                    imeAction = ImeAction.Done,
                )
            }
        }

        // Validation and backend comparison + Dry-Run Preview + Save as Profile
        SectionCard {
            SectionHeader(title = stringResource(R.string.mode_save_as_profile))
            when (validation) {
                is Result.Ok -> Text(
                    text = stringResource(R.string.status_config_legal),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.ready,
                )
                is Result.Err -> Text(
                    text = stringResource(R.string.status_config_illegal_fmt, mcErrorText(validation.error)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.danger,
                )
            }

            val a11yProbe = wiring.registry.probeResult(BackendId.Accessibility)
            val activeId = selection?.let {
                when (val idRes = it.backend.id) {
                    is Result.Ok -> idRes.value
                    is Result.Err -> BackendId.Accessibility
                }
            }
            if (activeId != null && activeId != BackendId.Accessibility && a11yProbe is Result.Ok) {
                val built = draft.buildRunConfig(backendPreference)
                if (built is Result.Ok) {
                    val floorVal = built.value.validate(a11yProbe.value, screen)
                    val activeLabel = stringResource(backendNameResIds[activeId.ordinal])
                    val floorLabel = stringResource(backendNameResIds[BackendId.Accessibility.ordinal])
                    Text(
                        text = stringResource(R.string.mode_backend_comparison_fmt, activeLabel, floorLabel),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    if (floorVal is Result.Err) {
                        Text(
                            text = mcErrorText(floorVal.error),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.warning,
                        )
                    }
                }
            }

            SwitchRow(
                title = stringResource(R.string.mode_preview_overlay_toggle),
                checked = previewShowing,
                onCheckedChange = { enable ->
                    previewError = null
                    if (!enable) {
                        wiring.overlayController.hidePreview()
                    } else {
                        when (val built = draft.buildRunConfig(backendPreference)) {
                            is Result.Err -> previewError = built.error
                            is Result.Ok -> {
                                val res = wiring.overlayController.showPreview(built.value)
                                if (res is Result.Err) previewError = res.error
                            }
                        }
                    }
                },
            )

            if (previewError != null) {
                Text(
                    text = mcErrorText(previewError!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }

            // Invariant: Launching the floating controller never auto-starts dispatch.
            KlickerPrimaryButton(
                onClick = {
                    launchError = null
                    if (overlayShowing) {
                        val res = wiring.overlayController.dismissSession()
                        if (res is Result.Err) launchError = res.error
                    } else {
                        when (val built = draft.buildRunConfig(backendPreference)) {
                            is Result.Err -> launchError = built.error
                            is Result.Ok -> {
                                if (!wiring.permissions.canDrawOverlays()) {
                                    val activity = context.findActivity()
                                    if (activity != null) {
                                        val permRes = wiring.permissions.openOverlaySettings(activity)
                                        if (permRes is Result.Err) launchError = permRes.error
                                    } else {
                                        val res = wiring.overlayController.launchSession(built.value, screen)
                                        if (res is Result.Err) launchError = res.error
                                    }
                                } else {
                                    val res = wiring.overlayController.launchSession(built.value, screen)
                                    if (res is Result.Err) launchError = res.error
                                }
                            }
                        }
                    }
                },
                hapticType = HapticFeedbackType.LongPress,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Dimens.MinTouchTarget + Dimens.SpaceXxs),
            ) {
                Text(
                    text = stringResource(
                        if (overlayShowing) R.string.launchpad_cta_close else R.string.action_launch_controller,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (launchError != null) {
                Text(
                    text = mcErrorText(launchError!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }

            KlickerSecondaryButton(
                onClick = onSaveAsProfile,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(R.string.mode_save_as_profile))
            }
        }
    }
}

@Composable
private fun PairedNumericRow(
    stacked: Boolean,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
) {
    if (stacked) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            first(Modifier.weight(1f))
            second(Modifier.weight(1f))
        }
    }
}

@Composable
private fun PresetTile(
    preset: ModePreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = Dimens.ShapeSm,
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainer,
        contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
        border = BorderStroke(
            Dimens.StrokeThin,
            if (selected) scheme.primary else scheme.outlineVariant,
        ),
        modifier = modifier
            .defaultMinSize(minHeight = Dimens.MinTouchTarget)
            .semantics { this.selected = selected },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            ) {
                KlickerIcon(
                    kind = presetIconKinds[preset.ordinal],
                    tint = if (selected) scheme.primary else scheme.onSurfaceVariant,
                    contentDescription = null,
                    size = Dimens.IconSm,
                )
                Text(
                    text = stringResource(presetTitleResIds[preset.ordinal]),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = stringResource(presetDescResIds[preset.ordinal]),
                style = MaterialTheme.typography.bodySmall,
                color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
