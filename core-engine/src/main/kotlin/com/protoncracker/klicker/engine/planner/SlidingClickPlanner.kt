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
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToLong

/** ModePlanner for ClickMode.SlidingClick. */
public object SlidingClickPlanner : ModePlanner {
    internal const val DEFAULT_MAX_STEP_PX: Double = 16.0

    /** Builds a finite lazy Plan interpolating continuously along config.path with continuation strokes.
     * Inputs: validated RunConfig (mode == SlidingClick), Capabilities, Screen, RandomSource.
     * Returns: Result.Ok(Plan) or ModeMismatch / AllocationFailed.
     * Errors: ModeMismatch if config.value.mode != SlidingClick.
     * Side effects: none. Invariants: zero allocation per batch; continuous endpoints and timestamps.
     * Ownership/lifetime: caller owns returned Plan. */
    override fun plan(
        config: Validated<RunConfig>,
        capabilities: Capabilities,
        screen: Screen,
        random: RandomSource,
    ): Result<Plan, McError> = enginePlanResult {
        val raw = config.value
        val mismatch = modeMismatchOrNull(raw, ClickMode.SlidingClick)
        if (mismatch != null) return@enginePlanResult mismatch

        val path = raw.path!!
        val vertexCount = path.points.size
        val vx = IntArray(vertexCount)
        val vy = IntArray(vertexCount)
        val cumLen = DoubleArray(vertexCount)
        var accLen = 0.0
        for (i in 0 until vertexCount) {
            val pt = path.points[i]
            vx[i] = pt.x
            vy[i] = pt.y
            if (i > 0) {
                val dx = pt.x.toDouble() - vx[i - 1].toDouble()
                val dy = pt.y.toDouble() - vy[i - 1].toDouble()
                accLen += hypot(dx, dy)
            }
            cumLen[i] = accLen
        }

        val totalDuration = raw.contactDurationNanos
        val minDur = capabilities.minContactDurationNanos
        val maxDur = capabilities.maxGestureDurationNanos
        val minSegByDur = (totalDuration + maxDur - 1L) / maxDur
        val maxSegByMinDur = maxOf(1L, totalDuration / minDur)
        val desiredByLen = if (accLen <= 0.0) 1L else ceil(accLen / DEFAULT_MAX_STEP_PX).toLong()
        val segmentCount = desiredByLen.coerceIn(minSegByDur, maxSegByMinDur).toInt()

        val humanizer = when (val r = Humanizer.create()) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }
        val staging = when (val r = StagingQueue.create(minOf(segmentCount, capabilities.maxConcurrentContacts), capabilities)) {
            is Result.Err -> return@enginePlanResult r
            is Result.Ok -> r.value
        }

