package com.protoncracker.klicker.backend.root

import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

public class FrameCodecTest {
    @Test
    public fun ieeeCrc32MatchesStandardVector() {
        val data = "123456789".toByteArray(Charsets.US_ASCII)
        assertEquals(0xCBF43926.toInt(), FrameCodec.crc32(data, 0, data.size))
    }

    @Test
    public fun roundTripsAllFourOpcodesAndSingleRelease() {
        val out = ByteArray(FrameCodec.MAX_FRAME_SIZE)

        val createLen = (FrameCodec.encodeCreateDevice(out, 1080, 2400, 10) as Result.Ok).value
        assertEquals(20, createLen)
        val decodedCreate = (FrameCodec.decodeHeaderAndValidate(out, createLen) as Result.Ok).value
        assertEquals(FrameCodec.OP_CREATE_DEVICE, decodedCreate.opcode)
        assertEquals(10, decodedCreate.payloadLength)
        assertEquals(20, decodedCreate.frameLength)
        assertEquals(1080, FrameCodec.readI32Le(out, 6))
        assertEquals(2400, FrameCodec.readI32Le(out, 10))
        assertEquals(10, FrameCodec.readU16Le(out, 14))

        val batch = (BatchBuffer.create(4) as Result.Ok).value
        assertTrue(batch.append(100, 200, 100, 200, 0L, 1_000_000L, 0, false) is Result.Ok)
        assertTrue(batch.append(300, 400, 350, 450, 0L, 5_000_000L, 1, true) is Result.Ok)
        val scratch = PlannedContact()
        val batchLen = (FrameCodec.encodeContactBatch(out, batch, scratch, isRelease = false) as Result.Ok).value
        assertEquals(FrameCodec.FRAME_OVERHEAD + 2 + 2 * FrameCodec.CONTACT_RECORD_SIZE, batchLen)
        val decodedBatch = (FrameCodec.decodeHeaderAndValidate(out, batchLen) as Result.Ok).value
        assertEquals(FrameCodec.OP_CONTACT_BATCH, decodedBatch.opcode)
        assertEquals(2, FrameCodec.readU16Le(out, 6))
        assertEquals(0, FrameCodec.readU16Le(out, 8))
        assertEquals(FrameCodec.FLAG_DOWN or FrameCodec.FLAG_UP, out[26].toInt() and 0xFF)
        assertEquals(1, FrameCodec.readU16Le(out, 27))
        assertEquals(FrameCodec.FLAG_DOWN or FrameCodec.FLAG_MOVE, out[45].toInt() and 0xFF)

        val releaseBatchLen = (FrameCodec.encodeContactBatch(out, batch, scratch, isRelease = true) as Result.Ok).value
        assertTrue(FrameCodec.decodeHeaderAndValidate(out, releaseBatchLen) is Result.Ok)
        assertEquals(FrameCodec.FLAG_UP, out[26].toInt() and 0xFF)
        assertEquals(FrameCodec.FLAG_UP, out[45].toInt() and 0xFF)

        val singleRelLen = (FrameCodec.encodeSingleRelease(out, 3) as Result.Ok).value
        assertEquals(FrameCodec.FRAME_OVERHEAD + 2 + FrameCodec.CONTACT_RECORD_SIZE, singleRelLen)
        assertTrue(FrameCodec.decodeHeaderAndValidate(out, singleRelLen) is Result.Ok)
        assertEquals(3, FrameCodec.readU16Le(out, 8))
        assertEquals(FrameCodec.FLAG_UP, out[26].toInt() and 0xFF)

        val releaseAllLen = (FrameCodec.encodeReleaseAll(out) as Result.Ok).value
        assertEquals(FrameCodec.FRAME_OVERHEAD, releaseAllLen)
        val decodedRelAll = (FrameCodec.decodeHeaderAndValidate(out, releaseAllLen) as Result.Ok).value
        assertEquals(FrameCodec.OP_RELEASE_ALL, decodedRelAll.opcode)
        assertEquals(0, decodedRelAll.payloadLength)

        val shutdownLen = (FrameCodec.encodeShutdown(out) as Result.Ok).value
        assertEquals(FrameCodec.FRAME_OVERHEAD, shutdownLen)
        val decodedShutdown = (FrameCodec.decodeHeaderAndValidate(out, shutdownLen) as Result.Ok).value
        assertEquals(FrameCodec.OP_SHUTDOWN, decodedShutdown.opcode)
        assertEquals(0, decodedShutdown.payloadLength)
    }

