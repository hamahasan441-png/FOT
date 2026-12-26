package com.fot.core.p23.omega.engine

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.quant.MarketChange
import com.fot.core.p23.quant.MarketChanges
import com.fot.core.p23.quant.VolatilityForecast
import com.fot.core.p23.quant.VolatilityModel
import com.fot.core.p23.quant.scenario.ScenarioModel
import com.fot.core.p23.quant.scenario.ScenarioReading
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/** Chances that passed their own test on later bars of this market. Without that they are null, and the answer is that nobody knows. */
data class ProbabilityReading(val up: Double?, val down: Double?, val neither: Double?, val upPrice: Double, val downPrice: Double, val aheadBars: Int, val abstains: Boolean, val why: String, val reading: ScenarioReading)

object ProbabilityEngine : OmegaEngine<ProbabilityReading>(EngineId.PROBABILITY, 1, setOf(Need.BARS), ScenarioModel.needs(AHEAD)) {
    override fun compute(x: EngineInput): Computed<ProbabilityReading> {
        val r = ScenarioModel.read(x.bars, AHEAD, x.barMs) ?: throw NotNow("There are too few bars, or the price does not move.")
        val c = r.check
        val why = when {
            c.knows -> "In ${c.cases} earlier cases the chances were better than the usual ones, and they came true as often as they said."
            c.cases < 30 -> "Only ${c.cases} earlier cases can be checked."
            !c.helps -> "In ${c.cases} earlier cases the chances were no better than the usual ones."
            else -> "The chances did not come true as often as they said."
        }
        val out = ArrayList<Evidence>()
        val now = x.closeMs(x.bars.lastIndex)
        // A direction counts only when the side itself was foretold, not only the size of the move.
        if (c.knows && c.sideHelps) {
            val lean = r.chances.up - r.chances.down
            out += evidence(x, "TESTED_CHANCE", if (lean > 0) Direction.LONG else Direction.SHORT, min(0.9, 3 * abs(lean)), Family.STATISTICS, x.bars.last().openTimeEpochMs, now,
                "Up first %.0f %%, down first %.0f %%, tested on %d cases.".format(Locale.ROOT, 100 * r.chances.up, 100 * r.chances.down, c.cases))
        }
        val shown = r.chances.takeIf { c.knows }
        return Computed(ProbabilityReading(shown?.up, shown?.down, shown?.neither, r.question.up, r.question.down, AHEAD, !c.knows, why, r), out, why)
    }
}
private const val AHEAD = 20

/** Prices that a share of the simulated paths stayed below, [bars] bars ahead. */
data class FanPoint(val bars: Int, val low: Double, val lower: Double, val middle: Double, val upper: Double, val high: Double)
/** The usual size of the move after [bars] bars as a share of the price, what says so, and how much nearer to the truth that was than the fading average. */
data class ExpectedSize(val share: Double, val bars: Int, val model: VolatilityModel, val better: Double, val cases: Int)
data class ScenarioFan(
    val points: List<FanPoint>, val paths: Int,
    /** How often the price ended inside the outer band in earlier stretches. The band says 90 %. Null with too few stretches. */
    val covered: Double?, val checks: Int,
    /** Null with too few bars. */
    val expected: ExpectedSize? = null,
) {
    /** The bands meant what they said, within the luck of so many checks. */
    val honest: Boolean? get() = covered?.let { abs(it - 0.9) <= 2 * sqrt(0.09 / checks) }
}

/**
 * Paths made of the moves of this market, scaled to the volatility of now (filtered historical simulation). The moves
 * are drawn in blocks, so calm and wild stretches stay together. How wide they go follows the volatility forecast of this
 * market when there are enough bars for one. The middle is not a forecast: the paths have no drift.
 */
object ScenarioEngine : OmegaEngine<ScenarioFan>(EngineId.SCENARIO, 2, setOf(Need.BARS), 400) {
    const val HORIZON = 20
    private const val PATHS = 400
    private const val BLOCK = 5
    private const val FADE = 0.94
    private const val MAX_CHECKS = 60

    private class Moves(val shocks: DoubleArray, val sigma: DoubleArray)

    /** The volatility of a bar is known before the bar. */
    private fun moves(r: DoubleArray): Moves {
        val sigma = DoubleArray(r.size + 1)
        var v = r.take(50).sumOf { it * it } / 50
        for (i in r.indices) { sigma[i] = sqrt(max(v, 1e-18)); v = FADE * v + (1 - FADE) * r[i] * r[i] }
        sigma[r.size] = sqrt(max(v, 1e-18))
        return Moves(DoubleArray(r.size) { r[it] / sigma[it] }, sigma)
    }

