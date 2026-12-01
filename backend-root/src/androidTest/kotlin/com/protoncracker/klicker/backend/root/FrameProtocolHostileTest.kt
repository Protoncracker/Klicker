package com.protoncracker.klicker.backend.root

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.protoncracker.klicker.model.BatchBuffer
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
public class FrameProtocolHostileTest {
    @Test
    public fun cParserMatchesCrc32AndAcceptsValidFrames() {
        val sample = "123456789".toByteArray(Charsets.US_ASCII)
        assertEquals(
            FrameCodec.crc32(sample, 0, sample.size),
            NativeFrameValidator.nativeCrc32(sample, 0, sample.size),
        )

        val buf = ByteArray(FrameCodec.MAX_FRAME_SIZE)

        val createLen = (FrameCodec.encodeCreateDevice(buf, 1080, 2400, 10) as Result.Ok).value
        assertEquals(FrameCodec.PROTO_OK, NativeFrameValidator.nativeValidateFrame(buf, createLen))

        val batch = (BatchBuffer.create(2) as Result.Ok).value
        assertTrue(batch.append(120, 340, 150, 360, 0L, 1_000_000L, 0, false) is Result.Ok)
        val scratch = PlannedContact()
        val batchLen = (FrameCodec.encodeContactBatch(buf, batch, scratch, false) as Result.Ok).value
        assertEquals(FrameCodec.PROTO_OK, NativeFrameValidator.nativeValidateFrame(buf, batchLen))

        val relLen = (FrameCodec.encodeReleaseAll(buf) as Result.Ok).value
        assertEquals(FrameCodec.PROTO_OK, NativeFrameValidator.nativeValidateFrame(buf, relLen))

        val shutLen = (FrameCodec.encodeShutdown(buf) as Result.Ok).value
        assertEquals(FrameCodec.PROTO_OK, NativeFrameValidator.nativeValidateFrame(buf, shutLen))
    }

    @Test
    public fun cParserRejectsMalformedCorpusInStrictValidationOrder() {
        assertEquals(FrameCodec.PROTO_ERR_NULL, NativeFrameValidator.nativeValidateNullBuffer())
        assertEquals(FrameCodec.PROTO_ERR_TRUNCATED, NativeFrameValidator.nativeValidateFrame(ByteArray(0), 0))
        assertEquals(FrameCodec.PROTO_ERR_TRUNCATED, NativeFrameValidator.nativeValidateFrame(ByteArray(9), 9))
        assertEquals(FrameCodec.PROTO_ERR_TRUNCATED, NativeFrameValidator.nativeValidateFrame(ByteArray(10), 11))

        val oversize = ByteArray(10)
        FrameCodec.writeU32Le(oversize, 0, FrameCodec.MAX_PAYLOAD + 1)
        assertEquals(FrameCodec.PROTO_ERR_OVERSIZE, NativeFrameValidator.nativeValidateFrame(oversize, oversize.size))

        FrameCodec.writeI32Le(oversize, 0, -1)
        assertEquals(FrameCodec.PROTO_ERR_OVERSIZE, NativeFrameValidator.nativeValidateFrame(oversize, oversize.size))

        val truncatedPayload = ByteArray(19)
        FrameCodec.writeU32Le(truncatedPayload, 0, 10)
        FrameCodec.writeU16Le(truncatedPayload, 4, FrameCodec.OP_CREATE_DEVICE)
        assertEquals(
            FrameCodec.PROTO_ERR_TRUNCATED,
            NativeFrameValidator.nativeValidateFrame(truncatedPayload, truncatedPayload.size),
        )

        val unknownWithBadCrc = rawFrame(0x7777, ByteArray(0))
        unknownWithBadCrc[unknownWithBadCrc.lastIndex] =
            (unknownWithBadCrc[unknownWithBadCrc.lastIndex].toInt() xor 0xFF).toByte()
        assertEquals(
            FrameCodec.PROTO_ERR_BAD_CHECKSUM,
            NativeFrameValidator.nativeValidateFrame(unknownWithBadCrc, unknownWithBadCrc.size),
        )

        val unknownOp = rawFrame(0x7777, ByteArray(0))
        assertEquals(
            FrameCodec.PROTO_ERR_UNKNOWN_OPCODE,
            NativeFrameValidator.nativeValidateFrame(unknownOp, unknownOp.size),
        )

        val zeroOp = rawFrame(0, ByteArray(0))
        assertEquals(
            FrameCodec.PROTO_ERR_UNKNOWN_OPCODE,
            NativeFrameValidator.nativeValidateFrame(zeroOp, zeroOp.size),
        )

        val badCreateDims = ByteArray(10)
        FrameCodec.writeI32Le(badCreateDims, 0, 1080)
        FrameCodec.writeI32Le(badCreateDims, 4, 0)
        FrameCodec.writeU16Le(badCreateDims, 8, 10)
        val badCreateDimsFrame = rawFrame(FrameCodec.OP_CREATE_DEVICE, badCreateDims)
        assertEquals(
            FrameCodec.PROTO_ERR_BAD_PAYLOAD,
            NativeFrameValidator.nativeValidateFrame(badCreateDimsFrame, badCreateDimsFrame.size),
        )

        val badBatchZeroFlags = ByteArray(2 + FrameCodec.CONTACT_RECORD_SIZE)
        FrameCodec.writeU16Le(badBatchZeroFlags, 0, 1)
        FrameCodec.writeU16Le(badBatchZeroFlags, 2, 0)
        badBatchZeroFlags[2 + 18] = 0
        val badBatchZeroFlagsFrame = rawFrame(FrameCodec.OP_CONTACT_BATCH, badBatchZeroFlags)
        assertEquals(
            FrameCodec.PROTO_ERR_BAD_PAYLOAD,
            NativeFrameValidator.nativeValidateFrame(badBatchZeroFlagsFrame, badBatchZeroFlagsFrame.size),
        )

        val badBatchOverflowSlot = ByteArray(2 + FrameCodec.CONTACT_RECORD_SIZE)
        FrameCodec.writeU16Le(badBatchOverflowSlot, 0, 1)
        FrameCodec.writeU16Le(badBatchOverflowSlot, 2, FrameCodec.MAX_CONTACTS)
        badBatchOverflowSlot[2 + 18] = FrameCodec.FLAG_DOWN.toByte()
        val badBatchOverflowSlotFrame = rawFrame(FrameCodec.OP_CONTACT_BATCH, badBatchOverflowSlot)
        assertEquals(
            FrameCodec.PROTO_ERR_BAD_PAYLOAD,
            NativeFrameValidator.nativeValidateFrame(badBatchOverflowSlotFrame, badBatchOverflowSlotFrame.size),
        )

        val badBatchMismatch = ByteArray(4)
        FrameCodec.writeU16Le(badBatchMismatch, 0, 1)
        val badBatchMismatchFrame = rawFrame(FrameCodec.OP_CONTACT_BATCH, badBatchMismatch)
        assertEquals(
            FrameCodec.PROTO_ERR_BAD_PAYLOAD,
            NativeFrameValidator.nativeValidateFrame(badBatchMismatchFrame, badBatchMismatchFrame.size),
        )

        val badReleaseAll = rawFrame(FrameCodec.OP_RELEASE_ALL, ByteArray(1))
        assertEquals(
            FrameCodec.PROTO_ERR_BAD_PAYLOAD,
            NativeFrameValidator.nativeValidateFrame(badReleaseAll, badReleaseAll.size),
        )

        val badShutdown = rawFrame(FrameCodec.OP_SHUTDOWN, ByteArray(4))
        assertEquals(
            FrameCodec.PROTO_ERR_BAD_PAYLOAD,
            NativeFrameValidator.nativeValidateFrame(badShutdown, badShutdown.size),
        )
    }

