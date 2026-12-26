package com.fot.app

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.MarketDataService
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.workspace.terminal.ReplayTimeForm
import com.fot.feature.workspace.terminal.TerminalController
import com.fot.feature.workspace.terminal.WatchlistPanel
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
import java.io.File

/** A replay is a point in time for every pane, and the watchlist shows real instruments. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class ReplayTimeTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val hour = 3_600_000L
    private fun utc(text: String) = MarketDataService.parseUtc(text)!!
    private fun TerminalController.end(pane: Int) = candlesFor(pane).lastOrNull()?.let { it.openTimeEpochMs + state.panes[pane].timeframe().minutes * 60_000L }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            assertTrue("timed out: $what", System.nanoTime() < end)
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
    }

    @Test fun noPaneShowsACandleThatEndedLater() {
        val t = TerminalController(filesDir = temp.newFolder())
        t.setLayout(ChartPaneLayout.TWO_VERTICAL)
        if (t.state.linkedTimeframe) t.toggleLinkTimeframe()
        t.setActivePane(1)
        t.updateActivePane(timeframeLabel = Timeframe.H4.label)
        t.setActivePane(0)
        t.updateActivePane(timeframeLabel = Timeframe.H1.label)
        t.toggleReplay()
        val asOf = t.state.replayAsOfMs!!
        assertEquals(asOf, t.end(0))
        assertTrue("the other pane has fewer candles than the replay count", t.end(1)!! in asOf - 4 * hour + 1..asOf)
        // Another timeframe or pane shows the same moment.
        for (frame in listOf(Timeframe.H4, Timeframe.D1, Timeframe.H1)) {
            t.updateActivePane(timeframeLabel = frame.label)
            assertTrue(frame.label, t.end(0)!! <= asOf)
            assertEquals(t.candlesFor(0).size - 1, t.replayIndex)
        }
        t.stepReplay(1)
        assertEquals(asOf + hour, t.state.replayAsOfMs)
        assertTrue(t.replayLabel(), MarketDataService.formatUtc(asOf + hour) in t.replayLabel())
    }

    @Test fun aTimeOutsideTheChartIsRefusedWithAReason() {
        val t = TerminalController(filesDir = temp.newFolder())
        t.updateActivePane(timeframeLabel = Timeframe.H1.label)
        val bars = t.candlesFor(0)
        assertTrue(t.replayAt("yesterday")!!.contains("UTC"))
        assertTrue(t.replayAt("2026-13-40")!!.contains("UTC"))
        assertTrue(t.replayAt("2001-01-01")!!.startsWith("The first candle here ended at"))
        assertTrue(t.replayAt("2090-01-01")!!.startsWith("The last candle here ended at"))
        assertNull(t.replayIndex)
        val wanted = bars[100].openTimeEpochMs + hour + hour / 2
        assertNull(t.replayAt(MarketDataService.formatUtc(wanted)))
        assertEquals("a candle that still ran is hidden", bars.take(101), t.candlesFor(0))
    }

    @Test fun anEarlierPartOfALongDatasetIsReadForItsTime() {
        val dir = temp.newFolder()
        fun open() = TerminalController(filesDir = dir).let { it to AutonomousController(filesDir = dir, terminal = it) }
        val (t, c) = open()
        c.showDatasetOnChart(c.importTestBars(rows = 12_000))
        t.updateActivePane(timeframeLabel = Timeframe.H1.label)
        val newest = t.candlesFor(0)
        val time = utc("2024-03-01 12:30")
        assertTrue(newest.size == 5_000 && newest.first().openTimeEpochMs > time)
        assertNull(t.replayAt("2024-03-01 12:30"))
        until("the part") { t.replayIndex != null }
        assertEquals(utc("2024-03-01 12:00"), t.end(0))
        assertTrue("${t.candlesFor(0).size}", t.candlesFor(0).size > 1_000)
        assertEquals(t.candlesFor(0), c.activeSeries().candles)
        assertTrue("the replay can go on", t.allCandles(t.state.activePane()).size > t.candlesFor(0).size + 1_000)

        val (again, _) = open()
        until("the part after a restart") { again.datasetFor() != null }
        assertEquals("the same moment after a restart", t.candlesFor(0), again.candlesFor(0))

        t.toggleReplay()
        until("the newest bars") { t.datasetFor()?.untilMs == null }
        assertEquals(newest, t.candlesFor(0))
        assertTrue(t.replayAt("2023-01-01")!!.startsWith("The first candle here ended at 2024-01-01"))
    }

    @Test fun theFormGoesToTheTimeOrSaysWhyNot() {
        val t = TerminalController(filesDir = temp.newFolder())
        var closed = false
        rule.setContent { FotTheme { Column { ReplayTimeForm(t) { closed = true } } } }
        rule.onNodeWithTag("replay_time_text").performTextReplacement("soon")
        rule.onNodeWithTag("replay_time_go").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNode(hasText("Write a time in UTC", substring = true)).assertExists()
        assertNull(t.replayIndex)
        val bar = t.candlesFor(0)[60].openTimeEpochMs
        rule.onNodeWithTag("replay_time_text").performTextReplacement(MarketDataService.formatUtc(bar).removeSuffix(" UTC").map { if (it.isDigit()) '٠' + (it - '0') else it }.joinToString(""))
        rule.onNodeWithTag("replay_time_go").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue(closed)
        assertEquals(59, t.replayIndex)
    }

    @Test fun theWatchlistFollowsLiveSymbolsAndHidesTheirPriceInAReplay() {
        val now = 1_797_292_800_000L + 30 * 24 * hour + hour / 2
        val coins = listOf("BTCUSDT", "ETHUSDT").map { Instrument(InstrumentId(it), it, "$it, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false) }
        val t = TerminalController(filesDir = File(temp.root, "w"), wallClockMs = { now })
        t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = coins))
        assertTrue("a demo chart needs no feed", t.liveWanted().isEmpty())
        rule.setContent { FotTheme { WatchlistPanel(t) } }
        rule.waitForIdle()
        assertEquals(coins.map { it.symbol to Timeframe.H1 }, t.liveWanted().map { it.instrument.symbol to it.timeframe })
        rule.onNodeWithTag("terminal_watchlist_row_BTCUSDT").assert(hasText("WAITING", substring = true) or hasAnyDescendant(hasText("WAITING")))

        // The price of an hour is 1000 plus its number, so 24 hours are 24 of about 1476.
        val running = now / hour * hour
        val transport = DownloadTransport { r ->
            val body = if (r.url.endsWith("/time")) """{"serverTime":$now}""" else (499 downTo 0).joinToString(",", "[", "]") { back ->
                val p = 1_500 - back
                """[${running - back * hour},"$p","${p + 1}","$p","${p + 1}","20",${running - back * hour + hour - 1},"${20 * p + 10}",10,"5","1","0"]"""
            }
            FetchResponse(200, null, null, null, body.byteInputStream())
        }
        val feed = LiveMarketFeed(BinanceSpotProvider(transport) { now }, { now }, historyBars = 300)
        rule.runOnIdle { t.publishLive(feed.step(t.liveWanted()).updates, feed.clockOffsetMs) }
        val seen = t.watchedPrice(coins[0])!!
        assertEquals(1_501.0, seen.price!!, 0.0)
        assertEquals((1_501.0 / 1_476.0 - 1) * 100, seen.dayChangePct!!, 1e-9)
        assertEquals("LIVE", seen.status)
        assertTrue(seen.live)
        rule.onAllNodes(hasText("1501.00", substring = true), useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(2, it.size) }

        rule.runOnIdle { t.toggleReplay() }
        assertNotNull(t.replayIndex)
        assertNull("a price from after the replay time", t.watchedPrice(coins[0])!!.price)
        rule.onAllNodes(hasText("1501.00", substring = true), useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        rule.onNodeWithTag("terminal_watchlist_row_ETHUSDT").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("ETHUSDT", t.state.activePane().instrumentId)
    }

    @Test fun aLongWatchlistCanBeSearched() {
        val coins = (1..8).map { "COIN${it}USDT" }.map { Instrument(InstrumentId(it), it, "$it, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false) }
        val t = TerminalController(filesDir = File(temp.root, "long"))
        t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = coins.take(2)))
        rule.setContent { FotTheme { WatchlistPanel(t) } }
        rule.waitForIdle()
        rule.onNodeWithTag("watchlist_filter").assertDoesNotExist()
        rule.runOnIdle { t.updateLiveSettings(t.liveSettings.copy(instruments = coins)) }
        rule.waitForIdle()
        rule.onNodeWithTag("watchlist_filter").performTextReplacement("coin7")
        rule.waitForIdle()
        rule.onNodeWithTag("terminal_watchlist_row_COIN7USDT").assertExists()
        rule.onNodeWithTag("terminal_watchlist_row_COIN1USDT").assertDoesNotExist()
        assertEquals("a search changes nothing in the list", 8, t.liveSettings.instruments.size)
    }
}
