package com.fot.core.autonomous.stats

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** Outcome of one statistical check. Insufficient or non-finite input is INCONCLUSIVE, never PASS. */
@Serializable
enum class StatOutcome { PASS, FAIL, INCONCLUSIVE }

/**
 * Deterministic verdict of one R02 statistic. [value] is null when it could not be computed
 * (never a fabricated 0). No verdict is a probability of profit.
 */
@Serializable
data class StatVerdict(
    val method: String,
    val outcome: StatOutcome,
    val value: Double?,
    val policyVersion: String,
    val sampleSize: Int,
    val reason: String,
) {
    companion object {
        fun inconclusive(method: String, policy: StatPolicy, sampleSize: Int, reason: String, value: Double? = null) =
            StatVerdict(method, StatOutcome.INCONCLUSIVE, value?.takeIf { it.isFinite() }, policy.version, sampleSize, reason)

        /** PASS when [passes] holds for a finite [value]; non-finite values are INCONCLUSIVE. */
        fun judge(method: String, policy: StatPolicy, sampleSize: Int, value: Double?, passes: (Double) -> Boolean, passReason: String, failReason: String): StatVerdict =
            when {
                value == null || !value.isFinite() -> inconclusive(method, policy, sampleSize, "Numeric failure: value is not finite.")
                passes(value) -> StatVerdict(method, StatOutcome.PASS, value, policy.version, sampleSize, passReason)
                else -> StatVerdict(method, StatOutcome.FAIL, value, policy.version, sampleSize, failReason)
            }
    }
}

/**
 * Versioned thresholds for every R02 verdict. All values are PROVISIONAL until owner decision
 * V5-DEC-06; the version string is recorded in every [StatVerdict].
 */
@Serializable
data class StatPolicy(
    val version: String = VERSION,
    val provisional: Boolean = true,
    /** Probability of backtest overfitting must be at most this. */
    val maxPbo: Double = 0.2,
    /** Deflated Sharpe ratio (a probability that the true Sharpe exceeds the trial-adjusted benchmark) must be at least this. */
    val minDeflatedSharpe: Double = 0.95,
    val minTrades: Int = 30,
    val minFolds: Int = 3,
    val cscvPartitions: Int = 16,
    /** Share of out-of-sample folds with a positive return. */
    val minPositiveFoldShare: Double = 0.5,
    /** Walk-forward efficiency (OOS ÷ IS annualised return). */
    val minWalkForwardEfficiency: Double = 0.5,
    /** FRAGILE when the chosen point beats its neighbourhood median by more than this relative margin. */
    val fragilityMargin: Double = 0.25,
    /** Embargo bars = max holding period × this multiple (rounded up). */
    val embargoHoldingMultiple: Double = 1.0,
    /** A purged fold needs at least this many bars left in each in-sample slice. */
    val minPurgedSliceBars: Int = 20,
    /** Cost multiple at which the strategy must still be profitable. */
    val minBreakEvenCostMultiple: Double = 1.5,
    val bootstrapRuns: Int = 2_000,
) {
    init {
        require(maxPbo in 0.0..1.0 && minDeflatedSharpe in 0.0..1.0) { "probability thresholds must be in [0,1]" }
        require(minTrades >= 2 && minFolds >= 1 && cscvPartitions >= 2 && cscvPartitions % 2 == 0) { "invalid sample thresholds" }
        require(fragilityMargin >= 0.0 && embargoHoldingMultiple >= 0.0 && minPurgedSliceBars >= 1) { "invalid fold thresholds" }
    }

    fun embargoBars(maxHoldingBars: Int): Int = kotlin.math.ceil(maxHoldingBars.coerceAtLeast(0) * embargoHoldingMultiple).toInt()

    companion object {
        const val VERSION = "fot-stat-policy-0.1-PROVISIONAL"
        val DEFAULT = StatPolicy()
        const val PBO_LABEL = "Probability of backtest overfitting"
        const val PBO_DISCLOSURE =
            "Probability of backtest overfitting (CSCV, Bailey et al. 2017): the share of in-sample/out-of-sample splits where the configuration that ranked best in-sample ranked at or below the median out-of-sample. It measures selection overfitting, not the chance of profit."
    }
}

