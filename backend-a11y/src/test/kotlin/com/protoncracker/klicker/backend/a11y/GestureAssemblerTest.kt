package com.protoncracker.klicker.backend.a11y

import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.Capabilities
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

public class GestureAssemblerTest {
    private fun capabilities(maxContacts: Int = 4, maxDurationNanos: Long = 5_000_000_000L): Capabilities =
        (Capabilities.create(maxContacts, maxDurationNanos, 100.0, 1_000_000L, 1.0, 1_000L) as Result.Ok).value

    private fun batch(capacity: Int = 8): BatchBuffer =
        (BatchBuffer.create(capacity) as Result.Ok).value

    @Test
    public fun singleContactAssemblesExactCoordinatesAndTiming() {
        val caps = capabilities(maxContacts = 3, maxDurationNanos = 2_000_000_000L)
        val buffer = batch()
        assertTrue(buffer.append(120, 340, 120, 340, 0L, 15_000_000L, 1, false) is Result.Ok)
        val active = BooleanArray(caps.maxConcurrentContacts)

        val result = GestureAssembler.assembleSpec(buffer, caps, active)
        assertTrue(result is Result.Ok)
        val spec = (result as Result.Ok).value
        assertEquals(1, spec.strokes.size)
        val stroke = spec.strokes[0]
        assertEquals(1, stroke.contactId)
        assertEquals(120, stroke.x)
        assertEquals(340, stroke.y)
        assertEquals(120, stroke.endX)
        assertEquals(340, stroke.endY)
        assertEquals(0L, stroke.startOffsetNanos)
        assertEquals(15_000_000L, stroke.durationNanos)
        assertFalse(stroke.continues)
        assertFalse(stroke.isContinuation)
        assertFalse(active[1])
    }

    @Test
    public fun multiContactOffsetsPreserveAllStrokesAndContacts() {
        val caps = capabilities(maxContacts = 3, maxDurationNanos = 2_000_000_000L)
        val buffer = batch()
        assertTrue(buffer.append(10, 20, 10, 20, 0L, 10_000_000L, 0, false) is Result.Ok)
        assertTrue(buffer.append(50, 60, 100, 120, 5_000_000L, 25_000_000L, 2, true) is Result.Ok)
        val active = BooleanArray(caps.maxConcurrentContacts)

        val result = GestureAssembler.assembleSpec(buffer, caps, active)
        assertTrue(result is Result.Ok)
        val strokes = (result as Result.Ok).value.strokes
        assertEquals(2, strokes.size)
        assertEquals(0, strokes[0].contactId)
        assertEquals(2, strokes[1].contactId)
        assertEquals(5_000_000L, strokes[1].startOffsetNanos)
        assertEquals(25_000_000L, strokes[1].durationNanos)
        assertEquals(100, strokes[1].endX)
        assertEquals(120, strokes[1].endY)
        assertFalse(active[0])
        assertTrue(active[2])
    }

    @Test
    public fun continuationStrokesTrackActiveIdsAcrossBatches() {
        val caps = capabilities(maxContacts = 2, maxDurationNanos = 2_000_000_000L)
        val buffer = batch()
        val active = BooleanArray(caps.maxConcurrentContacts)

        assertTrue(buffer.append(100, 200, 150, 200, 0L, 20_000_000L, 0, true) is Result.Ok)
        val first = (GestureAssembler.assembleSpec(buffer, caps, active) as Result.Ok).value
        assertFalse(first.strokes[0].isContinuation)
        assertTrue(first.strokes[0].continues)
        assertTrue(active[0])

        assertTrue(buffer.clear() is Result.Ok)
        assertTrue(buffer.append(150, 200, 200, 250, 0L, 20_000_000L, 0, false) is Result.Ok)
        val second = (GestureAssembler.assembleSpec(buffer, caps, active) as Result.Ok).value
        assertTrue(second.strokes[0].isContinuation)
        assertFalse(second.strokes[0].continues)
        assertFalse(active[0])
    }

