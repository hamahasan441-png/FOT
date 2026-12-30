package com.fot.app

import com.fot.feature.autonomous.MasterAiContent
import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.chat.ChatActionKind
import com.fot.core.p23.qx.chat.ChatMessage
import com.fot.core.p23.qx.chat.ChatPrompt
import com.fot.core.p23.qx.mission.MissionState
import com.fot.feature.autonomous.AiConnection
import com.fot.feature.autonomous.AiPrice
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.autonomous.QuantSettingsSections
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class MasterAiChatTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val asked = ArrayList<ChatPrompt>()
    private var sent = 0
    private var researchAsked = 0
    /** Stands for the provider: a price, then an answer that cites the first line. */
    private val provider = AiConnection(
        price = { question, limit ->
            asked += question
            if (limit == "0.01") AiPrice.None("Lifetime reservation cap exhausted.")
            else AiPrice.Offer(question.model, "Test provider", BigDecimal("0.012"), "exact text") { sent++; ChatPrompt.Result.Answered("The model explains it.", question.evidence.take(1), listOf("Not in the evidence: news")) }
        },
        mission = { _, _ -> researchAsked++; QxDiscoveryResult.Blocked("No proposal in this test.") },
    )

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true).also { it.chat.connection = provider }

    private fun show(c: AutonomousController) {
        rule.setContent { MasterAiContent(c) }
        rule.waitForIdle()
    }

    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }

    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(timeoutMillis = 60_000) { mainTurn(); condition() }; rule.waitForIdle() }

    private fun ask(c: AutonomousController, text: String): ChatMessage {
        rule.onNodeWithTag("chat_input").performTextInput(text)
        click("chat_send")
        waitUntil { !c.chat.busy && c.chat.messages.lastOrNull()?.fromOwner == false }
        return c.chat.messages.last()
    }

    private fun import(c: AutonomousController): String {
        val text = "timestamp,open,high,low,close,volume\n" + (0 until 400).joinToString("\n") { i ->
            val p = 1_900 + listOf(0, 2, 4, 2, 0, -2, -4, -2)[i % 8]
            "${1_600_000_200_000L + i * 300_000L},$p,${p + 1.5},${p - 1},${p + 0.5},100"
        }
        val request = CsvImportRequest(instrument = "XAGUSD", assetClass = AssetClass.METAL, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5,
            volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false, instrumentType = InstrumentType.CFD)
        return (CsvDatasetImporter(c.datasetCatalog!!).import(text.byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    @Test fun deepResearchRechecksThePlanAndConsumesEachApprovalOnlyOnce() {
        val c = controller(temp.newFolder())
        show(c)
        val first = ask(c, "Deep research XAGUSD M5 five years")
        assertNull(c.mission)
        assertTrue(first.text, "1825 days" in first.text)
        c.chat.changeSettings(c.chat.settings.copy(minutes = 15))
        click("chat_action_start_research")
        assertNull(c.mission)
        val updated = c.chat.messages.last()
        assertTrue(updated.text, "15 min" in updated.text)
        click("chat_action_start_research")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.NEEDS_DATA }
        val id = c.mission!!.id
        assertEquals(1000, c.mission!!.budget.searchTrials)
        assertEquals(15, c.mission!!.budget.maxMinutes)
        rule.runOnIdle { c.chat.act(updated, updated.actions.single()) }
        assertEquals(id, c.missions.single().id)
        assertEquals(0, researchAsked)
    }

    @Test
    fun aQuestionIsAnsweredFromTheChartWithItsEvidenceAndSurvivesARestart() {
        val dir = temp.newFolder()
        val c = controller(dir)
        show(c)
        rule.onNodeWithTag("chat_send").assertIsNotEnabled()
        val a = ask(c, "Where are support and resistance?")
        assertTrue(a.text, a.text.contains("support") && a.source.contains("closed bars"))
        assertTrue("demo prices are named", a.warnings.single().contains("demo prices"))
        rule.onNodeWithTag("chat_answer_${a.id}").assertExists()
        rule.onAllNodesWithTag("chat_evidence_line_E1").assertCountEquals(0)
        click("chat_evidence_${a.id}")
        rule.onNodeWithTag("chat_evidence_line_E1").assertExists()
        rule.onNodeWithTag("chat_ask_model_${a.id}").assertDoesNotExist()
        assertTrue("without a model nothing is asked", asked.isEmpty())

        waitUntil { controller(dir).chat.messages.size == 2 }
        assertEquals(a, controller(dir).chat.messages.last())
        click("chat_clear")
        assertTrue(c.chat.messages.isEmpty())
    }

    @Test
    fun anotherMarketIsOpenedBeforeItIsAnswered() {
        val c = controller(temp.newFolder())
        val before = c.terminal.state.activePane().instrumentId
        c.showDatasetOnChart(import(c))
        waitUntil { c.terminal.isDataset(c.terminal.state.activePane()) }
        c.terminal.updateActivePane(instrumentId = before)
        show(c)
        val a = ask(c, "What is the trend of silver on M5?")
        assertEquals(ChatActionKind.OPEN_CHART, a.actions.single().kind)
        assertTrue("nothing is answered from the wrong bars", a.evidence.isEmpty())
        click("chat_action_open_chart")
        waitUntil { !c.chat.busy && c.chat.messages.last().id != a.id }
        val read = c.chat.messages.last()
        assertTrue("${read.source} ${read.text}", read.source.startsWith("XAGUSD 5m") && read.source.contains("imported dataset"))
        assertTrue("imported prices are no demo prices", read.warnings.none { it.contains("demo") })
        rule.onAllNodesWithTag("chat_action_open_chart").assertCountEquals(0)
    }

    @Test
    fun aModelAnswersOnlyAfterConsentAndItsLimitsAreShown() {
        val c = controller(temp.newFolder())
        c.chat.changeSettings(c.chat.settings.with("vendor/model", "2.50"))
        show(c)
        val a = ask(c, "What is the trend?")
        assertEquals("no request without a tap", 0, asked.size)
        click("chat_ask_model_${a.id}")
        waitUntil { c.chat.offer != null }
        rule.onNode(hasText("USD 0.012", substring = true)).assertExists()
        click("chat_offer_text")
        rule.onNode(hasText("exact text")).assertExists()
        assertEquals(0, sent)
        click("chat_offer_drop")
        assertNull(c.chat.offer)
        assertEquals(0, sent)

        click("chat_ask_model_${a.id}")
        waitUntil { c.chat.offer != null }
        click("chat_offer_send")
        waitUntil { c.chat.messages.last().model.isNotEmpty() }
        assertEquals(1, sent)
        val m = c.chat.messages.last()
        assertEquals("vendor/model", m.model)
        assertEquals(a.answers, m.answers)
        rule.onNode(hasText("Not in the evidence: news")).assertExists()
        assertFalse("one answer of the model for a question", c.chat.canAsk(a))

        c.chat.changeSettings(c.chat.settings.with(limitUsd = "0.01").copy(answerAtOnce = true))
        ask(c, "How volatile is it?")
        waitUntil { c.chat.notice != null }
        rule.onNode(hasText("cap exhausted", substring = true)).assertExists()
        assertEquals(1, sent)
    }

    @Test
    fun aResearchStartsFromTheConversationAndIsControlledThere() {
        val c = controller(temp.newFolder())
        show(c)
        val question = ask(c, "Research why support levels break")
        assertNull("no market is named, so nothing starts", c.mission)
        assertEquals(ChatActionKind.START_RESEARCH, question.actions.single().kind)

        val plan = ask(c, "Research gold on M5 and find a trend rule")
        assertNull("A clear instruction is still only a proposal", c.mission)
        assertTrue(plan.missionId.isEmpty())
        rule.onAllNodesWithTag("chat_action_start_research")[0].performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertNull(c.mission)
        click("mission_start")
        waitUntil { c.mission != null }
        val started = c.chat.messages.last()
        assertEquals(c.mission!!.id, started.missionId)
        rule.onNodeWithTag("chat_mission_${started.missionId}").assertExists()
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.NEEDS_DATA }
        assertEquals("the owner did not agree to paid proposals", 0, researchAsked)
        assertTrue(ask(c, "How far is the research?").text.contains("waiting"))
        ask(c, "Cancel the research")
        assertEquals("a question comes first", MissionState.NEEDS_DATA, c.mission!!.state)
        click("chat_action_cancel_mission")
        waitUntil { c.mission?.state == MissionState.CANCELLED }
    }

    @Test fun disablingTheLevelPresetPreservesOwnerReviewAndOfflineResearch() {
        val dir = temp.newFolder()
        val before = controller(dir)
        assertTrue(before.power.change(before.power.rules.copy(levelStudies = false)))
        val c = controller(dir)
        assertFalse(c.power.rules.levelStudies)
        show(c)
        val proposal = ask(c, "Research XAUUSD on M5 for a support bounce or break")
        assertNull(c.mission)
        assertEquals(ChatActionKind.START_RESEARCH, proposal.actions.single().kind)
        click("chat_action_start_research")
        rule.onNodeWithTag("mission_levels").assertDoesNotExist()
        rule.onNodeWithTag("level_resources").assertDoesNotExist()
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state == MissionState.NEEDS_DATA }
        val m = c.mission!!
        assertNull(m.levelRequest)
        assertTrue(c.missions.all { it.id == m.id })
        assertEquals(m.id, c.chat.messages.last().missionId)
        assertEquals(0, sent + researchAsked)
    }

    @Test fun soraniLevelStudyNeedsAnOwnerAndKeepsTheSameIdAfterRestart() {
        val home = temp.newFolder()
        val c = controller(home)
        val first = 1_600_000_200_000L
        val csv = "timestamp,open,high,low,close,volume\n" + (0 until 5000).joinToString("\n") { i ->
            val x = 1700 + 2 * kotlin.math.sin(i * 0.0201) + kotlin.math.sin(i * 0.31)
            "${first + i * 300_000L},$x,${x + 0.1},${x - 0.1},$x,100"
        }
        val source = CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "TEST", source = "fixture",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5, volumeSemantics = DatasetVolumeSemantics.SYNTHETIC,
            isSynthetic = true, instrumentType = InstrumentType.SYNTHETIC)
        assertTrue(CsvDatasetImporter(c.datasetCatalog!!).import(csv.byteInputStream(), source) is ImportResult.Success)
        val chart = c.terminal.state.activePane()
        show(c)
        val goal = "لەسەر گۆڵد XAUUSD بە M5 بپشکنە ئایا پێش گەیشتنی نرخ بە زۆنی پشتگیری یان بەرگری دەتوانین گەڕانەوە یان شکاندن پێشبینی بکەین. دواتر بپشکنە چاوەڕوانی پشتڕاستکردنەوە دوای خەرجییەکان سوودی هەیە یان نا."
        val plan = ask(c, goal)
        assertEquals(ChatActionKind.START_RESEARCH, plan.actions.single().kind)
        assertNull(c.mission)
        click("chat_action_start_research")
        rule.onNodeWithTag("level_synthetic").assertExists()
        rule.onNodeWithTag("mission_start").assertIsNotEnabled()
        assertTrue(c.missions.isEmpty())
        click("level_explore_import")
        click("level_price_BID")
        rule.onNodeWithTag("level_spread").performTextReplacement("20")
        waitUntil { rule.onAllNodesWithTag("level_prerequisite").fetchSemanticsNodes().isEmpty() }
        click("mission_start")
        waitUntil { c.mission?.over == true && !c.missionRunning }
        val result = c.mission!!
        assertEquals(result.message, MissionState.COMPLETE, result.state)
        assertEquals(goal, result.levelRun!!.plan.originalGoal)
        assertTrue(result.levelRun!!.plan.synthetic)
        assertNull(result.holdout)
        assertEquals(0, sent + researchAsked)
        assertEquals(result.id, c.chat.messages.last().missionId)
        assertEquals(chart, c.terminal.state.activePane())
        rule.runOnIdle { c.chat.act(plan, plan.actions.single()) }
        assertEquals(1, c.missions.size)
        val back = controller(home)
        back.loadMissions()
        waitUntil { back.missions.size == 1 }
        rule.runOnIdle { back.chat.send("بەڵگەی توێژینەوە") }
        waitUntil { back.chat.messages.lastOrNull()?.missionId == result.id && back.chat.messages.last().evidence.isNotEmpty() }
        assertTrue("دەستکرد" in back.chat.messages.last().text)
        assertEquals(result.reportHash, back.missions.single().reportHash)
        assertEquals(0, sent + researchAsked)
    }

    @Test
    fun speechFillsTheQuestionAndSendsNothing() {
        val c = controller(temp.newFolder())
        c.chat.changeSettings(c.chat.settings.copy(speechLanguage = "ckb-IQ"))
        show(c)
        click("chat_speak")
        val request = shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, request.intent.action)
        assertEquals("ckb-IQ", request.intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(request.intent, Activity.RESULT_OK, Intent().putStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS, arrayListOf("ڕەوتی بازاڕ"))) }
        rule.waitForIdle()
        rule.onNode(hasText("ڕەوتی بازاڕ")).assertExists()
        assertTrue(c.chat.messages.isEmpty())
    }

    @Test
    fun theSettingsPanelKeepsModelLimitConsentAndLanguage() {
        val dir = temp.newFolder()
        val c = controller(dir)
        rule.setContent { QuantSettingsSections(c) }
        rule.waitForIdle()
        rule.onNodeWithTag("master_ai_at_once").assertDoesNotExist()
        rule.onNodeWithTag("master_ai_model").performTextInput("vendor/model")
        rule.onNodeWithTag("master_ai_limit").performTextInput("2.50")
        click("master_ai_save")
        click("master_ai_at_once")
        assertTrue(c.chat.settings.mayAnswerAtOnce)
        click("master_ai_proposals_2")
        click("master_ai_rules_3")
        click("master_ai_language_ckb-IQ")
        waitUntil { controller(dir).chat.settings == c.chat.settings }
        assertEquals(2 to 3, controller(dir).chat.settings.let { it.proposals to it.rules })
        rule.onNodeWithTag("master_ai_limit").performTextReplacement("5")
        click("master_ai_save")
        assertFalse("a new limit needs a new consent", c.chat.settings.mayAnswerAtOnce)
    }
}
