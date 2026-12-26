package com.fot.core.p23.marketdata.live

import com.fot.core.model.AssetClass
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.p23.marketdata.ProviderMatrix
import com.fot.core.p23.marketdata.live.jforex.JForexEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrokersTest {
    private fun instrument(id: String) = Instrument(InstrumentId(id), id, id, AssetClass.FX, "USD", 5, 0.00001, demoOnly = false)

    @Test fun `the main pairs are only those that the broker offers, in their order`() {
        assertEquals(listOf("EURUSD", "XAUUSD"), Brokers.starters(Broker.DUKASCOPY, listOf("XAUUSD", "EURUSD", "USA500.IDXUSD")))
        assertEquals(listOf("BTCUSDT", "ETHUSDT", "BNBUSDT", "SOLUSDT", "XRPUSDT", "ADAUSDT"), Brokers.starters(Broker.BINANCE, listOf("ADAUSDT", "DOGEUSDT", "XRPUSDT", "SOLUSDT", "BNBUSDT", "ETHUSDT", "BTCUSDT")))
        assertTrue(Brokers.starters(Broker.BINANCE, emptyList()).isEmpty())
        assertTrue(Brokers.starters(Broker.DUKASCOPY, List(50) { "PAIR$it" } + listOf("EURUSD", "GBPUSD", "USDJPY", "XAUUSD", "AUDUSD", "USDCHF", "USDCAD", "XAGUSD")).size == Brokers.STARTERS)
    }

    @Test fun `each instrument belongs to one broker and keeps its own name there`() {
        val bank = instrument(JForexBridgeSource.PREFIX + "EURUSD")
        assertEquals(Broker.DUKASCOPY, Brokers.of(bank))
        assertEquals("EURUSD", Brokers.symbolAt(bank))
        assertEquals(bank.id.value, Brokers.idOf(Broker.DUKASCOPY, "EURUSD"))
        assertEquals(Broker.BINANCE, Brokers.of(instrument("BTCUSDT")))
        assertEquals("BTCUSDT", Brokers.idOf(Broker.BINANCE, "BTCUSDT"))
    }

    @Test fun `rithmic lists its futures once each and cannot be connected`() {
        val futures = Brokers.known(Broker.RITHMIC)
        assertEquals(futures.size, futures.map { it.symbol }.toSet().size)
        assertTrue(listOf("ES", "NQ", "CL", "GC", "ZN", "6E").all { s -> futures.any { it.symbol == s } })
        assertTrue(futures.all { it.name.isNotBlank() && it.type.isNotBlank() && it.exchange.isNotBlank() })
        assertFalse(Broker.RITHMIC.canConnect)
        assertTrue("no list is made up for the brokers that give their own", Brokers.known(Broker.DUKASCOPY).isEmpty() && Brokers.known(Broker.BINANCE).isEmpty())
        assertTrue(ProviderMatrix.of("rithmic")!!.functions.none { it.access == com.fot.core.p23.marketdata.Access.WORKS })
    }

    @Test fun `a full set of followed markets lets the one asked for longest ago go`() {
        val full = (1..20).toList()
        assertEquals((2..21).toList(), JForexEngine.nextFollowed(full, 21, 20).toList())
        assertEquals("a known one only moves to the end", (1..20).filter { it != 5 } + 5, JForexEngine.nextFollowed(full, 5, 20).toList())
        assertEquals(listOf(1, 2, 3), JForexEngine.nextFollowed(listOf(1, 2), 3, 20).toList())
    }
}
