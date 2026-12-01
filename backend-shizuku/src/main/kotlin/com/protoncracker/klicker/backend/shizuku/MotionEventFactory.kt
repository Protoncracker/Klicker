package com.protoncracker.klicker.backend.shizuku

import android.view.InputDevice
import android.view.MotionEvent
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ContactBuffer
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result

public const val TOUCH_ACTION_DOWN: Int = 0
public const val TOUCH_ACTION_UP: Int = 1
public const val TOUCH_ACTION_MOVE: Int = 2
public const val TOUCH_ACTION_CANCEL: Int = 3
public const val TOUCH_ACTION_POINTER_DOWN: Int = 5
public const val TOUCH_ACTION_POINTER_UP: Int = 6
public const val TOUCH_ACTION_POINTER_INDEX_SHIFT: Int = 8

private const val PHASE_MOVE_END: Int = 0
private const val PHASE_UP_NORMAL: Int = 1
private const val PHASE_DOWN: Int = 2
private const val PHASE_MOVE_ZERO: Int = 3
private const val PHASE_UP_ZERO: Int = 4

private val factorySuccess: Result<Unit, McError> = Result.Ok(Unit)
private val factoryAllocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)

/** Reusable primitive frame output holder owned by a single caller; never shared. */
public class MotionFrame private constructor(public val maxPointers: Int) {
    public var action: Int = 0
        internal set
    public var downTimeNanos: Long = 0L
        internal set
    public var eventTimeNanos: Long = 0L
        internal set
    public var pointerCount: Int = 0
        internal set
    public val pointerIds: IntArray = IntArray(maxPointers)
    public val pointerX: FloatArray = FloatArray(maxPointers)
    public val pointerY: FloatArray = FloatArray(maxPointers)

    /** Populates this holder for a single active pointer. O(1), zero allocation.
     * Mutates only this caller-owned frame; no external references are retained. */
    internal fun setSingle(
        action: Int,
        downTimeNanos: Long,
        eventTimeNanos: Long,
        pointerId: Int,
        x: Float,
        y: Float,
    ) {
        this.action = action
        this.downTimeNanos = downTimeNanos
        this.eventTimeNanos = eventTimeNanos
        this.pointerCount = 1
        this.pointerIds[0] = pointerId
        this.pointerX[0] = x
        this.pointerY[0] = y
    }

    public companion object {
        /** Allocates a reusable frame holder for 1..4096 pointers. O(maxPointers) once;
         * returns OutOfBounds or AllocationFailed on invalid capacity or OOM. */
        public fun create(maxPointers: Int): Result<MotionFrame, McError> = try {
            if (maxPointers !in 1..ContactBuffer.MAX_CAPACITY) {
                Result.Err(ErrConfig.OutOfBounds(ConfigField.Capabilities, maxPointers.toLong(), ContactBuffer.MAX_CAPACITY.toLong()))
            } else {
                Result.Ok(MotionFrame(maxPointers))
            }
        } catch (_: OutOfMemoryError) {
            factoryAllocationFailure
        }
    }
}

/** Fixed-capacity flat frame buffer and scratch workspace for zero-allocation sequencing.
 * Confined to one thread; reads copy primitives into caller-owned MotionFrame. */
