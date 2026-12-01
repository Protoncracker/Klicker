package com.protoncracker.klicker.model

/** Immutable result; values and errors remain owned by their producing module. */
public sealed interface Result<out T, out E> {
    public data class Ok<out T>(public val value: T) : Result<T, Nothing>
    public data class Err<out E>(public val error: E) : Result<Nothing, E>
}

private object AllocationFailure {
    val result: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)
}

/** Guards factory allocation, including construction of its result wrapper. */
internal inline fun <T> modelResult(block: () -> Result<T, McError>): Result<T, McError> =
    try {
        block()
    } catch (_: OutOfMemoryError) {
        allocationFailure()
    }

@PublishedApi
internal fun allocationFailure(): Result<Nothing, McError> = AllocationFailure.result
