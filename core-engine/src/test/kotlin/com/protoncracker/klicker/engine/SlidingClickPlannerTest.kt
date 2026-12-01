package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.SlidingClickPlanner
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class SlidingClickPlannerTest {
    private val screen = Screen.create(1080L, 1920L).value()

    private fun collectSegments(
        points: List<Point>,
        durationNanos: Long,
        caps: Capabilities,
        humanizer: HumanizerConfig = HumanizerConfig(enabled = false),
    ): List<PlannedContact> {
        val path = Path.create(points, screen).value()
        val config = RunConfig.create(
            mode = ClickMode.SlidingClick,
            path = path,
            periodNanos = maxOf(caps.minContactDurationNanos, 20_000_000L),
            contactDurationNanos = durationNanos,
            humanizer = humanizer,
        ).value().validate(caps, screen).value()
        val plan = SlidingClickPlanner.plan(config, caps, screen, RandomSource.create(55L).value()).value()
        val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val out = mutableListOf<PlannedContact>()
        while (true) {
            val step = plan.nextBatch(buffer).value()
            for (i in 0 until step.batch.size) {
                val c = PlannedContact()
                step.batch.read(i, c)
                out.add(c)
            }
            if (!step.hasMore) break
        }
        return out
    }

    @Test public fun distantPathInterpolatesContinuouslyWithinStepBudget() {
        val caps = Capabilities.create(4, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val segments = collectSegments(
            points = listOf(Point(0, 0), Point(1000, 0)),
            durationNanos = 500_000_000L,
            caps = caps,
        )
        assertTrue(segments.size > 1)
        assertEquals(0, segments.first().x)
        assertEquals(0, segments.first().y)
        assertEquals(1000, segments.last().endX)
        assertEquals(0, segments.last().endY)
        assertEquals(500_000_000L, segments.sumOf { it.durationNanos })

        for (i in segments.indices) {
            val seg = segments[i]
            val jump = hypot((seg.endX - seg.x).toDouble(), (seg.endY - seg.y).toDouble())
            assertTrue("jump=$jump exceeds step", jump <= SlidingClickPlanner.DEFAULT_MAX_STEP_PX + 1.0)
            assertEquals(i < segments.size - 1, seg.continues)
            assertEquals(0, seg.contactId)
            if (i > 0) {
                assertEquals(segments[i - 1].endX, seg.x)
                assertEquals(segments[i - 1].endY, seg.y)
                assertEquals(segments[i - 1].startOffsetNanos + segments[i - 1].durationNanos, seg.startOffsetNanos)
            }
        }
        assertFalse(segments.last().continues)
    }

    @Test public fun identicalPointsLongPathAndOneMillisecondGestureMaxWorkCleanly() {
        val caps = Capabilities.create(4, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()

        // Path of two identical points (zero length) must not divide by zero.
        val stationary = collectSegments(
            points = listOf(Point(300, 400), Point(300, 400)),
            durationNanos = 50_000_000L,
            caps = caps,
        )
        assertEquals(1, stationary.size)
        assertEquals(300, stationary[0].x)
        assertEquals(300, stationary[0].endX)
        assertFalse(stationary[0].continues)

        // Path longer than screen diagonal across multiple vertices with humanizer enabled.
        val diagonal = collectSegments(
            points = listOf(Point(0, 0), Point(1079, 1919), Point(0, 1919), Point(1079, 0)),
            durationNanos = 1_000_000_000L,
            caps = caps,
            humanizer = HumanizerConfig(enabled = true, radiusPx = 10, intervalDeviationFraction = 0.2),
        )
        assertEquals(1_000_000_000L, diagonal.sumOf { it.durationNanos })
        for (i in diagonal.indices) {
            assertTrue(diagonal[i].x in 0 until screen.width)
            assertTrue(diagonal[i].y in 0 until screen.height)
            assertTrue(diagonal[i].endX in 0 until screen.width)
            assertTrue(diagonal[i].endY in 0 until screen.height)
            if (i > 0) {
                assertEquals(diagonal[i - 1].endX, diagonal[i].x)
                assertEquals(diagonal[i - 1].endY, diagonal[i].y)
            }
        }

        // maxGestureDurationNanos of 1ms.
        val msCaps = Capabilities.create(2, 1_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val msSegs = collectSegments(
            points = listOf(Point(10, 10), Point(20, 20)),
            durationNanos = 1_000_000L,
            caps = msCaps,
        )
        assertEquals(1, msSegs.size)
        assertEquals(1_000_000L, msSegs[0].durationNanos)
        assertFalse(msSegs[0].continues)
    }
}
