package com.fot.core.p23.omega.engine

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Two hidden states with a normal distribution of the returns in each (Baum-Welch). The state of a bar is read
 * forwards only, from this bar and earlier ones. The usual smoothed reading would use later bars.
 */
class HiddenStates private constructor(val mean: DoubleArray, val sigma: DoubleArray, val stay: DoubleArray, private val start: DoubleArray) {
    /** The state with the larger spread of returns. */
    val wild: Int get() = if (sigma[1] >= sigma[0]) 1 else 0

    private fun density(k: Int, r: Double): Double { val z = (r - mean[k]) / sigma[k]; return exp(-0.5 * z * z) / (sigma[k] * sqrt(2 * PI)) }

    /** The chance of [wild] after each return, and the log density that was given to each return before it came. */
    fun filter(returns: DoubleArray): Pair<DoubleArray, DoubleArray> {
        val chance = DoubleArray(returns.size)
        val said = DoubleArray(returns.size)
        var p = start.copyOf()
        for (i in returns.indices) {
            if (i > 0) p = doubleArrayOf(p[0] * stay[0] + p[1] * (1 - stay[1]), p[0] * (1 - stay[0]) + p[1] * stay[1])
            val a = p[0] * density(0, returns[i])
            val b = p[1] * density(1, returns[i])
            val sum = max(a + b, 1e-300)
            said[i] = ln(sum)
            p = doubleArrayOf(a / sum, b / sum)
            chance[i] = p[wild]
        }
        return chance to said
    }

    companion object {
        private const val ROUNDS = 40

        /** Null when the returns do not move. */
        fun fit(r: DoubleArray): HiddenStates? {
            val n = r.size
            if (n < 100) return null
            val m = r.average()
            val s = sqrt(r.sumOf { (it - m) * (it - m) } / n)
            if (!(s > 0)) return null
            var h = HiddenStates(doubleArrayOf(m, m), doubleArrayOf(0.6 * s, 1.6 * s), doubleArrayOf(0.95, 0.95), doubleArrayOf(0.5, 0.5))
            val floor = 0.05 * s
            repeat(ROUNDS) {
                val a = Array(n) { DoubleArray(2) }
                val b = Array(n) { DoubleArray(2) }
                val d = Array(n) { i -> doubleArrayOf(max(h.density(0, r[i]), 1e-300), max(h.density(1, r[i]), 1e-300)) }
                val scale = DoubleArray(n)
                fun step(i: Int, j: Int) = if (i == j) h.stay[i] else 1 - h.stay[i]
                for (i in 0 until n) {
                    for (k in 0..1) a[i][k] = d[i][k] * if (i == 0) h.start[k] else a[i - 1][0] * step(0, k) + a[i - 1][1] * step(1, k)
                    scale[i] = max(a[i][0] + a[i][1], 1e-300)
                    a[i][0] /= scale[i]; a[i][1] /= scale[i]
                }
                b[n - 1] = doubleArrayOf(1.0, 1.0)
                for (i in n - 2 downTo 0) for (k in 0..1) b[i][k] = (step(k, 0) * d[i + 1][0] * b[i + 1][0] + step(k, 1) * d[i + 1][1] * b[i + 1][1]) / scale[i + 1]
                val g = Array(n) { i -> val x = a[i][0] * b[i][0]; val y = a[i][1] * b[i][1]; doubleArrayOf(x / (x + y), y / (x + y)) }
                val same = DoubleArray(2)
                for (i in 0 until n - 1) for (k in 0..1) same[k] += a[i][k] * h.stay[k] * d[i + 1][k] * b[i + 1][k] / scale[i + 1]
                val from = DoubleArray(2) { k -> (0 until n - 1).sumOf { g[it][k] } }
                val all = DoubleArray(2) { k -> from[k] + g[n - 1][k] }
                if (all.any { it < 5 }) return h
                val mean = DoubleArray(2) { k -> (0 until n).sumOf { g[it][k] * r[it] } / all[k] }
                val sigma = DoubleArray(2) { k -> max(floor, sqrt((0 until n).sumOf { g[it][k] * (r[it] - mean[k]) * (r[it] - mean[k]) } / all[k])) }
                h = HiddenStates(mean, sigma, DoubleArray(2) { k -> (same[k] / max(from[k], 1e-9)).coerceIn(0.01, 0.999) }, g[0].copyOf())
            }
            return h
        }
    }
}

/** Whether hidden states said the next return better than a fading volatility does, on returns that they were not fitted to. */
data class HiddenStateCheck(val cases: Int, val gain: Double, val t: Double) {
    val helps: Boolean get() = cases >= 200 && t > 1.645

    companion object {
        private const val FIRST_SHARE = 0.6
        private const val BLOCK = 20
        private const val FADE = 0.94

        /** The states are fitted on the first part only. Null with too few returns. */
        fun of(r: DoubleArray): Triple<HiddenStates, HiddenStateCheck, Double>? {
            if (r.size < 500) return null
            val cut = (r.size * FIRST_SHARE).toInt()
            val h = HiddenStates.fit(r.copyOf(cut)) ?: return null
            val (chance, said) = h.filter(r)
            var v = r.take(50).sumOf { it * it } / 50
            val gains = ArrayList<Double>()
            for (i in r.indices) {
                if (i >= cut && v > 0) gains += said[i] - (-0.5 * ln(2 * PI * v) - r[i] * r[i] / (2 * v))
                v = FADE * v + (1 - FADE) * r[i] * r[i]
            }
            // Neighbours are not independent, so blocks are the cases of the test.
            val blocks = gains.chunked(BLOCK).filter { it.size == BLOCK }.map { it.average() }
            val m = blocks.average()
            val s = sqrt(blocks.sumOf { (it - m) * (it - m) } / (blocks.size - 1))
            return Triple(h, HiddenStateCheck(gains.size, m, if (s > 0) m / (s / sqrt(blocks.size.toDouble())) else 0.0), chance.last())
        }
    }
}
