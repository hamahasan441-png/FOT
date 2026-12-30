package com.fot.core.p23.benchmark

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.p23.quant.factor.eligibleOpen
import com.fot.core.model.Direction
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRuntime
import com.fot.core.p23.omega.engine.Family
import com.fot.core.p23.omega.engine.RegimeEngine
import com.fot.core.p23.omega.engine.Readings
import com.fot.core.p23.omega.engine.SignalLedger
import com.fot.core.p23.omega.engine.SignalRecord
import com.fot.core.p23.omega.engine.Verdict
import com.fot.core.p23.omega.engine.WorldModel
import com.fot.core.p23.omega.engine.WorldState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Can a second model say which signals to trust (Lopez de Prado 2018, meta-labeling)? The first model is the World Model with
 * its fixed rules. Each of its signals ends at one of three barriers: target, stop or time. The second one learns from
 * finished signals alone what the good ones had in common, and is judged on later signals that it has not seen.
 *
 * It is a measurement and no part of the app: on markets that it had never seen it did not help (docs/ENGINE_EXAM.md).
 */
internal object SignalTrust {
    class Case(val market: String, val fromMs: Long, val untilMs: Long, val result: Double, val afterCosts: Double, val facts: DoubleArray) {
        /** What the costs take, in units of the risk. A near stop makes them large. */
        val cost: Double get() = result - afterCosts
        fun line() = (listOf(market, fromMs, untilMs, result, afterCosts) + facts.toList()).joinToString(",")
        companion object { fun of(line: String) = line.split(',').let { v -> Case(v[0], v[1].toLong(), v[2].toLong(), v[3].toDouble(), v[4].toDouble(), DoubleArray(v.size - 5) { v[it + 5].toDouble() }) } }
    }
    class Fold(val cases: Int, val learned: Int)
    class Answer(
        val judged: Int, val folds: List<Fold>,
        /** Chance that a good signal gets more trust than a bad one. A half is luck. */
        val rank: Double,
        val meanAll: Double, val meanTrusted: Double, val meanOther: Double, val meanTrustedBeforeCosts: Double,
        /** Share of shuffled trusts that part the signals as well. */
        val chance: Double,
        /** The same when trusts are shuffled only among signals with like costs. Small only when the model knows more than the costs. */
        val chanceBeyondCosts: Double,
        /** Markets move together, so signals of one month are no independent tries. These two count months: trusted against others, and trusted against nothing. */
        val tApart: Double, val tTrusted: Double,
    )

    /** The slope of [y] on [x] (or the mean of [y] without it) in its standard errors, when only the groups are independent (Liang and Zeger 1986). */
    internal fun clustered(y: List<Double>, x: List<Double>?, group: List<Long>): Double {
        val my = y.average()
        val d = x?.average()?.let { m -> x.map { it - m } } ?: y.map { 1.0 }
        val square = d.sumOf { it * it }
        if (square == 0.0) return 0.0
        val b = y.indices.sumOf { d[it] * y[it] } / square
        val rest = y.indices.map { if (x == null) y[it] - b else y[it] - my - b * d[it] }
        val v = y.indices.groupBy { group[it] }.values.sumOf { g -> g.sumOf { d[it] * rest[it] }.let { it * it } } / (square * square)
        return if (v > 0) b / sqrt(v) else 0.0
    }

    /** Trusts a signal whose costs are small against its risk. Nothing is learned but the middle. */
    val CHEAP: (List<Case>, (Case) -> Double) -> (Case) -> Double = { _, _ -> { c -> -c.cost } }
    val LEARNED: (List<Case>, (Case) -> Double) -> (Case) -> Double = { cases, worth -> learn(cases, worth) }

    val FACTS = listOf("families for it", "families against it", "strength", "volatility", "stop in ranges", "reward for risk", "last move", "trend", "hour sin", "hour cos")

