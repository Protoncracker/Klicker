package com.protoncracker.klicker.store

import com.protoncracker.klicker.model.ErrStore
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import java.util.Collections
import java.util.EnumMap
import java.util.HashMap

/** Dispatch key identifying a single forward migration step from fromVersion to fromVersion + 1. */
public data class MigrationKey(public val kind: StoreKind, public val fromVersion: Int)

/** Pure JSON-to-JSON transform from version N to version N + 1. */
public fun interface StoreMigrationStep {
    /** Transforms a parsed body to the next schema version.
     * Pure bounded O(N); returns typed McError on invalid shape, never mutates input. */
    public fun migrate(body: JsonValue, fileName: String): Result<JsonValue, McError>
}

/** Immutable O(1) migration table keyed on (StoreKind, fromVersion). */
public class StoreMigrations private constructor(
    private val steps: Map<MigrationKey, StoreMigrationStep>,
    private val targetVersions: Map<StoreKind, Int>,
) {
    /** Returns the configured target schema version for kind.
     * Pure O(1), no side effects or allocations. */
    public fun targetVersionFor(kind: StoreKind): Int =
        targetVersions[kind] ?: kind.currentFormatVersion

    /** Verifies every StoreKind has an unbroken chain 1 until targetVersionFor(kind).
     * Pure O(sum(targetVersions)); returns Io or BadJson on gap/invalid version, AllocationFailed on OOM. */
    public fun verifyComplete(): Result<Unit, McError> = try {
        for (kind in StoreKind.entries) {
            val target = targetVersionFor(kind)
            if (target <= 0) {
                return Result.Err(ErrStore.BadJson(kind.fileName, 5))
            }
            for (version in 1 until target) {
                if (!steps.containsKey(MigrationKey(kind, version))) {
                    return Result.Err(ErrStore.Io(kind.fileName, "missing_migration_v$version"))
                }
            }
        }
        Result.Ok(Unit)
    } catch (_: OutOfMemoryError) {
        allocationFailure
    }

    /** Applies sequential forward migrations from fromVersion to targetVersionFor(kind).
     * Refuses zero/negative versions (BadJson) and versions above target (FutureVersion, never downgrades).
     * O(steps * stepCost); caller owns immutable output and excludes concurrent mutation. */
    public fun migrate(
        kind: StoreKind,
        fromVersion: Int,
        body: JsonValue,
        fileName: String = kind.fileName,
    ): Result<JsonValue, McError> = try {
        val target = targetVersionFor(kind)
        if (fromVersion <= 0) {
            Result.Err(ErrStore.BadJson(fileName, 5))
        } else if (fromVersion > target) {
            Result.Err(ErrStore.FutureVersion(fileName, fromVersion))
        } else if (fromVersion == target) {
            Result.Ok(body)
        } else {
            var current = body
            for (version in fromVersion until target) {
                val step = steps[MigrationKey(kind, version)]
                    ?: return Result.Err(ErrStore.Io(fileName, "missing_migration_v$version"))
                when (val next = step.migrate(current, fileName)) {
                    is Result.Err -> return next
                    is Result.Ok -> current = next.value
                }
            }
            Result.Ok(current)
        }
    } catch (_: OutOfMemoryError) {
        allocationFailure
    }

    public companion object {
        private val allocationFailure: Result<Nothing, McError> = Result.Err(McError.AllocationFailed)

        /** Builds the default migration table matching each StoreKind's currentFormatVersion.
         * Pure O(K) over StoreKind.entries; caller owns immutable table. */
        public fun default(): StoreMigrations {
            val targets = EnumMap<StoreKind, Int>(StoreKind::class.java)
            for (kind in StoreKind.entries) {
                targets[kind] = kind.currentFormatVersion
            }
            return StoreMigrations(emptyMap(), Collections.unmodifiableMap(targets))
        }

        /** Validates and snapshots a migration table, rejecting any gap in 1 until targetVersion.
         * Pure O(K + steps); returns Io/BadJson on gap/invalid version, AllocationFailed on OOM.
         * Caller must not mutate supplied maps during this call; snapshots are retained immutably. */
        public fun create(
            steps: Map<MigrationKey, StoreMigrationStep>,
            targetVersions: Map<StoreKind, Int>,
        ): Result<StoreMigrations, McError> = try {
            val copiedSteps = HashMap<MigrationKey, StoreMigrationStep>(steps.size)
            for ((key, step) in steps) {
                if (key.fromVersion <= 0) {
                    return Result.Err(ErrStore.BadJson(key.kind.fileName, 5))
                }
                copiedSteps[key] = step
            }
            val copiedTargets = EnumMap<StoreKind, Int>(StoreKind::class.java)
            for (kind in StoreKind.entries) {
                copiedTargets[kind] = targetVersions[kind] ?: kind.currentFormatVersion
            }
            val instance = StoreMigrations(
                Collections.unmodifiableMap(copiedSteps),
                Collections.unmodifiableMap(copiedTargets),
            )
            when (val verification = instance.verifyComplete()) {
                is Result.Err -> verification
                is Result.Ok -> Result.Ok(instance)
            }
        } catch (_: OutOfMemoryError) {
            allocationFailure
        }
    }
}
