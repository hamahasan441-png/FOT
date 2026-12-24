package com.fot.core.p23.quant.pattern

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.quant.level.LevelStudy
import kotlin.math.abs
import kotlin.math.sign

/** One market of a study. */
class PatternMarket(val series: MarketSeries, val costs: ExecutionCosts)

/** A pattern in the market with this place in the study. */
class PatternCase(val market: Int, val event: PatternEvent)

/**
 * What followed a pattern in one part of the history. [right] is the share of cases in which the price went its way
 * first, and [usual] the same share for all bars of that part, in the directions of the cases.
 */
class PatternPart(val cases: Int, val right: Double, val usual: Double) {
    val edge: Double get() = right - usual
}

class KnownPatternResult(
    val kind: KnownPattern,
    /** Cases for every 1,000 bars. */
    val frequency: Double,
    /** Bars between the last corner and the close that made the pattern known; the middle value. */
    val delay: Int,
    val first: PatternPart,
    val later: PatternPart,
    /** Range of the edge of the later part, 95 percent, from resampled blocks. */
    val range: Pair<Double, Double>?,
    /** Moves after the pattern in its direction, in average ranges: 10, 50 and 90 percent of the later cases stay below. */
    val moves: List<Double>,
    /** Share of shifted copies of the later cases with an edge at least as large in the direction of the earlier part. */
    val shiftedP: Double,
    /** What is left of the edge against bars that came after the same last moves. */
    val sameMoves: Double,
    /** Share of right cases that pays for the costs. */
    val needed: Double,
    /** Edge of all cases of a market, for every market with enough of them. */
    val markets: List<Double>,
    /** The newest case. */
    val last: PatternCase,
) {
    val enough: Boolean get() = first.cases >= PatternStudy.MIN_FIRST && later.cases >= PatternStudy.MIN_LATER
    /** [compared] is the number of patterns with enough cases. A pattern can also hold against its claim. */
    fun holds(compared: Int): Boolean = enough && first.edge * later.edge > 0 && shiftedP * compared < 0.05
    /** The last moves alone tell the same. */
    val explained: Boolean get() = sameMoves * later.edge <= 0 || abs(sameMoves) < abs(later.edge) / 2
    val against: Boolean get() = later.edge < 0
    /** Trades in the better direction would have earned more than their costs in the later part. */
    val pays: Boolean get() = (if (against) 1 - later.right else later.right) > needed
}

class KnownPatternReport(
    val size: Int,
    val markets: List<MarketSeries>,
    /** Every pattern that came at least once, the ones with enough cases first. */
    val results: List<KnownPatternResult>,
    /** Patterns that became known in the last [size] bars of their market. */
    val now: List<PatternCase>,
    val tried: List<String>,
) {
    val tested: List<KnownPatternResult> get() = results.filter { it.enough }
    val held: List<KnownPatternResult> get() = tested.filter { it.holds(tested.size) }
}

/**
 * Asks of every pattern with a name whether the price did what the pattern claims, more often than usual. All are
 * measured alike: from the next open, which of two prices came first, the one [LevelStudy.TARGET_ATR] average ranges in
 * the direction of the pattern or the one as far against it. A fair price gives one half, whatever the volatility does, and
 * a trend of the market is taken out. The earlier part says in which direction a pattern worked, the later one tests that.
 *
 * Several markets give more cases, but they often move together. So a shifted copy moves the cases of all of them by the
 * same time, and what they have in common stays in every copy.
 */
object KnownPatternStudy {
    const val MIN_BARS = 2_000
    const val TARGET = LevelStudy.TARGET_ATR
    /** Bars after which a case without a result counts as one half. */
    private const val WAIT = 100
    private const val SEED = 20_261_223L
    /** Bars until the first average range and the first long move are known. */
    private const val START = 60

    /** 1 when the price of a bar went up first, 0 when it went down first, and the bar that showed it. */
    internal class Races(series: MarketSeries, range: DoubleArray) {
        val up = DoubleArray(series.candles.size) { Double.NaN }
        val end = IntArray(series.candles.size) { Int.MAX_VALUE }

