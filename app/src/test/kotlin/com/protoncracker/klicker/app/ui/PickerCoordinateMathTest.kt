package com.protoncracker.klicker.app.ui

import androidx.compose.ui.geometry.Offset
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM unit tests for [PickerCoordinateMath]. */
public class PickerCoordinateMathTest {
    private fun screen(w: Int, h: Int): Screen =
        (Screen.create(w.toLong(), h.toLong()) as Result.Ok).value

    @Test
    public fun identityScaleRoundTripsExactCoordinates() {
        val s = screen(1080, 1920)
        val pts = listOf(
            Point(0, 0),
            Point(540, 960),
            Point(1079, 1919),
            Point(250, 1400),
        )
        for (p in pts) {
            val canvasOffset = screenToCanvasPoint(p, 1080f, 1920f, s)
            val roundTripped = canvasToScreenPoint(canvasOffset, 1080f, 1920f, s)
            assertEquals(p, roundTripped)
        }
    }

    @Test
    public fun narrow360dpCanvasMapsAndRoundTripsWithinHalfTexelTolerance() {
        val s = screen(1080, 2340) // SM-A505GT class viewport
        val canvasW = 336f
        val canvasH = 728f
        val target = Point(540, 1170)

        val canvasOffset = screenToCanvasPoint(target, canvasW, canvasH, s)
        assertEquals(168f, canvasOffset.x, 0.5f)
        assertEquals(364f, canvasOffset.y, 0.5f)

        val roundTripped = canvasToScreenPoint(canvasOffset, canvasW, canvasH, s)
        // Tolerance is <= screenWidth / canvasWidth (~3.2 px)
        assertTrue(abs(roundTripped.x - target.x) <= 4)
        assertTrue(abs(roundTripped.y - target.y) <= 4)
    }

    @Test
    public fun rotatedAndAspectMismatchedCanvasMapsCorrectlyAndClampsBounds() {
        val landscape = screen(2340, 1080)
        val aspect = computeCanvasAspect(landscape)
        assertEquals(2.1667f, aspect, 0.01f)

        // Out-of-bounds negative and overflowing canvas taps clamp safely
        val topLeft = canvasToScreenPoint(-50f, -20f, 800f, 400f, landscape)
        assertEquals(Point(0, 0), topLeft)

        val bottomRight = canvasToScreenPoint(950f, 500f, 800f, 400f, landscape)
        assertEquals(Point(2339, 1079), bottomRight)

        // NaN / Infinity inputs do not throw or produce invalid points
        val nanPoint = canvasToScreenPoint(Float.NaN, Float.POSITIVE_INFINITY, 800f, 400f, landscape)
        assertEquals(Point(0, 0), nanPoint)

        // Zero-sized canvas degrades safely without division-by-zero
        val zeroCanvas = canvasToScreenPoint(10f, 10f, 0f, 0f, landscape)
        assertEquals(Point(2339, 1079), zeroCanvas)
    }

    @Test
    public fun computeCanvasAspectClampsExtremeRatios() {
        val ultraTall = screen(400, 2000)
        assertEquals(0.4f, computeCanvasAspect(ultraTall), 0.001f)

        val ultraWide = screen(3000, 800)
        assertEquals(2.2f, computeCanvasAspect(ultraWide), 0.001f)
    }

    @Test
    public fun clampNormalizedRegionNormalizesInvertedCornersAndClampsToScreen() {
        val s = screen(1080, 1920)
        val normalized = clampNormalizedRegion(
            anchor = Point(900, 1500),
            current = Point(100, 200),
            screen = s,
        )
        assertEquals(100, normalized.left)
        assertEquals(200, normalized.top)
        assertEquals(900, normalized.right)
        assertEquals(1500, normalized.bottom)
        assertEquals(800, normalized.width)
        assertEquals(1300, normalized.height)
        assertTrue(normalized.isNonDegenerate)

        val degenerate = clampNormalizedRegion(
            anchor = Point(500, 500),
            current = Point(500, 900),
            screen = s,
        )
        assertFalse(degenerate.isNonDegenerate)

        val clamped = clampNormalizedRegion(
            anchor = Point(-50, -10),
            current = Point(5000, 5000),
            screen = s,
        )
        assertEquals(0, clamped.left)
        assertEquals(0, clamped.top)
        assertEquals(1079, clamped.right)
        assertEquals(1919, clamped.bottom)
    }

    @Test
    public fun findNearestPointIndexRespectsHitRadiusAndReturnsClosest() {
        val s = screen(1000, 2000)
        val canvasW = 500f
        val canvasH = 1000f
        val pts = listOf(
            Point(200, 400), // canvas (100, 200)
            Point(600, 800), // canvas (300, 400)
            Point(800, 1600), // canvas (400, 800)
        )

        // Empty list -> -1
        assertEquals(-1, findNearestPointIndex(100f, 200f, emptyList(), canvasW, canvasH, s))

        // Near point 1
        assertEquals(1, findNearestPointIndex(305f, 396f, pts, canvasW, canvasH, s, maxHitRadiusPx = 24f))

        // Outside hit radius -> -1
        assertEquals(-1, findNearestPointIndex(200f, 200f, pts, canvasW, canvasH, s, maxHitRadiusPx = 24f))

        // Infinite hit radius -> nearest is point 0 (dist 100) vs point 1 (dist ~223)
        assertEquals(0, findNearestPointIndex(200f, 200f, pts, canvasW, canvasH, s))
    }

    @Test
    public fun distanceBetweenPointsPxComputesEuclideanDistance() {
        val dist = distanceBetweenPointsPx(Point(10, 20), Point(13, 24))
        assertEquals(5f, dist, 0.001f)
    }
}
