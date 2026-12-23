package com.fot.core.p23.benchmark

import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.model.Candle
import com.fot.core.p23.quant.level.LevelModel
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.quant.level.LevelTest
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Compares other algorithm families with the logistic model that FOT uses for price levels. Every
 * setting below was fixed before the first run on market data. All of them learn from the past only.
 */
internal object LevelModelFamilies {
    /** Gain in log loss for each later test, the same tests for every family. */
    class Scores(val name: String, val gain: DoubleArray) {
        val mean get() = gain.average()
        val z: Double get() { val m = mean; val sd = sqrt(gain.sumOf { (it - m) * (it - m) } / (gain.size - 1)); return if (sd == 0.0) 0.0 else m / (sd / sqrt(gain.size.toDouble())) }
        val p05 get() = BlockBootstrap.run(gain, 1_000, 7L).p05Total?.div(gain.size) ?: Double.NaN
    }

    /** Every family against the chance, and every other family against the logistic model. */
    fun compare(bars: List<Candle>, tests: List<LevelTest>, features: Int): List<Scores> {
        val returns = DoubleArray(bars.size) { if (it == 0) 0.0 else ln(bars[it].close / bars[it - 1].close) }
        val kalman = kalmanSlope(bars)
        val entropy = permutationEntropy(bars)
        val gains = LinkedHashMap<String, ArrayList<Double>>()
        val start = tests.size / 2
        for (fold in 0 until FOLDS) {
            val from = start + (tests.size - start) * fold / FOLDS
            val to = start + (tests.size - start) * (fold + 1) / FOLDS
            if (from == to) continue
            val past = tests.subList(0, from).filter { it.endIndex < tests[from].index }
            val now = tests.subList(from, to)
            val logistic = fit(past, features) { it.values }
            val base = now.map { logistic.probability(it.chance, it.values) }
            fun add(name: String, p: (LevelTest) -> Double) = now.forEachIndexed { i, t ->
                val loss = LevelStudy.loss(p(t), t.reversed)
                gains.getOrPut("$name$CHANCE") { ArrayList() } += LevelStudy.loss(t.chance, t.reversed) - loss
                if (name != LOGISTIC) gains.getOrPut("$name$MODEL") { ArrayList() } += LevelStudy.loss(base[i], t.reversed) - loss
            }
            add(LOGISTIC) { logistic.probability(it.chance, it.values) }
            val boost = Boosting.fit(past)
            add("boosted trees") { boost.probability(it) }
            add("average of both") { (boost.probability(it) + logistic.probability(it.chance, it.values)) / 2 }
            fun extra(name: String, more: (LevelTest) -> DoubleArray) {
                val model = fit(past, features + more(past.first()).size) { it.values + more(it) }
                add(name) { model.probability(it.chance, it.values + more(it)) }
            }
            val calm = hiddenStates(returns, tests[from].index)
            extra("+ hidden volatility state") { doubleArrayOf(calm[it.index]) }
            extra("+ Kalman trend") { doubleArrayOf((if (it.support) 1 else -1) * kalman[it.index]) }
            extra("+ permutation entropy") { doubleArrayOf(entropy[it.index]) }
            val centers = clusters(past.map { it.values })
            extra("+ clusters") { t -> val c = centers.nearest(t.values); DoubleArray(CLUSTERS - 1) { if (c == it) 1.0 else 0.0 } }
        }
        return gains.map { (name, g) -> Scores(name, g.toDoubleArray()) }.sortedBy { it.name.endsWith(MODEL) }
    }

    private fun fit(tests: List<LevelTest>, features: Int, values: (LevelTest) -> DoubleArray) =
        LevelModel.fit(tests.map { it.chance }.toDoubleArray(), tests.map(values), tests.map { it.reversed }.toBooleanArray(), features)

    /** Newton boosting of trees with two splits in a row, starting from the chance. */
    private class Boosting(private val trees: List<Node>) {
        fun probability(t: LevelTest): Double = logistic(ln(t.chance / (1 - t.chance)) + trees.sumOf { it.value(t.values) } * RATE)

        class Node(val feature: Int, val cut: Double, val low: Node?, val high: Node?, val leaf: Double) {
            fun value(v: DoubleArray): Double = if (low == null) leaf else if (v[feature] <= cut) low.value(v) else high!!.value(v)
        }

