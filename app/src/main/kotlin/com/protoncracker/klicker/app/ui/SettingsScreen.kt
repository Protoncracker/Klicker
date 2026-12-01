package com.protoncracker.klicker.app.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.protoncracker.klicker.R
import com.protoncracker.klicker.app.Wiring
import com.protoncracker.klicker.app.locale.SupportedLocale
import com.protoncracker.klicker.app.ui.theme.KlickerTelemetryStyles
import com.protoncracker.klicker.app.ui.theme.KlickerThemeTokens
import com.protoncracker.klicker.app.ui.theme.ThemeMode
import com.protoncracker.klicker.app.ui.theme.Dimens
import com.protoncracker.klicker.model.McError
import com.protoncracker.klicker.model.Result
import com.protoncracker.klicker.store.StoreSettings
import kotlin.math.roundToInt

private val localeTitleResIds: IntArray = intArrayOf(
    R.string.settings_locale_system,
    R.string.settings_locale_en,
    R.string.settings_locale_pt_br,
    R.string.settings_locale_es,
)

private val themeModeLabelResIds: IntArray = intArrayOf(
    R.string.theme_mode_system,
    R.string.theme_mode_dark,
    R.string.theme_mode_dim,
    R.string.theme_mode_light,
)

private val themeModeDescResIds: IntArray = intArrayOf(
    R.string.theme_mode_system_desc,
    R.string.theme_mode_dark_desc,
    R.string.theme_mode_dim_desc,
    R.string.theme_mode_light_desc,
)

