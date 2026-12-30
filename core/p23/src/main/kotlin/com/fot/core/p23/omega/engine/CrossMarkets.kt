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
        .filter { it.publicationLagMs >= 0L && it.timeframe == x.series.timeframe && it.isSynthetic == x.series.isSynthetic && (it.symbol != x.series.symbol || it.feedId != x.series.feedId) }
        .distinctBy { it.symbol to it.feedId }.mapNotNull { one(x, it) }.take(MOST).toList()

    private fun one(x: EngineInput, other: MarketSeries): CrossMarket? {
        // A recent split needs its own trailing correlation window, ending at confirmation.
        // Leave the market summary on its current window, including any subsequent change of regime.
        val window = x.bars.takeLast(BARS + RECENT)
        val first = window.firstOrNull()?.openTimeEpochMs ?: return null
        val last = window.last().openTimeEpochMs
        val knownThrough = Math.subtractExact(x.asOfMs, other.publicationLagMs)
        val through = minOf(last, Math.subtractExact(knownThrough, x.barMs))
        val peer = other.candles.asReversed().asSequence().dropWhile { it.openTimeEpochMs > through }
            .takeWhile { it.openTimeEpochMs >= first }.toList().asReversed()
        val chart = window.takeLast(BARS)
        val bars = peer.dropWhile { it.openTimeEpochMs < chart.first().openTimeEpochMs }
        val newest = bars.lastOrNull() ?: return null
        val byTime = peer.associateBy { it.openTimeEpochMs }
        val beside = window.map { byTime[it.openTimeEpochMs] }
        val basis = BasisRisk.of(chart, bars)
        val split = listOf(true, false).flatMap { alike ->
            SwingSplits.find(window, beside, alike).filter { it.knownIndex >= window.size - RECENT }.map { it to alike }
        }.sortedByDescending { it.first.knownIndex }.firstOrNull { (candidate, alike) ->
            val end = candidate.knownIndex + 1
            val start = maxOf(0, end - BARS)
            val then = BasisRisk.of(window.subList(start, end), beside.subList(start, end).filterNotNull())
            val c = then.correlation ?: return@firstOrNull false
            if (alike) c >= ALIKE else c <= -ALIKE
        }?.first
        return CrossMarket(other.symbol, other.feedLabel, newest.openTimeEpochMs + x.barMs, basis, last - newest.openTimeEpochMs,
            beside.takeLast(BARS).count { it != null }.toDouble() / chart.size,
            split?.let { MarketSplit(it.side, window[it.index].openTimeEpochMs, window[it.knownIndex].openTimeEpochMs + x.barMs +
                maxOf(x.series.publicationLagMs, other.publicationLagMs), it.chartWent) })
    }
}
