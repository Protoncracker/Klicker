package com.protoncracker.klicker.model

/** Reusable primitive output holder. A reader owns it exclusively; no buffer retains it.
 * Each value describes one stationary or straight moving segment of a contact lifecycle. */
public class PlannedContact {
    public var x: Int = 0
    public var y: Int = 0
    public var endX: Int = 0
    public var endY: Int = 0
    public var startOffsetNanos: Long = 0
    public var durationNanos: Long = 0
    public var contactId: Int = 0
    public var continues: Boolean = false
}

/** Fixed storage. Records are borrowed by copying into a caller-owned holder.
 * Construct and use on one thread; even read operations refuse other threads. */
public open class ContactBuffer internal constructor(public val capacity: Int) {
    private val owner = Thread.currentThread()
    private val x = IntArray(capacity)
    private val y = IntArray(capacity)
    private val endX = IntArray(capacity)
    private val endY = IntArray(capacity)
    private val offsets = LongArray(capacity)
    private val durations = LongArray(capacity)
    private val ids = IntArray(capacity)
    private val continuation = BooleanArray(capacity)
    private val full: Result<Unit, McError> = Result.Err(ErrBackend.Overrun(null, capacity))
    private val wrongIndex: Result<Unit, McError> = Result.Err(ErrBackend.Rejected(null, "buffer_index"))
    private val wrongThread: Result<Unit, McError> = Result.Err(ErrBackend.Rejected(null, "buffer_owner"))
    @Volatile public var size: Int = 0
        private set

    /** Resets the cursor on the owner thread. O(1), no allocation, no array clearing;
     * returns Rejected for another thread and leaves all state unchanged. */
    public fun clear(): Result<Unit, McError> {
        if (Thread.currentThread() !== owner) return wrongThread
        size = 0
        return success
    }

    /** Appends already-validated primitives. O(1), zero allocation, no growth.
     * Returns Overrun at capacity or Rejected for another thread; refusal is atomic.
     * Stored primitives remain owned until clear; no external reference is retained. */
    public fun append(x: Int, y: Int, endX: Int, endY: Int, startOffsetNanos: Long,
        durationNanos: Long, contactId: Int, continues: Boolean): Result<Unit, McError> {
        if (Thread.currentThread() !== owner) return wrongThread
        val index = size
        if (index == capacity) return full
        this.x[index] = x
        this.y[index] = y
        this.endX[index] = endX
        this.endY[index] = endY
        offsets[index] = startOffsetNanos
        durations[index] = durationNanos
        ids[index] = contactId
        continuation[index] = continues
        size = index + 1
        return success
    }

    /** Copies an initialized record into caller-owned output; no borrowed arrays escape.
     * O(1), zero allocation. Bad index/owner returns Rejected without changing output. */
    public fun read(index: Int, output: PlannedContact): Result<Unit, McError> {
        if (Thread.currentThread() !== owner) return wrongThread
        if (index < 0 || index >= size) return wrongIndex
        output.x = x[index]
        output.y = y[index]
        output.endX = endX[index]
        output.endY = endY[index]
        output.startOffsetNanos = offsets[index]
        output.durationNanos = durations[index]
        output.contactId = ids[index]
        output.continues = continuation[index]
        return success
    }

    public companion object {
        public const val MAX_CAPACITY: Int = 4096
        private val success: Result<Unit, McError> = Result.Ok(Unit)

        /** Allocates 1..4096 slots on the calling thread; no capability is clamped.
         * Returns OutOfBounds/AllocationFailed. O(N) once, caller owns storage. */
        public fun create(capacity: Int): Result<ContactBuffer, McError> = modelResult {
            if (capacity !in 1..MAX_CAPACITY) return@modelResult invalid(ConfigField.Capabilities, capacity.toLong(), MAX_CAPACITY.toLong())
            Result.Ok(ContactBuffer(capacity))
        }
    }
}

/** Batch storage shares exactly the contact layout and confinement contract. */
public class BatchBuffer private constructor(capacity: Int) : ContactBuffer(capacity) {
    public companion object {
        /** Allocates 1..4096 batch slots; returns OutOfBounds/AllocationFailed.
         * O(N) once, calling thread owns the result for its entire lifetime. */
        public fun create(capacity: Int): Result<BatchBuffer, McError> = modelResult {
            if (capacity !in 1..MAX_CAPACITY) return@modelResult invalid(ConfigField.Capabilities, capacity.toLong(), MAX_CAPACITY.toLong())
            Result.Ok(BatchBuffer(capacity))
        }
    }
}
