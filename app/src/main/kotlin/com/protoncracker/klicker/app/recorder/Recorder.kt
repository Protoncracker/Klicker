package com.protoncracker.klicker.app.recorder

import com.protoncracker.klicker.model.ErrRecord
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.RecordedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen
import java.util.ArrayList

/** Outcome returned by [Recorder.stopPreservingPartial] including limit-truncation status. */
public data class CaptureOutcome(
    public val macro: Macro,
    public val truncatedAtLimit: Boolean,
)

/**
 * Pure-JVM bounded gesture recorder storing contacts in preallocated primitive arrays.
 *
 * All touch ingestion methods ([recordContact], [onTouchDown], [onTouchMove], [onTouchUp])
 * avoid heap allocation once constructed.
 */
public class Recorder {
    private val lock = Any()
    private val xs = IntArray(Macro.MAX_CONTACTS)
    private val ys = IntArray(Macro.MAX_CONTACTS)
    private val offsets = LongArray(Macro.MAX_CONTACTS)
    private val durations = LongArray(Macro.MAX_CONTACTS)

    private val okUnit: Result<Unit, McError> = Result.Ok(Unit)
    private val abortedError: Result<Unit, McError> = Result.Err(ErrRecord.Aborted)
    private val limitReachedError: Result<Unit, McError> = Result.Err(ErrRecord.LimitReached(Macro.MAX_CONTACTS))

    private var captureScreen: Screen? = null
    private var sessionStartNanos: Long = 0L
    private var activeTouchDown: Boolean = false
    private var activeStartIndex: Int = -1
    private var activeDownNanos: Long = 0L
    private var hasMovedInGesture: Boolean = false
    private var lastSampledX: Int = 0
    private var lastSampledY: Int = 0
    private var lastSampledNanos: Long = 0L
    private var lastPartialMacro: Macro? = null

    @Volatile
    public var isRecording: Boolean = false
        private set

    @Volatile
    public var contactCount: Int = 0
        private set

    @Volatile
    public var limitReached: Boolean = false
        private set

    /**
     * Begins a fresh recording session bounded to [screen] starting at [startNanos].
     *
     * Inputs: [screen] positive screen dimensions; [startNanos] monotonic session origin.
     * Returns: `Result.Ok(Unit)` after resetting session state.
     * Errors: none.
     * Side effects: clears any unconsumed partial macro and resets preallocated cursor state.
     * Invariants: [contactCount] is `0`, [limitReached] is `false`, and [isRecording] is `true` upon return.
     * Ownership/lifetime: [screen] is immutable; preallocated arrays remain owned by this [Recorder].
     */
    public fun start(screen: Screen, startNanos: Long = System.nanoTime()): Result<Unit, McError> {
        synchronized(lock) {
            captureScreen = screen
            sessionStartNanos = startNanos
            contactCount = 0
            limitReached = false
            activeTouchDown = false
            activeStartIndex = -1
            activeDownNanos = 0L
            hasMovedInGesture = false
            lastSampledX = 0
            lastSampledY = 0
            lastSampledNanos = 0L
            lastPartialMacro = null
            isRecording = true
            return okUnit
        }
    }

    /**
     * Appends a single contact while enforcing screen bounds, monotonic offsets, and capacity limit.
     *
     * Inputs: raw [x], [y], [offsetNanos] relative to session start, and [durationNanos].
     * Returns: `Result.Ok(Unit)` if stored, or `Result.Err(ErrRecord.Aborted)` / `ErrRecord.LimitReached`.
     * Errors:
     * - [ErrRecord.Aborted] when no recording session is active.
     * - [ErrRecord.LimitReached] when [Macro.MAX_CONTACTS] is already reached (sets [limitReached] = `true`).
     * Side effects: writes into preallocated primitive arrays and increments [contactCount].
     * Invariants: zero heap allocation; coordinates clamped to `[0, width) x [0, height)`; offsets non-decreasing.
     * Ownership/lifetime: primitive values copied into internal arrays.
     */
    public fun recordContact(
        x: Int,
        y: Int,
        offsetNanos: Long,
        durationNanos: Long,
    ): Result<Unit, McError> {
        synchronized(lock) {
            val screen = captureScreen
            if (!isRecording || screen == null) {
                return abortedError
            }
            if (contactCount >= Macro.MAX_CONTACTS) {
                limitReached = true
                return limitReachedError
            }
            appendContactLocked(screen, x, y, offsetNanos, durationNanos)
            return okUnit
        }
    }

