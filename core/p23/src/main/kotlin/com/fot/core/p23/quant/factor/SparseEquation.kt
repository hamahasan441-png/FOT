package com.fot.core.p23.quant.factor

import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorNode
import com.fot.core.indicators.factor.FactorOperator
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.Candle
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/** One closed-bar decision and the later time when its target became observable. */
internal data class EquationPoint(val index: Int, val at: Long, val knownAt: Long, val target: Boolean)

@Serializable
data class EquationTerm(
    val expression: String, val fingerprint: String, val mean: Double, val scale: Double, val weight: Double,
    val nodes: Int, val lookback: Int,
)

@Serializable
data class EquationTrial(
    val round: Int, val expression: String, val nodes: Int, val validationBrier: Double?,
    val penalized: Double?, val status: String,
)

@Serializable
data class EquationFit(
    val seed: Long, val trainingEnds: Long, val validationStarts: Long, val validationEnds: Long,
    val trained: Int, val validated: Int, val intercept: Double?, val terms: List<EquationTerm>,
    val trials: List<EquationTrial>, val simpleError: Double?, val selectedError: Double?, val reason: String,
    val version: String = SparseEquation.VERSION,
) {
    val complexity get() = terms.sumOf { it.nodes }
    val valid get() = version == SparseEquation.VERSION && terms.size <= SparseEquation.MAX_TERMS &&
        terms.distinctBy { it.fingerprint }.size == terms.size &&
        terms.all { it.weight.isFinite() && it.mean.isFinite() && it.scale > 0.0 && it.scale.isFinite() } &&
        trials.size <= SparseEquation.MAX_TRIALS && (intercept == null || intercept in 0.0..1.0)
}

@Serializable
data class EquationScore(val n: Int, val brier: Double?, val frequencyBrier: Double?, val unavailable: Int)

/**
 * Training-only symbolic basis selection with sparse forward stagewise regression. The response is
 * P(BOUNCE), including no-touch observations. This secondary association study cannot place an order,
 * change a primary rule, license a winner or open a reserve. Coefficients and clipping are fixed before
 * the test. No global optimum is fed back into a fold.
 */
internal object SparseEquation {
    const val VERSION = "fot-ohlc-sparse-1"
    const val MAX_LOOKBACK = 24
    const val MAX_TERMS = 3
    const val MAX_TRIALS = 36
    private const val NODE_PENALTY = 0.00015
    private const val SHRINK = 0.005
    private const val MAX_TRAIN = 4096
    private val fields = setOf(FactorField.OPEN, FactorField.HIGH, FactorField.LOW, FactorField.CLOSE)
    private val functions = setOf(FactorOperator.MEAN, FactorOperator.STD, FactorOperator.DELTA, FactorOperator.DELAY)

    /** In this grammar every quotient has a strictly positive OHLC denominator. */
    internal fun check(text: String): Pair<FactorExpression, Int> {
        require(text.length <= 280)
        val e = FactorExpression.parse(text)
        require(e.lookback <= MAX_LOOKBACK && !e.recursive && !e.crossSectional && fields.containsAll(e.fields))
        require(e.unitConflict == null && FactorExpression.parse("($text) + close / open").unitConflict == null)
        var nodes = 0
        fun visit(n: FactorNode, depth: Int) {
            require(depth <= 7 && ++nodes <= 27)
            when (n) {
                is FactorNode.Field -> require(n.field in fields)
                is FactorNode.Number -> require(n.value.isFinite() && abs(n.value) <= 100)
                is FactorNode.Binary -> {
                    require(n.symbol in setOf("+", "-", "*", "/"))
                    if (n.symbol == "/") require(n.right is FactorNode.Field)
                    visit(n.left, depth + 1)
                    visit(n.right, depth + 1)
                }
                is FactorNode.Call -> {
                    require(n.operator in functions && n.window in 1..MAX_LOOKBACK)
                    n.inputs.forEach { visit(it, depth + 1) }
                }
            }
        }
        visit(e.root, 1)
        return e to nodes
    }

