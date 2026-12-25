package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.InstitutionalTerminalScreen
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
import java.io.File
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class TradeFlowUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val minute = 60_000L
    private val every = 500L
    private val requests: MutableList<String> = Collections.synchronizedList(ArrayList())
    @Volatile private var refuse: Int? = null
    private fun market(symbol: String) = Instrument(InstrumentId(symbol), symbol, symbol, AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)

    /** Two trades a second; trade number n follows from its time. */
    private val exchange = DownloadTransport { r ->
        requests += r.url
        val now = System.currentTimeMillis()
        val query = r.url.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        fun price(n: Long) = 50_000 + (n % 60) / 10.0
        val body = when (r.url.substringBefore('?').substringAfterLast('/')) {
            "time" -> """{"serverTime":$now}"""
            "aggTrades" -> {
                val limit = query.getValue("limit").toInt()
                val from = query["fromId"]?.toLong() ?: query["startTime"]?.let { (it.toLong() + every - 1) / every } ?: (now / every - limit + 1)
                (from..minOf(now / every, from + limit - 1)).joinToString(",", "[", "]") { n -> """{"a":$n,"p":"${price(n)}","q":"${if (n % 300 == 0L) 9 else 1}","f":$n,"l":$n,"T":${n * every},"m":${n % 4 == 0L},"M":true}""" }
            }
            "depth" -> """{"lastUpdateId":7,"bids":[["50001.10","2.0"],["50001.00","1.5"]],"asks":[["50001.30","1.0"],["50001.40","3.0"]]}"""
            else -> {
                val bar = 5 * minute
                val running = now / bar * bar
                (query.getValue("limit").toInt() - 1 downTo 0).joinToString(",", "[", "]") { k -> val t = running - k * bar; """[$t,"50000","50006","49999","50003","500",${t + bar - 1},"25000000",600,"250","1","0"]""" }
            }
        }
        val status = refuse?.takeIf { "aggTrades" in r.url } ?: 200
        FetchResponse(status, null, null, null, (if (status == 200) body else "").byteInputStream())
    }

    private class App(val terminal: TerminalController, val autonomous: AutonomousController, val institutional: InstitutionalTerminalController)

    private fun app(dir: File = temp.newFolder()): App {
        val t = TerminalController(filesDir = dir)
        assertTrue(t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(market("BTCUSDT"), market("ETHUSDT")))))
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "5m")
        val feed = LiveMarketFeed(BinanceSpotProvider(exchange), historyBars = 200)
        t.publishLive(feed.step(t.liveWanted()).updates, feed.clockOffsetMs)
        requests.clear()
        return App(t, AutonomousController(filesDir = dir, terminal = t, liveTransport = { exchange }), InstitutionalTerminalController(filesDir = dir, terminal = t)).also { it.institutional.selectWorkspace(InstitutionalWorkspace.FOOTPRINT) }
    }

    private fun show(a: App) { rule.setContent { FotTheme { InstitutionalTerminalScreen(a.institutional, onBack = {}, autonomousController = a.autonomous) } }; rule.waitForIdle() }
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
    private fun waitUntil(condition: () -> Boolean) { rule.waitUntil(timeoutMillis = 60_000) { ShadowLooper.idleMainLooper(); condition() }; rule.waitForIdle() }
    /** Changes what the screen shows, and lets the rule tell Compose of it. */
    private fun change(block: () -> Unit) { rule.runOnIdle(block); rule.waitForIdle() }
    private fun count(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    @Test
    fun theOwnerSwitchesTradesOnAndEveryPanelShowsThem() {
        val a = app()
        show(a)
        assertTrue("nothing is asked before the owner wants it", requests.isEmpty())
        // Prices of an exchange are not called synthetic on this screen either.
        assertEquals(1, rule.onAllNodesWithText("CRYPTO · LIVE").fetchSemanticsNodes().size)
        assertEquals(1, count("time_sales_unavailable_notice"))
        click("trade_flow_switch")
        waitUntil { a.autonomous.trades.flow != null }
        val flow = a.autonomous.trades.flow!!
        assertTrue(flow.footprint.warnings.toString(), flow.footprint.isTrueFootprint)
        assertEquals("the trades of a bar", 600, flow.footprint.bars.last().tradeCount)
        rule.onNodeWithTag("trade_flow_state").assertTextContains("no more often than chance", substring = true)
        assertEquals(0, count("time_sales_unavailable_notice"))
        assertEquals(0, count("footprint_approx_notice"))

        a.institutional.selectWorkspace(InstitutionalWorkspace.ORDER_FLOW)
        waitUntil { count("orderflow_time_sales_unavailable") == 0 && count("dom_unavailable_notice") == 0 }
        a.institutional.selectWorkspace(InstitutionalWorkspace.VOLUME_PROFILE)
        waitUntil { count("trade_profile") == 1 }
        assertTrue("a change between these panels keeps the trades", a.autonomous.trades.on && !a.autonomous.trades.loading)
        // The strategy and the chart keep to the candles.
        assertTrue(a.institutional.replayStep().footprint!!.approximationUsed)

        click("trade_flow_switch")
        assertNull(a.autonomous.trades.flow)
        waitUntil { count("trade_profile") == 0 }
    }

    @Test
    fun anotherMarketAReplayOrADemoChartNeverShowsTheseTrades() {
        val a = app()
        show(a)
        click("trade_flow_switch")
        waitUntil { a.autonomous.trades.flow != null }
        change {
            a.terminal.updateActivePane(instrumentId = "ETHUSDT")
            assertNull("trades of bitcoin on a chart of ether", a.autonomous.trades.flow)
        }
        waitUntil { a.autonomous.trades.flow?.instrument?.symbol == "ETHUSDT" }
        a.terminal.updateActivePane(instrumentId = "BTCUSDT")
        a.terminal.toggleReplay()
        assertNull(a.autonomous.trades.market())
        assertNull(a.autonomous.trades.flow)
        assertEquals("NO_LIVE_MARKET", (a.autonomous.trades.read() as ProviderResult.Failure).code)
        assertEquals("NO_LIVE_MARKET", (a.autonomous.trades.book() as ProviderResult.Failure).code)
        waitUntil { count("trade_flow_switch") == 0 }
        requests.clear()
        a.terminal.exitReplay()
        a.terminal.updateActivePane(instrumentId = "XAUUSD")
        rule.waitForIdle()
        assertNull(a.autonomous.trades.flow)
        assertEquals("gold is no currency", 1, rule.onAllNodesWithText("METAL · ${a.terminal.feedBadge(a.terminal.state.activePane())}").fetchSemanticsNodes().size)
    }

    @Test
    fun aRefusalIsSaidAndTheTradesComeBack() {
        val a = app()
        refuse = 429
        show(a)
        click("trade_flow_switch")
        waitUntil { a.autonomous.trades.message != null }
        rule.onNodeWithTag("trade_flow_message").assertTextContains("pause", substring = true)
        assertNull(a.autonomous.trades.flow)
        refuse = null
        click("trade_flow_switch")
        click("trade_flow_switch")
        waitUntil { a.autonomous.trades.flow != null }
        assertEquals(0, count("trade_flow_message"))
    }

    @Test
    fun masterAiReadsTheTradesForAQuestion() {
        val a = app()
        a.autonomous.chat.send("What is the order flow?")
        val end = System.currentTimeMillis() + 60_000
        while ((a.autonomous.chat.busy || a.autonomous.chat.messages.last().fromOwner) && System.currentTimeMillis() < end) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
        val said = a.autonomous.chat.messages.last()
        assertTrue(said.text, "buyers took" in said.text && "The spread is 0.2" in said.text && "no more often than chance" in said.text)
        assertTrue(said.evidence.toString(), said.evidence.any { it.ref.startsWith("trades-BTCUSDT") })
        assertNotNull(a.autonomous.p23Facade.toolBackend.orderBook)
        assertNull("a question does not switch the panels on", a.autonomous.trades.flow)
    }
}
