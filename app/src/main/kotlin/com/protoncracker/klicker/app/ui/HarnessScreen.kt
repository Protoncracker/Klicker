package com.protoncracker.klicker.app.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.backend.BackendSelection
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.model.BackendId
import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.roundToInt

private const val PULSE_ANIM_MS: Int = 260
private const val QUICK_TEST_PERIOD_NANOS: Long = 50_000_000L
private const val QUICK_TEST_CONTACT_NANOS: Long = 5_000_000L
private const val COMPACT_WIDTH_DP: Int = 380
private const val COMPACT_FONT_SCALE: Float = 1.15f
private const val PERMISSION_POLL_MS: Long = 1_000L
private const val BENCH_PAD_HEIGHT_DP: Int = 200

/** One-tap interval presets (milliseconds) shown in the Quick Interval strip. */
private val QUICK_INTERVAL_PRESETS_MS: IntArray = intArrayOf(25, 50, 100, 250)

/** Plain-language launchpad mode tiles: mode, title, one-line description. */
private class LaunchMode(val mode: ClickMode, val titleRes: Int, val descRes: Int)

private val LAUNCH_MODES: List<LaunchMode> = listOf(
    LaunchMode(ClickMode.FreeRun, R.string.launchpad_mode_single_title, R.string.launchpad_mode_single_desc),
    LaunchMode(ClickMode.Multipoint, R.string.launchpad_mode_multi_title, R.string.launchpad_mode_multi_desc),
    LaunchMode(ClickMode.SlidingClick, R.string.launchpad_mode_swipe_title, R.string.launchpad_mode_swipe_desc),
    LaunchMode(ClickMode.LongClick, R.string.launchpad_mode_hold_title, R.string.launchpad_mode_hold_desc),
)

private val STEPS_LAUNCH_MODE: LaunchMode = LaunchMode(
    ClickMode.Steps,
    R.string.mode_steps_name,
    R.string.mode_steps_desc,
)

/** Live snapshot of the two runtime grants the floating controller depends on. */
internal class PermissionReadiness(val a11yGranted: Boolean, val overlayGranted: Boolean) {
    val allGranted: Boolean get() = a11yGranted && overlayGranted
}

/**
 * Polls Accessibility-service binding and overlay grant at 1 Hz so screens advance on their own after the
 * user returns from system Settings. Contract: never throws; cancelled automatically with the composition.
 */
@Composable
internal fun rememberPermissionReadiness(): State<PermissionReadiness> {
    val context = LocalContext.current
    val state = remember {
        mutableStateOf(PermissionReadiness(KlickerService.current() != null, Settings.canDrawOverlays(context)))
    }
    LaunchedEffect(context) {
        while (isActive) {
            val a11y = KlickerService.current() != null
            val overlay = Settings.canDrawOverlays(context)
            val prev = state.value
            if (prev.a11yGranted != a11y || prev.overlayGranted != overlay) {
                state.value = PermissionReadiness(a11y, overlay)
            }
            delay(PERMISSION_POLL_MS)
        }
    }
    return state
}

/**
 * Hero Home Launchpad: permission readiness strip, 2×2 plain-language mode grid, quick interval presets,
 * a decisive Launch/Close Floating Controller CTA, quick shortcuts, and a collapsible live CPS bench.
 * All navigation callbacks default to no-ops so existing call sites stay source-compatible.
 */
