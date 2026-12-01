package com.protoncracker.klicker.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.app.resilience.RunMarker
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
public class UncleanShutdownTest {
    @Test
    public fun armedRunMarkerReportsUncleanShutdownOnceAndClears() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val markerFile = File(context.cacheDir, "unclean_shutdown_test.marker")
        val writer = RunMarker(markerFile)
        writer.clear()

        assertTrue(writer.arm("profile_alpha") is Result.Ok)

        // Simulate next launch reading RunMarker
        val relaunchReader = RunMarker(markerFile)
        val firstReport = relaunchReader.consumeUncleanShutdown()
        assertTrue(firstReport.wasUnclean)
        assertEquals("profile_alpha", firstReport.interruptedProfileId)

        // Second check must report false and null
        val secondReport = relaunchReader.consumeUncleanShutdown()
        assertFalse(secondReport.wasUnclean)
        assertNull(secondReport.interruptedProfileId)
    }
}