    @Test
    public fun encodeOperationsAllocateZeroBytesAfterWarmup() {
        val out = ByteArray(FrameCodec.MAX_FRAME_SIZE)
        val batch = (BatchBuffer.create(4) as Result.Ok).value
        batch.append(10, 20, 30, 40, 0L, 1_000_000L, 0, false)
        batch.append(50, 60, 50, 60, 0L, 1_000_000L, 1, true)
        val scratch = PlannedContact()

        repeat(50_000) {
            encodeCycle(out, batch, scratch)
        }

        val mgmtFactory = Class.forName("java.lang.management.ManagementFactory")
        val bean = mgmtFactory.getMethod("getThreadMXBean").invoke(null)
        val sunBeanClass = Class.forName("com.sun.management.ThreadMXBean")
        val supported = sunBeanClass.getMethod("isThreadAllocatedMemorySupported").invoke(bean) as Boolean
        assertTrue(supported)
        sunBeanClass.getMethod("setThreadAllocatedMemoryEnabled", Boolean::class.javaPrimitiveType).invoke(bean, true)
        val getAllocated = sunBeanClass.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        @Suppress("DEPRECATION")
        val threadId = Thread.currentThread().id
        val args = arrayOf<Any>(threadId)
        // Warm up reflection call site and measure its single return-boxing overhead cleanly.
        repeat(500) { getAllocated.invoke(bean, *args) }
        val p0 = getAllocated.invoke(bean, *args) as Long
        val p1 = getAllocated.invoke(bean, *args) as Long
        val invokeOverhead = p1 - p0

        val before = getAllocated.invoke(bean, *args) as Long
        repeat(50_000) {
            encodeCycle(out, batch, scratch)
        }
        val after = getAllocated.invoke(bean, *args) as Long
        val allocated = (after - before) - invokeOverhead
        assertEquals(0L, allocated)
    }

