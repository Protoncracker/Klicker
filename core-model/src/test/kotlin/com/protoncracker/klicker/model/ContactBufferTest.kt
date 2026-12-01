package com.protoncracker.klicker.model

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class ContactBufferTest {
    @Test public fun capacityReuseAndIndexRefusalPreserveValues() {
        val buffer = ContactBuffer.create(2).requireValue()
        val output = PlannedContact()
        repeat(100) {
            assertTrue(buffer.clear() is Result.Ok)
            assertTrue(buffer.append(1, 2, 3, 4, 5, 6, 7, true) is Result.Ok)
            assertTrue(buffer.append(8, 9, 10, 11, 12, 13, 14, false) is Result.Ok)
            assertTrue(buffer.append(0, 0, 0, 0, 0, 0, 0, false).requireError() is ErrBackend.Overrun)
            assertEquals(2, buffer.size)
            assertTrue(buffer.read(1, output) is Result.Ok)
            assertEquals(8, output.x)
            assertEquals(11, output.endY)
            assertEquals(12L, output.startOffsetNanos)
            assertEquals(14, output.contactId)
            assertTrue(buffer.read(-1, output).requireError() is ErrBackend.Rejected)
            assertTrue(buffer.read(2, output).requireError() is ErrBackend.Rejected)
        }
    }

    @Test public fun zeroAndOversizedCapacitiesAreRefusedBeforeAllocation() {
        for (capacity in intArrayOf(0, -1, Int.MAX_VALUE)) {
            assertTrue(ContactBuffer.create(capacity).requireError() is ErrConfig.OutOfBounds)
            assertTrue(BatchBuffer.create(capacity).requireError() is ErrConfig.OutOfBounds)
        }
        val batch = BatchBuffer.create(1).requireValue()
        assertTrue(batch.clear() is Result.Ok)
        assertEquals(0, batch.size)
    }

    @Test public fun anotherThreadCannotReadWriteOrClearOwnedStorage() {
        val buffer = ContactBuffer.create(1).requireValue()
        buffer.append(1, 1, 1, 1, 0, 1, 0, false)
        val outcomes = arrayOfNulls<Result<Unit, McError>>(3)
        val other = Thread {
            outcomes[0] = buffer.read(0, PlannedContact())
            outcomes[1] = buffer.append(0, 0, 0, 0, 0, 1, 0, false)
            outcomes[2] = buffer.clear()
        }
        other.start()
        other.join()
        for (outcome in outcomes) assertTrue(outcome!!.requireError() is ErrBackend.Rejected)
        assertEquals(1, buffer.size)
    }

    @Test public fun steadyStateAndRefusalsAllocateZeroBytes() {
        val buffer = BatchBuffer.create(1).requireValue()
        val output = PlannedContact()
        repeat(100_000) { cycle(buffer, output) }
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val thread = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(thread)
        repeat(100_000) { cycle(buffer, output) }
        assertEquals(0L, bean.getThreadAllocatedBytes(thread) - before)
    }

    private fun cycle(buffer: ContactBuffer, output: PlannedContact) {
        buffer.clear()
        buffer.append(1, 2, 3, 4, 5, 6, 7, false)
        buffer.read(0, output)
        buffer.read(1, output)
        buffer.append(0, 0, 0, 0, 0, 0, 0, false)
    }
}
