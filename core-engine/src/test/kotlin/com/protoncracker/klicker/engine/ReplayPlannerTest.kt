package com.protoncracker.klicker.engine

import com.protoncracker.klicker.engine.planner.ReplayPlanner
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.ErrRecord
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.RecordedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class ReplayPlannerTest {
    private val caps = Capabilities.create(10, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1L).value()

    @Test public fun identicalScreenPreservesContactsUnchangedWithRescaleAppliedFalse() {
        val screen = Screen.create(1000L, 2000L).value()
        val macro = Macro.create(
            id = "m1",
            name = "M1",
            captureWidth = 1000L,
            captureHeight = 2000L,
            contacts = listOf(
                RecordedContact(0L, Point(100, 200), 5_000_000L),
                RecordedContact(30_000_000L, Point(999, 1999), 5_000_000L),
            ),
        ).value()
        val cfg = RunConfig.create(
            mode = ClickMode.Replay,
            macro = macro,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, screen).value()

        val plan = ReplayPlanner.plan(cfg, caps, screen, RandomSource.create(1L).value()).value()
        assertFalse(plan.rescaleApplied)
        assertEquals(1000, plan.sourceScreen?.width)
        assertEquals(screen, plan.targetScreen)

        val buf = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val step = plan.nextBatch(buf).value()
        assertFalse(step.hasMore)
        assertEquals(2, step.batch.size)
        val c = PlannedContact()
        step.batch.read(0, c)
        assertEquals(100, c.x)
        assertEquals(200, c.y)
        assertEquals(0L, c.startOffsetNanos)
        step.batch.read(1, c)
        assertEquals(999, c.x)
        assertEquals(1999, c.y)
        assertEquals(30_000_000L, c.startOffsetNanos)
    }

    @Test public fun halvedScreenAndAspectChangeUseHalfUpRoundingAndRefuseOutOfBounds() {
        val halved = Screen.create(500L, 1000L).value()
        val macro = Macro.create(
            id = "m2",
            name = "M2",
            captureWidth = 1000L,
            captureHeight = 2000L,
            contacts = listOf(
                RecordedContact(0L, Point(101, 201), 5_000_000L), // 101*500/1000=50.5->51, 201*1000/2000=100.5->101
            ),
        ).value()
        val cfg = RunConfig.create(
            mode = ClickMode.Replay,
            macro = macro,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, halved).value()

        val plan = ReplayPlanner.plan(cfg, caps, halved, RandomSource.create(2L).value()).value()
        assertTrue(plan.rescaleApplied)
        val buf = BatchBuffer.create(caps.maxConcurrentContacts).value()
        val step = plan.nextBatch(buf).value()
        val c = PlannedContact()
        step.batch.read(0, c)
        assertEquals(51, c.x)
        assertEquals(101, c.y)

        // Contact at (9, 5) on 10x10 rescaled to 5x10: x = 9*5/10 = 4.5 -> half-up rounds to 5 >= width(5) => ScreenChanged!
        val edgeMacro = Macro.create(
            id = "edge",
            name = "Edge",
            captureWidth = 10L,
            captureHeight = 10L,
            contacts = listOf(RecordedContact(0L, Point(9, 5), 5_000_000L)),
        ).value()
        val narrow = Screen.create(5L, 10L).value()
        val edgeCfg = RunConfig.create(
            mode = ClickMode.Replay,
            macro = edgeMacro,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, narrow).value()
        val err = ReplayPlanner.plan(edgeCfg, caps, narrow, RandomSource.create(3L).value())
        assertTrue(err is Result.Err && err.error == ErrRecord.ScreenChanged(10, 10, 5, 10))
    }

    @Test public fun hostileMacroSizesAndBoundedLimitAreHandledCorrectly() {
        // Zero capture screen and non-monotonic offsets are refused at Macro.create.
        assertTrue(Macro.create("z", "Z", 0L, 10L, listOf(RecordedContact(0L, Point(0, 0), 1_000_000L))) is Result.Err)
        assertTrue(Screen.create(0L, 10L) is Result.Err)
        assertTrue(
            Macro.create(
                "nm",
                "NM",
                100L,
                100L,
                listOf(
                    RecordedContact(20L, Point(1, 1), 1_000_000L),
                    RecordedContact(10L, Point(2, 2), 1_000_000L),
                ),
            ) is Result.Err,
        )

        // Contact duration outside capabilities is refused at ReplayPlanner.plan.
        val screen = Screen.create(100L, 100L).value()
        val shortDurMacro = Macro.create("sd", "SD", 100L, 100L, listOf(RecordedContact(0L, Point(1, 1), 500L))).value()
        val shortCfg = RunConfig.create(ClickMode.Replay, macro = shortDurMacro).value().validate(caps, screen).value()
        val shortErr = ReplayPlanner.plan(shortCfg, caps, screen, RandomSource.create(4L).value())
        assertTrue(shortErr is Result.Err && shortErr.error is ErrConfig.OutOfBounds)

        // Macro at the bounded size limit (10,000 contacts > ContactBuffer.MAX_CAPACITY 4096) emits all 10,000 contacts.
        val contacts = List(Macro.MAX_CONTACTS) { idx ->
            RecordedContact(idx * 2_000_000L, Point(idx % 100, (idx / 100) % 100), 1_000_000L)
        }
        val maxMacro = Macro.create("max", "Max", 100L, 100L, contacts).value()
        val maxCfg = RunConfig.create(
            mode = ClickMode.Replay,
            macro = maxMacro,
            humanizer = HumanizerConfig(enabled = false),
        ).value().validate(caps, screen).value()
        val plan = ReplayPlanner.plan(maxCfg, caps, screen, RandomSource.create(5L).value()).value()
        val buf = BatchBuffer.create(caps.maxConcurrentContacts).value()
        var total = 0
        while (true) {
            val step = plan.nextBatch(buf).value()
            total += step.batch.size
            if (!step.hasMore) break
        }
        assertEquals(Macro.MAX_CONTACTS, total)
    }
}
