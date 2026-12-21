package com.fot.feature.workspace.terminal

import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.paper.PaperOpenPosition
import com.fot.core.autonomous.research.ExperimentRecord
import com.fot.core.autonomous.research.Hypothesis
import com.fot.core.charts.drawing.EvidenceDetail
import com.fot.core.charts.drawing.EvidenceKind
import com.fot.core.charts.drawing.EvidenceResolver
import com.fot.core.charts.overlay.PositionOverlay
import com.fot.core.charts.overlay.TradeOutcome
import com.fot.core.charts.overlay.TradeOverlay
import com.fot.core.charts.overlay.TradeOverlaySpec
import com.fot.core.charts.overlay.TradePoint
import com.fot.core.charts.overlay.TradeSide
import com.fot.core.charts.overlay.TradeSource
import com.fot.core.model.Direction
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchRunCard
import com.fot.core.strategy.backtest.TradeRecord

/**
 * V5 C03: derives chart overlays from engine output. Nothing here computes a trade, a fill or a risk
 * verdict; every value is read from the backtest report, the replay/paper [SimulatedTrade] or the paper
 * engine's open position (whose stop, target and risk per unit come from the Risk Engine decision).
 */
object TradeOverlayAdapters {
    const val PARTIAL_EXIT_REASON = "PARTIAL_EXIT_AT_R"

    private fun side(direction: Direction): TradeSide = if (direction == Direction.SHORT) TradeSide.SHORT else TradeSide.LONG

    /** Backtest trades carry no id; the id is built from the entry bar and time, stable for one report. */
    fun backtestTradeId(t: TradeRecord): String = "bt-${t.entryIndex}-${t.entryTimeMs}"

    fun fromBacktest(t: TradeRecord): TradeOverlay = TradeOverlay(
        tradeId = backtestTradeId(t),
        side = side(t.direction),
        entry = TradePoint(t.entryTimeMs, t.entryPrice),
        exit = TradePoint(t.exitTimeMs, t.exitPrice),
        stop = t.stopPrice.takeIf { it.isFinite() && it > 0.0 },
        target = t.targetPrice.takeIf { it.isFinite() && it > 0.0 },
        partials = emptyList(),
        outcome = TradeOverlaySpec.outcomeOf(t.rMultiple, t.netPnl, open = false),
        rMultiple = t.rMultiple.takeIf { it.isFinite() },
        source = TradeSource.BACKTEST,
    )

    /**
     * Replay and paper trades. A stop that moved (breakeven or trailing) is drawn as one later level at the
     * time of the last management fill before exit; the engine records the final level, not every step.
     */
    fun fromSimulated(t: SimulatedTrade, source: TradeSource): TradeOverlay {
        val partialFills = t.fills.filter { it.reason == PARTIAL_EXIT_REASON }
        val partials = partialFills.map { TradePoint(it.timeMs, it.price) }
        val moved = t.finalStopPrice.isFinite() && t.finalStopPrice > 0.0 && t.finalStopPrice != t.initialStopPrice
        val moveTime = partialFills.lastOrNull()?.timeMs ?: t.exitTimeMs
        return TradeOverlay(
            tradeId = t.id,
            side = side(t.direction),
            entry = TradePoint(t.entryTimeMs, t.entryPrice),
            exit = TradePoint(t.exitTimeMs, t.exitPrice),
            stop = t.initialStopPrice.takeIf { it.isFinite() && it > 0.0 },
            target = t.targetPrice.takeIf { it.isFinite() && it > 0.0 },
            partials = partials,
            outcome = TradeOverlaySpec.outcomeOf(t.rMultiple, t.netPnl, open = false),
            stopHistory = if (moved) listOf(TradePoint(moveTime, t.finalStopPrice)) else emptyList(),
            rMultiple = t.rMultiple.takeIf { it.isFinite() },
            source = source,
        )
    }