    /** At most 25 closed bars per observation, never later prices. The bounded grammar has no
     * recursive state so the last observation of each slice is independent of every other slice. */
    private class Inputs(bars: List<Candle>, points: List<EquationPoint>) {
        private val width = MAX_LOOKBACK + 1
        private val n = points.size
        private val panel: FactorPanel
        init {
            val windows = ArrayList<Candle>(width * n)
            for (p in points) {
                require(p.index in MAX_LOOKBACK..bars.lastIndex && p.at <= p.knownAt && bars[p.index].openTimeEpochMs < p.at)
                for (i in p.index - MAX_LOOKBACK..p.index) {
                    val b = bars[i]
                    require(b.low > 0 && b.high.isFinite() && b.close in b.low..b.high && b.open in b.low..b.high)
                    windows += b
                }
            }
            panel = FactorPanel.of("OHLC", windows, tradedVolume = false)
        }
        fun evaluate(e: FactorExpression): DoubleArray {
            val v = FactorEngine.evaluate(e, panel).single()
            return DoubleArray(n) { v[(it + 1) * width - 1] }
        }
    }

    private data class Candidate(val term: EquationTerm, val predictions: DoubleArray, val trial: Int, val loss: Double)
    private fun loss(y: DoubleArray, fit: DoubleArray, start: Int): Double =
        (start until y.size).sumOf { val e = fit[it].coerceIn(0.0, 1.0) - y[it]; e * e } / (y.size - start)
    private fun scaled(x: Double, mean: Double, scale: Double): Double = ((x - mean) / scale).coerceIn(-5.0, 5.0)

