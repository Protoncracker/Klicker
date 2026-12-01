package com.protoncracker.klicker.app

import com.protoncracker.klicker.app.diagnostics.EventRing
import com.protoncracker.klicker.app.permissions.Capability
import com.protoncracker.klicker.app.resilience.RunMarker
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.BackendRegistry
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.RunState
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

public class RunControllerStateTest {
    @Rule
    @JvmField
    public val tempFolder: TemporaryFolder = TemporaryFolder()

    @Test
    public fun initialStateIsIdleAndIllegalTransitionsAreRefused() {
        val backend = FakeBackend()
        val controller = createController(backend)

        assertEquals(RunState.Idle, controller.snapshotFlow.value.state)
        assertTrue(controller.start() is Result.Err)
        assertTrue(controller.pause() is Result.Err)
        assertTrue(controller.resume() is Result.Err)
        assertTrue(controller.stop() is Result.Err)
        assertEquals(RunState.Idle, controller.snapshotFlow.value.state)
        assertEquals(0, backend.dispatchCalls.get())
    }

    @Test
    public fun armTransitionsToArmedOnlyAndRejectsInvalidConfig() {
        val backend = FakeBackend()
        val controller = createController(backend)
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value

        val badConfig = (
            RunConfig.create(
                mode = ClickMode.FreeRun,
                points = listOf(Point(2000, 100)),
                periodNanos = 20_000_000L,
                contactDurationNanos = 1_000_000L,
            ) as Result.Ok
            ).value
        val badArm = controller.arm(badConfig, screen, "bad_profile")
        assertTrue(badArm is Result.Err)
        assertTrue((badArm as Result.Err).error is ErrConfig)
        assertEquals(RunState.Idle, controller.snapshotFlow.value.state)

        val goodConfig = validFreeRunConfig()
        val goodArm = controller.arm(goodConfig, screen, "good_profile")
        assertTrue(goodArm is Result.Ok)
        assertEquals(RunState.Armed, controller.snapshotFlow.value.state)
        assertEquals("good_profile", controller.snapshotFlow.value.activeProfileId)
        assertEquals(0, backend.dispatchCalls.get())

        assertTrue(controller.disarm() is Result.Ok)
        assertEquals(RunState.Idle, controller.snapshotFlow.value.state)
    }

    @Test
    public fun startPauseResumeAndNormalStopReleaseContactsAndClearMarker() {
        val backend = FakeBackend()
        val marker = RunMarker(File(tempFolder.root, RunMarker.MARKER_FILE_NAME))
        val controller = createController(backend, marker)
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value

        assertTrue(controller.arm(validFreeRunConfig(), screen, "p1") is Result.Ok)
        assertTrue(controller.start() is Result.Ok)
        assertEquals(RunState.Running, controller.snapshotFlow.value.state)
        assertTrue(controller.start() is Result.Err)
        assertTrue(controller.resume() is Result.Err)
        assertTrue(controller.arm(validFreeRunConfig(), screen, "p2") is Result.Err)

        assertTrue(backend.firstDispatchLatch.await(3, TimeUnit.SECONDS))

        assertTrue(controller.pause() is Result.Ok)
        assertEquals(RunState.Paused, controller.snapshotFlow.value.state)
        assertTrue(controller.pause() is Result.Err)

        assertTrue(controller.resume() is Result.Ok)
        assertEquals(RunState.Running, controller.snapshotFlow.value.state)

        assertTrue(controller.stop() is Result.Ok)
        assertEquals(RunState.Idle, controller.snapshotFlow.value.state)
        assertTrue(backend.releaseCalls.get() >= 1)
        assertEquals(0, backend.openContacts.get())
        assertTrue(controller.snapshotFlow.value.contactCount > 0L)
        assertFalse(marker.wasUnclean())
    }