    /** The open paper position as a trade bracket (outcome OPEN). */
    fun openPaperTrade(p: PaperOpenPosition): TradeOverlay = TradeOverlay(
        tradeId = p.id,
        side = side(p.direction),
        entry = TradePoint(p.entryTimeMs, p.entryPrice),
        exit = null,
        stop = p.initialStop.takeIf { it.isFinite() && it > 0.0 },
        target = p.target.takeIf { it.isFinite() && it > 0.0 },
        partials = p.fills.filter { it.reason == PARTIAL_EXIT_REASON }.map { TradePoint(it.atMs, it.price) },
        outcome = TradeOutcome.OPEN,
        stopHistory = if (p.currentStop != p.initialStop && p.currentStop.isFinite() && p.currentStop > 0.0) listOf(TradePoint(p.entryTimeMs, p.currentStop)) else emptyList(),
        source = TradeSource.PAPER,
    )

    fun position(p: PaperOpenPosition): PositionOverlay = PositionOverlay(
        positionId = p.id,
        symbol = p.symbol,
        side = side(p.direction),
        entry = TradePoint(p.entryTimeMs, p.entryPrice),
        quantity = p.quantity,
        stop = p.currentStop.takeIf { it.isFinite() && it > 0.0 },
        target = p.target.takeIf { it.isFinite() && it > 0.0 },
        riskPerUnit = p.riskPerUnit.takeIf { it.isFinite() && it > 0.0 },
        riskStatus = p.riskStatusAtEntry.name,
        decisionId = p.decisionId,
    )
}

/**
 * V5 C03: read-only lookup of the research items an annotation can cite. Each source is a supplier over
 * the existing stores (Run Cards and ledger claims from the P2.3 memory store, experiments from the
 * immutable experiment store, hypotheses from the learning store); nothing is created or changed.
 */
class ResearchEvidenceResolver(
    private val runCards: () -> List<ResearchRunCard> = { emptyList() },
    private val experiments: () -> List<ExperimentRecord> = { emptyList() },
    private val hypotheses: () -> List<Hypothesis> = { emptyList() },
    private val ledgerClaim: (String) -> ResearchMemoryEntry? = { null },
) : EvidenceResolver {
    override fun resolve(kind: EvidenceKind, id: String): EvidenceDetail? = when (kind) {
        EvidenceKind.RUN_CARD -> runCards().firstOrNull { it.runId == id }?.let { c ->
            EvidenceDetail(
                kind, id, c.researchQuestion.ifBlank { "Run ${c.runId}" },
                listOf(
                    "Status" to c.status,
                    "Instrument" to "${c.instrument} ${c.timeframe}",
                    "Strategy" to c.strategyVersion,
                    "Dataset" to (c.datasetId ?: c.datasetFingerprint.take(24)),
                    "Data source" to c.dataSourceIdentity,
                    "Synthetic research only" to if (c.syntheticResearchOnly) "Yes" else "No",
                ) + c.resultMetrics.entries.take(6).map { it.key to it.value },
                datasetFingerprint = c.datasetFingerprint,
            )
        }
        EvidenceKind.EXPERIMENT -> experiments().firstOrNull { it.experimentId == id }?.let { e ->
            EvidenceDetail(
                kind, id, e.summary.ifBlank { "Experiment ${e.experimentId}" },
                listOf(
                    "Verdict" to e.verdict,
                    "Hypothesis" to e.hypothesisId,
                    "Type" to e.experimentType,
                    "Method" to e.testingMethodology,
                    "Datasets" to e.datasets.joinToString { "${it.symbol} ${it.timeframeLabel}" },
                    "Synthetic research only" to if (e.syntheticResearchOnly) "Yes" else "No",
                ),
                datasetFingerprint = e.datasets.firstOrNull()?.dataFingerprint,
            )
        }
        EvidenceKind.HYPOTHESIS -> hypotheses().firstOrNull { it.id == id }?.let { h ->
            EvidenceDetail(
                kind, id, h.researchQuestion,
                listOf("Explanation" to h.proposedExplanation, "Expected effect" to h.expectedMeasurableEffect, "Template" to h.templateId),
            )
        }
        EvidenceKind.LEDGER_CLAIM -> ledgerClaim(id)?.let { m ->
            EvidenceDetail(
                kind, id, m.statement,
                listOf("Run" to m.runId, "Category" to m.category.name, "Evidence" to m.evidenceRefs.joinToString()) +
                    m.limitations.take(3).map { "Limitation" to it },
            )
        }
    }
}
