package com.fot.app

import com.fot.feature.autonomous.MasterAiContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.marketdata.MarketConnectionState
import com.fot.core.marketdata.MarketDataService
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.agent.loop.AgentLimits
import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.ModelCall
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedSettings
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.feature.autonomous.AgentPrice
import com.fot.feature.autonomous.AiConnection
import com.fot.feature.autonomous.AiPrice
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.InstitutionalTerminalController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.autonomous.UnifiedTerminalWorkspace
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File
import java.math.BigDecimal
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Master AI changes the one chart of the app: market, bar size, time and look. The owner gets the own chart back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class MasterAiChartTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @get:Rule val temp = TemporaryFolder()

    private val hour = 3_600_000L

    private class App(val terminal: TerminalController, val c: AutonomousController, val stage: InstitutionalTerminalController)
    private fun app(dir: File = temp.newFolder(), terminal: TerminalController = TerminalController(filesDir = dir), exchange: (() -> DownloadTransport)? = null): App {
        val c = if (exchange == null) AutonomousController(filesDir = dir, terminal = terminal) else AutonomousController(filesDir = dir, terminal = terminal, liveTransport = exchange)
        return App(terminal, c, InstitutionalTerminalController(filesDir = dir, terminal = terminal).also { c.institutional = it })
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 40_000_000_000L
        while (!done()) {
            assertTrue("timed out: $what", System.nanoTime() < end)
            ShadowLooper.idleMainLooper()
            Thread.sleep(5)
        }
    }

    /** Runs a tool as the app does, on a worker, while this thread stays the main thread. */
    private fun App.tool(name: String, vararg input: Pair<String, String>, cancellation: ToolCancellation = ToolCancellation(), meanwhile: () -> Unit = {}): ToolResult {
        val result = AtomicReference<Result<ToolResult>?>()
        Thread { result.set(runCatching { c.p23Facade.invokeTool(AgentToolCall(name, "chart_intelligence_analyst", mapOf(*input)), ToolExecutionContext(ToolPermission.entries.toSet(), nowMs = 1L, cancellation = cancellation)) }) }.start()
        until(name) { meanwhile(); result.get() != null }
        ShadowLooper.idleMainLooper()
        return result.get()!!.getOrThrow()
    }
    private fun ToolResult.ok() = (this as? ToolResult.Success)?.output ?: throw AssertionError((this as ToolResult.Failure).message)
    private fun ToolResult.refused() = (this as ToolResult.Failure).message
    private fun utc(ms: Long) = MarketDataService.formatUtc(ms)
    private fun TerminalController.port() = viewportFor(0, state.activePane(), candlesFor(0).size)

    @Test fun aDemoMarketABarSizeAndAReplayOpenAndAFailureLeavesTheChart() {
        val a = app()
        val t = a.terminal
        t.updateActivePane(instrumentId = "EURUSD", timeframeLabel = "1H")
        val opened = a.tool("OpenChart", "market" to "btcusd", "barSize" to "4H").ok()
        assertEquals(listOf("BTCUSD", "4H"), t.state.activePane().let { listOf(it.instrumentId, it.timeframeLabel) })
        assertEquals("true", opened["synthetic"])
        assertEquals("the tools read what is on the screen", a.c.activeSeries().symbol, opened["symbol"])
        assertEquals("the bar size stays when it is left out", "4H", a.tool("OpenChart", "market" to "EURUSD").ok()["timeframe"])

        // An earlier moment hides every later bar, and it stays when only the bar size changes.
        val bars = t.candlesFor(0)
        val time = bars[bars.size - 30].openTimeEpochMs + 4 * hour
        assertEquals("$time", a.tool("OpenChart", "asOf" to utc(time)).ok()["asOfMs"])
        assertEquals(time, t.state.replayAsOfMs)
        assertEquals(bars.dropLast(29), t.candlesFor(0))
        a.tool("OpenChart", "barSize" to "1H").ok()
        assertTrue(t.state.replayAsOfMs == time && t.candlesFor(0).last().openTimeEpochMs + hour <= time)

        // A refused call changes nothing, not even the zoom.
        t.zoomViewport(0, t.state.activePane(), t.candlesFor(0).size, 0.5)
        val before = t.viewText() to t.port()
        val outside = a.tool("OpenChart", "market" to "XAUUSD", "barSize" to "1D", "asOf" to "2001-01-01").refused()
        assertTrue(outside, "There is no replay at 2001-01-01" in outside && "latest" in outside)
        assertEquals(before, t.viewText() to t.port())
        assertEquals("0", a.tool("OpenChart", "asOf" to "latest").ok()["asOfMs"])
        assertNull(t.state.replayAsOfMs)

        // A cancelled call does not touch the chart.
        val now = t.viewText()
        assertEquals("CANCELLED", (a.tool("OpenChart", "market" to "NAS100", cancellation = ToolCancellation().also { it.cancel() }) as ToolResult.Failure).code)
        assertEquals(now, t.viewText())
    }

    @Test fun aDatasetOpensWithThePartThatItsTimeNeeds() {
        val a = app()
        val t = a.terminal
        val id = a.c.importTestBars(rows = 12_000)
        val opened = a.tool("OpenChart", "market" to "eurusd 1h").ok()
        assertEquals(id, opened["datasetId"])
        assertEquals("false", opened["synthetic"])
        assertTrue(t.isDataset() && t.candlesFor(0).size == 5_000)
        val newest = t.candlesFor(0)

        // Older than the newest part: FOT reads the part of the file that has it.
        val time = MarketDataService.parseUtc("2024-03-01 12:00")!!
        assertTrue(newest.first().openTimeEpochMs > time)
        val old = a.tool("OpenChart", "asOf" to "2024-03-01 12:30").ok()
        assertEquals(time + hour / 2, old.getValue("asOfMs").toLong())
        assertEquals(time, t.candlesFor(0).last().openTimeEpochMs + hour)
        assertEquals(a.c.activeSeries().candles, t.candlesFor(0))

        // A dataset has no bars below its own size.
        val now = t.viewText()
        assertTrue(a.tool("OpenChart", "barSize" to "5m").refused().isNotBlank())
        assertEquals(now, t.viewText())
        assertEquals(newest, a.tool("OpenChart", "asOf" to "latest").ok().let { t.candlesFor(0) })
        val early = a.tool("OpenChart", "asOf" to "2023-01-01").refused()
        assertTrue(early, "the first bar ended at 2024-01-01 01:00" in early)
        assertEquals(newest, t.candlesFor(0))
    }

    @Test fun aLiveMarketNeedsTheSwitchOfTheOwnerAndWaitsForItsBars() {
        val now = 1_797_292_800_000L + hour / 2
        val dir = temp.newFolder()
        val a = app(dir, TerminalController(filesDir = dir, wallClockMs = { now }))
        val t = a.terminal
        val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
        val on = LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc))
        t.updateLiveSettings(on.copy(enabled = false))
        val before = t.viewText()
        val off = a.tool("OpenChart", "market" to "BTCUSDT", "barSize" to "1H").refused()
        assertTrue(off, "Only the owner can switch it on" in off)
        assertEquals(before, t.viewText())
        assertTrue(t.liveWanted().isEmpty())

        t.updateLiveSettings(on)
        var asked = 0
        val opened = a.tool("OpenChart", "market" to "btc/usdt, binance spot", "barSize" to "1H", meanwhile = {
            // The feed of the app would do this: it follows the panes.
            if (t.liveWanted().isNotEmpty() && asked++ == 40) {
                assertEquals(MarketConnectionState.CONNECTING, t.snapshotFor(t.state.activePane()).connectionState)
                val feed = LiveMarketFeed(BinanceSpotProvider(binanceAnswers { now }) { now }, { now }, historyBars = 200)
                a.c.live.received(feed.step(t.liveWanted()).updates, feed.clockOffsetMs)
            }
        }).ok()
        assertEquals("BTCUSDT", opened["symbol"])
        assertEquals("false", opened["synthetic"])
        assertTrue(opened.getValue("bars").startsWith("199, from "))
    }

    @Test fun aScanReadsEveryKindOfMarketAndTheChartStays() {
        val now = 1_797_292_800_000L + hour / 2
        val dir = temp.newFolder()
        val a = app(dir, TerminalController(filesDir = dir, wallClockMs = { now }), exchange = { binanceAnswers { now } })
        val t = a.terminal
        val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
        t.updateLiveSettings(LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc)))
        t.updateActivePane(instrumentId = "EURUSD", timeframeLabel = "1H")
        val id = a.c.importTestBars(rows = 2_000)
        val before = t.viewText()
        fun scan(vararg more: Pair<String, String>, condition: String = "close > 0") = a.tool("ScanMarkets", "timeframe" to "1H", "condition" to condition, "ownNames" to "true", *more).ok()
        val all = scan().getValue("met").lines()
        assertTrue("$all", all.any { it.startsWith("BTCUSDT (") } && all.any { it.startsWith("$id (") } && all.any { it.startsWith("XAUUSD (") })
        assertEquals("an exchange that is asked closes no bar early", now / hour * hour, all.single { it.startsWith("BTCUSDT (") }.substringAfter("bar ended ").substringBefore(',').toLong())
        assertEquals("the owner sees nothing of it", before, t.viewText())

        // Demo bars have no traded volume. That is said, and nothing takes its place.
        val volume = scan(condition = "volume > 0")
        assertTrue(volume.toString(), volume.getValue("met").lines().single().startsWith("BTCUSDT (") && "XAUUSD" in volume.getValue("noAnswer") && "volume" in volume.getValue("noAnswer"))

        // At an earlier time every market shows only what had ended by then.
        val time = MarketDataService.parseUtc("2024-03-01 12:30")!!
        val then = scan("asOfMs" to "$time")
        val old = then.getValue("met").lines()
        assertEquals("$old", 2, old.size)
        assertTrue("$old", old.any { it.startsWith("$id (") && "bar ended ${time - hour / 2}" in it })
        // The exchange is asked for the bars before that time, and the hour that was running then is left out.
        assertTrue("$old", old.any { it.startsWith("BTCUSDT (") && "bar ended ${time / hour * hour}" in it })
        assertTrue(then.toString(), "XAUUSD" in then.getValue("noAnswer") && "No bar had ended by then." in then.getValue("noAnswer"))

        t.updateLiveSettings(t.liveSettings.copy(enabled = false))
        assertTrue("Live data is switched off." in scan("markets" to "BTCUSDT").getValue("noAnswer"))
        assertEquals(before, t.viewText())
    }

    @Test fun theLookChangesAsAskedAndNothingElseDoes() {
        val a = app()
        val t = a.terminal
        t.updateActivePane(instrumentId = "XAUUSD", timeframeLabel = "1H")
        val bars = t.candlesFor(0)
        val shown = a.tool("ShowOnChart", "from" to utc(bars[100].openTimeEpochMs), "to" to utc(bars[140].openTimeEpochMs), "show" to "smc_evidence", "hide" to "volume, sessions", "view" to "LIQUIDITY").ok()
        assertTrue(t.isLayerVisible("smc_evidence") && !t.isLayerVisible("volume") && !t.isLayerVisible("sessions"))
        assertEquals(UnifiedTerminalWorkspace.LIQUIDITY, a.stage.unifiedWorkspace)
        assertEquals("LIQUIDITY", shown["view"])
        assertFalse("volume" in shown.getValue("layers").split(", "))
        val port = t.port()
        assertTrue("$port", port.firstVisibleIndex in 60..100 && port.firstVisibleIndex + port.visibleCount in 141..200)

        // An indicator that was stored a moment ago is drawn, with every line on the prices.
        a.c.p23Facade.artifacts.saveFormula("band", "upper = ts_max(high, 20); lower = ts_min(low, 20)", "The range of 20 bars", "vendor/model")
        val had = t.state.activePane().indicators.map { it.indicatorId }
        assertTrue(a.tool("ShowOnChart", "add" to "my.band, rsi(9)").ok().getValue("indicators").let { "my.band" in it })
        val pane = t.state.activePane()
        val band = t.indicatorResult(pane, pane.indicators.single { it.label == "my.band" })!!
        assertEquals(bars.takeLast(20).maxOf { it.high }, band.output("upper")!!.last()!!, 1e-9)
        assertTrue(a.tool("ShowOnChart", "remove" to "macd", "hide" to "candles").refused().contains("does not show macd"))
        assertTrue("half of it is not done either", t.isLayerVisible("candles"))
        a.tool("ShowOnChart", "remove" to "my.band, rsi").ok()
        assertEquals(had, t.state.activePane().indicators.map { it.indicatorId })

        // A template brings its look, and the market, the bar size and the replay stay.
        a.tool("OpenChart", "barSize" to "4H", "asOf" to utc(t.allCandles(t.state.activePane().copy(timeframeLabel = "4H"))[50].openTimeEpochMs)).ok()
        val template = t.templates().map { it.id }.first { it != t.state.templateId }
        val asOf = t.state.replayAsOfMs
        assertEquals(template, a.tool("ShowOnChart", "template" to template).ok()["template"])
        assertEquals(listOf("XAUUSD", "4H"), t.state.activePane().let { listOf(it.instrumentId, it.timeframeLabel) })
        assertEquals(asOf, t.state.replayAsOfMs)

        // Half of a refused call is not done either.
        val before = Triple(t.viewText(), t.port(), a.stage.unifiedWorkspace)
        assertTrue(a.tool("ShowOnChart", "view" to "FOOTPRINT", "show" to "volume", "from" to "2001-01-01", "to" to "2001-02-01").refused().contains("no bars in that period"))
        assertTrue(a.tool("ShowOnChart", "view" to "FOOTPRINT", "template" to "none.such").refused().contains("no template"))
        assertEquals(before, Triple(t.viewText(), t.port(), a.stage.unifiedWorkspace))
    }

    @Test fun undoTakesBackItsOwnLastChangeAndNeverOneOfTheOwner() {
        val a = app()
        val t = a.terminal
        t.updateActivePane(instrumentId = "EURUSD", timeframeLabel = "1H")
        a.stage.selectUnifiedWorkspace(UnifiedTerminalWorkspace.TRADING_FOCUS)
        val mine = t.viewText()
        assertTrue(a.tool("UndoChart").refused().contains("no change of Master AI"))
        a.tool("OpenChart", "market" to "XAUUSD", "barSize" to "4H").ok()
        val gold = t.viewText()
        val look = t.isLayerVisible("volume") to a.stage.unifiedWorkspace
        a.tool("ShowOnChart", (if (look.first) "hide" else "show") to "volume", "view" to "LIQUIDITY", "add" to "rsi(9)").ok()
        assertNotEquals(gold, t.viewText())

        val once = a.tool("UndoChart").ok()
        assertEquals(gold, t.viewText())
        assertEquals(look, t.isLayerVisible("volume") to a.stage.unifiedWorkspace)
        assertEquals(listOf("what the chart shows", "1", "XAUUSD"), listOf(once["tookBack"], once["earlierChanges"], once["symbol"]))
        val twice = a.tool("UndoChart").ok()
        assertEquals(mine, t.viewText())
        assertEquals("EURUSD" to "0", twice["symbol"] to twice["earlierChanges"])

        // The owner chose something after the call: nothing of it is lost.
        a.tool("OpenChart", "market" to "XAUUSD").ok()
        t.updateActivePane(instrumentId = "BTCUSD")
        val chosen = t.viewText()
        assertTrue(a.tool("UndoChart").refused().contains("The owner changed the chart since then"))
        assertEquals(chosen, t.viewText())
        assertTrue("an older change is not found later either", a.tool("UndoChart").refused().contains("no change of Master AI"))

        // A replay that a call opened ends with it.
        val bars = t.candlesFor(0)
        a.tool("OpenChart", "asOf" to utc(bars[bars.size - 30].openTimeEpochMs)).ok()
        assertEquals("0", a.tool("UndoChart").ok()["asOfMs"])
        assertNull(t.state.replayAsOfMs)
    }

    private val script = ArrayDeque<(AgentPrompt) -> ModelCall>()
    private val prompts = java.util.Collections.synchronizedList(ArrayList<AgentPrompt>())
    private fun call(tool: String, args: String = "{}") = ModelCall(tool, Json.parseToJsonElement(args) as JsonObject)
    private val connection = AiConnection(
        price = { _, _ -> AiPrice.None("not used") }, mission = { _, _ -> QxDiscoveryResult.Blocked("not used") },
        agent = { model, requests, _ ->
            AgentPrice.Offer(model, "Test provider", requests, BigDecimal("0.30"), nativeCalls = true) {
                object : AgentModel {
                    override fun ask(requestId: String, prompt: AgentPrompt): AgentReply { prompts += prompt; return AgentReply.Calls(listOf(script.removeFirst()(prompt)), BigDecimal("0.01")) }
                    override fun cancel() = Unit
                }
            }
        },
    )
    private fun click(tag: String) { rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick); rule.waitForIdle() }

    @Test fun aTaskChangesTheChartAndTheOwnerGetsTheOwnBack() {
        val dir = temp.newFolder()
        val a = app(dir)
        val t = a.terminal
        t.updateActivePane(instrumentId = "EURUSD", timeframeLabel = "1H")
        a.stage.selectUnifiedWorkspace(UnifiedTerminalWorkspace.TRADING_FOCUS)
        val mine = t.viewText()
        a.c.chat.connection = connection
        a.c.chat.changeSettings(a.c.chat.settings.with("vendor/model", "2.50"))
        var asked = 0
        rule.setContent { MasterAiContent(a.c, onOpenChart = { asked++ }) }
        rule.waitForIdle()
        a.c.chat.send("What is the trend of gold?")
        until("the first answer") { !a.c.chat.busy && a.c.chat.messages.lastOrNull()?.fromOwner == false }
        val q = a.c.chat.messages.first { it.fromOwner }.id
        rule.waitForIdle()
        click("chat_task_$q")
        until("the offer") { a.c.chat.tasks.offer != null }
        rule.waitForIdle()
        rule.onNode(hasText("It may open another market, bar size or earlier moment on your chart", substring = true)).assertExists()

        script += { p -> assertTrue(p.user, "Markets for OpenChart: EURUSD" in p.user); call("OpenChart", """{"market":"XAUUSD","barSize":"4H"}""") }
        script += { _ -> call("FindTools", """{"query":"show layers view"}""") }
        script += { _ -> call("ShowOnChart", """{"hide":["volume"],"view":"LIQUIDITY"}""") }
        script += { _ -> call("GetMarketStructure") }
        script += { p -> assertTrue(p.user, "Market: XAUUSD, 4H bars" in p.user && "E3 GetMarketStructure() OK" in p.user && "Indicators on the chart: " in p.user && "Structure: " in p.user); call("Finish", """{"answer":"The structure of gold was read.","cites":["E3"],"missing":"News"}""") }
        script += { _ -> call("Verdict", """{"holds":true}""") }
        click("chat_task_start")
        until("the end of the task") { a.c.chat.messages.last().taskId.isNotEmpty() || a.c.chat.tasks.of(q)?.state == AgentTaskState.PAUSED || a.c.chat.tasks.notice != null }
        rule.waitForIdle()
        val done = a.c.chat.tasks.of(q)!!
        assertEquals("${a.c.chat.tasks.notice} ${done.message} ${done.notes} ${prompts.last().user}", AgentTaskState.DONE, done.state)
        assertEquals("the chart shows what the task read last", listOf("XAUUSD", "4H"), t.state.activePane().let { listOf(it.instrumentId, it.timeframeLabel) })
        assertTrue(!t.isLayerVisible("volume") && a.stage.unifiedWorkspace == UnifiedTerminalWorkspace.LIQUIDITY)
        assertNotEquals(mine, t.viewText())

        click("chat_task_chart")
        assertEquals(1, asked)
        // The button works after a restart, too: the view from before is stored with the task.
        val later = app(dir)
        later.c.chat.tasks.load()
        until("the stored task") { later.c.chat.tasks.of(q) != null }
        assertEquals(done, later.c.chat.tasks.of(q))
        click("chat_task_chart_back")
        assertEquals(mine, t.viewText())
        assertEquals(UnifiedTerminalWorkspace.TRADING_FOCUS, a.stage.unifiedWorkspace)
        rule.onNodeWithTag("chat_task_chart_back").assertDoesNotExist()
        rule.onNodeWithTag("chat_task_chart").assertExists()
    }

    @Test fun theModelSeesTheOwnersDrawingsAndMarketsOnlyWithPermission() {
        val a = app()
        val t = a.terminal
        t.updateActivePane(instrumentId = "EURUSD", timeframeLabel = "1H")
        val id = a.c.importTestBars(rows = 300)
        val last = t.candlesFor(0).last()
        assertTrue(t.addDrawing(0, DrawingObject("mine", DrawingTool.HORIZONTAL_LINE, listOf(DrawingAnchor(last.openTimeEpochMs, 1.2345)), label = "my secret plan", symbol = t.symbolOf(t.state.activePane()))))
        a.c.chat.connection = connection
        fun seen(allowed: Boolean, question: Long): String {
            a.c.chat.changeSettings(a.c.chat.settings.with("vendor/model", "2.50").copy(taskReadsChart = allowed))
            val tasks = a.c.chat.tasks
            tasks.price(question, "What do you see?")
            until("the offer") { tasks.offer != null }
            script += { _ -> call("AskOwner", """{"question":"What next?"}""") }
            tasks.start()
            until("the question") { tasks.of(question)?.state == AgentTaskState.ASKS && tasks.working == null }
            return prompts.last().user
        }
        val closed = seen(false, 1)
        assertTrue(closed, "Drawings of the owner: 1 [" in closed && "did not allow" in closed && "Layers on the chart: candles" in closed)
        for (own in listOf("1.2345", "secret", id, "unit-test")) assertFalse(own, own in closed)
        val open = seen(true, 2)
        assertTrue(open, "Drawings of the owner: HORIZONTAL_LINE at 1.2345 \"my secret plan\"" in open && id in open)
    }

    @Test fun aPausedTaskGoesOnWithTheChartThatItHadOpened() {
        val a = app()
        val t = a.terminal
        t.updateActivePane(instrumentId = "EURUSD", timeframeLabel = "1H")
        a.c.chat.connection = connection
        a.c.chat.changeSettings(a.c.chat.settings.with("vendor/model", "2.50"))
        val tasks = a.c.chat.tasks
        tasks.price(1, "How did gold look?")
        until("the offer") { tasks.offer != null }
        assertEquals(AgentLimits().requests, tasks.offer!!.task.limits.requests)
        script += { _ -> call("OpenChart", """{"market":"XAUUSD"}""") }
        // The owner looks at something else while the model thinks.
        script += { _ -> android.os.Handler(android.os.Looper.getMainLooper()).post { t.updateActivePane(instrumentId = "NAS100") }; Thread.sleep(200); call("GetMarketStructure") }
        tasks.start()
        until("the pause") { tasks.of(1)?.state == AgentTaskState.PAUSED && tasks.working == null }
        assertTrue(tasks.of(1)!!.message, "reads XAUUSD 1H, and the chart shows NAS100 1H" in tasks.of(1)!!.message)
        assertEquals("NAS100", t.state.activePane().instrumentId)

        script += { p -> assertTrue(p.user, "Market: XAUUSD" in p.user); call("GetMarketStructure") }
        script += { _ -> call("Finish", """{"answer":"The structure of gold was read.","cites":["E2"],"missing":"News"}""") }
        script += { _ -> call("Verdict", """{"holds":true}""") }
        tasks.goOn(tasks.of(1)!!)
        until("the end") { tasks.of(1)?.state != AgentTaskState.RUNNING && tasks.working == null }
        assertEquals("${tasks.of(1)!!.message} ${tasks.of(1)!!.notes}", AgentTaskState.DONE, tasks.of(1)!!.state)
        tasks.bringBack(tasks.of(1)!!)
        assertEquals("the chart from before the task", "EURUSD", t.state.activePane().instrumentId)
    }
}
