package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.quant.scenario.ForecastLedger
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.autonomous.ScenarioResearch
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowLooper

/** The owner weighs what may come next, sees it on the chart and lets later bars judge it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class ScenarioUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val hour = 3_600_000L
    // The exchange needs a moment after the end of a bar.
    private var now = 1_797_292_800_000L + 10_000
    private var toChart = 0
    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val id = LiveSeriesId(btc, Timeframe.H1)
    private val feed = LiveMarketFeed(BinanceSpotProvider(binanceAnswers { now }) { now }, { now }, historyBars = 500)

    private fun open(live: Boolean): AutonomousController {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false, wallClockMs = { now })
        val c = AutonomousController(filesDir = dir, terminal = terminal, persist = true, liveTransport = { binanceAnswers { now } })
        terminal.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = live, instruments = listOf(btc)))
        if (live) { terminal.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H"); poll(c) }
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { QuantOsScreen(controller = c, onOpenChart = { toChart++ }) }
        rule.waitForIdle()
        return c
    }

    private fun poll(c: AutonomousController) = c.live.received(feed.step(listOf(id)).updates, feed.clockOffsetMs)
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun waitFor(what: () -> Boolean) { rule.waitUntil(timeoutMillis = 30_000) { ShadowLooper.idleMainLooper(); what() }; rule.waitForIdle() }
    private fun shown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aLiveForecastIsFiledDrawnAndAnswered() {
        val c = open(live = true)
        assertTrue(shown("Nothing is recorded yet."))
        click("scenario_ahead_6")
        click("scenario_run")
        waitFor { c.scenarios.note != null && !c.scenarios.working }
        val r = c.scenarios.result ?: error(c.scenarios.note!!)
        assertTrue("the chart holds too few bars, so the exchange gave more", r.answer.bars >= 5_000)
        assertTrue(r.answer.notFiled, r.answer.filed)
        assertTrue(shown("Written into the record."))
        assertTrue(shown("close to a coin toss"))
        // Made prices repeat themselves, so the check decides here whether anything is claimed.
        assertTrue(shown(com.fot.core.p23.quant.scenario.ScenarioWords.answer(r.answer)))
        assertEquals("without evidence there is no signal", !r.answer.knows, shown("I don't know."))
        assertNull(c.p23Facade.scenarios.ledger.problem)

        click("scenario_show")
        assertEquals(1, toChart)
        val lines = c.terminal.drawingObjects(c.terminal.state.activePaneIndex).filter { it.id.startsWith(ScenarioResearch.PREFIX) }
        assertEquals(setOf(r.answer.reading.question.up, r.answer.reading.question.down), lines.flatMap { d -> d.anchors.map { it.price } }.toSet())
        assertTrue(lines.all { it.style.dashed && "Not observed" in it.label && it.symbol == "BTCUSDT" })
        click("scenario_show")
        assertEquals("a second time replaces them", 2, c.terminal.drawingObjects(c.terminal.state.activePaneIndex).count { it.id.startsWith(ScenarioResearch.PREFIX) })

        now += 6 * hour
        poll(c)
        waitFor { c.scenarios.tracks.singleOrNull()?.settled == 1 }
        assertTrue(shown("FOT: 1 judged, 0 open, too few to judge"))
    }

    @Test
    fun aFollowedMarketIsForecastAgainAndAgain() {
        val c = open(live = true)
        click("scenario_ahead_6")
        click("scenario_follow")
        waitFor { c.scenarios.recent.size == 1 }
        assertNotNull(c.scenarios.followsChart())
        repeat(3) { k ->
            now += 6 * hour
            poll(c)
            waitFor { c.scenarios.tracks.single().settled == k + 1 && c.scenarios.tracks.single().open == 1 }
        }
        val all = c.p23Facade.scenarios.ledger.all()
        assertEquals(4, all.size)
        assertTrue(all.all { it.author == ForecastLedger.FOT && it.ahead == 6 })
        assertTrue("they do not overlap", all.zipWithNext().all { (a, b) -> b.lastBarMs == a.lastBarMs + 6 * hour })
        click("scenario_follow")
        waitFor { c.scenarios.followsChart() == null }
        now += 6 * hour
        poll(c)
        waitFor { c.scenarios.tracks.single().open == 0 }
        assertEquals("nobody asked for a fifth", 4, c.p23Facade.scenarios.ledger.all().size)
    }

    @Test
    fun demoPricesAreWeighedButNotRecorded() {
        val c = open(live = false)
        click("scenario_ahead_6")
        click("scenario_run")
        waitFor { c.scenarios.note != null && !c.scenarios.working }
        assertTrue(c.p23Facade.scenarios.ledger.all().isEmpty())
        assertTrue(c.scenarios.note!!, "Demo" in c.scenarios.note!! || "needs" in c.scenarios.note!!)
        assertNull(c.scenarios.market())
    }
}
