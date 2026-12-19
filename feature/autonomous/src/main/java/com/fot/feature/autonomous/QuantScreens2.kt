package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotPanelSection
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.v3.TemplateFamily
import com.fot.core.p23.v3.TemplateFitStatus
import com.fot.core.p23.v3.TemplateLifecycle
import com.fot.core.p23.v3.TemplateSource
import com.fot.core.p23.quant.QuantMarketType

// ---------------------------------------------------------------------------- Template Studio

@Composable
internal fun TemplateStudioDestination(
    controller: AutonomousController,
    runAction: (() -> Unit) -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenInstitutionalTerminal: (() -> Unit)? = null,
) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val library = controller.templateOs.library()
    val templates = controller.templateOs.allTemplates()
    val selectedId = controller.selectedTemplateId
    val versions = controller.templateOs.versions(selectedId)
    val evaluations = controller.orchestrator.latestTemplateEvaluations
    val recommendations = controller.orchestrator.latestRecommendations
    val drafts = controller.templateOs.aiDrafts()

    V3TemplateRegistrySection(controller, runAction, onOpenInstitutionalTerminal)

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Template Library",
        subtitle = "Built-in and user templates are preserved. AI drafts are isolated and never overwrite personal templates, active configuration, drawings or settings.",) {
        FotKeyValueRow("Built-in templates", library.builtInCount.toString())
        FotKeyValueRow("User templates", library.userCount.toString())
        FotKeyValueRow("Default template", library.defaultTemplateId)
        FotKeyValueRow("Isolated AI drafts", library.aiDrafts.size.toString())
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
                    if (t.id == library.defaultTemplateId) FotTag("DEFAULT", color = colors.accent)
                    if (t.id == controller.terminal.state.templateId) FotTag("ACTIVE", color = colors.positive)
                }
                Text("${t.id} · schema v${t.schemaVersion} · ${t.description.take(140)}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FotButton(text = "Apply", onClick = { controller.applyTemplate(t.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "quant_template_apply_${t.id}")
                    FotButton(text = "History", onClick = { controller.selectTemplateForHistory(t.id) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "quant_template_history_${t.id}")
                }
            }
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Version History · $selectedId",
        subtitle = "User templates keep version history with undo and safe rollback. Built-in templates are read-only and can only be restored to factory defaults.",) {
        if (versions.isEmpty()) {
            FotEmptyState(null, "No stored versions for $selectedId. Built-in templates are preserved and read-only.", compact = true)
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

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Template Evaluation & Comparison",
        subtitle = "Evaluated with backtest results, walk-forward stability, out-of-sample performance, regime compatibility, indicator usefulness, readability and resource proxies. Templates configure visuals only; they do not change strategy rules.",) {
        if (evaluations.isEmpty()) {
            FotEmptyState(null, "No template evaluation yet. Run Evaluate templates to score all templates on the shared series.", compact = true)
        } else {
            evaluations.forEach { e -> TemplateEvaluationBody(e) }
        }
        recommendations?.let { report ->
            Text("Recommendations: ${report.recommendedTemplateIds.joinToString().ifBlank { "none" }}", color = colors.accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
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

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "AI Draft Templates (Isolated)",
        subtitle = "AI drafts live in a separate store. Applying a draft creates a NEW user template only after explicit confirmation; it never overwrites an existing personal template.",) {
        if (drafts.isEmpty()) {
            FotEmptyState(null, "No AI drafts yet. Generate AI drafts to create isolated draft templates.", compact = true)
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
                        Text("Applied as new user template: $applied", style = MaterialTheme.typography.bodySmall, color = colors.positive, fontSize = 9.sp)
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
    val colors = FotTheme.tokens.colors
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
        if (e.recommendationReasons.isNotEmpty()) FotBulletList(e.recommendationReasons, color = colors.textSecondary)
        Text("Limitations: ${e.limitations.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
    }
}

// ---------------------------------------------------------------------------- Learning Center

@Composable
internal fun LearningCenterDestination(controller: AutonomousController) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val sections = controller.learningStore.sectionsSnapshot()
    val results = controller.learningStore.allResults()

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Learning Center",
        subtitle = "Real persisted learning records only. Counts are computed from stored records; no fabricated learning counts or success statistics.",) {
        FotKeyValueRow("Total learning records", controller.learningStore.allRecords().size.toString())
        FotKeyValueRow("Hypotheses stored", controller.learningStore.allHypotheses().size.toString())
        FotKeyValueRow("Hypothesis results", results.size.toString())
        FotKeyValueRow("Immutable experiments", controller.experimentStore.all().size.toString())
        FotKeyValueRow("Strategy versions", controller.versionStore.all().size.toString())
    }

    LearningSection.entries.forEach { section ->
        val records = sections[section].orEmpty()
        FotPanelSection( style = FotPanelStyle.CARD,title = "${section.label} (${records.size})") {
            if (records.isEmpty()) {
                FotEmptyState(null, "No records in this section yet.", compact = true)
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

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Hypothesis Results",
        subtitle = "Each result links to its frozen hypothesis and reproducible experiment reference.",) {
        if (results.isEmpty()) {
            FotEmptyState(null, "No hypothesis results yet.", compact = true)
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
    val colors = FotTheme.tokens.colors
    val engine = controller.paperEngine

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Autonomous Paper Trading (Simulated Only)",
        subtitle = "No real-money execution and no brokerage order submission. The user can pause autonomous paper trading at any time.",) {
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
            FotEmptyState(null, "No paper session loaded. Start / Load session to create or restore a simulated paper session for the active chart state.", compact = true)
        } else {
            // Pass the revision so Compose recomposes the session body after every simulated step.
            PaperSessionBody(engine, controller.revision)
        }
    }
}

@Composable
private fun PaperSessionBody(engine: PaperTradingEngine, revision: Int) {
    @Suppress("UNUSED_VARIABLE") val recomposeKey = revision
    val colors = FotTheme.tokens.colors
    val summary = engine.summary()
    val snapshot = engine.snapshot()
    FotKeyValueRow("Status", if (summary.paused) "PAUSED BY USER" else "RUNNING (simulated)", valueColor = if (summary.paused) colors.warning else colors.positive)
    FotKeyValueRow("Symbol / timeframe", "${summary.symbol} · ${snapshot.timeframeLabel}")
    FotKeyValueRow("Strategy / template", "${summary.strategyId} v${summary.strategyVersion} · ${summary.templateId}@${summary.templateVersion}")
    FotKeyValueRow("Progress", "bar ${summary.nextBarIndex} / ${summary.totalBars}")
    FotKeyValueRow("Equity / balance", "${fmt(summary.equity)} / ${fmt(summary.balance)}")
    FotKeyValueRow("Realized / unrealized P&L", "${fmt(summary.realizedPnl)} / ${fmt(summary.unrealizedPnl)}")
    FotKeyValueRow("Equity return", fmtPct(summary.equityReturnPct))
    FotKeyValueRow("Max drawdown / daily P&L", "${fmtPct(summary.maxDrawdownPct)} / ${fmtPct(summary.dailyPnlPct)}")
    FotKeyValueRow("Open exposure", fmt(summary.openExposure))
    FotKeyValueRow("Decisions", "total=${summary.decisionsCount} · enter=${summary.enterDecisions} · wait=${summary.waitDecisions} · avoid=${summary.avoidDecisions} · cancel=${summary.cancelDecisions} · exit=${summary.exitDecisions}")
    FotKeyValueRow("Orders / fills / closed trades", "${summary.ordersCount} / ${summary.fillsCount} / ${summary.closedTradeCount}")
    FotKeyValueRow("Win rate / expectancy R", "${fmtPct(summary.winRatePct)} / ${fmt(summary.expectancyR, 3)}")
    FotKeyValueRow("Risk states observed", summary.riskStatesObserved.entries.joinToString(", ") { "${it.key}=${it.value}" }.ifBlank { "none" })
    FotKeyValueRow("Audit entries", summary.auditCount.toString())
    FotKeyValueRow("Risk policy", "cap=${engine.riskPolicy.maxRiskPerTradePctCap}% · maxDailyLoss=${engine.riskPolicy.maxDailyLossPct}% · maxDD=${engine.riskPolicy.maxDrawdownPct}% · maxExposure=${engine.riskPolicy.maxExposurePct}% · minRR=${engine.riskPolicy.minRiskReward} · allowWarning=${engine.riskPolicy.allowWarningEntries}")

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
        FotKeyValueRow("Position", "${pos.id} · ${pos.symbol} · ${pos.direction.name} · entry bar ${pos.entryIndex} @ ${fmt(pos.entryPrice, 5)}")
        FotKeyValueRow("Stop / target", "initial=${fmt(pos.initialStop, 5)} · current=${fmt(pos.currentStop, 5)} · target=${fmt(pos.target, 5)}")
        FotKeyValueRow("Size / remaining unfilled", "${fmt(pos.quantity, 4)} / ${fmt(pos.remainingUnfilled, 4)} (intended ${fmt(pos.intendedQty, 4)})")
        FotKeyValueRow("Risk per unit / planned risk", "${fmt(pos.riskPerUnit, 5)} / ${fmt(pos.plannedRiskAmount)}")
        FotKeyValueRow("Bars held / partial / breakeven", "${pos.barsHeld} / ${pos.partialExitDone} / ${pos.breakevenDone} · ambiguousIntrabar=${pos.ambiguousIntrabar}")
        FotKeyValueRow("Regime / risk at entry", "${pos.entryRegime} / ${pos.riskStatusAtEntry.name}")
        FotKeyValueRow("Strategy / template", "${pos.strategyId} v${pos.strategyVersion} · ${pos.templateId}@${pos.templateVersion}")
        Text("Why: ${pos.entryWhy}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
        if (pos.supportingEvidence.isNotEmpty()) Text("Supporting: ${pos.supportingEvidence.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.positive, fontSize = 9.sp)
        if (pos.counterEvidence.isNotEmpty()) Text("Counter: ${pos.counterEvidence.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.warning, fontSize = 9.sp)
        Text("Invalidation: ${pos.invalidation}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 9.sp)
    }

    val decisions = engine.decisionsSnapshot().takeLast(12).reversed()
    Text("Decision audit (${engine.decisionsSnapshot().size} total, latest 12)", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    if (decisions.isEmpty()) {
        FotEmptyState(null, "No decisions yet. Step or run the session to process simulated bars.", compact = true)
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
                if (d.supportingEvidence.isNotEmpty()) Text("Supporting: ${d.supportingEvidence.joinToString(" | ")}", style = MaterialTheme.typography.bodySmall, color = colors.positive, fontSize = 8.5.sp)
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
        FotEmptyState(null, "No closed simulated trades yet.", compact = true)
    } else {
        closed.forEach { c ->
            val t = c.trade
            Text(
                "${t.id} · ${t.direction.name} · bars ${t.entryIndex}→${t.exitIndex} · net=${fmt(t.netPnl)} · R=${fmt(t.rMultiple, 3)} · ${t.exitReason} · riskAtEntry=${c.riskStatusAtEntry.name} · template=${c.templateId}@${c.templateVersion} · strategy=${c.strategyId} v${c.strategyVersion}",
                style = MaterialTheme.typography.bodySmall,
                color = if (t.netPnl >= 0.0) FotTheme.tokens.chart.upCandle else FotTheme.tokens.chart.downCandle,
                fontSize = 9.sp,
            )
            Text("Entry: ${c.entryWhy} · Supporting: ${c.supportingEvidence.joinToString(" | ")} · Counter: ${c.counterEvidence.joinToString(" | ")} · Invalidation: ${c.invalidation}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
        }
    }

    val journal = engine.journalSnapshot().takeLast(6).reversed()
    Text("Trade journal (${engine.journalSnapshot().size} entries)", color = colors.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    if (journal.isEmpty()) {
        FotEmptyState(null, "No journal entries yet.", compact = true)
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
    val colors = FotTheme.tokens.colors
    val experiments = controller.experimentStore.all().reversed()
    val records = controller.learningStore.allRecords().reversed()
    val versions = controller.versionStore.all().reversed()
    val rollbacks = controller.versionStore.rollbackHistory()
    val templateHistory = controller.templateOs.versions(controller.selectedTemplateId).reversed()
    val engine = controller.paperEngine

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Reports & Export",
        subtitle = "Reproducible Backtest Lab reports include config hash, data fingerprint and engine version.",) {
        QuantActionRow {
            QuantActionButton("Export latest Backtest Lab report", "quant_action_export_report", runAction, FotButtonVariant.PRIMARY) { controller.exportLatestReport() }
        }
        controller.latestBacktest?.let { r ->
            FotKeyValueRow("Latest run", "${r.runId} · ${r.strategyId} v${r.strategyVersion} · ${r.symbol} ${r.timeframeLabel} · ${r.status}")
            FotKeyValueRow("Config hash", r.reproducibility?.configHash ?: "n/a")
            FotKeyValueRow("Data fingerprint", r.reproducibility?.dataFingerprint ?: "n/a")
        } ?: FotEmptyState(null, "No Backtest Lab report yet.", compact = true)
        controller.latestExport?.let { export ->
            Text(export.take(4000), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 8.5.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.testTag("quant_history_export"))
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,title = "Immutable Experiments (${experiments.size})") {
        if (experiments.isEmpty()) FotEmptyState(null, "No experiments recorded yet.", compact = true)
        experiments.take(12).forEach { e ->
            Text("${e.experimentId} · ${e.verdict} · hyp=${e.hypothesisId} · hash=${e.recordHash.take(16)}… · ref=${e.reproducibleRef}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
            Text(e.summary, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,title = "Learning Records (${records.size})") {
        if (records.isEmpty()) FotEmptyState(null, "No learning records yet.", compact = true)
        records.take(12).forEach { r ->
            Text("${r.section.label} · ${r.title} · at ${r.createdAtEpochMs}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
            Text(r.whatWasLearned, style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,title = "Strategy Version History (${versions.size})") {
        if (versions.isEmpty()) FotEmptyState(null, "No strategy versions yet.", compact = true)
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

    FotPanelSection( style = FotPanelStyle.CARD,title = "Template History · ${controller.selectedTemplateId} (${templateHistory.size})") {
        if (templateHistory.isEmpty()) FotEmptyState(null, "No stored versions for the selected template.", compact = true)
        templateHistory.take(10).forEach { v ->
            Text("${v.versionId} · ${v.source} · ${v.changeNote} · at ${v.createdAtEpochMs}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,title = "Paper Trading Records") {
        if (engine == null) {
            FotEmptyState(null, "No paper session loaded in this app session.", compact = true)
        } else {
            val summary = engine.summary()
            FotKeyValueRow("Session", "${summary.symbol} ${engine.snapshot().timeframeLabel} · bar ${summary.nextBarIndex}/${summary.totalBars} · paused=${summary.paused}")
            FotKeyValueRow("Equity / realized P&L", "${fmt(summary.equity)} / ${fmt(summary.realizedPnl)}")
            FotKeyValueRow("Closed trades / journal / audit", "${summary.closedTradeCount} / ${engine.journalSnapshot().size} / ${summary.auditCount}")
            engine.journalSnapshot().takeLast(6).reversed().forEach { j ->
                Text("${j.id} · ${j.symbol} ${j.direction.name} · net=${fmt(j.netPnl)} · R=${fmt(j.rMultiple, 3)} · ${j.exitReason} · ${j.strategyVersion} · ${j.templateVersion}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 8.5.sp)
            }
        }
    }

    val warnings = controller.loadWarnings()
    if (warnings.isNotEmpty()) {
        FotPanelSection( style = FotPanelStyle.CARD,title = "Persistence Warnings") {
            FotBulletList(warnings, color = colors.warning)
        }
    }
}

// ---------------------------------------------------------------------------- Settings

@Composable
internal fun SettingsDestination(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val snapshot = controller.commandCenter()
    val engine = controller.paperEngine

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "System Status & Honesty",
        subtitle = "Capabilities are reported exactly as configured. No live data, external AI provider, brokerage or real-money execution exists in this build.",) {
        snapshot.systemStatus.forEach { (key, value) -> FotKeyValueRow(key, value) }
        FotKeyValueRow("Feed status", "${snapshot.feedStatus.name} · ${snapshot.feedLabel}")
        FotKeyValueRow("Data is synthetic", snapshot.dataIsSynthetic.toString())
        FotKeyValueRow("D13 decisions", "All 20 decisions remain UNDECIDED")
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Paper Trading Safety",
        subtitle = "Autonomous paper trading can be paused at any time. No real-money execution or brokerage order submission exists.",) {
        FotKeyValueRow("Session loaded", (engine != null).toString())
        FotKeyValueRow("Paused by user", (engine?.summary()?.paused ?: false).toString())
        QuantActionRow {
            QuantActionButton("Pause paper trading", "quant_settings_pause", runAction, FotButtonVariant.DESTRUCTIVE) { controller.paperPause() }
            QuantActionButton("Resume paper trading", "quant_settings_resume", runAction) { controller.paperResume() }
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Persisted Stores",
        subtitle = "All stores persist under files/fot/p2.2/ with schema checks and safe fallback on corrupt or newer schemas.",) {
        FotKeyValueRow("Experiments", controller.experimentStore.all().size.toString())
        FotKeyValueRow("Experiment hash integrity issues", controller.experimentStore.hashIntegrityIssues.toString())
        FotKeyValueRow("Learning records", controller.learningStore.allRecords().size.toString())
        FotKeyValueRow("Strategy versions", controller.versionStore.all().size.toString())
        FotKeyValueRow("Template OS drafts / history", "${controller.templateOs.aiDrafts().size} / ${controller.templateOs.allTemplates().size} templates")
        FotKeyValueRow("Paper session", if (engine == null) "not loaded" else "bar ${engine.summary().nextBarIndex}/${engine.summary().totalBars}")
        val warnings = controller.loadWarnings()
        if (warnings.isNotEmpty()) {
            Text("Load warnings", color = colors.warning, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            FotBulletList(warnings, color = colors.warning)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Known Limitations",
        subtitle = "Stated plainly so no capability is overstated.",) {
        FotBulletList(snapshot.limitations, color = colors.warning)
    }
}

// ---------------------------------------------------------------------------- V3 Unified Template Studio

@Composable
private fun V3TemplateRegistrySection(
    controller: AutonomousController,
    runAction: (() -> Unit) -> Unit,
    onOpenInstitutionalTerminal: (() -> Unit)?,
) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val all = controller.unifiedTemplates.all()
    val filtered = controller.unifiedTemplates.search(controller.v3FamilyFilter, controller.v3MarketFilter)
    val selected = controller.v3SelectedTemplateId?.let { controller.unifiedTemplates.find(it) }
    val resolution = controller.v3Resolution
    val validation = controller.v3Validation
    val report = controller.v3ResearchReport
    var importJson by remember { mutableStateOf("") }
    var exportedJson by remember { mutableStateOf<String?>(null) }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "V3 Unified Template Registry",
        subtitle = "One catalog over native adapters (legacy ChartTemplate, Template OS drafts, institutional presets). Existing IDs and template persistence are preserved. Resolver is explainable, evidence-gated and never silently applies.",) {
        Column(Modifier.fillMaxWidth().testTag("v3_unified_registry"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FotKeyValueRow("Unified entries", "${all.size} total · ${all.count { it.source == TemplateSource.LEGACY_CHART }} legacy · ${all.count { it.source == TemplateSource.INSTITUTIONAL }} institutional · ${all.count { it.isAiDraft }} AI draft(s)")
            FotKeyValueRow("Families", "14 families: ${TemplateFamily.entries.joinToString(", ") { f -> f.label.removeSuffix(" Templates").removeSuffix(" Template") }}")
            FotKeyValueRow("Source of truth", "ChartTemplateRepository + TemplateOsService; V3 archive metadata uses its own file only.")
            FotKeyValueRow("Selected", selected?.let { "${it.name} (${it.id}) · preview only" } ?: "none — select a template below")
            QuantActionRow {
                QuantActionButton("Resolve (explainable)", "v3_resolve", runAction, FotButtonVariant.PRIMARY) { controller.resolveV3Templates() }
                QuantActionButton("Validate selected", "v3_validate", runAction) { controller.validateV3Template() }
                QuantActionButton("Run V3 research", "v3_run_research", runAction) { controller.runV3Research() }
            }
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "V3 Catalog Filters",
        subtitle = "Family and market filters operate on the canonical registry.",) {
        Column(Modifier.fillMaxWidth().testTag("v3_catalog_filters"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FotFilterChip(text = "All families", selected = controller.v3FamilyFilter == null, onClick = { controller.updateV3FamilyFilter(null) }, testTag = "v3_family_all")
                TemplateFamily.entries.forEach { family ->
                    FotFilterChip(
                        text = family.label.removeSuffix(" Templates").removeSuffix(" Template"),
                        selected = controller.v3FamilyFilter == family,
                        onClick = { controller.updateV3FamilyFilter(if (controller.v3FamilyFilter == family) null else family) },
                        testTag = "v3_family_${family.id}",
                    )
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FotFilterChip(text = "All markets", selected = controller.v3MarketFilter == null, onClick = { controller.updateV3MarketFilter(null) }, testTag = "v3_market_all")
                FotFilterChip(text = "Crypto", selected = controller.v3MarketFilter == QuantMarketType.CRYPTO, onClick = { controller.updateV3MarketFilter(if (controller.v3MarketFilter == QuantMarketType.CRYPTO) null else QuantMarketType.CRYPTO) }, testTag = "v3_market_crypto")
                FotFilterChip(text = "Forex", selected = controller.v3MarketFilter == QuantMarketType.FOREX, onClick = { controller.updateV3MarketFilter(if (controller.v3MarketFilter == QuantMarketType.FOREX) null else QuantMarketType.FOREX) }, testTag = "v3_market_forex")
            }
            Text("Showing ${filtered.size} of ${all.size} template(s)", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 10.sp, modifier = Modifier.testTag("v3_catalog_count"))
            filtered.forEach { t ->
                val activeOnChart = controller.terminal.state.templateId == t.id
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("v3_tpl_${t.id}"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(t.name, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 10.sp, modifier = Modifier.weight(1f))
                        if (activeOnChart) FotTag("ACTIVE", color = colors.positive)
                        FotTag(t.lifecycle.name)
                    }
                    Text("${t.id} · ${t.family.label} · ${t.source.label} · ${t.version}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                    Text("markets=${t.marketCompatibility.joinToString { it.name }} · timeframes=${t.timeframeCompatibility.joinToString()} · deps=${t.engineDependencies.size} · params=${t.parameterSchema.size}", style = MaterialTheme.typography.bodySmall, color = colors.textMuted, fontSize = 9.sp)
                    FotButton(
                        text = if (controller.v3SelectedTemplateId == t.id) "Selected" else "Select / preview",
                        onClick = { controller.selectV3Template(t.id) },
                        variant = if (controller.v3SelectedTemplateId == t.id) FotButtonVariant.PRIMARY else FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        testTag = "v3_select_${t.id}",
                    )
                }
            }
            if (filtered.isEmpty()) FotEmptyState(null, "No templates match these filters.", compact = true)
        }
    }

    if (selected != null) {
        val versions = controller.unifiedTemplates.versions(selected.id)
        FotPanelSection( style = FotPanelStyle.CARD,
            title = "V3 Template Preview",
            subtitle = "Detail, dependencies, compatibility, parameters and validation diagnostics for the selected registry entry.",) {
            Column(Modifier.fillMaxWidth().testTag("v3_template_detail"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FotKeyValueRow("Name / ID", "${selected.name} · ${selected.id}")
                FotKeyValueRow("Family / source", "${selected.family.label} · ${selected.source.label}")
                FotKeyValueRow("Version / schema", "${selected.version} · schema ${selected.schemaVersion}")
                FotKeyValueRow("Lifecycle / ownership", "${selected.lifecycle.name} · builtIn=${selected.builtIn} · userOwned=${selected.userOwned} · AI draft=${selected.isAiDraft}")
                FotKeyValueRow("Active status", if (controller.terminal.state.templateId == selected.id) "ACTIVE on shared chart state" else "INACTIVE on shared chart state (preview only; not applied)")
                FotKeyValueRow("Markets", selected.marketCompatibility.joinToString { it.name })
                FotKeyValueRow("Instruments", selected.instrumentCompatibility)
                FotKeyValueRow("Timeframes", selected.timeframeCompatibility.joinToString())
                FotKeyValueRow("Provenance", selected.provenance)
                if (selected.description.isNotBlank()) FotKeyValueRow("Description", selected.description)
                Column(Modifier.fillMaxWidth().testTag("v3_dependencies"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("ENGINE DEPENDENCIES (${selected.engineDependencies.size})", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                    FotBulletList(selected.engineDependencies)
                }
                Column(Modifier.fillMaxWidth().testTag("v3_parameters"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("PARAMETERS (${selected.parameterSchema.size})", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                    if (selected.parameterSchema.isEmpty()) FotEmptyState(null, "No tunable parameters exposed for this template.", compact = true)
                    selected.parameterSchema.take(12).forEach { p ->
                        val range = if (p.min != null || p.max != null) " range=${p.min ?: "-"}..${p.max ?: "-"}" else ""
                        val options = if (p.options.isNotEmpty()) " options=${p.options.joinToString()}" else ""
                        Text("• ${p.key} [${p.valueType}] default=${p.defaultValue ?: "n/a"}$range${if (p.unit.isNotBlank()) " unit=${p.unit}" else ""}$options — ${p.description}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                    }
                    if (selected.parameterSchema.size > 12) FotEmptyState(null, "… ${selected.parameterSchema.size - 12} more parameter(s) in the native template.", compact = true)
                }
                FotKeyValueRow("Overlay / strategy config", selected.overlayConfiguration.entries.take(4).joinToString { "${it.key}=${it.value}" } + " · " + selected.strategyConfiguration.entries.take(3).joinToString { "${it.key}=${it.value}" })
                FotBulletList(selected.dataRequirements + selected.riskConstraints)
                Column(Modifier.fillMaxWidth().testTag("v3_validation_diagnostics"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("VALIDATION DIAGNOSTICS", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                    if (validation == null) {
                        FotEmptyState(null, "Not validated yet. Tap 'Validate selected'.", compact = true)
                    } else if (validation.valid) {
                        Text("PASS · no blocking errors · warnings=${validation.warnings.size}", color = colors.positive, fontSize = 10.sp)
                    } else {
                        Text("FAIL · ${validation.errors.size} error(s)", color = colors.negative, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        FotBulletList(validation.errors, color = colors.negative)
                    }
                    validation?.warnings?.forEach { w -> Text("warning: $w", color = colors.warning, fontSize = 9.sp) }
                }
                QuantActionRow {
                    if (selected.chartTemplate != null && !selected.isAiDraft) {
                        QuantActionButton("Confirm activate on shared chart", "v3_activate_confirm", runAction, FotButtonVariant.PRIMARY) { controller.activateV3SelectedTemplate(confirmed = true) }
                    }
                    if (selected.institutionalTemplate != null) {
                        QuantActionButton("Open Institutional Terminal", "v3_open_institutional", runAction) { onOpenInstitutionalTerminal?.invoke() ?: Unit }
                    }
                    if (selected.isAiDraft) {
                        QuantActionButton("Approve draft as new template (confirm)", "v3_draft_approve_confirm", runAction, FotButtonVariant.PRIMARY) { controller.approveV3Draft(selected.id, confirmed = true) }
                        QuantActionButton("Discard AI draft", "v3_draft_discard", runAction) { controller.discardV3Draft(selected.id) }
                    }
                    QuantActionButton("Duplicate as user template", "v3_duplicate", runAction) { controller.duplicateV3SelectedTemplate("${selected.name} Copy") }
                    QuantActionButton("Compare versions", "v3_compare_versions", runAction) { controller.compareV3SelectedVersions() }
                    if (versions.size >= 2) {
                        QuantActionButton("Rollback to previous native version", "v3_rollback_previous", runAction) { controller.rollbackV3SelectedTemplate(versions[1].versionId) }
                    }
                    if (selected.lifecycle == TemplateLifecycle.ARCHIVED) {
                        QuantActionButton("Restore from V3 archive", "v3_restore", runAction) { controller.restoreV3Template(selected.id) }
                    } else {
                        QuantActionButton("Archive (V3 metadata only)", "v3_archive", runAction) { controller.archiveV3SelectedTemplate() }
                    }
                }
                FotKeyValueRow("Stored native versions", versions.joinToString { "${it.versionId}@${it.createdAtEpochMs}" }.ifBlank { "none" })
                controller.v3CompareText?.let { Text("Version compare: $it", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp, modifier = Modifier.testTag("v3_compare_output")) }
                if (selected.institutionalTemplate != null) {
                    FotEmptyState(null, "Institutional presets are read-only catalog entries. Activation happens explicitly in the Institutional Terminal; this preview never changes chart or execution state.", compact = true)
                }
                if (selected.isAiDraft) {
                    FotEmptyState(null, "AI drafts are isolated from the native template library until explicitly approved. Approval creates a NEW user template and never overwrites existing templates.", compact = true)
                }
                QuantActionRow {
                    QuantActionButton("Export native JSON", "v3_export", runAction) { exportedJson = controller.exportV3SelectedTemplate() }
                }
                exportedJson?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontFamily = FontFamily.Monospace, fontSize = 8.sp, modifier = Modifier.testTag("v3_export_output")) }
            }
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "V3 Import / Export",
        subtitle = "Import and export delegate to the native ChartTemplate JSON format and Template OS import/migration. Duplicate IDs are rejected; existing templates are never overwritten.",) {
        Column(Modifier.fillMaxWidth().testTag("v3_import_export"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicTextField(
                value = importJson,
                onValueChange = { importJson = it },
                textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.textPrimary, fontSize = 9.sp),
                modifier = Modifier.fillMaxWidth().padding(4.dp).testTag("v3_import_input"),
            )
            QuantActionRow {
                QuantActionButton("Import JSON", "v3_import", runAction) { controller.importV3Template(importJson) }
                QuantActionButton("Clear import box", "v3_import_clear", runAction) { importJson = "" }
            }
            FotEmptyState(null, "Paste exported native ChartTemplate JSON above. Import creates a migrated user template only when the native validator accepts it.", compact = true)
        }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "V3 Explainable Resolver",
        subtitle = "Evidence-first fit: missing or small OOS evidence stays UNKNOWN. Fit score is not probability of profit. Nothing is auto-applied.",) {
        Column(Modifier.fillMaxWidth().testTag("v3_resolver_panel"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (resolution == null) {
                FotEmptyState(null, "Not resolved yet. Tap 'Resolve (explainable)' to evaluate the current chart context.", compact = true)
            } else {
                Column(Modifier.fillMaxWidth().testTag("v3_resolution"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FotKeyValueRow("Recommended", resolution.recommendedTemplateId ?: "UNKNOWN — insufficient evidence")
                    FotKeyValueRow("Counts", "compatible=${resolution.compatibleIds.size} · incompatible=${resolution.incompatibleIds.size} · unknown=${resolution.unknownIds.size}")
                    FotKeyValueRow("Confirmation / auto-apply", "explicitConfirmationRequired=${resolution.explicitConfirmationRequired} · autoApplied=${resolution.autoApplied}")
                    FotBulletList(resolution.contextSummary)
                    Text(resolution.note, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                    resolution.recommendations.take(6).forEachIndexed { index, rec ->
                        val score = rec.suitabilityScore?.let { fmt(it, 3) } ?: "N/A"
                        val statusTone = when (rec.fitStatus) {
                            TemplateFitStatus.COMPATIBLE -> colors.positive
                            TemplateFitStatus.INCOMPATIBLE -> colors.negative
                            TemplateFitStatus.UNKNOWN -> colors.warning
                        }
                        Column(Modifier.fillMaxWidth().testTag("v3_res_${rec.templateId}"), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("#${index + 1} ${rec.templateId} · ${rec.fitStatus.name} · score=$score", color = statusTone, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            Text(rec.reasons.take(2).joinToString(" "), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
                            if (rec.missingDependencies.isNotEmpty()) Text("missing dependencies: ${rec.missingDependencies.joinToString()}", color = colors.negative, fontSize = 9.sp)
                            rec.dataLimitations.take(2).forEach { l -> Text("data limitation: $l", color = colors.warning, fontSize = 9.sp) }
                            rec.confidenceLimitations.take(2).forEach { l -> Text("confidence limitation: $l", color = colors.warning, fontSize = 9.sp) }
                            rec.parameterRecommendations.take(2).forEach { p ->
                                Text("param ${p.key}: ${fmt(p.currentValue, 2)} → ${fmt(p.recommendedValue, 2)} [${fmt(p.min, 2)}..${fmt(p.max, 2)}]${if (p.bounded) " bounded" else ""} — ${p.reason}", color = colors.textSecondary, fontSize = 9.sp)
                            }
                        }
                    }
                    FotEmptyState(null, "Showing top ${minOf(6, resolution.recommendations.size)} of ${resolution.recommendations.size} evaluation(s). Score label: ${resolution.recommendations.firstOrNull()?.scoreLabel ?: "fit suitability only; not probability of profit."}", compact = true)
                }
            }
        }
    }

    if (report != null) {
        FotPanelSection( style = FotPanelStyle.CARD,
            title = "V3 Research & Backtest",
            subtitle = "Runs on existing InstitutionalBacktester/SharedExecutionEngine kernels. Manifest, Monte Carlo and sensitivity stay synthetic-aware and never auto-promote.",) {
            Column(Modifier.fillMaxWidth().testTag("v3_research_report"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FotKeyValueRow("Verdict", report.verdict.name)
                FotKeyValueRow("Experiment / template", "${report.manifest.experimentId} · ${report.manifest.templateId}")
                FotKeyValueRow("Synthetic / point-in-time / look-ahead guard", "${report.manifest.isSynthetic} · ${report.manifest.pointInTime} · ${report.manifest.lookAheadGuard}")
                FotKeyValueRow("Data fingerprint", report.manifest.dataFingerprint.take(24))
                FotKeyValueRow("Config hash", report.manifest.configHash.take(24))
                FotKeyValueRow("Auto promotion", report.autoPromotionApplied.toString())
                FotKeyValueRow("Monte Carlo", "${report.monteCarlo.verdict.name} · median=${fmt(report.monteCarlo.medianFinalReturnPct, 3)}% · note=${report.monteCarlo.note.take(140)}")
                FotKeyValueRow("Sensitivity grid", report.sensitivity.joinToString { p -> "${p.valueAreaPct}: trades=${p.tradeCount}, return=${fmt(p.netReturnPct, 3)}%" }.ifBlank { "none" })
                FotKeyValueRow("Regime segments", report.regimeSegments.joinToString { s -> "${s.label}: trades=${s.tradeCount}, win=${fmt(s.winRatePct, 1)}%" }.ifBlank { "none" })
                FotKeyValueRow("Session segments", report.sessionSegments.joinToString { s -> "${s.label}: trades=${s.tradeCount}, win=${fmt(s.winRatePct, 1)}%" }.ifBlank { "none" })
                FotBulletList(report.verdictReasons.take(4))
                Text(report.note, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, fontSize = 9.sp)
            }
        }
    }
}
