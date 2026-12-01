package com.protoncracker.klicker.backend.shizuku

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.BackendRegistry
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

private class StubAccessibilityBackend : ClickBackend {
    override val id: Result<BackendId, McError> = Result.Ok(BackendId.Accessibility)
    private val capabilities: Capabilities = (Capabilities.create(
        maxConcurrentContacts = 4,
        maxGestureDurationNanos = 60_000_000_000L,
        measuredCeilingCps = 20.0,
        minContactDurationNanos = 10_000_000L,
        positionGranularityPx = 1.0,
        probedAtEpochMillis = 1L,
    ) as Result.Ok).value

    override fun probe(): Result<Capabilities, McError> = Result.Ok(capabilities)
    override fun dispatch(batch: Batch): Result<Unit, McError> = Result.Ok(Unit)
    override fun release(): Result<Unit, McError> = Result.Ok(Unit)
}

@RunWith(AndroidJUnit4::class)
public class ShizukuBackendTest {
    @Test public fun shizukuBackendProbesDispatchesAndReleasesWhenAuthorized() {
        val state = ShizukuAvailability.currentState()
        Assume.assumeTrue(
            "SKIPPED[ShizukuBackendTest]: Shizuku absent or unauthorized (state=$state)",
            state is ShizukuState.Authorized,
        )

        val backend = ShizukuBackend()
        val probed = backend.probe()
        assertTrue("Expected probe to succeed when Shizuku is authorized, got $probed", probed is Result.Ok)
        val caps = (probed as Result.Ok).value
        assertTrue(caps.maxConcurrentContacts >= 1)

        val batch = (BatchBuffer.create(2) as Result.Ok).value
        assertTrue(batch.append(1, 1, 1, 1, 0L, 1_000_000L, 0, true) is Result.Ok)
        assertTrue(backend.dispatch(batch) is Result.Ok)
        assertTrue(backend.release() is Result.Ok)
        assertTrue(backend.release() is Result.Ok)
    }

    @Test public fun backendRegistryDegradesToAccessibilityWhenShizukuAbsent() {
        val state = ShizukuAvailability.currentState()
        Assume.assumeTrue(
            "SKIPPED[ShizukuBackendTest]: Shizuku is authorized; degradation check applies only when absent/unauthorized",
            state !is ShizukuState.Authorized,
        )

        val shizuku = ShizukuBackend()
        val probe = shizuku.probe()
        assertTrue(
            "Expected Unavailable or Denied when Shizuku is absent/unauthorized, got $probe",
            probe is Result.Err && (probe.error is ErrBackend.Unavailable || probe.error is ErrPermission.Denied),
        )

        val a11y = StubAccessibilityBackend()
        val registry = (BackendRegistry.create(listOf(shizuku, a11y)) as Result.Ok).value

        val autoSelection = registry.select(BackendPreference.Automatic)
        assertTrue(autoSelection is Result.Ok)
        assertEquals(BackendId.Accessibility, (autoSelection as Result.Ok).value.backend.id.let { (it as Result.Ok).value })

        val pinnedSelection = registry.select(BackendPreference.Shizuku)
        assertTrue(pinnedSelection is Result.Ok)
        val selected = (pinnedSelection as Result.Ok).value
        assertEquals(BackendPreference.Shizuku, selected.preference)
        assertEquals(BackendId.Accessibility, (selected.backend.id as Result.Ok).value)
        assertNotNull(selected.degradation)
        assertEquals(BackendId.Shizuku, selected.degradation!!.preferred)
        assertEquals(BackendId.Accessibility, selected.degradation!!.selected)
    }
}
