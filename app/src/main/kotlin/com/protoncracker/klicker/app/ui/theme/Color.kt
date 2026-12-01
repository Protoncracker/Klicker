package com.protoncracker.klicker.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.protoncracker.klicker.app.cosmetics.CosmeticCatalogue

public const val DefaultPrimaryArgb: Long = 0xFF5EA8FFL
public const val DefaultAccentArgb: Long = 0xFF38D4E8L

/** Free base theme mode persisted in UiPreferencesStore (`ui_prefs.klck`). */
public enum class ThemeMode {
    System,
    Dark,
    Dim,
    Light,
}

/** Resolved full theme identity for O(1) table lookup without runtime luminance guesswork. */
public enum class KlickerThemeId(public val isDark: Boolean) {
    ObsidianDark(true),
    GraphiteDim(true),
    AlabasterLight(false),
    ForgeIndustrial(true),
    PhosphorScope(true),
}

/** Semantic, emergency-stop, overlay, capture, and canvas colors exposed through KlickerTheme. */
@Immutable
public data class KlickerColors(
    public val ready: Color,
    public val onReady: Color,
    public val readyContainer: Color,
    public val active: Color,
    public val onActive: Color,
    public val activeContainer: Color,
    public val warning: Color,
    public val onWarning: Color,
    public val warningContainer: Color,
    public val danger: Color,
    public val onDanger: Color,
    public val dangerContainer: Color,
    public val neutralBadge: Color,
    public val onNeutralBadge: Color,
    public val canvasBackground: Color,
    public val canvasGrid: Color,
    public val canvasStroke: Color,
    public val canvasFill: Color,
    public val canvasPoint: Color,
    public val canvasPointText: Color,
    public val canvasHumanizerRadius: Color,
    public val divider: Color,
    public val onReadyContainer: Color,
    public val onActiveContainer: Color,
    public val onWarningContainer: Color,
    public val onDangerContainer: Color,
    public val emergencyStop: Color,
    public val onEmergencyStop: Color,
    public val emergencyStopBorder: Color,
    public val overlaySurface: Color,
    public val overlayOnSurface: Color,
    public val overlayBorder: Color,
    public val overlayControl: Color,
    public val overlayOnControl: Color,
    public val targetReticle: Color,
    public val targetReticleHalo: Color,
    public val capturePassthrough: Color,
    public val captureConsuming: Color,
)

/** Complete resolved theme specification bundling M3 ColorScheme and KlickerColors. */
@Immutable
public data class KlickerThemeSpec(
    public val id: KlickerThemeId,
    public val isDark: Boolean,
    public val colorScheme: ColorScheme,
    public val colors: KlickerColors,
)

/** Raw ARGB Int tokens usable directly from Android View-based OverlayHost, DryRunPreviewOverlay, and CaptureOverlay. */
@Immutable
public data class KlickerOverlayTokens(
    public val surfaceArgb: Int,
    public val onSurfaceArgb: Int,
    public val borderArgb: Int,
    public val controlArgb: Int,
    public val onControlArgb: Int,
    public val emergencyStopArgb: Int,
    public val onEmergencyStopArgb: Int,
    public val emergencyStopBorderArgb: Int,
    public val targetReticleArgb: Int,
    public val targetReticleHaloArgb: Int,
    public val capturePassthroughArgb: Int,
    public val captureConsumingArgb: Int,
    public val readyArgb: Int,
    public val activeArgb: Int,
    public val warningArgb: Int,
    public val canvasStrokeArgb: Int,
    public val canvasFillArgb: Int,
) {
    public companion object {
        public const val DEFAULT_SURFACE_ARGB: Int = 0xFA0D1118.toInt()
        public const val DEFAULT_ON_SURFACE_ARGB: Int = 0xFFF1F5F9.toInt()
        public const val DEFAULT_BORDER_ARGB: Int = 0xFF6E7E99.toInt()
        public const val DEFAULT_CONTROL_ARGB: Int = 0xFF191F2C.toInt()
        public const val DEFAULT_ON_CONTROL_ARGB: Int = 0xFFF1F5F9.toInt()
        public const val DEFAULT_ESTOP_ARGB: Int = 0xFFE0282E.toInt()
        public const val DEFAULT_ON_ESTOP_ARGB: Int = 0xFFFFFFFF.toInt()
        public const val DEFAULT_ESTOP_BORDER_ARGB: Int = 0xFFFF8A8E.toInt()
        public const val DEFAULT_RETICLE_ARGB: Int = 0xFF38D4E8.toInt()
        public const val DEFAULT_RETICLE_HALO_ARGB: Int = 0xFA090B10.toInt()
        public const val DEFAULT_CAPTURE_PASSTHROUGH_ARGB: Int = 0xFF34D399.toInt()
        public const val DEFAULT_CAPTURE_CONSUMING_ARGB: Int = 0xFFFBBF24.toInt()

        /** Converts a [KlickerColors] instance into raw ARGB ints for View overlays. */
        public fun fromColors(colors: KlickerColors): KlickerOverlayTokens = KlickerOverlayTokens(
            surfaceArgb = colors.overlaySurface.toArgb(),
            onSurfaceArgb = colors.overlayOnSurface.toArgb(),
            borderArgb = colors.overlayBorder.toArgb(),
            controlArgb = colors.overlayControl.toArgb(),
            onControlArgb = colors.overlayOnControl.toArgb(),
            emergencyStopArgb = colors.emergencyStop.toArgb(),
            onEmergencyStopArgb = colors.onEmergencyStop.toArgb(),
            emergencyStopBorderArgb = colors.emergencyStopBorder.toArgb(),
            targetReticleArgb = colors.targetReticle.toArgb(),
            targetReticleHaloArgb = colors.targetReticleHalo.toArgb(),
            capturePassthroughArgb = colors.capturePassthrough.toArgb(),
            captureConsumingArgb = colors.captureConsuming.toArgb(),
            readyArgb = colors.ready.toArgb(),
            activeArgb = colors.active.toArgb(),
            warningArgb = colors.warning.toArgb(),
            canvasStrokeArgb = colors.canvasStroke.toArgb(),
            canvasFillArgb = colors.canvasFill.toArgb(),
        )

        /** Resolves overlay tokens directly for a [KlickerThemeId]. */
        public fun forTheme(id: KlickerThemeId): KlickerOverlayTokens =
            fromColors(baseSpecForTheme(id).colors)

        /** Resolves overlay tokens from theme mode, system dark flag, and cosmetic palette ID. */
        public fun resolve(
            themeMode: ThemeMode,
            systemDark: Boolean,
            accentPaletteId: String = CosmeticCatalogue.DEFAULT_PALETTE_ID,
        ): KlickerOverlayTokens = fromColors(
            resolveKlickerThemeSpec(
                themeMode = themeMode,
                systemDark = systemDark,
                accentPaletteId = accentPaletteId,
            ).colors,
        )
    }
}

