package com.protoncracker.klicker.backend

import com.protoncracker.klicker.model.BackendPreference
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result

public data class BackendDegradation(public val preferred: BackendId, public val selected: BackendId)

/** Readiness selection; contains no running state and never dispatches. */
public class BackendSelection internal constructor(
    public val backend: ClickBackend, public val capabilities: Capabilities,
    public val preference: BackendPreference, public val degradation: BackendDegradation?,
)

/** Configuration-thread confined registry with process-lifetime probe caching.
 * RunController must not use it to switch a running backend. */
public class BackendRegistry private constructor(private val backends: Array<ClickBackend?>) {
    private val probes = arrayOfNulls<Result<Capabilities, McError>>(BackendId.entries.size)

    /** Selects pinned backend first, then fixed Root/Shizuku/Accessibility priority.
     * O(1), three bounded probes, off dispatch; caches results and may access platform
     * state. Typed Unavailable when none work; thrown/invalid probes are ProbeFailed.
     * Preference remains unchanged on fallback; caller owns immutable selection,
     * borrowing the process-lifetime backend. Never calls dispatch/release. */
    public fun select(preference: BackendPreference = BackendPreference.Automatic): Result<BackendSelection, McError> = try {
        val pinned = preferenceIds[preference.ordinal]
        if (pinned != null) {
            val result = probeResult(pinned)
            if (result is Result.Ok) return Result.Ok(BackendSelection(backends[pinned.ordinal]!!, result.value, preference, null))
            if (result is Result.Err && result.error == McError.AllocationFailed) return result
        }
        for (id in priority) {
            if (id == pinned) continue
            when (val result = probeResult(id)) {
                is Result.Ok -> return Result.Ok(BackendSelection(backends[id.ordinal]!!, result.value, preference,
                    if (pinned == null) null else BackendDegradation(pinned, id)))
                is Result.Err -> if (result.error == McError.AllocationFailed) return result
            }
        }
        Result.Err(ErrBackend.Unavailable(BackendId.Accessibility, "no_backend"))
    } catch (_: OutOfMemoryError) { allocationFailure }

    /** Reads/caches one probe, never injecting input or requesting root.
     * O(1), off dispatch; validates measurements at the external backend boundary.
     * Returns Unavailable/ProbeFailed/AllocationFailed or borrowed immutable values. */
    public fun probeResult(id: BackendId): Result<Capabilities, McError> {
        val cached = probes[id.ordinal]
        if (cached != null) return cached
        val result = try {
            val backend = backends[id.ordinal]
            if (backend == null) Result.Err(ErrBackend.Unavailable(id, "not_registered"))
            else when (val measured = backend.probe()) {
                is Result.Err -> measured
                is Result.Ok -> {
                    val cap = measured.value
                    val checked = Capabilities.create(cap.maxConcurrentContacts, cap.maxGestureDurationNanos,
                        cap.measuredCeilingCps, cap.minContactDurationNanos, cap.positionGranularityPx, cap.probedAtEpochMillis)
                    if (checked is Result.Ok) measured
                    else if (checked is Result.Err && checked.error == McError.AllocationFailed) checked
                    else Result.Err(ErrBackend.ProbeFailed(id, "invalid_probe"))
                }
            }
        } catch (_: OutOfMemoryError) { allocationFailure }
        catch (_: Throwable) { Result.Err(ErrBackend.ProbeFailed(id, "probe_threw")) }
        probes[id.ordinal] = result
        return result
    }

    /** Explicitly re-probes all registered identities, replacing cached readiness.
     * O(1), three probes; never dispatches, selects or changes a saved preference.
     * Probe errors remain per-backend values; resource failure is returned. */
    public fun reprobe(): Result<Unit, McError> {
        probes.fill(null)
        for (id in priority) {
            val result = probeResult(id)
            if (result is Result.Err && result.error == McError.AllocationFailed) return result
        }
        return success
    }

    public companion object {
        private val priority = arrayOf(BackendId.Root, BackendId.Shizuku, BackendId.Accessibility)
        private val preferenceIds = arrayOf(null, BackendId.Accessibility, BackendId.Shizuku, BackendId.Root)
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)
        private val success: Result<Unit, McError> = Result.Ok(Unit)

        /** Snapshots at most three backend references into an ordinal table.
         * O(1), rejects duplicate/broken identities/collection with Rejected, returns
         * AllocationFailed on OOM. No probes or I/O; caller owns confined registry
         * and must exclude input mutation during construction. */
        public fun create(backends: List<ClickBackend>): Result<BackendRegistry, McError> = try {
            val count = backends.size
            if (count > BackendId.entries.size || count < 0) Result.Err(ErrBackend.Rejected(null, "registry_size"))
            else {
                val indexed = arrayOfNulls<ClickBackend>(BackendId.entries.size)
                var seen = 0
                for (backend in backends) {
                    if (seen >= count) return Result.Err(ErrBackend.Rejected(null, "registry_collection"))
                    val id = when (val result = backend.id) {
                        is Result.Err -> return result
                        is Result.Ok -> result.value
                    }
                    if (indexed[id.ordinal] != null) return Result.Err(ErrBackend.Rejected(id, "duplicate_backend"))
                    indexed[id.ordinal] = backend
                    seen++
                }
                if (seen != count) Result.Err(ErrBackend.Rejected(null, "registry_collection"))
                else Result.Ok(BackendRegistry(indexed))
            }
        } catch (_: OutOfMemoryError) { allocationFailure }
        catch (_: Throwable) { Result.Err(ErrBackend.Rejected(null, "registry_identity")) }
    }
}
