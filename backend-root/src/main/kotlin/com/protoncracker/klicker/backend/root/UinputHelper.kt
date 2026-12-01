package com.protoncracker.klicker.backend.root

import android.content.Context
import android.os.Build
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.backend.Batch
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.PlannedContact
import com.protoncracker.klicker.model.Result
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

public class UinputHelper private constructor(
    private val context: Context?,
    private val overrideHelperPath: String?,
    private val overrideSuPath: String?,
) : Closeable {
    private val lock = Any()
    private val frameBuf = ByteArray(FrameCodec.MAX_FRAME_SIZE)
    private val ackBuf = ByteArray(FrameCodec.ACK_SIZE)
    private val scratchContact = PlannedContact()

    private var process: Process? = null
    private var stdin: OutputStream? = null
    private var stdout: InputStream? = null
    private var expectedSeq: Int = 0

    private val okUnit: Result<Unit, McError> = Result.Ok(Unit)
    private val notRunning: Result<Unit, McError> = Result.Err(ErrBackend.NotRunning(BackendId.Root))
    private val errBadArgs: Result<Unit, McError> =
        Result.Err(ErrBackend.Rejected(BackendId.Root, "invalid_helper_args"))
    private val errHelperMissing: Result<Unit, McError> =
        Result.Err(ErrBackend.Unavailable(BackendId.Root, "helper_binary_missing"))

    @Volatile
    public var isRunning: Boolean = false
        private set

    /** Spawns the privileged uinput helper once and creates the virtual multi-touch device.
     * Inputs: positive screen width/height and maxSlots in 1..4096.
     * Returns: Unit on CREATE_DEVICE ack, or Unavailable/HelperDead/HelperProtocol/Rejected.
     * Side effects/invariants: never invokes su if RootAvailability fails; cleans up process on error. */
    public fun start(width: Int, height: Int, maxSlots: Int): Result<Unit, McError> {
        if (width <= 0 || height <= 0 || maxSlots !in 1..FrameCodec.MAX_CONTACTS) {
            return errBadArgs
        }
        synchronized(lock) {
            if (isRunning) {
                return okUnit
            }
            val suPath = overrideSuPath ?: when (val avail = RootAvailability.check()) {
                is Result.Err -> return avail
                is Result.Ok -> avail.value
            }
            val helperPath = resolveHelperPath() ?: return errHelperMissing
            if (!isSafePath(helperPath)) {
                return errBadArgs
            }

            val encodedLen = when (val enc = FrameCodec.encodeCreateDevice(frameBuf, width, height, maxSlots)) {
                is Result.Err -> return enc
                is Result.Ok -> enc.value
            }

            val cmd = arrayOf(suPath, "-c", "'$helperPath'")
            val proc = try {
                ProcessBuilder(*cmd)
                    .redirectErrorStream(false)
                    .start()
            } catch (_: OutOfMemoryError) {
                return Result.Err(McError.AllocationFailed)
            } catch (_: Throwable) {
                return Result.Err(ErrBackend.HelperDead(null))
            }

            process = proc
            stdin = proc.outputStream
            stdout = proc.inputStream
            expectedSeq = 0

            val errStream = proc.errorStream
            Thread({
                val sink = ByteArray(512)
                try {
                    while (errStream.read(sink) >= 0) {
                        // Drain child stderr so >64 KiB output cannot block the helper process.
                    }
                } catch (_: IOException) {
                } finally {
                    try {
                        errStream.close()
                    } catch (_: IOException) {
                    }
                }
            }, "klicker-uinput-stderr").apply {
                isDaemon = true
                start()
            }

            val ackRes = writeAndReadAckLocked(frameBuf, encodedLen, reapOnProtocolError = true)
            if (ackRes is Result.Err) {
                reapProcessLocked()
                return ackRes
            }
            isRunning = true
            return okUnit
        }
    }

    /** Encodes and sends a validated Batch to the running helper, waiting for its 8-byte ack.
     * Inputs: thread-confined Batch borrowed only until return, optional continuingIds mask.
     * Returns: Unit on zero-status ack, or NotRunning/HelperProtocol/HelperDead.
     * Side effects/invariants: zero heap allocation on steady-state dispatch; never retains batch. */
    public fun send(batch: Batch, continuingIds: BooleanArray? = null): Result<Unit, McError> {
        synchronized(lock) {
            if (!isRunning || process == null) {
                return notRunning
            }
            val encodedLen = when (
                val enc = FrameCodec.encodeContactBatch(frameBuf, batch, scratchContact, false, continuingIds)
            ) {
                is Result.Err -> return enc
                is Result.Ok -> enc.value
            }
            return writeAndReadAckLocked(frameBuf, encodedLen, reapOnProtocolError = false)
        }
    }

    /** Sends a single-slot FLAG_UP lift frame for contactId and waits for confirmation ack.
     * Inputs: contactId in 0 until 4096.
     * Returns: Unit on ack, or NotRunning/HelperProtocol/HelperDead.
     * Side effects/invariants: safe from any thread; zero heap allocation. */
    public fun releaseContact(contactId: Int): Result<Unit, McError> {
        synchronized(lock) {
            if (!isRunning || process == null) {
                return notRunning
            }
            val encodedLen = when (val enc = FrameCodec.encodeSingleRelease(frameBuf, contactId)) {
                is Result.Err -> return enc
                is Result.Ok -> enc.value
            }
            return writeAndReadAckLocked(frameBuf, encodedLen, reapOnProtocolError = false)
        }
    }

    /** Sends RELEASE_ALL to lift every open contact on the helper device.
     * Inputs: none.
     * Returns: Unit on ack, or NotRunning/HelperProtocol/HelperDead.
     * Side effects/invariants: zero heap allocation; does not stop the helper. */
    public fun releaseAll(): Result<Unit, McError> {
        synchronized(lock) {
            if (!isRunning || process == null) {
                return notRunning
            }
            val encodedLen = when (val enc = FrameCodec.encodeReleaseAll(frameBuf)) {
                is Result.Err -> return enc
                is Result.Ok -> enc.value
            }
            return writeAndReadAckLocked(frameBuf, encodedLen, reapOnProtocolError = false)
        }
    }

    /** Lifts contacts, requests helper shutdown, closes pipes, and reaps the child process.
     * Inputs: none.
     * Returns: Unit (idempotent across repeated calls and any thread).
     * Side effects/invariants: guarantees no zombie process or leaked uinput fd remains. */
    public fun stop(): Result<Unit, McError> {
        synchronized(lock) {
            val proc = process ?: return okUnit
            val out = stdin
            if (out != null) {
                try {
                    val relLen = FrameCodec.encodeReleaseAll(frameBuf)
                    if (relLen is Result.Ok) {
                        out.write(frameBuf, 0, relLen.value)
                        out.flush()
                    }
                    val shutLen = FrameCodec.encodeShutdown(frameBuf)
                    if (shutLen is Result.Ok) {
                        out.write(frameBuf, 0, shutLen.value)
                        out.flush()
                    }
                } catch (_: IOException) {
                    // Best effort before closing stdin and reaping.
                }
            }
            reapProcessLocked()
            return okUnit
        }
    }

    /** Alias for stop() implementing java.io.Closeable.
     * Inputs: none.
     * Returns: none.
     * Side effects/invariants: idempotent cleanup. */
    override fun close() {
        stop()
    }

    internal fun sendRawFrameForTest(bytes: ByteArray, length: Int): Result<Unit, McError> {
        synchronized(lock) {
            if (!isRunning || process == null) {
                return notRunning
            }
            if (length < 0 || length > bytes.size) {
                return errBadArgs
            }
            return writeAndReadAckLocked(bytes, length, reapOnProtocolError = false)
        }
    }

    private fun writeAndReadAckLocked(
        bytes: ByteArray,
        length: Int,
        reapOnProtocolError: Boolean,
    ): Result<Unit, McError> {
        val out = stdin ?: return notRunning
        val input = stdout ?: return notRunning
        expectedSeq += 1
        try {
            out.write(bytes, 0, length)
            out.flush()

            var offset = 0
            while (offset < FrameCodec.ACK_SIZE) {
                val n = input.read(ackBuf, offset, FrameCodec.ACK_SIZE - offset)
                if (n < 0) {
                    val exitCode = reapProcessLocked()
                    return Result.Err(ErrBackend.HelperDead(exitCode))
                }
                offset += n
            }
        } catch (_: IOException) {
            val exitCode = reapProcessLocked()
            return Result.Err(ErrBackend.HelperDead(exitCode))
        }

        val status = FrameCodec.readI32Le(ackBuf, 0)
        val seq = FrameCodec.readI32Le(ackBuf, 4)
        if (status != FrameCodec.PROTO_OK) {
            if (reapOnProtocolError) {
                reapProcessLocked()
            }
            return Result.Err(ErrBackend.HelperProtocol(status))
        }
        if (seq != expectedSeq) {
            reapProcessLocked()
            return Result.Err(ErrBackend.HelperProtocol(FrameCodec.PROTO_ERR_BAD_PAYLOAD))
        }
        return okUnit
    }

    private fun reapProcessLocked(): Int? {
        isRunning = false
        val proc = process
        process = null
        val out = stdin
        stdin = null
        val input = stdout
        stdout = null
        expectedSeq = 0

        try {
            out?.close()
        } catch (_: IOException) {
        }
        try {
            input?.close()
        } catch (_: IOException) {
        }
        if (proc == null) {
            return null
        }
        try {
            proc.errorStream.close()
        } catch (_: IOException) {
        }
        return try {
            if (!proc.waitFor(500L, TimeUnit.MILLISECONDS)) {
                proc.destroyForcibly()
                proc.waitFor(500L, TimeUnit.MILLISECONDS)
            }
            if (proc.isAlive) null else proc.exitValue()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            proc.destroyForcibly()
            null
        } catch (_: IllegalThreadStateException) {
            null
        }
    }

    private fun resolveHelperPath(): String? {
        if (overrideHelperPath != null) {
            val f = File(overrideHelperPath)
            return if (f.exists() && f.isFile && f.canExecute()) f.absolutePath else null
        }
        val ctx = context ?: return null
        val nativeDir = ctx.applicationInfo.nativeLibraryDir
        if (!nativeDir.isNullOrEmpty()) {
            val direct = File(nativeDir, HELPER_LIB_NAME)
            if (isExecutable(direct)) {
                return direct.absolutePath
            }
        }
        return extractFromApk(ctx)
    }

    private fun extractFromApk(ctx: Context): String? {
        val targetDir = ctx.noBackupFilesDir ?: ctx.filesDir ?: return null
        val target = File(targetDir, EXTRACTED_HELPER_NAME)
        val tmp = File(targetDir, "$EXTRACTED_HELPER_NAME.tmp")

        val apkCandidates = ArrayList<String>(4)
        ctx.applicationInfo.sourceDir?.let { apkCandidates.add(it) }
        ctx.applicationInfo.splitSourceDirs?.forEach { apkCandidates.add(it) }

        val buffer = ByteArray(8192)
        for (apkPath in apkCandidates) {
            val apkFile = File(apkPath)
            if (!apkFile.exists()) continue
            try {
                ZipFile(apkFile).use { zip ->
                    for (abi in Build.SUPPORTED_ABIS) {
                        if (abi != "arm64-v8a" && abi != "armeabi-v7a") continue
                        val entry = zip.getEntry("lib/$abi/$HELPER_LIB_NAME") ?: continue
                        if (tmp.exists()) {
                            tmp.delete()
                        }
                        zip.getInputStream(entry).use { src ->
                            FileOutputStream(tmp).use { dst ->
                                while (true) {
                                    val read = src.read(buffer)
                                    if (read <= 0) break
                                    dst.write(buffer, 0, read)
                                }
                                dst.fd.sync()
                            }
                        }
                        if (!tmp.setExecutable(true, true)) {
                            tmp.delete()
                            return null
                        }
                        if (!tmp.renameTo(target)) {
                            tmp.delete()
                            return null
                        }
                        if (isExecutable(target)) {
                            return target.absolutePath
                        }
                    }
                }
            } catch (_: IOException) {
                tmp.delete()
            } catch (_: SecurityException) {
                tmp.delete()
            }
        }
        return null
    }

    private fun isExecutable(file: File): Boolean = try {
        file.exists() && file.isFile && file.canExecute()
    } catch (_: SecurityException) {
        false
    }

    private fun isSafePath(path: String): Boolean {
        if (path.isEmpty()) return false
        for (i in 0 until path.length) {
            val c = path[i]
            if (c == '\'' || c == '\u0000' || c == '\n' || c == '\r') {
                return false
            }
        }
        return true
    }

    public companion object {
        private const val HELPER_LIB_NAME: String = "libklicker_uinput.so"
        private const val EXTRACTED_HELPER_NAME: String = "klicker_uinput"

        /** Creates an unstarted UinputHelper bound to the application Context.
         * Inputs: Android Context used only to locate or extract libklicker_uinput.so.
         * Returns: Result.Ok(UinputHelper) or AllocationFailed on OOM.
         * Side effects/invariants: performs no I/O and spawns no process until start(). */
        public fun create(context: Context): Result<UinputHelper, McError> = try {
            Result.Ok(UinputHelper(context.applicationContext, null, null))
        } catch (_: OutOfMemoryError) {
            Result.Err(McError.AllocationFailed)
        }

        internal fun createForTest(helperPath: String, suPath: String): Result<UinputHelper, McError> = try {
            Result.Ok(UinputHelper(null, helperPath, suPath))
        } catch (_: OutOfMemoryError) {
            Result.Err(McError.AllocationFailed)
        }
    }
}
