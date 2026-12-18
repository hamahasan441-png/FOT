package com.fot.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/** Access FOT tokens through [FotTheme.tokens] (V5 D01). */
object FotTheme {
    /** The one token set for the current subtree (colours, chart, type, space, radius, elevation, motion, layout). */
    val tokens: FotTokens
        @Composable @ReadOnlyComposable get() = LocalFotTokens.current

    /** Pre-D01 colour view, read from [LocalFotTokens]. */
    @Deprecated(
        "Read colours from FotTheme.tokens.colors (raised → surfaceRaised, overlay → surfaceOverlay, primary → accent, " +
            "onPrimary → onAccent, danger → negative, bull → positive) or FotTheme.tokens.chart (bear → downCandle, chartGrid → grid).",
        ReplaceWith("FotTheme.tokens.colors"),
    )
    val colors: FotColors
        @Composable @ReadOnlyComposable get() = LocalFotTokens.current.legacyColors
}

/** Provides [tokens] to [content] without touching the Material theme (used for nested token sets such as the Institutional Terminal). */
@Composable
fun FotTokensProvider(tokens: FotTokens, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalFotTokens provides tokens, content = content)
}

@Composable
fun FotTheme(
    appearance: FotAppearance = FotAppearance.OBSIDIAN_DARK,
    content: @Composable () -> Unit,
) {
    val tokens = appearance.tokens()
    val colors = tokens.colors
    val materialScheme: ColorScheme = androidx.compose.material3.darkColorScheme(
        primary = colors.accent,
        onPrimary = colors.onAccent,
        primaryContainer = colors.accentSubtle,
        onPrimaryContainer = colors.textPrimary,
        secondary = colors.info,
        onSecondary = colors.canvas,
        secondaryContainer = colors.surfaceOverlay,
        onSecondaryContainer = colors.textPrimary,
        tertiary = colors.unknown,
        onTertiary = colors.canvas,
        background = colors.canvas,
        onBackground = colors.textPrimary,
        surface = colors.surface,
        onSurface = colors.textPrimary,
        surfaceVariant = colors.surfaceRaised,
        onSurfaceVariant = colors.textSecondary,
        outline = colors.borderSubtle,
        outlineVariant = colors.borderSubtle,
        error = colors.negative,
        onError = Color(0xFF1A0508),
        surfaceContainerLowest = colors.canvas,
        surfaceContainerLow = colors.surface,
        surfaceContainer = colors.surface,
        surfaceContainerHigh = colors.surfaceRaised,
        surfaceContainerHighest = colors.surfaceOverlay,
        scrim = colors.scrim,
    )
    CompositionLocalProvider(LocalFotTokens provides tokens) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = tokens.type.material,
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