        val maxCycles = when {
            raw.repeatCount == 0 -> 1L
            raw.repeatCount < 0 -> -1L
            else -> raw.repeatCount.toLong()
        }
        val emitter = SlidingClickEmitter(
            vx = vx,
            vy = vy,
            cumLen = cumLen,
            totalLength = accLen,
            segmentCount = segmentCount,
            totalDurationNanos = totalDuration,
            periodNanos = raw.periodNanos,
            maxCycles = maxCycles,
            humanizerConfig = raw.humanizer,
            capabilities = capabilities,
            screen = screen,
            random = random,
            humanizer = humanizer,
            staging = staging,
        )
        Result.Ok(Plan(ClickMode.SlidingClick, false, null, screen, emitter))
    }

    private class SlidingClickEmitter(
        private val vx: IntArray,
        private val vy: IntArray,
        private val cumLen: DoubleArray,
        private val totalLength: Double,
        private val segmentCount: Int,
        totalDurationNanos: Long,
        private val periodNanos: Long,
        private val maxCycles: Long,
        private val humanizerConfig: HumanizerConfig,
        private val capabilities: Capabilities,
        private val screen: Screen,
        private val random: RandomSource,
        private val humanizer: Humanizer,
        private val staging: StagingQueue,
    ) : PlanEmitter() {
        private val baseDur: Long = totalDurationNanos / segmentCount.toLong()
        private val remDur: Long = totalDurationNanos % segmentCount.toLong()
        private var segIndex: Int = 0
        private var edgeIndex: Int = 0
        private var cyclesDone: Long = 0L
        private var cycleBaseOffset: Long = 0L
        private var started: Boolean = false
        private var shiftDx: Long = 0L
        private var shiftDy: Long = 0L
        private var curX: Int = vx[0]
        private var curY: Int = vy[0]
        private var nextOffset: Long = 0L
        private val scratch = PlannedContact()
        private val overflowError: Result<PlanStep, McError> =
            Result.Err(ErrConfig.OutOfBounds(ConfigField.Duration, Long.MAX_VALUE, Long.MAX_VALUE))

        override fun emitNext(
            output: BatchBuffer,
            step: PlanStep,
            stepOk: Result<PlanStep, McError>,
        ): Result<PlanStep, McError> {
            val hasMoreToGenerate = segIndex < segmentCount || maxCycles < 0L || cyclesDone + 1L < maxCycles
            if (!hasMoreToGenerate && staging.size == 0) {
                val clr = output.clear()
                if (clr is Result.Err) return clr
                step.set(output, false, 0)
                return stepOk
            }

            val target = minOf(staging.capacity, capabilities.maxConcurrentContacts, output.capacity)
            while (staging.size < target) {
                if (segIndex >= segmentCount) {
                    if (maxCycles < 0L || cyclesDone + 1L < maxCycles) {
                        cyclesDone++
                        segIndex = 0
                        edgeIndex = 0
                        started = false
                        if (nextOffset > Long.MAX_VALUE - periodNanos) return overflowError
                        cycleBaseOffset = nextOffset + periodNanos
                    } else {
                        break
                    }
                }
                val segDur = baseDur + if (segIndex.toLong() < remDur) 1L else 0L
                val continuesFlag = segIndex < segmentCount - 1

                if (!started) {
                    scratch.x = vx[0]
                    scratch.y = vy[0]
                    scratch.endX = vx[0]
                    scratch.endY = vy[0]
                    scratch.startOffsetNanos = cycleBaseOffset
                    scratch.durationNanos = segDur
                    scratch.contactId = 0
                    scratch.continues = continuesFlag

                    val h = when (val humRes = humanizer.apply(scratch, humanizerConfig, screen, periodNanos, random)) {
                        is Result.Err -> return humRes
                        is Result.Ok -> humRes.value
                    }
                    shiftDx = humanizer.lastDx
                    shiftDy = humanizer.lastDy
                    curX = h.x
                    curY = h.y
                    nextOffset = h.startOffsetNanos
                    started = true
                }

                if (nextOffset > Long.MAX_VALUE - segDur) return overflowError

                val endX: Int
                val endY: Int
                if (totalLength <= 0.0) {
                    endX = curX
                    endY = curY
                } else if (segIndex == segmentCount - 1) {
                    val last = vx.size - 1
                    endX = humanizer.clampCoord(vx[last].toLong() + shiftDx, screen.width)
                    endY = humanizer.clampCoord(vy[last].toLong() + shiftDy, screen.height)
                } else {
                    val targetDist = totalLength * (segIndex + 1).toDouble() / segmentCount.toDouble()
                    while (edgeIndex < cumLen.size - 2 && cumLen[edgeIndex + 1] < targetDist) {
                        edgeIndex++
                    }
                    val e0 = edgeIndex
                    val e1 = e0 + 1
                    val edgeLen = cumLen[e1] - cumLen[e0]
                    val localT = if (edgeLen <= 0.0) 0.0 else (targetDist - cumLen[e0]) / edgeLen
                    val rawEndX = (vx[e0].toDouble() + (vx[e1].toDouble() - vx[e0].toDouble()) * localT).roundToLong()
                    val rawEndY = (vy[e0].toDouble() + (vy[e1].toDouble() - vy[e0].toDouble()) * localT).roundToLong()
                    endX = humanizer.clampCoord(rawEndX + shiftDx, screen.width)
                    endY = humanizer.clampCoord(rawEndY + shiftDy, screen.height)
                }

                staging.push(
                    curX,
                    curY,
                    endX,
                    endY,
                    nextOffset,
                    segDur,
                    0,
                    continuesFlag,
                )
                curX = endX
                curY = endY
                nextOffset += segDur
                segIndex++
            }

            val packRes = staging.packInto(output)
            if (packRes is Result.Err) return packRes
            val hasMore = segIndex < segmentCount || (maxCycles < 0L || cyclesDone + 1L < maxCycles) || staging.size > 0
            step.set(output, hasMore, output.size)
            return stepOk
        }
    }
}
