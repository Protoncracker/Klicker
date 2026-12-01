package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.FreeRunPlanner
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class FreeRunPlannerTest {
    private val screen = Screen.create(1080L, 1920L).value()

    @Test public fun unhumanizedDeadlinesEqualExactIndexTimesPeriod() {
        val caps = Capabilities.create(5, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val period = 20_000_000L
        val config = RunConfig.create(
            mode = ClickMode.FreeRun,
            points = listOf(Point(300, 400)),
            periodNanos = period,
            contactDurationNanos = 5_000_000L,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, screen).value()

        val random = RandomSource.create(1L).value()
        val plan = FreeRunPlanner.plan(config, caps, screen, random).value()
        val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val contact = PlannedContact()

        var expectedIndex = 0L
        repeat(4) {
            val step = plan.nextBatch(buffer).value()
            assertTrue(step.hasMore)
            assertEquals(5, step.batch.size)
            for (i in 0 until step.batch.size) {
                step.batch.read(i, contact)
                assertEquals(300, contact.x)
                assertEquals(400, contact.y)
                assertEquals(expectedIndex * period, contact.startOffsetNanos)
                assertEquals(5_000_000L, contact.durationNanos)
                assertFalse(contact.continues)
                expectedIndex++
            }
        }
    }

    @Test public fun minimumPeriodAndMaximumRadiusHumanizerStayWithinBounds() {
        val caps = Capabilities.create(4, 100_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val config = RunConfig.create(
            mode = ClickMode.FreeRun,
            points = listOf(Point(0, 0)),
            periodNanos = caps.minContactDurationNanos,
            contactDurationNanos = caps.minContactDurationNanos,
            humanizer = HumanizerConfig(enabled = true, radiusPx = 5_000, intervalDeviationFraction = 1.0),
        ).value().validate(caps, screen).value()

        val random = RandomSource.create(77L).value()
        val plan = FreeRunPlanner.plan(config, caps, screen, random).value()
        val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val contact = PlannedContact()

        repeat(20) {
            val step = plan.nextBatch(buffer).value()
            assertTrue(step.hasMore)
            assertTrue(step.batch.size in 1..caps.maxConcurrentContacts)
            for (i in 0 until step.batch.size) {
                step.batch.read(i, contact)
                assertTrue(contact.x in 0 until screen.width)
                assertTrue(contact.y in 0 until screen.height)
            }
        }
    }
}
