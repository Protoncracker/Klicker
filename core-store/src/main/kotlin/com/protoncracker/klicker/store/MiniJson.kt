package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Collections

public enum class JsonKind { Null, Boolean, Number, String, Array, Object }

/** Immutable tree; collection nodes own unmodifiable parser-created storage. */
public sealed interface JsonValue {
    public val kind: JsonKind
    public data object NullValue : JsonValue { override val kind: JsonKind = JsonKind.Null }
    public data class BooleanValue(public val value: Boolean) : JsonValue { override val kind: JsonKind = JsonKind.Boolean }
    public data class NumberValue internal constructor(public val canonical: String) : JsonValue { override val kind: JsonKind = JsonKind.Number }
    public data class StringValue(public val value: String) : JsonValue { override val kind: JsonKind = JsonKind.String }
    public class ArrayValue internal constructor(public val values: List<JsonValue>) : JsonValue {
        override val kind: JsonKind = JsonKind.Array
        override fun equals(other: Any?): Boolean = other is ArrayValue && values == other.values
        override fun hashCode(): Int = values.hashCode()
    }
    public class ObjectValue internal constructor(public val values: Map<String, JsonValue>) : JsonValue {
        override val kind: JsonKind = JsonKind.Object
        override fun equals(other: Any?): Boolean = other is ObjectValue && values == other.values
        override fun hashCode(): Int = values.hashCode()
    }
}

/** Configuration-time JSON boundary. No exceptions or partial tree cross this module. */
public object MiniJson {
    public const val MAX_SIZE: Int = 1_048_576
    private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)

    /** Parses bounded JSON with depth 1..128 (default 32). Integer literals fit Long;
     * decimal/exponent literals must be finite and bounded in spelling/scale.
     * O(N), N<=1 MiB characters; returns BadJson/DuplicateKey/Oversize/AllocationFailed.
     * Pure, caller owns immutable output; exclude concurrent CharSequence mutation. */
    public fun parse(text: CharSequence?, maxDepth: Int = 32, fileName: String = "<memory>"): Result<JsonValue, McError> = guarded(fileName) {
        if (text == null || maxDepth !in 1..128) fail(ErrStore.BadJson(fileName, 0))
        if (text.length > MAX_SIZE) fail(ErrStore.Oversize(fileName, text.length.toLong()))
        Parser(text, maxDepth, fileName).parse()
    }

    /** Strict UTF-8 decoding, with malformed/unmappable bytes refused, never replaced.
     * O(N), bytes<=1 MiB; same errors/lifetime as parse. Caller owns and must not mutate
     * bytes during the call. No I/O occurs; the decoded body is not retained. */
    public fun parseUtf8(bytes: ByteArray, maxDepth: Int = 32, fileName: String = "<memory>"): Result<JsonValue, McError> =
        parseUtf8Slice(bytes, 0, bytes.size, maxDepth, fileName)

    internal fun parseUtf8Slice(bytes: ByteArray, offset: Int, length: Int, maxDepth: Int, fileName: String): Result<JsonValue, McError> = guarded(fileName) {
        if (length > MAX_SIZE) fail(ErrStore.Oversize(fileName, length.toLong()))
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val decoded = try { decoder.decode(ByteBuffer.wrap(bytes, offset, length)) }
        catch (_: CharacterCodingException) { fail(ErrStore.BadJson(fileName, 0)) }
        when (val result = parse(decoded, maxDepth, fileName)) {
            is Result.Ok -> result.value
            is Result.Err -> fail(result.error)
        }
    }

    /** Serializes sorted keys and canonical numbers. Rejects malformed externally
     * constructed strings/numbers and depth/output excess; typed errors as parse.
     * O(N + sum(K log K)) for object-key sorting, bounded 1 MiB output/depth128.
     * Pure, caller owns String output; no partial output escapes on failure. */
    public fun serialize(value: JsonValue, fileName: String = "<memory>"): Result<String, McError> = guarded(fileName) {
        Writer(fileName).write(value)
    }

    private inline fun <T> guarded(fileName: String, block: () -> T): Result<T, McError> = try {
        try {
            Result.Ok(block())
        } catch (failure: JsonFailure) {
            Result.Err(failure.error)
        } catch (_: RuntimeException) {
            Result.Err(ErrStore.BadJson(fileName, 0))
        }
    } catch (_: OutOfMemoryError) {
        allocationFailure
    }
}