private fun fullDarkScheme(
    primary: Color,
    onPrimary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
    inversePrimary: Color,
    secondary: Color,
    onSecondary: Color,
    secondaryContainer: Color,
    onSecondaryContainer: Color,
    tertiary: Color,
    onTertiary: Color,
    tertiaryContainer: Color,
    onTertiaryContainer: Color,
    background: Color,
    onBackground: Color,
    surface: Color,
    onSurface: Color,
    surfaceVariant: Color,
    onSurfaceVariant: Color,
    surfaceTint: Color,
    inverseSurface: Color,
    inverseOnSurface: Color,
    error: Color,
    onError: Color,
    errorContainer: Color,
    onErrorContainer: Color,
    outline: Color,
    outlineVariant: Color,
    scrim: Color,
    surfaceDim: Color,
    surfaceBright: Color,
    surfaceContainerLowest: Color,
    surfaceContainerLow: Color,
    surfaceContainer: Color,
    surfaceContainerHigh: Color,
    surfaceContainerHighest: Color,
): ColorScheme = darkColorScheme(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = primaryContainer,
    onPrimaryContainer = onPrimaryContainer,
    inversePrimary = inversePrimary,
    secondary = secondary,
    onSecondary = onSecondary,
    secondaryContainer = secondaryContainer,
    onSecondaryContainer = onSecondaryContainer,
    tertiary = tertiary,
    onTertiary = onTertiary,
    tertiaryContainer = tertiaryContainer,
    onTertiaryContainer = onTertiaryContainer,
    background = background,
    onBackground = onBackground,
    surface = surface,
    onSurface = onSurface,
    surfaceVariant = surfaceVariant,
    onSurfaceVariant = onSurfaceVariant,
    surfaceTint = surfaceTint,
    inverseSurface = inverseSurface,
    inverseOnSurface = inverseOnSurface,
    error = error,
    onError = onError,
    errorContainer = errorContainer,
    onErrorContainer = onErrorContainer,
    outline = outline,
    outlineVariant = outlineVariant,
    scrim = scrim,
    surfaceDim = surfaceDim,
    surfaceBright = surfaceBright,
    surfaceContainerLowest = surfaceContainerLowest,
    surfaceContainerLow = surfaceContainerLow,
    surfaceContainer = surfaceContainer,
    surfaceContainerHigh = surfaceContainerHigh,
    surfaceContainerHighest = surfaceContainerHighest,
    primaryFixed = onPrimaryContainer,
    primaryFixedDim = primary,
    onPrimaryFixed = onPrimary,
    onPrimaryFixedVariant = primaryContainer,
    secondaryFixed = onSecondaryContainer,
    secondaryFixedDim = secondary,
    onSecondaryFixed = onSecondary,
    onSecondaryFixedVariant = secondaryContainer,
    tertiaryFixed = onTertiaryContainer,
    tertiaryFixedDim = tertiary,
    onTertiaryFixed = onTertiary,
    onTertiaryFixedVariant = tertiaryContainer,
)