/** Shared numerics for the R02 statistics. Pure, deterministic, no allocation-heavy helpers. */
object StatMath {
    const val EULER_MASCHERONI = 0.5772156649015329

    fun mean(x: DoubleArray): Double = if (x.isEmpty()) Double.NaN else x.sum() / x.size

    /** Sample variance (n − 1). NaN for fewer than two values. */
    fun variance(x: DoubleArray): Double {
        if (x.size < 2) return Double.NaN
        val m = mean(x)
        var s = 0.0
        for (v in x) s += (v - m) * (v - m)
        return s / (x.size - 1)
    }

    /** Population skewness (biased moment estimator, as used by Bailey and López de Prado). */
    fun skewness(x: DoubleArray): Double {
        if (x.size < 3) return Double.NaN
        val m = mean(x)
        var m2 = 0.0
        var m3 = 0.0
        for (v in x) { val d = v - m; m2 += d * d; m3 += d * d * d }
        m2 /= x.size; m3 /= x.size
        return if (m2 <= 0.0) Double.NaN else m3 / Math.pow(m2, 1.5)
    }

    /** Population kurtosis (not excess; normal = 3). */
    fun kurtosis(x: DoubleArray): Double {
        if (x.size < 4) return Double.NaN
        val m = mean(x)
        var m2 = 0.0
        var m4 = 0.0
        for (v in x) { val d = v - m; val d2 = d * d; m2 += d2; m4 += d2 * d2 }
        m2 /= x.size; m4 /= x.size
        return if (m2 <= 0.0) Double.NaN else m4 / (m2 * m2)
    }

    /** Standard normal CDF via the complementary error function (W. J. Cody rational approximation, |error| < 1.2e-7). */
    fun normalCdf(z: Double): Double {
        if (z.isNaN()) return Double.NaN
        return 0.5 * erfc(-z / sqrt(2.0))
    }

