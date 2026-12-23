package com.fot.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * V5 D01 — one token model for the whole app (`fot-v5/06 §1–§4, §8, §10`).
 *
 * Every colour, type style, spacing, radius, elevation, motion and breakpoint value is read through
 * [FotTokens], provided by [LocalFotTokens]. Since V5 D02 the whole app, the Institutional Terminal
 * included, renders from [ObsidianTokens] (or [ObsidianHighContrastTokens]). [LegacyP2Tokens] and
 * [LegacyInstitutionalTokens] keep the pre-D02 values for the D01 equality tests only.
 */

/** Colour roles (`06 §1.1–§1.2`). Semantic colours are always paired with a text label or an icon. */
@Immutable
data class FotColorTokens(
    val canvas: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceOverlay: Color,
    val borderSubtle: Color,
    val borderStrong: Color,
    val borderControl: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val textDisabled: Color,
    val accent: Color,
    val accentPressed: Color,
    val accentSubtle: Color,
    val onAccent: Color,
    val positive: Color,
    val positiveSubtle: Color,
    val negative: Color,
    val negativeSubtle: Color,
    val warning: Color,
    val warningSubtle: Color,
    val info: Color,
    val infoSubtle: Color,
    val unknown: Color,
    val unknownSubtle: Color,
    val synthetic: Color,
    val focusRing: Color,
    val scrim: Color,
)

/** Chart palette (`06 §1.3`). */
@Immutable
data class FotChartTokens(
    val background: Color,
    val grid: Color,
    val crosshair: Color,
    val upCandle: Color,
    val downCandle: Color,
    val neutralData: Color,
    val bid: Color,
    val ask: Color,
    val poc: Color,
    val valueArea: Color,
    val hvn: Color,
    val lvn: Color,
    val cvd: Color,
    val vwap: Color,
    val footprintBidBackground: Color,
    val footprintAskBackground: Color,
    val bigTradeBuy: Color,
    val bigTradeSell: Color,
    val heatmapBid: Color,
    val heatmapAsk: Color,
    val sessionLevel: Color,
    val structure: Color,
    val approximation: Color,
    val sessionAsia: Color,
    val sessionLondon: Color,
    val sessionNewYork: Color,
)

/**
 * Type roles (`06 §2`). [material] is the Material 3 slot set handed to `MaterialTheme`, so text that
 * reads `MaterialTheme.typography` keeps rendering from the same instance.
 */
@Immutable
data class FotTypeTokens(
    val display: TextStyle,
    val title: TextStyle,
    val section: TextStyle,
    val body: TextStyle,
    val bodyDense: TextStyle,
    val label: TextStyle,
    val caption: TextStyle,
    val numeric: TextStyle,
    val numericDense: TextStyle,
    val numericLarge: TextStyle,
    val numericHero: TextStyle,
    val chartAxis: TextStyle,
    val material: Typography,
)

/** Spacing scale (`06 §3`); `space1` is for hairline offsets only. */
@Immutable
data class FotSpaceTokens(
    val space0: Dp = 0.dp,
    val space1: Dp = 2.dp,
    val space2: Dp = 4.dp,
    val space3: Dp = 8.dp,
    val space4: Dp = 12.dp,
    val space5: Dp = 16.dp,
    val space6: Dp = 24.dp,
    val space7: Dp = 32.dp,
    val space8: Dp = 48.dp,
    val space9: Dp = 64.dp,
    val touchTarget: Dp,
    val rowDense: Dp = 28.dp,
    val rowDefault: Dp = 36.dp,
    val rowComfortable: Dp = 44.dp,
)

@Immutable
data class FotRadiusTokens(
    val tight: Dp,
    val control: Dp,
    val panel: Dp,
    val sheet: Dp,
)

@Immutable
data class FotElevationTokens(
    val none: Dp = 0.dp,
    val hairline: Dp = 0.5.dp,
    val raised: Dp = 2.dp,
    val overlay: Dp = 6.dp,
)

/**
 * Motion durations in milliseconds (`06 §8`). Data values never animate; callers pass 0 when
 * animations are disabled ([effective]).
 */
