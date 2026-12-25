package com.fot.core.p23.omega.engine

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Direction
import com.fot.core.p23.marketdata.events.BasisRisk
import com.fot.core.strategy.smc.SwingSplits

/** At their last swings the two markets did not go the same way (SMT divergence). */
data class MarketSplit(val side: Direction, val atMs: Long, val knownAtMs: Long, val chartWent: Boolean)

/** Another market next to the one on the chart. It is context and never evidence for a side. */
data class CrossMarket(
    val symbol: String, val feed: String,
    /** The end of its last finished bar that counts here. */
    val asOfMs: Long,
    val basis: BasisRisk,
    /** How much older that bar is than the last one on the chart. */
    val lateMs: Long = 0,
    /** Part of the bars of the chart for which it has one too. Markets with other trading hours have fewer. */
    val shared: Double = 1.0,
    /** The newest disagreement, or null. It is looked for only when both usually move together or against each other. */
    val split: MarketSplit? = null,
)

/** Compares the market on the chart with others, bar by bar of the same time. Nothing that ended after the last bar of the chart is read. */
object CrossMarkets {
    const val MOST = 4
    /** Bars that are compared. */
    const val BARS = 500
    /** From this correlation on two markets count as moving together, or against each other when it is negative. */
    const val ALIKE = 0.6
    /** A disagreement older than this many bars is not shown. */
    const val RECENT = 50

    fun read(x: EngineInput, others: List<MarketSeries>): List<CrossMarket> = others.asSequence()
        .filter { it.timeframe == x.series.timeframe && it.isSynthetic == x.series.isSynthetic && (it.symbol != x.series.symbol || it.feedId != x.series.feedId) }
        .distinctBy { it.symbol to it.feedId }.mapNotNull { one(x, it) }.take(MOST).toList()

    private fun one(x: EngineInput, other: MarketSeries): CrossMarket? {
        val chart = x.bars.takeLast(BARS)
        val first = chart.firstOrNull()?.openTimeEpochMs ?: return null
        val last = chart.last().openTimeEpochMs
        val bars = other.candles.asReversed().asSequence().dropWhile { it.openTimeEpochMs > last || it.openTimeEpochMs + x.barMs + other.publicationLagMs > x.asOfMs }
            .takeWhile { it.openTimeEpochMs >= first }.toList().asReversed()
        val newest = bars.lastOrNull() ?: return null
        val byTime = bars.associateBy { it.openTimeEpochMs }
        val beside = chart.map { byTime[it.openTimeEpochMs] }
        val basis = BasisRisk.of(chart, bars)
        val split = basis.correlation?.takeIf { kotlin.math.abs(it) >= ALIKE }?.let { c ->
            SwingSplits.find(chart, beside, alike = c > 0).lastOrNull { it.knownIndex >= chart.size - RECENT }
        }
        return CrossMarket(other.symbol, other.feedLabel, newest.openTimeEpochMs + x.barMs, basis, last - newest.openTimeEpochMs,
            beside.count { it != null }.toDouble() / chart.size,
            split?.let { MarketSplit(it.side, chart[it.index].openTimeEpochMs, chart[it.knownIndex].openTimeEpochMs + x.barMs, it.chartWent) })
    }
}