        companion object {
            const val RATE = 0.05
            const val TREES = 100
            const val DEPTH = 2
            const val MIN_LEAF = 50
            const val PENALTY = 10.0

            fun fit(tests: List<LevelTest>): Boosting {
                val features = tests.first().values.size
                val score = DoubleArray(tests.size) { ln(tests[it].chance / (1 - tests[it].chance)) }
                val order = Array(features) { k -> tests.indices.sortedBy { tests[it].values[k] }.toIntArray() }
                val g = DoubleArray(tests.size)
                val h = DoubleArray(tests.size)
                val trees = List(TREES) {
                    for (i in tests.indices) { val p = logistic(score[i]); g[i] = (if (tests[i].reversed) 1.0 else 0.0) - p; h[i] = p * (1 - p) }
                    val tree = grow(tests, order, g, h, BooleanArray(tests.size) { true }, DEPTH)
                    for (i in tests.indices) score[i] += RATE * tree.value(tests[i].values)
                    tree
                }
                return Boosting(trees)
            }

            private fun grow(tests: List<LevelTest>, order: Array<IntArray>, g: DoubleArray, h: DoubleArray, here: BooleanArray, depth: Int): Node {
                var sumG = 0.0; var sumH = 0.0; var n = 0
                for (i in here.indices) if (here[i]) { sumG += g[i]; sumH += h[i]; n++ }
                val leaf = Node(0, 0.0, null, null, sumG / (sumH + PENALTY))
                if (depth == 0) return leaf
                var best = 1e-9; var feature = -1; var cut = 0.0
                for (k in order.indices) {
                    var lg = 0.0; var lh = 0.0; var ln = 0; var last = Double.NaN
                    for (i in order[k]) {
                        if (!here[i]) continue
                        val v = tests[i].values[k]
                        if (ln >= MIN_LEAF && n - ln >= MIN_LEAF && v > last) {
                            val gain = lg * lg / (lh + PENALTY) + (sumG - lg) * (sumG - lg) / (sumH - lh + PENALTY) - sumG * sumG / (sumH + PENALTY)
                            if (gain > best) { best = gain; feature = k; cut = (v + last) / 2 }
                        }
                        lg += g[i]; lh += h[i]; ln++; last = v
                    }
                }
                if (feature < 0) return leaf
                val low = BooleanArray(here.size) { here[it] && tests[it].values[feature] <= cut }
                val high = BooleanArray(here.size) { here[it] && tests[it].values[feature] > cut }
                return Node(feature, cut, grow(tests, order, g, h, low, depth - 1), grow(tests, order, g, h, high, depth - 1), 0.0)
            }
        }
    }

    /** Two states with normal returns, fitted to the bars before [until]. The value is the filtered chance of the calm state. */
    fun hiddenStates(r: DoubleArray, until: Int): DoubleArray {
        val sd = sqrt((1 until until).sumOf { r[it] * r[it] } / (until - 1))
        val s = doubleArrayOf(sd * 0.6, sd * 1.8)
        val stay = doubleArrayOf(0.98, 0.98)
        fun density(x: Double, k: Int) = exp(-x * x / (2 * s[k] * s[k])) / (s[k] * sqrt(2 * PI)) + 1e-300
        fun filter(n: Int): DoubleArray {
            val out = DoubleArray(n)
            var p = 0.5
            for (t in 0 until n) {
                val a = p * stay[0] + (1 - p) * (1 - stay[1])
                val x = a * density(r[t], 0); val y = (1 - a) * density(r[t], 1)
                p = x / (x + y); out[t] = p
            }
            return out
        }
        repeat(15) {
            val f = filter(until)
            var next = f[until - 1]
            val weight = DoubleArray(2); val square = DoubleArray(2); val from = DoubleArray(2); val stayed = DoubleArray(2)
            weight[0] += next; weight[1] += 1 - next
            square[0] += next * r[until - 1] * r[until - 1]; square[1] += (1 - next) * r[until - 1] * r[until - 1]
            for (t in until - 2 downTo 0) {
                val a = f[t] * stay[0] + (1 - f[t]) * (1 - stay[1])
                val both0 = f[t] * stay[0] * next / a
                val both1 = (1 - f[t]) * stay[1] * (1 - next) / (1 - a)
                val now = both0 + f[t] * (1 - stay[0]) * (1 - next) / (1 - a)
                from[0] += now; from[1] += 1 - now; stayed[0] += both0; stayed[1] += both1
                weight[0] += now; weight[1] += 1 - now
                square[0] += now * r[t] * r[t]; square[1] += (1 - now) * r[t] * r[t]
                next = now
            }
            for (k in 0..1) { s[k] = sqrt(square[k] / weight[k]).coerceAtLeast(1e-9); stay[k] = (stayed[k] / from[k]).coerceIn(0.5, 0.9999) }
        }
        return filter(r.size)
    }