private fun fullLightScheme(
    primary: Color,
    onPrimary: Color,
    primaryContainer: Color,
    onPrimaryContainer: Color,
    inversePrimary: Color,
    secondary: Color,
    onSecondary: Color,
    secondaryContainer: Color,
    onSecondaryContainer: Color,
    tertiary: Color,
    onTertiary: Color,
    tertiaryContainer: Color,
    onTertiaryContainer: Color,
    background: Color,
    onBackground: Color,
    surface: Color,
    onSurface: Color,
    surfaceVariant: Color,
    onSurfaceVariant: Color,
    surfaceTint: Color,
    inverseSurface: Color,
    inverseOnSurface: Color,
    error: Color,
    onError: Color,
    errorContainer: Color,
    onErrorContainer: Color,
    outline: Color,
    outlineVariant: Color,
    scrim: Color,
    surfaceDim: Color,
    surfaceBright: Color,
    surfaceContainerLowest: Color,
    surfaceContainerLow: Color,
    surfaceContainer: Color,
    surfaceContainerHigh: Color,
    surfaceContainerHighest: Color,
): ColorScheme = lightColorScheme(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = primaryContainer,
    onPrimaryContainer = onPrimaryContainer,
    inversePrimary = inversePrimary,
    secondary = secondary,
    onSecondary = onSecondary,
    secondaryContainer = secondaryContainer,
    onSecondaryContainer = onSecondaryContainer,
    tertiary = tertiary,
    onTertiary = onTertiary,
    tertiaryContainer = tertiaryContainer,
    onTertiaryContainer = onTertiaryContainer,
    background = background,
    onBackground = onBackground,
    surface = surface,
    onSurface = onSurface,
    surfaceVariant = surfaceVariant,
    onSurfaceVariant = onSurfaceVariant,
    surfaceTint = surfaceTint,
    inverseSurface = inverseSurface,
    inverseOnSurface = inverseOnSurface,
    error = error,
    onError = onError,
    errorContainer = errorContainer,
    onErrorContainer = onErrorContainer,
    outline = outline,
    outlineVariant = outlineVariant,
    scrim = scrim,
    surfaceDim = surfaceDim,
    surfaceBright = surfaceBright,
    surfaceContainerLowest = surfaceContainerLowest,
    surfaceContainerLow = surfaceContainerLow,
    surfaceContainer = surfaceContainer,
    surfaceContainerHigh = surfaceContainerHigh,
    surfaceContainerHighest = surfaceContainerHighest,
    primaryFixed = primaryContainer,
    primaryFixedDim = primary,
    onPrimaryFixed = onPrimaryContainer,
    onPrimaryFixedVariant = primary,
    secondaryFixed = secondaryContainer,
    secondaryFixedDim = secondary,
    onSecondaryFixed = onSecondaryContainer,
    onSecondaryFixedVariant = secondary,
    tertiaryFixed = tertiaryContainer,
    tertiaryFixedDim = tertiary,
    onTertiaryFixed = onTertiaryContainer,
    onTertiaryFixedVariant = tertiary,
)

private val ObsidianColorScheme: ColorScheme = fullDarkScheme(
    primary = Color(0xFF5EA8FF),
    onPrimary = Color(0xFF061324),
    primaryContainer = Color(0xFF13345C),
    onPrimaryContainer = Color(0xFFD6E8FF),
    inversePrimary = Color(0xFF1558B0),
    secondary = Color(0xFF38D4E8),
    onSecondary = Color(0xFF031F24),
    secondaryContainer = Color(0xFF0F3A42),
    onSecondaryContainer = Color(0xFFC7F6FC),
    tertiary = Color(0xFFA5B4FC),
    onTertiary = Color(0xFF14193D),
    tertiaryContainer = Color(0xFF262D59),
    onTertiaryContainer = Color(0xFFE0E7FF),
    background = Color(0xFF090B10),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF10141C),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF232B3B),
    onSurfaceVariant = Color(0xFFB0BED4),
    surfaceTint = Color(0xFF5EA8FF),
    inverseSurface = Color(0xFFE6ECF5),
    inverseOnSurface = Color(0xFF10141C),
    error = Color(0xFFFF684D),
    onError = Color(0xFF1C0400),
    errorContainer = Color(0xFF451007),
    onErrorContainer = Color(0xFFFFDAD4),
    outline = Color(0xFF6E7E99),
    outlineVariant = Color(0xFF2B3444),
    scrim = Color(0xFF000000),
    surfaceDim = Color(0xFF090B10),
    surfaceBright = Color(0xFF344056),
    surfaceContainerLowest = Color(0xFF090B10),
    surfaceContainerLow = Color(0xFF10141C),
    surfaceContainer = Color(0xFF191F2C),
    surfaceContainerHigh = Color(0xFF232B3B),
    surfaceContainerHighest = Color(0xFF2E384C),
)

