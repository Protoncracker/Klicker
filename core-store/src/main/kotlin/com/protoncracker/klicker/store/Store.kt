package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.Macro
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Profile
import com.protoncracker.klicker.model.Result
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/** Opaque handle representing an open temporary file awaiting write, fsync, and close. */
public interface TempHandle

/** Injectable filesystem boundary isolating I/O and fault injection from Store logic. */
public interface StoreFileSystem {
    /** Reads all bytes at relativePath, or returns null if the file does not exist.
     * Returns Io on invalid path/directory/I/O error or AllocationFailed on OOM. */
    public fun readBytes(relativePath: String): Result<ByteArray?, McError>

    /** Lists regular file names inside relativeDir (or empty list if directory does not exist).
     * Returns Io on invalid path or I/O failure. */
    public fun listFiles(relativeDir: String): Result<List<String>, McError>

    /** Deletes relativePath if it exists.
     * Returns Io on invalid path or I/O failure. */
    public fun deleteIfExists(relativePath: String): Result<Unit, McError>

    /** Creates or truncates a temporary file at tempRelativePath, creating parent dirs if needed.
     * Returns NoSpace/Io on failure; caller owns TempHandle until closeTemp. */
    public fun createTemp(tempRelativePath: String): Result<TempHandle, McError>

    /** Writes the full byte array into the open temporary handle.
     * Returns NoSpace/Io on failure. */
    public fun writeTemp(handle: TempHandle, bytes: ByteArray): Result<Unit, McError>

    /** Flushes data and metadata of the open temporary file to storage.
     * Returns NoSpace/Io on failure. */
    public fun fsyncTemp(handle: TempHandle): Result<Unit, McError>

    /** Closes the temporary file handle opened by createTemp.
     * Returns Io on failure. */
    public fun closeTemp(handle: TempHandle): Result<Unit, McError>

    /** Atomically replaces targetRelativePath with tempRelativePath (commit point).
     * Returns NoSpace/Io on failure. */
    public fun atomicReplace(tempRelativePath: String, targetRelativePath: String): Result<Unit, McError>

    /** Flushes directory metadata so an atomic rename survives power loss (post-commit).
     * Returns Io on failure. */
    public fun fsyncDir(relativeDir: String): Result<Unit, McError>
}

/** Standard JVM NIO StoreFileSystem rooted at baseDir with path-traversal confinement. */
public class JvmStoreFileSystem(private val baseDir: Path) : StoreFileSystem {
    private val normalizedBase: Path = baseDir.toAbsolutePath().normalize()
    private val isWindows: Boolean =
        System.getProperty("os.name")?.contains("Windows", ignoreCase = true) == true

    private class JvmTempHandle(
        val relativePath: String,
        val channel: FileChannel,
    ) : TempHandle

    override fun readBytes(relativePath: String): Result<ByteArray?, McError> {
        val target = when (val resolved = resolveFile(relativePath)) {
            is Result.Err -> return resolved
            is Result.Ok -> resolved.value
        }
        val attempts = if (isWindows) WINDOWS_RETRY_ATTEMPTS else 1
        for (attempt in 0 until attempts) {
            try {
                if (!Files.exists(target)) {
                    return Result.Ok(null)
                }
                if (Files.isDirectory(target)) {
                    return Result.Err(ErrStore.Io(relativePath, "read"))
                }
                val size = Files.size(target)
                if (size > MAX_FRAME_BYTES) {
                    return Result.Err(ErrStore.Oversize(relativePath, size))
                }
                return Result.Ok(Files.readAllBytes(target))
            } catch (_: NoSuchFileException) {
                return Result.Ok(null)
            } catch (_: OutOfMemoryError) {
                return allocationFailure
            } catch (_: FileSystemException) {
                if (attempt + 1 >= attempts || !sleepRetry()) {
                    return Result.Err(ErrStore.Io(relativePath, "read"))
                }
            } catch (_: IOException) {
                return Result.Err(ErrStore.Io(relativePath, "read"))
            } catch (_: SecurityException) {
                return Result.Err(ErrStore.Io(relativePath, "read"))
            }
        }
        return Result.Err(ErrStore.Io(relativePath, "read"))
    }

