@file:Suppress("DEPRECATION")

package com.fot.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotBreakpoints
import com.fot.core.designsystem.theme.FotDarkColors
import com.fot.core.designsystem.theme.FotHighContrastColors
import com.fot.core.designsystem.theme.FotInstitutionalTokens
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTokens
import com.fot.core.designsystem.theme.FotTypography
import com.fot.core.designsystem.theme.LegacyInstitutionalTokens
import com.fot.core.designsystem.theme.LegacyP2HighContrastTokens
import com.fot.core.designsystem.theme.LegacyP2Tokens
import com.fot.core.designsystem.theme.ObsidianTokens
import com.fot.core.designsystem.theme.tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** V5 D01: the legacy token instances equal the old constants field by field; Obsidian equals `06`. */
class FotTokensTest {

    @Test
    fun legacyP2ColorsRoundTripToTheOldPalettesExactly() {
        assertEquals(FotDarkColors, LegacyP2Tokens.legacyColors)
        assertEquals(FotHighContrastColors, LegacyP2HighContrastTokens.legacyColors)
        assertSame(LegacyP2Tokens, FotAppearance.OBSIDIAN_DARK.tokens())
        assertSame(LegacyP2HighContrastTokens, FotAppearance.HIGH_CONTRAST.tokens())
    }

    @Test
    fun legacyP2ColorRolesMapOneToOne() {
        val c = LegacyP2Tokens.colors
        val old = FotDarkColors
        assertEquals(old.canvas, c.canvas)
        assertEquals(old.surface, c.surface)
        assertEquals(old.raised, c.surfaceRaised)
        assertEquals(old.overlay, c.surfaceOverlay)
        assertEquals(old.borderSubtle, c.borderSubtle)
        assertEquals(old.borderStrong, c.borderStrong)
        assertEquals(old.textPrimary, c.textPrimary)
        assertEquals(old.textSecondary, c.textSecondary)
        assertEquals(old.textMuted, c.textMuted)
        assertEquals(old.primary, c.accent)
        assertEquals(old.primaryPressed, c.accentPressed)
        assertEquals(old.primary.copy(alpha = 0.18f), c.accentSubtle)
        assertEquals(old.onPrimary, c.onAccent)
        assertEquals(old.info, c.info)
        assertEquals(old.warning, c.warning)
        assertEquals(old.danger, c.negative)
        assertEquals(old.unknown, c.unknown)
        assertEquals(old.bull, c.positive)
        assertEquals(old.focusRing, c.focusRing)
        assertEquals(old.scrim, c.scrim)
        val chart = LegacyP2Tokens.chart
        assertEquals(old.bull, chart.upCandle)
        assertEquals(old.bear, chart.downCandle)
        assertEquals(old.neutralData, chart.neutralData)
        assertEquals(old.chartGrid, chart.grid)
        assertEquals(old.chartCrosshair, chart.crosshair)
        assertEquals(old.sessionAsia, chart.sessionAsia)
        assertEquals(old.sessionLondon, chart.sessionLondon)
        assertEquals(old.sessionNewYork, chart.sessionNewYork)
    }

    @Test
    fun legacyP2TypeSpaceRadiusAndLayoutEqualTheOldConstants() {
        val t = LegacyP2Tokens.type
        assertSame(FotTypography, t.material)
        assertEquals(FotTypography.displayLarge, t.display)
        assertEquals(FotTypography.titleLarge, t.title)
        assertEquals(FotTypography.bodyMedium, t.body)
        assertEquals(FotTypography.bodySmall, t.bodyDense)
        assertEquals(FotTypography.labelMedium, t.label)
        assertEquals(FotTypography.labelSmall, t.caption)
        assertEquals(FotTextStyles.numeric, t.numeric)
        assertEquals(FotTextStyles.numericSmall, t.numericDense)
        assertEquals(FotTextStyles.numericLarge, t.numericLarge)
        assertEquals(FotTextStyles.numericHero, t.numericHero)

        val s = LegacyP2Tokens.space
        assertEquals(FotSpacing.xxs, s.space2)
        assertEquals(FotSpacing.xs, s.space3)
        assertEquals(FotSpacing.sm, s.space4)
        assertEquals(FotSpacing.md, s.space5)
        assertEquals(FotSpacing.lg, s.space6)
        assertEquals(FotSpacing.xl, s.space7)
        assertEquals(FotSpacing.xxl, s.space8)
        assertEquals(FotSpacing.huge, s.space9)
        assertEquals(FotSpacing.touchTarget, s.touchTarget)

        val r = LegacyP2Tokens.radius
        assertEquals(FotRadii.compact, r.tight)
        assertEquals(FotRadii.control, r.control)
        assertEquals(FotRadii.card, r.panel)
        assertEquals(FotRadii.sheet, r.sheet)

        val l = LegacyP2Tokens.layout
        assertEquals(FotBreakpoints.MEDIUM_MIN_DP, l.mediumMinDp)
        assertEquals(FotBreakpoints.EXPANDED_MIN_DP, l.expandedMinDp)
        assertEquals(FotBreakpoints.WORKSPACE_EXPANDED_MIN_DP, l.workspaceExpandedMinDp)
        assertEquals(FotSpacing.navRailWidth, l.navRailWidth)
        assertEquals(FotSpacing.watchlistWidth, l.watchlistWidth)
        assertEquals(FotSpacing.intelligencePanelWidth, l.intelligencePanelWidth)
        assertEquals(FotSpacing.globalHeaderHeight, l.globalHeaderHeight)
    }