@Immutable
data class FotMotionTokens(
    val instantMs: Int = 0,
    val fastMs: Int = 120,
    val mediumMs: Int = 160,
    val slowMs: Int = 240,
    val highlightMs: Int = 420,
    val workspaceTransitionMs: Int = 140,
    val profileUpdateMs: Int = 180,
    val skeletonShimmerMs: Int = 900,
) {
    fun effective(baseMs: Int, animationsEnabled: Boolean): Int = if (animationsEnabled) baseMs else 0
}

/** Breakpoints and reference dimensions (`06 §4`). */
@Immutable
data class FotLayoutTokens(
    val mediumMinDp: Int,
    val expandedMinDp: Int,
    val workspaceExpandedMinDp: Int,
    val navRailWidth: Dp = 72.dp,
    val watchlistWidth: Dp = 236.dp,
    val intelligencePanelWidth: Dp = 360.dp,
    val globalHeaderHeight: Dp = 56.dp,
    val topBarHeight: Dp = 42.dp,
    /** V5 N02: global shell bars. Chrome budget (`N02 §8`): Compact ≤ 15%, Expanded ≤ 10% of the viewport height. */
    val shellTopBarHeight: Dp = 48.dp,
    val shellStatusBarCompactHeight: Dp = 16.dp,
    val shellStatusBarHeight: Dp = 24.dp,
    val shellBottomBarHeight: Dp = 56.dp,
    val workspaceStripHeight: Dp = 36.dp,
    val panelMinWidth: Dp = 260.dp,
    val panelDefaultWidth: Dp = 316.dp,
    val panelMaxWidth: Dp = 420.dp,
    val compactPanelWidth: Dp = 248.dp,
)

/** The single token set read by every screen. */
@Immutable
data class FotTokens(
    val name: String,
    val colors: FotColorTokens,
    val chart: FotChartTokens,
    val type: FotTypeTokens,
    val space: FotSpaceTokens,
    val radius: FotRadiusTokens,
    val elevation: FotElevationTokens = FotElevationTokens(),
    val motion: FotMotionTokens = FotMotionTokens(),
    val layout: FotLayoutTokens,
    /** Light and glass (V5-DEC-09). Without light all surfaces are flat, as in the sets before it. */
    val fx: FotFxTokens = FotFxTokens.flat(colors),
) {
    /**
     * The pre-D01 [FotColors] view of these tokens, for the deprecated `FotTheme.tokens.colors` accessor.
     * Built once per instance; every field maps one-to-one (`06 §10`).
     */
    val legacyColors: FotColors by lazy(LazyThreadSafetyMode.PUBLICATION) {
        FotColors(
            canvas = colors.canvas,
            surface = colors.surface,
            raised = colors.surfaceRaised,
            overlay = colors.surfaceOverlay,
            borderSubtle = colors.borderSubtle,
            borderStrong = colors.borderStrong,
            textPrimary = colors.textPrimary,
            textSecondary = colors.textSecondary,
            textMuted = colors.textMuted,
            primary = colors.accent,
            primaryPressed = colors.accentPressed,
            onPrimary = colors.onAccent,
            info = colors.info,
            warning = colors.warning,
            danger = colors.negative,
            unknown = colors.unknown,
            bull = chart.upCandle,
            bear = chart.downCandle,
            neutralData = chart.neutralData,
            chartGrid = chart.grid,
            chartCrosshair = chart.crosshair,
            sessionAsia = chart.sessionAsia,
            sessionLondon = chart.sessionLondon,
            sessionNewYork = chart.sessionNewYork,
            focusRing = colors.focusRing,
            scrim = colors.scrim,
        )
    }
}

/** Defaults to [ObsidianTokens] so previews and tests outside `FotTheme` never crash. */
val LocalFotTokens = staticCompositionLocalOf { ObsidianTokens }

// ------------------------------------------------------------------------------------------------
// Legacy P2 instance (from FotColors, FotTypography, FotTextStyles, FotSpacing, FotRadii)
// ------------------------------------------------------------------------------------------------

private val P2Space = FotSpaceTokens(touchTarget = 48.dp)
private val P2Radius = FotRadiusTokens(tight = 6.dp, control = 8.dp, panel = 12.dp, sheet = 20.dp)
private val P2Layout = FotLayoutTokens(mediumMinDp = 600, expandedMinDp = 1024, workspaceExpandedMinDp = 1080)

