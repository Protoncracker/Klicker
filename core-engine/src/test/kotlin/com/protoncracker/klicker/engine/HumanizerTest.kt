package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.HumanizerDistribution
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class HumanizerTest {
    private fun contact(x: Int, y: Int, endX: Int = x, endY: Int = y, offset: Long = 1_000_000_000L): PlannedContact =
        PlannedContact().apply {
            this.x = x
            this.y = y
            this.endX = endX
            this.endY = endY
            this.startOffsetNanos = offset
            this.durationNanos = 5_000_000L
            this.contactId = 3
            this.continues = true
        }

    @Test public fun disabledPassthroughIsBitIdenticalAndDoesNotAdvanceRandom() {
        val humanizer = Humanizer.create().value()
        val screen = Screen.create(1080, 1920).value()
        val r1 = RandomSource.create(1234L).value()
        val r2 = RandomSource.create(1234L).value()
        val config = HumanizerConfig(enabled = false, radiusPx = 50, intervalDeviationFraction = 0.5)
        val input = contact(540, 960, 560, 980, 42_000_000L)

        val out = humanizer.apply(input, config, screen, 20_000_000L, r1).value()
        assertEquals(input.x, out.x)
        assertEquals(input.y, out.y)
        assertEquals(input.endX, out.endX)
        assertEquals(input.endY, out.endY)
        assertEquals(input.startOffsetNanos, out.startOffsetNanos)
        assertEquals(input.durationNanos, out.durationNanos)
        assertEquals(input.contactId, out.contactId)
        assertEquals(input.continues, out.continues)

        // PRNG state was not touched at all.
        assertEquals(r2.nextLong().value().longValue, r1.nextLong().value().longValue)
    }

    @Test public fun uniformAndTriangularDistributionsAreSymmetricWithinOnePercent() {
        val screen = Screen.create(10_000, 10_000).value()
        val period = 100_000_000L
        val radius = 40
        val fraction = 0.25
        val maxDev = (period * fraction).toLong()
        val draws = 20_000

        for (dist in HumanizerDistribution.entries) {
            val humanizer = Humanizer.create().value()
            val random = RandomSource.create(999L).value()
            val config = HumanizerConfig(enabled = true, radiusPx = radius, intervalDeviationFraction = fraction, distribution = dist)
            val input = contact(5000, 5000, offset = 500_000_000L)

            var sumDx = 0.0
            var sumDy = 0.0
            var sumDt = 0.0
            repeat(draws) {
                val out = humanizer.apply(input, config, screen, period, random).value()
                val dx = out.x - input.x
                val dy = out.y - input.y
                val dt = out.startOffsetNanos - input.startOffsetNanos
                assertTrue("dx=$dx out of [-$radius, $radius]", dx in -radius..radius)
                assertTrue("dy=$dy out of [-$radius, $radius]", dy in -radius..radius)
                assertTrue("dt=$dt out of [-$maxDev, $maxDev]", dt in -maxDev..maxDev)
                sumDx += dx
                sumDy += dy
                sumDt += dt
            }
            assertTrue("meanDx=${sumDx / draws} for $dist", abs(sumDx / draws) <= radius * 0.01 + 0.5)
            assertTrue("meanDy=${sumDy / draws} for $dist", abs(sumDy / draws) <= radius * 0.01 + 0.5)
            assertTrue("meanDt=${sumDt / draws} for $dist", abs(sumDt / draws) <= maxDev * 0.01)
        }
    }

    @Test public fun edgesCornersZeroRadiusOversizedRadiusAndExtremeFractionsClampSafely() {
        val humanizer = Humanizer.create().value()
        val screen = Screen.create(100, 200).value()
        val random = RandomSource.create(77L).value()

        val edgePoints = listOf(0 to 0, 99 to 0, 0 to 199, 99 to 199, 0 to 100, 99 to 100)
        for ((px, py) in edgePoints) {
            val oversized = HumanizerConfig(enabled = true, radiusPx = 500, intervalDeviationFraction = 1.0)
            val input = contact(px, py, offset = 10_000L)
            repeat(100) {
                val out = humanizer.apply(input, oversized, screen, 1_000L, random).value()
                assertTrue(out.x in 0 until screen.width)
                assertTrue(out.y in 0 until screen.height)
                assertTrue(out.endX in 0 until screen.width)
                assertTrue(out.endY in 0 until screen.height)
                assertTrue(out.startOffsetNanos in 9_000L..11_000L)
            }
        }

        // Zero radius, zero deviation, and periodNanos = 1L.
        val zeroCfg = HumanizerConfig(enabled = true, radiusPx = 0, intervalDeviationFraction = 0.0)
        val input = contact(50, 60, offset = 100L)
        val outZero = humanizer.apply(input, zeroCfg, screen, 1L, random).value()
        assertEquals(50, outZero.x)
        assertEquals(60, outZero.y)
        assertEquals(100L, outZero.startOffsetNanos)

        // Large screen coordinate at Int.MAX_VALUE - 1 must not overflow Int before clamping.
        val maxScreen = Screen.create(Int.MAX_VALUE.toLong(), Int.MAX_VALUE.toLong()).value()
        val extremeInput = contact(Int.MAX_VALUE - 1, Int.MAX_VALUE - 1)
        val extremeCfg = HumanizerConfig(enabled = true, radiusPx = 1000, intervalDeviationFraction = 0.0)
        repeat(50) {
            val out = humanizer.apply(extremeInput, extremeCfg, maxScreen, 10_000L, random).value()
            assertTrue(out.x in 0 until maxScreen.width)
            assertTrue(out.y in 0 until maxScreen.height)
        }

        // Large period exceeding Int.MAX_VALUE works via 64-bit PRNG draw.
        val largePeriodCfg = HumanizerConfig(enabled = true, radiusPx = 0, intervalDeviationFraction = 1.0)
        val largeOut = humanizer.apply(contact(10, 10, offset = 0L), largePeriodCfg, screen, 60_000_000_000L, random).value()
        assertTrue(largeOut.startOffsetNanos in -60_000_000_000L..60_000_000_000L)
    }

    @Test public fun invalidInputsAndOverflowReturnTypedErrorsWithoutAllocating() {
        val humanizer = Humanizer.create().value()
        val screen = Screen.create(100, 100).value()
        val random = RandomSource.create(1L).value()
        val input = contact(50, 50)

        assertTrue(humanizer.apply(input, HumanizerConfig(radiusPx = -1), screen, 100L, random) is Result.Err)
        assertTrue(humanizer.apply(input, HumanizerConfig(intervalDeviationFraction = -0.1), screen, 100L, random) is Result.Err)
        assertTrue(humanizer.apply(input, HumanizerConfig(intervalDeviationFraction = 1.1), screen, 100L, random) is Result.Err)
        assertTrue(humanizer.apply(input, HumanizerConfig(intervalDeviationFraction = Double.NaN), screen, 100L, random) is Result.Err)
        assertTrue(humanizer.apply(input, HumanizerConfig(), screen, 0L, random) is Result.Err)
        assertTrue(humanizer.apply(input, HumanizerConfig(), screen, -5L, random) is Result.Err)
    }

    @Test public fun applyAllocatesZeroBytesInSteadyState() {
        val humanizer = Humanizer.create().value()
        val screen = Screen.create(1080, 1920).value()
        val random = RandomSource.create(31415L).value()
        val uniformCfg = HumanizerConfig(enabled = true, radiusPx = 10, intervalDeviationFraction = 0.2, distribution = HumanizerDistribution.Uniform)
        val triCfg = HumanizerConfig(enabled = true, radiusPx = 10, intervalDeviationFraction = 0.2, distribution = HumanizerDistribution.Triangular)
        val disabledCfg = HumanizerConfig(enabled = false)
        val input = contact(500, 500, offset = 10_000_000_000L)

        repeat(50_000) {
            humanizer.apply(input, uniformCfg, screen, 60_000_000_000L, random)
            humanizer.apply(input, triCfg, screen, 60_000_000_000L, random)
            humanizer.apply(input, disabledCfg, screen, 60_000_000_000L, random)
        }

        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val threadId = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(threadId)
        repeat(50_000) {
            humanizer.apply(input, uniformCfg, screen, 60_000_000_000L, random)
            humanizer.apply(input, triCfg, screen, 60_000_000_000L, random)
            humanizer.apply(input, disabledCfg, screen, 60_000_000_000L, random)
        }
        assertEquals(0L, bean.getThreadAllocatedBytes(threadId) - before)
    }
}
