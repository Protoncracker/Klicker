package com.protoncracker.klicker.app

import com.protoncracker.klicker.app.diagnostics.DiagnosticEvent
import com.protoncracker.klicker.app.diagnostics.EventLevel
import com.protoncracker.klicker.app.diagnostics.EventRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

public class EventRingTest {
    @Test
    public fun defaultCapacityIs256AndOverwritesOldestOnOverflow() {
        assertEquals(256, EventRing.DEFAULT_CAPACITY)
        var clock = 1_000L
        val ring = EventRing(clockMillis = { clock++ })

        for (i in 0 until 300) {
            ring.recordInfo("Tag", "event_$i")
        }

        val snap: List<DiagnosticEvent> = ring.snapshot()
        assertEquals(256, snap.size)
        assertEquals("event_44", snap.first().message)
        assertEquals("event_299", snap.last().message)
        assertEquals(1_044L, snap.first().timestampMillis)
        assertEquals(1_299L, snap.last().timestampMillis)
    }

    @Test
    public fun redactsSecretsPackagesAndCoordinatesAtWriteTime() {
        val ring = EventRing(redactSensitiveData = true, clockMillis = { 5_000L })

        ring.recordError(
            "Auth",
            "token=abc12345 api_key: secret_key_999 secret=topsecret password mypass cookie=sess_42 authorization: Bearer jwt.part.sig",
        )
        ring.recordWarn(
            "Target",
            "foreground com.example.targetapp at (540, 1200) x=120, y=340 and 400,800",
        )
        ring.recordInfo("Store", "failed reading settings.klck")

        val snap = ring.snapshot()
        assertEquals(3, snap.size)

        val secretMsg = snap[0].message
        assertFalse(secretMsg.contains("abc12345"))
        assertFalse(secretMsg.contains("secret_key_999"))
        assertFalse(secretMsg.contains("topsecret"))
        assertFalse(secretMsg.contains("mypass"))
        assertFalse(secretMsg.contains("sess_42"))
        assertFalse(secretMsg.contains("jwt.part.sig"))
        assertTrue(secretMsg.contains("[REDACTED]"))

        val targetMsg = snap[1].message
        assertFalse(targetMsg.contains("com.example.targetapp"))
        assertFalse(targetMsg.contains("540"))
        assertFalse(targetMsg.contains("1200"))
        assertFalse(targetMsg.contains("120"))
        assertFalse(targetMsg.contains("340"))
        assertFalse(targetMsg.contains("400"))
        assertFalse(targetMsg.contains("800"))
        assertTrue(targetMsg.contains("[REDACTED_PKG]"))
        assertTrue(targetMsg.contains("[REDACTED_COORD]"))

        assertTrue(snap[2].message.contains("settings.klck"))

        val exported = ring.exportText()
        assertFalse(exported.contains("com.example.targetapp"))
        assertFalse(exported.contains("jwt.part.sig"))
        assertTrue(exported.contains("[Error]"))
    }

    @Test
    public fun unredactedModePreservesPackagesAndCoordinatesWhileStillRedactingSecrets() {
        val ring = EventRing(redactSensitiveData = false, clockMillis = { 2_000L })
        ring.recordInfo("Target", "pkg com.example.game (100, 200) token=should_hide")

        val msg = ring.snapshot().single().message
        assertTrue(msg.contains("com.example.game"))
        assertTrue(msg.contains("(100, 200)"))
        assertFalse(msg.contains("should_hide"))
        assertTrue(msg.contains("[REDACTED]"))
    }

    @Test
    public fun clearEmptiesRingAndResetsLevelTracking() {
        val ring = EventRing(capacity = 4)
        ring.recordInfo("A", "one")
        ring.recordWarn("B", "two")
        ring.recordError("C", "three")
        assertEquals(3, ring.snapshot().size)
        assertEquals(EventLevel.Warn, ring.snapshot()[1].level)

        ring.clear()
        assertTrue(ring.snapshot().isEmpty())
        assertEquals("", ring.exportText())
    }

    @Test
    public fun concurrentWritersAndReadersStayBoundedWithoutCorruption() {
        val ring = EventRing()
        val writers = 4
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(writers)

        for (w in 0 until writers) {
            Thread {
                startLatch.await()
                for (i in 0 until 200) {
                    ring.recordInfo("W$w", "msg_$i")
                    if (i % 20 == 0) {
                        assertTrue(ring.snapshot().size <= EventRing.DEFAULT_CAPACITY)
                    }
                }
                doneLatch.countDown()
            }.start()
        }

        startLatch.countDown()
        assertTrue(doneLatch.await(5, TimeUnit.SECONDS))
        assertEquals(EventRing.DEFAULT_CAPACITY, ring.snapshot().size)
    }
}