public class MotionSequenceBuffer private constructor(
    public val maxPointers: Int,
    public val maxFrames: Int,
) {
    internal val frameActions = IntArray(maxFrames)
    internal val frameDownTimes = LongArray(maxFrames)
    internal val frameEventTimes = LongArray(maxFrames)
    internal val framePointerCounts = IntArray(maxFrames)
    internal val framePointerIds = IntArray(maxFrames * maxPointers)
    internal val framePointerX = FloatArray(maxFrames * maxPointers)
    internal val framePointerY = FloatArray(maxFrames * maxPointers)

    internal val scratchContact = PlannedContact()
    internal val contactX = IntArray(maxPointers)
    internal val contactY = IntArray(maxPointers)
    internal val contactEndX = IntArray(maxPointers)
    internal val contactEndY = IntArray(maxPointers)
    internal val contactStart = LongArray(maxPointers)
    internal val contactDur = LongArray(maxPointers)
    internal val contactIds = IntArray(maxPointers)
    internal val contactContinues = BooleanArray(maxPointers)
    internal val contactMoving = BooleanArray(maxPointers)
    internal val contactMoved = BooleanArray(maxPointers)
    internal val contactAlreadyDown = BooleanArray(maxPointers)
    internal val activeContacts = IntArray(maxPointers)

    private val maxEvents = maxPointers * 3
    internal val eventTimes = LongArray(maxEvents)
    internal val eventPhases = IntArray(maxEvents)
    internal val eventContactIdx = IntArray(maxEvents)

    internal val wrongIndex: Result<Unit, McError> = Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "frame_index"))
    internal val frameOverrun: Result<Unit, McError> = Result.Err(ErrBackend.Overrun(BackendId.Shizuku, maxFrames))
    internal val pointerOverrun: Result<Unit, McError> = Result.Err(ErrBackend.Overrun(BackendId.Shizuku, maxPointers))

    public var frameCount: Int = 0
        internal set

    /** Resets frame count to zero without clearing backing arrays. O(1), zero allocation. */
    public fun clear() {
        frameCount = 0
    }

    /** Copies frame at index into caller-owned out holder. O(pointerCount), zero allocation.
     * Returns Rejected for out-of-range index or Overrun if out.maxPointers is too small. */
    public fun readFrame(index: Int, out: MotionFrame): Result<Unit, McError> {
        if (index < 0 || index >= frameCount) return wrongIndex
        val count = framePointerCounts[index]
        if (count > out.maxPointers) return Result.Err(ErrBackend.Overrun(BackendId.Shizuku, out.maxPointers))
        out.action = frameActions[index]
        out.downTimeNanos = frameDownTimes[index]
        out.eventTimeNanos = frameEventTimes[index]
        out.pointerCount = count
        val base = index * maxPointers
        for (p in 0 until count) {
            out.pointerIds[p] = framePointerIds[base + p]
            out.pointerX[p] = framePointerX[base + p]
            out.pointerY[p] = framePointerY[base + p]
        }
        return factorySuccess
    }

    public companion object {
        private const val MAX_ALLOWED_FRAMES: Int = ContactBuffer.MAX_CAPACITY * 3

        /** Allocates fixed-capacity sequence storage and scratch arrays once.
         * Returns OutOfBounds for non-positive or oversized bounds, AllocationFailed on OOM.
         * Caller owns and confines this buffer to one dispatch thread. */
        public fun create(
            maxPointers: Int,
            maxFrames: Int = maxPointers * 3,
        ): Result<MotionSequenceBuffer, McError> = try {
            if (maxPointers !in 1..ContactBuffer.MAX_CAPACITY) {
                Result.Err(ErrConfig.OutOfBounds(ConfigField.Capabilities, maxPointers.toLong(), ContactBuffer.MAX_CAPACITY.toLong()))
            } else if (maxFrames !in 1..MAX_ALLOWED_FRAMES) {
                Result.Err(ErrConfig.OutOfBounds(ConfigField.Capabilities, maxFrames.toLong(), MAX_ALLOWED_FRAMES.toLong()))
            } else {
                Result.Ok(MotionSequenceBuffer(maxPointers, maxFrames))
            }
        } catch (_: OutOfMemoryError) {
            factoryAllocationFailure
        }
    }
}

/** Computes an ordered, zero-allocation touch frame sequence from a validated batch.
 * Validates capacity, contact IDs, non-negative/non-overflowing timestamps, and uniqueness.
 * When continuingIds[contactId] is true, that contact is seeded as already active and does
 * not emit a duplicate DOWN action. Returns Overrun if batch size or generated frames
 * exceed bounds, Rejected on invalid inputs. Leaves out empty on failure. */
