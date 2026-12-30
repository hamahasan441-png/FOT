package com.fot.core.p23.marketdata.live

import com.fot.core.marketdata.DataSourceKind
import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.MarketConnectionState
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FeedRateLimiter
import com.fot.core.p23.marketdata.fetch.FetchRequest
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress

class JForexBridgeSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val hour = 3_600_000L
    private val code = "abcdefghijklmnopqrstuvwxyz234567"
    private val eur = Instrument(InstrumentId("DUKASCOPY:EURUSD"), "DUKASCOPY:EURUSD", "EUR/USD, Dukascopy", AssetClass.FX, "USD", 5, 0.00001, demoOnly = false)
    private val h1 = LiveSeriesId(eur, Timeframe.H1)

    /** Answers like the bridge. The market is closed at weekends, and the bridge then has no bar. */
    private inner class Bridge : DownloadTransport {
        // Wednesday 2026-12-16 09:30 UTC.
        @Volatile var now = 1_797_413_400_000L
        @Volatile var answer: ((FetchRequest) -> FetchResponse?) = { null }
        val requests = ArrayList<FetchRequest>()

        override fun execute(request: FetchRequest): FetchResponse {
            requests += request
            answer(request)?.let { return it }
            val query = request.url.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            return when (request.url.substringBefore('?')) {
                "http://127.0.0.1:47615/v1/status" -> respond(200, """{"version":1,"state":"CONNECTED","account":"DEMO","serverTime":$now}""")
                "http://127.0.0.1:47615/v1/instrument" -> respond(200, """{"symbol":"${query["symbol"]}","name":"EUR/USD","type":"FOREX","base":"EUR","quote":"USD","precision":5}""")
                "http://127.0.0.1:47615/v1/bars" -> respond(200, bars(query))
                else -> respond(404, """{"code":"UNKNOWN_PATH","message":"No."}""")
            }
        }

        private fun bars(query: Map<String, String>): String {
            val bar = query.getValue("minutes").toLong() * 60_000L
            val limit = query.getValue("limit").toInt()
            val until = minOf(now, query["until"]?.toLong() ?: Long.MAX_VALUE)
            val running = until / bar * bar
            val since = query["since"]?.toLong()
            val all = if (since == null) generateSequence(running) { it - bar } else generateSequence((since + bar - 1) / bar * bar) { it + bar }.takeWhile { it <= running }
            val opens = all.filter { !MarketSessions.isFxWeekendClosure(it) }.take(limit).toList().sorted()
            fun row(t: Long) = "[$t,1.1,1.2,1.0,1.15,20.5]"
            val open = opens.lastOrNull()?.takeIf { it == running && query["until"] == null }
            return """{"serverTime":$now,"closed":${opens.filter { it + bar <= until }.joinToString(",", "[", "]", transform = ::row)},"open":${open?.let(::row)},"bid":1.15001,"ask":1.15004,"quoteTime":$now}"""
        }
    }

    private val bridge = Bridge()
    private var known: String? = code
    private val source = JForexBridgeSource(bridge, { bridge.now + 7_000L }) { known }
    private val feed = LiveMarketFeed(source, { bridge.now + 7_000L }, FeedRateLimiter(100, 1_000L), historyBars = 100)

    private fun respond(status: Int, body: String) = FetchResponse(status, null, null, null, body.byteInputStream())
    private fun <T> ProviderResult<T>.ok(): T = (this as ProviderResult.Success).value
    private fun ProviderResult<*>.failed() = this as ProviderResult.Failure

    @Test
    fun `finished bars over a weekend are live and nothing is called missing`() {
        val state = feed.step(listOf(h1)).updates.single()
        val snapshot = state.snapshot
        assertEquals("LIVE", snapshot.statusBadge)
        assertEquals(DataSourceKind.LIVE_LICENSED, snapshot.feedIdentity.sourceKind)
        assertEquals(VolumeSemantics.QUOTED, snapshot.volumeSemantics)
        assertEquals(99, snapshot.candles.size)
        assertTrue("the test has a weekend in it", snapshot.candles.zipWithNext().any { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs > 40 * hour })
        assertEquals(emptyList<String>(), snapshot.quality!!.issues)
        assertEquals(bridge.now / hour * hour - hour, snapshot.candles.last().openTimeEpochMs)
        assertEquals(1.15, state.lastPrice!!, 0.0)
        assertEquals(1.15001 to 1.15004, state.bid!! to state.ask!!)
        assertEquals(-7_000L, source.clockOffsetMs)
        assertTrue(bridge.requests.all { it.headers["Authorization"] == "Bearer $code" })
    }

    @Test
    fun `a bridge that stops is said, the bars stay and the offer goes`() {
        feed.step(listOf(h1))
        bridge.now += hour
        bridge.answer = { throw IOException("refused") }
        val state = feed.step(listOf(h1)).updates.single()
        assertTrue(state.problem!!, "Start it in Termux" in state.problem!!)
        assertFalse(state.snapshot.statusBadge == "LIVE")
        assertTrue(state.snapshot.candles.isNotEmpty())
        assertNull(state.bid)
    }

    @Test
    fun `after a wrong code the right one works without a new start`() {
        bridge.answer = { respond(401, """{"code":"WRONG_CODE","message":"The pairing code is wrong."}""") }
        assertEquals("The pairing code is wrong.", feed.step(listOf(h1)).updates.single().problem)
        bridge.answer = { null }
        bridge.now += 10 * 60_000L
        assertNull(feed.step(listOf(h1)).updates.single().problem)
    }

    @Test
    fun `without a good code nothing is asked`() {
        listOf(null, "", "short", "$code\nX: y").forEach { known = it; assertEquals("NOT_PAIRED", source.status().failed().code) }
        assertTrue(bridge.requests.isEmpty())
    }

    @Test
    fun `the status names the kind of the account`() {
        assertEquals(BridgeStatus("CONNECTED", demo = true), source.status().ok())
        bridge.answer = { respond(200, """{"state":"CONNECTING","account":"LIVE","serverTime":1}""") }
        assertEquals(BridgeStatus("CONNECTING", demo = false), source.status().ok())
    }

    @Test
    fun `an instrument keeps its price step and its source`() {
        val found = source.lookup("EURUSD").ok()
        assertEquals(eur, found)
        assertEquals(JForexBridgeSource.IDENTITY, LiveSources.identity(found))
        assertEquals(BinanceSpotProvider.IDENTITY, LiveSources.identity(eur.copy(id = InstrumentId("BTCUSDT"))))
        assertEquals(JForexBridgeSource.ASSUMED_FEE_PCT, LiveSources.assumedCosts(found).commissionPct, 0.0)
        assertNull("the amounts of the bank are not known", LiveSources.contract(found).spec.quantityStep)
        val asked = bridge.requests.size
        listOf("EUR/USD", "eurusd", "EURUSD&x=1", "").forEach { assertEquals("INVALID_SYMBOL", source.lookup(it).failed().code) }
        assertEquals(asked, bridge.requests.size)
    }

    @Test
    fun `an answer that contradicts itself is refused`() {
        val t = 1_797_408_000_000L
        fun answer(rows: String) = """{"serverTime":${bridge.now},"closed":[$rows],"open":null}"""
        fun got(rows: String): ProviderResult<LiveBars> { bridge.answer = { respond(200, answer(rows)) }; return source.bars(HistoryRequest(eur, Timeframe.H1, limit = 5)) }
        assertEquals(1, got("[$t,1.1,1.2,1.0,1.15,1]").ok().closed.size)
        listOf(
            "the high is too low" to "[$t,1.1,1.05,1.0,1.15,1]", "no whole hour" to "[${t + 1},1.1,1.2,1.0,1.15,1]", "not finished" to "[${t + hour},1.1,1.2,1.0,1.15,1]",
            "twice the same" to "[$t,1.1,1.2,1.0,1.15,1],[$t,1.1,1.2,1.0,1.15,1]", "too short" to "[$t,1.1]", "no price" to "[$t,0,0,0,0,1]",
        ).forEach { (why, rows) -> assertEquals(why, "UNREADABLE_ANSWER", got(rows).failed().code) }
        bridge.answer = { respond(200, "x".repeat(2 * 1024 * 1024)) }
        assertEquals("UNREADABLE_ANSWER", source.status().failed().code)
    }

    @Test
    fun `bars since a time go over the weekend and stop at the running one`() {
        val from = bridge.now / hour * hour - 7 * 24 * hour
        val bars = source.barsSince(eur, Timeframe.H1, from, 5_000).ok()
        assertEquals(from, bars.first().openTimeEpochMs)
        assertEquals(bridge.now / hour * hour - hour, bars.last().openTimeEpochMs)
        assertEquals(LiveSources.TOO_MANY_BARS, source.barsSince(eur, Timeframe.H1, from, 10).failed().code)
    }

    @Test
    fun `the store keeps both sources and each has its own switch`() {
        val store = LiveFeedStore(tmp.root)
        val btc = eur.copy(id = InstrumentId("BTCUSDT"), symbol = "BTCUSDT", assetClass = AssetClass.CRYPTO)
        val settings = LiveFeedSettings(instruments = listOf(btc, eur), bridge = true, pairingCode = code)
        assertTrue(store.save(settings))
        assertTrue(tmp.root.isDirectory)
        assertEquals(settings, LiveFeedStore(tmp.root.resolve(LiveFeedStore.FILE_NAME)).load())
        assertEquals(settings, store.load())
        assertTrue(settings.activeFor(eur))
        assertFalse(settings.activeFor(btc))
        assertFalse(settings.copy(pairingCode = null).bridgeActive)
        assertFalse(settings.active)
        assertTrue(settings.anyActive)
    }

    @Test
    fun `the transport reaches the bridge on this device and no other address`() {
        listOf("http://127.0.0.1:47616/v1/status", "http://127.0.0.1:476150/", "http://127.0.0.1:47615@example.org/", "http://localhost:47615/v1/status", "https://example.org/")
            .forEach { assertThrows(it, IllegalArgumentException::class.java) { LoopbackTransport().execute(FetchRequest(it, emptyMap())) } }
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 47615), 0)
        server.createContext("/") { x ->
            val body = """{"state":"CONNECTED","account":"${if (x.requestHeaders.getFirst("Authorization") == "Bearer $code") "DEMO" else "?"}","serverTime":1}""".toByteArray()
            x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            assertTrue(JForexBridgeSource(LoopbackTransport()) { code }.status().ok().demo)
        } finally {
            server.stop(0)
        }
    }
}
