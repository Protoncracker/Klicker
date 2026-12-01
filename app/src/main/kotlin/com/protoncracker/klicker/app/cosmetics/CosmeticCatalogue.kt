package com.protoncracker.klicker.app.cosmetics

import java.util.Collections

/** Presentation-only cosmetic axes; never gates clicker behavior or dispatch capabilities. */
public enum class CosmeticCategory {
    OverlaySkin,
    AccentPalette,
    IconPack,
    HudStyle,
}

/** Visual silhouette options for the floating overlay container. */
public enum class OverlaySkinShape {
    Pill,
    CompactOrb,
    DockedBar,
    MinimalRing,
    TacticalCrosshair,
    CornerTab,
}

/** Visual iconography treatments for overlay action controls. */
public enum class IconPackStyle {
    Geometric,
    Tactile,
    HighContrast,
    AccessibilityLarge,
}

/** Visual frame and elevation treatments for overlay HUD surfaces. */
public enum class HudFrameStyle {
    Flat,
    Outlined,
    Elevated,
    CompactHud,
}

/** Immutable decorative cosmetic entry containing presentation fields only. */
public data class CosmeticItem(
    public val id: String,
    public val category: CosmeticCategory,
    public val primaryColorArgb: Long,
    public val accentColorArgb: Long,
    public val shape: OverlaySkinShape? = null,
    public val iconPack: IconPackStyle? = null,
    public val hudStyle: HudFrameStyle? = null,
)

/** Resolved decorative theme composed across all four cosmetic axes. */
public data class ActiveCosmeticTheme(
    public val skin: CosmeticItem,
    public val palette: CosmeticItem,
    public val iconPack: CosmeticItem,
    public val hudStyle: CosmeticItem,
)

/** Curated, immutable catalogue of strictly visual-only cosmetic items. */
public object CosmeticCatalogue {
    public const val DEFAULT_SKIN_ID: String = "skin_pill"
    public const val DEFAULT_PALETTE_ID: String = "palette_cobalt"
    public const val DEFAULT_ICON_PACK_ID: String = "icon_geometric"
    public const val DEFAULT_HUD_STYLE_ID: String = "hud_flat"

    public val defaultIds: Set<String> = Collections.unmodifiableSet(
        linkedSetOf(
            DEFAULT_SKIN_ID,
            DEFAULT_PALETTE_ID,
            DEFAULT_ICON_PACK_ID,
            DEFAULT_HUD_STYLE_ID,
        ),
    )

