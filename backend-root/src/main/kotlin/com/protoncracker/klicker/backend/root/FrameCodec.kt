package com.protoncracker.klicker.backend.root

import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result

public data class DecodedFrame(
    public val opcode: Int,
    public val payloadLength: Int,
    public val frameLength: Int,
    public val crc32: Int,
)

public object FrameCodec {
    public const val FRAME_HEADER_SIZE: Int = 6
    public const val FRAME_TRAILER_SIZE: Int = 4
    public const val FRAME_OVERHEAD: Int = 10
    public const val MAX_PAYLOAD: Int = 131072
    public const val MAX_FRAME_SIZE: Int = FRAME_OVERHEAD + MAX_PAYLOAD
    public const val MAX_CONTACTS: Int = 4096

    public const val CREATE_DEVICE_PAYLOAD_SIZE: Int = 10
    public const val CONTACT_RECORD_SIZE: Int = 19
    public const val ACK_SIZE: Int = 8

    public const val OP_CREATE_DEVICE: Int = 1
    public const val OP_CONTACT_BATCH: Int = 2
    public const val OP_RELEASE_ALL: Int = 3
    public const val OP_SHUTDOWN: Int = 4

    public const val FLAG_DOWN: Int = 0x01
    public const val FLAG_MOVE: Int = 0x02
    public const val FLAG_UP: Int = 0x04
    public const val FLAG_VALID_MASK: Int = 0x07

    public const val PROTO_OK: Int = 0
    public const val PROTO_ERR_NULL: Int = -1
    public const val PROTO_ERR_TRUNCATED: Int = -2
    public const val PROTO_ERR_OVERSIZE: Int = -3
    public const val PROTO_ERR_BAD_CHECKSUM: Int = -4
    public const val PROTO_ERR_UNKNOWN_OPCODE: Int = -5
    public const val PROTO_ERR_BAD_PAYLOAD: Int = -6

    private val crcTable: IntArray = IntArray(256) { index ->
        var crc = index
        for (bit in 0 until 8) {
            crc = if ((crc and 1) != 0) {
                (crc ushr 1) xor 0xEDB88320.toInt()
            } else {
                crc ushr 1
            }
        }
        crc
    }

    private val okCreateDevice: Result<Int, McError> =
        Result.Ok(FRAME_OVERHEAD + CREATE_DEVICE_PAYLOAD_SIZE)
    private val okZeroPayload: Result<Int, McError> =
        Result.Ok(FRAME_OVERHEAD)
    private val okBatchLengths: Array<Result<Int, McError>> = Array(MAX_CONTACTS + 1) { count ->
        Result.Ok(FRAME_OVERHEAD + 2 + count * CONTACT_RECORD_SIZE)
    }

    private val errTruncated: Result<Nothing, McError> =
        Result.Err(ErrBackend.HelperProtocol(PROTO_ERR_TRUNCATED))
    private val errOversize: Result<Nothing, McError> =
        Result.Err(ErrBackend.HelperProtocol(PROTO_ERR_OVERSIZE))
    private val errBadChecksum: Result<Nothing, McError> =
        Result.Err(ErrBackend.HelperProtocol(PROTO_ERR_BAD_CHECKSUM))
    private val errUnknownOpcode: Result<Nothing, McError> =
        Result.Err(ErrBackend.HelperProtocol(PROTO_ERR_UNKNOWN_OPCODE))
    private val errBadPayload: Result<Nothing, McError> =
        Result.Err(ErrBackend.HelperProtocol(PROTO_ERR_BAD_PAYLOAD))

    /** Computes IEEE 802.3 CRC-32 over bytes[offset until offset + length).
     * Inputs: validated slice [offset, offset + length) inside bytes.
     * Returns: 32-bit CRC value; returns 0 if length <= 0 or slice is out of bounds.
     * Side effects/invariants: pure, O(length), zero heap allocation. */
    public fun crc32(bytes: ByteArray, offset: Int, length: Int): Int {
        if (offset < 0 || length <= 0 || offset > bytes.size - length) {
            return 0
        }
        var crc = -1
        val end = offset + length
        for (i in offset until end) {
            val b = bytes[i].toInt() and 0xFF
            crc = (crc ushr 8) xor crcTable[(crc xor b) and 0xFF]
        }
        return crc.inv()
    }

