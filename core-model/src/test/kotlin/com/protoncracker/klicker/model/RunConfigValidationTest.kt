package com.protoncracker.klicker.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal val testScreen: Screen get() = Screen.create(100, 200).requireValue()
internal fun testCapabilities(count: Int = 10): Capabilities =
    Capabilities.create(count, 60_000_000_000, 100.0, 1_000_000, 1.0, 1).requireValue()

public class RunConfigValidationTest {
    @Test public fun invalidConfigurationReturnsEveryConfigVariant() {
        val cases = listOf(
            RunConfig.create(ClickMode.FreeRun).requireValue() to ErrConfig.EmptyPointSet::class.java,
            RunConfig.create(ClickMode.Synchronous, points = listOf(Point(1, 1), Point(2, 2))).requireValue() to ErrConfig.TooManyPoints::class.java,
            RunConfig.create(ClickMode.FreeRun, points = listOf(Point(1, 1)), periodNanos = 999_999).requireValue() to ErrConfig.PeriodTooSmall::class.java,
            RunConfig.create(ClickMode.FreeRun, points = listOf(Point(100, 1))).requireValue() to ErrConfig.OutOfBounds::class.java,
            RunConfig.create(ClickMode.RegionClick).requireValue() to ErrConfig.ModeMismatch::class.java,
        )
        for ((config, type) in cases) assertTrue(type.isInstance(config.validate(testCapabilities(1), testScreen).requireError()))
        assertEquals(ErrConfig::class.java.permittedSubclasses.toSet(), cases.map { it.second }.toSet())
    }

    @Test public fun eachModeRejectsPopulatedFieldsThatDoNotBelongToIt() {
        val region = Region.create(Point(10, 10), Point(50, 50), testScreen).requireValue()
        val path = Path.create(listOf(Point(1, 1), Point(2, 2)), testScreen).requireValue()
        for (mode in ClickMode.entries) {
            val config = RunConfig.create(mode, points = listOf(Point(1, 1)), region = region, path = path).requireValue()
            assertEquals(ErrConfig.ModeMismatch(mode), config.validate(testCapabilities(), testScreen).requireError())
        }
    }

    @Test public fun capabilitiesChangeLegalityWithoutChangingTheSavedConfig() {
        val config = RunConfig.create(ClickMode.Synchronous, points = listOf(Point(1, 1), Point(2, 2))).requireValue()
        assertEquals(config, config.validate(testCapabilities(2), testScreen).requireValue().value)
        assertEquals(ErrConfig.TooManyPoints(1, 2), config.validate(testCapabilities(1), testScreen).requireError())
    }

    @Test public fun durationAndPointCountAreNotSilentlyClamped() {
        for (duration in listOf(-1L, 0L, 999_999L, Long.MAX_VALUE)) {
            val config = RunConfig.create(ClickMode.FreeRun, points = listOf(Point(1, 1)), contactDurationNanos = duration).requireValue()
            assertTrue(config.validate(testCapabilities(), testScreen).requireError() is ErrConfig.OutOfBounds)
            assertEquals(duration, config.contactDurationNanos)
        }
    }

    @Test public fun configurationSnapshotsInputAndIndependentSchedules() {
        val points = mutableListOf(Point(1, 1), Point(2, 2))
        val periods = mutableListOf(2_000_000L, 3_000_000L)
        val config = RunConfig.create(ClickMode.Multipoint, points = points, pointPeriodsNanos = periods).requireValue()
        points.clear()
        periods[0] = -1
        assertEquals(2, config.points.size)
        assertEquals(listOf(2_000_000L, 3_000_000L), config.pointPeriodsNanos)
        assertTrue(config.validate(testCapabilities(), testScreen) is Result.Ok)
    }

    @Test public fun heldContactsMayExceedOneGestureButOrdinaryTapsMayNot() {
        val held = RunConfig.create(ClickMode.LongClick, points = listOf(Point(1, 1)), contactDurationNanos = 150_000_000_000).requireValue()
        assertTrue(held.validate(testCapabilities(), testScreen) is Result.Ok)
        val tap = RunConfig.create(ClickMode.FreeRun, points = held.points, contactDurationNanos = held.contactDurationNanos).requireValue()
        assertTrue(tap.validate(testCapabilities(), testScreen).requireError() is ErrConfig.OutOfBounds)
    }

