package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.exam.ExamDesk
import com.fot.core.p23.omega.exam.ExamQuestion
import com.fot.core.p23.omega.exam.ExamVerdict
import com.fot.core.p23.omega.exam.ExamWords
import com.fot.core.p23.omega.exam.Voters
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
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** The owner tests the engines on the past of a market and chooses who may speak. The exchange is made for the test. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class ExamUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private var now = 1_797_292_800_000L + 10_000
    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val dir: File by lazy { temp.newFolder() }

    private fun open(): AutonomousController {
        val terminal = TerminalController(filesDir = dir, persist = false, wallClockMs = { now })
        val c = AutonomousController(filesDir = dir, terminal = terminal, persist = true, liveTransport = { binanceAnswers { now } })
        terminal.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc)))
        terminal.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        val feed = LiveMarketFeed(BinanceSpotProvider(binanceAnswers { now }) { now }, { now }, historyBars = 500)
        c.live.received(feed.step(listOf(LiveSeriesId(btc, Timeframe.H1))).updates, feed.clockOffsetMs)
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { QuantOsScreen(controller = c, onOpenChart = {}) }
        rule.waitForIdle()
        return c
    }

    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun waitFor(what: () -> Boolean) { rule.waitUntil(timeoutMillis = 240_000) { ShadowLooper.idleMainLooper(); what() }; rule.waitForIdle() }
    private fun shown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun count(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    @Test
    fun theExamIsRunShownKeptAndDecidesWhoSpeaks() {
        val c = open()
        assertEquals(1, count("exam_none"))
        click("exam_run")
        waitFor { c.exams.progress != null || c.exams.note != null }
        click("exam_run")
        waitFor { !c.exams.working }
        assertEquals("Stopped. Nothing was kept.", c.exams.note)
        assertTrue(c.p23Facade.exams.all().isEmpty())

        click("exam_run")
        waitFor { !c.exams.working && c.exams.reports.isNotEmpty() }
        val r = c.exams.reports.single()
        assertEquals("the chart has 500 bars, the exchange gave the others", 10_000, r.bars)
        assertEquals(c.exams.market(), r.market)
        assertTrue(shown(ExamWords.conclusion(r.signals)))
        assertEquals(1, count("exam_report"))
        val judged = r.lines.filter { it.verdict != ExamVerdict.NOT_HERE }
        judged.forEach { assertEquals(it.engine!!.name, 1, count("exam_line_${it.engine!!.name}")) }
        val line = judged.first { it.later != null }
        assertTrue("numbers come after a tap", !shown(ExamWords.measured(line)!!))
        rule.onNodeWithText(ExamWords.engine(line.engine)).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(shown(ExamWords.measured(line)!!))
        assertEquals("another start finds it", listOf(r), ExamDesk(dir.walk().first { it.name == "engine_exams.json" }).all())

        val market = r.market
        val judge = c.terminal.readings.reader.judge
        assertEquals(r.lines.filter { it.question == ExamQuestion.SIDE && it.verdict == ExamVerdict.WRONG_WAY }.map { it.engine!! }.toSet(), judge(market)!!.muted)
        click("exam_voters_PROVEN")
        waitFor { judge(market)!!.voters == Voters.PROVEN }
        assertEquals(EngineId.entries.toSet() - r.lines.filter { it.question == ExamQuestion.SIDE && it.verdict == ExamVerdict.HELPS }.map { it.engine!! }.toSet(), judge(market)!!.muted)
        assertTrue(shown(Voters.PROVEN.about))
    }
}
