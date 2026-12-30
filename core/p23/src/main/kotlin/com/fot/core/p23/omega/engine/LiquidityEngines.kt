package com.fot.core.p23.omega.engine

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.strategy.smc.SmcDetector
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.LiquidityHeatmapResult
import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Orders that the book really shows, and prices where orders may lie because many traders see the same swing. The two are never mixed. */
data class LiquidityReading(
    val visible: VisibleLiquidity?,
    /** Swings whose far side was not traded yet. Orders there are a guess. */
    val inferred: List<InferredLiquidity>,
    val bookNote: String,
    val depthHistory: String? = null,
)
data class VisibleLiquidity(val atMs: Long, val bestBid: Double, val bestAsk: Double, val spreadPct: Double, val bidDepth: Double, val askDepth: Double, /** -1 to 1. */ val imbalance: Double, val walls: List<Pair<Double, Direction>>)
data class InferredLiquidity(val price: Double, val above: Boolean, val swings: Int, val sinceMs: Long)

object LiquidityEngine : OmegaEngine<LiquidityReading>(EngineId.LIQUIDITY, 2, setOf(Need.BARS), 60) {
    /** Visible size recovered at the same price and side. This cannot identify the trader or the cause. */
    internal fun depthHistory(book: LiquidityHeatmapResult, at: Long): String? {
        if (!book.historyAvailable || !book.observedBookEventsOnly || book.frames.size < 2 ||
            book.frames.any { !it.isObservedBookEvent || it.timestampMs > at } || book.frames.last().timestampMs != at) return null
        val migration = book.migration ?: return null
        val depleted = mutableMapOf<Pair<AggressorSide, BigDecimal>, Long>()
        var restored = 0
        for (c in book.changes) {
            if (!c.observed || c.toTimestampMs > at) continue
            val key = c.side to c.price.stripTrailingZeros()
            // Do not infer replenishment from prices that left and re-entered the depth window.
            if (c.previousSize.signum() == 0 || c.newSize.signum() == 0) depleted.remove(key)
            else if (c.newSize < c.previousSize) depleted[key] = c.toTimestampMs
            else if (c.newSize > c.previousSize && depleted.remove(key) == c.fromTimestampMs) restored++
        }
        fun shift(a: BigDecimal?, b: BigDecimal?) =
            if (a == null || b == null) "unknown" else priceText((b - a).toDouble())
        return "Depth centre change, bid ${shift(migration.fromBidCenter, migration.toBidCenter)}, ask ${shift(migration.fromAskCenter, migration.toAskCenter)}. " +
            "Visible refills: $restored over ${book.frames.size} snapshots. Intent unknown."
    }

    private const val SIDE = 5
    override val watches get() = setOf(Need.BARS, Need.BOOK)

