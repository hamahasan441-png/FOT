package com.fot.core.p23.quant

import com.fot.core.autonomous.stats.StatMath
import com.fot.core.model.Candle
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class VolatilityModel(val label: String) {
    /** The rule that FOT used until now. */
    FADING("Fading average of the last moves"),
    /** What a stop of two usual bars rests on until now (Wilder 1978). */
    RANGE("Average range of 14 bars"),
    /** The fading average again, but of the whole bars. */
    BARS("Fading average of the whole bars"),
    /** Bollerslev 1986, with the long mean taken from the bars. */
    GARCH("GARCH: a shock, its memory and the usual level"),
    /** Corsi 2009, on logarithms, with the time of the day. */
    HAR("HAR: the last hours, days and weeks together"),
    /** The geometric mean. The two are wrong at different times. */
    MIXED("GARCH and HAR together"),
}

/** How one model did on bars that it had not seen. */
class VolatilityScore(
    val model: VolatilityModel, val cases: Int,
    /** Mean QLIKE loss: 0 is perfect, and too small a forecast costs more than one that is too large. */
    val loss: Double,
    /** How much smaller the loss is than the one of [VolatilityModel.FADING], as a share, and how sure that is (Diebold and Mariano 1995). */
    val better: Double, val t: Double,
    /** The same when only the closes are looked at. They are noisy, but no part of any model. */
    val betterByClose: Double, val tByClose: Double,
)

/**
 * How much the price will move in the next bars, whatever the side. Volatility has a memory, so this can be forecast; the
 * direction cannot be read from it.
 *
 * The size of one bar comes from its open, high, low and close (Rogers and Satchell 1991) and the gap before it. That
 * says far more than the close alone. Every model is judged on later bars that it did not see, and the forecast uses the
 * new one only when it was clearly better there.
 */
