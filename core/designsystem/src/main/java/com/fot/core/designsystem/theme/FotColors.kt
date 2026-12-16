package com.fot.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Obsidian Terminal colour tokens from P1 D07 §7.1.3.
 * Colour never carries meaning alone: every semantic colour is paired with text and an icon.
 */
@Immutable
data class FotColors(
    val canvas: Color,
    val surface: Color,
    val raised: Color,
    val overlay: Color,
    val borderSubtle: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val primary: Color,
    val primaryPressed: Color,
    val onPrimary: Color,
    val info: Color,
    val warning: Color,
    val danger: Color,
    val unknown: Color,
    val bull: Color,
    val bear: Color,
    val neutralData: Color,
    val chartGrid: Color,
    val chartCrosshair: Color,
    val sessionAsia: Color,
    val sessionLondon: Color,
    val sessionNewYork: Color,
    val focusRing: Color,
    val scrim: Color = Color(0xB3000000),
)

/** Dark-first "Obsidian Terminal" palette (D07 §7.1.3). */
val FotDarkColors = FotColors(
    canvas = Color(0xFF070B12),
    surface = Color(0xFF0E1622),
    raised = Color(0xFF152132),
    overlay = Color(0xFF1B2A3F),
    borderSubtle = Color(0xFF223247),
    borderStrong = Color(0xFF36506F),
    textPrimary = Color(0xFFEAF2FB),
    textSecondary = Color(0xFF9FB0C3),
    textMuted = Color(0xFF74879C),
    primary = Color(0xFF52E0C2),
    primaryPressed = Color(0xFF3BC8AB),
    onPrimary = Color(0xFF03110D),
    info = Color(0xFF6FB6FF),
    warning = Color(0xFFF5B84B),
    danger = Color(0xFFFF6374),
    unknown = Color(0xFFB99CFF),
    bull = Color(0xFF2BD6A4),
    bear = Color(0xFFFF6B7A),
    neutralData = Color(0xFF9FB0C3),
    chartGrid = Color(0xFF172536),
    chartCrosshair = Color(0xFFA9BDD3),
    sessionAsia = Color(0x331E3A4A),
    sessionLondon = Color(0x332A4D5C),
    sessionNewYork = Color(0x3331425E),
    focusRing = Color(0xFF52E0C2),
)

/**
 * High-contrast variant: same semantic names, stronger borders and brighter text.
 * P1 D07 excluded a light theme from scope, so no light theme is shipped in Phase 2.
 */
val FotHighContrastColors = FotColors(
    canvas = Color(0xFF020408),
    surface = Color(0xFF0A0F17),
    raised = Color(0xFF111B2A),
    overlay = Color(0xFF17263A),
    borderSubtle = Color(0xFF4C6584),
    borderStrong = Color(0xFF8FB0D4),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFD3DEEB),
    textMuted = Color(0xFFB4C3D4),
    primary = Color(0xFF7BFFE4),
    primaryPressed = Color(0xFF5CE8CC),
    onPrimary = Color(0xFF00110D),
    info = Color(0xFF9CCBFF),
    warning = Color(0xFFFFCC6B),
    danger = Color(0xFFFF8A97),
    unknown = Color(0xFFD2BCFF),
    bull = Color(0xFF5BF0C2),
    bear = Color(0xFFFF8C98),
    neutralData = Color(0xFFD3DEEB),
    chartGrid = Color(0xFF24364C),
    chartCrosshair = Color(0xFFEAF2FB),
    sessionAsia = Color(0x552A5A70),
    sessionLondon = Color(0x553C6A7E),
    sessionNewYork = Color(0x55445C82),
    focusRing = Color(0xFF7BFFE4),
    scrim = Color(0xCC000000),
)

enum class FotAppearance(val label: String) {
    OBSIDIAN_DARK("Obsidian Terminal (dark)"),
    HIGH_CONTRAST("High contrast"),
}

fun FotAppearance.colors(): FotColors = when (this) {
    FotAppearance.OBSIDIAN_DARK -> FotDarkColors
    FotAppearance.HIGH_CONTRAST -> FotHighContrastColors
}
