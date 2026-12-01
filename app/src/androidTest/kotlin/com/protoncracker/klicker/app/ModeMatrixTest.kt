package com.protoncracker.klicker.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.backend.root.RootAvailability
import com.protoncracker.klicker.backend.shizuku.ShizukuAvailability
import com.protoncracker.klicker.backend.shizuku.ShizukuState
import com.protoncracker.klicker.engine.ModePlanners
import com.protoncracker.klicker.engine.RandomSource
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
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.RunState
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class ModeMatrixTest {
    @Test
    public fun allEightModesPlanAndValidateCleanly() {
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value
        val caps = (Capabilities.create(10, 60_000_000_000L, 120.0, 1_000_000L, 1.0, 1_000L) as Result.Ok).value
        val region = (Region.create(Point(100, 200), Point(500, 700), screen) as Result.Ok).value
        val path = (Path.create(listOf(Point(100, 200), Point(300, 500), Point(600, 800)), screen) as Result.Ok).value
        val macro = (Macro.create(
            id = "matrix_macro",
            name = "Matrix Macro",
            captureWidth = 1080L,
            captureHeight = 1920L,
            contacts = listOf(
                RecordedContact(0L, Point(200, 300), 10_000_000L),
                RecordedContact(40_000_000L, Point(400, 600), 10_000_000L),
            ),
        ) as Result.Ok).value

        val configs = buildAllModeConfigs(region, path, macro)
        val batchBuffer = (BatchBuffer.create(caps.maxConcurrentContacts) as Result.Ok).value
        val random = (RandomSource.create(99L) as Result.Ok).value
        val scratch = PlannedContact()

        for (mode in ClickMode.entries) {
            val raw = (configs[mode.ordinal] as Result.Ok).value
            val validated = (raw.validate(caps, screen) as Result.Ok).value
            val plan = (ModePlanners.plan(validated, caps, screen, random) as Result.Ok).value
            val step = (plan.nextBatch(batchBuffer) as Result.Ok).value
            assertTrue("Expected contacts for $mode", step.contactCount > 0)
            for (i in 0 until step.batch.size) {
                assertTrue(step.batch.read(i, scratch) is Result.Ok)
                assertTrue(scratch.x in 0 until screen.width)
                assertTrue(scratch.y in 0 until screen.height)
            }
        }
    }

    @Test
    public fun allEightModesDispatchOnLiveAccessibilityWhenEnabled() {
        val shizukuState = ShizukuAvailability.currentState()
        if (shizukuState !is ShizukuState.Authorized) {
            println("SKIPPED[Shizuku]: Shizuku unavailable ($shizukuState)")
        }
        if (!RootAvailability.isRootAvailable()) {
            println("SKIPPED[Root]: su/ABI unavailable on test device")
        }
        Assume.assumeTrue(
            "SKIPPED[Accessibility]: KlickerService not enabled on test device",
            KlickerService.current() != null,
        )

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wiring = KlickerApp.from(context).wiring
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value
        val region = (Region.create(Point(120, 220), Point(420, 620), screen) as Result.Ok).value
        val path = (Path.create(listOf(Point(120, 220), Point(320, 420)), screen) as Result.Ok).value
        val macro = (Macro.create(
            id = "live_matrix_macro",
            name = "Live Matrix Macro",
            captureWidth = 1080L,
            captureHeight = 1920L,
            contacts = listOf(RecordedContact(0L, Point(200, 300), 10_000_000L)),
        ) as Result.Ok).value

        val configs = buildAllModeConfigs(region, path, macro)
        for (mode in ClickMode.entries) {
            val raw = (configs[mode.ordinal] as Result.Ok).value
            val armed = wiring.runController.arm(raw, screen, null)
            assertTrue("Expected arm Ok for $mode, got $armed", armed is Result.Ok)
            val started = wiring.runController.start()
            assertTrue("Expected start Ok for $mode, got $started", started is Result.Ok)
            Thread.sleep(150L)
            val snap = wiring.runController.snapshotFlow.value
            if (snap.state == RunState.Running || snap.state == RunState.Paused) {
                assertTrue(wiring.runController.stop() is Result.Ok)
            }
            assertTrue(
                "Expected non-Running state after stop for $mode, got ${wiring.runController.snapshotFlow.value.state}",
                wiring.runController.snapshotFlow.value.state != RunState.Running,
            )
        }
    }

    private fun buildAllModeConfigs(
        region: Region,
        path: Path,
        macro: Macro,
    ): Array<Result<RunConfig, com.protoncracker.klicker.model.McError>> = arrayOf(
        RunConfig.create(ClickMode.FreeRun, points = listOf(Point(200, 300)), humanizer = HumanizerConfig()),
        RunConfig.create(
            ClickMode.Multipoint,
            points = listOf(Point(200, 300), Point(400, 500)),
            pointPeriodsNanos = listOf(30_000_000L, 45_000_000L),
            pointPhasesNanos = listOf(0L, 10_000_000L),
        ),
        RunConfig.create(ClickMode.Synchronous, points = listOf(Point(200, 300), Point(400, 500))),
        RunConfig.create(ClickMode.LongClick, points = listOf(Point(200, 300)), contactDurationNanos = 500_000_000L),
        RunConfig.create(ClickMode.Replay, macro = macro),
        RunConfig.create(ClickMode.SlidingClick, path = path, contactDurationNanos = 200_000_000L),
        RunConfig.create(ClickMode.PerimeterClick, region = region, perimeterStepPx = 50L),
        RunConfig.create(ClickMode.RegionClick, region = region),
    )
}
