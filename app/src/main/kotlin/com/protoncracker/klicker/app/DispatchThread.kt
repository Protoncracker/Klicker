package com.protoncracker.klicker.app

import android.os.Process
import com.protoncracker.klicker.app.resilience.RunMarker
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.a11y.KlickerService
import com.protoncracker.klicker.backend.root.RootBackend
import com.protoncracker.klicker.engine.ModePlanners
import com.protoncracker.klicker.engine.RandomSource
import com.protoncracker.klicker.engine.Scheduler
import com.protoncracker.klicker.engine.StepTargetResolver
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.Validated
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/** Priority dispatch thread using Scheduler, LockSupport.parkNanos, and spin wait with zero steady-state heap allocation. */
internal class DispatchThread(
    private val generation: Long,
    private val config: Validated<RunConfig>,
    private val capabilities: Capabilities,
    private val screen: Screen,
    private val backend: ClickBackend,
    private val backendId: BackendId,
    private val seed: Long,
    private val runMarker: RunMarker,
    private val clockNanos: () -> Long,
    private val listener: CompletionListener,
    private val pulseRing: ContactPulseRing? = null,
) : Thread("klicker-dispatch-$generation") {

    internal interface CompletionListener {
        fun onCompleted(
            generation: Long,
            totalContacts: Long,
            elapsedNanos: Long,
            measuredCps: Double,
        )

        fun onFailed(
            generation: Long,
            error: McError,
            totalContacts: Long,
            elapsedNanos: Long,
            measuredCps: Double,
        )
    }

    private val stopRequested = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)

    @Volatile
    internal var dispatchedContacts: Long = 0L
        private set

    @Volatile
    internal var elapsedNanos: Long = 0L
        private set

    @Volatile
    internal var measuredCps: Double = 0.0
        private set

    internal fun requestStop() {
        stopRequested.set(true)
        paused.set(false)
        interrupt()
        LockSupport.unpark(this)
    }

    internal fun requestPause() {
        paused.set(true)
        LockSupport.unpark(this)
    }

    internal fun requestResume() {
        paused.set(false)
        LockSupport.unpark(this)
    }

    override fun run() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        } catch (_: Throwable) {
            // Pure-JVM unit tests run against Android stub jars where Process throws.
        }

        var terminalError: McError? = null
        var totalContacts = 0L

        try {
            val random = when (val r = RandomSource.create(seed)) {
                is Result.Err -> {
                    terminalError = r.error
                    return
                }
                is Result.Ok -> r.value
            }
            val scheduler = when (val r = Scheduler.create()) {
                is Result.Err -> {
                    terminalError = r.error
                    return
                }
                is Result.Ok -> r.value
            }
            val plan = when (val r = ModePlanners.plan(config, capabilities, screen, random, STEP_RESOLVER)) {
                is Result.Err -> {
                    terminalError = r.error
                    return
                }
                is Result.Ok -> r.value
            }
            val bufferCapacity = capabilities.maxConcurrentContacts
            val planBuffer = when (val r = BatchBuffer.create(bufferCapacity)) {
                is Result.Err -> {
                    terminalError = r.error
                    return
                }
                is Result.Ok -> r.value
            }
            val dispatchBuffer = when (val r = BatchBuffer.create(bufferCapacity)) {
                is Result.Err -> {
                    terminalError = r.error
                    return
                }
                is Result.Ok -> r.value
            }

            if (backend is RootBackend) {
                val startRes = backend.start()
                if (startRes is Result.Err) {
                    terminalError = startRes.error
                    return
                }
            }

            val scratchContact = PlannedContact()
            var runStartNanos = clockNanos()
            var firstBatch = true

            while (!stopRequested.get()) {
                if (paused.get()) {
                    val pauseBegan = clockNanos()
                    while (paused.get() && !stopRequested.get()) {
                        LockSupport.parkNanos(PAUSE_PARK_NANOS)
                        if (interrupted() && stopRequested.get()) {
                            break
                        }
                    }
                    if (stopRequested.get()) break
                    val pausedDuration = (clockNanos() - pauseBegan).coerceAtLeast(0L)
                    runStartNanos += pausedDuration
                }

                val stepRes = plan.nextBatch(planBuffer)
                if (stepRes is Result.Err) {
                    terminalError = stepRes.error
                    break
                }
                val step = (stepRes as Result.Ok).value
                val batch = step.batch
                val count = batch.size
                val hasMore = step.hasMore

                if (count == 0) {
                    if (!hasMore) break
                    continue
                }

                val firstRead = batch.read(0, scratchContact)
                if (firstRead is Result.Err) {
                    terminalError = firstRead.error
                    break
                }
                val batchBaseOffset = scratchContact.startOffsetNanos
                var deadlineNanos = if (batchBaseOffset <= 0L) {
                    runStartNanos
                } else {
                    when (val dlRes = scheduler.nextDeadline(runStartNanos, 1L, batchBaseOffset)) {
                        is Result.Err -> {
                            terminalError = dlRes.error
                            break
                        }
                        is Result.Ok -> dlRes.value.value
                    }
                }

                if (!(firstBatch && batchBaseOffset <= 0L)) {
                    while (!stopRequested.get()) {
                        if (paused.get()) {
                            val pauseBegan = clockNanos()
                            while (paused.get() && !stopRequested.get()) {
                                LockSupport.parkNanos(PAUSE_PARK_NANOS)
                                if (interrupted() && stopRequested.get()) {
                                    break
                                }
                            }
                            if (stopRequested.get()) break
                            val pausedDuration = (clockNanos() - pauseBegan).coerceAtLeast(0L)
                            runStartNanos += pausedDuration
                            deadlineNanos += pausedDuration
                            continue
                        }
                        val remaining = deadlineNanos - clockNanos()
                        if (remaining <= 0L) break
                        if (remaining > SPIN_MARGIN_NANOS) {
                            LockSupport.parkNanos(remaining - SPIN_MARGIN_NANOS)
                            if (interrupted() && stopRequested.get()) {
                                break
                            }
                        } else {
                            // Busy-spin final margin without API 33+ Thread.onSpinWait().
                        }
                    }
                }

                if (stopRequested.get()) break

                val clr = dispatchBuffer.clear()
                if (clr is Result.Err) {
                    terminalError = clr.error
                    break
                }

                var copyError: McError? = null
                for (i in 0 until count) {
                    val readRes = batch.read(i, scratchContact)
                    if (readRes is Result.Err) {
                        copyError = readRes.error
                        break
                    }
                    val rawOffset = scratchContact.startOffsetNanos - batchBaseOffset
                    val rebasedOffset = if (rawOffset >= 0L) rawOffset else 0L
                    val appRes = dispatchBuffer.append(
                        scratchContact.x,
                        scratchContact.y,
                        scratchContact.endX,
                        scratchContact.endY,
                        rebasedOffset,
                        scratchContact.durationNanos,
                        scratchContact.contactId,
                        scratchContact.continues,
                    )
                    if (appRes is Result.Err) {
                        copyError = appRes.error
                        break
                    }
                }
                if (copyError != null) {
                    terminalError = copyError
                    break
                }

                val dispatchRes = backend.dispatch(dispatchBuffer)
                if (dispatchRes is Result.Err) {
                    if (stopRequested.get()) break
                    terminalError = dispatchRes.error
                    break
                }

                if (pulseRing != null && pulseRing.enabled) {
                    var lastPx = Int.MIN_VALUE
                    var lastPy = Int.MIN_VALUE
                    var lastEx = Int.MIN_VALUE
                    var lastEy = Int.MIN_VALUE
                    for (i in 0 until count) {
                        val pulseRead = dispatchBuffer.read(i, scratchContact)
                        if (pulseRead is Result.Ok) {
                            val px = scratchContact.x
                            val py = scratchContact.y
                            val ex = scratchContact.endX
                            val ey = scratchContact.endY
                            if (px != lastPx || py != lastPy || ex != lastEx || ey != lastEy) {
                                pulseRing.record(px, py, ex, ey)
                                lastPx = px
                                lastPy = py
                                lastEx = ex
                                lastEy = ey
                            }
                        }
                    }
                }

                totalContacts += count.toLong()
                val elapsed = (clockNanos() - runStartNanos).coerceAtLeast(1L)
                val cps = (totalContacts.toDouble() * NANOS_PER_SECOND) / elapsed.toDouble()
                dispatchedContacts = totalContacts
                elapsedNanos = elapsed
                measuredCps = cps

                if (!hasMore) break
                firstBatch = false
            }
        } catch (t: Throwable) {
            terminalError = if (t is OutOfMemoryError) {
                McError.AllocationFailed
            } else {
                ErrBackend.Rejected(backendId, "dispatch_exception")
            }
        } finally {
            val releaseRes = try {
                backend.release()
            } catch (_: Throwable) {
                Result.Err(ErrBackend.ReleaseFailed(backendId, emptyList()))
            }
            if (backend is RootBackend) {
                try {
                    backend.stop()
                } catch (_: Throwable) {
                    // Best-effort helper shutdown after contact release.
                }
            }
            try {
                runMarker.clear()
            } catch (_: Throwable) {
                // Best-effort marker cleanup.
            }
            if (releaseRes is Result.Err) {
                terminalError = releaseRes.error
            }
            val finalErr = terminalError
            if (finalErr != null) {
                listener.onFailed(generation, finalErr, totalContacts, elapsedNanos, measuredCps)
            } else {
                listener.onCompleted(generation, totalContacts, elapsedNanos, measuredCps)
            }
        }
    }

    private companion object {
        private const val SPIN_MARGIN_NANOS: Long = 1_500_000L
        private const val PAUSE_PARK_NANOS: Long = 5_000_000L
        private const val NANOS_PER_SECOND: Double = 1_000_000_000.0
        private val STEP_RESOLVER = StepTargetResolver { signature, _, _ ->
            KlickerService.current()?.resolveNodeCenterPacked(signature) ?: StepTargetResolver.NO_MATCH
        }
    }
}