    @Test
    public fun emergencyStopReleasesBeforeUpdatingStateAndIsIdempotent() {
        val backend = FakeBackend()
        val observedRunningAtRelease = AtomicBoolean(false)
        val marker = RunMarker(File(tempFolder.root, RunMarker.MARKER_FILE_NAME))
        val controller = createController(backend, marker)
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value

        backend.onRelease = {
            if (controller.snapshotFlow.value.state == RunState.Running) {
                observedRunningAtRelease.set(true)
            }
        }

        assertTrue(controller.arm(validFreeRunConfig(), screen, "p_emerg") is Result.Ok)
        assertTrue(controller.start() is Result.Ok)
        assertTrue(backend.firstDispatchLatch.await(3, TimeUnit.SECONDS))

        assertTrue(controller.emergencyStop("user_emergency") is Result.Ok)
        assertTrue(observedRunningAtRelease.get())
        assertEquals(RunState.Idle, controller.snapshotFlow.value.state)
        assertEquals("user_emergency", controller.snapshotFlow.value.emergencyStopReason)
        assertEquals(0, backend.openContacts.get())
        assertFalse(marker.wasUnclean())

        assertTrue(controller.emergencyStop("second_emergency") is Result.Ok)
        assertEquals(RunState.Idle, controller.snapshotFlow.value.state)
    }

    @Test
    public fun dispatchErrorMovesToFailedReleasesAndClearsMarker() {
        val backend = FakeBackend()
        val failedLatch = CountDownLatch(1)
        backend.dispatchHandler = {
            Result.Err(ErrBackend.LostMidRun(BackendId.Accessibility))
        }
        backend.onRelease = { failedLatch.countDown() }
        val marker = RunMarker(File(tempFolder.root, RunMarker.MARKER_FILE_NAME))
        val controller = createController(backend, marker)
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value

        assertTrue(controller.arm(validFreeRunConfig(), screen, "p_err") is Result.Ok)
        assertTrue(controller.start() is Result.Ok)
        assertTrue(failedLatch.await(3, TimeUnit.SECONDS))

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (controller.snapshotFlow.value.state == RunState.Running && System.nanoTime() < deadline) {
            Thread.sleep(5)
        }

        assertEquals(RunState.Failed, controller.snapshotFlow.value.state)
        assertEquals(ErrBackend.LostMidRun(BackendId.Accessibility), controller.snapshotFlow.value.lastError)
        assertEquals(0, backend.openContacts.get())
        assertFalse(marker.wasUnclean())
    }

    @Test
    public fun thrownExceptionInDispatchReleasesConvertsToRejectedAndMovesToFailed() {
        val backend = FakeBackend()
        val releasedLatch = CountDownLatch(1)
        backend.dispatchHandler = {
            throw IllegalStateException("simulated_backend_crash")
        }
        backend.onRelease = { releasedLatch.countDown() }
        val marker = RunMarker(File(tempFolder.root, RunMarker.MARKER_FILE_NAME))
        val controller = createController(backend, marker)
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value

        assertTrue(controller.arm(validFreeRunConfig(), screen, "p_throw") is Result.Ok)
        assertTrue(controller.start() is Result.Ok)
        assertTrue(releasedLatch.await(3, TimeUnit.SECONDS))

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (controller.snapshotFlow.value.state == RunState.Running && System.nanoTime() < deadline) {
            Thread.sleep(5)
        }

        assertEquals(RunState.Failed, controller.snapshotFlow.value.state)
        assertTrue(controller.snapshotFlow.value.lastError is ErrBackend.Rejected)
        assertEquals(0, backend.openContacts.get())
        assertFalse(marker.wasUnclean())
    }

    @Test
    public fun releaseFailedSurfacesOnStopAndMovesToFailed() {
        val backend = FakeBackend()
        backend.releaseResult = Result.Err(ErrBackend.ReleaseFailed(BackendId.Accessibility, listOf(0)))
        val controller = createController(backend)
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value

        assertTrue(controller.arm(validFreeRunConfig(), screen, "p_rel_fail") is Result.Ok)
        assertTrue(controller.start() is Result.Ok)
        assertTrue(backend.firstDispatchLatch.await(3, TimeUnit.SECONDS))

        val stopRes = controller.stop()
        assertTrue(stopRes is Result.Err)
        assertTrue((stopRes as Result.Err).error is ErrBackend.ReleaseFailed)
        assertEquals(RunState.Failed, controller.snapshotFlow.value.state)
        assertTrue(controller.snapshotFlow.value.lastError is ErrBackend.ReleaseFailed)
    }

