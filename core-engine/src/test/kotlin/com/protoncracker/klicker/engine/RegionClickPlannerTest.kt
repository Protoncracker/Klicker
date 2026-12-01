package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.RegionClickPlanner
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

public class RegionClickPlannerTest {
    private val screen = Screen.create(1080L, 1920L).value()

    @Test public fun hundredThousandDrawsAreInsideRegionAndUniformAcrossQuadrants() {
        val caps = Capabilities.create(100, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        // 200x200 inclusive pixels (0..199 x 0..199) -> 4 equal 100x100 quadrants.
        val region = Region.create(Point(0, 0), Point(199, 199), screen).value()
        val config = RunConfig.create(
            mode = ClickMode.RegionClick,
            region = region,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, screen).value()

        val plan = RegionClickPlanner.plan(config, caps, screen, RandomSource.create(45L).value()).value()
        val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val c = PlannedContact()
        val quadrants = IntArray(4)

        repeat(1_000) {
            val step = plan.nextBatch(buffer).value()
            for (i in 0 until step.batch.size) {
                step.batch.read(i, c)
                assertTrue(c.x in region.left..region.right)
                assertTrue(c.y in region.top..region.bottom)
                val q = (if (c.x >= 100) 1 else 0) or (if (c.y >= 100) 2 else 0)
                quadrants[q]++
            }
        }
        val total = quadrants.sum()
        assertTrue(total == 100_000)
        for (q in quadrants) {
            assertTrue("quadrant count=$q", abs(q - 25_000.0) <= 250.0)
        }
    }

    @Test public fun thinRegionsAndEdgeHumanizerClampInsideScreen() {
        val caps = Capabilities.create(10, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()
        val edgeRegion = Region.create(Point(0, 0), Point(1, 10), screen).value()
        val cfg = RunConfig.create(
            mode = ClickMode.RegionClick,
            region = edgeRegion,
            humanizer = HumanizerConfig(enabled = true, radiusPx = 1, intervalDeviationFraction = 0.2),
        ).value().validate(caps, screen).value()
        val plan = RegionClickPlanner.plan(cfg, caps, screen, RandomSource.create(17L).value()).value()
        val buffer = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val c = PlannedContact()
        repeat(5) {
            val step = plan.nextBatch(buffer).value()
            for (i in 0 until step.batch.size) {
                step.batch.read(i, c)
                assertTrue(c.x in 0 until screen.width)
                assertTrue(c.y in 0 until screen.height)
            }
        }
    }
}
