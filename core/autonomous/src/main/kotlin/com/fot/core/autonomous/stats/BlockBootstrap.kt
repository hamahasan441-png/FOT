package com.fot.core.autonomous.stats

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

@Serializable
data class BlockBootstrapResult(
    /** "STATIONARY_BLOCK" (default) or "IID" (labelled comparison). */
    val method: String,
    val runs: Int,
    val observations: Int,
    val seed: Long,
    val meanBlockLength: Double?,
    val meanTotal: Double?,
    val p05Total: Double?,
    val p50Total: Double?,
    val p95Total: Double?,
    /** Share of resampled paths ending below zero: a historical resample statistic, not a forecast. */
    val negativeShare: Double?,
    val medianMaxDrawdown: Double?,
    val p95MaxDrawdown: Double?,
    val note: String,
    val verdict: StatVerdict,
)

/**
 * Stationary bootstrap — Politis, D. N. and Romano, J. P. (1994), "The Stationary Bootstrap",
 * JASA 89(428): blocks start at uniform positions, lengths are geometric with mean b, and the
 * series wraps circularly, so resamples stay stationary and keep short-range dependence.
 *
 * Mean block length b is chosen automatically — Politis, D. N. and White, H. (2004), "Automatic
 * Block-Length Selection for the Dependent Bootstrap", Econometric Reviews 23(1), with the
 * correction of Patton, Politis and White (2009):
 * - m̂ = smallest lag after which K_N = max(5, ⌈√log₁₀ n⌉) consecutive autocorrelations are
 *   inside ±c·√(log₁₀ n / n), c = 2; M = 2·m̂ (capped at ⌈√n⌉ + K_N);
 * - Ĝ = Σ_{|k|≤M} λ(k/M)·|k|·R̂(k),  ĝ(0) = Σ_{|k|≤M} λ(k/M)·R̂(k), flat-top λ;
 * - D̂_SB = 2·ĝ(0)²;  b̂ = (2·Ĝ² / D̂_SB)^{1/3} · n^{1/3}, bounded to [1, min(3√n, n/3)].
 */
object BlockBootstrap {
    const val METHOD = "BLOCK_BOOTSTRAP"
    const val STATIONARY = "STATIONARY_BLOCK"
    const val IID = "IID"
    const val NOTE = "Resampled historical outcomes; shows dispersion of the observed sample, not a forecast."

    fun optimalMeanBlockLength(x: DoubleArray): Double {
        val n = x.size
        if (n < 8 || !StatMath.allFinite(x)) return 1.0
        val kN = max(5, ceil(sqrt(log10(n.toDouble()))).toInt())
        val mMax = ceil(sqrt(n.toDouble())).toInt() + kN
        val bound = 2.0 * sqrt(log10(n.toDouble()) / n)
        val rho = DoubleArray(mMax + kN + 1) { k -> if (k < n) StatMath.autocorrelation(x, k) else 0.0 }
        if (rho.any { it.isNaN() }) return 1.0
        var mHat = mMax
        for (m in 0..mMax) {
            var allInside = true
            for (k in 1..kN) if (m + k >= rho.size || abs(rho[m + k]) >= bound) { allInside = false; break }
            if (allInside) { mHat = m; break }
        }
        val bigM = min(2 * max(mHat, 1), mMax)
        val mean = StatMath.mean(x)
        fun acov(k: Int): Double {
            var s = 0.0
            for (i in 0 until n - k) s += (x[i] - mean) * (x[i + k] - mean)
            return s / n
        }
        fun flatTop(t: Double): Double = when {
            abs(t) <= 0.5 -> 1.0
            abs(t) <= 1.0 -> 2.0 * (1.0 - abs(t))
            else -> 0.0
        }
        var g0 = acov(0)
        var bigG = 0.0
        for (k in 1..bigM) {
            val w = flatTop(k.toDouble() / bigM)
            val r = acov(k)
            g0 += 2.0 * w * r
            bigG += 2.0 * w * k * r
        }
        val dSb = 2.0 * g0 * g0
        if (dSb <= 0.0 || !dSb.isFinite()) return 1.0
        val b = (2.0 * bigG * bigG / dSb).pow(1.0 / 3.0) * n.toDouble().pow(1.0 / 3.0)
        val upper = max(1.0, min(3.0 * sqrt(n.toDouble()), n / 3.0))
        return if (b.isFinite()) b.coerceIn(1.0, upper) else 1.0
    }

    /** One stationary-bootstrap resample of [x] (length n). Exposed for tests. */
    fun resample(x: DoubleArray, meanBlock: Double, random: Random): DoubleArray {
        val n = x.size
        val out = DoubleArray(n)
        val p = 1.0 / meanBlock.coerceAtLeast(1.0)
        var pos = random.nextInt(n)
        for (i in 0 until n) {
            out[i] = x[pos]
            pos = if (random.nextDouble() < p) random.nextInt(n) else (pos + 1) % n
        }
        return out
    }