    /** All signals of the past of [s], looked for at every [every]th bar. */
    fun signals(s: MarketSeries, costPct: Double, every: Int): List<Case> {
        val bars = s.candles
        val barMs = s.timeframe.minutes * 60_000L
        val runtime = EngineRuntime()
        val busy = HashMap<Direction, Long>()
        val out = ArrayList<Case>()
        for (t in 2_000 until bars.size - 1 step every) {
            val (w, r) = WorldModel.read(EngineInput.at(s, bars[t].openTimeEpochMs + barMs + s.publicationLagMs), runtime)
            val idea = w.idea ?: continue
            val target = idea.target ?: continue
            if (w.verdict != Verdict.BUY && w.verdict != Verdict.SELL || (busy[idea.side] ?: 0) > w.closedMs + s.publicationLagMs) continue
            val record = SignalRecord("", s.symbol, s.timeframe.label, s.feedId, false, w.rules, idea.side, w.closedMs, idea.entry, idea.stop, target, emptyList(), 0, publicationLagMs = s.publicationLagMs)
            val open = s.eligibleOpen(t)
            val end = SignalLedger.end(record, bars.subList(open, minOf(bars.size, open + SignalLedger.MAX_BARS)), barMs) ?: continue
            busy[idea.side] = end.endedMs!!
            out += Case(s.symbol, w.closedMs, end.endedMs!!, end.result!!, end.result!! - costPct / 100 / abs(1 - idea.stop / idea.entry), facts(s, t, w, r, target))
        }
        return out
    }

    private fun facts(s: MarketSeries, t: Int, w: WorldState, r: Readings, target: Double): DoubleArray {
        val bars = s.candles
        val idea = w.idea!!
        val side = if (idea.side == Direction.LONG) 1.0 else -1.0
        val unit = (t - 13..t).sumOf { bars[it].high - bars[it].low } / 14
        val own = w.voices.filter { it.side == idea.side }
        val hour = (bars[t].openTimeEpochMs / 3_600_000L % 24) * 2 * PI / 24
        return doubleArrayOf(own.size.toDouble(), w.voices.count { it.side != idea.side && it.side != Direction.NEUTRAL }.toDouble(), own.sumOf { abs(it.lean) },
            ln((r.of(RegimeEngine)?.volatility ?: 1.0).coerceIn(0.1, 10.0)), abs(idea.entry - idea.stop) / unit, (abs(target - idea.entry) / abs(idea.entry - idea.stop)).coerceAtMost(10.0),
            side * (bars[t].close - bars[t - 12].close) / unit, side * (w.voices.firstOrNull { it.family == Family.TREND }?.lean ?: 0.0), sin(hour), cos(hour))
    }

    /** Learns on finished signals before each of [FOLDS] later stretches and judges the stretch. Null with too few signals. */
    fun judge(all: List<Case>, rule: (List<Case>, (Case) -> Double) -> (Case) -> Double = LEARNED, worth: (Case) -> Double = { it.afterCosts }): Answer? {
        val cases = all.sortedBy { it.fromMs }
        if (cases.size < 300) return null
        val from = cases.size * 2 / 5
        val folds = ArrayList<Fold>()
        val trusts = ArrayList<Pair<Case, Boolean>>()
        val said = ArrayList<Triple<Case, Double, Int>>()
        for (f in 0 until FOLDS) {
            val a = from + (cases.size - from) * f / FOLDS; val b = from + (cases.size - from) * (f + 1) / FOLDS
            val stretch = cases.subList(a, b)
            // A signal that still ran when the stretch began would tell something about it.
            val before = cases.subList(0, a).filter { it.untilMs < stretch.first().fromMs }
            val model = rule(before, worth)
            val middle = before.map(model).sorted()[before.size / 2]
            for (c in stretch) { val p = model(c); said += Triple(c, p, f); trusts += c to (p > middle) }
            folds += Fold(stretch.size, before.size)
        }
        return answer(said, trusts, folds, worth)
    }

