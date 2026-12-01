package com.protoncracker.klicker.app

import com.protoncracker.klicker.app.recorder.CaptureOutcome
import com.protoncracker.klicker.app.recorder.Recorder
import com.protoncracker.klicker.model.ErrRecord
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.Point
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.model.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM tests for [Recorder] bounds, monotonicity, clamping, and partial-macro recovery. */
public class RecorderTest {
    private val screen: Screen = (Screen.create(1080L, 1920L) as Result.Ok).value

    @Test
    public fun emptyRecordingReturnsErrRecordEmpty() {
        val recorder = Recorder()
        assertTrue(recorder.start(screen, 10_000L) is Result.Ok)
        assertTrue(recorder.isRecording)
        assertEquals(0, recorder.contactCount)

        val result = recorder.stop("macro_empty", "Empty")
        assertEquals(Result.Err(ErrRecord.Empty), result)
        assertFalse(recorder.isRecording)
        assertNull(recorder.consumeLastPartialMacro())
    }

    @Test
    public fun enforcesCoordinateClampingMonotonicOffsetsAndDurationFloor() {
        val recorder = Recorder()
        recorder.start(screen, 0L)

        assertTrue(recorder.recordContact(-50, 5000, -100L, 100L) is Result.Ok)
        assertTrue(recorder.recordContact(2000, -10, 50_000_000L, 2_500_000L) is Result.Ok)
        assertTrue(recorder.recordContact(540, 960, 10_000_000L, 0L) is Result.Ok)

        val stopped = recorder.stop("macro_clamped", "Clamped")
        assertTrue(stopped is Result.Ok)
        val macro = (stopped as Result.Ok).value
        assertEquals(3, macro.contacts.size)

        assertEquals(Point(0, 1919), macro.contacts[0].point)
        assertEquals(0L, macro.contacts[0].offsetNanos)
        assertEquals(1_000_000L, macro.contacts[0].durationNanos)

        assertEquals(Point(1079, 0), macro.contacts[1].point)
        assertEquals(50_000_000L, macro.contacts[1].offsetNanos)
        assertEquals(2_500_000L, macro.contacts[1].durationNanos)

        assertEquals(Point(540, 960), macro.contacts[2].point)
        assertEquals(50_000_000L, macro.contacts[2].offsetNanos)
        assertEquals(1_000_000L, macro.contacts[2].durationNanos)
    }

    @Test
    public fun enforcesMaxContactsLimitWhilePreservingPartialMacro() {
        val recorder = Recorder()
        recorder.start(screen, 0L)

        for (i in 0 until Macro.MAX_CONTACTS) {
            val res = recorder.recordContact(i % 1080, i % 1920, i.toLong() * 1_000_000L, 1_000_000L)
            assertTrue("Contact $i should succeed", res is Result.Ok)
        }
        assertEquals(Macro.MAX_CONTACTS, recorder.contactCount)
        assertFalse(recorder.limitReached)

        val overflow = recorder.recordContact(10, 20, 99_999_999_999L, 1_000_000L)
        assertEquals(Result.Err(ErrRecord.LimitReached(Macro.MAX_CONTACTS)), overflow)
        assertTrue(recorder.limitReached)
        assertEquals(Macro.MAX_CONTACTS, recorder.contactCount)

        val stopped = recorder.stop("macro_full", "Full")
        assertEquals(Result.Err(ErrRecord.LimitReached(Macro.MAX_CONTACTS)), stopped)

        val partial = recorder.consumeLastPartialMacro()
        assertNotNull(partial)
        assertEquals(Macro.MAX_CONTACTS, partial!!.contacts.size)
        assertEquals(Point(0, 0), partial.contacts[0].point)
        assertEquals(Point(9999 % 1080, 9999 % 1920), partial.contacts[Macro.MAX_CONTACTS - 1].point)
        assertNull(recorder.consumeLastPartialMacro())

        // Verify stopPreservingPartial returns CaptureOutcome directly.
        recorder.start(screen, 0L)
        for (i in 0 until Macro.MAX_CONTACTS) {
            recorder.recordContact(100, 200, i.toLong() * 1_000_000L, 1_000_000L)
        }
        assertEquals(
            Result.Err(ErrRecord.LimitReached(Macro.MAX_CONTACTS)),
            recorder.recordContact(100, 200, 20_000_000_000L, 1_000_000L),
        )
        val outcomeRes = recorder.stopPreservingPartial("macro_partial_outcome", "Outcome")
        assertTrue(outcomeRes is Result.Ok)
        val outcome: CaptureOutcome = (outcomeRes as Result.Ok).value
        assertTrue(outcome.truncatedAtLimit)
        assertEquals(Macro.MAX_CONTACTS, outcome.macro.contacts.size)
    }

    @Test
    public fun touchLifecycleAndCancelPreserveFidelity() {
        val recorder = Recorder()
        val origin = 1_000_000_000L
        recorder.start(screen, origin)

        // Single stationary tap holding for 35ms.
        recorder.onTouchDown(120f, 340f, origin + 10_000_000L)
        assertTrue(recorder.onTouchUp(120f, 340f, origin + 45_000_000L) is Result.Ok)

        // Drag gesture moving across two sampled positions.
        recorder.onTouchDown(200f, 400f, origin + 100_000_000L)
        recorder.onTouchMove(260f, 400f, origin + 115_000_000L)
        recorder.onTouchMove(340f, 460f, origin + 130_000_000L)
        assertTrue(recorder.onTouchUp(340f, 460f, origin + 140_000_000L) is Result.Ok)

        val outcome = recorder.stopPreservingPartial("macro_touch", "Touch")
        assertTrue(outcome is Result.Ok)
        val capture = (outcome as Result.Ok).value
        assertFalse(capture.truncatedAtLimit)
        val macro = capture.macro
        assertEquals(1080, macro.captureScreen.width)
        assertEquals(1920, macro.captureScreen.height)
        assertEquals(4, macro.contacts.size)

        assertEquals(Point(120, 340), macro.contacts[0].point)
        assertEquals(10_000_000L, macro.contacts[0].offsetNanos)
        assertEquals(35_000_000L, macro.contacts[0].durationNanos)

        assertEquals(Point(200, 400), macro.contacts[1].point)
        assertEquals(Point(260, 400), macro.contacts[2].point)
        assertEquals(Point(340, 460), macro.contacts[3].point)

        recorder.start(screen, 0L)
        recorder.recordContact(10, 10, 0L, 1_000_000L)
        recorder.cancel()
        assertFalse(recorder.isRecording)
        assertEquals(0, recorder.contactCount)
        assertFalse(recorder.limitReached)
        assertEquals(Result.Err(ErrRecord.Aborted), recorder.stop("macro_aborted", "Aborted"))
    }
}
