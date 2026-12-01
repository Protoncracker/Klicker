package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.MultipointPlanner
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class MultipointPlannerTest {
    private val screen = Screen.create(1080L, 1920L).value()

    @Test public fun threeDistinctPeriodsMergeInAscendingDeadlineOrder() {
        val caps = Capabilities.create(10, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val config = RunConfig.create(
            mode = ClickMode.Multipoint,
            points = listOf(Point(10, 10), Point(20, 20), Point(30, 30)),
            pointPeriodsNanos = listOf(10_000_000L, 15_000_000L, 25_000_000L),
            pointPhasesNanos = listOf(0L, 2_000_000L, 5_000_000L),
            contactDurationNanos = 1_000_000L,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, screen).value()

        val plan = MultipointPlanner.plan(config, caps, screen, RandomSource.create(1L).value()).value()
        val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val step = plan.nextBatch(buffer).value()
        assertEquals(10, step.batch.size)

        val expectedOffsets = longArrayOf(
            0L, 2_000_000L, 5_000_000L, 10_000_000L, 17_000_000L,
            20_000_000L, 30_000_000L, 30_000_000L, 32_000_000L, 40_000_000L,
        )
        val contact = PlannedContact()
        for (i in expectedOffsets.indices) {
            step.batch.read(i, contact)
            assertEquals(expectedOffsets[i], contact.startOffsetNanos)
        }
    }

    @Test public fun singlePointIdenticalPeriodsAndCapabilityLimitWorkCleanly() {
        val singleCaps = Capabilities.create(1, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val singleCfg = RunConfig.create(
            mode = ClickMode.Multipoint,
            points = listOf(Point(50, 60)),
            periodNanos = singleCaps.minContactDurationNanos,
            contactDurationNanos = singleCaps.minContactDurationNanos,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(singleCaps, screen).value()

        val singlePlan = MultipointPlanner.plan(singleCfg, singleCaps, screen, RandomSource.create(2L).value()).value()
        val singleBuf = BatchBuffer.create(1).value()
        val c = PlannedContact()
        repeat(3) { idx ->
            val step = singlePlan.nextBatch(singleBuf).value()
            assertEquals(1, step.batch.size)
            step.batch.read(0, c)
            assertEquals(idx * singleCaps.minContactDurationNanos, c.startOffsetNanos)
        }

        // Identical periods at capability limit with maximum radius humanizer.
        val limitCaps = Capabilities.create(4, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val points = listOf(Point(0, 0), Point(1079, 0), Point(0, 1919), Point(1079, 1919))
        val limitCfg = RunConfig.create(
            mode = ClickMode.Multipoint,
            points = points,
            pointPeriodsNanos = listOf(10_000_000L, 10_000_000L, 10_000_000L, 10_000_000L),
            contactDurationNanos = 1_000_000L,
            humanizer = HumanizerConfig(enabled = true, radiusPx = 5000, intervalDeviationFraction = 0.5),
        ).value().validate(limitCaps, screen).value()

        val limitPlan = MultipointPlanner.plan(limitCfg, limitCaps, screen, RandomSource.create(3L).value()).value()
        val limitBuf = BatchBuffer.create(limitCaps.maxConcurrentContacts).value()
        val step = limitPlan.nextBatch(limitBuf).value()
        assertEquals(4, step.batch.size)
        for (i in 0 until step.batch.size) {
            step.batch.read(i, c)
            assertTrue(c.x in 0 until screen.width)
            assertTrue(c.y in 0 until screen.height)
        }
    }
}
