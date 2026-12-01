package com.protoncracker.klicker.app

import android.content.Intent
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.RunState
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class OverlayControlTest {
    @Test
    public fun overlayControlsStartAndStopOverThirdPartyAppAndReleaseContacts() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val wiring = KlickerApp.from(context).wiring

        Assume.assumeTrue(
            "SKIPPED[OverlayControlTest]: SYSTEM_ALERT_WINDOW not granted on test device",
            Settings.canDrawOverlays(context),
        )
        Assume.assumeTrue(
            "SKIPPED[OverlayControlTest]: KlickerService not enabled on test device",
            KlickerService.current() != null,
        )

        val shown = wiring.overlayController.show()
        assertTrue("Expected overlay show Ok, got $shown", shown is Result.Ok)
        assertTrue(wiring.overlayController.isShowingFlow.value)

        try {
            // Launch system Settings as an external foreground app underneath the overlay
            val settingsIntent = Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(settingsIntent)
            val device = UiDevice.getInstance(instrumentation)
            device.waitForIdle(2_000L)

            val screen = (Screen.create(1080L, 1920L) as Result.Ok).value
            val config = (RunConfig.create(
                mode = ClickMode.FreeRun,
                points = listOf(Point(200, 300)),
                periodNanos = 50_000_000L,
            ) as Result.Ok).value

            assertTrue(wiring.runController.arm(config, screen, null) is Result.Ok)
            assertTrue(wiring.runController.start() is Result.Ok)
            Thread.sleep(150L)
            assertEquals(RunState.Running, wiring.runController.snapshotFlow.value.state)

            assertTrue(wiring.runController.emergencyStop("overlay_test") is Result.Ok)
            assertEquals(RunState.Idle, wiring.runController.snapshotFlow.value.state)
        } finally {
            wiring.overlayController.hide()
        }
    }
}