    @Test
    fun legacyInstitutionalTokensEqualTheOldInstitutionalConstants() {
        val old = FotInstitutionalTokens.colors
        val c = LegacyInstitutionalTokens.colors
        assertEquals(old.deepObsidian, c.canvas)
        assertEquals(old.graphite, c.surface)
        assertEquals(old.charcoal, c.surfaceRaised)
        assertEquals(old.raisedCharcoal, c.surfaceOverlay)
        assertEquals(old.softWhite, c.textPrimary)
        assertEquals(old.coolGrey, c.textSecondary)
        assertEquals(old.mutedGrey, c.textMuted)
        assertEquals(old.hairline, c.borderSubtle)
        assertEquals(old.hairlineStrong, c.borderStrong)
        assertEquals(old.fotGold, c.accent)
        assertEquals(old.fotGoldPressed, c.accentPressed)
        assertEquals(old.fotGoldSoft, c.accentSubtle)
        assertEquals(old.onGold, c.onAccent)
        assertEquals(old.emerald, c.positive)
        assertEquals(old.emeraldSoft, c.positiveSubtle)
        assertEquals(old.crimson, c.negative)
        assertEquals(old.crimsonSoft, c.negativeSubtle)
        assertEquals(old.slate, c.unknown)
        assertEquals(old.slateSoft, c.unknownSubtle)
        assertEquals(old.amber, c.warning)
        assertEquals(old.amberSoft, c.warningSubtle)
        assertEquals(old.blue, c.info)
        assertEquals(old.blueSoft, c.infoSubtle)

        val oc = FotInstitutionalTokens.chart
        val ch = LegacyInstitutionalTokens.chart
        assertEquals(oc.background, ch.background)
        assertEquals(oc.grid, ch.grid)
        assertEquals(oc.crosshair, ch.crosshair)
        assertEquals(oc.upCandle, ch.upCandle)
        assertEquals(oc.downCandle, ch.downCandle)
        assertEquals(oc.bid, ch.bid)
        assertEquals(oc.ask, ch.ask)
        assertEquals(oc.poc, ch.poc)
        assertEquals(oc.vahVal, ch.valueArea)
        assertEquals(oc.hvn, ch.hvn)
        assertEquals(oc.lvn, ch.lvn)
        assertEquals(oc.cvd, ch.cvd)
        assertEquals(oc.vwap, ch.vwap)
        assertEquals(oc.footprintBidBg, ch.footprintBidBackground)
        assertEquals(oc.footprintAskBg, ch.footprintAskBackground)
        assertEquals(oc.bigTradeBuy, ch.bigTradeBuy)
        assertEquals(oc.bigTradeSell, ch.bigTradeSell)
        assertEquals(oc.heatmapBid, ch.heatmapBid)
        assertEquals(oc.heatmapAsk, ch.heatmapAsk)
        assertEquals(oc.sessionLevel, ch.sessionLevel)
        assertEquals(oc.structure, ch.structure)

        val ot = FotInstitutionalTokens.type
        val t = LegacyInstitutionalTokens.type
        assertEquals(ot.screenTitle, t.title)
        assertEquals(ot.sectionTitle, t.section)
        assertEquals(ot.body, t.body)
        assertEquals(ot.compactLabel, t.label)
        assertEquals(ot.microLabel, t.caption)
        assertEquals(ot.priceMono, t.numeric)
        assertEquals(ot.priceMonoCompact, t.numericDense)
        assertEquals(ot.metricMono, t.numericHero)
        assertEquals(ot.monoTiny, t.chartAxis)

        val os = FotInstitutionalTokens.spacing
        val s = LegacyInstitutionalTokens.space
        assertEquals(os.xxs, s.space1)
        assertEquals(os.xs, s.space2)
        assertEquals(os.sm, s.space3)
        assertEquals(os.md, s.space4)
        assertEquals(os.lg, s.space5)
        assertEquals(os.xl, s.space6)
        assertEquals(os.touchTarget, s.touchTarget)
        val l = LegacyInstitutionalTokens.layout
        assertEquals(os.topBarHeight, l.topBarHeight)
        assertEquals(os.workspaceStripHeight, l.workspaceStripHeight)
        assertEquals(os.panelMinWidth, l.panelMinWidth)
        assertEquals(os.panelDefaultWidth, l.panelDefaultWidth)
        assertEquals(os.panelMaxWidth, l.panelMaxWidth)
        assertEquals(os.compactPanelWidth, l.compactPanelWidth)

        val or = FotInstitutionalTokens.radii
        val r = LegacyInstitutionalTokens.radius
        assertEquals(or.tight, r.tight)
        assertEquals(or.control, r.control)
        assertEquals(or.panel, r.panel)
        assertEquals(or.sheet, r.sheet)

        val oe = FotInstitutionalTokens.elevation
        val e = LegacyInstitutionalTokens.elevation
        assertEquals(oe.none, e.none)
        assertEquals(oe.hairline, e.hairline)
        assertEquals(oe.raised, e.raised)
        assertEquals(oe.overlay, e.overlay)

        val m = LegacyInstitutionalTokens.motion
        assertEquals(FotInstitutionalTokens.Motion.WORKSPACE_TRANSITION_MS, m.workspaceTransitionMs)
        assertEquals(FotInstitutionalTokens.Motion.PANEL_EXPAND_MS, m.mediumMs)
        assertEquals(FotInstitutionalTokens.Motion.LAYER_FADE_MS, m.fastMs)
        assertEquals(FotInstitutionalTokens.Motion.PROFILE_UPDATE_MS, m.profileUpdateMs)
        assertEquals(FotInstitutionalTokens.Motion.BIG_TRADE_HIGHLIGHT_MS, m.highlightMs)
        assertEquals(FotInstitutionalTokens.Motion.SKELETON_SHIMMER_MS, m.skeletonShimmerMs)
        assertEquals(0, m.effective(m.mediumMs, animationsEnabled = false))
    }

