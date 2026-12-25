package com.fot.core.p23.quant.scenario

import com.fot.core.autonomous.regime.AdxEmaRegimeModel
import com.fot.core.model.Candle
import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** What the price did first after a bar: it reached the upper price, the lower price, or neither in time. */
@Serializable
enum class ScenarioOutcome { UP, DOWN, NEITHER }

/** The chances of the three outcomes. They add up to 1. */
@Serializable
data class ScenarioChances(val up: Double, val down: Double, val neither: Double) {
    init { require(listOf(up, down, neither).all { it > 0 && it < 1 } && kotlin.math.abs(up + down + neither - 1) < 1e-6) { "Three chances above 0 that add up to 1." } }

    fun of(outcome: ScenarioOutcome): Double = when (outcome) { ScenarioOutcome.UP -> up; ScenarioOutcome.DOWN -> down; ScenarioOutcome.NEITHER -> neither }

    /** The penalty for [outcome]: 0 for a certain and right forecast, large for a certain and wrong one. */
    fun loss(outcome: ScenarioOutcome): Double = -ln(of(outcome))
}

/** One way to look at the past. Each one gives chances from the earlier bars that were in the same state as now. */
enum class ScenarioView(val label: String) {
    ALL("every earlier bar"),
    TREND("the same trend state"),
    CALM("the same change of volatility"),
    CLOCK("the same time of day"),
    MOVE("a last move of the same kind"),
}

/** A question about the next bars, in a form that later bars answer without doubt. */
data class ScenarioQuestion(val from: Double, val up: Double, val down: Double, val ahead: Int) {
    /** The answer of the bars after the start, or null while it is open. */
    fun answer(later: List<Candle>): Answer? {
        for (k in 0 until minOf(ahead, later.size)) {
            val high = later[k].high >= up
            val low = later[k].low <= down
            if (high && low) return Answer(null, k)
            if (high) return Answer(ScenarioOutcome.UP, k)
            if (low) return Answer(ScenarioOutcome.DOWN, k)
        }
        return if (later.size >= ahead) Answer(ScenarioOutcome.NEITHER, ahead - 1) else null
    }

    /** [outcome] is null when one bar reached both prices, because its bars do not say which came first. */
    data class Answer(val outcome: ScenarioOutcome?, val bar: Int)
}

/** How often something happened when its chance was said to be in one range. */
data class ReliabilityBin(val said: Double, val happened: Double, val cases: Int) {
    /** What was said at 70 % came in 65 to 75 % of the cases. */
    val kept: Boolean get() = kotlin.math.abs(said - happened) <= 0.05

    companion object {
        /** With fewer cases a share is off by more than that through luck alone. */
        const val ENOUGH = 100

        /** Whether chances mean what they say: null when no range has enough cases, false as soon as one that has was off. */
        fun kept(bins: List<ReliabilityBin>): Boolean? = bins.filter { it.cases >= ENOUGH }.takeIf { it.isNotEmpty() }?.all { it.kept }
    }
}

data class ScenarioReading(
    val question: ScenarioQuestion,
    /** Open time of the last bar that was read. */
    val lastBarMs: Long,
    val chances: ScenarioChances,
    /** What happened after all earlier bars, whatever their state: the forecast that needs no model. */
    val usual: ScenarioChances,
    /** How far each view is trusted now, from its own misses on earlier bars. */
    val trust: Map<ScenarioView, Double>,
    /** The chances by each view alone. */
    val views: Map<ScenarioView, ScenarioChances>,
    val check: ScenarioCheck,
)

/** The forecasts that the same method would have made on the later half, from earlier bars only. The cases do not overlap. */
data class ScenarioCheck(
    val cases: Int,
    /** Cases in which one bar reached both prices. They are left out. */
    val unclear: Int,
    /** Mean penalty that the method saved against the usual chances, and its t value. */
    val gain: Double,
    val t: Double,
    /** The same only for the side, among the cases that reached a price. This is what a direction would be worth. */
    val sideGain: Double,
    val sideT: Double,
    val sideCases: Int,
    val reliability: List<ReliabilityBin>,
) {
    /** It said more than the usual chances, beyond what luck does in 1 of 20 cases. */
    val helps: Boolean get() = cases >= MIN_CASES && t > 1.645
    val sideHelps: Boolean get() = sideCases >= MIN_CASES && sideT > 1.645

    val kept: Boolean? get() = ReliabilityBin.kept(reliability)

    /** Only then are the chances worth more than the usual ones. Otherwise the answer is that nobody knows. */
    val knows: Boolean get() = helps && kept == true

    /** Mean distance between what was said and what happened, weighted by the cases. */
    val misfit: Double get() = reliability.sumOf { it.cases * kotlin.math.abs(it.said - it.happened) } / max(1, reliability.sumOf { it.cases })

    companion object { const val MIN_CASES = 30 }
}