    /** Slope of a local linear trend in units of its own usual size over 100 bars. */
    fun kalmanSlope(bars: List<Candle>): DoubleArray {
        var level = ln(bars[0].close); var slope = 0.0
        var a = 1.0; var b = 0.0; var c = 1.0
        // Shares of the observation noise. They give a trend of about 20 bars.
        val levelNoise = 0.01; val slopeNoise = 0.0001
        var usual = 0.0
        return DoubleArray(bars.size) { t ->
            level += slope
            val pa = a + 2 * b + c + levelNoise; val pb = b + c; val pc = c + slopeNoise
            val gain = pa / (pa + 1); val gainSlope = pb / (pa + 1)
            val miss = ln(bars[t].close) - level
            level += gain * miss; slope += gainSlope * miss
            a = (1 - gain) * pa; b = (1 - gain) * pb; c = pc - gainSlope * pb
            usual += (slope * slope - usual) / 100
            if (usual > 0) slope / sqrt(usual) else 0.0
        }
    }

    /** Disorder of the last 100 closes: how evenly the six orders of three neighbours occur. 1 is a coin. */
    fun permutationEntropy(bars: List<Candle>): DoubleArray {
        val window = 100
        val count = IntArray(6)
        fun order(t: Int): Int {
            val x = bars[t - 2].close; val y = bars[t - 1].close; val z = bars[t].close
            return if (x <= y) (if (y <= z) 0 else if (x <= z) 1 else 2) else if (x <= z) 3 else if (y <= z) 4 else 5
        }
        return DoubleArray(bars.size) { t ->
            if (t >= 2) count[order(t)]++
            if (t >= window + 2) count[order(t - window)]--
            val n = count.sum()
            if (n == 0) 1.0 else -count.filter { it > 0 }.sumOf { val p = it.toDouble() / n; p * ln(p) } / ln(6.0)
        }
    }

    private const val CLUSTERS = 4

    private class Centers(val mean: DoubleArray, val scale: DoubleArray, val points: List<DoubleArray>) {
        fun standard(v: DoubleArray) = DoubleArray(v.size) { (v[it] - mean[it]) / scale[it] }
        fun nearest(v: DoubleArray): Int = closest(standard(v), points)
    }

    private fun distance(a: DoubleArray, b: DoubleArray): Double { var d = 0.0; for (k in a.indices) d += (a[k] - b[k]) * (a[k] - b[k]); return d }
    private fun closest(v: DoubleArray, points: List<DoubleArray>) = points.indices.minByOrNull { distance(v, points[it]) }!!

    private fun clusters(values: List<DoubleArray>): Centers {
        val width = values.first().size
        val mean = DoubleArray(width) { k -> values.sumOf { it[k] } / values.size }
        val scale = DoubleArray(width) { k -> sqrt(values.sumOf { (it[k] - mean[k]) * (it[k] - mean[k]) } / values.size).coerceAtLeast(1e-12) }
        val z = values.map { v -> DoubleArray(width) { (v[it] - mean[it]) / scale[it] } }
        val random = Random(11)
        val points = arrayListOf(z[random.nextInt(z.size)])
        while (points.size < CLUSTERS) {
            val d = DoubleArray(z.size) { i -> points.minOf { distance(z[i], it) } }
            var pick = random.nextDouble() * d.sum(); var i = 0
            while (i < z.size - 1 && pick > d[i]) pick -= d[i++]
            points += z[i]
        }
        repeat(25) {
            val groups = z.groupBy { closest(it, points) }
            for ((c, g) in groups) points[c] = DoubleArray(width) { k -> g.sumOf { it[k] } / g.size }
        }
        return Centers(mean, scale, points)
    }

    private fun logistic(x: Double) = 1 / (1 + exp(-x.coerceIn(-30.0, 30.0)))
    private const val FOLDS = 5
    const val LOGISTIC = "logistic"
    const val CHANCE = " / chance"
    const val MODEL = " / logistic"
}