    override fun compute(x: EngineInput): Computed<LiquidityReading> {
        val bars = x.bars
        val unit = atr(bars).last()?.takeIf { it > 0 } ?: throw NotNow("The price does not move.")
        // A swing is untouched when no later bar went beyond it.
        var high = -Double.MAX_VALUE; var low = Double.MAX_VALUE
        val highs = DoubleArray(bars.size); val lows = DoubleArray(bars.size)
        for (i in bars.indices.reversed()) { highs[i] = high; lows[i] = low; high = max(high, bars[i].high); low = min(low, bars[i].low) }
        val open = SmcDetector.findSwings(bars, SIDE).filter { if (it.isHigh) highs[it.index] <= it.price else lows[it.index] >= it.price }
        val pools = listOf(true, false).flatMap { above ->
            val groups = ArrayList<MutableList<Int>>()
            val list = open.filter { it.isHigh == above }.sortedBy { it.price }
            list.forEachIndexed { k, s -> if (k > 0 && s.price - list[k - 1].price <= 0.15 * unit) groups.last() += k else groups += mutableListOf(k) }
            groups.map { g -> val s = g.map { list[it] }; InferredLiquidity(if (above) s.maxOf { it.price } else s.minOf { it.price }, above, s.size, bars[s.minOf { it.index }].openTimeEpochMs) }
        }.sortedBy { abs(it.price - bars.last().close) }.take(12)
        val dom = x.flow?.dom?.takeIf { it.available && it.timestampMs <= x.asOfMs }
        val visible = dom?.let { d ->
            val mid = d.midPrice!!.toDouble()
            VisibleLiquidity(d.timestampMs, d.bestBid!!.toDouble(), d.bestAsk!!.toDouble(), 100 * d.spread!!.toDouble() / mid, d.totalBidDepth.toDouble(), d.totalAskDepth.toDouble(), d.depthImbalance ?: 0.0,
                x.flow.heatmap.wallHypotheses.map { it.price.toDouble() to if (it.price.toDouble() < mid) Direction.LONG else Direction.SHORT })
        }
        val out = ArrayList<Evidence>()
        if (visible != null && visible.atMs <= x.asOfMs) {
            val lean = visible.imbalance
            out += evidence(x, "BOOK", if (lean > 0.2) Direction.LONG else if (lean < -0.2) Direction.SHORT else Direction.NEUTRAL, min(0.4, abs(lean) / 2), Family.BOOK, visible.atMs, visible.atMs,
                "Near the price the book holds more ${if (lean >= 0) "buyers" else "sellers"} (${"%.0f".format(java.util.Locale.ROOT, 100 * abs(lean))} %). Orders in a book can be taken back at once.", certainty = Certainty.TENTATIVE)
        }
        pools.filter { it.swings >= 2 }.take(2).forEach { p ->
            out += evidence(x, "EQUAL_SWINGS", Direction.NEUTRAL, 0.3, Family.LEVEL, p.sinceMs, x.closeMs(bars.lastIndex), "${p.swings} swings end near ${priceText(p.price)}. Orders may lie beyond it; nobody has seen them.", p.price)
        }
        val note = if (visible != null) "The book of one exchange, not of the whole market." else x.flow?.dom?.reason ?: "No order book for this market."
        val history = visible?.let { depthHistory(x.flow!!.heatmap, it.atMs) }
        return Computed(LiquidityReading(visible, pools, note, history), out,
            "Orders beyond a swing are a guess. Only the book shows real ones, and only some of them.")
    }
}

enum class SweepKind(val label: String) { SWEEP("Sweep"), FAILED_BREAKOUT("Failed breakout"), RECLAIM("Reclaim") }

/** [side] is where the price turned to. [extreme] is the end of the move beyond the level. */
data class SweepEvent(val kind: SweepKind, val side: Direction, val levelMs: Long, val atMs: Long, val knownMs: Long, val level: Double, val extreme: Double, val index: Int, val barsBeyond: Int)
data class SweepReading(val events: List<SweepEvent>, val reviews: List<SweepReview> = emptyList())

/**
 * A sweep goes beyond a swing and closes back inside the same bar. A failed breakout closes beyond it and comes back
 * within a few bars. A reclaim comes back later and stays for several closes.
 */
object SweepEngine : OmegaEngine<SweepReading>(EngineId.SWEEPS, 1, setOf(Need.BARS), 60) {
    private const val SIDE = 3
    private const val FAIL_BARS = 5
    private const val HOLD = 3
    private const val MAX_AGE = 200

    internal fun find(bars: List<Candle>, barMs: Long): List<SweepEvent> {
        val out = ArrayList<SweepEvent>()
        for (s in SmcDetector.findSwings(bars, SIDE)) {
            val up = s.isHigh
            fun beyond(p: Double) = if (up) p > s.price else p < s.price
            var brokeAt = -1
            var extreme = s.price
            var inside = 0
            for (j in s.index + SIDE + 1..min(bars.lastIndex, s.index + MAX_AGE)) {
                val b = bars[j]
                val far = if (up) b.high else b.low
                if (brokeAt < 0) {
                    if (!beyond(far)) continue
                    if (beyond(b.close)) { brokeAt = j; extreme = far; continue }
                    out += SweepEvent(SweepKind.SWEEP, if (up) Direction.SHORT else Direction.LONG, bars[s.index].openTimeEpochMs, b.openTimeEpochMs, b.openTimeEpochMs + barMs, s.price, far, j, 0)
                    break
                }
                extreme = if (up) max(extreme, far) else min(extreme, far)
                if (beyond(b.close)) { inside = 0; continue }
                inside++
                val away = j - brokeAt
                if (away <= FAIL_BARS) {
                    out += SweepEvent(SweepKind.FAILED_BREAKOUT, if (up) Direction.SHORT else Direction.LONG, bars[s.index].openTimeEpochMs, b.openTimeEpochMs, b.openTimeEpochMs + barMs, s.price, extreme, j, away)
                    break
                }
                if (inside == HOLD) {
                    out += SweepEvent(SweepKind.RECLAIM, if (up) Direction.SHORT else Direction.LONG, bars[s.index].openTimeEpochMs, b.openTimeEpochMs, b.openTimeEpochMs + barMs, s.price, extreme, j, away)
                    break
                }
            }
        }
        return out.sortedWith(compareBy({ it.knownMs }, { it.levelMs }, { it.level }))
    }