    @Test
    public fun capabilityLossRoutesThroughLossPolicyAndNeverStartsDispatch() {
        val backend = FakeBackend()
        val controller = createController(backend)
        val screen = (Screen.create(1080L, 1920L) as Result.Ok).value

        assertTrue(controller.arm(validFreeRunConfig(), screen, "p_cap") is Result.Ok)
        assertTrue(controller.onCapabilityLost(Capability.BackendAccessibility) is Result.Ok)
        assertEquals(RunState.Armed, controller.snapshotFlow.value.state)

        assertTrue(controller.start() is Result.Ok)
        assertTrue(backend.firstDispatchLatch.await(3, TimeUnit.SECONDS))

        assertTrue(controller.onCapabilityLost(Capability.NotificationPermission) is Result.Ok)
        assertEquals(RunState.Running, controller.snapshotFlow.value.state)

        assertTrue(controller.onCapabilityLost(Capability.BatteryOptimizationExemption) is Result.Ok)
        assertEquals(RunState.Running, controller.snapshotFlow.value.state)

        assertTrue(controller.onCapabilityLost(Capability.OverlayGrant) is Result.Ok)
        assertEquals(RunState.Failed, controller.snapshotFlow.value.state)
        assertEquals(ErrPermission.Revoked(Capability.OverlayGrant.name), controller.snapshotFlow.value.lastError)
        assertEquals(0, backend.openContacts.get())
        assertNotNull(controller.snapshotFlow.value.emergencyStopReason)
        assertNull(
            controller.start().let { res ->
                if (res is Result.Ok) "started" else null
            },
        )
    }

    private fun createController(
        backend: FakeBackend,
        marker: RunMarker = RunMarker(File(tempFolder.root, RunMarker.MARKER_FILE_NAME)),
    ): RunController {
        val registry = (BackendRegistry.create(listOf(backend)) as Result.Ok).value
        return RunController(
            registry = registry,
            runMarker = marker,
            eventRing = EventRing(),
        )
    }

    private fun validFreeRunConfig(): RunConfig {
        return (
            RunConfig.create(
                mode = ClickMode.FreeRun,
                points = listOf(Point(100, 200)),
                periodNanos = 5_000_000L,
                contactDurationNanos = 1_000_000L,
                humanizer = HumanizerConfig(enabled = false, radiusPx = 0, intervalDeviationFraction = 0.0),
                backendPreference = BackendPreference.Accessibility,
            ) as Result.Ok
            ).value
    }

    private class FakeBackend : ClickBackend {
        override val id: Result<BackendId, McError> = Result.Ok(BackendId.Accessibility)
        val dispatchCalls = AtomicInteger(0)
        val releaseCalls = AtomicInteger(0)
        val openContacts = AtomicInteger(0)
        val firstDispatchLatch = CountDownLatch(1)
        @Volatile var dispatchHandler: ((Batch) -> Result<Unit, McError>)? = null
        @Volatile var releaseResult: Result<Unit, McError> = Result.Ok(Unit)
        @Volatile var onRelease: (() -> Unit)? = null

        override fun probe(): Result<Capabilities, McError> = Capabilities.create(
            maxConcurrentContacts = 4,
            maxGestureDurationNanos = 60_000_000_000L,
            measuredCeilingCps = 200.0,
            minContactDurationNanos = 1_000_000L,
            positionGranularityPx = 1.0,
            probedAtEpochMillis = 1_000L,
        )

        override fun dispatch(batch: Batch): Result<Unit, McError> {
            openContacts.addAndGet(batch.size)
            dispatchCalls.incrementAndGet()
            firstDispatchLatch.countDown()
            val handler = dispatchHandler
            val res = if (handler != null) handler(batch) else Result.Ok(Unit)
            if (res is Result.Ok) {
                openContacts.set(0)
            }
            return res
        }

        override fun release(): Result<Unit, McError> {
            releaseCalls.incrementAndGet()
            onRelease?.invoke()
            val res = releaseResult
            if (res is Result.Ok) {
                openContacts.set(0)
            }
            return res
        }
    }
}