private class JsonFailure(val error: McError) : RuntimeException(null, null, false, false)
private fun fail(error: McError): Nothing = throw JsonFailure(error)

private object JsonGrammar {
    val number = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
    val whitespace = setOf(' ', '\t', '\r', '\n')
    val escapes = mapOf('"' to '"', '\\' to '\\', '/' to '/', 'b' to '\b', 'f' to '\u000c', 'n' to '\n', 'r' to '\r', 't' to '\t')
    val outputEscapes = mapOf('"' to "\\\"", '\\' to "\\\\", '\b' to "\\b", '\u000c' to "\\f", '\n' to "\\n", '\r' to "\\r", '\t' to "\\t")
    val hex = IntArray(128) { -1 }.apply {
        for (index in 0..9) this['0'.code + index] = index
        for (index in 0..5) {
            this['a'.code + index] = index + 10
            this['A'.code + index] = index + 10
        }
    }
    val readers: Map<Char, (Parser, Int) -> JsonValue> = buildMap {
        put('n') { parser, _ -> parser.literal("null", JsonValue.NullValue) }
        put('t') { parser, _ -> parser.literal("true", JsonValue.BooleanValue(true)) }
        put('f') { parser, _ -> parser.literal("false", JsonValue.BooleanValue(false)) }
        put('"') { parser, _ -> JsonValue.StringValue(parser.string()) }
        put('[') { parser, depth -> parser.array(depth) }
        put('{') { parser, depth -> parser.objectValue(depth) }
        val readNumber: (Parser, Int) -> JsonValue = { parser, _ -> parser.number() }
        put('-', readNumber)
        for (digit in '0'..'9') put(digit, readNumber)
    }
}

private fun canonicalNumber(raw: String, fileName: String, offset: Int): String {
    if (raw.length > 1024 || !JsonGrammar.number.matches(raw)) fail(ErrStore.BadJson(fileName, offset))
    if (raw.indexOf('.') < 0 && raw.indexOf('e', ignoreCase = true) < 0 && raw.toLongOrNull() == null) {
        fail(ErrStore.BadJson(fileName, offset))
    }
    val decimal = BigDecimal(raw)
    if (decimal.scale() !in -308..4096 || !decimal.toDouble().isFinite()) fail(ErrStore.BadJson(fileName, offset))
    return decimal.stripTrailingZeros().toString()
}

private fun validSurrogates(text: String): Boolean {
    var index = 0
    while (index < text.length) {
        val character = text[index++]
        if (character.isHighSurrogate()) {
            if (index == text.length || !text[index++].isLowSurrogate()) return false
        } else if (character.isLowSurrogate()) return false
    }
    return true
}

