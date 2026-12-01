package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.HumanizerConfig
import com.protoncracker.klicker.model.HumanizerDistribution
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen

/** Confined to its owning dispatch thread. Output is borrowed until the next apply call. */
public class Humanizer private constructor() {
    private val output = PlannedContact()
    private val applied: Result<PlannedContact, McError> = Result.Ok(output)
    private val invalidRadius: Result<PlannedContact, McError> =
        Result.Err(ErrConfig.OutOfBounds(ConfigField.Radius, -1L, Int.MAX_VALUE.toLong()))
    private val invalidDeviation: Result<PlannedContact, McError> =
        Result.Err(ErrConfig.OutOfBounds(ConfigField.Deviation, -1L, 1L))
    private val invalidPeriod: Result<PlannedContact, McError> =
        Result.Err(ErrConfig.OutOfBounds(ConfigField.Duration, 0L, Long.MAX_VALUE))
    private val overflowError: Result<PlannedContact, McError> =
        Result.Err(ErrConfig.OutOfBounds(ConfigField.Duration, Long.MAX_VALUE, Long.MAX_VALUE))

    internal var lastDx: Long = 0L
        private set
    internal var lastDy: Long = 0L
        private set
    internal var lastDt: Long = 0L
        private set

    /** Applies bounded symmetric position offset (clamped to screen) and interval deviation.
     * Inputs: contact, humanizer config, target screen, positive nominal period, PRNG.
     * Returns: borrowed PlannedContact inside cached Result.Ok, or cached OutOfBounds.
     * Errors: OutOfBounds when radius < 0, deviation not finite in 0..1, period <= 0, or Long overflow.
     * Side effects: advances random only when enabled and bounds are nonzero.
     * Invariants: disabled mode is bit-identical and never advances random; zero heap allocation.
     * Ownership/lifetime: caller must copy primitives from returned PlannedContact before next apply. */
    public fun apply(
        contact: PlannedContact,
        config: HumanizerConfig,
        screen: Screen,
        periodNanos: Long,
        random: RandomSource,
    ): Result<PlannedContact, McError> {
        if (config.radiusPx < 0) return invalidRadius
        if (!config.intervalDeviationFraction.isFinite() ||
            config.intervalDeviationFraction < 0.0 ||
            config.intervalDeviationFraction > 1.0
        ) {
            return invalidDeviation
        }
        if (periodNanos <= 0L) return invalidPeriod

        if (!config.enabled) {
            lastDx = 0L
            lastDy = 0L
            lastDt = 0L
            output.x = contact.x
            output.y = contact.y
            output.endX = contact.endX
            output.endY = contact.endY
            output.startOffsetNanos = contact.startOffsetNanos
            output.durationNanos = contact.durationNanos
            output.contactId = contact.contactId
            output.continues = contact.continues
            return applied
        }

        val dx: Long
        val dy: Long
        if (config.radiusPx == 0) {
            dx = 0L
            dy = 0L
        } else {
            when (config.distribution) {
                HumanizerDistribution.Uniform -> {
                    dx = when (val rx = random.nextSymmetric(config.radiusPx)) {
                        is Result.Err -> return rx
                        is Result.Ok -> rx.value.longValue
                    }
                    dy = when (val ry = random.nextSymmetric(config.radiusPx)) {
                        is Result.Err -> return ry
                        is Result.Ok -> ry.value.longValue
                    }
                }
                HumanizerDistribution.Triangular -> {
                    val ax = when (val r = random.nextIntInRange(0, config.radiusPx)) {
                        is Result.Err -> return r
                        is Result.Ok -> r.value.longValue
                    }
                    val bx = when (val r = random.nextIntInRange(0, config.radiusPx)) {
                        is Result.Err -> return r
                        is Result.Ok -> r.value.longValue
                    }
                    val ay = when (val r = random.nextIntInRange(0, config.radiusPx)) {
                        is Result.Err -> return r
                        is Result.Ok -> r.value.longValue
                    }
                    val by = when (val r = random.nextIntInRange(0, config.radiusPx)) {
                        is Result.Err -> return r
                        is Result.Ok -> r.value.longValue
                    }
                    dx = ax - bx
                    dy = ay - by
                }
            }
        }

        val maxDev = (periodNanos.toDouble() * config.intervalDeviationFraction).toLong()
        val dt: Long
        if (maxDev <= 0L) {
            dt = 0L
        } else {
            when (config.distribution) {
                HumanizerDistribution.Uniform -> {
                    dt = when (val rt = random.nextSymmetricLong(maxDev)) {
                        is Result.Err -> return rt
                        is Result.Ok -> rt.value.longValue
                    }
                }
                HumanizerDistribution.Triangular -> {
                    val a = when (val ra = random.nextLongInRange(0L, maxDev)) {
                        is Result.Err -> return ra
                        is Result.Ok -> ra.value.longValue
                    }
                    val b = when (val rb = random.nextLongInRange(0L, maxDev)) {
                        is Result.Err -> return rb
                        is Result.Ok -> rb.value.longValue
                    }
                    dt = a - b
                }
            }
        }

        if (dt > 0L && contact.startOffsetNanos > Long.MAX_VALUE - dt) return overflowError
        if (dt < 0L && contact.startOffsetNanos < Long.MIN_VALUE - dt) return overflowError

        lastDx = dx
        lastDy = dy
        lastDt = dt
        output.x = clampCoord(contact.x.toLong() + dx, screen.width)
        output.y = clampCoord(contact.y.toLong() + dy, screen.height)
        output.endX = clampCoord(contact.endX.toLong() + dx, screen.width)
        output.endY = clampCoord(contact.endY.toLong() + dy, screen.height)
        output.startOffsetNanos = contact.startOffsetNanos + dt
        output.durationNanos = contact.durationNanos
        output.contactId = contact.contactId
        output.continues = contact.continues
        return applied
    }

    internal fun clampCoord(value: Long, limit: Int): Int = when {
        value < 0L -> 0
        value >= limit.toLong() -> limit - 1
        else -> value.toInt()
    }

    public companion object {
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)

        /** Allocates one reusable Humanizer and its cached result holders.
         * Inputs: none. Returns: caller-owned Humanizer or AllocationFailed on OOM.
         * Side effects: none. Invariants: O(1) allocation once; caller confines to one thread. */
        public fun create(): Result<Humanizer, McError> = try {
            Result.Ok(Humanizer())
        } catch (_: OutOfMemoryError) {
            allocationFailure
        }
    }
}
