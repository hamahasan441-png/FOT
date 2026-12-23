package com.fot.core.autonomous.execution

import com.fot.core.autonomous.regime.AdxEmaRegimeModel
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.autonomous.regime.RegimeTransitionMatrix
import com.fot.core.autonomous.regime.RegimeTransitions
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry

/**
 * What every backtest on one series computes over the whole series: fingerprint, regimes, signals and
 * average ranges. A walk-forward runs hundreds of short windows, and each one used to compute all of it
 * again. Nothing here depends on the window, the costs or the position rules of a run.
 *
 * A signal model is checked for look-ahead once, on [LOOK_AHEAD_SAMPLES] bars of the whole series, and
 * also in builds where the check of single runs is switched off.
 */
class SeriesWorkspace(val series: MarketSeries) {
    private class Signals(val list: List<StrategySignal>, val violation: LookAheadViolation?)

    private val signals = HashMap<SignalKey, Signals>()
    private val ranges = HashMap<Int, List<Double?>>()

    val fingerprint: String by lazy { BacktestLabEngine.fingerprintSeries(series) }

    private val supplied = series.regimeByIndex?.takeIf { it.size == series.candles.size }
    val regimes: List<String> by lazy { supplied ?: AdxEmaRegimeModel.classifyNative(series.candles) }
    val regimeModel: String get() = if (supplied != null) series.regimeModel ?: BacktestLabEngine.UNRECORDED_REGIME_MODEL else AdxEmaRegimeModel.tag
    val regimeLabels: List<RegimeLabel> by lazy { regimes.map(RegimeLabel::fromId) }
    val regimeTransitions: RegimeTransitionMatrix by lazy { RegimeTransitions.matrix(regimeLabels, regimeModel, series.datasetId) }

    /** ATR with [period], as the kernel uses it for stops and targets. */
    @Synchronized fun atr(period: Int): List<Double?> = ranges.getOrPut(period) {
        IndicatorRegistry.compute("atr", IndicatorInput(candles = series.candles, params = mapOf("period" to period.toDouble())))?.output("atr")
            ?: List(series.candles.size) { null }
    }

    /** The signals of [request], or the look-ahead that was found in them. */
    internal fun signals(request: BacktestLabRequest): Pair<List<StrategySignal>, LookAheadViolation?> = signals(request.strategy, request.signalModel)

    @Synchronized internal fun signals(strategy: com.fot.core.strategy.model.StrategyDefinition, custom: SignalModel?): Pair<List<StrategySignal>, LookAheadViolation?> {
        val found = signals.getOrPut(SignalKey(strategy, custom)) {
            val model = custom ?: DslSignalModel(strategy)
            val list = model.signals(series.candles)
            Signals(list, PointInTimeGuard.verify(model, series.candles, 0, series.candles.lastIndex, reference = list, samples = LOOK_AHEAD_SAMPLES, always = true))
        }
        return found.list to found.violation
    }

    /** Two strategies that differ only in stop, target or text have the same signals. */
    private data class SignalKey(val rules: List<Any?>, val model: SignalModel?) {
        constructor(s: com.fot.core.strategy.model.StrategyDefinition, model: SignalModel?) : this(
            if (model != null) emptyList() else listOf(s.entryRules, s.regimeFilters.map { it.rule }, s.exitRules, s.invalidationRules,
                s.shortEntryRules, s.shortExitRules, s.shortInvalidationRules), model)
    }

    companion object {
        const val LOOK_AHEAD_SAMPLES = 9
    }
}