private val P2Type = FotTypeTokens(
    display = FotTypography.displayLarge,
    title = FotTypography.titleLarge,
    section = FotTypography.labelSmall,
    body = FotTypography.bodyMedium,
    bodyDense = FotTypography.bodySmall,
    label = FotTypography.labelMedium,
    caption = FotTypography.labelSmall,
    numeric = FotTextStyles.numeric,
    numericDense = FotTextStyles.numericSmall,
    numericLarge = FotTextStyles.numericLarge,
    numericHero = FotTextStyles.numericHero,
    chartAxis = FotTextStyles.numericSmall,
    material = FotTypography,
)

private fun p2Tokens(name: String, c: FotColors): FotTokens = FotTokens(
    name = name,
    colors = FotColorTokens(
        canvas = c.canvas,
        surface = c.surface,
        surfaceRaised = c.raised,
        surfaceOverlay = c.overlay,
        borderSubtle = c.borderSubtle,
        borderStrong = c.borderStrong,
        borderControl = c.borderStrong,
        textPrimary = c.textPrimary,
        textSecondary = c.textSecondary,
        textMuted = c.textMuted,
        textDisabled = c.textMuted,
        accent = c.primary,
        accentPressed = c.primaryPressed,
        accentSubtle = c.primary.copy(alpha = 0.18f),
        onAccent = c.onPrimary,
        positive = c.bull,
        positiveSubtle = c.bull.copy(alpha = 0.13f),
        negative = c.danger,
        negativeSubtle = c.danger.copy(alpha = 0.13f),
        warning = c.warning,
        warningSubtle = c.warning.copy(alpha = 0.13f),
        info = c.info,
        infoSubtle = c.info.copy(alpha = 0.13f),
        unknown = c.unknown,
        unknownSubtle = c.unknown.copy(alpha = 0.13f),
        synthetic = c.unknown,
        focusRing = c.focusRing,
        scrim = c.scrim,
    ),
    chart = FotChartTokens(
        background = c.canvas,
        grid = c.chartGrid,
        crosshair = c.chartCrosshair,
        upCandle = c.bull,
        downCandle = c.bear,
        neutralData = c.neutralData,
        // V5 C01: order-flow roles follow the `06 §1.3` palette (ask and VWAP off gold; POC keeps the accent).
        bid = FotChartPalette.bid,
        ask = FotChartPalette.ask,
        poc = c.primary,
        valueArea = FotChartPalette.valueArea,
        hvn = c.bull.copy(alpha = 0.8f),
        lvn = c.warning.copy(alpha = 0.8f),
        cvd = FotChartPalette.cvd,
        vwap = FotChartPalette.vwap,
        footprintBidBackground = FotChartPalette.bid.copy(alpha = 0.2f),
        footprintAskBackground = FotChartPalette.ask.copy(alpha = 0.2f),
        bigTradeBuy = c.bull,
        bigTradeSell = c.bear,
        heatmapBid = FotChartPalette.bid,
        heatmapAsk = FotChartPalette.ask,
        sessionLevel = FotChartPalette.sessionLevel,
        structure = FotChartPalette.structure,
        approximation = FotChartPalette.approximation,
        sessionAsia = c.sessionAsia,
        sessionLondon = c.sessionLondon,
        sessionNewYork = c.sessionNewYork,
    ),
    type = P2Type,
    space = P2Space,
    radius = P2Radius,
    layout = P2Layout,
)

/** Today's P2 Obsidian Terminal values (`FotDarkColors` and friends), unchanged. */
val LegacyP2Tokens: FotTokens = p2Tokens("legacy-p2", FotDarkColors)

/** Today's P2 high-contrast values (`FotHighContrastColors`), unchanged. */
val LegacyP2HighContrastTokens: FotTokens = p2Tokens("legacy-p2-high-contrast", FotHighContrastColors)

// ------------------------------------------------------------------------------------------------
// Legacy Institutional Terminal instance (from FotInstitutionalTokens), unchanged values
// ------------------------------------------------------------------------------------------------

private val LegacyInstitutionalColorValues = FotInstitutionalColors()
private val LegacyInstitutionalChartValues = InstitutionalChartPalette()
private val LegacyInstitutionalTypeValues = InstitutionalTypography()

