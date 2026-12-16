package com.fot.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

val LocalFotColors = staticCompositionLocalOf { FotDarkColors }

/** Access FOT tokens through FotTheme.colors, FotTheme.typography, FotTheme.shapes. */
object FotTheme {
    val colors: FotColors
        @Composable @ReadOnlyComposable get() = LocalFotColors.current
}

@Composable
fun FotTheme(
    appearance: FotAppearance = FotAppearance.OBSIDIAN_DARK,
    content: @Composable () -> Unit,
) {
    val colors = appearance.colors()
    val materialScheme: ColorScheme = androidx.compose.material3.darkColorScheme(
        primary = colors.primary,
        onPrimary = colors.onPrimary,
        primaryContainer = colors.primary.copy(alpha = 0.18f),
        onPrimaryContainer = colors.textPrimary,
        secondary = colors.info,
        onSecondary = colors.canvas,
        secondaryContainer = colors.overlay,
        onSecondaryContainer = colors.textPrimary,
        tertiary = colors.unknown,
        onTertiary = colors.canvas,
        background = colors.canvas,
        onBackground = colors.textPrimary,
        surface = colors.surface,
        onSurface = colors.textPrimary,
        surfaceVariant = colors.raised,
        onSurfaceVariant = colors.textSecondary,
        outline = colors.borderSubtle,
        outlineVariant = colors.borderSubtle,
        error = colors.danger,
        onError = Color(0xFF1A0508),
        surfaceContainerLowest = colors.canvas,
        surfaceContainerLow = colors.surface,
        surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.raised,
        surfaceContainerHighest = colors.overlay,
        scrim = colors.scrim,
    )
    CompositionLocalProvider(LocalFotColors provides colors) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = FotTypography,
            shapes = FotShapes,
            content = content,
        )
    }
}

/** WCAG 2.2 relative luminance contrast (sRGB). */
object FotContrast {
    fun relativeLuminance(color: Color): Double = color.luminance().toDouble()

    fun ratio(foreground: Color, background: Color): Double {
        val a = relativeLuminance(foreground)
        val b = relativeLuminance(background)
        val lighter = maxOf(a, b)
        val darker = minOf(a, b)
        return (lighter + 0.05) / (darker + 0.05)
    }

    const val AA_NORMAL = 4.5
    const val AA_LARGE = 3.0
}

/** True when the platform reports dark mode. FOT is dark-first; no light palette is shipped in Phase 2. */
@Composable
fun isFotDarkPreferred(): Boolean = isSystemInDarkTheme()
