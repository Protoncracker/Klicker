package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ContactBuffer
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result

/** Borrowed packing step; copy scalar fields before the next packFrom call. */
public class BatchPackResult internal constructor() {
    private var _batch: BatchBuffer? = null
    public val batch: BatchBuffer get() = _batch!!
    public var consumedCount: Int = 0
        internal set
    public var nextIndex: Int = 0
        internal set
    public var hasMore: Boolean = false
        internal set

    internal fun set(batch: BatchBuffer, consumedCount: Int, nextIndex: Int, hasMore: Boolean) {
        _batch = batch
        this.consumedCount = consumedCount
        this.nextIndex = nextIndex
        this.hasMore = hasMore
    }
}

/** Preallocated batch packer confined to its owning dispatch thread. */
public class BatchPacker private constructor(private val maxCapacity: Int) {
    private val sortedIndices = IntArray(maxCapacity)
    private val starts = LongArray(maxCapacity)
    private val ends = LongArray(maxCapacity)
    private val scratch = PlannedContact()
    private val packResult = BatchPackResult()
    private val packedOk: Result<BatchPackResult, McError> = Result.Ok(packResult)

    private var cachedOutput: BatchBuffer? = null
    private var cachedOutputOk: Result<BatchBuffer, McError>? = null

    private val capacityExceeded: Result<Nothing, McError> =
        Result.Err(ErrConfig.OutOfBounds(ConfigField.Capabilities, maxCapacity.toLong(), maxCapacity.toLong()))
    private val invalidStartIndex: Result<Nothing, McError> =
        Result.Err(ErrBackend.Rejected(null, "batch_start_index"))
    private val invalidDuration: Result<Nothing, McError> =
        Result.Err(ErrConfig.OutOfBounds(ConfigField.Duration, 0L, Long.MAX_VALUE))
    private val durationOverrun: Result<Nothing, McError> =
        Result.Err(ErrBackend.Overrun(null, 1))

    /** Packs maximally from sorted index 0 into caller-owned output.
     * Inputs: contacts buffer, probed capabilities, caller-owned output BatchBuffer.
     * Returns: cached Result.Ok(output) or typed error.
     * Errors: OutOfBounds on capacity/duration <= 0; Overrun on duration > maxGestureDurationNanos.
     * Side effects: clears and writes into output; zero heap allocation once output is cached.
     * Invariants: batch contacts are ordered by ascending startOffsetNanos and never exceed limits.
     * Ownership/lifetime: caller retains ownership of both buffers. */
    public fun pack(
        contacts: ContactBuffer,
        capabilities: Capabilities,
        output: BatchBuffer,
    ): Result<BatchBuffer, McError> {
        val result = packFrom(contacts, 0, capabilities, output)
        if (result is Result.Err) return result
        if (cachedOutput !== output) {
            cachedOutput = output
            cachedOutputOk = Result.Ok(output)
        }
        return cachedOutputOk!!
    }

