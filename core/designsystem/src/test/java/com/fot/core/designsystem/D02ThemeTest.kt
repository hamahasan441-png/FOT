package com.fot.core.designsystem

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotContrast
import com.fot.core.designsystem.theme.Inter
import com.fot.core.designsystem.theme.JetBrainsMono
import com.fot.core.designsystem.theme.ObsidianHighContrastTokens
import com.fot.core.designsystem.theme.ObsidianTokens
import com.fot.core.designsystem.theme.SpaceGrotesk
import com.fot.core.designsystem.theme.tokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** V5 D02: one identity (FOT Obsidian), bundled fonts, and the 11sp / 10sp minimum (V5-DEC-04). */
class D02ThemeTest {
    private fun roles(t: com.fot.core.designsystem.theme.FotTypeTokens): Map<String, TextStyle> = mapOf(
        "display" to t.display, "title" to t.title, "section" to t.section, "body" to t.body,
        "bodyDense" to t.bodyDense, "label" to t.label, "caption" to t.caption, "numeric" to t.numeric,
        "numericDense" to t.numericDense, "numericLarge" to t.numericLarge, "numericHero" to t.numericHero,
        "chartAxis" to t.chartAxis,
    )

    @Test
    fun everyAppearanceRendersFromObsidian() {
        assertSame(ObsidianTokens, FotAppearance.OBSIDIAN_DARK.tokens())
        assertSame(ObsidianHighContrastTokens, FotAppearance.HIGH_CONTRAST.tokens())
    }

    @Test
    fun noObsidianTypeRoleIsBelow11spExceptChartAxisAt10sp() {
        for (tokens in listOf(ObsidianTokens, ObsidianHighContrastTokens)) {
            roles(tokens.type).forEach { (name, style) ->
                val size = style.fontSize.value
                if (name == "chartAxis") {
                    assertEquals("$name in ${tokens.name}", 10f, size)
                } else {
                    assertTrue("$name in ${tokens.name} is $size sp", size >= 11f)
                }
            }
            val m = tokens.type.material
            listOf(m.displayLarge, m.headlineLarge, m.headlineMedium, m.headlineSmall, m.titleLarge, m.titleMedium, m.titleSmall,
                m.bodyLarge, m.bodyMedium, m.bodySmall, m.labelLarge, m.labelMedium, m.labelSmall).forEach {
                assertTrue("Material slot ${it.fontSize}", it.fontSize.value >= 11f)
            }
        }
    }

    @Test
    fun obsidianTypeUsesOnlyTheBundledFonts() {
        val bundled = setOf<FontFamily>(Inter, JetBrainsMono, SpaceGrotesk)
        roles(ObsidianTokens.type).forEach { (name, style) -> assertTrue("$name font", style.fontFamily in bundled) }
        listOf("numeric", "numericDense", "numericLarge", "numericHero", "chartAxis").forEach {
            assertSame("$it is monospaced", JetBrainsMono, roles(ObsidianTokens.type).getValue(it).fontFamily)
        }
    }

    @Test
    fun highContrastKeepsTheRolesAndRaisesTextContrast() {
        val o = ObsidianTokens.colors
        val h = ObsidianHighContrastTokens.colors
        assertEquals(o.accent, h.accent)
        assertEquals(o.positive, h.positive)
        assertEquals(o.negative, h.negative)
        for (bg in listOf(h.canvas, h.surface, h.surfaceRaised, h.surfaceOverlay)) {
            for ((name, fg) in listOf("textPrimary" to h.textPrimary, "textSecondary" to h.textSecondary, "textMuted" to h.textMuted)) {
                assertTrue("HC $name contrast ${FotContrast.ratio(fg, bg)}", FotContrast.ratio(fg, bg) >= 7.0)
            }
            assertTrue(FotContrast.ratio(h.textMuted, bg) > FotContrast.ratio(o.textMuted, bg))
        }
        assertTrue(FotContrast.ratio(ObsidianHighContrastTokens.chart.grid, ObsidianHighContrastTokens.chart.background) >
            FotContrast.ratio(ObsidianTokens.chart.grid, ObsidianTokens.chart.background))
    }

    @Test
    fun noGenericFontFamiliesInTheDesignSystemOrFeatures() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val dirs = listOf(File(root, "core/designsystem/src/main")) +
            (File(root, "feature").listFiles()?.map { File(it, "src/main") } ?: emptyList())
        val offenders = dirs.filter { it.isDirectory }.flatMap { d -> d.walkTopDown().filter { it.extension == "kt" }.toList() }
            .filter { Regex("""FontFamily\.(SansSerif|Monospace)""").containsMatchIn(it.readText()) }
            .map { it.relativeTo(root).path }
        assertEquals(emptyList<String>(), offenders)
    }
}