    override fun compute(x: EngineInput): Computed<SweepReading> {
        val events = find(x.bars, x.barMs)
        val out = ArrayList<Evidence>()
        for (e in events.takeLast(4)) {
            val age = x.bars.lastIndex - e.index
            val gone = x.bars.subList(e.index + 1, x.bars.size).any { if (e.side == Direction.SHORT) it.close > e.extreme else it.close < e.extreme }
            if (age > 20 || gone) continue
            val base = when (e.kind) { SweepKind.SWEEP -> 0.45; SweepKind.FAILED_BREAKOUT -> 0.55; SweepKind.RECLAIM -> 0.4 }
            out += evidence(x, e.kind.name, e.side, base * (1 - age / 30.0), Family.LEVEL, e.atMs, e.knownMs, "${e.kind.label} at ${priceText(e.level)}. The price turned ${sideWord(e.side)}.", e.level, e.extreme)
        }
        // Preserve the registered engine's original evidence and its vote. Reviews are context only.
        val recent = events.takeLast(40)
        val reviews = recent.filter { it.kind != SweepKind.RECLAIM }.map { SweepFollowThrough.review(x, it) }
        return Computed(SweepReading(recent, reviews), out, "On real crypto candles from 2018 to 2024 the price turned after sweeps no more often than by luck.")
    }

    /** The evidence of an event, for engines that build on it. */
    internal fun idOf(x: EngineInput, e: SweepEvent) = Evidence.idOf(id, e.kind.name, "${x.series.feedId}|${x.series.symbol}|${x.series.timeframe.label}", e.atMs, e.level)
}

enum class AuctionState(val label: String) {
    INSIDE("Inside the last value area"), ACCEPTED_ABOVE("Accepted above"), ACCEPTED_BELOW("Accepted below"), REJECTED_ABOVE("Rejected above"), REJECTED_BELOW("Rejected below"), TESTING_ABOVE("Testing above"), TESTING_BELOW("Testing below"),
}
data class AuctionReading(
    val state: AuctionState, val previous: ValueView,
    /** Closes in a row outside of the last value area. */
    val closesOutside: Int,
    /** How far the centre of volume moved from day to day, newest first, as a share of the width of the value area. */
    val migration: List<Double>,
)

object AuctionEngine : OmegaEngine<AuctionReading>(EngineId.AUCTION, 1, setOf(Need.BARS, Need.VOLUME), 60) {
    /** So many closes in a row beyond the value area count as acceptance. */
    const val ACCEPT = 3
    private const val LOOK_BACK = 12

    override fun compute(x: EngineInput): Computed<AuctionReading> {
        val done = ProfileEngine.days(x).second
        val p = done.firstOrNull() ?: throw NotNow("There is no finished day yet.")
        val today = x.bars.filter { it.openTimeEpochMs >= p.toMs }
        if (today.isEmpty()) throw NotNow("The new day has no finished bar yet.")
        val last = today.last()
        fun outside(b: Candle, above: Boolean) = if (above) b.close > p.high else b.close < p.low
        val above = outside(last, true); val below = outside(last, false)
        val run = if (above || below) today.takeLastWhile { outside(it, above) }.size else 0
        val near = today.takeLast(LOOK_BACK)
        val state = when {
            run >= ACCEPT -> if (above) AuctionState.ACCEPTED_ABOVE else AuctionState.ACCEPTED_BELOW
            above -> AuctionState.TESTING_ABOVE
            below -> AuctionState.TESTING_BELOW
            // It was outside a moment ago and came back.
            near.any { it.high > p.high } && near.indexOfLast { it.high > p.high } > near.indexOfLast { it.low < p.low } -> AuctionState.REJECTED_ABOVE
            near.any { it.low < p.low } -> AuctionState.REJECTED_BELOW
            else -> AuctionState.INSIDE
        }
        val migration = done.zipWithNext { a, b -> (a.poc - b.poc) / (b.high - b.low).coerceAtLeast(1e-12) }
        val now = x.closeMs(x.bars.lastIndex)
        val (side, clarity) = when (state) {
            AuctionState.ACCEPTED_ABOVE -> Direction.LONG to 0.5; AuctionState.ACCEPTED_BELOW -> Direction.SHORT to 0.5
            AuctionState.REJECTED_ABOVE -> Direction.SHORT to 0.4; AuctionState.REJECTED_BELOW -> Direction.LONG to 0.4
            else -> Direction.NEUTRAL to 0.2
        }
        return Computed(AuctionReading(state, p, run, migration), listOf(evidence(x, "AUCTION", side, clarity, Family.VALUE, last.openTimeEpochMs, now, "${state.label} of the value area ${priceText(p.low)} to ${priceText(p.high)}.",
            if (state in setOf(AuctionState.ACCEPTED_ABOVE, AuctionState.REJECTED_ABOVE)) p.high else if (side == Direction.NEUTRAL) p.poc else p.low, if (side == Direction.NEUTRAL) null else p.poc)),
            "The value area is made of bars, so its edges are not exact.")
    }
}

