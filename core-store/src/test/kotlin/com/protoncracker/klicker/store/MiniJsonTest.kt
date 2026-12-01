package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun <T> Result<T, McError>.value(): T = (this as Result.Ok).value
internal fun Result<*, McError>.error(): McError = (this as Result.Err).error

public class MiniJsonTest {
    @Test public fun everyValueShapeRoundTripsThroughImmutableTrees() {
        for (text in listOf("null", "true", "false", "0", "-9223372036854775808", "9223372036854775807",
            "0.125", "1.25e2", "\"hello\\nworld\"", "[]", "{}", "[null,true,2,{},[\"a\"]]",
            "{\"z\":2,\"a\":[1,false],\"unicode\":\"Olá 😀\"}")) {
            val tree = MiniJson.parse(text).value()
            assertEquals(tree, MiniJson.parse(MiniJson.serialize(tree).value()).value())
        }
    }
    @Test public fun sortedKeysAndCanonicalNumbersProduceStableBytes() {
        val one = MiniJson.parse("{\"z\":1.2500,\"a\":1e0}").value()
        val two = MiniJson.parse("{\"a\":1.0,\"z\":1.25}").value()
        assertEquals(one, two)
        assertEquals("{\"a\":1,\"z\":1.25}", MiniJson.serialize(one).value())
        assertEquals(MiniJson.serialize(one).value(), MiniJson.serialize(two).value())
    }
    @Test public fun escapedSurrogatePairAndStringEscapesAreDecoded() {
        val text = "\"\\uD83D\\uDE00\\t\\r\\b\\f\\n\\\\\\\"\\/\""
        val value = MiniJson.parse(text).value() as JsonValue.StringValue
        assertEquals("😀\t\r\b\u000c\n\\\"/", value.value)
        assertEquals(value, MiniJson.parse(MiniJson.serialize(value).value()).value())
    }
    @Test public fun objectAndArrayStorageCannotBeMutated() {
        val tree = MiniJson.parse("{\"a\":[1]}").value() as JsonValue.ObjectValue
        try { (tree.values as MutableMap).clear(); throw AssertionError("mutable object") }
        catch (_: UnsupportedOperationException) { }
        val array = tree.values.getValue("a") as JsonValue.ArrayValue
        try { (array.values as MutableList).clear(); throw AssertionError("mutable array") }
        catch (_: UnsupportedOperationException) { }
        assertTrue(tree.values.containsKey("a"))
    }
}
