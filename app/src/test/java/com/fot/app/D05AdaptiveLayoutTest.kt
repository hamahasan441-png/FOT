package com.fot.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.fot.core.designsystem.layout.FotListDetailScaffold
import com.fot.core.designsystem.layout.FotThreePaneScaffold
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.designsystem.theme.FotWindowClass
import com.fot.core.designsystem.theme.FotWindowClassProvider
import com.fot.core.designsystem.theme.LocalReducedMotion
import com.fot.core.designsystem.theme.currentFotWindowClass
import com.fot.core.designsystem.theme.fotReducedMotion
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.InstitutionalTerminalScreen
import com.fot.feature.workspace.terminal.TerminalController
import androidx.compose.material3.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * V5 D05: the window class comes from window metrics at each `06 §4` boundary, the Settings
 * override wins, scaffolds follow the class, and Reduce Motion stops Institutional animations.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class D05AdaptiveLayoutTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun measured(): FotWindowClass {
        var seen: FotWindowClass? = null
        rule.setContent { seen = currentFotWindowClass() }
        rule.waitForIdle()
        return seen!!
    }

    @Test @Config(qualifiers = "w599dp-h800dp") fun w599IsCompact() = assertEquals(FotWidthClass.COMPACT, measured().width)
    @Test @Config(qualifiers = "w600dp-h800dp") fun w600IsMedium() = assertEquals(FotWidthClass.MEDIUM, measured().width)
    @Test @Config(qualifiers = "w839dp-h800dp") fun w839IsMedium() = assertEquals(FotWidthClass.MEDIUM, measured().width)
    @Test @Config(qualifiers = "w840dp-h800dp") fun w840IsExpanded() = assertEquals(FotWidthClass.EXPANDED, measured().width)
    @Test @Config(qualifiers = "w1199dp-h800dp") fun w1199IsExpanded() = assertEquals(FotWidthClass.EXPANDED, measured().width)
    @Test @Config(qualifiers = "w1200dp-h800dp") fun w1200IsLarge() = assertEquals(FotWidthClass.LARGE, measured().width)
    @Test @Config(qualifiers = "w1599dp-h900dp") fun w1599IsLarge() = assertEquals(FotWidthClass.LARGE, measured().width)
    @Test @Config(qualifiers = "w1600dp-h900dp") fun w1600IsExtraLarge() = assertEquals(FotWidthClass.EXTRA_LARGE, measured().width)

    @Test
    @Config(qualifiers = "w915dp-h412dp")
    fun phoneLandscapeIsHeightCompact() {
        val wc = measured()
        assertEquals(FotWidthClass.EXPANDED, wc.width)
        assertTrue(wc.height.ordinal == 0)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun settingsOverrideToCompactOnATabletWinsAndScaffoldsCollapse() {
        var seen: FotWindowClass? = null
        rule.setContent {
            FotWindowClassProvider(reduceMotionPreference = false, widthOverride = FotWidthClass.COMPACT) {
                seen = currentFotWindowClass()
                FotListDetailScaffold(showDetail = false, list = { Text("LIST") }, detail = { Text("DETAIL") })
            }
        }
        rule.waitForIdle()
        assertTrue(seen!!.isCompact)
        rule.onNodeWithTag("fot_scaffold_single").assertExists()
        assertTrue(rule.onAllNodesWithText("DETAIL").fetchSemanticsNodes().isEmpty())
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun threePaneScaffoldShowsAllPanesOnLarge() {
        rule.setContent { FotThreePaneScaffold(showDetail = false, list = { Text("LIST") }, detail = { Text("DETAIL") }, inspector = { Text("INSPECTOR") }) }
        rule.waitForIdle()
        rule.onNodeWithTag("fot_scaffold_three_pane").assertExists()
        rule.onNodeWithTag("fot_pane_inspector").assertExists()
    }

    @Test
    @Config(qualifiers = "w673dp-h841dp")
    fun foldableGetsTwoPanesNotThree() {
        rule.setContent { FotThreePaneScaffold(showDetail = false, list = { Text("LIST") }, detail = { Text("DETAIL") }, inspector = { Text("INSPECTOR") }) }
        rule.waitForIdle()
        rule.onNodeWithTag("fot_scaffold_list_detail").assertExists()
        assertTrue(rule.onAllNodesWithText("INSPECTOR").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun reduceMotionPreferenceIsProvided() {
        var reduced: Boolean? = null
        rule.setContent { FotWindowClassProvider(reduceMotionPreference = true) { reduced = fotReducedMotion() } }
        rule.waitForIdle()
        assertEquals(true, reduced)
    }

    /** Collapses the phone analytics panel and returns how many frames pass before it leaves the tree. */
    private fun framesUntilPanelLeaves(reduced: Boolean): Int {
        val dir = temp.newFolder()
        val c = InstitutionalTerminalController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = false)
        rule.setContent {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { InstitutionalTerminalScreen(c, onBack = {}) }
            }
        }
        rule.waitForIdle()
        assertTrue(panelShown())
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("institutional_panel_handle").performClick()
        var frames = 0
        while (panelShown() && frames < 60) {
            rule.mainClock.advanceTimeByFrame()
            frames++
        }
        return frames
    }

    private fun panelShown() = rule.onAllNodesWithText("SIMULATED / RESEARCH").fetchSemanticsNodes().isNotEmpty()

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun reduceMotionRemovesTheInstitutionalPanelAnimation() {
        val frames = framesUntilPanelLeaves(reduced = true)
        println("D05 reduce-motion frames=$frames")
        assertTrue("with Reduce Motion the panel leaves within 4 frames (was $frames)", frames <= 4)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun withoutReduceMotionTheInstitutionalPanelAnimates() {
        val frames = framesUntilPanelLeaves(reduced = false)
        println("D05 motion-on frames=$frames")
        // The 160 ms exit spans about ten 16 ms frames.
        assertTrue("with motion on the panel animates out over several frames (was $frames)", frames >= 8)
    }
}
