package com.fot.core.p23.quant.factor

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorPanel
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/** Earliest observed bar open at or after publication. A gap may consume the lag. */
internal fun MarketSeries.eligibleOpen(t: Int): Int {
    require(publicationLagMs >= 0)
    val next = t + 1
    val known = Math.addExact(Math.addExact(candles[t].openTimeEpochMs, timeframe.minutes * 60_000L), publicationLagMs)
    if (next == candles.size || candles[next].openTimeEpochMs >= known) return next
    return candles.binarySearchBy(known, fromIndex = next) { it.openTimeEpochMs }.let { if (it >= 0) it else -it - 1 }
}

/** One fifth of the later part, ordered by the score. [mean] is the mean later move in average ranges, [percent] the same in percent. */
data class TimingGroup(val samples: Int, val mean: Double, val percent: Double)

/** The rank correlation that is left when one other explanation is held equal. */
data class HeldEqual(val name: String, val left: RankIc)

/** Whether the score goes with later moves in one market state. */
data class TimingRegime(val name: String, val ic: RankIc)

/** Everything measured about one score on one instrument, whatever the score comes from. */
open class ScoreResult(
    /** The earlier part, which a search may use. */
    val first: RankIc,
    /** The later part, which it must not use. */
    val later: RankIc,
    val groups: List<TimingGroup>,
    /** Share of shifted copies of the later part with a correlation at least as strong. */
    val shiftedP: Double,
    val heldEqual: List<HeldEqual>,
    val regimes: List<TimingRegime>,
    /** How long the score matters: its correlation with the next [TimingStudy.HORIZON] bars, with as many bars after them, and so on. From the earlier part only. */
    val decay: List<RankIc> = emptyList(),
) {
    /** True when low values came before higher prices. */
    val low: Boolean get() = first.mean < 0
    /** What the effect disappears with, or null. Half of it must be left, and it must still be clear. */
    val explainedBy: String? get() = heldEqual.firstOrNull { it.left.mean * later.mean <= 0 || abs(it.left.mean) < abs(later.mean) / 2 || it.left.pValue >= 0.05 }?.name

    /** [checked] is the number of formulas that were looked at in the later part. */
    fun holds(checked: Int): Boolean = first.mean * later.mean > 0 && later.pValue / 2 * checked < 0.05 && shiftedP * checked < 0.05
}

/** The same for the score of a formula. */
class TimingResult(val expression: FactorExpression, r: ScoreResult) : ScoreResult(r.first, r.later, r.groups, r.shiftedP, r.heldEqual, r.regimes, r.decay)

/**
 * Asks whether the score of a formula goes with the next move of one instrument. The score is the distance
 * of the value from its mean of [SCORE_BARS] bars in standard deviations, as a rule uses it. The move runs from the
 * first eligible open after publication to the open [HORIZON] bars later, measured in average ranges. The samples do not overlap, and no costs
 * are deducted.
 */
class TimingStudy private constructor(private val series: MarketSeries, private val panel: FactorPanel, private val at: IntArray, private val move: DoubleArray, private val percent: DoubleArray, private val range: DoubleArray, private val cut: Int) {
    val samples: Int get() = at.size
    /** What a formula can read here. */
    val fields: Set<FactorField> get() = panel.fields

    /** The score at every sample; NaN where it is not defined. */
    fun score(expression: FactorExpression): DoubleArray {
        val x = FactorEngine.evaluate(expression, panel).single()
        return DoubleArray(at.size) { s ->
            val t = at[s]
            var sum = 0.0
            for (i in t - SCORE_BARS + 1..t) sum += x[i]
            val mean = sum / SCORE_BARS
            var squares = 0.0
            for (i in t - SCORE_BARS + 1..t) squares += (x[i] - mean) * (x[i] - mean)
            // A flat window gives rounding noise, no order.
            if (squares <= 1e-18 * maxOf(1.0, mean * mean) || !squares.isFinite()) Double.NaN else (x[t] - mean) / sqrt(squares / (SCORE_BARS - 1))
        }
    }

    /** Correlation of a score with the later move in the samples [from] until [to]. */
    fun ic(score: DoubleArray, from: Int, to: Int): RankIc? = ic(score, move, from, to)

    private fun ic(score: DoubleArray, move: DoubleArray, from: Int, to: Int): RankIc? {
        val use = (from until to).filter { score[it].isFinite() }
        if (use.size < MIN_SAMPLES || use.size < (to - from) * MIN_SHARE) return null
        return ic(DoubleArray(use.size) { score[use[it]] }, DoubleArray(use.size) { move[use[it]] })
    }

    /** The end of the earlier part. */
    val firstEnd: Int get() = cut

