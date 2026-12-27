package com.fot.app

import com.fot.feature.workspace.terminal.ChartToolboxTab
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.fot.app.shell.ShellStatusSource
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.MarketConnectionState
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.model.shell.ShellProvenance
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.ChartTerminalScreen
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
import java.io.File
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class LiveDataTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val on = LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc))
    private val hour = 3_600_000L
    /** Test time of the exchange: the middle of an hour, 30 days after the fixed time of the demo. */
    private var now = 1_797_292_800_000L + 30 * 24 * hour + hour / 2

    private fun terminal(dir: File) = TerminalController(filesDir = dir, wallClockMs = { now })

    private fun TerminalController.receive() {
        val feed = LiveMarketFeed(BinanceSpotProvider(binanceAnswers { now }) { now }, { now }, historyBars = 300)
        publishLive(feed.step(liveWanted()).updates, feed.clockOffsetMs)
    }

    private fun everyAction(t: TerminalController, c: AutonomousController, i: InstitutionalTerminalController) {
        val pane = t.state.activePane()
        t.analysisFor(pane); t.smcEvidenceFor(pane); t.orderFlowFor(pane); t.lodFor(pane); t.fingerprintUpTo(pane, now)
        t.availableIndicators().forEach { t.addIndicator(it.id) }
        t.state.activePane().indicators.forEach { t.indicatorResult(t.state.activePane(), it) }
        t.runBacktest(); t.runWalkForward()
        i.replayStep(); i.chartLayer(); i.currentMarketType()
        c.datasetChoices(); c.commandCenter(); c.observe(); c.runMasterCycle(); c.runV4Cycle(); c.runBacktest(); c.runAiRoles(); c.evaluateTemplates()
        c.resolveV3Templates(); c.startOrLoadPaperSession(); c.paperReset()
        ShellStatusSource(t, c).compute()
    }

    @Test
    fun aLivePaneWithoutDataStaysEmptyAndNothingFallsBackToDemoBars() {
        val dir = temp.newFolder()
        val t = terminal(dir)
        assertTrue(t.updateLiveSettings(on.copy(enabled = false)))
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        assertEquals(MarketConnectionState.DISCONNECTED, t.snapshotFor(t.state.activePane()).connectionState)
        assertTrue(t.liveWanted().isEmpty())
        t.updateLiveSettings(on)
        assertEquals(MarketConnectionState.CONNECTING, t.snapshotFor(t.state.activePane()).connectionState)
        val c = AutonomousController(filesDir = dir, terminal = t, liveTransport = { binanceAnswers { now } })
        everyAction(t, c, InstitutionalTerminalController(filesDir = dir, terminal = t))
        assertTrue(c.activeSeries().candles.isEmpty())
        assertFalse(c.activeSeries().isSynthetic)
        assertTrue(t.candlesFor(0).isEmpty())
        assertNull(c.paperEngine)
        assertEquals(ShellProvenance.UNKNOWN, ShellStatusSource(t, c).compute().provenance)
        t.toggleReplay()
        t.stepReplay(1)
        everyAction(t, c, InstitutionalTerminalController(filesDir = dir, terminal = t))
    }

    @Test
    fun newBarsKeepTheZoomAndThePlaceOfTheOwner() {
        val t = terminal(temp.newFolder())
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        fun bars() = t.candlesFor(0)
        fun view() = t.viewportFor(0, t.state.activePane(), bars().size)
        assertEquals("nothing has come yet", 0, view().visibleCount)
        t.receive()
        assertEquals(t.state.visibleBars, view().places)
        assertEquals(bars().size, view().firstVisibleIndex + view().visibleCount)

        t.zoomViewport(0, t.state.activePane(), bars().size, 0.5)
        val newest = bars().last().openTimeEpochMs
        now += hour
        t.receive()
        assertEquals("one bar has come and the oldest one has gone", newest + hour, bars().last().openTimeEpochMs)
        assertEquals(t.state.visibleBars / 2, view().places)
        assertEquals("the newest bar is in view", bars().size, view().firstVisibleIndex + view().visibleCount)

        t.panViewport(0, t.state.activePane(), bars().size, -100)
        val first = bars()[view().firstVisibleIndex].openTimeEpochMs
        now += 2 * hour
        t.receive()
        assertEquals("the owner looks at the same time as before", first, bars()[view().firstVisibleIndex].openTimeEpochMs)
        assertEquals(t.state.visibleBars / 2, view().places)
    }

    @Test
    fun realBarsReachTheChartAndTheResearchRolesWithTheClockOfTheExchange() {
        val dir = temp.newFolder()
        val t = terminal(dir)
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        t.receive()
        val c = AutonomousController(filesDir = dir, terminal = t, liveTransport = { binanceAnswers { now } })
        val series = c.activeSeries()
        assertEquals(299, series.candles.size)
        assertFalse(series.isSynthetic)
        assertEquals(now / hour * hour - hour, series.candles.last().openTimeEpochMs)
        assertEquals("LIVE", t.feedBadge(t.state.activePane()))
        assertEquals(now, t.marketNowMs())
        assertEquals(ShellProvenance.LIVE, ShellStatusSource(t, c).compute().provenance)
        assertFalse(t.analysisFor().provenance.isSyntheticInput)

        c.observe()
        val observed = c.orchestrator.latestObservation!!
        assertTrue(observed.dataQuality.warnings.none { "volume" in it.lowercase() })

        val cycle = c.runV4Cycle()!!
        assertTrue(cycle.observations.toString(), cycle.observations.isNotEmpty())
        everyAction(t, c, InstitutionalTerminalController(filesDir = dir, terminal = t))

        // A new bar changes the indicator, although an old one with the same number of bars was computed.
        t.addIndicator("ema")
        val ema = t.state.activePane().indicators.first { it.indicatorId == "ema" }
        val before = t.indicatorResult(t.state.activePane(), ema)!!.outputs.first().values.last()
        now += hour
        t.receive()
        assertEquals(299, t.candlesFor(0).size)
        assertTrue(before != t.indicatorResult(t.state.activePane(), ema)!!.outputs.first().values.last())
    }

    @Test
    fun aReplayOfRealBarsIsNotCalledLiveAndDoesNotMoveIntoTheFuture() {
        val dir = temp.newFolder()
        val t = terminal(dir)
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        t.receive()
        t.toggleReplay()
        val visible = t.candlesFor(0)
        assertEquals("REPLAY OF REAL DATA", t.feedBadge(t.state.activePane()))
        now += 5 * hour
        t.receive() // a fresh feed starts five hours later than the one the replay counts from
        assertEquals(visible, t.candlesFor(0))
        t.exitReplay()
        t.receive()
        assertEquals(now / hour * hour - hour, t.candlesFor(0).last().openTimeEpochMs)
    }

    @Test
    fun theChoicesSurviveARestartAndARemovedSymbolLeavesThePane() {
        val dir = temp.newFolder()
        val t = terminal(dir)
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        val again = terminal(dir)
        assertEquals("BTCUSDT", again.state.activePane().instrumentId)
        assertNull(again.restoreWarning)
        assertEquals(on, again.liveSettings)
        again.updateLiveSettings(on.copy(instruments = emptyList()))
        assertTrue(again.snapshotFor(again.state.activePane()).isSynthetic)
        assertEquals("EURUSD", again.state.activePane().instrumentId)
    }

    /** Runs a live app until [done]: the feed asks this test's exchange, and paper trading follows it. */
    private fun app(dir: File, t: TerminalController = terminal(dir)): Pair<TerminalController, AutonomousController> =
        t to AutonomousController(filesDir = dir, terminal = t, liveTransport = { binanceAnswers { now } })

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            assertTrue("timed out: $what", System.nanoTime() < end)
            mainTurn()
            Thread.sleep(10)
        }
    }

    private fun candlesArrive(c: AutonomousController, t: TerminalController) {
        val feed = LiveMarketFeed(BinanceSpotProvider(binanceAnswers { now }) { now }, { now }, historyBars = 100)
        c.live.received(feed.step(t.liveWanted()).updates, feed.clockOffsetMs)
    }

    @Test
    fun paperTradingFollowsTheLiveCandlesAndGoesOnAfterARestart() {
        val dir = temp.newFolder()
        val (t, c) = app(dir)
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        candlesArrive(c, t)
        c.startOrLoadPaperSession()
        val engine = c.paperEngine!!
        val start = engine.nextBarIndex
        assertEquals("known candles only warm the indicators up", engine.barCount, start)
        assertFalse(engine.dataIsSynthetic)
        assertEquals(0.1, engine.costs.commissionPct, 0.0)
        now += hour
        candlesArrive(c, t)
        until("the next candle") { engine.nextBarIndex == start + 1 }

        // Paused: the candles wait, and are processed in order when the owner goes on.
        c.paperPause()
        now += 2 * hour
        candlesArrive(c, t)
        until("two more candles") { engine.barCount == start + 3 }
        assertEquals(start + 1, engine.nextBarIndex)
        c.paperResume()
        assertEquals(start + 3, engine.nextBarIndex)

        // Closed for ten days, longer than the feed looks back: the candles between are requested.
        now += 240 * hour
        val (t2, c2) = app(dir)
        assertNull(c2.paperEngine)
        candlesArrive(c2, t2)
        until("the saved session") { c2.paperEngine != null }
        val restored = c2.paperEngine!!
        assertEquals(start + 243, restored.nextBarIndex)
        assertEquals(start, restored.snapshot().startIndex)
        assertEquals(engine.equityCurveSnapshot(), restored.equityCurveSnapshot().take(3))
        val times = restored.equityCurveSnapshot().map { it.timeMs }
        assertTrue(times.zipWithNext().all { (a, b) -> b - a == hour })
        assertEquals(now / hour * hour, times.last())
    }

    @Test
    fun anOlderSymbolGetsItsContractAndTheRiskOfALiveMarketIsKnown() {
        val dir = temp.newFolder()
        val (t, c) = app(dir)
        assertNull("saved before FOT kept the amounts", on.instruments.single { it.symbol == "BTCUSDT" }.lot)
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        candlesArrive(c, t)
        c.startOrLoadPaperSession()
        now += hour
        candlesArrive(c, t)
        until("the next candle") { c.paperEngine!!.nextBarIndex == c.paperEngine!!.barCount }
        fun missing() = c.p23Facade.evaluateV4PaperRisk("BTCUSDT", com.fot.core.model.Direction.LONG, 50_000.0, 49_500.0, 51_500.0, series = c.activeSeries(), atMs = now).missingEvidence
        assertTrue(missing().toString(), "instrument.quantityStep" in missing())
        c.live.appVisible(true)
        until("the contract") { t.liveSettings.instruments.all { it.lot != null } }
        c.live.appVisible(false)
        candlesArrive(c, t)
        assertEquals(emptyList<String>(), missing())
        assertEquals("the contract is stored", t.liveSettings, terminal(dir).liveSettings)
        val report = c.runV4Cycle()!!
        assertTrue(report.riskAudit.toString(), report.riskAudit.missingInputs.none { it.startsWith("instrument") })
    }

    /** A version as the research makes it, stored without the research. */
    private fun ruleVersion(c: AutonomousController, timeframe: Timeframe): String {
        val base = com.fot.core.autonomous.research.ResearchStrategyFactory.baseTrend()
        val definition = base.copy(id = StrategyEvolution.strategyId("BTC/USDT", timeframe), version = "abc", name = "BTCUSDT rule", supportedTimeframes = setOf(timeframe))
        val id = (c.versionStore.createDraftVersion(definition, "test", listOf("test"), parametersNew = mapOf(StrategyEvolution.PLAN to "plan", "maxBarsInTrade" to "7"), nowMs = 1) as VersionStoreResult.Ok).record.versionId
        fun evidence(kind: String, verdict: String) = EvidenceRef(kind, "test", "test", passed = true, verdict = verdict)
        c.versionStore.submitCandidate(id, 1)
        c.versionStore.recordBacktest(id, evidence("BACKTEST", "PASSED"), 1)
        assertTrue(c.versionStore.recordWalkForward(id, evidence("WALK_FORWARD", "RESEARCH_SUPPORTED"), 1) is VersionStoreResult.Ok)
        return id
    }

    @Test
    fun aCandidateTradesTheLiveCandlesOnPaperAlsoAfterARestart() {
        val dir = temp.newFolder()
        val (t, c) = app(dir)
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        candlesArrive(c, t)
        val other = c.versionStore.find(ruleVersion(c, Timeframe.H4))!!
        c.paperReset(other)
        assertNull("a rule for other bars does not start", c.paperEngine)
        val version = c.versionStore.find(ruleVersion(c, Timeframe.H1))!!
        assertNull(c.paperProblem(version))
        c.paperReset(version)
        val first = c.paperEngine!!.snapshot()
        assertEquals("abc" to 7, first.strategyVersion to first.positionManagement!!.maxBarsInTrade)
        now += hour
        candlesArrive(c, t)
        until("the next candle") { c.paperEngine!!.nextBarIndex == first.nextBarIndex + 1 }

        now += hour
        val (t2, c2) = app(dir)
        candlesArrive(c2, t2)
        until("the saved session") { c2.paperEngine != null }
        val again = c2.paperEngine!!.snapshot()
        assertEquals("the same rule goes on", version.strategyId to "abc", again.strategyId to again.strategyVersion)
        assertEquals(first.startIndex, again.startIndex)
        assertEquals(first.nextBarIndex + 2, again.nextBarIndex)
    }

    @Test
    fun aBacktestOnTheLiveChartPaysTheFeeOfTheExchange() {
        val (t, c) = app(temp.newFolder())
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        candlesArrive(c, t)
        val trades = t.strategies().flatMap { t.runBacktest(it.id); t.backtest?.report?.trades.orEmpty() }
        assertTrue(trades.isNotEmpty())
        for (trade in trades) assertEquals(0.001 * trade.quantity * (trade.entryPrice + trade.exitPrice), trade.commission, 1e-6)
    }

    @Test
    fun aPaperSessionOnRealCandlesDoesNotStartInAReplay() {
        val dir = temp.newFolder()
        val (t, c) = app(dir)
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        candlesArrive(c, t)
        t.toggleReplay()
        c.startOrLoadPaperSession()
        assertNull(c.paperEngine)
        assertTrue(c.message!!, "Leave the replay" in c.message!!)
    }

    @Test
    fun theOwnerAcceptsTheTermsAddsASymbolAndSeesItLive() {
        val dir = temp.newFolder()
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val served = binanceAnswers { System.currentTimeMillis() }
        val t = TerminalController(filesDir = dir)
        val c = AutonomousController(filesDir = dir, terminal = t, liveTransport = { DownloadTransport { requests.incrementAndGet(); served.execute(it) } })
        c.selectDestination(QuantDestination.RESEARCH_DATA)
        rule.setContent {
            QuantOsScreen(controller = c)
            LiveFeedEffect(c.live, t)
        }
        rule.waitForIdle()
        fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }
        rule.onNodeWithTag("live_enabled").assertDoesNotExist()
        click("live_terms")
        assertEquals("nothing is requested before live data is on", 0, requests.get())
        click("live_enabled")
        // Without a step of the owner: the pairs of the exchange are read, its main ones are added, and the first one replaces the made-up prices.
        rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); t.liveSettings.instruments.map { it.symbol } == listOf("BTCUSDT", "ETHUSDT") }
        rule.waitForIdle()
        assertEquals("BTCUSDT", t.state.activePane().instrumentId)
        assertEquals(22, t.brokerPairs[com.fot.core.p23.marketdata.live.Broker.BINANCE]!!.size)
        rule.onNodeWithTag("live_markets").assertDoesNotExist()
        // The list of the exchange can be searched, its most traded pairs come first, and a followed pair is not offered again.
        rule.onNodeWithTag("live_add_ETHUSDT").assertDoesNotExist()
        rule.onNodeWithTag("live_add_PAIR1USDT").assertExists()
        rule.onNodeWithTag("live_add_PAIR19USDT").assertDoesNotExist()
        rule.onNodeWithTag("live_symbol").performScrollTo().performTextInput("pair19")
        rule.onNodeWithTag("live_add_PAIR19USDT").assertExists()
        rule.onNodeWithTag("live_add_PAIR1USDT").assertDoesNotExist()
        click("live_add_PAIR19USDT")
        rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); t.liveSettings.instruments.size == 3 }
        rule.waitForIdle()
        click("live_open_BTCUSDT")
        // The newest candles come first, and then the older ones for the chart that is open.
        rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); t.candlesFor(0).size >= 2_000 }
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("Connected, ${t.candlesFor(0).size} finished candles", substring = true).fetchSemanticsNodes().isNotEmpty())
        click("live_enabled")
        rule.waitUntil(timeoutMillis = 20_000) { mainTurn(); t.snapshotFor(t.state.activePane()).connectionState == MarketConnectionState.DISCONNECTED }
        assertFalse(t.feedBadge(t.state.activePane()) == "LIVE")
        assertTrue(rule.onAllNodesWithTag("live_problem").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theChartScreenDrawsAnEmptyLivePaneAndThenTheBars() {
        val dir = temp.newFolder()
        val t = terminal(dir)
        t.updateLiveSettings(on)
        t.updateActivePane(instrumentId = "BTCUSDT", timeframeLabel = "1H")
        rule.setContent { FotTheme { ChartTerminalScreen(controller = t) } }
        rule.waitForIdle()
        ShellTestSupport.tools(rule, ChartToolboxTab.MARKET)
        rule.onNodeWithTag("terminal_symbol_BTCUSDT").assertExists()
        assertTrue(rule.onAllNodesWithText("SYNTHETIC", substring = true).fetchSemanticsNodes().isEmpty())
        rule.runOnIdle { t.receive() }
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("LIVE").fetchSemanticsNodes().isNotEmpty())
        rule.runOnIdle { t.toggleTableMode() }
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText("Synthetic", substring = true).fetchSemanticsNodes().isEmpty())
    }
}

