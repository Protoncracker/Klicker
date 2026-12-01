package com.protoncracker.klicker.model

public sealed interface TargetSpec {
    public data class ForegroundPackage(public val packageName: String) : TargetSpec

    /** Validates bounded Android package syntax. Pure O(N), N<=255; returns
     * OutOfBounds/AllocationFailed or immutable proof without external side effects. */
    public fun validate(): Result<Validated<TargetSpec>, McError> = modelResult {
        val value = (this as ForegroundPackage).packageName
        if (!ModelText.packageValid(value)) return@modelResult invalid(ConfigField.Target, value.length.toLong(), 255)
        Result.Ok(Validated.issue(this))
    }
}