val LegacyInstitutionalTokens: FotTokens = FotTokens(
    name = "legacy-institutional",
    colors = with(LegacyInstitutionalColorValues) {
        FotColorTokens(
            canvas = deepObsidian,
            surface = graphite,
            surfaceRaised = charcoal,
            surfaceOverlay = raisedCharcoal,
            borderSubtle = hairline,
            borderStrong = hairlineStrong,
            borderControl = hairlineStrong,
            textPrimary = softWhite,
            textSecondary = coolGrey,
            textMuted = mutedGrey,
            textDisabled = mutedGrey,
            accent = fotGold,
            accentPressed = fotGoldPressed,
            accentSubtle = fotGoldSoft,
            onAccent = onGold,
            positive = emerald,
            positiveSubtle = emeraldSoft,
            negative = crimson,
            negativeSubtle = crimsonSoft,
            warning = amber,
            warningSubtle = amberSoft,
            info = blue,
            infoSubtle = blueSoft,
            unknown = slate,
            unknownSubtle = slateSoft,
            synthetic = slate,
            focusRing = fotGold,
            scrim = Color(0xB3000000),
        )
    },
    chart = with(LegacyInstitutionalChartValues) {
        FotChartTokens(
            background = background,
            grid = grid,
            crosshair = crosshair,
            upCandle = upCandle,
            downCandle = downCandle,
            neutralData = structure,
            bid = bid,
            ask = ask,
            poc = poc,
            valueArea = vahVal,
            hvn = hvn,
            lvn = lvn,
            cvd = cvd,
            vwap = vwap,
            footprintBidBackground = footprintBidBg,
            footprintAskBackground = footprintAskBg,
            bigTradeBuy = bigTradeBuy,
            bigTradeSell = bigTradeSell,
            heatmapBid = heatmapBid,
            heatmapAsk = heatmapAsk,
            sessionLevel = sessionLevel,
            structure = structure,
            approximation = sessionLevel,
            sessionAsia = Color.Transparent,
            sessionLondon = Color.Transparent,
            sessionNewYork = Color.Transparent,
        )
    },
    type = with(LegacyInstitutionalTypeValues) {
        FotTypeTokens(
            display = screenTitle,
            title = screenTitle,
            section = sectionTitle,
            body = body,
            bodyDense = compactLabel,
            label = compactLabel,
            caption = microLabel,
            numeric = priceMono,
            numericDense = priceMonoCompact,
            numericLarge = metricMono,
            numericHero = metricMono,
            chartAxis = monoTiny,
            material = FotTypography,
        )
    },
    space = FotSpaceTokens(touchTarget = 44.dp),
    radius = FotRadiusTokens(tight = 3.dp, control = 5.dp, panel = 7.dp, sheet = 14.dp),
    layout = P2Layout,
)

// ------------------------------------------------------------------------------------------------
// Unified Obsidian instance (`06` values) — provided app-wide since V5 D02
// ------------------------------------------------------------------------------------------------

private val ObsidianType = FotTypeTokens(
    display = TextStyle(fontFamily = SpaceGrotesk, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 34.sp),
    title = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp),
    section = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.4.sp),
    body = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodyDense = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    label = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    caption = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp),
    numeric = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum"),
    numericDense = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Normal, fontSize = 11.sp, lineHeight = 14.sp, fontFeatureSettings = "tnum"),
    numericLarge = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp, fontFeatureSettings = "tnum"),
    numericHero = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, fontFeatureSettings = "tnum"),
    chartAxis = TextStyle(fontFamily = JetBrainsMono, fontWeight = FontWeight.Normal, fontSize = 10.sp, lineHeight = 12.sp, fontFeatureSettings = "tnum"),
    material = FotTypography,
)

private val ObsidianPositive = Color(0xFF2BB673)
private val ObsidianNegative = Color(0xFFF0646F)
private val ObsidianWarning = Color(0xFFF08A3C)
private val ObsidianInfo = Color(0xFF6AA8E0)
private val ObsidianUnknown = Color(0xFF93A0AD)
private val ObsidianAccent = Color(0xFFD4AF37)

