package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.RecordedContact
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.StepItem
import com.protoncracker.klicker.model.Validated
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class PlannerDispatchTest {
    private val screen = Screen.create(1080L, 1920L).value()
    private val capabilities = Capabilities.create(10, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()

    private fun validatedConfigFor(mode: ClickMode): Validated<RunConfig> {
        val region = Region.create(Point(10, 10), Point(100, 100), screen).value()
        val path = Path.create(listOf(Point(10, 10), Point(100, 100)), screen).value()
        val macro = Macro.create("m1", "M1", 1080L, 1920L, listOf(RecordedContact(0L, Point(10, 10), 2_000_000L))).value()
        val builders: Array<() -> RunConfig> = arrayOf(
            { RunConfig.create(ClickMode.FreeRun, points = listOf(Point(50, 50))).value() },
            { RunConfig.create(ClickMode.Multipoint, points = listOf(Point(50, 50), Point(60, 60))).value() },
            { RunConfig.create(ClickMode.Synchronous, points = listOf(Point(50, 50), Point(60, 60))).value() },
            { RunConfig.create(ClickMode.LongClick, points = listOf(Point(50, 50)), contactDurationNanos = 10_000_000L).value() },
            { RunConfig.create(ClickMode.Replay, macro = macro).value() },
            { RunConfig.create(ClickMode.SlidingClick, path = path, contactDurationNanos = 10_000_000L).value() },
            { RunConfig.create(ClickMode.PerimeterClick, region = region).value() },
            { RunConfig.create(ClickMode.RegionClick, region = region).value() },
            { RunConfig.create(ClickMode.Steps, steps = listOf(StepItem(50, 50, 0L, 2_000_000L)), repeatCount = -1).value() },
        )
        val raw = builders[mode.ordinal]()
        return raw.validate(capabilities, screen).value()
    }

    @Test public fun dispatchTableCoversAllNineModesWithDistinctPlanners() {
        assertEquals(9, ClickMode.entries.size)
        assertEquals(ClickMode.entries.size, ModePlanners.registeredCount())

        val planners = ClickMode.entries.map { ModePlanners.forMode(it) }
        assertEquals(9, planners.toSet().size)

        val random = RandomSource.create(11L).value()
        val buffer = BatchBuffer.create(capabilities.maxConcurrentContacts).value()
        for (mode in ClickMode.entries) {
            val cfg = validatedConfigFor(mode)
            val plan = ModePlanners.plan(cfg, capabilities, screen, random).value()
            assertEquals(mode, plan.mode)
            val step = plan.nextBatch(buffer).value()
            assertTrue("Expected contacts for $mode", step.contactCount > 0)
        }
    }

    @Test public fun mismatchedPlannerRejectsWithModeMismatch() {
        val random = RandomSource.create(22L).value()
        val regionConfig = validatedConfigFor(ClickMode.RegionClick)
        for (mode in ClickMode.entries) {
            if (mode == ClickMode.RegionClick) continue
            val err = ModePlanners.forMode(mode).plan(regionConfig, capabilities, screen, random)
            assertTrue(err is Result.Err && err.error == ErrConfig.ModeMismatch(ClickMode.RegionClick))
        }
    }

    @Test public fun steadyStateNextBatchAllocatesZeroBytesForAllModes() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val threadId = Thread.currentThread().threadId()

        val random = RandomSource.create(33L).value()
        val buffer = BatchBuffer.create(capabilities.maxConcurrentContacts).value()

        for (mode in ClickMode.entries) {
            val cfg = validatedConfigFor(mode)
            val plan = ModePlanners.plan(cfg, capabilities, screen, random).value()
            // Warmup JIT & verify initial calls before measuring.
            repeat(20_000) {
                plan.nextBatch(buffer)
            }
            val before = bean.getThreadAllocatedBytes(threadId)
            repeat(5_000) {
                plan.nextBatch(buffer)
            }
            val allocated = bean.getThreadAllocatedBytes(threadId) - before
            assertEquals("Mode $mode allocated in nextBatch", 0L, allocated)
        }
    }
}