internal val ObsidianKlickerColors: KlickerColors = KlickerColors(
    ready = Color(0xFF34D399),
    onReady = Color(0xFF042418),
    readyContainer = Color(0xFF0D3B29),
    onReadyContainer = Color(0xFFB8F8DC),
    active = Color(0xFF38D4E8),
    onActive = Color(0xFF031F24),
    activeContainer = Color(0xFF0F3A42),
    onActiveContainer = Color(0xFFC7F6FC),
    warning = Color(0xFFFBBF24),
    onWarning = Color(0xFF291A02),
    warningContainer = Color(0xFF473005),
    onWarningContainer = Color(0xFFFDE68A),
    danger = Color(0xFFFF684D),
    onDanger = Color(0xFF1C0400),
    dangerContainer = Color(0xFF451007),
    onDangerContainer = Color(0xFFFFDAD4),
    emergencyStop = Color(0xFFE0282E),
    onEmergencyStop = Color(0xFFFFFFFF),
    emergencyStopBorder = Color(0xFFFF8A8E),
    neutralBadge = Color(0xFF232B3B),
    onNeutralBadge = Color(0xFFF1F5F9),
    divider = Color(0xFF2B3444),
    overlaySurface = Color(0xFA0D1118),
    overlayOnSurface = Color(0xFFF1F5F9),
    overlayBorder = Color(0xFF6E7E99),
    overlayControl = Color(0xFF191F2C),
    overlayOnControl = Color(0xFFF1F5F9),
    targetReticle = Color(0xFF38D4E8),
    targetReticleHalo = Color(0xFA090B10),
    capturePassthrough = Color(0xFF34D399),
    captureConsuming = Color(0xFFFBBF24),
    canvasBackground = Color(0xFF090B10),
    canvasGrid = Color(0xFF232B3B),
    canvasStroke = Color(0xFF5EA8FF),
    canvasFill = Color(0x335EA8FF),
    canvasPoint = Color(0xFF38D4E8),
    canvasPointText = Color(0xFF031F24),
    canvasHumanizerRadius = Color(0x4438D4E8),
)

private val GraphiteColorScheme: ColorScheme = fullDarkScheme(
    primary = Color(0xFF6EB4FF),
    onPrimary = Color(0xFF041428),
    primaryContainer = Color(0xFF16355B),
    onPrimaryContainer = Color(0xFFD6E9FF),
    inversePrimary = Color(0xFF0B57D0),
    secondary = Color(0xFF2DD4BF),
    onSecondary = Color(0xFF042622),
    secondaryContainer = Color(0xFF113E3A),
    onSecondaryContainer = Color(0xFFCCFBF1),
    tertiary = Color(0xFFA5B4FC),
    onTertiary = Color(0xFF14193D),
    tertiaryContainer = Color(0xFF282F5E),
    onTertiaryContainer = Color(0xFFE0E7FF),
    background = Color(0xFF191D27),
    onBackground = Color(0xFFF3F6FB),
    surface = Color(0xFF222735),
    onSurface = Color(0xFFF3F6FB),
    surfaceVariant = Color(0xFF343C4F),
    onSurfaceVariant = Color(0xFFC2CCE0),
    surfaceTint = Color(0xFF6EB4FF),
    inverseSurface = Color(0xFFE8EDF5),
    inverseOnSurface = Color(0xFF14171F),
    error = Color(0xFFFF8870),
    onError = Color(0xFF260700),
    errorContainer = Color(0xFF4D1508),
    onErrorContainer = Color(0xFFFFDAD1),
    outline = Color(0xFF8A96B2),
    outlineVariant = Color(0xFF3D475C),
    scrim = Color(0xFF000000),
    surfaceDim = Color(0xFF11141C),
    surfaceBright = Color(0xFF465068),
    surfaceContainerLowest = Color(0xFF11141C),
    surfaceContainerLow = Color(0xFF222735),
    surfaceContainer = Color(0xFF2B3242),
    surfaceContainerHigh = Color(0xFF343C4F),
    surfaceContainerHighest = Color(0xFF3F485E),
)

internal val GraphiteKlickerColors: KlickerColors = KlickerColors(
    ready = Color(0xFF2EE6B8),
    onReady = Color(0xFF04241B),
    readyContainer = Color(0xFF0D3D30),
    onReadyContainer = Color(0xFFB8FCE9),
    active = Color(0xFF38BDF8),
    onActive = Color(0xFF041E2B),
    activeContainer = Color(0xFF0C394E),
    onActiveContainer = Color(0xFFBAE6FD),
    warning = Color(0xFFFBBF24),
    onWarning = Color(0xFF261802),
    warningContainer = Color(0xFF4A3408),
    onWarningContainer = Color(0xFFFDE68A),
    danger = Color(0xFFFF8870),
    onDanger = Color(0xFF260700),
    dangerContainer = Color(0xFF4D1508),
    onDangerContainer = Color(0xFFFFDAD1),
    emergencyStop = Color(0xFFE3292F),
    onEmergencyStop = Color(0xFFFFFFFF),
    emergencyStopBorder = Color(0xFFFF9498),
    neutralBadge = Color(0xFF343C4F),
    onNeutralBadge = Color(0xFFF3F6FB),
    divider = Color(0xFF3D475C),
    overlaySurface = Color(0xFA1D222E),
    overlayOnSurface = Color(0xFFF3F6FB),
    overlayBorder = Color(0xFF8A96B2),
    overlayControl = Color(0xFF2B3242),
    overlayOnControl = Color(0xFFF3F6FB),
    targetReticle = Color(0xFF38BDF8),
    targetReticleHalo = Color(0xFA11141C),
    capturePassthrough = Color(0xFF2EE6B8),
    captureConsuming = Color(0xFFFBBF24),
    canvasBackground = Color(0xFF11141C),
    canvasGrid = Color(0xFF343C4F),
    canvasStroke = Color(0xFF6EB4FF),
    canvasFill = Color(0x336EB4FF),
    canvasPoint = Color(0xFF2DD4BF),
    canvasPointText = Color(0xFF042622),
    canvasHumanizerRadius = Color(0x402DD4BF),
)

