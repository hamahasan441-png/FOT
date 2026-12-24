package com.fot.app

import com.fot.core.designsystem.theme.FotTheme
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.fot.core.p23.ai.AiExecutionStatus
import com.fot.core.p23.ai.AiMessage
import com.fot.core.p23.ai.AiTaskKind
import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.PrivacyPolicy
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class P23UiTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(): AutonomousController {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        return AutonomousController(filesDir = dir, terminal = terminal, persist = false)
    }

    @Test
    fun researchDataDestinationShowsHonestStatusesAndNoExactLiveLabel() {
        val c = controller()
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("quant_content_research_data").assertExists()
        rule.onNodeWithTag("p23_research_data").assertExists()
        rule.onNodeWithTag("p23_honesty_strip").assertExists()
        rule.onNodeWithTag("p23_status_market.data.dukascopy").assertExists()
        rule.onNodeWithTag("p23_status_ai.openrouter").assertExists()
        // Phase 11: the gateway moved to the Settings panel and the Master Trader to the Master AI screen.
        rule.onNodeWithTag("p23_gateway_url_input").assertDoesNotExist()
        rule.onNodeWithTag("p23_run_master_cycle").assertDoesNotExist()
        assertTrue(rule.onAllNodesWithText("BLOCKED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("NOT CONFIGURED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("IMPLEMENTED", substring = true).fetchSemanticsNodes().isNotEmpty())
        // The UI must never show the exact standalone label LIVE.
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun gatewayConfigurationFromUiRejectsInsecureRemoteUrlAndKeepsTokenOutOfPersistence() {
        val c = controller()
        rule.setContent { FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c) } } }
        rule.waitForIdle()
        for (tag in listOf("p23_refresh_health", "p23_refresh_models", "p23_paper_enable", "p23_paper_disable", "quant_settings_pause")) rule.onNodeWithTag(tag).assertExists()
        rule.onNodeWithTag("p23_gateway_url_input").performScrollTo().performTextInput("http://example.com")
        rule.onNodeWithTag("p23_gateway_token_input").performScrollTo().performTextInput("tok-ui-1")
        rule.onNodeWithTag("p23_configure_gateway").performScrollTo().performClick()
        rule.waitForIdle()
        rule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            c.message != null && rule.onAllNodesWithTag("quant_busy").fetchSemanticsNodes().isEmpty()
        }
        assertEquals("", c.p23Facade.config.gatewayBaseUrl)
        assertFalse(c.p23Facade.gatewayConfigured)

        // Replace URL with a secure HTTPS URL; save should persist URL only and clear token input.
        rule.waitForIdle()
        rule.onNodeWithTag("p23_gateway_url_input").performScrollTo().performTextClearance()
        rule.onNodeWithTag("p23_gateway_url_input").performTextInput("https://gateway.example.test")
        // V5 D02: with 11sp text the button sits just below the viewport. While the URL field keeps
        // focus, Robolectric's semantic scroll (performScrollTo) is cancelled by the field's
        // bring-into-view, so the button's own click action is invoked; a touch swipe scrolls fine.
        rule.onNodeWithTag("p23_configure_gateway").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            c.p23Facade.gatewayConfigured && rule.onAllNodesWithTag("quant_busy").fetchSemanticsNodes().isEmpty()
        }
        rule.waitForIdle()
        assertEquals("https://gateway.example.test", c.p23Facade.config.gatewayBaseUrl)
        assertTrue(c.p23Facade.gatewayConfigured)
        assertTrue(c.p23Facade.gatewayTokenHeldInMemory)
        assertTrue(c.message!!.contains("memory only"))
        assertTrue(rule.onAllNodesWithText("NOT CONFIGURED", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun archiveDownloadNeedsTheTermsThenSavesADatasetTheOwnerCanSee() {
        val dir = temp.newFolder()
        val month = java.time.YearMonth.of(2024, 2)
        val start = month.atDay(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        val rows = (0 until 29 * 24).joinToString("\n") { i ->
            val open = start + i * 3_600_000L
            "$open,100,102,99,101,5,${open + 3_599_999},500,7,2,200,0"
        }
        val zip = java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.ZipOutputStream(out).use { it.putNextEntry(java.util.zip.ZipEntry("BTCUSDT-1h-2024-02.csv")); it.write(rows.toByteArray()); it.closeEntry() }
        }.toByteArray()
        val served = mapOf("zip" to zip, "CHECKSUM" to "${com.fot.core.p23.common.Hashing.sha256(zip)}  BTCUSDT-1h-2024-02.zip".toByteArray())
        val transport = DownloadTransport { r ->
            assertTrue(r.url.startsWith("https://data.binance.vision/data/spot/monthly/klines/BTCUSDT/1h/"))
            FetchResponse(200, null, null, null, served.getValue(r.url.substringAfterLast('.')).inputStream())
        }
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), archiveTransport = { transport })
        fun settle() = rule.waitUntil(timeoutMillis = 20_000) { ShadowLooper.idleMainLooper(); c.archiveProgress == null }
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag("archive_from").performScrollTo().performTextInput("2024-02")
        rule.onNodeWithTag("archive_to").performScrollTo().performTextInput("2024-02")
        click("archive_start")
        settle()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("Accept the Binance Vision dataset terms", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(c.datasetCatalog!!.list().isEmpty())
        click("archive_terms")
        rule.waitForIdle()
        click("archive_start")
        settle()
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("Saved 696 candles from 1 month(s).", substring = true).fetchSemanticsNodes().isNotEmpty())
        val saved = c.datasetCatalog!!.list().single()
        assertEquals("BTCUSDT", saved.instrument)
        assertFalse(saved.isSynthetic)
        rule.onNodeWithTag("archive_unfinished").assertDoesNotExist()
    }

    /** What a holder of a perpetual pays comes without being asked for. The positions are a choice, and only for a perpetual. */
    @Test
    fun aPerpetualIsDownloadedWithItsFundingAndOnRequestWithItsPositions() {
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        val transport = DownloadTransport { r -> asked += r.url; FetchResponse(404, null, null, null, ByteArray(0).inputStream()) }
        val c = AutonomousController(filesDir = temp.newFolder(), terminal = TerminalController(filesDir = temp.newFolder(), persist = false), archiveTransport = { transport })
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
        rule.onNodeWithTag("archive_funding").assertDoesNotExist()
        rule.onNodeWithTag("archive_positions").assertDoesNotExist()
        click("archive_market_USDM_PERPETUAL")
        rule.onNodeWithTag("archive_funding").performScrollTo().assertTextContains("charge it for every open position", substring = true)
        click("archive_positions")
        rule.onNodeWithTag("archive_from").performScrollTo().performTextInput("2024-02")
        rule.onNodeWithTag("archive_to").performScrollTo().performTextInput("2024-02")
        click("archive_terms")
        fun start(): com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest {
            asked.clear()
            click("archive_start")
            rule.waitUntil(timeoutMillis = 20_000) { ShadowLooper.idleMainLooper(); c.archiveProgress == null && c.lastArchiveOutcome != null }
            return c.unfinishedArchive!!
        }
        assertTrue(start().positions)
        assertTrue("$asked", asked.isNotEmpty() && asked.all { it.startsWith("https://data.binance.vision/data/futures/um/monthly/klines/BTCUSDT/") })
        // The choice does not follow to a market that has no such values.
        click("archive_market_SPOT")
        rule.onNodeWithTag("archive_positions").assertDoesNotExist()
        assertFalse(start().positions)
    }

    @Test
    fun datasetImportAsksForTheAssetClassOfAnUnknownSymbolInsteadOfAssumingFx() {
        val c = controller()
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        fun selected(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription) == "Selected"
        fun type(text: String) { rule.onNodeWithTag("dataset_instrument").performTextClearance(); rule.onNodeWithTag("dataset_instrument").performTextInput(text); rule.waitForIdle() }
        type("XAUUSD")
        assertTrue(selected("dataset_asset_METAL"))
        assertFalse(selected("dataset_asset_FX"))
        type("MYDATA")
        assertTrue(rule.onAllNodesWithText("Choose its asset class", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("dataset_asset_INDEX").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(selected("dataset_asset_INDEX"))
        assertTrue(rule.onAllNodesWithText("Choose its asset class", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun masterTraderReportIsRenderedWithSeparateConfidenceAndRiskVeto() {
        val c = controller()
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        c.runMasterCycle()
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        val report = c.latestMasterReport
        assertNotNull(report)
        assertTrue(report!!.simulatedOnly)
        assertNotNull(report.runCard)
        rule.onNodeWithTag("p23_run_master_cycle").assertExists()
        assertTrue(rule.onAllNodesWithText("Simulated decision", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Combined score", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("intentionally not produced", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Risk Engine state", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aStoredRunCardOpensInSavedResearch() {
        val c = controller()
        c.runMasterCycle()
        val card = c.p23Facade.runCards().last()
        assertTrue(c.openRunCard(card.runId))
        assertEquals(QuantDestination.SAVED_RESEARCH, c.destination)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("run_card_focused").assertExists()
        assertTrue(rule.onAllNodesWithText(card.runId, substring = true).fetchSemanticsNodes().isNotEmpty())
        assertFalse("an unknown card changes nothing", c.openRunCard("nope"))
    }

    @Test
    fun theRiskSectionShowsWhatTheLastCycleDidNotKnow() {
        val c = controller()
        c.runV4Cycle()
        val audit = c.latestV4Report!!.riskAudit
        c.selectDestination(QuantDestination.RISK)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("risk_cycle").assertExists()
        assertTrue(rule.onAllNodesWithText(audit.finalState.name).fetchSemanticsNodes().isNotEmpty())
        assertTrue("a cycle without a paper session misses inputs", audit.missingInputs.isNotEmpty())
        assertTrue(rule.onAllNodesWithText(audit.missingInputs.first(), substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Nothing was checked yet", substring = true).fetchSemanticsNodes().isNotEmpty())
    }
}
