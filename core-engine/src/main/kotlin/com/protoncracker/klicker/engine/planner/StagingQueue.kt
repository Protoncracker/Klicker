package com.protoncracker.klicker.engine.planner

import com.protoncracker.klicker.engine.BatchPackResult
import com.protoncracker.klicker.engine.BatchPacker
import com.protoncracker.klicker.engine.Plan
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ContactBuffer
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig

internal fun modeMismatchOrNull(config: RunConfig, expected: ClickMode): Result<Plan, McError>? =
    if (config.mode != expected) Result.Err(ErrConfig.ModeMismatch(config.mode)) else null

internal inline fun <T> enginePlanResult(block: () -> Result<T, McError>): Result<T, McError> =
    try {
        block()
    } catch (_: OutOfMemoryError) {
        Result.Err(McError.AllocationFailed)
    }

internal class StagingQueue private constructor(
    val capacity: Int,
    private val capabilities: Capabilities,
    private val buffer: ContactBuffer,
    private val packer: BatchPacker,
) {
    private val xs = IntArray(capacity)
    private val ys = IntArray(capacity)
    private val endXs = IntArray(capacity)
    private val endYs = IntArray(capacity)
    private val offsets = LongArray(capacity)
    private val durations = LongArray(capacity)
    private val ids = IntArray(capacity)
    private val continues = BooleanArray(capacity)
    private val seqs = LongArray(capacity)
    private var nextSeq: Long = 0L

    var size: Int = 0
        private set

    fun push(
        x: Int,
        y: Int,
        endX: Int,
        endY: Int,
        startOffsetNanos: Long,
        durationNanos: Long,
        contactId: Int,
        continuesFlag: Boolean,
    ) {
        val idx = size
        xs[idx] = x
        ys[idx] = y
        endXs[idx] = endX
        endYs[idx] = endY
        offsets[idx] = startOffsetNanos
        durations[idx] = durationNanos
        ids[idx] = contactId
        continues[idx] = continuesFlag
        seqs[idx] = nextSeq++
        size = idx + 1
    }

    fun packInto(output: BatchBuffer): Result<BatchPackResult, McError> {
        if (size > 1) sortByOffset()
        val clr = buffer.clear()
        if (clr is Result.Err) return clr
        for (i in 0 until size) {
            val app = buffer.append(
                xs[i],
                ys[i],
                endXs[i],
                endYs[i],
                offsets[i],
                durations[i],
                ids[i],
                continues[i],
            )
            if (app is Result.Err) return app
        }
        val packRes = packer.packFrom(buffer, 0, capabilities, output)
        val consumed = when (packRes) {
            is Result.Err -> return packRes
            is Result.Ok -> packRes.value.consumedCount
        }
        consumeFirst(consumed)
        return packRes
    }

    private fun consumeFirst(count: Int) {
        val remaining = size - count
        if (remaining > 0 && count > 0) {
            System.arraycopy(xs, count, xs, 0, remaining)
            System.arraycopy(ys, count, ys, 0, remaining)
            System.arraycopy(endXs, count, endXs, 0, remaining)
            System.arraycopy(endYs, count, endYs, 0, remaining)
            System.arraycopy(offsets, count, offsets, 0, remaining)
            System.arraycopy(durations, count, durations, 0, remaining)
            System.arraycopy(ids, count, ids, 0, remaining)
            System.arraycopy(continues, count, continues, 0, remaining)
            System.arraycopy(seqs, count, seqs, 0, remaining)
        }
        size = remaining
    }

    private fun sortByOffset() {
        for (g in SHELL_GAPS.indices) {
            val gap = SHELL_GAPS[g]
            if (gap >= size) continue
            for (i in gap until size) {
                val tx = xs[i]
                val ty = ys[i]
                val tex = endXs[i]
                val tey = endYs[i]
                val toff = offsets[i]
                val tdur = durations[i]
                val tid = ids[i]
                val tcont = continues[i]
                val tseq = seqs[i]
                var j = i
                while (j >= gap) {
                    val prevIdx = j - gap
                    val poff = offsets[prevIdx]
                    val pseq = seqs[prevIdx]
                    if (poff < toff || (poff == toff && pseq < tseq)) break
                    xs[j] = xs[prevIdx]
                    ys[j] = ys[prevIdx]
                    endXs[j] = endXs[prevIdx]
                    endYs[j] = endYs[prevIdx]
                    offsets[j] = poff
                    durations[j] = durations[prevIdx]
                    ids[j] = ids[prevIdx]
                    continues[j] = continues[prevIdx]
                    seqs[j] = pseq
                    j -= gap
                }
                xs[j] = tx
                ys[j] = ty
                endXs[j] = tex
                endYs[j] = tey
                offsets[j] = toff
                durations[j] = tdur
                ids[j] = tid
                continues[j] = tcont
                seqs[j] = tseq
            }
        }
    }

    companion object {
        private val SHELL_GAPS = intArrayOf(1750, 701, 301, 132, 57, 23, 10, 4, 1)

        fun create(capacity: Int, capabilities: Capabilities): Result<StagingQueue, McError> {
            val clamped = minOf(capacity, ContactBuffer.MAX_CAPACITY)
            val buffer = when (val res = ContactBuffer.create(clamped)) {
                is Result.Err -> return res
                is Result.Ok -> res.value
            }
            val packer = when (val res = BatchPacker.create(clamped)) {
                is Result.Err -> return res
                is Result.Ok -> res.value
            }
            return try {
                Result.Ok(StagingQueue(clamped, capabilities, buffer, packer))
            } catch (_: OutOfMemoryError) {
                Result.Err(McError.AllocationFailed)
            }
        }
    }
}
