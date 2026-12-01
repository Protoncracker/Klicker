package com.protoncracker.klicker.app

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.app.resilience.BootReceiver
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunState
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class BootRestoreTest {
    @Test
    public fun bootBroadcastAcrossAllFourFlagCombinationsNeverStartsDispatch() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wiring = KlickerApp.from(context).wiring
        val originalSettings = wiring.settingsFlow.value
        val receiver = BootReceiver()

        try {
            // Unrelated action must be ignored safely
            receiver.onReceive(context, Intent("com.protoncracker.klicker.UNRELATED_ACTION"))
            assertNotEquals(RunState.Running, wiring.runController.snapshotFlow.value.state)

            val flagCombos = listOf(
                false to false,
                true to false,
                false to true,
                true to true,
            )
            for ((restoreOverlay, rearmProfile) in flagCombos) {
                wiring.runController.disarm()
                val updated = originalSettings.copy(
                    restoreOverlayAtBoot = restoreOverlay,
                    rearmProfileAtBoot = rearmProfile,
                )
                assertTrue(wiring.updateSettings(updated) is Result.Ok)

                receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
                // Receive twice to verify idempotence
                receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

                val state = wiring.runController.snapshotFlow.value.state
                assertTrue(
                    "Boot restore ($restoreOverlay, $rearmProfile) must stay Idle or Armed, was $state",
                    state == RunState.Idle || state == RunState.Armed,
                )
            }
        } finally {
            wiring.overlayController.hide()
            wiring.runController.disarm()
            wiring.updateSettings(originalSettings)
        }
    }
}
