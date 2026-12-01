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
import com.protoncracker.klicker.model.ErrRecord
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.Validated

/** ModePlanner for ClickMode.Replay. */
public object ReplayPlanner : ModePlanner {
    /** Builds a finite lazy Plan replaying config.macro, rescaling coordinates to screen.
     * Inputs: validated RunConfig (mode == Replay), Capabilities, target Screen, RandomSource.
     * Returns: Result.Ok(Plan) with rescaleApplied/sourceScreen set, or typed McError.
     * Errors: ModeMismatch, ErrRecord.ScreenChanged if any rescaled contact leaves screen,
     *   or ErrConfig.OutOfBounds if any contact duration falls outside capabilities.
     * Side effects: none. Invariants: zero allocation per batch; half-up rounding without overflow.
     * Ownership/lifetime: caller owns returned Plan. */
    override fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError> = enginePlanResult {
        val raw = config.value
        val mismatch = modeMismatchOrNull(raw, ClickMode.Replay)
        if (mismatch != null) return@enginePlanResult mismatch

        val macro = raw.macro!!
        val cw = macro.captureScreen.width
        val ch = macro.captureScreen.height
        val sw = screen.width
        val sh = screen.height
        val rescaleApplied = cw != sw || ch != sh

        val count = macro.contacts.size
        val scaledX = IntArray(count)
        val scaledY = IntArray(count)
        val offsets = LongArray(count)
        val durations = LongArray(count)

        val minDur = capabilities.minContactDurationNanos
        val maxDur = capabilities.maxGestureDurationNanos
        for (i in 0 until count) {
            val c = macro.contacts[i]
            if (c.durationNanos < minDur || c.durationNanos > maxDur) {
                return@enginePlanResult Result.Err(ErrConfig.OutOfBounds(ConfigField.Duration, c.durationNanos, maxDur))
            }
            val sx: Long
            val sy: Long
            if (!rescaleApplied) {
                sx = c.point.x.toLong()
                sy = c.point.y.toLong()
            } else {
                sx = scaleHalfUp(c.point.x, cw, sw)
                sy = scaleHalfUp(c.point.y, ch, sh)
            }
            if (sx < 0L || sx >= sw.toLong() || sy < 0L || sy >= sh.toLong()) {
                return@enginePlanResult Result.Err(ErrRecord.ScreenChanged(cw, ch, sw, sh))
            }
            scaledX[i] = sx.toInt()
            scaledY[i] = sy.toInt()
            offsets[i] = c.offsetNanos
            durations[i] = c.durationNanos
        }

        val humanizer = when (val r = Humanizer.create()) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }
        val staging = when (val r = StagingQueue.create(count, capabilities)) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }

        val maxCycles = when {
            raw.repeatCount == 0 -> 1L
            raw.repeatCount < 0 -> -1L
            else -> raw.repeatCount.toLong()
        }
        val emitter = ReplayEmitter(
            count = count,
            scaledX = scaledX,
            scaledY = scaledY,
            offsets = offsets,
            durations = durations,
            periodNanos = raw.periodNanos,
            maxCycles = maxCycles,
            humanizerConfig = raw.humanizer,
            capabilities = capabilities,
            screen = screen,
            random = random,
            humanizer = humanizer,
            staging = staging,
        )
        Result.Ok(Plan(ClickMode.Replay, rescaleApplied, macro.captureScreen, screen, emitter))
    }

    private fun scaleHalfUp(coord: Int, captureDim: Int, targetDim: Int): Long {
        val prod = coord.toLong() * targetDim.toLong()
        val cap = captureDim.toLong()
        val q = prod / cap
        val r = prod % cap
        return q + if (2L * r >= cap) 1L else 0L
    }

    private class ReplayEmitter(
        private val count: Int,
        private val scaledX: IntArray,
        private val scaledY: IntArray,
        private val offsets: LongArray,
        private val durations: LongArray,
        private val periodNanos: Long,
        private val maxCycles: Long,
        private val humanizerConfig: HumanizerConfig,
        private val capabilities: Capabilities,
        private val screen: Screen,
        private val random: RandomSource,
        private val humanizer: Humanizer,
        private val staging: StagingQueue,
    ) : PlanEmitter() {
        private var cursor: Int = 0
        private var cyclesDone: Long = 0L
        private var cycleBaseOffset: Long = 0L
        private val cycleSpan: Long = offsets[count - 1] + durations[count - 1]
        private val scratch = PlannedContact()
        private val overflowError: Result<PlanStep, McError> =
            Result.Err(ErrConfig.OutOfBounds(ConfigField.Duration, Long.MAX_VALUE, Long.MAX_VALUE))

        override fun emitNext(
            output: BatchBuffer,
            step: PlanStep,
            stepOk: Result<PlanStep, McError>,
        ): Result<PlanStep, McError> {
            val hasMoreToGenerate = cursor < count || maxCycles < 0L || cyclesDone + 1L < maxCycles
            if (!hasMoreToGenerate && staging.size == 0) {
                val clr = output.clear()
                if (clr is Result.Err) return clr
                step.set(output, false, 0)
                return stepOk
            }

            val target = minOf(staging.capacity, capabilities.maxConcurrentContacts, output.capacity)
            while (staging.size < target) {
                if (cursor >= count) {
                    if (maxCycles < 0L || cyclesDone + 1L < maxCycles) {
                        cyclesDone++
                        cursor = 0
                        if (cycleBaseOffset > Long.MAX_VALUE - cycleSpan ||
                            cycleBaseOffset + cycleSpan > Long.MAX_VALUE - periodNanos) {
                            return overflowError
                        }
                        cycleBaseOffset += cycleSpan + periodNanos
                    } else {
                        break
                    }
                }
                val off = offsets[cursor]
                if (cycleBaseOffset > Long.MAX_VALUE - off) return overflowError
                scratch.x = scaledX[cursor]
                scratch.y = scaledY[cursor]
                scratch.endX = scaledX[cursor]
                scratch.endY = scaledY[cursor]
                scratch.startOffsetNanos = cycleBaseOffset + off
                scratch.durationNanos = durations[cursor]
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
            }

            val packRes = staging.packInto(output)
            if (packRes is Result.Err) return packRes
            val hasMore = cursor < count || (maxCycles < 0L || cyclesDone + 1L < maxCycles) || staging.size > 0
            step.set(output, hasMore, output.size)
            return stepOk
        }
    }
}
