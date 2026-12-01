package com.protoncracker.klicker.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.cosmetics.ActiveCosmeticTheme
import com.protoncracker.klicker.app.cosmetics.CosmeticCatalogue
import com.protoncracker.klicker.app.cosmetics.CosmeticCategory
import com.protoncracker.klicker.app.cosmetics.CosmeticItem
import com.protoncracker.klicker.app.cosmetics.HudFrameStyle
import com.protoncracker.klicker.app.cosmetics.OverlaySkinShape
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.store.CosmeticsState

private val categoryTitleResIds: IntArray = intArrayOf(
    R.string.cosmetics_cat_skins,
    R.string.cosmetics_cat_palettes,
    R.string.cosmetics_cat_icons,
    R.string.cosmetics_cat_hud,
)

private val cosmeticTitleResIds: Map<String, Int> = mapOf(
    // Overlay Skins (6)
    "skin_pill" to R.string.cosmetic_skin_pill,
    "skin_compact_orb" to R.string.cosmetic_skin_compact_orb,
    "skin_docked_bar" to R.string.cosmetic_skin_docked_bar,
    "skin_minimal_ring" to R.string.cosmetic_skin_minimal_ring,
    "skin_tactical_crosshair" to R.string.cosmetic_skin_tactical_crosshair,
    "skin_corner_tab" to R.string.cosmetic_skin_corner_tab,
    // Accent Palettes (8)
    "palette_cobalt" to R.string.cosmetic_palette_cobalt,
    "palette_emerald" to R.string.cosmetic_palette_emerald,
    "palette_amber" to R.string.cosmetic_palette_amber,
    "palette_crimson" to R.string.cosmetic_palette_crimson,
    "palette_violet" to R.string.cosmetic_palette_violet,
    "palette_cyan" to R.string.cosmetic_palette_cyan,
    "palette_forge_industrial" to R.string.cosmetic_palette_forge_industrial,
    "palette_phosphor_scope" to R.string.cosmetic_palette_phosphor_scope,
    // Icon Packs (4)
    "icon_geometric" to R.string.cosmetic_icons_geometric,
    "icon_tactile" to R.string.cosmetic_icons_tactile,
    "icon_high_contrast" to R.string.cosmetic_icons_high_contrast,
    "icon_accessibility_large" to R.string.cosmetic_icons_accessibility_large,
    // HUD Styles (4)
    "hud_flat" to R.string.cosmetic_hud_flat,
    "hud_outlined" to R.string.cosmetic_hud_outlined,
    "hud_elevated" to R.string.cosmetic_hud_elevated,
    "hud_compact" to R.string.cosmetic_hud_compact,
)