class VolatilityForecast private constructor(
    val ahead: Int,
    /** Standard deviation of the logarithm of the price after [ahead] bars. */
    val sigma: Double,
    /** The same by the rule of before. */
    val plain: Double,
    val model: VolatilityModel,
    val scores: List<VolatilityScore>,
    /** Earlier forecasts of [model] against the old rule, by the bar at whose close they were made. No later bar went into them. */
    val ratios: Map<Int, Double>,
    /** What each model says now. */
    val by: Map<VolatilityModel, Double>,
) {
    /** Above 1 when the next bars should move more than the last ones. */
    val ratio: Double get() = sigma / plain

    companion object {
        const val MIN_BARS = 1_000
        /** Bars that a model learns from, and how often it learns again. */
        private const val MEMORY = 5_000
        private const val AGAIN = 250
        private const val FADE = 0.94
        private const val SURE = 2.0
        private val WINDOWS = intArrayOf(3, 12, 48, 240)
        private const val DAY_MS = 86_400_000L

        /** A bar counts as ten usual moves at most. One trade at a wild price would else decide everything for years. */
        private const val WILD = 100.0

        /** Variance of each bar. The first one has no bar before it. */
        internal fun sizes(bars: List<Candle>): DoubleArray {
            var usual = 0.0
            return DoubleArray(bars.size) { i ->
                val b = bars[i]
                val gap = if (i == 0) 0.0 else ln(b.open / bars[i - 1].close)
                val whole = gap * gap + ln(b.high / b.close) * ln(b.high / b.open) + ln(b.low / b.close) * ln(b.low / b.open)
                val size = if (i >= 50 && usual > 0) min(whole, WILD * usual) else whole
                usual += (size - usual) / min(i + 1, 100)
                size
            }
        }

        fun of(bars: List<Candle>, ahead: Int, stepMs: Long): VolatilityForecast? {
            require(ahead >= 1 && stepMs > 0)
            if (bars.size < MIN_BARS + 40 * ahead || bars.any { !(it.low > 0) }) return null
            val d = Data(bars, ahead, stepMs)
            if (!(d.usual > 0)) return null
            val n = bars.size
            val starts = generateSequence(n - 1 - ahead) { it - ahead }.takeWhile { it >= max(MIN_BARS, n / 2) }.toList().asReversed()
            var learned = -AGAIN
            val losses = VolatilityModel.entries.associateWith { ArrayList<Double>() }
            val closes = VolatilityModel.entries.associateWith { ArrayList<Double>() }
            val said = ArrayList<Pair<Int, DoubleArray>>()
            for (s in starts) {
                if (s - learned >= AGAIN) { d.learn(s); learned = s }
                val came = d.came(s)
                if (!(came > 0)) continue
                val close = d.byClose(s)
                val now = DoubleArray(VolatilityModel.entries.size) { d.forecast(VolatilityModel.entries[it], s) }
                said += s to now
                for (m in VolatilityModel.entries) {
                    val f = now[m.ordinal]
                    losses.getValue(m) += (came / f).let { it - ln(it) - 1 }
                    // Without the part that is the same for every model, so a close that did not move does no harm.
                    closes.getValue(m) += close / (f * d.closes) + ln(f)
                }
            }
            d.learn(n - 1)
            val base = losses.getValue(VolatilityModel.FADING)
            val scores = VolatilityModel.entries.map { m ->
                val own = losses.getValue(m)
                val gain = DoubleArray(own.size) { base[it] - own[it] }
                val byClose = DoubleArray(own.size) { closes.getValue(VolatilityModel.FADING)[it] - closes.getValue(m)[it] }
                VolatilityScore(m, own.size, own.average(), gain.average() / base.average(), sure(gain), byClose.average(), sure(byClose))
            }
            // On ten markets the mix was better than the old rule in every one, but a chart holds too few bars to prove that again.
            // So the mix is used unless this market speaks against it. Its closes count too: wild highs and lows of a market with
            // few trades can be foretold and still say nothing about where the price goes.
            val best = if (scores.first { it.model == VolatilityModel.MIXED }.let { it.cases >= 30 && it.t > -SURE && it.tByClose > -SURE }) VolatilityModel.MIXED else VolatilityModel.FADING
            val by = VolatilityModel.entries.associateWith { sqrt(d.forecast(it, n - 1) * d.closes) }
            return VolatilityForecast(ahead, by.getValue(best), by.getValue(VolatilityModel.FADING), best, scores,
                said.associate { (s, f) -> s to sqrt(f[best.ordinal] / f[VolatilityModel.FADING.ordinal]) }, by)
        }

        /** The mean of [x] in its own standard errors, with the memory of neighbours counted (Newey and West 1987). */
        internal fun sure(x: DoubleArray): Double {
            if (x.size < 30) return 0.0
            val m = x.average()
            val lags = (4 * Math.pow(x.size / 100.0, 2.0 / 9)).toInt()
            var v = 0.0
            for (k in 0..lags) {
                var c = 0.0
                for (i in k until x.size) c += (x[i] - m) * (x[i - k] - m)
                v += (if (k == 0) 1.0 else 2 * (1 - k / (lags + 1.0))) * c / x.size
            }
            return if (v > 0) m / sqrt(v / x.size) else 0.0
        }
    }

    /** Everything that is known at each bar. Nothing at a bar uses a later one. */
    private class Data(val bars: List<Candle>, val ahead: Int, val stepMs: Long) {
        private val n = bars.size
        private val size = sizes(bars)
        private val sum = DoubleArray(n + 1).also { for (i in 0 until n) it[i + 1] = it[i] + size[i] }
        val usual = sum[n] / n
        /** No size is smaller, so its logarithm exists. It comes from the bars that were learned, never from later ones. */
        private var floor = 0.0
        private val move = DoubleArray(n) { if (it == 0) 0.0 else ln(bars[it].close / bars[it - 1].close).let { r -> r * r } }
        private fun fade(x: DoubleArray) = DoubleArray(n).also { v -> var y = x.take(50).average(); for (i in 0 until n) { y = FADE * y + (1 - FADE) * x[i]; v[i] = y } }
        private val fading = fade(move)
        private val whole = fade(size)
        private val range = DoubleArray(n).also { v ->
            var x = 0.0
            for (i in 0 until n) {
                val b = bars[i]; val before = if (i == 0) b.open else bars[i - 1].close
                val r = (max(b.high, before) - min(b.low, before)) / b.close
                x = if (i < 14) (x * i + r) / (i + 1) else (13 * x + r) / 14
                v[i] = x * x
            }
        }
        private val slots = if (stepMs >= DAY_MS) 1 else (DAY_MS / max(stepMs, 3_600_000L)).toInt()
        /** The hour of a bar. The one after the last bar follows without a hole. */
        private fun slot(i: Int, later: Int = 0): Int = Math.floorMod((bars[i].openTimeEpochMs + later * stepMs) / (DAY_MS / slots), slots.toLong()).toInt()

        private var scale = DoubleArray(VolatilityModel.entries.size) { 1.0 }
        private var clock = DoubleArray(slots) { 1.0 }
        private var weights = DoubleArray(WINDOWS.size + 1)
        private var alpha = 0.05
        private var beta = 0.9
        private var tuned = false
        private var level = usual
        /** Moves between closes against the size of the bars. A bar of few trades misses its true high and low, so its size is too small. */
        var closes = 1.0; private set
        private val garch = DoubleArray(n)

        fun came(s: Int): Double = sum[s + 1 + ahead] - sum[s + 1]
        fun byClose(s: Int): Double = ln(bars[s + ahead].close / bars[s].close).let { it * it }
        private fun mean(s: Int, k: Int): Double = max(floor, (sum[s + 1] - sum[max(0, s + 1 - k)]) / min(k, s + 1))
        /** The usual share of the hours that come next. */
        private fun hours(s: Int): Double { var x = 0.0; for (k in 1..ahead) x += clock[slot(s, k)]; return x / ahead }
        private fun row(s: Int, j: Int): Double = if (j == 0) 1.0 else ln(mean(s, WINDOWS[j - 1]) / calm(s, WINDOWS[j - 1]))
        /** The same share of the hours that a window saw. */
        private fun calm(s: Int, k: Int): Double { if (k >= slots) return 1.0; var x = 0.0; for (i in 0 until k) x += clock[slot(s - i)]; return x / k }

        private fun raw(m: VolatilityModel, s: Int): Double = when (m) {
            VolatilityModel.FADING -> fading[s]
            VolatilityModel.RANGE -> range[s]
            VolatilityModel.BARS -> whole[s]
            VolatilityModel.GARCH -> { val p = alpha + beta; level + (garch[s] - level) * if (p >= 1) 1.0 else (1 - Math.pow(p, ahead.toDouble())) / ((1 - p) * ahead) }
            VolatilityModel.HAR -> { var y = 0.0; for (j in weights.indices) y += weights[j] * row(s, j); exp(y) * hours(s) }
            VolatilityModel.MIXED -> sqrt(max(floor, raw(VolatilityModel.GARCH, s)) * max(floor, raw(VolatilityModel.HAR, s)))
        }
        fun forecast(m: VolatilityModel, s: Int): Double = max(floor, raw(m, s)) * ahead * scale[m.ordinal]

        /** Learns from the bars up to [end], and only from moves that were over by then. */
        fun learn(end: Int) {
            val from = max(0, end + 1 - MEMORY)
            level = (sum[end + 1] - sum[from]) / (end + 1 - from)
            floor = max(1e-16, level * 1e-4)
            var moved = 0.0
            for (i in max(1, from)..end) moved += move[i]
            closes = moved / (sum[end + 1] - sum[max(1, from)])
            hoursOf(from, end)
            shocks(from, end)
            regress(max(from, WINDOWS.last()), end)
            // Each model may be too small or too large on average. The factor that makes the loss smallest is the mean of came / said.
            for (m in VolatilityModel.entries) {
                var x = 0.0; var k = 0
                var s = end - ahead
                while (s >= max(from, WINDOWS.last())) { x += came(s) / (max(floor, raw(m, s)) * ahead); k++; s -= ahead }
                scale[m.ordinal] = if (k > 0) x / k else 1.0
            }
        }

        private fun hoursOf(from: Int, end: Int) {
            val x = DoubleArray(slots); val c = IntArray(slots)
            for (i in from..end) { x[slot(i)] += size[i]; c[slot(i)]++ }
            // Twenty usual bars for every hour keep a few wild ones from deciding.
            clock = DoubleArray(slots) { (x[it] + 20 * level) / ((c[it] + 20) * level) }
        }

        /** Tries pairs of shock and memory, first coarse and then near the best. */
        private fun shocks(from: Int, end: Int) {
            fun loss(a: Double, b: Double): Double {
                var v = level; var l = 0.0
                val w = level * (1 - a - b)
                for (i in from..end) { l += ln(v) + size[i] / v; v = max(floor, w + a * size[i] + b * v) }
                return l
            }
            var a0 = alpha; var b0 = beta
            // The first time everywhere, later only near the last answer.
            var best = if (tuned) loss(a0, b0) else Double.MAX_VALUE
            if (!tuned) for (a in doubleArrayOf(0.02, 0.05, 0.1, 0.2, 0.35)) for (p in doubleArrayOf(0.8, 0.9, 0.95, 0.98, 0.995)) if (p > a) loss(a, p - a).let { if (it < best) { best = it; a0 = a; b0 = p - a } }
            var step = if (tuned) 0.25 else 0.5
            repeat(if (tuned) 2 else 4) {
                val (a1, p1) = a0 to a0 + b0
                for (fa in doubleArrayOf(1 - step, 1.0, 1 + step)) for (fp in doubleArrayOf(1 - step, 1.0, 1 + step)) {
                    val a = a1 * fa; val p = 1 - (1 - p1) * fp
                    if (p > a && p < 0.9999) loss(a, p - a).let { if (it < best) { best = it; a0 = a; b0 = p - a } }
                }
                step /= 2
            }
            alpha = a0; beta = b0; tuned = true
            var v = level
            val w = level * (1 - alpha - beta)
            // The state must be known after the last bar that was learned as well.
            for (i in from until n) { v = max(floor, w + alpha * size[i] + beta * v); garch[i] = v }
        }

        private fun regress(from: Int, end: Int) {
            val k = weights.size
            val a = Array(k) { DoubleArray(k + 1) }
            val x = DoubleArray(k)
            for (s in from..end - ahead) {
                for (j in 0 until k) x[j] = row(s, j)
                val y = ln(max(floor, came(s) / ahead) / hours(s))
                for (i in 0 until k) { for (j in 0 until k) a[i][j] += x[i] * x[j]; a[i][k] += x[i] * y }
            }
            for (i in 1 until k) a[i][i] += 1e-6 * a[i][i] + 1e-9
            solve(a)?.let { weights = it }
        }

        private fun solve(a: Array<DoubleArray>): DoubleArray? {
            val k = a.size
            for (c in 0 until k) {
                val p = (c until k).maxByOrNull { abs(a[it][c]) }!!
                if (abs(a[p][c]) < 1e-12) return null
                val t = a[c]; a[c] = a[p]; a[p] = t
                for (r in 0 until k) if (r != c) { val f = a[r][c] / a[c][c]; for (j in c..k) a[r][j] -= f * a[c][j] }
            }
            return DoubleArray(k) { a[it][k] / a[it][it] }
        }
    }
}
