package com.protoncracker.klicker.backend.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.ContactReleaser
import com.protoncracker.klicker.backend.ContactToken
import com.protoncracker.klicker.backend.ReleaseLedger
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/** Stock-device ClickBackend backed by KlickerService.dispatchGesture. */
public class AccessibilityBackend(
    private val calibrationPermitted: () -> Boolean = { true },
    private val scratchX: Int = 1,
    private val scratchY: Int = 1,
    private val clockNanos: () -> Long = System::nanoTime,
    private val epochMillis: () -> Long = System::currentTimeMillis,
) : ClickBackend {

    public override val id: Result<BackendId, McError> = Result.Ok(BackendId.Accessibility)

    private val dispatchLock = Any()
    private val poolLock = Any()
    private val contactReleaser = ContactReleaser { contactId -> releaseSingleContact(contactId) }

    @Volatile
    private var probedCapabilities: Capabilities? = null

    @Volatile
    private var ledger: ReleaseLedger? = null

    private var dispatchIds: IntArray? = null
    private var batchUsedSlots: BooleanArray? = null
    private var batchIsContinuation: BooleanArray? = null
    private var scratchStrokeStartMs: LongArray? = null
    private var scratchStrokeDurMs: LongArray? = null
    private var scratchStrokeEndMs: LongArray? = null
    private var scratchStrokeLogicalIds: IntArray? = null
    private var activeStrokes: Array<GestureDescription.StrokeDescription?>? = null
    private var prevStrokes: Array<GestureDescription.StrokeDescription?>? = null
    private var activeGenerations: LongArray? = null
    private var lastX: FloatArray? = null
    private var lastY: FloatArray? = null
    private var prevLastX: FloatArray? = null
    private var prevLastY: FloatArray? = null
    private var scratchToken: ContactToken? = null
    private var scratchContact: PlannedContact? = null
    private var scratchPath: Path? = null
    private var overrunError: Result<Unit, McError>? = null
    private var callbackPool: Array<GestureCallbackSlot>? = null
    private var freeSlotIndices: IntArray? = null
    private var freeSlotTop: Int = 0
    private var callbackThread: HandlerThread? = null
    @Volatile
    private var callbackHandler: Handler? = null
    @Volatile
    private var waitingDispatchThread: Thread? = null

    /** Probes live GestureDescription limits, runs a scratch calibration burst when permitted,
     * and initializes fixed-size ReleaseLedger and dispatch pools. Off-dispatch; never guesses limits.
     * Returns Unavailable, ProbeFailed, or AllocationFailed on error. */
    public override fun probe(): Result<Capabilities, McError> {
        val service = KlickerService.current()
            ?: return Result.Err(ErrBackend.Unavailable(BackendId.Accessibility, "service_disabled"))

        val maxStrokes = try {
            GestureDescription.getMaxStrokeCount()
        } catch (_: Throwable) {
            return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "max_strokes_failed"))
        }
        val maxDurationMs = try {
            GestureDescription.getMaxGestureDuration()
        } catch (_: Throwable) {
            return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "max_duration_failed"))
        }
        if (maxStrokes <= 0 || maxDurationMs <= 0L) {
            return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "invalid_platform_limits"))
        }
        val maxDurationNanos = if (maxDurationMs > Long.MAX_VALUE / NANOS_PER_MILLI) {
            Long.MAX_VALUE
        } else {
            maxDurationMs * NANOS_PER_MILLI
        }

        if (!calibrationPermitted()) {
            return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "calibration_not_permitted"))
        }
        if (scratchX < 0 || scratchY < 0) {
            return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "invalid_scratch_coords"))
        }

        if (ledger != null) {
            val priorRelease = release()
            if (priorRelease is Result.Err) {
                return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "prior_release_failed"))
            }
        }

        val calibrationResult = runCalibrationBurst(service)
        if (calibrationResult is Result.Err) return calibrationResult
        val measuredCeilingCps = (calibrationResult as Result.Ok).value

        val probedAt = epochMillis()
        if (probedAt <= 0L) {
            return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "invalid_clock"))
        }

        val capsResult = Capabilities.create(
            maxConcurrentContacts = maxStrokes,
            maxGestureDurationNanos = maxDurationNanos,
            measuredCeilingCps = measuredCeilingCps,
            minContactDurationNanos = NANOS_PER_MILLI,
            positionGranularityPx = 1.0,
            probedAtEpochMillis = probedAt,
        )
        if (capsResult is Result.Err) return capsResult
        val capabilities = (capsResult as Result.Ok).value

        val ledgerResult = ReleaseLedger.create(capabilities, BackendId.Accessibility)
        if (ledgerResult is Result.Err) return ledgerResult
        val createdLedger = (ledgerResult as Result.Ok).value

        return try {
            val poolSize = maxOf(maxStrokes * SLOT_MULTIPLIER, MIN_CALLBACK_SLOTS)
            val slots = Array(poolSize) { index -> GestureCallbackSlot(index, maxStrokes) }
            val freeIndices = IntArray(poolSize) { index -> poolSize - 1 - index }

            synchronized(dispatchLock) {
                if (callbackThread == null || callbackThread?.isAlive != true) {
                    try {
                        val cbThread = HandlerThread("klicker-a11y-cb", Process.THREAD_PRIORITY_URGENT_DISPLAY)
                        cbThread.start()
                        callbackThread = cbThread
                        callbackHandler = Handler(cbThread.looper)
                    } catch (_: Throwable) {
                        callbackHandler = null
                    }
                }
                synchronized(poolLock) {
                    callbackPool = slots
                    freeSlotIndices = freeIndices
                    freeSlotTop = poolSize
                }
                dispatchIds = IntArray(maxStrokes)
                batchUsedSlots = BooleanArray(maxStrokes)
                batchIsContinuation = BooleanArray(maxStrokes)
                scratchStrokeStartMs = LongArray(maxStrokes)
                scratchStrokeDurMs = LongArray(maxStrokes)
                scratchStrokeEndMs = LongArray(maxStrokes)
                scratchStrokeLogicalIds = IntArray(maxStrokes)
                activeStrokes = arrayOfNulls(maxStrokes)
                prevStrokes = arrayOfNulls(maxStrokes)
                activeGenerations = LongArray(maxStrokes)
                lastX = FloatArray(maxStrokes)
                lastY = FloatArray(maxStrokes)
                prevLastX = FloatArray(maxStrokes)
                prevLastY = FloatArray(maxStrokes)
                scratchToken = ContactToken()
                scratchContact = PlannedContact()
                scratchPath = Path()
                overrunError = Result.Err(ErrBackend.Overrun(BackendId.Accessibility, maxStrokes))
                ledger = createdLedger
                probedCapabilities = capabilities
            }
            service.setReleaseHandler { release() }
            Result.Ok(capabilities)
        } catch (_: OutOfMemoryError) {
            allocationFailure
        }
    }

    /** Borrows batch until return, atomically registers contacts in ReleaseLedger before injection,
     * and dispatches via KlickerService. Steady-state allocation budget in project code is zero.
     * Errors leave registrations available to release(). */
    public override fun dispatch(batch: Batch): Result<Unit, McError> {
        val caps = probedCapabilities ?: return notRunningError
        val currentLedger = ledger ?: return notRunningError
        if (KlickerService.current() == null) return lostMidRunError

        val count = batch.size
        if (count <= 0) return emptyBatchError
        if (count > caps.maxConcurrentContacts) return overrunError ?: notRunningError

        val waitStartNanos = clockNanos()
        while (true) {
            var waitAfterUnlock = false
            synchronized(dispatchLock) {
                val activeService = KlickerService.current() ?: return lostMidRunError
                val ids = dispatchIds ?: return notRunningError
                val usedSlots = batchUsedSlots ?: return notRunningError
                val isContinuation = batchIsContinuation ?: return notRunningError
                val strokes = activeStrokes ?: return notRunningError
                val savedStrokes = prevStrokes ?: return notRunningError
                val generations = activeGenerations ?: return notRunningError
                val curLastX = lastX ?: return notRunningError
                val curLastY = lastY ?: return notRunningError
                val savedLastX = prevLastX ?: return notRunningError
                val savedLastY = prevLastY ?: return notRunningError
                val token = scratchToken ?: return notRunningError
                val contact = scratchContact ?: return notRunningError
                val path = scratchPath ?: return notRunningError

                val maxStrokes = caps.maxConcurrentContacts
                usedSlots.fill(false)
                isContinuation.fill(false)

                // Pass 1: validate contacts and reserve stable slots for continuing or already-open strokes.
                for (index in 0 until count) {
                    val readResult = batch.read(index, contact)
                    if (readResult is Result.Err) return readResult
                    val rawId = contact.contactId
                    val isCont = contact.continues || (rawId in 0 until maxStrokes && strokes[rawId] != null)
                    val validationError = GestureAssembler.validateContact(contact, caps, allowRemappedId = !isCont)
                    if (validationError != null) return wrapValidationError(validationError, caps)
                    if (isCont) {
                        if (rawId !in 0 until maxStrokes || usedSlots[rawId]) return invalidContactError
                        ids[index] = rawId
                        usedSlots[rawId] = true
                        isContinuation[index] = true
                    }
                }

                // Pass 2: assign free ledger slots to non-continuing contacts so sequential taps pack into one batch.
                var nextFreeSlot = 0
                for (index in 0 until count) {
                    if (isContinuation[index]) continue
                    val readResult = batch.read(index, contact)
                    if (readResult is Result.Err) return readResult
                    val preferred = contact.contactId
                    val assigned = if (preferred in 0 until maxStrokes && !usedSlots[preferred]) {
                        preferred
                    } else {
                        while (nextFreeSlot < maxStrokes && usedSlots[nextFreeSlot]) {
                            nextFreeSlot++
                        }
                        if (nextFreeSlot >= maxStrokes) return overrunError ?: notRunningError
                        nextFreeSlot
                    }
                    ids[index] = assigned
                    usedSlots[assigned] = true
                }

                val slot = acquireSlot()
                if (slot == null) {
                    if ((clockNanos() - waitStartNanos) < MAX_INFLIGHT_WAIT_NANOS) {
                        waitAfterUnlock = true
                    } else {
                        return overrunError ?: notRunningError
                    }
                } else {
                    val regResult = currentLedger.register(ids, count)
                    if (regResult is Result.Err) {
                        returnSlot(slot)
                        val err = regResult.error
                        // count <= caps.maxConcurrentContacts is already verified above, so any Overrun here
                        // is transient in-flight ledger occupancy (never re-read openCount outside monitor).
                        val isLedgerBusy = (err is ErrBackend.Rejected && err.reason == "ledger_state") ||
                            err is ErrBackend.Overrun
                        if (isLedgerBusy && (clockNanos() - waitStartNanos) < MAX_INFLIGHT_WAIT_NANOS) {
                            waitAfterUnlock = true
                        } else {
                            return regResult
                        }
                    } else {
                        for (index in 0 until count) {
                            val slotId = ids[index]
                            currentLedger.token(slotId, token)
                            slot.contactIds[index] = slotId
                            slot.generations[index] = token.generation
                            savedStrokes[index] = strokes[slotId]
                            savedLastX[index] = curLastX[slotId]
                            savedLastY[index] = curLastY[slotId]
                        }
                        slot.count = count
                        slot.targetLedger = currentLedger

                        val gestureResult = GestureAssembler.assembleGesture(
                            batch = batch,
                            capabilities = caps,
                            activeStrokes = strokes,
                            scratchPath = path,
                            scratchContact = contact,
                            slotIds = ids,
                            isContinuation = isContinuation,
                            scratchStartMs = scratchStrokeStartMs,
                            scratchDurMs = scratchStrokeDurMs,
                            scratchEndMs = scratchStrokeEndMs,
                            scratchLogicalIds = scratchStrokeLogicalIds,
                        )
                        if (gestureResult is Result.Err) {
                            restoreBatchState(ids, count, strokes, savedStrokes, curLastX, curLastY, savedLastX, savedLastY)
                            clearAndReturnSlot(slot)
                            return gestureResult
                        }
                        val gesture = (gestureResult as Result.Ok).value

                        for (index in 0 until count) {
                            batch.read(index, contact)
                            val slotId = ids[index]
                            generations[slotId] = slot.generations[index]
                            curLastX[slotId] = contact.endX.toFloat()
                            curLastY[slotId] = contact.endY.toFloat()
                        }

                        val accepted = try {
                            activeService.dispatchGesture(gesture, slot, callbackHandler)
                        } catch (_: Throwable) {
                            false
                        }
                        if (!accepted) {
                            restoreBatchState(ids, count, strokes, savedStrokes, curLastX, curLastY, savedLastX, savedLastY)
                            clearAndReturnSlot(slot)
                            return dispatchRejectedError
                        }
                        return successResult
                    }
                }
            }
            if (waitAfterUnlock) {
                if (KlickerService.current() == null) return lostMidRunError
                if (Thread.currentThread().isInterrupted) return ledgerStateError
                val currentThread = Thread.currentThread()
                waitingDispatchThread = currentThread
                try {
                    if (currentLedger.openCount > 0 || synchronized(poolLock) { freeSlotTop <= 0 }) {
                        LockSupport.parkNanos(INFLIGHT_WAIT_SLICE_NANOS)
                    }
                } finally {
                    waitingDispatchThread = null
                }
            }
        }
    }

    /** Lifts all open contacts tracked by ReleaseLedger and any dangling continuation strokes.
     * Idempotent and safe from any thread or lifecycle teardown path. */
    public override fun release(): Result<Unit, McError> {
        val currentLedger = ledger ?: return successResult
        val ledgerResult = currentLedger.release(contactReleaser)
        if (ledgerResult is Result.Err) return ledgerResult
        return releaseRemainingContinuations()
    }

    private fun releaseRemainingContinuations(): Result<Unit, McError> {
        synchronized(dispatchLock) {
            val strokes = activeStrokes ?: return successResult
            var failedCount = 0
            for (contactId in strokes.indices) {
                if (strokes[contactId] != null) {
                    val result = releaseSingleContactLocked(contactId)
                    if (result is Result.Err) failedCount++
                }
            }
            if (failedCount == 0) return successResult
            val pending = ArrayList<Int>(failedCount)
            for (contactId in strokes.indices) {
                if (strokes[contactId] != null) pending.add(contactId)
            }
            return Result.Err(ErrBackend.ReleaseFailed(BackendId.Accessibility, pending))
        }
    }

    private fun releaseSingleContact(contactId: Int): Result<Unit, McError> {
        synchronized(dispatchLock) {
            return releaseSingleContactLocked(contactId)
        }
    }

    private fun releaseSingleContactLocked(contactId: Int): Result<Unit, McError> {
        val strokes = activeStrokes ?: return successResult
        if (contactId !in strokes.indices) return successResult
        val previous = strokes[contactId] ?: return successResult
        val service = KlickerService.current()
        if (service == null) {
            strokes[contactId] = null
            return successResult
        }
        val path = scratchPath ?: Path()
        val curLastX = lastX
        val curLastY = lastY
        val liftX = if (curLastX != null) curLastX[contactId] else scratchX.toFloat()
        val liftY = if (curLastY != null) curLastY[contactId] else scratchY.toFloat()

        path.rewind()
        path.moveTo(liftX, liftY)
        val liftStroke = try {
            previous.continueStroke(path, 0L, 1L, false)
        } catch (_: Throwable) {
            strokes[contactId] = null
            return successResult
        }
        val gesture = try {
            GestureDescription.Builder().addStroke(liftStroke).build()
        } catch (_: Throwable) {
            return releaseDispatchError
        }
        val accepted = try {
            service.dispatchGesture(gesture, null, null)
        } catch (_: Throwable) {
            false
        }
        if (!accepted) return releaseDispatchError
        strokes[contactId] = null
        return successResult
    }

    private fun runCalibrationBurst(service: KlickerService): Result<Double, McError> {
        var callbackThread: HandlerThread? = null
        var callbackHandler: Handler? = null
        try {
            if (Looper.myLooper() == service.mainLooper) {
                val thread = HandlerThread("klicker-probe")
                thread.start()
                callbackThread = thread
                callbackHandler = Handler(thread.looper)
            }

            val path = Path().apply { moveTo(scratchX.toFloat(), scratchY.toFloat()) }
            val startNanos = clockNanos()
            for (step in 0 until CALIBRATION_TAPS) {
                val stroke = GestureDescription.StrokeDescription(path, 0L, 1L, false)
                val gesture = GestureDescription.Builder().addStroke(stroke).build()
                val latch = CountDownLatch(1)
                val completed = AtomicBoolean(false)
                val callback = object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        completed.set(true)
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        completed.set(false)
                        latch.countDown()
                    }
                }
                val accepted = try {
                    service.dispatchGesture(gesture, callback, callbackHandler)
                } catch (_: Throwable) {
                    false
                }
                if (!accepted) {
                    return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "calibration_rejected"))
                }
                val signaled = try {
                    latch.await(CALIBRATION_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "calibration_interrupted"))
                }
                if (!signaled) {
                    return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "calibration_timeout"))
                }
                if (!completed.get()) {
                    return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "calibration_cancelled"))
                }
            }
            val elapsedNanos = (clockNanos() - startNanos).coerceAtLeast(1L)
            val ceilingCps = (CALIBRATION_TAPS.toDouble() * NANOS_PER_SECOND) / elapsedNanos.toDouble()
            if (!ceilingCps.isFinite() || ceilingCps <= 0.0) {
                return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "invalid_ceiling"))
            }
            return Result.Ok(ceilingCps)
        } catch (_: OutOfMemoryError) {
            return allocationFailure
        } catch (_: Throwable) {
            return Result.Err(ErrBackend.ProbeFailed(BackendId.Accessibility, "calibration_threw"))
        } finally {
            callbackThread?.quitSafely()
        }
    }

    private fun wrapValidationError(error: McError, caps: Capabilities): Result<Unit, McError> {
        if (error is ErrBackend.Overrun) return overrunError ?: Result.Err(error)
        if (error is ErrBackend.Rejected) {
            if (error.reason == "invalid_contact_id") return invalidContactError
            if (error.reason == "invalid_timing") return invalidTimingError
        }
        return Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "invalid_batch"))
    }

    private fun restoreBatchState(
        ids: IntArray,
        count: Int,
        strokes: Array<GestureDescription.StrokeDescription?>,
        savedStrokes: Array<GestureDescription.StrokeDescription?>,
        curLastX: FloatArray,
        curLastY: FloatArray,
        savedLastX: FloatArray,
        savedLastY: FloatArray,
    ) {
        for (index in 0 until count) {
            val contactId = ids[index]
            strokes[contactId] = savedStrokes[index]
            curLastX[contactId] = savedLastX[index]
            curLastY[contactId] = savedLastY[index]
            savedStrokes[index] = null
        }
    }

    private fun acquireSlot(): GestureCallbackSlot? = synchronized(poolLock) {
        val pool = callbackPool ?: return@synchronized null
        val free = freeSlotIndices ?: return@synchronized null
        if (freeSlotTop <= 0) return@synchronized null
        freeSlotTop--
        val slotIndex = free[freeSlotTop]
        pool[slotIndex]
    }

    private fun clearAndReturnSlot(slot: GestureCallbackSlot) {
        slot.count = 0
        slot.targetLedger = null
        returnSlot(slot)
    }

    private fun returnSlot(slot: GestureCallbackSlot) {
        synchronized(poolLock) {
            val free = freeSlotIndices ?: return
            if (freeSlotTop < free.size) {
                free[freeSlotTop] = slot.poolIndex
                freeSlotTop++
            }
        }
    }

    private inner class GestureCallbackSlot(
        val poolIndex: Int,
        maxContacts: Int,
    ) : AccessibilityService.GestureResultCallback() {
        val contactIds = IntArray(maxContacts)
        val generations = LongArray(maxContacts)
        var count: Int = 0
        var targetLedger: ReleaseLedger? = null

        override fun onCompleted(gestureDescription: GestureDescription?) {
            completeAndReturn(cancelled = false)
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            completeAndReturn(cancelled = true)
        }

        private fun completeAndReturn(cancelled: Boolean) {
            val currentLedger = targetLedger
            val entryCount = count
            if (cancelled && entryCount > 0) {
                clearCancelledContinuations(entryCount)
            }
            if (currentLedger != null) {
                for (index in 0 until entryCount) {
                    currentLedger.clear(contactIds[index], generations[index])
                }
            }
            count = 0
            targetLedger = null
            returnSlot(this)
            waitingDispatchThread?.let { LockSupport.unpark(it) }
        }

        private fun clearCancelledContinuations(entryCount: Int) {
            synchronized(dispatchLock) {
                val strokes = activeStrokes ?: return
                val curGenerations = activeGenerations ?: return
                for (index in 0 until entryCount) {
                    val contactId = contactIds[index]
                    if (contactId in strokes.indices && curGenerations[contactId] == generations[index]) {
                        strokes[contactId] = null
                    }
                }
            }
        }
    }

    private companion object {
        private const val NANOS_PER_MILLI: Long = 1_000_000L
        private const val NANOS_PER_SECOND: Double = 1_000_000_000.0
        private const val CALIBRATION_TAPS: Int = 3
        private const val CALIBRATION_TIMEOUT_MS: Long = 5_000L
        private const val INFLIGHT_WAIT_SLICE_NANOS: Long = 1_000_000L
        private const val MAX_INFLIGHT_WAIT_NANOS: Long = 2_000_000_000L
        private const val MIN_CALLBACK_SLOTS: Int = 16
        private const val SLOT_MULTIPLIER: Int = 4

        private val successResult: Result<Unit, McError> = Result.Ok(Unit)
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)
        private val notRunningError: Result<Unit, McError> =
            Result.Err(ErrBackend.NotRunning(BackendId.Accessibility))
        private val lostMidRunError: Result<Unit, McError> =
            Result.Err(ErrBackend.LostMidRun(BackendId.Accessibility))
        private val emptyBatchError: Result<Unit, McError> =
            Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "empty_batch"))
        private val invalidContactError: Result<Unit, McError> =
            Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "invalid_contact_id"))
        private val invalidTimingError: Result<Unit, McError> =
            Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "invalid_timing"))
        private val dispatchRejectedError: Result<Unit, McError> =
            Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "dispatch_rejected"))
        private val releaseDispatchError: Result<Unit, McError> =
            Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "release_dispatch_rejected"))
        private val ledgerStateError: Result<Unit, McError> =
            Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "ledger_state"))
    }
}
