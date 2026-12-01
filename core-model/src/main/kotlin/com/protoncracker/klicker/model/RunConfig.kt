package com.protoncracker.klicker.model

public class RunConfig private constructor(
    public val mode: ClickMode, public val points: List<Point>, public val region: Region?,
    public val path: Path?, public val macro: Macro?, public val periodNanos: Long,
    public val contactDurationNanos: Long, public val humanizer: HumanizerConfig,
    public val backendPreference: BackendPreference, public val pointPeriodsNanos: List<Long>,
    public val pointPhasesNanos: List<Long>, public val perimeterStepPx: Long,
    public val repeatCount: Int, public val steps: List<StepItem>,
    public val smartStepsEnabled: Boolean,
) {
    /** Issues proof only for matching mode fields, legal coordinates and current timings.
     * Pure O(N), N<=4096 points/path entries; no dispatch or mutable state is involved.
     * Returns one of the five ErrConfig variants or AllocationFailed; output is immutable.
     * Saved inputs are never clamped when measurements or screen dimensions change. */
    public fun validate(capabilities: Capabilities, screen: Screen): Result<Validated<RunConfig>, McError> = modelResult {
        if (repeatCount < -1) return@modelResult invalid(ConfigField.Duration, repeatCount.toLong(), Int.MAX_VALUE.toLong())
        val fields = modeFields[mode.ordinal]
        val present = (if (points.isNotEmpty()) POINTS else 0) or (if (region != null) REGION else 0) or
            (if (path != null) PATH else 0) or (if (macro != null) MACRO else 0) or
            (if (pointPeriodsNanos.isNotEmpty() || pointPhasesNanos.isNotEmpty()) SCHEDULE else 0) or
            (if (steps.isNotEmpty()) STEPS else 0)
        if (present and fields.inv() != 0 || (fields and REGION != 0 && region == null) ||
            (fields and PATH != 0 && path == null) || (fields and MACRO != 0 && macro == null)) {
            return@modelResult Result.Err(ErrConfig.ModeMismatch(mode))
        }
        if (fields and POINTS != 0 && points.isEmpty()) return@modelResult Result.Err(ErrConfig.EmptyPointSet(1, 0))
        if (fields and STEPS != 0 && steps.isEmpty()) return@modelResult Result.Err(ErrConfig.EmptyPointSet(1, 0))
        if ((mode == ClickMode.FreeRun || mode == ClickMode.LongClick) && points.size != 1) {
            return@modelResult Result.Err(ErrConfig.ModeMismatch(mode))
        }
        if (points.size > capabilities.maxConcurrentContacts) {
            return@modelResult Result.Err(ErrConfig.TooManyPoints(capabilities.maxConcurrentContacts, points.size))
        }
        if ((pointPeriodsNanos.isNotEmpty() && pointPeriodsNanos.size != points.size) ||
            (pointPhasesNanos.isNotEmpty() && pointPhasesNanos.size != points.size)) {
            return@modelResult Result.Err(ErrConfig.ModeMismatch(mode))
        }
        if (periodNanos < capabilities.minContactDurationNanos) {
            return@modelResult Result.Err(ErrConfig.PeriodTooSmall(capabilities.minContactDurationNanos, periodNanos))
        }
        if (contactDurationNanos < capabilities.minContactDurationNanos ||
            (mode != ClickMode.LongClick && contactDurationNanos > capabilities.maxGestureDurationNanos)) {
            return@modelResult invalid(ConfigField.Duration, contactDurationNanos, capabilities.maxGestureDurationNanos)
        }
        for (period in pointPeriodsNanos) {
            if (period < capabilities.minContactDurationNanos) return@modelResult Result.Err(ErrConfig.PeriodTooSmall(capabilities.minContactDurationNanos, period))
        }
        for (index in pointPhasesNanos.indices) {
            val period = if (pointPeriodsNanos.isEmpty()) periodNanos else pointPeriodsNanos[index]
            val phase = pointPhasesNanos[index]
            if (phase < 0 || phase >= period) return@modelResult invalid(ConfigField.Duration, phase, period - 1)
        }
        for (point in points) {
            val error = point.boundsError(screen)
            if (error != null) return@modelResult Result.Err(error)
        }
        for (step in steps) {
            val error = Point(step.x, step.y).boundsError(screen)
            if (error != null) return@modelResult Result.Err(error)
            if (step.waitBeforeNanos < 0L) {
                return@modelResult invalid(ConfigField.Duration, step.waitBeforeNanos, Long.MAX_VALUE)
            }
            if (step.holdDurationNanos < capabilities.minContactDurationNanos ||
                step.holdDurationNanos > capabilities.maxGestureDurationNanos) {
                return@modelResult invalid(ConfigField.Duration, step.holdDurationNanos, capabilities.maxGestureDurationNanos)
            }
        }
        if (region != null) {
            val error = Point(region.left, region.top).boundsError(screen) ?: Point(region.right, region.bottom).boundsError(screen)
            if (error != null) return@modelResult Result.Err(error)
            if (humanizer.radiusPx.toLong() > minOf(region.widthPx, region.heightPx)) {
                return@modelResult invalid(ConfigField.Radius, humanizer.radiusPx.toLong(), minOf(region.widthPx, region.heightPx))
            }
        }
        if (path != null) for (point in path.points) {
            val error = point.boundsError(screen)
            if (error != null) return@modelResult Result.Err(error)
        }
        if (mode == ClickMode.PerimeterClick && perimeterStepPx <= 0) return@modelResult invalid(ConfigField.Region, perimeterStepPx, Long.MAX_VALUE)
        when (val result = humanizer.validate()) {
            is Result.Err -> result
            is Result.Ok -> Result.Ok(Validated.issue(this))
        }
    }

    public companion object {
        private const val POINTS = 1
        private const val REGION = 2
        private const val PATH = 4
        private const val MACRO = 8
        private const val SCHEDULE = 16
        private const val STEPS = 32
        private val modeFields = intArrayOf(POINTS, POINTS or SCHEDULE, POINTS, POINTS, MACRO, PATH, REGION, REGION, STEPS)

        /** Snapshots bounded input lists without validating screen/backend-dependent legality.
         * Raw numeric input is preserved for actionable validation later. Pure O(N), N<=4096
         * per list; returns configuration/allocation errors, retains immutable values only.
         * Caller must exclude concurrent list mutation during this call. */
        public fun create(mode: ClickMode, points: List<Point?> = emptyList(), region: Region? = null,
            path: Path? = null, macro: Macro? = null, periodNanos: Long = 20_000_000,
            contactDurationNanos: Long = 1_000_000, humanizer: HumanizerConfig = HumanizerConfig(),
            backendPreference: BackendPreference = BackendPreference.Automatic,
            pointPeriodsNanos: List<Long?> = emptyList(), pointPhasesNanos: List<Long?> = emptyList(),
            perimeterStepPx: Long = 1, repeatCount: Int = 0,
            steps: List<StepItem?> = emptyList(), smartStepsEnabled: Boolean = false): Result<RunConfig, McError> = modelResult {
            val ownedPoints = when (val result = snapshot(points, 0, Path.MAX_POINTS, ConfigField.Path)) {
                is Result.Err -> return@modelResult result
                is Result.Ok -> result.value
            }
            val periods = when (val result = snapshot(pointPeriodsNanos, 0, Path.MAX_POINTS, ConfigField.Duration)) {
                is Result.Err -> return@modelResult result
                is Result.Ok -> result.value
            }
            val phases = when (val result = snapshot(pointPhasesNanos, 0, Path.MAX_POINTS, ConfigField.Duration)) {
                is Result.Err -> return@modelResult result
                is Result.Ok -> result.value
            }
            val ownedSteps = when (val result = snapshot(steps, 0, Path.MAX_POINTS, ConfigField.Path)) {
                is Result.Err -> return@modelResult result
                is Result.Ok -> result.value
            }
            Result.Ok(RunConfig(mode, ownedPoints, region, path, macro, periodNanos, contactDurationNanos,
                humanizer, backendPreference, periods, phases, perimeterStepPx, repeatCount, ownedSteps, smartStepsEnabled))
        }
    }
}
