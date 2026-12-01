package com.protoncracker.klicker.engine.planner

import com.protoncracker.klicker.engine.Humanizer
import com.protoncracker.klicker.engine.ModePlanner
import com.protoncracker.klicker.engine.Plan
import com.protoncracker.klicker.engine.PlanEmitter
import com.protoncracker.klicker.engine.PlanStep
import com.protoncracker.klicker.engine.RandomSource
import com.protoncracker.klicker.engine.StepTargetResolver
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
import com.protoncracker.klicker.model.UiTargetSignature
import com.protoncracker.klicker.model.Validated

/** ModePlanner for ClickMode.Steps, supporting manual coordinates and Smart Steps target resolution. */
public object StepsPlanner : ModePlanner {
    override fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError> = plan(config, capabilities, screen, random, stepResolver = null)

    public fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
        stepResolver: StepTargetResolver?,
    ): Result<Plan, McError> = enginePlanResult {
        val raw = config.value
        val mismatch = modeMismatchOrNull(raw, ClickMode.Steps)
        if (mismatch != null) return@enginePlanResult mismatch

        val steps = raw.steps
        val count = steps.size
        val xs = IntArray(count)
        val ys = IntArray(count)
        val waits = LongArray(count)
        val holds = LongArray(count)
        val targets = arrayOfNulls<UiTargetSignature>(count)

        for (i in 0 until count) {
            val s = steps[i]
            xs[i] = s.x
            ys[i] = s.y
            waits[i] = s.waitBeforeNanos
            holds[i] = s.holdDurationNanos
            targets[i] = s.smartTarget
        }

        val humanizer = when (val r = Humanizer.create()) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }
        val stagingCap = if (raw.smartStepsEnabled && stepResolver != null) 1 else minOf(count, capabilities.maxConcurrentContacts)
        val staging = when (val r = StagingQueue.create(stagingCap, capabilities)) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }

        val maxCycles = when {
            raw.repeatCount == 0 -> 1L
            raw.repeatCount < 0 -> -1L
            else -> raw.repeatCount.toLong()
        }

        val emitter = StepsEmitter(
            count = count,
            xs = xs,
            ys = ys,
            waits = waits,
            holds = holds,
            targets = targets,
            smartStepsEnabled = raw.smartStepsEnabled,
            stepResolver = stepResolver,
            maxCycles = maxCycles,
            periodNanos = raw.periodNanos,
            humanizerConfig = raw.humanizer,
            capabilities = capabilities,
            screen = screen,
            random = random,
            humanizer = humanizer,
            staging = staging,
        )
        Result.Ok(Plan(ClickMode.Steps, false, null, screen, emitter))
    }

    private class StepsEmitter(
        private val count: Int,
        private val xs: IntArray,
        private val ys: IntArray,
        private val waits: LongArray,
        private val holds: LongArray,
        private val targets: Array<UiTargetSignature?>,
        private val smartStepsEnabled: Boolean,
        private val stepResolver: StepTargetResolver?,
        private val maxCycles: Long,
        private val periodNanos: Long,
        private val humanizerConfig: HumanizerConfig,
        private val capabilities: Capabilities,
        private val screen: Screen,
        private val random: RandomSource,
        private val humanizer: Humanizer,
        private val staging: StagingQueue,
    ) : PlanEmitter() {
        private var cursor: Int = 0
        private var cyclesDone: Long = 0L
        private var nextOffset: Long = 0L
        private val scratch = PlannedContact()
        private val overflowError: Result<PlanStep, McError> =
            Result.Err(ErrConfig.OutOfBounds(ConfigField.Duration, Long.MAX_VALUE, Long.MAX_VALUE))

        override fun emitNext(
            output: BatchBuffer,
            step: PlanStep,
            stepOk: Result<PlanStep, McError>,
        ): Result<PlanStep, McError> {
            val hasMoreToGenerate = maxCycles < 0L || cyclesDone < maxCycles
            if (!hasMoreToGenerate && staging.size == 0) {
                val clr = output.clear()
                if (clr is Result.Err) return clr
                step.set(output, false, 0)
                return stepOk
            }

            val smartMode = smartStepsEnabled && stepResolver != null
            val target = if (smartMode) {
                1
            } else {
                minOf(staging.capacity, capabilities.maxConcurrentContacts, output.capacity)
            }

            while (staging.size < target && (maxCycles < 0L || cyclesDone < maxCycles)) {
                val wait = waits[cursor]
                val hold = holds[cursor]
                if (nextOffset > Long.MAX_VALUE - wait) return overflowError
                val startOffset = nextOffset + wait
                if (startOffset > Long.MAX_VALUE - hold) return overflowError
                nextOffset = startOffset + hold

                var resolvedX = xs[cursor]
                var resolvedY = ys[cursor]
                if (smartMode) {
                    val sig = targets[cursor]
                    if (sig != null) {
                        val packed = stepResolver.resolve(sig, resolvedX, resolvedY)
                        if (packed != StepTargetResolver.NO_MATCH) {
                            val rx = StepTargetResolver.unpackX(packed)
                            val ry = StepTargetResolver.unpackY(packed)
                            if (rx in 0 until screen.width && ry in 0 until screen.height) {
                                resolvedX = rx
                                resolvedY = ry
                            }
                        }
                    }
                }

                scratch.x = resolvedX
                scratch.y = resolvedY
                scratch.endX = resolvedX
                scratch.endY = resolvedY
                scratch.startOffsetNanos = startOffset
                scratch.durationNanos = hold
                scratch.contactId = cursor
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

                cursor++
                if (cursor >= count) {
                    cursor = 0
                    cyclesDone++
                }
            }

            val packRes = staging.packInto(output)
            if (packRes is Result.Err) return packRes
            val hasMore = (maxCycles < 0L || cyclesDone < maxCycles) || staging.size > 0
            step.set(output, hasMore, output.size)
            return stepOk
        }
    }
}