    /** `ObsidianTokens` must hold exactly the hex values gated by `tools/v5/contrast_check.py`. */
    @Test
    fun obsidianTokensMatchTheContrastCheckTool() {
        val script = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "tools/v5/contrast_check.py") }
            .first { it.isFile }
            .readText()
        val role = Regex(""""([A-Za-z]+)":\s*\("(#[0-9A-Fa-f]{6})"""")
        val surface = Regex(""""([A-Za-z]+)":\s*"(#[0-9A-Fa-f]{6})"""")
        val values = HashMap<String, String>()
        role.findAll(script).forEach { values[it.groupValues[1]] = it.groupValues[2] }
        surface.findAll(script.substringBefore("CHART_BACKGROUND")).forEach { values[it.groupValues[1]] = it.groupValues[2] }
        values["chartBackground"] = Regex("""CHART_BACKGROUND = "(#[0-9A-Fa-f]{6})"""").find(script)!!.groupValues[1]
        values["onAccent"] = Regex("""ON_ACCENT = \("(#[0-9A-Fa-f]{6})"""").find(script)!!.groupValues[1]

        val o = ObsidianTokens
        val expected = mapOf(
            "canvas" to o.colors.canvas, "surface" to o.colors.surface, "surfaceRaised" to o.colors.surfaceRaised,
            "surfaceOverlay" to o.colors.surfaceOverlay, "chartBackground" to o.chart.background,
            "textPrimary" to o.colors.textPrimary, "textSecondary" to o.colors.textSecondary, "textMuted" to o.colors.textMuted,
            "accent" to o.colors.accent, "positive" to o.colors.positive, "negative" to o.colors.negative,
            "warning" to o.colors.warning, "info" to o.colors.info, "unknown" to o.colors.unknown,
            "synthetic" to o.colors.synthetic, "borderControl" to o.colors.borderControl, "onAccent" to o.colors.onAccent,
            "bid" to o.chart.bid, "ask" to o.chart.ask, "vwap" to o.chart.vwap,
        )
        expected.forEach { (name, color) ->
            val hex = values[name] ?: error("contrast_check.py has no value for $name")
            assertEquals("ObsidianTokens.$name", hex.uppercase(), hexOf(color))
        }
        assertTrue(o.chart.upCandle == o.colors.positive && o.chart.downCandle == o.colors.negative && o.chart.poc == o.colors.accent)
        assertEquals(listOf(4, 6, 8, 16), listOf(o.radius.tight, o.radius.control, o.radius.panel, o.radius.sheet).map { it.value.toInt() })
        assertEquals(11f, o.type.caption.fontSize.value)
        assertEquals(10f, o.type.chartAxis.fontSize.value)
    }

    @Test
    fun everyInstanceIsDistinctAndNamed() {
        val all: List<FotTokens> = listOf(LegacyP2Tokens, LegacyP2HighContrastTokens, LegacyInstitutionalTokens, ObsidianTokens)
        assertEquals(all.size, all.map { it.name }.toSet().size)
    }

    private fun hexOf(color: Color): String = "#%06X".format(color.toArgb() and 0xFFFFFF)
}
