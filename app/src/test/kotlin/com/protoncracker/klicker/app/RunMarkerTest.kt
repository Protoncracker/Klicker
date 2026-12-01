package com.protoncracker.klicker.app

import com.protoncracker.klicker.app.resilience.RunMarker
import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

public class RunMarkerTest {
    @Rule
    @JvmField
    public val tempFolder: TemporaryFolder = TemporaryFolder()

    @Test
    public fun freshMarkerReportsCleanAndClearIsIdempotent() {
        val file = File(tempFolder.root, RunMarker.MARKER_FILE_NAME)
        val marker = RunMarker(file)

        assertFalse(marker.wasUnclean())
        val report = marker.consumeUncleanShutdown()
        assertFalse(report.wasUnclean)
        assertNull(report.interruptedProfileId)

        assertTrue(marker.clear() is Result.Ok)
        assertTrue(marker.clear() is Result.Ok)
    }

    @Test
    public fun armThenClearLeavesNoUncleanShutdown() {
        val file = File(tempFolder.root, RunMarker.MARKER_FILE_NAME)
        val marker = RunMarker(file)

        assertTrue(marker.arm("profile_alpha") is Result.Ok)
        assertTrue(marker.arm("profile_alpha") is Result.Ok)
        assertTrue(file.exists())

        assertTrue(marker.clear() is Result.Ok)
        assertFalse(file.exists())
        assertFalse(marker.wasUnclean())
    }

    @Test
    public fun survivingMarkerReportsUncleanAtMostOnceAndDeletesFile() {
        val file = File(tempFolder.root, RunMarker.MARKER_FILE_NAME)
        val marker = RunMarker(file)

        assertTrue(marker.arm("profile_beta") is Result.Ok)
        assertTrue(file.exists())

        val first = marker.consumeUncleanShutdown()
        assertTrue(first.wasUnclean)
        assertEquals("profile_beta", first.interruptedProfileId)
        assertFalse(file.exists())

        val second = marker.consumeUncleanShutdown()
        assertFalse(second.wasUnclean)
        assertNull(second.interruptedProfileId)
        assertFalse(marker.wasUnclean())
    }

    @Test
    public fun directoryAsMarkerReturnsTypedIoErrorInsteadOfThrowing() {
        val dir = tempFolder.newFolder("marker_dir")
        val marker = RunMarker(dir)

        val armRes = marker.arm("p1")
        assertTrue(armRes is Result.Err)
        assertTrue((armRes as Result.Err).error is ErrStore.Io)

        val clearRes = marker.clear()
        assertTrue(clearRes is Result.Err)
        assertTrue((clearRes as Result.Err).error is ErrStore.Io)
    }

    @Test
    public fun concurrentConsumptionReportsTrueAtMostOnce() {
        val file = File(tempFolder.root, RunMarker.MARKER_FILE_NAME)
        val marker = RunMarker(file)
        assertTrue(marker.arm("race_profile") is Result.Ok)

        val threads = 8
        val ready = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val trueCount = AtomicInteger(0)

        for (i in 0 until threads) {
            Thread {
                ready.await()
                if (marker.wasUnclean()) {
                    trueCount.incrementAndGet()
                }
                done.countDown()
            }.start()
        }

        ready.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(1, trueCount.get())
    }
}
