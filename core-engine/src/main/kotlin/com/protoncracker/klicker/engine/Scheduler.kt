package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result

/** Borrowed scheduler result; copy value before calling the same Scheduler again. */
public class ScheduleValue internal constructor() {
    public var value: Long = 0
        internal set
}

/** Pure arithmetic apart from a reusable output holder; confined to one run thread. */
public class Scheduler private constructor() {
    private val output = ScheduleValue()
    private val computed: Result<ScheduleValue, McError> = Result.Ok(output)
    private val invalid: Result<ScheduleValue, McError> = Result.Err(ErrConfig.OutOfBounds(ConfigField.Duration, -1, Long.MAX_VALUE))

    /** Accepts nonnegative index and positive period; start may be signed nanoTime.
     * O(1), zero allocation. Unrepresentable product or sum returns cached OutOfBounds.
     * Computes from start every time, retains no prior deadline, borrows output until
     * the next call. No clock access, external side effect or ownership transfer. */
    public fun nextDeadline(runStartNanos: Long, index: Long, periodNanos: Long): Result<ScheduleValue, McError> {
        if (index < 0 || periodNanos <= 0 || index > Long.MAX_VALUE / periodNanos) return invalid
        val offset = index * periodNanos
        if (runStartNanos > Long.MAX_VALUE - offset) return invalid
        output.value = runStartNanos + offset
        return computed
    }

    /** Floors elapsed time to the current index so callers skip missed contacts.
     * Before-start/backward time yields zero; positive elapsed overflow or nonpositive
     * period returns cached OutOfBounds. O(1), zero allocation; same borrowed lifetime
     * and no external effects as nextDeadline. Caller owns monotonic-clock policy. */
    public fun indexForNow(runStartNanos: Long, nowNanos: Long, periodNanos: Long): Result<ScheduleValue, McError> {
        if (periodNanos <= 0) return invalid
        if (nowNanos < runStartNanos) {
            output.value = 0
            return computed
        }
        if (runStartNanos < 0 && nowNanos > Long.MAX_VALUE + runStartNanos) return invalid
        output.value = (nowNanos - runStartNanos) / periodNanos
        return computed
    }

    public companion object {
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)

        /** Allocates reusable arithmetic results. O(1), no external effects;
         * returns AllocationFailed on OOM, caller owns and confines the scheduler. */
        public fun create(): Result<Scheduler, McError> = try {
            Result.Ok(Scheduler())
        } catch (_: OutOfMemoryError) {
            allocationFailure
        }
    }
}
