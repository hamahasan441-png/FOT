package com.fot.core.p23.risk

import com.fot.core.model.Candle
import kotlin.math.abs
import kotlin.math.sqrt

/** One market of a portfolio. [weight] is its amount as a share of the capital, negative for a short. [days] are finished daily bars. */
class Holding(val symbol: String, val weight: Double, val days: List<Candle>)

/** [riskShare] is its part of the common risk; below zero it offsets others. [evenWeight] is the amount that gives every market the same risk of its own. */
class HoldingRisk(val symbol: String, val weight: Double, val volatility: Double, val riskShare: Double, val evenWeight: Double)

/**
 * What several markets risk together on one day. All values are shares of the capital, measured over [days] days.
 * [unrelated] is the risk that they would have if they did not move together. [bets] says how many unrelated
 * markets carry the same risk.
 */
class PortfolioReading(
    val lastDayMs: Long, val days: Int, val held: Boolean, val holdings: List<HoldingRisk>,
    val volatility: Double, val unrelated: Double, val bets: Double, val worstDay: Double,
    val closest: Triple<String, String, Double>,
)

sealed interface PortfolioAnswer {
    class Known(val reading: PortfolioReading) : PortfolioAnswer
    class None(val reason: String) : PortfolioAnswer
}

/**
 * Measures how far markets move together, and so what they risk as one portfolio. `PHASE07_PORTFOLIO_RISK.md`
 * has the test: this estimate was closer to the risk of the next 30 days than adding the risks up or treating
 * the markets as unrelated. It describes risk. It promises no return, and it opens and limits nothing.
 */
object PortfolioRisk {
    /** Returns that one reading uses. */
    const val DAYS = 90
    const val MIN_DAYS = 60
    /** The days may lie this far apart when some of them are missing. */
    private const val MAX_SPAN_MS = 2L * DAYS * 86_400_000L

    /** [held] is true for positions that are open now, false for markets that are only watched. */
    fun read(holdings: List<Holding>, held: Boolean): PortfolioAnswer {
        // Two sessions on one market are one amount.
        val own = holdings.groupBy { it.symbol }.map { (symbol, same) -> Holding(symbol, same.sumOf { it.weight }, same.first().days) }.filter { it.weight != 0.0 }
        if (own.size < 2) return PortfolioAnswer.None("It takes at least two different markets.")
        val times = own.map { h -> h.days.mapTo(HashSet()) { it.openTimeEpochMs } }.reduce { a, b -> a.apply { retainAll(b) } }.sorted().takeLast(DAYS + 1)
        if (times.size <= MIN_DAYS) {
            val short = own.minBy { it.days.size }
            return PortfolioAnswer.None("The markets have only ${maxOf(times.size - 1, 0)} days in common, and $MIN_DAYS are needed. ${short.symbol} has the fewest.")
        }
        if (times.last() - times.first() > MAX_SPAN_MS) return PortfolioAnswer.None("The days that these markets have in common lie too far apart.")
        val returns = own.map { h ->
            val closes = h.days.associate { it.openTimeEpochMs to it.close }
            times.zipWithNext { a, b -> closes.getValue(b) / closes.getValue(a) - 1.0 }.toDoubleArray()
        }
        val n = times.size - 1
        val means = returns.map { it.average() }
        fun covariance(i: Int, j: Int) = (0 until n).sumOf { (returns[i][it] - means[i]) * (returns[j][it] - means[j]) } / (n - 1)
        val covariances = Array(own.size) { i -> DoubleArray(own.size) { j -> covariance(i, j) } }
        val volatility = DoubleArray(own.size) { sqrt(covariances[it][it]) }
        own.indices.firstOrNull { !(volatility[it] > 1e-9) }?.let { return PortfolioAnswer.None("The price of ${own[it].symbol} did not move, so it has no risk to compare.") }

        val parts = own.indices.map { i -> own[i].weight * own.indices.sumOf { j -> covariances[i][j] * own[j].weight } }
        val variance = parts.sum()
        val alone = own.indices.map { abs(own[it].weight) * volatility[it] }
        // Opposite positions in markets that move alike can offset each other completely.
        if (variance <= 1e-12 * alone.sum() * alone.sum()) return PortfolioAnswer.None("The positions offset each other completely on these days, so the shares of the risk cannot be told.")
        val amount = own.sumOf { abs(it.weight) }
        val inverse = volatility.sumOf { 1.0 / it }
        val pairs = own.indices.flatMap { i -> (i + 1 until own.size).map { j -> Triple(own[i].symbol, own[j].symbol, covariances[i][j] / (volatility[i] * volatility[j])) } }
        return PortfolioAnswer.Known(PortfolioReading(
            lastDayMs = times.last(), days = n, held = held,
            holdings = own.indices.map { i -> HoldingRisk(own[i].symbol, own[i].weight, volatility[i], parts[i] / variance, (if (own[i].weight < 0) -1 else 1) * amount / volatility[i] / inverse) }
                .sortedByDescending { it.riskShare },
            volatility = sqrt(variance), unrelated = sqrt(alone.sumOf { it * it }),
            bets = minOf(alone.sum() * alone.sum() / variance, own.size.toDouble()),
            worstDay = (0 until n).minOf { d -> own.indices.sumOf { own[it].weight * returns[it][d] } },
            closest = pairs.maxBy { abs(it.third) },
        ))
    }
}
