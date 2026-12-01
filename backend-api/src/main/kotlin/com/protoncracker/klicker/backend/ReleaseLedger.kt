package com.protoncracker.klicker.backend

import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ContactBuffer
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import java.util.Collections

/** Reusable token output. Copy generation before a callback is scheduled; holders
 * are caller-owned and must never be shared or retained as changing callback input. */
public class ContactToken {
    public var generation: Long = 0
        internal set
}

/** Contact IDs name fixed slots 0..capacity-1; generations prevent late callbacks
 * from clearing a newer contact in a reused slot. All state mutation is synchronized. */
public class ReleaseLedger private constructor(private val capacity: Int, private val backend: BackendId) {
    private val monitor = java.lang.Object()
    private val open = BooleanArray(capacity)
    private val generations = LongArray(capacity)
    private val staged = IntArray(capacity)
    private var stagingEpoch = 0
    private val releaseIds = IntArray(capacity)
    private val releaseGenerations = LongArray(capacity)
    private var releaseOwner: Thread? = null
    private val rejected: Result<Unit, McError> = Result.Err(ErrBackend.Rejected(backend, "ledger_state"))
    private val full: Result<Unit, McError> = Result.Err(ErrBackend.Overrun(backend, capacity))
    @Volatile public var openCount: Int = 0
        private set

    /** Atomically registers a closed slot before injection, incrementing its token.
     * O(1), zero allocation. Duplicate/bad slot, release in progress or generation
     * exhaustion returns Rejected; full storage returns Overrun. No refusal mutates
     * open state. Ledger retains ownership until clear or confirmed release. */
    public fun register(contactId: Int): Result<Unit, McError> = synchronized(monitor) {
        if (releaseOwner != null || contactId !in 0 until capacity || open[contactId] || generations[contactId] == Long.MAX_VALUE) rejected
        else if (openCount == capacity) full
        else {
            generations[contactId]++
            open[contactId] = true
            openCount++
            success
        }
    }

    /** Atomically registers the first count IDs, all or none. O(k), k<=capacity;
     * zero allocation. Duplicate/invalid IDs or state returns Rejected, excess
     * capacity Overrun. Caller excludes input mutation; primitive IDs are copied.
     * Staging epoch rollover resets bounded scratch storage, O(capacity) rarely. */
    public fun register(contactIds: IntArray, count: Int): Result<Unit, McError> = synchronized(monitor) {
        if (releaseOwner != null || count < 0 || count > contactIds.size) return@synchronized rejected
        if (count > capacity - openCount) return@synchronized full
        if (stagingEpoch == Int.MAX_VALUE) { staged.fill(0); stagingEpoch = 0 }
        stagingEpoch++
        for (index in 0 until count) {
            val id = contactIds[index]
            if (id !in 0 until capacity || open[id] || staged[id] == stagingEpoch || generations[id] == Long.MAX_VALUE) return@synchronized rejected
            staged[id] = stagingEpoch
            releaseIds[index] = id
        }
        for (index in 0 until count) {
            val id = releaseIds[index]
            generations[id]++
            open[id] = true
        }
        openCount += count
        success
    }

    /** Copies the current generation into caller-owned output, including a closed
     * slot for idempotent clear. O(1), zero allocation, Rejected for invalid ID.
     * Caller copies the primitive immediately; no output reference is retained. */
    public fun token(contactId: Int, output: ContactToken): Result<Unit, McError> = synchronized(monitor) {
        if (contactId !in 0 until capacity) rejected
        else { output.generation = generations[contactId]; success }
    }

    /** Confirms completion only for the captured generation. O(1), zero allocation;
     * bad/stale token returns Rejected, repeated matching completion succeeds.
     * May run on a callback thread during release, without waiting for platform I/O. */
    public fun clear(contactId: Int, generation: Long): Result<Unit, McError> = synchronized(monitor) {
        if (contactId !in 0 until capacity || generation != generations[contactId]) rejected
        else {
            if (open[contactId]) { open[contactId] = false; openCount-- }
            success
        }
    }

    /** Serializes concurrent release callers; lifts outside the state monitor so
     * completion callbacks cannot deadlock. O(capacity), capacity<=4096. Blocks
     * registration until all snapshot lifts finish. Retains unconfirmed contacts;
     * returns ReleaseFailed/AllocationFailed, Rejected for recursive/interrupted
     * release. Callback throwables become failures; every exit releases the waiter
     * barrier. Failure reporting may allocate; register/clear never do. */
    public fun release(releaser: ContactReleaser): Result<Unit, McError> {
        var count = 0
        synchronized(monitor) {
            while (releaseOwner != null) {
                if (releaseOwner === Thread.currentThread()) return rejected
                try { monitor.wait() }
                catch (_: InterruptedException) { Thread.currentThread().interrupt(); return rejected }
            }
            if (openCount == 0) return success
            releaseOwner = Thread.currentThread()
            for (id in 0 until capacity) if (open[id]) {
                releaseIds[count] = id
                releaseGenerations[count] = generations[id]
                count++
            }
        }
        try {
            for (index in 0 until count) {
                val id = releaseIds[index]
                val result = try { releaser.release(id) } catch (_: Throwable) { rejected }
                if (result is Result.Ok) clear(id, releaseGenerations[index])
            }
            return synchronized(monitor) {
                if (openCount == 0) success
                else {
                    val pending = ArrayList<Int>(openCount)
                    for (id in 0 until capacity) if (open[id]) pending.add(id)
                    Result.Err(ErrBackend.ReleaseFailed(backend, Collections.unmodifiableList(pending)))
                }
            }
        } catch (_: OutOfMemoryError) {
            return allocationFailure
        } finally {
            synchronized(monitor) { releaseOwner = null; monitor.notifyAll() }
        }
    }

    public companion object {
        private val success: Result<Unit, McError> = Result.Ok(Unit)
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)

        /** Allocates fixed slots directly from probed contact capacity, without
         * clamping. O(capacity), 1..4096; returns OutOfBounds/AllocationFailed.
         * Caller owns this ledger; operations are safe from all threads. */
        public fun create(capabilities: Capabilities, backend: BackendId): Result<ReleaseLedger, McError> = try {
            val capacity = capabilities.maxConcurrentContacts
            if (capacity !in 1..ContactBuffer.MAX_CAPACITY) Result.Err(ErrConfig.OutOfBounds(ConfigField.Capabilities, capacity.toLong(), ContactBuffer.MAX_CAPACITY.toLong()))
            else Result.Ok(ReleaseLedger(capacity, backend))
        } catch (_: OutOfMemoryError) { allocationFailure }
    }
}
