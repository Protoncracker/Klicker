package com.protoncracker.klicker.engine.planner

import com.protoncracker.klicker.engine.Humanizer
import com.protoncracker.klicker.engine.ModePlanner
import com.protoncracker.klicker.engine.Plan
import com.protoncracker.klicker.engine.PlanEmitter
import com.protoncracker.klicker.engine.PlanStep
import com.protoncracker.klicker.engine.RandomSource
import com.protoncracker.klicker.engine.Scheduler
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.Validated

/** ModePlanner for ClickMode.Synchronous. */
public object SynchronousPlanner : ModePlanner {
    /** Builds an unbounded lazy Plan emitting all points simultaneously on one shared schedule.
     * Inputs: validated RunConfig (mode == Synchronous), Capabilities, Screen, RandomSource.
     * Returns: Result.Ok(Plan) or ModeMismatch / AllocationFailed.
     * Errors: ModeMismatch if config.value.mode != Synchronous.
     * Side effects: none. Invariants: zero allocation per batch; all points share one deadline per wave.
     * Ownership/lifetime: caller owns returned Plan. */
    override fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError> = enginePlanResult {
        val raw = config.value
        val mismatch = modeMismatchOrNull(raw, ClickMode.Synchronous)
        if (mismatch != null) return@enginePlanResult mismatch

        val scheduler = when (val r = Scheduler.create()) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }
        val humanizer = when (val r = Humanizer.create()) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }
        val count = raw.points.size
        val staging = when (val r = StagingQueue.create(count, capabilities)) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }

        val xs = IntArray(count)
        val ys = IntArray(count)
        for (i in 0 until count) {
            xs[i] = raw.points[i].x
            ys[i] = raw.points[i].y
        }

        val maxCycles = if (raw.repeatCount <= 0) -1L else raw.repeatCount.toLong()
        val emitter = SynchronousEmitter(
            count = count,
            xs = xs,
            ys = ys,
            periodNanos = raw.periodNanos,
            durationNanos = raw.contactDurationNanos,
            maxCycles = maxCycles,
            humanizerConfig = raw.humanizer,
            screen = screen,
            random = random,
            scheduler = scheduler,
            humanizer = humanizer,
            staging = staging,
        )
        Result.Ok(Plan(ClickMode.Synchronous, false, null, screen, emitter))
    }

    private class SynchronousEmitter(
        private val count: Int,
        private val xs: IntArray,
        private val ys: IntArray,
        private val periodNanos: Long,
        private val durationNanos: Long,
        private val maxCycles: Long,
        private val humanizerConfig: HumanizerConfig,
        private val screen: Screen,
        private val random: RandomSource,
        private val scheduler: Scheduler,
        private val humanizer: Humanizer,
        private val staging: StagingQueue,
    ) : PlanEmitter() {
        private var index: Long = 0L
        private val scratch = PlannedContact()

        override fun emitNext(
            output: BatchBuffer,
            step: PlanStep,
            stepOk: Result<PlanStep, McError>,
        ): Result<PlanStep, McError> {
            val hasMoreToGenerate = maxCycles < 0L || index < maxCycles
            if (!hasMoreToGenerate && staging.size == 0) {
                val clr = output.clear()
                if (clr is Result.Err) return clr
                step.set(output, false, 0)
                return stepOk
            }

            if (staging.size == 0 && (maxCycles < 0L || index < maxCycles)) {
                val deadline = when (val dlRes = scheduler.nextDeadline(0L, index, periodNanos)) {
                    is Result.Err -> return dlRes
                    is Result.Ok -> dlRes.value.value
                }

                for (i in 0 until count) {
                    scratch.x = xs[i]
                    scratch.y = ys[i]
                    scratch.endX = xs[i]
                    scratch.endY = ys[i]
                    scratch.startOffsetNanos = deadline
                    scratch.durationNanos = durationNanos
                    scratch.contactId = i
                    scratch.continues = false

                    val h = when (val humRes = humanizer.apply(scratch, humanizerConfig, screen, periodNanos, random)) {
                        is Result.Err -> return humRes
                        is Result.Ok -> humRes.value
                    }

                    staging.push(
                        h.x,
                        h.y,
                        h.endX,
                        h.endY,
                        h.startOffsetNanos,
                        h.durationNanos,
                        h.contactId,
                        h.continues,
                    )
                }
                index++
            }

            val packRes = staging.packInto(output)
            if (packRes is Result.Err) return packRes
            val hasMore = (maxCycles < 0L || index < maxCycles) || staging.size > 0
            step.set(output, hasMore, output.size)
            return stepOk
        }
    }
}