    @Test
    public fun refusesTruncatedOversizeChecksumMismatchUnknownOpcodeAndBadPayload() {
        assertProtoErr(FrameCodec.PROTO_ERR_TRUNCATED, FrameCodec.decodeHeaderAndValidate(ByteArray(0), 0))
        assertProtoErr(FrameCodec.PROTO_ERR_TRUNCATED, FrameCodec.decodeHeaderAndValidate(ByteArray(9), 9))
        assertProtoErr(FrameCodec.PROTO_ERR_TRUNCATED, FrameCodec.decodeHeaderAndValidate(ByteArray(10), -1))
        assertProtoErr(FrameCodec.PROTO_ERR_TRUNCATED, FrameCodec.decodeHeaderAndValidate(ByteArray(10), 11))

        val oversize = ByteArray(10)
        FrameCodec.writeU32Le(oversize, 0, FrameCodec.MAX_PAYLOAD + 1)
        assertProtoErr(FrameCodec.PROTO_ERR_OVERSIZE, FrameCodec.decodeHeaderAndValidate(oversize, oversize.size))

        FrameCodec.writeI32Le(oversize, 0, -1)
        assertProtoErr(FrameCodec.PROTO_ERR_OVERSIZE, FrameCodec.decodeHeaderAndValidate(oversize, oversize.size))

        val truncatedPayload = ByteArray(19)
        FrameCodec.encodeCreateDevice(ByteArray(20), 1080, 2400, 10)
        FrameCodec.writeU32Le(truncatedPayload, 0, 10)
        FrameCodec.writeU16Le(truncatedPayload, 4, FrameCodec.OP_CREATE_DEVICE)
        assertProtoErr(FrameCodec.PROTO_ERR_TRUNCATED, FrameCodec.decodeHeaderAndValidate(truncatedPayload, truncatedPayload.size))

        val corrupted = ByteArray(20)
        FrameCodec.encodeCreateDevice(corrupted, 1080, 2400, 10)
        corrupted[19] = (corrupted[19].toInt() xor 0x01).toByte()
        assertProtoErr(FrameCodec.PROTO_ERR_BAD_CHECKSUM, FrameCodec.decodeHeaderAndValidate(corrupted, 20))

        FrameCodec.encodeCreateDevice(corrupted, 1080, 2400, 10)
        corrupted[6] = (corrupted[6].toInt() xor 0x80).toByte()
        assertProtoErr(FrameCodec.PROTO_ERR_BAD_CHECKSUM, FrameCodec.decodeHeaderAndValidate(corrupted, 20))

        val unknownOp = rawFrame(99, ByteArray(0))
        assertProtoErr(FrameCodec.PROTO_ERR_UNKNOWN_OPCODE, FrameCodec.decodeHeaderAndValidate(unknownOp, unknownOp.size))

        val badCreateLen = rawFrame(FrameCodec.OP_CREATE_DEVICE, ByteArray(9))
        assertProtoErr(FrameCodec.PROTO_ERR_BAD_PAYLOAD, FrameCodec.decodeHeaderAndValidate(badCreateLen, badCreateLen.size))

        val badCreateDims = ByteArray(10)
        FrameCodec.writeI32Le(badCreateDims, 0, 0)
        FrameCodec.writeI32Le(badCreateDims, 4, 2400)
        FrameCodec.writeU16Le(badCreateDims, 8, 10)
        val badCreateDimsFrame = rawFrame(FrameCodec.OP_CREATE_DEVICE, badCreateDims)
        assertProtoErr(FrameCodec.PROTO_ERR_BAD_PAYLOAD, FrameCodec.decodeHeaderAndValidate(badCreateDimsFrame, badCreateDimsFrame.size))

        val badBatchShort = rawFrame(FrameCodec.OP_CONTACT_BATCH, ByteArray(1))
        assertProtoErr(FrameCodec.PROTO_ERR_BAD_PAYLOAD, FrameCodec.decodeHeaderAndValidate(badBatchShort, badBatchShort.size))

        val badBatchCountMismatch = ByteArray(4)
        FrameCodec.writeU16Le(badBatchCountMismatch, 0, 1)
        val badBatchMismatchFrame = rawFrame(FrameCodec.OP_CONTACT_BATCH, badBatchCountMismatch)
        assertProtoErr(FrameCodec.PROTO_ERR_BAD_PAYLOAD, FrameCodec.decodeHeaderAndValidate(badBatchMismatchFrame, badBatchMismatchFrame.size))

        val badBatchFlags = ByteArray(2 + FrameCodec.CONTACT_RECORD_SIZE)
        FrameCodec.writeU16Le(badBatchFlags, 0, 1)
        FrameCodec.writeU16Le(badBatchFlags, 2, 0)
        badBatchFlags[2 + 18] = 0x08
        val badBatchFlagsFrame = rawFrame(FrameCodec.OP_CONTACT_BATCH, badBatchFlags)
        assertProtoErr(FrameCodec.PROTO_ERR_BAD_PAYLOAD, FrameCodec.decodeHeaderAndValidate(badBatchFlagsFrame, badBatchFlagsFrame.size))

        val badReleaseAll = rawFrame(FrameCodec.OP_RELEASE_ALL, ByteArray(1))
        assertProtoErr(FrameCodec.PROTO_ERR_BAD_PAYLOAD, FrameCodec.decodeHeaderAndValidate(badReleaseAll, badReleaseAll.size))

        val badShutdown = rawFrame(FrameCodec.OP_SHUTDOWN, ByteArray(2))
        assertProtoErr(FrameCodec.PROTO_ERR_BAD_PAYLOAD, FrameCodec.decodeHeaderAndValidate(badShutdown, badShutdown.size))
    }

