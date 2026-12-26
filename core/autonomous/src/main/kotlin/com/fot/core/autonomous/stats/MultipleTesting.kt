package com.fot.core.autonomous.stats

import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Corrections for many tests on the same data. Whoever tests twenty conditions finds one that looks real by chance, so a
 * study that tests several reports the corrected values. Both give the same numbers as R's `p.adjust`.
 */
object MultipleTesting {
    /** Benjamini–Hochberg: controls the share of false findings among those that pass. Same order as [p]. */
    fun benjaminiHochberg(p: DoubleArray): DoubleArray {
        val m = p.size
        val order = p.indices.sortedBy { p[it] }
        val adjusted = DoubleArray(m)
        var running = 1.0
        for (rank in m downTo 1) {
            val i = order[rank - 1]
            running = minOf(running, p[i] * m / rank)
            adjusted[i] = running.coerceIn(0.0, 1.0)
        }
        return adjusted
    }

    /** Holm: controls the chance of even one false finding. Stricter; used to confirm a few findings on new data. Same order as [p]. */
    fun holm(p: DoubleArray): DoubleArray {
        val m = p.size
        val order = p.indices.sortedBy { p[it] }
        val adjusted = DoubleArray(m)
        var running = 0.0
        for (rank in 1..m) {
            val i = order[rank - 1]
            running = maxOf(running, minOf(1.0, p[i] * (m - rank + 1)))
            adjusted[i] = running
        }
        return adjusted
    }
}

/**
 * A Mann–Whitney U test of [n1] values against [n2] others. [effect] is Cliff's delta: +1 when every value of the first
 * group is above every value of the second, 0 when the groups mix evenly, -1 when every one is below.
 */
data class RankTest(val u: Double, val z: Double, val pTwoSided: Double, val effect: Double, val n1: Int, val n2: Int)

object RankTests {
    /**
     * Mann–Whitney U of [a] against [b] with the normal approximation, tie and continuity correction (as `wilcox.test` with
     * `exact = FALSE`). It needs no normal distribution of the values. Null when a group has fewer than 2 finite values or when
     * all values are equal.
     */
    fun mannWhitney(a: DoubleArray, b: DoubleArray): RankTest? {
        val x = a.filter { it.isFinite() }
        val y = b.filter { it.isFinite() }
        val n1 = x.size
        val n2 = y.size
        if (n1 < 2 || n2 < 2) return null
        val all = (x.map { it to 0 } + y.map { it to 1 }).sortedBy { it.first }
        val n = all.size
        var rankSumA = 0.0
        var ties = 0.0
        var i = 0
        while (i < n) {
            var j = i
            while (j + 1 < n && all[j + 1].first == all[i].first) j++
            val rank = (i + j) / 2.0 + 1.0
            val t = (j - i + 1).toDouble()
            if (t > 1) ties += t * t * t - t
            for (k in i..j) if (all[k].second == 0) rankSumA += rank
            i = j + 1
        }
        val u = rankSumA - n1 * (n1 + 1) / 2.0
        val mean = n1.toDouble() * n2 / 2.0
        val variance = n1.toDouble() * n2 / 12.0 * ((n + 1) - ties / (n.toDouble() * (n - 1)))
        if (variance <= 0.0) return null
        val diff = u - mean
        val z = (diff - 0.5 * sign(diff)) / sqrt(variance)
        val p = (2 * (1 - StatMath.normalCdf(abs(z)))).coerceIn(0.0, 1.0)
        return RankTest(u, z, p, 2 * u / (n1.toDouble() * n2) - 1, n1, n2)
    }
}
