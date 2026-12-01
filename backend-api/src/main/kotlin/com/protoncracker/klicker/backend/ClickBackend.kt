package com.protoncracker.klicker.backend

import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result

public typealias Batch = BatchBuffer

public interface ClickBackend {
    public val id: Result<BackendId, McError>

    /** Probes runtime measurements; returns typed unavailable/probe/resource failure.
     * Off dispatch, may access platform state. Caller owns immutable Capabilities;
     * no hardcoded platform limit or privilege acquisition is permitted. */
    public fun probe(): Result<Capabilities, McError>

    /** Borrows a validated batch only until return; never retains its buffer.
     * Registers all contacts atomically BEFORE platform injection; completion clears
     * the captured generation. Returns Rejected/Overrun/NotRunning; errors leave
     * registrations available to release. Steady-state allocation budget is zero. */
    public fun dispatch(batch: Batch): Result<Unit, McError>

    /** Lifts all open contacts; idempotent and safe from any thread/exit path.
     * Returns ReleaseFailed with outstanding IDs when release is unconfirmed.
     * Success leaves no owned contact; failure retains ledger entries for retry. */
    public fun release(): Result<Unit, McError>
}

public fun interface ContactReleaser {
    /** Attempts one registered physical lift. Returns typed failure or confirmed
     * Unit; may access the platform. Must not retain/clear unrelated contacts. */
    public fun release(contactId: Int): Result<Unit, McError>
}