    /** Ends of the paths after each bar, sorted; from the returns before [n] only. [size] makes all of them wider or narrower. */
    private fun paths(m: Moves, n: Int, seed: Long, count: Int, size: Double): Array<DoubleArray> {
        val random = Random(seed)
        val ends = Array(HORIZON) { DoubleArray(count) }
        val from = 50
        var mean = 0.0
        for (i in from until n) mean += m.shocks[i]
        mean /= n - from
        for (p in 0 until count) {
            var v = m.sigma[n] * m.sigma[n]
            var sum = 0.0
            var at = 0
            for (h in 0 until HORIZON) {
                if (h % BLOCK == 0) at = random.nextInt(from, n - BLOCK)
                val r = (m.shocks[at + h % BLOCK] - mean) * sqrt(v)
                sum += r
                v = FADE * v + (1 - FADE) * r * r
                ends[h][p] = sum * size
            }
        }
        ends.forEach { it.sort() }
        return ends
    }
    private fun share(sorted: DoubleArray, q: Double) = sorted[(q * (sorted.size - 1)).toInt()]

    override fun compute(x: EngineInput): Computed<ScenarioFan> {
        val fan = fan(x.bars, VolatilityForecast.of(x.bars, HORIZON, x.barMs))
        val checks = fan.checks
        return Computed(fan, emptyList(), when (fan.honest) {
            null -> "Too few bars to check the bands."
            true -> "The price ended inside the outer band in ${"%.0f".format(Locale.ROOT, 100 * fan.covered!!)} % of $checks earlier stretches; the band says 90 %."
            false -> "The outer band says 90 %, but the price ended inside it in ${"%.0f".format(Locale.ROOT, 100 * fan.covered!!)} % of $checks earlier stretches. Do not trust its width."
        })
    }

    /** The fan after the last of [bars], as wide as [v] says, or as the fading average alone when it is null. */
    internal fun fan(bars: List<Candle>, v: VolatilityForecast?): ScenarioFan {
        val r = logReturns(bars)
        if (r.all { it == 0.0 }) throw NotNow("The price does not move.")
        val m = moves(r)
        val close = bars.last().close
        // The seed comes from the last bar, so the same bars always give the same picture.
        val ends = paths(m, r.size, bars.last().openTimeEpochMs, PATHS, v?.ratio ?: 1.0)
        val points = ends.mapIndexed { h, e -> FanPoint(h + 1, close * exp(share(e, 0.05)), close * exp(share(e, 0.25)), close * exp(share(e, 0.5)), close * exp(share(e, 0.75)), close * exp(share(e, 0.95))) }
        var inside = 0
        var checks = 0
        var n = r.size - HORIZON
        while (n >= 300 && checks < MAX_CHECKS) {
            // An earlier band is checked as it was then. Where no forecast was made there is nothing to check.
            val e = paths(m, n, n.toLong(), 200, if (v == null) 1.0 else v.ratios[n] ?: break)[HORIZON - 1]
            val came = (n until n + HORIZON).sumOf { r[it] }
            if (came in share(e, 0.05)..share(e, 0.95)) inside++
            checks++
            n -= HORIZON
        }
        return ScenarioFan(points, PATHS, if (checks >= 20) inside.toDouble() / checks else null, checks,
            v?.let { f -> f.scores.first { it.model == f.model }.let { ExpectedSize(f.sigma, f.ahead, f.model, it.better, it.cases) } })
    }
}

data class SentimentReading(
    /** Long minus short of large funds as a share of all contracts, its place among the reports of a year from 0 to 1, and the change since the report before. */
    val funds: Double?, val fundsRank: Double?, val fundsChange: Double?, val fundsKnownMs: Long?,
    /** Percent of small traders who are long, and the change over a day. */
    val crowdLong: Double?, val crowdChange: Double?, val crowdKnownMs: Long?,
    /** The side against an extreme crowd. It is an idea to test. */
    val against: Direction,
)

object SentimentEngine : OmegaEngine<SentimentReading>(EngineId.SENTIMENT, 1, setOf(Need.POSITIONS), 0) {
    private const val EXTREME = 80.0

    override fun compute(x: EngineInput): Computed<SentimentReading> {
        val p = x.positions
        val c = x.crowd.lastOrNull()
        val dayBefore = c?.let { now -> x.crowd.lastOrNull { it.knownMs <= now.knownMs - DAY_MS } }
        val against = when { c == null -> Direction.NEUTRAL; c.longPct >= EXTREME -> Direction.SHORT; c.shortPct >= EXTREME -> Direction.LONG; else -> Direction.NEUTRAL }
        val out = ArrayList<Evidence>()
        if (c != null && against != Direction.NEUTRAL) out += evidence(x, "CROWD_EXTREME", against, 0.3, Family.POSITIONS, c.head.eventMs, max(c.knownMs, c.head.eventMs),
            "${"%.0f".format(Locale.ROOT, max(c.longPct, c.shortPct))} % of the small traders of one source are on one side. To trade against them is an idea, not a finding.", sources = listOf(c.head.source))
        val rank = p?.rank
        if (p != null && !p.old && rank != null && (rank >= 0.95 || rank <= 0.05)) {
            val side = if ((rank >= 0.95) != p.market.inverse) Direction.LONG else Direction.SHORT
            val counted = java.time.LocalDate.parse(p.report.day.take(10)).toEpochDay() * DAY_MS
            out += evidence(x, "FUNDS_EXTREME", side, 0.2, Family.POSITIONS, min(counted, p.report.publishedAtMs), p.report.publishedAtMs, "Large funds hold more than in 95 % of the reports of a year. In the owner's test this gave no signal.", sources = listOf("cftc"))
        }
        return Computed(SentimentReading(p?.net, rank, p?.before?.let { p.net - it.net }, p?.report?.publishedAtMs, c?.longPct, dayBefore?.let { c.longPct - it.longPct }, c?.knownMs, against), out,
            "The values count from the time when they were public. " + (if (p?.old == true) "The report of the funds is old. " else "") + "Members of one site or one kind of fund are not the market.")
    }
}

