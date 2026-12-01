package com.protoncracker.klicker.backend.shizuku

import android.content.pm.PackageManager
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import rikka.shizuku.Shizuku

/** Snapshot of Shizuku runtime availability and authorization state. */
public sealed interface ShizukuState {
    public data object Absent : ShizukuState
    public data object PresentUnauthorized : ShizukuState
    public data class Authorized(public val version: Int) : ShizukuState
}

/** Safe wrapper around Shizuku binder state, explicit permission requests, and listeners. */
public object ShizukuAvailability {
    private val success: Result<Unit, McError> = Result.Ok(Unit)
    private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)
    private val absentError: Result<Unit, McError> = Result.Err(ErrBackend.Unavailable(BackendId.Shizuku, "shizuku_absent"))
    private val preV11Error: Result<Unit, McError> = Result.Err(ErrBackend.Unavailable(BackendId.Shizuku, "shizuku_pre_v11"))
    private val requestFailedError: Result<Unit, McError> = Result.Err(ErrBackend.Unavailable(BackendId.Shizuku, "shizuku_request_failed"))
    private val invalidRequestCodeError: Result<Unit, McError> = Result.Err(ErrBackend.Rejected(BackendId.Shizuku, "invalid_request_code"))
    private val listenerRegisterError: Result<Unit, McError> = Result.Err(ErrBackend.Unavailable(BackendId.Shizuku, "listener_register_failed"))
    private val listenerUnregisterError: Result<Unit, McError> = Result.Err(ErrBackend.Unavailable(BackendId.Shizuku, "listener_unregister_failed"))

    /** Queries Shizuku binder presence, v11+ support, and self-permission state.
     * Returns Absent when binder is missing, pre-v11, or dies mid-query; never throws.
     * No side effects and no privilege prompt is triggered. */
    public fun currentState(): ShizukuState = try {
        if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
            ShizukuState.Absent
        } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            ShizukuState.PresentUnauthorized
        } else {
            ShizukuState.Authorized(Shizuku.getVersion())
        }
    } catch (_: Throwable) {
        ShizukuState.Absent
    }

    /** Zero-allocation authorization check for dispatch and release hot paths.
     * Returns true only when binder is alive, v11+, and permission is granted; never throws. */
    internal fun isAuthorized(): Boolean = try {
        Shizuku.pingBinder() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    /** Requests Shizuku runtime permission for the given non-negative request code.
     * Must only be invoked on explicit user action. Returns Unavailable when binder is
     * absent or pre-v11, Rejected for negative requestCode, AllocationFailed on OOM,
     * or Ok(Unit) when already granted or request was dispatched. Never throws. */
    public fun requestPermission(requestCode: Int): Result<Unit, McError> {
        if (requestCode < 0) return invalidRequestCodeError
        return try {
            if (!Shizuku.pingBinder()) {
                absentError
            } else if (Shizuku.isPreV11()) {
                preV11Error
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                success
            } else {
                Shizuku.requestPermission(requestCode)
                success
            }
        } catch (_: OutOfMemoryError) {
            allocationFailure
        } catch (_: Throwable) {
            requestFailedError
        }
    }

    /** Registers any non-null Shizuku binder and permission callbacks atomically.
     * Rolls back partial registrations on failure; returns Unavailable or AllocationFailed.
     * Caller owns listener lifetimes and must pair with unregisterListeners. */
    public fun registerListeners(
        onBinderReceived: Shizuku.OnBinderReceivedListener? = null,
        onBinderDead: Shizuku.OnBinderDeadListener? = null,
        onPermissionResult: Shizuku.OnRequestPermissionResultListener? = null,
    ): Result<Unit, McError> {
        var addedReceived = false
        var addedDead = false
        return try {
            if (onBinderReceived != null) {
                Shizuku.addBinderReceivedListenerSticky(onBinderReceived)
                addedReceived = true
            }
            if (onBinderDead != null) {
                Shizuku.addBinderDeadListener(onBinderDead)
                addedDead = true
            }
            if (onPermissionResult != null) {
                Shizuku.addRequestPermissionResultListener(onPermissionResult)
            }
            success
        } catch (_: OutOfMemoryError) {
            rollbackListeners(addedReceived, addedDead, onBinderReceived, onBinderDead)
            allocationFailure
        } catch (_: Throwable) {
            rollbackListeners(addedReceived, addedDead, onBinderReceived, onBinderDead)
            listenerRegisterError
        }
    }

    /** Unregisters any non-null Shizuku binder and permission callbacks safely.
     * Idempotent for unregistered listeners; returns Unavailable or AllocationFailed on error.
     * Never throws across module boundaries. */
    public fun unregisterListeners(
        onBinderReceived: Shizuku.OnBinderReceivedListener? = null,
        onBinderDead: Shizuku.OnBinderDeadListener? = null,
        onPermissionResult: Shizuku.OnRequestPermissionResultListener? = null,
    ): Result<Unit, McError> = try {
        if (onBinderReceived != null) Shizuku.removeBinderReceivedListener(onBinderReceived)
        if (onBinderDead != null) Shizuku.removeBinderDeadListener(onBinderDead)
        if (onPermissionResult != null) Shizuku.removeRequestPermissionResultListener(onPermissionResult)
        success
    } catch (_: OutOfMemoryError) {
        allocationFailure
    } catch (_: Throwable) {
        listenerUnregisterError
    }

    private fun rollbackListeners(
        addedReceived: Boolean,
        addedDead: Boolean,
        onBinderReceived: Shizuku.OnBinderReceivedListener?,
        onBinderDead: Shizuku.OnBinderDeadListener?,
    ) {
        try {
            if (addedDead && onBinderDead != null) Shizuku.removeBinderDeadListener(onBinderDead)
            if (addedReceived && onBinderReceived != null) Shizuku.removeBinderReceivedListener(onBinderReceived)
        } catch (_: Throwable) {
            // Best-effort rollback on teardown.
        }
    }
}
