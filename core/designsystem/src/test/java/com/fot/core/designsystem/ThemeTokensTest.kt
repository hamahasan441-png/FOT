package com.fot.core.designsystem

import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotBreakpoints
import com.fot.core.designsystem.theme.FotColors
import com.fot.core.designsystem.theme.FotContrast
import com.fot.core.designsystem.theme.FotDarkColors
import com.fot.core.designsystem.theme.FotHighContrastColors
import com.fot.core.designsystem.theme.FotLayoutClass
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.colors
import com.fot.core.designsystem.theme.layoutClassForWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTokensTest {
    private fun assertCriticalPairs(colors: FotColors) {
        val backgrounds = listOf("canvas" to colors.canvas, "surface" to colors.surface, "raised" to colors.raised, "overlay" to colors.overlay)
        val foregrounds = listOf(
            "textPrimary" to colors.textPrimary,
            "textSecondary" to colors.textSecondary,
            "primary" to colors.primary,
            "info" to colors.info,
            "warning" to colors.warning,
            "danger" to colors.danger,
            "unknown" to colors.unknown,
            "bull" to colors.bull,
            "bear" to colors.bear,
        )
        for ((bgName, bg) in backgrounds) {
            for ((fgName, fg) in foregrounds) {
                val ratio = FotContrast.ratio(fg, bg)
                assertTrue("$fgName on $bgName ratio $ratio < 4.5", ratio >= FotContrast.AA_NORMAL)
            }
        }
        assertTrue("onPrimary on primary < 4.5", FotContrast.ratio(colors.onPrimary, colors.primary) >= FotContrast.AA_NORMAL)
    }

    @Test
    fun `obsidian dark tokens meet WCAG AA for critical text and semantics`() = assertCriticalPairs(FotDarkColors)

    @Test
    fun `high contrast tokens meet WCAG AA for critical text and semantics`() = assertCriticalPairs(FotHighContrastColors)

    @Test
    fun `text muted meets AA on canvas and surface only`() {
        assertTrue(FotContrast.ratio(FotDarkColors.textMuted, FotDarkColors.canvas) >= 4.5)
        assertTrue(FotContrast.ratio(FotDarkColors.textMuted, FotDarkColors.surface) >= 4.5)
    }

    @Test
    fun `spacing follows the 4dp scale`() {
        assertEquals(4, FotSpacing.xxs.value.toInt())
        assertEquals(16, FotSpacing.md.value.toInt())
        assertEquals(48, FotSpacing.touchTarget.value.toInt())
    }

    @Test
    fun `breakpoints keep device priority open`() {
        assertEquals(FotLayoutClass.COMPACT_PHONE, layoutClassForWidth(411))
        assertEquals(FotLayoutClass.MEDIUM_FOLDABLE, layoutClassForWidth(FotBreakpoints.MEDIUM_MIN_DP))
        assertEquals(FotLayoutClass.EXPANDED_TABLET, layoutClassForWidth(1280))
    }

    @Test
    fun `appearance maps to distinct token sets`() {
        assertEquals(FotDarkColors, FotAppearance.OBSIDIAN_DARK.colors())
        assertEquals(FotHighContrastColors, FotAppearance.HIGH_CONTRAST.colors())
    }
}
