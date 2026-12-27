package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.stats.PurgedSplits
import com.fot.core.autonomous.stats.StatPolicy
import kotlinx.serialization.Serializable

/** Counts are bars before purge and embargo. The next test starts immediately after the previous test. */
@Serializable
data class WalkForwardTiming(val training: Int, val validation: Int, val test: Int) {
    val description: String get() = "Train $training · Validate $validation · Test $test bars"
    val minimumBars: Long get() = training.toLong() + validation + MIN_WINDOWS * test.toLong()

    fun problem(available: Int? = null): String? {
        val gap = PurgedSplits.forHolding(QxResearchBridge.DEFAULT_HOLDING_BARS)
        val minTrain = gap.purgeBars + StatPolicy.DEFAULT.minPurgedSliceBars
        val minValidation = minTrain + gap.embargoBars
        return when {
            training < minTrain || validation < minValidation ->
                "Use at least $minTrain training and $minValidation validation bars to leave room for the safety gaps."
            test < 2 -> "Each test needs at least two bars."
            minimumBars > QxResearchBridge.MAX_BARS -> "Three test windows must fit within ${QxResearchBridge.MAX_BARS} development bars."
            available == null -> null
            available < minimumBars -> "Three windows need $minimumBars development bars. Only $available are available."
            windows(available) > MAX_WINDOWS -> "Increase the test length or shorten the history to fit at most $MAX_WINDOWS windows."
            else -> null
        }
    }

    fun windows(available: Int): Int = if (test < 2 || available < minimumBars) 0 else (available - training - validation) / test

    internal fun config(seed: Long): WalkForwardConfig {
        val block = training + validation
        // Planner floors the product. Aim halfway inside the requested integer bin to avoid rounding down a bar.
        return WalkForwardConfig(inSampleBars = block, testBars = test, stepBars = test,
            trainValidationRatios = listOf((training + 0.5) / block), minEvaluatedWindows = MIN_WINDOWS,
            monteCarloRuns = 1_000, monteCarloSeed = seed)
    }

    private companion object {
        const val MIN_WINDOWS = 3
        // Bound repeated training work on the phone, even for an extremely short test interval.
        const val MAX_WINDOWS = 200
    }
}