        init {
            val c = series.candles
            for (t in START until c.size - 1) {
                if (!(range[t] > 0)) continue
                val high = c[t + 1].open + TARGET * range[t]
                val low = c[t + 1].open - TARGET * range[t]
                for (j in t + 1 until minOf(c.size, t + 1 + WAIT)) {
                    val rose = c[j].high >= high
                    val fell = c[j].low <= low
                    // Inside one bar nobody knows which price came first.
                    if (rose || fell || j == t + WAIT) { up[t] = if (rose == fell) 0.5 else if (rose) 1.0 else 0.0; end[t] = j; break }
                }
            }
        }
    }

    /** One market on the time axis of all markets, where the later part starts at [cut]. */
    private class Row(val market: PatternMarket, times: LongArray, cut: Int, size: Int, stop: () -> Boolean) {
        val candles = market.series.candles
        val events = KnownPatterns.find(candles, size, stop)
        val range = KnownPatterns.ranges(candles)
        private val races = Races(market.series, range)
        val place = IntArray(candles.size).also { p -> var at = 0; for (i in candles.indices) { while (times[at] < candles[i].openTimeEpochMs) at++; p[i] = at } }
        /** The result by the place on the axis. */
        val up = DoubleArray(times.size) { Double.NaN }.also { u -> for (i in candles.indices) u[place[i]] = races.up[i] }
        /** The bars of the earlier and of the later part. A result that was not known at the end of the earlier part belongs to neither. */
        val parts = listOf(candles.indices.filter { !races.up[it].isNaN() && place[races.end[it]] < cut }, candles.indices.filter { !races.up[it].isNaN() && place[it] >= cut })
        val usual = parts.map { part -> if (part.isEmpty()) 0.5 else part.sumOf { races.up[it] } / part.size }
        val part = IntArray(candles.size) { -1 }.also { p -> parts.forEachIndexed { number, bars -> bars.forEach { p[it] = number } } }
        fun result(bar: Int) = races.up[bar]

        /** For every bar: the usual share of rises after a last bar and a last [TimingStudy.HORIZON] bars like its own, inside its part. */
        val sameMoves = DoubleArray(candles.size) { Double.NaN }.also { out ->
            fun moved(t: Int, bars: Int) = (candles[t].close - candles[t - bars].close) / range[t]
            val known = parts.firstOrNull { it.isNotEmpty() } ?: return@also
            val limits = listOf(1, TimingStudy.HORIZON).map { bars -> known.map { moved(it, bars) }.sorted().let { bars to (it[it.size / 3] to it[it.size * 2 / 3]) } }
            fun cell(t: Int) = limits.fold(0) { sum, (bars, limit) -> val m = moved(t, bars); 3 * sum + if (m < limit.first) 0 else if (m > limit.second) 2 else 1 }
            for (bars in parts) bars.groupBy(::cell).values.forEach { own -> val mean = own.sumOf { races.up[it] } / own.size; own.forEach { out[it] = mean } }
        }

        fun move(t: Int) = if (t + 1 + TimingStudy.HORIZON < candles.size) (candles[t + 1 + TimingStudy.HORIZON].open - candles[t + 1].open) / range[t] else Double.NaN
    }

    /** Null when the history is too short. */
    fun run(series: MarketSeries, size: Int, costs: ExecutionCosts, stop: () -> Boolean = { false }): KnownPatternReport? = run(listOf(PatternMarket(series, costs)), size, stop)

