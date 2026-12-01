package com.protoncracker.klicker.model

import org.junit.Assert.assertTrue
import org.junit.Test

public class HumanizerConfigValidationTest {
    @Test public fun defaultsEnableConservativeTriangularRandomization() {
        val config = HumanizerConfig()
        assertTrue(config.enabled)
        assertTrue(config.radiusPx > 0)
        assertTrue(config.intervalDeviationFraction > 0)
        assertTrue(config.distribution == HumanizerDistribution.Triangular)
        assertTrue(config.validate() is Result.Ok)
    }

    @Test public fun everyNonfiniteOrOutOfRangeParameterIsRefused() {
        assertTrue(HumanizerConfig(radiusPx = -1).validate().requireError() is ErrConfig.OutOfBounds)
        for (deviation in listOf(-0.1, 1.1, Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)) {
            assertTrue(HumanizerConfig(intervalDeviationFraction = deviation).validate().requireError() is ErrConfig.OutOfBounds)
        }
        assertTrue(HumanizerConfig(radiusPx = 0, intervalDeviationFraction = 0.0).validate() is Result.Ok)
        assertTrue(HumanizerConfig(intervalDeviationFraction = 1.0).validate() is Result.Ok)
    }

    @Test public fun radiusExceedingTheConfiguredRegionIsRefused() {
        val region = Region.create(Point(1, 1), Point(3, 3), testScreen).requireValue()
        val config = RunConfig.create(ClickMode.RegionClick, region = region, humanizer = HumanizerConfig(radiusPx = 3)).requireValue()
        assertTrue(config.validate(testCapabilities(), testScreen).requireError() is ErrConfig.OutOfBounds)
    }
}
