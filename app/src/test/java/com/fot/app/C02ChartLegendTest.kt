package com.fot.app

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.fot.core.charts.legend.ChartLegend
import com.fot.core.charts.legend.LayerQuality
import com.fot.core.charts.orderflow.FlowPaneLayout
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.InstitutionalTerminalScreen
import com.fot.feature.workspace.terminal.FotChartLegend
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** V5 C02: the chart legend lists every active order-flow layer with its data-quality state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class C02ChartLegendTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(): InstitutionalTerminalController {
        val dir = temp.newFolder()
        return InstitutionalTerminalController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = false)
    }

    @Test
    fun everyActiveLayerHasALegendRowWithItsQualityAndTogglesFollow() {
        val c = controller()
        if (c.overlays.first { it.layerId == "footprint" }.enabled.not()) c.toggleOverlay("footprint")
        rule.setContent { FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { InstitutionalTerminalScreen(c, onBack = {}) } }
        rule.waitForIdle()
        rule.onNodeWithTag("chart_legend").assertExists()
        val entries = c.chartLayer()!!.legend()
        assertTrue(entries.isNotEmpty())
        // Synthetic data: no legend row is GENUINE.
        assertTrue(entries.none { it.quality == LayerQuality.GENUINE })
        entries.forEach { entry ->
            rule.onNodeWithTag("legend_row_${entry.key}").performScrollTo().assertExists()
            rule.onNodeWithTag("legend_quality_${entry.key}", useUnmergedTree = true).assertTextContains(entry.state.quality.label, substring = true)
        }
        // The row reads as one accessible node: name, state and reason.
        val fp = entries.single { it.key == "footprint" }
        rule.onNodeWithContentDescription("${fp.name}, ${fp.state.quality.label}: ${fp.reason}").assertExists()
        // The synthetic FX footprint row says it is approximated, with the reason.
        rule.onNodeWithTag("legend_quality_footprint", useUnmergedTree = true).assertTextContains(ChartLegend.REASON_APPROX_NO_AGGRESSOR, substring = true)
        rule.onNodeWithTag("legend_quality_footprint", useUnmergedTree = true).assertTextContains(ChartLegend.APPROX_GLYPH, substring = true)

        // Turning a layer off removes its row; turning it back on restores it.
        rule.runOnIdle { c.toggleOverlay("footprint") }
        rule.onNodeWithTag("legend_row_footprint").assertDoesNotExist()
        rule.runOnIdle { c.toggleOverlay("footprint") }
        rule.onNodeWithTag("legend_row_footprint").assertExists()
    }

    @Test
    fun paneHeightControlsStayWithinTokenLimits() {
        val c = controller()
        if (c.overlays.first { it.layerId == FlowPaneLayout.CVD }.enabled.not()) c.toggleOverlay(FlowPaneLayout.CVD)
        rule.setContent { FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { InstitutionalTerminalScreen(c, onBack = {}) } }
        rule.waitForIdle()
        repeat(12) { rule.onNodeWithTag("legend_pane_taller_${FlowPaneLayout.CVD}").performScrollTo().performClick() }
        rule.runOnIdle { assertEquals(FlowPaneLayout.MAX_FRACTION, c.flowPaneFractions.getValue(FlowPaneLayout.CVD), 1e-4f) }
        repeat(12) { rule.onNodeWithTag("legend_pane_shorter_${FlowPaneLayout.CVD}").performScrollTo().performClick() }
        rule.runOnIdle { assertEquals(FlowPaneLayout.MIN_FRACTION, c.flowPaneFractions.getValue(FlowPaneLayout.CVD), 1e-4f) }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun compactLegendOpensInABottomSheet() {
        val c = controller()
        val entries = c.chartLayer()!!.legend()
        rule.setContent { FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { FotChartLegend(entries, compact = true) } }
        rule.onNodeWithTag("chart_legend").assertDoesNotExist()
        rule.onNodeWithTag("chart_legend_open").assertTextContains("${entries.size} layers", substring = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("chart_legend_sheet").assertExists()
        rule.onNodeWithTag("legend_row_${entries.first().key}").assertExists()
    }
}
