package com.fot.core.autonomous.stats

import kotlinx.serialization.Serializable
import kotlin.math.E
import kotlin.math.sqrt

/** Raw and deflated Sharpe, shown side by side (never deflated instead of raw). */
@Serializable
data class DeflatedSharpeResult(
    /** Per-observation (non-annualised) Sharpe ratio of the selected configuration. */
    val rawSharpe: Double?,
    /** Expected maximum Sharpe under the null across the trials (SR₀), per observation. */
    val benchmarkSharpe: Double?,
    /** DSR = PSR(SR₀): probability-like confidence that the true Sharpe exceeds SR₀. */
    val deflatedSharpe: Double?,
    val trials: Int,
    val observations: Int,
    val skewness: Double?,
    val kurtosis: Double?,
    val trialCountVerified: Boolean,
    val verdict: StatVerdict,
)

/**
 * Deflated Sharpe Ratio — Bailey, D. H. and López de Prado, M. (2014), "The Deflated Sharpe Ratio:
 * Correcting for Selection Bias, Backtest Overfitting and Non-Normality", Journal of Portfolio
 * Management 40(5).
 *
 * - Eq. (2), probabilistic Sharpe ratio:
 *   PSR(SR*) = Φ( (SR̂ − SR*)·√(T − 1) / √(1 − γ̂₃·SR̂ + (γ̂₄ − 1)/4 · SR̂²) )
 * - Eq. (3), expected maximum Sharpe of N independent trials under the null:
 *   SR₀ = √V[SR̂ₙ] · ( (1 − γ)·Φ⁻¹(1 − 1/N) + γ·Φ⁻¹(1 − 1/(N·e)) ),  γ = Euler–Mascheroni.
 * - DSR = PSR(SR₀).
 *
 * SR̂, SR₀ and √V[SR̂ₙ] are all per observation (not annualised). γ̂₄ is kurtosis, not excess.
 */
object DeflatedSharpe {
    const val METHOD = "DEFLATED_SHARPE"

    fun expectedMaxSharpe(trials: Int, sharpeVarianceAcrossTrials: Double): Double {
        if (trials < 1 || !sharpeVarianceAcrossTrials.isFinite() || sharpeVarianceAcrossTrials < 0.0) return Double.NaN
        if (trials == 1) return 0.0
        val g = StatMath.EULER_MASCHERONI
        val a = StatMath.normalQuantile(1.0 - 1.0 / trials)
        val b = StatMath.normalQuantile(1.0 - 1.0 / (trials * E))
        return sqrt(sharpeVarianceAcrossTrials) * ((1.0 - g) * a + g * b)
    }

    fun probabilisticSharpe(sharpe: Double, benchmark: Double, observations: Int, skewness: Double, kurtosis: Double): Double {
        if (observations < 2) return Double.NaN
        val denom = 1.0 - skewness * sharpe + (kurtosis - 1.0) / 4.0 * sharpe * sharpe
        if (!denom.isFinite() || denom <= 0.0) return Double.NaN
        return StatMath.normalCdf((sharpe - benchmark) * sqrt(observations - 1.0) / sqrt(denom))
    }

    /** From summary statistics (used by the paper's worked example). */
    fun fromMoments(
        sharpe: Double,
        observations: Int,
        skewness: Double,
        kurtosis: Double,
        trials: Int,
        sharpeVarianceAcrossTrials: Double,
        policy: StatPolicy = StatPolicy.DEFAULT,
        trialCountVerified: Boolean = true,
    ): DeflatedSharpeResult {
        val sr0 = expectedMaxSharpe(trials, sharpeVarianceAcrossTrials)
        val dsr = probabilisticSharpe(sharpe, sr0, observations, skewness, kurtosis)
        val verdict = when {
            !trialCountVerified -> StatVerdict.inconclusive(METHOD, policy, observations, "Trial count unverified (trial registry write failed); DSR cannot be trusted.", dsr)
            observations < policy.minTrades -> StatVerdict.inconclusive(METHOD, policy, observations, "Fewer than ${policy.minTrades} observations.", dsr)
            else -> StatVerdict.judge(
                METHOD, policy, observations, dsr, { it >= policy.minDeflatedSharpe },
                "Deflated Sharpe ≥ ${policy.minDeflatedSharpe} after adjusting for $trials trials and non-normality.",
                "Deflated Sharpe below ${policy.minDeflatedSharpe} after adjusting for $trials trials and non-normality.",
            )
        }
        return DeflatedSharpeResult(
            rawSharpe = sharpe.takeIf { it.isFinite() },
            benchmarkSharpe = sr0.takeIf { it.isFinite() },
            deflatedSharpe = dsr.takeIf { it.isFinite() },
            trials = trials,
            observations = observations,
            skewness = skewness.takeIf { it.isFinite() },
            kurtosis = kurtosis.takeIf { it.isFinite() },
            trialCountVerified = trialCountVerified,
            verdict = verdict,
        )
    }

    /**
     * From the selected configuration's returns. [trialSharpes] are the per-observation Sharpe
     * ratios of every configuration tried in the family (their variance feeds SR₀); when fewer
     * than two are known, [trials] alone is used with the variance of the estimator, 1/T.
     */
    fun evaluate(
        returns: DoubleArray,
        trials: Int,
        trialSharpes: DoubleArray = DoubleArray(0),
        policy: StatPolicy = StatPolicy.DEFAULT,
        trialCountVerified: Boolean = true,
    ): DeflatedSharpeResult {
        val n = returns.size
        fun empty(reason: String) = DeflatedSharpeResult(null, null, null, trials, n, null, null, trialCountVerified, StatVerdict.inconclusive(METHOD, policy, n, reason))
        if (!StatMath.allFinite(returns)) return empty("Returns contain NaN or infinite values.")
        if (n < 4) return empty("Fewer than 4 observations; Sharpe moments undefined.")
        if (trials < 1) return empty("Trial count must be at least 1.")
        val sd = sqrt(StatMath.variance(returns))
        val mean = StatMath.mean(returns)
        // Rounding leaves ~1e-18 relative spread on constant input; treat that as zero variance.
        if (!sd.isFinite() || sd <= kotlin.math.abs(mean) * 1e-9 || sd == 0.0) return empty("Zero-variance returns: Sharpe is undefined.")
        val sharpe = mean / sd
        val skew = StatMath.skewness(returns)
        val kurt = StatMath.kurtosis(returns)
        val variance = if (trialSharpes.size >= 2 && StatMath.allFinite(trialSharpes)) StatMath.variance(trialSharpes) else 1.0 / n
        return fromMoments(sharpe, n, skew, kurt, trials, variance, policy, trialCountVerified)
    }
}
