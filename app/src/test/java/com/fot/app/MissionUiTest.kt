package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.mission.MissionData
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.qx.mission.HoldoutUse
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.feature.autonomous.AutonomousController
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
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class MissionUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)

    /** Random test prices with the metadata of an imported gold history. */
    private fun show(c: AutonomousController) {
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
    }

    private fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)

    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(timeoutMillis = 60_000) { mainTurn(); condition() }

    @Test
    fun librarySearchOpensTheSavedMissionWithoutStartingResearch() {
        val dir = temp.newFolder()
        val store = MissionStore(File(dir, "p2.2/qx-missions"))
        fun saved(symbol: String, created: Long, result: HoldoutOutcome?): ResearchMission {
            val recipe = QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 20, 50, 14, 50, 1.5, 2.0,
                "The moving average cross marks the beginning of a sustained move.", "The market may have already moved.")
            val draft = QxAiDraft("dataset", symbol, Timeframe.H1, "local", "test", recipe)
            val candidate = MissionCandidate(1, "Local", draft, state = CandidateState.TESTED, planId = "plan-$created", verdict = "ACCEPTED")
            return ResearchMission(java.util.UUID.randomUUID().toString(), created, ResearchGoal("Research $symbol"),
                MissionBudget(), state = MissionState.COMPLETE, candidates = listOf(candidate),
                data = MissionData("dataset", "test", symbol, AssetClass.CRYPTO, Timeframe.H1, ExecutionCosts(),
                    1L, 2000L, 999L, 100, 1000L, 25),
                holdout = result?.let { HoldoutUse(1, symbol, 1000L, 2000L, it, 42, 3.25) })
        }
        val bitcoin = saved("BTCUSD", 1, HoldoutOutcome.CONFIRMED)
        store.save(bitcoin)
        store.save(saved("ETHUSD", 2, null))
        val c = controller(dir)
        show(c)
        waitUntil { c.missions.size == 2 }
        click("mission_library")
        waitUntil { rule.onAllNodesWithTag("library_card_1").fetchSemanticsNodes().isNotEmpty() }
        click("library_CONFIRMED")
        rule.onNodeWithTag("library_card_1").assertDoesNotExist()
        rule.onNodeWithTag("lab_library_search").performTextReplacement("ETH")
        rule.onNodeWithTag("library_empty").assertExists()
        rule.onNodeWithTag("lab_library_search").performTextReplacement("btc ema")
        click("library_history_0")
        rule.onNode(hasText("+3.25 %")).assertExists()
        click("library_open_0_0")
        rule.onNodeWithTag("mission_conclusion").assertExists()
        assertEquals(bitcoin.id, c.mission?.id)
        assertTrue(!c.missionRunning)
        assertEquals(bitcoin, store.load(bitcoin.id))
    }

    @Test
    fun confirmedRulesCanBeFoundBeyondTheFirstPageAfterOpeningTheApp() {
        val dir = temp.newFolder()
        val store = MissionStore(File(dir, "p2.2/qx-missions"))
        val recipe = QxStrategyRecipe(QxRecipeFamily.EMA_CROSS, 20, 50, 14, 50, 1.5, 2.0, "Trend", "Late entry")
        val draft = QxAiDraft("dataset", "BTCUSD", Timeframe.H1, "local", "test", recipe)
        val candidate = MissionCandidate(1, "Test", draft, state = CandidateState.TESTED, verdict = "ACCEPTED")
        val mission = ResearchMission(java.util.UUID.randomUUID().toString(), 1L, ResearchGoal.parse("Deep research BTC/USD"),
            MissionBudget(), state = MissionState.COMPLETE, candidates = listOf(candidate),
            holdout = HoldoutUse(1, "BTCUSD", 1000L, 2000L, HoldoutOutcome.CONFIRMED, 42, 3.25))
        store.save(mission)
        repeat(8) { store.save(mission.copy(id = java.util.UUID.randomUUID().toString(), createdAtMs = it + 2L, holdout = null)) }
        val c = controller(dir)
        show(c)
        waitUntil { c.missions.size == 9 }
        val tag = "mission_open_${mission.id}"
        rule.onNodeWithTag(tag).assertDoesNotExist()
        click("mission_more")
        rule.onNodeWithTag(tag).assertExists()
        click("mission_confirmed_filter")
        rule.onNodeWithTag("mission_more").assertDoesNotExist()
        rule.onNodeWithTag("mission_open_${c.missions.first().id}").assertDoesNotExist()
        click(tag)
        rule.onNodeWithTag("mission_conclusion").assertExists()
        assertEquals(mission.id, c.mission?.id)
    }

    @Test
    fun oneSentenceRunsToAReportAndAShorterHistoryNeedsAnAnswer() {
        val c = controller(temp.newFolder())
        val dataset = c.importTestGold(5_000, seed = 4)
        show(c)
        rule.onNodeWithTag("mission_start").assertIsNotEnabled()
        rule.onNodeWithTag("mission_text").performTextInput("Research one year of Gold M5 data and find a trend rule")
        click("mission_rules_1")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.NEEDS_ANSWER }
        rule.waitForIdle()
        rule.onNode(hasText("17 of 365 days", substring = true)).assertExists()

        click("mission_shorter")
        waitUntil { !c.missionRunning && c.mission?.state != MissionState.NEEDS_ANSWER }
        rule.waitForIdle()
        val m = c.mission!!
        assertEquals("${m.state} ${m.message}", MissionState.COMPLETE, m.state)
        rule.onNodeWithTag("mission_conclusion").assertExists()
        // The rows show exactly the rules that the mission wrote; random prices may give none.
        m.candidates.forEach { rule.onNodeWithTag("mission_rule_${it.number}").assertExists() }
        assertTrue("a trend rule is always tested", m.candidates.any { it.verdict.isNotEmpty() })
        click("mission_steps")
        rule.onNodeWithTag("mission_step_report").assertExists()
        click("mission_report")
        rule.onNodeWithTag("mission_report_text").assertExists()
        assertEquals("the reserved bars are closed for every other research", m.data!!.holdoutFromMs, c.qxDevelopmentLimit(dataset))
        assertTrue(c.missions.any { it.id == m.id })
    }

    @Test
    fun theWrittenMissionIsStillThereAfterAndroidEndedTheAppButNotTheConsentToCosts() {
        val dir = temp.newFolder()
        val c = controller(dir)
        c.importTestGold(9_000, seed = 4)
        c.selectDestination(QuantDestination.DISCOVERY)
        val restart = StateRestorationTester(rule)
        restart.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        click("mission_market_XAUUSD")
        rule.onNodeWithTag("mission_text").performTextInput("Buy after a sweep")
        rule.onNodeWithTag("mission_first_day").performTextReplacement("2025-01-02")
        click("mission_rules_3")
        click("mission_ai_1")
        rule.onNodeWithTag("mission_usd").performTextInput("0.50")
        click("mission_consent")
        rule.waitForIdle()
        rule.onNodeWithTag("mission_consent").assert(hasStateDescription("Selected"))

        restart.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithTag("mission_market_XAUUSD").assert(hasStateDescription("Selected"))
        rule.onNodeWithTag("mission_text").assert(hasText("Buy after a sweep"))
        rule.onNodeWithTag("mission_first_day").assert(hasText("2025-01-02"))
        rule.onNodeWithTag("mission_rules_3").assert(hasStateDescription("Selected"))
        rule.onNodeWithTag("mission_usd").assert(hasText("0.50"))
        rule.onNodeWithTag("mission_consent").assert(hasStateDescription("Not selected"))
    }

    @Test
    fun theEvidenceGoesOnTheChartByItselfAndTheChartOfTheOwnerComesBack() {
        val dir = temp.newFolder()
        val c = controller(dir)
        val dataset = c.importTestGold(9_000, seed = 4)
        show(c)
        val own = c.terminal.state.activePane().instrumentId
        rule.onNodeWithTag("mission_text").performTextInput("Gold M5: discover why support breaks, identify unknown patterns and display the evidence on my chart")
        click("mission_rules_1")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.COMPLETE && c.mission!!.viewBefore.isNotEmpty() }
        rule.waitForIdle()
        val m = c.mission!!
        assertEquals("Visits to levels", m.evidence.first().title)
        assertTrue("${m.evidence.map { it.title }}", m.evidence.any { it.shape.isNotEmpty() })
        val made = m.evidence.flatMap { it.drawings }.map { it.id }.toSet()
        fun drawn() = c.terminal.editor(0).state.objects.map { it.id }.toSet()
        assertEquals(made, drawn())
        assertEquals(dataset, ChartDatasets.datasetId(c.terminal.state.activePane().instrumentId))
        // The chart stands at the newest visit, and no bar on it is one of the untouched ones.
        val pane = c.terminal.state.activePane()
        val bars = c.terminal.candlesFor(0, pane)
        val view = c.terminal.viewportFor(0, pane, bars.size)
        val seen = bars.subList(view.firstVisibleIndex, view.firstVisibleIndex + view.visibleCount).map { it.openTimeEpochMs }
        assertTrue(m.evidence.first().drawings.last().anchors.all { it.timeMs in seen })
        assertTrue(bars.last().openTimeEpochMs < m.data!!.holdoutFromMs)
        m.evidence.indices.forEach { rule.onNodeWithTag("mission_evidence_$it").assertExists() }

        // A drawing that the owner changed is a drawing of the owner.
        val moved = m.evidence.first().drawings.last().id
        c.terminal.selectDrawing(0, moved)
        assertTrue(c.terminal.nudgeSelectedDrawing(0, 0, 3))
        click("mission_chart_back")
        rule.waitForIdle()
        assertEquals(setOf(moved), drawn())
        assertEquals(own, c.terminal.state.activePane().instrumentId)
        rule.onNodeWithTag("mission_chart_back").assertDoesNotExist()

        // Every finding can be shown again, also after a restart. The first app saves on another thread that its chart is back.
        val again = controller(dir)
        waitUntil { again.loadMissions(); again.missions.singleOrNull()?.viewBefore == "" }
        val shape = m.evidence.indexOfFirst { it.shape.isNotEmpty() }
        again.showEvidence(m.id, shape)
        waitUntil { again.missions.single().viewBefore.isNotEmpty() }
        assertEquals(m.evidence[shape].drawings.map { it.id }.toSet(), again.terminal.editor(0).state.objects.map { it.id }.toSet())
        again.hideEvidence(m.id)
        assertTrue(again.terminal.editor(0).state.objects.isEmpty() && again.missions.single().viewBefore.isEmpty())
    }

    @Test
    fun aMissionWaitsForDataSurvivesARestartAndCanBeCancelled() {
        val dir = temp.newFolder()
        val c = controller(dir)
        show(c)
        rule.onNodeWithTag("mission_text").performTextInput("Gold M5: find a trend rule")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.NEEDS_DATA }
        rule.waitForIdle()
        rule.onNode(hasText("No dataset for gold 5m", substring = true)).assertExists()

        val again = controller(dir)
        again.loadMissions()
        waitUntil { again.mission != null }
        assertEquals(c.mission!!.id, again.mission!!.id)
        again.cancelMission(again.mission!!.id)
        waitUntil { again.mission?.state == MissionState.CANCELLED }
        assertEquals(1, again.missions.size)
    }

    @Test
    fun aPaidRequestNeedsConsentAndALimit() {
        val c = controller(temp.newFolder())
        show(c)
        rule.onNodeWithTag("mission_text").performTextInput("Gold M5: find a trend rule")
        click("mission_ai_1")
        rule.waitForIdle()
        rule.onNodeWithTag("mission_model").performTextInput("vendor/model")
        click("mission_start")
        rule.waitForIdle()
        rule.onNode(hasText("Agree to the AI requests", substring = true)).assertExists()
        click("mission_consent")
        rule.waitForIdle()
        click("mission_start")
        rule.waitForIdle()
        rule.onNode(hasText("Enter the highest cost", substring = true)).assertExists()
        assertEquals(null, c.mission)
    }
}
