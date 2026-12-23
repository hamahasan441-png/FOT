package com.fot.core.autonomous.execution

import com.fot.core.model.Candle
import com.fot.core.strategy.model.StrategyDefinition

/**
 * Produces one signal per bar from a candle series. The decision for bar `i` may use bars `0..i`
 * only. The DSL model ([DslSignalModel]) is the default; engines with their own context builders
 * (institutional research) and later model packages supply their own.
 */
fun interface SignalModel {
    fun signals(candles: List<Candle>): List<StrategySignal>
}

/** The strategy DSL as a [SignalModel] (what the kernel uses when no model is given). */
class DslSignalModel(private val strategy: StrategyDefinition, private val applyRegimeToShorts: Boolean = true) : SignalModel {
    override fun signals(candles: List<Candle>): List<StrategySignal> =
        SharedStrategyEvaluator.evaluateSeries(strategy, candles, applyRegimeToShorts)
}

/** Where and how a signal model read the future. */
data class LookAheadViolation(val index: Int, val expected: StrategySignal?, val observed: StrategySignal?) {
    val message: String get() =
        "${PointInTimeGuard.LOOK_AHEAD_DETECTED}: the signal at bar $index changes when later bars are removed " +
            "(prefix ${observed?.describe() ?: "missing"} vs full series ${expected?.describe() ?: "missing"}); the model reads bars after $index."

    private fun StrategySignal.describe(): String =
        listOf("longEntry" to longEntry, "shortEntry" to shortEntry, "exitLong" to exitLong, "exitShort" to exitShort,
            "invalidationLong" to invalidationLong, "invalidationShort" to invalidationShort, "regimePass" to regimePass)
            .filter { it.second }.joinToString("+") { it.first }.ifBlank { "none" }
}

/**
 * Debug-time look-ahead detection for every research engine (V5 H02). All engines run through the
 * shared execution kernel, which asks the guard to re-evaluate the signal model on prefixes
 * `0..i` at sampled bars and compare each bar's signal with the full-series result. A model that
 * reads bar `i + k` produces a different answer once that bar is removed, and the run fails with
 * [LOOK_AHEAD_DETECTED]. Sampling bounds the cost; [enabled] is switched off in release builds by
 * the app (`BuildConfig.DEBUG`), where the check becomes a no-op.
 */
object PointInTimeGuard {
    const val LOOK_AHEAD_DETECTED = "LOOK_AHEAD_DETECTED"
    const val DEFAULT_SAMPLES = 3

    /** On for JVM tests and debug builds; the app sets it from `BuildConfig.DEBUG` at start-up. */
    @Volatile
    var enabled: Boolean = true

    /** Number of guard evaluations performed in this process (for tests and diagnostics). */
    @Volatile
    var checksRun: Long = 0
        private set

    /**
     * Checks [model] for look-ahead over the evaluated window `fromIndex..toIndex`. [reference] is the
     * full-series signal list the run will use (computed from the model when null).
     */
    fun verify(
        model: SignalModel,
        candles: List<Candle>,
        fromIndex: Int,
        toIndex: Int,
        reference: List<StrategySignal>? = null,
        samples: Int = DEFAULT_SAMPLES,
        /** Checks also where [enabled] is off, for a result that is stored as evidence. */
        always: Boolean = false,
    ): LookAheadViolation? {
        if (!(enabled || always) || candles.size < 2) return null
        val lo = fromIndex.coerceIn(0, candles.lastIndex)
        val hi = toIndex.coerceIn(lo, candles.lastIndex)
        // The last bar has no later bar to read, so it can never reveal look-ahead.
        val top = minOf(hi, candles.lastIndex - 1)
        if (top < lo) return null
        checksRun++
        val full = reference ?: model.signals(candles)
        for (i in sampleIndices(lo, top, samples)) {
            val prefix = model.signals(candles.subList(0, i + 1))
            val observed = prefix.getOrNull(i)
            val expected = full.getOrNull(i)
            if (!sameDecision(observed, expected)) return LookAheadViolation(i, expected, observed)
        }
        return null
    }

    /** Deterministic sample: the window end plus evenly spaced interior bars. */
    fun sampleIndices(lo: Int, hi: Int, samples: Int): List<Int> {
        if (hi < lo) return emptyList()
        val n = samples.coerceAtLeast(1)
        return (1..n).map { k -> lo + ((hi - lo).toLong() * k / n).toInt() }.distinct()
    }

    private fun sameDecision(a: StrategySignal?, b: StrategySignal?): Boolean {
        if (a == null || b == null) return a == b
        return a.longEntry == b.longEntry && a.shortEntry == b.shortEntry && a.exitLong == b.exitLong &&
            a.exitShort == b.exitShort && a.invalidationLong == b.invalidationLong &&
            a.invalidationShort == b.invalidationShort && a.regimePass == b.regimePass
    }
}