    @Test
    public fun overrunContactCountRefusedWithoutMutatingState() {
        val caps = capabilities(maxContacts = 2, maxDurationNanos = 2_000_000_000L)
        val buffer = batch()
        assertTrue(buffer.append(10, 10, 10, 10, 0L, 1_000_000L, 0, false) is Result.Ok)
        assertTrue(buffer.append(20, 20, 20, 20, 0L, 1_000_000L, 1, false) is Result.Ok)
        assertTrue(buffer.append(30, 30, 30, 30, 0L, 1_000_000L, 0, false) is Result.Ok)
        val active = booleanArrayOf(true, false)

        val result = GestureAssembler.assembleSpec(buffer, caps, active)
        assertTrue(result is Result.Err)
        val err = (result as Result.Err).error
        assertTrue(err is ErrBackend.Overrun)
        assertEquals(BackendId.Accessibility, (err as ErrBackend.Overrun).backend)
        assertEquals(2, err.capacity)
        assertTrue(active[0])
        assertFalse(active[1])
    }

    @Test
    public fun overrunDurationSpanAndOverflowRefusedWithoutMutatingState() {
        val caps = capabilities(maxContacts = 2, maxDurationNanos = 100_000_000L)
        val active = booleanArrayOf(true, false)

        val spanBuffer = batch()
        assertTrue(spanBuffer.append(10, 10, 10, 10, 0L, 10_000_000L, 0, false) is Result.Ok)
        assertTrue(spanBuffer.append(20, 20, 20, 20, 90_000_000L, 10_000_001L, 1, false) is Result.Ok)
        val spanResult = GestureAssembler.assembleSpec(spanBuffer, caps, active)
        assertTrue(spanResult is Result.Err)
        assertTrue((spanResult as Result.Err).error is ErrBackend.Overrun)
        assertTrue(active[0])

        val overflowBuffer = batch()
        assertTrue(overflowBuffer.append(10, 10, 10, 10, Long.MAX_VALUE - 5L, 100L, 0, false) is Result.Ok)
        val overflowResult = GestureAssembler.assembleSpec(overflowBuffer, caps, active)
        assertTrue(overflowResult is Result.Err)
        assertTrue((overflowResult as Result.Err).error is ErrBackend.Overrun)
        assertTrue(active[0])
    }

    @Test
    public fun emptyInvalidContactTimingAndDuplicateIdsRejectedAtomically() {
        val caps = capabilities(maxContacts = 2, maxDurationNanos = 100_000_000L)
        val active = booleanArrayOf(true, false)

        val empty = batch()
        assertRejected(GestureAssembler.assembleSpec(empty, caps, active))

        val badContact = batch()
        assertTrue(badContact.append(10, 10, 10, 10, 0L, 1_000_000L, 2, false) is Result.Ok)
        assertRejected(GestureAssembler.assembleSpec(badContact, caps, active))

        val negativeContact = batch()
        assertTrue(negativeContact.append(10, 10, 10, 10, 0L, 1_000_000L, -1, false) is Result.Ok)
        assertRejected(GestureAssembler.assembleSpec(negativeContact, caps, active))

        val zeroDuration = batch()
        assertTrue(zeroDuration.append(10, 10, 10, 10, 0L, 0L, 0, false) is Result.Ok)
        assertRejected(GestureAssembler.assembleSpec(zeroDuration, caps, active))

        val negativeOffset = batch()
        assertTrue(negativeOffset.append(10, 10, 10, 10, -1L, 1_000_000L, 0, false) is Result.Ok)
        assertRejected(GestureAssembler.assembleSpec(negativeOffset, caps, active))

        val duplicateId = batch()
        assertTrue(duplicateId.append(10, 10, 10, 10, 0L, 1_000_000L, 1, true) is Result.Ok)
        assertTrue(duplicateId.append(20, 20, 20, 20, 0L, 1_000_000L, 1, false) is Result.Ok)
        assertRejected(GestureAssembler.assembleSpec(duplicateId, caps, active))
        assertTrue(active[0])
        assertFalse(active[1])
    }

