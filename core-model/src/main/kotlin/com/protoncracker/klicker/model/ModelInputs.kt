package com.protoncracker.klicker.model

import java.util.Collections

internal fun invalid(field: ConfigField, value: Long, maximum: Long): Result<Nothing, McError> =
    Result.Err(ErrConfig.OutOfBounds(field, value, maximum))

/** Single bounded pass; caller must exclude concurrent mutation during snapshotting. */
internal fun <T : Any> snapshot(input: List<T?>?, minimum: Int, maximum: Int, field: ConfigField): Result<List<T>, McError> = modelResult {
    try {
        val count = input?.size ?: 0
        if (input == null || count < minimum) return@modelResult Result.Err(ErrConfig.EmptyPointSet(minimum, count))
        if (count > maximum) return@modelResult Result.Err(ErrConfig.TooManyPoints(maximum, count))
        val values = ArrayList<T>(count)
        for (value in input) {
            if (values.size >= count || value == null) return@modelResult invalid(field, -1, count.toLong())
            values.add(value)
        }
        if (values.size != count) return@modelResult invalid(field, values.size.toLong(), count.toLong())
        Result.Ok(Collections.unmodifiableList(values))
    } catch (_: RuntimeException) {
        invalid(field, -1, maximum.toLong())
    }
}

/** Patterns are constructed on first identity validation, never on the dispatch path. */
internal object ModelText {
    private val identity = Regex("[A-Za-z0-9_-]{1,64}")
    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*")
    fun identityValid(value: String): Boolean = value.length <= 64 && identity.matches(value)
    fun nameValid(value: String): Boolean = value.length in 1..120 && value.isNotBlank() && value.none { it.isISOControl() }
    fun packageValid(value: String): Boolean = value.length in 1..255 && packageName.matches(value)
}
