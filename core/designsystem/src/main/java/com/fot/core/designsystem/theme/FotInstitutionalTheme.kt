package com.fot.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * P2.3.1 institutional terminal tokens: Deep Obsidian, Graphite, Charcoal, Soft White, Cool Grey
 * and a restrained FOT gold accent. Semantic colours are always paired with text/icon labels.
 */
@Immutable
data class FotInstitutionalColors(
    val deepObsidian: Color = Color(0xFF07090C),
    val graphite: Color = Color(0xFF101419),
    val charcoal: Color = Color(0xFF171C22),
    val raisedCharcoal: Color = Color(0xFF1E252D),
    val softWhite: Color = Color(0xFFE9EDF2),
    val coolGrey: Color = Color(0xFF9AA6B2),
    val mutedGrey: Color = Color(0xFF68737E),
    val hairline: Color = Color(0xFF252E37),
    val hairlineStrong: Color = Color(0xFF35414D),
    val fotGold: Color = Color(0xFFD4AF37),
    val fotGoldPressed: Color = Color(0xFFB8962B),
    val fotGoldSoft: Color = Color(0x33D4AF37),
    val onGold: Color = Color(0xFF15120A),
    val emerald: Color = Color(0xFF2BB673),
    val emeraldSoft: Color = Color(0x222BB673),
    val crimson: Color = Color(0xFFE0525E),
    val crimsonSoft: Color = Color(0x22E0525E),
    val slate: Color = Color(0xFF7C8A99),
    val slateSoft: Color = Color(0x227C8A99),
    val amber: Color = Color(0xFFE0A43A),
    val amberSoft: Color = Color(0x22E0A43A),
    val blue: Color = Color(0xFF5B9BD5),
    val blueSoft: Color = Color(0x225B9BD5),
)

private val InstitutionalColorSource = FotInstitutionalColors()

/**
 * V5 C01: a deprecated alias of the chart palette. It holds no colour literals: every value comes
 * from [FotChartPalette] (the `06 §1.3` roles) or the institutional colour roles.
 */
@Deprecated("V5 C01: read FotTheme.tokens.chart (FotChartTokens); the chart canvas uses one palette in every shell.")
@Immutable
data class InstitutionalChartPalette(
    val background: Color = FotChartPalette.background,
    val grid: Color = FotChartPalette.grid,
    val crosshair: Color = FotChartPalette.crosshair,
    val upCandle: Color = InstitutionalColorSource.emerald,
    val downCandle: Color = InstitutionalColorSource.crimson,
    val bid: Color = FotChartPalette.bid,
    val ask: Color = FotChartPalette.ask,
    val poc: Color = InstitutionalColorSource.fotGold,
    val vahVal: Color = FotChartPalette.valueArea,
    val hvn: Color = InstitutionalColorSource.emerald.copy(alpha = 0.8f),
    val lvn: Color = InstitutionalColorSource.amber.copy(alpha = 0.8f),
    val cvd: Color = FotChartPalette.cvd,
    val vwap: Color = FotChartPalette.vwap,
    val footprintBidBg: Color = FotChartPalette.bid.copy(alpha = 0.2f),
    val footprintAskBg: Color = FotChartPalette.ask.copy(alpha = 0.2f),
    val bigTradeBuy: Color = InstitutionalColorSource.emerald,
    val bigTradeSell: Color = InstitutionalColorSource.crimson,
    val heatmapBid: Color = FotChartPalette.bid,
    val heatmapAsk: Color = FotChartPalette.ask,
    val sessionLevel: Color = FotChartPalette.sessionLevel,
    val structure: Color = FotChartPalette.structure,
)

@Immutable
data class InstitutionalTypography(
    val screenTitle: TextStyle = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 22.sp, letterSpacing = 0.1.sp),
    val sectionTitle: TextStyle = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp),
    val body: TextStyle = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 11.sp, lineHeight = 15.sp),
    val compactLabel: TextStyle = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 9.5.sp, lineHeight = 12.sp, letterSpacing = 0.2.sp),
    val microLabel: TextStyle = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 8.5.sp, lineHeight = 11.sp, letterSpacing = 0.3.sp),
    val priceMono: TextStyle = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 15.sp, fontFeatureSettings = "tnum"),
    val priceMonoCompact: TextStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp, fontFeatureSettings = "tnum"),
    val metricMono: TextStyle = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum"),
    val monoTiny: TextStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 8.sp, lineHeight = 10.sp, fontFeatureSettings = "tnum"),
)

