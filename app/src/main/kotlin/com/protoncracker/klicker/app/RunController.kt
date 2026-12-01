package com.protoncracker.klicker.app

import com.protoncracker.klicker.app.diagnostics.EventRing
import com.protoncracker.klicker.app.permissions.Capability
import com.protoncracker.klicker.app.permissions.LossAction
import com.protoncracker.klicker.app.permissions.LossPolicy
import com.protoncracker.klicker.app.resilience.RunMarker
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.BackendRegistry
import com.protoncracker.klicker.backend.BackendSelection
import com.protoncracker.klicker.backend.ClickBackend
import com.protoncracker.klicker.backend.root.RootBackend
import com.protoncracker.klicker.model.ClickMode
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.ErrResilience
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.RunConfig
import com.protoncracker.klicker.model.RunState
import com.protoncracker.klicker.model.Screen
import com.protoncracker.klicker.model.Validated
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

public data class RunSnapshot(
    public val state: RunState,
    public val selectedBackend: BackendId?,
    public val activeProfileId: String?,
    public val activeMode: ClickMode?,
    public val contactCount: Long,
    public val elapsedNanos: Long,
    public val measuredCps: Double,
    public val lastError: McError?,
    public val emergencyStopReason: String?,
)

/** Sole writer of RunState and single coordinator for arming, starting, pausing, stopping, and releasing contacts. */
public class RunController(
    private val registry: BackendRegistry,
    private val runMarker: RunMarker,
    private val eventRing: EventRing? = null,
    private val clockNanos: () -> Long = System::nanoTime,
    private val seedSupplier: () -> Long = System::nanoTime,
) {
    private val stateLock = Any()

    private val _snapshotFlow: MutableStateFlow<RunSnapshot> = MutableStateFlow(
        RunSnapshot(
            state = RunState.Idle,
            selectedBackend = null,
            activeProfileId = null,
            activeMode = null,
            contactCount = 0L,
            elapsedNanos = 0L,
            measuredCps = 0.0,
            lastError = null,
            emergencyStopReason = null,
        ),
    )
    public val snapshotFlow: StateFlow<RunSnapshot> = _snapshotFlow.asStateFlow()

    public val pulseRing: ContactPulseRing = ContactPulseRing()

    /** Returns the currently armed or active [RunConfig] under lock, or `null` if none is armed. */
    public fun currentArmedConfig(): RunConfig? = synchronized(stateLock) {
        armedConfig?.value
    }

    private var currentState: RunState = RunState.Idle
    private var armedConfig: Validated<RunConfig>? = null
    private var armedScreen: Screen? = null
    private var armedSelection: BackendSelection? = null
    private var armedBackendId: BackendId? = null
    private var armedProfileId: String? = null

    private var activeThread: DispatchThread? = null
    private var activeBackend: ClickBackend? = null
    private var activeBackendId: BackendId? = null
    private var activeGeneration: Long = 0L
    private var stoppingTerminalError: McError? = null

    private val threadListener = object : DispatchThread.CompletionListener {
        override fun onCompleted(
            generation: Long,
            totalContacts: Long,
            elapsedNanos: Long,
            measuredCps: Double,
        ) {
            synchronized(stateLock) {
                if (generation != activeGeneration) return
                if (currentState == RunState.Stopping) {
                    val cur = _snapshotFlow.value
                    _snapshotFlow.value = cur.copy(
                        contactCount = totalContacts,
                        elapsedNanos = elapsedNanos,
                        measuredCps = measuredCps,
                    )
                    return
                }
                activeGeneration++
                activeThread = null
                activeBackend = null
                activeBackendId = null
                currentState = RunState.Idle
                val cur = _snapshotFlow.value
                _snapshotFlow.value = cur.copy(
                    state = RunState.Idle,
                    contactCount = totalContacts,
                    elapsedNanos = elapsedNanos,
                    measuredCps = measuredCps,
                    lastError = null,
                )
            }
        }

        override fun onFailed(
            generation: Long,
            error: McError,
            totalContacts: Long,
            elapsedNanos: Long,
            measuredCps: Double,
        ) {
            synchronized(stateLock) {
                if (generation != activeGeneration) return
                if (currentState == RunState.Stopping) {
                    stoppingTerminalError = error
                    val cur = _snapshotFlow.value
                    _snapshotFlow.value = cur.copy(
                        contactCount = totalContacts,
                        elapsedNanos = elapsedNanos,
                        measuredCps = measuredCps,
                    )
                    return
                }
                activeGeneration++
                activeThread = null
                activeBackend = null
                activeBackendId = null
                currentState = RunState.Failed
                val cur = _snapshotFlow.value
                _snapshotFlow.value = cur.copy(
                    state = RunState.Failed,
                    contactCount = totalContacts,
                    elapsedNanos = elapsedNanos,
                    measuredCps = measuredCps,
                    lastError = error,
                )
            }
            eventRing?.recordError("RunController", "dispatch_failed:$error")
        }
    }

    /** Validates [config] against a probed backend for [screen] and transitions Idle/Armed/Failed -> Armed.
     * Inputs: raw RunConfig, target Screen, optional Profile id.
     * Returns: Result.Ok(Unit) or ErrBackend / ErrConfig / ErrPermission / AllocationFailed.
     * Side effects: updates snapshotFlow to RunState.Armed.
     * Invariants: never transitions to RunState.Running; refuses if a run is currently active. */
    public fun arm(
        config: RunConfig,
        screen: Screen,
        profileId: String? = null,
    ): Result<Unit, McError> {
        synchronized(stateLock) {
            if (isActiveState(currentState)) {
                return Result.Err(ErrBackend.Rejected(activeBackendId, "illegal_state_${currentState.name.lowercase()}"))
            }
        }

        val selection = when (val sel = registry.select(config.backendPreference)) {
            is Result.Err -> return sel
            is Result.Ok -> sel.value
        }
        val backendId = when (val idRes = selection.backend.id) {
            is Result.Err -> return idRes
            is Result.Ok -> idRes.value
        }
        val validated = when (val valRes = config.validate(selection.capabilities, screen)) {
            is Result.Err -> return valRes
            is Result.Ok -> valRes.value
        }

        synchronized(stateLock) {
            if (isActiveState(currentState)) {
                return Result.Err(ErrBackend.Rejected(activeBackendId, "illegal_state_${currentState.name.lowercase()}"))
            }
            armedConfig = validated
            armedScreen = screen
            armedSelection = selection
            armedBackendId = backendId
            armedProfileId = profileId
            currentState = RunState.Armed
            _snapshotFlow.value = RunSnapshot(
                state = RunState.Armed,
                selectedBackend = backendId,
                activeProfileId = profileId,
                activeMode = config.mode,
                contactCount = 0L,
                elapsedNanos = 0L,
                measuredCps = 0.0,
                lastError = null,
                emergencyStopReason = null,
            )
        }
        return Result.Ok(Unit)
    }

    /** Clears any armed configuration and returns Idle/Armed/Failed -> Idle.
     * Inputs: none.
     * Returns: Result.Ok(Unit) or ErrBackend.Rejected when a run is active.
     * Side effects: clears armed references and updates snapshotFlow to Idle. */
    public fun disarm(): Result<Unit, McError> = synchronized(stateLock) {
        if (isActiveState(currentState)) {
            return@synchronized Result.Err(
                ErrBackend.Rejected(activeBackendId, "illegal_state_${currentState.name.lowercase()}"),
            )
        }
        armedConfig = null
        armedScreen = null
        armedSelection = null
        armedBackendId = null
        armedProfileId = null
        currentState = RunState.Idle
        _snapshotFlow.value = RunSnapshot(
            state = RunState.Idle,
            selectedBackend = null,
            activeProfileId = null,
            activeMode = null,
            contactCount = 0L,
            elapsedNanos = 0L,
            measuredCps = 0.0,
            lastError = null,
            emergencyStopReason = null,
        )
        Result.Ok(Unit)
    }

    /** Starts dispatch strictly from RunState.Armed on a dedicated priority DispatchThread.
     * Inputs: none.
     * Returns: Result.Ok(Unit) or ErrBackend.Rejected / AllocationFailed.
     * Side effects: arms RunMarker (WarnOnly on failure), launches DispatchThread, sets RunState.Running.
     * Invariants: only legal from RunState.Armed; double start is refused. */
    public fun start(): Result<Unit, McError> = synchronized(stateLock) {
        if (currentState != RunState.Armed) {
            return@synchronized Result.Err(
                ErrBackend.Rejected(activeBackendId ?: armedBackendId, "illegal_state_${currentState.name.lowercase()}"),
            )
        }
        val config = armedConfig ?: return@synchronized Result.Err(ErrBackend.Rejected(null, "not_armed"))
        val screen = armedScreen ?: return@synchronized Result.Err(ErrBackend.Rejected(null, "not_armed"))
        val selection = armedSelection ?: return@synchronized Result.Err(ErrBackend.Rejected(null, "not_armed"))
        val backendId = armedBackendId ?: return@synchronized Result.Err(ErrBackend.Rejected(null, "not_armed"))
        val profileId = armedProfileId

        val markerRes = runMarker.arm(profileId)
        if (markerRes is Result.Err) {
            eventRing?.recordWarn("RunController", "run_marker_arm_failed:${markerRes.error}")
        }

        val nextGen = ++activeGeneration
        val seed = try {
            seedSupplier()
        } catch (_: Throwable) {
            1L
        }
        val thread = try {
            DispatchThread(
                generation = nextGen,
                config = config,
                capabilities = selection.capabilities,
                screen = screen,
                backend = selection.backend,
                backendId = backendId,
                seed = seed,
                runMarker = runMarker,
                clockNanos = clockNanos,
                listener = threadListener,
                pulseRing = pulseRing,
            )
        } catch (_: OutOfMemoryError) {
            runMarker.clear()
            return@synchronized Result.Err(McError.AllocationFailed)
        }

        thread.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, _ ->
            safeRelease(selection.backend, backendId)
            try {
                runMarker.clear()
            } catch (_: Throwable) {
                // Best-effort cleanup.
            }
            threadListener.onFailed(
                generation = nextGen,
                error = ErrBackend.Rejected(backendId, "uncaught_exception"),
                totalContacts = thread.dispatchedContacts,
                elapsedNanos = thread.elapsedNanos,
                measuredCps = thread.measuredCps,
            )
        }

        stoppingTerminalError = null
        activeThread = thread
        activeBackend = selection.backend
        activeBackendId = backendId
        currentState = RunState.Running
        _snapshotFlow.value = RunSnapshot(
            state = RunState.Running,
            selectedBackend = backendId,
            activeProfileId = profileId,
            activeMode = config.value.mode,
            contactCount = 0L,
            elapsedNanos = 0L,
            measuredCps = 0.0,
            lastError = null,
            emergencyStopReason = null,
        )

        try {
            thread.start()
        } catch (_: Throwable) {
            safeRelease(selection.backend, backendId)
            runMarker.clear()
            activeThread = null
            activeBackend = null
            activeBackendId = null
            currentState = RunState.Failed
            val err = ErrBackend.Rejected(backendId, "thread_start_failed")
            _snapshotFlow.value = _snapshotFlow.value.copy(
                state = RunState.Failed,
                lastError = err,
            )
            return@synchronized Result.Err(err)
        }

        Result.Ok(Unit)
    }

    /** Pauses an active Running dispatch thread.
     * Inputs: none.
     * Returns: Result.Ok(Unit) or ErrBackend.Rejected when not Running.
     * Side effects: signals DispatchThread pause and updates snapshotFlow to Paused. */
    public fun pause(): Result<Unit, McError> = synchronized(stateLock) {
        if (currentState != RunState.Running) {
            return@synchronized Result.Err(
                ErrBackend.Rejected(activeBackendId, "illegal_state_${currentState.name.lowercase()}"),
            )
        }
        val thread = activeThread
        thread?.requestPause()
        currentState = RunState.Paused
        _snapshotFlow.value = _snapshotFlow.value.copy(
            state = RunState.Paused,
            contactCount = thread?.dispatchedContacts ?: _snapshotFlow.value.contactCount,
            elapsedNanos = thread?.elapsedNanos ?: _snapshotFlow.value.elapsedNanos,
            measuredCps = thread?.measuredCps ?: _snapshotFlow.value.measuredCps,
        )
        Result.Ok(Unit)
    }

    /** Resumes a Paused dispatch thread.
     * Inputs: none.
     * Returns: Result.Ok(Unit) or ErrBackend.Rejected when not Paused.
     * Side effects: signals DispatchThread resume and updates snapshotFlow to Running. */
    public fun resume(): Result<Unit, McError> = synchronized(stateLock) {
        if (currentState != RunState.Paused) {
            return@synchronized Result.Err(
                ErrBackend.Rejected(activeBackendId, "illegal_state_${currentState.name.lowercase()}"),
            )
        }
        activeThread?.requestResume()
        currentState = RunState.Running
        _snapshotFlow.value = _snapshotFlow.value.copy(state = RunState.Running)
        Result.Ok(Unit)
    }

    /** Stops an active Running or Paused run cleanly, joins dispatch thread, releases contacts, and clears RunMarker.
     * Inputs: none.
     * Returns: Result.Ok(Unit) or ErrBackend.Rejected (if not running/paused) / ReleaseFailed / dispatch error.
     * Side effects: transitions Running/Paused -> Stopping -> Idle (or Failed on error). */
    public fun stop(): Result<Unit, McError> {
        val thread: DispatchThread?
        val backend: ClickBackend?
        val backendId: BackendId?
        val gen: Long

        synchronized(stateLock) {
            if (currentState != RunState.Running && currentState != RunState.Paused) {
                return Result.Err(
                    ErrBackend.Rejected(activeBackendId, "illegal_state_${currentState.name.lowercase()}"),
                )
            }
            thread = activeThread
            backend = activeBackend
            backendId = activeBackendId
            gen = activeGeneration
            stoppingTerminalError = null
            currentState = RunState.Stopping
            _snapshotFlow.value = _snapshotFlow.value.copy(state = RunState.Stopping)
        }

        thread?.requestStop()
        if (thread != null && Thread.currentThread() !== thread) {
            try {
                thread.join(STOP_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        val releaseRes = if (backend != null) {
            safeRelease(backend, backendId)
        } else {
            Result.Ok(Unit)
        }
        try {
            runMarker.clear()
        } catch (_: Throwable) {
            // Best-effort marker cleanup.
        }

        val finalContacts = thread?.dispatchedContacts ?: _snapshotFlow.value.contactCount
        val finalElapsed = thread?.elapsedNanos ?: _snapshotFlow.value.elapsedNanos
        val finalCps = thread?.measuredCps ?: _snapshotFlow.value.measuredCps

        synchronized(stateLock) {
            if (activeGeneration != gen) {
                if (releaseRes is Result.Err) {
                    currentState = RunState.Failed
                    _snapshotFlow.value = _snapshotFlow.value.copy(
                        state = RunState.Failed,
                        lastError = releaseRes.error,
                    )
                    return releaseRes
                }
                return Result.Ok(Unit)
            }
            activeGeneration++
            activeThread = null
            activeBackend = null
            activeBackendId = null
            val failure = when {
                releaseRes is Result.Err -> releaseRes.error
                stoppingTerminalError != null -> stoppingTerminalError
                else -> null
            }
            stoppingTerminalError = null
            if (failure != null) {
                currentState = RunState.Failed
                _snapshotFlow.value = _snapshotFlow.value.copy(
                    state = RunState.Failed,
                    contactCount = finalContacts,
                    elapsedNanos = finalElapsed,
                    measuredCps = finalCps,
                    lastError = failure,
                )
                return Result.Err(failure)
            }
            currentState = RunState.Idle
            _snapshotFlow.value = _snapshotFlow.value.copy(
                state = RunState.Idle,
                contactCount = finalContacts,
                elapsedNanos = finalElapsed,
                measuredCps = finalCps,
                lastError = null,
            )
            return Result.Ok(Unit)
        }
    }

    /** Immediately releases contacts before touching state; idempotent and never waits on the dispatch thread.
     * Inputs: diagnostic [reason] string.
     * Returns: Result.Ok(Unit) or ReleaseFailed if physical lift was unconfirmed.
     * Side effects: signals dispatch stop, releases backend immediately, clears RunMarker, sets Idle or Failed.
     * Invariants: physical contact release precedes state updates. */
    public fun emergencyStop(reason: String = DEFAULT_EMERGENCY_REASON): Result<Unit, McError> {
        val thread: DispatchThread?
        val backend: ClickBackend?
        val backendId: BackendId?

        synchronized(stateLock) {
            thread = activeThread
            backend = activeBackend ?: armedSelection?.backend
            backendId = activeBackendId ?: armedBackendId
            thread?.requestStop()
        }

        val releaseRes = if (backend != null) {
            safeRelease(backend, backendId)
        } else {
            Result.Ok(Unit)
        }
        try {
            runMarker.clear()
        } catch (_: Throwable) {
            // Best-effort marker cleanup.
        }

        synchronized(stateLock) {
            activeGeneration++
            val contacts = thread?.dispatchedContacts ?: _snapshotFlow.value.contactCount
            val elapsed = thread?.elapsedNanos ?: _snapshotFlow.value.elapsedNanos
            val cps = thread?.measuredCps ?: _snapshotFlow.value.measuredCps
            activeThread = null
            activeBackend = null
            activeBackendId = null
            stoppingTerminalError = null
            armedConfig = null
            armedScreen = null
            armedSelection = null
            armedBackendId = null
            armedProfileId = null

            if (releaseRes is Result.Err) {
                currentState = RunState.Failed
                _snapshotFlow.value = _snapshotFlow.value.copy(
                    state = RunState.Failed,
                    contactCount = contacts,
                    elapsedNanos = elapsed,
                    measuredCps = cps,
                    lastError = releaseRes.error,
                    emergencyStopReason = reason,
                )
                return releaseRes
            }
            currentState = RunState.Idle
            _snapshotFlow.value = _snapshotFlow.value.copy(
                state = RunState.Idle,
                contactCount = contacts,
                elapsedNanos = elapsed,
                measuredCps = cps,
                lastError = null,
                emergencyStopReason = reason,
            )
            return Result.Ok(Unit)
        }
    }

    /** Applies the total LossPolicy for a lost [capability], releasing contacts before state updates when StopAndRelease.
     * Inputs: lost Capability.
     * Returns: Result.Ok(Unit) or ReleaseFailed when stop-and-release fails to confirm lift.
     * Side effects: stops and surfaces capability error on StopAndRelease; logs non-stopping losses. */
    public fun onCapabilityLost(capability: Capability): Result<Unit, McError> {
        val running: Boolean
        val thread: DispatchThread?
        val backend: ClickBackend?
        val backendId: BackendId?

        synchronized(stateLock) {
            running = currentState == RunState.Running || currentState == RunState.Paused
            thread = activeThread
            backend = activeBackend ?: armedSelection?.backend
            backendId = activeBackendId ?: armedBackendId
        }

        return when (LossPolicy.actionFor(capability, running)) {
            LossAction.StopAndRelease -> {
                thread?.requestStop()
                val releaseRes = if (backend != null) {
                    safeRelease(backend, backendId)
                } else {
                    Result.Ok(Unit)
                }
                try {
                    runMarker.clear()
                } catch (_: Throwable) {
                    // Best-effort marker cleanup.
                }
                val causeError = capabilityLossError(capability)
                val finalError = if (releaseRes is Result.Err) releaseRes.error else causeError
                synchronized(stateLock) {
                    activeGeneration++
                    val contacts = thread?.dispatchedContacts ?: _snapshotFlow.value.contactCount
                    val elapsed = thread?.elapsedNanos ?: _snapshotFlow.value.elapsedNanos
                    val cps = thread?.measuredCps ?: _snapshotFlow.value.measuredCps
                    activeThread = null
                    activeBackend = null
                    activeBackendId = null
                    stoppingTerminalError = null
                    armedConfig = null
                    armedScreen = null
                    armedSelection = null
                    armedBackendId = null
                    armedProfileId = null
                    currentState = RunState.Failed
                    _snapshotFlow.value = _snapshotFlow.value.copy(
                        state = RunState.Failed,
                        contactCount = contacts,
                        elapsedNanos = elapsed,
                        measuredCps = cps,
                        lastError = finalError,
                        emergencyStopReason = capability.name,
                    )
                }
                eventRing?.recordError("RunController", "capability_lost_stop:${capability.name}")
                releaseRes
            }

            LossAction.DegradeBackend -> {
                eventRing?.recordWarn("RunController", "capability_lost_degrade:${capability.name}")
                Result.Ok(Unit)
            }

            LossAction.DisableFeature -> {
                eventRing?.recordWarn("RunController", "capability_lost_disable:${capability.name}")
                Result.Ok(Unit)
            }

            LossAction.WarnOnly -> {
                eventRing?.recordWarn("RunController", "capability_lost_warn:${capability.name}")
                Result.Ok(Unit)
            }
        }
    }

    /** Refreshes snapshotFlow metrics from the active DispatchThread off the hot dispatch path.
     * Inputs: none. Returns: Unit. Errors: none. Side effects: updates snapshotFlow if Running. */
    public fun refreshMetrics() {
        synchronized(stateLock) {
            val thread = activeThread ?: return
            if (currentState != RunState.Running && currentState != RunState.Paused) return
            val cur = _snapshotFlow.value
            val contacts = thread.dispatchedContacts
            val elapsed = thread.elapsedNanos
            val cps = thread.measuredCps
            if (cur.contactCount != contacts || cur.elapsedNanos != elapsed || cur.measuredCps != cps) {
                _snapshotFlow.value = cur.copy(
                    contactCount = contacts,
                    elapsedNanos = elapsed,
                    measuredCps = cps,
                )
            }
        }
    }

    private fun isActiveState(state: RunState): Boolean =
        state == RunState.Running || state == RunState.Paused || state == RunState.Stopping

    private fun safeRelease(backend: ClickBackend, backendId: BackendId?): Result<Unit, McError> {
        val relRes = try {
            backend.release()
        } catch (_: Throwable) {
            Result.Err(ErrBackend.ReleaseFailed(backendId ?: BackendId.Accessibility, emptyList()))
        }
        if (backend is RootBackend) {
            try {
                backend.stop()
            } catch (_: Throwable) {
                // Best-effort helper shutdown after release.
            }
        }
        return relRes
    }

    private fun capabilityLossError(capability: Capability): McError = when (capability) {
        Capability.AccessibilityGrant -> ErrPermission.Revoked(capability.name)
        Capability.OverlayGrant -> ErrPermission.Revoked(capability.name)
        Capability.NotificationPermission -> ErrPermission.Revoked(capability.name)
        Capability.BatteryOptimizationExemption -> ErrResilience.CapabilityLost(capability.name)
        Capability.BackendRoot -> ErrBackend.LostMidRun(BackendId.Root)
        Capability.BackendShizuku -> ErrBackend.LostMidRun(BackendId.Shizuku)
        Capability.BackendAccessibility -> ErrBackend.LostMidRun(BackendId.Accessibility)
    }

    private companion object {
        private const val STOP_JOIN_TIMEOUT_MS: Long = 2_000L
        private const val DEFAULT_EMERGENCY_REASON: String = "emergency_stop"
    }
}
