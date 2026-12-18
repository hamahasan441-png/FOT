package com.fot.core.autonomous.stats

import kotlinx.serialization.Serializable
import kotlin.math.ln
import kotlin.math.sqrt

@Serializable
data class PboResult(
    /** [StatPolicy.PBO_LABEL]; never presented as a probability of profit. */
    val label: String,
    val pbo: Double?,
    val partitions: Int,
    val combinations: Int,
    val configurations: Int,
    val observations: Int,
    /** Logit λ of the in-sample winner's relative out-of-sample rank, one per split. */
    val logits: List<Double>,
    val disclosure: String,
    val verdict: StatVerdict,
)

/**
 * Combinatorially symmetric cross-validation and the probability of backtest overfitting —
 * Bailey, D. H., Borwein, J., López de Prado, M. and Zhu, Q. J. (2017), "The Probability of
 * Backtest Overfitting", Journal of Computational Finance 20(4).
 *
 * The T × N performance matrix (rows = time, columns = configurations) is cut into S equal
 * contiguous row blocks. For every choice C of S/2 blocks as in-sample (the complement is
 * out-of-sample): n* = argmax of the in-sample Sharpe; ω̄ = rank of n* among the out-of-sample
 * Sharpes ÷ (N + 1); λ = ln(ω̄ / (1 − ω̄)). PBO = share of splits with λ ≤ 0 (§2.2, eq. for φ).
 * Rows beyond the last whole block are dropped. Ties take the average rank.
 */
object Cscv {
    const val METHOD = "CSCV_PBO"

    /** [matrix] is indexed `[observation][configuration]`. */
    fun pbo(matrix: Array<DoubleArray>, policy: StatPolicy = StatPolicy.DEFAULT, partitions: Int = policy.cscvPartitions): PboResult {
        val t = matrix.size
        val n = if (t == 0) 0 else matrix[0].size
        fun inconclusive(reason: String) = PboResult(
            StatPolicy.PBO_LABEL, null, partitions, 0, n, t, emptyList(), StatPolicy.PBO_DISCLOSURE,
            StatVerdict.inconclusive(METHOD, policy, t, reason),
        )
        if (n < 2) return inconclusive("Fewer than 2 configurations; selection overfitting cannot be measured.")
        if (partitions < 2 || partitions % 2 != 0) return inconclusive("Partition count must be even and at least 2.")
        if (t < partitions * 2) return inconclusive("Fewer than ${partitions * 2} observations for $partitions partitions.")
        if (matrix.any { it.size != n || !StatMath.allFinite(it) }) return inconclusive("Matrix is ragged or contains NaN or infinite values.")

        val blockLen = t / partitions
        // Per-block sufficient statistics: sum, sum of squares, count per configuration.
        val sums = Array(partitions) { DoubleArray(n) }
        val squares = Array(partitions) { DoubleArray(n) }
        for (b in 0 until partitions) {
            for (r in b * blockLen until (b + 1) * blockLen) {
                val row = matrix[r]
                for (j in 0 until n) { sums[b][j] += row[j]; squares[b][j] += row[j] * row[j] }
            }
        }
        val half = partitions / 2
        val logits = ArrayList<Double>()
        val isSum = DoubleArray(n); val isSq = DoubleArray(n)
        val osSum = DoubleArray(n); val osSq = DoubleArray(n)
        val chosen = BooleanArray(partitions)
        val count = half * blockLen
        forEachCombination(partitions, half) { combo ->
            java.util.Arrays.fill(chosen, false)
            for (c in combo) chosen[c] = true
            java.util.Arrays.fill(isSum, 0.0); java.util.Arrays.fill(isSq, 0.0)
            java.util.Arrays.fill(osSum, 0.0); java.util.Arrays.fill(osSq, 0.0)
            for (b in 0 until partitions) {
                val s = sums[b]; val q = squares[b]
                if (chosen[b]) for (j in 0 until n) { isSum[j] += s[j]; isSq[j] += q[j] }
                else for (j in 0 until n) { osSum[j] += s[j]; osSq[j] += q[j] }
            }
            var best = 0
            var bestValue = Double.NEGATIVE_INFINITY
            for (j in 0 until n) {
                val v = sharpe(isSum[j], isSq[j], count)
                if (v > bestValue) { bestValue = v; best = j }
            }
            val target = sharpe(osSum[best], osSq[best], count)
            var below = 0; var ties = 0
            for (j in 0 until n) {
                val v = sharpe(osSum[j], osSq[j], count)
                if (v < target) below++ else if (v == target && j != best) ties++
            }
            val rank = below + 1 + ties / 2.0
            val omega = rank / (n + 1.0)
            logits.add(ln(omega / (1.0 - omega)))
        }
        val pbo = logits.count { it <= 0.0 }.toDouble() / logits.size
        val verdict = StatVerdict.judge(
            METHOD, policy, t, pbo, { it <= policy.maxPbo },
            "${StatPolicy.PBO_LABEL} ≤ ${policy.maxPbo} over ${logits.size} splits.",
            "${StatPolicy.PBO_LABEL} above ${policy.maxPbo} over ${logits.size} splits: the in-sample winner often ranks at or below median out-of-sample.",
        )
        return PboResult(StatPolicy.PBO_LABEL, pbo, partitions, logits.size, n, t, logits, StatPolicy.PBO_DISCLOSURE, verdict)
    }

    /** Sharpe of a block aggregate; zero variance falls back to a large-magnitude signed mean so ranking stays defined. */
    private fun sharpe(sum: Double, sumSq: Double, count: Int): Double {
        val mean = sum / count
        val variance = (sumSq / count - mean * mean).coerceAtLeast(0.0)
        val sd = sqrt(variance)
        return if (sd > kotlin.math.abs(mean) * 1e-9 && sd > 0.0) mean / sd else mean * 1e15
    }

    /** Visits every k-subset of 0 until n in lexicographic order (deterministic). */
    internal inline fun forEachCombination(n: Int, k: Int, visit: (IntArray) -> Unit) {
        val idx = IntArray(k) { it }
        while (true) {
            visit(idx)
            var i = k - 1
            while (i >= 0 && idx[i] == n - k + i) i--
            if (i < 0) return
            idx[i]++
            for (j in i + 1 until k) idx[j] = idx[j - 1] + 1
        }
    }
}
