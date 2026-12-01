package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.Result
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class SchedulerDriftTest {
    @Test public fun tenMinuteFiftyCpsRunDoesNotAccumulateInjectedDelay() {
        val scheduler = Scheduler.create().value()
        val random = RandomSource.create(19).value()
        val start = 9_000_000_000L
        val period = 20_000_000L
        var previous = start
        var maximumDrift = 0L
        repeat(30_000) { index ->
            val deadline = scheduler.nextDeadline(start, index.toLong(), period).value().value
            assertEquals(start + index * period, deadline)
            assertTrue(deadline >= previous)
            val now = deadline + random.nextIntInRange(0, 3_000_000).value().intValue
            maximumDrift = maxOf(maximumDrift, now - deadline)
            assertEquals(index.toLong(), scheduler.indexForNow(start, now, period).value().value)
            previous = deadline
        }
        assertTrue(maximumDrift < 50_000_000)
        println("Scheduler simulated 600 seconds at 50 cps: maximum injected drift ${maximumDrift}ns; cumulative deadline drift 0ns")
    }

    @Test public fun catchUpSkipsBacklogAndBackwardClockDoesNotUnderflow() {
        val scheduler = Scheduler.create().value()
        assertEquals(500L, scheduler.indexForNow(10, 5010, 10).value().value)
        assertEquals(0L, scheduler.indexForNow(10, 9, 1).value().value)
        assertEquals(0L, scheduler.indexForNow(Long.MAX_VALUE, Long.MIN_VALUE, 1).value().value)
        assertEquals(5L, scheduler.indexForNow(10, 60, 10).value().value)
        assertEquals(2L, scheduler.indexForNow(10, 30, 10).value().value)
    }

    @Test public fun fiftyDayUptimeAndOneNanosecondPeriodRemainExact() {
        val scheduler = Scheduler.create().value()
        val duration = 50L * 24 * 60 * 60 * 1_000_000_000
        val start = -4_000_000_000L
        for (period in longArrayOf(1, 1_000_000, 20_000_000, duration)) {
            val index = duration / period
            assertEquals(start + index * period, scheduler.nextDeadline(start, index, period).value().value)
            assertEquals(index, scheduler.indexForNow(start, start + duration, period).value().value)
        }
    }

    @Test public fun invalidAndOverflowingArithmeticIsTypedRefusal() {
        val scheduler = Scheduler.create().value()
        assertEquals(Long.MAX_VALUE, scheduler.nextDeadline(0, Long.MAX_VALUE, 1).value().value)
        assertEquals(Long.MIN_VALUE, scheduler.nextDeadline(Long.MIN_VALUE, 0, 1).value().value)
        for (result in listOf(scheduler.nextDeadline(0, Long.MIN_VALUE, 1),
            scheduler.nextDeadline(0, Long.MAX_VALUE, 2), scheduler.nextDeadline(Long.MAX_VALUE, 1, 1),
            scheduler.nextDeadline(0, 1, 0), scheduler.indexForNow(0, 1, -1),
            scheduler.indexForNow(Long.MIN_VALUE, Long.MAX_VALUE, 1))) assertTrue(result is Result.Err)
    }

    @Test public fun deadlineAndRefusalPathsAllocateZeroBytes() {
        val scheduler = Scheduler.create().value()
        repeat(200_000) { cycle(scheduler) }
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val thread = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(thread)
        repeat(100_000) { cycle(scheduler) }
        assertEquals(0L, bean.getThreadAllocatedBytes(thread) - before)
    }
    private fun cycle(scheduler: Scheduler) {
        scheduler.nextDeadline(10, 30, 20_000_000)
        scheduler.indexForNow(10, 600_000_010, 20_000_000)
        scheduler.nextDeadline(0, Long.MAX_VALUE, 2)
    }
}