    @Test
    public fun rootAvailabilityChecksAbiAndPathWithoutInvokingSu() {
        assertTrue(RootAvailability.isAbiSupported(arrayOf("arm64-v8a")))
        assertTrue(RootAvailability.isAbiSupported(arrayOf("x86_64", "armeabi-v7a")))
        assertTrue(!RootAvailability.isAbiSupported(arrayOf("x86_64")))
        assertTrue(!RootAvailability.isAbiSupported(emptyArray()))

        val tempDir = Files.createTempDirectory("klicker_su_test").toFile()
        try {
            val missing = RootAvailability.findSuBinary(pathEnv = tempDir.absolutePath, standardPaths = emptyArray())
            assertNull(missing)

            val subDir = File(tempDir, "su")
            assertTrue(subDir.mkdir())
            assertNull(RootAvailability.findSuBinary(pathEnv = tempDir.absolutePath, standardPaths = emptyArray()))
            assertTrue(subDir.delete())

            val fakeSu = File(tempDir, "su")
            fakeSu.writeText("#!/bin/sh\nexit 1\n")
            fakeSu.setExecutable(true, true)
            if (fakeSu.canExecute()) {
                assertEquals(
                    fakeSu.absolutePath,
                    RootAvailability.findSuBinary(pathEnv = tempDir.absolutePath, standardPaths = emptyArray()),
                )
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    public fun continuingIdsSkipsDuplicateDownAndPreservesMoveOrUp() {
        val out = ByteArray(FrameCodec.MAX_FRAME_SIZE)
        val batch = (BatchBuffer.create(4) as Result.Ok).value
        val scratch = PlannedContact()
        val continuing = BooleanArray(4)

        // Batch 1: contact 0 down + move, continues = true
        assertTrue(batch.append(10, 20, 30, 40, 0L, 1_000_000L, 0, true) is Result.Ok)
        val len1 = (FrameCodec.encodeContactBatch(out, batch, scratch, false, continuing) as Result.Ok).value
        assertTrue(FrameCodec.decodeHeaderAndValidate(out, len1) is Result.Ok)
        assertEquals(FrameCodec.FLAG_DOWN or FrameCodec.FLAG_MOVE, out[26].toInt() and 0xFF)

        // Batch 2: contact 0 already open, stationary hold still (continues = true) -> emits MOVE (non-zero flags, no DOWN)
        continuing[0] = true
        batch.clear()
        assertTrue(batch.append(30, 40, 30, 40, 0L, 1_000_000L, 0, true) is Result.Ok)
        val len2 = (FrameCodec.encodeContactBatch(out, batch, scratch, false, continuing) as Result.Ok).value
        assertTrue(FrameCodec.decodeHeaderAndValidate(out, len2) is Result.Ok)
        assertEquals(FrameCodec.FLAG_MOVE, out[26].toInt() and 0xFF)

        // Batch 3: contact 0 already open, stationary lift (continues = false) -> emits UP only
        batch.clear()
        assertTrue(batch.append(30, 40, 30, 40, 0L, 1_000_000L, 0, false) is Result.Ok)
        val len3 = (FrameCodec.encodeContactBatch(out, batch, scratch, false, continuing) as Result.Ok).value
        assertTrue(FrameCodec.decodeHeaderAndValidate(out, len3) is Result.Ok)
        assertEquals(FrameCodec.FLAG_UP, out[26].toInt() and 0xFF)
    }

    private fun encodeCycle(out: ByteArray, batch: BatchBuffer, scratch: PlannedContact) {
        FrameCodec.encodeCreateDevice(out, 1080, 2400, 10)
        FrameCodec.encodeContactBatch(out, batch, scratch, false)
        FrameCodec.encodeSingleRelease(out, 0)
        FrameCodec.encodeReleaseAll(out)
        FrameCodec.encodeShutdown(out)
    }

    private fun rawFrame(opcode: Int, payload: ByteArray): ByteArray {
        val frame = ByteArray(FrameCodec.FRAME_OVERHEAD + payload.size)
        FrameCodec.writeU32Le(frame, 0, payload.size)
        FrameCodec.writeU16Le(frame, 4, opcode)
        payload.copyInto(frame, FrameCodec.FRAME_HEADER_SIZE)
        val crc = FrameCodec.crc32(frame, 0, FrameCodec.FRAME_HEADER_SIZE + payload.size)
        FrameCodec.writeI32Le(frame, FrameCodec.FRAME_HEADER_SIZE + payload.size, crc)
        return frame
    }

    private fun assertProtoErr(expectedCode: Int, result: Result<*, McError>) {
        assertTrue("Expected Result.Err, got $result", result is Result.Err)
        val err = (result as Result.Err).error
        assertTrue("Expected HelperProtocol, got $err", err is ErrBackend.HelperProtocol)
        assertEquals(expectedCode, (err as ErrBackend.HelperProtocol).code)
    }
}
