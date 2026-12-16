package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fot.core.autonomous.evolution.LearningSection
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.template.TemplateEvaluation
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme

// ---------------------------------------------------------------------------- Template Studio

@Composable
internal fun TemplateStudioDestination(
    controller: AutonomousController,
    runAction: (() -> Unit) -> Unit,
    onOpenTemplates: () -> Unit,
) {
    controller.revision
    val colors = FotTheme.colors
    val library = controller.templateOs.library()
    val templates = controller.templateOs.allTemplates()
    val selectedId = controller.selectedTemplateId
    val versions = controller.templateOs.versions(selectedId)
    val evaluations = controller.orchestrator.latestTemplateEvaluations
    val recommendations = controller.orchestrator.latestRecommendations
    val drafts = controller.templateOs.aiDrafts()

    QuantSection(
        title = "Template Library",
        subtitle = "Built-in and user templates are preserved. AI drafts are isolated and never overwrite personal templates, active configuration, drawings or settings.",
    ) {
        QuantRow("Built-in templates", library.builtInCount.toString())
        QuantRow("User templates", library.userCount.toString())
        QuantRow("Default template", library.defaultTemplateId)
        QuantRow("Isolated AI drafts", library.aiDrafts.size.toString())
        QuantActionRow {
            QuantActionButton("Evaluate templates", "quant_action_evaluate_templates", runAction, FotButtonVariant.PRIMARY) { controller.evaluateTemplates() }
            QuantActionButton("Generate AI drafts", "quant_action_generate_drafts", runAction) { controller.generateDrafts() }
            QuantActionButton("Restore built-in defaults", "quant_template_restore_defaults", runAction) { controller.restoreBuiltInDefaults() }
            FotButton(text = "Template editor", onClick = onOpenTemplates, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "quant_template_editor")
        }
        templates.forEach { t ->
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t.name, color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    FotTag(if (t.isBuiltIn) "BUILT-IN" else "USER")
                    if (t.id == library.defaultTemplateId) FotTag("DEFAULT", color = colors.primary)
                    if (t.id == controller.terminal.state.templateId) FotTag("ACTIVE", color = colors.bull)
                }
                Text("${t.id} · schema v${t.schemaVersion} · ${t.description.take(140)}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FotButton(text = "Apply", onClick = { controller.applyTemplate(t.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "quant_template_apply_${t.id}")
                    FotButton(text = "History", onClick = { controller.selectTemplateForHistory(t.id) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "quant_template_history_${t.id}")
                }
            }
        }
    }

    QuantSection(
        title = "Version History · $selectedId",
        subtitle = "User templates keep version history with undo and safe rollback. Built-in templates are read-only and can only be restored to factory defaults.",
    ) {
        if (versions.isEmpty()) {
            QuantEmpty("No stored versions for $selectedId. Built-in templates are preserved and read-only.")
        } else {
            versions.forEach { v ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${v.versionId} · ${v.source}", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        Text("${v.changeNote} · at ${v.createdAtEpochMs}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                    }
                    FotButton(text = "Rollback", onClick = { controller.rollbackTemplate(selectedId, v.versionId) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "quant_template_rollback_${v.versionId}")
                }
            }
            val isBuiltIn = controller.templateOs.find(selectedId)?.isBuiltIn == true
            if (!isBuiltIn) {
                FotButton(text = "Undo last change", onClick = { controller.undoTemplate(selectedId) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "quant_template_undo")
            }
        }
    }

    QuantSection(
        title = "Template Evaluation & Comparison",
        subtitle = "Evaluated with backtest results, walk-forward stability, out-of-sample performance, regime compatibility, indicator usefulness, readability and resource proxies. Templates configure visuals only; they do not change strategy rules.",
    ) {
        if (evaluations.isEmpty()) {
            QuantEmpty("No template evaluation yet. Run Evaluate templates to score all templates on the shared series.")
        } else {
            evaluations.forEach { e -> TemplateEvaluationBody(e) }
        }
        recommendations?.let { report ->
            Text("Recommendations: ${report.recommendedTemplateIds.joinToString().ifBlank { "none" }}", color = colors.primary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            Text(report.note, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 9.sp)
            report.rows.take(4).forEach { row ->
                Text(
                    "${row.name} (${row.templateId}) · score=${fmt(row.rankScore, 3)} · ${row.recommendation} · readability=${fmt(row.readabilityScore, 2)} · resources=${fmt(row.resourceUnits, 0)} · wf=${row.walkForwardVerdict} · OOS expR=${fmt(row.walkForwardOosExpectancyR, 3)} · net=${fmtPct(row.netReturnPct)} · maxDD=${fmtPct(row.maxDrawdownPct)} · trades=${row.tradeCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    fontSize = 9.sp,
                )
            }
        }
    }

    QuantSection(
        title = "AI Draft Templates (Isolated)",
        subtitle = "AI drafts live in a separate store. Applying a draft creates a NEW user template only after explicit confirmation; it never overwrites an existing personal template.",
    ) {
        if (drafts.isEmpty()) {
            QuantEmpty("No AI drafts yet. Generate AI drafts to create isolated draft templates.")
        } else {
            drafts.forEach { d ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${d.name} · ${d.id}", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        FotBadge(d.status, if (d.status == "APPLIED") FotTone.BULL else FotTone.INFO)
                    }
                    Text(d.rationale, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                    if (d.evaluationSummary.isNotBlank()) {
                        Text("Evaluation: ${d.evaluationSummary}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 9.sp)
                    }
                    Text("Generated by: ${d.generatedBy} · overwritesUserTemplate=${d.overwritesUserTemplate}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
                    d.appliedTemplateId?.let { applied ->
                        Text("Applied as new user template: $applied", style = MaterialTheme.typography.bodySmall, color = colors.bull, fontSize = 9.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (d.status != "APPLIED") {
                            FotButton(text = "Apply as new user template", onClick = { runAction { controller.applyDraft(d.id) } }, variant = FotButtonVariant.PRIMARY, size = FotButtonSize.SMALL, testTag = "quant_draft_apply_${d.id}")
                        }
                        FotButton(text = "Discard", onClick = { runAction { controller.discardDraft(d.id) } }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "quant_draft_discard_${d.id}")
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplateEvaluationBody(e: TemplateEvaluation) {
    val colors = FotTheme.colors
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${e.name} · ${e.templateId}", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            FotBadge(e.recommendation, if (e.recommendation.contains("RECOMMEND", ignoreCase = true)) FotTone.BULL else FotTone.NEUTRAL)
        }
        Text(
            "score=${fmt(e.rankScore, 3)} · readability=${fmt(e.readabilityScore, 2)} · resources=${fmt(e.resourceUnits, 0)} · wf=${e.walkForwardVerdict} · OOS windows=${e.walkForwardTestWindows} trades=${e.walkForwardOosTrades} expR=${fmt(e.walkForwardOosExpectancyR, 3)} · overfitWarning=${e.walkForwardOverfitWarning}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            fontSize = 9.sp,
        )
        e.backtest?.let { b ->
            Text(
                "Backtest: status=${b.status} · trades=${b.tradeCount} · net=${fmt(b.netPnl)} (${fmtPct(b.netReturnPct)}) · expR=${fmt(b.expectancyR, 3)} · PF=${fmt(b.profitFactor, 3)} · maxDD=${fmtPct(b.maxDrawdownPct)} · Sharpe=${fmt(b.sharpeRatio)} · score=${fmt(b.riskAdjustedScore, 3)}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                fontSize = 9.sp,
            )
        }
        if (e.regimeCompatibility.isNotEmpty()) {
            Text("Regime compatibility: " + e.regimeCompatibility.entries.joinToString(" | ") { "${it.key}=${it.value}" }, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
        }
        val useful = e.indicatorUsefulness.count { it.useful }
        Text(
            "Indicators: ${e.indicatorUsefulness.size} configured, $useful useful by output coverage · timeframe=${e.templateTimeframeLabel} (matches series=${e.timeframeMatchesEvaluationSeries})",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            fontSize = 8.5.sp,
        )
        if (e.recommendationReasons.isNotEmpty()) QuantBullets(e.recommendationReasons, colors.textSecondary)
        Text("Limitations: ${e.limitations.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
    }
}

// ---------------------------------------------------------------------------- Learning Center

@Composable
internal fun LearningCenterDestination(controller: AutonomousController) {
    controller.revision
    val colors = FotTheme.colors
    val sections = controller.learningStore.sectionsSnapshot()
    val results = controller.learningStore.allResults()

    QuantSection(
        title = "Learning Center",
        subtitle = "Real persisted learning records only. Counts are computed from stored records; no fabricated learning counts or success statistics.",
    ) {
        QuantRow("Total learning records", controller.learningStore.allRecords().size.toString())
        QuantRow("Hypotheses stored", controller.learningStore.allHypotheses().size.toString())
        QuantRow("Hypothesis results", results.size.toString())
        QuantRow("Immutable experiments", controller.experimentStore.all().size.toString())
        QuantRow("Strategy versions", controller.versionStore.all().size.toString())
    }

    LearningSection.entries.forEach { section ->
        val records = sections[section].orEmpty()
        QuantSection(title = "${section.label} (${records.size})") {
            if (records.isEmpty()) {
                QuantEmpty("No records in this section yet.")
            } else {
                records.reversed().forEach { record ->
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("quant_learning_${record.id}")) {
                        Text(record.title, color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        Text("What was learned: ${record.whatWasLearned}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                        if (record.evidenceTradeIds.isNotEmpty() || record.evidenceExperimentIds.isNotEmpty() || record.evidenceHypothesisIds.isNotEmpty()) {
                            Text(
                                "Evidence: trades=${record.evidenceTradeIds.joinToString().ifBlank { "none" }} · experiments=${record.evidenceExperimentIds.joinToString().ifBlank { "none" }} · hypotheses=${record.evidenceHypothesisIds.joinToString().ifBlank { "none" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                                fontSize = 8.5.sp,
                            )
                        }
                        record.marketRegime?.let { Text("Market regime: $it", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp) }
                        record.cause?.let { Text("Cause: $it", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp) }
                        if (record.supportingEvidence.isNotEmpty()) {
                            Text("Supporting evidence: ${record.supportingEvidence.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
                        }
                        if (record.alternativeExplanations.isNotEmpty()) {
                            Text("Alternative explanations: ${record.alternativeExplanations.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.warning, fontSize = 8.5.sp)
                        }
                        record.whatChangedInStrategy?.let { Text("Strategy change: $it · validated=${record.changeValidated?.toString() ?: "unknown"}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp) }
                        if (record.whatRemainsUncertain.isNotEmpty()) {
                            Text("Remains uncertain: ${record.whatRemainsUncertain.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.warning, fontSize = 8.5.sp)
                        }
                        record.strategyVersionId?.let { Text("Strategy version: $it", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp) }
                        if (record.paperTradeIds.isNotEmpty()) {
                            Text("Paper trades: ${record.paperTradeIds.joinToString()}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
                        }
                    }
                }
            }
        }
    }

    QuantSection(
        title = "Hypothesis Results",
        subtitle = "Each result links to its frozen hypothesis and reproducible experiment reference.",
    ) {
        if (results.isEmpty()) {
            QuantEmpty("No hypothesis results yet.")
        } else {
            results.reversed().forEach { r ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("${r.hypothesisId} · ${r.verdict} · ${r.experimentId}", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    Text(r.summary, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                    Text("Reproducible ref: ${r.reproducibleExperimentRef} · uncertainty: ${r.remainingUncertainty.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------- Paper Trading

@Composable
internal fun PaperTradingDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.colors
    val engine = controller.paperEngine

    QuantSection(
        title = "Autonomous Paper Trading (Simulated Only)",
        subtitle = "No real-money execution and no brokerage order submission. The user can pause autonomous paper trading at any time.",
    ) {
        FotNoticeStrip(
            text = "SIMULATED PAPER TRADING ONLY. Orders, fills, P&L and equity are simulated on synthetic data. UNKNOWN risk is never treated as PASS.",
            tone = FotTone.WARNING,
            modifier = Modifier.testTag("quant_paper_notice"),
        )
        QuantActionRow {
            QuantActionButton("Start / Load session", "quant_paper_start", runAction, FotButtonVariant.PRIMARY) { controller.startOrLoadPaperSession() }
            QuantActionButton("Step 1 bar", "quant_paper_step", runAction) { controller.paperStep() }
            QuantActionButton("Run to end", "quant_paper_run", runAction) { controller.paperRunToEnd() }
        }
        QuantActionRow {
            QuantActionButton("Pause", "quant_paper_pause", runAction, FotButtonVariant.DESTRUCTIVE) { controller.paperPause() }
            QuantActionButton("Resume", "quant_paper_resume", runAction) { controller.paperResume() }
            QuantActionButton("Cancel pending entry", "quant_paper_cancel", runAction) { controller.paperCancelPending() }
        }
        QuantActionRow {
            QuantActionButton("Record result to Learning Center", "quant_paper_record", runAction) { controller.recordPaperToLearning() }
            QuantActionButton("Reset session", "quant_paper_reset", runAction, FotButtonVariant.DESTRUCTIVE) { controller.paperReset() }
        }
        if (engine == null) {
            QuantEmpty("No paper session loaded. Start / Load session to create or restore a simulated paper session for the active chart state.")
        } else {
            // Pass the revision so Compose recomposes the session body after every simulated step.
            PaperSessionBody(engine, controller.revision)
        }
    }
}

@Composable
private fun PaperSessionBody(engine: PaperTradingEngine, revision: Int) {
    @Suppress("UNUSED_VARIABLE") val recomposeKey = revision
    val colors = FotTheme.colors
    val summary = engine.summary()
    val snapshot = engine.snapshot()
    QuantRow("Status", if (summary.paused) "PAUSED BY USER" else "RUNNING (simulated)", if (summary.paused) colors.warning else colors.bull)
    QuantRow("Symbol / timeframe", "${summary.symbol} · ${snapshot.timeframeLabel}")
    QuantRow("Strategy / template", "${summary.strategyId} v${summary.strategyVersion} · ${summary.templateId}@${summary.templateVersion}")
    QuantRow("Progress", "bar ${summary.nextBarIndex} / ${summary.totalBars}")
    QuantRow("Equity / balance", "${fmt(summary.equity)} / ${fmt(summary.balance)}")
    QuantRow("Realized / unrealized P&L", "${fmt(summary.realizedPnl)} / ${fmt(summary.unrealizedPnl)}")
    QuantRow("Equity return", fmtPct(summary.equityReturnPct))
    QuantRow("Max drawdown / daily P&L", "${fmtPct(summary.maxDrawdownPct)} / ${fmtPct(summary.dailyPnlPct)}")
    QuantRow("Open exposure", fmt(summary.openExposure))
    QuantRow("Decisions", "total=${summary.decisionsCount} · enter=${summary.enterDecisions} · wait=${summary.waitDecisions} · avoid=${summary.avoidDecisions} · cancel=${summary.cancelDecisions} · exit=${summary.exitDecisions}")
    QuantRow("Orders / fills / closed trades", "${summary.ordersCount} / ${summary.fillsCount} / ${summary.closedTradeCount}")
    QuantRow("Win rate / expectancy R", "${fmtPct(summary.winRatePct)} / ${fmt(summary.expectancyR, 3)}")
    QuantRow("Risk states observed", summary.riskStatesObserved.entries.joinToString(", ") { "${it.key}=${it.value}" }.ifBlank { "none" })
    QuantRow("Audit entries", summary.auditCount.toString())
    QuantRow("Risk policy", "cap=${engine.riskPolicy.maxRiskPerTradePctCap}% · maxDailyLoss=${engine.riskPolicy.maxDailyLossPct}% · maxDD=${engine.riskPolicy.maxDrawdownPct}% · maxExposure=${engine.riskPolicy.maxExposurePct}% · minRR=${engine.riskPolicy.minRiskReward} · allowWarning=${engine.riskPolicy.allowWarningEntries}")

    snapshot.pendingEntry?.let { order ->
        Text("Pending simulated entry", color = colors.warning, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "${order.id} · ${order.direction.name} · qty=${fmt(order.quantity, 4)} · ref=${fmt(order.referencePrice, 5)} · SL=${fmt(order.stopLoss, 5)} · TP=${fmt(order.takeProfit, 5)} · state=${order.state} · dueBar=${order.dueBarIndex} · risk=${order.riskStatusAtDecision} · ${order.reason}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            fontSize = 9.sp,
        )
    }
    snapshot.pendingExit?.let { exit ->
        Text("Pending simulated exit: ${exit.reason} due at bar ${exit.dueIndex}", style = MaterialTheme.typography.bodySmall, color = colors.warning, fontSize = 9.sp)
    }

    summary.openPosition?.let { pos ->
        Text("Open simulated position", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        QuantRow("Position", "${pos.id} · ${pos.symbol} · ${pos.direction.name} · entry bar ${pos.entryIndex} @ ${fmt(pos.entryPrice, 5)}")
        QuantRow("Stop / target", "initial=${fmt(pos.initialStop, 5)} · current=${fmt(pos.currentStop, 5)} · target=${fmt(pos.target, 5)}")
        QuantRow("Size / remaining unfilled", "${fmt(pos.quantity, 4)} / ${fmt(pos.remainingUnfilled, 4)} (intended ${fmt(pos.intendedQty, 4)})")
        QuantRow("Risk per unit / planned risk", "${fmt(pos.riskPerUnit, 5)} / ${fmt(pos.plannedRiskAmount)}")
        QuantRow("Bars held / partial / breakeven", "${pos.barsHeld} / ${pos.partialExitDone} / ${pos.breakevenDone} · ambiguousIntrabar=${pos.ambiguousIntrabar}")
        QuantRow("Regime / risk at entry", "${pos.entryRegime} / ${pos.riskStatusAtEntry.name}")
        QuantRow("Strategy / template", "${pos.strategyId} v${pos.strategyVersion} · ${pos.templateId}@${pos.templateVersion}")
        Text("Why: ${pos.entryWhy}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
        if (pos.supportingEvidence.isNotEmpty()) Text("Supporting: ${pos.supportingEvidence.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.bull, fontSize = 9.sp)
        if (pos.counterEvidence.isNotEmpty()) Text("Counter: ${pos.counterEvidence.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.warning, fontSize = 9.sp)
        Text("Invalidation: ${pos.invalidation}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 9.sp)
    }

    val decisions = engine.decisionsSnapshot().takeLast(12).reversed()
    Text("Decision audit (${engine.decisionsSnapshot().size} total, latest 12)", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    if (decisions.isEmpty()) {
        QuantEmpty("No decisions yet. Step or run the session to process simulated bars.")
    } else {
        decisions.forEach { d ->
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${d.action.name} · ${d.symbol} ${d.timeframeLabel} · ${d.direction.name}", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    FotBadge(
                        d.riskStatus.name,
                        when (d.riskStatus.name) {
                            "PASS" -> FotTone.BULL
                            "WARNING" -> FotTone.WARNING
                            "BLOCKED" -> FotTone.DANGER
                            else -> FotTone.UNKNOWN
                        },
                    )
                }
                Text(
                    "entry=${fmt(d.entry, 5)} · SL=${fmt(d.stopLoss, 5)} · TP=${fmt(d.takeProfit, 5)} · size=${fmt(d.positionSize, 4)} · R/R=${fmt(d.riskRewardRatio, 2)} · regime=${d.marketRegime} · ts=${d.decisionTimestampMs}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    fontSize = 9.sp,
                )
                Text("Strategy ${d.strategyId} v${d.strategyVersion} · template ${d.templateId}@${d.templateVersion} · policy ${d.riskPolicyVersion}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
                Text("Why: ${d.why}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                if (d.supportingEvidence.isNotEmpty()) Text("Supporting: ${d.supportingEvidence.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.bull, fontSize = 8.5.sp)
                if (d.counterEvidence.isNotEmpty()) Text("Counter: ${d.counterEvidence.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.warning, fontSize = 8.5.sp)
                Text("Invalidation: ${d.invalidation}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
                if (d.riskReasons.isNotEmpty() || d.riskWarnings.isNotEmpty()) {
                    Text("Risk: ${d.riskReasons.joinToString(" | ")} ${d.riskWarnings.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
                }
            }
        }
    }

    val closed = engine.closedTradesSnapshot().takeLast(8).reversed()
    Text("Closed simulated trades (${engine.closedTradesSnapshot().size} total, latest 8)", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    if (closed.isEmpty()) {
        QuantEmpty("No closed simulated trades yet.")
    } else {
        closed.forEach { c ->
            val t = c.trade
            Text(
                "${t.id} · ${t.direction.name} · bars ${t.entryIndex}→${t.exitIndex} · net=${fmt(t.netPnl)} · R=${fmt(t.rMultiple, 3)} · ${t.exitReason} · riskAtEntry=${c.riskStatusAtEntry.name} · template=${c.templateId}@${c.templateVersion} · strategy=${c.strategyId} v${c.strategyVersion}",
                style = MaterialTheme.typography.bodySmall,
                color = if (t.netPnl >= 0.0) colors.bull else colors.bear,
                fontSize = 9.sp,
            )
            Text("Entry: ${c.entryWhy} · Supporting: ${c.supportingEvidence.joinToString(" | ")} · Counter: ${c.counterEvidence.joinToString(" | ")} · Invalidation: ${c.invalidation}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
        }
    }

    val journal = engine.journalSnapshot().takeLast(6).reversed()
    Text("Trade journal (${engine.journalSnapshot().size} entries)", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    if (journal.isEmpty()) {
        QuantEmpty("No journal entries yet.")
    } else {
        journal.forEach { j ->
            Text(
                "${j.id} · ${j.symbol} ${j.direction.name} · entry=${fmt(j.entryPrice, 5)} exit=${fmt(j.exitPrice, 5)} qty=${fmt(j.quantity, 4)} · SL=${fmt(j.stopLoss, 5)} TP=${fmt(j.takeProfit, 5)} · R/R=${fmt(j.riskRewardRatio, 2)} · net=${fmt(j.netPnl)} · R=${fmt(j.rMultiple, 3)} · ${j.exitReason} · regime=${j.marketRegime} · riskAtEntry=${j.riskStatusAtEntry.name} · strategy=${j.strategyVersion} · template=${j.templateVersion}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                fontSize = 8.5.sp,
            )
        }
    }

    val audit = engine.auditSnapshot().takeLast(8).reversed()
    Text("Audit history (${engine.auditSnapshot().size} entries)", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    audit.forEach { a ->
        Text("${a.atMs} · ${a.category} · ${a.message}${a.refId?.let { " [ref=$it]" } ?: ""}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
    }
    Text(PaperTradingEngine.NOTE, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 9.sp)
}

// ---------------------------------------------------------------------------- History & Reports

@Composable
internal fun HistoryReportsDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.colors
    val experiments = controller.experimentStore.all().reversed()
    val records = controller.learningStore.allRecords().reversed()
    val versions = controller.versionStore.all().reversed()
    val rollbacks = controller.versionStore.rollbackHistory()
    val templateHistory = controller.templateOs.versions(controller.selectedTemplateId).reversed()
    val engine = controller.paperEngine

    QuantSection(
        title = "Reports & Export",
        subtitle = "Reproducible Backtest Lab reports include config hash, data fingerprint and engine version.",
    ) {
        QuantActionRow {
            QuantActionButton("Export latest Backtest Lab report", "quant_action_export_report", runAction, FotButtonVariant.PRIMARY) { controller.exportLatestReport() }
        }
        controller.latestBacktest?.let { r ->
            QuantRow("Latest run", "${r.runId} · ${r.strategyId} v${r.strategyVersion} · ${r.symbol} ${r.timeframeLabel} · ${r.status}")
            QuantRow("Config hash", r.reproducibility?.configHash ?: "n/a")
            QuantRow("Data fingerprint", r.reproducibility?.dataFingerprint ?: "n/a")
        } ?: QuantEmpty("No Backtest Lab report yet.")
        controller.latestExport?.let { export ->
            Text(export.take(4000), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 8.5.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("quant_history_export"))
        }
    }

    QuantSection(title = "Immutable Experiments (${experiments.size})") {
        if (experiments.isEmpty()) QuantEmpty("No experiments recorded yet.")
        experiments.take(12).forEach { e ->
            Text("${e.experimentId} · ${e.verdict} · hyp=${e.hypothesisId} · hash=${e.recordHash.take(16)}… · ref=${e.reproducibleRef}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
            Text(e.summary, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
        }
    }

    QuantSection(title = "Learning Records (${records.size})") {
        if (records.isEmpty()) QuantEmpty("No learning records yet.")
        records.take(12).forEach { r ->
            Text("${r.section.label} · ${r.title} · at ${r.createdAtEpochMs}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
            Text(r.whatWasLearned, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
        }
    }

    QuantSection(title = "Strategy Version History (${versions.size})") {
        if (versions.isEmpty()) QuantEmpty("No strategy versions yet.")
        versions.take(12).forEach { v ->
            Text("${v.versionId} · ${v.state.name} · created=${v.createdAtEpochMs} · promoted=${v.promotedAtEpochMs ?: "n/a"} · rollbackRef=${v.rollbackReference ?: "none"}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
            Text("Reason: ${v.reasonForModification} · changes: ${v.changeSummary.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
        }
        if (rollbacks.isNotEmpty()) {
            Text("Rollbacks", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            rollbacks.takeLast(6).reversed().forEach { r ->
                Text("${r.strategyId}: ${r.fromVersionId ?: "none"} → ${r.toVersionId} · ${r.reason} · at ${r.atEpochMs}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
            }
        }
    }

    QuantSection(title = "Template History · ${controller.selectedTemplateId} (${templateHistory.size})") {
        if (templateHistory.isEmpty()) QuantEmpty("No stored versions for the selected template.")
        templateHistory.take(10).forEach { v ->
            Text("${v.versionId} · ${v.source} · ${v.changeNote} · at ${v.createdAtEpochMs}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
        }
    }

    QuantSection(title = "Paper Trading Records") {
        if (engine == null) {
            QuantEmpty("No paper session loaded in this app session.")
        } else {
            val summary = engine.summary()
            QuantRow("Session", "${summary.symbol} ${engine.snapshot().timeframeLabel} · bar ${summary.nextBarIndex}/${summary.totalBars} · paused=${summary.paused}")
            QuantRow("Equity / realized P&L", "${fmt(summary.equity)} / ${fmt(summary.realizedPnl)}")
            QuantRow("Closed trades / journal / audit", "${summary.closedTradeCount} / ${engine.journalSnapshot().size} / ${summary.auditCount}")
            engine.journalSnapshot().takeLast(6).reversed().forEach { j ->
                Text("${j.id} · ${j.symbol} ${j.direction.name} · net=${fmt(j.netPnl)} · R=${fmt(j.rMultiple, 3)} · ${j.exitReason} · ${j.strategyVersion} · ${j.templateVersion}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
            }
        }
    }

    val warnings = controller.loadWarnings()
    if (warnings.isNotEmpty()) {
        QuantSection(title = "Persistence Warnings") {
            QuantBullets(warnings, colors.warning)
        }
    }
}

// ---------------------------------------------------------------------------- Settings

@Composable
internal fun SettingsDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.colors
    val snapshot = controller.commandCenter()
    val engine = controller.paperEngine

    QuantSection(
        title = "System Status & Honesty",
        subtitle = "Capabilities are reported exactly as configured. No live data, external AI provider, brokerage or real-money execution exists in this build.",
    ) {
        snapshot.systemStatus.forEach { (key, value) -> QuantRow(key, value) }
        QuantRow("Feed status", "${snapshot.feedStatus.name} · ${snapshot.feedLabel}")
        QuantRow("Data is synthetic", snapshot.dataIsSynthetic.toString())
        QuantRow("D13 decisions", "All 20 decisions remain UNDECIDED")
    }

    QuantSection(
        title = "Paper Trading Safety",
        subtitle = "Autonomous paper trading can be paused at any time. No real-money execution or brokerage order submission exists.",
    ) {
        QuantRow("Session loaded", (engine != null).toString())
        QuantRow("Paused by user", (engine?.summary()?.paused ?: false).toString())
        QuantActionRow {
            QuantActionButton("Pause paper trading", "quant_settings_pause", runAction, FotButtonVariant.DESTRUCTIVE) { controller.paperPause() }
            QuantActionButton("Resume paper trading", "quant_settings_resume", runAction) { controller.paperResume() }
        }
    }

    QuantSection(
        title = "Persisted Stores",
        subtitle = "All stores persist under files/fot/p2.2/ with schema checks and safe fallback on corrupt or newer schemas.",
    ) {
        QuantRow("Experiments", controller.experimentStore.all().size.toString())
        QuantRow("Experiment hash integrity issues", controller.experimentStore.hashIntegrityIssues.toString())
        QuantRow("Learning records", controller.learningStore.allRecords().size.toString())
        QuantRow("Strategy versions", controller.versionStore.all().size.toString())
        QuantRow("Template OS drafts / history", "${controller.templateOs.aiDrafts().size} / ${controller.templateOs.allTemplates().size} templates")
        QuantRow("Paper session", if (engine == null) "not loaded" else "bar ${engine.summary().nextBarIndex}/${engine.summary().totalBars}")
        val warnings = controller.loadWarnings()
        if (warnings.isNotEmpty()) {
            Text("Load warnings", color = colors.warning, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            QuantBullets(warnings, colors.warning)
        }
    }

    QuantSection(
        title = "Known Limitations",
        subtitle = "Stated plainly so no capability is overstated.",
    ) {
        QuantBullets(snapshot.limitations, colors.warning)
    }
}