public fun buildActionSequence(
    batch: Batch,
    capacity: Int,
    out: MotionSequenceBuffer,
    continuingIds: BooleanArray? = null,
): Result<Unit, McError> {
    out.clear()
    if (capacity <= 0) return Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "invalid_capacity"))
    if (continuingIds != null && continuingIds.size < capacity) {
        return Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "invalid_continuing_mask"))
    }
    val count = batch.size
    if (count == 0) return factorySuccess
    if (count > capacity) return Result.Err(ErrBackend.Overrun(BackendId.Shizuku, capacity))
    if (count > out.maxPointers) return out.pointerOverrun

    val sc = out.scratchContact
    for (i in 0 until count) {
        val readRes = batch.read(i, sc)
        if (readRes is Result.Err) return readRes
        val id = sc.contactId
        if (id < 0 || id >= capacity) {
            return Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "invalid_contact_id"))
        }
        val start = sc.startOffsetNanos
        val dur = sc.durationNanos
        if (start < 0L || dur < 0L) {
            return Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "negative_time"))
        }
        if (start > Long.MAX_VALUE - dur) {
            return Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "time_overflow"))
        }
        for (j in 0 until i) {
            if (out.contactIds[j] == id) {
                return Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "duplicate_contact_id"))
            }
        }
        out.contactX[i] = sc.x
        out.contactY[i] = sc.y
        out.contactEndX[i] = sc.endX
        out.contactEndY[i] = sc.endY
        out.contactStart[i] = start
        out.contactDur[i] = dur
        out.contactIds[i] = id
        out.contactContinues[i] = sc.continues
        out.contactMoving[i] = (sc.endX != sc.x || sc.endY != sc.y)
        out.contactMoved[i] = false
        out.contactAlreadyDown[i] = continuingIds != null && continuingIds[id]
    }

    var activeCount = 0
    var eventCount = 0
    for (i in 0 until count) {
        val start = out.contactStart[i]
        val dur = out.contactDur[i]
        val moving = out.contactMoving[i]
        val continues = out.contactContinues[i]
        val alreadyDown = out.contactAlreadyDown[i]

        if (alreadyDown) {
            out.activeContacts[activeCount] = i
            activeCount++
        } else {
            out.eventTimes[eventCount] = start
            out.eventPhases[eventCount] = PHASE_DOWN
            out.eventContactIdx[eventCount] = i
            eventCount++
        }

        if (dur == 0L) {
            if (moving) {
                out.eventTimes[eventCount] = start
                out.eventPhases[eventCount] = PHASE_MOVE_ZERO
                out.eventContactIdx[eventCount] = i
                eventCount++
            }
            if (!continues) {
                out.eventTimes[eventCount] = start
                out.eventPhases[eventCount] = PHASE_UP_ZERO
                out.eventContactIdx[eventCount] = i
                eventCount++
            }
        } else {
            val endTime = start + dur
            if (moving) {
                out.eventTimes[eventCount] = endTime
                out.eventPhases[eventCount] = PHASE_MOVE_END
                out.eventContactIdx[eventCount] = i
                eventCount++
            }
            if (!continues) {
                out.eventTimes[eventCount] = endTime
                out.eventPhases[eventCount] = PHASE_UP_NORMAL
                out.eventContactIdx[eventCount] = i
                eventCount++
            }
        }
    }

    sortTimelineEvents(out, eventCount)

    var currentGestureDownTime = 0L
    var idx = 0
    while (idx < eventCount) {
        val t = out.eventTimes[idx]
        val phase = out.eventPhases[idx]
        if (phase == PHASE_MOVE_END || phase == PHASE_MOVE_ZERO) {
            while (idx < eventCount && out.eventTimes[idx] == t && out.eventPhases[idx] == phase) {
                if (phase == PHASE_MOVE_ZERO) {
                    out.contactMoved[out.eventContactIdx[idx]] = true
                }
                idx++
            }
            if (activeCount > 0) {
                val res = emitSequenceFrame(out, TOUCH_ACTION_MOVE, currentGestureDownTime, t, activeCount)
                if (res is Result.Err) {
                    out.clear()
                    return res
                }
            }
        } else if (phase == PHASE_DOWN) {
            val ci = out.eventContactIdx[idx]
            val activeIdx = activeCount
            out.activeContacts[activeCount] = ci
            activeCount++
            val action = if (activeCount == 1) {
                currentGestureDownTime = t
                TOUCH_ACTION_DOWN
            } else {
                TOUCH_ACTION_POINTER_DOWN or (activeIdx shl TOUCH_ACTION_POINTER_INDEX_SHIFT)
            }
            val res = emitSequenceFrame(out, action, currentGestureDownTime, t, activeCount)
            if (res is Result.Err) {
                out.clear()
                return res
            }
            idx++
        } else {
            val ci = out.eventContactIdx[idx]
            var activeIdx = -1
            for (p in 0 until activeCount) {
                if (out.activeContacts[p] == ci) {
                    activeIdx = p
                    break
                }
            }
            if (activeIdx < 0) {
                out.clear()
                return Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "contact_not_active"))
            }
            val action = if (activeCount == 1) {
                TOUCH_ACTION_UP
            } else {
                TOUCH_ACTION_POINTER_UP or (activeIdx shl TOUCH_ACTION_POINTER_INDEX_SHIFT)
            }
            val res = emitSequenceFrame(out, action, currentGestureDownTime, t, activeCount)
            if (res is Result.Err) {
                out.clear()
                return res
            }
            for (j in activeIdx until activeCount - 1) {
                out.activeContacts[j] = out.activeContacts[j + 1]
            }
            activeCount--
            idx++
        }
    }
    return factorySuccess
}

