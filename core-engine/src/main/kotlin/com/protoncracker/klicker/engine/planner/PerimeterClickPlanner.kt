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
import com.protoncracker.klicker.model.Region
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.Validated

/** ModePlanner for ClickMode.PerimeterClick. */
public object PerimeterClickPlanner : ModePlanner {
    /** Builds an unbounded lazy Plan stepping clockwise along config.region's perimeter.
     * Inputs: validated RunConfig (mode == PerimeterClick), Capabilities, Screen, RandomSource.
     * Returns: Result.Ok(Plan) or ModeMismatch / AllocationFailed.
     * Errors: ModeMismatch if config.value.mode != PerimeterClick.
     * Side effects: none. Invariants: zero allocation per batch; wraps modulo 2*(w+h).
     * Ownership/lifetime: caller owns returned Plan. */
    override fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError> = enginePlanResult {
        val raw = config.value
        val mismatch = modeMismatchOrNull(raw, ClickMode.PerimeterClick)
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

        val maxCycles = if (raw.repeatCount <= 0) -1L else raw.repeatCount.toLong()
        val emitter = PerimeterClickEmitter(
            region = raw.region!!,
            stepPx = raw.perimeterStepPx,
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
        Result.Ok(Plan(ClickMode.PerimeterClick, false, null, screen, emitter))
    }

    private class PerimeterClickEmitter(
        private val region: Region,
        stepPx: Long,
        private val periodNanos: Long,
        private val durationNanos: Long,
        private val maxCycles: Long,
        private val humanizerConfig: HumanizerConfig,
        private val capabilities: Capabilities,
        private val screen: Screen,
        private val random: RandomSource,
        private val scheduler: Scheduler,
        private val humanizer: Humanizer,
        private val staging: StagingQueue,
    ) : PlanEmitter() {
        private val width: Long = region.widthPx
        private val height: Long = region.heightPx
        private val perimeter: Long = 2L * (width + height)
        private val stepMod: Long = stepPx % perimeter
        private var arcOffset: Long = 0L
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
                val s = arcOffset
                val px: Int
                val py: Int
                if (s < width) {
                    px = (region.left.toLong() + s).toInt()
                    py = region.top
                } else if (s < width + height) {
                    px = region.right
                    py = (region.top.toLong() + (s - width)).toInt()
                } else if (s < 2L * width + height) {
                    px = (region.right.toLong() - (s - width - height)).toInt()
                    py = region.bottom
                } else {
                    px = region.left
                    py = (region.bottom.toLong() - (s - 2L * width - height)).toInt()
                }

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
                arcOffset = (arcOffset + stepMod) % perimeter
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
