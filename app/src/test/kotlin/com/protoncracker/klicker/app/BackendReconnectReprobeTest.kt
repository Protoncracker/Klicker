package com.protoncracker.klicker.app

import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.BackendRegistry
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class ToggleBackend(
    private val identity: BackendId,
    var available: Boolean,
) : ClickBackend {
    override val id: Result<BackendId, McError> = Result.Ok(identity)
    private val caps = (Capabilities.create(2, 100_000_000, 25.0, 1_000_000, 1.0, 1) as Result.Ok).value

    override fun probe(): Result<Capabilities, McError> =
        if (available) Result.Ok(caps) else Result.Err(ErrBackend.Unavailable(identity, "no_backend"))

    override fun dispatch(batch: Batch): Result<Unit, McError> = Result.Ok(Unit)

    override fun release(): Result<Unit, McError> = Result.Ok(Unit)
}

public class BackendReconnectReprobeTest {
    @Test
    public fun reprobeClearsCachedUnavailableAndConnectionListenerRegistersCleanly() {
        val a11y = ToggleBackend(BackendId.Accessibility, available = false)
        val registry = (BackendRegistry.create(listOf(a11y)) as Result.Ok).value

        val initial = registry.select(BackendPreference.Automatic)
        assertTrue(initial is Result.Err<*> && initial.error is ErrBackend.Unavailable)

        // Flipping backend availability alone keeps cached Unavailable until reprobe() runs
        a11y.available = true
        val stillCached = registry.select(BackendPreference.Automatic)
        assertTrue(stillCached is Result.Err<*>)

        var listenerCalls = 0
        KlickerService.setConnectionListener { _ -> listenerCalls++ }
        try {
            val reprobeRes = registry.reprobe()
            assertTrue(reprobeRes is Result.Ok<*>)
            val refreshed = registry.select(BackendPreference.Automatic)
            assertTrue(refreshed is Result.Ok<*>)
            val selection = (refreshed as Result.Ok).value
            assertEquals(BackendId.Accessibility, (selection.backend.id as Result.Ok).value)
            assertEquals(0, listenerCalls)
        } finally {
            KlickerService.setConnectionListener(null)
        }
    }
}