private fun sortTimelineEvents(buf: MotionSequenceBuffer, count: Int) {
    var gap = 1
    while (gap < count / 3) gap = 3 * gap + 1
    while (gap >= 1) {
        for (i in gap until count) {
            val t = buf.eventTimes[i]
            val p = buf.eventPhases[i]
            val c = buf.eventContactIdx[i]
            var j = i
            while (j >= gap) {
                val pt = buf.eventTimes[j - gap]
                val pp = buf.eventPhases[j - gap]
                val pc = buf.eventContactIdx[j - gap]
                val greater = pt > t || (pt == t && (pp > p || (pp == p && pc > c)))
                if (!greater) break
                buf.eventTimes[j] = pt
                buf.eventPhases[j] = pp
                buf.eventContactIdx[j] = pc
                j -= gap
            }
            buf.eventTimes[j] = t
            buf.eventPhases[j] = p
            buf.eventContactIdx[j] = c
        }
        gap /= 3
    }
}

private fun emitSequenceFrame(
    buf: MotionSequenceBuffer,
    action: Int,
    downTimeNanos: Long,
    eventTimeNanos: Long,
    activeCount: Int,
): Result<Unit, McError> {
    val frameIndex = buf.frameCount
    if (frameIndex >= buf.maxFrames) return buf.frameOverrun
    buf.frameActions[frameIndex] = action
    buf.frameDownTimes[frameIndex] = downTimeNanos
    buf.frameEventTimes[frameIndex] = eventTimeNanos
    buf.framePointerCounts[frameIndex] = activeCount
    val base = frameIndex * buf.maxPointers
    for (p in 0 until activeCount) {
        val ci = buf.activeContacts[p]
        val slot = base + p
        buf.framePointerIds[slot] = buf.contactIds[ci]
        val x0 = buf.contactX[ci]
        val y0 = buf.contactY[ci]
        if (!buf.contactMoving[ci]) {
            buf.framePointerX[slot] = x0.toFloat()
            buf.framePointerY[slot] = y0.toFloat()
        } else {
            val dur = buf.contactDur[ci]
            val start = buf.contactStart[ci]
            if (dur == 0L) {
                if (buf.contactMoved[ci]) {
                    buf.framePointerX[slot] = buf.contactEndX[ci].toFloat()
                    buf.framePointerY[slot] = buf.contactEndY[ci].toFloat()
                } else {
                    buf.framePointerX[slot] = x0.toFloat()
                    buf.framePointerY[slot] = y0.toFloat()
                }
            } else if (eventTimeNanos <= start) {
                buf.framePointerX[slot] = x0.toFloat()
                buf.framePointerY[slot] = y0.toFloat()
            } else if (eventTimeNanos >= start + dur) {
                buf.framePointerX[slot] = buf.contactEndX[ci].toFloat()
                buf.framePointerY[slot] = buf.contactEndY[ci].toFloat()
            } else {
                val frac = (eventTimeNanos - start).toDouble() / dur.toDouble()
                buf.framePointerX[slot] = (x0 + (buf.contactEndX[ci] - x0) * frac).toFloat()
                buf.framePointerY[slot] = (y0 + (buf.contactEndY[ci] - y0) * frac).toFloat()
            }
        }
    }
    buf.frameCount = frameIndex + 1
    return factorySuccess
}

