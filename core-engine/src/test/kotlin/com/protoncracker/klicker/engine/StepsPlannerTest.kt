package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.StepsPlanner
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.Path
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.RecordedContact
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.StepItem
import com.protoncracker.klicker.model.UiTargetSignature
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class StepsPlannerTest {
    private val screen = Screen.create(1080L, 1920L).value()
    private val capabilities = Capabilities.create(10, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()

    @Test public fun manualStepsExecuteSequentiallyWithWaitAndHoldAndSinglePassDefault() {
        val steps = listOf(
            StepItem(100, 200, waitBeforeNanos = 5_000_000L, holdDurationNanos = 2_000_000L),
            StepItem(300, 400, waitBeforeNanos = 10_000_000L, holdDurationNanos = 3_000_000L),
        )
        val cfg = RunConfig.create(
            ClickMode.Steps,
            steps = steps,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(capabilities, screen).value()
        val plan = ModePlanners.plan(cfg, capabilities, screen, RandomSource.create(1L).value()).value()
        val buffer = BatchBuffer.create(10).value()

        val s1 = plan.nextBatch(buffer).value()
        assertFalse(s1.hasMore)
        assertEquals(2, s1.contactCount)
        val c0 = PlannedContact()
        val c1 = PlannedContact()
        buffer.read(0, c0).value()
        buffer.read(1, c1).value()
        assertEquals(100, c0.x)
        assertEquals(200, c0.y)
        assertEquals(5_000_000L, c0.startOffsetNanos)
        assertEquals(2_000_000L, c0.durationNanos)
        assertEquals(300, c1.x)
        assertEquals(400, c1.y)
        assertEquals(17_000_000L, c1.startOffsetNanos)
        assertEquals(3_000_000L, c1.durationNanos)
    }

    @Test public fun stepsSmartModeEmitsOnePerBatchAndResolvesOrFallsBack() {
        val sigA = UiTargetSignature("com.test", "com.test:id/a", "android.widget.Button", 0, 0, 100, 100)
        val sigB = UiTargetSignature("com.test", "com.test:id/b", "android.widget.Button", 0, 0, 100, 100)
        val steps = listOf(
            StepItem(10, 20, waitBeforeNanos = 1_000_000L, holdDurationNanos = 2_000_000L, smartTarget = sigA),
            StepItem(30, 40, waitBeforeNanos = 1_000_000L, holdDurationNanos = 2_000_000L, smartTarget = sigB),
        )
        val cfg = RunConfig.create(
            ClickMode.Steps,
            steps = steps,
            humanizer = HumanizerConfig(enabled = false),
            smartStepsEnabled = true,
            repeatCount = 2,
        ).value().validate(capabilities, screen).value()

        var calls = 0
        val resolver = StepTargetResolver { sig, _, _ ->
            calls++
            if (sig.viewIdResourceName.endsWith("/a")) StepTargetResolver.pack(500, 600) else StepTargetResolver.NO_MATCH
        }

        val plan = ModePlanners.plan(cfg, capabilities, screen, RandomSource.create(2L).value(), resolver).value()
        val buffer = BatchBuffer.create(10).value()
        val c = PlannedContact()

        val s1 = plan.nextBatch(buffer).value()
        assertTrue(s1.hasMore)
        assertEquals(1, s1.contactCount)
        buffer.read(0, c).value()
        assertEquals(500, c.x)
        assertEquals(600, c.y)

        val s2 = plan.nextBatch(buffer).value()
        assertTrue(s2.hasMore)
        assertEquals(1, s2.contactCount)
        buffer.read(0, c).value()
        assertEquals(30, c.x)
        assertEquals(40, c.y)

        val s3 = plan.nextBatch(buffer).value()
        assertTrue(s3.hasMore)
        assertEquals(1, s3.contactCount)

        val s4 = plan.nextBatch(buffer).value()
        assertFalse(s4.hasMore)
        assertEquals(1, s4.contactCount)
        assertEquals(4, calls)
    }

    @Test public fun finiteAndInfiniteRepeatCountWorkAcrossAllModes() {
        val region = Region.create(Point(10, 10), Point(100, 100), screen).value()
        val path = Path.create(listOf(Point(10, 10), Point(100, 100)), screen).value()
        val macro = Macro.create("m1", "M1", 1080L, 1920L, listOf(RecordedContact(0L, Point(10, 10), 2_000_000L))).value()
        val steps = listOf(StepItem(50, 50, 0L, 2_000_000L))

        val finiteConfigs = listOf(
            RunConfig.create(ClickMode.FreeRun, points = listOf(Point(50, 50)), repeatCount = 3).value(),
            RunConfig.create(ClickMode.Multipoint, points = listOf(Point(50, 50), Point(60, 60)), repeatCount = 2).value(),
            RunConfig.create(ClickMode.Synchronous, points = listOf(Point(50, 50), Point(60, 60)), repeatCount = 2).value(),
            RunConfig.create(ClickMode.LongClick, points = listOf(Point(50, 50)), contactDurationNanos = 10_000_000L, repeatCount = 2).value(),
            RunConfig.create(ClickMode.Replay, macro = macro, repeatCount = 3).value(),
            RunConfig.create(ClickMode.SlidingClick, path = path, contactDurationNanos = 10_000_000L, repeatCount = 2).value(),
            RunConfig.create(ClickMode.PerimeterClick, region = region, repeatCount = 3).value(),
            RunConfig.create(ClickMode.RegionClick, region = region, repeatCount = 3).value(),
            RunConfig.create(ClickMode.Steps, steps = steps, repeatCount = 3).value(),
        )
        val buffer = BatchBuffer.create(capabilities.maxConcurrentContacts).value()
        for (raw in finiteConfigs) {
            val plan = ModePlanners.plan(raw.validate(capabilities, screen).value(), capabilities, screen, RandomSource.create(3L).value()).value()
            var totalBatches = 0
            var totalContacts = 0
            while (totalBatches < 50) {
                val step = plan.nextBatch(buffer).value()
                totalBatches++
                totalContacts += step.contactCount
                if (!step.hasMore) break
            }
            assertTrue("Expected finite completion for ${raw.mode}", totalBatches < 50 && totalContacts > 0)
        }

        // Infinite repeatCount = -1 for Replay and Steps
        val infReplay = RunConfig.create(ClickMode.Replay, macro = macro, repeatCount = -1).value().validate(capabilities, screen).value()
        val infSteps = RunConfig.create(ClickMode.Steps, steps = steps, repeatCount = -1).value().validate(capabilities, screen).value()
        for (cfg in listOf(infReplay, infSteps)) {
            val plan = ModePlanners.plan(cfg, capabilities, screen, RandomSource.create(4L).value()).value()
            repeat(20) {
                val step = plan.nextBatch(buffer).value()
                assertTrue("Expected hasMore=true for infinite ${cfg.value.mode}", step.hasMore)
            }
        }
    }

    @Test public fun smartStepsZeroAllocationInSteadyState() {
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val threadId = Thread.currentThread().threadId()

        val sig = UiTargetSignature("com.test", "com.test:id/btn", "android.widget.Button", 0, 0, 100, 100)
        val cfg = RunConfig.create(
            ClickMode.Steps,
            steps = listOf(StepItem(50, 50, 0L, 2_000_000L, smartTarget = sig)),
            smartStepsEnabled = true,
            repeatCount = -1,
        ).value().validate(capabilities, screen).value()

        val resolver = StepTargetResolver { _, _, _ -> StepTargetResolver.pack(50, 50) }
        val plan = StepsPlanner.plan(cfg, capabilities, screen, RandomSource.create(5L).value(), resolver).value()
        val buffer = BatchBuffer.create(10).value()

        repeat(20_000) { plan.nextBatch(buffer) }
        val before = bean.getThreadAllocatedBytes(threadId)
        repeat(5_000) { plan.nextBatch(buffer) }
        val allocated = bean.getThreadAllocatedBytes(threadId) - before
        assertEquals(0L, allocated)
    }
}
