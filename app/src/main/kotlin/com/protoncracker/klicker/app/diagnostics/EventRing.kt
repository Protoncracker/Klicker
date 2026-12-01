package com.protoncracker.klicker.app.diagnostics

import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

public enum class EventLevel {
    Info,
    Warn,
    Error,
}

public data class DiagnosticEvent(
    public val timestampMillis: Long,
    public val level: EventLevel,
    public val tag: String,
    public val message: String,
)

/** Thread-safe bounded diagnostic ring that redacts secrets, packages, and coordinates at write time. */
public class EventRing(
    public val capacity: Int = DEFAULT_CAPACITY,
    public val redactSensitiveData: Boolean = true,
    private val clockMillis: () -> Long = System::currentTimeMillis,
) {
    private class Slot {
        var timestampMillis: Long = 0L
        var level: EventLevel = EventLevel.Info
        var tag: String = ""
        var message: String = ""
    }

    private val lock = Any()
    private val slots: Array<Slot>
    private var head: Int = 0
    private var count: Int = 0

    init {
        require(capacity > 0) { "capacity must be positive" }
        slots = Array(capacity) { Slot() }
    }

    /** Records an event after redacting sensitive content at write time.
     * Inputs: severity level, component tag, and diagnostic message.
     * Returns: Unit.
     * Errors: none; never throws.
     * Side effects: overwrites oldest slot when ring is full.
     * Invariants: ring count never exceeds capacity; raw secrets never enter stored slots.
     * Ownership/lifetime: strings are stored internally until overwritten or cleared. */
    public fun record(level: EventLevel, tag: String, message: String) {
        val safeTag = redact(tag)
        val safeMessage = redact(message)
        val now = try {
            clockMillis()
        } catch (_: Throwable) {
            0L
        }
        synchronized(lock) {
            val writeIdx = (head + count) % capacity
            val slot = slots[writeIdx]
            slot.timestampMillis = now
            slot.level = level
            slot.tag = safeTag
            slot.message = safeMessage
            if (count == capacity) {
                head = (head + 1) % capacity
            } else {
                count++
            }
        }
    }

    /** Records an Info-level event through the write-time redaction pipeline.
     * Inputs: component tag and message.
     * Returns: Unit. Errors: none. Side effects: appends to ring. */
    public fun recordInfo(tag: String, message: String) {
        record(EventLevel.Info, tag, message)
    }

    /** Records a Warn-level event through the write-time redaction pipeline.
     * Inputs: component tag and message.
     * Returns: Unit. Errors: none. Side effects: appends to ring. */
    public fun recordWarn(tag: String, message: String) {
        record(EventLevel.Warn, tag, message)
    }

    /** Records an Error-level event through the write-time redaction pipeline.
     * Inputs: component tag and message.
     * Returns: Unit. Errors: none. Side effects: appends to ring. */
    public fun recordError(tag: String, message: String) {
        record(EventLevel.Error, tag, message)
    }

    /** Returns an immutable chronological snapshot (oldest to newest) of retained events.
     * Inputs: none.
     * Returns: unmodifiable list of DiagnosticEvent copies.
     * Errors: none.
     * Side effects: none.
     * Ownership/lifetime: caller owns returned list snapshot. */
    public fun snapshot(): List<DiagnosticEvent> = synchronized(lock) {
        if (count == 0) {
            return@synchronized emptyList()
        }
        val list = ArrayList<DiagnosticEvent>(count)
        for (i in 0 until count) {
            val idx = (head + i) % capacity
            val slot = slots[idx]
            list.add(DiagnosticEvent(slot.timestampMillis, slot.level, slot.tag, slot.message))
        }
        Collections.unmodifiableList(list)
    }

    /** Formats the current redacted snapshot as newline-delimited diagnostic text.
     * Inputs: none.
     * Returns: formatted diagnostic log text.
     * Errors: none.
     * Side effects: none. */
    public fun exportText(): String {
        val events = snapshot()
        if (events.isEmpty()) return ""
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.ROOT)
        val sb = StringBuilder(events.size * 64)
        for (i in events.indices) {
            val event = events[i]
            sb.append(formatter.format(Date(event.timestampMillis)))
            sb.append(" [")
            sb.append(event.level.name)
            sb.append("] ")
            sb.append(event.tag)
            sb.append(": ")
            sb.append(event.message)
            if (i + 1 < events.size) {
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    /** Clears all retained diagnostic events and resets cursors.
     * Inputs: none. Returns: Unit. Errors: none. Side effects: drops stored messages. */
    public fun clear() {
        synchronized(lock) {
            for (i in slots.indices) {
                val slot = slots[i]
                slot.timestampMillis = 0L
                slot.level = EventLevel.Info
                slot.tag = ""
                slot.message = ""
            }
            head = 0
            count = 0
        }
    }

    private fun redact(input: String): String {
        var result = input
        if (SECRET_PATTERN.containsMatchIn(result)) {
            result = SECRET_PATTERN.replace(result) { match ->
                "${match.groupValues[1]}=[REDACTED]"
            }
        }
        if (redactSensitiveData) {
            if (PACKAGE_PATTERN.containsMatchIn(result)) {
                result = PACKAGE_PATTERN.replace(result, "[REDACTED_PKG]")
            }
            if (PAREN_COORD_PATTERN.containsMatchIn(result)) {
                result = PAREN_COORD_PATTERN.replace(result, "[REDACTED_COORD]")
            }
            if (AXIS_COORD_PATTERN.containsMatchIn(result)) {
                result = AXIS_COORD_PATTERN.replace(result, "[REDACTED_COORD]")
            }
            if (BARE_COORD_PATTERN.containsMatchIn(result)) {
                result = BARE_COORD_PATTERN.replace(result, "[REDACTED_COORD]")
            }
        }
        return result
    }

    public companion object {
        public const val DEFAULT_CAPACITY: Int = 256

        private val SECRET_PATTERN: Regex = Regex(
            "(?i)\\b([A-Za-z0-9_-]*?(?:token|key|secret|password|cookie|authorization))\\b\\s*(?:[=:]\\s*(?:bearer\\s+)?|\\s+(?:bearer\\s+)?)[^\\s,;\"'\\]\\}]+",
        )
        private val PACKAGE_PATTERN: Regex = Regex(
            "\\b(?:[a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*){2,}|(?:com|org|net|io|dev|app|me|co|edu|gov)\\.[a-z][a-z0-9_]+)\\b",
        )
        private val PAREN_COORD_PATTERN: Regex = Regex(
            "[\\(\\[]\\s*-?\\d+\\s*,\\s*-?\\d+\\s*[\\)\\]]",
        )
        private val AXIS_COORD_PATTERN: Regex = Regex(
            "(?i)\\b[xy]\\s*[=:]\\s*-?\\d+(?:\\s*,\\s*[xy]\\s*[=:]\\s*-?\\d+)*",
        )
        private val BARE_COORD_PATTERN: Regex = Regex(
            "\\b\\d{2,5}\\s*,\\s*\\d{2,5}\\b",
        )
    }
}
