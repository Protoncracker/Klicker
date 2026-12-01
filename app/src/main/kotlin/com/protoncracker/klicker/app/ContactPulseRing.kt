package com.protoncracker.klicker.app

/**
 * Fixed-capacity primitive ring buffer capturing dispatched contact coordinates from [DispatchThread]
 * for off-hot-path visual ripple rendering without heap allocations.
 *
 * Single-writer ([record] from [DispatchThread]) and lock-free reader ([drain], [copyFrom], [latestSeq]).
 */
public class ContactPulseRing {
    private val xs = IntArray(CAPACITY)
    private val ys = IntArray(CAPACITY)
    private val endXs = IntArray(CAPACITY)
    private val endYs = IntArray(CAPACITY)

    @Volatile
    public var writeSeq: Long = 0L
        private set

    @Volatile
    public var enabled: Boolean = true

    /** Returns the current monotonic write sequence number. */
    public fun latestSeq(): Long = writeSeq

    /** Records a single contact's start and end coordinates; no-op when [enabled] is false. */
    public fun record(x: Int, y: Int, endX: Int, endY: Int) {
        if (!enabled) return
        val seq = writeSeq
        val idx = (seq and MASK).toInt()
        xs[idx] = x
        ys[idx] = y
        endXs[idx] = endX
        endYs[idx] = endY
        writeSeq = seq + 1L
    }

    /**
     * Drains pulses starting at [fromSeq] up to the latest sequence, clamping to the last [CAPACITY]
     * entries on overflow. Returns the latest sequence observed.
     */
    public fun drain(
        fromSeq: Long,
        onPulse: (x: Int, y: Int, endX: Int, endY: Int) -> Unit,
    ): Long {
        val latest = writeSeq
        if (fromSeq >= latest) return latest
        var seq = if (fromSeq < 0L) 0L else fromSeq
        val minSeq = latest - CAPACITY.toLong()
        if (seq < minSeq) {
            seq = minSeq
        }
        while (seq < latest) {
            val idx = (seq and MASK).toInt()
            onPulse(xs[idx], ys[idx], endXs[idx], endYs[idx])
            seq++
        }
        return latest
    }

    /**
     * Zero-allocation batch copy of pulses starting at [fromSeq] into caller-provided primitive arrays.
     * Clamps [fromSeq] to `latestSeq() - CAPACITY` on ring wrap-around. Returns the number of entries copied.
     */
    public fun copyFrom(
        fromSeq: Long,
        outXs: IntArray,
        outYs: IntArray,
        outEndXs: IntArray,
        outEndYs: IntArray,
        maxOut: Int,
    ): Int {
        val cap = minOf(maxOut, outXs.size, outYs.size, outEndXs.size, outEndYs.size)
        if (cap <= 0) return 0
        val latest = writeSeq
        if (fromSeq >= latest) return 0
        var seq = if (fromSeq < 0L) 0L else fromSeq
        val minSeq = latest - CAPACITY.toLong()
        if (seq < minSeq) {
            seq = minSeq
        }
        val available = (latest - seq).toInt()
        val count = if (available < cap) available else cap
        for (i in 0 until count) {
            val idx = ((seq + i.toLong()) and MASK).toInt()
            outXs[i] = xs[idx]
            outYs[i] = ys[idx]
            outEndXs[i] = endXs[idx]
            outEndYs[i] = endYs[idx]
        }
        return count
    }

    /** Resets the ring sequence cursor to 0 without allocating. */
    public fun reset() {
        writeSeq = 0L
    }

    public companion object {
        public const val CAPACITY: Int = 64
        public const val MASK: Long = (CAPACITY - 1).toLong()
    }
}
