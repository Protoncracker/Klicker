package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.SynchronousPlanner
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class SynchronousPlannerTest {
    private val screen = Screen.create(1080L, 1920L).value()

    @Test public fun allPointsShareOneBatchAndIdenticalStartOffsetWhenUnhumanized() {
        val caps = Capabilities.create(4, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val points = listOf(Point(10, 20), Point(30, 40), Point(50, 60), Point(70, 80))
        val period = 25_000_000L
        val config = RunConfig.create(
            mode = ClickMode.Synchronous,
            points = points,
            periodNanos = period,
            contactDurationNanos = 2_000_000L,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, screen).value()

        val plan = SynchronousPlanner.plan(config, caps, screen, RandomSource.create(10L).value()).value()
        val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val contact = PlannedContact()

        repeat(3) { wave ->
            val step = plan.nextBatch(buffer).value()
            assertTrue(step.hasMore)
            assertEquals(4, step.batch.size)
            for (i in 0 until step.batch.size) {
                step.batch.read(i, contact)
                assertEquals(points[i].x, contact.x)
                assertEquals(points[i].y, contact.y)
                assertEquals(wave * period, contact.startOffsetNanos)
                assertEquals(i, contact.contactId)
            }
        }
    }

    @Test public fun exceedingCapabilityRejectedAtValidationAndMaxRadiusStaysInScreen() {
        val smallCaps = Capabilities.create(2, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val tooMany = RunConfig.create(
            mode = ClickMode.Synchronous,
            points = listOf(Point(1, 1), Point(2, 2), Point(3, 3)),
        ).value().validate(smallCaps, screen)
        assertTrue(tooMany is Result.Err && tooMany.error is ErrConfig.TooManyPoints)

        val exactCfg = RunConfig.create(
            mode = ClickMode.Synchronous,
            points = listOf(Point(0, 0), Point(1079, 1919)),
            periodNanos = smallCaps.minContactDurationNanos,
            contactDurationNanos = smallCaps.minContactDurationNanos,
            humanizer = HumanizerConfig(enabled = true, radiusPx = 5_000, intervalDeviationFraction = 1.0),
        ).value().validate(smallCaps, screen).value()

        val plan = SynchronousPlanner.plan(exactCfg, smallCaps, screen, RandomSource.create(99L).value()).value()
        val buffer = BatchBuffer.create(smallCaps.maxConcurrentContacts).value()
        val contact = PlannedContact()
        val step = plan.nextBatch(buffer).value()
        assertEquals(2, step.batch.size)
        for (i in 0 until step.batch.size) {
            step.batch.read(i, contact)
            assertTrue(contact.x in 0 until screen.width)
            assertTrue(contact.y in 0 until screen.height)
        }
    }
}
