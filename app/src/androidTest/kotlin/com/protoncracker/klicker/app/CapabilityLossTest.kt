package com.protoncracker.klicker.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.app.permissions.Capability
import com.protoncracker.klicker.app.permissions.LossAction
import com.protoncracker.klicker.app.permissions.LossPolicy
import com.protoncracker.klicker.app.resilience.RunMarker
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.BackendRegistry
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.ReleaseLedger
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.RunState
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private class LossTestBackend : ClickBackend {
    override val id: Result<BackendId, McError> = Result.Ok(BackendId.Accessibility)
    private val caps: Capabilities = (Capabilities.create(
        maxConcurrentContacts = 4,
        maxGestureDurationNanos = 60_000_000_000L,
        measuredCeilingCps = 100.0,
        minContactDurationNanos = 1_000_000L,
        positionGranularityPx = 1.0,
        probedAtEpochMillis = 1_000L,
    ) as Result.Ok).value
    val ledger: ReleaseLedger = (ReleaseLedger.create(caps, BackendId.Accessibility) as Result.Ok).value
    val dispatchedLatch = CountDownLatch(1)

    override fun probe(): Result<Capabilities, McError> = Result.Ok(caps)

    override fun dispatch(batch: Batch): Result<Unit, McError> {
        ledger.register(0)
        dispatchedLatch.countDown()
        return Result.Ok(Unit)
    }

    override fun release(): Result<Unit, McError> = ledger.release { Result.Ok(Unit) }
}

@RunWith(AndroidJUnit4::class)
public class CapabilityLossTest {
    @Test
    public fun everyLossPolicyEntryProducesMappedActionAndReleasesOnStopAndRelease() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value
        val config = (RunConfig.create(
            mode = ClickMode.FreeRun,
            points = listOf(Point(300, 400)),
            periodNanos = 15_000_000L,
            contactDurationNanos = 2_000_000L,
        ) as Result.Ok).value

        for (capability in Capability.entries) {
            val backend = LossTestBackend()
            val registry = (BackendRegistry.create(listOf(backend)) as Result.Ok).value
            val marker = RunMarker(File(context.cacheDir, "loss_${capability.name}.marker"))
            val controller = RunController(registry = registry, runMarker = marker)

            assertTrue(controller.arm(config, screen, null) is Result.Ok)
            assertTrue(controller.start() is Result.Ok)
            assertTrue(backend.dispatchedLatch.await(3, TimeUnit.SECONDS))

            val expectedAction = LossPolicy.actionFor(capability, running = true)
            assertTrue(controller.onCapabilityLost(capability) is Result.Ok)

            when (expectedAction) {
                LossAction.StopAndRelease -> {
                    assertEquals(RunState.Failed, controller.snapshotFlow.value.state)
                    assertEquals(0, backend.ledger.openCount)
                }
                LossAction.DisableFeature, LossAction.WarnOnly, LossAction.DegradeBackend -> {
                    assertEquals(RunState.Running, controller.snapshotFlow.value.state)
                    assertTrue(controller.stop() is Result.Ok)
                    assertEquals(0, backend.ledger.openCount)
                }
            }
        }
    }
}
