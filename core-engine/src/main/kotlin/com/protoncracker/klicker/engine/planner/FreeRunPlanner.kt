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
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.Validated

/** ModePlanner for ClickMode.FreeRun. */
public object FreeRunPlanner : ModePlanner {
    /** Builds an unbounded lazy Plan for FreeRun single-point periodic tapping.
     * Inputs: validated RunConfig (mode == FreeRun), Capabilities, Screen, RandomSource.
     * Returns: Result.Ok(Plan) or ModeMismatch / AllocationFailed.
     * Errors: ModeMismatch if config.value.mode != FreeRun.
     * Side effects: none. Invariants: zero allocation per batch; deadlines equal index * period when unhumanized.
     * Ownership/lifetime: caller owns returned Plan. */
    override fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError> = enginePlanResult {
        val raw = config.value
        val mismatch = modeMismatchOrNull(raw, ClickMode.FreeRun)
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

        val point = raw.points[0]
        val maxCycles = if (raw.repeatCount <= 0) -1L else raw.repeatCount.toLong()
        val emitter = FreeRunEmitter(
            px = point.x,
            py = point.y,
            periodNanos = raw.periodNanos,
            durationNanos = raw.contactDurationNanos,
            maxCycles = maxCycles,
            humanizerConfig = raw.humanizer,
            capabilities = capabilities,
            screen = screen,
            random = random,
            scheduler = scheduler,
            humanizer = humanizer,
            staging = staging,
        )
        Result.Ok(Plan(ClickMode.FreeRun, false, null, screen, emitter))
    }

    private class FreeRunEmitter(
        private val px: Int,
        private val py: Int,
        private val periodNanos: Long,
        private val durationNanos: Long,
        private val maxCycles: Long,
        private val humanizerConfig: com.protoncracker.klicker.model.HumanizerConfig,
        private val capabilities: Capabilities,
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

            val target = minOf(staging.capacity, capabilities.maxConcurrentContacts, output.capacity)
            while (staging.size < target && (maxCycles < 0L || index < maxCycles)) {
                val deadline = when (val dlRes = scheduler.nextDeadline(0L, index, periodNanos)) {
                    is Result.Err -> return dlRes
                    is Result.Ok -> dlRes.value.value
                }

                scratch.x = px
                scratch.y = py
                scratch.endX = px
                scratch.endY = py
                scratch.startOffsetNanos = deadline
                scratch.durationNanos = durationNanos
                scratch.contactId = 0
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
