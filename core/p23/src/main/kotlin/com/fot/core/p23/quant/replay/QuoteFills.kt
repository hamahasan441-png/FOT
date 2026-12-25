package com.fot.core.p23.quant.replay

import com.fot.core.autonomous.event.Assumptions
import com.fot.core.autonomous.event.Fidelity
import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.autonomous.event.MarketEvent
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.marketdata.quotes.QuoteManifest
import com.fot.core.strategy.model.StrategyDefinition
import java.io.IOException
import java.math.BigDecimal

/**
 * Fills the trades of a rule at the bid and ask that were saved for the same days. The spread is the real one of that
 * moment, and an order needs some time to reach the market. Only slippage beyond the best price and the commission stay
 * assumptions, because nobody knows how much the best price would have held.
 */
class QuoteFills(private val archive: QuoteArchive) {
    sealed interface Answer {
        class Ready(val study: TradeExecutionStudy, val source: String, val fromMs: Long, val toMs: Long, val bars: Int, val quotes: Long, /** Result after every cost, in money of [TradeExecutionStudy.EQUITY]. */ val quoteNet: Double) : Answer {
            val quoteNetPct: Double get() = quoteNet / TradeExecutionStudy.EQUITY * 100
            val barNetPct: Double get() = study.candleNet / TradeExecutionStudy.EQUITY * 100
            /** Mean result of a trade in percent of the start. */
            val quoteMeanPct: Double get() = if (study.event.isEmpty()) 0.0 else quoteNetPct / study.event.size
        }
        class Unavailable(val reason: String) : Answer
    }

    /** Saved quotes for [instrument]. Made ones are never used for a real market. */
    fun saved(instrument: String, synthetic: Boolean = false): List<QuoteManifest> = archive.all().filter { it.synthetic == synthetic && same(it.instrument, instrument) }

    /**
     * Uses the longest run of bars at the end of [series] whose days all have quotes. The rule sees every bar before that
     * run too, so its indicators are the ones of the bar test.
     */
    fun run(strategy: StrategyDefinition, series: MarketSeries, costs: ExecutionCosts, delayMs: Long = DELAY_MS, management: PositionManagement = PositionManagement(), cancelled: () -> Boolean = { false }): Answer {
        val bars = series.candles
        val step = series.timeframe.minutes * 60_000L
        val best = saved(series.symbol, series.isSynthetic).map { m -> m to longest(bars.size) { i -> covered(m, bars[i].openTimeEpochMs, bars[i].openTimeEpochMs + step) } }.maxByOrNull { (_, r) -> r?.let { it.last - it.first } ?: -1 }
            ?: return Answer.Unavailable("No bid and ask are saved for ${series.symbol}. Import its tick files to fill trades at real quotes.")
        val (m, span) = best
        val from = maxOf(span?.first ?: 0, WARM_UP)
        if (span == null || span.last - from + 1 < MIN_BARS) return Answer.Unavailable("The saved bid and ask cover too few of these bars. $MIN_BARS bars in one piece are needed.")
        val used = series.copy(candles = bars.subList(0, span.last + 1), regimeByIndex = series.regimeByIndex?.take(span.last + 1))
        val spec = InstrumentSpec(series.symbol, BigDecimal.ONE.divide(BigDecimal(m.scale)), BigDecimal("0.00001"), costs.commissionPct, costs.commissionPct)
        val startMs = bars[from].openTimeEpochMs
        val endMs = bars[span.last].openTimeEpochMs + step
        var quotes = 0L
        var strange = 0L
        var i = from
        // Quotes that lie outside the range of their own bar belong to another source than the bars.
        val events: Iterator<MarketEvent> = archive.ticks(m, spec, startMs, endMs).map { q ->
            val ms = q.eventUs / 1_000
            while (i < span.last && bars[i + 1].openTimeEpochMs <= ms) i++
            val b = bars[i]
            val bid = spec.price(q.bid)
            quotes++
            if (ms < b.openTimeEpochMs + step && (bid > b.high * LOOSE_UP || bid < b.low * LOOSE_DOWN)) strange++
            q
        }.iterator()
        val delay = delayMs * 1_000
        val study = try {
            TradeExecutionStudy.run(strategy, used, spec, Assumptions(Fidelity.QUOTES, orderLatencyUs = delay, reportLatencyUs = delay, dataLatencyUs = delay, slippagePct = costs.slippagePct), costs, events, from, management = management, cancelled = cancelled)
        } catch (e: IOException) {
            return Answer.Unavailable(e.message ?: "The saved quotes cannot be read.")
        }
        if (strange * 100 > quotes) return Answer.Unavailable("The saved bid and ask do not fit the prices of these bars, so they come from another market or source.")
        val flat = study.run.fills.sumOf { costs.commissionPerTrade + costs.commissionPerUnit * spec.amount(it.fill.lots) }
        return Answer.Ready(study, m.source, startMs, endMs, span.last - from + 1, quotes, study.eventNet - flat)
    }

    private fun covered(m: QuoteManifest, fromMs: Long, toMs: Long): Boolean {
        val days = m.chunks
        for (day in Math.floorDiv(fromMs, DAY_MS)..Math.floorDiv(toMs - 1, DAY_MS)) {
            val i = days.binarySearch { it.day.compareTo(day) }
            if (i < 0) return false
            // The hours of the source that this bar needs.
            val first = maxOf(fromMs, day * DAY_MS)
            val last = minOf(toMs, (day + 1) * DAY_MS) - 1
            for (h in (first - day * DAY_MS) / HOUR_MS..(last - day * DAY_MS) / HOUR_MS) if (h.toInt() !in days[i].hours) return false
        }
        return true
    }

    private fun longest(size: Int, good: (Int) -> Boolean): IntRange? {
        var best: IntRange? = null
        var start = -1
        for (i in 0..size) {
            if (i < size && good(i)) { if (start < 0) start = i; continue }
            // A later run of the same length wins.
            if (start >= 0 && (best == null || i - start >= best.last - best.first + 1)) best = start until i
            start = -1
        }
        return best
    }

    private companion object {
        const val DELAY_MS = 250L
        const val WARM_UP = 50
        const val MIN_BARS = 200
        const val LOOSE_UP = 1.0001
        const val LOOSE_DOWN = 0.9999
        const val DAY_MS = 86_400_000L
        const val HOUR_MS = 3_600_000L
        fun plain(x: String) = x.uppercase().filter { it.isLetterOrDigit() }
        fun same(a: String, b: String) = plain(a) == plain(b)
    }
}