/**
 * Which price comes first: one usual move up, one usual move down, or neither within some bars.
 *
 * The distance is the volatility of now times the root of the time, so a calm and a wild market get the same question.
 * Five views count what followed earlier bars in the same state, and each is pulled towards the plain average when it
 * has few cases. The views are weighted by their own penalties on bars that are over (fixed share, Herbster and
 * Warmuth 1998). The plain average is one of them, so a useless view loses its say instead of doing harm.
 *
 * Nothing reads a later bar: a start counts only when all of its bars are over, not when a price was reached. Else quick
 * hits would be counted sooner than the slow cases without a hit.
 */
object ScenarioModel {
    const val VERSION = "scenario-1"
    const val MIN_AHEAD = 2
    const val MAX_AHEAD = 100
    /** The slowest number behind a state needs so many bars. */
    private const val WARM_UP = 200
    private const val FAST = 0.94
    private const val SLOW = 0.995
    /** A state is believed as much as the average once it has so many cases that do not overlap. */
    private const val PRIOR_CASES = 20.0
    /** Older starts are forgotten. */
    private const val MEMORY = 5_000
    /** Part of the trust that is shared out again after each case, so that a view can come back. */
    private const val SHARE = 0.01
    private const val MAX_CHECKS = 500
    private val VIEWS = ScenarioView.entries
    private val OUTCOMES = ScenarioOutcome.entries

    /** Bars that a reading [ahead] bars ahead needs at least. */
    fun needs(ahead: Int): Int = WARM_UP + max(400, 60 * ahead)

