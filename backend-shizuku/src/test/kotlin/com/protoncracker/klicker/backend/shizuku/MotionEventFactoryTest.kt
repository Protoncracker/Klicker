package com.protoncracker.klicker.backend.shizuku

import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun <T> Result<T, McError>.requireOk(): T = (this as Result.Ok).value
private fun <T> Result<T, McError>.requireErr(): McError = (this as Result.Err).error

public class MotionEventFactoryTest {
    @Test public fun singleStationaryAndContinuingContactsProduceExpectedActions() {
        val batch = BatchBuffer.create(4).requireOk()
        val out = MotionSequenceBuffer.create(4, 12).requireOk()
        val frame = MotionFrame.create(4).requireOk()

        batch.append(100, 200, 100, 200, 0L, 10_000_000L, 0, false)
        assertTrue(buildActionSequence(batch, 4, out) is Result.Ok)
        assertEquals(2, out.frameCount)

        assertTrue(out.readFrame(0, frame) is Result.Ok)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        assertEquals(0L, frame.downTimeNanos)
        assertEquals(0L, frame.eventTimeNanos)
        assertEquals(1, frame.pointerCount)
        assertEquals(0, frame.pointerIds[0])
        assertEquals(100f, frame.pointerX[0], 0.01f)
        assertEquals(200f, frame.pointerY[0], 0.01f)

        assertTrue(out.readFrame(1, frame) is Result.Ok)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(0L, frame.downTimeNanos)
        assertEquals(10_000_000L, frame.eventTimeNanos)
        assertEquals(1, frame.pointerCount)

        batch.clear()
        batch.append(150, 250, 150, 250, 0L, 10_000_000L, 2, true)
        assertTrue(buildActionSequence(batch, 4, out) is Result.Ok)
        assertEquals(1, out.frameCount)
        assertTrue(out.readFrame(0, frame) is Result.Ok)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        assertEquals(2, frame.pointerIds[0])
    }

    @Test public fun movingContactEmitsActionMoveBeforeUpIncludingZeroDurationAndContinuing() {
        val batch = BatchBuffer.create(4).requireOk()
        val out = MotionSequenceBuffer.create(4, 12).requireOk()
        val frame = MotionFrame.create(4).requireOk()

        batch.append(10, 20, 110, 220, 0L, 20_000_000L, 0, false)
        assertTrue(buildActionSequence(batch, 4, out) is Result.Ok)
        assertEquals(3, out.frameCount)

        out.readFrame(0, frame)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        assertEquals(10f, frame.pointerX[0], 0.01f)
        assertEquals(20f, frame.pointerY[0], 0.01f)

        out.readFrame(1, frame)
        assertEquals(TOUCH_ACTION_MOVE, frame.action)
        assertEquals(20_000_000L, frame.eventTimeNanos)
        assertEquals(110f, frame.pointerX[0], 0.01f)
        assertEquals(220f, frame.pointerY[0], 0.01f)

        out.readFrame(2, frame)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(110f, frame.pointerX[0], 0.01f)
        assertEquals(220f, frame.pointerY[0], 0.01f)

        batch.clear()
        batch.append(5, 6, 55, 66, 1_000L, 0L, 1, false)
        assertTrue(buildActionSequence(batch, 4, out) is Result.Ok)
        assertEquals(3, out.frameCount)
        out.readFrame(0, frame)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        assertEquals(5f, frame.pointerX[0], 0.01f)
        out.readFrame(1, frame)
        assertEquals(TOUCH_ACTION_MOVE, frame.action)
        assertEquals(55f, frame.pointerX[0], 0.01f)
        out.readFrame(2, frame)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(55f, frame.pointerX[0], 0.01f)

        batch.clear()
        batch.append(1, 2, 3, 4, 0L, 5_000_000L, 0, true)
        assertTrue(buildActionSequence(batch, 4, out) is Result.Ok)
        assertEquals(2, out.frameCount)
        out.readFrame(0, frame)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        out.readFrame(1, frame)
        assertEquals(TOUCH_ACTION_MOVE, frame.action)
        assertEquals(3f, frame.pointerX[0], 0.01f)
        assertEquals(4f, frame.pointerY[0], 0.01f)
    }