    /** Encodes a CREATE_DEVICE frame into caller-owned out buffer.
     * Inputs: out buffer (>= 20 bytes), positive width/height, maxSlots in 1..4096.
     * Returns: total encoded byte length or HelperProtocol error; zero allocation.
     * Side effects/invariants: mutates only out[0 until 20] on success; caller owns out. */
    public fun encodeCreateDevice(
        out: ByteArray,
        width: Int,
        height: Int,
        maxSlots: Int,
    ): Result<Int, McError> {
        if (width <= 0 || height <= 0 || maxSlots !in 1..MAX_CONTACTS) {
            return errBadPayload
        }
        val totalLen = FRAME_OVERHEAD + CREATE_DEVICE_PAYLOAD_SIZE
        if (out.size < totalLen) {
            return errOversize
        }
        writeU32Le(out, 0, CREATE_DEVICE_PAYLOAD_SIZE)
        writeU16Le(out, 4, OP_CREATE_DEVICE)
        writeI32Le(out, 6, width)
        writeI32Le(out, 10, height)
        writeU16Le(out, 14, maxSlots)
        val checksum = crc32(out, 0, FRAME_HEADER_SIZE + CREATE_DEVICE_PAYLOAD_SIZE)
        writeI32Le(out, 16, checksum)
        return okCreateDevice
    }

    /** Encodes a CONTACT_BATCH frame from a borrowed Batch into caller-owned out buffer.
     * Inputs: out buffer, thread-confined batch, caller-owned scratchContact, isRelease flag,
     * optional continuingIds mask marking slots already open on the virtual device.
     * Returns: total encoded byte length or HelperProtocol/Rejected error; zero allocation.
     * Side effects/invariants: never retains batch or scratchContact; no partial encode on error. */
    public fun encodeContactBatch(
        out: ByteArray,
        batch: Batch,
        scratchContact: PlannedContact,
        isRelease: Boolean = false,
        continuingIds: BooleanArray? = null,
    ): Result<Int, McError> {
        val count = batch.size
        if (count < 0 || count > MAX_CONTACTS) {
            return errBadPayload
        }
        val payloadLen = 2 + count * CONTACT_RECORD_SIZE
        if (payloadLen > MAX_PAYLOAD) {
            return errOversize
        }
        val totalLen = FRAME_OVERHEAD + payloadLen
        if (out.size < totalLen) {
            return errOversize
        }

        writeU32Le(out, 0, payloadLen)
        writeU16Le(out, 4, OP_CONTACT_BATCH)
        writeU16Le(out, 6, count)

        var pos = 8
        for (i in 0 until count) {
            val readResult = batch.read(i, scratchContact)
            if (readResult is Result.Err) {
                return readResult
            }
            val slotId = scratchContact.contactId
            if (slotId < 0 || slotId >= MAX_CONTACTS) {
                return errBadPayload
            }
            val flags = if (isRelease) {
                FLAG_UP
            } else {
                val alreadyDown = continuingIds != null &&
                    slotId < continuingIds.size &&
                    continuingIds[slotId]
                var f = if (alreadyDown) 0 else FLAG_DOWN
                if (scratchContact.endX != scratchContact.x || scratchContact.endY != scratchContact.y) {
                    f = f or FLAG_MOVE
                }
                if (!scratchContact.continues) {
                    f = f or FLAG_UP
                }
                if (alreadyDown && f == 0) {
                    f = FLAG_MOVE
                }
                f
            }
            writeU16Le(out, pos, slotId)
            writeI32Le(out, pos + 2, scratchContact.x)
            writeI32Le(out, pos + 6, scratchContact.y)
            writeI32Le(out, pos + 10, scratchContact.endX)
            writeI32Le(out, pos + 14, scratchContact.endY)
            out[pos + 18] = flags.toByte()
            pos += CONTACT_RECORD_SIZE
        }

        val checksumOffset = FRAME_HEADER_SIZE + payloadLen
        val checksum = crc32(out, 0, checksumOffset)
        writeI32Le(out, checksumOffset, checksum)
        return okBatchLengths[count]
    }

    /** Encodes a single-contact lift (FLAG_UP) frame into caller-owned out buffer.
     * Inputs: out buffer (>= 31 bytes), contactId in 0 until 4096.
     * Returns: total encoded byte length or HelperProtocol error; zero allocation.
     * Side effects/invariants: safe from any thread without BatchBuffer confinement. */
    public fun encodeSingleRelease(out: ByteArray, contactId: Int): Result<Int, McError> {
        if (contactId < 0 || contactId >= MAX_CONTACTS) {
            return errBadPayload
        }
        val payloadLen = 2 + CONTACT_RECORD_SIZE
        val totalLen = FRAME_OVERHEAD + payloadLen
        if (out.size < totalLen) {
            return errOversize
        }
        writeU32Le(out, 0, payloadLen)
        writeU16Le(out, 4, OP_CONTACT_BATCH)
        writeU16Le(out, 6, 1)
        writeU16Le(out, 8, contactId)
        writeI32Le(out, 10, 0)
        writeI32Le(out, 14, 0)
        writeI32Le(out, 18, 0)
        writeI32Le(out, 22, 0)
        out[26] = FLAG_UP.toByte()
        val checksumOffset = FRAME_HEADER_SIZE + payloadLen
        val checksum = crc32(out, 0, checksumOffset)
        writeI32Le(out, checksumOffset, checksum)
        return okBatchLengths[1]
    }

