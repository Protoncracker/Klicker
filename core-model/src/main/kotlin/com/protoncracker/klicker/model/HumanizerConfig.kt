package com.protoncracker.klicker.model

public enum class HumanizerDistribution { Uniform, Triangular }

public data class HumanizerConfig(
    public val enabled: Boolean = true,
    public val radiusPx: Int = 2,
    public val intervalDeviationFraction: Double = 0.1,
    public val distribution: HumanizerDistribution = HumanizerDistribution.Triangular,
) {
    /** Accepts nonnegative radius and finite deviation in 0..1, including disabled inputs.
     * Pure O(1); returns OutOfBounds/AllocationFailed or immutable caller-owned proof. */
    public fun validate(): Result<Validated<HumanizerConfig>, McError> = modelResult {
        if (radiusPx < 0) return@modelResult invalid(ConfigField.Radius, radiusPx.toLong(), Int.MAX_VALUE.toLong())
        if (!intervalDeviationFraction.isFinite() || intervalDeviationFraction !in 0.0..1.0) {
            return@modelResult invalid(ConfigField.Deviation, -1, 1)
        }
        Result.Ok(Validated.issue(this))
    }
}
