package com.fot.app

import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchRequest
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.BankPage
import com.fot.feature.autonomous.DukascopyWebActivity
import com.fot.feature.autonomous.JForexInApp
import com.fot.core.p23.marketdata.live.jforex.BankMarket
import com.fot.core.p23.marketdata.live.Broker
import com.fot.feature.workspace.terminal.WatchlistPanel
import java.io.File
import com.fot.feature.autonomous.QuantSettingsSections
import com.fot.feature.autonomous.SettingsCategory
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class DukascopyTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val code = "abcdefghijklmnopqrstuvwxyz234567"

    /** Answers like the JForex bridge, with a bar for every hour. */
    private fun bridgeAnswer(request: FetchRequest): FetchResponse {
        val now = System.currentTimeMillis()
        val query = request.url.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val body = when {
            request.headers["Authorization"] != "Bearer $code" -> return FetchResponse(401, null, null, null, """{"code":"WRONG_CODE","message":"The pairing code is wrong."}""".byteInputStream())
            "/instrument" in request.url -> """{"symbol":"${query["symbol"]}","name":"EUR/USD","type":"FOREX","base":"EUR","quote":"USD","precision":5}"""
            "/bars" in request.url -> {
                val bar = query.getValue("minutes").toLong() * 60_000L
                val running = now / bar * bar
                val first = query["since"]?.toLong() ?: (running - (query.getValue("limit").toLong() - 1) * bar)
                val until = query["until"]?.toLong() ?: Long.MAX_VALUE
                val from = if (until == Long.MAX_VALUE) first else until / bar * bar - query.getValue("limit").toLong() * bar
                val rows = (from until running step bar).filter { it + bar <= until }.map { "[$it,1.1,1.2,1.0,1.15,20.5]" }
                """{"serverTime":$now,"closed":$rows,"open":${if (until == Long.MAX_VALUE) "[$running,1.1,1.2,1.0,1.15,20.5]" else "null"},"bid":1.15001,"ask":1.15004,"quoteTime":$now}"""
            }
            else -> """{"version":1,"state":"CONNECTED","account":"DEMO","serverTime":$now}"""
        }
        return FetchResponse(200, null, null, null, body.byteInputStream())
    }

    @Test
    fun disconnectReleasesAnOutstandingBankCheckImmediately() {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir)
        val c = AutonomousController(filesDir = dir, terminal = terminal,
            liveTransport = { DownloadTransport { error("No exchange") } },
            bridgeTransport = { DownloadTransport(::bridgeAnswer) })
        rule.runOnIdle {
            c.live.connectBridge(code)
            assertTrue(c.live.checking)
            c.live.disconnectBridge(forget = true)
            assertFalse(c.live.checking)
            assertTrue(c.live.bankInstruments.isEmpty())
            assertFalse(terminal.liveSettings.bridgeActive)
        }
    }

    @Test
    fun theOwnerPairsTheBridgeAndSeesEurUsdLiveWhileTheExchangeStaysOff() {
        val dir = temp.newFolder()
        val exchange = AtomicInteger()
        val t = TerminalController(filesDir = dir)
        val c = AutonomousController(
            filesDir = dir, terminal = t, liveTransport = { DownloadTransport { exchange.incrementAndGet(); error("The exchange is switched off.") } },
            bridgeTransport = { DownloadTransport(::bridgeAnswer) },
        )
        rule.setContent {
            FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.MARKET_DATA)) } }
            LiveFeedEffect(c.live, t)
        }
        rule.waitForIdle()
        fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
        fun until(done: () -> Boolean) { rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); done() }; rule.waitForIdle() }
        fun shown(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

        click("bank_mode_termux")
        rule.onNodeWithTag("bridge_add_EURUSD").assertDoesNotExist()
        rule.onNodeWithTag("bridge_code").performScrollTo().performTextInput("wrong")
        click("bridge_connect")
        assertFalse(t.liveSettings.bridgeActive)
        rule.onNodeWithTag("bridge_code").performScrollTo().performTextInput(" ${code.uppercase()} ")
        click("bridge_connect")
        until { shown("Connected, demo account") }
        click("bridge_add_EURUSD")
        until { t.liveSettings.instruments.isNotEmpty() }
        click("bridge_open_EURUSD")
        assertEquals("DUKASCOPY:EURUSD", t.state.activePane().instrumentId)
        until { t.candlesFor(0).isNotEmpty() }
        assertEquals("LIVE", t.feedBadge(t.state.activePane()))
        assertEquals("Dukascopy", t.snapshotFor(t.state.activePane()).feedIdentity.displayName)
        assertTrue(shown("Bid 1.15001, ask 1.15004"))
        assertNull("trades and the order book come from the exchange only", c.trades.market())
        assertEquals(0, exchange.get())

        click("bridge_forget")
        until { t.feedBadge(t.state.activePane()) != "LIVE" }
        assertNull(t.liveSettings.pairingCode)
        assertTrue(rule.onAllNodesWithTag("bridge_status").fetchSemanticsNodes().isEmpty())
    }

    /** A made-up bank behind the SDK steps, because the SDK is not part of FOT. */
    private class MadeBank(private val more: List<BankMarket.Listing> = emptyList()) : BankMarket {
        @Volatile var delayMs = 0L
        override val state = BankMarket.State.CONNECTED
        override val demo = true
        override fun serverTime() = System.currentTimeMillis()
        override fun find(symbol: String) = all().firstOrNull { it.symbol == symbol } ?: throw BankMarket.Refused.unknown(symbol)
        override fun all() = listOf(BankMarket.Listing("EURUSD", "EUR/USD", "FOREX", "EUR", "USD", 5), BankMarket.Listing("XAUUSD", "XAU/USD", "METAL", "XAU", "USD", 3)) + more
        override fun bars(symbol: String, minutes: Int, limit: Int, since: Long?, until: Long?): BankMarket.Bars {
            val step = minutes * 60_000L
            val running = serverTime() / step * step
            val end = minOf(running, (until ?: Long.MAX_VALUE) / step * step)
            val first = since?.let { (it + step - 1) / step * step } ?: (end - limit * step)
            val closed = generateSequence(first) { it + step }.takeWhile { it < end }.take(limit).map { BankMarket.Bar(it, 1.1, 1.2, 1.0, 1.15, 2.0) }.toList()
            return BankMarket.Bars(closed, null, BankMarket.Quote(2400.5, 2400.9, serverTime() - delayMs), serverTime())
        }
    }

    @Test
    fun theOwnerLogsInInsideFotSeesEveryInstrumentAndGoldLive() {
        val dir = temp.newFolder()
        val bank = MadeBank()
        val logins = ArrayList<Pair<String, String>>()
        val hooks = JForexInApp.Hooks(
            supported = true,
            load = { _, _, progress -> progress(1, 1); javaClass.classLoader!! },
            start = { _, _ -> object : JForexInApp.BankMarketLogin {
                override val market: BankMarket = bank
                override fun login(user: String, password: String) {
                    if (user == "rejected") error("Provider echoed $password")
                    logins += user to password
                }
                override fun close() {}
            } },
        )
        val sdkDir = File(dir, "p2.2/jforex/sdk").apply { mkdirs() }
        val t = TerminalController(filesDir = dir)
        val c = AutonomousController(filesDir = dir, terminal = t, liveTransport = { DownloadTransport { error("No network in this test.") } }, jforexHooks = hooks)
        rule.setContent {
            FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.MARKET_DATA)) } }
            LiveFeedEffect(c.live, t)
        }
        rule.waitForIdle()
        fun click(tag: String) { rule.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
        fun until(done: () -> Boolean) { rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); done() }; rule.waitForIdle() }

        rule.onNodeWithTag("bank_download").assertExists()
        rule.onNodeWithTag("bank_user").assertDoesNotExist()
        click("bank_import")
        rule.onNodeWithTag("dataset_import").assertExists()
        click("bank_import")
        rule.onNodeWithTag("dataset_import").assertDoesNotExist()
        // The files are there as if the owner had downloaded them.
        com.fot.core.p23.marketdata.live.jforex.JForexSdk.LOCKED.forEach { File(sdkDir, it.name).writeText("") }
        c.live.inApp.logout()
        rule.waitForIdle()
        rule.onNodeWithTag("bank_user").performScrollTo().performTextInput("rejected")
        rule.onNodeWithTag("bank_password").performScrollTo().performTextInput("private-value")
        click("bank_login")
        until { c.live.inApp.phase is JForexInApp.Phase.Failed }
        assertFalse((c.live.inApp.phase as JForexInApp.Phase.Failed).text.contains("private-value"))
        assertTrue((c.live.inApp.phase as JForexInApp.Phase.Failed).text.contains("Demo login and price connection"))
        rule.onNodeWithTag("bank_repair").assertExists()
        assertFalse(t.liveSettings.bridgeActive)
        rule.onNodeWithTag("bank_user").performScrollTo().performTextReplacement("demo-user")
        rule.onNodeWithTag("bank_password").performScrollTo().performTextInput("secret")
        click("bank_login")
        until { t.liveSettings.bridgeActive && c.live.bankInstruments.isNotEmpty() }
        assertEquals(listOf("demo-user" to "secret"), logins)
        assertTrue(t.liveSettings.inApp)
        assertFalse("the password is not stored", File(dir, "p2.2").walk().filter { it.isFile }.any { "secret" in it.readText(Charsets.ISO_8859_1) })
        until { rule.onAllNodesWithText("Connected, demo account", substring = true).fetchSemanticsNodes().isNotEmpty() }
        // Without a step of the owner: the main pairs of the bank are added, and the first one replaces the made-up prices on the chart.
        until { t.liveSettings.instruments.map { it.symbol } == listOf("DUKASCOPY:EURUSD", "DUKASCOPY:XAUUSD") }
        assertEquals("DUKASCOPY:EURUSD", t.state.activePane().instrumentId)
        until { t.candlesFor(0).isNotEmpty() }
        assertEquals("LIVE", t.feedBadge(t.state.activePane()))
        assertEquals("only the pairs of the bank can be chosen", listOf("DUKASCOPY:EURUSD", "DUKASCOPY:XAUUSD"), t.pickable().map { it.id.value })
        assertEquals(listOf("EURUSD", "XAUUSD"), t.brokerPairs[Broker.DUKASCOPY]!!.map { it.symbol })
        click("bridge_open_XAUUSD")
        until { t.state.activePane().instrumentId == "DUKASCOPY:XAUUSD" && t.candlesFor(0).isNotEmpty() }
        assertEquals("LIVE", t.feedBadge(t.state.activePane()))
        assertTrue(rule.onAllNodesWithText("Bid 2400.5, ask 2400.9", substring = true).fetchSemanticsNodes().isNotEmpty())

        rule.onNodeWithTag("bank_monitor_DUKASCOPY:XAUUSD").assertExists()
        rule.onNodeWithTag("bank_spread_DUKASCOPY:XAUUSD").assertExists()
        assertFalse(t.bankAnalysisPaused())
        bank.delayMs = 90_000
        until { t.bankAnalysisPaused() && t.feedBadge(t.state.activePane()) != "LIVE" }
        assertTrue(t.candlesFor(0).isNotEmpty())
        assertTrue(c.activeSeries().candles.isEmpty())
        assertNull(t.snrzRequest(hidden = true))
        rule.onNodeWithTag("bank_spread_DUKASCOPY:XAUUSD").assertDoesNotExist()
        bank.delayMs = 0
        until { !t.bankAnalysisPaused() && t.feedBadge(t.state.activePane()) == "LIVE" }
        assertTrue(c.activeSeries().candles.isNotEmpty())
        rule.onNodeWithTag("bank_spread_DUKASCOPY:XAUUSD").assertExists()
        click("bank_logout")
        until { t.feedBadge(t.state.activePane()) != "LIVE" }
        assertFalse(t.liveSettings.bridgeActive)
    }

    private fun loggedIn(dir: File, bank: BankMarket): Pair<TerminalController, AutonomousController> {
        val hooks = JForexInApp.Hooks(supported = true, load = { _, _, _ -> javaClass.classLoader!! }, start = { _, _ -> object : JForexInApp.BankMarketLogin {
            override val market: BankMarket = bank
            override fun login(user: String, password: String) {}
            override fun close() {}
        } })
        val sdkDir = File(dir, "p2.2/jforex/sdk").apply { mkdirs() }
        com.fot.core.p23.marketdata.live.jforex.JForexSdk.LOCKED.forEach { File(sdkDir, it.name).writeText("") }
        val t = TerminalController(filesDir = dir)
        return t to AutonomousController(filesDir = dir, terminal = t, liveTransport = { DownloadTransport { error("No network in this test.") } }, jforexHooks = hooks)
    }

    @Test
    fun theWatchlistListsEveryPairOfTheBankAndATapOpensOne() {
        val more = listOf(BankMarket.Listing("USA500.IDXUSD", "USA500.IDX/USD", "CFD", "USA500.IDX", "USD", 3), BankMarket.Listing("EURCHF", "EUR/CHF", "FOREX", "EUR", "CHF", 5))
        val (t, c) = loggedIn(temp.newFolder(), MadeBank(more))
        rule.setContent {
            FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { WatchlistPanel(t) } }
            LiveFeedEffect(c.live, t)
        }
        fun until(done: () -> Boolean) { rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); done() }; rule.waitForIdle() }
        rule.onNodeWithTag("terminal_watchlist_row_EURUSD").assertExists()
        rule.runOnIdle { c.live.loginInApp("demo-user", "secret") }
        until { t.liveSettings.instruments.size == 2 }
        // The made-up markets leave the list once a broker gives prices.
        until { rule.onAllNodesWithTag("terminal_watchlist_row_EURUSD").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithTag("terminal_watchlist_row_DUKASCOPY:EURUSD").assertExists()
        rule.onNodeWithTag("watchlist_pair_DUKASCOPY_EURUSD").assertDoesNotExist()
        rule.onNodeWithTag("watchlist_pair_DUKASCOPY_USA500.IDXUSD").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        until { t.state.activePane().instrumentId == "DUKASCOPY:USA500.IDXUSD" }
        assertEquals(3, t.liveSettings.instruments.size)
        until { t.candlesFor(0).isNotEmpty() }
        rule.onNodeWithTag("watchlist_pair_DUKASCOPY_USA500.IDXUSD").assertDoesNotExist()
        rule.onNodeWithTag("terminal_watchlist_row_DUKASCOPY:USA500.IDXUSD").assertExists()
    }

    @Test
    fun aFullListMakesRoomWithTheOldestPairThatNoChartShows() {
        val more = (1..20).map { BankMarket.Listing("ZZZ%03d".format(it), "Z$it", "FOREX", "ZZZ", "USD", 5) }
        val (t, c) = loggedIn(temp.newFolder(), MadeBank(more))
        rule.setContent { LiveFeedEffect(c.live, t) }
        fun until(done: () -> Boolean) { rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); done() }; rule.waitForIdle() }
        rule.runOnIdle { c.live.loginInApp("demo-user", "secret") }
        until { t.liveSettings.instruments.size == 2 }
        more.take(18).forEach { pair ->
            rule.runOnIdle { t.openPair!!(Broker.DUKASCOPY, pair.symbol) }
            until { t.state.activePane().instrumentId == "DUKASCOPY:${pair.symbol}" }
        }
        assertEquals(20, t.liveSettings.instruments.size)
        rule.runOnIdle { t.openPair!!(Broker.DUKASCOPY, "ZZZ020") }
        until { t.state.activePane().instrumentId == "DUKASCOPY:ZZZ020" }
        assertEquals(20, t.liveSettings.instruments.size)
        assertFalse("the oldest pair made room", t.liveSettings.instruments.any { it.symbol == "DUKASCOPY:EURUSD" })
        assertEquals("EURUSD left the list to make room for ZZZ020.", c.live.message)
    }

    @Test
    fun pastBarsOfTheBankAreKeptAsADatasetForResearch() {
        val dir = temp.newFolder()
        val (t, c) = loggedIn(dir, MadeBank())
        rule.setContent {
            FotTheme { Column(Modifier.verticalScroll(rememberScrollState())) { QuantSettingsSections(c, startOpen = setOf(SettingsCategory.MARKET_DATA)) } }
            LiveFeedEffect(c.live, t)
        }
        fun click(tag: String) { rule.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
        fun until(done: () -> Boolean) { rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); done() }; rule.waitForIdle() }
        rule.runOnIdle { c.live.loginInApp("demo-user", "secret") }
        until { t.liveSettings.instruments.size == 2 }
        until { rule.onAllNodesWithTag("keep_start").fetchSemanticsNodes().isNotEmpty() }
        click("keep_market_XAUUSD")
        click("keep_days_365")
        click("keep_frame_M1")
        rule.onNodeWithTag("keep_days_365").assertDoesNotExist()
        click("keep_days_7")
        click("keep_frame_M30")
        rule.onNodeWithTag("keep_days_365").assertExists()
        click("keep_frame_H4")
        click("keep_days_30")
        click("keep_start")
        until { c.lastBrokerHistory != null }
        val saved = c.lastBrokerHistory as com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Saved
        val manifest = (saved.result as com.fot.core.p23.marketdata.catalog.ImportResult.Success).manifest
        assertTrue("six bars a day for 30 days", saved.bars in 170..180)
        assertEquals("XAUUSD", manifest.instrument)
        assertEquals(com.fot.core.model.Timeframe.H4, manifest.resolution.timeframe)
        assertEquals(listOf(manifest.datasetId), c.datasetCatalog!!.list().map { it.datasetId })
        until { rule.onAllNodesWithTag("keep_result").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rule.onAllNodesWithText("Saved ${saved.bars} bars of XAUUSD 4H", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun onlyPagesOfTheBankOpenInTheApp() {
        BankPage.entries.forEach { assertTrue(DukascopyWebActivity.isBank(Uri.parse(it.url))) }
        listOf("http://demo-login.dukascopy.com/", "https://dukascopy.com.example.org/", "https://notdukascopy.com/", "https://dukascopy.com@example.org/", "file:///sdcard/x", "javascript:alert(1)")
            .forEach { assertFalse(it, DukascopyWebActivity.isBank(Uri.parse(it))) }
    }

    private fun browserIn(view: View): WebView? = view as? WebView ?: (view as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { browserIn(g.getChildAt(it)) } }

    @Test
    fun thePageOfTheBankOpensWithoutAnyAccessForTheApp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (page in BankPage.entries) {
            val activity = Robolectric.buildActivity(DukascopyWebActivity::class.java, DukascopyWebActivity.intent(context, page)).setup().get()
            val view = browserIn(activity.window.decorView)
            assertNotNull(view)
            assertEquals(page.url, shadowOf(view).lastLoadedUrl)
            assertFalse(view!!.settings.allowFileAccess)
            assertFalse(view.settings.allowContentAccess)
            assertTrue("no picture of the password", activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            activity.finish()
        }
    }
}