/** Application settings for theme mode, language, overlay lifecycle/position, boot readiness, and feedback cues. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
public fun SettingsScreen(
    wiring: Wiring,
    settings: StoreSettings,
    overlayShowing: Boolean,
    visualCueEnabled: Boolean,
    hapticCueEnabled: Boolean,
    onVisualCueChanged: (Boolean) -> Unit,
    onHapticCueChanged: (Boolean) -> Unit,
    onOpenHumanizer: () -> Unit,
    modifier: Modifier = Modifier,
    themeMode: ThemeMode = ThemeMode.System,
    onThemeModeChange: (ThemeMode) -> Unit = {},
    panicKeys: PanicKeysConfig = PanicKeysConfig(),
    onPanicKeysChanged: (PanicKeysConfig) -> Unit = {},
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val colors = KlickerThemeTokens.colors
    val scheme = MaterialTheme.colorScheme
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val singleColumnGrid = config.screenWidthDp <= 380 && density.fontScale >= 1.15f
    val currentLocaleTag by wiring.localeController.currentTagFlow.collectAsState()
    var settingsError by remember { mutableStateOf<McError?>(null) }
    var showResetOverlayConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(Dimens.SpaceSm),
        verticalArrangement = Arrangement.spacedBy(Dimens.SpaceSm),
    ) {
        if (settingsError != null) {
            SectionCard {
                Text(
                    text = mcErrorText(settingsError!!),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger,
                )
            }
        }

        // 4-Mode Theme Selector (System / Dark / Dim / Light)
        SectionCard {
            SectionHeader(
                title = stringResource(R.string.settings_theme_title),
                subtitle = stringResource(themeModeDescResIds[themeMode.ordinal]),
            )
            val modes = ThemeMode.entries
            if (singleColumnGrid) {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs)) {
                    modes.forEach { mode ->
                        ThemeModeTile(
                            mode = mode,
                            selected = themeMode == mode,
                            onSelect = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onThemeModeChange(mode)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs)) {
                    modes.chunked(2).forEach { rowModes ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                        ) {
                            rowModes.forEach { mode ->
                                ThemeModeTile(
                                    mode = mode,
                                    selected = themeMode == mode,
                                    onSelect = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onThemeModeChange(mode)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Locale override
        SectionCard {
            SectionHeader(title = stringResource(R.string.settings_locale_title))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            ) {
                SupportedLocale.entries.forEach { loc ->
                    val selected = currentLocaleTag == loc.tag
                    FilterChip(
                        selected = selected,
                        shape = Dimens.ShapeSm,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            settingsError = null
                            val res = wiring.updateSettings(settings.copy(localeOverride = loc.tag))
                            if (res is Result.Err) {
                                settingsError = res.error
                            } else if (Build.VERSION.SDK_INT < 33) {
                                context.findActivity()?.recreate()
                            }
                        },
                        label = { Text(text = stringResource(localeTitleResIds[loc.ordinal])) },
                        modifier = Modifier.defaultMinSize(minHeight = Dimens.MinTouchTarget),
                    )
                }
            }
        }

        // Floating Overlay controls & position reset
        SectionCard {
            SectionHeader(title = stringResource(R.string.settings_overlay_title))
            Text(
                text = stringResource(
                    R.string.settings_overlay_pos_fmt,
                    settings.overlayX,
                    settings.overlayY,
                ),
                style = KlickerTelemetryStyles.readout,
                color = scheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
                verticalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
            ) {
                KlickerPrimaryButton(
                    onClick = {
                        settingsError = null
                        val res = if (overlayShowing) {
                            wiring.overlayController.hide()
                        } else {
                            wiring.overlayController.show()
                        }
                        if (res is Result.Err) settingsError = res.error
                    },
                    hapticType = HapticFeedbackType.TextHandleMove,
                ) {
                    Text(
                        text = stringResource(
                            if (overlayShowing) R.string.settings_overlay_hide else R.string.settings_overlay_show,
                        ),
                    )
                }
                KlickerSecondaryButton(
                    onClick = { showResetOverlayConfirm = true },
                ) {
                    Text(text = stringResource(R.string.settings_overlay_reset_position))
                }
            }
        }

        // Hardware Panic Stop Keys (at least one key must stay enabled)
        SectionCard {
            SectionHeader(
                title = stringResource(R.string.settings_panic_keys_title),
                subtitle = stringResource(R.string.settings_panic_keys_subtitle),
            )
            val onlyOneActive = panicKeys.enabledCount <= 1
            SwitchRow(
                title = stringResource(R.string.settings_panic_key_power),
                checked = panicKeys.powerScreenOff,
                enabled = !(panicKeys.powerScreenOff && onlyOneActive),
                onCheckedChange = { checked ->
                    val next = panicKeys.copy(powerScreenOff = checked)
                    if (next.hasAny) onPanicKeysChanged(next)
                },
            )
            SwitchRow(
                title = stringResource(R.string.settings_panic_key_vol_up),
                checked = panicKeys.volumeUp,
                enabled = !(panicKeys.volumeUp && onlyOneActive),
                onCheckedChange = { checked ->
                    val next = panicKeys.copy(volumeUp = checked)
                    if (next.hasAny) onPanicKeysChanged(next)
                },
            )
            SwitchRow(
                title = stringResource(R.string.settings_panic_key_vol_down),
                checked = panicKeys.volumeDown,
                enabled = !(panicKeys.volumeDown && onlyOneActive),
                onCheckedChange = { checked ->
                    val next = panicKeys.copy(volumeDown = checked)
                    if (next.hasAny) onPanicKeysChanged(next)
                },
            )
            Text(
                text = stringResource(R.string.settings_panic_keys_min_one_note),
                style = MaterialTheme.typography.bodySmall,
                color = if (onlyOneActive) scheme.primary else scheme.onSurfaceVariant,
            )
        }

        // Boot Readiness toggles (never auto-starts dispatch)
        SectionCard {
            SectionHeader(title = stringResource(R.string.settings_boot_title))
            SwitchRow(
                title = stringResource(R.string.settings_boot_restore_overlay),
                checked = settings.restoreOverlayAtBoot,
                onCheckedChange = { checked ->
                    val res = wiring.updateSettings(settings.copy(restoreOverlayAtBoot = checked))
                    if (res is Result.Err) settingsError = res.error
                },
            )
            SwitchRow(
                title = stringResource(R.string.settings_boot_rearm_profile),
                checked = settings.rearmProfileAtBoot,
                onCheckedChange = { checked ->
                    val res = wiring.updateSettings(settings.copy(rearmProfileAtBoot = checked))
                    if (res is Result.Err) settingsError = res.error
                },
            )
            Text(
                text = stringResource(R.string.settings_boot_never_autostart_note),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }

        // Feedback cues (opt-in, auto-suppressed at high rates)
        SectionCard {
            SectionHeader(title = stringResource(R.string.settings_cues_title))
            SwitchRow(
                title = stringResource(R.string.settings_cue_visual_pulse),
                checked = visualCueEnabled,
                onCheckedChange = onVisualCueChanged,
            )
            SwitchRow(
                title = stringResource(R.string.settings_cue_haptic),
                checked = hapticCueEnabled,
                onCheckedChange = onHapticCueChanged,
            )
            Text(
                text = stringResource(R.string.settings_cues_rate_note),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }

        // Humanizer defaults summary
        SectionCard {
            SectionHeader(title = stringResource(R.string.nav_humanizer))
            val hum = settings.humanizerDefaults
            val humStatus = stringResource(if (hum.enabled) R.string.label_enabled else R.string.label_disabled)
            val pct = (hum.intervalDeviationFraction * 100.0).roundToInt()
            Text(
                text = stringResource(
                    R.string.settings_humanizer_defaults_summary_fmt,
                    humStatus,
                    hum.radiusPx,
                    pct,
                ),
                style = KlickerTelemetryStyles.readout,
                color = scheme.onSurface,
            )
            KlickerSecondaryButton(
                onClick = onOpenHumanizer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(text = stringResource(R.string.nav_humanizer))
            }
        }
    }

    if (showResetOverlayConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.confirm_reset_overlay_title),
            body = stringResource(R.string.confirm_reset_overlay_body),
            onConfirm = {
                showResetOverlayConfirm = false
                settingsError = null
                val res = wiring.updateSettings(settings.copy(overlayX = 0, overlayY = 0))
                if (res is Result.Err) settingsError = res.error
            },
            onDismiss = { showResetOverlayConfirm = false },
        )
    }
}

@Composable
private fun ThemeModeTile(
    mode: ThemeMode,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = Dimens.ShapeSm,
        border = BorderStroke(
            width = Dimens.StrokeThin,
            color = if (selected) scheme.primary else scheme.outlineVariant,
        ),
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainer,
        modifier = modifier
            .defaultMinSize(minHeight = Dimens.MinTouchTarget)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onSelect,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.SpaceSm, vertical = Dimens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Dimens.SpaceXs),
        ) {
            Text(
                text = stringResource(themeModeLabelResIds[mode.ordinal]),
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                KlickerIcon(
                    kind = KlickerIconKind.Check,
                    tint = scheme.primary,
                    contentDescription = null,
                    size = Dimens.IconSm,
                )
            }
        }
    }
}
