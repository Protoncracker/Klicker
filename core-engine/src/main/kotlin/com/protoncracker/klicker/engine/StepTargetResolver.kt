package com.protoncracker.klicker.engine

import com.protoncracker.klicker.model.UiTargetSignature

/** Zero-allocation resolver for structural UI target signatures during Smart Steps execution. */
public fun interface StepTargetResolver {
    /** Resolves [signature] to a packed `(x, y)` coordinate or [NO_MATCH] to use fallback coordinates. */
    public fun resolve(signature: UiTargetSignature, fallbackX: Int, fallbackY: Int): Long

    public companion object {
        public const val NO_MATCH: Long = Long.MIN_VALUE

        public fun pack(x: Int, y: Int): Long =
            (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)

        public fun unpackX(packed: Long): Int = (packed shr 32).toInt()

        public fun unpackY(packed: Long): Int = packed.toInt()
    }
}