/** Strictly visual-only cosmetic catalogue screen; zero functional settings reachable. */
@Composable
public fun CosmeticsScreen(
    wiring: Wiring,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val colors = KlickerThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val cosmetics = wiring.cosmetics
    val state by cosmetics.stateFlow.collectAsState()
    val activeTheme by cosmetics.activeThemeFlow.collectAsState()
    var feedbackError by remember { mutableStateOf<McError?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        SectionCard {
            SectionHeader(
                title = stringResource(R.string.cosmetics_title),
                subtitle = stringResource(R.string.cosmetics_visual_only_notice),
            )
            if (feedbackError != null) {
                Text(
                    text = mcErrorText(feedbackError!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }
        }

        CosmeticCategory.entries.forEach { category ->
            val items = CosmeticCatalogue.itemsForCategory(category)
            val catTitle = stringResource(categoryTitleResIds[category.ordinal])

            SectionCard {
                SectionHeader(title = catTitle)

                items.forEach { item ->
                    val unlocked = cosmetics.isUnlocked(item.id)
                    val selected = isItemSelected(state, activeTheme, item)
                    val titleResId = cosmeticTitleResIds[item.id]
                    val itemLabel = if (titleResId != null) {
                        stringResource(titleResId)
                    } else {
                        item.id
                    }

                    val primaryColor = Color(item.primaryColorArgb)
                    val accentColor = Color(item.accentColorArgb)
                    val swatchCd = stringResource(R.string.cd_color_swatch)

                    Surface(
                        shape = Dimens.ShapeSm,
                        border = BorderStroke(
                            width = Dimens.StrokeThin,
                            color = if (selected) scheme.primary else scheme.outlineVariant,
                        ),
                        color = if (selected) scheme.primaryContainer else scheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(Dimens.SpaceSm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
                        ) {
                            MiniHudSwatchChip(
                                item = item,
                                primaryColor = primaryColor,
                                accentColor = accentColor,
                                contentDescription = swatchCd,
                            )

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = Dimens.SpaceXs),
                                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
                            ) {
                                Text(
                                    text = itemLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
                                )
                                if (unlocked && !selected) {
                                    Text(
                                        text = stringResource(R.string.cosmetics_unlocked),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.ready,
                                    )
                                }
                            }

                            if (selected) {
                                StatusBadge(
                                    label = stringResource(R.string.cosmetics_selected),
                                    containerColor = scheme.primary,
                                    contentColor = scheme.onPrimary,
                                    iconKind = KlickerIconKind.Check,
                                )
                            } else if (unlocked) {
                                KlickerSecondaryButton(
                                    onClick = {
                                        feedbackError = null
                                        val res = cosmetics.select(item.id)
                                        if (res is Result.Err) feedbackError = res.error
                                    },
                                ) {
                                    Text(text = stringResource(R.string.cosmetics_select_btn))
                                }
                            } else {
                                KlickerPrimaryButton(
                                    onClick = {
                                        feedbackError = null
                                        cosmetics.unlock(item.id) { unlockRes ->
                                            when (unlockRes) {
                                                is Result.Ok -> {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    val selRes = cosmetics.select(item.id)
                                                    if (selRes is Result.Err) feedbackError = selRes.error
                                                }
                                                is Result.Err -> feedbackError = unlockRes.error
                                            }
                                        }
                                    },
                                    hapticType = HapticFeedbackType.TextHandleMove,
                                ) {
                                    Text(
                                        text = stringResource(R.string.cosmetics_unlock_free),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniHudSwatchChip(
    item: CosmeticItem,
    primaryColor: Color,
    accentColor: Color,
    contentDescription: String,
) {
    Box(
        modifier = Modifier
            .size(width = 40.dp, height = 28.dp)
            .clip(Dimens.ShapeXs)
            .background(primaryColor)
            .border(Dimens.StrokeThin, accentColor, Dimens.ShapeXs)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        when {
            item.shape == OverlaySkinShape.CompactOrb || item.shape == OverlaySkinShape.MinimalRing -> {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .border(Dimens.StrokeThin, accentColor, CircleShape)
                        .padding(Dimens.SpaceXxs)
                        .background(accentColor, CircleShape),
                )
            }
            item.shape == OverlaySkinShape.TacticalCrosshair -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
                ) {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .background(accentColor, CircleShape),
                    )
                    Box(
                        modifier = Modifier
                            .size(width = 12.dp, height = 4.dp)
                            .background(accentColor, Dimens.ShapeXs),
                    )
                }
            }
            item.shape == OverlaySkinShape.DockedBar ||
                item.shape == OverlaySkinShape.CornerTab ||
                item.hudStyle == HudFrameStyle.CompactHud -> {
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(4.dp)
                        .background(accentColor, Dimens.ShapeXs),
                )
            }
            else -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXxs),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(accentColor, CircleShape),
                    )
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .height(4.dp)
                            .background(accentColor.copy(alpha = 0.72f), Dimens.ShapeXs),
                    )
                }
            }
        }
    }
}

private fun isItemSelected(
    state: CosmeticsState,
    activeTheme: ActiveCosmeticTheme,
    item: CosmeticItem,
): Boolean = when (item.category) {
    CosmeticCategory.OverlaySkin -> (state.selectedSkinId ?: activeTheme.skin.id) == item.id
    CosmeticCategory.AccentPalette -> (state.selectedPaletteId ?: activeTheme.palette.id) == item.id
    CosmeticCategory.IconPack -> (state.selectedIconPackId ?: activeTheme.iconPack.id) == item.id
    CosmeticCategory.HudStyle -> (state.selectedHudStyleId ?: activeTheme.hudStyle.id) == item.id
}