    /**
     * Handles pointer-down input during an active recording session with zero heap allocation.
     *
     * Inputs: raw screen coordinates [x], [y] and monotonic timestamp [eventNanos].
     * Returns: nothing.
     * Errors: none; ignores input when not recording, or marks [limitReached] when full.
     * Side effects: records initial contact slot and initializes active gesture tracking.
     * Invariants: coordinates are clamped to capture screen; offsets remain non-decreasing.
     * Ownership/lifetime: primitive fields only.
     */
    public fun onTouchDown(x: Float, y: Float, eventNanos: Long) {
        synchronized(lock) {
            val screen = captureScreen
            if (!isRecording || screen == null) return
            if (contactCount >= Macro.MAX_CONTACTS) {
                limitReached = true
                return
            }
            val cx = clampCoord(x.toInt(), screen.width)
            val cy = clampCoord(y.toInt(), screen.height)
            val relNanos = eventNanos - sessionStartNanos
            val idx = appendContactLocked(screen, cx, cy, relNanos, MIN_DURATION_NANOS)
            activeTouchDown = true
            activeStartIndex = idx
            activeDownNanos = eventNanos
            hasMovedInGesture = false
            lastSampledX = cx
            lastSampledY = cy
            lastSampledNanos = eventNanos
        }
    }

    /**
     * Handles pointer-move input during an active gesture, sampling moved points without heap allocation.
     *
     * Inputs: raw screen coordinates [x], [y] and monotonic timestamp [eventNanos].
     * Returns: nothing.
     * Errors: none; stops sampling and sets [limitReached] if [Macro.MAX_CONTACTS] is reached.
     * Side effects: appends sampled move contacts when displacement exceeds sampling thresholds.
     * Invariants: zero allocation; preserves monotonic offsets.
     * Ownership/lifetime: primitive fields only.
     */
    public fun onTouchMove(x: Float, y: Float, eventNanos: Long) {
        synchronized(lock) {
            val screen = captureScreen
            if (!isRecording || screen == null || !activeTouchDown) return
            if (contactCount >= Macro.MAX_CONTACTS) {
                limitReached = true
                return
            }
            val cx = clampCoord(x.toInt(), screen.width)
            val cy = clampCoord(y.toInt(), screen.height)
            val dx = cx - lastSampledX
            val dy = cy - lastSampledY
            val distSq = dx * dx + dy * dy
            if (distSq < MOVE_THRESHOLD_PX_SQ) return
            val dt = eventNanos - lastSampledNanos
            if (dt < MIN_MOVE_INTERVAL_NANOS && distSq < LARGE_MOVE_PX_SQ) return

            val relNanos = eventNanos - sessionStartNanos
            appendContactLocked(screen, cx, cy, relNanos, MIN_DURATION_NANOS)
            hasMovedInGesture = true
            lastSampledX = cx
            lastSampledY = cy
            lastSampledNanos = eventNanos
        }
    }

    /**
     * Completes an active touch gesture on pointer-up or cancel without heap allocation.
     *
     * Inputs: raw screen coordinates [x], [y] and monotonic timestamp [eventNanos].
     * Returns: `Result.Ok(Unit)` or `Result.Err(ErrRecord.Aborted)` / `ErrRecord.LimitReached`.
     * Errors:
     * - [ErrRecord.Aborted] if no session is active.
     * - [ErrRecord.LimitReached] if capacity was hit before or during finalization.
     * Side effects: updates tap hold duration for stationary taps or appends final move point.
     * Invariants: clears active touch tracking on return; zero allocation.
     * Ownership/lifetime: primitive fields only.
     */
    public fun onTouchUp(x: Float, y: Float, eventNanos: Long): Result<Unit, McError> {
        synchronized(lock) {
            val screen = captureScreen
            if (!isRecording || screen == null) {
                activeTouchDown = false
                return abortedError
            }
            if (limitReached) {
                activeTouchDown = false
                return limitReachedError
            }
            if (!activeTouchDown) {
                return okUnit
            }
            val cx = clampCoord(x.toInt(), screen.width)
            val cy = clampCoord(y.toInt(), screen.height)
            if (!hasMovedInGesture && activeStartIndex in 0 until contactCount) {
                val held = eventNanos - activeDownNanos
                durations[activeStartIndex] = clampDuration(offsets[activeStartIndex], held)
                activeTouchDown = false
                return okUnit
            }
            activeTouchDown = false
            if (cx != lastSampledX || cy != lastSampledY) {
                if (contactCount >= Macro.MAX_CONTACTS) {
                    limitReached = true
                    return limitReachedError
                }
                val relNanos = eventNanos - sessionStartNanos
                appendContactLocked(screen, cx, cy, relNanos, MIN_DURATION_NANOS)
            }
            return okUnit
        }
    }

    /**
     * Stops the current recording and constructs a validated [Macro].
     *
     * Inputs: [id] filesystem-safe macro ID and [name] display name.
     * Returns: `Result.Ok(Macro)` when within capacity, or `Result.Err(McError)` on empty/abort/limit/validation error.
     * Errors:
     * - [ErrRecord.Aborted] if not recording.
     * - [ErrRecord.Empty] if zero contacts were captured.
     * - [ErrRecord.LimitReached] if [limitReached] was triggered (partial 10,000-contact macro is saved for [consumeLastPartialMacro]).
     * Side effects: ends recording session; retains partial macro on limit truncation until consumed or reset.
     * Invariants: caller owns the returned immutable [Macro].
     * Ownership/lifetime: returned [Macro] owns an immutable snapshot of captured contacts.
     */
    public fun stop(id: String, name: String): Result<Macro, McError> {
        return when (val outcome = stopPreservingPartial(id, name)) {
            is Result.Err -> outcome
            is Result.Ok -> {
                if (outcome.value.truncatedAtLimit) {
                    synchronized(lock) {
                        lastPartialMacro = outcome.value.macro
                    }
                    Result.Err(ErrRecord.LimitReached(Macro.MAX_CONTACTS))
                } else {
                    Result.Ok(outcome.value.macro)
                }
            }
        }
    }