    @Test
    public fun sourceFilesContainNoHardcodedStrokeOrDurationLimits() {
        val mainKotlinDir = listOf(
            File("src/main/kotlin"),
            File("backend-a11y/src/main/kotlin"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate backend-a11y/src/main/kotlin from ${File(".").absolutePath}")

        val forbiddenLiterals = listOf(
            Regex("""\b10\b"""),
            Regex("""\b60000\b"""),
            Regex("""\b60_000\b"""),
            Regex("""\b60000000000L?\b"""),
            Regex("""\b60_000_000_000L?\b"""),
        )
        val ktFiles = mainKotlinDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected Kotlin source files in $mainKotlinDir", ktFiles.isNotEmpty())
        for (file in ktFiles) {
            val text = file.readText()
            for (pattern in forbiddenLiterals) {
                assertFalse(
                    "Found forbidden hardcoded limit literal ${pattern.pattern} in ${file.name}",
                    pattern.containsMatchIn(text),
                )
            }
        }
    }

    private fun assertRejected(result: Result<GestureSpec, McError>) {
        assertTrue("Expected Result.Err, got $result", result is Result.Err)
        val err = (result as Result.Err).error
        assertTrue("Expected ErrBackend.Rejected, got $err", err is ErrBackend.Rejected)
    }

    @Test
    public fun validateContactAllowsRemappedNonNegativeIdsWhenEnabled() {
        val caps = capabilities(maxContacts = 2, maxDurationNanos = 100_000_000L)
        val contact = com.protoncracker.klicker.model.PlannedContact().apply {
            x = 10
            y = 20
            endX = 10
            endY = 20
            startOffsetNanos = 0L
            durationNanos = 5_000_000L
            contactId = 5
            continues = false
        }
        assertTrue(GestureAssembler.validateContact(contact, caps, allowRemappedId = false) is ErrBackend.Rejected)
        assertEquals(null, GestureAssembler.validateContact(contact, caps, allowRemappedId = true))

        contact.contactId = -1
        assertTrue(GestureAssembler.validateContact(contact, caps, allowRemappedId = true) is ErrBackend.Rejected)
    }

    @Test
    public fun overlappingSameFingerStrokesAreSeparatedByMinimumLiftGap() {
        val caps = capabilities(maxContacts = 4, maxDurationNanos = 5_000_000_000L)
        val buffer = batch(8)
        // 1ms period with 1ms duration (same-ms UP+DOWN boundary collision)
        for (i in 0 until 4) {
            assertTrue(buffer.append(500, 500, 500, 500, i * 1_000_000L, 1_000_000L, 0, false) is Result.Ok)
        }
        val starts = LongArray(4)
        val durs = LongArray(4)
        val ends = LongArray(4)
        val logicalIds = IntArray(4)
        val err = GestureAssembler.sanitizeStrokeTimingsMs(
            batch = buffer,
            count = 4,
            maxContacts = 4,
            maxDurationMs = 5_000L,
            isContinuation = null,
            outStartMs = starts,
            outDurMs = durs,
            outEndMs = ends,
            outLogicalIds = logicalIds,
            scratchContact = com.protoncracker.klicker.model.PlannedContact(),
        )
        assertEquals(null, err)
        // [0..1], [2..3], [4..5], [6..7] -> strict 1ms lift gap, zero overlap / zero same-ms boundary collision
        assertEquals(0L, starts[0])
        assertEquals(1L, ends[0])
        assertEquals(2L, starts[1])
        assertEquals(3L, ends[1])
        assertEquals(4L, starts[2])
        assertEquals(5L, ends[2])
        assertEquals(6L, starts[3])
        assertEquals(7L, ends[3])
    }

    @Test
    public fun periodSmallerThanDurationSeparatesSameFingerStrokesCleanly() {
        val buffer = batch(8)
        // 1ms period with 8ms hold duration -> must not stack simultaneous pointers on same finger
        for (i in 0 until 3) {
            assertTrue(buffer.append(500, 500, 500, 500, i * 1_000_000L, 8_000_000L, 0, false) is Result.Ok)
        }
        val starts = LongArray(3)
        val durs = LongArray(3)
        val ends = LongArray(3)
        val logicalIds = IntArray(3)
        val err = GestureAssembler.sanitizeStrokeTimingsMs(
            batch = buffer,
            count = 3,
            maxContacts = 4,
            maxDurationMs = 5_000L,
            isContinuation = null,
            outStartMs = starts,
            outDurMs = durs,
            outEndMs = ends,
            outLogicalIds = logicalIds,
            scratchContact = com.protoncracker.klicker.model.PlannedContact(),
        )
        assertEquals(null, err)
        assertEquals(0L, starts[0])
        assertEquals(8L, ends[0])
        assertEquals(9L, starts[1])
        assertEquals(17L, ends[1])
        assertEquals(18L, starts[2])
        assertEquals(26L, ends[2])
    }

    @Test
    public fun nonOverlappingAndSimultaneousDistinctContactsKeepExactTimings() {
        // 20ms period / 8ms duration -> untouched
        val seqBuffer = batch(8)
        assertTrue(seqBuffer.append(100, 100, 100, 100, 0L, 8_000_000L, 0, false) is Result.Ok)
        assertTrue(seqBuffer.append(100, 100, 100, 100, 20_000_000L, 8_000_000L, 0, false) is Result.Ok)
        val starts = LongArray(3)
        val durs = LongArray(3)
        val ends = LongArray(3)
        val logicalIds = IntArray(3)
        val scratch = com.protoncracker.klicker.model.PlannedContact()
        assertEquals(
            null,
            GestureAssembler.sanitizeStrokeTimingsMs(seqBuffer, 2, 4, 5_000L, null, starts, durs, ends, logicalIds, scratch),
        )
        assertEquals(0L, starts[0])
        assertEquals(20L, starts[1])

        // 3 distinct fingers at t=0 -> all remain simultaneous at t=0
        val syncBuffer = batch(8)
        assertTrue(syncBuffer.append(100, 100, 100, 100, 0L, 20_000_000L, 0, false) is Result.Ok)
        assertTrue(syncBuffer.append(200, 200, 200, 200, 0L, 20_000_000L, 1, false) is Result.Ok)
        assertTrue(syncBuffer.append(300, 300, 300, 300, 0L, 20_000_000L, 2, false) is Result.Ok)
        assertEquals(
            null,
            GestureAssembler.sanitizeStrokeTimingsMs(syncBuffer, 3, 4, 5_000L, null, starts, durs, ends, logicalIds, scratch),
        )
        assertEquals(0L, starts[0])
        assertEquals(0L, starts[1])
        assertEquals(0L, starts[2])
    }

    @Test
    public fun crossFingerExactBoundaryCollisionIsShiftedByOneMs() {
        val buffer = batch(8)
        assertTrue(buffer.append(100, 100, 100, 100, 0L, 10_000_000L, 0, false) is Result.Ok)
        assertTrue(buffer.append(200, 200, 200, 200, 10_000_000L, 10_000_000L, 1, false) is Result.Ok)
        val starts = LongArray(2)
        val durs = LongArray(2)
        val ends = LongArray(2)
        val logicalIds = IntArray(2)
        val err = GestureAssembler.sanitizeStrokeTimingsMs(
            batch = buffer,
            count = 2,
            maxContacts = 4,
            maxDurationMs = 5_000L,
            isContinuation = null,
            outStartMs = starts,
            outDurMs = durs,
            outEndMs = ends,
            outLogicalIds = logicalIds,
            scratchContact = com.protoncracker.klicker.model.PlannedContact(),
        )
        assertEquals(null, err)
        assertEquals(0L, starts[0])
        assertEquals(10L, ends[0])
        assertEquals(11L, starts[1])
        assertEquals(21L, ends[1])
    }
}