    private fun erfc(x: Double): Double {
        // Numerical Recipes erfcc (Chebyshev), fractional error < 1.2e-7 everywhere.
        val z = abs(x)
        val t = 1.0 / (1.0 + 0.5 * z)
        val r = t * exp(
            -z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418 + t * (-0.18628806 +
                t * (0.27886807 + t * (-1.13520398 + t * (1.48851587 + t * (-0.82215223 + t * 0.17087277)))))))),
        )
        return if (x >= 0.0) r else 2.0 - r
    }

    /** Inverse standard normal CDF (P. J. Acklam's algorithm, relative error < 1.15e-9). */
    fun normalQuantile(p: Double): Double {
        if (p.isNaN() || p <= 0.0 || p >= 1.0) return Double.NaN
        val a = doubleArrayOf(-3.969683028665376e+01, 2.209460984245205e+02, -2.759285104469687e+02, 1.383577518672690e+02, -3.066479806614716e+01, 2.506628277459239e+00)
        val b = doubleArrayOf(-5.447609879822406e+01, 1.615858368580409e+02, -1.556989798598866e+02, 6.680131188771972e+01, -1.328068155288572e+01)
        val c = doubleArrayOf(-7.784894002430293e-03, -3.223964580411365e-01, -2.400758277161838e+00, -2.549732539343734e+00, 4.374664141464968e+00, 2.938163982698783e+00)
        val d = doubleArrayOf(7.784695709041462e-03, 3.224671290700398e-01, 2.445134137142996e+00, 3.754408661907416e+00)
        val pLow = 0.02425
        return when {
            p < pLow -> {
                val q = sqrt(-2 * ln(p))
                (((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) / ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1)
            }
            p <= 1 - pLow -> {
                val q = p - 0.5
                val r = q * q
                (((((a[0] * r + a[1]) * r + a[2]) * r + a[3]) * r + a[4]) * r + a[5]) * q / (((((b[0] * r + b[1]) * r + b[2]) * r + b[3]) * r + b[4]) * r + 1)
            }
            else -> {
                val q = sqrt(-2 * ln(1 - p))
                -(((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) / ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1)
            }
        }
    }

    /** How likely Student's t with [freedom] degrees is above [t]: half of the regularised incomplete beta function, by its continued fraction (Lentz). */
    fun studentTail(t: Double, freedom: Double): Double {
        if (t.isNaN() || !freedom.isFinite() || freedom <= 0.0) return Double.NaN
        val half = 0.5 * beta(freedom / 2, 0.5, if (t.isInfinite()) 0.0 else freedom / (freedom + t * t))
        return if (t >= 0) half else 1 - half
    }

    private fun beta(a: Double, b: Double, x: Double): Double {
        if (x <= 0.0) return 0.0
        if (x >= 1.0) return 1.0
        if (x > (a + 1) / (a + b + 2)) return 1 - beta(b, a, 1 - x)
        fun away(v: Double) = if (abs(v) < 1e-300) 1e-300 else v
        var c = 1.0
        var d = 1 / away(1 - (a + b) * x / (a + 1))
        var h = d
        for (m in 1..300) {
            for (term in doubleArrayOf(m * (b - m) * x / ((a + 2 * m - 1) * (a + 2 * m)), -(a + m) * (a + b + m) * x / ((a + 2 * m) * (a + 2 * m + 1)))) {
                d = 1 / away(1 + term * d)
                c = away(1 + term / c)
                h *= d * c
            }
            if (abs(d * c - 1) < 1e-14) break
        }
        return h * exp(logGamma(a + b) - logGamma(a) - logGamma(b) + a * ln(x) + b * ln(1 - x)) / a
    }

    /** Logarithm of the gamma function for x > 0 (Lanczos approximation with g = 7). */
    private fun logGamma(x: Double): Double {
        if (x < 0.5) return ln(Math.PI / kotlin.math.sin(Math.PI * x)) - logGamma(1 - x)
        val t = x + 6.5
        val sum = LANCZOS.foldIndexed(0.0) { i, s, v -> s + if (i == 0) v else v / (x - 1 + i) }
        return 0.5 * ln(2 * Math.PI) + (x - 0.5) * ln(t) - t + ln(sum)
    }

    private val LANCZOS = doubleArrayOf(0.99999999999980993, 676.5203681218851, -1259.1392167224028, 771.32342877765313, -176.61502916214059, 12.507343278686905, -0.13857109526572012, 9.9843695780195716e-6, 1.5056327351493116e-7)

    /** Lag-k sample autocorrelation (biased normalisation). NaN when variance is zero. */
    fun autocorrelation(x: DoubleArray, lag: Int): Double {
        val n = x.size
        if (lag < 0 || lag >= n) return Double.NaN
        val m = mean(x)
        var den = 0.0
        for (v in x) den += (v - m) * (v - m)
        if (den <= 0.0) return Double.NaN
        var num = 0.0
        for (i in 0 until n - lag) num += (x[i] - m) * (x[i + lag] - m)
        return num / den
    }

    fun allFinite(x: DoubleArray): Boolean = x.all { it.isFinite() }

    /** Linear-interpolated quantile of an already sorted array. */
    fun quantileSorted(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return Double.NaN
        if (sorted.size == 1) return sorted[0]
        val h = (sorted.size - 1) * p.coerceIn(0.0, 1.0)
        val lo = kotlin.math.floor(h).toInt()
        val hi = kotlin.math.min(lo + 1, sorted.size - 1)
        return sorted[lo] + (h - lo) * (sorted[hi] - sorted[lo])
    }
}
