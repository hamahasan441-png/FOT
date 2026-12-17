package com.fot.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.quant.BigTradeMode
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.core.p23.quant.QuantMarketType
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.InstitutionalTerminalScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private fun shot(rule: androidx.compose.ui.test.junit4.ComposeContentTestRule, name: String, content: @Composable () -> Unit) {
    rule.captureFot(name) { content() }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class P231InstitutionalUiTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(dir: File = temp.newFolder(), persist: Boolean = false): InstitutionalTerminalController {
        val terminal = TerminalController(filesDir = dir, persist = false)
        return InstitutionalTerminalController(filesDir = dir, terminal = terminal, persist = persist)
    }

    @Test
    fun controllerPreservesOverlayCustomisationAcrossTemplateSwitchAndPersistsOnlyOwnFile() {
        val dir = temp.newFolder()
        val c = controller(dir, persist = true)
        c.selectWorkspace(InstitutionalWorkspace.FOOTPRINT)
        c.selectTemplate("adaptive-dual-hvn-big-trade-pro-crypto-conservative")
        c.toggleOverlay("footprint")
        c.updateOverlay("footprint") { it.copy(opacity = 0.42f, colorHex = "#2BB673", thicknessDp = 2.5f) }
        c.updateRightPanelWidthDp(352f)
        assertTrue(c.savePreset("desk-a"))
        // Switch to a Forex template: user's customized footprint layer must be preserved.
        c.selectTemplate("adaptive-dual-hvn-big-trade-pro-forex-full")
        val footprint = c.overlays.first { it.layerId == "footprint" }
        assertEquals(0.42f, footprint.opacity, 0.0001f)
        assertEquals("#2BB673", footprint.colorHex)
        assertTrue(c.isUsingSavedOverrides())
        // Own file only under p2_3_1.
        val own = File(dir, "p2_3_1/institutional_terminal.properties")
        assertTrue(own.isFile)
        assertEquals(listOf("p2_3_1"), dir.list()!!.toList())

        // Restart: workspace, template, overlay customisation and user preset survive.
        val restored = controller(dir, persist = true)
        assertEquals(InstitutionalWorkspace.FOOTPRINT, restored.workspace)
        assertEquals("adaptive-dual-hvn-big-trade-pro-forex-full", restored.templateId)
        assertEquals(0.42f, restored.overlays.first { it.layerId == "footprint" }.opacity, 0.0001f)
        assertEquals(352f, restored.rightPanelWidthDp, 0.01f)
        assertTrue(restored.presetNames().contains("desk-a"))
        // Changing overlay after preset save and applying preset restores it.
        restored.resetOverlay("footprint")
        assertNotEquals(0.42f, restored.overlays.first { it.layerId == "footprint" }.opacity)
        assertTrue(restored.applyPreset("desk-a"))
        assertEquals(0.42f, restored.overlays.first { it.layerId == "footprint" }.opacity, 0.0001f)
        // Reset all clears overrides but not workspace/template.
        restored.resetAllOverlays()
        assertFalse(restored.isUsingSavedOverrides())
        assertEquals(InstitutionalWorkspace.FOOTPRINT, restored.workspace)
    }

    @Test
    fun controllerHonestModesAndPaperTicketFailClosed() {
        val c = controller()
        // Default demo instrument is EURUSD (Forex synthetic):
        assertEquals(QuantMarketType.FOREX, c.currentMarketType())
        assertEquals(BigTradeMode.FOREX_PROXY_MODE, c.expectedBigTradeMode())
        val step = c.replayStep()
        assertEquals(BigTradeMode.FOREX_PROXY_MODE, step.bigTrade?.mode)
        assertTrue(step.dataModeNotes.any { it.contains("Synthetic") || it.contains("synthetic") })
        assertTrue(step.dataModeNotes.any { it.contains("OHLCV", ignoreCase = true) || it.contains("No trade events") })
        assertTrue(step.lookAheadGuard)
        val fp = step.footprint
        if (fp != null) {
            assertTrue(fp.approximationUsed)
            assertFalse(fp.isTrueFootprint)
        }
        assertTrue(step.dom == null || !step.dom!!.available)
        assertTrue(step.heatmap == null || !step.heatmap!!.historyAvailable)
        // Paper ticket must fail closed unless decision is ENTER_PAPER + Risk PASS.
        val d = step.decision
        val eligible = d != null && d.action.name == "ENTER_PAPER" && d.riskStatus.name == "PASS"
        val logged = c.requestPaperTicket(d)
        assertEquals(eligible, logged)
        if (!eligible) assertTrue(c.paperTickets.isEmpty())
        assertFalse(c.requestPaperTicket(null))
        // Crypto instrument switches template-agnostic market semantics and honest mode.
        c.terminal.updateActivePane(instrumentId = "BTCUSD")
        assertEquals(QuantMarketType.CRYPTO, c.currentMarketType())
        assertEquals(BigTradeMode.UNAVAILABLE_MODE, c.expectedBigTradeMode())
        val cryptoStep = c.replayStep()
        assertEquals(BigTradeMode.UNAVAILABLE_MODE, cryptoStep.bigTrade?.mode)
        assertFalse(cryptoStep.bigTrade?.isTrueTradeData ?: true)
    }

    @Test
    fun researchSuiteRunsAndReportsInconclusiveOnSyntheticData() {
        val c = controller()
        c.runResearchSuite()
        val bundle = c.researchBundle
        assertTrue(bundle != null)
        assertEquals(7, bundle!!.ablation.rows.size)
        assertEquals("INCONCLUSIVE", bundle.ablation.verdict)
        assertTrue(bundle.walkForward.pointInTimeOos)
        assertTrue(bundle.adaptiveBacktest.lookAheadGuard)
        assertTrue(bundle.performance.measurements.isNotEmpty())
        assertTrue(bundle.performance.measurements.any { it.name == "Footprint aggregation" })
    }

    @Test
    fun screenWideShowsAllTenWorkspacesAndHonestLabels() {
        val c = controller()
        rule.setContent { FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { InstitutionalTerminalScreen(c, onBack = {}) } }
        rule.waitForIdle()
        rule.onNodeWithTag("institutional_terminal").assertExists()
        rule.onNodeWithTag("institutional_feed_status").assertExists()
        rule.onNodeWithTag("institutional_quality").assertExists()
        rule.onNodeWithTag("institutional_resize_handle").assertExists()
        InstitutionalWorkspace.entries.forEach { ws ->
            assertTrue("workspace chip ${ws.tag}", rule.onAllNodesWithTag("institutional_ws_${ws.tag}").fetchSemanticsNodes().isNotEmpty())
            c.selectWorkspace(ws)
            rule.waitForIdle()
            rule.onNodeWithTag("institutional_terminal").assertExists()
        }
        // Exact standalone LIVE label never appears.
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodesWithText("SYNTHETIC", substring = true).fetchSemanticsNodes().isNotEmpty())
        // Footprint workspace must show explicit approximation notice.
        c.selectWorkspace(InstitutionalWorkspace.FOOTPRINT)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("footprint_approx_notice").fetchSemanticsNodes().isNotEmpty())
        // Liquidity shows DOM/heatmap unavailable; no fabricated depth.
        c.selectWorkspace(InstitutionalWorkspace.LIQUIDITY)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("UNAVAILABLE", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun overlayAndTemplateDialogsPersistControlsAndReset() {
        val c = controller()
        rule.setContent { FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { InstitutionalTerminalScreen(c, onBack = {}) } }
        rule.waitForIdle()
        val initial = c.overlays.first { it.layerId == "footprint" }.enabled
        rule.onNodeWithTag("institutional_overlays_button").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("dialog_toggle_footprint").performClick()
        rule.waitForIdle()
        assertEquals(!initial, c.overlays.first { it.layerId == "footprint" }.enabled)
        c.resetAllOverlays()
        assertEquals(initial, c.overlays.first { it.layerId == "footprint" }.enabled)
        rule.onNodeWithText("CLOSE").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("institutional_templates_button").performClick()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("template_adaptive-dual-hvn-big-trade-pro-forex-proxy").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("template_adaptive-dual-hvn-big-trade-pro-forex-proxy").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("adaptive-dual-hvn-big-trade-pro-forex-proxy", c.templateId)
        rule.onNodeWithTag("institutional_settings_button").performClick()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("settings_panel_width").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
    fun screenPhoneUsesBottomNavSheetCollapsiblePanelAndNoExactLiveLabel() {
        val c = controller()
        rule.setContent { FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { InstitutionalTerminalScreen(c, onBack = {}) } }
        rule.waitForIdle()
        rule.onNodeWithTag("institutional_terminal").assertExists()
        rule.onNodeWithTag("mobile_ws_focus").assertExists()
        rule.onNodeWithTag("institutional_panel_handle").assertExists()
        rule.onNodeWithTag("mobile_ws_more").performClick()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("mobile_more_ws_liquidity").fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("mobile_more_ws_liquidity").performClick()
        rule.waitForIdle()
        assertEquals(InstitutionalWorkspace.LIQUIDITY, c.workspace)
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
        // Collapse and re-expand analytics panel via handle.
        rule.onNodeWithTag("institutional_panel_handle").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("institutional_panel_handle").performClick()
        rule.waitForIdle()
    }

    // ------------------------------------------------------------------ screenshots

    @Composable
    private fun Screen(c: InstitutionalTerminalController) {
        FotTheme(appearance = FotAppearance.OBSIDIAN_DARK) { InstitutionalTerminalScreen(c, onBack = {}) }
    }

    private fun captureWorkspace(ws: InstitutionalWorkspace, name: String) {
        val c = controller()
        c.selectWorkspace(ws)
        shot(rule, name) { Screen(c) }
    }

    @Test fun shot_desktop_trading_focus() = captureWorkspace(InstitutionalWorkspace.TRADING_FOCUS, "p231_desktop_01_trading_focus")
    @Test fun shot_desktop_footprint() = captureWorkspace(InstitutionalWorkspace.FOOTPRINT, "p231_desktop_02_footprint")
    @Test fun shot_desktop_order_flow() = captureWorkspace(InstitutionalWorkspace.ORDER_FLOW, "p231_desktop_03_order_flow")
    @Test fun shot_desktop_volume_profile() = captureWorkspace(InstitutionalWorkspace.VOLUME_PROFILE, "p231_desktop_04_volume_profile")
    @Test fun shot_desktop_big_trade() = captureWorkspace(InstitutionalWorkspace.BIG_TRADE, "p231_desktop_05_big_trade")
    @Test fun shot_desktop_liquidity() = captureWorkspace(InstitutionalWorkspace.LIQUIDITY, "p231_desktop_06_liquidity")
    @Test fun shot_desktop_master_trader() = captureWorkspace(InstitutionalWorkspace.MASTER_TRADER, "p231_desktop_07_master_trader")
    @Test fun shot_desktop_research() = captureWorkspace(InstitutionalWorkspace.STRATEGY_RESEARCH, "p231_desktop_08_strategy_research")
    @Test fun shot_desktop_replay() = captureWorkspace(InstitutionalWorkspace.REPLAY, "p231_desktop_09_replay")
    @Test fun shot_desktop_paper() = captureWorkspace(InstitutionalWorkspace.PAPER_TRADING, "p231_desktop_10_paper_trading")

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
    fun shot_phone_focus() {
        val c = controller()
        c.selectWorkspace(InstitutionalWorkspace.TRADING_FOCUS)
        shot(rule, "p231_phone_01_trading_focus") { Screen(c) }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
    fun shot_phone_more_sheet() {
        val c = controller()
        c.selectWorkspace(InstitutionalWorkspace.FOOTPRINT)
        shot(rule, "p231_phone_02_footprint") { Screen(c) }
    }
}
