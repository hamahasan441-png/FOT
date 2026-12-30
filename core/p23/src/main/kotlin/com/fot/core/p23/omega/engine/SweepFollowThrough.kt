package com.fot.core.p23.omega.engine

import com.fot.core.model.Direction

enum class SweepStage(val label: String) {
    WATCH("Watching"), CONFIRMED("Confirmed"), INVALIDATED("Invalidated"), EXPIRED("Expired")
}

/** A stable key uses source times, never moving indices in a paged chart. */
data class SweepKey(
    val rules: String, val feedId: String, val symbol: String, val timeframe: String,
    val datasetId: String?, val synthetic: Boolean, val pivotMs: Long, val eventMs: Long,
    val side: Direction, val kind: SweepKind,
)

/**
 * The setup starts with an existing FOT sweep. Only a later, published close can confirm it.
 * [eligibleMs] is the earliest time one could look for an executable quote, before additional latency.
 * It does not imply a fill. A gap or a new extreme invalidates the watch, even on a breakout bar.
 */
data class SweepReview(
    val key: SweepKey, val watchedMs: Long, val stage: SweepStage, val decidedMs: Long?,
    val reason: String, val confirmPrice: Double? = null, val alignedGap: Boolean = false,
) {
    val eligibleMs: Long? get() = decidedMs.takeIf { stage == SweepStage.CONFIRMED }
}

/**
 * Independent, non-voting research diagnostic. Foxtrader SweepHunter inspired the five-bar
 * confirmation window. The optional Nds-style three-candle price gap is observable only at
 * the third close. Neither changes FOT's original sweep detector or issues an order.
 */
internal object SweepFollowThrough {
    const val VERSION = "fot-sweep-follow-1"
    private const val WINDOW = 5

    fun review(x: EngineInput, event: SweepEvent): SweepReview {
        val key = with(x.series) {
            SweepKey(VERSION, feedId, symbol, timeframe.label, datasetId, isSynthetic,
                event.levelMs, event.atMs, event.side, event.kind)
        }
        val watched = event.knownMs + x.series.publicationLagMs
        val initial = x.bars[event.index]
        val upward = event.side == Direction.LONG
        val last = event.index + WINDOW
        for (i in event.index + 1..minOf(last, x.bars.lastIndex)) {
            val bar = x.bars[i]
            val known = x.closeMs(i) + x.series.publicationLagMs
            if (bar.openTimeEpochMs != x.closeMs(i - 1)) {
                return SweepReview(key, watched, SweepStage.INVALIDATED, known, "Missing bar during confirmation")
            }
            if (if (upward) bar.low < event.extreme else bar.high > event.extreme) {
                return SweepReview(key, watched, SweepStage.INVALIDATED, known, "Price crossed the sweep extreme")
            }
            if (if (upward) bar.close > initial.high else bar.close < initial.low) {
                val prior = x.bars[i - 2]
                val gap = x.closeMs(i - 2) == x.bars[i - 1].openTimeEpochMs &&
                    if (upward) bar.low > prior.high else bar.high < prior.low
                return SweepReview(key, watched, SweepStage.CONFIRMED, known,
                    "Close beyond the sweep bar" + if (gap) " with a three-bar price gap" else "", bar.close, gap)
            }
        }
        return if (last > x.bars.lastIndex) {
            SweepReview(key, watched, SweepStage.WATCH, null, "Waiting for a close beyond the sweep bar")
        } else {
            SweepReview(key, watched, SweepStage.EXPIRED, x.closeMs(last) + x.series.publicationLagMs, "No confirming close in five bars")
        }
    }
}