    fun examine(expression: FactorExpression, score: DoubleArray = score(expression)): TimingResult? = examine(score)?.let { TimingResult(expression, it) }

    /** The average range of 14 bars at every bar; 0 where it is not known yet. */
    val ranges: DoubleArray by lazy { IndicatorRegistry.compute("atr", IndicatorInput(series.candles, mapOf("period" to 14.0)))!!.output("atr")!!.let { r -> DoubleArray(r.size) { r[it] ?: 0.0 } } }

    /** The change of the price over the last [SCORE_BARS] bars at every sample. */
    internal val trend: DoubleArray by lazy { DoubleArray(at.size) { series.candles[at[it]].close / series.candles[at[it] - SCORE_BARS].close - 1 } }

    /** Number of the bar at whose close sample [s] is known. */
    fun bar(s: Int): Int = at[s]

    /** The move after sample [s] in percent. */
    fun percent(s: Int): Double = percent[s]

    /** Any score with one value for every sample. It must rest on bars up to [bar] only. */
    fun examine(score: DoubleArray): ScoreResult? = examine(score, move, percent)

    /** The same for the size of the next move, whatever its side. */
    fun examineSize(score: DoubleArray): ScoreResult? = examine(score, DoubleArray(at.size) { abs(move[it]) }, DoubleArray(at.size) { abs(percent[it]) })

    private fun examine(score: DoubleArray, move: DoubleArray, percent: DoubleArray): ScoreResult? {
        require(score.size == at.size) { "A score needs one value for every sample." }
        val first = ic(score, move, 0, cut) ?: return null
        val later = ic(score, move, cut, at.size) ?: return null
        val use = (cut until at.size).filter { score[it].isFinite() }
        val x = DoubleArray(use.size) { score[use[it]] }
        val y = DoubleArray(use.size) { move[use[it]] }
        val order = use.sortedBy { score[it] }
        val groups = List(GROUPS) { g -> order.subList(order.size * g / GROUPS, order.size * (g + 1) / GROUPS) }.map { part -> TimingGroup(part.size, part.sumOf { move[it] } / part.size, part.sumOf { percent[it] } / part.size) }
        val names = regimes.let { all -> use.map { all[at[it]] } }
        return ScoreResult(first, later, groups, shifted(x, y, later.mean),
            controls.mapNotNull { (name, columns) -> partial(x, y, columns.map { c -> DoubleArray(use.size) { c[use[it]] } })?.let { HeldEqual(name, it) } },
            listOf(RegimeClassifier.TRENDING_UP, RegimeClassifier.TRENDING_DOWN, RegimeClassifier.RANGE, RegimeClassifier.TRANSITION).mapNotNull { name ->
                val own = names.indices.filter { names[it] == name }
                if (own.size < MIN_SAMPLES) null else ic(DoubleArray(own.size) { x[own[it]] }, DoubleArray(own.size) { y[own[it]] })?.let { TimingRegime(name, it) }
            }, decay(score, move))
    }

    /** The move that begins k samples later is the move of that sample. No pair reaches into the later part. */
    private fun decay(score: DoubleArray, move: DoubleArray): List<RankIc> = (0 until LAGS).mapNotNull { k ->
        val use = (0 until cut - k).filter { score[it].isFinite() && at[it + k] == at[it] + k * HORIZON }
        if (use.size < MIN_SAMPLES) null else ic(DoubleArray(use.size) { score[use[it]] }, DoubleArray(use.size) { move[use[it] + k] })
    }

    private val regimes: List<String> by lazy { RegimeClassifier.classifySeries(series.candles) }

    /** Other explanations of a later move. A formula that only repeats one of them says nothing new. */
    private val controls: List<Pair<String, List<DoubleArray>>> by lazy {
        val c = series.candles
        val day = 24 * 60 * 60_000L
        fun change(bars: Int) = DoubleArray(at.size) { c[at[it]].close / c[at[it] - bars].close - 1 }
        val hour = List(3) { k -> DoubleArray(at.size) { s -> if ((c[at[s]].openTimeEpochMs % day) / (day / 4) == k + 1L) 1.0 else 0.0 } }
        listOf("The last move" to listOf(change(1), change(HORIZON)), "The trend" to listOf(change(SCORE_BARS)), "The size of the moves" to listOf(range), "The time of the day" to hour)
    }