    /** The [low] and [high] end of the range of a mean, and how likely the mean is this far above zero by [chance] alone. */
    class MeanTest(val low: Double, val high: Double, val chance: Double)

    /** The range of the mean that leaves out the share [tail] of the resamples at each end, or null when there are too few values. */
    fun meanRange(values: DoubleArray, tail: Double, runs: Int, seed: Long, policy: StatPolicy = StatPolicy.DEFAULT): Pair<Double, Double>? =
        meanTest(values, tail, runs, seed, policy)?.let { it.low to it.high }

    /**
     * [meanRange] with the chance of the result. The resamples cannot show a chance below one in [runs], and in the far
     * tail they are too hopeful. So Student's t is asked as well, with the error of the mean from the resamples and one
     * independent value for each block, and the larger of both chances counts.
     */
    fun meanTest(values: DoubleArray, tail: Double, runs: Int, seed: Long, policy: StatPolicy = StatPolicy.DEFAULT): MeanTest? {
        require(tail > 0.0 && tail < 0.5 && runs > 0)
        if (values.size < policy.minTrades || !StatMath.allFinite(values)) return null
        val block = optimalMeanBlockLength(values)
        val random = Random(seed)
        val means = DoubleArray(runs) { resample(values, block, random).average() }.also { it.sort() }
        val independent = values.size / block
        val error = sqrt(StatMath.variance(means).takeIf { it.isFinite() } ?: 0.0) * sqrt(independent / (independent - 1))
        val mean = values.average()
        val far = if (error > 0) StatMath.studentTail(mean / error, independent - 1) else if (mean > 0) 0.0 else 1.0
        return MeanTest(StatMath.quantileSorted(means, tail), StatMath.quantileSorted(means, 1 - tail), max(means.count { it <= 0 }.toDouble() / runs, far))
    }

    fun run(
        values: DoubleArray,
        runs: Int,
        seed: Long,
        policy: StatPolicy = StatPolicy.DEFAULT,
        method: String = STATIONARY,
        meanBlock: Double? = null,
    ): BlockBootstrapResult {
        val n = values.size
        fun inconclusive(reason: String) = BlockBootstrapResult(method, 0, n, seed, null, null, null, null, null, null, null, null, NOTE, StatVerdict.inconclusive(METHOD, policy, n, reason))
        if (!StatMath.allFinite(values)) return inconclusive("Values contain NaN or infinite numbers.")
        if (n < policy.minTrades) return inconclusive("Fewer than ${policy.minTrades} observations.")
        val cappedRuns = runs.coerceIn(0, policy.bootstrapRuns.coerceAtLeast(1) * 10)
        if (cappedRuns < 1) return inconclusive("No bootstrap runs requested.")
        val block = if (method == IID) 1.0 else (meanBlock ?: optimalMeanBlockLength(values))
        val random = Random(seed)
        val totals = DoubleArray(cappedRuns)
        val drawdowns = DoubleArray(cappedRuns)
        val p = 1.0 / block
        for (r in 0 until cappedRuns) {
            var equity = 0.0; var peak = 0.0; var maxDd = 0.0
            var pos = random.nextInt(n)
            for (i in 0 until n) {
                equity += values[pos]
                if (equity > peak) peak = equity
                if (peak - equity > maxDd) maxDd = peak - equity
                pos = if (method == IID || random.nextDouble() < p) random.nextInt(n) else (pos + 1) % n
            }
            totals[r] = equity; drawdowns[r] = maxDd
        }
        val sortedTotals = totals.sortedArray()
        val sortedDd = drawdowns.sortedArray()
        val negative = totals.count { it < 0.0 }.toDouble() / cappedRuns
        val verdict = StatVerdict(
            METHOD,
            if (StatMath.quantileSorted(sortedTotals, 0.05) > 0.0) StatOutcome.PASS else StatOutcome.FAIL,
            StatMath.quantileSorted(sortedTotals, 0.05),
            policy.version,
            n,
            "5th percentile of resampled totals ${if (StatMath.quantileSorted(sortedTotals, 0.05) > 0.0) "is" else "is not"} above zero ($method, mean block ${String.format(java.util.Locale.ROOT, "%.2f", block)}).",
        )
        return BlockBootstrapResult(
            method = method,
            runs = cappedRuns,
            observations = n,
            seed = seed,
            meanBlockLength = block,
            meanTotal = totals.average(),
            p05Total = StatMath.quantileSorted(sortedTotals, 0.05),
            p50Total = StatMath.quantileSorted(sortedTotals, 0.5),
            p95Total = StatMath.quantileSorted(sortedTotals, 0.95),
            negativeShare = negative,
            medianMaxDrawdown = StatMath.quantileSorted(sortedDd, 0.5),
            p95MaxDrawdown = StatMath.quantileSorted(sortedDd, 0.95),
            note = NOTE,
            verdict = verdict,
        )
    }
}
