package com.fot.core.p23.marketdata.live

import com.fot.core.model.AssetClass
import com.fot.core.model.InstrumentClassifier
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest

/**
 * Past bars that a test needs, and where FOT takes them by itself when they are not stored. Each market has one source set
 * in advance: forex, metals, indices and commodities come from Dukascopy through the login of the owner, and crypto from
 * the public market data of Binance. Both are the sources of the live chart; the bars go through [BrokerHistory] and its
 * checks. The free data feed of the bank is not used, because its terms allow no download by a program.
 */
object AutoHistory {
    /** A stored history whose last bar is older than this is brought up to date. Three days cover a weekend. */
    const val STALE_MS = 3L * DAY_MS

    /** A stored history that covers this part of the wanted days is enough. */
    const val ENOUGH = 0.9

    /** What a test wants: [days] of [timeframe] bars of [symbol], as its broker names it. */
    data class Need(val symbol: String, val timeframe: Timeframe, val days: Int)

    sealed interface Plan {
        /** [datasetId] holds the bars already. */
        data class Stored(val datasetId: String, val days: Int) : Plan

        /** FOT asks [broker] for the bars from [fromMs] to [toMs]. [shortened] when the wanted days held too many bars. */
        data class Fetch(val broker: Broker, val symbol: String, val timeframe: Timeframe, val fromMs: Long, val toMs: Long, val days: Int, val shortened: Boolean) : Plan

        /** Nothing can be fetched now; [reason] says what the owner can do. */
        data class Blocked(val broker: Broker?, val reason: String) : Plan
    }

    /** Days of history that a test gets when it names none: some tens of thousands of bars, which a phone tests in seconds. */
    fun defaultDays(timeframe: Timeframe): Int = when (timeframe) {
        Timeframe.M1 -> 30
        Timeframe.M5 -> 120
        Timeframe.M15 -> 365
        Timeframe.M30 -> 730
        Timeframe.H1 -> 1_095
        Timeframe.H4 -> 1_825
        Timeframe.D1 -> 3_650
    }

    /** The broker that FOT takes [symbol] from. A symbol of a list of [offered] goes to that broker; otherwise its kind decides. */
    fun brokerFor(symbol: String, offered: Map<Broker, Collection<String>> = emptyMap()): Broker? {
        val name = plain(symbol)
        offered.entries.firstOrNull { (broker, list) -> broker.canConnect && list.any { plain(it) == name } }?.let { return it.key }
        if (Brokers.dukascopy(name) != null) return Broker.DUKASCOPY
        return when (InstrumentClassifier.classify(name)) {
            AssetClass.CRYPTO -> Broker.BINANCE
            AssetClass.FX, AssetClass.METAL, AssetClass.INDEX -> Broker.DUKASCOPY
            else -> null
        }
    }

    /**
     * The symbol of a broker for a market that [matches] accepts, such as XAUUSD for gold. The main pairs and the lists of
     * [offered] come first, then the directory of Dukascopy with the names that traders use (NAS100 is USATECH.IDXUSD), then
     * each of [wanted] with the quote currency of its broker, so that XAU gives XAUUSD and BTC gives BTCUSDT. The symbol keeps
     * the spelling of its broker, because the bank knows USATECH.IDXUSD and not USATECHIDXUSD.
     */
    fun symbolFor(wanted: List<String>, matches: (String) -> Boolean, offered: Map<Broker, Collection<String>> = emptyMap()): String? {
        val lists = Broker.entries.filter { it.canConnect }.flatMap { Brokers.main(it) + offered[it].orEmpty() }
        val named = wanted.mapNotNull { Brokers.dukascopy(it)?.symbol } + Brokers.DUKASCOPY_DIRECTORY.map { it.symbol }
        val guesses = wanted.map(::plain).flatMap { w -> listOf(w, w + "USD", w + "USDT") }
        return (lists + named + guesses).distinctBy(::plain).firstOrNull { matches(it) && brokerFor(it, offered) != null }
    }

    /**
     * What to do for [need]. A stored dataset of the same symbol and bars that covers enough of the days and is fresh is used;
     * otherwise the broker of the symbol is asked, when [connected] says it is.
     */
    fun plan(need: Need, stored: List<DatasetManifest>, connected: (Broker) -> Boolean, nowMs: Long, offered: Map<Broker, Collection<String>> = emptyMap()): Plan {
        val name = plain(need.symbol)
        val step = need.timeframe.minutes * 60_000L
        val best = best(name, need.timeframe, stored.filterNot { stale(it, nowMs) || it.timeRangeUtc.lastEventMs > nowMs })
        if (best != null && days(best) >= need.days * ENOUGH) return Plan.Stored(best.datasetId, days(best))
        val broker = brokerFor(name, offered) ?: return Plan.Blocked(null, "FOT knows no source for ${shown(name)}. Import a CSV file in Research data.")
        if (!connected(broker)) return Plan.Blocked(broker, when (broker) {
            Broker.DUKASCOPY -> "Log in to the Dukascopy demo under Settings, Market data. Then FOT downloads the bars of ${shown(name)} by itself."
            Broker.BINANCE -> "Switch on the prices of Binance under Settings, Market data. Then FOT downloads the bars of ${shown(name)} by itself."
            Broker.RITHMIC -> "FOT cannot connect to Rithmic."
        })
        val most = (BrokerHistory.MAX_BARS.toLong() * need.timeframe.minutes / 1_440L).toInt().coerceAtLeast(1)
        val days = minOf(need.days, most)
        val toMs = Math.floorDiv(nowMs, step) * step
        // The broker is asked with its own spelling: from its list, else from the directory of the bank.
        val exact = offered[broker]?.firstOrNull { plain(it) == name } ?: Brokers.dukascopy(name)?.symbol?.takeIf { broker == Broker.DUKASCOPY } ?: name
        return Plan.Fetch(broker, exact, need.timeframe, toMs - days * DAY_MS, toMs, days, shortened = days < need.days)
    }

    /** The longest stored history of [symbol] with [timeframe] bars that a test may use, or null. */
    fun best(symbol: String, timeframe: Timeframe, stored: List<DatasetManifest>): DatasetManifest? {
        val name = plain(symbol)
        val bank = Brokers.dukascopy(name)
        fun same(instrument: String) = plain(instrument.substringAfterLast(':')).let { it == name || (bank != null && Brokers.dukascopy(it) == bank) }
        return stored.filter { usable(it) && same(it.instrument) && it.resolution.timeframe == timeframe }
            .maxWithOrNull(compareBy<DatasetManifest> { days(it) }.thenBy { it.timeRangeUtc.lastEventMs })
    }

    /** The name of [symbol] in a sentence: the name that traders use for an index of the bank (NAS100), else the symbol. */
    fun shown(symbol: String): String = Brokers.dukascopy(symbol)?.short ?: plain(symbol)

    /** The days that [m] covers. */
    fun days(m: DatasetManifest): Int = ((m.timeRangeUtc.lastEventMs - m.timeRangeUtc.firstEventMs) / DAY_MS).toInt()

    /** True when the last bar of [m] is older than [STALE_MS]. */
    fun stale(m: DatasetManifest, nowMs: Long): Boolean = m.timeRangeUtc.lastEventMs < nowMs - STALE_MS

    private fun usable(m: DatasetManifest) = !m.isSynthetic && m.licence != DatasetLicence.UNKNOWN && (m.availability?.maxLagMs ?: 0L) <= 0L && m.recordCount > 0

    private fun plain(symbol: String) = symbol.uppercase().filter { it.isLetterOrDigit() }
}

private const val DAY_MS = 86_400_000L
