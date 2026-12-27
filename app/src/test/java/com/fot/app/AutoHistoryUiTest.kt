package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.live.AutoHistory
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.qx.mission.MissionState
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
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
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Tests and missions take the past bars they lack from the source of their market by themselves, and the data center shows what is stored. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class AutoHistoryUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val hour = 3_600_000L
    private val now = 1_797_292_800_000L + 30 * 24 * hour + hour / 2
    /** Requests for past bars from a start time: the downloads, not the feed of the chart. */
    private val downloads = AtomicInteger()

    private fun app(dir: File, live: Boolean = true): Pair<TerminalController, AutonomousController> {
        val t = TerminalController(filesDir = dir, wallClockMs = { now })
        t.updateLiveSettings(LiveFeedSettings(termsAccepted = live, enabled = live, instruments = if (live) listOf(btc) else emptyList()))
        if (live) t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        val answers = binanceAnswers { now }
        val counted = DownloadTransport { r -> if ("klines" in r.url && "startTime=" in r.url) downloads.incrementAndGet(); answers.execute(r) }
        val c = AutonomousController(filesDir = dir, terminal = t, liveTransport = { counted })
        if (live) {
            val feed = LiveMarketFeed(BinanceSpotProvider(answers) { now }, { now }, historyBars = 600)
            c.live.received(feed.step(t.liveWanted()).updates, feed.clockOffsetMs)
        }
        return t to c
    }

    private fun waitUntil(what: String, c: AutonomousController? = null, condition: () -> Boolean) {
        runCatching { rule.waitUntil(timeoutMillis = 120_000) { mainTurn(); condition() } }
            .onFailure { throw AssertionError("$what: batch=${c?.historyBatch} note=${c?.autoHistoryNote} message=${c?.message} downloads=${downloads.get()}", it) }
        mainTurn()
        assertTrue(what, condition())
    }

    private fun stored(c: AutonomousController, timeframe: Timeframe = Timeframe.H1) = c.storedHistory("BTCUSDT", timeframe)

    /** The text of the node with [tag] and of every node in it. */
    private fun said(tag: String): String {
        mainTurn()
        fun text(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            listOfNotNull(n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }) + n.children.flatMap(::text)
        return text(rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().single()).joinToString(" ")
    }

    @Test
    fun theLabTestsALiveChartOnItsLongHistoryAndDownloadsItOnce() {
        val (t, c) = app(temp.newFolder())
        assertTrue("the chart holds ${t.candlesFor(0).size} bars", t.candlesFor(0).size <= 600)
        assertNull(stored(c))

        c.runBacktest()
        mainTurn()
        val kept = stored(c)
        assertNotNull("the history was stored: message=${c.message} note=${c.autoHistoryNote} downloads=${downloads.get()}", kept)
        assertTrue("three years of hours: ${AutoHistory.days(kept!!)} days", AutoHistory.days(kept) >= AutoHistory.defaultDays(Timeframe.H1) - 1)
        assertNotNull(c.latestBacktest)
        assertTrue(c.message, c.message.orEmpty().contains("On the stored history of BTCUSDT 1H"))
        assertTrue("the test ran on more bars than the chart holds", c.message.orEmpty().contains("${kept.recordCount} bars"))
        assertTrue(c.autoHistoryNote, c.autoHistoryNote.orEmpty().startsWith("Saved ${kept.recordCount} bars of BTCUSDT 1H"))
        val asked = downloads.get()
        assertTrue("downloaded: $asked", asked >= 1)

        // The second test finds the stored bars and asks for nothing.
        c.runWalkForward()
        mainTurn()
        assertEquals(asked, downloads.get())
        assertTrue(c.message, c.message.orEmpty().contains("On the stored history of BTCUSDT 1H"))
        assertNotNull(c.latestWalkForward)

        // Switched off, the chart keeps its own bars.
        c.live.setAutoHistory(false)
        c.runBacktest()
        mainTurn()
        assertTrue(c.message, !c.message.orEmpty().contains("stored history"))
        assertEquals(asked, downloads.get())
    }

    @Test
    fun aMissionWithoutBarsDownloadsThemAndGoesOn() {
        val (_, c) = app(temp.newFolder())
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { FotTheme { QuantOsScreen(controller = c) } }
        rule.waitForIdle()
        rule.onNodeWithTag("mission_text").performTextInput("Bitcoin 1H: find a trend rule over 6 months")
        rule.onNodeWithTag("mission_start").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil("the mission has its bars and goes on", c) { !c.missionRunning && c.mission?.data != null && c.mission?.state != MissionState.RUNNING }
        val m = c.mission!!
        val kept = stored(c)
        assertNotNull(kept)
        assertEquals("${m.state} ${m.message}", kept!!.datasetId, m.data!!.datasetId)
        assertTrue("${m.state} ${m.message}", m.state != MissionState.NEEDS_DATA)
        assertTrue("six months: ${AutoHistory.days(kept)}", AutoHistory.days(kept) in 178..181)
    }

    @Test
    fun aMissionOfAMarketWhoseSourceIsOffSaysWhatToDo() {
        val (_, c) = app(temp.newFolder(), live = false)
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { FotTheme { QuantOsScreen(controller = c) } }
        rule.waitForIdle()
        rule.onNodeWithTag("mission_text").performTextInput("EURUSD 1H: find a trend rule")
        rule.onNodeWithTag("mission_start").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil("the mission waits for data") { !c.missionRunning && c.mission?.state == MissionState.NEEDS_DATA && c.autoHistoryNote != null }
        assertTrue(c.mission!!.message, c.mission!!.message.contains("FOT downloads it by itself"))
        assertTrue(c.autoHistoryNote, c.autoHistoryNote!!.contains("Log in to the Dukascopy demo"))
        assertEquals(0, downloads.get())
    }

    @Test
    fun theDataCenterListsThePairsByGroupAndBringsOneUpToDate() {
        val (_, c) = app(temp.newFolder())
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        rule.setContent { FotTheme { QuantOsScreen(controller = c) } }
        rule.waitForIdle()
        rule.onNodeWithTag("data_center").performScrollTo()
        for (group in listOf("Forex", "Metals", "Indices", "Crypto")) assertTrue(group, rule.onAllNodesWithTag("data_center_group_$group", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        // The directory of Dukascopy, as in FoxTrader: 28 crosses, gold and silver, eight indices with the names of traders.
        assertTrue(said("data_center_group_Forex"), said("data_center_group_Forex").contains("Forex (28)"))
        assertTrue(said("data_center_group_Indices"), said("data_center_group_Indices").contains("Indices (8)"))
        assertTrue(said("data_center_row_USA30.IDXUSD"), said("data_center_row_USA30.IDXUSD").startsWith("US30, US 30 Index USA30.IDXUSD · Nothing stored"))
        assertTrue(said("data_center_row_EURUSD"), said("data_center_row_EURUSD").startsWith("EUR/USD Nothing stored Get"))
        assertTrue(said("data_center_source_binance"), said("data_center_source_binance").contains("ready"))
        assertTrue(said("data_center_source_dukascopy"), said("data_center_source_dukascopy").contains("Not logged in"))
        assertTrue(said("data_center_row_EURUSD"), said("data_center_row_EURUSD").contains("Nothing stored"))

        rule.onNodeWithTag("data_center_frame_H4", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag("data_center_row_BTCUSDT", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil("BTCUSDT 4H is stored", c) { c.historyBatch == null && stored(c, Timeframe.H4) != null }
        rule.waitForIdle()
        assertTrue(said("data_center_row_BTCUSDT"), said("data_center_row_BTCUSDT").contains("${AutoHistory.days(stored(c, Timeframe.H4)!!)} days to 13 Jan 2027"))
        assertTrue(said("data_center_note"), said("data_center_note").startsWith("4H: 1 downloaded, 0 up to date already."))

        // A pair of the bank says why it is not downloaded; the stored one is up to date.
        rule.onNodeWithTag("data_center_row_EURUSD", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil("the bank is not logged in", c) { c.historyBatch == null && c.autoHistoryNote.orEmpty().contains("EURUSD") }
        assertTrue(c.autoHistoryNote, c.autoHistoryNote!!.contains("Log in to the Dukascopy demo"))
        val asked = downloads.get()
        rule.onNodeWithTag("data_center_row_BTCUSDT", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil("nothing new", c) { c.historyBatch == null && c.autoHistoryNote.orEmpty().contains("1 up to date already") }
        assertEquals(asked, downloads.get())

        // The search finds a pair by its symbol, its name or the name of traders, and counts what it shows.
        rule.onNodeWithTag("data_center_search", useUnmergedTree = true).performTextInput("nas")
        rule.waitForIdle()
        assertTrue(exists("data_center_row_USATECH.IDXUSD"))
        assertTrue(!exists("data_center_row_EURUSD"))
        assertTrue(said("data_center_search"), Regex("1 / \\d+ pairs").containsMatchIn(said("data_center_search")))
        rule.onNodeWithTag("data_center_search", useUnmergedTree = true).performTextReplacement("gold")
        rule.waitForIdle()
        assertTrue(exists("data_center_row_XAUUSD") && !exists("data_center_row_XAGUSD"))
        rule.onNodeWithTag("data_center_search", useUnmergedTree = true).performTextReplacement("qqqzzz")
        rule.waitForIdle()
        assertTrue(exists("data_center_none"))
    }

    private fun exists(tag: String): Boolean {
        mainTurn()
        return rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }
}
