package com.fot.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.fot.core.designsystem.fx.brightGrounds
import com.fot.core.designsystem.theme.FotContrast
import com.fot.core.designsystem.theme.FotTokens
import com.fot.core.designsystem.theme.LegacyInstitutionalTokens
import com.fot.core.designsystem.theme.LegacyP2HighContrastTokens
import com.fot.core.designsystem.theme.LegacyP2Tokens
import com.fot.core.designsystem.theme.ObsidianHighContrastTokens
import com.fot.core.designsystem.theme.ObsidianTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** V5-DEC-09: light and glass never make a text hard to read (`06 §11`). */
class FxContrastTest {
    private fun FotTokens.texts() = colors.run {
        listOf("textPrimary" to textPrimary, "textSecondary" to textSecondary, "accent" to accent, "info" to info, "warning" to warning, "negative" to negative, "positive" to positive, "unknown" to unknown)
    }

    private fun readable(name: String, text: Color, ground: Color) {
        val ratio = FotContrast.ratio(text, ground)
        assertTrue("$name has a contrast of $ratio", ratio >= FotContrast.AA_NORMAL)
    }

    @Test
    fun everyTextIsReadableOnBothEndsOfTheGlass() {
        for (look in listOf(ObsidianTokens, ObsidianHighContrastTokens)) {
            val fx = look.fx
            val grounds = listOf("glass top" to fx.glassTop, "glass bottom" to fx.glassBottom, "raised top" to fx.raisedTop, "raised bottom" to fx.raisedBottom)
            for ((name, text) in look.texts()) for ((place, ground) in grounds) readable("${look.name}: $name on $place", text, ground)
            // Small notes stand on plain glass only.
            for ((place, ground) in grounds.take(2)) readable("${look.name}: textMuted on $place", look.colors.textMuted, ground)
        }
    }

    @Test
    fun everyTextIsReadableInTheBrightestPlaceOfTheGround() {
        val look = ObsidianTokens
        val grounds = look.fx.brightGrounds(look.colors.canvas)
        assertEquals(3, grounds.size)
        for (ground in grounds) {
            for ((name, text) in look.texts() + ("textMuted" to look.colors.textMuted)) readable("$name on the ground", text, ground)
            assertTrue("a light changes the ground", ground != look.colors.canvas)
        }
    }

    @Test
    fun textOnGoldIsReadableFromTopToBottom() {
        val look = ObsidianTokens
        for (gold in listOf(look.fx.goldBright, look.fx.gold)) readable("onAccent on gold", look.colors.onAccent, gold)
        // A heading of metal goes from white to gold.
        for (metal in listOf(look.fx.star, look.fx.goldBright, look.fx.gold)) for (ground in listOf(look.fx.glassTop, look.fx.glassBottom, look.colors.canvas)) readable("metal heading", metal, ground)
    }

    @Test
    fun aStepIsReadableByItsColourOnRaisedGlass() {
        val fx = ObsidianTokens.fx
        // Signs are graphics, so 3 to 1 is enough for them (WCAG 1.4.11).
        for (color in listOf(fx.gold, fx.violet, fx.cyan, fx.ember)) for (ground in listOf(fx.raisedTop, fx.raisedBottom, fx.glassTop, fx.glassBottom))
            assertTrue("a sign of $color on $ground", FotContrast.ratio(color, ground) >= 3.0)
    }

    @Test
    fun theOtherLooksStayFlat() {
        for (look in listOf(ObsidianHighContrastTokens, LegacyInstitutionalTokens, LegacyP2Tokens, LegacyP2HighContrastTokens)) {
            assertFalse(look.name, look.fx.lit)
            assertEquals(look.name, look.fx.glassTop, look.fx.glassBottom)
            assertEquals(look.name, look.colors.surface, look.fx.glassTop)
            assertEquals(look.name, look.fx.raisedTop, look.fx.raisedBottom)
        }
        assertTrue(ObsidianTokens.fx.lit)
    }

    @Test
    fun aTintedGlassKeepsItsTextReadable() {
        val look = ObsidianTokens
        for ((tint, text) in listOf(look.colors.warningSubtle to look.colors.warning, look.colors.infoSubtle to look.colors.info, look.colors.positiveSubtle to look.colors.positive, look.colors.unknownSubtle to look.colors.unknown, look.colors.negativeSubtle to look.colors.negative, look.colors.accentSubtle to look.colors.accent))
            for (ground in listOf(look.fx.glassTop, look.fx.glassBottom, look.fx.raisedTop, look.fx.raisedBottom)) readable("$text on its tint", text, tint.compositeOver(ground))
    }
}
