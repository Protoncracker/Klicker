package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.PerimeterClickPlanner
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class PerimeterClickPlannerTest {
    private val screen = Screen.create(1080L, 1920L).value()
    private val caps = Capabilities.create(10, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()

    private fun isOnOutline(x: Int, y: Int, region: Region): Boolean =
        ((x == region.left || x == region.right) && y in region.top..region.bottom) ||
            ((y == region.top || y == region.bottom) && x in region.left..region.right)

    @Test public fun contactsWalkOutlineEvenlyAndWrapOncePerPerimeter() {
        // Square 10..20 x 10..20 => w=10, h=10, perimeter = 40. Step = 5 => 8 contacts per cycle.
        val region = Region.create(Point(10, 10), Point(20, 20), screen).value()
        val config = RunConfig.create(
            mode = ClickMode.PerimeterClick,
            region = region,
            perimeterStepPx = 5L,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, screen).value()

        val plan = PerimeterClickPlanner.plan(config, caps, screen, RandomSource.create(1L).value()).value()
        val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val step1 = plan.nextBatch(buffer).value() // 10 contacts: indices 0..9
        val c = PlannedContact()
        val points = Array(8) { idx ->
            step1.batch.read(idx, c)
            assertTrue("(${c.x}, ${c.y}) not on outline", isOnOutline(c.x, c.y, region))
            Point(c.x, c.y)
        }
        // Index 8 and 9 must wrap exactly to index 0 and 1.
        step1.batch.read(8, c)
        assertEquals(points[0], Point(c.x, c.y))
        step1.batch.read(9, c)
        assertEquals(points[1], Point(c.x, c.y))

        // Verify clockwise corner sequence.
        assertEquals(Point(10, 10), points[0])
        assertEquals(Point(15, 10), points[1])
        assertEquals(Point(20, 10), points[2])
        assertEquals(Point(20, 15), points[3])
        assertEquals(Point(20, 20), points[4])
        assertEquals(Point(15, 20), points[5])
        assertEquals(Point(10, 20), points[6])
        assertEquals(Point(10, 15), points[7])
    }

    @Test public fun thinRegionsStepLargerThanPerimeterZeroStepAndEdgeHumanizer() {
        // Step zero refused at validation.
        val sq = Region.create(Point(10, 10), Point(20, 20), screen).value()
        val zeroStep = RunConfig.create(ClickMode.PerimeterClick, region = sq, perimeterStepPx = 0L)
            .value().validate(caps, screen)
        assertTrue(zeroStep is Result.Err && zeroStep.error is ErrConfig.OutOfBounds)

        // One-pixel-wide and one-pixel-tall regions.
        val thinWide = Region.create(Point(100, 100), Point(101, 110), screen).value()
        val thinTall = Region.create(Point(100, 100), Point(110, 101), screen).value()
        for (region in listOf(thinWide, thinTall)) {
            val cfg = RunConfig.create(
                mode = ClickMode.PerimeterClick,
                region = region,
                perimeterStepPx = 1L,
                humanizer = HumanizerConfig(enabled = false, radiusPx = 0),
            ).value().validate(caps, screen).value()
            val plan = PerimeterClickPlanner.plan(cfg, caps, screen, RandomSource.create(2L).value()).value()
            val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
            val c = PlannedContact()
            repeat(3) {
                val step = plan.nextBatch(buffer).value()
                for (i in 0 until step.batch.size) {
                    step.batch.read(i, c)
                    assertTrue(isOnOutline(c.x, c.y, region))
                }
            }
        }

        // Step larger than perimeter wraps cleanly without overflow.
        val largeStepCfg = RunConfig.create(
            mode = ClickMode.PerimeterClick,
            region = sq,
            perimeterStepPx = 1_000_003L,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, screen).value()
        val largeStepPlan = PerimeterClickPlanner.plan(largeStepCfg, caps, screen, RandomSource.create(3L).value()).value()
        val buf = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val c = PlannedContact()
        val s = largeStepPlan.nextBatch(buf).value()
        for (i in 0 until s.batch.size) {
            s.batch.read(i, c)
            assertTrue(isOnOutline(c.x, c.y, sq))
        }

        // Region at screen edge with non-zero humanizer radius clamps inside screen.
        val edgeRegion = Region.create(Point(0, 0), Point(20, 20), screen).value()
        val edgeCfg = RunConfig.create(
            mode = ClickMode.PerimeterClick,
            region = edgeRegion,
            perimeterStepPx = 3L,
            humanizer = HumanizerConfig(enabled = true, radiusPx = 20, intervalDeviationFraction = 0.1),
        ).value().validate(caps, screen).value()
        val edgePlan = PerimeterClickPlanner.plan(edgeCfg, caps, screen, RandomSource.create(4L).value()).value()
        val edgeStep = edgePlan.nextBatch(buf).value()
        for (i in 0 until edgeStep.batch.size) {
            edgeStep.batch.read(i, c)
            assertTrue(c.x in 0 until screen.width)
            assertTrue(c.y in 0 until screen.height)
        }
    }
}
