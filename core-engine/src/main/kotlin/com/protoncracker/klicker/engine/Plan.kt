package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen

/** Borrowed plan emission step; copy scalars and read batch before the next nextBatch call. */
public class PlanStep internal constructor() {
    private var _batch: BatchBuffer? = null
    public val batch: BatchBuffer get() = _batch!!
    public var hasMore: Boolean = false
        internal set
    public var contactCount: Int = 0
        internal set

    internal fun set(batch: BatchBuffer, hasMore: Boolean, contactCount: Int) {
        _batch = batch
        this.hasMore = hasMore
        this.contactCount = contactCount
    }
}

internal abstract class PlanEmitter {
    abstract fun emitNext(
        output: BatchBuffer,
        step: PlanStep,
        stepOk: Result<PlanStep, McError>,
    ): Result<PlanStep, McError>
}

/** Lazy batch sequence confined to one dispatch thread; holds no external OS resource. */
public class Plan internal constructor(
    public val mode: ClickMode,
    public val rescaleApplied: Boolean,
    public val sourceScreen: Screen?,
    public val targetScreen: Screen,
    private val emitter: PlanEmitter,
) {
    private val step = PlanStep()
    private val stepOk: Result<PlanStep, McError> = Result.Ok(step)

    /** Populates caller-owned output with the next maximal batch.
     * Inputs: caller-owned BatchBuffer of capacity >= 1.
     * Returns: borrowed PlanStep inside cached Result.Ok, or typed McError.
     * Errors: OutOfBounds/Overrun/Rejected on arithmetic overflow or buffer ownership mismatch.
     * Side effects: advances internal plan cursor and owned RandomSource as needed.
     * Invariants: zero heap allocation on every call after plan creation.
     * Ownership/lifetime: caller retains ownership of output; PlanStep is borrowed until next call. */
    public fun nextBatch(output: BatchBuffer): Result<PlanStep, McError> =
        emitter.emitNext(output, step, stepOk)
}