    @Test public fun replayRequiresAMacroAndRegionPathAreRecheckedOnScreenChange() {
        val region = Region.create(Point(20, 20), Point(90, 190), testScreen).requireValue()
        val path = Path.create(listOf(Point(20, 20), Point(90, 190)), testScreen).requireValue()
        val smaller = Screen.create(10, 10).requireValue()
        assertTrue(RunConfig.create(ClickMode.RegionClick, region = region).requireValue().validate(testCapabilities(), smaller).requireError() is ErrConfig.OutOfBounds)
        assertTrue(RunConfig.create(ClickMode.SlidingClick, path = path).requireValue().validate(testCapabilities(), smaller).requireError() is ErrConfig.OutOfBounds)
        assertEquals(ErrConfig.ModeMismatch(ClickMode.Replay), RunConfig.create(ClickMode.Replay).requireValue().validate(testCapabilities(), testScreen).requireError())
    }

    @Test public fun independentTimingShapesAndNonpositivePerimeterStepsAreRefused() {
        val config = RunConfig.create(ClickMode.Multipoint, points = listOf(Point(1, 1)), pointPeriodsNanos = listOf(1L, 2L)).requireValue()
        assertEquals(ErrConfig.ModeMismatch(ClickMode.Multipoint), config.validate(testCapabilities(), testScreen).requireError())
        val region = Region.create(Point(10, 10), Point(50, 50), testScreen).requireValue()
        assertTrue(RunConfig.create(ClickMode.PerimeterClick, region = region, perimeterStepPx = 0).requireValue().validate(testCapabilities(), testScreen).requireError() is ErrConfig.OutOfBounds)
    }

    @Test public fun repeatCountRejectsValuesBelowMinusOneAndAcceptsValidCounts() {
        val invalid = RunConfig.create(ClickMode.FreeRun, points = listOf(Point(1, 1)), repeatCount = -2).requireValue()
        assertTrue(invalid.validate(testCapabilities(), testScreen).requireError() is ErrConfig.OutOfBounds)

        for (repeat in listOf(-1, 0, 1, 5)) {
            val valid = RunConfig.create(ClickMode.FreeRun, points = listOf(Point(1, 1)), repeatCount = repeat).requireValue()
            assertTrue(valid.validate(testCapabilities(), testScreen) is Result.Ok)
            assertEquals(repeat, valid.repeatCount)
        }
    }

    @Test public fun stepsModeValidatesStepListCoordinatesWaitAndHoldDurations() {
        val empty = RunConfig.create(ClickMode.Steps).requireValue()
        assertEquals(ErrConfig.EmptyPointSet(1, 0), empty.validate(testCapabilities(), testScreen).requireError())

        val outOfBounds = RunConfig.create(
            ClickMode.Steps,
            steps = listOf(StepItem(x = 100, y = 10, waitBeforeNanos = 0L, holdDurationNanos = 1_000_000L)),
        ).requireValue()
        assertTrue(outOfBounds.validate(testCapabilities(), testScreen).requireError() is ErrConfig.OutOfBounds)

        val negativeWait = RunConfig.create(
            ClickMode.Steps,
            steps = listOf(StepItem(x = 10, y = 10, waitBeforeNanos = -1L, holdDurationNanos = 1_000_000L)),
        ).requireValue()
        assertTrue(negativeWait.validate(testCapabilities(), testScreen).requireError() is ErrConfig.OutOfBounds)

        val shortHold = RunConfig.create(
            ClickMode.Steps,
            steps = listOf(StepItem(x = 10, y = 10, waitBeforeNanos = 0L, holdDurationNanos = 500_000L)),
        ).requireValue()
        assertTrue(shortHold.validate(testCapabilities(), testScreen).requireError() is ErrConfig.OutOfBounds)

        val sig = UiTargetSignature("com.example.app", "com.example.app:id/btn", "android.widget.Button", 0, 0, 20, 20)
        val valid = RunConfig.create(
            ClickMode.Steps,
            steps = listOf(StepItem(x = 10, y = 10, waitBeforeNanos = 5_000_000L, holdDurationNanos = 2_000_000L, smartTarget = sig)),
            smartStepsEnabled = true,
            repeatCount = 2,
        ).requireValue()
        assertTrue(valid.validate(testCapabilities(), testScreen) is Result.Ok)
        assertTrue(valid.smartStepsEnabled)
        assertEquals(1, valid.steps.size)
        assertEquals(sig, valid.steps[0].smartTarget)
    }
}
