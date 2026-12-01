package com.protoncracker.klicker.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.backend.BackendSelection
import com.protoncracker.klicker.engine.Humanizer
import com.protoncracker.klicker.engine.RandomSource
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.HumanizerDistribution
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.store.StoreSettings
import kotlin.math.roundToInt

private const val PREVIEW_SAMPLE_COUNT: Int = 48
private const val PREVIEW_RADIUS_CEILING_PX: Int = 120
private const val PREVIEW_GRID_SIZE: Int = 400

/** Humanizer configuration screen bounded by active Capabilities with zero evasion claims. */
@Composable
public fun HumanizerScreen(
    wiring: Wiring,
    draft: DraftRunConfigState,
    settings: StoreSettings,
    selection: BackendSelection?,
    modifier: Modifier = Modifier,
) {
    val colors = KlickerThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val caps = selection?.capabilities
    val granularityPx = caps?.positionGranularityPx ?: 1.0
    val stepPx = maxOf(1, granularityPx.roundToInt())
    val regionBound = draft.region?.let { minOf(it.widthPx, it.heightPx).toInt() } ?: PREVIEW_RADIUS_CEILING_PX
    val maxRadiusPx = maxOf(stepPx, minOf(PREVIEW_RADIUS_CEILING_PX, regionBound))
    val current = draft.humanizer
    val devPercent = (current.intervalDeviationFraction * 100.0).roundToInt().coerceIn(0, 100)

    var radiusText by remember(current.radiusPx) { mutableStateOf(current.radiusPx.toString()) }
    var deviationText by remember(devPercent) { mutableStateOf(devPercent.toString()) }

    fun updateHumanizer(updated: HumanizerConfig) {
        draft.humanizer = updated
        wiring.updateSettings(settings.copy(humanizerDefaults = updated))
    }

    val previewPoints = remember(current) {
        val out = ArrayList<Pair<Int, Int>>(PREVIEW_SAMPLE_COUNT)
        val previewScreen = (Screen.create(PREVIEW_GRID_SIZE.toLong(), PREVIEW_GRID_SIZE.toLong()) as Result.Ok).value
        val hum = (Humanizer.create() as? Result.Ok)?.value
        val rng = (RandomSource.create(42L) as? Result.Ok)?.value
        if (hum != null && rng != null) {
            val nominal = PlannedContact().apply {
                x = PREVIEW_GRID_SIZE / 2
                y = PREVIEW_GRID_SIZE / 2
                endX = x
                endY = y
                startOffsetNanos = 0L
                durationNanos = 5_000_000L
                contactId = 0
                continues = false
            }
            for (i in 0 until PREVIEW_SAMPLE_COUNT) {
                val res = hum.apply(nominal, current, previewScreen, 20_000_000L, rng)
                if (res is Result.Ok) {
                    out.add(res.value.x to res.value.y)
                }
            }
        }
        out
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        SectionCard {
            SectionHeader(title = stringResource(R.string.humanizer_title))
            SwitchRow(
                title = stringResource(R.string.humanizer_enabled_label),
                checked = current.enabled,
                onCheckedChange = { enabled ->
                    updateHumanizer(current.copy(enabled = enabled))
                },
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .klickerExpandable(),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
            ) {
                if (current.enabled) {
                    Text(
                        text = stringResource(R.string.humanizer_granularity_note_fmt, granularityPx),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )

                    val radiusParsed = radiusText.toIntOrNull()
                    val radiusInvalid = radiusParsed == null || radiusParsed !in 0..maxRadiusPx
                    val devParsed = deviationText.toIntOrNull()
                    val devInvalid = devParsed == null || devParsed !in 0..100

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    ) {
                        KlickerNumericField(
                            value = radiusText,
                            onValueChange = { next ->
                                radiusText = next
                                val parsed = next.toIntOrNull()
                                if (parsed != null && parsed in 0..maxRadiusPx) {
                                    updateHumanizer(current.copy(radiusPx = parsed))
                                }
                            },
                            labelResId = R.string.field_radius,
                            isError = radiusInvalid,
                            imeAction = ImeAction.Next,
                            modifier = Modifier.weight(1f),
                        )
                        KlickerNumericField(
                            value = deviationText,
                            onValueChange = { next ->
                                deviationText = next
                                val parsed = next.toIntOrNull()
                                if (parsed != null && parsed in 0..100) {
                                    updateHumanizer(current.copy(intervalDeviationFraction = parsed / 100.0))
                                }
                            },
                            labelResId = R.string.field_deviation,
                            isError = devInvalid,
                            imeAction = ImeAction.Done,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Text(
                        text = stringResource(R.string.humanizer_radius_fmt, current.radiusPx),
                        style = KlickerTelemetryStyles.readout,
                    )
                    Slider(
                        value = current.radiusPx.coerceIn(0, maxRadiusPx).toFloat(),
                        onValueChange = { raw ->
                            val snapped = ((raw / stepPx).roundToInt() * stepPx).coerceIn(0, maxRadiusPx)
                            radiusText = snapped.toString()
                            updateHumanizer(current.copy(radiusPx = snapped))
                        },
                        valueRange = 0f..maxRadiusPx.toFloat(),
                    )

                    Text(
                        text = stringResource(R.string.humanizer_deviation_fmt, devPercent),
                        style = KlickerTelemetryStyles.readout,
                    )
                    Slider(
                        value = devPercent.toFloat(),
                        onValueChange = { raw ->
                            val pct = raw.roundToInt().coerceIn(0, 100)
                            deviationText = pct.toString()
                            updateHumanizer(current.copy(intervalDeviationFraction = pct / 100.0))
                        },
                        valueRange = 0f..100f,
                    )

                    Text(
                        text = stringResource(R.string.humanizer_distribution_label),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                    ) {
                        DistributionPresetCard(
                            label = stringResource(R.string.humanizer_dist_triangular),
                            selected = current.distribution == HumanizerDistribution.Triangular,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                updateHumanizer(current.copy(distribution = HumanizerDistribution.Triangular))
                            },
                            modifier = Modifier.weight(1f),
                        )
                        DistributionPresetCard(
                            label = stringResource(R.string.humanizer_dist_uniform),
                            selected = current.distribution == HumanizerDistribution.Uniform,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                updateHumanizer(current.copy(distribution = HumanizerDistribution.Uniform))
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // Live scatter preview
        SectionCard {
            SectionHeader(title = stringResource(R.string.humanizer_preview_label))
            val canvasCd = stringResource(R.string.cd_preview_canvas)
            Surface(
                color = colors.canvasBackground,
                shape = Dimens.ShapeMd,
                border = BorderStroke(Dimens.StrokeThin, scheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .semantics { contentDescription = canvasCd },
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val center = Offset(w / 2f, h / 2f)
                    val scale = minOf(w, h) / PREVIEW_GRID_SIZE.toFloat()
                    val rPx = current.radiusPx * scale
                    if (current.enabled && rPx > 0f) {
                        drawCircle(
                            color = colors.canvasHumanizerRadius,
                            radius = rPx,
                            center = center,
                        )
                        drawCircle(
                            color = colors.canvasStroke,
                            radius = rPx,
                            center = center,
                            style = Stroke(width = 2f),
                        )
                    }
                    previewPoints.forEach { (px, py) ->
                        val dx = (px - PREVIEW_GRID_SIZE / 2) * scale
                        val dy = (py - PREVIEW_GRID_SIZE / 2) * scale
                        drawCircle(
                            color = colors.canvasPoint,
                            radius = 5f,
                            center = Offset(center.x + dx, center.y + dy),
                        )
                    }
                }
            }
        }

        // Honest disclosure notice (non-goals: never claims evasion/concealment)
        SectionCard {
            SectionHeader(title = stringResource(R.string.humanizer_honest_notice_title))
            Text(
                text = stringResource(R.string.humanizer_honest_notice_body),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = stringResource(R.string.humanizer_disabled_repro_note),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DistributionPresetCard(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = Dimens.ShapeSm,
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainer,
        contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
        border = BorderStroke(
            Dimens.StrokeThin,
            if (selected) scheme.primary else scheme.outlineVariant,
        ),
        modifier = modifier
            .defaultMinSize(minHeight = Dimens.MinTouchTarget)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
