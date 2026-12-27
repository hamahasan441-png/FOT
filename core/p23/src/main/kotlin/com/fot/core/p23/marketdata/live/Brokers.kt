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

    /**
     * What FOT knows of a broker without asking it. A broker that sends its own list gets none made up here: the pairs of
     * Dukascopy come from the account after the login, and [DUKASCOPY_DIRECTORY] only names and finds them.
     */
    fun known(broker: Broker): List<BrokerPair> = when (broker) {
        Broker.RITHMIC -> RITHMIC_FUTURES
        else -> emptyList()
    }

    /**
     * The instruments of Dukascopy that FOT knows without a login: the directory of FoxTrader, the owner's other app. All 28
     * crosses of the eight main currencies, gold and silver, and eight indices. [symbol] is the name of the bank without its
     * slash, as the SDK gives it; [short] is the name that traders use. The account may offer more after the login.
     */
    data class DukascopyInstrument(val symbol: String, val short: String, val name: String, val group: String, val aliases: Set<String> = emptySet()) {
        /** How a list shows it: "EUR/USD", "Gold / US Dollar", "US30, US 30 Index". */
        val label: String get() = if (short == symbol) name else "$short, $name"
    }

    val DUKASCOPY_DIRECTORY: List<DukascopyInstrument> = buildList {
        listOf(
            "AUDCAD", "AUDCHF", "AUDJPY", "AUDNZD", "AUDUSD", "CADCHF", "CADJPY", "CHFJPY",
            "EURAUD", "EURCAD", "EURCHF", "EURGBP", "EURJPY", "EURNZD", "EURUSD",
            "GBPAUD", "GBPCAD", "GBPCHF", "GBPJPY", "GBPNZD", "GBPUSD",
            "NZDCAD", "NZDCHF", "NZDJPY", "NZDUSD", "USDCAD", "USDCHF", "USDJPY",
        ).forEach { add(DukascopyInstrument(it, it, "${it.take(3)}/${it.drop(3)}", "Forex")) }
        add(DukascopyInstrument("XAUUSD", "XAUUSD", "Gold / US Dollar", "Metals", setOf("GOLD")))
        add(DukascopyInstrument("XAGUSD", "XAGUSD", "Silver / US Dollar", "Metals", setOf("SILVER")))
        add(DukascopyInstrument("USA30.IDXUSD", "US30", "US 30 Index", "Indices", setOf("DJ30", "DOW30", "USA30", "WS30")))
        add(DukascopyInstrument("USATECH.IDXUSD", "NAS100", "US 100 Tech Index", "Indices", setOf("US100", "USTEC", "USATECH", "NDX")))
        add(DukascopyInstrument("USA500.IDXUSD", "SP500", "US 500 Index", "Indices", setOf("US500", "SPX500", "USA500", "SPX")))
        add(DukascopyInstrument("DEU.IDXEUR", "GER40", "Germany 40 Index", "Indices", setOf("DE40", "DAX40", "DAX", "GER30", "DE30")))
        add(DukascopyInstrument("GBR.IDXGBP", "UK100", "FTSE 100 Index", "Indices", setOf("FTSE100", "FTSE")))
        add(DukascopyInstrument("JPN.IDXJPY", "JP225", "Japan 225 Index", "Indices", setOf("JPN225", "NIKKEI225", "N225")))
        add(DukascopyInstrument("AUS.IDXAUD", "AUS200", "Australia 200 Index", "Indices"))
        add(DukascopyInstrument("HKG.IDXHKD", "HK50", "Hong Kong 50 Index", "Indices", setOf("HKG50", "HSI")))
    }

    private val dukascopyByName: Map<String, DukascopyInstrument> = buildMap {
        DUKASCOPY_DIRECTORY.forEach { i -> (i.aliases + i.short + i.symbol).forEach { put(plainName(it), i) } }
    }

    /** The instrument of the Dukascopy directory that [symbol] names, in any spelling: USA30.IDX/USD, US30, DOW30, EUR/USD. */
    fun dukascopy(symbol: String): DukascopyInstrument? = dukascopyByName[plainName(symbol.substringAfterLast(':'))]

    private fun plainName(symbol: String) = symbol.uppercase().filter { it.isLetterOrDigit() }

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
