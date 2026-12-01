package com.protoncracker.klicker.model

/** Errors are values; no expected validation failure throws across modules. */
public sealed interface McError {
    public data object AllocationFailed : McError
}

/** Stable field identity for resource-based error rendering in the future UI. */
public enum class ConfigField {
    ScreenWidth, ScreenHeight, CoordinateX, CoordinateY, Region, Path,
    Radius, Deviation, Duration, Macro, Profile, Target, Capabilities,
}

public sealed interface ErrConfig : McError {
    public data class OutOfBounds(public val field: ConfigField, public val value: Long, public val maximum: Long) : ErrConfig
    public data class EmptyPointSet(public val required: Int, public val actual: Int) : ErrConfig
    public data class TooManyPoints(public val maximum: Int, public val actual: Int) : ErrConfig
    public data class PeriodTooSmall(public val minimumNanos: Long, public val actualNanos: Long) : ErrConfig
    public data class ModeMismatch(public val mode: ClickMode) : ErrConfig
}

public enum class BackendId { Accessibility, Shizuku, Root }

/** File identities and positions are metadata only; document bodies never enter errors. */
public sealed interface ErrStore : McError {
    public data class Io(public val fileName: String, public val operation: String) : ErrStore
    public data class NoSpace(public val fileName: String) : ErrStore
    public data class Serialize(public val fileName: String) : ErrStore
    public data class BadMagic(public val fileName: String) : ErrStore
    public data class TruncatedFrame(public val fileName: String) : ErrStore
    public data class FutureVersion(public val fileName: String, public val version: Int) : ErrStore
    public data class Oversize(public val fileName: String, public val size: Long) : ErrStore
    public data class BadJson(public val fileName: String, public val offset: Int) : ErrStore
    public data class DuplicateKey(public val fileName: String, public val offset: Int) : ErrStore
    public data class UncertainDurability(public val fileName: String, public val operation: String) : ErrStore
}

public sealed interface ErrBackend : McError {
    public data class Unavailable(public val backend: BackendId, public val reason: String) : ErrBackend
    public data class ProbeFailed(public val backend: BackendId, public val reason: String) : ErrBackend
    public data class Rejected(public val backend: BackendId?, public val reason: String) : ErrBackend
    public data class Overrun(public val backend: BackendId?, public val capacity: Int) : ErrBackend
    public data class NotRunning(public val backend: BackendId) : ErrBackend
    public data class ReleaseFailed(public val backend: BackendId, public val openContactIds: List<Int>) : ErrBackend
    public data class HelperDead(public val exitCode: Int?) : ErrBackend
    public data class HelperProtocol(public val code: Int) : ErrBackend
    public data class LostMidRun(public val backend: BackendId) : ErrBackend
}

public sealed interface ErrPermission : McError {
    public data class Denied(public val permission: String) : ErrPermission
    public data class Revoked(public val permission: String) : ErrPermission
    public data object OverlayMissing : ErrPermission
    public data object ServiceDisabled : ErrPermission
}

public sealed interface ErrRecord : McError {
    public data object Aborted : ErrRecord
    public data object Empty : ErrRecord
    public data class LimitReached(public val limit: Int) : ErrRecord
    public data class ScreenChanged(public val previousWidth: Int, public val previousHeight: Int,
        public val currentWidth: Int, public val currentHeight: Int) : ErrRecord
}

public sealed interface ErrResilience : McError {
    public data class UncleanShutdown(public val profileId: String?) : ErrResilience
    public data class BootRestoreFailed(public val operation: String) : ErrResilience
    public data class CapabilityLost(public val capabilityId: String) : ErrResilience
}
