package com.protoncracker.klicker.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen

private const val MIN_WAYPOINT_SPACING_PX: Float = 16f

private val WaypointSaver = listSaver<List<Point>, Int>(
    save = { list -> list.flatMap { listOf(it.x, it.y) } },
    restore = { flat ->
        val out = ArrayList<Point>(flat.size / 2)
        var i = 0
        while (i + 1 < flat.size) {
            out.add(Point(flat[i], flat[i + 1]))
            i += 2
        }
        out
    },
)

/** Interactive trace-and-tap Path picker enforcing >=2 waypoints, <=4096 bound, and min spacing. */
@Composable
public fun PathPickerScreen(
    draft: DraftRunConfigState,
    screen: Screen,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler { onDone() }

    val colors = KlickerThemeTokens.colors
    val haptics = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    var waypoints by rememberSaveable(stateSaver = WaypointSaver) {
        mutableStateOf(draft.path?.points ?: emptyList())
    }
    var tooShortError by remember { mutableStateOf(false) }

    fun appendSample(pt: Point, requireMinSpacing: Boolean): Boolean {
        if (waypoints.size >= Path.MAX_POINTS) return false
        val last = waypoints.lastOrNull()
        if (last != null && requireMinSpacing) {
            if (distanceBetweenPointsPx(last, pt) < MIN_WAYPOINT_SPACING_PX) return false
        }
        tooShortError = false
        waypoints = waypoints + pt
        return true
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onDone()
                },
                modifier = Modifier.defaultMinSize(
                    minWidth = Dimens.MinTouchTarget,
                    minHeight = Dimens.MinTouchTarget,
                ),
            ) {
                KlickerIcon(
                    kind = KlickerIconKind.Back,
                    tint = MaterialTheme.colorScheme.onSurface,
                    contentDescription = stringResource(R.string.cd_back),
                )
            }
            SectionHeader(
                title = stringResource(R.string.path_picker_title),
                subtitle = stringResource(R.string.path_picker_instructions),
                modifier = Modifier.weight(1f),
                trailing = {
                    StatusBadge(
                        label = stringResource(
                            R.string.path_picker_count_fmt,
                            waypoints.size,
                            Path.MAX_POINTS,
                        ),
                        containerColor = if (waypoints.size >= Path.MAX_POINTS) {
                            colors.warningContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        contentColor = if (waypoints.size >= Path.MAX_POINTS) {
                            colors.onWarningContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                    )
                },
            )
        }

        if (tooShortError) {
            Text(
                text = stringResource(R.string.path_picker_too_short_error),
                style = MaterialTheme.typography.bodySmall,
                color = colors.danger,
            )
        }
        if (waypoints.size >= Path.MAX_POINTS) {
            Text(
                text = stringResource(R.string.path_picker_limit_reached_fmt, Path.MAX_POINTS),
                style = MaterialTheme.typography.bodySmall,
                color = colors.warning,
            )
        }

        val aspect = computeCanvasAspect(screen)
        val canvasCd = stringResource(R.string.cd_preview_canvas)
        val badgeTextStyle = KlickerTelemetryStyles.badge.copy(color = colors.canvasPointText)

        Surface(
            color = colors.canvasBackground,
            shape = Dimens.ShapeMd,
            border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .semantics { contentDescription = canvasCd },
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Canvas(
                    modifier = Modifier
                        .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                        .fillMaxSize()
                        .pointerInput(screen) {
                            detectTapGestures { tap ->
                                val pt = canvasToScreenPoint(
                                    offset = tap,
                                    canvasWidth = size.width.toFloat(),
                                    canvasHeight = size.height.toFloat(),
                                    screen = screen,
                                )
                                if (appendSample(pt, requireMinSpacing = false)) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                        }
                        .pointerInput(screen) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    val pt = canvasToScreenPoint(
                                        offset = start,
                                        canvasWidth = size.width.toFloat(),
                                        canvasHeight = size.height.toFloat(),
                                        screen = screen,
                                    )
                                    if (appendSample(pt, requireMinSpacing = true)) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val pt = canvasToScreenPoint(
                                        offset = change.position,
                                        canvasWidth = size.width.toFloat(),
                                        canvasHeight = size.height.toFloat(),
                                        screen = screen,
                                    )
                                    appendSample(pt, requireMinSpacing = true)
                                },
                            )
                        },
                ) {
                    val w = size.width
                    val h = size.height
                    val gridStroke = Dimens.StrokeThin.toPx()
                    for (step in 1..3) {
                        drawLine(colors.canvasGrid, Offset(w * step / 4f, 0f), Offset(w * step / 4f, h), gridStroke)
                        drawLine(colors.canvasGrid, Offset(0f, h * step / 4f), Offset(w, h * step / 4f), gridStroke)
                    }
                    if (waypoints.size >= 2) {
                        val composePath = androidx.compose.ui.graphics.Path()
                        waypoints.forEachIndexed { idx, pt ->
                            val canvasPt = screenToCanvasPoint(pt, w, h, screen)
                            if (idx == 0) {
                                composePath.moveTo(canvasPt.x, canvasPt.y)
                            } else {
                                composePath.lineTo(canvasPt.x, canvasPt.y)
                            }
                        }
                        drawPath(
                            path = composePath,
                            color = colors.canvasStroke,
                            style = Stroke(
                                width = Dimens.SpaceXxs.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                    val endpointRadius = Dimens.SpaceSm.toPx()
                    val waypointRadius = Dimens.SpaceXxs.toPx()
                    val ringRadius = Dimens.SpaceMd.toPx()
                    val ringStroke = Dimens.StrokeMedium.toPx()
                    waypoints.forEachIndexed { idx, pt ->
                        val center = screenToCanvasPoint(pt, w, h, screen)
                        val isEndpoint = idx == 0 || idx == waypoints.lastIndex
                        if (isEndpoint) {
                            drawCircle(colors.canvasPoint, radius = endpointRadius, center = center)
                            if (idx == 0) {
                                drawCircle(
                                    colors.canvasStroke,
                                    radius = ringRadius,
                                    center = center,
                                    style = Stroke(width = ringStroke),
                                )
                            }
                            val labelLayout = textMeasurer.measure(
                                text = (idx + 1).toString(),
                                style = badgeTextStyle,
                                maxLines = 1,
                            )
                            drawText(
                                textLayoutResult = labelLayout,
                                topLeft = Offset(
                                    x = center.x - labelLayout.size.width / 2f,
                                    y = center.y - labelLayout.size.height / 2f,
                                ),
                            )
                        } else {
                            drawCircle(colors.canvasPoint, radius = waypointRadius, center = center)
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            KlickerSecondaryButton(
                onClick = {
                    waypoints = emptyList()
                    draft.path = null
                    tooShortError = false
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.path_picker_clear),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            KlickerPrimaryButton(
                onClick = {
                    when (val built = Path.create(waypoints, screen)) {
                        is Result.Err -> tooShortError = true
                        is Result.Ok -> {
                            draft.path = built.value
                            onDone()
                        }
                    }
                },
                hapticType = HapticFeedbackType.TextHandleMove,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.path_picker_done),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