private val AlabasterColorScheme: ColorScheme = fullLightScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    inversePrimary = Color(0xFFA8C7FA),
    secondary = Color(0xFF006874),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFB8EEF6),
    onSecondaryContainer = Color(0xFF001F24),
    tertiary = Color(0xFF4B46A8),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE2E0FF),
    onTertiaryContainer = Color(0xFF130D63),
    background = Color(0xFFF5F7FC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE4EAF3),
    onSurfaceVariant = Color(0xFF3B4758),
    surfaceTint = Color(0xFF0B57D0),
    inverseSurface = Color(0xFF1E2530),
    inverseOnSurface = Color(0xFFF1F5F9),
    error = Color(0xFF8F0D22),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD9),
    onErrorContainer = Color(0xFF3B0007),
    outline = Color(0xFF586578),
    outlineVariant = Color(0xFFC6D0DF),
    scrim = Color(0xFF000000),
    surfaceDim = Color(0xFFD4DEEC),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEEF2F9),
    surfaceContainer = Color(0xFFE4ECF6),
    surfaceContainerHigh = Color(0xFFDAE4F1),
    surfaceContainerHighest = Color(0xFFCFDCEB),
)

internal val AlabasterKlickerColors: KlickerColors = KlickerColors(
    ready = Color(0xFF006B54),
    onReady = Color(0xFFFFFFFF),
    readyContainer = Color(0xFFCCFBF1),
    onReadyContainer = Color(0xFF002B22),
    active = Color(0xFF0B57D0),
    onActive = Color(0xFFFFFFFF),
    activeContainer = Color(0xFFD3E3FD),
    onActiveContainer = Color(0xFF041E49),
    warning = Color(0xFF8C5400),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFF5D1),
    onWarningContainer = Color(0xFF381E00),
    danger = Color(0xFF8F0D22),
    onDanger = Color(0xFFFFFFFF),
    dangerContainer = Color(0xFFFFDAD9),
    onDangerContainer = Color(0xFF3B0007),
    emergencyStop = Color(0xFF8A081C),
    onEmergencyStop = Color(0xFFFFFFFF),
    emergencyStopBorder = Color(0xFF59000E),
    neutralBadge = Color(0xFFE4EAF3),
    onNeutralBadge = Color(0xFF0F172A),
    divider = Color(0xFFC6D0DF),
    overlaySurface = Color(0xFAFFFFFF),
    overlayOnSurface = Color(0xFF0F172A),
    overlayBorder = Color(0xFF586578),
    overlayControl = Color(0xFFEEF2F9),
    overlayOnControl = Color(0xFF0F172A),
    targetReticle = Color(0xFF0B57D0),
    targetReticleHalo = Color(0xFAFFFFFF),
    capturePassthrough = Color(0xFF006B54),
    captureConsuming = Color(0xFF8C5400),
    canvasBackground = Color(0xFFEEF2F9),
    canvasGrid = Color(0xFFC6D0DF),
    canvasStroke = Color(0xFF0B57D0),
    canvasFill = Color(0x260B57D0),
    canvasPoint = Color(0xFF006874),
    canvasPointText = Color(0xFFFFFFFF),
    canvasHumanizerRadius = Color(0x38006874),
)

private val ForgeColorScheme: ColorScheme = fullDarkScheme(
    primary = Color(0xFFFF7E3D),
    onPrimary = Color(0xFF170B04),
    primaryContainer = Color(0xFF4D210B),
    onPrimaryContainer = Color(0xFFFFD9C7),
    inversePrimary = Color(0xFFA63808),
    secondary = Color(0xFF94A3B8),
    onSecondary = Color(0xFF0F141A),
    secondaryContainer = Color(0xFF29323D),
    onSecondaryContainer = Color(0xFFE2E8F0),
    tertiary = Color(0xFFE5B53A),
    onTertiary = Color(0xFF1A1405),
    tertiaryContainer = Color(0xFF40320E),
    onTertiaryContainer = Color(0xFFFDEAB0),
    background = Color(0xFF131316),
    onBackground = Color(0xFFF2EFE9),
    surface = Color(0xFF1D1D21),
    onSurface = Color(0xFFF2EFE9),
    surfaceVariant = Color(0xFF313138),
    onSurfaceVariant = Color(0xFFC4BFB6),
    surfaceTint = Color(0xFFFF7E3D),
    inverseSurface = Color(0xFFEAE6DF),
    inverseOnSurface = Color(0xFF18181B),
    error = Color(0xFFFF6380),
    onError = Color(0xFF240209),
    errorContainer = Color(0xFF4A0E1B),
    onErrorContainer = Color(0xFFFFD9E0),
    outline = Color(0xFF8C8880),
    outlineVariant = Color(0xFF3B3B43),
    scrim = Color(0xFF000000),
    surfaceDim = Color(0xFF0B0B0D),
    surfaceBright = Color(0xFF44444E),
    surfaceContainerLowest = Color(0xFF0B0B0D),
    surfaceContainerLow = Color(0xFF1D1D21),
    surfaceContainer = Color(0xFF27272C),
    surfaceContainerHigh = Color(0xFF313138),
    surfaceContainerHighest = Color(0xFF3C3C45),
)

