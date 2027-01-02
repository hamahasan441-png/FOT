package com.fot.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.qx.mission.MissionEnding
import com.fot.core.p23.qx.mission.MissionState
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.OmegaLabScreen
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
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
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/** The exact form of a mission and the Lab that Start Research opens. The prices are made for the test. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-xhdpi")
class OmegaLabUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private var lab by mutableStateOf(false)

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    /** Opens one of the five parts of the Lab and then a section of it. */
    private fun section(name: String) {
        click("lab_tab_" + when (name) { "now" -> 0; "claims", "queue" -> 1; "engines" -> 3; "evidence", "learning", "resources" -> 4; else -> 2 })
        if (name != "now" && name != "engines") click("lab_part_$name")
    }
    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(timeoutMillis = 90_000) { mainTurn(); condition() }
    private fun show(c: AutonomousController) {
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { if (lab) OmegaLabScreen(c, onClose = { lab = false }) else QuantOsScreen(controller = c, onOpenLab = { lab = true }) }
        rule.waitForIdle()
    }

    private fun utc(day: String) = LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun levelStudyKeepsTheOrdinaryChartAndReplaysOnlyVerifiedOuterRecords() {
        val c = controller(temp.newFolder())
        val id = c.importTestGold(6_000, 0.002, seed = 1337L, synthetic = true)
        val before = c.terminal.state
        val calls = c.research.chartCalls
        show(c)
        click("mission_levels")
        click("level_explore_import")
        click("level_price_BID")
        rule.onNodeWithTag("level_spread").performTextReplacement("20")
        rule.waitForIdle()
        assertTrue(c.missions.isEmpty())
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state?.finished == true }
        val m = c.mission!!
        assertEquals(m.message, MissionState.COMPLETE, m.state)
        assertTrue(m.levelRun!!.plan.synthetic)
        waitUntil { c.labTerminal.datasetFor()?.datasetId == id }
        rule.onNodeWithTag("lab_market_time").assert(hasText("Synthetic", substring = true))
        rule.onNodeWithTag("lab_result").assert(hasText("Synthetic", substring = true))
        assertEquals(before, c.terminal.state)
        assertEquals(calls, c.research.chartCalls)
        assertTrue(c.labTerminal.datasetFor()!!.series.candles.none { it.openTimeEpochMs >= m.data!!.holdoutFromMs })
        section("strategies")
        rule.onNodeWithTag("lab_level_choices").assertExists()
        section("windows")
        rule.onNodeWithTag("lab_level_windows").assertExists()
        click("lab_window_compare")
        rule.onNodeWithTag("lab_level_compare").assertExists()
        click("level_replay_0")
        waitUntil { rule.onAllNodesWithTag("level_replay_chart").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("level_replay_time").assert(hasText("1 /", substring = true))
        click("level_next")
        rule.onNodeWithTag("level_replay_time").assert(hasText("2 /", substring = true))
        click("level_previous")
        click("level_replay_close")
        click("lab_close")
        assertEquals(before, c.terminal.state)
        assertEquals(calls, c.research.chartCalls)
        assertEquals(m.reportHash, c.mission!!.reportHash)
        assertEquals(null, c.mission!!.holdout)
    }

    @Test
    fun tournamentUsesTheSelectedMarketAndShowsSavedRanksAndExclusions() {
        val c = controller(temp.newFolder())
        c.importTestGold(9_000, seed = 4)
        show(c)
        rule.onNodeWithTag("mission_tournament").assertDoesNotExist()
        click("mission_market_XAUUSD")
        click("mission_tournament")
        rule.onNodeWithTag("mission_tournament_info").assertExists()
        rule.onNodeWithTag("mission_ai_1").assertDoesNotExist()
        rule.onNodeWithTag("mission_trials_160").assertDoesNotExist()
        click("mission_rules_1")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state?.finished == true }
        val m = c.mission!!
        assertEquals(m.message, MissionState.COMPLETE, m.state)
        assertTrue(m.tournament)
        assertEquals(200, m.budget.searchTrials)
        assertEquals(0, m.budget.aiProposals)
        section("strategies")
        waitUntil { rule.onAllNodesWithTag("lab_tournament").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("tournament_review").assertExists()
        rule.onNodeWithTag("tournament_memory").assertExists()
        click("tournament_London 08–17")
        rule.onNodeWithTag("tournament_review").assertDoesNotExist()
        click("tournament_excluded")
        rule.onNodeWithTag("tournament_ranked").assertExists()
        click("tournament_Overall")
    }

    @Test
    fun startBacktestResearchesExactlyTheChosenDaysInTheLab() {
        val c = controller(temp.newFolder())
        val dataset = c.importTestGold(9_000, seed = 4)
        val before = c.terminal.state
        val calls = c.research.chartCalls
        show(c)
        rule.onNodeWithTag("mission_start").assertIsNotEnabled()
        click("mission_market_XAUUSD")
        rule.onNodeWithTag("mission_start").assertIsEnabled()
        rule.onNodeWithTag("mission_first_day").performTextReplacement("2020-09-31")
        rule.waitForIdle()
        rule.onNodeWithTag("mission_start").assertIsNotEnabled()
        rule.onNodeWithTag("mission_first_day").performTextReplacement("2020-09-15")
        rule.onNodeWithTag("mission_last_day").performTextReplacement("2020-10-12")
        click("mission_trials_80")
        click("mission_rules_1")
        click("mission_start")
        waitUntil { lab }
        assertTrue("Start Research opens the Lab", lab)
        rule.onNodeWithTag("omega_lab").assertExists()
        rule.onNodeWithTag("lab_chart").assertExists()
        waitUntil { c.labTerminal.datasetFor()?.datasetId == dataset }
        assertEquals(before, c.terminal.state)
        assertEquals(calls, c.research.chartCalls)
        // The Lab has the bars a moment before it draws them.
        waitUntil { rule.onAllNodesWithTag("price_source").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("price_source").assert(hasText("XAUUSD", substring = true) and !hasText("SYNTHETIC", substring = true))
        waitUntil { !c.missionRunning && c.mission?.state?.finished == true }
        rule.waitForIdle()

        val m = c.mission!!
        assertEquals("${m.state} ${m.message}", MissionState.COMPLETE, m.state)
        assertEquals(dataset, m.data!!.datasetId)
        assertEquals("the first bar of the chosen day", utc("2020-09-15"), m.data!!.fromMs)
        assertTrue("no bar after the last day", m.data!!.lastMs < utc("2020-10-13"))
        assertTrue("random prices have no confirmed rule", m.ending == MissionEnding.COMPLETE || m.ending == MissionEnding.INCONCLUSIVE)

        rule.onNodeWithTag("lab_result").assertExists()
        rule.onNodeWithTag("lab_dashboard").assertExists()
        val chartHeight = rule.onNodeWithTag("lab_chart").fetchSemanticsNode().size.height
        rule.onNodeWithTag("lab_divider").performSemanticsAction(SemanticsActions.SetProgress) { it(0.35f) }
        rule.waitForIdle()
        assertTrue(rule.onNodeWithTag("lab_chart").fetchSemanticsNode().size.height < chartHeight)
        click("lab_metric_compare")
        rule.onNodeWithTag("lab_section_compare").assertExists()
        section("windows")
        rule.onNodeWithTag("lab_data_split").assertExists()
        section("now")
        click("lab_lessons")
        rule.onNodeWithTag("lab_section_learning").assertExists()
        // Every section shows what the mission stored.
        assertTrue("the search ran", m.searches.isNotEmpty() && m.searches.sumOf { it.trials } in 1..200)
        section("queue"); rule.onNodeWithTag("lab_section_queue").assertExists()
        section("claims"); waitUntil { rule.onAllNodes(hasText("claims. Each one names", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("lab_claim_goal").assertExists()
        click("lab_claim_goal")
        rule.onNode(hasText("False when:", substring = true)).assertExists()
        section("strategies"); waitUntil { rule.onAllNodes(hasText("Best of each kind")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("lab_trial").assertExists()
        section("compare"); rule.onNode(hasText("Frozen before the first study", substring = true)).assertExists()
        rule.onNodeWithTag("lab_final_comparison").assertExists()
        section("rejected"); rule.onNodeWithTag("lab_section_rejected").assertExists()
        // The section reads the saved tries again when it opens, so its list comes a moment later.
        m.candidates.filter { it.verdict == "REJECTED" }.forEach { waitUntil { rule.onAllNodesWithTag("lab_rejected_rule-${it.number}").fetchSemanticsNodes().isNotEmpty() } }
        section("learning")
        rule.onNodeWithTag("lab_section_learning").assertExists()
        rule.onNode(hasText("Development rules")).assertExists()
        section("resources"); waitUntil { rule.onAllNodes(hasText("Last checkpoint")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasText("Strategies tried")).assertExists()

        // The panel can leave the whole height to the chart, and leaving the Lab keeps the mission.
        click("lab_fold")
        rule.onNodeWithTag("lab_section_resources").assertDoesNotExist()
        click("lab_close")
        assertTrue(!lab)
        rule.onNodeWithTag("mission_conclusion").assertExists()
        click("mission_lab")
        assertTrue(lab)
        assertEquals(before, c.terminal.state)
        assertEquals(calls, c.research.chartCalls)
        assertTrue(c.labTerminal.datasetFor()!!.series.candles.all { it.openTimeEpochMs in m.data!!.fromMs..m.data!!.developmentToMs })
        assertEquals("the chart of the owner is not one of the mission", null, ChartDatasets.datasetId(c.terminal.state.activePane().instrumentId).takeIf { m.viewBefore.isNotEmpty() })
    }

    @Test
    fun schedulingValidatesWindowsAndPreservesTheChosenMinutesWithoutRunningEarly() {
        val c = controller(temp.newFolder())
        c.importTestGold(9_000, seed = 4)
        var wake: Pair<String, Long>? = null
        c.power.scheduleStart = { id, time, _ -> wake = id to time }
        show(c)
        click("mission_market_XAUUSD")
        rule.onNodeWithTag("mission_first_day").performTextReplacement("2020-09-15")
        rule.onNodeWithTag("mission_first_time").performTextReplacement("12:30")
        click("mission_custom_windows")
        rule.onNodeWithTag("mission_validation").performTextReplacement("1")
        rule.onNodeWithTag("mission_window_error").assertExists()
        rule.onNodeWithTag("mission_start").assertIsNotEnabled()
        rule.onNodeWithTag("mission_validation").performTextReplacement("500")
        rule.onNodeWithTag("mission_test_bars").performTextReplacement("300")
        click("mission_later")
        rule.onNodeWithTag("mission_start").assertIsNotEnabled()
        rule.onNodeWithTag("mission_start_day").performTextReplacement("2099-01-01")
        rule.onNodeWithTag("mission_start_time").performTextReplacement("08:15")
        click("mission_start")
        waitUntil { lab && c.mission != null }
        val m = c.mission!!
        assertTrue(lab && m.queued && !c.missionRunning && m.log.isEmpty())
        assertEquals(m.id to (utc("2099-01-01") + 495 * 60_000L), wake)
        assertEquals(wake!!.second, m.notBeforeMs)
        assertEquals(utc("2020-09-15") + 750 * 60_000L, m.goal.fromMs)
        assertEquals(500, m.budget.timing!!.validation)
        assertEquals(300, m.budget.timing!!.test)
        rule.onNodeWithTag("lab_queued").assertExists()
        section("windows")
        rule.onNodeWithTag("lab_custom_timing").assertExists()
        click("lab_cancel")
        rule.onNodeWithTag("lab_cancel_dialog_confirm").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil { c.mission?.state == MissionState.CANCELLED }
        assertEquals(null, c.scheduledStart(m.id))
    }

    @Test
    fun theLabPausesAndContinuesAndCancelsOnlyAfterAQuestion() {
        val c = controller(temp.newFolder())
        c.importTestGold(9_000, seed = 4)
        show(c)
        lab = true
        rule.waitForIdle()
        rule.onNodeWithTag("lab_empty").assertExists()
        click("lab_new")
        assertTrue("without a mission the Lab leads back to the form", !lab)

        click("mission_market_XAUUSD")
        click("mission_rules_1")
        click("mission_start")
        waitUntil { c.missionRunning }
        rule.waitForIdle()
        click("lab_pause")
        waitUntil { !c.missionRunning }
        rule.waitForIdle()
        assertEquals(MissionState.PAUSED, c.mission!!.state)
        val done = c.mission!!.log
        click("lab_continue")
        waitUntil { c.missionRunning }
        rule.waitForIdle()
        click("lab_pause")
        waitUntil { !c.missionRunning }
        rule.waitForIdle()
        assertEquals("what was saved stays as it was", done, c.mission!!.log.take(done.size))
        click("lab_cancel")
        assertEquals("a question comes first", MissionState.PAUSED, c.mission!!.state)
        rule.onNodeWithTag("lab_cancel_dialog").assertExists()
        rule.onNodeWithTag("lab_cancel_dialog_confirm").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil { c.mission?.state == MissionState.CANCELLED }
        rule.waitForIdle()
        rule.onNodeWithTag("lab_continue").assertDoesNotExist()
        rule.onNodeWithTag("lab_state").assertExists()
    }
}