/** The documented answers for any symbol, as they are at [clock]. */
internal fun binanceAnswers(clock: () -> Long) = DownloadTransport { r ->
    val hour = 3_600_000L
    assertTrue(r.url, r.url.startsWith("https://data-api.binance.vision/api/v3/"))
    val query = r.url.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    val body = when (r.url.substringBefore('?').substringAfterLast('/')) {
        "time" -> """{"serverTime":${clock()}}"""
        "exchangeInfo" -> """{"symbols":[{"symbol":"${query["symbol"]}","status":"TRADING","baseAsset":"BTC","quoteAsset":"USDT","filters":[{"filterType":"PRICE_FILTER","tickSize":"0.01000000"},{"filterType":"LOT_SIZE","minQty":"0.00001000","maxQty":"9000.00000000","stepSize":"0.00001000"}]}]}"""
        // Wider than one price step, so that nobody mistakes the measured spread for the assumed one.
        "24hr" -> (listOf("ETHUSDT" to 900, "BTCUSDT" to 1_000) + (1..20).map { "PAIR${it}USDT" to 500 - it }).joinToString(",", "[", "]") { (s, n) -> """{"symbol":"$s","lastPrice":"1","count":$n}""" }
        "depth" -> """{"lastUpdateId":7,"bids":[["49995.00","5.0"]],"asks":[["50005.00","5.0"]]}"""
        else -> {
            fun price(h: Long) = 50_000 + 900 * sin(h / 9.0) + 400 * sin(h / 31.0)
            // The minutes of an hour: it reaches its high in minute 10 and its low in minute 40.
            if (query["interval"] == "1m") return@DownloadTransport FetchResponse(200, null, null, null, generateSequence(query.getValue("startTime").toLong()) { it + hour / 60 }
                .takeWhile { it <= minOf(clock(), query["endTime"]?.toLong() ?: Long.MAX_VALUE) }.take(query.getValue("limit").toInt()).joinToString(",", "[", "]") { t ->
                    val (p, q) = price(t / hour) to price(t / hour + 1)
                    val m = t % hour / (hour / 60)
                    fun at(k: Long) = p + (q - p) * k / 60
                    val (a, b) = at(m) to if (m == 59L) q else at(m + 1)
                    """[$t,"$a","${if (m == 10L) maxOf(p, q) + 60 else maxOf(a, b)}","${if (m == 40L) minOf(p, q) - 60 else minOf(a, b)}","$b","1",${t + hour / 60 - 1},"1",10,"1","1","0"]"""
                }.byteInputStream())
            val bar = when (query["interval"]) { "15m" -> hour / 4; "1h" -> hour; else -> 4 * hour }
            val running = minOf(clock(), query["endTime"]?.toLong() ?: Long.MAX_VALUE) / bar * bar
            val first = query["startTime"]?.toLong() ?: (running - (query.getValue("limit").toInt() - 1) * bar)
            // As the exchange, at most `limit` bars from the start: a longer time takes several requests.
            generateSequence(first) { it + bar }.takeWhile { it <= running }.take(query["limit"]?.toInt() ?: 500).joinToString(",", "[", "]") { t ->
                val p = price(t / hour)
                val q = price(t / hour + 1)
                """[$t,"$p","${maxOf(p, q) + 60}","${minOf(p, q) - 60}","$q","${20 + t / hour % 7}",${t + bar - 1},"1",10,"1","1","0"]"""
            }
        }
    }
    FetchResponse(200, null, null, null, body.byteInputStream())
}