private class Parser(private val text: CharSequence, private val maximumDepth: Int, private val fileName: String) {
    private var cursor = 0
    private val length = text.length
    fun parse(): JsonValue {
        val value = value(0)
        whitespace()
        if (cursor != length) bad()
        return value
    }
    private fun value(depth: Int): JsonValue {
        whitespace()
        if (cursor == length) bad()
        val reader = JsonGrammar.readers[text[cursor]] ?: bad()
        return reader(this, depth)
    }
    fun literal(token: String, result: JsonValue): JsonValue {
        for (character in token) if (cursor == length || text[cursor++] != character) bad()
        return result
    }
    fun number(): JsonValue {
        val match = JsonGrammar.number.find(text, cursor) ?: bad()
        if (match.range.first != cursor) bad()
        val canonical = canonicalNumber(match.value, fileName, cursor)
        cursor = match.range.last + 1
        return JsonValue.NumberValue(canonical)
    }
    fun string(): String {
        expect('"')
        val result = StringBuilder()
        while (cursor < length) {
            val character = text[cursor++]
            if (character == '"') {
                val owned = result.toString()
                if (!validSurrogates(owned)) bad()
                return owned
            }
            if (character.code < 32) bad()
            if (character != '\\') result.append(character)
            else {
                if (cursor == length) bad()
                val escape = text[cursor++]
                if (escape == 'u') {
                    if (length - cursor < 4) bad()
                    var code = 0
                    repeat(4) {
                        val characterCode = text[cursor++].code
                        if (characterCode >= JsonGrammar.hex.size) bad()
                        val digit = JsonGrammar.hex[characterCode]
                        if (digit < 0) bad()
                        code = code * 16 + digit
                    }
                    result.append(code.toChar())
                } else result.append(JsonGrammar.escapes[escape] ?: bad())
            }
        }
        bad()
    }
    fun array(depth: Int): JsonValue {
        if (depth >= maximumDepth) bad()
        expect('[')
        val values = ArrayList<JsonValue>()
        whitespace()
        if (!consume(']')) {
            do { values.add(value(depth + 1)); whitespace() } while (consume(','))
            expect(']')
        }
        return JsonValue.ArrayValue(Collections.unmodifiableList(values))
    }
    fun objectValue(depth: Int): JsonValue {
        if (depth >= maximumDepth) bad()
        expect('{')
        val values = HashMap<String, JsonValue>()
        whitespace()
        if (!consume('}')) {
            do {
                whitespace()
                val key = string()
                if (values.containsKey(key)) fail(ErrStore.DuplicateKey(fileName, cursor))
                whitespace()
                expect(':')
                values[key] = value(depth + 1)
                whitespace()
            } while (consume(','))
            expect('}')
        }
        return JsonValue.ObjectValue(Collections.unmodifiableMap(values))
    }
    private fun whitespace() { while (cursor < length && text[cursor] in JsonGrammar.whitespace) cursor++ }
    private fun consume(character: Char): Boolean {
        if (cursor < length && text[cursor] == character) { cursor++; return true }
        return false
    }
    private fun expect(character: Char) { if (!consume(character)) bad() }
    private fun bad(): Nothing = fail(ErrStore.BadJson(fileName, cursor))
}

private class Writer(private val fileName: String) {
    private val output = StringBuilder()
    fun write(value: JsonValue): String { value(value, 0); return output.toString() }
    private fun value(value: JsonValue, depth: Int) {
        if (depth > 128) fail(ErrStore.BadJson(fileName, output.length))
        writers[value.kind.ordinal](this, value, depth)
    }
    private fun append(text: String) {
        if (text.length > MiniJson.MAX_SIZE - output.length) fail(ErrStore.Oversize(fileName, output.length.toLong() + text.length))
        output.append(text)
    }
    private fun append(character: Char) {
        if (output.length == MiniJson.MAX_SIZE) fail(ErrStore.Oversize(fileName, output.length.toLong() + 1))
        output.append(character)
    }
    private fun string(text: String) {
        if (text.length > MiniJson.MAX_SIZE) fail(ErrStore.Oversize(fileName, text.length.toLong()))
        if (!validSurrogates(text)) fail(ErrStore.BadJson(fileName, output.length))
        append("\"")
        for (character in text) {
            val escape = JsonGrammar.outputEscapes[character]
            if (escape != null) append(escape)
            else if (character.code < 32) append("\\u" + character.code.toString(16).padStart(4, '0'))
            else append(character)
        }
        append("\"")
    }
    private fun array(values: List<JsonValue>, depth: Int) {
        append("[")
        for (index in values.indices) {
            if (index > 0) append(",")
            value(values[index], depth + 1)
        }
        append("]")
    }
    private fun objectValue(values: Map<String, JsonValue>, depth: Int) {
        append("{")
        var first = true
        for (key in values.keys.sorted()) {
            if (!first) append(",")
            first = false
            string(key)
            append(":")
            value(values.getValue(key), depth + 1)
        }
        append("}")
    }
    private companion object {
        val writers: Array<(Writer, JsonValue, Int) -> Unit> = arrayOf(
            { writer, _, _ -> writer.append("null") },
            { writer, value, _ -> writer.append((value as JsonValue.BooleanValue).value.toString()) },
            { writer, value, _ -> writer.append(canonicalNumber((value as JsonValue.NumberValue).canonical, writer.fileName, writer.output.length)) },
            { writer, value, _ -> writer.string((value as JsonValue.StringValue).value) },
            { writer, value, depth -> writer.array((value as JsonValue.ArrayValue).values, depth) },
            { writer, value, depth -> writer.objectValue((value as JsonValue.ObjectValue).values, depth) },
        )
    }
}
