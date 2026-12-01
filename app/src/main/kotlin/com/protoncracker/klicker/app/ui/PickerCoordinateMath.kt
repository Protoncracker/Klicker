package com.protoncracker.klicker.app.ui

import androidx.compose.ui.geometry.Offset
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Screen
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Normalized, screen-clamped rectangular bounds for region selection previews. */
public data class NormalizedRegionBounds(
    public val left: Int,
    public val top: Int,
    public val right: Int,
    public val bottom: Int,
) {
    public val width: Int
        get() = right - left

    public val height: Int
        get() = bottom - top

    public val isNonDegenerate: Boolean
        get() = width > 0 && height > 0
}

/** Computes a bounded preview canvas aspect ratio from [screen] dimensions. */
public fun computeCanvasAspect(
    screen: Screen,
    minAspect: Float = 0.4f,
    maxAspect: Float = 2.2f,
): Float {
    val safeW = maxOf(1, screen.width).toFloat()
    val safeH = maxOf(1, screen.height).toFloat()
    return (safeW / safeH).coerceIn(minAspect, maxAspect)
}

/**
 * Maps a canvas-space coordinate ([canvasX], [canvasY]) within `[0..canvasWidth] x [0..canvasHeight]`
 * to a clamped screen-space [Point] within `[0..screen.width-1] x [0..screen.height-1]`.
 */
public fun canvasToScreenPoint(
    canvasX: Float,
    canvasY: Float,
    canvasWidth: Float,
    canvasHeight: Float,
    screen: Screen,
): Point {
    val safeCanvasW = if (canvasWidth.isFinite() && canvasWidth > 0f) canvasWidth else 1f
    val safeCanvasH = if (canvasHeight.isFinite() && canvasHeight > 0f) canvasHeight else 1f
    val safeX = if (canvasX.isFinite()) canvasX else 0f
    val safeY = if (canvasY.isFinite()) canvasY else 0f

    val normX = (safeX / safeCanvasW).coerceIn(0f, 1f)
    val normY = (safeY / safeCanvasH).coerceIn(0f, 1f)

    val maxScreenX = maxOf(0, screen.width - 1)
    val maxScreenY = maxOf(0, screen.height - 1)
    val sx = (normX * screen.width).roundToInt().coerceIn(0, maxScreenX)
    val sy = (normY * screen.height).roundToInt().coerceIn(0, maxScreenY)
    return Point(sx, sy)
}

/** Convenience overload mapping a Compose [Offset] to a clamped screen-space [Point]. */
public fun canvasToScreenPoint(
    offset: Offset,
    canvasWidth: Float,
    canvasHeight: Float,
    screen: Screen,
): Point = canvasToScreenPoint(
    canvasX = offset.x,
    canvasY = offset.y,
    canvasWidth = canvasWidth,
    canvasHeight = canvasHeight,
    screen = screen,
)

/** Maps a screen-space X coordinate into `[0f..canvasWidth]` canvas-space pixels. */
public fun screenToCanvasX(
    screenX: Int,
    canvasWidth: Float,
    screenWidth: Int,
): Float {
    if (!canvasWidth.isFinite() || canvasWidth <= 0f || screenWidth <= 0) return 0f
    val clamped = screenX.coerceIn(0, maxOf(0, screenWidth - 1))
    return ((clamped.toFloat() / screenWidth.toFloat()) * canvasWidth).coerceIn(0f, canvasWidth)
}

/** Maps a screen-space Y coordinate into `[0f..canvasHeight]` canvas-space pixels. */
public fun screenToCanvasY(
    screenY: Int,
    canvasHeight: Float,
    screenHeight: Int,
): Float {
    if (!canvasHeight.isFinite() || canvasHeight <= 0f || screenHeight <= 0) return 0f
    val clamped = screenY.coerceIn(0, maxOf(0, screenHeight - 1))
    return ((clamped.toFloat() / screenHeight.toFloat()) * canvasHeight).coerceIn(0f, canvasHeight)
}

/** Maps a screen-space [point] into canvas-space [Offset]. */
public fun screenToCanvasPoint(
    point: Point,
    canvasWidth: Float,
    canvasHeight: Float,
    screen: Screen,
): Offset = Offset(
    x = screenToCanvasX(point.x, canvasWidth, screen.width),
    y = screenToCanvasY(point.y, canvasHeight, screen.height),
)

/**
 * Returns the index of the nearest point in [points] to ([tapCanvasX], [tapCanvasY]) in canvas-space,
 * or `-1` if [points] is empty, the canvas is invalid, or the nearest point exceeds [maxHitRadiusPx].
 */
public fun findNearestPointIndex(
    tapCanvasX: Float,
    tapCanvasY: Float,
    points: List<Point>,
    canvasWidth: Float,
    canvasHeight: Float,
    screen: Screen,
    maxHitRadiusPx: Float = Float.POSITIVE_INFINITY,
): Int {
    if (points.isEmpty()) return -1
    if (!tapCanvasX.isFinite() || !tapCanvasY.isFinite()) return -1
    if (!canvasWidth.isFinite() || canvasWidth <= 0f) return -1
    if (!canvasHeight.isFinite() || canvasHeight <= 0f) return -1
    if (screen.width <= 0 || screen.height <= 0) return -1

    val maxDistSq = if (maxHitRadiusPx.isFinite()) {
        if (maxHitRadiusPx < 0f) return -1
        maxHitRadiusPx * maxHitRadiusPx
    } else {
        Float.POSITIVE_INFINITY
    }

    var bestIndex = -1
    var bestDistSq = Float.POSITIVE_INFINITY
    for (i in points.indices) {
        val pt = points[i]
        val cx = screenToCanvasX(pt.x, canvasWidth, screen.width)
        val cy = screenToCanvasY(pt.y, canvasHeight, screen.height)
        val dx = cx - tapCanvasX
        val dy = cy - tapCanvasY
        val distSq = dx * dx + dy * dy
        if (distSq <= maxDistSq && distSq < bestDistSq) {
            bestDistSq = distSq
            bestIndex = i
        }
    }
    return bestIndex
}

/**
 * Normalizes and clamps any two opposite corners ([anchor], [current]) into ordered
 * `[left..right] x [top..bottom]` bounds within `[0..screen.width-1] x [0..screen.height-1]`.
 */
public fun clampNormalizedRegion(
    anchor: Point,
    current: Point,
    screen: Screen,
): NormalizedRegionBounds {
    val maxX = maxOf(0, screen.width - 1)
    val maxY = maxOf(0, screen.height - 1)
    val ax = anchor.x.coerceIn(0, maxX)
    val ay = anchor.y.coerceIn(0, maxY)
    val cx = current.x.coerceIn(0, maxX)
    val cy = current.y.coerceIn(0, maxY)
    return NormalizedRegionBounds(
        left = minOf(ax, cx),
        top = minOf(ay, cy),
        right = maxOf(ax, cx),
        bottom = maxOf(ay, cy),
    )
}

/** Computes Euclidean distance in screen pixels between two [Point]s. */
public fun distanceBetweenPointsPx(a: Point, b: Point): Float =
    hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()).toFloat()
