package com.fot.core.p23.marketdata.live

import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.P23Facade
import com.fot.core.p23.P23ToolBackend
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.ToolCapabilityState
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchRequest
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.qx.QxAnalysisRequest
import com.fot.core.p23.qx.QxSnapshotStudy
import com.fot.core.p23.qx.QxSource
import com.fot.core.p23.qx.QxSourceKind
import com.fot.core.p23.qx.chat.ChartTopic
import com.fot.core.p23.qx.chat.ChatAnswers
import com.fot.core.p23.qx.chat.ChatLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.math.BigDecimal

class TradeTapeTest {
    private val minute = 60_000L
    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)

    /** Trade number n happens every [everyMs]; its price, size and side follow from n, so every sum can be checked. */
    private inner class Exchange(val everyMs: Long) : DownloadTransport {
        val zero = 1_797_292_800_000L
        @Volatile var now = zero + 600 * minute + 30_000L
        var answer: ((FetchRequest) -> FetchResponse?) = { null }
        val urls = ArrayList<String>()
        var bookSize = 3.0

        fun newest() = (now - zero) / everyMs
        fun time(n: Long) = zero + n * everyMs
        fun price(n: Long): BigDecimal = BigDecimal("100.00").add(BigDecimal(n % 40).movePointLeft(2))
        fun size(n: Long): BigDecimal = if (n % 500 == 0L) BigDecimal(50) else BigDecimal(1 + n % 4)
        fun buyer(n: Long) = n % 3 != 0L

        override fun execute(request: FetchRequest): FetchResponse {
            urls += request.url
            answer(request)?.let { return it }
            val query = request.url.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            return when (request.url.substringBefore('?').substringAfterLast('/')) {
                "time" -> respond(200, """{"serverTime":$now}""")
                "aggTrades" -> {
                    val limit = query.getValue("limit").toLong()
                    val from = query["fromId"]?.toLong() ?: query["startTime"]?.let { ((it.toLong() - zero + everyMs - 1) / everyMs).coerceAtLeast(0L) } ?: (newest() - limit + 1)
                    respond(200, (from..minOf(newest(), from + limit - 1)).joinToString(",", "[", "]") { n ->
                        """{"a":$n,"p":"${price(n)}000000","q":"${size(n)}.00000000","f":$n,"l":$n,"T":${time(n)},"m":${!buyer(n)},"M":true}"""
                    })
                }
                "depth" -> respond(200, """{"lastUpdateId":${newest()},"bids":[["100.10000000","$bookSize"],["100.09000000","1.0"]],"asks":[["100.12000000","1.0"],["100.13000000","2.0"]]}""")
                else -> respond(404, "")
            }
        }
    }

    private fun respond(status: Int, body: String) = FetchResponse(status, null, null, null, ByteArrayInputStream(body.toByteArray()))
    private fun tape(e: Exchange, timeframe: Timeframe = Timeframe.M5) = TradeTape(BinanceSpotProvider(e, { e.now }), btc, timeframe)
    private fun TradeTape.flow(): TradeFlow = (step() as ProviderResult.Success).value

    @Test
    fun `every whole bar holds exactly the trades of its time`() {
        val e = Exchange(everyMs = 250)
        val flow = tape(e).flow()
        assertEquals(Timeframe.M5, flow.timeframe)
        assertTrue("${flow.footprint.warnings}", flow.footprint.isTrueFootprint)
        assertEquals(16, flow.footprint.bars.size)
        assertEquals(0, flow.footprint.sequenceGapCount)
        for (bar in flow.footprint.bars) {
            val numbers = (e.newest() downTo 0L).filter { e.time(it) in bar.startMs until bar.startMs + 5 * minute }
            fun sum(n: List<Long>) = n.fold(BigDecimal.ZERO) { a, x -> a.add(e.size(x)) }
            assertEquals(numbers.size, bar.tradeCount)
            assertEquals(0, sum(numbers.filter(e::buyer)).compareTo(bar.askVolume))
            assertEquals(0, sum(numbers.filterNot(e::buyer)).compareTo(bar.bidVolume))
            assertEquals(0, bar.levels.fold(BigDecimal.ZERO) { a, l -> a.add(l.totalVolume) }.compareTo(bar.totalVolume))
        }
        // The running bar can still change, so it is not among them.
        assertEquals(e.zero + 595 * minute, flow.footprint.bars.last().startMs)
        assertEquals(e.newest(), flow.timeSales.rows.last().sequence)
        assertEquals(TradeTape.SHOWN_TRADES, flow.timeSales.rows.size)
        assertTrue(flow.bigTrade.events.isNotEmpty() && flow.bigTrade.events.all { it.quantity.compareTo(BigDecimal(50)) == 0 })
    }

    @Test
    fun `a market with many trades gets shorter bars than the chart and says so`() {
        val flow = tape(Exchange(everyMs = 60), Timeframe.H4).flow()
        assertEquals(Timeframe.M1, flow.timeframe)
        assertTrue(flow.footprint.bars.size >= TradeTape.MIN_BARS)
        assertTrue(flow.trades <= TradeTape.MAX_TRADES)
        assertEquals(Timeframe.H1, tape(Exchange(everyMs = 5_000), Timeframe.H1).flow().timeframe)
    }

    @Test
    fun `later steps load only what is new and never lose a trade`() {
        val e = Exchange(everyMs = 250)
        val tape = tape(e)
        val first = tape.flow()
        e.urls.clear()
        e.now += 5_000
        val second = tape.flow()
        assertEquals(listOf("aggTrades", "depth"), e.urls.map { it.substringBefore('?').substringAfterLast('/') })
        assertTrue("fromId=" in e.urls.first())
        assertEquals(first.trades + 20, second.trades)
        assertEquals(first.footprint.bars.map { it.startMs to it.delta }, second.footprint.bars.map { it.startMs to it.delta })

        // One bar later the finished one joins, and the bars before it stay as they were.
        e.now += 5 * minute
        val third = tape.flow()
        assertEquals(second.footprint.bars.size + 1, third.footprint.bars.size)
        assertEquals(second.footprint.bars.map { it.startMs to it.delta }, third.footprint.bars.dropLast(1).map { it.startMs to it.delta })
        assertEquals(second.footprint.settings.rowTicks, third.footprint.settings.rowTicks)
    }

    @Test
    fun `after a long pause the tape starts again without a hole`() {
        val e = Exchange(everyMs = 250)
        val tape = tape(e)
        tape.flow()
        e.now += 300 * minute
        val flow = tape.flow()
        assertEquals(0, flow.footprint.sequenceGapCount)
        assertEquals(16, flow.footprint.bars.size)
        assertEquals(flow.footprint.bars.map { it.startMs }, (0 until 16).map { flow.footprint.bars.first().startMs + it * 5 * minute })
    }

    @Test
    fun `the number of trades and books stays bounded`() {
        val e = Exchange(everyMs = 100)
        val tape = tape(e)
        var flow = tape.flow()
        repeat(70) { e.now += 60_000; flow = tape.flow() }
        assertTrue("${flow.trades}", flow.trades <= TradeTape.MAX_TRADES)
        assertEquals(TradeTape.MAX_BOOKS, flow.heatmap.frames.size)
        assertEquals(0, flow.footprint.sequenceGapCount)
        // Whole bars only: 5 minutes with ten trades a second.
        assertTrue(flow.footprint.bars.all { it.tradeCount == 3_000 })
    }

    @Test
    fun `the book of now is shown with its spread and compared with the ones before`() {
        val e = Exchange(everyMs = 250)
        val tape = tape(e)
        val dom = tape.flow().dom
        assertTrue(dom.reason.orEmpty(), dom.available)
        assertEquals(0, BigDecimal("0.02").compareTo(dom.spread))
        assertEquals("100.10", dom.bestBid!!.toPlainString())
        e.now += 5_000
        e.bookSize = 5.0
        val change = tape.flow().heatmap.changes.single()
        assertEquals(AggressorSide.BUY, change.side)
        assertEquals(0, BigDecimal(2).compareTo(change.delta))
    }

    @Test
    fun `rows join price steps only when a bar has too many prices`() {
        val e = Exchange(everyMs = 250)
        val one = tape(e).flow().footprint
        // 40 prices in every bar: two price steps in one row.
        assertEquals(2, one.settings.rowTicks)
        assertTrue(one.bars.all { b -> b.levels.size == 20 && b.levels.all { it.price.remainder(BigDecimal("0.02")).signum() == 0 } })
        assertEquals("100.39", one.bars.last().high!!.toPlainString())
        assertEquals("100", one.bars.last().low!!.stripTrailingZeros().toPlainString())
    }

    @Test
    fun `a refused or unreadable answer gives a reason and the next step goes on`() {
        val e = Exchange(everyMs = 250)
        val tape = tape(e)
        e.answer = { if ("aggTrades" in it.url) respond(200, """[{"a":1,"p":"x","q":"1","T":1,"m":true}]""") else null }
        assertTrue(tape.step() is ProviderResult.Failure)
        e.answer = { if ("aggTrades" in it.url) respond(429, "") else null }
        assertEquals(BinanceSpotProvider.RATE_LIMITED, (tape.step() as ProviderResult.Failure).code)
        e.answer = { if ("aggTrades" in it.url) respond(200, "[]") else null }
        assertEquals("NO_TRADES", (tape.step() as ProviderResult.Failure).code)
        e.answer = { null }
        assertEquals(16, tape.flow().footprint.bars.size)

        // The connection breaks between two pages: the pages that came stay and the rest follows.
        val broken = tape(e)
        var pages = 0
        e.answer = { if ("aggTrades" in it.url && pages++ == 6) respond(503, "") else null }
        assertTrue(broken.step() is ProviderResult.Failure)
        e.answer = { null }
        val flow = broken.flow()
        assertEquals(0, flow.footprint.sequenceGapCount)
        assertEquals(16, flow.footprint.bars.size)
    }

    @Test
    fun `the seller took the price when the buyer was waiting`() {
        val e = Exchange(everyMs = 250)
        val provider = BinanceSpotProvider(e, { e.now })
        val trades = (provider.trades(btc, fromId = 3) as ProviderResult.Success).value
        assertEquals(AggressorSide.SELL, trades[0].aggressorSide)
        assertEquals(AggressorSide.BUY, trades[1].aggressorSide)
        assertFalse(trades[0].estimatedSide)
        assertEquals("100.03", trades[0].price.toPlainString())
        assertNull(trades.zipWithNext().firstOrNull { (a, b) -> b.sequence != a.sequence!! + 1 })
        val name = btc.copy(id = InstrumentId("BTC/USDT"))
        assertEquals("INVALID_SYMBOL", (provider.trades(name) as ProviderResult.Failure).code)
        assertEquals("INVALID_SYMBOL", (provider.book(name) as ProviderResult.Failure).code)
    }

    @Test
    fun `the volume at every price is exact`() {
        val e = Exchange(everyMs = 250)
        val flow = tape(e).flow()
        val numbers = (e.newest() downTo 0L).takeWhile { e.time(it) >= flow.sinceMs }
        assertEquals(numbers.size, flow.trades)
        assertEquals(0, numbers.fold(BigDecimal.ZERO) { a, n -> a.add(e.size(n)) }.compareTo(flow.profile.totalVolume))
        assertFalse(flow.profile.approximation)
        // Counted here a second time, row by row.
        for (row in flow.profile.buckets) {
            val inside = numbers.filter { e.price(it) >= row.priceLow && e.price(it) < row.priceHigh }
            assertEquals("${row.priceLow}", 0, inside.fold(BigDecimal.ZERO) { a, n -> a.add(e.size(n)) }.compareTo(row.volume))
            assertEquals("${row.priceLow}", 0, inside.filter(e::buyer).fold(BigDecimal.ZERO) { a, n -> a.add(e.size(n)) }.compareTo(row.buyVolume))
        }
        val most = flow.profile.buckets.maxBy { it.volume }
        assertTrue(flow.profile.poc!! > most.priceLow && flow.profile.poc!! < most.priceHigh)
    }

    @Test
    fun `the tools of Master AI read the trades and the book of the market on the chart only`() {
        val e = Exchange(everyMs = 250)
        val backend = P23ToolBackend()
        val facade = P23Facade(filesDir = null, nowMs = { e.now }, toolBackend = backend)
        fun ask(tool: String, symbol: String = "BTCUSDT") = (facade.invokeTool(AgentToolCall(tool, if (tool == "InspectOrderFlow") "chart_intelligence_analyst" else "data_quality_analyst", mapOf("symbol" to symbol)),
            ToolExecutionContext(setOf(ToolPermission.MARKET_DATA_READ), nowMs = e.now, dataSources = setOf("historical"))) as ToolResult.Success).output
        fun state(tool: String) = facade.toolCapabilities().single { it.name == tool }.state
        for (tool in listOf("InspectSpread", "GetOrderBook")) { assertEquals("NOT_CONFIGURED", ask(tool)["status"]); assertEquals(ToolCapabilityState.NOT_CONFIGURED, state(tool)) }
        assertEquals("NO_TRADES", ask("InspectOrderFlow")["status"])

        val tape = tape(e)
        backend.tradeFlow = { tape.step() }
        backend.orderBook = { BinanceSpotProvider(e, { e.now }).depth(btc) }
        assertEquals(listOf("100.10", "100.12", "0.02"), ask("InspectSpread").let { listOf(it["bid"], it["ask"], it["spread"]) })
        assertEquals("100.10: 3; 100.09: 1", ask("GetOrderBook")["bids"])
        val flow = ask("InspectOrderFlow")
        assertEquals("OK", flow["status"])
        assertEquals(flow.getValue("bought").toBigDecimal().subtract(flow.getValue("sold").toBigDecimal()), flow.getValue("delta").toBigDecimal())
        assertTrue(flow.getValue("note"), "no more often than chance" in flow.getValue("note"))
        assertEquals(ToolCapabilityState.AVAILABLE, state("InspectOrderFlow"))
        assertEquals("NO_TRADES", ask("InspectOrderFlow", "ETHUSDT")["status"])
        assertEquals("NOT_CONFIGURED", ask("InspectSpread", "ETHUSDT")["status"])
        e.answer = { respond(451, "") }
        assertTrue(ask("InspectSpread").getValue("detail").contains("does not offer"))
    }

    @Test
    fun `Master AI says what the trades show and promises nothing`() {
        val e = Exchange(everyMs = 250)
        val flow = tape(e).step()
        val candles = (0 until 80).map { i -> Candle(e.zero + i * 5 * minute, 100.0, 101.0 + i % 5, 99.0, 100.5, 10.0) }
        val study = QxSnapshotStudy.inspect(QxAnalysisRequest("flow-test", "BTCUSDT", Timeframe.M5, e.zero + 400 * minute, QxSource("fixture", "test", QxSourceKind.EXCHANGE_CLOSED_BARS, "test"), candles, extendedMarketEvidence = true))
        val english = ChatAnswers(ChatLanguage.ENGLISH).chart(study, ChartTopic.FLOW, flow = flow)
        listOf("last 80 minutes buyers took", "BTC", "big buys", "The spread is 0.02", "not what comes", "no more often than chance").forEach { assertTrue("$it: ${english.text}", it in english.text) }
        assertTrue(english.evidence.any { it.ref.startsWith("trades-BTCUSDT") } && english.evidence.any { "bid 100.10, ask 100.12" in it.text })
        val kurdish = ChatAnswers(ChatLanguage.KURDISH).chart(study, ChartTopic.FLOW, flow = flow).text
        assertFalse(kurdish, Regex("\\b(the|is|bar|buyers)\\b").containsMatchIn(kurdish))
        val off = ChatAnswers(ChatLanguage.ENGLISH).chart(study, ChartTopic.FLOW, flow = ProviderResult.Failure("X", "The chart shows a past.")).text
        assertTrue(off, "cannot tell delta" in off && "The chart shows a past." in off)
    }
}