    /**
     * Stops the current recording and returns both the validated [Macro] and truncation flag.
     *
     * Inputs: [id] filesystem-safe macro ID and [name] display name.
     * Returns: `Result.Ok(CaptureOutcome)` containing the captured [Macro] (up to 10,000 contacts) and [CaptureOutcome.truncatedAtLimit].
     * Errors: [ErrRecord.Aborted], [ErrRecord.Empty], or [Macro.create] validation errors.
     * Side effects: terminates the active recording session.
     * Invariants: preserves all captured contacts even when [CaptureOutcome.truncatedAtLimit] is `true`.
     * Ownership/lifetime: caller owns the returned [CaptureOutcome] and [Macro].
     */
    public fun stopPreservingPartial(id: String, name: String): Result<CaptureOutcome, McError> {
        synchronized(lock) {
            val screen = captureScreen
            if (!isRecording || screen == null) {
                return Result.Err(ErrRecord.Aborted)
            }
            isRecording = false
            activeTouchDown = false
            val count = contactCount
            if (count <= 0) {
                return Result.Err(ErrRecord.Empty)
            }
            val list = ArrayList<RecordedContact>(count)
            for (i in 0 until count) {
                list.add(
                    RecordedContact(
                        offsetNanos = offsets[i],
                        point = Point(xs[i], ys[i]),
                        durationNanos = durations[i],
                    ),
                )
            }
            val wasTruncated = limitReached
            return when (val created = Macro.create(id, name, screen.width.toLong(), screen.height.toLong(), list, 1)) {
                is Result.Err -> created
                is Result.Ok -> Result.Ok(CaptureOutcome(created.value, wasTruncated))
            }
        }
    }

    /**
     * Retrieves and clears the partial [Macro] preserved when [stop] hit [ErrRecord.LimitReached].
     *
     * Inputs: none.
     * Returns: preserved [Macro], or `null` if none is stored.
     * Errors: none.
     * Side effects: clears internal [lastPartialMacro] reference so it is consumed once.
     * Invariants: at most one consumer receives a given partial macro.
     * Ownership/lifetime: ownership transfers to caller.
     */
    public fun consumeLastPartialMacro(): Macro? {
        synchronized(lock) {
            val macro = lastPartialMacro
            lastPartialMacro = null
            return macro
        }
    }

    /**
     * Aborts any active recording and discards all buffered contacts and partial macros.
     *
     * Inputs: none.
     * Returns: nothing.
     * Errors: none.
     * Side effects: resets recording flags, cursor, and partial macro reference.
     * Invariants: safe to call repeatedly or when idle.
     * Ownership/lifetime: internal buffers remain owned by this [Recorder].
     */
    public fun cancel() {
        synchronized(lock) {
            isRecording = false
            contactCount = 0
            limitReached = false
            activeTouchDown = false
            activeStartIndex = -1
            hasMovedInGesture = false
            lastPartialMacro = null
            captureScreen = null
        }
    }

    private fun appendContactLocked(
        screen: Screen,
        x: Int,
        y: Int,
        rawOffsetNanos: Long,
        rawDurationNanos: Long,
    ): Int {
        val idx = contactCount
        val clampedX = clampCoord(x, screen.width)
        val clampedY = clampCoord(y, screen.height)
        val nonNegOffset = if (rawOffsetNanos < 0L) 0L else rawOffsetNanos
        val monotonicOffset = if (idx > 0 && nonNegOffset < offsets[idx - 1]) {
            offsets[idx - 1]
        } else {
            nonNegOffset
        }
        val clampedDuration = clampDuration(monotonicOffset, rawDurationNanos)
        xs[idx] = clampedX
        ys[idx] = clampedY
        offsets[idx] = monotonicOffset
        durations[idx] = clampedDuration
        contactCount = idx + 1
        return idx
    }

    private fun clampCoord(value: Int, limit: Int): Int {
        if (value < 0) return 0
        if (value >= limit) return limit - 1
        return value
    }

    private fun clampDuration(offsetNanos: Long, rawDurationNanos: Long): Long {
        val atLeastMin = if (rawDurationNanos < MIN_DURATION_NANOS) MIN_DURATION_NANOS else rawDurationNanos
        val maxAllowed = Long.MAX_VALUE - offsetNanos
        return if (atLeastMin > maxAllowed) maxAllowed else atLeastMin
    }

    private companion object {
        private const val MIN_DURATION_NANOS: Long = 1_000_000L
        private const val MOVE_THRESHOLD_PX_SQ: Int = 16
        private const val LARGE_MOVE_PX_SQ: Int = 256
        private const val MIN_MOVE_INTERVAL_NANOS: Long = 8_000_000L
    }
}
