package com.fot.core.autonomous.evolution

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.max

/**
 * V5 R07 thresholds, versioned. Values are PROVISIONAL with the R02 statistics policy (V5-DEC-06).
 *
 * CUSUM (lower, one-sided) on paper-forward R-multiples x_t against the version's OOS baseline mean μ and standard
 * deviation σ: `S_t = max(0, S_{t-1} + (μ - k) - x_t)`; the alarm fires when `S_t > h`.
 *
 * The slack k is half of what the monitor looks for (Page 1954), and that is the loss of the whole edge: k = μ/2. The
 * threshold h follows from [falseAlarmTrades]. Version 0.1 had k = 0.5 σ and h = 4 σ, which look for a loss of one σ. An
 * edge is much smaller than that: a rule that wins twice its risk and lost an edge of 0.2 R was noticed after 350 trades.
 */
@Serializable
data class DegradationPolicy(
    val version: String = VERSION,
    val minBaselineTrades: Int = 30,
    val minPaperTrades: Int = 5,
    /** Limits of the slack in σ. Below the first one the monitor would wait for hundreds of trades. */
    val minSlackSigma: Double = 0.05,
    val maxSlackSigma: Double = 0.5,
    /** Trades between two alarms while nothing has changed, on average. The value that version 0.1 had for normal results. */
    val falseAlarmTrades: Double = 338.0,
    /** A regime with fewer OOS trades than this in the baseline is unfamiliar for the strategy. */
    val minRegimeOosTrades: Int = 10,
) {
    companion object {
        /** How far a sum of normal steps goes beyond a line that it crosses, in σ. */
        private const val OVERSHOOT = 1.166
        const val VERSION = "fot-degradation-policy-0.2-PROVISIONAL"
        val DEFAULT = DegradationPolicy()
    }

    fun slackSigma(mean: Double, stdDev: Double): Double = (mean / stdDev / 2).coerceIn(minSlackSigma, maxSlackSigma)

    /** The threshold in σ for a slack of [slack] σ: Siegmund's approximation (1985) of the time to a false alarm, solved for the threshold. */
    fun thresholdSigma(slack: Double): Double {
        fun trades(h: Double) = (2 * slack * (h + OVERSHOOT)).let { exp(it) - it - 1 } / (2 * slack * slack)
        var low = 0.0
        var high = 1.0
        while (trades(high) < falseAlarmTrades) high *= 2
        repeat(60) { val middle = (low + high) / 2; if (trades(middle) < falseAlarmTrades) low = middle else high = middle }
        return high
    }
}

@Serializable
enum class MonitorStatus { INACTIVE, MONITORING, DEGRADATION_SUSPECTED }

@Serializable
enum class StrategyFlag(val label: String) {
    DEGRADATION_SUSPECTED("Degradation suspected"),
    REGIME_UNFAMILIAR("Unfamiliar regime"),
    FRAGILE_PARAMETERS("Fragile parameters"),
}

data class DegradationState(
    val versionId: String,
    val status: MonitorStatus,
    /** Why the monitor is INACTIVE, or what it is watching. */
    val reason: String,
    val cusum: Double,
    val threshold: Double?,
    val tradesSeen: Int,
    val baselineMean: Double?,
    val baselineStdDev: Double?,
    /** 1-based index of the paper trade at which the alarm first fired. */
    val alarmAtTrade: Int?,
    val policyVersion: String,
)

/**
 * V5 R07: watches paper-forward results of one strategy version. It holds no store and no engine: it can
 * only report. It never disables, edits, promotes or rolls back anything. Each [update] is O(1).
 *
 * The monitor is INACTIVE (with a reason, never a silent pass) when the version has no OOS baseline, the
 * baseline is too small or degenerate, or an input is not finite.
 */
