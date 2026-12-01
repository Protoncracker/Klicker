package com.protoncracker.klicker.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure-JVM unit tests for [ContactPulseRing]. */
public class ContactPulseRingTest {
    @Test
    public fun emptyDrainAndCopyFromReturnZero() {
        val ring = ContactPulseRing()
        assertEquals(0L, ring.latestSeq())

        var count = 0
        val nextSeq = ring.drain(0L) { _, _, _, _ -> count++ }
        assertEquals(0L, nextSeq)
        assertEquals(0, count)

        val outXs = IntArray(8)
        val outYs = IntArray(8)
        val outEndXs = IntArray(8)
        val outEndYs = IntArray(8)
        assertEquals(0, ring.copyFrom(0L, outXs, outYs, outEndXs, outEndYs, 8))
    }

    @Test
    public fun singleAndBatchRecordDrainAndCopyFrom() {
        val ring = ContactPulseRing()
        ring.record(10, 20, 10, 20)
        ring.record(30, 40, 50, 60)
        ring.record(70, 80, 90, 100)
        assertEquals(3L, ring.latestSeq())

        val drained = mutableListOf<List<Int>>()
        val seqAfterFirst = ring.drain(0L) { x, y, endX, endY ->
            drained.add(listOf(x, y, endX, endY))
        }
        assertEquals(3L, seqAfterFirst)
        assertEquals(
            listOf(
                listOf(10, 20, 10, 20),
                listOf(30, 40, 50, 60),
                listOf(70, 80, 90, 100),
            ),
            drained,
        )

        // Incremental copyFrom from seq 1
        val outXs = IntArray(4)
        val outYs = IntArray(4)
        val outEndXs = IntArray(4)
        val outEndYs = IntArray(4)
        val copied = ring.copyFrom(1L, outXs, outYs, outEndXs, outEndYs, 4)
        assertEquals(2, copied)
        assertEquals(30, outXs[0])
        assertEquals(40, outYs[0])
        assertEquals(50, outEndXs[0])
        assertEquals(60, outEndYs[0])
        assertEquals(70, outXs[1])
        assertEquals(80, outYs[1])
        assertEquals(90, outEndXs[1])
        assertEquals(100, outEndYs[1])
    }

    @Test
    public fun wrapAroundOverflowClampsToCapacity() {
        val ring = ContactPulseRing()
        val total = 100
        for (i in 0 until total) {
            ring.record(i, i * 2, i * 3, i * 4)
        }
        assertEquals(total.toLong(), ring.latestSeq())

        val drainedXs = mutableListOf<Int>()
        val nextSeq = ring.drain(0L) { x, y, endX, endY ->
            assertEquals(x * 2, y)
            assertEquals(x * 3, endX)
            assertEquals(x * 4, endY)
            drainedXs.add(x)
        }
        assertEquals(total.toLong(), nextSeq)
        assertEquals(ContactPulseRing.CAPACITY, drainedXs.size)
        val expectedStart = total - ContactPulseRing.CAPACITY
        assertEquals(expectedStart, drainedXs.first())
        assertEquals(total - 1, drainedXs.last())

        val outXs = IntArray(ContactPulseRing.CAPACITY)
        val outYs = IntArray(ContactPulseRing.CAPACITY)
        val outEndXs = IntArray(ContactPulseRing.CAPACITY)
        val outEndYs = IntArray(ContactPulseRing.CAPACITY)
        val copied = ring.copyFrom(0L, outXs, outYs, outEndXs, outEndYs, ContactPulseRing.CAPACITY)
        assertEquals(ContactPulseRing.CAPACITY, copied)
        assertEquals(expectedStart, outXs[0])
        assertEquals(total - 1, outXs[ContactPulseRing.CAPACITY - 1])
    }

    @Test
    public fun disabledRingIsNoOp() {
        val ring = ContactPulseRing()
        ring.record(1, 2, 3, 4)
        assertEquals(1L, ring.latestSeq())

        ring.enabled = false
        ring.record(5, 6, 7, 8)
        assertEquals(1L, ring.latestSeq())

        var count = 0
        ring.drain(0L) { _, _, _, _ -> count++ }
        assertEquals(1, count)
    }

    @Test
    public fun resetClearsSequenceCursor() {
        val ring = ContactPulseRing()
        ring.record(11, 22, 33, 44)
        ring.record(55, 66, 77, 88)
        assertEquals(2L, ring.latestSeq())

        ring.reset()
        assertEquals(0L, ring.latestSeq())

        var count = 0
        val afterReset = ring.drain(0L) { _, _, _, _ -> count++ }
        assertEquals(0L, afterReset)
        assertEquals(0, count)

        ring.record(99, 100, 101, 102)
        assertEquals(1L, ring.latestSeq())
        val outXs = IntArray(2)
        val outYs = IntArray(2)
        val outEndXs = IntArray(2)
        val outEndYs = IntArray(2)
        assertEquals(1, ring.copyFrom(0L, outXs, outYs, outEndXs, outEndYs, 2))
        assertEquals(99, outXs[0])
        assertEquals(102, outEndYs[0])
    }
}