    /** Encodes a RELEASE_ALL frame into caller-owned out buffer.
     * Inputs: out buffer (>= 10 bytes).
     * Returns: total encoded byte length (10) or HelperProtocol error; zero allocation.
     * Side effects/invariants: pure write to out[0 until 10]. */
    public fun encodeReleaseAll(out: ByteArray): Result<Int, McError> {
        if (out.size < FRAME_OVERHEAD) {
            return errOversize
        }
        writeU32Le(out, 0, 0)
        writeU16Le(out, 4, OP_RELEASE_ALL)
        val checksum = crc32(out, 0, FRAME_HEADER_SIZE)
        writeI32Le(out, FRAME_HEADER_SIZE, checksum)
        return okZeroPayload
    }

    /** Encodes a SHUTDOWN frame into caller-owned out buffer.
     * Inputs: out buffer (>= 10 bytes).
     * Returns: total encoded byte length (10) or HelperProtocol error; zero allocation.
     * Side effects/invariants: pure write to out[0 until 10]. */
    public fun encodeShutdown(out: ByteArray): Result<Int, McError> {
        if (out.size < FRAME_OVERHEAD) {
            return errOversize
        }
        writeU32Le(out, 0, 0)
        writeU16Le(out, 4, OP_SHUTDOWN)
        val checksum = crc32(out, 0, FRAME_HEADER_SIZE)
        writeI32Le(out, FRAME_HEADER_SIZE, checksum)
        return okZeroPayload
    }

    /** Validates frame bounds, payload ceiling, CRC-32, opcode, and payload rules in C-matching order.
     * Inputs: bytes buffer and declared readable length.
     * Returns: DecodedFrame or typed HelperProtocol error; never clamps invalid values.
     * Side effects/invariants: read-only on bytes; does not retain bytes. */
    public fun decodeHeaderAndValidate(bytes: ByteArray, length: Int): Result<DecodedFrame, McError> {
        if (length < 0 || length > bytes.size || length < FRAME_OVERHEAD) {
            return errTruncated
        }
        val payloadLenUnsigned = readU32LeAsLong(bytes, 0)
        if (payloadLenUnsigned > MAX_PAYLOAD.toLong()) {
            return errOversize
        }
        val payloadLen = payloadLenUnsigned.toInt()
        val frameLen = FRAME_OVERHEAD + payloadLen
        if (length < frameLen) {
            return errTruncated
        }

        val crcOffset = FRAME_HEADER_SIZE + payloadLen
        val expectedCrc = readI32Le(bytes, crcOffset)
        val actualCrc = crc32(bytes, 0, crcOffset)
        if (actualCrc != expectedCrc) {
            return errBadChecksum
        }

        val opcode = readU16Le(bytes, 4)
        when (opcode) {
            OP_CREATE_DEVICE -> {
                if (payloadLen != CREATE_DEVICE_PAYLOAD_SIZE) {
                    return errBadPayload
                }
                val width = readI32Le(bytes, 6)
                val height = readI32Le(bytes, 10)
                val maxSlots = readU16Le(bytes, 14)
                if (width <= 0 || height <= 0 || maxSlots !in 1..MAX_CONTACTS) {
                    return errBadPayload
                }
            }
            OP_CONTACT_BATCH -> {
                if (payloadLen < 2) {
                    return errBadPayload
                }
                val count = readU16Le(bytes, 6)
                if (count > MAX_CONTACTS || payloadLen != 2 + count * CONTACT_RECORD_SIZE) {
                    return errBadPayload
                }
                var pos = 8
                for (i in 0 until count) {
                    val slotId = readU16Le(bytes, pos)
                    val flags = bytes[pos + 18].toInt() and 0xFF
                    if (slotId >= MAX_CONTACTS || (flags and FLAG_VALID_MASK.inv()) != 0 || flags == 0) {
                        return errBadPayload
                    }
                    pos += CONTACT_RECORD_SIZE
                }
            }
            OP_RELEASE_ALL, OP_SHUTDOWN -> {
                if (payloadLen != 0) {
                    return errBadPayload
                }
            }
            else -> return errUnknownOpcode
        }

        return try {
            Result.Ok(DecodedFrame(opcode, payloadLen, frameLen, actualCrc))
        } catch (_: OutOfMemoryError) {
            Result.Err(McError.AllocationFailed)
        }
    }

    internal fun readU16Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    internal fun readI32Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    internal fun readU32LeAsLong(bytes: ByteArray, offset: Int): Long =
        readI32Le(bytes, offset).toLong() and 0xFFFF_FFFFL

    internal fun writeU16Le(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    internal fun writeU32Le(out: ByteArray, offset: Int, value: Int) {
        writeI32Le(out, offset, value)
    }

    internal fun writeI32Le(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}
