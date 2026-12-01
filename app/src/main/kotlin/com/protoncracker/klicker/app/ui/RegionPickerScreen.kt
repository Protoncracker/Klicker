package com.protoncracker.klicker.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen

private val CornerListSaver = listSaver<List<Int>, Int>(
    save = { it },
    restore = { it },
)

/** Drag-to-define Region picker normalizing corners and rejecting zero-area selections. */
@Composable
public fun RegionPickerScreen(
    draft: DraftRunConfigState,
    screen: Screen,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler { onDone() }

    val colors = KlickerThemeTokens.colors
    val haptics = LocalHapticFeedback.current
    var savedCorners by rememberSaveable(stateSaver = CornerListSaver) {
        val initial = draft.region
        mutableStateOf(
            if (initial != null) listOf(initial.left, initial.top, initial.right, initial.bottom)
            else emptyList(),
        )
    }
    var anchorPoint by remember {
        mutableStateOf(
            if (savedCorners.size == 4) Point(savedCorners[0], savedCorners[1]) else null,
        )
    }
    var currentPoint by remember {
        mutableStateOf(
            if (savedCorners.size == 4) Point(savedCorners[2], savedCorners[3]) else null,
        )
    }
    var degenerateError by remember { mutableStateOf(false) }

    val previewBounds = if (anchorPoint != null && currentPoint != null) {
        clampNormalizedRegion(anchorPoint!!, currentPoint!!, screen)
    } else {
        null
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
                title = stringResource(R.string.region_picker_title),
                subtitle = stringResource(R.string.region_picker_instructions),
                modifier = Modifier.weight(1f),
            )
        }

        if (previewBounds != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = Dimens.ShapeXs,
                border = BorderStroke(Dimens.StrokeThin, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(
                    text = stringResource(
                        R.string.region_picker_dimensions_fmt,
                        previewBounds.left,
                        previewBounds.top,
                        previewBounds.right,
                        previewBounds.bottom,
                        previewBounds.width,
                        previewBounds.height,
                    ),
                    style = KlickerTelemetryStyles.readout,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        horizontal = Dimens.SpaceXs,
                        vertical = Dimens.SpaceXxs,
                    ),
                )
            }
        }

        if (degenerateError) {
            Text(
                text = stringResource(R.string.region_picker_degenerate_error),
                style = MaterialTheme.typography.bodySmall,
                color = colors.danger,
            )
        }

        val aspect = computeCanvasAspect(screen)
        val canvasCd = stringResource(R.string.cd_preview_canvas)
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
                            detectDragGestures(
                                onDragStart = { start ->
                                    degenerateError = false
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val pt = canvasToScreenPoint(
                                        offset = start,
                                        canvasWidth = size.width.toFloat(),
                                        canvasHeight = size.height.toFloat(),
                                        screen = screen,
                                    )
                                    anchorPoint = pt
                                    currentPoint = pt
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val pt = canvasToScreenPoint(
                                        offset = change.position,
                                        canvasWidth = size.width.toFloat(),
                                        canvasHeight = size.height.toFloat(),
                                        screen = screen,
                                    )
                                    currentPoint = pt
                                },
                                onDragEnd = {
                                    val a = anchorPoint
                                    val b = currentPoint
                                    if (a != null && b != null) {
                                        when (val reg = Region.create(a, b, screen)) {
                                            is Result.Ok -> {
                                                savedCorners = listOf(
                                                    reg.value.left,
                                                    reg.value.top,
                                                    reg.value.right,
                                                    reg.value.bottom,
                                                )
                                                degenerateError = false
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            is Result.Err -> {
                                                degenerateError = true
                                            }
                                        }
                                    }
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
                    if (previewBounds != null) {
                        val topLeft = screenToCanvasPoint(
                            Point(previewBounds.left, previewBounds.top),
                            w,
                            h,
                            screen,
                        )
                        val bottomRight = screenToCanvasPoint(
                            Point(previewBounds.right, previewBounds.bottom),
                            w,
                            h,
                            screen,
                        )
                        val rectSize = Size(
                            (bottomRight.x - topLeft.x).coerceAtLeast(1f),
                            (bottomRight.y - topLeft.y).coerceAtLeast(1f),
                        )
                        drawRect(colors.canvasFill, topLeft = topLeft, size = rectSize)
                        drawRect(
                            colors.canvasStroke,
                            topLeft = topLeft,
                            size = rectSize,
                            style = Stroke(width = Dimens.StrokeMedium.toPx()),
                        )
                        val handleRadius = Dimens.SpaceXxs.toPx()
                        val handleRing = Dimens.SpaceXs.toPx()
                        val corners = listOf(
                            topLeft,
                            Offset(bottomRight.x, topLeft.y),
                            Offset(topLeft.x, bottomRight.y),
                            bottomRight,
                        )
                        for (corner in corners) {
                            drawCircle(colors.canvasPoint, radius = handleRadius, center = corner)
                            drawCircle(
                                colors.canvasStroke,
                                radius = handleRing,
                                center = corner,
                                style = Stroke(width = gridStroke),
                            )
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
                    anchorPoint = null
                    currentPoint = null
                    savedCorners = emptyList()
                    draft.region = null
                    degenerateError = false
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.region_picker_clear),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            KlickerPrimaryButton(
                onClick = {
                    val a = anchorPoint
                    val b = currentPoint
                    if (a == null || b == null) {
                        degenerateError = true
                        return@KlickerPrimaryButton
                    }
                    when (val reg = Region.create(a, b, screen)) {
                        is Result.Err -> degenerateError = true
                        is Result.Ok -> {
                            draft.region = reg.value
                            onDone()
                        }
                    }
                },
                hapticType = HapticFeedbackType.TextHandleMove,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.region_picker_done),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
