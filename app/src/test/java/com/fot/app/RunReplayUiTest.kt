package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.charts.overlay.TradeOutcome
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxPlanResult
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.qx.QxResearchIdea
import com.fot.core.p23.qx.QxResearchRequest
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionData
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.feature.autonomous.OmegaLabScreen
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.FotChartPane
import com.fot.feature.workspace.terminal.ResearchRunStrip
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Random

/** From a tested rule to its trades on the shared chart. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class RunReplayUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val bar = 300_000L
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % bar
    private val bars = 6_000

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)

    private fun import(c: AutonomousController, instrument: String = "COIN", asset: AssetClass = AssetClass.CRYPTO, cycles: Boolean = false): String {
        val random = Random(4)
        var price = 1_000.0
        val text = "timestamp,open,high,low,close,volume\n" + (0 until bars).joinToString("\n") { i ->
            val open = price
            var high = price
            var low = price
            if (cycles) {
                // Several crosses per validation slice, even after purge and embargo.
                price += if (i % 20 < 10) 1.0 else -1.0
                high = maxOf(high, price)
                low = minOf(low, price)
            } else repeat(12) { price += 0.5 * random.nextGaussian(); high = maxOf(high, price); low = minOf(low, price) }
            "${start + i * bar},$open,$high,$low,$price,100"
        }
        val request = CsvImportRequest(instrument = instrument, assetClass = asset, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5,
            volumeSemantics = if (asset == AssetClass.METAL) DatasetVolumeSemantics.TICK_COUNT else DatasetVolumeSemantics.EXCHANGE,
            isSynthetic = false, instrumentType = if (asset == AssetClass.METAL) InstrumentType.CFD else InstrumentType.SPOT)
        return (CsvDatasetImporter(c.datasetCatalog!!).import(text.byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    private fun draft(dataset: String) = QxAiDraft(dataset, "COIN", Timeframe.M5, "test/model", "audit", QxStrategyRecipe(QxRecipeFamily.EMA_RSI_CONFIRM, 10, 30, 14, 50, atrMultiple = 1.5, targetR = 2.0,
            hypothesis = "A cross of the averages with strong momentum goes on.", alternative = "The rise is chance and the costs are larger."))

    /** Freezes and tests a rule on the first 5000 bars; the other bars stay reserved. */
    private fun tested(c: AutonomousController, dataset: String, draft: QxAiDraft = draft(dataset), maxHoldingBars: Int? = null): String {
        val costs = ExecutionCosts(slippagePct = 0.002)
        val request = QxResearchRequest(DatasetSource.Catalog(dataset, start, start + 4_999 * bar), QxResearchIdea.ATR_STOP_COMPARISON, AssetClass.CRYPTO, costs,
            start + 5_000 * bar, start + bars * bar, aiDraft = draft, design = QxResearchBridge.CURRENT_DESIGN, maxHoldingBars = maxHoldingBars)
        val id = (c.freezeQxPlan(request) as QxPlanResult.Saved).plan.specHash
        c.runQxFrozenPlan(id, ProtocolRunOptions())
        return id
    }

    private fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(timeoutMillis = 60_000) { mainTurn(); condition() }
    private fun text(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }

    @Test
    fun labReplaysAStoredWindowAndReturnsToComparison() {
        val dir = temp.newFolder()
        val c = controller(dir)
        val dataset = import(c, cycles = true)
        val original = draft(dataset)
        val ruleDraft = original.copy(recipe = original.recipe.copy(family = QxRecipeFamily.EMA_CROSS,
            fastPeriod = 5, slowPeriod = 20, atrMultiple = 1.0, targetR = 1.5))
        val plan = tested(c, dataset, ruleDraft, maxHoldingBars = 5)
        val mission = ResearchMission(
            id = java.util.UUID.randomUUID().toString(), createdAtMs = start,
            goal = ResearchGoal("Test the replay"), budget = MissionBudget(), state = MissionState.COMPLETE,
            data = MissionData(dataset, "test", "COIN", AssetClass.CRYPTO, Timeframe.M5, ExecutionCosts(slippagePct = 0.002),
                start, start + (bars - 1) * bar, start + 4_999 * bar, 5_000, start + 5_000 * bar, 1_000),
            candidates = listOf(MissionCandidate(1, "test", ruleDraft, state = CandidateState.TESTED, planId = plan)),
        )
        MissionStore(File(dir, "p2.2/qx-missions")).save(mission)
        c.loadMissions()
        waitUntil { c.missions.any { it.id == mission.id } }
        c.showMission(mission.id)
        rule.setContent { OmegaLabScreen(c, onClose = {}) }
        click("lab_open_library")
        waitUntil { rule.onAllNodesWithTag("library_history_0").fetchSemanticsNodes().isNotEmpty() }
        click("library_history_0")
        click("library_compare_0_0")
        click("lab_play_1")
        waitUntil { rule.onAllNodesWithTag("lab_replay").fetchSemanticsNodes().isNotEmpty() &&
            rule.onAllNodes(hasText("Rebuilding the test", substring = true)).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithTag("replay_candles").assertExists()
        rule.onNodeWithTag("replay_metrics").assertExists()
        assertTrue(text("replay_position").startsWith("Bar 1 of "))
        click("replay_step")
        assertTrue(text("replay_position").startsWith("Bar 2 of "))
        click("replay_back")
        click("replay_next")
        click("replay_inspect")
        rule.onNodeWithTag("replay_inspector").assertExists()
        rule.onNode(hasText("Open")).assertExists()
        rule.onNode(hasText("Net P&L")).assertDoesNotExist()
        rule.onNode(hasText("CLOSE")).performSemanticsAction(SemanticsActions.OnClick)
        click("replay_next")
        click("replay_inspect")
        rule.onNode(hasText("Net P&L")).assertExists()
        rule.onNode(hasText("CLOSE")).performSemanticsAction(SemanticsActions.OnClick)
        click("replay_previous")
        click("lab_replay_close")
        rule.onNodeWithTag("lab_section_compare").assertExists()
    }

    @Test
    fun aTestedRuleIsWalkedThroughTradeByTradeWithoutLookingAhead() {
        val c = controller(temp.newFolder())
        val id = tested(c, import(c))
        c.replays.open(id)
        waitUntil { c.replays.working == null }
        val run = c.replays.shown ?: throw AssertionError(c.replays.problem?.second)
        assertEquals("the trades are those of the stored test", true, run.sameAsStored)
        val t = c.terminal
        val number = run.windows.first { it.trades.size >= 3 }.number
        c.openRunWindow(run, number)
        waitUntil { t.researchRunOn() != null }
        rule.setContent {
            Column {
                t.researchRunOn()?.let { ResearchRunStrip(t, it) }
                FotChartPane(t, 0, modifier = Modifier.fillMaxWidth().height(400.dp))
            }
        }
        rule.waitForIdle()
        val view = t.researchRunOn()!!
        val pane = t.state.activePane()
        assertEquals("the chart ends with the window", view.window.toMs, t.allCandles(pane).last().openTimeEpochMs)
        assertEquals(view.trades, t.tradeOverlays(pane))
        assertEquals(view.trades[0].tradeId, t.selectedTradeId)
        assertTrue(text("research_run_trade"), text("research_run_trade").startsWith("Trade 1 of ${view.trades.size} · long"))
        click("research_run_trade_next")
        rule.waitForIdle()
        assertEquals(view.trades[1].tradeId, t.selectedTradeId)
        val second = view.trades[1]
        val visible = t.viewportFor(0, pane, t.candlesFor(0, pane).size)
        val at = t.allCandles(pane).indexOfFirst { it.openTimeEpochMs == second.entry.timeMs }
        assertTrue("the trade is in view", at in visible.firstVisibleIndex until visible.firstVisibleIndex + visible.visibleCount)

        // Bar by bar: the trade, its exit and the result of the window appear only when their bar is there.
        click("research_run_bars")
        rule.waitForIdle()
        assertEquals(second.entry.timeMs - bar, t.candlesFor(0, pane).last().openTimeEpochMs)
        assertEquals("only the first trade is known", listOf(view.trades[0].tradeId), t.tradeOverlays(pane).map { it.tradeId })
        assertTrue(text("research_run_trade").endsWith("not open yet"))
        assertEquals(0, rule.onAllNodesWithTag("research_run_window").fetchSemanticsNodes().size)
        click("research_run_bar_next")
        rule.waitForIdle()
        if (second.exit!!.timeMs > second.entry.timeMs) {
            val open = t.tradeOverlays(pane).last()
            assertEquals(TradeOutcome.OPEN, open.outcome)
            assertNull(open.exit)
            assertNull(open.rMultiple)
        }
        var steps = 0
        while (t.candlesFor(0, pane).last().openTimeEpochMs < view.trades[2].entry.timeMs) { rule.runOnIdle { t.stepReplay(1) }; assertTrue(steps++ < 2_000) }
        assertEquals("the replay follows the trades", view.trades[2].tradeId, t.selectedTradeId)
        assertEquals(second, t.tradeOverlays(pane)[1])

        // An hour bar holds twelve bars of the run, and only a full one is shown.
        click("research_run_bars_all")
        rule.runOnIdle { t.updateActivePane(timeframeLabel = Timeframe.H1.label) }
        assertEquals(view.trades.size, t.tradeOverlays(t.state.activePane()).size)
        rule.runOnIdle { t.updateActivePane(timeframeLabel = Timeframe.M5.label) }

        click("research_run_window_next")
        waitUntil { t.researchRunOn()?.window?.number == number + 1 }
        rule.waitForIdle()
        assertEquals(run.windows[number].toMs, t.allCandles(t.state.activePane()).last().openTimeEpochMs)
        click("research_run_close")
        waitUntil { t.datasetFor()?.untilMs == null }
        assertNull(t.researchRunOn())
        val last = t.allCandles(t.state.activePane()).last().openTimeEpochMs
        assertEquals("the reserved bars stay closed", start + 4_999 * bar, last)
    }

    @Test
    fun theResearchScreenShowsReturnsPartsAndWindows() {
        val c = controller(temp.newFolder())
        import(c, "XAUUSD", AssetClass.METAL)
        var opened = 0
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { QuantOsScreen(controller = c, onOpenChart = { opened++ }) }
        rule.waitForIdle()
        rule.onNodeWithTag("mission_text").performTextInput("Research one year of Gold M5 data and find a trend rule")
        click("mission_rules_1")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.NEEDS_ANSWER }
        rule.waitForIdle()
        click("mission_shorter")
        waitUntil { !c.missionRunning && c.mission?.state != MissionState.NEEDS_ANSWER }
        val m = c.mission!!
        assertEquals("${m.state} ${m.message}", MissionState.COMPLETE, m.state)
        val planId = m.candidates.first { it.verdict.isNotEmpty() }.planId!!
        rule.waitForIdle()
        click("replay_open_${planId.take(12)}")
        waitUntil { c.replays.working == null }
        rule.waitForIdle()
        val run = c.replays.shown ?: throw AssertionError(c.replays.problem?.second)
        assertEquals(true, run.sameAsStored)
        rule.onNodeWithTag("replay_view").assertExists()
        assertTrue(rule.onNodeWithTag("replay_chart").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString().contains("${run.windows.size} test windows"))
        assertEquals(run.parts!!.size, rule.onAllNodesWithTag("replay_part").fetchSemanticsNodes().size)
        rule.onNode(hasText("needs its own test", substring = true)).assertExists()
        rule.onNode(hasText("Largest fall")).assertDoesNotExist()
        click("replay_numbers")
        rule.waitForIdle()
        rule.onNode(hasText(run.numbers.first().value)).assertExists()
        // The same test windows with an account. The form knows the currency of gold and that it closes at the weekend.
        click("account_open")
        rule.waitForIdle()
        rule.onNodeWithTag("account_flat").assertExists()
        rule.onNodeWithTag("account_no_rate").assertDoesNotExist()
        rule.onNodeWithTag("account_capital").performTextReplacement("much")
        rule.waitForIdle()
        rule.onNode(hasText("The capital is not a number.")).assertExists()
        rule.onNodeWithTag("account_run").assertIsNotEnabled()
        rule.onNodeWithTag("account_capital").performTextReplacement("2500")
        rule.onNodeWithTag("account_currency").performTextReplacement("eur")
        rule.waitForIdle()
        rule.onNodeWithTag("account_no_rate").assertExists()
        click("account_run")
        waitUntil { !c.replays.account.working }
        rule.waitForIdle()
        rule.onNode(hasText("exchange rate from USD to EUR", substring = true)).assertExists()
        rule.onNodeWithTag("account_currency").performTextReplacement("usd")
        rule.waitForIdle()
        click("account_run")
        waitUntil { !c.replays.account.working }
        rule.waitForIdle()
        assertEquals(null, c.replays.account.problem)
        rule.onNodeWithTag("account_answer").assertExists()
        rule.onNode(hasText("2,500 USD would have become", substring = true)).assertExists()
        click("quotes_open")
        rule.waitForIdle()
        click("quotes_run")
        waitUntil { !c.replays.quotes.working }
        rule.waitForIdle()
        rule.onNode(hasText("No bid and ask are saved for XAUUSD", substring = true)).assertExists()
        assertTrue("the rule says how it did in another market state", rule.onAllNodesWithTag("mission_rule_note").fetchSemanticsNodes().isNotEmpty())
        val before = text("replay_window_text")
        click("replay_window_next")
        rule.waitForIdle()
        assertFalse(before == text("replay_window_text"))
        click("replay_on_chart")
        assertEquals(1, opened)
        waitUntil { c.terminal.researchRunOn() != null }
        rule.waitForIdle()
        click("replay_close")
        rule.waitForIdle()
        rule.onNodeWithTag("replay_open_${planId.take(12)}").assertExists()

        rule.runOnIdle { c.replays.open("0".repeat(64)) }
        waitUntil { c.replays.problem != null }
        assertTrue(c.replays.problem!!.second.contains("not found"))
    }
}
