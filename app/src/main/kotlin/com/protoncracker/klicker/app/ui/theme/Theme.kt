package com.protoncracker.klicker.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.protoncracker.klicker.app.cosmetics.CosmeticCatalogue

private const val THEME_CROSSFADE_MS: Int = 200

private val DefaultThemeSpec: KlickerThemeSpec = baseSpecForTheme(KlickerThemeId.ObsidianDark)

private val LocalKlickerColors = staticCompositionLocalOf { DefaultThemeSpec.colors }
private val LocalKlickerThemeSpec = staticCompositionLocalOf { DefaultThemeSpec }

/** Exposes whether OS reduced-motion (`ANIMATOR_DURATION_SCALE == 0f`) is active. */
public val LocalReducedMotion: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

public object KlickerThemeTokens {
    public val colors: KlickerColors
        @Composable
        @ReadOnlyComposable
        get() = LocalKlickerColors.current

    public val spec: KlickerThemeSpec
        @Composable
        @ReadOnlyComposable
        get() = LocalKlickerThemeSpec.current

    public val isDark: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalKlickerThemeSpec.current.isDark

    public val reducedMotion: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalReducedMotion.current
}

/** Root Compose theme resolving 5 Klicker themes, cosmetic palettes, reduced-motion crossfade, and system bar contrast. */
@Composable
public fun KlickerTheme(
    primaryArgb: Long = DefaultPrimaryArgb,
    accentArgb: Long = DefaultAccentArgb,
    darkTheme: Boolean = isSystemInDarkTheme(),
    themeMode: ThemeMode = ThemeMode.System,
    accentPaletteId: String = CosmeticCatalogue.DEFAULT_PALETTE_ID,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) { isReducedMotionEnabled(context) }

    val effectivePaletteId = if (accentPaletteId != CosmeticCatalogue.DEFAULT_PALETTE_ID) {
        accentPaletteId
    } else if (accentArgb != DefaultAccentArgb) {
        resolvePaletteIdByArgb(accentArgb)
    } else {
        CosmeticCatalogue.DEFAULT_PALETTE_ID
    }

    val resolvedSpec = remember(themeMode, darkTheme, effectivePaletteId) {
        resolveKlickerThemeSpec(
            themeMode = themeMode,
            systemDark = darkTheme,
            accentPaletteId = effectivePaletteId,
        )
    }

    val animatedScheme = animateColorScheme(resolvedSpec.colorScheme, reducedMotion)

    val view = LocalView.current
    if (!view.isInEditMode) {
        val useDarkIcons = !resolvedSpec.isDark
        SideEffect {
            val activity = view.context.findActivity() ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(activity.window, view)
            controller.isAppearanceLightStatusBars = useDarkIcons
            controller.isAppearanceLightNavigationBars = useDarkIcons
        }
    }

    CompositionLocalProvider(
        LocalKlickerColors provides resolvedSpec.colors,
        LocalKlickerThemeSpec provides resolvedSpec,
        LocalReducedMotion provides reducedMotion,
    ) {
        MaterialTheme(
            colorScheme = animatedScheme,
            typography = KlickerTypography,
            content = content,
        )
    }
}

@Composable
private fun animateColorScheme(target: ColorScheme, reducedMotion: Boolean): ColorScheme {
    if (reducedMotion) return target
    val spec: AnimationSpec<Color> = tween(durationMillis = THEME_CROSSFADE_MS)
    return target.copy(
        primary = animateColorAsState(target.primary, spec, label = "primary").value,
        onPrimary = animateColorAsState(target.onPrimary, spec, label = "onPrimary").value,
        primaryContainer = animateColorAsState(target.primaryContainer, spec, label = "primaryContainer").value,
        onPrimaryContainer = animateColorAsState(target.onPrimaryContainer, spec, label = "onPrimaryContainer").value,
        secondary = animateColorAsState(target.secondary, spec, label = "secondary").value,
        background = animateColorAsState(target.background, spec, label = "background").value,
        onBackground = animateColorAsState(target.onBackground, spec, label = "onBackground").value,
        surface = animateColorAsState(target.surface, spec, label = "surface").value,
        onSurface = animateColorAsState(target.onSurface, spec, label = "onSurface").value,
        surfaceVariant = animateColorAsState(target.surfaceVariant, spec, label = "surfaceVariant").value,
        onSurfaceVariant = animateColorAsState(target.onSurfaceVariant, spec, label = "onSurfaceVariant").value,
        surfaceContainerLowest = animateColorAsState(target.surfaceContainerLowest, spec, label = "scLowest").value,
        surfaceContainerLow = animateColorAsState(target.surfaceContainerLow, spec, label = "scLow").value,
        surfaceContainer = animateColorAsState(target.surfaceContainer, spec, label = "sc").value,
        surfaceContainerHigh = animateColorAsState(target.surfaceContainerHigh, spec, label = "scHigh").value,
        surfaceContainerHighest = animateColorAsState(target.surfaceContainerHighest, spec, label = "scHighest").value,
        outline = animateColorAsState(target.outline, spec, label = "outline").value,
        outlineVariant = animateColorAsState(target.outlineVariant, spec, label = "outlineVariant").value,
    )
}

private fun isReducedMotionEnabled(context: Context): Boolean = try {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) == 0f
} catch (_: SecurityException) {
    false
} catch (_: Throwable) {
    false
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
