package com.protoncracker.klicker.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.backend.a11y.ForegroundWatcher
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.RunState
import com.protoncracker.klicker.model.TargetSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class ProfileActivationTest {
    @Test
    public fun foregroundChangeArmsBoundProfileWithoutStartingDispatch() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wiring = KlickerApp.from(context).wiring
        val targetPkg = "com.example.klicker.target"
        val profileId = "target_activation_test_profile"

        val config = (RunConfig.create(
            mode = ClickMode.FreeRun,
            points = listOf(Point(150, 250)),
            periodNanos = 50_000_000L,
        ) as Result.Ok).value
        val profile = (Profile.create(
            id = profileId,
            name = "Activation Test",
            config = config,
            targetSpec = TargetSpec.ForegroundPackage(targetPkg),
        ) as Result.Ok).value

        assertTrue(wiring.saveProfile(profile) is Result.Ok)
        try {
            // Ensure Idle before foreground event
            if (wiring.runController.snapshotFlow.value.state == RunState.Running) {
                wiring.runController.emergencyStop("test_reset")
            }
            wiring.runController.disarm()

            // Simulate TYPE_WINDOW_STATE_CHANGED arriving from KlickerService
            ForegroundWatcher.onWindowStateChanged(targetPkg)

            val snapAfterForeground = wiring.runController.snapshotFlow.value
            // Human-start invariant: foreground activation NEVER enters RunState.Running
            assertNotEquals(
                "Foreground activation must never start dispatch automatically",
                RunState.Running,
                snapAfterForeground.state,
            )

            Assume.assumeTrue(
                "SKIPPED[ProfileActivationTest]: no live backend enabled to verify Armed transition",
                KlickerService.current() != null,
            )

            assertEquals(RunState.Armed, snapAfterForeground.state)
            assertEquals(profileId, snapAfterForeground.activeProfileId)

            // Only deliberate human Start transitions Armed -> Running
            assertTrue(wiring.runController.start() is Result.Ok)
            assertEquals(RunState.Running, wiring.runController.snapshotFlow.value.state)
            assertTrue(wiring.runController.stop() is Result.Ok)
        } finally {
            wiring.runController.disarm()
            wiring.deleteProfile(profileId)
        }
    }
}