data class ShiftReading(
    /** How far the last bar is from usual, in robust standard deviations: its move, its range, its volume. */
    val moveZ: Double, val rangeZ: Double, val volumeZ: Double?,
    val anomaly: Boolean,
    /** Largest distance between the distributions of the recent and the earlier returns, and its chance when nothing changed. */
    val distance: Double, val pValue: Double,
    val changes: List<MarketChange>,
) { val shifted: Boolean get() = pValue < 0.01 || changes.any { it.unusual } }

object ShiftEngine : OmegaEngine<ShiftReading>(EngineId.SHIFT, 1, setOf(Need.BARS), 300) {
    private const val RECENT = 100
    private const val FAR = 6.0

    private fun robustZ(all: List<Double>): Double {
        val before = all.dropLast(1).sorted()
        val middle = before[before.size / 2]
        val usual = before.map { abs(it - middle) }.sorted()[before.size / 2] * 1.4826
        return if (usual > 0) (all.last() - middle) / usual else 0.0
    }

    /** Kolmogorov and Smirnov: distance and the usual approximation of its chance. */
    internal fun compare(a: DoubleArray, b: DoubleArray): Pair<Double, Double> {
        val x = a.sortedArray(); val y = b.sortedArray()
        var i = 0; var j = 0; var d = 0.0
        while (i < x.size && j < y.size) {
            val v = min(x[i], y[j])
            while (i < x.size && x[i] <= v) i++
            while (j < y.size && y[j] <= v) j++
            d = max(d, abs(i.toDouble() / x.size - j.toDouble() / y.size))
        }
        val n = sqrt(x.size.toDouble() * y.size / (x.size + y.size))
        val l = (n + 0.12 + 0.11 / n) * d
        if (l < 0.2) return d to 1.0
        var p = 0.0
        for (k in 1..100) p += (if (k % 2 == 1) 2 else -2) * exp(-2.0 * k * k * l * l)
        return d to p.coerceIn(0.0, 1.0)
    }

    override fun compute(x: EngineInput): Computed<ShiftReading> {
        val bars = x.bars
        val r = logReturns(bars)
        val part = bars.takeLast(RECENT + 1)
        val move = robustZ(r.takeLast(RECENT + 1))
        val range = robustZ(part.map { (it.high - it.low) / it.close })
        val volume = if (x.series.volumeAvailable) robustZ(part.map { it.volume }) else null
        // Volatility comes in waves, so the returns of a wild week always look different. Scaled returns show a change of kind.
        var v = r.take(50).sumOf { it * it } / 50
        val scaled = DoubleArray(r.size) { i -> val z = r[i] / sqrt(max(v, 1e-18)); v = 0.94 * v + 0.06 * r[i] * r[i]; z }
        val (d, p) = compare(scaled.copyOfRange(scaled.size - RECENT, scaled.size), scaled.copyOfRange(50, scaled.size - RECENT))
        val changes = if (bars.size >= 4_200) MarketChanges.compare(bars.dropLast(200), bars.takeLast(200)) else emptyList()
        val reading = ShiftReading(move, range, volume, abs(move) > FAR || range > FAR || (volume ?: 0.0) > 2 * FAR, d, p, changes)
        val out = ArrayList<Evidence>()
        if (reading.anomaly) out += evidence(x, "ANOMALY", Direction.NEUTRAL, 0.8, Family.STATISTICS, bars.last().openTimeEpochMs, x.closeMs(bars.lastIndex), "The last bar is far outside of what is usual here.", bars.last().close)
        if (reading.shifted) out += evidence(x, "SHIFT", Direction.NEUTRAL, 0.6, Family.STATISTICS, part.first().openTimeEpochMs, x.closeMs(bars.lastIndex), "The last $RECENT bars move in another way than the bars before.")
        return Computed(reading, out, "A change is noticed only after some bars. Without one, nothing says that the market stays as it is.")
    }
}
