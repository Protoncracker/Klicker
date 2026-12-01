package com.protoncracker.klicker.backend.a11y

import android.accessibilityservice.GestureDescription
import android.graphics.Path
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import java.util.Collections

/** Pure JVM representation of a validated gesture stroke for platform-free verification. */
public data class StrokeSpec(
    public val contactId: Int,
    public val x: Int,
    public val y: Int,
    public val endX: Int,
    public val endY: Int,
    public val startOffsetNanos: Long,
    public val durationNanos: Long,
    public val continues: Boolean,
    public val isContinuation: Boolean,
)

/** Pure JVM representation of a validated gesture batch. */
public data class GestureSpec(
    public val strokes: List<StrokeSpec>,
)

/** Validates contact batches against probed Capabilities and builds Android GestureDescriptions. */
public object GestureAssembler {
    internal const val NANOS_PER_MILLI: Long = 1_000_000L
    internal const val MIN_SEQUENTIAL_STROKE_GAP_MS: Long = 1L

    private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)
    private val emptyBatchError: Result<Nothing, McError> =
        Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "empty_batch"))
    private val duplicateContactError: Result<Nothing, McError> =
        Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "duplicate_contact_id"))
    private val invalidContinuationArrayError: Result<Nothing, McError> =
        Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "invalid_continuation_state"))
    private val rejectedGestureBuildError: Result<Nothing, McError> =
        Result.Err(ErrBackend.Rejected(BackendId.Accessibility, "gesture_build_failed"))

    private val invalidContactError: McError = ErrBackend.Rejected(BackendId.Accessibility, "invalid_contact_id")
    private val invalidTimingError: McError = ErrBackend.Rejected(BackendId.Accessibility, "invalid_timing")

    /** Validates a single contact's ID, timing positivity, and overflow-safe span against Capabilities.
     * O(1), zero allocation on valid input; returns null when valid or a typed McError on refusal. */
    internal fun validateContact(
        contact: PlannedContact,
        capabilities: Capabilities,
        allowRemappedId: Boolean = false,
    ): McError? {
        if (contact.contactId < 0 || (!allowRemappedId && contact.contactId >= capabilities.maxConcurrentContacts)) {
            return invalidContactError
        }
        if (contact.durationNanos <= 0L || contact.startOffsetNanos < 0L) {
            return invalidTimingError
        }
        val maxDuration = capabilities.maxGestureDurationNanos
        if (contact.startOffsetNanos > maxDuration || contact.durationNanos > maxDuration - contact.startOffsetNanos) {
            return ErrBackend.Overrun(BackendId.Accessibility, capabilities.maxConcurrentContacts)
        }
        return null
    }

    /** Validates a batch purely on JVM against live Capabilities and builds an immutable GestureSpec.
     * O(N); atomic all-or-none updates to activeContinuationIds. Rejects empty, duplicate, out-of-range,
     * negative-timing, or overrun batches with typed ErrBackend/AllocationFailed values. */
    public fun assembleSpec(
        batch: Batch,
        capabilities: Capabilities,
        activeContinuationIds: BooleanArray,
    ): Result<GestureSpec, McError> = try {
        val maxContacts = capabilities.maxConcurrentContacts
        if (maxContacts <= 0 || activeContinuationIds.size < maxContacts) {
            return invalidContinuationArrayError
        }
        val count = batch.size
        if (count <= 0) return emptyBatchError
        if (count > maxContacts) {
            return Result.Err(ErrBackend.Overrun(BackendId.Accessibility, maxContacts))
        }

        val scratch = PlannedContact()
        val seenInBatch = BooleanArray(maxContacts)

        for (index in 0 until count) {
            val readResult = batch.read(index, scratch)
            if (readResult is Result.Err) return readResult
            val error = validateContact(scratch, capabilities)
            if (error != null) return Result.Err(error)
            if (seenInBatch[scratch.contactId]) return duplicateContactError
            seenInBatch[scratch.contactId] = true
        }

        val strokes = ArrayList<StrokeSpec>(count)
        for (index in 0 until count) {
            val readResult = batch.read(index, scratch)
            if (readResult is Result.Err) return readResult
            val contactId = scratch.contactId
            val isContinuation = activeContinuationIds[contactId]
            strokes.add(
                StrokeSpec(
                    contactId = contactId,
                    x = scratch.x,
                    y = scratch.y,
                    endX = scratch.endX,
                    endY = scratch.endY,
                    startOffsetNanos = scratch.startOffsetNanos,
                    durationNanos = scratch.durationNanos,
                    continues = scratch.continues,
                    isContinuation = isContinuation,
                ),
            )
            activeContinuationIds[contactId] = scratch.continues
        }

        Result.Ok(GestureSpec(Collections.unmodifiableList(strokes)))
    } catch (_: OutOfMemoryError) {
        allocationFailure
    }

    /** Computes crash-safe millisecond start/duration timings for every stroke in a batch.
     * Prevents Android MotionEventInjector's pointerIndex-out-of-range crash by enforcing a clean
     * lift gap (MIN_SEQUENTIAL_STROKE_GAP_MS) between sequential strokes sharing a logical contactId
     * and preventing exact startMs == prevEndMs pointer-recycle collisions across contacts.
     * Pure JVM, zero allocation; returns null on success or a typed McError on read/overrun error. */
    internal fun sanitizeStrokeTimingsMs(
        batch: Batch,
        count: Int,
        maxContacts: Int,
        maxDurationMs: Long,
        isContinuation: BooleanArray?,
        outStartMs: LongArray,
        outDurMs: LongArray,
        outEndMs: LongArray,
        outLogicalIds: IntArray,
        scratchContact: PlannedContact,
    ): McError? {
        for (index in 0 until count) {
            val readResult = batch.read(index, scratchContact)
            if (readResult is Result.Err) return readResult.error
            var startMs = scratchContact.startOffsetNanos / NANOS_PER_MILLI
            val rawDurMs = scratchContact.durationNanos / NANOS_PER_MILLI
            val durMs = if (rawDurMs > 0L) rawDurMs else 1L
            val logicalId = scratchContact.contactId
            val continuing = isContinuation != null && isContinuation[index]

            if (!continuing) {
                for (prev in 0 until index) {
                    if (outLogicalIds[prev] == logicalId) {
                        val prevEnd = outEndMs[prev]
                        if (prevEnd > Long.MAX_VALUE - MIN_SEQUENTIAL_STROKE_GAP_MS) {
                            return ErrBackend.Overrun(BackendId.Accessibility, maxContacts)
                        }
                        val minStart = prevEnd + MIN_SEQUENTIAL_STROKE_GAP_MS
                        if (startMs < minStart) {
                            startMs = minStart
                        }
                    }
                }
                var shifted = true
                while (shifted) {
                    shifted = false
                    for (prev in 0 until index) {
                        if (startMs == outEndMs[prev]) {
                            if (startMs == Long.MAX_VALUE) {
                                return ErrBackend.Overrun(BackendId.Accessibility, maxContacts)
                            }
                            startMs += 1L
                            shifted = true
                            break
                        }
                    }
                }
            }

            if (startMs > maxDurationMs || durMs > maxDurationMs - startMs) {
                return ErrBackend.Overrun(BackendId.Accessibility, maxContacts)
            }
            outStartMs[index] = startMs
            outDurMs[index] = durMs
            outEndMs[index] = startMs + durMs
            outLogicalIds[index] = logicalId
        }
        return null
    }

    /** Validates a batch against live Capabilities and assembles an Android GestureDescription.
     * Hot-path safe: zero heap allocation beyond Android's StrokeDescription and GestureDescription.Builder;
     * reuses caller-owned scratch arrays and scratchPath/scratchContact. Mutates activeStrokes only after validation. */
    public fun assembleGesture(
        batch: Batch,
        capabilities: Capabilities,
        activeStrokes: Array<GestureDescription.StrokeDescription?>,
        scratchPath: Path,
        scratchContact: PlannedContact,
        slotIds: IntArray? = null,
        isContinuation: BooleanArray? = null,
        scratchStartMs: LongArray? = null,
        scratchDurMs: LongArray? = null,
        scratchEndMs: LongArray? = null,
        scratchLogicalIds: IntArray? = null,
    ): Result<GestureDescription, McError> {
        val maxContacts = capabilities.maxConcurrentContacts
        if (maxContacts <= 0 || activeStrokes.size < maxContacts) {
            return invalidContinuationArrayError
        }
        val count = batch.size
        if (count <= 0) return emptyBatchError
        if (count > maxContacts) {
            return Result.Err(ErrBackend.Overrun(BackendId.Accessibility, maxContacts))
        }
        if (slotIds != null && slotIds.size < count) {
            return invalidContinuationArrayError
        }
        val maxDurationMs = capabilities.maxGestureDurationNanos / NANOS_PER_MILLI
        if (maxDurationMs <= 0L) {
            return Result.Err(ErrBackend.Overrun(BackendId.Accessibility, maxContacts))
        }

        val allowRemapped = slotIds != null
        for (index in 0 until count) {
            val readResult = batch.read(index, scratchContact)
            if (readResult is Result.Err) return readResult
            val error = validateContact(scratchContact, capabilities, allowRemapped)
            if (error != null) return Result.Err(error)
            if (slotIds != null && slotIds[index] !in 0 until maxContacts) {
                return Result.Err(invalidContactError)
            }
        }

        val starts = if (scratchStartMs != null && scratchStartMs.size >= count) scratchStartMs else LongArray(count)
        val durs = if (scratchDurMs != null && scratchDurMs.size >= count) scratchDurMs else LongArray(count)
        val ends = if (scratchEndMs != null && scratchEndMs.size >= count) scratchEndMs else LongArray(count)
        val logicalIds = if (scratchLogicalIds != null && scratchLogicalIds.size >= count) scratchLogicalIds else IntArray(count)
        val timingErr = sanitizeStrokeTimingsMs(
            batch = batch,
            count = count,
            maxContacts = maxContacts,
            maxDurationMs = maxDurationMs,
            isContinuation = isContinuation,
            outStartMs = starts,
            outDurMs = durs,
            outEndMs = ends,
            outLogicalIds = logicalIds,
            scratchContact = scratchContact,
        )
        if (timingErr != null) return Result.Err(timingErr)

        return try {
            val builder = GestureDescription.Builder()
            for (index in 0 until count) {
                val readResult = batch.read(index, scratchContact)
                if (readResult is Result.Err) return readResult
                val contactId = if (slotIds != null) slotIds[index] else scratchContact.contactId
                val startMs = starts[index]
                val durMs = durs[index]

                scratchPath.rewind()
                scratchPath.moveTo(scratchContact.x.toFloat(), scratchContact.y.toFloat())
                if (scratchContact.endX != scratchContact.x || scratchContact.endY != scratchContact.y) {
                    scratchPath.lineTo(scratchContact.endX.toFloat(), scratchContact.endY.toFloat())
                }

                val previous = activeStrokes[contactId]
                val stroke = if (previous != null) {
                    previous.continueStroke(scratchPath, startMs, durMs, scratchContact.continues)
                } else {
                    GestureDescription.StrokeDescription(scratchPath, startMs, durMs, scratchContact.continues)
                }
                builder.addStroke(stroke)
                activeStrokes[contactId] = if (scratchContact.continues) stroke else null
            }
            Result.Ok(builder.build())
        } catch (_: OutOfMemoryError) {
            allocationFailure
        } catch (_: Throwable) {
            rejectedGestureBuildError
        }
    }
}
