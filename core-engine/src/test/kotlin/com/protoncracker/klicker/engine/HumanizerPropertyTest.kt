package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.HumanizerDistribution
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class HumanizerPropertyTest {
    @Test public fun tenThousandGeneratedConfigsStayWithinRadiusDeviationAndScreenBounds() {
        val humanizer = Humanizer.create().value()
        val gen = RandomSource.create(20261112L).value()
        val applyRng = RandomSource.create(8888L).value()
        val input = PlannedContact()
        val distributions = HumanizerDistribution.entries

        repeat(10_000) {
            val w = gen.nextIntInRange(1, 4096).value().intValue
            val h = gen.nextIntInRange(1, 4096).value().intValue
            val screen = Screen.create(w.toLong(), h.toLong()).value()
            val radius = gen.nextIntInRange(0, 500).value().intValue
            val fractionMilli = gen.nextIntInRange(0, 1000).value().intValue
            val fraction = fractionMilli / 1000.0
            val dist = distributions[gen.nextIntInRange(0, distributions.size - 1).value().intValue]
            val enabled = gen.nextIntInRange(0, 1).value().intValue == 1
            val period = gen.nextLongInRange(1L, 10_000_000_000L).value().longValue

            val px = gen.nextIntInRange(0, w - 1).value().intValue
            val py = gen.nextIntInRange(0, h - 1).value().intValue
            val offset = gen.nextLongInRange(0L, 1_000_000_000_000L).value().longValue
            input.x = px
            input.y = py
            input.endX = px
            input.endY = py
            input.startOffsetNanos = offset
            input.durationNanos = 1_000_000L
            input.contactId = 0
            input.continues = false

            val config = HumanizerConfig(
                enabled = enabled,
                radiusPx = radius,
                intervalDeviationFraction = fraction,
                distribution = dist,
            )
            val out = humanizer.apply(input, config, screen, period, applyRng).value()

            assertTrue(out.x in 0 until w)
            assertTrue(out.y in 0 until h)
            assertTrue(out.endX in 0 until w)
            assertTrue(out.endY in 0 until h)
            if (!enabled) {
                assertEquals(px, out.x)
                assertEquals(py, out.y)
                assertEquals(offset, out.startOffsetNanos)
            } else {
                val maxDev = (period.toDouble() * fraction).toLong()
                assertTrue(kotlin.math.abs(out.x - px) <= radius)
                assertTrue(kotlin.math.abs(out.y - py) <= radius)
                assertTrue(kotlin.math.abs(out.startOffsetNanos - offset) <= maxDev)
            }
        }
    }
}
