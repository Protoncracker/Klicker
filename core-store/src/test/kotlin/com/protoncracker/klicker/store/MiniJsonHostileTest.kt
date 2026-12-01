package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.McError
import org.junit.Assert.assertTrue
import org.junit.Test

public class MiniJsonHostileTest {
    @Test public fun duplicateKeysAreRejectedAfterEscapeDecodingAtEveryDepth() {
        for (text in listOf("{\"a\":1,\"a\":2}", "{\"a\":1,\"\\u0061\":2}", "[{\"a\":1,\"a\":1}]")) {
            assertTrue(MiniJson.parse(text).error() is ErrStore.DuplicateKey)
        }
    }
    @Test public fun malformedGrammarStringsNumbersAndSurrogatesAreTypedErrors() {
        for (text in listOf("", "  \r\n", "01", "-01", "1.", "1e", "+1", "NaN", "Infinity",
            "9223372036854775808", "-9223372036854775809", "1e999999999", "[1,]", "{\"a\":1,}",
            "/*x*/null", "null false", "{a:1}", "\"unterminated", "\"\\u123X\"", "\"\\x\"",
            "\"\\uD800\"", "\"\\uDC00\"", "\"\\u１２３４\"", "\"\\u٠٠٤١\"",
            "\"\uD800\"", "\"\uDC00\"", "\"a\u0000b\"", "\"a\nb\"")) {
            assertTrue("accepted $text", MiniJson.parse(text).error() is ErrStore.BadJson)
        }
    }
    @Test public fun depthLimitsAreCheckedBeforeRecursion() {
        assertTrue(MiniJson.parse("[".repeat(32) + "0" + "]".repeat(32)) is com.protoncracker.klicker.model.Result.Ok)
        for (depth in intArrayOf(33, 64, 10_000)) {
            assertTrue(MiniJson.parse("[".repeat(depth) + "0" + "]".repeat(depth)).error() is ErrStore.BadJson)
        }
        assertTrue(MiniJson.parse("[]", maxDepth = 0).error() is ErrStore.BadJson)
        assertTrue(MiniJson.parse("[]", maxDepth = Int.MAX_VALUE).error() is ErrStore.BadJson)
    }
    @Test public fun invalidUtf8IsRejectedRatherThanReplaced() {
        for (bytes in listOf(byteArrayOf(0xc0.toByte(), 0xaf.toByte()), byteArrayOf(0xed.toByte(), 0xa0.toByte(), 0x80.toByte()), byteArrayOf(0xf0.toByte()))) {
            assertTrue(MiniJson.parseUtf8(bytes).error() is ErrStore.BadJson)
        }
        assertTrue(MiniJson.parseUtf8("\"Olá 😀\"".toByteArray(Charsets.UTF_8)) is com.protoncracker.klicker.model.Result.Ok)
    }
    @Test public fun oversizeBrokenCharSequencesAndAllocationFailureAreExplicit() {
        assertTrue(MiniJson.parse(" ".repeat(1_048_577)).error() is ErrStore.Oversize)
        val broken = object : CharSequence {
            override val length: Int get() = 1
            override fun get(index: Int): Char = throw IllegalStateException("broken")
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = this
        }
        assertTrue(MiniJson.parse(broken).error() is ErrStore.BadJson)
        val exhausted = object : CharSequence {
            override val length: Int get() = throw OutOfMemoryError("injected")
            override fun get(index: Int): Char = ' '
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = this
        }
        assertTrue(MiniJson.parse(exhausted).error() == McError.AllocationFailed)
    }
}
