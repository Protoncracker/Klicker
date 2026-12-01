package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.ErrStore
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

public class StoreFileFrameTest {
    @Test public fun kindsRoundTripUnicodeAndDoNotRetainInputBytes() {
        assertEquals(4, StoreKind.entries.size)
        for (kind in StoreKind.entries) {
            val body = MiniJson.parse("{\"text\":\"Olá 😀\"}").value()
            val bytes = StoreFile.encode(kind, body).value()
            assertEquals("KLCK1", String(bytes, 0, 5, Charsets.US_ASCII))
            val parsed = StoreFile.parse(bytes, kind).value()
            bytes.fill(0)
            assertEquals(body, parsed.body)
            assertEquals(kind.currentFormatVersion, parsed.formatVersion)
        }
    }
    @Test public fun headerAndBodyRefusalsHaveSpecificErrorTypes() {
        val cases = listOf(
            byteArrayOf() to ErrStore.TruncatedFrame::class.java,
            "KLCK".toByteArray() to ErrStore.TruncatedFrame::class.java,
            frame("null").also { it[0] = 0 } to ErrStore.BadMagic::class.java,
            frame("null", version = 65535) to ErrStore.FutureVersion::class.java,
            frame("null", version = 0) to ErrStore.BadJson::class.java,
            frame("null", declared = 5) to ErrStore.TruncatedFrame::class.java,
            frame("null", declared = 3) to ErrStore.TruncatedFrame::class.java,
            frame("") to ErrStore.BadJson::class.java,
            frame("{\"a\":1,\"a\":2}") to ErrStore.DuplicateKey::class.java,
            frame("01") to ErrStore.BadJson::class.java,
            frame("null", declared = 1_048_577) to ErrStore.Oversize::class.java,
            frame("null", declared = 0xffff_ffffL) to ErrStore.Oversize::class.java,
        )
        for ((bytes, type) in cases) assertTrue(type.isInstance(StoreFile.parse(bytes).error()))
    }
    @Test public fun hostileLengthDoesNotAllocateInProportionToDeclaration() {
        val bytes = frame("null", declared = 0xffff_ffffL)
        repeat(10_000) { StoreFile.parse(bytes) }
        val bean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        assertTrue(bean.isThreadAllocatedMemorySupported)
        bean.isThreadAllocatedMemoryEnabled = true
        val thread = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(thread)
        val result = StoreFile.parse(bytes)
        val allocated = bean.getThreadAllocatedBytes(thread) - before
        assertTrue(result.error() is ErrStore.Oversize)
        assertTrue("allocated=$allocated", allocated < 4096)
    }
    @Test public fun serializerChecksVersionAndUtf8ByteCeiling() {
        val body = MiniJson.parse("null").value()
        assertTrue(StoreFile.encode(StoreKind.Profiles, body, 0).error() is ErrStore.BadJson)
        assertTrue(StoreFile.encode(StoreKind.Profiles, body, 65535).error() is ErrStore.FutureVersion)
        val expanded = JsonValue.StringValue("é".repeat(600_000))
        assertTrue(StoreFile.encode(StoreKind.Profiles, expanded).error() is ErrStore.Oversize)
        val invalid = frame("null").also { it[11] = 0xff.toByte() }
        assertTrue(StoreFile.parse(invalid).error() is ErrStore.BadJson)
    }
    private fun frame(body: String, version: Int = 1, declared: Long = body.toByteArray(Charsets.UTF_8).size.toLong()): ByteArray {
        val encoded = body.toByteArray(Charsets.UTF_8)
        val bytes = ByteArray(11 + encoded.size)
        "KLCK1".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        bytes[5] = version.toByte()
        bytes[6] = (version ushr 8).toByte()
        repeat(4) { bytes[7 + it] = (declared ushr (it * 8)).toByte() }
        encoded.copyInto(bytes, 11)
        return bytes
    }
}