    override fun listFiles(relativeDir: String): Result<List<String>, McError> {
        val dir = when (val resolved = resolveDir(relativeDir)) {
            is Result.Err -> return resolved
            is Result.Ok -> resolved.value
        }
        val errName = relativeDir.ifEmpty { "." }
        return try {
            if (!Files.exists(dir)) {
                Result.Ok(emptyList())
            } else if (!Files.isDirectory(dir)) {
                Result.Err(ErrStore.Io(errName, "list"))
            } else {
                val names = ArrayList<String>()
                Files.list(dir).use { stream ->
                    val iter = stream.iterator()
                    while (iter.hasNext()) {
                        val entry = iter.next()
                        if (Files.isRegularFile(entry)) {
                            names.add(entry.fileName.toString())
                        }
                    }
                }
                names.sort()
                Result.Ok(Collections.unmodifiableList(names))
            }
        } catch (_: OutOfMemoryError) {
            allocationFailure
        } catch (_: IOException) {
            Result.Err(ErrStore.Io(errName, "list"))
        } catch (_: SecurityException) {
            Result.Err(ErrStore.Io(errName, "list"))
        }
    }

    override fun deleteIfExists(relativePath: String): Result<Unit, McError> {
        val target = when (val resolved = resolveFile(relativePath)) {
            is Result.Err -> return resolved
            is Result.Ok -> resolved.value
        }
        return try {
            Files.deleteIfExists(target)
            Result.Ok(Unit)
        } catch (_: IOException) {
            Result.Err(ErrStore.Io(relativePath, "delete"))
        } catch (_: SecurityException) {
            Result.Err(ErrStore.Io(relativePath, "delete"))
        }
    }

    override fun createTemp(tempRelativePath: String): Result<TempHandle, McError> {
        val temp = when (val resolved = resolveFile(tempRelativePath)) {
            is Result.Err -> return resolved
            is Result.Ok -> resolved.value
        }
        return try {
            val parent = temp.parent
            if (parent != null) {
                Files.createDirectories(parent)
            }
            val channel = FileChannel.open(
                temp,
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            )
            Result.Ok(JvmTempHandle(tempRelativePath, channel))
        } catch (e: IOException) {
            mapIoError(tempRelativePath, "create_temp", e)
        } catch (_: SecurityException) {
            Result.Err(ErrStore.Io(tempRelativePath, "create_temp"))
        }
    }

