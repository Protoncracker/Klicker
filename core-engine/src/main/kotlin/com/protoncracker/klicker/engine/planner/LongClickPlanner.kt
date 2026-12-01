package com.protoncracker.klicker.engine.planner

import com.protoncracker.klicker.engine.Humanizer
import com.protoncracker.klicker.engine.ModePlanner
import com.protoncracker.klicker.engine.Plan
import com.protoncracker.klicker.engine.PlanEmitter
import com.protoncracker.klicker.engine.PlanStep
import com.protoncracker.klicker.engine.RandomSource
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.Validated

/** ModePlanner for ClickMode.LongClick. */
public object LongClickPlanner : ModePlanner {
    /** Builds a finite lazy Plan holding one contact across maxGestureDurationNanos boundaries.
     * Inputs: validated RunConfig (mode == LongClick), Capabilities, Screen, RandomSource.
     * Returns: Result.Ok(Plan) or ModeMismatch / AllocationFailed.
     * Errors: ModeMismatch if config.value.mode != LongClick.
     * Side effects: none. Invariants: zero allocation per batch; contiguous segments, single terminal segment.
     * Ownership/lifetime: caller owns returned Plan. */
    override fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError> = enginePlanResult {
        val raw = config.value
        val mismatch = modeMismatchOrNull(raw, ClickMode.LongClick)
        if (mismatch != null) return@enginePlanResult mismatch

        val humanizer = when (val r = Humanizer.create()) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }
        val staging = when (val r = StagingQueue.create(1, capabilities)) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }

        val point = raw.points[0]
        val maxCycles = when {
            raw.repeatCount == 0 -> 1L
            raw.repeatCount < 0 -> -1L
            else -> raw.repeatCount.toLong()
        }
        val emitter = LongClickEmitter(
            px = point.x,
            py = point.y,
            totalDurationNanos = raw.contactDurationNanos,
            periodNanos = raw.periodNanos,
            minDur = capabilities.minContactDurationNanos,
            maxDur = capabilities.maxGestureDurationNanos,
            maxCycles = maxCycles,
            humanizerConfig = raw.humanizer,
            screen = screen,
            random = random,
            humanizer = humanizer,
            staging = staging,
        )
        Result.Ok(Plan(ClickMode.LongClick, false, null, screen, emitter))
    }

    private class LongClickEmitter(
        private val px: Int,
        private val py: Int,
        private val totalDurationNanos: Long,
        private val periodNanos: Long,
        private val minDur: Long,
        private val maxDur: Long,
        private val maxCycles: Long,
        private val humanizerConfig: HumanizerConfig,
        private val screen: Screen,
        private val random: RandomSource,
        private val humanizer: Humanizer,
        private val staging: StagingQueue,
    ) : PlanEmitter() {
        private var remaining: Long = totalDurationNanos
        private var cyclesDone: Long = 0L
        private var cycleBaseOffset: Long = 0L
        private var started: Boolean = false
        private var heldX: Int = px
        private var heldY: Int = py
        private var nextOffset: Long = 0L
        private val scratch = PlannedContact()
        private val overflowError: Result<PlanStep, McError> =
            Result.Err(ErrConfig.OutOfBounds(ConfigField.Duration, Long.MAX_VALUE, Long.MAX_VALUE))

        override fun emitNext(
            output: BatchBuffer,
            step: PlanStep,
            stepOk: Result<PlanStep, McError>,
        ): Result<PlanStep, McError> {
            val hasMoreToGenerate = remaining > 0L || maxCycles < 0L || cyclesDone + 1L < maxCycles
            if (!hasMoreToGenerate && staging.size == 0) {
                val clr = output.clear()
                if (clr is Result.Err) return clr
                step.set(output, false, 0)
                return stepOk
            }

            if (staging.size == 0 && remaining <= 0L && (maxCycles < 0L || cyclesDone + 1L < maxCycles)) {
                cyclesDone++
                remaining = totalDurationNanos
                started = false
                if (nextOffset > Long.MAX_VALUE - periodNanos) return overflowError
                cycleBaseOffset = nextOffset + periodNanos
            }

            if (staging.size == 0 && remaining > 0L) {
                val segDur = if (remaining <= maxDur) {
                    remaining
                } else if (remaining - maxDur >= minDur) {
                    maxDur
                } else if (remaining >= 2L * minDur) {
                    remaining / 2L
                } else {
                    maxDur
                }
                val continues = remaining > segDur

                if (!started) {
                    scratch.x = px
                    scratch.y = py
                    scratch.endX = px
                    scratch.endY = py
                    scratch.startOffsetNanos = cycleBaseOffset
                    scratch.durationNanos = segDur
                    scratch.contactId = 0
                    scratch.continues = continues

                    val h = when (val humRes = humanizer.apply(scratch, humanizerConfig, screen, periodNanos, random)) {
                        is Result.Err -> return humRes
                        is Result.Ok -> humRes.value
                    }
                    heldX = h.x
                    heldY = h.y
                    nextOffset = h.startOffsetNanos
                    started = true
                }

                if (nextOffset > Long.MAX_VALUE - segDur) return overflowError
                staging.push(
                    heldX,
                    heldY,
                    heldX,
                    heldY,
                    nextOffset,
                    segDur,
                    0,
                    continues,
                )
                nextOffset += segDur
                remaining -= segDur
            }

            val packRes = staging.packInto(output)
            if (packRes is Result.Err) return packRes
            val hasMore = remaining > 0L || (maxCycles < 0L || cyclesDone + 1L < maxCycles) || staging.size > 0
            step.set(output, hasMore, output.size)
            return stepOk
        }
    }
}
