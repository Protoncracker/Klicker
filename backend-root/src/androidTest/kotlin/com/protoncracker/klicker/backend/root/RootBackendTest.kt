package com.protoncracker.klicker.backend.root

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class RootBackendTest {
    @Test
    public fun unstartedDispatchIsRefusedAndUnrootedProbeDoesNotInvokeSu() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backend = (RootBackend.create(context, 1080, 2400, 10) as Result.Ok).value
        assertEquals(Result.Ok(BackendId.Root), backend.id)

        val batch = (BatchBuffer.create(2) as Result.Ok).value
        assertTrue(batch.append(100, 200, 100, 200, 0L, 1_000_000L, 0, false) is Result.Ok)
        val dispatchResult = backend.dispatch(batch)
        assertTrue(dispatchResult is Result.Err)
        assertEquals(ErrBackend.NotRunning(BackendId.Root), (dispatchResult as Result.Err).error)

        assertTrue(backend.release() is Result.Ok)

        if (!RootAvailability.isRootAvailable()) {
            val probeResult = backend.probe()
            assertTrue(probeResult is Result.Err)
            assertTrue((probeResult as Result.Err).error is ErrBackend.Unavailable)
        }
    }

    @Test
    public fun rootedLifecycleDispatchesReleasesAndStopsCleanly() {
        assumeTrue(
            "SKIPPED_UNROOTED_DEVICE: RootBackend live uinput test requires root access",
            RootAvailability.isRootAvailable(),
        )

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backend = (RootBackend.create(context, 1080, 2400, 10) as Result.Ok).value

        val probeResult = backend.probe()
        assertTrue("Expected probe Ok, got $probeResult", probeResult is Result.Ok)

        val startResult = backend.start()
        assertTrue("Expected start Ok, got $startResult", startResult is Result.Ok)
        try {
            val tapBatch = (BatchBuffer.create(2) as Result.Ok).value
            assertTrue(tapBatch.append(200, 300, 200, 300, 0L, 1_000_000L, 0, false) is Result.Ok)
            assertTrue(backend.dispatch(tapBatch) is Result.Ok)

            val holdBatch = (BatchBuffer.create(2) as Result.Ok).value
            assertTrue(holdBatch.append(400, 500, 450, 550, 0L, 1_000_000L, 1, true) is Result.Ok)
            assertTrue(backend.dispatch(holdBatch) is Result.Ok)

            assertTrue(backend.release() is Result.Ok)
        } finally {
            assertTrue(backend.stop() is Result.Ok)
        }
    }
}
