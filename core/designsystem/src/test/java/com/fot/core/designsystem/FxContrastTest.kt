package com.fot.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.fot.core.designsystem.theme.FotContrast
import com.fot.core.designsystem.theme.FotTokens
import com.fot.core.designsystem.theme.ObsidianHighContrastTokens
import com.fot.core.designsystem.theme.ObsidianTokens
import org.junit.Assert.assertTrue
import org.junit.Test

/** V5-DEC-10: flat surfaces, readable texts and short movements (`06 §11`). */
class FxContrastTest {
    private val looks = listOf(ObsidianTokens, ObsidianHighContrastTokens)
    private fun FotTokens.texts() = colors.run {
        listOf("textPrimary" to textPrimary, "textSecondary" to textSecondary, "accent" to accent, "info" to info, "warning" to warning, "negative" to negative, "positive" to positive, "unknown" to unknown)
    }

    private fun readable(name: String, text: Color, ground: Color) {
        val ratio = FotContrast.ratio(text, ground)
        assertTrue("$name has a contrast of $ratio", ratio >= FotContrast.AA_NORMAL)
    }

    @Test
    fun everyTextIsReadableOnEverySurface() {
        for (look in looks) for ((name, text) in look.texts()) for ((place, ground) in listOf("canvas" to look.colors.canvas, "surface" to look.colors.surface, "raised surface" to look.colors.surfaceRaised))
            readable("${look.name}: $name on $place", text, ground)
        for (look in looks) for (ground in listOf(look.colors.canvas, look.colors.surface)) readable("${look.name}: textMuted", look.colors.textMuted, ground)
    }

    @Test
    fun theMainActionIsReadable() {
        for (look in looks) readable("${look.name}: onAccent on accent", look.colors.onAccent, look.colors.accent)
    }

    @Test
    fun aTintKeepsItsTextReadable() {
        for (look in looks) for ((tint, text) in look.colors.run { listOf(warningSubtle to warning, infoSubtle to info, positiveSubtle to positive, unknownSubtle to unknown, negativeSubtle to negative, accentSubtle to accent) })
            for (ground in listOf(look.colors.surface, look.colors.surfaceRaised)) readable("${look.name}: $text on its tint", text, tint.compositeOver(ground))
    }

    @Test
    fun movementsAreShort() {
        val time = ObsidianTokens.fx.time
        assertTrue("a drawing appears in ${time.penMs} ms", time.penMs in 150..350)
        assertTrue("the chart moves in ${time.cameraMs} ms", time.cameraMs in 250..400)
        for (ms in listOf(time.pressMs, time.penNextMs, time.leaveMs, time.cursorMs, time.screenMs)) assertTrue("$ms ms", ms in 1..350)
    }
}
