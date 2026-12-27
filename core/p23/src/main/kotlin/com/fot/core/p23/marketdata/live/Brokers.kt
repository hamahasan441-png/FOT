package com.fot.core.p23.marketdata.live

import com.fot.core.model.Instrument

/** A broker or an exchange whose prices FOT can show, each with the instruments it offers. */
enum class Broker(val label: String, val markets: String, val canConnect: Boolean) {
    DUKASCOPY("Dukascopy", "Forex, metals, indices and commodities", true),
    BINANCE("Binance spot", "Crypto", true),
    /** Rithmic lets an app log in only after it passed the conformance test of Rithmic, so FOT has no connection. */
    RITHMIC("Rithmic", "Futures", false),
}

/** One instrument as its broker names it. [exchange] is empty when the broker is the market itself. */
data class BrokerPair(val symbol: String, val name: String, val type: String, val exchange: String = "")

/**
 * The instruments of every broker. The lists of Dukascopy and Binance come from the broker after a connection, because
 * only the broker knows what the account may see; [known] holds what FOT knows without one.
 */
object Brokers {
    /** At most this many pairs are added by themselves right after a connection. */
    const val STARTERS = 6

    fun of(instrument: Instrument): Broker = if (LiveSources.isJForex(instrument)) Broker.DUKASCOPY else Broker.BINANCE

    /** The name of [instrument] at its broker, without the prefix that keeps the brokers apart in FOT. */
    fun symbolAt(instrument: Instrument): String = instrument.symbol.removePrefix(JForexBridgeSource.PREFIX)

    /** The ID that FOT gives the pair [symbol] of [broker]. */
    fun idOf(broker: Broker, symbol: String): String = if (broker == Broker.DUKASCOPY) JForexBridgeSource.PREFIX + symbol else symbol

    /** The pairs that FOT opens first after a connection, in this order, and only those that [offered] holds. */
    fun starters(broker: Broker, offered: Collection<String>): List<String> {
        val have = offered.toSet()
        return MAIN.getValue(broker).filter { it in have }.take(STARTERS)
    }

    /** The main pairs of [broker], most traded first. */
    fun main(broker: Broker): List<String> = MAIN.getValue(broker)

    /** What FOT knows of a broker without asking it. */
    fun known(broker: Broker): List<BrokerPair> = when (broker) {
        Broker.RITHMIC -> RITHMIC_FUTURES
        else -> emptyList()
    }

    private val MAIN: Map<Broker, List<String>> = mapOf(
        Broker.DUKASCOPY to listOf("EURUSD", "GBPUSD", "USDJPY", "XAUUSD", "AUDUSD", "USDCHF", "USDCAD", "XAGUSD"),
        Broker.BINANCE to listOf("BTCUSDT", "ETHUSDT", "BNBUSDT", "SOLUSDT", "XRPUSDT", "ADAUSDT"),
        Broker.RITHMIC to listOf("ES", "NQ", "CL", "GC", "6E", "ZN"),
    )

    /**
     * Futures that Rithmic carries from the exchanges of CME Group. The months of each future, and the markets of other
     * exchanges, would come from Rithmic itself after a login.
     */
    val RITHMIC_FUTURES: List<BrokerPair> = listOf(
        BrokerPair("ES", "E-mini S&P 500", "Index", "CME"),
        BrokerPair("MES", "Micro E-mini S&P 500", "Index", "CME"),
        BrokerPair("NQ", "E-mini Nasdaq-100", "Index", "CME"),
        BrokerPair("MNQ", "Micro E-mini Nasdaq-100", "Index", "CME"),
        BrokerPair("RTY", "E-mini Russell 2000", "Index", "CME"),
        BrokerPair("M2K", "Micro E-mini Russell 2000", "Index", "CME"),
        BrokerPair("YM", "E-mini Dow", "Index", "CBOT"),
        BrokerPair("MYM", "Micro E-mini Dow", "Index", "CBOT"),
        BrokerPair("CL", "Crude oil WTI", "Energy", "NYMEX"),
        BrokerPair("MCL", "Micro WTI crude oil", "Energy", "NYMEX"),
        BrokerPair("NG", "Henry Hub natural gas", "Energy", "NYMEX"),
        BrokerPair("RB", "RBOB gasoline", "Energy", "NYMEX"),
        BrokerPair("HO", "Heating oil", "Energy", "NYMEX"),
        BrokerPair("GC", "Gold", "Metal", "COMEX"),
        BrokerPair("MGC", "Micro gold", "Metal", "COMEX"),
        BrokerPair("SI", "Silver", "Metal", "COMEX"),
        BrokerPair("HG", "Copper", "Metal", "COMEX"),
        BrokerPair("PL", "Platinum", "Metal", "NYMEX"),
        BrokerPair("ZT", "2-year Treasury note", "Interest rate", "CBOT"),
        BrokerPair("ZF", "5-year Treasury note", "Interest rate", "CBOT"),
        BrokerPair("ZN", "10-year Treasury note", "Interest rate", "CBOT"),
        BrokerPair("ZB", "Treasury bond", "Interest rate", "CBOT"),
        BrokerPair("6E", "Euro", "Currency", "CME"),
        BrokerPair("M6E", "Micro euro", "Currency", "CME"),
        BrokerPair("6B", "British pound", "Currency", "CME"),
        BrokerPair("6J", "Japanese yen", "Currency", "CME"),
        BrokerPair("6A", "Australian dollar", "Currency", "CME"),
        BrokerPair("6C", "Canadian dollar", "Currency", "CME"),
        BrokerPair("6S", "Swiss franc", "Currency", "CME"),
        BrokerPair("ZC", "Corn", "Grain", "CBOT"),
        BrokerPair("ZS", "Soybeans", "Grain", "CBOT"),
        BrokerPair("ZW", "Wheat", "Grain", "CBOT"),
        BrokerPair("LE", "Live cattle", "Livestock", "CME"),
        BrokerPair("HE", "Lean hogs", "Livestock", "CME"),
    )
}
