package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotPanelSection
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.ai.AiRoleOutput
import com.fot.core.autonomous.evolution.LearningSection
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.MetricsSnapshot
import com.fot.core.autonomous.execution.MonteCarloPolicy
import com.fot.core.autonomous.execution.WalkForwardOptimizationReport
import com.fot.core.autonomous.observer.FeedStatus
import com.fot.core.autonomous.observer.MarketObserverReport
import com.fot.core.autonomous.regime.RegimePhase
import com.fot.core.autonomous.regime.RegimeSampleRule
import com.fot.core.autonomous.regime.RegimeTransitionMatrix
import com.fot.core.autonomous.regime.TransitionConditionedEvaluation
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.JetBrainsMono
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.common.format.EnumLabels
import com.fot.core.common.format.MissingValue
import com.fot.core.common.format.PercentFormatter
import com.fot.core.common.format.PriceFormatter
import java.util.Locale

// ---------------------------------------------------------------------------- shared helpers

/**
 * V5 D04: thin wrapper over the shared formatting layer. Explicit digits are kept; a missing or
 * invalid value now renders as "—" (was "n/a"). New code should call [PriceFormatter] /
 * [PercentFormatter] directly.
 */
internal fun fmt(v: Double?, digits: Int = 2): String = PriceFormatter.format(v, digits)

/** V5 D04: thin wrapper; see [fmt]. Missing values render as "—" (was "n/a"). */
internal fun fmtPct(v: Double?, digits: Int = 2): String = PercentFormatter.format(v, digits)

internal fun feedTone(status: FeedStatus): FotTone = when (status) {
    FeedStatus.LIVE -> FotTone.BULL
    FeedStatus.DELAYED -> FotTone.WARNING
    FeedStatus.HISTORICAL -> FotTone.NEUTRAL
    FeedStatus.SYNTHETIC -> FotTone.INFO
    FeedStatus.DISCONNECTED -> FotTone.DANGER
    FeedStatus.UNKNOWN -> FotTone.UNKNOWN
}

internal fun stateTone(state: PromotionState): FotTone = when (state) {
    PromotionState.PROMOTED -> FotTone.BULL
    PromotionState.HUMAN_APPROVAL -> FotTone.PRIMARY
    PromotionState.REJECTED, PromotionState.QUARANTINED -> FotTone.DANGER
    PromotionState.PAPER_FORWARD_TESTED, PromotionState.OUT_OF_SAMPLE_VALIDATED -> FotTone.INFO
    else -> FotTone.NEUTRAL
}

@Composable
internal fun QuantActionButton(
    text: String,
    tag: String,
    runAction: (() -> Unit) -> Unit,
    variant: FotButtonVariant = FotButtonVariant.SECONDARY,
    action: () -> Unit,
) {
    FotButton(
        text = text,
        onClick = { runAction(action) },
        variant = variant,
        size = FotButtonSize.SMALL,
        testTag = tag,
    )
}

@Composable
internal fun QuantActionRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