/** The unified `06 §1` Obsidian values, provided app-wide by `FotTheme` (V5 D02). */
val ObsidianTokens: FotTokens = FotTokens(
    name = "obsidian",
    colors = FotColorTokens(
        canvas = Color(0xFF07090C),
        surface = Color(0xFF101419),
        surfaceRaised = Color(0xFF171C22),
        surfaceOverlay = Color(0xFF1E252D),
        borderSubtle = Color(0xFF252E37),
        borderStrong = Color(0xFF35414D),
        borderControl = Color(0xFF66727E),
        textPrimary = Color(0xFFE9EDF2),
        textSecondary = Color(0xFF9AA6B2),
        textMuted = Color(0xFF8A95A0),
        textDisabled = Color(0xFF5E6A77),
        accent = ObsidianAccent,
        accentPressed = Color(0xFFB8962B),
        accentSubtle = ObsidianAccent.copy(alpha = 0.20f),
        onAccent = Color(0xFF15120A),
        positive = ObsidianPositive,
        positiveSubtle = ObsidianPositive.copy(alpha = 0.13f),
        negative = ObsidianNegative,
        negativeSubtle = ObsidianNegative.copy(alpha = 0.13f),
        warning = ObsidianWarning,
        warningSubtle = ObsidianWarning.copy(alpha = 0.13f),
        info = ObsidianInfo,
        infoSubtle = ObsidianInfo.copy(alpha = 0.13f),
        unknown = ObsidianUnknown,
        unknownSubtle = ObsidianUnknown.copy(alpha = 0.13f),
        synthetic = Color(0xFFB99CFF),
        focusRing = ObsidianAccent,
        scrim = Color(0xB3000000),
    ),
    chart = FotChartTokens(
        background = FotChartPalette.background,
        grid = FotChartPalette.grid,
        crosshair = FotChartPalette.crosshair,
        upCandle = ObsidianPositive,
        downCandle = ObsidianNegative,
        neutralData = Color(0xFF9AA6B2),
        bid = FotChartPalette.bid,
        ask = FotChartPalette.ask,
        poc = ObsidianAccent,
        valueArea = FotChartPalette.valueArea,
        hvn = ObsidianPositive.copy(alpha = 0.8f),
        lvn = ObsidianWarning.copy(alpha = 0.8f),
        cvd = FotChartPalette.cvd,
        vwap = FotChartPalette.vwap,
        footprintBidBackground = FotChartPalette.bid.copy(alpha = 0.2f),
        footprintAskBackground = FotChartPalette.ask.copy(alpha = 0.2f),
        bigTradeBuy = ObsidianPositive,
        bigTradeSell = ObsidianNegative,
        heatmapBid = FotChartPalette.bid,
        heatmapAsk = FotChartPalette.ask,
        sessionLevel = FotChartPalette.sessionLevel,
        structure = FotChartPalette.structure,
        approximation = FotChartPalette.approximation,
        sessionAsia = Color(0x331E3A4A),
        sessionLondon = Color(0x332A4D5C),
        sessionNewYork = Color(0x3331425E),
    ),
    type = ObsidianType,
    space = FotSpaceTokens(touchTarget = 48.dp),
    radius = FotRadiusTokens(tight = 4.dp, control = 6.dp, panel = 8.dp, sheet = 16.dp),
    motion = FotMotionTokens(workspaceTransitionMs = 160, profileUpdateMs = 160),
    layout = FotLayoutTokens(mediumMinDp = 600, expandedMinDp = 840, workspaceExpandedMinDp = 1200),
    fx = AuroraFx,
)

/**
 * High-contrast Obsidian (`06 §1.4`): same roles, brighter secondary and muted text, borders two steps
 * stronger, a stronger chart grid and crosshair. Applied to the whole app, the Institutional Terminal
 * included.
 */
val ObsidianHighContrastTokens: FotTokens = ObsidianTokens.copy(
    name = "obsidian-high-contrast",
    colors = ObsidianTokens.colors.copy(
        canvas = Color(0xFF020306),
        textPrimary = Color(0xFFFFFFFF),
        textSecondary = Color(0xFFD3DEEB),
        textMuted = Color(0xFFB4C3D4),
        textDisabled = Color(0xFF8A95A0),
        borderSubtle = Color(0xFF4E5A66),
        borderStrong = Color(0xFF7F8C99),
        borderControl = Color(0xFFA3AEB9),
        scrim = Color(0xCC000000),
    ),
    chart = ObsidianTokens.chart.copy(
        grid = Color(0xFF24364C),
        crosshair = Color(0xFFEAF2FB),
    ),
).let { it.copy(fx = FotFxTokens.flat(it.colors)) }

fun FotAppearance.tokens(): FotTokens = when (this) {
    FotAppearance.OBSIDIAN_DARK -> ObsidianTokens
    FotAppearance.HIGH_CONTRAST -> ObsidianHighContrastTokens
}