    override fun writeTemp(handle: TempHandle, bytes: ByteArray): Result<Unit, McError> {
        val jvmHandle = handle as? JvmTempHandle
            ?: return Result.Err(ErrStore.Io("<temp>", "write_temp"))
        return try {
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) {
                jvmHandle.channel.write(buffer)
            }
            Result.Ok(Unit)
        } catch (e: IOException) {
            mapIoError(jvmHandle.relativePath, "write_temp", e)
        }
    }

    override fun fsyncTemp(handle: TempHandle): Result<Unit, McError> {
        val jvmHandle = handle as? JvmTempHandle
            ?: return Result.Err(ErrStore.Io("<temp>", "fsync_temp"))
        return try {
            jvmHandle.channel.force(true)
            Result.Ok(Unit)
        } catch (e: IOException) {
            mapIoError(jvmHandle.relativePath, "fsync_temp", e)
        }
    }

    override fun closeTemp(handle: TempHandle): Result<Unit, McError> {
        val jvmHandle = handle as? JvmTempHandle
            ?: return Result.Err(ErrStore.Io("<temp>", "close_temp"))
        return try {
            jvmHandle.channel.close()
            Result.Ok(Unit)
        } catch (e: IOException) {
            Result.Err(ErrStore.Io(jvmHandle.relativePath, "close_temp"))
        }
    }

    override fun atomicReplace(tempRelativePath: String, targetRelativePath: String): Result<Unit, McError> {
        val temp = when (val resolved = resolveFile(tempRelativePath)) {
            is Result.Err -> return resolved
            is Result.Ok -> resolved.value
        }
        val target = when (val resolved = resolveFile(targetRelativePath)) {
            is Result.Err -> return resolved
            is Result.Ok -> resolved.value
        }
        val attempts = if (isWindows) WINDOWS_RETRY_ATTEMPTS else 1
        for (attempt in 0 until attempts) {
            try {
                val parent = target.parent
                if (parent != null) {
                    Files.createDirectories(parent)
                }
                try {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
                }
                return Result.Ok(Unit)
            } catch (e: FileSystemException) {
                if (attempt + 1 >= attempts || !sleepRetry()) {
                    return mapIoError(targetRelativePath, "replace", e)
                }
            } catch (e: IOException) {
                return mapIoError(targetRelativePath, "replace", e)
            } catch (_: SecurityException) {
                return Result.Err(ErrStore.Io(targetRelativePath, "replace"))
            }
        }
        return Result.Err(ErrStore.Io(targetRelativePath, "replace"))
    }

    override fun fsyncDir(relativeDir: String): Result<Unit, McError> {
        val dir = when (val resolved = resolveDir(relativeDir)) {
            is Result.Err -> return resolved
            is Result.Ok -> resolved.value
        }
        val errName = relativeDir.ifEmpty { "." }
        return try {
            FileChannel.open(dir, StandardOpenOption.READ).use { channel ->
                channel.force(true)
            }
            Result.Ok(Unit)
        } catch (_: UnsupportedOperationException) {
            Result.Ok(Unit)
        } catch (e: AccessDeniedException) {
            // Directory FileChannel.open(..., READ) throws AccessDeniedException on Windows.
            if (isWindows) Result.Ok(Unit) else Result.Err(ErrStore.Io(errName, "fsync_dir"))
        } catch (_: IOException) {
            Result.Err(ErrStore.Io(errName, "fsync_dir"))
        } catch (_: SecurityException) {
            Result.Err(ErrStore.Io(errName, "fsync_dir"))
        }
    }

    private fun resolveFile(relativePath: String): Result<Path, McError> {
        if (relativePath.isEmpty() || !isSafeRelativeSegments(relativePath, allowEmpty = false)) {
            return Result.Err(ErrStore.Io(relativePath, "invalid_path"))
        }
        return resolveNormalized(relativePath, allowBase = false)
    }

    private fun resolveDir(relativeDir: String): Result<Path, McError> {
        if (relativeDir.isEmpty()) {
            return Result.Ok(normalizedBase)
        }
        if (!isSafeRelativeSegments(relativeDir, allowEmpty = false)) {
            return Result.Err(ErrStore.Io(relativeDir, "invalid_path"))
        }
        return resolveNormalized(relativeDir, allowBase = false)
    }

    private fun isSafeRelativeSegments(path: String, allowEmpty: Boolean): Boolean {
        if (path.isEmpty()) return allowEmpty
        if (path.indexOf('\u0000') >= 0 || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0) return false
        if (path.startsWith("/")) return false
        return try {
            if (Paths.get(path).isAbsolute) return false
            val segments = path.split('/')
            for (segment in segments) {
                if (segment.isEmpty() || segment == "." || segment == "..") return false
            }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun resolveNormalized(relativePath: String, allowBase: Boolean): Result<Path, McError> = try {
        val resolved = normalizedBase.resolve(relativePath).normalize()
        if (!resolved.startsWith(normalizedBase) || (!allowBase && resolved == normalizedBase)) {
            Result.Err(ErrStore.Io(relativePath, "invalid_path"))
        } else {
            Result.Ok(resolved)
        }
    } catch (_: RuntimeException) {
        Result.Err(ErrStore.Io(relativePath, "invalid_path"))
    }

    private fun sleepRetry(): Boolean = try {
        Thread.sleep(1L)
        true
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    private fun mapIoError(fileName: String, operation: String, error: IOException): Result<Nothing, McError> {
        val msg = error.message?.lowercase() ?: ""
        return if (
            msg.contains("no space") ||
            msg.contains("space left") ||
            msg.contains("disk full") ||
            msg.contains("not enough space")
        ) {
            Result.Err(ErrStore.NoSpace(fileName))
        } else {
            Result.Err(ErrStore.Io(fileName, operation))
        }
    }

    private companion object {
        private const val MAX_FRAME_BYTES: Long = MiniJson.MAX_SIZE.toLong() + 11L
        private const val WINDOWS_RETRY_ATTEMPTS: Int = 15
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)
    }
}

/** Thread-safe atomic persistence coordinator over StoreFileSystem and StoreMigrations. */
public class Store private constructor(
    private val fs: StoreFileSystem,
    private val migrations: StoreMigrations,
) {
    private val pathLocks = ConcurrentHashMap<String, ReentrantLock>()

    /** Reads and validates a KLCK1 document at relativePath without adopting stray .tmp files.
     * Never modifies or deletes target files on parse/corruption failure; returns Ok(null) if absent.
     * Concurrent readers do not block on writers and observe either complete old or new content. */
    public fun readDocument(
        kind: StoreKind,
        relativePath: String = kind.fileName,
    ): Result<StoreFile?, McError> {
        if (relativePath.isEmpty()) {
            return Result.Err(ErrStore.Io(relativePath, "invalid_path"))
        }
        cleanStrayTempIfIdle(relativePath)
        val bytes = when (val read = fs.readBytes(relativePath)) {
            is Result.Err -> return read
            is Result.Ok -> read.value ?: return Result.Ok(null)
        }
        return StoreFile.parse(bytes, kind, relativePath)
    }

    /** Atomically encodes and writes body to relativePath using temp -> fsync -> replace -> dirsync.
     * Serializes concurrent writers per path. Pre-commit errors preserve prior content and clean .tmp;
     * post-commit fsyncDir failure retains the committed frame and returns ErrStore.UncertainDurability. */
    public fun writeDocument(
        kind: StoreKind,
        body: JsonValue,
        relativePath: String = kind.fileName,
    ): Result<Unit, McError> {
        if (relativePath.isEmpty()) {
            return Result.Err(ErrStore.Io(relativePath, "invalid_path"))
        }
        val frameBytes = when (val encoded = StoreFile.encode(kind, body, kind.currentFormatVersion)) {
            is Result.Err -> return encoded
            is Result.Ok -> encoded.value
        }
        val tempPath = "$relativePath.tmp"
        val lock = lockFor(relativePath)
        lock.lock()
        try {
            val handle = when (val created = fs.createTemp(tempPath)) {
                is Result.Err -> return created
                is Result.Ok -> created.value
            }
            when (val written = fs.writeTemp(handle, frameBytes)) {
                is Result.Err -> {
                    fs.closeTemp(handle)
                    fs.deleteIfExists(tempPath)
                    return written
                }
                is Result.Ok -> Unit
            }
            when (val synced = fs.fsyncTemp(handle)) {
                is Result.Err -> {
                    fs.closeTemp(handle)
                    fs.deleteIfExists(tempPath)
                    return synced
                }
                is Result.Ok -> Unit
            }
            when (val closed = fs.closeTemp(handle)) {
                is Result.Err -> {
                    fs.deleteIfExists(tempPath)
                    return closed
                }
                is Result.Ok -> Unit
            }
            when (val replaced = fs.atomicReplace(tempPath, relativePath)) {
                is Result.Err -> {
                    fs.deleteIfExists(tempPath)
                    return replaced
                }
                is Result.Ok -> Unit
            }
            val parentDir = parentDirOf(relativePath)
            return when (fs.fsyncDir(parentDir)) {
                is Result.Err -> Result.Err(ErrStore.UncertainDurability(relativePath, "fsyncDir"))
                is Result.Ok -> Result.Ok(Unit)
            }
        } finally {
            lock.unlock()
        }
    }

    /** Reads and migrates profiles.klck, returning an empty list if the file is absent.
     * Preserves corrupted files untouched; returns ErrStore.* or AllocationFailed on failure. */
    public fun readProfiles(): Result<List<Profile>, McError> {
        val body = when (val r = readMigratedBody(StoreKind.Profiles, StoreKind.Profiles.fileName)) {
            is Result.Err -> return r
            is Result.Ok -> r.value ?: return Result.Ok(emptyList())
        }
        return Schemas.profilesFromJson(body, StoreKind.Profiles.fileName)
    }

    /** Atomically persists the complete profile list to profiles.klck.
     * Pre-commit errors leave previous profiles untouched; post-commit dirsync failure is UncertainDurability. */
    public fun writeProfiles(profiles: List<Profile>): Result<Unit, McError> {
        val body = when (val encoded = Schemas.profilesToJson(profiles, StoreKind.Profiles.fileName)) {
            is Result.Err -> return encoded
            is Result.Ok -> encoded.value
        }
        return writeDocument(StoreKind.Profiles, body, StoreKind.Profiles.fileName)
    }

    /** Reads and validates a single macro at macros/<id>.klck.
     * Rejects invalid IDs with ErrStore.Io and missing files with ErrStore.Io(path, "missing"). */
    public fun readMacro(id: String): Result<Macro, McError> {
        val path = macroPath(id) ?: return Result.Err(ErrStore.Io("macros/$id.klck", "invalid_id"))
        val body = when (val r = readMigratedBody(StoreKind.Macros, path)) {
            is Result.Err -> return r
            is Result.Ok -> r.value ?: return Result.Err(ErrStore.Io(path, "missing"))
        }
        val macro = when (val decoded = Schemas.macroFromJson(body, path)) {
            is Result.Err -> return decoded
            is Result.Ok -> decoded.value
        }
        if (macro.id != id) {
            return Result.Err(ErrStore.BadJson(path, 0))
        }
        return Result.Ok(macro)
    }

    /** Atomically persists macro to macros/<macro.id>.klck.
     * Creates macros/ directory if missing; preserves previous file on pre-commit failure. */
    public fun writeMacro(macro: Macro): Result<Unit, McError> {
        val path = macroPath(macro.id) ?: return Result.Err(ErrStore.Serialize("macros/${macro.id}.klck"))
        val body = when (val encoded = Schemas.macroToJson(macro, path)) {
            is Result.Err -> return encoded
            is Result.Ok -> encoded.value
        }
        return writeDocument(StoreKind.Macros, body, path)
    }

    /** Lists valid macro IDs stored under macros/ (excluding .tmp or invalid file names).
     * Pure sorted list; returns ErrStore.Io on directory listing failure. */
    public fun listMacroIds(): Result<List<String>, McError> {
        val entries = when (val listed = fs.listFiles(MACROS_DIR)) {
            is Result.Err -> return listed
            is Result.Ok -> listed.value
        }
        val ids = ArrayList<String>(entries.size)
        for (name in entries) {
            if (name.endsWith(KLCK_EXT)) {
                val id = name.substring(0, name.length - KLCK_EXT.length)
                if (identityPattern.matches(id)) {
                    ids.add(id)
                }
            }
        }
        ids.sort()
        return Result.Ok(Collections.unmodifiableList(ids))
    }

    /** Deletes macros/<id>.klck and any associated .tmp file if present.
     * Serialized with per-path lock; rejects unsafe IDs with ErrStore.Io. */
    public fun deleteMacro(id: String): Result<Unit, McError> {
        val path = macroPath(id) ?: return Result.Err(ErrStore.Io("macros/$id.klck", "invalid_id"))
        val lock = lockFor(path)
        lock.lock()
        return try {
            when (val r = fs.deleteIfExists("$path.tmp")) {
                is Result.Err -> r
                is Result.Ok -> fs.deleteIfExists(path)
            }
        } finally {
            lock.unlock()
        }
    }

    /** Reads and migrates settings.klck, returning default StoreSettings() when absent.
     * Preserves corrupted files untouched; returns ErrStore.* or AllocationFailed on failure. */
    public fun readSettings(): Result<StoreSettings, McError> {
        val body = when (val r = readMigratedBody(StoreKind.Settings, StoreKind.Settings.fileName)) {
            is Result.Err -> return r
            is Result.Ok -> r.value ?: return Result.Ok(StoreSettings())
        }
        return Schemas.settingsFromJson(body, StoreKind.Settings.fileName)
    }

    /** Atomically persists StoreSettings to settings.klck.
     * Pre-commit errors leave previous settings untouched; post-commit dirsync failure is UncertainDurability. */
    public fun writeSettings(settings: StoreSettings): Result<Unit, McError> {
        val body = when (val encoded = Schemas.settingsToJson(settings, StoreKind.Settings.fileName)) {
            is Result.Err -> return encoded
            is Result.Ok -> encoded.value
        }
        return writeDocument(StoreKind.Settings, body, StoreKind.Settings.fileName)
    }

    /** Reads and migrates cosmetics.klck, returning default CosmeticsState() when absent.
     * Preserves corrupted files untouched; returns ErrStore.* or AllocationFailed on failure. */
    public fun readCosmetics(): Result<CosmeticsState, McError> {
        val body = when (val r = readMigratedBody(StoreKind.Cosmetics, StoreKind.Cosmetics.fileName)) {
            is Result.Err -> return r
            is Result.Ok -> r.value ?: return Result.Ok(CosmeticsState())
        }
        return Schemas.cosmeticsFromJson(body, StoreKind.Cosmetics.fileName)
    }

    /** Atomically persists CosmeticsState to cosmetics.klck.
     * Pre-commit errors leave previous cosmetics untouched; post-commit dirsync failure is UncertainDurability. */
    public fun writeCosmetics(state: CosmeticsState): Result<Unit, McError> {
        val body = when (val encoded = Schemas.cosmeticsToJson(state, StoreKind.Cosmetics.fileName)) {
            is Result.Err -> return encoded
            is Result.Ok -> encoded.value
        }
        return writeDocument(StoreKind.Cosmetics, body, StoreKind.Cosmetics.fileName)
    }

    /** Encodes an ExportBundle into a self-contained KLCK1 frame for SAF export.
     * Pure bounded O(N); returns Serialize/Oversize/AllocationFailed, caller owns returned bytes. */
    public fun exportBundle(bundle: ExportBundle): Result<ByteArray, McError> {
        val body = when (val encoded = Schemas.bundleToJson(bundle, BUNDLE_FILE_NAME)) {
            is Result.Err -> return encoded
            is Result.Ok -> encoded.value
        }
        return StoreFile.encode(StoreKind.Profiles, body, StoreKind.Profiles.currentFormatVersion)
    }

    /** Parses and strictly validates an untrusted KLCK1 ExportBundle frame from SAF import.
     * Pure bounded O(N); returns BadMagic/TruncatedFrame/FutureVersion/Oversize/BadJson/DuplicateKey/AllocationFailed. */
    public fun importBundle(bytes: ByteArray, fileName: String = BUNDLE_FILE_NAME): Result<ExportBundle, McError> {
        val parsed = when (val r = StoreFile.parse(bytes, StoreKind.Profiles, fileName)) {
            is Result.Err -> return r
            is Result.Ok -> r.value
        }
        return Schemas.bundleFromJson(parsed.body, fileName)
    }

    private fun readMigratedBody(kind: StoreKind, relativePath: String): Result<JsonValue?, McError> {
        val doc = when (val read = readDocument(kind, relativePath)) {
            is Result.Err -> return read
            is Result.Ok -> read.value ?: return Result.Ok(null)
        }
        return migrations.migrate(kind, doc.formatVersion, doc.body, relativePath)
    }

    private fun cleanStrayTempIfIdle(relativePath: String) {
        val lock = lockFor(relativePath)
        if (lock.tryLock()) {
            try {
                fs.deleteIfExists("$relativePath.tmp")
            } finally {
                lock.unlock()
            }
        }
    }

    private fun lockFor(relativePath: String): ReentrantLock =
        pathLocks.computeIfAbsent(relativePath) { ReentrantLock() }

    private fun parentDirOf(relativePath: String): String {
        val slash = relativePath.lastIndexOf('/')
        return if (slash < 0) "" else relativePath.substring(0, slash)
    }

    private fun macroPath(id: String): String? =
        if (identityPattern.matches(id)) "$MACROS_DIR/$id$KLCK_EXT" else null

    public companion object {
        private const val MACROS_DIR = "macros"
        private const val KLCK_EXT = ".klck"
        private const val BUNDLE_FILE_NAME = "bundle.klck"
        private val identityPattern = Regex("[A-Za-z0-9_-]{1,64}")

        /** Constructs a Store after verifying migration table completeness.
         * Pure O(K + steps); returns Io/BadJson on incomplete migrations or AllocationFailed on OOM. */
        public fun create(
            fileSystem: StoreFileSystem,
            migrations: StoreMigrations = StoreMigrations.default(),
        ): Result<Store, McError> {
            when (val verification = migrations.verifyComplete()) {
                is Result.Err -> return verification
                is Result.Ok -> Unit
            }
            return Result.Ok(Store(fileSystem, migrations))
        }
    }
}
