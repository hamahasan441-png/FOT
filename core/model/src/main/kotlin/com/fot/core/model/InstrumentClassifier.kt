package com.fot.core.model

/**
 * The one place that reads an asset class from a symbol. It knows explicit names only: a symbol it
 * does not recognise is [AssetClass.UNKNOWN], never a default, so the owner is asked instead of an
 * index or a metal being treated as an FX pair.
 */
object InstrumentClassifier {
    private val fiat = setOf(
        "USD", "EUR", "GBP", "JPY", "CHF", "AUD", "NZD", "CAD", "SEK", "NOK", "DKK", "SGD", "HKD", "CNH", "CNY", "TRY", "ZAR",
        "MXN", "PLN", "HUF", "CZK", "THB", "INR", "KRW", "BRL", "ILS", "RON", "RUB", "AED", "SAR", "IQD",
    )
    private val metals = setOf("XAU", "XAG", "XPT", "XPD", "XCU")
    private val metalNames = setOf("GOLD", "SILVER", "PLATINUM", "PALLADIUM", "COPPER")
    private val coins = setOf(
        "BTC", "XBT", "ETH", "SOL", "XRP", "BNB", "ADA", "DOGE", "LTC", "BCH", "DOT", "AVAX", "LINK", "TRX", "MATIC", "POL", "TON",
        "XLM", "ETC", "ATOM", "UNI", "NEAR", "APT", "SUI", "FIL", "ICP", "SHIB", "PEPE", "ARB", "OP", "AAVE",
    )
    private val stablecoins = setOf("USDT", "USDC", "FDUSD", "BUSD", "TUSD", "DAI")
    private val indices = setOf(
        "SPX", "SPX500", "SP500", "US500", "USA500", "NDX", "NAS100", "US100", "USTEC", "USATECH", "DJI", "DJ30", "US30", "WS30", "USA30",
        "RUT", "US2000", "GER30", "GER40", "DE30", "DE40", "DAX", "DAX40", "UK100", "FTSE", "FTSE100", "FRA40", "CAC40", "EU50", "STOXX50",
        "EUSTX50", "ESP35", "IBEX35", "JP225", "JPN225", "N225", "NIKKEI225", "HK50", "HSI", "AUS200", "CHN50", "CHINA50", "VIX", "DXY", "USDX",
    )
    private val futuresRoots: Map<String, AssetClass> = buildMap {
        listOf("GC", "MGC", "SI", "SIL", "HG", "PL", "PA").forEach { put(it, AssetClass.METAL) }
        listOf("ES", "MES", "NQ", "MNQ", "YM", "MYM", "RTY", "M2K", "FDAX", "FESX", "NKD").forEach { put(it, AssetClass.INDEX) }
        listOf("6E", "6B", "6J", "6A", "6C", "6S", "6N", "M6E", "M6B", "M6A").forEach { put(it, AssetClass.FX) }
        listOf("MBT", "MET").forEach { put(it, AssetClass.CRYPTO) }
    }
    /** A futures root with an optional contract month and year, such as `GCZ26` or `ESH2027`. */
    private val contract = Regex("^([A-Z0-9]{2,4}?)([FGHJKMNQUVXZ]\\d{1,4})?$")

    /**
     * Asset class of [symbol]. Separators, an exchange prefix (`OANDA:XAUUSD`) and a one-letter broker
     * suffix (`EURUSDm`, `XAUUSD.r`) are accepted. With [futures] the exchange roots (`GC`, `ES`, `6E`)
     * are known too, and a contract that is not recognised is [AssetClass.FUTURE].
     */
    fun classify(symbol: String, futures: Boolean = false): AssetClass {
        val text = symbol.trim().uppercase().substringAfterLast(':')
        val joined = text.filter { it.isLetterOrDigit() }
        val known = named(joined).takeIf { it != AssetClass.UNKNOWN } ?: named(text.takeWhile { it.isLetterOrDigit() })
        if (known != AssetClass.UNKNOWN || !futures) return known
        val root = contract.matchEntire(joined)?.groupValues?.get(1)
        return futuresRoots[root] ?: AssetClass.FUTURE
    }

    private fun named(s: String): AssetClass = when {
        s in metalNames || pairs(s, metals, fiat) -> AssetClass.METAL
        s in indices || (s.length > 3 && s.takeLast(3) in fiat && s.dropLast(3) in indices) -> AssetClass.INDEX
        isCrypto(s) -> AssetClass.CRYPTO
        pairs(s, fiat, fiat) -> AssetClass.FX
        else -> AssetClass.UNKNOWN
    }

    /** Two three-letter codes, with at most one further letter as a broker suffix. */
    private fun pairs(s: String, base: Set<String>, quote: Set<String>): Boolean =
        s.length in 6..7 && s.take(3) in base && s.substring(3, 6) in quote && s.take(3) != s.substring(3, 6) && s.drop(6).all { it.isLetter() }

    /** A coin, a coin against money, a stablecoin or another coin, or money against a stablecoin (an exchange pair, open 24x7). */
    /** A bare coin can match more than one quote currency. */
    fun isCoin(symbol: String): Boolean = symbol.uppercase() in coins

    private fun isCrypto(s: String): Boolean {
        val pair = s.removeSuffix("PERP")
        if (pair in coins) return true
        val quote = (stablecoins + coins + fiat).filter { pair.endsWith(it) && pair.length > it.length }
        return quote.any { q -> pair.dropLast(q.length).let { it in coins || (it in fiat && q in stablecoins) } }
    }
}
