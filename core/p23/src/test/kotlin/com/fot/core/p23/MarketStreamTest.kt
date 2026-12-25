package com.fot.core.p23

import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.p23.marketdata.ProviderConnectionState
import com.fot.core.p23.marketdata.events.ConnectionStatus
import com.fot.core.p23.marketdata.events.DepthUpdate
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.marketdata.events.Trade
import com.fot.core.p23.marketdata.live.BinanceStream
import com.fot.core.p23.marketdata.live.SocketEvents
import com.fot.core.p23.marketdata.live.SocketOpener
import com.fot.core.p23.quant.AggressorSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.math.BigDecimal

/** The messages have the form of the examples in `web-socket-streams.md` of the exchange. No network. */
class MarketStreamTest {
    private val market = Instrument(id = InstrumentId("BNBBTC"), symbol = "BNBBTC", displayName = "BNB", assetClass = AssetClass.CRYPTO, quoteCurrency = "BTC", pricePrecision = 4, tickSize = 0.0001, demoOnly = false)
    private var now = 1_672_515_800_000L

    private class Lines : SocketOpener {
        val urls = ArrayList<String>()
        var events: SocketEvents? = null
        var closed = 0
        override fun open(url: String, events: SocketEvents): Closeable { urls += url; this.events = events; return Closeable { closed++ } }
    }

    private val trade = """{"stream":"bnbbtc@aggTrade","data":{"e":"aggTrade","E":1672515782136,"s":"BNBBTC","a":12345,"p":"0.0010","q":"100","f":100,"l":105,"T":1672515782130,"m":true,"M":true}}"""
    private val depth = """{"stream":"bnbbtc@depth@100ms","data":{"e":"depthUpdate","E":1672515782136,"s":"BNBBTC","U":157,"u":160,"b":[["0.0024","10"]],"a":[["0.0026","100"]]}}"""
    private val best = """{"stream":"bnbbtc@bookTicker","data":{"u":400900217,"s":"BNBBTC","b":"0.0024","B":"31.21000000","a":"0.0026","A":"40.66000000"}}"""

    @Test fun `messages of the exchange become canonical events`() {
        val lines = Lines()
        val s = BinanceStream(market, lines, { now })
        assertEquals(0, s.drain().size)
        assertEquals("wss://data-stream.binance.vision/stream?streams=bnbbtc@aggTrade/bnbbtc@bookTicker/bnbbtc@depth@100ms", lines.urls.single())
        lines.events!!.opened()
        listOf(trade, depth, best).forEach(lines.events!!::text)
        val got = s.drain()
        assertEquals(ProviderConnectionState.CONNECTED, (got[0] as ConnectionStatus).state)
        val t = got[1] as Trade
        assertEquals(AggressorSide.SELL, t.taker)
        assertEquals(BigDecimal("0.001"), t.price)
        assertEquals(12_345L, t.head.sequence)
        assertEquals(1_672_515_782_130L, t.head.eventMs)
        assertEquals(now, t.head.receivedMs)
        val d = got[2] as DepthUpdate
        assertEquals(157L, d.firstSequence); assertEquals(160L, d.head.sequence)
        assertEquals(BigDecimal("0.0002"), (got[3] as Quote).spread)
        assertTrue(got.all { it.head.flags.isEmpty() })
    }

    @Test fun `messages that cannot be read or belong to another market are counted and left out`() {
        val lines = Lines()
        val s = BinanceStream(market, lines, { now })
        s.drain(); lines.events!!.opened(); s.drain()
        listOf("no json", "[1,2]", """{"data":{"e":"aggTrade","s":"BNBBTC"}}""", trade.replace("BNBBTC", "ETHBTC"), trade.replace("0.0010", "abc")).forEach(lines.events!!::text)
        lines.events!!.text("""{"result":null,"id":1}""")
        assertEquals(0, s.drain().size)
        assertEquals(5L, s.unreadable)
    }

    @Test fun `it opens the connection again with growing pauses`() {
        val lines = Lines()
        val s = BinanceStream(market, lines, { now })
        s.drain()
        var pause = 1_000L
        repeat(8) { n ->
            lines.events!!.ended("lost")
            assertEquals(ProviderConnectionState.RECONNECTING, s.state)
            now += pause - 1; s.drain()
            assertEquals(n + 1, lines.urls.size)
            now += 1; s.drain()
            assertEquals(n + 2, lines.urls.size)
            pause = minOf(60_000L, pause * 2)
        }
        // After a stream that lasted, the pauses are short again.
        lines.events!!.opened(); now += 120_000
        lines.events!!.ended("lost"); now += 1_000; s.drain()
        assertEquals(10, lines.urls.size)
    }

    @Test fun `an announced end of the connection opens a new one`() {
        val lines = Lines()
        val s = BinanceStream(market, lines, { now })
        s.drain(); lines.events!!.opened()
        lines.events!!.text("""{"stream":"!serverShutdown","data":{"e":"serverShutdown","E":1770123456789,"T":1770124000000}}""")
        assertEquals(1, lines.closed)
        now += 1_000; s.drain()
        assertEquals(2, lines.urls.size)
    }

    @Test fun `a reader that is too slow loses events, and that is counted`() {
        val lines = Lines()
        val s = BinanceStream(market, lines, { now }, capacity = 100)
        s.drain(); lines.events!!.opened()
        repeat(500) { lines.events!!.text(trade.replace("12345", "${20_000 + it}")) }
        assertEquals(401L, s.dropped)
        assertEquals(100, s.drain().size)
        // A change of the connection is never lost.
        repeat(200) { lines.events!!.text(trade) }
        lines.events!!.ended("lost")
        assertTrue(s.drain().last() is ConnectionStatus)
    }

    @Test fun `nothing arrives after the end`() {
        val lines = Lines()
        val s = BinanceStream(market, lines, { now })
        s.drain(); lines.events!!.opened()
        s.close()
        lines.events!!.text(trade); lines.events!!.ended("lost")
        now += 1_000_000
        assertEquals(0, s.drain().size)
        assertEquals(1, lines.urls.size)
        assertEquals(ProviderConnectionState.DISCONNECTED, s.state)
    }
}