// ---------------------------------------------------------------------------- AI Intelligence

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiIntelligenceDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val report = controller.orchestrator.latestObservation
    val snapshot = controller.commandCenter()
    val outputs = controller.orchestrator.latestRoleOutputs
    val hypotheses = controller.orchestrator.hypothesisQueue()
    val counts = controller.learningStore.counts()
    val versions = controller.versionStore.all()
    val cycle = controller.orchestrator.latestCycleOutcome

    // V4 institutional views stay inside this existing destination; QuantDestination entries remain 10.
    V4IntelligenceSections(controller, runAction)

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Market Observer",
        subtitle = "Deterministic point-in-time observation on the shared chart prefix. Objective calculations are separated from subjective ICT/SMC interpretations.",) {
        // Wrapping action row keeps the primary observer action reachable by vertical scroll while
        // V4 sections sit above it; it avoids a nested horizontal scroll capturing scroll-to actions.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            QuantActionButton("Run market observation", "quant_action_observe", runAction, FotButtonVariant.PRIMARY) { controller.observe() }
            QuantActionButton("Run all 23 AI roles", "quant_action_run_ai_roles", runAction) { controller.runAiRoles() }
            QuantActionButton("Seed hypothesis queue", "quant_action_seed_hypotheses", runAction) { controller.seedHypotheses() }
        }
        if (report == null) {
            FotEmptyState(null, "No observation yet for the active chart state. Run market observation to analyze the visible candles.", compact = true)
        } else {
            ObservationReportBody(report)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "AI Scenarios",
        subtitle = "Bounded observation summaries only. No calibrated scenario probabilities are computed.",) {
        if (snapshot.observationSummary.isEmpty()) FotEmptyState(null, "No observation summary available.", compact = true) else FotBulletList(snapshot.observationSummary)
        if (snapshot.missingDataWarnings.isNotEmpty()) {
            Text("Missing data warnings", color = colors.warning, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            FotBulletList(snapshot.missingDataWarnings, color = colors.warning)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "23 Bounded AI Roles",
        subtitle = "Deterministic rule-based roles. External AI provider: ${controller.orchestrator.aiEngine.externalProviderStatus}. No external model is used.",) {
        if (outputs.isEmpty()) {
            FotEmptyState(null, "No role outputs yet. Run all 23 AI roles to execute the bounded deterministic engine with real evidence payloads.", compact = true)
        } else {
            outputs.forEach { output -> RoleOutputBody(output) }
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Hypothesis Queue",
        subtitle = "Pre-registered research questions. Criteria are frozen before validation; results never modify the hypothesis.",) {
        if (hypotheses.isEmpty()) {
            FotEmptyState(null, "No hypotheses queued. Seed the hypothesis queue to create the 11 pre-registered research questions.", compact = true)
        } else {
            hypotheses.forEach { hypothesis ->
                val result = controller.learningStore.result(hypothesis.id)
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("quant_hypothesis_${hypothesis.id}")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(hypothesis.id, color = colors.accent, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        FotBadge(
                            text = result?.verdict ?: "QUEUED",
                            tone = when (result?.verdict) {
                                "ACCEPTED" -> FotTone.BULL
                                "REJECTED" -> FotTone.DANGER
                                "INCONCLUSIVE" -> FotTone.WARNING
                                else -> FotTone.NEUTRAL
                            },
                        )
                    }
                    Text(hypothesis.researchQuestion, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary)
                    Text("Expected: ${hypothesis.expectedMeasurableEffect}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                    Text("Acceptance: ${hypothesis.acceptanceCriteria.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    Text("Rejection: ${hypothesis.rejectionCriteria.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    result?.let {
                        Text("Result: ${it.summary}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                        Text("Uncertainty: ${it.remainingUncertainty.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    }
                    Spacer(Modifier.height(3.dp))
                    QuantActionButton("Run experiment", "quant_hypothesis_run_${hypothesis.id}", runAction) { controller.runHypothesis(hypothesis.id) }
                }
            }
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Learning History",
        subtitle = "Counts are computed from persisted learning records. No fabricated statistics.",) {
        counts.forEach { (section, count) ->
            FotKeyValueRow(section.label, count.toString())
        }
        val latest = controller.learningStore.allRecords().takeLast(4).reversed()
        if (latest.isEmpty()) {
            FotEmptyState(null, "No learning records yet. Run a hypothesis experiment or a continuous learning cycle.", compact = true)
        } else {
            latest.forEach { record ->
                Text("${record.section.label}: ${record.title}", style = FotTheme.tokens.type.caption, color = colors.textPrimary)
                Text(record.whatWasLearned, style = FotTheme.tokens.type.caption, color = colors.textSecondary)
            }
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Strategy Evolution",
        subtitle = "Immutable versions. The autonomous pipeline stops at PAPER_FORWARD_TESTED and never promotes.",) {
        if (versions.isEmpty()) FotEmptyState(null, "No strategy versions yet. Run a continuous learning cycle in Strategy Lab.", compact = true)
        versions.forEach { v ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(v.versionId, color = colors.textPrimary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f))
                FotBadge(v.state.name, stateTone(v.state))
            }
        }
        if (snapshot.awaitingHumanApprovalVersions.isNotEmpty()) {
            Text("Awaiting human approval", color = colors.warning, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            FotBulletList(snapshot.awaitingHumanApprovalVersions)
        }
        if (snapshot.rejectedOrQuarantinedVersions.isNotEmpty()) {
            Text("Rejected / quarantined", color = colors.negative, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            FotBulletList(snapshot.rejectedOrQuarantinedVersions)
        }
        if (snapshot.promotedVersions.isNotEmpty()) {
            Text("Promoted by explicit human approval", color = colors.positive, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            FotBulletList(snapshot.promotedVersions)
        }
        cycle?.let {
            Text("Latest cycle: ${it.cycleId} · ${it.outcome}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
            Text(it.outcomeReason, style = FotTheme.tokens.type.caption, color = colors.textMuted)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Risk & System Status",
        subtitle = "Honest capability status. Nothing in this build can place a real order.",) {
        snapshot.systemStatus.forEach { (key, value) -> FotKeyValueRow(key, value) }
        Text("Limitations", color = colors.warning, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        FotBulletList(snapshot.limitations, color = colors.warning)
    }
}

@Composable
private fun ObservationReportBody(report: MarketObserverReport) {
    val colors = FotTheme.tokens.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FotBadge("Feed: ${report.feedStatus.name}", feedTone(report.feedStatus), modifier = Modifier.testTag("quant_observation_feed"))
        FotBadge("Quality: ${report.dataQuality.status}", FotTone.NEUTRAL)
        FotBadge("Objective: ${report.objectiveCount}", FotTone.INFO)
        FotBadge("Subjective: ${report.subjectiveCount}", FotTone.WARNING)
    }
    FotKeyValueRow("Symbol / timeframe", "${report.symbol} · ${report.timeframeLabel}")
    FotKeyValueRow("Feed", report.feedLabel)
    FotKeyValueRow("Synthetic data", report.dataIsSynthetic.toString())
    FotKeyValueRow("Look-ahead guard", report.lookAheadGuard.toString())
    FotKeyValueRow("Generated by", report.generatedBy)
    if (report.missingDataWarnings.isNotEmpty()) {
        Text("Missing data warnings", color = colors.warning, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        FotBulletList(report.missingDataWarnings, color = colors.warning)
    }
    Text(report.interpretiveDisclaimer, style = FotTheme.tokens.type.caption, color = colors.textMuted)
    report.observations.take(40).forEach { o ->
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(
                "${o.category.name} · ${o.ruleId} · ${o.polarity.name} · conf=${fmt(o.confidence, 2)} · ${o.objectivity.name}",
                color = colors.textPrimary,
                style = FotTheme.tokens.type.caption,
                fontWeight = FontWeight.SemiBold,
            )
            Text(o.ruleDescription, style = FotTheme.tokens.type.caption, color = colors.textSecondary)
            if (o.evidence.isNotEmpty()) FotBulletList(o.evidence)
            Text("Confirmation: ${o.confirmationState} — ${o.confirmationDetail}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
            Text("Invalidation: ${o.invalidationCondition}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
            if (o.missingDataWarnings.isNotEmpty()) {
                Text("Missing: ${o.missingDataWarnings.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.warning)
            }
            if (o.interpretiveNote.isNotBlank()) {
                Text(o.interpretiveNote, style = FotTheme.tokens.type.caption, color = colors.textMuted)
            }
        }
    }
}

@Composable
private fun RoleOutputBody(output: AiRoleOutput) {
    val colors = FotTheme.tokens.colors
    val tone = when (output.status) {
        "COMPLETED" -> FotTone.BULL
        "NOT_CONFIGURED" -> FotTone.UNKNOWN
        "ERROR" -> FotTone.DANGER
        "DEFERRED_TO_HUMAN_APPROVAL" -> FotTone.WARNING
        else -> FotTone.NEUTRAL
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(output.role.title, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            FotBadge(output.status, tone)
        }
        Text(output.summary, style = FotTheme.tokens.type.caption, color = colors.textSecondary)
        if (output.confidence != null) {
            Text("Confidence: ${fmt(output.confidence, 2)} · deterministic=${output.deterministicEngine} · externalModel=${output.usedExternalModel}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
        }
        if (output.errorCode != null) {
            Text("Error: ${output.errorCode} — ${output.errorMessage.orEmpty()}", style = FotTheme.tokens.type.caption, color = colors.warning)
        }
        if (output.evidenceUsed.isNotEmpty()) {
            Text("Evidence: ${output.evidenceUsed.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
        }
        if (output.uncertainty.isNotEmpty()) {
            Text("Uncertainty: ${output.uncertainty.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
        }
        if (output.warnings.isNotEmpty()) {
            Text("Warnings: ${output.warnings.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.warning)
        }
    }
}

// ---------------------------------------------------------------------------- Backtest Lab

@Composable
internal fun BacktestLabDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val report = controller.latestBacktest
    val comparison = controller.latestComparison
    val wfo = controller.latestWalkForward

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Backtest Lab",
        subtitle = "Shared execution kernel with the Live Chart and Replay. Point-in-time data only; no future candles or labels.",) {
        DatasetPicker(controller, runAction)
        QuantActionRow {
            QuantActionButton("Run Backtest Lab", "quant_action_run_backtest", runAction, FotButtonVariant.PRIMARY) { controller.runBacktest() }
            QuantActionButton("Run Walk-Forward", "quant_action_run_walk_forward", runAction) { controller.runWalkForward() }
            QuantActionButton("Export Markdown", "quant_action_export_report", runAction) { controller.exportLatestReport() }
        }
        if (report == null) {
            FotEmptyState(null, "No Backtest Lab run yet. Run a backtest to compute metrics, cost attribution, regime performance, scenarios and trade-by-trade evidence.", compact = true)
        } else {
            BacktestReportBody(report)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Strategy Comparison",
        subtitle = "Risk-adjusted comparison on the same shared series and costs. Not optimized for win rate or total profit alone.",) {
        if (comparison.isEmpty()) {
            FotEmptyState(null, "Run Backtest Lab to compare Base trend, Structure + momentum and ICT liquidity sweep FVG.", compact = true)
        } else {
            comparison.forEach { row ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("${row.label} · ${row.strategyId} v${row.strategyVersion}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                    Text(
                        "status=${row.status} · net=${fmtPct(row.netReturnPct)} · maxDD=${fmtPct(row.maxDrawdownPct)} · PF=${fmt(row.profitFactor)} · expR=${fmt(row.expectancyR, 3)} · Sharpe=${fmt(row.sharpeRatio)} · trades=${row.tradeCount} · robustness=${fmt(row.robustnessScore, 3)}",
                        style = FotTheme.tokens.type.caption,
                        color = colors.textSecondary,
                    )
                    Text("runId=${row.runId}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                }
            }
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Walk-Forward Optimization",
        subtitle = "Training selects parameters; validation is frozen; the independent test window is evaluated once after validation passes. Rolling non-overlapping folds by default.",) {
        if (wfo == null) {
            FotEmptyState(null, "No walk-forward run yet. Run Walk-Forward to evaluate training/validation/test isolation, stability, degradation and Monte Carlo.", compact = true)
        } else {
            WalkForwardBody(wfo)
        }
    }

    DatasetReplaySection(controller, runAction)

    controller.latestExport?.let { export ->
        FotPanelSection( style = FotPanelStyle.CARD,title = "Exported Report (Markdown)", subtitle = "Reproducible Backtest Lab report with config hash and data fingerprint.") {
            Text(
                export.take(6000),
                style = FotTheme.tokens.type.numericDense,
                color = colors.textSecondary,
                modifier = Modifier.testTag("quant_export_text"),
            )
        }
    }
}

@Composable
private fun BacktestReportBody(report: BacktestLabReport) {
    val colors = FotTheme.tokens.colors
    ProvenanceHeader(report.provenance)
    FotKeyValueRow("Run id", report.runId)
    FotKeyValueRow("Strategy", "${report.strategyId} v${report.strategyVersion}")
    FotKeyValueRow("Status", report.status)
    FotKeyValueRow("Bars evaluated / in market", "${report.barsEvaluated} / ${report.barsInMarket}")
    FotKeyValueRow("Look-ahead guard", report.lookAheadGuard.toString())
    report.reproducibility?.let { r ->
        FotKeyValueRow("Config hash", r.configHash.take(16))
        FotKeyValueRow("Data fingerprint", r.dataFingerprint.take(16))
        FotKeyValueRow("Engine version", r.engineVersion)
        FotKeyValueRow("Intrabar assumption", r.intrabarAssumption)
    }
    if (report.errors.isNotEmpty()) {
        Text("Errors", color = colors.negative, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        FotBulletList(report.errors, color = colors.negative)
    }
    if (report.warnings.isNotEmpty()) {
        Text("Warnings", color = colors.warning, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        FotBulletList(report.warnings, color = colors.warning)
    }
    report.metrics?.let { m -> MetricsBody(m, report.regimeModel) }
    report.transitionConditioned?.let { TransitionConditionedBody(it, report.regimeTransitions) }
    Text("Scenario analysis", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
    if (report.scenarioAnalysis.isEmpty()) {
        FotEmptyState(null, "No scenario breakdown available.", compact = true)
    } else {
        report.scenarioAnalysis.values.forEach { s ->
            Text(
                "${s.scenario}: trades=${s.tradeCount} · netPnl=${fmt(s.netPnl)} · winRate=${fmtPct(s.winRatePct)} · avgR=${fmt(s.avgR, 3)} — ${s.description}",
                style = FotTheme.tokens.type.caption,
                color = colors.textSecondary,
            )
        }
    }
    Text("Trade-by-trade inspection (${report.trades.size} trades, showing first 12)", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
    if (report.trades.isEmpty()) {
        FotEmptyState(null, "No simulated trades were generated on this series.", compact = true)
    } else {
        report.trades.take(12).forEach { t ->
            Text(
                "${t.id} · ${t.direction.name} · bars ${t.entryIndex}→${t.exitIndex} · entry=${fmt(t.entryPrice, 5)} exit=${fmt(t.exitPrice, 5)} · net=${fmt(t.netPnl)} · R=${fmt(t.rMultiple, 3)} · ${t.exitReason} · MAE=${fmt(t.maeR, 2)}R MFE=${fmt(t.mfeR, 2)}R · costs=${fmt(t.totalCosts)} · partial=${t.partialExited} · ambiguous=${t.ambiguousIntrabar}",
                style = FotTheme.tokens.type.caption,
                color = if (t.netPnl >= 0.0) FotTheme.tokens.chart.upCandle else FotTheme.tokens.chart.downCandle,
            )
            Text("Entry: ${t.entryReason} · Exit: ${t.exitDetail}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
        }
    }
    Text("Annotations: ${report.annotations.size} chart events (entries, exits, stops, targets, partial exits, stop moves, invalidations).", style = FotTheme.tokens.type.caption, color = colors.textMuted)
    Text(report.note, style = FotTheme.tokens.type.caption, color = colors.textMuted)
}

@Composable
private fun MetricsBody(m: MetricsSnapshot, regimeModel: String?) {
    val colors = FotTheme.tokens.colors
    FotKeyValueRow("Total return", fmtPct(m.totalReturnPct))
    FotKeyValueRow("Net return after costs", fmtPct(m.netReturnPct))
    FotKeyValueRow("Win rate / loss rate", "${fmtPct(m.winRatePct)} / ${fmtPct(m.lossRatePct)}")
    FotKeyValueRow("Profit factor", fmt(m.profitFactor, 3))
    FotKeyValueRow("Expectancy (R)", fmt(m.expectancyR, 3))
    FotKeyValueRow("Avg win / avg loss", "${fmt(m.avgWin)} / ${fmt(m.avgLoss)}")
    FotKeyValueRow("Max drawdown", fmtPct(m.maxDrawdownPct))
    FotKeyValueRow("Recovery factor", fmt(m.recoveryFactor, 3))
    FotKeyValueRow("Sharpe / Sortino / Calmar", "${fmt(m.sharpeRatio)} / ${fmt(m.sortinoRatio)} / ${fmt(m.calmarRatio)}")
    FotKeyValueRow("Avg MAE / MFE (R)", "${fmt(m.avgMaeR, 2)} / ${fmt(m.avgMfeR, 2)}")
    FotKeyValueRow("Avg / max duration (bars)", "${fmt(m.avgTradeDurationBars, 1)} / ${m.maxTradeDurationBars ?: "n/a"}")
    FotKeyValueRow("Max consecutive wins / losses", "${m.maxConsecutiveWins} / ${m.maxConsecutiveLosses}")
    FotKeyValueRow("Exposure / turnover", "${fmtPct(m.exposurePct)} / ${fmt(m.turnover, 2)}")
    FotKeyValueRow("Trades / sample size", "${m.tradeCount} / ${m.sampleSize}")
    FotKeyValueRow("Costs: commission / spread / slippage / swap", "${fmt(m.costAttribution.commission)} / ${fmt(m.costAttribution.spread)} / ${fmt(m.costAttribution.slippage)} / ${fmt(m.costAttribution.swap)}")
    FotKeyValueRow("Total costs", fmt(m.costAttribution.total))
    if (m.regimePerformance.isNotEmpty()) {
        Text("Regime-specific performance", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        FotKeyValueRow("Regime model", regimeModel ?: MissingValue.DASH)
        m.regimePerformance.values.forEach { r ->
            Text(
                "${EnumLabels.label(r.regime)}: ${RegimeSampleRule.summary(r)}",
                style = FotTheme.tokens.type.caption,
                color = colors.textSecondary,
            )
        }
    }
    Text("Metric limitations", color = colors.textMuted, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
    FotBulletList(m.limitations.take(6), color = colors.textMuted)
}

/** V5 R05: trades entered within N bars of a regime change vs. in a stable regime (minimum-sample rule applied). */
@Composable
private fun TransitionConditionedBody(e: TransitionConditionedEvaluation, matrix: RegimeTransitionMatrix?) {
    val colors = FotTheme.tokens.colors
    Text("Regime transitions", style = FotTheme.tokens.type.section, color = colors.textPrimary)
    FotKeyValueRow("Regime model", e.regimeModel)
    matrix?.let { FotKeyValueRow("Regime changes / unknown bars", "${it.regimeChanges} / ${it.unknownBars} of ${it.bars}") }
    listOf(e.transitional, e.stable, e.unknownRegime).forEach { b ->
        FotKeyValueRow(
            if (b.bucket == RegimePhase.TRANSITIONAL.name) "${EnumLabels.label(b.bucket)} (≤ ${e.windowBars} bars after a change)" else EnumLabels.label(b.bucket),
            b.display)
    }
    Text(e.semantics, style = FotTheme.tokens.type.caption, color = colors.textMuted)
}

@Composable
private fun WalkForwardBody(wfo: WalkForwardOptimizationReport) {
    val colors = FotTheme.tokens.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FotBadge(
            text = wfo.overallVerdict.name,
            tone = when (wfo.overallVerdict.name) {
                "RESEARCH_SUPPORTED" -> FotTone.BULL
                "REJECTED" -> FotTone.DANGER
                else -> FotTone.WARNING
            },
            modifier = Modifier.testTag("quant_wfo_verdict"),
        )
        FotBadge("Recommended ratio: ${wfo.recommendedRatio ?: "none"}", FotTone.NEUTRAL)
        FotBadge("Synthetic: ${wfo.dataIsSynthetic}", FotTone.INFO)
    }
    ProvenanceHeader(wfo.provenance)
    wfo.lookAheadViolation?.let { Text(it, color = colors.negative, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("quant_wfo_look_ahead")) }
    FotKeyValueRow("Variants", wfo.variantLabels.joinToString(", "))
    FotKeyValueRow("Engine version", wfo.engineVersion)
    FotKeyValueRow("Look-ahead guard", wfo.lookAheadGuard.toString())
    Text(wfo.testIsolationProof, style = FotTheme.tokens.type.caption, color = colors.textSecondary)
    FotBulletList(wfo.verdictReasons, color = colors.textSecondary)
    wfo.ratioReports.forEach { rr ->
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Text("Ratio ${rr.ratioLabel} · ${rr.verdict.name}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            Text(
                "windows=${rr.windowCount} · validationPassed=${rr.validationPassedCount} · evaluatedTestWindows=${rr.evaluatedTestWindows} · testTrades=${rr.totalTestTrades} · OOS winRate=${fmtPct(rr.outOfSampleWinRatePct)} · compoundedTestReturn=${fmtPct(rr.compoundedTestReturnPct)} · worstTestDD=${fmtPct(rr.worstTestDrawdownPct)}",
                style = FotTheme.tokens.type.caption,
                color = colors.textSecondary,
            )
            rr.aggregateTestMetrics?.let { m ->
                Text(
                    "OOS aggregate: net=${fmtPct(m.netReturnPct)} · PF=${fmt(m.profitFactor, 3)} · expR=${fmt(m.expectancyR, 3)} · maxDD=${fmtPct(m.maxDrawdownPct)} · trades=${m.tradeCount}",
                    style = FotTheme.tokens.type.caption,
                    color = colors.textSecondary,
                )
            }
            Text(
                "Stability=${fmt(rr.diagnostics.selectionStabilityRatio, 2)} · trainSensitivity=${fmt(rr.diagnostics.trainSensitivityRange, 3)} · returnDegradation=${fmtPct(rr.diagnostics.returnDegradationPct)} · drawdownIncrease=${fmtPct(rr.diagnostics.drawdownIncreasePct)} · overfitWarning=${rr.diagnostics.overfitWarning}",
                style = FotTheme.tokens.type.caption,
                color = colors.textMuted,
            )
            Text(
                "Monte Carlo: runs=${rr.monteCarlo.runs} · trades=${rr.monteCarlo.tradeCount} · seed=${rr.monteCarlo.seed} · meanTotalR=${fmt(rr.monteCarlo.meanTotalR, 2)} · p05=${fmt(rr.monteCarlo.p05TotalR, 2)} · p95=${fmt(rr.monteCarlo.p95TotalR, 2)} · ${MonteCarloPolicy.NEGATIVE_SHARE_LABEL}=${fmtPct(rr.monteCarlo.probabilityOfLoss?.times(100.0))}",
                style = FotTheme.tokens.type.caption,
                color = colors.textMuted,
            )
            FotBulletList(rr.verdictReasons, color = colors.textMuted)
        }
    }
    Text("Walk-forward research is synthetic-only. Out-of-sample support does not prove future performance and never promotes a strategy automatically.", style = FotTheme.tokens.type.caption, color = colors.textMuted)
}

// ---------------------------------------------------------------------------- Strategy Lab

@Composable
internal fun StrategyLabDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val cycle = controller.orchestrator.latestCycleOutcome
    val experiments = controller.experimentStore.all().reversed()
    val versions = controller.versionStore.all().reversed()

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Continuous Learning Pipeline",
        subtitle = "Trade result → success/failure analysis → root cause → new hypothesis → experiment → backtest → walk-forward → out-of-sample → paper forward → critic → accept/reject. The pipeline never promotes.",) {
        QuantActionRow {
            QuantActionButton("Run continuous learning cycle", "quant_action_run_cycle", runAction, FotButtonVariant.PRIMARY) { controller.runResearchCycle() }
        }
        if (cycle == null) {
            FotEmptyState(null, "No learning cycle yet. Run a cycle to analyze real simulated trades from the shared Backtest Lab kernel.", compact = true)
        } else {
            FotKeyValueRow("Cycle id", cycle.cycleId)
            FotKeyValueRow("Outcome", cycle.outcome)
            FotKeyValueRow("Outcome reason", cycle.outcomeReason)
            FotKeyValueRow("Base strategy", "${cycle.strategyId} v${cycle.baseStrategyVersion}")
            FotKeyValueRow("Candidate version", cycle.candidateVersionId ?: "none")
            FotKeyValueRow("Candidate state", cycle.candidateState ?: "none")
            FotKeyValueRow("Awaiting human approval", cycle.awaitingHumanApproval.toString())
            FotKeyValueRow("Auto promoted", cycle.autoPromoted.toString())
            FotKeyValueRow("Active version before / after", "${cycle.activeStrategyVersionIdBefore ?: "none"} / ${cycle.activeStrategyVersionIdAfter ?: "none"}")
            FotKeyValueRow("Experiments run / max", "${cycle.experimentsRun} / ${cycle.maxExperiments}")
            FotKeyValueRow("Failure analysis", "${cycle.failureAnalysisId}: ${cycle.failureSummary}")
            FotKeyValueRow("Success analysis", "${cycle.successAnalysisId}: ${cycle.successSummary}")
            FotKeyValueRow("Derived hypothesis", "${cycle.derivedHypothesis.id}: ${cycle.derivedHypothesis.researchQuestion}")
            cycle.paperForward?.let { pf ->
                FotKeyValueRow("Paper forward", "${pf.verdict} · bars=${pf.barsProcessed} · trades=${pf.tradeCount} · expR=${fmt(pf.expectancyR, 3)} · ${pf.reason}")
            }
            if (cycle.experiments.isNotEmpty()) {
                Text("Cycle experiments", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                cycle.experiments.forEach { e ->
                    Text("${e.experimentId} · ${e.verdict} · ${e.summary.take(180)}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                }
            }
            Text("Limitations", color = colors.warning, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            FotBulletList(cycle.limitations, color = colors.warning)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Immutable Experiment Records",
        subtitle = "Append-only, SHA-256 hashed. Hypotheses are never modified after validation.",) {
        if (experiments.isEmpty()) {
            FotEmptyState(null, "No experiments recorded yet. Run a hypothesis experiment or a learning cycle.", compact = true)
        } else {
            experiments.take(10).forEach { e ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e.experimentId, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        FotBadge(
                            e.verdict,
                            when (e.verdict) {
                                "ACCEPTED" -> FotTone.BULL
                                "REJECTED" -> FotTone.DANGER
                                else -> FotTone.WARNING
                            },
                        )
                    }
                    Text("Hypothesis: ${e.hypothesisId} · type=${e.experimentType} · ref=${e.reproducibleRef}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                    Text(e.summary, style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                    Text("Hash: ${e.recordHash.take(24)}… · lookAheadGuard=${e.lookAheadGuard} · synthetic=${e.syntheticResearchOnly}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    if (e.acceptanceChecks.isNotEmpty()) {
                        Text("Acceptance checks: " + e.acceptanceChecks.joinToString(" | ") { "${it.criterion}=${if (it.passed) "PASS" else "FAIL"} (${it.evidence})" }, style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    }
                    if (e.rejectionChecks.isNotEmpty()) {
                        Text("Rejection checks: " + e.rejectionChecks.joinToString(" | ") { "${it.criterion}=${if (it.passed) "TRIGGERED" else "clear"} (${it.evidence})" }, style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    }
                    if (e.limitations.isNotEmpty()) {
                        Text("Limitations: ${e.limitations.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    }
                }
            }
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Strategy Versions & Human Approval",
        subtitle = "DRAFT → CANDIDATE → BACKTESTED → WALK_FORWARD_VALIDATED → OUT_OF_SAMPLE_VALIDATED → PAPER_FORWARD_TESTED → HUMAN_APPROVAL → PROMOTED. Failed candidates never overwrite accepted strategies.",) {
        // V5 R07: promotion and rollback happen only through this confirmation panel.
        controller.pendingConfirmation?.let { pending ->
            HumanConfirmationPanel(
                pending = pending,
                nowMs = controller::clockMs,
                onPromote = { token -> runAction { controller.promoteConfirmed(pending.targetVersionId, token) } },
                onRollback = { reason, token -> runAction { controller.rollbackConfirmed(pending.targetVersionId, reason, token) } },
                onCancel = { controller.cancelConfirmation() },
            )
        }
        controller.lastGovernanceError?.let { FotNotice(it, testTag = "governance_error") }
        QuantActionRow {
            QuantActionButton("Create draft version", "quant_action_create_draft", runAction) { controller.createDraftVersion() }
        }
        if (versions.isEmpty()) {
            FotEmptyState(null, "No strategy versions yet. Run a continuous learning cycle or create a draft version.", compact = true)
        } else {
            versions.forEach { v ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(v.versionId, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        FotBadge(v.state.name, stateTone(v.state))
                    }
                    Text("Reason: ${v.reasonForModification}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                    Text("Changes: ${v.changeSummary.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                    Text("Parent: ${v.parentVersionId ?: "none"} · rollbackReference=${v.rollbackReference ?: "none"} · immutableDefinition=${v.immutableDefinition}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    if (v.evidence.isNotEmpty()) {
                        Text("Evidence: " + v.evidence.joinToString(" | ") { "${it.kind}:${if (it.passed) "PASS" else "FAIL"}${it.verdict?.let { vd -> "($vd)" } ?: ""} [${it.refId}]" }, style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    }
                    v.approval?.let { a ->
                        Text("Human approval: approver=${a.approverId} · at=${a.approvedAtEpochMs} · ref=${a.reference}", style = FotTheme.tokens.type.caption, color = colors.positive)
                    }
                    v.rejectionOrQuarantineReason?.let { r ->
                        Text("Rejected/quarantined: $r", style = FotTheme.tokens.type.caption, color = colors.negative)
                    }
                    val isActive = controller.versionStore.activeVersionId(v.strategyId) == v.versionId
                    if (isActive) StrategyReviewNotice(controller, v.versionId, runAction)
                    Spacer(Modifier.height(3.dp))
                    QuantActionRow {
                        when (v.state) {
                            PromotionState.DRAFT -> QuantActionButton("Submit as candidate", "quant_version_submit_${v.versionId}", runAction) { controller.submitCandidate(v.versionId) }
                            PromotionState.PAPER_FORWARD_TESTED -> QuantActionButton("Record human approval", "quant_version_approve_${v.versionId}", runAction, FotButtonVariant.PRIMARY) { controller.approveOrPromote(v.versionId) }
                            PromotionState.HUMAN_APPROVAL -> QuantActionButton("Promote approved version", "quant_version_promote_${v.versionId}", runAction, FotButtonVariant.PRIMARY) { controller.approveOrPromote(v.versionId) }
                            PromotionState.CANDIDATE, PromotionState.BACKTESTED, PromotionState.WALK_FORWARD_VALIDATED, PromotionState.OUT_OF_SAMPLE_VALIDATED ->
                                QuantActionButton("Reject candidate", "quant_version_reject_${v.versionId}", runAction, FotButtonVariant.DESTRUCTIVE) { controller.rejectVersion(v.versionId) }
                            // V5 R07: rollback entry; target, required reason and a two-step confirm follow in the panel.
                            PromotionState.PROMOTED -> if (!isActive && !v.archived) {
                                QuantActionButton("Roll back to this version", "quant_version_rollback_${v.versionId}", runAction, FotButtonVariant.DESTRUCTIVE) { controller.requestRollback(v.versionId) }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
        val rollbacks = controller.versionStore.rollbackHistory()
        if (rollbacks.isNotEmpty()) {
            Text("Rollback history", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            rollbacks.takeLast(6).reversed().forEach { r ->
                Text("${r.strategyId}: ${r.fromVersionId ?: "none"} → ${r.toVersionId} · ${r.reason}${r.confirmation?.let { c -> " · confirmed by ${c.actorLabel}" } ?: ""}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
            }
        }
    }
}

/**
 * V5 R07: degradation, unfamiliar-regime and fragile-parameter flags for the active version, with their
 * evidence. "Start review" creates a draft candidate; the active version is never changed here.
 */
@Composable
internal fun StrategyReviewNotice(controller: AutonomousController, versionId: String, runAction: (() -> Unit) -> Unit) {
    val (state, signals) = controller.reviewSignals(versionId) ?: return
    val colors = FotTheme.tokens.colors
    Column(Modifier.fillMaxWidth().testTag("strategy_review_$versionId")) {
        Text(
            "Monitor ${state.status.name}: ${state.reason}",
            style = FotTheme.tokens.type.caption,
            color = if (state.status == com.fot.core.autonomous.evolution.MonitorStatus.INACTIVE) colors.textMuted else colors.textSecondary,
            modifier = Modifier.testTag("strategy_monitor_status_$versionId"),
        )
        signals.forEach { sig -> FotNotice("${sig.flag.label}: ${sig.evidence}", testTag = "strategy_flag_${sig.flag.name}") }
        if (signals.isNotEmpty()) {
            QuantActionRow {
                QuantActionButton("Start review", "strategy_start_review_$versionId", runAction) { controller.startReview(versionId) }
            }
        }
    }
}