internal val ForgeKlickerColors: KlickerColors = KlickerColors(
    ready = Color(0xFF2EE6B8),
    onReady = Color(0xFF04221A),
    readyContainer = Color(0xFF0E3F33),
    onReadyContainer = Color(0xFFB8FCE9),
    active = Color(0xFFFF7E3D),
    onActive = Color(0xFF170B04),
    activeContainer = Color(0xFF4D210B),
    onActiveContainer = Color(0xFFFFD9C7),
    warning = Color(0xFFFBBF24),
    onWarning = Color(0xFF1C1403),
    warningContainer = Color(0xFF453208),
    onWarningContainer = Color(0xFFFDE68A),
    danger = Color(0xFFFF6380),
    onDanger = Color(0xFF240209),
    dangerContainer = Color(0xFF4A0E1B),
    onDangerContainer = Color(0xFFFFD9E0),
    emergencyStop = Color(0xFFE0282E),
    onEmergencyStop = Color(0xFFFFFFFF),
    emergencyStopBorder = Color(0xFFFF8A8E),
    neutralBadge = Color(0xFF313138),
    onNeutralBadge = Color(0xFFF2EFE9),
    divider = Color(0xFF3B3B43),
    overlaySurface = Color(0xFA19191D),
    overlayOnSurface = Color(0xFFF2EFE9),
    overlayBorder = Color(0xFF8C8880),
    overlayControl = Color(0xFF27272C),
    overlayOnControl = Color(0xFFF2EFE9),
    targetReticle = Color(0xFF38BDF8),
    targetReticleHalo = Color(0xFA0B0B0D),
    capturePassthrough = Color(0xFF2EE6B8),
    captureConsuming = Color(0xFFFBBF24),
    canvasBackground = Color(0xFF0B0B0D),
    canvasGrid = Color(0xFF313138),
    canvasStroke = Color(0xFFFF7E3D),
    canvasFill = Color(0x33FF7E3D),
    canvasPoint = Color(0xFF94A3B8),
    canvasPointText = Color(0xFF0F141A),
    canvasHumanizerRadius = Color(0x44E5B53A),
)

private val PhosphorColorScheme: ColorScheme = fullDarkScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF031D2B),
    primaryContainer = Color(0xFF0C3952),
    onPrimaryContainer = Color(0xFFBAE6FD),
    inversePrimary = Color(0xFF03608A),
    secondary = Color(0xFFF5B041),
    onSecondary = Color(0xFF1F1403),
    secondaryContainer = Color(0xFF422E0D),
    onSecondaryContainer = Color(0xFFFDE6BE),
    tertiary = Color(0xFF2EE6B8),
    onTertiary = Color(0xFF041C16),
    tertiaryContainer = Color(0xFF0E3F33),
    onTertiaryContainer = Color(0xFFB8FCE9),
    background = Color(0xFF0B1612),
    onBackground = Color(0xFFE6F4EC),
    surface = Color(0xFF11211B),
    onSurface = Color(0xFFE6F4EC),
    surfaceVariant = Color(0xFF1F382E),
    onSurfaceVariant = Color(0xFFA8CEBC),
    surfaceTint = Color(0xFF38BDF8),
    inverseSurface = Color(0xFFDCECE3),
    inverseOnSurface = Color(0xFF0E1A15),
    error = Color(0xFFFF7058),
    onError = Color(0xFF210602),
    errorContainer = Color(0xFF4A120A),
    onErrorContainer = Color(0xFFFFDAD4),
    outline = Color(0xFF6E9C87),
    outlineVariant = Color(0xFF284538),
    scrim = Color(0xFF000000),
    surfaceDim = Color(0xFF060D0A),
    surfaceBright = Color(0xFF2E5042),
    surfaceContainerLowest = Color(0xFF060D0A),
    surfaceContainerLow = Color(0xFF11211B),
    surfaceContainer = Color(0xFF182C24),
    surfaceContainerHigh = Color(0xFF1F382E),
    surfaceContainerHighest = Color(0xFF274539),
)