    private fun answer(said: List<Triple<Case, Double, Int>>, trusts: List<Pair<Case, Boolean>>, folds: List<Fold>, worth: (Case) -> Double): Answer {
        val good = said.filter { worth(it.first) > 0 }; val bad = said.filter { worth(it.first) <= 0 }
        // Compared within a stretch, because each one has its own model.
        var right = 0.0; var pairs = 0
        for (g in good) for (x in bad) if (g.third == x.third) { pairs++; right += if (g.second > x.second) 1.0 else if (g.second == x.second) 0.5 else 0.0 }
        val trusted = trusts.filter { it.second }.map { it.first }; val other = trusts.filter { !it.second }.map { it.first }
        fun apart(yes: List<Case>, no: List<Case>) = if (yes.isEmpty() || no.isEmpty()) 0.0 else yes.map(worth).average() - no.map(worth).average()
        val real = apart(trusted, other)
        val random = Random(20_261_226)
        val judged = trusts.map { it.first }
        val luck = (1..REPEATS).count { judged.shuffled(random).let { apart(it.take(trusted.size), it.drop(trusted.size)) } >= real }
        // Ten groups of like costs in each stretch. Within a group the costs explain almost nothing.
        val alike = trusts.zip(said).groupBy { it.second.third }.values.flatMap { l -> l.sortedBy { it.first.first.cost }.let { s -> s.chunked(maxOf(2, (s.size + 9) / 10)) } }.map { g -> g.map { it.first } }
        val beyond = (1..REPEATS).count {
            val mixed = alike.flatMap { g -> val t = g.map { it.second }.shuffled(random); g.mapIndexed { i, x -> x.first to t[i] } }
            apart(mixed.filter { it.second }.map { it.first }, mixed.filter { !it.second }.map { it.first }) >= real
        }
        return Answer(judged.size, folds, if (pairs > 0) right / pairs else 0.5, judged.map(worth).average(), trusted.map(worth).average(), other.map(worth).average(),
            trusted.map { it.result }.average(), (luck + 1.0) / (REPEATS + 1), (beyond + 1.0) / (REPEATS + 1),
            clustered(judged.map(worth), trusts.map { if (it.second) 1.0 else 0.0 }, judged.map { it.fromMs / MONTH_MS }), clustered(trusted.map(worth), null, trusted.map { it.fromMs / MONTH_MS }))
    }

    /** What was learned: the usual value and size of each fact, its weight (the last one stands alone), and the trust that half of the signals reached. */
    class Model(val mean: DoubleArray, val size: DoubleArray, val weights: DoubleArray, val middle: Double) : (Case) -> Double {
        override fun invoke(c: Case): Double {
            var z = weights.last()
            for (j in mean.indices) z += weights[j] * ((c.facts[j] - mean[j]) / size[j]).coerceIn(-4.0, 4.0)
            return 1 / (1 + exp(-z))
        }
    }

    /** Judges [model], which learned from none of [cases], on all of them. */
    fun judge(model: Model, cases: List<Case>, worth: (Case) -> Double): Answer = answer(cases.map { Triple(it, model(it), 0) }, cases.map { it to (model(it) > model.middle) }, listOf(Fold(cases.size, 0)), worth)

    /** Logistic regression with a penalty for large weights, on facts of the same size. */
    fun learn(cases: List<Case>, worth: (Case) -> Double): Model {
        val k = FACTS.size
        val mean = DoubleArray(k) { j -> cases.sumOf { it.facts[j] } / cases.size }
        val size = DoubleArray(k) { j -> sqrt(cases.sumOf { (it.facts[j] - mean[j]).let { d -> d * d } } / cases.size).takeIf { it > 1e-9 } ?: 1.0 }
        val x = cases.map { c -> DoubleArray(k) { j -> ((c.facts[j] - mean[j]) / size[j]).coerceIn(-4.0, 4.0) } }
        val y = cases.map { if (worth(it) > 0) 1.0 else 0.0 }
        val w = DoubleArray(k + 1)
        fun p(v: DoubleArray): Double { var z = w[k]; for (j in 0 until k) z += w[j] * v[j]; return 1 / (1 + exp(-z)) }
        repeat(400) {
            val g = DoubleArray(k + 1)
            for (i in x.indices) { val d = p(x[i]) - y[i]; for (j in 0 until k) g[j] += d * x[i][j]; g[k] += d }
            for (j in 0..k) w[j] -= 0.5 * (g[j] / x.size + if (j < k) PENALTY * w[j] else 0.0)
        }
        val open = Model(mean, size, w, 0.0)
        return Model(mean, size, w, cases.map(open).sorted()[cases.size / 2])
    }

    private const val MONTH_MS = 30L * 86_400_000
    private const val FOLDS = 6
    private const val REPEATS = 999
    private const val PENALTY = 0.02
}
