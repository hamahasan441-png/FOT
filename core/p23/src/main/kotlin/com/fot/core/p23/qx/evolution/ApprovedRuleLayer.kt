package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.strategy.model.MarketDataNeed

/**
 * The approved rule of a market on its live bars (OMEGA science matrix §18). The rule runs in the same engine as its
 * tests, with the costs of its plan, over the bars of the chart. Only bars that its research never read count: a signal
 * on an older bar was part of what made the rule, so it proves nothing and is not drawn.
 *
 * The rule stops speaking when it is no longer the approved version, when its last decided test on new bars was worse,
 * or while the alarm on its paper trades stands. An approved version is never changed here.
 */
object ApprovedRuleLayer {
    sealed interface Outcome {
        val version: StrategyVersionRecord

        /** The trades of the rule from [fromMs] on, oldest first. [open] is the one still running at the last bar, if any. */
        data class Drawn(override val version: StrategyVersionRecord, val fromMs: Long, val trades: List<SimulatedTrade>, val open: SimulatedTrade?) : Outcome

        /** The rule does not speak any more, and why. */
        data class Stopped(override val version: StrategyVersionRecord, val reason: String) : Outcome

        /** The rule speaks, but these bars cannot show it, and why. */
        data class Unavailable(override val version: StrategyVersionRecord, val reason: String) : Outcome
    }

    /** The exit of a trade that the engine closed only because the bars ended. On a live chart it is still open. */
    const val END_OF_DATA = "END_OF_DATA"

    /**
     * The version whose signals a chart of a market shows: the approved one, or the version that was approved last and
     * has stopped. Null when no version of [versions] was ever approved. [activeId] is the approved version of the market.
     */
    fun choose(versions: List<StrategyVersionRecord>, activeId: String?): StrategyVersionRecord? {
        val rules = versions.filter(StrategyEvolution::isRule)
        rules.firstOrNull { it.versionId == activeId }?.let { return it }
        return rules.filter { v -> v.state == PromotionState.PROMOTED || v.stateHistory.any { it.to == PromotionState.PROMOTED } }
            .maxByOrNull { v -> v.stateHistory.lastOrNull()?.atEpochMs ?: v.createdAtEpochMs }
    }

    /**
     * The layer of [version] on [series], the finished bars of a live chart. [tests] are the forward tests of this version,
     * oldest first. [alarm] is the evidence of a degradation alarm on its paper trades, or null. [activeId] is the approved
     * version of the market now.
     */
    fun layer(version: StrategyVersionRecord, activeId: String?, series: MarketSeries, costs: ExecutionCosts, tests: List<ForwardTest>, alarm: String?): Outcome {
        stopped(version, activeId, tests, alarm)?.let { return Outcome.Stopped(version, it) }
        val from = version.parametersNew[StrategyEvolution.KNOWN_TO]?.toLongOrNull()
            ?: return Outcome.Unavailable(version, "It is not known which bars the research of this rule read, so no bar can show it.")
        val bars = series.candles
        val warmUp = StrategyEvolution.WARM_UP
        if (bars.size <= warmUp) return Outcome.Unavailable(version, "The chart has ${bars.size} finished bars. The rule needs $warmUp before its first signal.")
        val given = FactorPanel.fields(bars, tradedVolume = series.volumeAvailable)
        MarketDataNeed.fields(version.definition.requiredMarketData).firstOrNull { it !in given }?.let {
            return Outcome.Unavailable(version, "The rule reads ${it.need}, and the live bars of ${series.symbol} do not have it.")
        }
        val first = bars.indexOfFirst { it.openTimeEpochMs >= from }
        // Every bar of the chart is older than what the research read: nothing new to show yet.
        if (first < 0) return Outcome.Drawn(version, from, emptyList(), null)
        val report = BacktestLabEngine.run(
            BacktestLabRequest(
                version.definition, series, costs = costs, warmUpBars = warmUp, startIndex = maxOf(first, warmUp),
                positionManagement = StrategyEvolution.management(version), generatedAtEpochMs = version.createdAtEpochMs,
            ),
        )
        if (report.status != "OK") return Outcome.Unavailable(version, "The rule could not run on these bars: ${report.errors.firstOrNull() ?: report.status}.")
        val trades = report.trades.filter { bars[it.entrySignalIndex.coerceIn(0, bars.lastIndex)].openTimeEpochMs >= from }
        return Outcome.Drawn(version, from, trades, trades.lastOrNull()?.takeIf { it.exitReason == END_OF_DATA })
    }

    /** Why [version] does not speak any more, or null while it does. */
    private fun stopped(version: StrategyVersionRecord, activeId: String?, tests: List<ForwardTest>, alarm: String?): String? {
        if (version.state != PromotionState.PROMOTED) return "It was ${version.state.name.lowercase().replace('_', ' ')}" + (version.rejectionOrQuarantineReason?.let { ": $it" } ?: ".")
        if (version.archived) return "It was archived" + (version.archivedReason?.let { ": $it" } ?: ".")
        if (version.versionId != activeId) return "It is not the approved version any more."
        val decided = tests.filter { it.versionId == version.versionId }.lastOrNull { it.outcome != ForwardOutcome.UNDECIDED }
        if (decided?.outcome == ForwardOutcome.WORSE) {
            val against = if (decided.opponentId.isEmpty()) "the simple trend rule" else "the version it was compared with"
            return "Its last test on new bars, ${KnowledgePack.day(decided.fromMs)} to ${KnowledgePack.day(decided.toMs)}, was worse than $against or lost money. " +
                "Its signals come back when a later test is better. You can also roll back to an earlier version."
        }
        if (alarm != null) return "The alarm on its paper trades stands: ${alarm.trimEnd('.')}. Its signals come back when the alarm ends."
        return null
    }
}
