package com.protoncracker.klicker.app.cosmetics

import com.protoncracker.klicker.model.ConfigField
import com.protoncracker.klicker.model.ErrConfig
import com.protoncracker.klicker.model.ErrPermission
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.store.CosmeticsState
import com.protoncracker.klicker.store.Store
import java.util.Collections
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Coordinates visual-only cosmetic selections backed by [Store]. Every catalogue item is free. */
public class Cosmetics(
    private val store: Store,
) {
    private val lock = Any()
    private val _stateFlow: MutableStateFlow<CosmeticsState>
    private val _activeThemeFlow: MutableStateFlow<ActiveCosmeticTheme>

    /** Observable persisted cosmetic unlock and selection state. */
    public val stateFlow: StateFlow<CosmeticsState>

    /** Observable resolved four-axis visual theme derived from [stateFlow]. */
    public val activeThemeFlow: StateFlow<ActiveCosmeticTheme>

    init {
        val initial = when (val read = store.readCosmetics()) {
            is Result.Ok -> read.value
            is Result.Err -> CosmeticsState()
        }
        _stateFlow = MutableStateFlow(initial)
        _activeThemeFlow = MutableStateFlow(resolveTheme(initial))
        stateFlow = _stateFlow.asStateFlow()
        activeThemeFlow = _activeThemeFlow.asStateFlow()
    }

    /**
     * Checks whether cosmetic item [id] is currently available for selection.
     *
     * Inputs: [id] cosmetic identifier.
     * Returns: `true` if [id] exists in [CosmeticCatalogue] (every item is free).
     * Errors: none.
     * Side effects: none.
     * Invariants: unknown IDs always return `false`; never gates functional features.
     * Ownership/lifetime: stateless read against immutable state snapshot.
     */
    public fun isUnlocked(id: String): Boolean {
        return CosmeticCatalogue.findById(id) != null
    }

    /**
     * Records cosmetic item [id] as unlocked. Every item is free, so this never asks for anything.
     *
     * Inputs:
     * - [id]: target cosmetic identifier from [CosmeticCatalogue].
     * - [callback]: completion receiver invoked with `Result.Ok(Unit)` or `Result.Err(McError)`.
     * Returns: nothing synchronously; delivers outcome via [callback].
     * Errors:
     * - [ErrConfig.OutOfBounds] when [id] is not in [CosmeticCatalogue].
     * - [ErrStore] when persisting the unlocked state fails.
     * Side effects: persists the unlock.
     * Invariants: [callback] is invoked exactly once per call.
     */
    public fun unlock(
        id: String,
        callback: (Result<Unit, McError>) -> Unit,
    ) {
        if (CosmeticCatalogue.findById(id) == null) {
            callback(unknownItemError())
            return
        }
        if (CosmeticCatalogue.isDefaultId(id)) {
            callback(Result.Ok(Unit))
            return
        }
        callback(persistUnlock(id, GRANT_SOURCE_FREE))
    }

    /**
     * Selects an unlocked cosmetic item [id] for its category and persists the updated state.
     *
     * Inputs: [id] cosmetic identifier.
     * Returns: `Result.Ok(Unit)` on persistence success, or `Result.Err(McError)` on failure.
     * Errors:
     * - [ErrConfig.OutOfBounds] when [id] is unknown.
     * - [ErrPermission.Denied] when [id] is locked.
     * - [ErrStore] when [Store.writeCosmetics] fails.
     * Side effects: updates [stateFlow], [activeThemeFlow], and `cosmetics.klck` on commit.
     * Invariants: failed store writes leave in-memory state unchanged.
     * Ownership/lifetime: immutable state snapshots only.
     */
    public fun select(id: String): Result<Unit, McError> {
        val item = CosmeticCatalogue.findById(id) ?: return unknownItemError()
        synchronized(lock) {
            if (!isUnlocked(id)) {
                return Result.Err(ErrPermission.Denied(ERR_COSMETIC_LOCKED))
            }
            val current = _stateFlow.value
            val updated = when (item.category) {
                CosmeticCategory.OverlaySkin -> current.copy(selectedSkinId = item.id)
                CosmeticCategory.AccentPalette -> current.copy(selectedPaletteId = item.id)
                CosmeticCategory.IconPack -> current.copy(selectedIconPackId = item.id)
                CosmeticCategory.HudStyle -> current.copy(selectedHudStyleId = item.id)
            }
            return commitState(updated)
        }
    }

    /**
     * Reloads cosmetic unlock and selection state from [Store] and refreshes flows.
     *
     * Inputs: none.
     * Returns: `Result.Ok(Unit)` on read success, or `Result.Err(McError)` when storage is corrupt or unreadable.
     * Errors: [ErrStore] or [McError.AllocationFailed] propagated from [Store.readCosmetics].
     * Side effects: updates [stateFlow] and [activeThemeFlow] on success.
     * Invariants: unknown or locked selected IDs in persisted data safely fall back to defaults in [activeThemeFlow].
     * Ownership/lifetime: immutable snapshots only.
     */
    public fun reload(): Result<Unit, McError> {
        synchronized(lock) {
            val loaded = when (val read = store.readCosmetics()) {
                is Result.Err -> return read
                is Result.Ok -> read.value
            }
            _stateFlow.value = loaded
            _activeThemeFlow.value = resolveTheme(loaded)
            return Result.Ok(Unit)
        }
    }

    private fun persistUnlock(id: String, grantSource: String): Result<Unit, McError> {
        synchronized(lock) {
            val current = _stateFlow.value
            if (id in current.unlockedIds) {
                return Result.Ok(Unit)
            }
            val nextIds = LinkedHashSet<String>(current.unlockedIds.size + 1)
            nextIds.addAll(current.unlockedIds)
            nextIds.add(id)
            val nextSources = LinkedHashMap<String, String>(current.grantSources.size + 1)
            nextSources.putAll(current.grantSources)
            nextSources[id] = grantSource
            val updated = current.copy(
                unlockedIds = Collections.unmodifiableSet(nextIds),
                grantSources = Collections.unmodifiableMap(nextSources),
            )
            return commitState(updated)
        }
    }

    private fun commitState(updated: CosmeticsState): Result<Unit, McError> {
        when (val written = store.writeCosmetics(updated)) {
            is Result.Err -> return written
            is Result.Ok -> Unit
        }
        _stateFlow.value = updated
        _activeThemeFlow.value = resolveTheme(updated)
        return Result.Ok(Unit)
    }

    private fun resolveTheme(state: CosmeticsState): ActiveCosmeticTheme {
        val defaults = CosmeticCatalogue.defaultTheme()
        return ActiveCosmeticTheme(
            skin = resolveAxisItem(
                id = state.selectedSkinId,
                expectedCategory = CosmeticCategory.OverlaySkin,
                fallback = defaults.skin,
            ),
            palette = resolveAxisItem(
                id = state.selectedPaletteId,
                expectedCategory = CosmeticCategory.AccentPalette,
                fallback = defaults.palette,
            ),
            iconPack = resolveAxisItem(
                id = state.selectedIconPackId,
                expectedCategory = CosmeticCategory.IconPack,
                fallback = defaults.iconPack,
            ),
            hudStyle = resolveAxisItem(
                id = state.selectedHudStyleId,
                expectedCategory = CosmeticCategory.HudStyle,
                fallback = defaults.hudStyle,
            ),
        )
    }

    private fun resolveAxisItem(
        id: String?,
        expectedCategory: CosmeticCategory,
        fallback: CosmeticItem,
    ): CosmeticItem {
        if (id == null) return fallback
        val item = CosmeticCatalogue.findById(id) ?: return fallback
        if (item.category != expectedCategory) return fallback
        return item
    }

    private fun unknownItemError(): Result<Nothing, McError> =
        Result.Err(ErrConfig.OutOfBounds(ConfigField.Profile, -1L, CosmeticCatalogue.items.size.toLong()))

    private companion object {
        private const val GRANT_SOURCE_FREE = "foss"
        private const val ERR_COSMETIC_LOCKED = "cosmetic_locked"
    }
}
