package com.protoncracker.klicker.model

public class Capabilities private constructor(
    public val maxConcurrentContacts: Int,
    public val maxGestureDurationNanos: Long,
    public val measuredCeilingCps: Double,
    public val minContactDurationNanos: Long,
    public val positionGranularityPx: Double,
    public val probedAtEpochMillis: Long,
) {
    public companion object {
        /** Accepts positive finite probe values with minimum duration <= maximum.
         * Pure O(1); returns OutOfBounds/AllocationFailed or caller-owned immutable values. */
        public fun create(maxConcurrentContacts: Int, maxGestureDurationNanos: Long, measuredCeilingCps: Double,
            minContactDurationNanos: Long, positionGranularityPx: Double, probedAtEpochMillis: Long): Result<Capabilities, McError> = modelResult {
            if (maxConcurrentContacts <= 0 || maxGestureDurationNanos <= 0 || minContactDurationNanos <= 0 ||
                minContactDurationNanos > maxGestureDurationNanos || probedAtEpochMillis <= 0 ||
                !measuredCeilingCps.isFinite() || measuredCeilingCps <= 0 ||
                !positionGranularityPx.isFinite() || positionGranularityPx <= 0) {
                return@modelResult invalid(ConfigField.Capabilities, -1, Long.MAX_VALUE)
            }
            Result.Ok(Capabilities(maxConcurrentContacts, maxGestureDurationNanos, measuredCeilingCps,
                minContactDurationNanos, positionGranularityPx, probedAtEpochMillis))
        }
    }
}
