package com.fot.core.p23.omega.account

import com.fot.core.autonomous.execution.AccountTerms
import com.fot.core.autonomous.execution.AccountUse
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.MarketConditions
import com.fot.core.autonomous.execution.RateSeries
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.TradingHours
import com.fot.core.model.AssetClass
import com.fot.core.p23.marketdata.ExchangeCalendar
import com.fot.core.p23.marketdata.ExpectedClosureRule
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.InstrumentType
import java.util.Locale

/** The account of the owner, and how much of it one trade may lose. */
data class AccountQuestion(val capital: Double, val riskPct: Double, val terms: AccountTerms) {
    init {
        require(capital.isFinite() && capital > 0.0) { "The capital must be positive." }
        require(riskPct.isFinite() && riskPct > 0.0 && riskPct <= 100.0) { "The risk of a trade must be above 0 and at most 100 percent." }
    }
}

/** The test windows of a rule, traded with one account from the first to the last bar. */
class AccountAnswer internal constructor(
    val question: AccountQuestion,
    val fromMs: Long,
    val toMs: Long,
    val endCapital: Double,
    val netReturnPct: Double,
    val maxDrawdownPct: Double,
    val use: AccountUse,
    /** The same rule and risk with any amount and with money that never runs out. */
    val freeTrades: Int,
    val freeReturnPct: Double,
    val freeDrawdownPct: Double,
    /** The capital from which on no order would have been too small, or null when any amount can be ordered. */
    val neededCapital: Double?,
    /** Trades that ended with the last bar before the market closed. */
    val endedAtClose: Int,
) {
    /** The answer in sentences, the most important one first. */
    fun lines(): List<String> = buildList {
        val c = question.terms.currency
        add("${money(question.capital)} $c would have become ${money(endCapital)} $c (${pct(netReturnPct)}). The largest fall was ${String.format(Locale.ROOT, "%.1f", maxDrawdownPct)} %.")
        add("The rule asked for ${use.asked} trades, and ${use.opened} were possible.")
        if (use.tooSmall > 0) add("${use.tooSmall} were too small for the smallest order." + (neededCapital?.takeIf { it > question.capital }?.let { " From about ${money(it)} $c on none would have been." } ?: ""))
        if (use.cut > 0) add("${use.cut} were smaller than planned, because the deposit or the largest order allowed no more.")
        if (use.noShort > 0) add("${use.noShort} were short trades, which this market does not allow.")
        if (use.noRate > 0) add("${use.noRate} had no known exchange rate.")
        if (use.atClose > 0) add("${use.atClose} came when the market was about to close.")
        if (endedAtClose > 0) add("$endedAtClose were closed before the market closed.")
        if (use.stopOuts > 0) add("The broker would have closed ${use.stopOuts}, because the capital no longer covered the deposit.")
        add("The largest position was ${String.format(Locale.ROOT, "%.1f", use.highestLeverage)} times the capital.")
        add("With any amount and money that never runs out: $freeTrades trades, ${pct(freeReturnPct)}, largest fall ${String.format(Locale.ROOT, "%.1f", freeDrawdownPct)} %.")
    }

    private fun pct(x: Double) = String.format(Locale.ROOT, "%+.1f %%", x)
    private fun money(x: Double) = String.format(Locale.ROOT, "%,.${if (kotlin.math.abs(x) < 100) 2 else 0}f", x)
}

sealed interface AccountResult {
    class Ready(val answer: AccountAnswer) : AccountResult
    class Unavailable(val reason: String) : AccountResult
}

/** Trades a tested rule with an account. It changes no result of a test, and nothing is chosen with it. */
object AccountCheck {
    /** [request] is the run of the test. The bars [from] to [to] are its test windows. */
    fun run(request: BacktestLabRequest, from: Int, to: Int, question: AccountQuestion, conditions: MarketConditions): AccountResult {
        val base = request.copy(startIndex = from, endIndex = to, initialEquity = question.capital, riskPerTradePct = question.riskPct, account = null, conditions = null)
        val free = BacktestLabEngine.run(base)
        val own = BacktestLabEngine.run(base.copy(account = question.terms, conditions = conditions))
        for (x in listOf(free, own)) if (x.status != "OK") return AccountResult.Unavailable(x.errors.firstOrNull() ?: "The rule could not be tested with this account.")
        val m = own.metrics!!
        val f = free.metrics!!
        val bars = request.series.candles
        return AccountResult.Ready(AccountAnswer(question, bars[from].openTimeEpochMs, bars[to].openTimeEpochMs, own.equityCurve.last(), m.netReturnPct, m.maxDrawdownPct, own.account!!,
            free.trades.size, f.netReturnPct, f.maxDrawdownPct, needed(free, question, conditions.rate), own.trades.count { it.exitReason == SharedExecutionEngine.SESSION_END }))
    }