    fun fit(
        bars: List<Candle>, observations: List<EquationPoint>, trainUntil: Long, validateFrom: Long,
        end: Long, budget: Int, seed: Long, guard: () -> Unit = {},
    ): EquationFit {
        require(budget in 0..MAX_TRIALS)
        val usable = observations.filter { it.index >= MAX_LOOKBACK && it.knownAt <= end }
        require(usable.zipWithNext().all { (a, b) -> a.at < b.at } && usable.all { it.at <= it.knownAt })
        val train = usable.filter { it.knownAt <= trainUntil }.takeLast(MAX_TRAIN)
        val validation = usable.filter { it.at >= validateFrom }.takeLast(MAX_TRAIN)
        val n = train.size
        val trials = mutableListOf<EquationTrial>()
        val terms = mutableListOf<EquationTerm>()
        val base = train.takeIf { it.isNotEmpty() }?.let { it.count { p -> p.target }.toDouble() / n }
        fun result(reason: String, simple: Double? = null, loss: Double? = null) =
            EquationFit(seed, trainUntil, validateFrom, end, n, validation.size, base, terms.toList(), trials.toList(), simple, loss, reason)
        if (budget == 0) return result("No equation trials left after rule selection.")
        if (trainUntil >= validateFrom || validateFrom >= end || n < 48 || validation.size < 16)
            return result("Need 48 training and 16 later validation outcomes after purge.")
        if (base == null || base == 0.0 || base == 1.0) return result("Training outcome has no variation.")
        guard()
        val data = train + validation
        val y = DoubleArray(data.size) { if (data[it].target) 1.0 else 0.0 }
        val panel = Inputs(bars, data)
        var fitted = DoubleArray(y.size) { base }
        val baseline = loss(y, fitted, n)
        var best = baseline
        var bestPenalty = best
        val seen = mutableSetOf<String>()
        val grammar = FormulaSearch.equationTerms(seed)
        // Each candidate addition, including a failed or duplicate one, consumes a trial.
        for (round in 1..MAX_TERMS) {
            guard()
            val share = (budget - trials.size + MAX_TERMS - round) / (MAX_TERMS + 1 - round)
            val limit = minOf(budget, trials.size + share)
            var winner: Candidate? = null
            for (text in grammar) {
                if (trials.size >= limit) break
                guard()
                fun refuse(reason: String, nodes: Int = 0) {
                    trials += EquationTrial(round, text, nodes, null, null, reason)
                }
                val checked = runCatching { check(text) }.getOrNull()
                if (checked == null) { refuse("Rejected by grammar"); continue }
                val (e, nodes) = checked
                val key = e.signalFingerprint
                if (terms.any { it.fingerprint == key } || !seen.add("$round/$key")) { refuse("Duplicate basis", nodes); continue }
                val x = panel.evaluate(e)
                if (x.any { !it.isFinite() || abs(it) > 1e6 }) { refuse("Unstable or unavailable input", nodes); continue }
                val mean = (0 until n).sumOf { x[it] } / n
                val scale = sqrt((0 until n).sumOf { val d = x[it] - mean; d * d } / n)
                if (!scale.isFinite() || scale <= 1e-12) { refuse("Constant or unstable term", nodes); continue }
                val z = DoubleArray(x.size) { scaled(x[it], mean, scale) }
                fun covariance(a: Int, b: Int) = (a until b).sumOf { z[it] * (y[it] - fitted[it]) } / (b - a)
                val corr = covariance(0, n)
                if (abs(corr) <= SHRINK || covariance(0, n / 2) * covariance(n / 2, n) <= 0.0) {
                    refuse("Weak or changing training direction", nodes)
                    continue
                }
                val weight = sign(corr) * (abs(corr) - SHRINK)
                val expanded = DoubleArray(y.size) { fitted[it] + weight * z[it] }
                val error = loss(y, expanded, n)
                val complexity = terms.sumOf { it.nodes } + nodes
                val penalty = error + complexity * NODE_PENALTY
                trials += EquationTrial(round, text, complexity, error, penalty, "No incremental validation gain")
                if (penalty < bestPenalty) {
                    bestPenalty = penalty
                    winner = Candidate(EquationTerm(text, key, mean, scale, weight, nodes, e.lookback), expanded, trials.lastIndex, error)
                }
            }
            val chosen = winner ?: break
            terms += chosen.term
            trials[chosen.trial] = trials[chosen.trial].copy(status = "Selected within development")
            fitted = chosen.predictions
            best = chosen.loss
            if (trials.size == budget) break
        }
        return result(if (terms.isEmpty()) "No expression beat the constant after complexity cost." else "Frozen association only.", baseline, best)
    }

    fun score(model: EquationFit, bars: List<Candle>, points: List<EquationPoint>, guard: () -> Unit = {}): EquationScore {
        require(model.valid && points.all { it.at > model.validationEnds })
        val base = model.intercept
        if (base == null || model.selectedError == null) return EquationScore(0, null, null, points.size)
        val eligible = points.filter { it.index >= MAX_LOOKBACK }
        var n = 0
        var error = 0.0
        var simple = 0.0
        for (part in eligible.chunked(512)) {
            guard()
            val panel = Inputs(bars, part)
            val predictions = DoubleArray(part.size) { base }
            for (term in model.terms) {
                val (expr, nodes) = check(term.expression)
                require(nodes == term.nodes && expr.signalFingerprint == term.fingerprint && expr.lookback == term.lookback)
                val x = panel.evaluate(expr)
                for (i in x.indices) {
                    if (!x[i].isFinite() || abs(x[i]) > 1e6) predictions[i] = Double.NaN
                    else predictions[i] += term.weight * scaled(x[i], term.mean, term.scale)
                }
            }
            for (i in predictions.indices) if (predictions[i].isFinite()) {
                val y = if (part[i].target) 1.0 else 0.0
                val d = predictions[i].coerceIn(0.0, 1.0) - y
                error += d * d
                simple += (base - y) * (base - y)
                n++
            }
        }
        return EquationScore(n, if (n > 0) error / n else null, if (n > 0) simple / n else null, points.size - n)
    }
}
