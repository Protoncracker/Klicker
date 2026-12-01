package com.protoncracker.klicker.model

/** Positive screen dimensions; no allocation proportional to the represented area. */
public class Screen private constructor(public val width: Int, public val height: Int) {
    public companion object {
        /** Accepts 1..Int.MAX_VALUE dimensions; returns OutOfBounds or AllocationFailed.
         * Has no side effects; the immutable result is caller-owned. */
        public fun create(width: Long, height: Long): Result<Screen, McError> = modelResult {
            if (width !in 1..Int.MAX_VALUE.toLong()) {
                return@modelResult Result.Err(ErrConfig.OutOfBounds(ConfigField.ScreenWidth, width, Int.MAX_VALUE.toLong()))
            }
            if (height !in 1..Int.MAX_VALUE.toLong()) {
                return@modelResult Result.Err(ErrConfig.OutOfBounds(ConfigField.ScreenHeight, height, Int.MAX_VALUE.toLong()))
            }
            Result.Ok(Screen(width.toInt(), height.toInt()))
        }
    }
}

/** Raw integer pixel input, accepted by dispatch only after owning validation. */
public data class Point(public val x: Int, public val y: Int) {
    /** Returns proof for a pixel inside screen, or OutOfBounds/AllocationFailed.
     * Pure, O(1), with immutable caller-owned output and no retained external state. */
    public fun validate(screen: Screen): Result<Validated<Point>, McError> = modelResult {
        val error = boundsError(screen)
        if (error != null) Result.Err(error) else Result.Ok(Validated.issue(this))
    }

    internal fun boundsError(screen: Screen): ErrConfig? = when {
        x < 0 || x >= screen.width -> ErrConfig.OutOfBounds(ConfigField.CoordinateX, x.toLong(), screen.width.toLong() - 1)
        y < 0 || y >= screen.height -> ErrConfig.OutOfBounds(ConfigField.CoordinateY, y.toLong(), screen.height.toLong() - 1)
        else -> null
    }
}

/** Inclusive pixel corners with strictly positive geometric dimensions. */
public class Region private constructor(
    public val left: Int,
    public val top: Int,
    public val right: Int,
    public val bottom: Int,
) {
    public val widthPx: Long get() = right.toLong() - left
    public val heightPx: Long get() = bottom.toLong() - top

    internal fun contains(point: Point): Boolean =
        point.x >= left && point.x <= right && point.y >= top && point.y <= bottom

    override fun equals(other: Any?): Boolean = other is Region &&
        left == other.left && top == other.top && right == other.right && bottom == other.bottom

    override fun hashCode(): Int = (((left * 31 + top) * 31 + right) * 31 + bottom)

    public companion object {
        /** Normalizes raw corners, then rejects out-of-screen or zero-area input.
         * Returns OutOfBounds/AllocationFailed; pure O(1), immutable caller ownership. */
        public fun create(a: Point, b: Point, screen: Screen): Result<Region, McError> = modelResult {
            val error = a.boundsError(screen) ?: b.boundsError(screen)
            if (error != null) return@modelResult Result.Err(error)
            val left = minOf(a.x, b.x)
            val top = minOf(a.y, b.y)
            val right = maxOf(a.x, b.x)
            val bottom = maxOf(a.y, b.y)
            if (left == right || top == bottom) {
                return@modelResult Result.Err(ErrConfig.OutOfBounds(ConfigField.Region, 0, maxOf(screen.width, screen.height).toLong()))
            }
            Result.Ok(Region(left, top, right, bottom))
        }
    }
}

/** Immutable snapshot; duplicate positions are legal for stationary held paths. */
public class Path private constructor(public val points: List<Point>) {
    public val size: Int get() = points.size

    public companion object {
        public const val MAX_POINTS: Int = 4096
        /** Copies at least two in-screen points; rejects null/short/bad input.
         * O(N) once at configuration; returns EmptyPointSet, OutOfBounds or
         * AllocationFailed. Does not retain the input list or expose mutable storage.
         * Caller must not mutate the supplied list concurrently with this call. */
        public fun create(points: List<Point?>?, screen: Screen): Result<Path, McError> = modelResult {
            val owned = when (val result = snapshot(points, 2, MAX_POINTS, ConfigField.Path)) {
                is Result.Err -> return@modelResult result
                is Result.Ok -> result.value
            }
            for (point in owned) {
                val error = point.boundsError(screen)
                if (error != null) return@modelResult Result.Err(error)
            }
            Result.Ok(Path(owned))
        }
    }
}
