package com.fot.core.p23.v4.protocol

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.research.Hypothesis
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.strategy.model.StrategyDefinition

/**
 * Counts results that the owner sees outside of a research plan: a backtest of a panel, a walk-forward run, a stored
 * hypothesis. Whoever sees several of them can pick the best one and test it later, so a later test on these prices
 * corrects for all of them. One configuration on the same prices counts once, no matter where it was shown.
 */
object ShownTrials {
    /** Null when all is counted, or when there is nothing to count. Otherwise the sentence that the owner must see. */
    fun count(trials: TrialRegistry?, series: MarketSeries, strategies: Collection<StrategyDefinition>, hypotheses: Collection<Hypothesis> = emptyList()): String? {
        // Without a stored registry nothing can be tested later. Invented prices say nothing about a market.
        if (trials == null || series.isSynthetic || series.candles.isEmpty()) return null
        val tried = strategies.map(ResearchProtocol::trialHash) + hypotheses.map { Hashing.sha256("hypothesis\n${it.templateId}\n${it.strategyConfigurations.joinToString("\n")}") }
        if (tried.isEmpty()) return null
        val count = trials.recordAll(TrialRegistry.ANY, "owner", tried, QxResearchBridge.market(series))
        return if (count.verified) null else "This result could not be counted as a trial. A later test on these prices cannot correct for it. ${count.reason.orEmpty()}".trim()
    }
}