internal val PhosphorKlickerColors: KlickerColors = KlickerColors(
    ready = Color(0xFF2EE6B8),
    onReady = Color(0xFF041C16),
    readyContainer = Color(0xFF0E3F33),
    onReadyContainer = Color(0xFFB8FCE9),
    active = Color(0xFF38BDF8),
    onActive = Color(0xFF031D2B),
    activeContainer = Color(0xFF0C3952),
    onActiveContainer = Color(0xFFBAE6FD),
    warning = Color(0xFFF5B041),
    onWarning = Color(0xFF1F1403),
    warningContainer = Color(0xFF422E0D),
    onWarningContainer = Color(0xFFFDE6BE),
    danger = Color(0xFFFF7058),
    onDanger = Color(0xFF210602),
    dangerContainer = Color(0xFF4A120A),
    onDangerContainer = Color(0xFFFFDAD4),
    emergencyStop = Color(0xFFE0282E),
    onEmergencyStop = Color(0xFFFFFFFF),
    emergencyStopBorder = Color(0xFFFF8A8E),
    neutralBadge = Color(0xFF1F382E),
    onNeutralBadge = Color(0xFFE6F4EC),
    divider = Color(0xFF284538),
    overlaySurface = Color(0xFA0E1B16),
    overlayOnSurface = Color(0xFFE6F4EC),
    overlayBorder = Color(0xFF6E9C87),
    overlayControl = Color(0xFF182C24),
    overlayOnControl = Color(0xFFE6F4EC),
    targetReticle = Color(0xFF2EE6B8),
    targetReticleHalo = Color(0xFA060D0A),
    capturePassthrough = Color(0xFF2EE6B8),
    captureConsuming = Color(0xFFF5B041),
    canvasBackground = Color(0xFF060D0A),
    canvasGrid = Color(0xFF1F382E),
    canvasStroke = Color(0xFF2EE6B8),
    canvasFill = Color(0x332EE6B8),
    canvasPoint = Color(0xFFF5B041),
    canvasPointText = Color(0xFF1F1403),
    canvasHumanizerRadius = Color(0x4438BDF8),
)

internal val LightKlickerColors: KlickerColors = AlabasterKlickerColors
internal val DarkKlickerColors: KlickerColors = ObsidianKlickerColors

private data class AccentOverride(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
)

private val DarkAccentOverrides: Map<String, AccentOverride> = mapOf(
    "palette_emerald" to AccentOverride(Color(0xFF34D399), Color(0xFF042418), Color(0xFF0F3D2D), Color(0xFFB8F8DC)),
    "palette_amber" to AccentOverride(Color(0xFFFBBF24), Color(0xFF261802), Color(0xFF4A3408), Color(0xFFFDE68A)),
    "palette_crimson" to AccentOverride(Color(0xFFFF7EB6), Color(0xFF290516), Color(0xFF4F1230), Color(0xFFFFD9EC)),
    "palette_violet" to AccentOverride(Color(0xFFBFA2F7), Color(0xFF1A0B36), Color(0xFF321B5E), Color(0xFFE9D8FD)),
    "palette_cyan" to AccentOverride(Color(0xFF38D4E8), Color(0xFF031F24), Color(0xFF0F3A42), Color(0xFFC7F6FC)),
    "palette_forge_industrial" to AccentOverride(Color(0xFFFF7E3D), Color(0xFF170B04), Color(0xFF4D210B), Color(0xFFFFD9C7)),
    "palette_phosphor_scope" to AccentOverride(Color(0xFF38BDF8), Color(0xFF031D2B), Color(0xFF0C3952), Color(0xFFBAE6FD)),
)

private val LightAccentOverrides: Map<String, AccentOverride> = mapOf(
    "palette_emerald" to AccentOverride(Color(0xFF04724D), Color(0xFFFFFFFF), Color(0xFFD1FAE5), Color(0xFF022C1B)),
    "palette_amber" to AccentOverride(Color(0xFF8C5400), Color(0xFFFFFFFF), Color(0xFFFFF5D1), Color(0xFF381E00)),
    "palette_crimson" to AccentOverride(Color(0xFFA31256), Color(0xFFFFFFFF), Color(0xFFFFD8EA), Color(0xFF3E001B)),
    "palette_violet" to AccentOverride(Color(0xFF5B32B8), Color(0xFFFFFFFF), Color(0xFFEDE5FF), Color(0xFF1E0852)),
    "palette_cyan" to AccentOverride(Color(0xFF006778), Color(0xFFFFFFFF), Color(0xFFB8EEF6), Color(0xFF001F24)),
    "palette_forge_industrial" to AccentOverride(Color(0xFFA63808), Color(0xFFFFFFFF), Color(0xFFFFE0D1), Color(0xFF3B1200)),
    "palette_phosphor_scope" to AccentOverride(Color(0xFF006B54), Color(0xFFFFFFFF), Color(0xFFCCFBF1), Color(0xFF002B22)),
)

