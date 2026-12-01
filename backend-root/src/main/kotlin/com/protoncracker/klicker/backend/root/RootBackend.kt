package com.protoncracker.klicker.backend.root

import android.content.Context
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.ContactReleaser
import com.protoncracker.klicker.backend.ContactToken
import com.protoncracker.klicker.backend.ReleaseLedger
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result

public class RootBackend private constructor(
    private val helper: UinputHelper,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val maxSlots: Int,
    private val ledger: ReleaseLedger,
) : ClickBackend {
    private val dispatchLock = Any()
    private val scratchContact = PlannedContact()
    private val scratchToken = ContactToken()
    private val scratchIds = IntArray(maxSlots)
    private val scratchNewIds = IntArray(maxSlots)
    private val scratchGenerations = LongArray(maxSlots)
    private val scratchContinues = BooleanArray(maxSlots)
    private val continuingMask = BooleanArray(maxSlots)
    private val releaser = ContactReleaser { contactId ->
        synchronized(dispatchLock) {
            val res = helper.releaseContact(contactId)
            if (res is Result.Ok) {
                continuingMask[contactId] = false
            }
            res
        }
    }

    private val okUnit: Result<Unit, McError> = Result.Ok(Unit)
    private val notRunning: Result<Unit, McError> = Result.Err(ErrBackend.NotRunning(BackendId.Root))
    private val overrun: Result<Unit, McError> = Result.Err(ErrBackend.Overrun(BackendId.Root, maxSlots))
    private val errBounds: Result<Unit, McError> =
        Result.Err(ErrBackend.Rejected(BackendId.Root, "contact_out_of_bounds"))

    @Volatile
    private var running: Boolean = false

    override val id: Result<BackendId, McError> = Result.Ok(BackendId.Root)

    /** Passively checks ABI and su presence without ever invoking su.
     * Inputs: none.
     * Returns: probed Capabilities or Unavailable(Root, reason).
     * Side effects/invariants: read-only availability check; never spawns a helper process. */
    override fun probe(): Result<Capabilities, McError> {
        val avail = RootAvailability.check()
        if (avail is Result.Err) {
            return avail
        }
        val nowMillis = System.currentTimeMillis().let { if (it <= 0L) 1L else it }
        return Capabilities.create(
            maxConcurrentContacts = maxSlots,
            maxGestureDurationNanos = MAX_GESTURE_DURATION_NANOS,
            measuredCeilingCps = MEASURED_CEILING_CPS,
            minContactDurationNanos = MIN_CONTACT_DURATION_NANOS,
            positionGranularityPx = 1.0,
            probedAtEpochMillis = nowMillis,
        )
    }

    /** Starts the persistent privileged uinput helper for this run.
     * Inputs: none.
     * Returns: Unit when virtual touch device is created, or Unavailable/HelperDead/HelperProtocol.
     * Side effects/invariants: spawns su once per run; idempotent if already started. */
    public fun start(): Result<Unit, McError> {
        synchronized(dispatchLock) {
            if (running && helper.isRunning) {
                return okUnit
            }
            val res = helper.start(screenWidth, screenHeight, maxSlots)
            if (res is Result.Ok) {
                continuingMask.fill(false)
                running = true
            }
            return res
        }
    }

    /** Registers all contacts atomically before helper write and clears completed contacts on ack.
     * Inputs: validated Batch borrowed only until return.
     * Returns: Unit on ack, or NotRunning/Overrun/Rejected/HelperDead/HelperProtocol.
     * Side effects/invariants: zero steady-state heap allocation; failed injection leaves contacts open for release(). */
    override fun dispatch(batch: Batch): Result<Unit, McError> {
        if (!running || !helper.isRunning) {
            return notRunning
        }
        synchronized(dispatchLock) {
            if (!running || !helper.isRunning) {
                return notRunning
            }
            val count = batch.size
            if (count == 0) {
                return okUnit
            }
            if (count < 0 || count > maxSlots) {
                return overrun
            }

            var newCount = 0
            for (i in 0 until count) {
                val readRes = batch.read(i, scratchContact)
                if (readRes is Result.Err) {
                    return readRes
                }
                val slotId = scratchContact.contactId
                if (slotId !in 0 until maxSlots ||
                    scratchContact.x !in 0 until screenWidth ||
                    scratchContact.y !in 0 until screenHeight ||
                    scratchContact.endX !in 0 until screenWidth ||
                    scratchContact.endY !in 0 until screenHeight
                ) {
                    return errBounds
                }
                for (j in 0 until i) {
                    if (scratchIds[j] == slotId) {
                        return Result.Err(ErrBackend.Rejected(BackendId.Root, "duplicate_contact_id"))
                    }
                }
                scratchIds[i] = slotId
                scratchContinues[i] = scratchContact.continues
                if (!continuingMask[slotId]) {
                    scratchNewIds[newCount] = slotId
                    newCount++
                }
            }

            if (newCount > 0) {
                val regRes = ledger.register(scratchNewIds, newCount)
                if (regRes is Result.Err) {
                    return regRes
                }
            }
            for (i in 0 until count) {
                val tokRes = ledger.token(scratchIds[i], scratchToken)
                if (tokRes is Result.Err) {
                    return tokRes
                }
                scratchGenerations[i] = scratchToken.generation
            }

            val sendRes = helper.send(batch, continuingMask)
            if (sendRes is Result.Err) {
                return sendRes
            }

            for (i in 0 until count) {
                val slotId = scratchIds[i]
                if (scratchContinues[i]) {
                    continuingMask[slotId] = true
                } else {
                    continuingMask[slotId] = false
                    ledger.clear(slotId, scratchGenerations[i])
                }
            }
            return okUnit
        }
    }

    /** Lifts every open contact registered in ReleaseLedger; idempotent and thread-safe.
     * Inputs: none.
     * Returns: Unit when all contacts are confirmed lifted, or ReleaseFailed with remaining IDs.
     * Side effects/invariants: unconfirmed lifts remain registered for retry. */
    override fun release(): Result<Unit, McError> = ledger.release(releaser)

    /** Releases open contacts and stops/reaps the privileged helper process.
     * Inputs: none.
     * Returns: Unit if both release and helper shutdown succeed, otherwise the first error.
     * Side effects/invariants: always stops helper even if release failed; safe from any exit path. */
    public fun stop(): Result<Unit, McError> {
        val relRes = release()
        val stopRes = synchronized(dispatchLock) {
            running = false
            helper.stop()
        }
        return if (relRes is Result.Err) relRes else stopRes
    }

    public companion object {
        public const val DEFAULT_MAX_SLOTS: Int = 10
        private const val MAX_GESTURE_DURATION_NANOS: Long = 60_000_000_000L
        private const val MIN_CONTACT_DURATION_NANOS: Long = 1_000_000L
        private const val MEASURED_CEILING_CPS: Double = 1000.0

        /** Constructs a RootBackend with preallocated ledger and dispatch scratch storage.
         * Inputs: Android Context, positive screenWidth/screenHeight, maxSlots in 1..4096.
         * Returns: Result.Ok(RootBackend) or OutOfBounds/AllocationFailed.
         * Side effects/invariants: performs no root check, I/O, or process launch. */
        public fun create(
            context: Context,
            screenWidth: Int,
            screenHeight: Int,
            maxSlots: Int = DEFAULT_MAX_SLOTS,
        ): Result<RootBackend, McError> {
            val helper = when (val res = UinputHelper.create(context)) {
                is Result.Err -> return res
                is Result.Ok -> res.value
            }
            return createWithHelper(helper, screenWidth, screenHeight, maxSlots)
        }

        internal fun createWithHelper(
            helper: UinputHelper,
            screenWidth: Int,
            screenHeight: Int,
            maxSlots: Int = DEFAULT_MAX_SLOTS,
        ): Result<RootBackend, McError> {
            if (screenWidth <= 0) {
                return Result.Err(ErrConfig.OutOfBounds(ConfigField.ScreenWidth, screenWidth.toLong(), Int.MAX_VALUE.toLong()))
            }
            if (screenHeight <= 0) {
                return Result.Err(ErrConfig.OutOfBounds(ConfigField.ScreenHeight, screenHeight.toLong(), Int.MAX_VALUE.toLong()))
            }
            if (maxSlots !in 1..FrameCodec.MAX_CONTACTS) {
                return Result.Err(ErrConfig.OutOfBounds(ConfigField.Capabilities, maxSlots.toLong(), FrameCodec.MAX_CONTACTS.toLong()))
            }
            val nowMillis = System.currentTimeMillis().let { if (it <= 0L) 1L else it }
            val probeCap = when (
                val capRes = Capabilities.create(
                    maxConcurrentContacts = maxSlots,
                    maxGestureDurationNanos = MAX_GESTURE_DURATION_NANOS,
                    measuredCeilingCps = MEASURED_CEILING_CPS,
                    minContactDurationNanos = MIN_CONTACT_DURATION_NANOS,
                    positionGranularityPx = 1.0,
                    probedAtEpochMillis = nowMillis,
                )
            ) {
                is Result.Err -> return capRes
                is Result.Ok -> capRes.value
            }
            val ledger = when (val ledgerRes = ReleaseLedger.create(probeCap, BackendId.Root)) {
                is Result.Err -> return ledgerRes
                is Result.Ok -> ledgerRes.value
            }
            return try {
                Result.Ok(RootBackend(helper, screenWidth, screenHeight, maxSlots, ledger))
            } catch (_: OutOfMemoryError) {
                Result.Err(McError.AllocationFailed)
            }
        }
    }
}