/** Callback sink that injects a single pooled Android MotionEvent without retaining it. */
public fun interface MotionEventInjector {
    /** Injects event into the platform. Must not retain event past return.
     * Returns Ok(Unit) on success or typed ErrBackend failure. */
    public fun inject(event: MotionEvent): Result<Unit, McError>
}

/** Preallocated Android pointer property/coordinate pool for zero-allocation dispatch.
 * Confined to the dispatch/release caller; every obtained MotionEvent is recycled once. */
public class MotionEventPool private constructor(public val capacity: Int) {
    private val properties: Array<MotionEvent.PointerProperties> = Array(capacity) {
        MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_FINGER }
    }
    private val coords: Array<MotionEvent.PointerCoords> = Array(capacity) {
        MotionEvent.PointerCoords().apply {
            pressure = 1.0f
            size = 1.0f
        }
    }
    private val overrunError: Result<Unit, McError> = Result.Err(ErrBackend.Overrun(BackendId.Shizuku, capacity))
    private val badCountError: Result<Unit, McError> = Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "pointer_count"))
    private val obtainNullError: Result<Unit, McError> = Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "motion_event_obtain_null"))
    private val lostMidRunError: Result<Unit, McError> = Result.Err(ErrBackend.LostMidRun(BackendId.Shizuku))

    /** Populates preallocated PointerProperties/PointerCoords from frame, obtains a pooled
     * MotionEvent, passes it to injector, and recycles it exactly once in finally.
     * Zero project heap allocation; returns Overrun, Rejected, LostMidRun, or AllocationFailed. */
    public fun obtainAndDispatch(
        downTimeMillis: Long,
        eventTimeMillis: Long,
        frame: MotionFrame,
        injector: MotionEventInjector,
    ): Result<Unit, McError> {
        val count = frame.pointerCount
        if (count <= 0) return badCountError
        if (count > capacity || count > frame.maxPointers) return overrunError
        for (i in 0 until count) {
            val props = properties[i]
            props.id = frame.pointerIds[i]
            props.toolType = MotionEvent.TOOL_TYPE_FINGER
            val c = coords[i]
            c.x = frame.pointerX[i]
            c.y = frame.pointerY[i]
            c.pressure = 1.0f
            c.size = 1.0f
        }
        var event: MotionEvent? = null
        return try {
            event = MotionEvent.obtain(
                downTimeMillis,
                eventTimeMillis,
                frame.action,
                count,
                properties,
                coords,
                0,
                0,
                1.0f,
                1.0f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
            if (event == null) {
                obtainNullError
            } else {
                injector.inject(event)
            }
        } catch (_: OutOfMemoryError) {
            factoryAllocationFailure
        } catch (_: Throwable) {
            lostMidRunError
        } finally {
            if (event != null) {
                try {
                    event.recycle()
                } catch (_: Throwable) {
                    // Ignore recycle exceptions; local reference prevents double-recycle.
                }
                event = null
            }
        }
    }

    public companion object {
        /** Allocates PointerProperties and PointerCoords arrays once for 1..4096 pointers.
         * Returns OutOfBounds for invalid capacity or AllocationFailed on OOM. */
        public fun create(capacity: Int): Result<MotionEventPool, McError> = try {
            if (capacity !in 1..ContactBuffer.MAX_CAPACITY) {
                Result.Err(ErrConfig.OutOfBounds(ConfigField.Capabilities, capacity.toLong(), ContactBuffer.MAX_CAPACITY.toLong()))
            } else {
                Result.Ok(MotionEventPool(capacity))
            }
        } catch (_: OutOfMemoryError) {
            factoryAllocationFailure
        }
    }
}