    /** Rank correlation of [x] and [y] after the ranks of the [others] were taken out of both. */
    private fun partial(x: DoubleArray, y: DoubleArray, others: List<DoubleArray>): RankIc? {
        val use = x.indices.filter { i -> others.all { it[i].isFinite() } }
        if (use.size < MIN_SAMPLES) return null
        fun ranks(v: DoubleArray) = RankCorrelation.ranks(DoubleArray(use.size) { v[use[it]] }).let { r -> val m = r.average(); DoubleArray(r.size) { r[it] - m } }
        fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }
        val basis = ArrayList<DoubleArray>()
        fun rest(v: DoubleArray): DoubleArray { val r = v.copyOf(); for (b in basis) { val f = dot(r, b); for (i in r.indices) r[i] -= f * b[i] }; return r }
        for (o in others) {
            val start = ranks(o)
            val r = rest(start)
            val size = sqrt(dot(r, r))
            if (size > 1e-9 * sqrt(dot(start, start)) && size > 0) basis += DoubleArray(r.size) { r[it] / size }
        }
        val a = rest(ranks(x))
        val b = rest(ranks(y))
        val size = sqrt(dot(a, a) * dot(b, b))
        return if (size == 0.0) null else result(dot(a, b) / size, use.size - basis.size)
    }

    /**
     * Moves the later returns by a random number of samples around the end. That keeps the memory of both
     * sides and breaks only what connects them. A short way is left out: the score knows the move just before it.
     */
    private fun shifted(x: DoubleArray, y: DoubleArray, found: Double): Double {
        val a = RankCorrelation.ranks(x)
        val b = RankCorrelation.ranks(y)
        val n = a.size
        val center = (n - 1) / 2.0
        val size = sqrt(a.sumOf { (it - center) * (it - center) } * b.sumOf { (it - center) * (it - center) })
        val random = Random(SEED)
        var stronger = 0
        repeat(SHIFTS) {
            val by = n / 20 + random.nextInt(n - 2 * (n / 20))
            var sum = 0.0
            for (i in 0 until n) sum += (a[i] - center) * (b[if (i + by < n) i + by else i + by - n] - center)
            if (abs(sum / size) >= abs(found)) stronger++
        }
        return (stronger + 1.0) / (SHIFTS + 1)
    }

    companion object {
        const val HORIZON = 12
        const val SCORE_BARS = 60
        /** Bars that a formula may reach back. */
        const val MAX_LOOKBACK = 120
        const val FIRST_SHARE = 0.6
        const val MIN_SAMPLES = 100
        /** The later part holds twice the smallest number of samples. */
        const val MIN_BARS = MAX_LOOKBACK + SCORE_BARS + HORIZON * 500 + 2
        const val GROUPS = 5
        /** Moves of [HORIZON] bars, one after the other, that the decay looks at. */
        const val LAGS = 4
        private const val MIN_SHARE = 0.8
        private const val SHIFTS = 999
        private const val SEED = 20_261_222L

        private fun ic(x: DoubleArray, y: DoubleArray): RankIc? = RankCorrelation.of(x, y)?.let { result(it, x.size) }
        private fun result(ic: Double, n: Int) = RankIc(n, ic, ic * sqrt((n - 2) / maxOf(1e-9, 1 - ic * ic)))

        /** Null when the history is too short. */
        fun of(series: MarketSeries, tradedVolume: Boolean): TimingStudy? {
            val c = series.candles
            val range = IndicatorRegistry.compute("atr", IndicatorInput(c, mapOf("period" to 14.0)))!!.output("atr")!!
            val signals = ArrayList<Int>()
            val entries = ArrayList<Int>()
            var nextOpen = 0
            for (t in MAX_LOOKBACK + SCORE_BARS until c.size - HORIZON - 1 step HORIZON) {
                val entry = series.eligibleOpen(t)
                if (entry >= c.size - HORIZON) break
                if (entry < nextOpen || (range[t] ?: 0.0) <= 0 || c[entry].open <= 0) continue
                signals += t
                entries += entry
                nextOpen = entry + HORIZON
            }
            var cut = (signals.size * FIRST_SHARE).toInt()
            if (signals.size - cut < MIN_SAMPLES * 2) return null
            // No label from the earlier side may require an open later than the first test decision.
            val start = c[signals[cut]].openTimeEpochMs + series.timeframe.minutes * 60_000L + series.publicationLagMs
            while (cut > 0 && c[entries[cut - 1] + HORIZON].openTimeEpochMs > start) {
                signals.removeAt(--cut)
                entries.removeAt(cut)
            }
            if (cut < MIN_SAMPLES) return null
            val at = signals.toIntArray()
            val percent = DoubleArray(at.size) { s -> (c[entries[s] + HORIZON].open / c[entries[s]].open - 1) * 100 }
            val move = DoubleArray(at.size) { s -> (c[entries[s] + HORIZON].open - c[entries[s]].open) / range[at[s]]!! }
            return TimingStudy(series, FactorPanel.of(series.symbol, c, tradedVolume), at, move, percent, DoubleArray(at.size) { s -> range[at[s]]!! / c[at[s]].close }, cut)
        }
    }
}