    @Test public fun multiContactEncodesPointerIndexShiftAndMaintainsPointerOrder() {
        val batch = BatchBuffer.create(4).requireOk()
        val out = MotionSequenceBuffer.create(4, 12).requireOk()
        val frame = MotionFrame.create(4).requireOk()

        batch.append(10, 10, 10, 10, 0L, 30_000_000L, 0, false)
        batch.append(20, 20, 20, 20, 0L, 10_000_000L, 1, false)
        batch.append(30, 30, 30, 30, 0L, 20_000_000L, 2, false)
        assertTrue(buildActionSequence(batch, 4, out) is Result.Ok)
        assertEquals(6, out.frameCount)

        out.readFrame(0, frame)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        assertEquals(1, frame.pointerCount)
        assertEquals(0, frame.pointerIds[0])

        out.readFrame(1, frame)
        assertEquals(TOUCH_ACTION_POINTER_DOWN or (1 shl TOUCH_ACTION_POINTER_INDEX_SHIFT), frame.action)
        assertEquals(2, frame.pointerCount)
        assertEquals(0, frame.pointerIds[0])
        assertEquals(1, frame.pointerIds[1])

        out.readFrame(2, frame)
        assertEquals(TOUCH_ACTION_POINTER_DOWN or (2 shl TOUCH_ACTION_POINTER_INDEX_SHIFT), frame.action)
        assertEquals(3, frame.pointerCount)
        assertEquals(0, frame.pointerIds[0])
        assertEquals(1, frame.pointerIds[1])
        assertEquals(2, frame.pointerIds[2])

        // Pointer id=1 lifts first at active index 1; all 3 pointers remain in this frame.
        out.readFrame(3, frame)
        assertEquals(TOUCH_ACTION_POINTER_UP or (1 shl TOUCH_ACTION_POINTER_INDEX_SHIFT), frame.action)
        assertEquals(3, frame.pointerCount)
        assertEquals(1, frame.pointerIds[1])

        // Pointer id=2 is now at active index 1 after id=1 shifted out.
        out.readFrame(4, frame)
        assertEquals(TOUCH_ACTION_POINTER_UP or (1 shl TOUCH_ACTION_POINTER_INDEX_SHIFT), frame.action)
        assertEquals(2, frame.pointerCount)
        assertEquals(0, frame.pointerIds[0])
        assertEquals(2, frame.pointerIds[1])

        // Pointer id=0 is last remaining pointer.
        out.readFrame(5, frame)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(1, frame.pointerCount)
        assertEquals(0, frame.pointerIds[0])
    }

    @Test public fun prematureLiftBeforeNextLandsAndWhileAnotherStaysDown() {
        val batch = BatchBuffer.create(4).requireOk()
        val out = MotionSequenceBuffer.create(4, 12).requireOk()
        val frame = MotionFrame.create(4).requireOk()

        // Contact A lifts at 5ms BEFORE Contact B lands at 10ms.
        batch.append(10, 10, 10, 10, 0L, 5_000_000L, 0, false)
        batch.append(20, 20, 20, 20, 10_000_000L, 10_000_000L, 1, false)
        assertTrue(buildActionSequence(batch, 4, out) is Result.Ok)
        assertEquals(4, out.frameCount)

        out.readFrame(0, frame)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        assertEquals(0L, frame.downTimeNanos)
        assertEquals(0, frame.pointerIds[0])

        out.readFrame(1, frame)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(0L, frame.downTimeNanos)
        assertEquals(5_000_000L, frame.eventTimeNanos)

        out.readFrame(2, frame)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        assertEquals(10_000_000L, frame.downTimeNanos)
        assertEquals(10_000_000L, frame.eventTimeNanos)
        assertEquals(1, frame.pointerIds[0])

        out.readFrame(3, frame)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(10_000_000L, frame.downTimeNanos)
        assertEquals(20_000_000L, frame.eventTimeNanos)

        // Exact handoff at t=10ms fits capacity=1 without overlapping pointers.
        val singleOut = MotionSequenceBuffer.create(2, 8).requireOk()
        batch.clear()
        batch.append(10, 10, 10, 10, 0L, 10_000_000L, 0, false)
        batch.append(20, 20, 20, 20, 10_000_000L, 10_000_000L, 1, false)
        assertTrue(buildActionSequence(batch, 2, singleOut) is Result.Ok)
        assertEquals(4, singleOut.frameCount)
        singleOut.readFrame(1, frame)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(1, frame.pointerCount)
        singleOut.readFrame(2, frame)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        assertEquals(1, frame.pointerCount)

        // Contact A lands at 0, Contact B lands at 5ms, Contact A lifts prematurely at 10ms while B stays down until 25ms.
        batch.clear()
        batch.append(10, 10, 10, 10, 0L, 10_000_000L, 0, false)
        batch.append(20, 20, 20, 20, 5_000_000L, 20_000_000L, 1, false)
        assertTrue(buildActionSequence(batch, 4, out) is Result.Ok)
        assertEquals(4, out.frameCount)
        out.readFrame(0, frame)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        out.readFrame(1, frame)
        assertEquals(TOUCH_ACTION_POINTER_DOWN or (1 shl TOUCH_ACTION_POINTER_INDEX_SHIFT), frame.action)
        out.readFrame(2, frame)
        assertEquals(TOUCH_ACTION_POINTER_UP or (0 shl TOUCH_ACTION_POINTER_INDEX_SHIFT), frame.action)
        assertEquals(2, frame.pointerCount)
        out.readFrame(3, frame)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(1, frame.pointerCount)
        assertEquals(1, frame.pointerIds[0])
    }

