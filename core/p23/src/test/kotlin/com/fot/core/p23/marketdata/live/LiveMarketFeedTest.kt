package com.fot.core.p23.marketdata.live

import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.MarketConnectionState
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.AssetClass
import com.fot.core.model.DataFreshness
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FeedRateLimiter
import com.fot.core.p23.marketdata.fetch.FetchRequest
import com.fot.core.p23.marketdata.fetch.FetchResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LiveMarketFeedTest {
    @get:Rule val tmp = TemporaryFolder()

    private val minute = 60_000L
    private val btc = Instrument(InstrumentId("BTCUSDT"), "BTCUSDT", "BTC/USDT, Binance spot", AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false)
    private val eth = btc.copy(id = InstrumentId("ETHUSDT"), symbol = "ETHUSDT")
    private val m1 = LiveSeriesId(btc, Timeframe.M1)
    private val h1 = LiveSeriesId(btc, Timeframe.H1)

    @Test
    fun theListOfTheExchangeBeginsWithTheMostTradedPairs() {
        fun ask(status: Int, body: String) = BinanceSpotProvider({ r ->
            assertEquals("https://data-api.binance.vision/api/v3/ticker/24hr?type=MINI&symbolStatus=TRADING", r.url)
            FetchResponse(status, null, null, null, ByteArrayInputStream(body.toByteArray()))
        }).markets()
        fun row(symbol: String, count: Int) = """{"symbol":"$symbol","openPrice":"1","quoteVolume":"5","count":$count}"""
        val got = ask(200, "[${row("AUSDT", 5)},${row("NEWUSDT", 0)},${row("BTCUSDT", 90)},${row("币安", 80)},${row("AAUSDT", 5)}]") as ProviderResult.Success
        assertEquals("a pair without a trade and a name that no later request can use are left out", listOf("BTCUSDT", "AAUSDT", "AUSDT"), got.value.map { it.symbol })
        assertTrue(ask(200, """[{"symbol":"BTCUSDT"}]""") is ProviderResult.Failure)
        assertEquals(BinanceSpotProvider.RATE_LIMITED, (ask(429, "") as ProviderResult.Failure).code)
    }

    /** Answers like the documented API. The price of a bar follows from its time, so every bar can be checked. */
    private inner class Exchange : DownloadTransport {
        /** Exchange time; the phone clock is [phoneAheadMs] ahead of it. */
        @Volatile var now = 1_797_292_800_000L + 10 * minute + 30_000L
        @Volatile var phoneAheadMs = 0L
        @Volatile var answer: ((FetchRequest) -> FetchResponse?) = { null }
        /** Minutes the exchange has no bar for. */
        val absent = HashSet<Long>()
        /** The exchange has no bar before this time. */
        var listedMs = Long.MIN_VALUE
        /** Bars whose trade details contradict them. */
        val contradicting = HashSet<Long>()
        val urls = ArrayList<String>()

        fun phone() = now + phoneAheadMs
        fun price(open: Long) = 100.0 + (open / minute) % 1_000

        override fun execute(request: FetchRequest): FetchResponse {
            synchronized(urls) { urls += request.url }
            answer(request)?.let { return it }
            val query = request.url.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            return when (request.url.substringBefore('?').substringAfterLast('/')) {
                "time" -> respond(200, """{"serverTime":$now}""")
                "klines" -> respond(200, klines(query))
                "exchangeInfo" -> respond(200, INFO.replace("SYM", query.getValue("symbol")))
                else -> respond(404, "")
            }
        }

        private fun klines(query: Map<String, String>): String {
            val bar = mapOf("1m" to 1L, "1h" to 60L).getValue(query.getValue("interval")) * minute
            val limit = query.getValue("limit").toInt()
            val running = now / bar * bar
            val since = query["startTime"]?.toLong()
            val end = query["endTime"]?.toLong()?.let { Math.floorDiv(it, bar) * bar } ?: running
            val opens = if (since == null) (limit - 1 downTo 0).map { end - it * bar }.filter { it >= listedMs } else generateSequence((since + bar - 1) / bar * bar) { it + bar }.takeWhile { it <= running }.take(limit).toList()
            return opens.filter { it !in absent }.joinToString(",", "[", "]") { t ->
                // The running bar has another close than the finished one will have.
                val close = if (t == running) price(t) + 0.5 else price(t)
                val (value, bought) = if (t in contradicting) 1.0 to 13.0 else 12.5 * price(t) to 6.0
                """[$t,"${price(t)}","${price(t) + 1}","${price(t) - 1}","$close","12.5",${t + bar - 1},"$value",42,"$bought","600.0","0"]"""
            }
        }
    }

    private val exchange = Exchange()
    private val provider = BinanceSpotProvider(exchange, exchange::phone)
    @Test fun thrownQuoteErrorsInvalidateOnlyTheAffectedSeries() {
        var fail = false
        val source = object : LiveBarSource by provider {
            override fun bars(request: HistoryRequest): ProviderResult<LiveBars> {
                if (fail && request.timeframe == Timeframe.M1) error("private login detail")
                return provider.bars(request)
            }
        }
        val live = LiveMarketFeed(source, exchange::phone)
        val ids = listOf(m1, h1)
        live.step(ids)
        exchange.now += minute
        fail = true
        val updates = live.step(ids).updates.associateBy { it.id }
        val lost = updates.getValue(m1)
        assertFalse(lost.problem!!.contains("private"))
        assertNull(lost.forming)
        assertNull(lost.lastPrice)
        assertFalse(lost.snapshot.quality!!.liveLabelAllowed)
        assertNull(updates.getValue(h1).problem)
        fail = false
        exchange.now += minute
        assertNull(live.step(ids).updates.first { it.id == m1 }.problem)
    }

    @Test fun clockExceptionsWaitBeforeRetrying() {
        var attempts = 0
        val source = object : LiveBarSource by provider {
            override fun syncClock(): ProviderResult<Long> {
                if (++attempts == 1) error("offline")
                return provider.syncClock()
            }
        }
        val live = LiveMarketFeed(source, exchange::phone)
        val lost = live.step(listOf(m1))
        assertEquals(MarketConnectionState.RECONNECTING, lost.updates.single().snapshot.connectionState)
        assertTrue(live.step(listOf(m1)).updates.isEmpty())
        assertEquals(1, attempts)
        exchange.now = lost.nextAtMs!!
        assertNull(live.step(listOf(m1)).updates.single().problem)
        assertEquals(2, attempts)
    }

    private val feed = LiveMarketFeed(provider, exchange::phone, FeedRateLimiter(100, 1_000L), historyBars = 50)

    private fun respond(status: Int, body: String, retryAfter: String? = null) =
        FetchResponse(status, null, null, null, ByteArrayInputStream(body.toByteArray()), retryAfter = retryAfter)

    private fun step(vararg ids: LiveSeriesId = arrayOf(m1)) = feed.step(ids.toList())
    private fun requests(name: String) = exchange.urls.filter { "/$name" in it }

    @Test
    fun `only finished bars become history and the running price stays apart`() {
        val state = step().updates.single()
        val bars = state.snapshot.candles
        val running = exchange.now / minute * minute
        assertEquals(49, bars.size)
        assertEquals(running - minute, bars.last().openTimeEpochMs)
        assertTrue(bars.all { it.close == exchange.price(it.openTimeEpochMs) })
        assertEquals(exchange.price(running) + 0.5, state.lastPrice!!, 0.0)
        assertFalse(state.snapshot.isSynthetic)
        assertEquals("LIVE", state.snapshot.statusBadge)
        assertTrue(state.snapshot.quality!!.issues.toString(), state.snapshot.quality!!.issues.isEmpty())
        assertNull(state.problem)
    }

    @Test
    fun `bars carry the traded value and the buy volume unless they contradict the bar`() {
        val bad = exchange.now / minute * minute - 3 * minute
        exchange.contradicting += bad
        val bars = step().updates.single().snapshot.candles
        assertTrue(bars.any { it.openTimeEpochMs == bad })
        for (b in bars) if (b.openTimeEpochMs == bad) {
            assertNull(b.tradedValue)
            assertNull(b.boughtVolume)
            assertEquals(12.5, b.volume, 0.0)
        } else {
            assertEquals(12.5 * exchange.price(b.openTimeEpochMs), b.tradedValue!!, 0.0)
            assertEquals(-0.5, b.volumeDelta!!, 0.0)
        }
    }

    @Test
    fun `a phone clock that is wrong does not turn the running bar into a finished one`() {
        exchange.phoneAheadMs = 3 * 60 * minute
        val state = step().updates.single()
        assertEquals(exchange.now / minute * minute - minute, state.snapshot.candles.last().openTimeEpochMs)
        assertEquals(-3 * 60 * minute, feed.clockOffsetMs)
        assertEquals("LIVE", state.snapshot.statusBadge)
    }

    @Test
    fun `the next request comes right after the bar ends and asks for that bar only`() {
        val first = step()
        val end = (exchange.now / minute + 1) * minute
        assertEquals(end + 2_000L, first.nextAtMs)
        exchange.now = end - 1
        assertTrue(step().updates.isEmpty())
        exchange.now = end + 2_000L
        val second = step().updates.single()
        assertEquals(50, second.snapshot.candles.size)
        assertEquals(end - minute, second.snapshot.candles.last().openTimeEpochMs)
        assertTrue("startTime=${end - minute}" in requests("klines").last())
        assertEquals(0, second.snapshot.quality!!.duplicatesIgnored)
    }

    @Test
    fun `a feed stays live while the bar that just ended settles`() {
        val end = (exchange.now / minute + 1) * minute
        exchange.now = end + 500
        val settling = step().updates.single()
        assertEquals("the bar that just ended is not handed on yet", end - 2 * minute, settling.snapshot.candles.last().openTimeEpochMs)
        assertEquals("LIVE", settling.snapshot.statusBadge)
        assertTrue(settling.snapshot.isLive)
        exchange.now = end + 2_000L
        val settled = step().updates.single()
        assertEquals(end - minute, settled.snapshot.candles.last().openTimeEpochMs)
        assertEquals("LIVE", settled.snapshot.statusBadge)
    }

    @Test
    fun `a bar that is still missing after it settled makes the feed delayed`() {
        val end = (exchange.now / minute + 1) * minute
        exchange.absent += end - minute
        exchange.now = end + 2_001L
        val state = step().updates.single()
        assertEquals(end - 2 * minute, state.snapshot.candles.last().openTimeEpochMs)
        assertEquals("LICENSED FEED · DELAYED", state.snapshot.statusBadge)
    }

    @Test
    fun `between long bars the feed still checks once a minute that the exchange answers`() {
        val first = step(h1)
        assertEquals(exchange.now + LiveMarketFeed.HEARTBEAT_MS, first.nextAtMs)
        exchange.now += LiveMarketFeed.HEARTBEAT_MS
        val again = step(h1).updates.single()
        assertEquals(first.updates.single().snapshot.candles, again.snapshot.candles)
        assertEquals("LIVE", again.snapshot.statusBadge)
    }

    @Test
    fun `the series that the owner looks at is asked for more often and has its running bar`() {
        exchange.listedMs = exchange.now - 30 * 60 * minute
        step(h1)
        feed.near = setOf(h1)
        step(h1) // there are no older bars
        exchange.now += LiveMarketFeed.NEAR_MS
        val got = step(h1)
        val state = got.updates.single()
        assertEquals(exchange.now + LiveMarketFeed.NEAR_MS, got.nextAtMs)
        assertEquals("the running bar follows the finished ones", state.snapshot.candles.last().openTimeEpochMs + 60 * minute, state.forming!!.openTimeEpochMs)
        assertTrue(state.snapshot.candles.none { it.openTimeEpochMs == state.forming!!.openTimeEpochMs })
        feed.near = emptySet()
        exchange.now += LiveMarketFeed.NEAR_MS
        assertEquals(exchange.now + LiveMarketFeed.HEARTBEAT_MS, step(h1).nextAtMs)
        // A failure takes the running bar away, and looking at the chart does not shorten the pause after it.
        exchange.answer = { throw IOException("offline") }
        exchange.now += LiveMarketFeed.HEARTBEAT_MS
        val lost = step(h1)
        assertNull(lost.updates.single().forming)
        exchange.answer = { null }
        feed.near = setOf(h1)
        assertTrue(step(h1).updates.isEmpty())
    }

    @Test
    fun `the chart gets older bars after the newest ones, and never the same twice`() {
        val deep = LiveMarketFeed(provider, exchange::phone, FeedRateLimiter(100, 1_000L), historyBars = 50, deepBars = 1_200)
        fun next() = deep.step(listOf(m1))
        deep.near = setOf(m1)
        val first = next()
        val newest = first.updates.single().snapshot.candles
        assertEquals(49, newest.size)
        assertEquals("the older ones follow at once", exchange.now, first.nextAtMs)
        next()
        val whole = next().updates.single()
        assertEquals("LIVE", whole.snapshot.statusBadge)
        val bars = whole.snapshot.candles
        assertTrue("${bars.size}", bars.size >= 1_200)
        assertEquals(newest, bars.takeLast(49))
        assertTrue("no hole and no bar twice", bars.zipWithNext().all { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs == minute })
        assertEquals(0, whole.snapshot.quality!!.duplicatesIgnored)
        val asked = requests("klines").size
        exchange.now += LiveMarketFeed.NEAR_MS
        next()
        assertEquals("it has enough and asks for the newest bar only", asked + 1, requests("klines").size)
        assertTrue("startTime=" in requests("klines").last())
        // Nobody looks at the other one, so it keeps what it needs for its price.
        step(h1); step(h1)
        assertTrue(requests("klines").takeLast(1).none { "endTime" in it })
    }

    @Test
    fun `older bars that cannot be loaded do not stop the newest ones`() {
        val deep = LiveMarketFeed(provider, exchange::phone, FeedRateLimiter(100, 1_000L), historyBars = 50)
        deep.near = setOf(m1)
        deep.step(listOf(m1))
        exchange.answer = { if ("endTime" in it.url) throw IOException("offline") else null }
        repeat(30) {
            val state = deep.step(listOf(m1)).updates.single()
            assertEquals("LIVE", state.snapshot.statusBadge)
            assertNull(state.problem)
            assertTrue(state.snapshot.candles.size < 100)
            exchange.now += LiveMarketFeed.NEAR_MS
        }
        assertEquals("it does not ask forever", 3, requests("klines").count { "endTime" in it })
        assertTrue("the price came in between", requests("klines").count { "startTime" in it } > 20)
    }

    @Test
    fun `a bar the exchange writes late is asked for again`() {
        step()
        val end = (exchange.now / minute + 1) * minute
        exchange.absent += end - minute
        exchange.now = end + 2_000L
        val late = step()
        assertEquals(exchange.now + 5_000L, late.nextAtMs)
        exchange.absent.clear()
        exchange.now += 5_000L
        assertEquals(end - minute, step().updates.single().snapshot.candles.last().openTimeEpochMs)
    }

    @Test
    fun `a lost connection takes the live label away and the missing bars come back`() {
        val before = step().updates.single().snapshot.candles
        exchange.answer = { throw IOException("offline") }
        exchange.now += minute
        val lost = step()
        val state = lost.updates.single()
        assertEquals(MarketConnectionState.RECONNECTING, state.snapshot.connectionState)
        assertEquals(before, state.snapshot.candles)
        assertFalse(state.snapshot.quality!!.liveLabelAllowed)
        assertTrue(state.problem!!, "internet" in state.problem!!)
        assertEquals(exchange.now + 1_000L, lost.nextAtMs)
        exchange.now += 1_000L
        assertEquals("the pause grows", exchange.now + 2_000L, step().nextAtMs)

        exchange.now += 10 * minute
        assertEquals(DataFreshness.STALE, step().updates.single().snapshot.quality!!.freshness)

        exchange.answer = { null }
        exchange.now += minute
        val back = step().updates.single()
        assertEquals("LIVE", back.snapshot.statusBadge)
        assertEquals(before, back.snapshot.candles.take(before.size))
        assertTrue(back.snapshot.candles.zipWithNext().all { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs == minute })
        assertEquals(exchange.now / minute * minute - minute, back.snapshot.candles.last().openTimeEpochMs)
    }

    @Test
    fun `after a very long interruption the series starts again without a hole`() {
        step()
        feed.disconnect()
        exchange.now += 3_000 * minute
        val bars = step().updates.single().snapshot.candles
        assertEquals(49, bars.size)
        assertTrue(bars.zipWithNext().all { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs == minute })
    }

    @Test
    fun `a pause the exchange asks for holds back every series`() {
        exchange.answer = { r -> if ("klines" in r.url) respond(429, "", retryAfter = "30") else null }
        val blocked = step(m1, h1)
        assertEquals(1, requests("klines").size)
        assertEquals(exchange.now + 30_000L, blocked.nextAtMs)
        exchange.now += 29_000L
        step(m1, h1)
        assertEquals(1, requests("klines").size)
        exchange.answer = { null }
        exchange.now += 1_000L
        assertEquals(2, step(m1, h1).updates.size)
    }

    @Test
    fun `a ban without a stated length waits the shortest documented one`() {
        exchange.answer = { r -> if ("klines" in r.url) respond(418, "") else null }
        assertEquals(exchange.now + 120_000L, step().nextAtMs)
    }

    @Test
    fun `a refusal for the location ends the feed`() {
        exchange.answer = { respond(451, "") }
        val refused = step(m1, h1)
        assertNull(refused.nextAtMs)
        assertEquals(1, exchange.urls.size)
        assertTrue(refused.updates.all { it.snapshot.connectionState == MarketConnectionState.ERROR && it.snapshot.candles.isEmpty() })
        assertNull(step(m1, h1).nextAtMs)
        assertEquals("no request is made again", 1, exchange.urls.size)
    }

    @Test
    fun `an unknown symbol fails alone`() {
        exchange.answer = { r -> if ("symbol=ETHUSDT" in r.url) respond(400, """{"code":-1121,"msg":"Invalid symbol."}""") else null }
        val states = step(LiveSeriesId(eth, Timeframe.M1), m1).updates.associateBy { it.id.instrument.symbol }
        assertEquals(MarketConnectionState.ERROR, states.getValue("ETHUSDT").snapshot.connectionState)
        assertEquals("LIVE", states.getValue("BTCUSDT").snapshot.statusBadge)
        exchange.now += minute
        step(LiveSeriesId(eth, Timeframe.M1), m1)
        assertEquals(1, requests("klines").count { "ETHUSDT" in it })
    }

    @Test
    fun `answers that are not candles are refused`() {
        val request = HistoryRequest(btc, Timeframe.M1, 10)
        provider.syncClock()
        val row = """[1797292800000,"1","2","0.5","1","5",1797292859999,"5",1,"1","1","0"]"""
        listOf("", "{}", "[[1,2]]", "[$row,$row]", "[" + row.replace("\"2\"", "\"NaN\"") + "]").forEach { body ->
            exchange.answer = { respond(200, body) }
            assertEquals(body, "UNREADABLE_ANSWER", (provider.bars(request) as ProviderResult.Failure).code)
        }
        exchange.answer = { respond(200, " ".repeat(1024 * 1024 + 1)) }
        assertEquals("UNREADABLE_ANSWER", (provider.bars(request) as ProviderResult.Failure).code)
    }

    @Test
    fun `a symbol is checked with the exchange before it is used`() {
        val found = (provider.lookup("BTCUSDT") as ProviderResult.Success).value
        assertEquals(btc, found)
        val asked = exchange.urls.size
        listOf("btcusdt", "BTC/USDT", "", "BTCUSDT&limit=1", "A").forEach { assertEquals("INVALID_SYMBOL", (provider.lookup(it) as ProviderResult.Failure).code) }
        assertEquals("nothing is sent for a malformed symbol", asked, exchange.urls.size)
        exchange.answer = { respond(200, INFO.replace("SYM", "BTCUSDT").replace("TRADING", "HALT")) }
        assertEquals("NOT_TRADING", (provider.lookup("BTCUSDT") as ProviderResult.Failure).code)
    }

    @Test
    fun `a series nobody follows and a stopped feed lose the live label`() {
        step(m1, h1)
        val dropped = step(m1).updates.single()
        assertEquals(h1, dropped.id)
        assertEquals(MarketConnectionState.DISCONNECTED, dropped.snapshot.connectionState)
        val off = feed.disconnect().single()
        assertEquals("LICENSED FEED", off.snapshot.statusBadge)
        assertEquals(49, off.snapshot.candles.size)
    }

    @Test
    fun `the request rate is kept`() {
        val slow = LiveMarketFeed(provider, exchange::phone, FeedRateLimiter(1, 1_000L), historyBars = 50)
        val first = slow.step(listOf(m1, h1))
        assertEquals(listOf(m1), first.updates.map { it.id })
        assertEquals(exchange.now + 1_000L, first.nextAtMs)
        exchange.now += 1_000L
        assertEquals(listOf(h1), slow.step(listOf(m1, h1)).updates.map { it.id })
    }

    @Test
    fun `the runner follows changes at once, stops, and starts again on one thread`() {
        val states = ConcurrentHashMap<LiveSeriesId, LiveSeriesState>()
        val threads = ConcurrentHashMap.newKeySet<String>()
        var latch = CountDownLatch(1)
        val runner = LiveFeedRunner(feed, exchange::phone) { updates ->
            threads += Thread.currentThread().name + Thread.currentThread().id
            updates.forEach { states[it.id] = it }
            latch.countDown()
        }
        fun await(action: () -> Unit) {
            latch = CountDownLatch(1)
            action()
            assertTrue(latch.await(10, TimeUnit.SECONDS))
        }
        runner.start()
        await { runner.watch(setOf(m1)) }
        assertEquals("LIVE", states.getValue(m1).snapshot.statusBadge)
        await { runner.watch(setOf(m1, h1)) }
        assertEquals("LIVE", states.getValue(h1).snapshot.statusBadge)
        await { runner.stop() }
        assertEquals(MarketConnectionState.DISCONNECTED, states.getValue(m1).snapshot.connectionState)
        await { runner.start() }
        assertEquals("LIVE", states.getValue(m1).snapshot.statusBadge)
        runner.stop()
        assertTrue(threads.toString(), threads.size <= 2)
    }

    @Test
    fun `the choices survive a restart and a damaged file leaves live data off`() {
        val file = File(tmp.root, LiveFeedStore.FILE_NAME)
        assertFalse(LiveFeedStore(file).load().active)
        val chosen = LiveFeedSettings(termsAccepted = true, enabled = true, instruments = listOf(btc))
        assertTrue(LiveFeedStore(file).save(chosen))
        assertEquals(chosen, LiveFeedStore(file).load())
        assertFalse(chosen.copy(termsAccepted = false).active)
        file.writeText("{")
        assertEquals(LiveFeedSettings(), LiveFeedStore(file).load())
    }

    private companion object {
        const val INFO = """{"symbols":[{"symbol":"SYM","status":"TRADING","baseAsset":"BTC","quoteAsset":"USDT","filters":[{"filterType":"PRICE_FILTER","minPrice":"0.01000000","maxPrice":"1000000.00000000","tickSize":"0.01000000"},{"filterType":"LOT_SIZE","stepSize":"0.00001000"}]}]}"""
    }
}