    /** The reading at the last of the closed [bars], or null when there are too few. [stepMs] is the length of a bar. */
    fun read(bars: List<Candle>, ahead: Int, stepMs: Long): ScenarioReading? {
        require(ahead in MIN_AHEAD..MAX_AHEAD && stepMs > 0)
        val n = bars.size
        if (n < needs(ahead) || bars.any { !(it.low > 0) }) return null
        val sigma = DoubleArray(n)
        val calm = IntArray(n)
        var fast = 0.0
        var slow = 0.0
        for (i in 1 until n) {
            val r = ln(bars[i].close / bars[i - 1].close)
            // A plain average until there are enough bars for the fading one.
            val a = FAST.coerceAtMost(1 - 1.0 / i)
            val b = SLOW.coerceAtMost(1 - 1.0 / i)
            fast = a * fast + (1 - a) * r * r
            slow = b * slow + (1 - b) * r * r
            sigma[i] = sqrt(fast)
            val ratio = if (slow > 0) sqrt(fast / slow) else 1.0
            calm[i] = if (ratio < 0.75) 0 else if (ratio > 1.25) 2 else 1
        }
        fun width(i: Int) = sigma[i] * sqrt(ahead.toDouble())
        val trend = AdxEmaRegimeModel.classifyAll(bars)
        fun state(view: ScenarioView, i: Int): Int = when (view) {
            ScenarioView.ALL -> 0
            ScenarioView.TREND -> trend[i].ordinal
            ScenarioView.CALM -> calm[i]
            ScenarioView.CLOCK -> if (stepMs >= DAY_MS) 0 else (Math.floorMod(bars[i].openTimeEpochMs, DAY_MS) / max(stepMs, 3_600_000L)).toInt()
            ScenarioView.MOVE -> (ln(bars[i].close / bars[i - ahead].close) / width(i)).let { if (it < -1) 0 else if (it > 1) 2 else 1 }
        }
        fun question(i: Int) = ScenarioQuestion(bars[i].close, bars[i].close * exp(width(i)), bars[i].close * exp(-width(i)), ahead)

        val begin = max(WARM_UP, ahead)
        // The outcome of each start: its ordinal, or -1 when one bar reached both prices or nothing had ever moved.
        val outcome = IntArray(n) { -1 }
        val counts = VIEWS.map { HashMap<Int, IntArray>() }
        val states = VIEWS.map { IntArray(n) }
        // What was said at each start, by view, so that its miss can be counted when the bars are over.
        val said = arrayOfNulls<Array<DoubleArray>>(n)
        val mixed = arrayOfNulls<DoubleArray>(n)
        var trust = DoubleArray(VIEWS.size) { 1.0 / VIEWS.size }
        fun count(start: Int, by: Int) {
            if (outcome[start] < 0) return
            VIEWS.indices.forEach { v -> counts[v].getOrPut(states[v][start]) { IntArray(3) }[outcome[start]] += by }
        }
        fun chances(i: Int): Array<DoubleArray> {
            val all = counts[0][0] ?: IntArray(3)
            val total = all.sum()
            // One case for each outcome keeps every chance above 0.
            val usual = DoubleArray(3) { (all[it] + 1.0 * ahead) / (total + 3.0 * ahead) }
            val prior = PRIOR_CASES * ahead
            return Array(VIEWS.size) { v ->
                val c = counts[v][states[v][i]]
                if (v == 0 || c == null) usual else c.sum().let { s -> DoubleArray(3) { (c[it] + prior * usual[it]) / (s + prior) } }
            }
        }
        for (i in begin until n) {
            VIEWS.indices.forEach { v -> states[v][i] = state(VIEWS[v], i) }
            // The start whose last bar is this one is over now.
            val over = i - ahead
            if (over >= begin) {
                if (sigma[over] > 0) outcome[over] = question(over).answer(bars.subList(over + 1, i + 1))!!.outcome?.ordinal ?: -1
                val then = said[over]
                if (outcome[over] >= 0 && then != null) {
                    // Neighbours share almost all of their bars, so each counts for one part of a case.
                    val w = DoubleArray(VIEWS.size) { trust[it] * Math.pow(then[it][outcome[over]], 1.0 / ahead) }
                    val sum = w.sum()
                    val back = SHARE / ahead
                    trust = DoubleArray(VIEWS.size) { (1 - back) * w[it] / sum + back / VIEWS.size }
                }
                count(over, 1)
                if (over - MEMORY >= begin) count(over - MEMORY, -1)
            }
            val now = chances(i)
            said[i] = now
            mixed[i] = DoubleArray(3) { k -> VIEWS.indices.sumOf { v -> trust[v] * now[v][k] } }
        }
        val last = n - 1
        if (!(sigma[last] > 0)) return null
        val starts = generateSequence(last - ahead) { it - ahead }.takeWhile { it >= max(begin + 20 * ahead, n / 2) }.take(MAX_CHECKS).toList().asReversed()
        val used = starts.filter { outcome[it] >= 0 }
        return ScenarioReading(question(last), bars[last].openTimeEpochMs, chance(mixed[last]!!), chance(said[last]!![0]),
            VIEWS.indices.associate { VIEWS[it] to trust[it] }, VIEWS.indices.associate { VIEWS[it] to chance(said[last]!![it]) },
            check(used.map { Case(chance(mixed[it]!!), chance(said[it]!![0]), OUTCOMES[outcome[it]]) }, starts.size - used.size))
    }

    private fun chance(p: DoubleArray) = ScenarioChances(p[0], p[1], 1 - p[0] - p[1])

    class Case(val said: ScenarioChances, val usual: ScenarioChances, val outcome: ScenarioOutcome)

    /** Compares forecasts with what came. The cases must not overlap, else the t values are too large. */
    fun check(cases: List<Case>, unclear: Int): ScenarioCheck {
        val gains = cases.map { it.usual.loss(it.outcome) - it.said.loss(it.outcome) }
        val sides = cases.filter { it.outcome != ScenarioOutcome.NEITHER }.map { c ->
            fun loss(p: ScenarioChances) = -ln(p.of(c.outcome) / (p.up + p.down))
            loss(c.usual) - loss(c.said)
        }
        val bins = cases.flatMap { c -> OUTCOMES.map { c.said.of(it) to (c.outcome == it) } }.groupBy { (it.first * 10).toInt().coerceAtMost(9) }.toSortedMap()
            .map { (_, x) -> ReliabilityBin(x.sumOf { it.first } / x.size, x.count { it.second }.toDouble() / x.size, x.size) }
        return ScenarioCheck(cases.size, unclear, mean(gains), tValue(gains), mean(sides), tValue(sides), sides.size, bins)
    }

    private fun mean(x: List<Double>) = if (x.isEmpty()) 0.0 else x.average()

    internal fun tValue(x: List<Double>): Double {
        if (x.size < 2) return 0.0
        val m = x.average()
        val v = x.sumOf { (it - m) * (it - m) } / (x.size - 1)
        return if (v > 0) m / sqrt(v / x.size) else 0.0
    }

    private const val DAY_MS = 86_400_000L
}
