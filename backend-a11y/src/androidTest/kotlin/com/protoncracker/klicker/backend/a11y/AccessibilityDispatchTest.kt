package com.protoncracker.klicker.backend.a11y

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class AccessibilityDispatchTest {
    @Test
    public fun dispatchBeforeProbeReturnsNotRunningAndReleaseIsIdempotent() {
        val backend = AccessibilityBackend()
        val batch = (BatchBuffer.create(2) as Result.Ok).value
        assertTrue(batch.append(10, 10, 10, 10, 0L, 5_000_000L, 0, false) is Result.Ok)

        val dispatchResult = backend.dispatch(batch)
        assertTrue(dispatchResult is Result.Err)
        assertEquals(ErrBackend.NotRunning(BackendId.Accessibility), (dispatchResult as Result.Err).error)
        assertTrue(backend.release() is Result.Ok)
        assertTrue(backend.release() is Result.Ok)
    }

    @Test
    public fun dispatchAndReleaseWorkWithLiveService() {
        Assume.assumeTrue("KlickerService not enabled on test device", KlickerService.current() != null)
        val backend = AccessibilityBackend(calibrationPermitted = { true })
        val probeResult = backend.probe()
        assertTrue("Expected probe success, got $probeResult", probeResult is Result.Ok)
        val caps = (probeResult as Result.Ok).value

        val batch = (BatchBuffer.create(caps.maxConcurrentContacts + 1) as Result.Ok).value
        assertTrue(batch.append(10, 10, 10, 10, 0L, 5_000_000L, 0, true) is Result.Ok)
        assertTrue("Expected continuation dispatch Ok", backend.dispatch(batch) is Result.Ok)

        assertTrue(batch.clear() is Result.Ok)
        assertTrue(batch.append(10, 10, 10, 10, 0L, 5_000_000L, 0, false) is Result.Ok)
        assertTrue("Expected terminal dispatch Ok", backend.dispatch(batch) is Result.Ok)

        assertTrue(batch.clear() is Result.Ok)
        for (i in 0..caps.maxConcurrentContacts) {
            assertTrue(batch.append(10 + i, 10, 10 + i, 10, 0L, 5_000_000L, i % caps.maxConcurrentContacts, false) is Result.Ok)
        }
        val overrun = backend.dispatch(batch)
        assertTrue(overrun is Result.Err)
        assertTrue((overrun as Result.Err).error is ErrBackend.Overrun)

        assertTrue(backend.release() is Result.Ok)
        assertTrue(backend.release() is Result.Ok)
    }
}
