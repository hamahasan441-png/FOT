package com.fot.app

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.fot.core.charts.template.ReadingMode
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.omega.engine.ScenarioEngine
import com.fot.core.p23.omega.exam.Voters
import com.fot.core.p23.omega.exam.SignalScore
import com.fot.core.p23.omega.exam.Judgement
import com.fot.core.p23.omega.exam.ExamReport
import com.fot.core.p23.omega.risk.RiskPlan
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.Verdict
import com.fot.feature.workspace.terminal.ChartRenderProbe
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.ResearchChart
import com.fot.feature.workspace.terminal.TerminalController
import com.fot.feature.workspace.terminal.TradesOnChart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** Smart, Pro and X on the one chart. The exchange is made for the test. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class ReadingUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val hour = 3_600_000L
    private var now = 1_797_292_800_000L + 30 * 24 * hour + hour / 2
    private lateinit var t: TerminalController
    /** The chart that the owner looks at gets 2,000 bars, and the forecast of the move needs 1,800. Most tests are faster without them. */
    private var deep = false

    private fun live(dir: File = temp.newFolder()): File {
        t = TerminalController(filesDir = dir, wallClockMs = { now })
        assertTrue(t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc))))
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        receive()
        return dir
    }

    private fun receive() {
        val feed = LiveMarketFeed(BinanceSpotProvider(binanceAnswers { now }) { now }, { now }, historyBars = 500)
        if (deep) feed.near = t.liveWanted().toSet()
        repeat(if (deep) 3 else 1) { t.publishLive(feed.step(t.liveWanted()).updates, feed.clockOffsetMs) }
    }

    private fun show() { rule.setContent { FotTheme { ChartTerminalScreen(controller = t) } }; rule.waitForIdle() }
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(60_000) { mainTurn(); condition() }; rule.waitForIdle() }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun count(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun spoken(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")
    private fun drawn(): List<Pair<String, Offset>> {
        rule.runOnIdle { rule.activity.window.decorView.run { draw(Canvas(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))) } }
        return ChartRenderProbe.lastReadings
    }

    @Test
    fun theThreeModesShowPartsOfTheSameReadingOnTheSameChart() {
        val dir = live()
        show()
        assertEquals("the app starts with the small one", ReadingMode.SMART, t.readings.mode)
        waitUntil { t.readingOf() != null }
        val smart = t.readingOf()!!
        assertTrue("a level is not a price after the last bar", "not observed prices" !in spoken("terminal_chart_pane_0"))
        rule.onNodeWithTag("reading_verdict", useUnmergedTree = true).assertTextContains(smart.world.verdict.label)
        assertTrue(spoken("reading_pill"), spoken("reading_pill").startsWith("Smart mode. ${smart.world.verdict.label}"))
        val bars = t.candlesFor(0)
        assertEquals("the reading is about the last finished bar", bars.last().openTimeEpochMs + hour, smart.world.closedMs)

        click("reading_pill")
        assertEquals(1, count("reading_sheet"))
        assertEquals(1, count("reading_answer"))
        assertEquals("Smart shows no list of numbers", 0, count("reading_facts"))
        click("reading_mode_PRO")
        assertEquals(1, count("reading_facts"))
        assertTrue(t.readingOf()!!.world === smart.world)
        click("reading_mode_X")
        assertTrue("a change of the mode calculates nothing", t.readingOf()!!.world === smart.world)
        val fan = smart.readings.of(ScenarioEngine)!!.points.size
        assertTrue("the scenarios have their places after the last bar", t.viewportFor(0, t.state.activePane(), bars.size).space >= fan)
        // A full-size sibling with a spoken description can hide the chart on Android.
        rule.onNodeWithTag("chart_reading_layer", useUnmergedTree = true)
            .assert(hasAnyAncestor(hasTestTag("terminal_chart_pane_0")))
        assertTrue(spoken("chart_reading_layer"), "% of the paths" in spoken("chart_reading_layer"))
        assertTrue(spoken("terminal_chart_pane_0"), "show what scenarios expect, not observed prices" in spoken("terminal_chart_pane_0"))
        assertTrue("the chart is the same one", bars === t.candlesFor(0) || bars == t.candlesFor(0))
        // The next start has the same mode.
        assertEquals(ReadingMode.X, TerminalController(filesDir = dir, wallClockMs = { now }).readings.mode)

        click("reading_mode_OFF")
        assertNull(t.readingOf())
        assertEquals(0, count("reading_pill") + count("chart_reading_layer"))
        t.readings.toggle()
        waitUntil { t.readingOf() != null }
        assertEquals("back to the last mode", ReadingMode.X, t.readings.mode)
    }

    @Test
    fun aSideSaysWhetherItWasTested() {
        live()
        t.readings.reader.judge = { Judgement(null, Voters.ALL, emptySet()) }
        show()
        waitUntil { t.readingOf() != null }
        // The made prices repeat themselves after some hours, so a side comes soon.
        var tries = 0
        while (t.readingOf()!!.world.idea == null) {
            assertTrue("no side in $tries hours", tries++ < 80)
            now += hour
            rule.runOnIdle { receive() }
            waitUntil { t.readingOf()?.world?.closedMs == t.candlesFor(0).last().openTimeEpochMs + hour }
        }
        val w = t.readingOf()!!.world
        assertTrue(spoken("reading_pill"), "${w.verdict.label}. Not tested" in spoken("reading_pill"))
        rule.onNodeWithTag("reading_standing", useUnmergedTree = true).assertTextContains("not tested")

        val score = SignalScore(200, 100, 60, 140, -0.02, -0.25, 0.01, 0.6)
        val report = ExamReport(w.symbol, w.timeframe, w.feedId, false, 0, 1, 2, 10_000, 800, 12, null, emptyList(), score)
        t.readings.reader.judge = { Judgement(report, Voters.ALL, emptySet()) }
        rule.runOnIdle { t.readings.reread() }
        waitUntil { count("reading_standing") == 1 && "Unproven" in spoken("reading_pill") }
        t.readings.costsPct = { 0.24 }
        t.readings.costLimitPct = { 0.001 }
        click("reading_pill")
        assertEquals("costs above the limit of the owner are named", 1, count("reading_expensive"))
        assertEquals(1, count("reading_standing_text"))
        assertEquals("what the costs take from this plan", 1, count("reading_costs"))
        assertEquals("too few bars for a forecast of the move, so nothing is said about the stop", 0, count("reading_risk"))
        assertTrue(rule.onAllNodes(hasText("No proof that the signals are better than random ones.", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())

        t.readings.reader.judge = { Judgement(report, Voters.PROVEN, EngineId.entries.toSet()) }
        rule.runOnIdle { t.readings.reread() }
        waitUntil { t.readingOf()?.world?.verdict == Verdict.WAIT || t.readingOf()?.world?.verdict == Verdict.NO_TRADE }
        assertEquals("nobody may speak, so there is no side to judge", 0, count("reading_standing"))
    }

    @Test
    fun aMarkOpensItsEvidenceWithSourceAndTimes() {
        live()
        t.readings.choose(ReadingMode.PRO)
        show()
        waitUntil { t.readingOf() != null }
        rule.waitForIdle()
        val marks = drawn()
        val r = t.readingOf()!!
        assertTrue("$marks", marks.isNotEmpty() && marks.all { it.first in r.evidence || r.signals.any { s -> s.id == it.first } })
        val (id, at) = marks.last()
        rule.onNodeWithTag("terminal_chart_pane_0").performTouchInput { click(at) }
        waitUntil { t.readings.open }
        val chosen = t.readings.chosen!!
        assertTrue("$id or one next to it", marks.any { it.first == chosen })
        assertEquals(1, count("reading_evidence_$chosen") + count("reading_signal_$chosen"))
        assertNull("the tap is not a tap on a bar", t.crosshairForPane(0))
        t.readings.close()
        rule.waitForIdle()
        assertEquals(0, count("reading_sheet"))
    }

    @Test
    fun theLevelsOfALiveIdeaGoToTheOrderFormAndThoseOfThePastDoNot() {
        val asked = ArrayList<List<Any?>>()
        deep = true
        live()
        show()
        waitUntil { t.readingOf() != null }
        // The made market turns every few hours, so one of the next bars has an idea.
        for (k in 1..80) {
            if (t.readingOf()!!.world.verdict in setOf(Verdict.BUY, Verdict.SELL)) break
            now += hour
            rule.runOnIdle { receive() }
            val end = t.candlesFor(0).last().openTimeEpochMs + hour
            waitUntil { t.readingOf()?.world?.closedMs == end }
        }
        val w = t.readingOf()!!.world
        assertTrue("${w.verdict}", w.verdict in setOf(Verdict.BUY, Verdict.SELL))
        click("reading_pill")
        assertEquals("nobody takes orders here", 0, count("reading_order"))
        t.readings.close()
        t.readings.toOrder = { symbol, up, stop, target -> asked += listOf(symbol, up, stop, target) }
        rule.waitForIdle()
        click("reading_pill")
        click("reading_order")
        assertEquals(listOf(listOf("BTCUSDT", w.verdict == Verdict.BUY, w.idea!!.stop, w.idea!!.target)), asked)
        assertEquals("the page closes for the form", 0, count("reading_sheet"))

        // The same idea with the stop that follows how far the market moves.
        click("reading_pill")
        assertEquals(1, count("reading_risk"))
        click("reading_order_even")
        val even = RiskPlan.of(t.readingOf()!!, null)!!.evenStop
        assertEquals(listOf("BTCUSDT", w.verdict == Verdict.BUY, even, w.idea!!.target), asked.last())
        assertTrue("it is on the side of the loss", if (w.verdict == Verdict.BUY) even < w.idea!!.entry else even > w.idea!!.entry)
    }

    @Test
    fun theRunningBarIsDrawnApartAndNeverJoinsTheFinishedOnes() {
        live()
        show()
        assertEquals(1, count("chart_forming_bar"))
        assertTrue(spoken("chart_forming_bar").startsWith("Running bar, not finished"))
        val running = t.formingOn(t.state.activePane())!!
        assertTrue(t.candlesFor(0).none { it.openTimeEpochMs == running.openTimeEpochMs })
        waitUntil { t.readingOf()?.tentative != null }
        // The bar ends, and the reading follows.
        val before = t.readingOf()!!.world.closedMs
        now += hour
        rule.runOnIdle { receive() }
        waitUntil { t.readingOf()?.world?.closedMs == before + hour }
        // A replay shows the past: no running bar, and a reading that ends where the replay is.
        rule.runOnIdle { t.toggleReplay(); t.stepReplay(-20) }
        assertEquals(0, count("chart_forming_bar"))
        val past = t.state.replayAsOfMs!!
        waitUntil { t.readingOf() != null }
        assertTrue(t.readingOf()!!.world.closedMs <= past)
        assertNull(t.readingOf()!!.tentative)
        assertTrue(t.readingOf()!!.signals.all { it.closedMs <= past })
    }

    @Test
    fun demoBarsAreReadAndNamedButNothingIsSaved() {
        val dir = temp.newFolder()
        t = TerminalController(filesDir = dir)
        show()
        waitUntil { t.readingOf() != null }
        assertTrue(t.readingOf()!!.world.synthetic)
        click("reading_pill")
        assertTrue(t.readingOf()!!.signals.isEmpty())
        assertFalse(File(dir, "signals.json").exists())
        assertEquals("without a live market there is nothing to load", 0, count("reading_trades"))
    }

    @Test
    fun singleTradesRunOnlyWhileTheOwnerWantsThemAndSeesPro() {
        live()
        val said = ArrayList<String>()
        var on = false
        t.readings.trades = object : TradesOnChart {
            override val on get() = on
            override val message: String? = null
            override val offered = true
            override fun switch(wanted: Boolean) { on = wanted; said += "switch $wanted" }
            override fun shown(isVisible: Boolean) { said += "shown $isVisible" }
            override fun follow() { }
        }
        show()
        waitUntil { t.readingOf() != null }
        assertEquals("Smart needs none", emptyList<String>(), said)
        click("reading_pill"); click("reading_mode_PRO")
        assertEquals(listOf("shown true"), said)
        click("reading_trades")
        assertEquals("switch true", said.last())
        click("reading_mode_SMART")
        assertEquals("shown false", said.last())
    }

    @Test
    fun theChartOfTheResearchHasNoReading() {
        live()
        rule.setContent { FotTheme { ResearchChart(t) } }
        rule.waitForIdle()
        assertEquals(0, count("reading_pill") + count("chart_reading_layer"))
        assertNotNull(t.formingOn(t.state.activePane()))
    }

    @Test
    fun anotherLiveMarketCanBeComparedAndIsStillChosenAfterARestart() {
        val dir = temp.newFolder()
        t = TerminalController(filesDir = dir, wallClockMs = { now })
        val eth = btc.copy(id = InstrumentId("ETHUSDT"), symbol = "ETHUSDT", displayName = "ETH/USDT, Binance spot")
        assertTrue(t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc, eth))))
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        assertEquals("nothing is loaded that nobody asked for", listOf("BTCUSDT"), t.liveWanted().map { it.instrument.symbol })
        receive()
        t.readings.choose(ReadingMode.X)
        show()
        waitUntil { t.readingOf() != null }
        click("reading_pill")
        rule.onNode(hasText("None is compared here", substring = true)).assertExists()
        click("reading_compare")
        click("reading_compare_ETHUSDT")
        assertEquals(listOf("BTCUSDT", "ETHUSDT"), t.liveWanted().map { it.instrument.symbol })
        rule.runOnIdle { receive() }
        waitUntil { t.readingOf()?.world?.cross?.isNotEmpty() == true }
        // The made exchange gives both coins the same prices.
        val other = t.readingOf()!!.world.cross.single()
        assertEquals("ETHUSDT", other.symbol)
        assertEquals(1.0, other.basis.correlation!!, 1e-9)
        assertNull(other.split)
        rule.onNode(hasText("100 % of the bars in common", substring = true)).assertExists()
        // The next start compares them again. Without a reading nothing is loaded for it.
        val next = TerminalController(filesDir = dir, wallClockMs = { now })
        assertEquals(listOf("ETHUSDT"), next.compared)
        assertEquals(2, next.liveWanted().size)
        next.readings.choose(ReadingMode.OFF)
        assertEquals(1, next.liveWanted().size)
    }
}