/** Compact institutional spacing; keeps the chart dominant and side panels dense but readable. */
object InstitutionalSpacing {
    val xxs: Dp = 2.dp
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 24.dp
    val topBarHeight: Dp = 42.dp
    val workspaceStripHeight: Dp = 36.dp
    val panelMinWidth: Dp = 260.dp
    val panelDefaultWidth: Dp = 316.dp
    val panelMaxWidth: Dp = 420.dp
    val compactPanelWidth: Dp = 248.dp
    val touchTarget: Dp = 44.dp
}

object InstitutionalRadii {
    val tight: Dp = 3.dp
    val control: Dp = 5.dp
    val panel: Dp = 7.dp
    val sheet: Dp = 14.dp
}

object InstitutionalElevation {
    val none: Dp = 0.dp
    val hairline: Dp = 0.5.dp
    val raised: Dp = 2.dp
    val overlay: Dp = 6.dp
}

@Immutable
data class DataQualityVisual(val label: String, val tone: String, val description: String)

/** Pre-D01 static accessor; its values are the source of [LegacyInstitutionalTokens]. */
@Deprecated(
    "Read from FotTheme.tokens (or LegacyInstitutionalTokens where no composition is available): " +
        "deepObsidian → colors.canvas, graphite → colors.surface, fotGold → colors.accent, emerald → colors.positive, " +
        "crimson → colors.negative, amber → colors.warning, slate → colors.unknown, monoTiny → type.chartAxis.",
    ReplaceWith("LegacyInstitutionalTokens", "com.fot.core.designsystem.theme.LegacyInstitutionalTokens"),
)
object FotInstitutionalTokens {
    val colors: FotInstitutionalColors = FotInstitutionalColors()
    val chart: InstitutionalChartPalette = InstitutionalChartPalette()
    val type: InstitutionalTypography = InstitutionalTypography()
    val spacing: InstitutionalSpacing = InstitutionalSpacing
    val radii: InstitutionalRadii = InstitutionalRadii
    val elevation: InstitutionalElevation = InstitutionalElevation

    val dataQuality: Map<String, DataQualityVisual> = mapOf(
        "VERIFIED" to DataQualityVisual("Verified", "emerald", "Verified against explicit evidence/provenance."),
        "GOOD" to DataQualityVisual("Good", "emerald", "Complete provider data with no known integrity degradation."),
        "DEGRADED" to DataQualityVisual("Degraded", "amber", "Usable with caveats: duplicates, gaps, unknown sides, proxy or synthetic source."),
        "UNKNOWN" to DataQualityVisual("Unknown", "slate", "Insufficient evidence; never treated as passing."),
        "UNAVAILABLE" to DataQualityVisual("Unavailable", "crimson", "Source data missing; nothing fabricated."),
    )

    val statusIndicatorColors: Map<String, Color> get() = mapOf(
        "verified" to colors.emerald,
        "good" to colors.emerald,
        "degraded" to colors.amber,
        "unknown" to colors.slate,
        "unavailable" to colors.crimson,
        "warning" to colors.amber,
        "blocked" to colors.crimson,
        "pass" to colors.emerald,
        "info" to colors.blue,
        "gold" to colors.fotGold,
    )

    /** Reduced-motion aware durations (milliseconds); callers set 0 when animations are disabled. */
    object Motion {
        const val WORKSPACE_TRANSITION_MS = 140
        const val PANEL_EXPAND_MS = 160
        const val LAYER_FADE_MS = 120
        const val PROFILE_UPDATE_MS = 180
        const val BIG_TRADE_HIGHLIGHT_MS = 420
        const val SKELETON_SHIMMER_MS = 900
        fun effective(baseMs: Int, animationsEnabled: Boolean): Int = if (animationsEnabled) baseMs else 0
    }
}