    /** From this capital on the risk of every trade buys the smallest order. */
    private fun needed(free: BacktestLabReport, q: AccountQuestion, rate: RateSeries?): Double? {
        val lots = q.terms.minLots ?: q.terms.lotStep ?: return null
        val each = free.trades.map { t -> lots * q.terms.unitsPerLot * t.riskPerUnit * (if (q.terms.needsRate) rate?.at(t.entryTimeMs) ?: return null else 1.0) }
        return each.maxOrNull()?.let { it * 100.0 / q.riskPct }
    }
}

/** What a dataset says about hours and currencies. What it does not say is not guessed. */
object AccountFacts {
    private val CURRENCIES = listOf("USDT", "USDC", "FDUSD", "TUSD", "BUSD", "USD", "EUR", "GBP", "JPY", "CHF", "AUD", "CAD", "NZD", "TRY", "BRL", "SEK", "NOK", "MXN", "ZAR", "SGD", "HKD", "BTC", "ETH", "BNB")
    private const val MINUTE = 60_000L

    private fun plain(instrument: String) = instrument.substringAfterLast(':').uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    /** The currency of the prices when the name of the instrument ends with one, as in XAUUSD or BTCUSDT. Null otherwise. */
    fun quoteCurrency(instrument: String): String? = plain(instrument).let { name -> CURRENCIES.firstOrNull { name.length > it.length && name.endsWith(it) } }

    fun canShort(m: DatasetManifest): Boolean = m.instrumentType != InstrumentType.SPOT

    /** Null when they are not known, and for a market that never closes. */
    fun hours(m: DatasetManifest): TradingHours? = m.sessionCalendar?.let { info -> ExchangeCalendar.of(info)?.let { RuleHours(info.id, it) } }
        ?: if (m.assetClass == AssetClass.FX || m.assetClass == AssetClass.METAL) RuleHours(MarketSessions.FX_WEEKEND_ID, MarketSessions.FX_WEEKEND) else null

    /** Datasets with the price of one of both currencies in the other, the shortest bars first. */
    fun rateDatasets(catalog: DatasetCatalog, from: String, to: String): List<DatasetManifest> = catalog.list().filter { !it.isSynthetic && it.resolution.timeframe != null && plain(it.instrument).let { n -> n == from + to || n == to + from } }
        .sortedBy { it.resolution.timeframe!!.minutes }

    /** The rates of dataset [id] from the currency [from] to [to]. A month of bars before [fromMs] belongs to them, so that the first trade has one. */
    fun rates(catalog: DatasetCatalog, id: String, from: String, to: String, fromMs: Long, toMs: Long): RateSeries? {
        val m = catalog.get(id) ?: return null
        val frame = m.resolution.timeframe ?: return null
        val name = plain(m.instrument)
        if (name != from + to && name != to + from) return null
        val source = DatasetSource.Catalog(id, fromMs - 30 * 24 * 60 * MINUTE, toMs)
        val bars = (DatasetSourceResolver(CatalogSeriesProvider(catalog)).resolve(source) as? DatasetResolveResult.Resolved)?.dataset?.series?.candles?.takeIf { it.isNotEmpty() } ?: return null
        return RateSeries.of(name, bars, frame.minutes * MINUTE, inverse = name == to + from)
    }

    /** [rule] in the form that the simulator reads. */
    private class RuleHours(override val id: String, private val rule: ExpectedClosureRule) : TradingHours {
        override fun closed(ms: Long) = rule.isClosed(ms)
        override fun nextClose(ms: Long): Long? {
            var at = ms
            var open = !rule.isClosed(ms)
            // The state can stay the same at a boundary, so one week needs a few of them.
            repeat(60) {
                at = rule.nextBoundary(at)
                val closed = rule.isClosed(at)
                if (closed && open) return at
                open = !closed
            }
            return null
        }
    }
}