/** Traders who may be caught on the wrong side. It is a guess from the way the price moved; no one can see their orders. */
data class TrapCandidate(val side: Direction, val atMs: Long, val knownMs: Long, val level: Double, val extreme: Double, /** What speaks for it, 1 to 4. */ val signs: List<String>)
data class TrapReading(val candidates: List<TrapCandidate>)

object TrapEngine : OmegaEngine<TrapReading>(EngineId.TRAPS, 1, setOf(Need.BARS), 60) {
    override fun compute(x: EngineInput): Computed<TrapReading> {
        val bars = x.bars
        val ranges = atr(bars)
        val found = ArrayList<Pair<TrapCandidate, SweepEvent>>()
        for (e in SweepEngine.find(bars, x.barMs)) {
            if (e.kind == SweepKind.RECLAIM) continue
            val unit = ranges[e.index]?.takeIf { it > 0 } ?: continue
            val b = bars[e.index]
            val long = e.side == Direction.LONG
            val signs = ArrayList<String>()
            if (e.kind == SweepKind.FAILED_BREAKOUT) signs += "A close beyond the level was taken back after ${e.barsBeyond} bar(s)"
            if ((if (long) b.close - b.open else b.open - b.close) > 0.5 * unit) signs += "The bar that came back is large"
            val from = max(0, e.index - e.barsBeyond)
            val stretch = bars.subList(from, e.index + 1)
            // Those who bought the breakout are on the wrong side now.
            if (x.series.volumeAvailable && x.volumeProxy == null && stretch.all { it.boughtVolume != null }) {
                val lean = stretch.sumOf { 2 * it.boughtVolume!! - it.volume } / stretch.sumOf { it.volume }.coerceAtLeast(1e-12)
                if (if (long) lean < -0.1 else lean > 0.1) signs += "Market orders went the way of the breakout"
            }
            val usual = bars.subList(max(0, from - 20), from).map { it.volume }.takeIf { it.size >= 10 }?.average()
            if (x.series.volumeAvailable && usual != null && usual > 0 && stretch.maxOf { it.volume } > 1.5 * usual) signs += x.volumeProxy?.let { "$it rose during the breakout" } ?: "The breakout had much volume"
            if (signs.size >= 2) found += TrapCandidate(e.side, e.atMs, e.knownMs, e.level, e.extreme, signs) to e
        }
        val out = found.takeLast(2).filter { (c, e) ->
            bars.lastIndex - e.index <= 20 && bars.subList(e.index + 1, bars.size).none { if (c.side == Direction.SHORT) it.close > c.extreme else it.close < c.extreme }
        }.map { (c, e) ->
            evidence(x, "TRAP", c.side, min(0.65, 0.25 + 0.1 * c.signs.size), Family.LEVEL, c.atMs, c.knownMs, "Perhaps a trap at ${priceText(c.level)}: ${c.signs.joinToString("; ").lowercase()}.", c.level, c.extreme, parents = listOf(SweepEngine.idOf(x, e)))
        }
        return Computed(TrapReading(found.map { it.first }.takeLast(20)), out, "A trap is a story about other traders. The price alone cannot prove it.")
    }
}
