package com.protoncracker.klicker.backend.shizuku

import android.hardware.input.IInputManager
import android.os.IBinder
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.ContactReleaser
import com.protoncracker.klicker.backend.ContactToken
import com.protoncracker.klicker.backend.ReleaseLedger
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

/** Shizuku-backed ClickBackend dispatching pooled MotionEvents to IInputManager.
 * Probe initializes preallocated state; dispatch allocates zero project heap bytes;
 * release is idempotent and thread-safe via ReleaseLedger. */
public class ShizukuBackend public constructor(
    private val injectionMode: Int = INJECT_INPUT_EVENT_MODE_ASYNC,
) : ClickBackend {
    override val id: Result<BackendId, McError> = Result.Ok(BackendId.Shizuku)

    private val success: Result<Unit, McError> = Result.Ok(Unit)
    private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)
    private val notRunningError: Result<Unit, McError> = Result.Err(ErrBackend.NotRunning(BackendId.Shizuku))
    private val lostMidRunError: Result<Unit, McError> = Result.Err(ErrBackend.LostMidRun(BackendId.Shizuku))
    private val injectRejectedError: Result<Unit, McError> = Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "inject_rejected"))
    private val invalidContactIdError: Result<Unit, McError> = Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "invalid_contact_id"))

    private val dispatchLock = Any()
    private val trackingLock = Any()

    @Volatile private var binder: IBinder? = null
    @Volatile private var inputManager: IInputManager? = null
    @Volatile private var releaseLedger: ReleaseLedger? = null
    @Volatile private var sequenceBuffer: MotionSequenceBuffer? = null
    @Volatile private var eventPool: MotionEventPool? = null
    @Volatile private var dispatchFrame: MotionFrame? = null
    @Volatile private var releaseFrame: MotionFrame? = null
    @Volatile private var probedCapacity: Int = 0

    private var scratchContactIds: IntArray = IntArray(0)
    private var scratchNewContactIds: IntArray = IntArray(0)
    private var scratchGenerations: LongArray = LongArray(0)
    private var scratchContinues: BooleanArray = BooleanArray(0)
    private var continuingMask: BooleanArray = BooleanArray(0)
    private val scratchContact: PlannedContact = PlannedContact()
    private val scratchToken: ContactToken = ContactToken()

    private var trackedIds: IntArray = IntArray(0)
    private var trackedX: FloatArray = FloatArray(0)
    private var trackedY: FloatArray = FloatArray(0)
    private var trackedDownMillis: LongArray = LongArray(0)
    private var trackedCount: Int = 0

    private val injector: MotionEventInjector = MotionEventInjector { event -> injectMotionEvent(event) }
    private val releaser: ContactReleaser = ContactReleaser { contactId -> releaseSingleContact(contactId) }

    /** Probes Shizuku binder state, IInputManager responsiveness, and device capabilities.
     * Never injects input or triggers privilege prompts. Allocates fixed dispatch/release
     * pools once on success; returns Unavailable, Denied, ProbeFailed, or AllocationFailed. */
    override fun probe(): Result<Capabilities, McError> {
        if (injectionMode !in INJECT_INPUT_EVENT_MODE_ASYNC..INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH) {
            return Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "invalid_injection_mode"))
        }
        when (ShizukuAvailability.currentState()) {
            ShizukuState.Absent -> return Result.Err(ErrBackend.Unavailable(BackendId.Shizuku, "shizuku_absent"))
            ShizukuState.PresentUnauthorized -> return Result.Err(ErrPermission.Denied("shizuku"))
            is ShizukuState.Authorized -> Unit
        }
        return try {
            val rawBinder = SystemServiceHelper.getSystemService("input")
                ?: return Result.Err(ErrBackend.ProbeFailed(BackendId.Shizuku, "input_service_missing"))
            val wrappedBinder = ShizukuBinderWrapper(rawBinder)
            val manager = IInputManager.Stub.asInterface(wrappedBinder)
                ?: return Result.Err(ErrBackend.ProbeFailed(BackendId.Shizuku, "input_interface_null"))

            val deviceIds = manager.inputDeviceIds
                ?: return Result.Err(ErrBackend.ProbeFailed(BackendId.Shizuku, "input_device_ids_null"))
            if (deviceIds.isEmpty()) {
                return Result.Err(ErrBackend.ProbeFailed(BackendId.Shizuku, "no_input_devices"))
            }

            val granularityPx = probeTouchGranularity(manager, deviceIds)
            val startNanos = System.nanoTime()
            for (round in 0 until CALIBRATION_ROUNDS) {
                val sample = manager.inputDeviceIds
                if (sample == null || sample.isEmpty()) {
                    return Result.Err(ErrBackend.ProbeFailed(BackendId.Shizuku, "calibration_failed"))
                }
            }
            val elapsedNanos = maxOf(1L, System.nanoTime() - startNanos)
            val avgCallNanos = maxOf(1L, elapsedNanos / CALIBRATION_ROUNDS)
            val rawCps = 1_000_000_000.0 / (avgCallNanos.toDouble() * 2.0)
            val measuredCeilingCps = if (rawCps.isFinite() && rawCps > 0.0) rawCps else 100.0
            val minContactDurationNanos = maxOf(1_000_000L, avgCallNanos * 2L)
            val probedAtMillis = maxOf(1L, System.currentTimeMillis())

            val capabilitiesRes = Capabilities.create(
                maxConcurrentContacts = DEFAULT_MAX_CONCURRENT_CONTACTS,
                maxGestureDurationNanos = DEFAULT_MAX_GESTURE_DURATION_NANOS,
                measuredCeilingCps = measuredCeilingCps,
                minContactDurationNanos = minContactDurationNanos,
                positionGranularityPx = granularityPx,
                probedAtEpochMillis = probedAtMillis,
            )
            val capabilities = when (capabilitiesRes) {
                is Result.Err -> return capabilitiesRes
                is Result.Ok -> capabilitiesRes.value
            }

            val initRes = initializeRuntimeBuffers(capabilities, wrappedBinder, manager)
            if (initRes is Result.Err) return initRes
            Result.Ok(capabilities)
        } catch (_: OutOfMemoryError) {
            allocationFailure
        } catch (_: Throwable) {
            Result.Err(ErrBackend.ProbeFailed(BackendId.Shizuku, "probe_failed"))
        }
    }

    /** Borrows batch synchronously until return; zero project heap allocation in steady state.
     * Validates binder liveness, sequences frames, registers all contacts in ReleaseLedger
     * before platform injection, and recycles every obtained MotionEvent exactly once.
     * Clears non-continuing completed contacts; retains continuing or failed ones for release. */
    override fun dispatch(batch: Batch): Result<Unit, McError> {
        val currentBinder = binder ?: return notRunningError
        if (inputManager == null) return notRunningError
        val ledger = releaseLedger ?: return notRunningError
        val seq = sequenceBuffer ?: return notRunningError
        val pool = eventPool ?: return notRunningError
        val frame = dispatchFrame ?: return notRunningError
        val capacity = probedCapacity
        if (capacity <= 0) return notRunningError

        val count = batch.size
        if (count == 0) return success
        if (count > capacity) return seq.pointerOverrun

        synchronized(dispatchLock) {
            if (!ShizukuAvailability.isAuthorized() || !currentBinder.isBinderAlive) {
                return lostMidRunError
            }
            val seqRes = buildActionSequence(batch, capacity, seq, continuingMask)
            if (seqRes is Result.Err) return seqRes

            var newCount = 0
            for (i in 0 until count) {
                val readRes = batch.read(i, scratchContact)
                if (readRes is Result.Err) return readRes
                val cid = scratchContact.contactId
                if (cid < 0 || cid >= capacity) return invalidContactIdError
                scratchContactIds[i] = cid
                scratchContinues[i] = scratchContact.continues
                if (!continuingMask[cid]) {
                    scratchNewContactIds[newCount] = cid
                    newCount++
                }
            }

            if (newCount > 0) {
                val regRes = ledger.register(scratchNewContactIds, newCount)
                if (regRes is Result.Err) return regRes
            }

            for (i in 0 until count) {
                val tokRes = ledger.token(scratchContactIds[i], scratchToken)
                if (tokRes is Result.Err) return tokRes
                scratchGenerations[i] = scratchToken.generation
            }

            var continuingGestureDownMillis = synchronized(trackingLock) {
                if (trackedCount > 0) trackedDownMillis[0] else -1L
            }
            val baseUptimeMillis = SystemClock.uptimeMillis()
            var prevEventTimeMillis = baseUptimeMillis
            val totalFrames = seq.frameCount
            for (f in 0 until totalFrames) {
                val frameRes = seq.readFrame(f, frame)
                if (frameRes is Result.Err) return frameRes

                val downTimeMillis = if (frame.action == TOUCH_ACTION_DOWN) {
                    continuingGestureDownMillis = -1L
                    baseUptimeMillis + (frame.downTimeNanos / 1_000_000L)
                } else if (continuingGestureDownMillis >= 0L) {
                    continuingGestureDownMillis
                } else {
                    baseUptimeMillis + (frame.downTimeNanos / 1_000_000L)
                }
                var eventTimeMillis = baseUptimeMillis + (frame.eventTimeNanos / 1_000_000L)
                if (eventTimeMillis < downTimeMillis) eventTimeMillis = downTimeMillis
                if (eventTimeMillis < prevEventTimeMillis) eventTimeMillis = prevEventTimeMillis
                prevEventTimeMillis = eventTimeMillis

                recordTrackedFrame(frame, downTimeMillis)
                val injectRes = pool.obtainAndDispatch(downTimeMillis, eventTimeMillis, frame, injector)
                if (injectRes is Result.Err) {
                    return injectRes
                }
                applyPostFrameTracking(frame)
            }

            for (i in 0 until count) {
                val cid = scratchContactIds[i]
                if (scratchContinues[i]) {
                    continuingMask[cid] = true
                } else {
                    continuingMask[cid] = false
                    ledger.clear(cid, scratchGenerations[i])
                    removeTrackedId(cid)
                }
            }
            return success
        }
    }

    /** Lifts all open contacts tracked in ReleaseLedger; idempotent and thread-safe.
     * Injects ACTION_POINTER_UP/ACTION_UP (or ACTION_CANCEL fallback) and recycles events.
     * Returns Ok(Unit) when no contacts remain open, or ReleaseFailed on unconfirmed lift. */
    override fun release(): Result<Unit, McError> {
        val ledger = releaseLedger ?: return success
        return ledger.release(releaser)
    }

    private fun initializeRuntimeBuffers(
        capabilities: Capabilities,
        wrappedBinder: IBinder,
        manager: IInputManager,
    ): Result<Unit, McError> {
        val capacity = capabilities.maxConcurrentContacts
        val ledger = when (val res = ReleaseLedger.create(capabilities, BackendId.Shizuku)) {
            is Result.Err -> return res
            is Result.Ok -> res.value
        }
        val seq = when (val res = MotionSequenceBuffer.create(capacity, capacity * 3)) {
            is Result.Err -> return res
            is Result.Ok -> res.value
        }
        val pool = when (val res = MotionEventPool.create(capacity)) {
            is Result.Err -> return res
            is Result.Ok -> res.value
        }
        val dFrame = when (val res = MotionFrame.create(capacity)) {
            is Result.Err -> return res
            is Result.Ok -> res.value
        }
        val rFrame = when (val res = MotionFrame.create(capacity)) {
            is Result.Err -> return res
            is Result.Ok -> res.value
        }

        scratchContactIds = IntArray(capacity)
        scratchNewContactIds = IntArray(capacity)
        scratchGenerations = LongArray(capacity)
        scratchContinues = BooleanArray(capacity)
        continuingMask = BooleanArray(capacity)
        synchronized(trackingLock) {
            trackedIds = IntArray(capacity)
            trackedX = FloatArray(capacity)
            trackedY = FloatArray(capacity)
            trackedDownMillis = LongArray(capacity)
            trackedCount = 0
        }
        probedCapacity = capacity
        releaseLedger = ledger
        sequenceBuffer = seq
        eventPool = pool
        dispatchFrame = dFrame
        releaseFrame = rFrame
        binder = wrappedBinder
        inputManager = manager
        return success
    }

    private fun probeTouchGranularity(manager: IInputManager, deviceIds: IntArray): Double {
        for (i in 0 until deviceIds.size) {
            val deviceId = deviceIds[i]
            val device = try {
                manager.getInputDevice(deviceId) ?: InputDevice.getDevice(deviceId)
            } catch (_: Throwable) {
                null
            } ?: continue
            if ((device.sources and InputDevice.SOURCE_TOUCHSCREEN) == InputDevice.SOURCE_TOUCHSCREEN) {
                val range = device.getMotionRange(MotionEvent.AXIS_X)
                if (range != null) {
                    val res = range.resolution.toDouble()
                    if (res.isFinite() && res > 0.0) return res
                }
                return 1.0
            }
        }
        return 1.0
    }

    private fun injectMotionEvent(event: MotionEvent): Result<Unit, McError> {
        val manager = inputManager ?: return lostMidRunError
        val accepted = try {
            manager.injectInputEvent(event, injectionMode)
        } catch (_: Throwable) {
            return lostMidRunError
        }
        return if (accepted) success else injectRejectedError
    }

    private fun releaseSingleContact(contactId: Int): Result<Unit, McError> {
        val currentBinder = binder ?: return lostMidRunError
        val pool = eventPool ?: return lostMidRunError
        val relFrame = releaseFrame ?: return lostMidRunError
        return synchronized(dispatchLock) {
            if (!ShizukuAvailability.isAuthorized() || !currentBinder.isBinderAlive) {
                return@synchronized lostMidRunError
            }

            var downTimeMillis = 0L
            var eventTimeMillis = 0L
            synchronized(trackingLock) {
                val now = SystemClock.uptimeMillis()
                var foundIdx = -1
                for (i in 0 until trackedCount) {
                    if (trackedIds[i] == contactId) {
                        foundIdx = i
                        break
                    }
                }
                if (foundIdx >= 0 && trackedCount > 1) {
                    downTimeMillis = trackedDownMillis[0]
                    eventTimeMillis = if (now >= downTimeMillis) now else downTimeMillis
                    relFrame.action = TOUCH_ACTION_POINTER_UP or (foundIdx shl TOUCH_ACTION_POINTER_INDEX_SHIFT)
                    relFrame.downTimeNanos = 0L
                    relFrame.eventTimeNanos = 0L
                    relFrame.pointerCount = trackedCount
                    for (i in 0 until trackedCount) {
                        relFrame.pointerIds[i] = trackedIds[i]
                        relFrame.pointerX[i] = trackedX[i]
                        relFrame.pointerY[i] = trackedY[i]
                    }
                } else if (foundIdx >= 0 && trackedCount == 1) {
                    downTimeMillis = trackedDownMillis[0]
                    eventTimeMillis = if (now >= downTimeMillis) now else downTimeMillis
                    relFrame.setSingle(
                        action = TOUCH_ACTION_UP,
                        downTimeNanos = 0L,
                        eventTimeNanos = 0L,
                        pointerId = contactId,
                        x = trackedX[0],
                        y = trackedY[0],
                    )
                } else {
                    downTimeMillis = now
                    eventTimeMillis = now
                    relFrame.setSingle(
                        action = TOUCH_ACTION_CANCEL,
                        downTimeNanos = 0L,
                        eventTimeNanos = 0L,
                        pointerId = contactId,
                        x = 0f,
                        y = 0f,
                    )
                }
            }

            val res = pool.obtainAndDispatch(downTimeMillis, eventTimeMillis, relFrame, injector)
            if (res is Result.Ok) {
                synchronized(trackingLock) {
                    if (contactId in 0 until continuingMask.size) {
                        continuingMask[contactId] = false
                    }
                }
                removeTrackedId(contactId)
            }
            res
        }
    }

    private fun recordTrackedFrame(frame: MotionFrame, downTimeMillis: Long) {
        synchronized(trackingLock) {
            val count = frame.pointerCount
            val capacity = trackedIds.size
            for (p in 0 until count) {
                val id = frame.pointerIds[p]
                var slot = -1
                for (i in 0 until trackedCount) {
                    if (trackedIds[i] == id) {
                        slot = i
                        break
                    }
                }
                if (slot < 0 && trackedCount < capacity) {
                    slot = trackedCount
                    trackedIds[slot] = id
                    trackedDownMillis[slot] = downTimeMillis
                    trackedCount++
                }
                if (slot >= 0) {
                    trackedX[slot] = frame.pointerX[p]
                    trackedY[slot] = frame.pointerY[p]
                }
            }
        }
    }

    private fun applyPostFrameTracking(frame: MotionFrame) {
        val masked = frame.action and ACTION_MASK
        if (masked == TOUCH_ACTION_UP) {
            if (frame.pointerCount > 0) {
                removeTrackedId(frame.pointerIds[0])
            }
        } else if (masked == TOUCH_ACTION_CANCEL) {
            for (p in 0 until frame.pointerCount) {
                removeTrackedId(frame.pointerIds[p])
            }
        } else if (masked == TOUCH_ACTION_POINTER_UP) {
            val idx = (frame.action and ACTION_POINTER_INDEX_MASK) ushr TOUCH_ACTION_POINTER_INDEX_SHIFT
            if (idx in 0 until frame.pointerCount) {
                removeTrackedId(frame.pointerIds[idx])
            }
        }
    }

    private fun removeTrackedId(contactId: Int) {
        synchronized(trackingLock) {
            for (i in 0 until trackedCount) {
                if (trackedIds[i] == contactId) {
                    for (j in i until trackedCount - 1) {
                        trackedIds[j] = trackedIds[j + 1]
                        trackedX[j] = trackedX[j + 1]
                        trackedY[j] = trackedY[j + 1]
                        trackedDownMillis[j] = trackedDownMillis[j + 1]
                    }
                    trackedCount--
                    break
                }
            }
        }
    }

    public companion object {
        public const val INJECT_INPUT_EVENT_MODE_ASYNC: Int = 0
        public const val INJECT_INPUT_EVENT_MODE_WAIT_FOR_RESULT: Int = 1
        public const val INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH: Int = 2

        private const val ACTION_MASK: Int = 0xff
        private const val ACTION_POINTER_INDEX_MASK: Int = 0xff00
        private const val CALIBRATION_ROUNDS: Int = 4
        private const val DEFAULT_MAX_CONCURRENT_CONTACTS: Int = 10
        private const val DEFAULT_MAX_GESTURE_DURATION_NANOS: Long = 60_000_000_000L
    }
}
