package com.protoncracker.klicker.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.backend.BackendSelection
import com.protoncracker.klicker.model.BackendId
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.store.StoreSettings
import kotlin.math.roundToInt

private const val STEP_ONE: Int = 1
private const val STEP_TWO: Int = 2
private const val STEP_THREE: Int = 3
private const val DEMO_RETICLE_HEIGHT_DP: Int = 112
private const val DEMO_RIPPLE_MS: Int = 320
private const val ONBOARDING_PERIOD_NANOS: Long = 50_000_000L
private const val ONBOARDING_CONTACT_NANOS: Long = 5_000_000L
private const val COMPACT_WIDTH_DP: Int = 380
private const val COMPACT_FONT_SCALE: Float = 1.15f

/**
 * Guided 3-step progressive setup wizard:
 * 1) Interactive Hero Demo Reticle (`cd_preview_canvas`)
 * 2) 3-pill horizontal stepper auto-advancing on live Accessibility & Overlay grants
 * 3) Single active step card with Privacy Promise disclosure and 1-tap FreeRun completion.
 */
@Composable
public fun OnboardingScreen(
    wiring: Wiring,
    settings: StoreSettings,
    draft: DraftRunConfigState,
    selection: BackendSelection?,
    screen: Screen,
    onCompleteToHarness: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = KlickerThemeTokens.colors
    val reducedMotion = KlickerThemeTokens.reducedMotion
    val config = LocalConfiguration.current
    val compactStack = config.screenWidthDp <= COMPACT_WIDTH_DP && config.fontScale >= COMPACT_FONT_SCALE
    val readiness by rememberPermissionReadiness()
    val a11yGranted = readiness.a11yGranted
    val overlayGranted = readiness.overlayGranted
    val activeStep = when {
        !a11yGranted -> STEP_ONE
        !overlayGranted -> STEP_TWO
        else -> STEP_THREE
    }

    var chosenPoint by remember { mutableStateOf(draft.points.firstOrNull()) }
    var pointPicked by remember { mutableStateOf(false) }
    var padOrigin by remember { mutableStateOf(IntOffset.Zero) }
    var localTapOffset by remember { mutableStateOf<Offset?>(null) }
    var tapPulseSeq by remember { mutableIntStateOf(0) }
    var actionError by remember { mutableStateOf<McError?>(null) }

    val rippleProgress = remember { Animatable(0f) }
    LaunchedEffect(tapPulseSeq, reducedMotion) {
        if (tapPulseSeq > 0 && !reducedMotion) {
            rippleProgress.snapTo(1f)
            rippleProgress.animateTo(0f, tween(durationMillis = DEMO_RIPPLE_MS))
        } else {
            rippleProgress.snapTo(0f)
        }
    }

    val openA11ySettings: () -> Unit = {
        actionError = null
        val activity = context.findActivity()
        if (activity != null) {
            val res = wiring.permissions.openAccessibilitySettings(activity)
            if (res is Result.Err) actionError = res.error
        }
    }
    val openOverlaySettings: () -> Unit = {
        actionError = null
        val activity = context.findActivity()
        if (activity != null) {
            val res = wiring.permissions.openOverlaySettings(activity)
            if (res is Result.Err) actionError = res.error
        }
    }

    val finishAndStartAction: () -> Unit = {
        actionError = null
        val target = chosenPoint ?: Point(screen.width / 2, screen.height / 2)
        draft.mode = ClickMode.FreeRun
        draft.updatePoints(listOf(target), screen)
        wiring.updateSettings(settings.copy(firstRunComplete = true))
        if (overlayGranted) {
            wiring.overlayController.show()
        }
        val caps = selection?.capabilities
        if (caps == null) {
            actionError = ErrBackend.Unavailable(BackendId.Accessibility, "service_disabled")
        } else {
            val raw = RunConfig.create(
                mode = ClickMode.FreeRun,
                points = listOf(target),
                periodNanos = ONBOARDING_PERIOD_NANOS,
                contactDurationNanos = ONBOARDING_CONTACT_NANOS,
                humanizer = draft.humanizer,
                backendPreference = settings.preferredBackend,
            )
            when (raw) {
                is Result.Err -> actionError = raw.error
                is Result.Ok -> when (val v = raw.value.validate(caps, screen)) {
                    is Result.Err -> actionError = v.error
                    is Result.Ok -> {
                        val armed = wiring.runController.arm(v.value.value, screen, null)
                        if (armed is Result.Err) {
                            actionError = armed.error
                        } else {
                            val started = wiring.runController.start()
                            if (started is Result.Err) {
                                actionError = started.error
                            } else {
                                onCompleteToHarness()
                            }
                        }
                    }
                }
            }
        }
    }

    val skipAction: () -> Unit = {
        wiring.updateSettings(settings.copy(firstRunComplete = true))
        onCompleteToHarness()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        // Header + Interactive Hero Demo Reticle
        SectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.onboarding_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = Dimens.SpaceXs)
                        .semantics { heading() },
                )
                if (settings.firstRunComplete) {
                    StatusBadge(
                        label = stringResource(R.string.onboarding_completed_badge),
                        containerColor = colors.readyContainer,
                        contentColor = colors.onReadyContainer,
                        iconKind = KlickerIconKind.Check,
                    )
                }
            }
            Text(
                text = stringResource(R.string.onboarding_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HeroDemoReticle(
                chosenPoint = chosenPoint,
                pointPicked = pointPicked,
                localTapOffset = localTapOffset,
                rippleProgress = rippleProgress.value,
                onPositioned = { padOrigin = it },
                onTap = { local ->
                    val maxX = (screen.width - 1).coerceAtLeast(0)
                    val maxY = (screen.height - 1).coerceAtLeast(0)
                    val px = (padOrigin.x + local.x).roundToInt().coerceIn(0, maxX)
                    val py = (padOrigin.y + local.y).roundToInt().coerceIn(0, maxY)
                    val pt = Point(px, py)
                    localTapOffset = local
                    chosenPoint = pt
                    pointPicked = true
                    tapPulseSeq++
                    draft.mode = ClickMode.FreeRun
                    draft.updatePoints(listOf(pt), screen)
                },
            )
        }

        // 3-Pill Horizontal Stepper Header
        WizardStepperHeader(
            activeStep = activeStep,
            a11yGranted = a11yGranted,
            overlayGranted = overlayGranted,
            compactStack = compactStack,
        )

        // Single Active Step Card
        SectionCard(modifier = Modifier.klickerExpandable()) {
            when (activeStep) {
                STEP_ONE -> {
                    StepCardHeader(
                        stepNumber = STEP_ONE.toString(),
                        title = stringResource(R.string.wizard_step_1_title),
                        completed = false,
                    )
                    Text(
                        text = stringResource(R.string.wizard_step_1_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PrivacyPromiseBox(showSmartNote = false)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !a11yGranted) {
                        Surface(
                            shape = Dimens.ShapeSm,
                            color = colors.warningContainer,
                            border = BorderStroke(Dimens.StrokeThin, colors.warning),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(Dimens.SpaceSm),
                                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                            ) {
                                Text(
                                    text = stringResource(R.string.onboarding_restricted_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.onWarningContainer,
                                )
                                Text(
                                    text = stringResource(R.string.onboarding_restricted_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onWarningContainer,
                                )
                                KlickerSecondaryButton(
                                    onClick = {
                                        runCatching {
                                            val intent = Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null),
                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            context.startActivity(intent)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = stringResource(R.string.onboarding_open_app_info),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    KlickerPrimaryButton(
                        onClick = openA11ySettings,
                        hapticType = HapticFeedbackType.TextHandleMove,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(Dimens.MinTouchTarget + Dimens.SpaceXxs),
                    ) {
                        Text(
                            text = stringResource(R.string.wizard_step_1_cta),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                STEP_TWO -> {
                    StepCardHeader(
                        stepNumber = STEP_TWO.toString(),
                        title = stringResource(R.string.wizard_step_2_title),
                        completed = false,
                    )
                    Text(
                        text = stringResource(R.string.wizard_step_2_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PrivacyPromiseBox(showSmartNote = false)
                    KlickerPrimaryButton(
                        onClick = openOverlaySettings,
                        hapticType = HapticFeedbackType.TextHandleMove,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(Dimens.MinTouchTarget + Dimens.SpaceXxs),
                    ) {
                        Text(
                            text = stringResource(R.string.wizard_step_2_cta),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    KlickerSecondaryButton(
                        onClick = finishAndStartAction,
                        hapticType = HapticFeedbackType.LongPress,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.onboarding_finish_and_start),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StepNumberBadge(stepNumber = STEP_THREE.toString(), completed = true)
                        Text(
                            text = stringResource(R.string.wizard_step_3_title),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() },
                        )
                        StatusBadge(
                            label = stringResource(R.string.status_ready_pill),
                            containerColor = colors.readyContainer,
                            contentColor = colors.onReadyContainer,
                            iconKind = KlickerIconKind.Check,
                        )
                    }
                    Text(
                        text = stringResource(R.string.wizard_step_3_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PrivacyPromiseBox(showSmartNote = true)
                    KlickerPrimaryButton(
                        onClick = finishAndStartAction,
                        hapticType = HapticFeedbackType.LongPress,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(Dimens.LargeTouchTarget),
                    ) {
                        Text(
                            text = stringResource(R.string.onboarding_finish_and_start),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (actionError != null) {
                Text(
                    text = mcErrorText(actionError!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
        }

        // Low-emphasis skip footer
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            TextButton(
                onClick = skipAction,
                modifier = Modifier.defaultMinSize(minHeight = Dimens.MinTouchTarget),
            ) {
                Text(
                    text = stringResource(R.string.onboarding_skip_to_app),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HeroDemoReticle(
    chosenPoint: Point?,
    pointPicked: Boolean,
    localTapOffset: Offset?,
    rippleProgress: Float,
    onPositioned: (IntOffset) -> Unit,
    onTap: (Offset) -> Unit,
) {
    val colors = KlickerThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val canvasCd = stringResource(R.string.cd_preview_canvas)

    Surface(
        color = colors.canvasBackground,
        shape = Dimens.ShapeMd,
        border = BorderStroke(Dimens.StrokeThin, scheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .height(DEMO_RETICLE_HEIGHT_DP.dp)
            .semantics { contentDescription = canvasCd }
            .onGloballyPositioned { coords ->
                val p = coords.positionOnScreen()
                onPositioned(IntOffset(p.x.roundToInt(), p.y.roundToInt()))
            }
            .pointerInput(Unit) {
                detectTapGestures { offset -> onTap(offset) }
            },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = Dimens.StrokeThin.toPx()
                val railW = 20.dp.toPx()
                val railH = (size.height - Dimens.SpaceMd.toPx()).coerceAtLeast(48.dp.toPx())
                val railX = Dimens.SpaceSm.toPx()
                val railY = (size.height - railH) / 2f

                // Subtle calibration grid
                for (k in 1..3) {
                    val fx = size.width * k * 0.25f
                    drawLine(colors.canvasGrid, Offset(fx, 0f), Offset(fx, size.height), strokeWidth = strokePx)
                }
                drawLine(colors.canvasGrid, Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), strokeWidth = strokePx)

                // Miniature floating rail preview on the left
                drawRoundRect(
                    color = scheme.surfaceContainerHigh,
                    topLeft = Offset(railX, railY),
                    size = Size(railW, railH),
                    cornerRadius = CornerRadius(railW / 2f, railW / 2f),
                )
                drawRoundRect(
                    color = scheme.outlineVariant,
                    topLeft = Offset(railX, railY),
                    size = Size(railW, railH),
                    cornerRadius = CornerRadius(railW / 2f, railW / 2f),
                    style = Stroke(width = strokePx),
                )
                val dotRadius = 3.dp.toPx()
                val dotCx = railX + railW / 2f
                drawCircle(colors.ready, radius = dotRadius, center = Offset(dotCx, railY + railH * 0.25f))
                drawCircle(scheme.onSurfaceVariant.copy(alpha = 0.6f), radius = dotRadius * 0.8f, center = Offset(dotCx, railY + railH * 0.50f))
                drawCircle(scheme.onSurfaceVariant.copy(alpha = 0.6f), radius = dotRadius * 0.8f, center = Offset(dotCx, railY + railH * 0.75f))

                // Numbered target reticle (1) + expanding tap ripple
                val reticleCenter = localTapOffset ?: Offset(size.width * 0.54f, size.height * 0.45f)
                val innerR = 12.dp.toPx()
                val outerR = 20.dp.toPx()
                drawCircle(colors.targetReticle.copy(alpha = 0.28f), radius = outerR, center = reticleCenter)
                drawCircle(colors.targetReticle, radius = innerR, center = reticleCenter, style = Stroke(width = Dimens.StrokeMedium.toPx()))
                drawCircle(colors.targetReticle, radius = 3.dp.toPx(), center = reticleCenter)

                if (rippleProgress > 0f) {
                    val expandR = innerR + 24.dp.toPx() * (1f - rippleProgress)
                    drawCircle(
                        color = colors.targetReticle.copy(alpha = rippleProgress * 0.7f),
                        radius = expandR,
                        center = reticleCenter,
                        style = Stroke(width = Dimens.StrokeMedium.toPx()),
                    )
                }
            }

            Surface(
                shape = Dimens.ShapeXs,
                color = scheme.surfaceContainerHigh.copy(alpha = 0.92f),
                border = BorderStroke(Dimens.StrokeThin, scheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(Dimens.SpaceXs),
            ) {
                Text(
                    text = if (pointPicked && chosenPoint != null) {
                        stringResource(R.string.onboarding_point_set_fmt, chosenPoint.x, chosenPoint.y)
                    } else {
                        stringResource(R.string.wizard_demo_hint)
                    },
                    style = if (pointPicked && chosenPoint != null) {
                        KlickerTelemetryStyles.readout
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = Dimens.SpaceXs, vertical = Dimens.SpaceXxs),
                )
            }
        }
    }
}

@Composable
private fun WizardStepperHeader(
    activeStep: Int,
    a11yGranted: Boolean,
    overlayGranted: Boolean,
    compactStack: Boolean,
) {
    val step1Label = stringResource(R.string.wizard_step_1_label)
    val step2Label = stringResource(R.string.wizard_step_2_label)
    val step3Label = stringResource(R.string.wizard_step_3_label)
    if (compactStack) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
        ) {
            StepperPill(STEP_ONE.toString(), step1Label, activeStep == STEP_ONE, a11yGranted, Modifier.fillMaxWidth())
            StepperPill(STEP_TWO.toString(), step2Label, activeStep == STEP_TWO, overlayGranted, Modifier.fillMaxWidth())
            StepperPill(STEP_THREE.toString(), step3Label, activeStep == STEP_THREE, activeStep == STEP_THREE, Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            StepperPill(STEP_ONE.toString(), step1Label, activeStep == STEP_ONE, a11yGranted, Modifier.weight(1f).fillMaxHeight())
            StepperPill(STEP_TWO.toString(), step2Label, activeStep == STEP_TWO, overlayGranted, Modifier.weight(1f).fillMaxHeight())
            StepperPill(STEP_THREE.toString(), step3Label, activeStep == STEP_THREE, activeStep == STEP_THREE, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun StepperPill(
    number: String,
    label: String,
    active: Boolean,
    completed: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = KlickerThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val container = when {
        completed -> colors.readyContainer
        active -> scheme.primaryContainer
        else -> scheme.surfaceContainerLow
    }
    val content = when {
        completed -> colors.onReadyContainer
        active -> scheme.onPrimaryContainer
        else -> scheme.onSurfaceVariant
    }
    val border = when {
        completed -> colors.ready
        active -> scheme.primary
        else -> scheme.outlineVariant
    }
    Surface(
        shape = Dimens.ShapeSm,
        color = container,
        contentColor = content,
        border = BorderStroke(Dimens.StrokeThin, border),
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Dimens.SpaceXs, vertical = Dimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
        ) {
            if (completed) {
                KlickerIcon(
                    kind = KlickerIconKind.Check,
                    tint = content,
                    contentDescription = null,
                    size = Dimens.IconSm,
                )
            } else {
                Text(
                    text = number,
                    style = KlickerTelemetryStyles.badge,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StepCardHeader(
    stepNumber: String,
    title: String,
    completed: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepNumberBadge(stepNumber = stepNumber, completed = completed)
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
        )
    }
}

@Composable
private fun PrivacyPromiseBox(showSmartNote: Boolean = false) {
    Surface(
        shape = Dimens.ShapeSm,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.SpaceSm),
            verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
        ) {
            Text(
                text = stringResource(R.string.onboarding_disclosure_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.onboarding_disclosure_reads),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.onboarding_disclosure_never_reads),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (showSmartNote) {
                Text(
                    text = stringResource(R.string.onboarding_privacy_smart_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StepNumberBadge(
    stepNumber: String,
    completed: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = KlickerThemeTokens.colors
    Surface(
        shape = Dimens.ShapeXs,
        color = if (completed) colors.readyContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (completed) colors.onReadyContainer else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(
            Dimens.StrokeThin,
            if (completed) colors.ready else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = modifier.size(28.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            if (completed) {
                KlickerIcon(
                    kind = KlickerIconKind.Check,
                    tint = colors.onReadyContainer,
                    contentDescription = null,
                    size = Dimens.IconSm,
                )
            } else {
                Text(
                    text = stepNumber,
                    style = KlickerTelemetryStyles.badge,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