    public val items: List<CosmeticItem> = Collections.unmodifiableList(
        listOf(
            // Overlay Skins (6 shapes, 0xFA = 98% opacity)
            CosmeticItem(
                id = DEFAULT_SKIN_ID,
                category = CosmeticCategory.OverlaySkin,
                primaryColorArgb = 0xFA161B26L,
                accentColorArgb = 0xFF3B82F6L,
                shape = OverlaySkinShape.Pill,
            ),
            CosmeticItem(
                id = "skin_compact_orb",
                category = CosmeticCategory.OverlaySkin,
                primaryColorArgb = 0xFA141A24L,
                accentColorArgb = 0xFF38BDF8L,
                shape = OverlaySkinShape.CompactOrb,
            ),
            CosmeticItem(
                id = "skin_docked_bar",
                category = CosmeticCategory.OverlaySkin,
                primaryColorArgb = 0xFA111827L,
                accentColorArgb = 0xFF60A5FAL,
                shape = OverlaySkinShape.DockedBar,
            ),
            CosmeticItem(
                id = "skin_minimal_ring",
                category = CosmeticCategory.OverlaySkin,
                primaryColorArgb = 0xFA0F172AL,
                accentColorArgb = 0xFF22D3EEL,
                shape = OverlaySkinShape.MinimalRing,
            ),
            CosmeticItem(
                id = "skin_tactical_crosshair",
                category = CosmeticCategory.OverlaySkin,
                primaryColorArgb = 0xFA18181BL,
                accentColorArgb = 0xFFF59E0BL,
                shape = OverlaySkinShape.TacticalCrosshair,
            ),
            CosmeticItem(
                id = "skin_corner_tab",
                category = CosmeticCategory.OverlaySkin,
                primaryColorArgb = 0xFA1E293BL,
                accentColorArgb = 0xFF818CF8L,
                shape = OverlaySkinShape.CornerTab,
            ),

            // Accent Palettes (8 distinct curated palettes, 0xFA = 98% overlay surface)
            CosmeticItem(
                id = DEFAULT_PALETTE_ID,
                category = CosmeticCategory.AccentPalette,
                primaryColorArgb = 0xFA0D1118L,
                accentColorArgb = 0xFF5EA8FFL,
            ),
            CosmeticItem(
                id = "palette_emerald",
                category = CosmeticCategory.AccentPalette,
                primaryColorArgb = 0xFA0D1118L,
                accentColorArgb = 0xFF34D399L,
            ),
            CosmeticItem(
                id = "palette_amber",
                category = CosmeticCategory.AccentPalette,
                primaryColorArgb = 0xFA0D1118L,
                accentColorArgb = 0xFFFBBF24L,
            ),
            CosmeticItem(
                id = "palette_crimson",
                category = CosmeticCategory.AccentPalette,
                primaryColorArgb = 0xFA0D1118L,
                accentColorArgb = 0xFFFF7EB6L,
            ),
            CosmeticItem(
                id = "palette_violet",
                category = CosmeticCategory.AccentPalette,
                primaryColorArgb = 0xFA0D1118L,
                accentColorArgb = 0xFFBFA2F7L,
            ),
            CosmeticItem(
                id = "palette_cyan",
                category = CosmeticCategory.AccentPalette,
                primaryColorArgb = 0xFA0D1118L,
                accentColorArgb = 0xFF38D4E8L,
            ),
            CosmeticItem(
                id = "palette_forge_industrial",
                category = CosmeticCategory.AccentPalette,
                primaryColorArgb = 0xFA19191DL,
                accentColorArgb = 0xFFFF7E3DL,
            ),
            CosmeticItem(
                id = "palette_phosphor_scope",
                category = CosmeticCategory.AccentPalette,
                primaryColorArgb = 0xFA0E1B16L,
                accentColorArgb = 0xFF2EE6B8L,
            ),

            // Icon Packs (4 styles)
            CosmeticItem(
                id = DEFAULT_ICON_PACK_ID,
                category = CosmeticCategory.IconPack,
                primaryColorArgb = 0xFF1E293BL,
                accentColorArgb = 0xFFE2E8F0L,
                iconPack = IconPackStyle.Geometric,
            ),
            CosmeticItem(
                id = "icon_tactile",
                category = CosmeticCategory.IconPack,
                primaryColorArgb = 0xFF27272AL,
                accentColorArgb = 0xFFF4F4F5L,
                iconPack = IconPackStyle.Tactile,
            ),
            CosmeticItem(
                id = "icon_high_contrast",
                category = CosmeticCategory.IconPack,
                primaryColorArgb = 0xFF000000L,
                accentColorArgb = 0xFFFFFFFFL,
                iconPack = IconPackStyle.HighContrast,
            ),
            CosmeticItem(
                id = "icon_accessibility_large",
                category = CosmeticCategory.IconPack,
                primaryColorArgb = 0xFF0F172AL,
                accentColorArgb = 0xFFFACC15L,
                iconPack = IconPackStyle.AccessibilityLarge,
            ),

            // HUD Styles (4 frame treatments, 0xFA = 98% opacity)
            CosmeticItem(
                id = DEFAULT_HUD_STYLE_ID,
                category = CosmeticCategory.HudStyle,
                primaryColorArgb = 0xFA161B26L,
                accentColorArgb = 0xFF334155L,
                hudStyle = HudFrameStyle.Flat,
            ),
            CosmeticItem(
                id = "hud_outlined",
                category = CosmeticCategory.HudStyle,
                primaryColorArgb = 0xFA0F172AL,
                accentColorArgb = 0xFF64748BL,
                hudStyle = HudFrameStyle.Outlined,
            ),
            CosmeticItem(
                id = "hud_elevated",
                category = CosmeticCategory.HudStyle,
                primaryColorArgb = 0xFA1E293BL,
                accentColorArgb = 0xFF475569L,
                hudStyle = HudFrameStyle.Elevated,
            ),
            CosmeticItem(
                id = "hud_compact",
                category = CosmeticCategory.HudStyle,
                primaryColorArgb = 0xFA0B0F19L,
                accentColorArgb = 0xFF1E293BL,
                hudStyle = HudFrameStyle.CompactHud,
            ),
        ),
    )

    private val itemsById: Map<String, CosmeticItem> = items.associateBy { it.id }

    /**
     * Looks up a cosmetic entry by its stable identifier.
     *
     * Inputs: [id] string identifier.
     * Returns: matching [CosmeticItem], or `null` when absent.
     * Errors: none.
     * Side effects: none.
     * Invariants: pure O(1) lookup over an immutable catalogue map.
     * Ownership/lifetime: returned item is immutable and catalogue-owned.
     */
    public fun findById(id: String): CosmeticItem? = itemsById[id]

    /**
     * Lists all catalogue items belonging to [category] in canonical display order.
     *
     * Inputs: [category] axis selector.
     * Returns: unmodifiable list of matching [CosmeticItem] entries.
     * Errors: none.
     * Side effects: none.
     * Invariants: returned items all match [category].
     * Ownership/lifetime: caller receives an immutable list snapshot.
     */
    public fun itemsForCategory(category: CosmeticCategory): List<CosmeticItem> {
        val result = ArrayList<CosmeticItem>()
        for (item in items) {
            if (item.category == category) {
                result.add(item)
            }
        }
        return Collections.unmodifiableList(result)
    }

    /**
     * Checks whether [id] is one of the built-in default cosmetics unlocked from first install.
     *
     * Inputs: [id] string identifier.
     * Returns: `true` if [id] is a default axis item, `false` otherwise.
     * Errors: none.
     * Side effects: none.
     * Invariants: pure O(1) set lookup.
     * Ownership/lifetime: stateless.
     */
    public fun isDefaultId(id: String): Boolean = id in defaultIds

    /**
     * Returns the baseline [ActiveCosmeticTheme] composed of the four default axis items.
     *
     * Inputs: none.
     * Returns: immutable [ActiveCosmeticTheme] with valid items for all four axes.
     * Errors: none.
     * Side effects: none.
     * Invariants: all four default IDs exist in [items].
     * Ownership/lifetime: returned value is immutable.
     */
    public fun defaultTheme(): ActiveCosmeticTheme = ActiveCosmeticTheme(
        skin = itemsById.getValue(DEFAULT_SKIN_ID),
        palette = itemsById.getValue(DEFAULT_PALETTE_ID),
        iconPack = itemsById.getValue(DEFAULT_ICON_PACK_ID),
        hudStyle = itemsById.getValue(DEFAULT_HUD_STYLE_ID),
    )
}
