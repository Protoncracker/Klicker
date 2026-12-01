package com.protoncracker.klicker.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.engine.ModePlanners
import com.protoncracker.klicker.engine.RandomSource
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrRecord
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class RecorderReplayTest {
    @Test
    public fun captureSaveReloadReplayAndRescaleMatchContract() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wiring = KlickerApp.from(context).wiring
        val captureScreen = (Screen.create(1000L, 2000L) as Result.Ok).value

        val id = "recorder_replay_test_macro"
        try {
            assertTrue(wiring.recorder.start(captureScreen, 1_000_000L) is Result.Ok)
            wiring.recorder.onTouchDown(200f, 400f, 10_000_000L)
            assertTrue(wiring.recorder.onTouchUp(200f, 400f, 20_000_000L) is Result.Ok)
            wiring.recorder.onTouchDown(500f, 1000f, 50_000_000L)
            assertTrue(wiring.recorder.onTouchUp(500f, 1000f, 65_000_000L) is Result.Ok)

            val stopped = wiring.recorder.stop(id, "Replay Test Macro")
            assertTrue("Expected macro build Ok, got $stopped", stopped is Result.Ok)
            val macro = (stopped as Result.Ok).value
            assertEquals(2, macro.contacts.size)

            assertTrue(wiring.saveMacro(macro) is Result.Ok)
            val reloadedRes = wiring.store.readMacro(id)
            assertTrue(reloadedRes is Result.Ok)
            val reloaded = (reloadedRes as Result.Ok).value
            assertEquals(macro.contacts, reloaded.contacts)

            val caps = (Capabilities.create(10, 60_000_000_000L, 100.0, 1_000_000L, 1.0, 1_000L) as Result.Ok).value
            val replayConfig = (RunConfig.create(
                mode = ClickMode.Replay,
                macro = reloaded,
                humanizer = HumanizerConfig(enabled = false),
            ) as Result.Ok).value

            // Same-screen replay: no rescale
            val sameValidated = (replayConfig.validate(caps, captureScreen) as Result.Ok).value
            val sameRng = (RandomSource.create(1L) as Result.Ok).value
            val samePlan = (ModePlanners.plan(sameValidated, caps, captureScreen, sameRng) as Result.Ok).value
            assertFalse(samePlan.rescaleApplied)

            val buf = (BatchBuffer.create(10) as Result.Ok).value
            val sameStep = (samePlan.nextBatch(buf) as Result.Ok).value
            val scratch = PlannedContact()
            assertTrue(sameStep.batch.read(0, scratch) is Result.Ok)
            assertEquals(200, scratch.x)
            assertEquals(400, scratch.y)

            // Halved screen replay: rescale applied with half-up coordinates
            val halvedScreen = (Screen.create(500L, 1000L) as Result.Ok).value
            val scaledValidated = (replayConfig.validate(caps, halvedScreen) as Result.Ok).value
            val scaledRng = (RandomSource.create(1L) as Result.Ok).value
            val scaledPlan = (ModePlanners.plan(scaledValidated, caps, halvedScreen, scaledRng) as Result.Ok).value
            assertTrue(scaledPlan.rescaleApplied)

            val scaledStep = (scaledPlan.nextBatch(buf) as Result.Ok).value
            assertTrue(scaledStep.batch.read(0, scratch) is Result.Ok)
            assertEquals(100, scratch.x)
            assertEquals(200, scratch.y)

            // Edge contact rescaling out of bounds must refuse with ErrRecord.ScreenChanged
            assertTrue(wiring.recorder.start(captureScreen, 1_000_000L) is Result.Ok)
            wiring.recorder.onTouchDown(999f, 1999f, 10_000_000L)
            assertTrue(wiring.recorder.onTouchUp(999f, 1999f, 20_000_000L) is Result.Ok)
            val edgeMacro = (wiring.recorder.stop("edge_macro_test", "Edge Macro") as Result.Ok).value
            val edgeCfg = (RunConfig.create(
                mode = ClickMode.Replay,
                macro = edgeMacro,
                humanizer = HumanizerConfig(enabled = false),
            ) as Result.Ok).value
            val edgeValidated = (edgeCfg.validate(caps, halvedScreen) as Result.Ok).value
            val edgePlanRes = ModePlanners.plan(edgeValidated, caps, halvedScreen, (RandomSource.create(1L) as Result.Ok).value)
            assertTrue(edgePlanRes is Result.Err && edgePlanRes.error is ErrRecord.ScreenChanged)
        } finally {
            wiring.recorder.cancel()
            wiring.deleteMacro(id)
        }
    }
}