    @Test public fun capacityOverrunAndHostileInputsAreRefusedCleanly() {
        val batch = BatchBuffer.create(4).requireOk()
        val out = MotionSequenceBuffer.create(4, 12).requireOk()

        batch.append(0, 0, 0, 0, 0L, 10L, 0, false)
        batch.append(1, 1, 1, 1, 0L, 10L, 1, false)
        assertTrue(buildActionSequence(batch, 1, out).requireErr() is ErrBackend.Overrun)
        assertEquals(0, out.frameCount)

        val tinyFrames = MotionSequenceBuffer.create(4, 2).requireOk()
        assertTrue(buildActionSequence(batch, 4, tinyFrames).requireErr() is ErrBackend.Overrun)
        assertEquals(0, tinyFrames.frameCount)

        val smallPointers = MotionSequenceBuffer.create(1, 3).requireOk()
        assertTrue(buildActionSequence(batch, 4, smallPointers).requireErr() is ErrBackend.Overrun)

        // Duplicate contactId
        batch.clear()
        batch.append(0, 0, 0, 0, 0L, 10L, 0, false)
        batch.append(1, 1, 1, 1, 0L, 10L, 0, false)
        assertTrue(buildActionSequence(batch, 4, out).requireErr() is ErrBackend.Rejected)

        // Negative or out-of-range contactId
        batch.clear()
        batch.append(0, 0, 0, 0, 0L, 10L, -1, false)
        assertTrue(buildActionSequence(batch, 4, out).requireErr() is ErrBackend.Rejected)
        batch.clear()
        batch.append(0, 0, 0, 0, 0L, 10L, 4, false)
        assertTrue(buildActionSequence(batch, 4, out).requireErr() is ErrBackend.Rejected)

        // Negative timestamps and overflow
        batch.clear()
        batch.append(0, 0, 0, 0, -1L, 10L, 0, false)
        assertTrue(buildActionSequence(batch, 4, out).requireErr() is ErrBackend.Rejected)
        batch.clear()
        batch.append(0, 0, 0, 0, Long.MAX_VALUE, 1L, 0, false)
        assertTrue(buildActionSequence(batch, 4, out).requireErr() is ErrBackend.Rejected)

        // Undersized continuingIds mask
        batch.clear()
        batch.append(0, 0, 0, 0, 0L, 10L, 0, false)
        assertTrue(buildActionSequence(batch, 4, out, BooleanArray(2)).requireErr() is ErrBackend.Rejected)
    }

