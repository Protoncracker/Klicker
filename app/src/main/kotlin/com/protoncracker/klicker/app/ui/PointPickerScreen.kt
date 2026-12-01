package com.protoncracker.klicker.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Screen

private val PointListSaver = listSaver<List<Point>, Int>(
    save = { list -> list.flatMap { listOf(it.x, it.y) } },
    restore = { flat ->
        val restored = ArrayList<Point>(flat.size / 2)
        var i = 0
        while (i + 1 < flat.size) {
            restored.add(Point(flat[i], flat[i + 1]))
            i += 2
        }
        restored
    },
)

/** Interactive tap-to-place target point picker storing screen coordinates and screen size at pick time. */
@Composable
public fun PointPickerScreen(
    draft: DraftRunConfigState,
    capabilities: Capabilities?,
    screen: Screen,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler { onDone() }

    val colors = KlickerThemeTokens.colors
    val haptics = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val maxBackendContacts = capabilities?.maxConcurrentContacts ?: Path.MAX_POINTS
    var workingPoints by rememberSaveable(stateSaver = PointListSaver) {
        mutableStateOf(draft.points)
    }
    var selectedIndex by remember { mutableIntStateOf(-1) }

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
                title = stringResource(R.string.point_picker_title),
                subtitle = stringResource(R.string.point_picker_instructions),
                modifier = Modifier.weight(1f),
                trailing = {
                    StatusBadge(
                        label = stringResource(
                            R.string.point_picker_count_fmt,
                            workingPoints.size,
                            maxBackendContacts,
                        ),
                        containerColor = if (workingPoints.size > maxBackendContacts) {
                            colors.warningContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        contentColor = if (workingPoints.size > maxBackendContacts) {
                            colors.onWarningContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                    )
                },
            )
        }

        if (workingPoints.size > maxBackendContacts) {
            Text(
                text = stringResource(
                    R.string.point_picker_exceeds_limit_fmt,
                    workingPoints.size,
                    maxBackendContacts,
                ),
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
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(
                    modifier = Modifier
                        .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                        .fillMaxSize()
                        .pointerInput(screen, workingPoints) {
                            detectTapGestures(
                                onTap = { tap ->
                                    if (workingPoints.size >= Path.MAX_POINTS) return@detectTapGestures
                                    val pt = canvasToScreenPoint(
                                        offset = tap,
                                        canvasWidth = size.width.toFloat(),
                                        canvasHeight = size.height.toFloat(),
                                        screen = screen,
                                    )
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    workingPoints = workingPoints + pt
                                    selectedIndex = workingPoints.lastIndex
                                },
                                onLongPress = { tap ->
                                    val hit = findNearestPointIndex(
                                        tapCanvasX = tap.x,
                                        tapCanvasY = tap.y,
                                        points = workingPoints,
                                        canvasWidth = size.width.toFloat(),
                                        canvasHeight = size.height.toFloat(),
                                        screen = screen,
                                        maxHitRadiusPx = Dimens.SpaceLg.toPx(),
                                    )
                                    if (hit >= 0) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedIndex = hit
                                    }
                                },
                            )
                        },
                ) {
                    val w = size.width
                    val h = size.height
                    val gridStroke = Dimens.StrokeThin.toPx()
                    for (step in 1..3) {
                        val gx = w * (step / 4f)
                        val gy = h * (step / 4f)
                        drawLine(colors.canvasGrid, Offset(gx, 0f), Offset(gx, h), strokeWidth = gridStroke)
                        drawLine(colors.canvasGrid, Offset(0f, gy), Offset(w, gy), strokeWidth = gridStroke)
                    }
                    val haloRadius = Dimens.SpaceMd.toPx()
                    val markerRadius = Dimens.SpaceSm.toPx()
                    val ringRadius = Dimens.SpaceMd.toPx()
                    val ringStroke = Dimens.StrokeMedium.toPx()
                    workingPoints.forEachIndexed { idx, pt ->
                        val center = screenToCanvasPoint(pt, w, h, screen)
                        drawCircle(
                            color = colors.canvasHumanizerRadius,
                            radius = haloRadius,
                            center = center,
                        )
                        drawCircle(
                            color = colors.canvasPoint,
                            radius = markerRadius,
                            center = center,
                        )
                        if (idx == 0 || idx == selectedIndex) {
                            drawCircle(
                                color = colors.canvasStroke,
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
                    }
                }
            }
        }

        if (workingPoints.isEmpty()) {
            Text(
                text = stringResource(R.string.point_picker_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.55f),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
            ) {
                itemsIndexed(workingPoints) { index, pt ->
                    val isSelected = index == selectedIndex
                    Surface(
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        shape = Dimens.ShapeSm,
                        border = BorderStroke(
                            Dimens.StrokeThin,
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXxs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.point_picker_item_fmt,
                                    index + 1,
                                    pt.x,
                                    pt.y,
                                ),
                                style = KlickerTelemetryStyles.readout,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = Dimens.SpaceXs),
                            )
                            IconButton(
                                onClick = {
                                    if (index > 0) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val mutable = ArrayList(workingPoints)
                                        val tmp = mutable[index - 1]
                                        mutable[index - 1] = mutable[index]
                                        mutable[index] = tmp
                                        workingPoints = mutable
                                        selectedIndex = index - 1
                                    }
                                },
                                enabled = index > 0,
                                modifier = Modifier.defaultMinSize(
                                    minWidth = Dimens.MinTouchTarget,
                                    minHeight = Dimens.MinTouchTarget,
                                ),
                            ) {
                                KlickerIcon(
                                    kind = KlickerIconKind.MoveUp,
                                    tint = LocalContentColor.current,
                                    contentDescription = stringResource(R.string.cd_move_up),
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (index + 1 < workingPoints.size) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val mutable = ArrayList(workingPoints)
                                        val tmp = mutable[index + 1]
                                        mutable[index + 1] = mutable[index]
                                        mutable[index] = tmp
                                        workingPoints = mutable
                                        selectedIndex = index + 1
                                    }
                                },
                                enabled = index + 1 < workingPoints.size,
                                modifier = Modifier.defaultMinSize(
                                    minWidth = Dimens.MinTouchTarget,
                                    minHeight = Dimens.MinTouchTarget,
                                ),
                            ) {
                                KlickerIcon(
                                    kind = KlickerIconKind.MoveDown,
                                    tint = LocalContentColor.current,
                                    contentDescription = stringResource(R.string.cd_move_down),
                                )
                            }
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val mutable = ArrayList(workingPoints)
                                    mutable.removeAt(index)
                                    workingPoints = mutable
                                    selectedIndex = -1
                                },
                                modifier = Modifier.defaultMinSize(
                                    minWidth = Dimens.MinTouchTarget,
                                    minHeight = Dimens.MinTouchTarget,
                                ),
                            ) {
                                KlickerIcon(
                                    kind = KlickerIconKind.Delete,
                                    tint = colors.danger,
                                    contentDescription = stringResource(R.string.cd_delete),
                                )
                            }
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
                    workingPoints = emptyList()
                    selectedIndex = -1
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.point_picker_clear_all),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            KlickerPrimaryButton(
                onClick = {
                    draft.updatePoints(workingPoints, screen)
                    onDone()
                },
                hapticType = HapticFeedbackType.TextHandleMove,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.point_picker_done),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