@Composable
public fun HarnessScreen(
    wiring: Wiring,
    draft: DraftRunConfigState,
    selection: BackendSelection?,
    backendPreference: BackendPreference,
    screen: Screen,
    harnessCount: Long,
    harnessRateCps: Double,
    overlayShowing: Boolean,
    onOpenOnboarding: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenModes: () -> Unit = {},
    onOpenProfiles: () -> Unit = {},
    onOpenRecorder: () -> Unit = {},
    onOpenCosmetics: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = KlickerThemeTokens.colors
    val config = LocalConfiguration.current
    val compactStack = config.screenWidthDp <= COMPACT_WIDTH_DP && config.fontScale >= COMPACT_FONT_SCALE
    val readiness by rememberPermissionReadiness()

    var launchError by remember { mutableStateOf<McError?>(null) }
    var benchExpanded by rememberSaveable { mutableStateOf(false) }

    val openA11ySettings: () -> Unit = {
        val activity = context.findActivity()
        if (activity != null) {
            val res = wiring.permissions.openAccessibilitySettings(activity)
            if (res is Result.Err) launchError = res.error
        }
    }
    val openOverlaySettings: () -> Unit = {
        val activity = context.findActivity()
        if (activity != null) {
            val res = wiring.permissions.openOverlaySettings(activity)
            if (res is Result.Err) launchError = res.error
        }
    }

    val launchController: () -> Unit = launch@{
        launchError = null
        if (!readiness.a11yGranted) {
            openA11ySettings()
            return@launch
        }
        if (!readiness.overlayGranted) {
            openOverlaySettings()
            return@launch
        }
        val seeded = ensureLaunchGeometry(draft, screen)
        if (seeded is Result.Err) {
            launchError = seeded.error
            return@launch
        }
        when (val v = draft.validate(selection?.capabilities, screen, backendPreference)) {
            is Result.Err -> launchError = v.error
            is Result.Ok -> {
                val launched = wiring.overlayController.launchSession(v.value.value, screen, draft.loadedProfileId)
                if (launched is Result.Err) launchError = launched.error
            }
        }
    }
    val closeController: () -> Unit = {
        launchError = null
        val res = wiring.overlayController.dismissSession()
        if (res is Result.Err) launchError = res.error
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        // 1. Compact permission readiness strip — vanishes once both grants are in place
        Column(modifier = Modifier.klickerExpandable()) {
            if (!readiness.allGranted) {
                ReadinessStrip(
                    a11yGranted = readiness.a11yGranted,
                    onEnableA11y = openA11ySettings,
                    onEnableOverlay = openOverlaySettings,
                    onOpenOnboarding = onOpenOnboarding,
                )
            }
        }

        // 2. Hero mode launchpad
        SectionCard {
            SectionHeader(
                title = stringResource(R.string.launchpad_title),
                trailing = if (overlayShowing) {
                    {
                        StatusBadge(
                            label = stringResource(R.string.status_ready_pill),
                            containerColor = colors.readyContainer,
                            contentColor = colors.onReadyContainer,
                            iconKind = KlickerIconKind.Check,
                        )
                    }
                } else {
                    null
                },
            )

            ModeGrid(
                selected = draft.mode,
                compactStack = compactStack,
                onSelect = { mode -> selectLaunchMode(draft, mode) },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = Dimens.MinTouchTarget)
                    .clip(Dimens.ShapeSm)
                    .clickable(role = Role.Button, onClick = onOpenModes)
                    .padding(horizontal = Dimens.SpaceXs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            ) {
                KlickerIcon(
                    kind = KlickerIconKind.Modes,
                    tint = MaterialTheme.colorScheme.primary,
                    contentDescription = null,
                    size = Dimens.IconSm,
                )
                Text(
                    text = stringResource(R.string.launchpad_advanced_modes_link),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "→",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            QuickIntervalStrip(
                currentText = draft.periodMsText,
                compactStack = compactStack,
                onPick = { ms -> applyQuickInterval(draft, ms) },
            )

            if (overlayShowing) {
                KlickerSecondaryButton(
                    onClick = closeController,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.LargeTouchTarget),
                ) {
                    CtaContent(
                        iconKind = KlickerIconKind.Stop,
                        iconTint = MaterialTheme.colorScheme.onSurface,
                        label = stringResource(R.string.launchpad_cta_close),
                    )
                }
            } else {
                KlickerPrimaryButton(
                    onClick = launchController,
                    hapticType = HapticFeedbackType.LongPress,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.LargeTouchTarget),
                ) {
                    CtaContent(
                        iconKind = KlickerIconKind.Play,
                        iconTint = MaterialTheme.colorScheme.onPrimary,
                        label = stringResource(R.string.launchpad_cta_launch),
                    )
                }
            }

            Column(modifier = Modifier.klickerExpandable()) {
                val err = launchError
                if (err != null) {
                    Text(
                        text = mcErrorText(err),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
            }
        }

        // 3. Quick shortcuts
        ShortcutStrip(
            compactStack = compactStack,
            onOpenProfiles = onOpenProfiles,
            onOpenRecorder = onOpenRecorder,
            onOpenCosmetics = onOpenCosmetics,
        )

        // 4. Collapsible live CPS test bench
        SectionCard(modifier = Modifier.klickerExpandable()) {
            BenchHeader(
                expanded = benchExpanded,
                onToggle = { benchExpanded = !benchExpanded },
            )
            if (benchExpanded) {
                CpsBenchBody(
                    wiring = wiring,
                    draft = draft,
                    selection = selection,
                    backendPreference = backendPreference,
                    screen = screen,
                    harnessCount = harnessCount,
                    harnessRateCps = harnessRateCps,
                    compactStack = compactStack,
                )
            }
        }
    }
}

@Composable
private fun ReadinessStrip(
    a11yGranted: Boolean,
    onEnableA11y: () -> Unit,
    onEnableOverlay: () -> Unit,
    onOpenOnboarding: () -> Unit,
) {
    val colors = KlickerThemeTokens.colors
    SectionCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KlickerIcon(
                kind = KlickerIconKind.Warning,
                tint = colors.warning,
                contentDescription = null,
                size = Dimens.IconMd,
            )
            Text(
                text = stringResource(R.string.launchpad_ready_missing_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .semantics { heading() },
            )
            StatusBadge(
                label = stringResource(R.string.label_missing),
                containerColor = colors.warningContainer,
                contentColor = colors.onWarningContainer,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            KlickerPrimaryButton(
                onClick = if (a11yGranted) onEnableOverlay else onEnableA11y,
                hapticType = HapticFeedbackType.TextHandleMove,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                Text(
                    text = stringResource(
                        if (a11yGranted) R.string.launchpad_ready_enable_overlay else R.string.launchpad_ready_enable_a11y,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            KlickerSecondaryButton(
                onClick = onOpenOnboarding,
                modifier = Modifier.fillMaxHeight(),
            ) {
                KlickerIcon(
                    kind = KlickerIconKind.Onboarding,
                    tint = MaterialTheme.colorScheme.onSurface,
                    contentDescription = stringResource(R.string.nav_onboarding),
                    size = Dimens.IconMd,
                )
            }
        }
    }
}

@Composable
private fun ModeGrid(
    selected: ClickMode,
    compactStack: Boolean,
    onSelect: (ClickMode) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        if (compactStack) {
            for (item in LAUNCH_MODES) {
                ModeTile(
                    item = item,
                    selected = selected == item.mode,
                    onSelect = onSelect,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            for (row in 0 until 2) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    for (col in 0 until 2) {
                        val item = LAUNCH_MODES[row * 2 + col]
                        ModeTile(
                            item = item,
                            selected = selected == item.mode,
                            onSelect = onSelect,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }
        }
        ModeTile(
            item = STEPS_LAUNCH_MODE,
            selected = selected == STEPS_LAUNCH_MODE.mode,
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ModeTile(
    item: LaunchMode,
    selected: Boolean,
    onSelect: (ClickMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    val accent = if (selected) scheme.primary else scheme.onSurfaceVariant
    Surface(
        shape = Dimens.ShapeSm,
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainer,
        contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
        border = BorderStroke(Dimens.StrokeThin, if (selected) scheme.primary else scheme.outlineVariant),
        modifier = modifier
            .defaultMinSize(minHeight = Dimens.MinTouchTarget)
            .clip(Dimens.ShapeSm)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = {
                    if (!selected) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelect(item.mode)
                },
            ),
    ) {
        Column(
            modifier = Modifier.padding(Dimens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            ) {
                ModeGlyph(mode = item.mode, tint = accent)
                Text(
                    text = stringResource(item.titleRes),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = stringResource(item.descRes),
                style = MaterialTheme.typography.bodySmall,
                color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
            )
        }
    }
}

/** Tiny Canvas glyph per launch mode: reticle, numbered chain, swipe vector, sustained press. */
@Composable
private fun ModeGlyph(mode: ClickMode, tint: Color) {
    Canvas(modifier = Modifier.size(Dimens.IconLg)) {
        val stroke = Dimens.StrokeMedium.toPx()
        val w = size.width
        val h = size.height
        val c = Offset(w / 2f, h / 2f)
        when (mode) {
            ClickMode.Multipoint -> {
                val r = w * 0.14f
                val a = Offset(w * 0.18f, h * 0.70f)
                val b = Offset(w * 0.50f, h * 0.30f)
                val d = Offset(w * 0.82f, h * 0.70f)
                drawLine(tint.copy(alpha = 0.5f), a, b, strokeWidth = stroke * 0.6f)
                drawLine(tint.copy(alpha = 0.5f), b, d, strokeWidth = stroke * 0.6f)
                drawCircle(tint, radius = r, center = a)
                drawCircle(tint, radius = r, center = b)
                drawCircle(tint, radius = r, center = d)
            }
            ClickMode.SlidingClick -> {
                val start = Offset(w * 0.18f, h * 0.78f)
                val end = Offset(w * 0.80f, h * 0.22f)
                drawCircle(tint, radius = w * 0.12f, center = start)
                drawLine(tint, start, end, strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(tint, end, Offset(end.x - w * 0.28f, end.y), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(tint, end, Offset(end.x, end.y + h * 0.28f), strokeWidth = stroke, cap = StrokeCap.Round)
            }
            ClickMode.LongClick -> {
                drawCircle(tint.copy(alpha = 0.35f), radius = w * 0.46f, center = c, style = Stroke(width = stroke * 0.6f))
                drawCircle(tint.copy(alpha = 0.65f), radius = w * 0.32f, center = c, style = Stroke(width = stroke))
                drawCircle(tint, radius = w * 0.16f, center = c)
            }
            ClickMode.Steps -> {
                val r = w * 0.08f
                drawCircle(tint, radius = r, center = Offset(w * 0.22f, h * 0.26f))
                drawLine(tint, Offset(w * 0.40f, h * 0.26f), Offset(w * 0.84f, h * 0.26f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawCircle(tint, radius = r, center = Offset(w * 0.22f, h * 0.50f))
                drawLine(tint, Offset(w * 0.40f, h * 0.50f), Offset(w * 0.84f, h * 0.50f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawCircle(tint, radius = r, center = Offset(w * 0.22f, h * 0.74f))
                drawLine(tint, Offset(w * 0.40f, h * 0.74f), Offset(w * 0.84f, h * 0.74f), strokeWidth = stroke, cap = StrokeCap.Round)
            }
            else -> {
                drawCircle(tint, radius = w * 0.36f, center = c, style = Stroke(width = stroke))
                val tick = w * 0.14f
                drawLine(tint, Offset(c.x, 0f), Offset(c.x, tick), strokeWidth = stroke)
                drawLine(tint, Offset(c.x, h - tick), Offset(c.x, h), strokeWidth = stroke)
                drawLine(tint, Offset(0f, c.y), Offset(tick, c.y), strokeWidth = stroke)
                drawLine(tint, Offset(w - tick, c.y), Offset(w, c.y), strokeWidth = stroke)
                drawCircle(tint, radius = w * 0.10f, center = c)
            }
        }
    }
}

@Composable
private fun QuickIntervalStrip(
    currentText: String,
    compactStack: Boolean,
    onPick: (Int) -> Unit,
) {
    val unit = stringResource(R.string.unit_ms)
    val current = currentText.trim().toIntOrNull()
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs)) {
        Text(
            text = stringResource(R.string.launchpad_quick_interval_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        val perRow = if (compactStack) 2 else QUICK_INTERVAL_PRESETS_MS.size
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            var start = 0
            while (start < QUICK_INTERVAL_PRESETS_MS.size) {
                val end = minOf(start + perRow, QUICK_INTERVAL_PRESETS_MS.size)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                ) {
                    for (i in start until end) {
                        val ms = QUICK_INTERVAL_PRESETS_MS[i]
                        IntervalChip(
                            label = "$ms $unit",
                            selected = current == ms,
                            onClick = { onPick(ms) },
                        )
                    }
                }
                start = end
            }
        }
    }
}

@Composable
private fun RowScope.IntervalChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = Dimens.ShapeSm,
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainer,
        contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
        border = BorderStroke(Dimens.StrokeThin, if (selected) scheme.primary else scheme.outlineVariant),
        modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = Dimens.MinTouchTarget)
            .clip(Dimens.ShapeSm)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            ),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = Dimens.SpaceXxs)) {
            Text(
                text = label,
                style = KlickerTelemetryStyles.readout,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun RowScope.CtaContent(iconKind: KlickerIconKind, iconTint: Color, label: String) {
    KlickerIcon(
        kind = iconKind,
        tint = iconTint,
        contentDescription = null,
        size = Dimens.IconMd,
    )
    Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .padding(start = Dimens.SpaceXs)
            .weight(1f, fill = false),
    )
}

@Composable
private fun ShortcutStrip(
    compactStack: Boolean,
    onOpenProfiles: () -> Unit,
    onOpenRecorder: () -> Unit,
    onOpenCosmetics: () -> Unit,
) {
    val profiles = stringResource(R.string.launchpad_shortcut_profiles)
    val recorder = stringResource(R.string.launchpad_shortcut_recorder)
    val themes = stringResource(R.string.launchpad_shortcut_themes)
    if (compactStack) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            ShortcutTile(KlickerIconKind.Profiles, profiles, onOpenProfiles, Modifier.fillMaxWidth())
            ShortcutTile(KlickerIconKind.Recorder, recorder, onOpenRecorder, Modifier.fillMaxWidth())
            ShortcutTile(KlickerIconKind.Cosmetics, themes, onOpenCosmetics, Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            ShortcutTile(KlickerIconKind.Profiles, profiles, onOpenProfiles, Modifier.weight(1f).fillMaxHeight())
            ShortcutTile(KlickerIconKind.Recorder, recorder, onOpenRecorder, Modifier.weight(1f).fillMaxHeight())
            ShortcutTile(KlickerIconKind.Cosmetics, themes, onOpenCosmetics, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun ShortcutTile(
    iconKind: KlickerIconKind,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = Dimens.ShapeSm,
        color = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface,
        border = BorderStroke(Dimens.StrokeThin, scheme.outlineVariant),
        modifier = modifier
            .defaultMinSize(minHeight = Dimens.LargeTouchTarget)
            .clip(Dimens.ShapeSm)
            .clickable(role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs, Alignment.CenterHorizontally),
        ) {
            KlickerIcon(
                kind = iconKind,
                tint = scheme.primary,
                contentDescription = null,
                size = Dimens.IconMd,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun BenchHeader(expanded: Boolean, onToggle: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Dimens.MinTouchTarget)
            .clip(Dimens.ShapeSm)
            .clickable(role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggle()
            }
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        KlickerIcon(
            kind = KlickerIconKind.Harness,
            tint = MaterialTheme.colorScheme.primary,
            contentDescription = null,
            size = Dimens.IconMd,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
        ) {
            Text(
                text = stringResource(R.string.launchpad_cps_bench_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.launchpad_cps_bench_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        KlickerIcon(
            kind = if (expanded) KlickerIconKind.MoveUp else KlickerIconKind.MoveDown,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            contentDescription = null,
            size = Dimens.IconMd,
        )
    }
}

@Composable
private fun CpsBenchBody(
    wiring: Wiring,
    draft: DraftRunConfigState,
    selection: BackendSelection?,
    backendPreference: BackendPreference,
    screen: Screen,
    harnessCount: Long,
    harnessRateCps: Double,
    compactStack: Boolean,
) {
    val colors = KlickerThemeTokens.colors
    val reducedMotion = KlickerThemeTokens.reducedMotion

    val initialCenter = Point(screen.width / 2, screen.height / 2)
    var padOrigin by remember { mutableStateOf(IntOffset.Zero) }
    var padCenter by remember { mutableStateOf(initialCenter) }
    var lastContactPoint by remember { mutableStateOf<Point?>(null) }
    var quickTestError by remember { mutableStateOf<McError?>(null) }

    val pulseProgress = remember { Animatable(0f) }
    LaunchedEffect(harnessCount, reducedMotion) {
        if (harnessCount > 0L && !reducedMotion) {
            pulseProgress.snapTo(1f)
            pulseProgress.animateTo(0f, tween(durationMillis = PULSE_ANIM_MS))
        } else {
            pulseProgress.snapTo(0f)
        }
    }

    // Calibrated precision reticle tap surface counting every physical down event (human or injected)
    val reticleCd = stringResource(R.string.harness_reticle_label)
    val readoutPoint = lastContactPoint ?: padCenter
    Surface(
        color = colors.canvasBackground,
        shape = Dimens.ShapeMd,
        border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .height(BENCH_PAD_HEIGHT_DP.dp)
            .onGloballyPositioned { coords ->
                val size: IntSize = coords.size
                val pos = coords.positionOnScreen()
                padOrigin = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                val maxX = (screen.width - 1).coerceAtLeast(0)
                val maxY = (screen.height - 1).coerceAtLeast(0)
                val cx = (pos.x + size.width / 2f).roundToInt().coerceIn(0, maxX)
                val cy = (pos.y + size.height / 2f).roundToInt().coerceIn(0, maxY)
                padCenter = Point(cx, cy)
            }
            .pointerInput(screen) {
                val maxX = (screen.width - 1).coerceAtLeast(0)
                val maxY = (screen.height - 1).coerceAtLeast(0)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val px = (padOrigin.x + down.position.x).roundToInt().coerceIn(0, maxX)
                    val py = (padOrigin.y + down.position.y).roundToInt().coerceIn(0, maxY)
                    lastContactPoint = Point(px, py)
                    wiring.recordHarnessContact()
                }
            }
            .semantics {
                role = Role.Button
                contentDescription = reticleCd
                onClick {
                    wiring.recordHarnessContact()
                    true
                }
            },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = Dimens.StrokeThin.toPx()
                val halfW = size.width * 0.5f
                val halfH = size.height * 0.5f
                for (k in 1..3) {
                    val fx = size.width * k * 0.25f
                    val fy = size.height * k * 0.25f
                    drawLine(colors.canvasGrid, Offset(fx, 0f), Offset(fx, size.height), strokeWidth = strokePx)
                    drawLine(colors.canvasGrid, Offset(0f, fy), Offset(size.width, fy), strokeWidth = strokePx)
                }

                val center = Offset(halfW, halfH)
                val innerRadius = Dimens.SpaceLg.toPx()
                val outerRadius = Dimens.LargeTouchTarget.toPx()
                val crosshairSpan = Dimens.SpaceMd.toPx()
                drawCircle(colors.targetReticle.copy(alpha = 0.35f), outerRadius, center, style = Stroke(width = strokePx))
                drawCircle(colors.targetReticle.copy(alpha = 0.75f), innerRadius, center, style = Stroke(width = strokePx))
                drawLine(colors.targetReticle, Offset(halfW - crosshairSpan, halfH), Offset(halfW + crosshairSpan, halfH), strokeWidth = strokePx)
                drawLine(colors.targetReticle, Offset(halfW, halfH - crosshairSpan), Offset(halfW, halfH + crosshairSpan), strokeWidth = strokePx)

                val pulse = pulseProgress.value
                if (pulse > 0f) {
                    val expand = innerRadius + (outerRadius - innerRadius) * (1f - pulse)
                    drawCircle(
                        color = colors.targetReticle.copy(alpha = pulse * 0.65f),
                        radius = expand,
                        center = center,
                        style = Stroke(width = Dimens.StrokeMedium.toPx()),
                    )
                }
            }

            Surface(
                shape = Dimens.ShapeXs,
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(Dimens.SpaceXs),
            ) {
                Text(
                    text = formatPointCoords(readoutPoint),
                    style = KlickerTelemetryStyles.readout,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = Dimens.SpaceXs, vertical = Dimens.SpaceXxs),
                )
            }

            Text(
                text = stringResource(R.string.harness_tap_surface_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = Dimens.SpaceMd, vertical = Dimens.SpaceSm),
            )
        }
    }

    val rateUnit = extractRateUnit(stringResource(R.string.harness_measured_rate_fmt, 0.0))
    val contactsLabel = stringResource(R.string.harness_metric_contacts)
    val rateLabel = stringResource(R.string.harness_metric_rate)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        HarnessKpiTile(
            label = contactsLabel,
            value = formatContactCount(harnessCount),
            valueColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
        HarnessKpiTile(
            label = rateLabel,
            value = formatRateCps(harnessRateCps),
            valueColor = MaterialTheme.colorScheme.primary,
            unit = rateUnit,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
    }

    val triggerQuickTest: () -> Unit = {
        quickTestError = null
        val caps = selection?.capabilities
        if (caps == null) {
            quickTestError = ErrBackend.Unavailable(BackendId.Accessibility, "no_backend")
        } else {
            draft.mode = ClickMode.FreeRun
            draft.updatePoints(listOf(padCenter), screen)
            val raw = RunConfig.create(
                mode = ClickMode.FreeRun,
                points = listOf(padCenter),
                periodNanos = QUICK_TEST_PERIOD_NANOS,
                contactDurationNanos = QUICK_TEST_CONTACT_NANOS,
                humanizer = draft.humanizer,
                backendPreference = backendPreference,
            )
            when (raw) {
                is Result.Err -> quickTestError = raw.error
                is Result.Ok -> when (val valRes = raw.value.validate(caps, screen)) {
                    is Result.Err -> quickTestError = valRes.error
                    is Result.Ok -> {
                        val armed = wiring.runController.arm(valRes.value.value, screen, null)
                        if (armed is Result.Err) {
                            quickTestError = armed.error
                        } else {
                            val started = wiring.runController.start()
                            if (started is Result.Err) quickTestError = started.error
                        }
                    }
                }
            }
        }
    }

    KlickerPrimaryButton(
        onClick = triggerQuickTest,
        hapticType = HapticFeedbackType.LongPress,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(R.string.harness_quick_test_freerun),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    KlickerSecondaryButton(
        onClick = { wiring.resetHarness() },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(R.string.harness_reset_counter),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

    val err = quickTestError
    if (err != null) {
        Text(
            text = mcErrorText(err),
            style = MaterialTheme.typography.bodySmall,
            color = colors.danger,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        )
    }
    // compactStack is accepted for future layout tuning; KPI tiles already fit 2-up at 360dp @ 1.3x via weight(1f).
    if (compactStack) Unit
}

@Composable
private fun HarnessKpiTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
    unit: String? = null,
) {
    Surface(
        shape = Dimens.ShapeSm,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
            ) {
                Text(
                    text = value,
                    style = KlickerTelemetryStyles.heroMetric,
                    color = valueColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!unit.isNullOrBlank()) {
                    Text(
                        text = unit,
                        style = KlickerTelemetryStyles.badge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = Dimens.SpaceXxs),
                    )
                }
            }
        }
    }
}

/** Switches the draft to a launchpad mode, keeping Multipoint per-point schedules aligned with the point count. */
private fun selectLaunchMode(draft: DraftRunConfigState, mode: ClickMode) {
    if (draft.mode == mode) return
    draft.mode = mode
    draft.activePreset = null
    draft.loopForever = mode != ClickMode.Replay && mode != ClickMode.Steps
    if (mode == ClickMode.Multipoint) {
        draft.syncMultipointSchedules(draft.points.size)
    }
}

/** Applies a preset interval globally and, in Multipoint, to every per-point period so the tap is decisive. */
private fun applyQuickInterval(draft: DraftRunConfigState, ms: Int) {
    val text = ms.toString()
    draft.periodMsText = text
    draft.activePreset = null
    if (draft.mode == ClickMode.Multipoint && draft.pointPeriodsMsText.isNotEmpty()) {
        draft.pointPeriodsMsText = List(draft.pointPeriodsMsText.size) { text }
    }
}

/**
 * Seeds clean, visible default geometry for the launchpad modes so launching never fails on empty targets.
 * Contract: only fills missing geometry (never overwrites user points/paths); returns Err only if the
 * default swipe path is rejected by the model (e.g. degenerate 0×0 screen).
 */
private fun ensureLaunchGeometry(draft: DraftRunConfigState, screen: Screen): Result<Unit, McError> {
    val w = screen.width
    val h = screen.height
    val maxX = (w - 1).coerceAtLeast(0)
    val maxY = (h - 1).coerceAtLeast(0)
    when (draft.mode) {
        ClickMode.FreeRun, ClickMode.LongClick -> {
            if (draft.points.isEmpty()) draft.updatePoints(listOf(Point(w / 2, h / 2)), screen)
        }
        ClickMode.Multipoint -> {
            if (draft.points.size < 2) {
                val first = draft.points.firstOrNull() ?: Point((w * 35 / 100).coerceIn(0, maxX), h / 2)
                val shift = w / 4
                val secondX = if (first.x + shift <= maxX) first.x + shift else (first.x - shift).coerceAtLeast(0)
                draft.updatePoints(listOf(first, Point(secondX, first.y.coerceIn(0, maxY))), screen)
            } else {
                draft.syncMultipointSchedules(draft.points.size)
            }
        }
        ClickMode.SlidingClick -> {
            if (draft.path == null) {
                val start = Point(w / 2, (h * 70 / 100).coerceIn(0, maxY))
                val end = Point(w / 2, (h * 30 / 100).coerceIn(0, maxY))
                when (val built = Path.create(listOf(start, end), screen)) {
                    is Result.Err -> return Result.Err(built.error)
                    is Result.Ok -> draft.path = built.value
                }
            }
        }
        ClickMode.Steps -> {
            if (draft.steps.isEmpty()) {
                draft.steps.add(DraftStep(x = w / 2, y = h / 2, waitBeforeMsText = "500", holdMsText = "10"))
            }
        }
        else -> Unit
    }
    return Result.Ok(Unit)
}

private fun extractRateUnit(formattedRate: String): String =
    formattedRate.substringAfterLast(' ', "").trim()

private fun formatContactCount(count: Long): String =
    String.format(Locale.getDefault(), "%d", count)

private fun formatRateCps(rateCps: Double): String =
    String.format(Locale.getDefault(), "%.1f", rateCps)

private fun formatPointCoords(point: Point): String =
    "(${point.x}, ${point.y})"
