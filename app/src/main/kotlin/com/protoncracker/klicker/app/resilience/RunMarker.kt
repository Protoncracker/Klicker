package com.protoncracker.klicker.app.resilience

import android.content.Context
import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

public data class UncleanReport(
    public val wasUnclean: Boolean,
    public val interruptedProfileId: String?,
)

/** Manages run.marker atomically; pure JVM testable via File constructor. */
public class RunMarker(private val markerFile: File) {
    public constructor(context: Context) : this(File(context.filesDir, MARKER_FILE_NAME))

    private val lock = Any()

    /** Atomically creates or updates run.marker before the first dispatch of a run.
     * Inputs: optional bounded profileId active for this run.
     * Returns: Result.Ok(Unit) or ErrStore.NoSpace / ErrStore.Io / AllocationFailed.
     * Side effects: writes temp file and replaces run.marker.
     * Invariants: idempotent; failure is non-fatal and must never block a user-started run. */
    public fun arm(profileId: String? = null): Result<Unit, McError> = synchronized(lock) {
        val sanitizedProfileId = sanitizeProfileId(profileId)
        val tempFile = File(markerFile.parentFile, "${markerFile.name}.tmp")
        return@synchronized try {
            val parent = markerFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return@synchronized Result.Err(ErrStore.Io(markerFile.name, "mkdirs"))
            }
            if (markerFile.exists() && markerFile.isDirectory) {
                return@synchronized Result.Err(ErrStore.Io(markerFile.name, "arm_directory"))
            }
            val payload = (sanitizedProfileId ?: "").toByteArray(StandardCharsets.UTF_8)
            Files.write(tempFile.toPath(), payload)
            try {
                Files.move(
                    tempFile.toPath(),
                    markerFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tempFile.toPath(),
                    markerFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            Result.Ok(Unit)
        } catch (_: OutOfMemoryError) {
            safeDelete(tempFile)
            Result.Err(McError.AllocationFailed)
        } catch (e: IOException) {
            safeDelete(tempFile)
            mapIoError("arm", e)
        } catch (_: SecurityException) {
            safeDelete(tempFile)
            Result.Err(ErrStore.Io(markerFile.name, "arm"))
        }
    }

    /** Atomically deletes run.marker and any stray temporary marker file.
     * Inputs: none.
     * Returns: Result.Ok(Unit) or ErrStore.Io if deletion is refused.
     * Side effects: deletes run.marker if present.
     * Invariants: idempotent; safe to call from any exit path. */
    public fun clear(): Result<Unit, McError> = synchronized(lock) {
        val tempFile = File(markerFile.parentFile, "${markerFile.name}.tmp")
        return@synchronized try {
            Files.deleteIfExists(tempFile.toPath())
            if (markerFile.exists() && markerFile.isDirectory) {
                return@synchronized Result.Err(ErrStore.Io(markerFile.name, "clear_directory"))
            }
            Files.deleteIfExists(markerFile.toPath())
            Result.Ok(Unit)
        } catch (e: IOException) {
            mapIoError("clear", e)
        } catch (_: SecurityException) {
            Result.Err(ErrStore.Io(markerFile.name, "clear"))
        }
    }

    /** Returns true at most once per unclean shutdown, clearing the marker as it reports.
     * Inputs: none. Returns: Boolean. Errors: none. Side effects: deletes marker on detection. */
    public fun wasUnclean(): Boolean = consumeUncleanShutdown().wasUnclean

    /** Detects whether run.marker survived from an unclean shutdown, deletes it atomically, and returns the report.
     * Inputs: none.
     * Returns: UncleanReport(wasUnclean, interruptedProfileId).
     * Errors: none; deletion/read failures are handled defensively without throwing.
     * Side effects: deletes marker file so subsequent calls report false.
     * Invariants: reports true at most once per unclean shutdown even under concurrent calls. */
    public fun consumeUncleanShutdown(): UncleanReport = synchronized(lock) {
        val tempFile = File(markerFile.parentFile, "${markerFile.name}.tmp")
        safeDelete(tempFile)
        if (!markerFile.exists() || markerFile.isDirectory) {
            return@synchronized UncleanReport(wasUnclean = false, interruptedProfileId = null)
        }
        val profileId = try {
            val size = markerFile.length()
            if (size in 1L..MAX_PAYLOAD_BYTES.toLong()) {
                val raw = String(Files.readAllBytes(markerFile.toPath()), StandardCharsets.UTF_8)
                sanitizeProfileId(raw)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
        safeDelete(markerFile)
        UncleanReport(wasUnclean = true, interruptedProfileId = profileId)
    }

    private fun sanitizeProfileId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        if (trimmed.length > MAX_PROFILE_ID_LENGTH) return null
        for (i in trimmed.indices) {
            val ch = trimmed[i]
            val ok = ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '_' || ch == '-'
            if (!ok) return null
        }
        return trimmed
    }

    private fun safeDelete(file: File) {
        try {
            if (!file.isDirectory) {
                Files.deleteIfExists(file.toPath())
            }
        } catch (_: Throwable) {
            // Best-effort cleanup.
        }
    }

    private fun mapIoError(operation: String, error: IOException): Result<Unit, McError> {
        val msg = error.message?.lowercase() ?: ""
        return if (
            msg.contains("no space") ||
            msg.contains("space left") ||
            msg.contains("disk full") ||
            msg.contains("not enough space")
        ) {
            Result.Err(ErrStore.NoSpace(markerFile.name))
        } else {
            Result.Err(ErrStore.Io(markerFile.name, operation))
        }
    }

    public companion object {
        public const val MARKER_FILE_NAME: String = "run.marker"
        private const val MAX_PROFILE_ID_LENGTH: Int = 64
        private const val MAX_PAYLOAD_BYTES: Int = 256
    }
}