    @Test
    public fun liveHelperRejectsMalformedFramesWithoutLeakingContacts() {
        assumeTrue(
            "SKIPPED_UNROOTED_DEVICE: live uinput helper hostile test requires root access",
            RootAvailability.isRootAvailable(),
        )

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val helper = (UinputHelper.create(context) as Result.Ok).value
        assertTrue(helper.start(1080, 2400, 4) is Result.Ok)
        try {
            val badChecksum = ByteArray(FrameCodec.FRAME_OVERHEAD)
            FrameCodec.encodeReleaseAll(badChecksum)
            badChecksum[badChecksum.lastIndex] = (badChecksum[badChecksum.lastIndex].toInt() xor 0x01).toByte()
            val badChecksumRes = helper.sendRawFrameForTest(badChecksum, badChecksum.size)
            assertEquals(Result.Err(ErrBackend.HelperProtocol(FrameCodec.PROTO_ERR_BAD_CHECKSUM)), badChecksumRes)

            val unknownOp = rawFrame(99, ByteArray(0))
            val unknownRes = helper.sendRawFrameForTest(unknownOp, unknownOp.size)
            assertEquals(Result.Err(ErrBackend.HelperProtocol(FrameCodec.PROTO_ERR_UNKNOWN_OPCODE)), unknownRes)

            val outOfBoundsSlot = ByteArray(2 + FrameCodec.CONTACT_RECORD_SIZE)
            FrameCodec.writeU16Le(outOfBoundsSlot, 0, 1)
            FrameCodec.writeU16Le(outOfBoundsSlot, 2, 4)
            outOfBoundsSlot[2 + 18] = FrameCodec.FLAG_DOWN.toByte()
            val badSlotFrame = rawFrame(FrameCodec.OP_CONTACT_BATCH, outOfBoundsSlot)
            val badSlotRes = helper.sendRawFrameForTest(badSlotFrame, badSlotFrame.size)
            assertEquals(Result.Err(ErrBackend.HelperProtocol(FrameCodec.PROTO_ERR_BAD_PAYLOAD)), badSlotRes)

            val validBatch = (BatchBuffer.create(1) as Result.Ok).value
            assertTrue(validBatch.append(100, 100, 100, 100, 0L, 1_000_000L, 0, false) is Result.Ok)
            assertTrue(helper.send(validBatch) is Result.Ok)
            assertTrue(helper.releaseAll() is Result.Ok)
        } finally {
            assertTrue(helper.stop() is Result.Ok)
        }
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
}
