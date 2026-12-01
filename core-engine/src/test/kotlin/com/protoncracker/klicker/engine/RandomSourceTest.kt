package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun <T> Result<T, McError>.value(): T = (this as Result.Ok).value

public class RandomSourceTest {
    @Test public fun fixedSeedMatchesReferenceAndReseeding() {
        val random = RandomSource.create(1).value()
        val expected = longArrayOf(5180492295206395165, -6066446928794000099, -5057245994778681513)
        for (value in expected) assertEquals(value, random.nextLong().value().longValue)
        random.reseed(1)
        for (value in expected) assertEquals(value, random.nextLong().value().longValue)
    }

    @Test public fun sequenceIsIdenticalInAnotherJvmProcess() {
        val command = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val process = ProcessBuilder(command, "-cp", System.getProperty("test.runtimeClasspath"),
            "com.protoncracker.klicker.engine.RandomProbe").redirectErrorStream(true).start()
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        assertEquals(0, process.exitValue())
        assertEquals("5180492295206395165,-6066446928794000099,-5057245994778681513", process.inputStream.bufferedReader().use { it.readText().trim() })
    }

    @Test public fun zeroSeedDegenerateReversedAndFullDomainRangesAreDefined() {
        val zero = RandomSource.create(0).value()
        assertTrue(zero.nextLong().value().longValue != 0L)
        assertEquals(4, zero.nextIntInRange(4, 4).value().intValue)
        assertTrue(zero.nextIntInRange(5, 4) is Result.Err)
        assertTrue(zero.nextSymmetric(-1) is Result.Err)
        val reference = RandomSource.create(9).value()
        val tested = RandomSource.create(9).value()
        repeat(1000) {
            val unsigned = reference.nextLong().value().longValue ushr 32
            assertEquals((Int.MIN_VALUE.toLong() + unsigned).toInt(), tested.nextIntInRange(Int.MIN_VALUE, Int.MAX_VALUE).value().intValue)
        }
    }

    @Test public fun millionNonPowerOfTwoDrawsAreUniformWithinOnePercent() {
        val random = RandomSource.create(45).value()
        val counts = IntArray(7)
        repeat(1_000_000) { counts[random.nextIntInRange(0, 6).value().intValue]++ }
        for (count in counts) assertTrue("count=$count", kotlin.math.abs(count - 1_000_000.0 / 7) < 1_000_000.0 / 7 * 0.01)
        repeat(10_000) { assertTrue(random.nextSymmetric(10).value().intValue in -10..10) }
    }

    @Test public fun millionDrawsAllocateZeroBytesIncludingInvalidRanges() {
        val random = RandomSource.create(17).value()
        repeat(200_000) { cycle(random) }
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val thread = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(thread)
        repeat(1_000_000) { cycle(random) }
        assertEquals(0L, bean.getThreadAllocatedBytes(thread) - before)
    }

    private fun cycle(random: RandomSource) {
        random.nextLong()
        random.nextIntInRange(-13, 17)
        random.nextSymmetric(Int.MAX_VALUE)
        random.nextIntInRange(1, 0)
        random.nextLongInRange(-1_000_000_000_000L, 1_000_000_000_000L)
        random.nextSymmetricLong(Long.MAX_VALUE)
        random.nextLongInRange(1L, 0L)
    }

    @Test public fun sixtyFourBitRangesAreBoundedUniformAndSafeAtExtremes() {
        val random = RandomSource.create(77).value()
        assertEquals(42L, random.nextLongInRange(42L, 42L).value().longValue)
        assertTrue(random.nextLongInRange(5L, 4L) is Result.Err)
        assertTrue(random.nextSymmetricLong(-1L) is Result.Err)
        val counts = IntArray(7)
        repeat(700_000) {
            val draw = random.nextLongInRange(10_000_000_000L, 10_000_000_006L).value().longValue
            counts[(draw - 10_000_000_000L).toInt()]++
        }
        for (count in counts) assertTrue("count=$count", kotlin.math.abs(count - 100_000.0) < 1000.0)
        repeat(1_000) {
            val sym = random.nextSymmetricLong(Long.MAX_VALUE).value().longValue
            assertTrue(sym >= -Long.MAX_VALUE && sym <= Long.MAX_VALUE)
            random.nextLongInRange(Long.MIN_VALUE, Long.MAX_VALUE).value()
        }
    }
}

public object RandomProbe {
    @JvmStatic public fun main(args: Array<String>) {
        val random = RandomSource.create(1).value()
        println(List(3) { random.nextLong().value().longValue }.joinToString(","))
    }
}
