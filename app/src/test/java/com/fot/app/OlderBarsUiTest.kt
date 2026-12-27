package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.workspace.terminal.ChartTerminalScreen
import com.fot.feature.workspace.terminal.TerminalController
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** A live chart that is scrolled back to its first bar loads the bars before it, page by page, as FoxTrader does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class OlderBarsUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val hour = 3_600_000L
    private var now = 1_797_292_800_000L + 30 * 24 * hour + hour / 2
    /** The exchange began to trade the pair 1,500 hours before the live window of 300 bars. */
    private val listed = now / hour * hour - 1_800 * hour
    private val pages = AtomicInteger()
    @Volatile private var refuse = false
    private val refused = AtomicInteger()

    /** The exchange of [binanceAnswers], with no bar before [listed]. */
    private val exchange = DownloadTransport { r ->
        val got = binanceAnswers { now }.execute(r)
        if (!r.url.contains("/klines")) return@DownloadTransport got
        if (r.url.contains("endTime=")) {
            if (refuse) return@DownloadTransport FetchResponse(503, null, null, null, "{}".byteInputStream()).also { refused.incrementAndGet() }
            pages.incrementAndGet()
        }
        val rows = Json.parseToJsonElement(got.body.readBytes().decodeToString()).jsonArray.filter { it.jsonArray[0].jsonPrimitive.long >= listed }
        FetchResponse(200, null, null, null, JsonArray(rows).toString().byteInputStream())
    }

    private fun app(): Pair<TerminalController, AutonomousController> {
        val dir = File(temp.root, "app")
        val t = TerminalController(filesDir = dir, wallClockMs = { now })
        t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc)))
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        val c = AutonomousController(filesDir = dir, terminal = t, liveTransport = { exchange })
        step(t, c)
        return t to c
    }

    private fun step(t: TerminalController, c: AutonomousController, feed: LiveMarketFeed = LiveMarketFeed(BinanceSpotProvider(exchange) { now }, { now }, historyBars = 300)) {
        rule.runOnIdle { c.live.received(feed.step(t.liveWanted()).updates, feed.clockOffsetMs) }
    }

    private fun until(what: String, done: () -> Boolean) {
        rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); done() }
        rule.waitForIdle()
        assertTrue(what, done())
    }

    private fun said(tag: String): String {
        mainTurn()
        val node = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull() ?: return ""
        return node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString().orEmpty()
    }

    private fun TerminalController.bars() = candlesFor(0)
    private fun TerminalController.firstInView(): Long {
        val bars = bars()
        return bars[viewportFor(0, state.panes[0], bars.size).firstVisibleIndex].openTimeEpochMs
    }
    private fun TerminalController.toStart() = rule.runOnIdle { panViewport(0, state.panes[0], bars().size, -100_000) }

    @Test
    fun scrollingBackLoadsOlderBarsUntilTheStartOfTheHistory() {
        val (t, c) = app()
        rule.setContent { FotTheme { ChartTerminalScreen(controller = t) } }
        rule.waitForIdle()
        val live = t.bars().size
        assertTrue("$live", live in 290..300)
        assertTrue("nothing is asked while the chart shows its newest bars", t.olderBars(t.state.panes[0]) == null)
        val liveStart = t.bars().first().openTimeEpochMs
        val before = ((liveStart - listed) / hour).toInt()
        assertTrue("$before", before in 1_000..1_998)

        // At the first bar the chart asks for the 999 bars before it, and the bar in view stays in view.
        t.toStart()
        until("the first page") { t.olderBars(t.state.panes[0])?.loading == false }
        assertEquals(1, pages.get())
        assertEquals(live + 999, t.bars().size)
        assertEquals(liveStart, t.firstInView())
        assertTrue(said("chart_older_0"), said("chart_older_0").contains("999 older bars loaded"))
        fun gapless() = t.bars().zipWithNext().all { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs == hour }
        assertTrue("one bar after the other, none twice", gapless())

        // The next page reaches the listing of the pair; the one after it is empty, and then nothing more is asked.
        t.toStart()
        until("the second page") { t.olderBars(t.state.panes[0])?.loading == false }
        assertEquals(live + before, t.bars().size)
        assertEquals(listed, t.bars().first().openTimeEpochMs)
        t.toStart()
        until("the end") { t.olderBars(t.state.panes[0])?.ended == true }
        assertEquals(3, pages.get())
        assertTrue(said("chart_older_0"), said("chart_older_0").startsWith("Start of the history · $before older bars loaded"))
        t.toStart()
        assertFalse(t.loadOlder(t.state.panes[0]))
        assertEquals(3, pages.get())
        assertTrue(gapless())

        // An hour later the live window moves on by one bar. The bar it lets go stays on the chart.
        now += hour
        step(t, c)
        until("the new bar") { t.bars().size == live + before + 1 }
        assertEquals(listed, t.bars().first().openTimeEpochMs)
        assertTrue(gapless())
    }

    @Test
    fun aFailedPageSaysWhyAndCanBeTriedAgain() {
        val (t, c) = app()
        // An answer that nobody waits for changes nothing.
        rule.runOnIdle { t.receiveOlder("BTCUSDT", com.fot.core.model.Timeframe.H1, 0L, emptyList()) }
        assertTrue(t.olderBars(t.state.panes[0]) == null)
        rule.setContent { FotTheme { ChartTerminalScreen(controller = t) } }
        rule.waitForIdle()

        refuse = true
        t.toStart()
        val live = t.bars().size
        until("the failed page") { t.olderBars(t.state.panes[0])?.let { !it.loading && it.problem != null } == true }
        assertEquals(live, t.bars().size)
        assertTrue(said("chart_older_0"), said("chart_older_0").isNotBlank())
        until("the button") { rule.onAllNodesWithTag("chart_older_retry_0", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        // More drags at the start do not ask again; only the button does.
        val asked = refused.get()
        repeat(3) { t.toStart() }
        rule.waitForIdle()
        assertEquals(asked, refused.get())

        refuse = false
        rule.onAllNodesWithTag("chart_older_retry_0", useUnmergedTree = true)[0].performSemanticsAction(SemanticsActions.OnClick)
        until("the page after the failure") { t.olderBars(t.state.panes[0])?.let { !it.loading && it.bars.size == 999 } == true }
        assertEquals(null, t.olderBars(t.state.panes[0])?.problem)
        assertEquals(live + 999, t.bars().size)
        assertTrue(c.live.settings.enabled)
    }
}
