package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.ResolvedDataset
import com.fot.core.autonomous.execution.RulePartEffect
import com.fot.core.autonomous.execution.RuleParts
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.research.ExperimentRecord
import com.fot.core.model.Timeframe
import com.fot.core.p23.v4.protocol.ResearchProtocol
import com.fot.core.strategy.dsl.RuleText
import kotlin.math.abs

/** One test window. All times are open times of bars. The returns are in percent, after costs, and start again in each window. */
data class QxReplayWindow(
    val number: Int,
    val trainFromMs: Long,
    val fromMs: Long,
    val toMs: Long,
    /** False when the bars before this window did not support the rule. The stored test leaves out such a window. */
    val counted: Boolean,
    val reason: String,
    val trades: List<SimulatedTrade>,
    val returnPct: Double,
    val baselinePct: Double,
    val holdPct: Double,
    /** Capital at the close of each bar of the window, from its first bar on. */
    val equity: List<Double> = emptyList(),
    val barTimesMs: LongArray = LongArray(0),
    /** Only the development test window, for an explicitly requested detailed replay. */
    val replayBars: List<com.fot.core.model.Candle> = emptyList(),
    /** Starting capital before the first bar, including when a trade opens on that bar. */
    val initialEquity: Double? = null,
)

sealed interface QxReplayResult {
    data class Ready(val replay: QxRunReplay) : QxReplayResult
    data class Unavailable(val reason: String) : QxReplayResult
}

/** The trades of a frozen plan, window by window, computed again from its data. */
class QxRunReplay internal constructor(
    val planId: String,
    val datasetId: String,
    val instrument: String,
    val timeframe: Timeframe,
    val name: String,
    /** The rule in words. */
    val rule: List<Pair<String, String>>,
    val windows: List<QxReplayWindow>,
    /** What each part of the rule adds, or null when it was not measured. */
    val parts: List<RulePartEffect>?,
    /** Whether the stored test has the same trades, or null when there is no stored test to compare with. */
    val sameAsStored: Boolean?,
    /** The counted test windows together. */
    val numbers: List<RunNumber>,
) {
    val trades: Int get() = windows.sumOf { it.trades.size }

    companion object {
        /** [forFile] keeps the capital of every bar and leaves out the slow comparison of the parts of the rule. */
        internal fun of(prepared: QxResearchPreparation.Ready, dataset: ResolvedDataset, stored: ExperimentRecord?, forFile: Boolean, interrupted: () -> Boolean): QxReplayResult {
            fun no(reason: String) = QxReplayResult.Unavailable(reason)
            val spec = prepared.spec
            val bars = dataset.series.candles
            if (dataset.provenance.fingerprint != prepared.datasetFingerprint || bars.last().openTimeEpochMs >= prepared.reservedFromMs) return no("The data of this plan has changed.")
            val work = SeriesWorkspace(dataset.series)
            val request = ResearchProtocol.backtestRequest(spec, dataset, work)
            val baseline = spec.allVariants.firstOrNull { it.definition != spec.strategy }?.definition ?: return no("The plan has no simple rule to compare with.")
            // An older plan let the training choose between two rules. Here it is always the rule of the plan.
            val candidate = spec.allVariants.first { it.definition == spec.strategy }
            val walk = WalkForwardOptimizer.run(ResearchProtocol.walkForwardRequest(spec, dataset, work).copy(variants = listOf(candidate), comparison = emptyList()))
            walk.lookAheadViolation?.let { return no(it) }
            val folds = walk.ratioReports.firstOrNull()
            if (folds == null || folds.folds.isEmpty()) return no("The plan has no test window.")
            val tested = ArrayList<TestedWindow>()
            val windows = folds.folds.map { fold ->
                if (interrupted()) return no("Stopped.")
                val from = fold.plan.testStart
                val to = fold.plan.testEnd
                val own = fold.testReport ?: BacktestLabEngine.run(request.copy(startIndex = from, endIndex = to))
                val other = BacktestLabEngine.run(request.copy(strategy = baseline, startIndex = from, endIndex = to))
                val made = net(own) ?: return no("Test window ${fold.plan.index + 1} has no result.")
                val simple = net(other) ?: return no("Test window ${fold.plan.index + 1} has no result.")
                val held = (bars[to].close / bars[from].open - 1) * 100
                if (fold.validationPassed) tested += TestedWindow(own, bars[to].openTimeEpochMs - bars[from].openTimeEpochMs + dataset.series.timeframe.minutes * 60_000L, request.initialEquity, simple, held)
                QxReplayWindow(fold.plan.index + 1, bars[fold.plan.trainStart].openTimeEpochMs, bars[from].openTimeEpochMs, bars[to].openTimeEpochMs, fold.validationPassed, fold.validationReason,
                    own.trades, made, simple, held, if (forFile) own.equityCurve else emptyList(), if (forFile) LongArray(to - from + 1) { bars[from + it].openTimeEpochMs } else LongArray(0),
                    if (forFile && fold.validationPassed) bars.subList(from, to + 1).toList() else emptyList(),
                    initialEquity = request.initialEquity)
            }
            val parts = if (forFile) null else RuleParts.measure(request, folds.plans.first().testStart, folds.plans.last().testEnd, ResearchProtocol.periods(spec, windows.size), spec.seed, spec.statPolicy, interrupted)
            if (interrupted()) return no("Stopped.")
            val series = dataset.series
            return QxReplayResult.Ready(QxRunReplay(spec.hash(), dataset.provenance.datasetId, series.symbol, series.timeframe, spec.strategy.name,
                RuleText.parts(spec.strategy) + listOfNotNull(spec.maxHoldingBars?.let { "Latest exit" to "after $it bars" }), windows, parts,
                if (spec.design < 2) null else same(stored, folds.totalTestTrades, folds.aggregateTestMetrics?.expectancyR), RunNumbers.of(tested, windows.size, spec.seed, spec.statPolicy, everyWindow = spec.design >= 4)))
        }

        private fun net(report: BacktestLabReport) = report.metrics?.netReturnPct?.takeIf { report.status == "OK" && it.isFinite() }

        private fun same(stored: ExperimentRecord?, trades: Int, meanR: Double?): Boolean? {
            val before = stored?.metrics ?: return null
            val storedTrades = before["oos.trades"] ?: return null
            val storedMean = before["oos.expectancyR"]
            return storedTrades.toInt() == trades && (storedMean == null) == (meanR == null) && (meanR == null || abs(storedMean!! - meanR) < 1e-9)
        }
    }
}
