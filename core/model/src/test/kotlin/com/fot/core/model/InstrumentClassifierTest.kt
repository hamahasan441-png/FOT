package com.fot.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class InstrumentClassifierTest {
    private fun check(expected: AssetClass, vararg symbols: String, futures: Boolean = false) =
        symbols.forEach { assertEquals(it, expected, InstrumentClassifier.classify(it, futures)) }

    @Test
    fun goldSilverIndicesAndCryptoAreNotFx() {
        check(AssetClass.METAL, "XAUUSD", "XAU/USD", "xagusd", "XAGEUR", "GOLD", "Silver", "OANDA:XAUUSD", "XAUUSDm", "XAUUSD.r")
        check(AssetClass.INDEX, "US500", "SPX500USD", "NAS100", "GER40", "US30.cash", "JP225")
        check(AssetClass.CRYPTO, "BTCUSD", "BTC-USDT", "ETHBTC", "SOLUSDT", "BINANCE:BTCUSDT.P", "BTCUSDTPERP", "XRP/EUR", "EURUSDT", "DOGE")
        check(AssetClass.FX, "EURUSD", "EUR/USD", "usdjpy", "GBPUSD.r", "EURUSDm", "FX:AUDNZD")
    }

    @Test
    fun anUnrecognisedSymbolIsNeverGuessed() {
        // The old rules read any symbol containing ETH as crypto and everything else as FX.
        check(AssetClass.UNKNOWN, "", "AAPL", "METHANEX", "ETHAN", "USDUSD", "WTI", "XAU", "GC", "CUSTOM1")
    }

    @Test
    fun futuresContractsAreReadFromTheirRoot() {
        check(AssetClass.METAL, "GC", "GCZ26", "SIH2027", "XAUUSD", futures = true)
        check(AssetClass.INDEX, "ES", "NQM26", futures = true)
        check(AssetClass.FX, "6E", "6EH27", futures = true)
        check(AssetClass.FUTURE, "CLZ26", "ZN", futures = true)
    }
}
