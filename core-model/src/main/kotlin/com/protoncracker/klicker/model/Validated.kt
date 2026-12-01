package com.protoncracker.klicker.model

/** Immutable proof; callers can read the value but cannot construct or copy proof. */
public class Validated<out T> private constructor(public val value: T) {
    internal companion object {
        @JvmSynthetic
        internal fun <T> issue(value: T): Validated<T> = Validated(value)
    }
}
