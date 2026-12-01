package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result

/** Borrowed draw; copy a primitive before the next call to its owning RandomSource. */
public class RandomDraw internal constructor() {
    public var longValue: Long = 0
        internal set
    public val intValue: Int get() = longValue.toInt()
}

/** Confined to its owning run thread. Sequence is stable across JVMs/toolchain versions. */
public class RandomSource private constructor(seed: Long) {
    private var state = nonzero(seed)
    private val draw = RandomDraw()
    private val drawn: Result<RandomDraw, McError> = Result.Ok(draw)
    private val invalidRange: Result<RandomDraw, McError> = Result.Err(ErrConfig.OutOfBounds(ConfigField.Deviation, -1, Int.MAX_VALUE.toLong()))
    private val reseeded: Result<Unit, McError> = Result.Ok(Unit)

    /** Replaces the state, remapping zero. O(1), allocation-free; always succeeds.
     * Mutates this source only; no ownership changes and no error is possible. */
    public fun reseed(seed: Long): Result<Unit, McError> {
        state = nonzero(seed)
        return reseeded
    }

    /** Returns the next signed 64-bit draw. O(1), zero allocation; no errors.
     * Advances state and borrows one holder until this source's next draw. */
    public fun nextLong(): Result<RandomDraw, McError> {
        draw.longValue = step()
        return drawn
    }

    /** Inclusive unbiased range, including the entire Int domain. Malformed ranges
     * return cached OutOfBounds without advancing state. Expected O(1) rejection
     * sampling, acceptance probability >=1/2; zero allocation and borrowed output. */
    public fun nextIntInRange(lo: Int, hi: Int): Result<RandomDraw, McError> {
        if (lo > hi) return invalidRange
        val width = hi.toLong() - lo.toLong() + 1
        val limit = DOMAIN - DOMAIN % width
        var value: Long
        do { value = step() ushr 32 } while (value >= limit)
        draw.longValue = lo.toLong() + value % width
        return drawn
    }

    /** Inclusive symmetric integer draw for nonnegative bound; negative bound
     * returns cached OutOfBounds without advancing. Shares range complexity,
     * allocation budget, side effects and borrowed lifetime above. */
    public fun nextSymmetric(bound: Int): Result<RandomDraw, McError> {
        if (bound < 0) return invalidRange
        return nextIntInRange(-bound, bound)
    }

    /** Inclusive unbiased 64-bit range, including the entire Long domain. Malformed
     * ranges return cached OutOfBounds without advancing state. Expected O(1) bitmask
     * rejection sampling, acceptance probability >1/2; zero allocation and borrowed output. */
    public fun nextLongInRange(lo: Long, hi: Long): Result<RandomDraw, McError> {
        if (lo > hi) return invalidRange
        val span = hi - lo
        if (span == 0L) {
            draw.longValue = lo
            return drawn
        }
        val mask = -1L ushr java.lang.Long.numberOfLeadingZeros(span)
        var candidate: Long
        do {
            candidate = step() and mask
        } while (java.lang.Long.compareUnsigned(candidate, span) > 0)
        draw.longValue = lo + candidate
        return drawn
    }

    /** Inclusive symmetric 64-bit draw for nonnegative bound; negative bound returns
     * cached OutOfBounds without advancing. Shares range complexity, allocation budget,
     * side effects and borrowed lifetime above. */
    public fun nextSymmetricLong(bound: Long): Result<RandomDraw, McError> {
        if (bound < 0L) return invalidRange
        return nextLongInRange(-bound, bound)
    }

    private fun step(): Long {
        var value = state
        value = value xor (value ushr 12)
        value = value xor (value shl 25)
        value = value xor (value ushr 27)
        state = value
        return value * 2685821657736338717L
    }

    public companion object {
        private const val DOMAIN: Long = 4_294_967_296L
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)
        private fun nonzero(seed: Long): Long = if (seed == 0L) -7046029254386353131L else seed

        /** Allocates one source and its cached result/holder. Any Long seed is legal.
         * Returns AllocationFailed on OOM; O(1), caller owns and confines the source. */
        public fun create(seed: Long): Result<RandomSource, McError> = try {
            Result.Ok(RandomSource(seed))
        } catch (_: OutOfMemoryError) {
            allocationFailure
        }
    }
}
