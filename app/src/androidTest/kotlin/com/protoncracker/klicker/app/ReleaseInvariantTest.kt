package com.protoncracker.klicker.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.app.permissions.Capability
import com.protoncracker.klicker.app.resilience.RunMarker
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.BackendRegistry
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.ReleaseLedger
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrBackend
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
import java.util.concurrent.atomic.AtomicInteger

private class ControllableTestBackend(
    private val failAfterDispatches: Int = Int.MAX_VALUE,
    private val failRelease: Boolean = false,
) : ClickBackend {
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
    val dispatchCalls = AtomicInteger(0)
    val releaseCalls = AtomicInteger(0)
    val firstDispatchLatch = CountDownLatch(1)

    override fun probe(): Result<Capabilities, McError> = Result.Ok(caps)

    override fun dispatch(batch: Batch): Result<Unit, McError> {
        val n = dispatchCalls.incrementAndGet()
        assertTrue(ledger.register(0) is Result.Ok)
        firstDispatchLatch.countDown()
        if (n > failAfterDispatches) {
            return Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "injected_failure"))
        }
        return Result.Ok(Unit)
    }

    override fun release(): Result<Unit, McError> {
        releaseCalls.incrementAndGet()
        return ledger.release {
            if (failRelease) Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "refused_lift"))
            else Result.Ok(Unit)
        }
    }
}

@RunWith(AndroidJUnit4::class)
public class ReleaseInvariantTest {
    @Test
    public fun allFiveStopPathsLeaveZeroOpenContactsOrSurfaceReleaseFailed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value
        val config = (RunConfig.create(
            mode = ClickMode.FreeRun,
            points = listOf(Point(200, 300)),
            periodNanos = 10_000_000L,
            contactDurationNanos = 2_000_000L,
        ) as Result.Ok).value

        // 1. Normal stop
        run {
            val backend = ControllableTestBackend()
            val controller = newController(context, backend, "normal")
            assertTrue(controller.arm(config, screen, null) is Result.Ok)
            assertTrue(controller.start() is Result.Ok)
            assertTrue(backend.firstDispatchLatch.await(3, TimeUnit.SECONDS))
            assertTrue(controller.stop() is Result.Ok)
            assertEquals(0, backend.ledger.openCount)
            assertEquals(RunState.Idle, controller.snapshotFlow.value.state)
        }

        // 2. Emergency stop (and idempotent repeat)
        run {
            val backend = ControllableTestBackend()
            val controller = newController(context, backend, "estop")
            assertTrue(controller.arm(config, screen, null) is Result.Ok)
            assertTrue(controller.start() is Result.Ok)
            assertTrue(backend.firstDispatchLatch.await(3, TimeUnit.SECONDS))
            assertTrue(controller.emergencyStop("test_estop") is Result.Ok)
            assertTrue(controller.emergencyStop("test_estop_2") is Result.Ok)
            assertEquals(0, backend.ledger.openCount)
            assertEquals(RunState.Idle, controller.snapshotFlow.value.state)
        }

        // 3. Injected backend failure mid-run
        run {
            val backend = ControllableTestBackend(failAfterDispatches = 1)
            val controller = newController(context, backend, "inject_fail")
            assertTrue(controller.arm(config, screen, null) is Result.Ok)
            assertTrue(controller.start() is Result.Ok)
            Thread.sleep(200L)
            assertEquals(0, backend.ledger.openCount)
            assertEquals(RunState.Failed, controller.snapshotFlow.value.state)
        }

        // 4. Service unbind / AccessibilityGrant loss mid-run
        run {
            val backend = ControllableTestBackend()
            val controller = newController(context, backend, "cap_lost")
            assertTrue(controller.arm(config, screen, null) is Result.Ok)
            assertTrue(controller.start() is Result.Ok)
            assertTrue(backend.firstDispatchLatch.await(3, TimeUnit.SECONDS))
            assertTrue(controller.onCapabilityLost(Capability.AccessibilityGrant) is Result.Ok)
            assertEquals(0, backend.ledger.openCount)
            assertEquals(RunState.Failed, controller.snapshotFlow.value.state)
        }

        // 5. Unconfirmed release retains open IDs and surfaces ErrBackend.ReleaseFailed
        run {
            val backend = ControllableTestBackend(failRelease = true)
            val controller = newController(context, backend, "release_failed")
            assertTrue(controller.arm(config, screen, null) is Result.Ok)
            assertTrue(controller.start() is Result.Ok)
            assertTrue(backend.firstDispatchLatch.await(3, TimeUnit.SECONDS))
            val res = controller.emergencyStop("test_release_fail")
            assertTrue(res is Result.Err && res.error is ErrBackend.ReleaseFailed)
            assertTrue(backend.ledger.openCount > 0)
            assertEquals(RunState.Failed, controller.snapshotFlow.value.state)
        }
    }

    private fun newController(
        context: android.content.Context,
        backend: ClickBackend,
        tag: String,
    ): RunController {
        val registry = (BackendRegistry.create(listOf(backend)) as Result.Ok).value
        val marker = RunMarker(File(context.cacheDir, "release_inv_$tag.marker"))
        return RunController(registry = registry, runMarker = marker)
    }
}
