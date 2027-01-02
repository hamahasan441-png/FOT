package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.model.layout.LayoutStore
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.found.FoundBook
import com.fot.core.p23.omega.found.FoundEngine
import com.fot.core.p23.omega.found.FoundPast
import com.fot.core.p23.omega.found.FoundStage
import com.fot.core.p23.omega.found.FoundStep
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.campaign.CampaignState
import com.fot.core.p23.qx.campaign.HypothesisState
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.core.p23.storage.P23JsonStore
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.MasterAiContent
import com.fot.feature.autonomous.OmegaLabScreen
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.autopilotLine
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** From the idea of the owner over the one permission to the results, and the one word that only the owner can give to an engine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class AutopilotUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val scheduled = ArrayList<Pair<Boolean, Boolean>>()
    private val archive = madeArchive(asked)
    /** What the test shows: the sheet of Master AI, Research, the Lab or the settings. */
    private var place by mutableStateOf("sheet")

    private val zone = TimeZone.getDefault()
    /** FOT works by itself at night, so the clock of this phone shows the afternoon whenever the test runs. */
    @Before fun byDay() = TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(14 - Instant.now().atOffset(ZoneOffset.UTC).hour)))
    @After fun end() { TimeZone.setDefault(zone); LayoutStore.dropSharedInstances() }

    private fun controller(dir: File) = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true, archiveTransport = { archive }).apply {
        power.phone = { PhoneState(batteryPercent = 90) }
        researcher.schedule = { on, charging -> scheduled += on to charging }
        selectDestination(QuantDestination.AUTOPILOT)
    }
    private fun show(c: AutonomousController) = rule.setContent {
        when (place) {
            "sheet" -> Column(Modifier.verticalScroll(rememberScrollState())) { MasterAiContent(c, onOpenLab = { place = "lab" }) }
            "research" -> QuantOsScreen(controller = c, onOpenMasterAi = { place = "sheet" }, onOpenLab = { place = "lab" })
            "lab" -> OmegaLabScreen(c, onClose = { place = "research" })
            else -> Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c, startOpen = emptySet()) }
        }
    }
    private fun go(to: String) { rule.runOnIdle { place = to }; rule.waitForIdle() }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    /** [step] names the wait, because the line of a timeout is the one below for every wait. */
    private fun until(step: String, limitMs: Long = 60_000, what: () -> Boolean) {
        try { rule.waitUntil(limitMs) { mainTurn(); what() } } catch (e: ComposeTimeoutException) { throw AssertionError("Timed out: $step", e) }
        rule.waitForIdle()
    }
    private fun shows(tag: String, text: String) { rule.onNode(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).assertExists() }

    @Test
    fun oneIdeaAndOnePermissionLeadToATestAndAReport() {
        val dir = temp.newFolder()
        val c = controller(dir)
        show(c)
        until("the first look at the campaigns") { c.campaigns.view != null }
        rule.onNodeWithTag("autopilot_entry").assertDoesNotExist()
        rule.onNodeWithTag("chat_idea").assertIsNotEnabled()
        // An idea without a reason that FOT can measure is asked back, and nothing is guessed.
        rule.onNodeWithTag("chat_input").performTextReplacement("Bitcoin is good")
        click("chat_idea")
        rule.onNodeWithTag("idea_text").assertTextContains("Bitcoin is good")
        rule.onNodeWithTag("idea_question").assertExists()
        click("idea_choice_1")
        rule.onNodeWithTag("idea_claim").assertTextContains("a fast fall", substring = true)
        rule.onNodeWithTag("idea_text").performTextReplacement("After a fast fall, Bitcoin often turns on 4h")
        click("idea_read")
        rule.onNodeWithTag("idea_claim").assertTextContains("The price rises after a fast fall", substring = true)
        rule.onNodeWithTag("idea_wrong").assertExists()
        rule.onNodeWithTag("idea_simpler").assertExists()
        click("idea_limits")

        // The card starts with the market that the idea names, asks no model, and says every limit.
        rule.onNodeWithTag("permission_nights").assertTextContains("14")
        rule.onNodeWithTag("permission_rules").assertTextContains("40")
        rule.onNodeWithTag("permission_no_ai").assertExists()
        shows("permission_card", "Sends an order with real money")
        rule.onNodeWithTag("permission_yes").assertIsNotEnabled()
        shows("permission_problem", "Accept the terms")
        click("permission_nights_less")
        rule.onNodeWithTag("permission_nights").assertTextContains("7")
        click("permission_rules_less")
        click("permission_charging")
        assertEquals("nothing is fetched and nothing begins before the owner allows it", 0, asked.size)
        assertTrue(c.campaigns.view!!.campaigns.isEmpty())
        click("permission_terms")
        until("the terms are saved") { c.campaigns.view!!.terms }
        rule.onNodeWithTag("permission_yes").assertIsEnabled()
        click("permission_yes")
        until("the campaign begins and the Lab opens") { c.campaigns.view?.active != null && place == "lab" }
        val p = c.campaigns.view!!.active!!.permission
        assertEquals(listOf("BTCUSDT 4H"), p.markets.map { it.label })
        assertEquals(listOf<Any>(7, 20, "0", "", false), listOf(p.nights, p.rules, p.aiCapUsd, p.model, p.onlyCharging))
        until("its nights are planned") { scheduled.lastOrNull() == true to false }
        assertNull(c.campaigns.page)

        // The Lab shows the campaign in five parts. One test now runs also in the daytime.
        rule.onNodeWithTag("lab_over").assertTextContains("before the first night", substring = true)
        rule.onNodeWithTag("campaign_nights").assertExists()
        until("nothing works") { c.campaigns.working == null }
        click("campaign_test")
        until("the test of the first hypothesis", 300_000) { c.campaigns.working == null && !c.missionActive && c.campaigns.view!!.newest!!.hypotheses.any { it.over } }
        val done = c.campaigns.view!!.newest!!
        val h = done.hypotheses.first { it.over }
        assertTrue("random prices pass nothing: ${h.lesson}", h.state == HypothesisState.FAILED || h.state == HypothesisState.UNCLEAR)
        assertTrue(asked.isNotEmpty() && asked.all { "/BTCUSDT/" in it })
        assertEquals(1, done.nights.size)
        rule.onNodeWithTag("lab_over").assertTextContains("night 1 of 7", substring = true)
        until("the Lab opens its mission") { c.mission?.id == h.missionId }
        click("lab_tab_1")
        rule.onNodeWithTag("campaign_idea").assertTextContains("After a fast fall, Bitcoin often turns on 4h")
        rule.onNodeWithTag("hypothesis_H1").assertExists()
        rule.onNodeWithTag("hypothesis_text").performTextReplacement("Bitcoin is good for me")
        click("hypothesis_add")
        until("why the words were not taken") { c.campaigns.problem != null }
        rule.onNodeWithTag("hypothesis_text").performTextReplacement("It rises after a new high with much volume")
        click("hypothesis_add")
        until("the hypothesis of the owner waits") { c.campaigns.view!!.active!!.hypotheses.any { it.state == HypothesisState.WAITS } }
        rule.onNodeWithTag("hypothesis_H2").assertExists()
        click("lab_tab_2")
        rule.onNodeWithTag("campaign_result").assertTextContains("No rule has passed yet")
        rule.onNodeWithTag("result_H1").assertExists()
        click("lab_tab_3")
        rule.onNodeWithTag("engines_none").assertExists()
        click("engines_built_in")
        rule.onNode(hasText("Market structure")).assertExists()
        click("lab_tab_4")
        rule.onNode(hasText("You allowed 7 nights, 20 rules", substring = true)).assertExists()

        // The report says the same in words, and reading it is remembered.
        go("research")
        rule.onNodeWithTag("autopilot_name").assertTextContains("After a fast fall", substring = true)
        click("autopilot_morning")
        rule.onNodeWithTag("report_title").assertExists()
        shows("report_page", "H1, BTCUSDT 4H")
        rule.onNodeWithTag("report_tonight").assertTextContains("H2", substring = true)
        click("report_back")
        rule.onNodeWithTag("chat_input").assertExists()

        // Pause, a restart, and the end after a question.
        click("autopilot_open")
        assertEquals("lab", place)
        click("lab_tab_0")
        click("campaign_pause")
        until("the pause is saved") { c.campaigns.view!!.active!!.state == CampaignState.PAUSED && scheduled.last() == false to true }
        assertEquals("Autopilot is paused by you", autopilotLine(c))
        LayoutStore.dropSharedInstances()
        val again = controller(dir)
        again.campaigns.load()
        until("the campaigns after a restart") { again.campaigns.view != null }
        assertEquals(c.campaigns.view!!.campaigns, again.campaigns.view!!.campaigns)
        click("campaign_end")
        rule.onNodeWithTag("campaign_end_dialog").assertExists()
        assertFalse(c.campaigns.view!!.newest!!.over)
        rule.onNodeWithTag("campaign_end_dialog_confirm").performSemanticsAction(SemanticsActions.OnClick)
        until("the end is saved") { c.campaigns.view!!.newest!!.over }
        shows("campaign_ended", "You ended it.")
        rule.onNodeWithTag("campaign_pause").assertDoesNotExist()
        assertNull(autopilotLine(c))
    }

    @Test
    fun whatAPaidModelMayCostStandsOnTheCardAndTheOwnerCanTakeItAway() {
        val c = controller(temp.newFolder())
        c.chat.changeSettings(c.chat.settings.with("vendor/model", "2.50"))
        show(c)
        until("the first look at the campaigns") { c.campaigns.view != null }
        // The same idea in Sorani.
        rule.onNodeWithTag("chat_input").performTextReplacement("دوای دابەزینی خێرا نرخ دەگەڕێتەوە")
        click("chat_idea")
        rule.onNodeWithTag("idea_claim").assertTextContains("a fast fall", substring = true)
        click("idea_limits")
        rule.onNodeWithTag("permission_cost").assertTextContains("$3")
        shows("permission_card", "go to OpenRouter")
        repeat(3) { click("permission_cost_less") }
        rule.onNodeWithTag("permission_cost").assertTextContains("$0")
        shows("permission_card", "No model is asked")
        click("permission_cost_more")
        click("permission_terms")
        until("the terms are saved") { c.campaigns.view!!.terms }
        click("permission_yes")
        until("the campaign begins") { c.campaigns.view?.active != null }
        val p = c.campaigns.view!!.active!!.permission
        assertEquals("1" to "vendor/model", p.aiCapUsd to p.model)
        assertEquals("an idea without a market begins on all of them", 6, p.markets.size)
        c.campaigns.end(c.campaigns.view!!.active!!.id)
        until("the end is saved") { c.campaigns.view!!.active == null }
    }

    @Test
    fun onlyTheOwnerGivesAnEngineAVoiceAndOneTapStopsAll() {
        val dir = temp.newFolder()
        val recipe = QxStrategyRecipe(QxRecipeFamily.FACTOR_SCORE, 20, 50, 14, 50, 1.5, 2.0, "Sellers are done when volume dries up at the low.", "The market only rises.", "-1 * delta(close, 7)", 60, 1.0)
        fun engine(n: Int, name: String, stage: FoundStage, proven: Boolean) = FoundEngine("found-$n", n, name, 1, "BTCUSDT", Timeframe.H4, AssetClass.CRYPTO, recipe.copy(rsiThreshold = 50 + n), "plan-$n", madeAtMs = 1_700_000_000_000L, stage = stage,
            past = FoundPast(1_600_000_000_000L, 1_650_000_000_000L, 1_700_000_000_000L, 200, 100, 0.31, 0.22, 0.14, 4.0), proven = proven, steps = listOf(FoundStep(1_700_000_000_000L, stage, "Made for the test.")))
        assertTrue(P23JsonStore(File(dir, "p2.2/found-engines.json"), FoundBook.serializer()).save(FoundBook(listOf(engine(1, "Quiet volume turn", FoundStage.YOUR_WORD, true), engine(2, "Weak close", FoundStage.SILENT, false)))))
        val c = controller(dir)
        place = "research"
        show(c)
        until("two engines are read") { c.campaigns.view?.engines?.size == 2 }
        val market = ReadMarket("BTCUSDT", "4H", "any")
        assertNull("nobody hears it before the owner says so", c.terminal.readings.reader.found(market))
        rule.onNodeWithTag("autopilot_your_turn").assertExists()

        click("engine_E2")
        rule.onNodeWithTag("engine_page").assertExists()
        rule.onNodeWithTag("engine_voice").assertDoesNotExist()
        rule.onNodeWithTag("engine_new").assertExists()
        c.campaigns.giveVoice("found-2")
        until("why it gets no voice") { c.campaigns.problem != null }
        shows("engine_problem", "stays silent")
        assertNull(c.terminal.readings.reader.found(market))
        click("engine_back")

        click("autopilot_turn_E1")
        shows("engine_page", "never make one alone")
        click("engine_voice")
        until("the voice is saved") { c.campaigns.view!!.engines.first { it.number == 1 }.stage == FoundStage.VOICE }
        val voice = c.terminal.readings.reader.found(market)
        assertNotNull(voice)
        assertEquals(1, voice!!.names.size)
        assertNull("only on the market that it was made for", c.terminal.readings.reader.found(ReadMarket("BTCUSDT", "1H", "any")))
        click("engine_silent")
        until("the silence is saved") { c.campaigns.view!!.engines.first { it.number == 1 }.stage == FoundStage.SILENT }
        assertNull(c.terminal.readings.reader.found(market))

        // One tap in the settings: the engines are not compared with new prices either, until the owner wants it.
        assertTrue(c.campaigns.view!!.watching)
        go("settings")
        rule.onNodeWithTag("stop_all_works").assertTextContains("Found engines", substring = true)
        click("stop_all")
        until("everything is stopped") { !c.campaigns.view!!.watching && c.desk.message != null }
        shows("stop_all_card", "NOTHING WORKS BY ITSELF")
        rule.onNodeWithTag("stop_all_works").assertTextContains("Everything is stopped", substring = true)
        go("research")
        click("engine_back")
        rule.onNodeWithTag("engines_rest").assertExists()
        click("engines_watch")
        until("the engines are watched again") { c.campaigns.view!!.watching }
        rule.onNodeWithTag("engines_rest").assertDoesNotExist()
    }
}