    /** Packs maximally starting at startIndex in start-offset-sorted order into output.
     * Inputs: contacts buffer, startIndex in sorted order, capabilities, caller-owned output.
     * Returns: borrowed BatchPackResult inside cached Result.Ok, or typed error.
     * Errors: OutOfBounds/Overrun/Rejected on invalid index, capacity, duration, or thread ownership.
     * Side effects: clears and populates output; zero heap allocation in steady state.
     * Invariants: maximally fills up to min(maxConcurrentContacts, output.capacity) and maxGestureDurationNanos.
     * Ownership/lifetime: caller owns buffers; BatchPackResult is borrowed until next packFrom call. */
    public fun packFrom(
        contacts: ContactBuffer,
        startIndex: Int,
        capabilities: Capabilities,
        output: BatchBuffer,
    ): Result<BatchPackResult, McError> {
        val n = contacts.size
        if (n > maxCapacity) return capacityExceeded
        val clearRes = output.clear()
        if (clearRes is Result.Err) return clearRes

        if (n == 0) {
            if (startIndex != 0) return invalidStartIndex
            packResult.set(output, 0, 0, false)
            return packedOk
        }
        if (startIndex < 0 || startIndex >= n) return invalidStartIndex

        for (i in 0 until n) {
            val readRes = contacts.read(i, scratch)
            if (readRes is Result.Err) return readRes
            val dur = scratch.durationNanos
            if (dur <= 0L) return invalidDuration
            if (dur > capabilities.maxGestureDurationNanos) return durationOverrun
            val start = scratch.startOffsetNanos
            if (start > Long.MAX_VALUE - dur) return durationOverrun
            starts[i] = start
            ends[i] = start + dur
            sortedIndices[i] = i
        }

        sortIndices(n)

        val maxCount = minOf(capabilities.maxConcurrentContacts, output.capacity)
        val firstIdx = sortedIndices[startIndex]
        val batchStart = starts[firstIdx]
        var batchMaxEnd = ends[firstIdx]

        val firstRead = contacts.read(firstIdx, scratch)
        if (firstRead is Result.Err) return firstRead
        val firstAppend = output.append(
            scratch.x,
            scratch.y,
            scratch.endX,
            scratch.endY,
            scratch.startOffsetNanos,
            scratch.durationNanos,
            scratch.contactId,
            scratch.continues,
        )
        if (firstAppend is Result.Err) return firstAppend

        var cursor = startIndex + 1
        while (cursor < n && output.size < maxCount) {
            val candIdx = sortedIndices[cursor]
            val candEnd = ends[candIdx]
            val newMaxEnd = if (candEnd > batchMaxEnd) candEnd else batchMaxEnd
            val exceeds = if (batchStart < 0L && newMaxEnd > Long.MAX_VALUE + batchStart) {
                true
            } else {
                (newMaxEnd - batchStart) > capabilities.maxGestureDurationNanos
            }
            if (exceeds) break

            val candRead = contacts.read(candIdx, scratch)
            if (candRead is Result.Err) return candRead
            val candAppend = output.append(
                scratch.x,
                scratch.y,
                scratch.endX,
                scratch.endY,
                scratch.startOffsetNanos,
                scratch.durationNanos,
                scratch.contactId,
                scratch.continues,
            )
            if (candAppend is Result.Err) return candAppend
            batchMaxEnd = newMaxEnd
            cursor++
        }

        packResult.set(output, cursor - startIndex, cursor, cursor < n)
        return packedOk
    }

    private fun sortIndices(n: Int) {
        for (g in SHELL_GAPS.indices) {
            val gap = SHELL_GAPS[g]
            if (gap >= n) continue
            for (i in gap until n) {
                val temp = sortedIndices[i]
                val tempStart = starts[temp]
                var j = i
                while (j >= gap) {
                    val prev = sortedIndices[j - gap]
                    val prevStart = starts[prev]
                    if (prevStart < tempStart || (prevStart == tempStart && prev < temp)) break
                    sortedIndices[j] = prev
                    j -= gap
                }
                sortedIndices[j] = temp
            }
        }
    }

    public companion object {
        private val SHELL_GAPS = intArrayOf(1750, 701, 301, 132, 57, 23, 10, 4, 1)
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)

        /** Allocates sorting scratch buffers once up to maxCapacity (1..4096).
         * Inputs: maxCapacity in 1..ContactBuffer.MAX_CAPACITY.
         * Returns: caller-owned BatchPacker, OutOfBounds, or AllocationFailed.
         * Side effects: none. Invariants: O(maxCapacity) allocation once; steady-state packs allocate 0 bytes. */
        public fun create(maxCapacity: Int = ContactBuffer.MAX_CAPACITY): Result<BatchPacker, McError> {
            if (maxCapacity !in 1..ContactBuffer.MAX_CAPACITY) {
                return Result.Err(ErrConfig.OutOfBounds(ConfigField.Capabilities, maxCapacity.toLong(), ContactBuffer.MAX_CAPACITY.toLong()))
            }
            return try {
                Result.Ok(BatchPacker(maxCapacity))
            } catch (_: OutOfMemoryError) {
                allocationFailure
            }
        }
    }
}
