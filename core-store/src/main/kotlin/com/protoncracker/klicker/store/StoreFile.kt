package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result

/** Fully validated frame; owns an immutable tree and retains no source bytes. */
public class StoreFile private constructor(public val formatVersion: Int, public val body: JsonValue) {
    public companion object {
        private const val HEADER_SIZE = 11
        private val magic = byteArrayOf(75, 76, 67, 75, 49)
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)

        /** Borrows untrusted bytes, checking header/unsigned length before body allocation.
         * Refuses bad magic, truncation/trailing bytes, future/zero versions, oversize,
         * bad UTF-8/JSON and duplicate keys with their typed errors. O(N), N<=1 MiB body.
         * No I/O; caller owns immutable output and excludes concurrent input mutation. */
        public fun parse(bytes: ByteArray, kind: StoreKind = StoreKind.Profiles,
            fileName: String = kind.fileName): Result<StoreFile, McError> = try {
            if (bytes.size < magic.size) Result.Err(ErrStore.TruncatedFrame(fileName))
            else if (!hasMagic(bytes)) Result.Err(ErrStore.BadMagic(fileName))
            else if (bytes.size < HEADER_SIZE) Result.Err(ErrStore.TruncatedFrame(fileName))
            else {
                val version = unsigned(bytes[5]) or (unsigned(bytes[6]) shl 8)
                val length = unsigned(bytes[7]).toLong() or (unsigned(bytes[8]).toLong() shl 8) or
                    (unsigned(bytes[9]).toLong() shl 16) or (unsigned(bytes[10]).toLong() shl 24)
                if (version > kind.currentFormatVersion) Result.Err(ErrStore.FutureVersion(fileName, version))
                else if (version == 0) Result.Err(ErrStore.BadJson(fileName, 5))
                else if (length > MiniJson.MAX_SIZE) Result.Err(ErrStore.Oversize(fileName, length))
                else if (length != bytes.size.toLong() - HEADER_SIZE) Result.Err(ErrStore.TruncatedFrame(fileName))
                else when (val parsed = MiniJson.parseUtf8Slice(bytes, HEADER_SIZE, length.toInt(), 32, fileName)) {
                    is Result.Err -> parsed
                    is Result.Ok -> Result.Ok(StoreFile(version, parsed.value))
                }
            }
        } catch (_: OutOfMemoryError) {
            allocationFailure
        }

        /** Serializes canonical UTF-8 JSON and an unsigned little-endian header.
         * Pure O(N), <=1 MiB bytes; returns version/JSON/oversize/allocation errors.
         * Caller owns returned bytes; no partial frame or mutable input is retained. */
        public fun encode(kind: StoreKind, body: JsonValue,
            formatVersion: Int = kind.currentFormatVersion): Result<ByteArray, McError> = try {
            if (formatVersion > kind.currentFormatVersion) Result.Err(ErrStore.FutureVersion(kind.fileName, formatVersion))
            else if (formatVersion <= 0) Result.Err(ErrStore.BadJson(kind.fileName, 5))
            else when (val serialized = MiniJson.serialize(body, kind.fileName)) {
                is Result.Err -> serialized
                is Result.Ok -> {
                    val encoded = serialized.value.toByteArray(Charsets.UTF_8)
                    if (encoded.size > MiniJson.MAX_SIZE) Result.Err(ErrStore.Oversize(kind.fileName, encoded.size.toLong()))
                    else {
                        val bytes = ByteArray(HEADER_SIZE + encoded.size)
                        magic.copyInto(bytes)
                        bytes[5] = formatVersion.toByte()
                        bytes[6] = (formatVersion ushr 8).toByte()
                        for (index in 0..3) bytes[7 + index] = (encoded.size ushr (index * 8)).toByte()
                        encoded.copyInto(bytes, HEADER_SIZE)
                        Result.Ok(bytes)
                    }
                }
            }
        } catch (_: OutOfMemoryError) {
            allocationFailure
        }

        private fun unsigned(value: Byte): Int = value.toInt() and 255
        private fun hasMagic(bytes: ByteArray): Boolean {
            for (index in magic.indices) if (bytes[index] != magic[index]) return false
            return true
        }
    }
}
