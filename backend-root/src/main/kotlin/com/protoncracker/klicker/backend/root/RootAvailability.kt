package com.protoncracker.klicker.backend.root

import android.os.Build
import com.protoncracker.klicker.backend.BackendId
import com.protoncracker.klicker.model.ErrBackend
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import java.io.File

public object RootAvailability {
    public val SUPPORTED_ABIS: Array<String> = arrayOf("arm64-v8a", "armeabi-v7a")

    public val STANDARD_SU_PATHS: Array<String> = arrayOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/magisk/.core/bin/su",
        "/data/local/xbin/su",
        "/data/local/bin/su",
    )

    private val errUnsupportedAbi: Result<String, McError> =
        Result.Err(ErrBackend.Unavailable(BackendId.Root, "unsupported_abi"))
    private val errSuMissing: Result<String, McError> =
        Result.Err(ErrBackend.Unavailable(BackendId.Root, "su_not_found"))

    /** Returns true when supportedAbis contains at least one packaged native helper ABI.
     * Inputs: array of ABI strings (defaults to Build.SUPPORTED_ABIS).
     * Returns: true for arm64-v8a or armeabi-v7a; false otherwise.
     * Side effects/invariants: pure, never spawns processes or touches filesystem. */
    public fun isAbiSupported(supportedAbis: Array<String> = Build.SUPPORTED_ABIS): Boolean {
        for (abi in supportedAbis) {
            if (abi == "arm64-v8a" || abi == "armeabi-v7a") {
                return true
            }
        }
        return false
    }

    /** Locates an executable su binary on PATH or standard root binary locations.
     * Inputs: optional PATH string and candidate absolute paths.
     * Returns: first executable su absolute path, or null if none exists/is executable.
     * Side effects/invariants: read-only stat/access checks; NEVER invokes su. */
    public fun findSuBinary(
        pathEnv: String? = System.getenv("PATH"),
        standardPaths: Array<String> = STANDARD_SU_PATHS,
    ): String? {
        if (!pathEnv.isNullOrEmpty()) {
            val dirs = pathEnv.split(File.pathSeparatorChar)
            for (dir in dirs) {
                if (dir.isEmpty()) continue
                val candidate = File(dir, "su")
                if (isExecutableFile(candidate)) {
                    return candidate.absolutePath
                }
            }
        }
        for (path in standardPaths) {
            val candidate = File(path)
            if (isExecutableFile(candidate)) {
                return candidate.absolutePath
            }
        }
        return null
    }

    /** Checks ABI support and su binary existence without executing privileged commands.
     * Inputs: optional supportedAbis and pathEnv overrides for testing.
     * Returns: Result.Ok(suPath) when ready, or Unavailable(Root, reason).
     * Side effects/invariants: passive check only; never spawns su. */
    public fun check(
        supportedAbis: Array<String> = Build.SUPPORTED_ABIS,
        pathEnv: String? = System.getenv("PATH"),
    ): Result<String, McError> {
        if (!isAbiSupported(supportedAbis)) {
            return errUnsupportedAbi
        }
        val suPath = findSuBinary(pathEnv = pathEnv) ?: return errSuMissing
        return try {
            Result.Ok(suPath)
        } catch (_: OutOfMemoryError) {
            Result.Err(McError.AllocationFailed)
        }
    }

    /** Convenience boolean wrapper around check().
     * Inputs: none (reads Build.SUPPORTED_ABIS and PATH).
     * Returns: true if ABI is supported and executable su exists; false otherwise.
     * Side effects/invariants: passive check only; never spawns su. */
    public fun isRootAvailable(): Boolean = check() is Result.Ok

    private fun isExecutableFile(file: File): Boolean = try {
        file.exists() && file.isFile && file.canExecute()
    } catch (_: SecurityException) {
        false
    }
}
