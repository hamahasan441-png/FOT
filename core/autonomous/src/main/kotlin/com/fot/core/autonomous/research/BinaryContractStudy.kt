package com.fot.core.autonomous.research

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.strategy.model.StrategyDefinition
import kotlin.math.exp
import kotlin.math.ln

/**
 * The terms of an up/down contract. Nobody can read past payouts anywhere, so the caller states them, and the app has no
 * value of its own.
 */
data class BinaryTerms(
    /** Whole bars from the entry to the expiry. */
    val expiryBars: Int,
    /** Profit of a won contract in percent of the premium. */
    val payoutPct: Double,
    /** What a lost contract gives back, in percent of the premium. */
    val refundPct: Double = 0.0,
) {
    init {
        require(expiryBars >= 1) { "A contract needs at least one bar." }
        require(payoutPct.isFinite() && payoutPct > 0 && payoutPct <= 1_000) { "The payout must be above 0 and at most 1000 percent." }
        require(refundPct.isFinite() && refundPct >= 0 && refundPct < 100) { "The refund must be from 0 to below 100 percent." }
    }

    /** The share of won contracts that gives neither profit nor loss. */
    val breakEven: Double get() = (100 - refundPct) / (payoutPct + 100 - refundPct)
}

data class BinaryContract(val signalIndex: Int, val entryIndex: Int, val up: Boolean, val strike: Double, val settledAt: Double, val won: Boolean)

enum class BinaryVerdict(val label: String) {
    ABOVE("More contracts won than the payout needs"),
    BELOW("Fewer contracts won than the payout needs"),
    NOT_SHOWN("No difference to the share that the payout needs is shown"),
    TOO_FEW("Too few contracts for an answer"),
}

data class BinaryReport(
    val terms: BinaryTerms,
    val contracts: List<BinaryContract>,
    /** Signals without a price at the entry or at the expiry. They are left out and not guessed. */
    val withoutPrice: Int,
    /** Signals while a contract was open. */
    val whileOpen: Int,
    /** Contracts whose price ended exactly at the strike. They count as lost. */
    val ties: Int,
    /** Mean result in percent of the premium. */
    val meanPct: Double,
    /** Chance of at least so many won contracts when the real share is [BinaryTerms.breakEven]. */
    val pAbove: Double,
    val pBelow: Double,
    val firstHalfShare: Double,
    val secondHalfShare: Double,
    val verdict: BinaryVerdict,
    val lookAheadViolation: String? = null,
) {
    val won: Int get() = contracts.count { it.won }
    val wonShare: Double get() = if (contracts.isEmpty()) 0.0 else won.toDouble() / contracts.size
}

/**
 * Tests the direction of a strategy as binary contracts. It shares the signals with the other engines and nothing else:
 * there is no stop, no target, no position size and no spread here, only the strike, the expiry and the payout. The strike
 * is the first price after the closed bar of the signal. The contract settles on the close at its expiry, and a price at
 * the strike is lost.
 */
object BinaryContractStudy {
    const val LEAST_CONTRACTS = 100
    private const val ALPHA = 0.025

    fun run(strategy: StrategyDefinition, series: MarketSeries, terms: BinaryTerms, workspace: SeriesWorkspace = SeriesWorkspace(series)): BinaryReport {
        val (signals, violation) = workspace.signals(strategy, null)
        val bars = series.candles
        val step = series.timeframe.minutes * 60_000L
        val contracts = ArrayList<BinaryContract>()
        var withoutPrice = 0
        var whileOpen = 0
        var ties = 0
        var openUntil = Long.MIN_VALUE
        if (violation == null) for (s in signals) {
            if (!s.hasEntry || s.longEntry && s.shortEntry) continue
            val start = bars[s.index].openTimeEpochMs + step
            if (start < openUntil) { whileOpen++; continue }
            val entry = s.index + 1
            val last = s.index + terms.expiryBars
            // The bars must stand at these exact times. A gap means that there was no price.
            if (last > bars.lastIndex || bars[entry].openTimeEpochMs != start || bars[last].openTimeEpochMs != start + (terms.expiryBars - 1) * step) { withoutPrice++; continue }
            val strike = bars[entry].open
            val end = bars[last].close
            if (end == strike) ties++
            contracts += BinaryContract(s.index, entry, s.longEntry, strike, end, if (s.longEntry) end > strike else end < strike)
            openUntil = start + terms.expiryBars * step
        }
        val n = contracts.size
        val won = contracts.count { it.won }
        fun share(part: List<BinaryContract>) = if (part.isEmpty()) 0.0 else part.count { it.won }.toDouble() / part.size
        val a = share(contracts.take(n / 2))
        val b = share(contracts.drop(n / 2))
        val above = atLeast(won, n, terms.breakEven)
        val below = atLeast(n - won, n, 1 - terms.breakEven)
        return BinaryReport(terms, contracts, withoutPrice, whileOpen, ties, if (n == 0) 0.0 else (won * terms.payoutPct - (n - won) * (100 - terms.refundPct)) / n, above, below, a, b, when {
            n < LEAST_CONTRACTS -> BinaryVerdict.TOO_FEW
            above < ALPHA && a > terms.breakEven && b > terms.breakEven -> BinaryVerdict.ABOVE
            below < ALPHA -> BinaryVerdict.BELOW
            else -> BinaryVerdict.NOT_SHOWN
        }, violation?.message)
    }

    /** Chance of [k] or more successes in [n] trials with the chance [p]. */
    internal fun atLeast(k: Int, n: Int, p: Double): Double {
        if (k <= 0) return 1.0
        if (k > n) return 0.0
        var log = n * ln(1 - p)
        var sum = 0.0
        for (i in 0..n) {
            if (i > 0) log += ln((n - i + 1).toDouble() / i) + ln(p) - ln(1 - p)
            if (i >= k) sum += exp(log)
        }
        return sum.coerceAtMost(1.0)
    }
}
