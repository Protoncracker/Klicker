package com.protoncracker.klicker.backend.a11y

import android.accessibilityservice.GestureDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class AccessibilityProbeTest {
    @Test
    public fun probeReturnsUnavailableWhenServiceDisabled() {
        Assume.assumeTrue("KlickerService is enabled on test device", KlickerService.current() == null)
        val backend = AccessibilityBackend()
        val result = backend.probe()
        assertTrue(result is Result.Err)
        val err = (result as Result.Err).error
        assertEquals(ErrBackend.Unavailable(BackendId.Accessibility, "service_disabled"), err)
    }

    @Test
    public fun probeRefusesCalibrationWhenNotPermitted() {
        Assume.assumeTrue("KlickerService not enabled on test device", KlickerService.current() != null)
        val backend = AccessibilityBackend(calibrationPermitted = { false })
        val result = backend.probe()
        assertTrue(result is Result.Err)
        val err = (result as Result.Err).error
        assertTrue(err is ErrBackend.ProbeFailed)
        assertEquals(BackendId.Accessibility, (err as ErrBackend.ProbeFailed).backend)
    }

    @Test
    public fun probeReadsLiveCapabilitiesWhenServiceEnabledAndPermitted() {
        Assume.assumeTrue("KlickerService not enabled on test device", KlickerService.current() != null)
        val backend = AccessibilityBackend(calibrationPermitted = { true })
        val result = backend.probe()
        assertTrue("Expected live probe success, got $result", result is Result.Ok)
        val caps = (result as Result.Ok).value
        assertEquals(GestureDescription.getMaxStrokeCount(), caps.maxConcurrentContacts)
        assertTrue(caps.maxGestureDurationNanos > 0L)
        assertTrue(caps.measuredCeilingCps.isFinite() && caps.measuredCeilingCps > 0.0)
        assertTrue(caps.minContactDurationNanos > 0L)
        assertTrue(backend.release() is Result.Ok)
    }
}
