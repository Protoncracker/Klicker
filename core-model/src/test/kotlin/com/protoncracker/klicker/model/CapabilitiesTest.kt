package com.protoncracker.klicker.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class CapabilitiesTest {
    @Test public fun positiveProbeValuesArePreservedExactly() {
        val values = Capabilities.create(17, 123_000_000, 57.5, 2_000_000, 0.5, 42).requireValue()
        assertEquals(17, values.maxConcurrentContacts)
        assertEquals(123_000_000L, values.maxGestureDurationNanos)
        assertEquals(57.5, values.measuredCeilingCps, 0.0)
        assertEquals(42L, values.probedAtEpochMillis)
    }

    @Test public fun everyNonpositiveOrNonfiniteFieldIsRefused() {
        val inputs = listOf(
            Capabilities.create(0, 10, 1.0, 1, 1.0, 1),
            Capabilities.create(-1, 10, 1.0, 1, 1.0, 1),
            Capabilities.create(1, 0, 1.0, 1, 1.0, 1),
            Capabilities.create(1, 10, 0.0, 1, 1.0, 1),
            Capabilities.create(1, 10, Double.NaN, 1, 1.0, 1),
            Capabilities.create(1, 10, Double.POSITIVE_INFINITY, 1, 1.0, 1),
            Capabilities.create(1, 10, 1.0, 0, 1.0, 1),
            Capabilities.create(1, 10, 1.0, 1, -1.0, 1),
            Capabilities.create(1, 10, 1.0, 1, Double.NaN, 1),
            Capabilities.create(1, 10, 1.0, 1, 1.0, 0),
            Capabilities.create(1, 10, 1.0, 11, 1.0, 1),
        )
        for (input in inputs) assertTrue(input.requireError() is ErrConfig.OutOfBounds)
    }
}