internal fun baseSpecForTheme(id: KlickerThemeId): KlickerThemeSpec = when (id) {
    KlickerThemeId.ObsidianDark -> KlickerThemeSpec(id, isDark = true, ObsidianColorScheme, ObsidianKlickerColors)
    KlickerThemeId.GraphiteDim -> KlickerThemeSpec(id, isDark = true, GraphiteColorScheme, GraphiteKlickerColors)
    KlickerThemeId.AlabasterLight -> KlickerThemeSpec(id, isDark = false, AlabasterColorScheme, AlabasterKlickerColors)
    KlickerThemeId.ForgeIndustrial -> KlickerThemeSpec(id, isDark = true, ForgeColorScheme, ForgeKlickerColors)
    KlickerThemeId.PhosphorScope -> KlickerThemeSpec(id, isDark = true, PhosphorColorScheme, PhosphorKlickerColors)
}

/** Resolves the full [KlickerThemeSpec] in O(1) from [ThemeMode], system dark flag, and cosmetic palette ID. */
public fun resolveKlickerThemeSpec(
    themeMode: ThemeMode,
    systemDark: Boolean,
    accentPaletteId: String = CosmeticCatalogue.DEFAULT_PALETTE_ID,
): KlickerThemeSpec {
    val themeId = when (themeMode) {
        ThemeMode.System -> if (systemDark) KlickerThemeId.ObsidianDark else KlickerThemeId.AlabasterLight
        ThemeMode.Dark -> KlickerThemeId.ObsidianDark
        ThemeMode.Dim -> KlickerThemeId.GraphiteDim
        ThemeMode.Light -> KlickerThemeId.AlabasterLight
    }
    if (themeId == KlickerThemeId.ObsidianDark) {
        if (accentPaletteId == "palette_forge_industrial") {
            return baseSpecForTheme(KlickerThemeId.ForgeIndustrial)
        }
        if (accentPaletteId == "palette_phosphor_scope") {
            return baseSpecForTheme(KlickerThemeId.PhosphorScope)
        }
    }
    val base = baseSpecForTheme(themeId)
    val accent = if (base.isDark) DarkAccentOverrides[accentPaletteId] else LightAccentOverrides[accentPaletteId]
    if (accent == null) {
        return base
    }

    val scheme = if (base.isDark) {
        base.colorScheme.copy(
            primary = accent.primary,
            onPrimary = accent.onPrimary,
            primaryContainer = accent.primaryContainer,
            onPrimaryContainer = accent.onPrimaryContainer,
            surfaceTint = accent.primary,
            primaryFixed = accent.onPrimaryContainer,
            primaryFixedDim = accent.primary,
            onPrimaryFixed = accent.onPrimary,
            onPrimaryFixedVariant = accent.primaryContainer,
        )
    } else {
        base.colorScheme.copy(
            primary = accent.primary,
            onPrimary = accent.onPrimary,
            primaryContainer = accent.primaryContainer,
            onPrimaryContainer = accent.onPrimaryContainer,
            surfaceTint = accent.primary,
            primaryFixed = accent.primaryContainer,
            primaryFixedDim = accent.primary,
            onPrimaryFixed = accent.onPrimaryContainer,
            onPrimaryFixedVariant = accent.primary,
        )
    }
    val colors = base.colors.copy(
        canvasStroke = accent.primary,
        canvasFill = accent.primary.copy(alpha = if (base.isDark) 0.20f else 0.15f),
    )
    return base.copy(colorScheme = scheme, colors = colors)
}

internal fun resolvePaletteIdByArgb(accentArgb: Long): String =
    CosmeticCatalogue.items.firstOrNull { it.accentColorArgb == accentArgb }?.id
        ?: CosmeticCatalogue.DEFAULT_PALETTE_ID

private fun argbToOpaqueColor(argb: Long, fallback: Long): Color {
    val value = if (argb == 0L) fallback else (argb or 0xFF000000L)
    return Color(value.toInt())
}

/** Backward-compatible Material 3 ColorScheme builder tinted by cosmetic primary/accent ARGB values. */
public fun buildKlickerColorScheme(
    darkTheme: Boolean,
    primaryArgb: Long = DefaultPrimaryArgb,
    accentArgb: Long = DefaultAccentArgb,
): ColorScheme {
    val paletteId = resolvePaletteIdByArgb(accentArgb)
    if (paletteId != CosmeticCatalogue.DEFAULT_PALETTE_ID || accentArgb == DefaultAccentArgb) {
        return resolveKlickerThemeSpec(
            themeMode = if (darkTheme) ThemeMode.Dark else ThemeMode.Light,
            systemDark = darkTheme,
            accentPaletteId = paletteId,
        ).colorScheme
    }
    val rawPrimary = argbToOpaqueColor(primaryArgb, DefaultPrimaryArgb)
    val rawAccent = argbToOpaqueColor(accentArgb, DefaultAccentArgb)
    val primary = if (rawPrimary.luminance() < 0.08f && rawAccent.luminance() >= 0.08f) rawAccent else rawPrimary
    val base = if (darkTheme) ObsidianColorScheme else AlabasterColorScheme
    return base.copy(primary = primary, surfaceTint = primary)
}
