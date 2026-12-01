package com.protoncracker.klicker.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun <T> Result<T, McError>.requireValue(): T =
    when (this) {
        is Result.Ok -> value
        is Result.Err -> throw AssertionError("Unexpected error: $error")
    }

internal fun Result<*, McError>.requireError(): McError =
    when (this) {
        is Result.Ok -> throw AssertionError("Unexpected success")
        is Result.Err -> error
    }

public class GeometryTest {
    private val screen = Screen.create(100, 200).requireValue()

    @Test public fun invertedCornersNormalizeToTheSameRegion() {
        val forward = Region.create(Point(10, 20), Point(90, 180), screen).requireValue()
        val reverse = Region.create(Point(90, 180), Point(10, 20), screen).requireValue()
        assertEquals(forward, reverse)
        assertEquals(80L, forward.widthPx)
        assertEquals(160L, forward.heightPx)
    }

    @Test public fun eachZeroAreaShapeIsRefused() {
        for ((a, b) in listOf(Point(1, 1) to Point(1, 2), Point(1, 1) to Point(2, 1), Point(1, 1) to Point(1, 1))) {
            assertTrue(Region.create(a, b, screen).requireError() is ErrConfig.OutOfBounds)
        }
    }

    @Test public fun screenCornersAreLegalAndTheNextPixelIsNot() {
        for (point in listOf(Point(0, 0), Point(99, 0), Point(0, 199), Point(99, 199))) {
            assertEquals(point, point.validate(screen).requireValue().value)
        }
        for (point in listOf(Point(-1, 0), Point(0, -1), Point(100, 0), Point(0, 200))) {
            assertTrue(point.validate(screen).requireError() is ErrConfig.OutOfBounds)
        }
    }

    @Test public fun integerExtremesDoNotOverflowRegionArithmetic() {
        val large = Screen.create(Int.MAX_VALUE.toLong(), Int.MAX_VALUE.toLong()).requireValue()
        val region = Region.create(Point(0, 0), Point(Int.MAX_VALUE - 1, Int.MAX_VALUE - 1), large).requireValue()
        assertEquals(Int.MAX_VALUE.toLong() - 1, region.widthPx)
        assertTrue(Region.create(Point(Int.MIN_VALUE, 0), Point(Int.MAX_VALUE, 1), large).requireError() is ErrConfig.OutOfBounds)
    }

    @Test public fun hostileScreenSizesAreRefusedBeforeNarrowing() {
        for (dimension in listOf(Long.MIN_VALUE, -1, 0, Int.MAX_VALUE.toLong() + 1, Long.MAX_VALUE)) {
            assertTrue(Screen.create(dimension, 10).requireError() is ErrConfig.OutOfBounds)
            assertTrue(Screen.create(10, dimension).requireError() is ErrConfig.OutOfBounds)
        }
    }

    @Test public fun regionCannotExceedItsScreen() {
        for (point in listOf(Point(-1, 1), Point(100, 1), Point(1, 200), Point(Int.MAX_VALUE, Int.MAX_VALUE))) {
            assertTrue(Region.create(Point(0, 0), point, screen).requireError() is ErrConfig.OutOfBounds)
        }
    }

    @Test public fun emptyAndSinglePointPathsReturnTheirSpecificError() {
        for (points in listOf(emptyList(), listOf(Point(1, 1)))) {
            assertEquals(ErrConfig.EmptyPointSet(2, points.size), Path.create(points, screen).requireError())
        }
    }

    @Test public fun pathsSnapshotCallerOwnershipAndRejectBadPoints() {
        val input = mutableListOf(Point(1, 1), Point(2, 2))
        val path = Path.create(input, screen).requireValue()
        input[0] = Point(99, 199)
        input.clear()
        assertEquals(listOf(Point(1, 1), Point(2, 2)), path.points)
        assertEquals(2, path.size)
        assertTrue(Path.create(listOf(Point(1, 1), Point(100, 2)), screen).requireError() is ErrConfig.OutOfBounds)
    }

    @Test public fun identicalPathPointsRemainLegalForHeldContacts() {
        assertEquals(2, Path.create(listOf(Point(1, 1), Point(1, 1)), screen).requireValue().size)
    }

    @Test public fun regionContainsItsEdgesAndExcludesOutsidePixels() {
        val region = Region.create(Point(10, 20), Point(90, 180), screen).requireValue()
        assertTrue(region.contains(Point(10, 20)))
        assertTrue(region.contains(Point(90, 180)))
        assertFalse(region.contains(Point(9, 20)))
        assertFalse(region.contains(Point(90, 181)))
    }

    @Test public fun pathInputsAreBoundedAndMalformedCollectionsAreTypedFailures() {
        assertEquals(ErrConfig.EmptyPointSet(2, 0), Path.create(null, screen).requireError())
        assertTrue(Path.create(listOf(null, Point(1, 1)), screen).requireError() is ErrConfig.OutOfBounds)
        assertEquals(ErrConfig.TooManyPoints(4096, 4097), Path.create(java.util.Collections.nCopies(4097, Point(1, 1)), screen).requireError())
        val broken = object : AbstractList<Point>() {
            override val size: Int get() = 2
            override fun get(index: Int): Point = throw IllegalStateException("Simulated hostile collection")
        }
        assertTrue(Path.create(broken, screen).requireError() is ErrConfig.OutOfBounds)
    }

    @Test public fun allocationFailureBecomesAReusableTypedError() {
        val failure = modelResult<Int> { throw OutOfMemoryError("Injected allocation failure") }
        assertEquals(McError.AllocationFailed, failure.requireError())
    }
}
