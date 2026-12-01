package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ContactBuffer
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class BatchPackerTest {
    private fun caps(maxConcurrent: Int = 10, maxDur: Long = 100_000_000L): Capabilities =
        Capabilities.create(maxConcurrent, maxDur, 100.0, 1_000_000L, 1.0, 1L).value()

    @Test public fun emptyInputAndSingleContactAreHandledCleanly() {
        val packer = BatchPacker.create(16).value()
        val contacts = ContactBuffer.create(16).value()
        val output = BatchBuffer.create(16).value()

        val emptyRes = packer.packFrom(contacts, 0, caps(), output).value()
        assertEquals(0, emptyRes.batch.size)
        assertEquals(0, emptyRes.consumedCount)
        assertFalse(emptyRes.hasMore)

        contacts.append(10, 20, 10, 20, 5_000L, 1_000_000L, 1, false)
        val single = packer.pack(contacts, caps(), output).value()
        assertEquals(1, single.size)
        val pc = PlannedContact()
        single.read(0, pc)
        assertEquals(10, pc.x)
        assertEquals(5_000L, pc.startOffsetNanos)
    }

    @Test public fun maxConcurrentContactsOneAndSingleBatchMaximality() {
        val packer = BatchPacker.create(16).value()
        val contacts = ContactBuffer.create(16).value()
        val output = BatchBuffer.create(16).value()
        repeat(5) { idx ->
            contacts.append(idx, idx, idx, idx, idx * 1_000_000L, 1_000_000L, idx, false)
        }
        val capOne = caps(maxConcurrent = 1, maxDur = 100_000_000L)
        var cursor = 0
        var batches = 0
        while (true) {
            val res = packer.packFrom(contacts, cursor, capOne, output).value()
            assertEquals(1, res.batch.size)
            batches++
            if (!res.hasMore) break
            cursor = res.nextIndex
        }
        assertEquals(5, batches)
    }

    @Test public fun outOfOrderContactsAreSortedAscendingAndShareStartOffsets() {
        val packer = BatchPacker.create(16).value()
        val contacts = ContactBuffer.create(16).value()
        val output = BatchBuffer.create(16).value()
        val offsets = longArrayOf(30_000_000L, 10_000_000L, 10_000_000L, 20_000_000L, 0L)
        for (i in offsets.indices) {
            contacts.append(i, i, i, i, offsets[i], 5_000_000L, i, false)
        }
        val packed = packer.pack(contacts, caps(maxConcurrent = 10, maxDur = 100_000_000L), output).value()
        assertEquals(5, packed.size)
        val pc = PlannedContact()
        var prev = Long.MIN_VALUE
        for (i in 0 until packed.size) {
            packed.read(i, pc)
            assertTrue(pc.startOffsetNanos >= prev)
            prev = pc.startOffsetNanos
        }

        // All contacts sharing one start offset pack maximally to maxConcurrentContacts.
        contacts.clear()
        repeat(7) { idx ->
            contacts.append(idx, 0, idx, 0, 50_000_000L, 5_000_000L, idx, false)
        }
        val shared = packer.packFrom(contacts, 0, caps(maxConcurrent = 4, maxDur = 100_000_000L), output).value()
        assertEquals(4, shared.batch.size)
        assertTrue(shared.hasMore)
        val shared2 = packer.packFrom(contacts, shared.nextIndex, caps(maxConcurrent = 4, maxDur = 100_000_000L), output).value()
        assertEquals(3, shared2.batch.size)
        assertFalse(shared2.hasMore)
    }

    @Test public fun durationBoundBindsBeforeCountBoundAndAssertsMaximality() {
        val packer = BatchPacker.create(32).value()
        val contacts = ContactBuffer.create(32).value()
        val output = BatchBuffer.create(32).value()
        val cap = caps(maxConcurrent = 10, maxDur = 50_000_000L)
        // Starts at 0, 20ms, 40ms, 60ms, 80ms, each duration 15ms.
        // Batch 0: 0 (end 15ms), 20ms (end 35ms), 40ms (end 55ms > 50ms! Wait: 55ms > 50ms so 40ms does NOT fit!).
        // Only 0ms and 20ms fit (span 35ms <= 50ms); adding 40ms makes span 55ms > 50ms.
        for (i in 0 until 6) {
            contacts.append(i, i, i, i, i * 20_000_000L, 15_000_000L, i, false)
        }

        var cursor = 0
        val pc = PlannedContact()
        while (true) {
            val res = packer.packFrom(contacts, cursor, cap, output).value()
            assertTrue(res.batch.size <= cap.maxConcurrentContacts)
            var minStart = Long.MAX_VALUE
            var maxEnd = Long.MIN_VALUE
            var prev = Long.MIN_VALUE
            for (i in 0 until res.batch.size) {
                res.batch.read(i, pc)
                assertTrue(pc.startOffsetNanos >= prev)
                prev = pc.startOffsetNanos
                minStart = minOf(minStart, pc.startOffsetNanos)
                maxEnd = maxOf(maxEnd, pc.startOffsetNanos + pc.durationNanos)
            }
            assertTrue(maxEnd - minStart <= cap.maxGestureDurationNanos)

            // Maximality: if there is a next contact and count didn't bind, adding it must exceed duration.
            if (res.hasMore && res.batch.size < cap.maxConcurrentContacts) {
                contacts.read(res.nextIndex, pc)
                val withNextEnd = maxOf(maxEnd, pc.startOffsetNanos + pc.durationNanos)
                assertTrue(withNextEnd - minStart > cap.maxGestureDurationNanos)
            }

            if (!res.hasMore) break
            cursor = res.nextIndex
        }
    }

    @Test public fun invalidDurationsAndCapacitiesAreTypedRefusals() {
        assertTrue(BatchPacker.create(0) is Result.Err)
        assertTrue(BatchPacker.create(ContactBuffer.MAX_CAPACITY + 1) is Result.Err)

        val packer = BatchPacker.create(4).value()
        val contacts = ContactBuffer.create(4).value()
        val output = BatchBuffer.create(4).value()
        val cap = caps(maxConcurrent = 4, maxDur = 10_000_000L)

        contacts.append(0, 0, 0, 0, 0L, 10_000_001L, 0, false)
        val overrun = packer.pack(contacts, cap, output)
        assertTrue(overrun is Result.Err && overrun.error is ErrBackend.Overrun)

        contacts.clear()
        contacts.append(0, 0, 0, 0, 0L, 0L, 0, false)
        val badDur = packer.pack(contacts, cap, output)
        assertTrue(badDur is Result.Err && badDur.error is ErrConfig.OutOfBounds)
    }

    @Test public fun tenThousandPacksAllocateZeroBytes() {
        val packer = BatchPacker.create(16).value()
        val contacts = ContactBuffer.create(16).value()
        val output = BatchBuffer.create(16).value()
        val cap = caps(maxConcurrent = 10, maxDur = 100_000_000L)
        for (i in 0 until 10) {
            contacts.append(i, i, i, i, (9 - i) * 5_000_000L, 2_000_000L, i, false)
        }

        repeat(5_000) {
            packer.pack(contacts, cap, output)
            packer.packFrom(contacts, 0, cap, output)
        }

        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val threadId = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(threadId)
        repeat(10_000) {
            packer.pack(contacts, cap, output)
            packer.packFrom(contacts, 0, cap, output)
        }
        assertEquals(0L, bean.getThreadAllocatedBytes(threadId) - before)
    }
}
