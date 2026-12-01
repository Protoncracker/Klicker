package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.LongClickPlanner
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

public class LongClickPlannerTest {
    private val screen = Screen.create(1080L, 1920L).value()

    private fun collectSegments(
        holdDuration: Long,
        minDur: Long = 1_000_000L,
        maxDur: Long = 60_000_000_000L,
        humanizer: HumanizerConfig = HumanizerConfig(enabled = false),
    ): List<PlannedContact> {
        val caps = Capabilities.create(4, maxDur, 100.0, minDur, 1.0, 1L).value()
        val config = RunConfig.create(
            mode = ClickMode.LongClick,
            points = listOf(Point(500, 700)),
            periodNanos = maxOf(minDur, 20_000_000L),
            contactDurationNanos = holdDuration,
            humanizer = humanizer,
        ).value().validate(caps, screen).value()
        val plan = LongClickPlanner.plan(config, caps, screen, RandomSource.create(13L).value()).value()
        val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val segments = mutableListOf<PlannedContact>()
        while (true) {
            val step = plan.nextBatch(buffer).value()
            for (i in 0 until step.batch.size) {
                val c = PlannedContact()
                step.batch.read(i, c)
                segments.add(c)
            }
            if (!step.hasMore) break
        }
        // Calling nextBatch after completion returns empty with hasMore == false.
        val done = plan.nextBatch(buffer).value()
        assertEquals(0, done.contactCount)
        assertFalse(done.hasMore)
        return segments
    }

    @Test public fun hundredFiftySecondHoldAgainstSixtySecondMaxYieldsThreeContiguousSegments() {
        val segments = collectSegments(150_000_000_000L, maxDur = 60_000_000_000L)
        assertEquals(3, segments.size)
        assertEquals(60_000_000_000L, segments[0].durationNanos)
        assertEquals(60_000_000_000L, segments[1].durationNanos)
        assertEquals(30_000_000_000L, segments[2].durationNanos)
        assertTrue(segments[0].continues)
        assertTrue(segments[1].continues)
        assertFalse(segments[2].continues)
        for (i in 1 until segments.size) {
            assertEquals(segments[i - 1].startOffsetNanos + segments[i - 1].durationNanos, segments[i].startOffsetNanos)
            assertEquals(segments[0].x, segments[i].x)
            assertEquals(segments[0].y, segments[i].y)
            assertEquals(segments[0].contactId, segments[i].contactId)
        }
    }

    @Test public fun holdShorterThanExactAndJustAboveSegmentLimitRespectsMinDuration() {
        val shorter = collectSegments(15_000_000L)
        assertEquals(1, shorter.size)
        assertFalse(shorter[0].continues)
        assertEquals(15_000_000L, shorter[0].durationNanos)

        val exact = collectSegments(60_000_000_000L)
        assertEquals(1, exact.size)
        assertFalse(exact[0].continues)
        assertEquals(60_000_000_000L, exact[0].durationNanos)

        val justOver = collectSegments(60_000_000_001L, minDur = 1_000_000L, maxDur = 60_000_000_000L)
        assertEquals(2, justOver.size)
        assertTrue(justOver[0].continues)
        assertFalse(justOver[1].continues)
        assertTrue(justOver[0].durationNanos >= 1_000_000L && justOver[0].durationNanos <= 60_000_000_000L)
        assertTrue(justOver[1].durationNanos >= 1_000_000L && justOver[1].durationNanos <= 60_000_000_000L)
        assertEquals(60_000_000_001L, justOver.sumOf { it.durationNanos })
    }

    @Test public fun oneMillisecondMaxGestureDurationSplitsCleanlyAndHoldsHumanizedPosition() {
        val segments = collectSegments(
            holdDuration = 5_000_000L,
            minDur = 500_000L,
            maxDur = 1_000_000L,
            humanizer = HumanizerConfig(enabled = true, radiusPx = 10, intervalDeviationFraction = 0.2),
        )
        assertEquals(5, segments.size)
        assertEquals(5_000_000L, segments.sumOf { it.durationNanos })
        for (i in segments.indices) {
            assertEquals(i < segments.size - 1, segments[i].continues)
            assertEquals(segments[0].x, segments[i].x)
            assertEquals(segments[0].y, segments[i].y)
            if (i > 0) {
                assertEquals(segments[i - 1].startOffsetNanos + segments[i - 1].durationNanos, segments[i].startOffsetNanos)
            }
        }
    }
}
