package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.marketdata.MarketDataService
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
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
import org.robolectric.shadows.ShadowLooper

/** The owner asks every market of the app one question, opens an answer and keeps the question. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class ScanUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val hour = 3_600_000L
    private val now = 1_797_292_800_000L + hour / 2
    private var toChart = 0

    private fun open(live: Boolean): AutonomousController {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false, wallClockMs = { now })
        val c = AutonomousController(filesDir = dir, terminal = terminal, persist = true, liveTransport = { binanceAnswers { now } })
        val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
        terminal.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = live, instruments = listOf(btc)))
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { QuantOsScreen(controller = c, onOpenChart = { toChart++ }) }
        rule.waitForIdle()
        return c
    }

    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun write(tag: String, text: String) { rule.onNodeWithTag(tag).performTextReplacement(text); rule.waitForIdle() }
    private fun waitFor(what: () -> Boolean) { rule.waitUntil(timeoutMillis = 30_000) { ShadowLooper.idleMainLooper(); what() }; rule.waitForIdle() }
    private fun shown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun written(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text

    @Test
    fun everyMarketAnswersAndAnAnswerOpensOnTheChart() {
        val c = open(live = true)
        val own = c.importTestBars(rows = 600, instrument = "MINE")
        rule.onNodeWithTag("scan_run").assertIsNotEnabled()
        click("scan_ready_0")
        assertEquals("the owner can read and change what a ready condition asks", "close > delay(ts_max(high, 20), 1)", written("scan_condition"))
        val before = c.terminal.state
        write("scan_condition", "close > 0")
        click("scan_size_4H")
        click("scan_run")
        waitFor { c.scans.result != null && !c.scans.working }
        val r = c.scans.result!!
        assertEquals("a scan never touches the chart", before, c.terminal.state)
        assertEquals(setOf("BTCUSDT", own), r.rows.filter { !it.synthetic }.map { it.market.key }.toSet())
        assertTrue(r.rows.all { it.met && it.problem.isEmpty() })
        assertTrue(shown("${r.rows.size} of ${r.rows.size} markets meet it."))
        assertTrue("an old dataset is named old", r.rows.single { it.market.key == own }.old && shown("This bar is old."))
        assertFalse(r.rows.single { it.market.key == "BTCUSDT" }.old)

        click("scan_open_$own")
        waitFor { c.terminal.datasetFor()?.datasetId == own && c.terminal.state.activePane().timeframeLabel == "4H" }
        click("scan_open_XAUUSD")
        assertEquals(listOf("XAUUSD", "4H"), c.terminal.state.activePane().let { listOf(it.instrumentId, it.timeframeLabel) })
        assertEquals(2, toChart)
    }

    @Test
    fun aConditionIsKeptAndUsedByItsName() {
        val c = open(live = false)
        write("scan_condition", "close > nothing")
        click("scan_run")
        waitFor { c.scans.note != null && !c.scans.working }
        assertNull(c.scans.result)
        assertTrue(c.scans.note!!, "nothing" in c.scans.note!!)

        write("scan_condition", "std(close, 5) < std(close, 60)")
        click("scan_run")
        waitFor { c.scans.result != null && !c.scans.working }
        val first = c.scans.result!!
        assertEquals("live prices that are off give no answer", "Live data is switched off.", first.rows.single { it.market.key == "BTCUSDT" }.problem)
        val no = first.rows.filterNot { it.met }
        rule.onNodeWithTag("scan_row_BTCUSDT").assertDoesNotExist()
        assertTrue(shown("Show the ${no.size} other markets"))
        click("scan_others")
        rule.onNodeWithTag("scan_row_BTCUSDT").assertExists()

        write("scan_name", "x")
        click("scan_keep")
        assertTrue("a name that is too short says why", rule.onNodeWithTag("scan_name").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error) != null || shown("name"))
        assertTrue(c.scans.stored().isEmpty())
        write("scan_name", "quiet_now")
        click("scan_keep")
        assertEquals(listOf("my.quiet_now"), c.scans.stored().map { it.name })
        click("scan_stored_my.quiet_now")
        assertEquals("my.quiet_now", written("scan_condition"))
        click("scan_run")
        waitFor { c.scans.result !== first && c.scans.result != null && !c.scans.working }
        assertEquals("the name asks the same", first.rows.map { Triple(it.market.key, it.value, it.since) }, c.scans.result!!.rows.map { Triple(it.market.key, it.value, it.since) })
        // It is one of the stored formulas, so it can be drawn and used everywhere.
        assertEquals("std(close, 5) < std(close, 60)", c.p23Facade.artifacts.formula("my.quiet_now")!!.text)
    }

    @Test
    fun aScanDuringAReplayKnowsNothingLater() {
        val c = open(live = true)
        val bars = c.terminal.allCandles(c.terminal.state.activePane())
        val asOf = bars[bars.size - 100].openTimeEpochMs + hour
        assertNull(c.terminal.replayAt(MarketDataService.formatUtc(asOf)))
        write("scan_condition", "close > delay(close, 1)")
        click("scan_run")
        waitFor { c.scans.result != null && !c.scans.working }
        val r = c.scans.result!!
        assertEquals(asOf, r.asOfMs)
        assertTrue(shown("The chart shows a replay"))
        assertTrue(r.rows.filter { it.value != null }.let { rows -> rows.isNotEmpty() && rows.all { it.atMs <= asOf } })
        val shown = r.rows.single { it.market.key == c.terminal.state.activePane().instrumentId }
        assertEquals(bars[bars.size - 100].close > bars[bars.size - 101].close, shown.met)
    }
}