    @Test public fun multiBatchContinuationEmitsDownThenMoveAndUpWithoutDuplicateDown() {
        val batch = BatchBuffer.create(4).requireOk()
        val out = MotionSequenceBuffer.create(4, 12).requireOk()
        val frame = MotionFrame.create(4).requireOk()
        val continuingMask = BooleanArray(4)

        // Batch 1: initial DOWN + MOVE while continuing (continues = true)
        batch.append(10, 20, 30, 40, 0L, 10_000_000L, 0, true)
        assertTrue(buildActionSequence(batch, 4, out, continuingMask) is Result.Ok)
        assertEquals(2, out.frameCount)
        out.readFrame(0, frame)
        assertEquals(TOUCH_ACTION_DOWN, frame.action)
        assertEquals(10f, frame.pointerX[0], 0.01f)
        out.readFrame(1, frame)
        assertEquals(TOUCH_ACTION_MOVE, frame.action)
        assertEquals(30f, frame.pointerX[0], 0.01f)
        assertEquals(40f, frame.pointerY[0], 0.01f)

        // Batch 2: continuing moving segment + terminal UP (continues = false), NO duplicate DOWN
        continuingMask[0] = true
        batch.clear()
        batch.append(30, 40, 80, 90, 0L, 15_000_000L, 0, false)
        assertTrue(buildActionSequence(batch, 4, out, continuingMask) is Result.Ok)
        assertEquals(2, out.frameCount)
        out.readFrame(0, frame)
        assertEquals(TOUCH_ACTION_MOVE, frame.action)
        assertEquals(80f, frame.pointerX[0], 0.01f)
        assertEquals(90f, frame.pointerY[0], 0.01f)
        out.readFrame(1, frame)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(80f, frame.pointerX[0], 0.01f)
        assertEquals(90f, frame.pointerY[0], 0.01f)

        // Batch 3: continuing stationary terminal lift (continues = false), emits only UP
        batch.clear()
        batch.append(80, 90, 80, 90, 0L, 5_000_000L, 0, false)
        assertTrue(buildActionSequence(batch, 4, out, continuingMask) is Result.Ok)
        assertEquals(1, out.frameCount)
        out.readFrame(0, frame)
        assertEquals(TOUCH_ACTION_UP, frame.action)
        assertEquals(80f, frame.pointerX[0], 0.01f)
    }

    @Test public fun warmedBuildActionSequenceAllocatesZeroBytes() {
        val batch = BatchBuffer.create(4).requireOk()
        val out = MotionSequenceBuffer.create(4, 12).requireOk()
        val frame = MotionFrame.create(4).requireOk()
        batch.append(10, 20, 50, 60, 0L, 10_000_000L, 0, false)
        batch.append(30, 40, 30, 40, 2_000_000L, 8_000_000L, 1, false)

        repeat(100_000) {
            buildActionSequence(batch, 4, out)
            for (f in 0 until out.frameCount) out.readFrame(f, frame)
        }
        val mgmtFactory = Class.forName("java.lang.management.ManagementFactory")
        val bean = mgmtFactory.getMethod("getThreadMXBean").invoke(null)
        val sunBeanClass = Class.forName("com.sun.management.ThreadMXBean")
        val supported = sunBeanClass.getMethod("isThreadAllocatedMemorySupported").invoke(bean) as Boolean
        assertTrue(supported)
        sunBeanClass.getMethod("setThreadAllocatedMemoryEnabled", Boolean::class.javaPrimitiveType).invoke(bean, true)
        val getAllocated = sunBeanClass.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        @Suppress("DEPRECATION")
        val thread = Thread.currentThread().id
        val args = arrayOf<Any>(thread)
        repeat(500) { getAllocated.invoke(bean, *args) }
        val p0 = getAllocated.invoke(bean, *args) as Long
        val p1 = getAllocated.invoke(bean, *args) as Long
        val invokeOverhead = p1 - p0

        val before = getAllocated.invoke(bean, *args) as Long
        repeat(100_000) {
            buildActionSequence(batch, 4, out)
            for (f in 0 until out.frameCount) out.readFrame(f, frame)
        }
        val after = getAllocated.invoke(bean, *args) as Long
        assertEquals(0L, (after - before) - invokeOverhead)
    }

    @Test public fun mainSourcesContainZeroReflectiveHiddenApiCalls() {
        val mainDir = locateMainSourceDir()
        assertTrue("Expected backend-shizuku/src/main directory to exist", mainDir.isDirectory)

        val forbiddenTokens = listOf(
            "getDeclaredMethod",
            "getMethod",
            "setAccessible",
            "Class.forName",
            "getDeclaredField",
        )
        val sourceFiles = mainDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java" || it.extension == "aidl") }
            .toList()
        assertTrue("Expected at least 3 source files in src/main", sourceFiles.size >= 3)

        for (file in sourceFiles) {
            val text = file.readText()
            for (token in forbiddenTokens) {
                assertTrue("Forbidden reflection token '$token' found in ${file.path}", !text.contains(token))
            }
        }
    }

    private fun locateMainSourceDir(): File {
        val candidates = listOf(
            File("src/main"),
            File("backend-shizuku/src/main"),
        )
        return candidates.firstOrNull { it.isDirectory } ?: candidates.first()
    }
}
