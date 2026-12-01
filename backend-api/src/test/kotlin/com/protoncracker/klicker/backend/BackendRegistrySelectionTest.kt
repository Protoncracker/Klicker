package com.protoncracker.klicker.backend

import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class ProbeBackend(private val identity: BackendId, var available: Boolean = true) : ClickBackend {
    override val id: Result<BackendId, McError> = Result.Ok(identity)
    var calls = 0
    var throwing = false
    var measurements = Capabilities.create(2, 100_000_000, 25.0, 1_000_000, 1.0, 1).value()
    override fun probe(): Result<Capabilities, McError> {
        calls++
        if (throwing) throw IllegalStateException("injected")
        return if (available) Result.Ok(measurements) else Result.Err(ErrBackend.Unavailable(identity, "missing"))
    }
    override fun dispatch(batch: Batch): Result<Unit, McError> =
        if (available) Result.Ok(Unit) else Result.Err(ErrBackend.LostMidRun(identity))
    override fun release(): Result<Unit, McError> = Result.Ok(Unit)
}

public class BackendRegistrySelectionTest {
    @Test public fun everyAvailabilityCombinationUsesFixedPriorityOrTypedUnavailable() {
        for (mask in 0..7) {
            val root = ProbeBackend(BackendId.Root, mask and 4 != 0)
            val shizuku = ProbeBackend(BackendId.Shizuku, mask and 2 != 0)
            val a11y = ProbeBackend(BackendId.Accessibility, mask and 1 != 0)
            val registry = BackendRegistry.create(listOf(a11y, root, shizuku)).value()
            val result = registry.select()
            if (mask == 0) assertTrue(result is Result.Err && result.error is ErrBackend.Unavailable)
            else {
                val expected = if (mask and 4 != 0) BackendId.Root else if (mask and 2 != 0) BackendId.Shizuku else BackendId.Accessibility
                assertEquals(expected, result.value().backend.id.value())
            }
        }
    }
    @Test public fun pinIsHonoredWhenAvailableAndRetainedOnDegradation() {
        val root = ProbeBackend(BackendId.Root)
        val a11y = ProbeBackend(BackendId.Accessibility)
        val registry = BackendRegistry.create(listOf(root, a11y)).value()
        val pinned = registry.select(BackendPreference.Accessibility).value()
        assertEquals(BackendId.Accessibility, pinned.backend.id.value())
        assertEquals(null, pinned.degradation)
        root.available = false
        registry.reprobe()
        val degraded = registry.select(BackendPreference.Root).value()
        assertEquals(BackendPreference.Root, degraded.preference)
        assertEquals(BackendId.Root, degraded.degradation!!.preferred)
        assertEquals(BackendId.Accessibility, degraded.degradation!!.selected)
    }
    @Test public fun probesAreCachedUntilExplicitReprobe() {
        val root = ProbeBackend(BackendId.Root, false)
        val shizuku = ProbeBackend(BackendId.Shizuku)
        val a11y = ProbeBackend(BackendId.Accessibility)
        val registry = BackendRegistry.create(listOf(root, shizuku, a11y)).value()
        repeat(10) { registry.select() }
        assertEquals(1, root.calls)
        assertEquals(1, shizuku.calls)
        assertEquals(0, a11y.calls)
        registry.reprobe()
        registry.select()
        assertEquals(2, root.calls)
        assertEquals(2, shizuku.calls)
        assertEquals(1, a11y.calls)
    }
    @Test public fun duplicateIdsAndThrowingProbesAreTypedFailures() {
        assertTrue(BackendRegistry.create(listOf(ProbeBackend(BackendId.Root), ProbeBackend(BackendId.Root))) is Result.Err)
        val root = ProbeBackend(BackendId.Root).also { it.throwing = true }
        val a11y = ProbeBackend(BackendId.Accessibility)
        val registry = BackendRegistry.create(listOf(root, a11y)).value()
        assertEquals(BackendId.Accessibility, registry.select().value().backend.id.value())
        val result = registry.probeResult(BackendId.Root)
        assertTrue(result is Result.Err && result.error is ErrBackend.ProbeFailed)
    }
    @Test public fun hostileZeroProbeValuesAreRefusedAtRegistryBoundary() {
        val constructor = Capabilities::class.java.declaredConstructors.first { !it.isSynthetic }
        constructor.isAccessible = true
        val broken = constructor.newInstance(0, 10L, 1.0, 1L, 1.0, 1L) as Capabilities
        val root = ProbeBackend(BackendId.Root).also { it.measurements = broken }
        val registry = BackendRegistry.create(listOf(root)).value()
        val result = registry.probeResult(BackendId.Root)
        assertTrue(result is Result.Err && result.error is ErrBackend.ProbeFailed)
    }
    @Test public fun backendLossAfterProbeDoesNotDispatchToFallback() {
        val root = ProbeBackend(BackendId.Root)
        val a11y = ProbeBackend(BackendId.Accessibility)
        val registry = BackendRegistry.create(listOf(root, a11y)).value()
        val selected = registry.select().value()
        root.available = false
        val batch = com.protoncracker.klicker.model.BatchBuffer.create(1).value()
        val result = selected.backend.dispatch(batch)
        assertEquals(ErrBackend.LostMidRun(BackendId.Root), (result as Result.Err).error)
        assertEquals(0, a11y.calls)
        assertTrue(selected.backend === root)
    }
}
