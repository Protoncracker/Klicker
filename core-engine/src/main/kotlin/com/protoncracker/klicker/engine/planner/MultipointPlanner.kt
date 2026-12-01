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

/** ModePlanner for ClickMode.Multipoint. */
public object MultipointPlanner : ModePlanner {
    /** Builds an unbounded lazy Plan merging per-point periods and phases in ascending deadline order.
     * Inputs: validated RunConfig (mode == Multipoint), Capabilities, Screen, RandomSource.
     * Returns: Result.Ok(Plan) or ModeMismatch / AllocationFailed.
     * Errors: ModeMismatch if config.value.mode != Multipoint.
     * Side effects: none. Invariants: zero allocation per batch; merged order is ascending by deadline.
     * Ownership/lifetime: caller owns returned Plan. */
    override fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError> = enginePlanResult {
        val raw = config.value
        val mismatch = modeMismatchOrNull(raw, ClickMode.Multipoint)
        if (mismatch != null) return@enginePlanResult mismatch

        val scheduler = when (val r = Scheduler.create()) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }
        val humanizer = when (val r = Humanizer.create()) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }
        val staging = when (val r = StagingQueue.create(capabilities.maxConcurrentContacts, capabilities)) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }

        val count = raw.points.size
        val xs = IntArray(count)
        val ys = IntArray(count)
        val periods = LongArray(count)
        val phases = LongArray(count)
        val deadlines = LongArray(count)
        val indices = LongArray(count)
        for (i in 0 until count) {
            xs[i] = raw.points[i].x
            ys[i] = raw.points[i].y
            periods[i] = if (raw.pointPeriodsNanos.isEmpty()) raw.periodNanos else raw.pointPeriodsNanos[i]
            val phase = if (raw.pointPhasesNanos.isEmpty()) 0L else raw.pointPhasesNanos[i]
            phases[i] = phase
            deadlines[i] = phase
            indices[i] = 0L
        }

        val maxCycles = if (raw.repeatCount <= 0) -1L else raw.repeatCount.toLong()
        val emitter = MultipointEmitter(
            count = count,
            xs = xs,
            ys = ys,
            periods = periods,
            phases = phases,
            deadlines = deadlines,
            indices = indices,
            maxCycles = maxCycles,
            durationNanos = raw.contactDurationNanos,
            humanizerConfig = raw.humanizer,
            capabilities = capabilities,
            screen = screen,
            random = random,
            scheduler = scheduler,
            humanizer = humanizer,
            staging = staging,
        )
        Result.Ok(Plan(ClickMode.Multipoint, false, null, screen, emitter))
    }

    private class MultipointEmitter(
        private val count: Int,
        private val xs: IntArray,
        private val ys: IntArray,
        private val periods: LongArray,
        private val phases: LongArray,
        private val deadlines: LongArray,
        private val indices: LongArray,
        private val maxCycles: Long,
        private val durationNanos: Long,
        private val humanizerConfig: HumanizerConfig,
        private val capabilities: Capabilities,
        private val screen: Screen,
        private val random: RandomSource,
        private val scheduler: Scheduler,
        private val humanizer: Humanizer,
        private val staging: StagingQueue,
    ) : PlanEmitter() {
        private val scratch = PlannedContact()

        private fun hasRemaining(): Boolean {
            if (maxCycles < 0L) return true
            for (i in 0 until count) {
                if (indices[i] < maxCycles) return true
            }
            return false
        }

        override fun emitNext(
            output: BatchBuffer,
            step: PlanStep,
            stepOk: Result<PlanStep, McError>,
        ): Result<PlanStep, McError> {
            if (!hasRemaining() && staging.size == 0) {
                val clr = output.clear()
                if (clr is Result.Err) return clr
                step.set(output, false, 0)
                return stepOk
            }

            val target = minOf(staging.capacity, capabilities.maxConcurrentContacts, output.capacity)
            while (staging.size < target) {
                var best = -1
                var bestDeadline = Long.MAX_VALUE
                for (i in 0 until count) {
                    if (maxCycles >= 0L && indices[i] >= maxCycles) continue
                    val d = deadlines[i]
                    if (best < 0 || d < bestDeadline) {
                        bestDeadline = d
                        best = i
                    }
                }
                if (best < 0) break

                scratch.x = xs[best]
                scratch.y = ys[best]
                scratch.endX = xs[best]
                scratch.endY = ys[best]
                scratch.startOffsetNanos = bestDeadline
                scratch.durationNanos = durationNanos
                scratch.contactId = best
                scratch.continues = false

                val h = when (val humRes = humanizer.apply(scratch, humanizerConfig, screen, periods[best], random)) {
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

                val nextIdx = indices[best] + 1L
                indices[best] = nextIdx
                if (maxCycles < 0L || nextIdx < maxCycles) {
                    deadlines[best] = when (val dlRes = scheduler.nextDeadline(phases[best], nextIdx, periods[best])) {
                        is Result.Err -> return dlRes
                        is Result.Ok -> dlRes.value.value
                    }
                }
            }

            val packRes = staging.packInto(output)
            if (packRes is Result.Err) return packRes
            val hasMore = hasRemaining() || staging.size > 0
            step.set(output, hasMore, output.size)
            return stepOk
        }
    }
}