    /** The same with the cases of several markets together. A market with a short history is left out; null when none remains. */
    fun run(markets: List<PatternMarket>, size: Int, stop: () -> Boolean = { false }): KnownPatternReport? {
        val used = markets.filter { it.series.candles.size >= MIN_BARS }
        if (used.isEmpty()) return null
        val times = used.flatMapTo(java.util.TreeSet<Long>()) { m -> m.series.candles.map { it.openTimeEpochMs } }.toLongArray()
        val cut = START + ((times.size - START) * TimingStudy.FIRST_SHARE).toInt()
        val rows = used.map { Row(it, times, cut, size, stop) }
        val lastPlace = rows.maxOf { row -> row.parts[1].lastOrNull()?.let { row.place[it] } ?: cut }
        val cases = rows.flatMapIndexed { m, row -> row.events.map { PatternCase(m, it) } }.sortedBy { rows[it.market].place[it.event.knownAt] }
        fun side(c: PatternCase) = if (c.event.up) 1.0 else -1.0
        val bars = used.sumOf { it.series.candles.size }
        val results = cases.groupBy { it.event.kind }.map { (kind, all) ->
            if (stop()) throw InterruptedException("Stopped.")
            fun own(number: Int) = all.filter { rows[it.market].part[it.event.knownAt] == number }
            fun part(own: List<PatternCase>, number: Int): PatternPart {
                fun share(up: (PatternCase) -> Double) = own.sumOf { if (it.event.up) up(it) else 1 - up(it) } / own.size
                return if (own.isEmpty()) PatternPart(0, 0.5, 0.5) else PatternPart(own.size, share { rows[it.market].result(it.event.knownAt) }, share { rows[it.market].usual[number] })
            }
            fun edge(c: PatternCase, number: Int) = side(c) * (rows[c.market].result(c.event.knownAt) - rows[c.market].usual[number])
            val before = own(0)
            val first = part(before, 0)
            val after = own(1)
            val later = part(after, 1)
            val moves = after.map { side(it) * rows[it.market].move(it.event.knownAt) }.filterNot { it.isNaN() }.sorted()
            val needed = all.filter { rows[it.market].part[it.event.knownAt] >= 0 }.map { c -> val row = rows[c.market]; LevelStudy.cost(row.market.costs, row.candles[c.event.knownAt].close) / (2 * TARGET * row.range[c.event.knownAt]) }.sorted()
            KnownPatternResult(kind, all.size * 1_000.0 / bars, all.map { it.event.delay }.sorted().let { it[it.size / 2] }, first, later,
                if (after.size < PatternStudy.MIN_LATER) null else BlockBootstrap.meanRange(DoubleArray(after.size) { edge(after[it], 1) }, 0.025, 1_000, SEED), if (moves.isEmpty()) emptyList() else listOf(0.1, 0.5, 0.9).map { moves[(moves.lastIndex * it).toInt()] },
                shifted(after.map { c -> Shifted(rows[c.market].up, rows[c.market].place[c.event.knownAt], side(c), rows[c.market].usual[1]) }, cut, lastPlace, later.edge, sign(first.edge)),
                if (after.isEmpty()) 0.0 else after.sumOf { side(it) * rows[it.market].let { row -> row.result(it.event.knownAt) - row.sameMoves[it.event.knownAt] } } / after.size,
                0.5 + if (needed.isEmpty()) 0.0 else needed[needed.size / 2],
                rows.indices.mapNotNull { m -> (before.filter { it.market == m }.map { edge(it, 0) } + after.filter { it.market == m }.map { edge(it, 1) }).takeIf { it.size >= PatternStudy.MIN_FIRST }?.average() }, all.last())
        }.sortedWith(compareByDescending<KnownPatternResult> { it.enough }.thenBy { it.kind.ordinal })
        // Markets together are another test than one of them alone.
        val where = if (used.size == 1) "" else used.map { it.series.symbol }.sorted().joinToString("+", ":")
        return KnownPatternReport(size, used.map { it.series }, results, cases.filter { it.event.knownAt >= rows[it.market].candles.size - size },
            results.filter { it.enough }.map { "known:${it.kind}:${if (it.kind.sized) size else 0}:$TARGET:$WAIT$where" })
    }

    private class Shifted(val up: DoubleArray, val place: Int, val side: Double, val usual: Double)

    /**
     * Moves all cases together around the end of the later part. That keeps their spacing and their directions. A short
     * way is left out: a start just before the end of a pattern sees the move that made it, and one just after it sees
     * the same moves again.
     */
    private fun shifted(cases: List<Shifted>, from: Int, last: Int, found: Double, direction: Double): Double {
        val n = last - from + 1
        val near = maxOf(1, n / 20)
        if (cases.size < 2 || n < 100 || direction == 0.0) return 1.0
        var stronger = 0
        var copies = 0
        for (by in near..n - near step maxOf(1, n / 2_000)) {
            copies++
            var sum = 0.0
            var count = 0
            for (c in cases) { val u = c.up[from + (c.place - from + by) % n]; if (!u.isNaN()) { sum += c.side * (u - c.usual); count++ } }
            // Results are 0, one half or 1, so many copies are exactly as strong. They count, whatever the last digit says.
            if (count == 0 || sum / count * direction >= found * direction - 1e-9) stronger++
        }
        return (stronger + 1.0) / (copies + 1)
    }
}