class DegradationMonitor(
    val versionId: String,
    baseline: OosBaseline?,
    private val policy: DegradationPolicy = DegradationPolicy.DEFAULT,
) {
    private val mean: Double?
    private val sd: Double?
    private val k: Double
    private val h: Double?
    private var inactiveReason: String?
    private var s = 0.0
    private var n = 0
    private var alarmAt: Int? = null

    init {
        val m = baseline?.mean
        val d = baseline?.stdDev
        inactiveReason = when {
            baseline == null -> "No OOS baseline is recorded with version $versionId."
            baseline.tradeCount < policy.minBaselineTrades -> "OOS baseline has ${baseline.tradeCount} trades; the policy needs ${policy.minBaselineTrades}."
            m == null || d == null || !m.isFinite() || !d.isFinite() -> "OOS baseline statistics are not finite."
            d <= 0.0 -> "OOS baseline has zero spread; CUSUM threshold undefined."
            else -> null
        }
        mean = m?.takeIf { inactiveReason == null }
        sd = d?.takeIf { inactiveReason == null }
        val slack = if (sd == null) null else policy.slackSigma(mean!!, sd)
        k = if (slack == null) 0.0 else slack * sd!!
        h = slack?.let { policy.thresholdSigma(it) * sd!! }
    }

    val state: DegradationState get() = snapshot()

    /** Feeds one closed paper trade's R-multiple. O(1) and allocation-free; read [state] for the evidence text. */
    fun update(rMultiple: Double): MonitorStatus {
        if (inactiveReason != null) return MonitorStatus.INACTIVE
        if (!rMultiple.isFinite()) {
            inactiveReason = "Paper trade ${n + 1} has a non-finite R-multiple; monitoring stopped rather than passing silently."
            return MonitorStatus.INACTIVE
        }
        n++
        s = max(0.0, s + (mean!! - k) - rMultiple)
        if (alarmAt == null && n >= policy.minPaperTrades && s > h!!) alarmAt = n
        return if (alarmAt != null) MonitorStatus.DEGRADATION_SUSPECTED else MonitorStatus.MONITORING
    }

    private fun snapshot(): DegradationState {
        val reason = inactiveReason
        val status = when {
            reason != null -> MonitorStatus.INACTIVE
            alarmAt != null -> MonitorStatus.DEGRADATION_SUSPECTED
            else -> MonitorStatus.MONITORING
        }
        val text = reason ?: when {
            alarmAt != null -> "CUSUM ${fmt(s)} exceeded the threshold ${fmt(h!!)} at paper trade $alarmAt (baseline mean ${fmt(mean!!)}R, σ ${fmt(sd!!)}R)."
            n < policy.minPaperTrades -> "$n of ${policy.minPaperTrades} paper trades needed before the monitor can flag."
            else -> "CUSUM ${fmt(s)} within threshold ${fmt(h!!)} after $n paper trades."
        }
        return DegradationState(versionId, status, text, s, h, n, mean, sd, alarmAt, policy.version)
    }

    companion object {
        private fun fmt(x: Double) = String.format(java.util.Locale.US, "%.2f", x)

        /** Replays [paperR] through a fresh monitor. */
        fun evaluate(versionId: String, baseline: OosBaseline?, paperR: List<Double>, policy: DegradationPolicy = DegradationPolicy.DEFAULT): DegradationState {
            val m = DegradationMonitor(versionId, baseline, policy)
            for (r in paperR) m.update(r)
            return m.state
        }
    }
}

/** One flag with the evidence that raised it. */
data class StrategySignal(val flag: StrategyFlag, val evidence: String)

/**
 * V5 R07: the review signals for one version: degradation (CUSUM), unfamiliar regime and fragile
 * parameters. Pure: reads the version record and the paper results, changes nothing.
 */
object StrategyReviewSignals {
    fun evaluate(
        version: StrategyVersionRecord,
        paperR: List<Double>,
        currentRegime: String?,
        policy: DegradationPolicy = DegradationPolicy.DEFAULT,
    ): Pair<DegradationState, List<StrategySignal>> {
        val state = DegradationMonitor.evaluate(version.versionId, version.oosBaseline, paperR, policy)
        val signals = ArrayList<StrategySignal>()
        if (state.status == MonitorStatus.DEGRADATION_SUSPECTED) signals += StrategySignal(StrategyFlag.DEGRADATION_SUSPECTED, state.reason)
        regimeSignal(version.oosBaseline, currentRegime, policy)?.let { signals += it }
        version.stabilitySurface?.takeIf { it.fragile == true }?.let { surface ->
            signals += StrategySignal(StrategyFlag.FRAGILE_PARAMETERS, "Stability surface FRAGILE: ${surface.verdict.reason}")
        }
        return state to signals
    }

    fun regimeSignal(baseline: OosBaseline?, currentRegime: String?, policy: DegradationPolicy = DegradationPolicy.DEFAULT): StrategySignal? {
        if (baseline == null || currentRegime.isNullOrBlank()) return null
        val trades = baseline.regimeTradeCounts[currentRegime] ?: 0
        if (trades >= policy.minRegimeOosTrades) return null
        return StrategySignal(StrategyFlag.REGIME_UNFAMILIAR, "Current regime $currentRegime has $trades OOS trades in the baseline; the policy needs ${policy.minRegimeOosTrades}.")
    }
}
