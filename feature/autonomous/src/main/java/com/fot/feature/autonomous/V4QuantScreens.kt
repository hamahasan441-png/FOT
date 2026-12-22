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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.v3.LayerState
import com.fot.core.p23.v4.CycleDecision
import com.fot.core.p23.v4.GateStatus
import com.fot.core.p23.v4.SpecialistStatus
import com.fot.core.p23.v4.StrategyLifecycleMapping

internal fun v4RiskTone(state: RiskState): FotTone = when (state) {
    RiskState.PASS -> FotTone.BULL
    RiskState.WARNING -> FotTone.WARNING
    RiskState.BLOCKED -> FotTone.DANGER
    RiskState.UNKNOWN -> FotTone.UNKNOWN
}

private fun v4DecisionTone(decision: CycleDecision): FotTone = when (decision) {
    CycleDecision.ENTER_PAPER -> FotTone.INFO
    CycleDecision.RESEARCH_REQUIRED -> FotTone.PRIMARY
    CycleDecision.WAIT -> FotTone.WARNING
    CycleDecision.REJECT, CycleDecision.ABSTAIN -> FotTone.DANGER
    CycleDecision.HOLD, CycleDecision.EXIT_PAPER, CycleDecision.CANCEL_PAPER_REQUEST -> FotTone.NEUTRAL
}

private fun v4LayerTone(state: LayerState): FotTone = when (state) {
    LayerState.IMPLEMENTED -> FotTone.BULL
    LayerState.NOT_CONFIGURED -> FotTone.WARNING
    LayerState.DEGRADED -> FotTone.WARNING
    LayerState.UNAVAILABLE -> FotTone.DANGER
    LayerState.BLOCKED -> FotTone.DANGER
    else -> FotTone.NEUTRAL
}

private fun v4GateTone(status: GateStatus): FotTone = when (status) {
    GateStatus.PASS -> FotTone.BULL
    GateStatus.FAIL -> FotTone.DANGER
    GateStatus.BLOCKED -> FotTone.DANGER
    GateStatus.MISSING -> FotTone.WARNING
}

private fun v4SpecialistTone(status: SpecialistStatus): FotTone = when (status) {
    SpecialistStatus.COMPLETED -> FotTone.BULL
    SpecialistStatus.FAILED, SpecialistStatus.TIMEOUT -> FotTone.DANGER
    SpecialistStatus.RUNNING -> FotTone.INFO
    SpecialistStatus.SKIPPED, SpecialistStatus.NOT_RUN -> FotTone.NEUTRAL
}

@Composable
internal fun V4FilterRow(options: List<String>, selected: String, tagPrefix: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            FotFilterChip(
                text = option,
                selected = selected == option,
                onClick = { onSelect(option) },
                testTag = "${tagPrefix}_$option",
            )
        }
    }
}

/** The Master AI cycle and its bounded loop. All views of this file read real records; nothing here can place an order. */
@Composable
internal fun V4IntelligenceSections(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val report = controller.latestV4Report
    val loop = controller.latestV4LoopReport

    Column(modifier = Modifier.fillMaxWidth().testTag("v4_intelligence_root"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        // ---------------------------------------------------------------- Agent Command Center
        FotPanelSection( style = FotPanelStyle.CARD,
            title = "V4 Agent Command Center",
            subtitle = "Institutional autonomous quant intelligence layered over the existing Master Trader, tool registry, memory, Risk Engine and V3 trace. Research/backtest/WFO/OOS/replay/paper only — real-money execution is PROHIBITED. No automatic promotion; no production strategy replacement.",) {
            QuantActionRow {
                QuantActionButton("Run V4 intelligence cycle", "v4_run_cycle", runAction, FotButtonVariant.PRIMARY) { controller.runV4Cycle() }
                QuantActionButton("Run bounded research loop", "v4_run_research_loop", runAction) { controller.runV4BoundedResearchLoop() }
            }
            FotKeyValueRow("Paper account context", if (controller.paperEngine != null) "Active simulated paper session (${controller.paperEngine?.summary()?.symbol}) available to V4 risk bridge; exact Risk PASS still required." else "No active simulated paper session -> V4 dynamic risk account context missing -> UNKNOWN (fail-closed).")
            Column(Modifier.fillMaxWidth().padding(top = 3.dp).testTag("v4_command_center")) {
                if (report == null) {
                    FotEmptyState(null, "No V4 cycle yet. Run the V4 intelligence cycle to execute observation, validation, 9 specialists, independent critic, deterministic Risk Engine, experiment, Run Card, memory and 20-layer trace.", compact = true)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Cycle ${report.cycleId}", color = colors.accent, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        FotBadge(report.decision.name, v4DecisionTone(report.decision), modifier = Modifier.testTag("v4_decision_badge"))
                    }
                    FotKeyValueRow("Status / final state", "${report.status} · ${report.finalCycleState.name} · synthetic=${report.isSynthetic} · realMoneyExecution=${report.realMoneyExecution}")
                    FotKeyValueRow("Symbol / timeframe / regime", "${report.symbol} ${report.timeframe} · ${report.regime?.primary?.name ?: "UNKNOWN"} · session=${report.marketSession}")
                    FotKeyValueRow("Data source / quality", "${report.dataQuality.name} · ${report.dataSource.take(120)}")
                    FotKeyValueRow("Decision reason", report.decisionReason)
                    FotKeyValueRow("Risk Engine (final authority)", "${report.riskAudit.finalState.name} · allowsSimulatedEntry=${report.riskAudit.allowsSimulatedEntry} · missing=${report.riskAudit.missingInputs.joinToString().ifBlank { "none" }} · context=${report.riskAudit.contextSource}")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Risk state", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.weight(1f))
                        FotBadge(report.riskAudit.finalState.name, v4RiskTone(report.riskAudit.finalState), modifier = Modifier.testTag("v4_risk_state"))
                    }
                    FotKeyValueRow("Risk precedence", "BLOCKED > UNKNOWN > WARNING > PASS · verifyPrecedence=${report.riskAudit.verifyPrecedence()} · dynamicPaperAccount=${report.riskAudit.dynamicContextUsed}")
                    FotKeyValueRow("Independent critic", "${report.criticReport?.verdict?.name ?: "n/a"} · deterministic=${report.criticReport?.independentDeterministic} · usedExternalModel=${report.criticReport?.usedExternalModel} · productionApprovalGranted=${report.criticReport?.productionApprovalGranted}")
                    report.criticReport?.let { c ->
                        FotBulletList(c.missingEvidence.ifEmpty { c.counterEvidence }.take(4), color = colors.warning)
                    }
                    FotKeyValueRow("Simulated paper entry", "requested=${report.simulatedPaperEntryRequested} · outcome=${report.paperEntryToolOutcome ?: "none"}")
                    FotKeyValueRow("Run Card", "${report.runCard.status} · stored=${report.runCardStored} · ${report.runCardReference}")
                    FotKeyValueRow("Memory", "${report.memoryOutcome} · references=${report.memoryReferences.size}")

                    Text("Separate confidence dimensions — no combined score, no calibrated probability", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                    Column(Modifier.fillMaxWidth().testTag("v4_confidence_dimensions")) {
                        FotKeyValueRow("Data quality", fmt(report.confidence.dataQuality))
                        FotKeyValueRow("Regime", fmt(report.confidence.regime))
                        FotKeyValueRow("Pattern detection", fmt(report.confidence.patternDetection))
                        FotKeyValueRow("Setup quality", fmt(report.confidence.setupQuality))
                        FotKeyValueRow("Research evidence strength", report.confidence.researchEvidenceStrength)
                        FotKeyValueRow("Model confidence", report.confidence.modelConfidence?.toString() ?: "null — external AI NOT CONFIGURED / not used")
                        FotKeyValueRow("Estimated probability", report.confidence.estimatedProbability?.toString() ?: "null — ${report.confidence.estimatedProbabilityNote}")
                        FotKeyValueRow("Risk status / data state", "${report.confidence.riskStatus.name} / ${report.confidence.dataQualityState.name}")
                        FotKeyValueRow("Combined score", report.confidence.combinedScore?.toString() ?: "null (dimensions kept separate)")
                    }
                    FotKeyValueRow("Auto-promotion / real money", "autoPromotionApplied=${report.autoPromotionApplied} · realMoneyExecution=${report.realMoneyExecution}")
                    report.conflictResolution.let { conflict ->
                        Text("Conflict resolution: ${conflict.resolution} (${conflict.conflictCause})", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
                        Text(conflict.rationale, style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    }
                    if (report.warnings.isNotEmpty()) {
                        Text("Warnings / uncertainty", color = colors.warning, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                        FotBulletList((report.warnings + report.uncertainty).distinct().take(8), color = colors.warning)
                    }
                }
            }
            if (loop != null) {
                Column(Modifier.fillMaxWidth().padding(top = 4.dp).testTag("v4_loop_summary")) {
                    Text("Bounded autonomous research loop", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                    FotKeyValueRow("Loop id / stop reason", "${loop.loopId} · ${loop.stopReason}")
                    FotKeyValueRow("Cycles / experiments / duplicates", "${loop.cyclesExecuted}/${loop.budgets.maxCycles} · ${loop.experimentsExecuted}/${loop.budgets.maxExperiments} · ${loop.duplicateSkipped}")
                    FotKeyValueRow("Bounds", "maxRuntimeMs=${loop.budgets.maxRuntimeMs} · cancelled=${loop.cancelled} · timedOut=${loop.timedOut} · autoPromotionApplied=${loop.autoPromotionApplied}")
                    loop.outcomes.take(6).forEach { o ->
                        Text("${o.hypothesisId}: ${o.action} · verdict=${o.verdict ?: "n/a"} · critic=${o.criticVerdict ?: "n/a"} · risk=${o.riskState ?: "n/a"} · ${o.memoryReference ?: "no memory"}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                        o.error?.let { err -> Text(err, style = FotTheme.tokens.type.caption, color = colors.negative) }
                    }
                    if (loop.followUpQuestions.isNotEmpty()) {
                        Text("Follow-up questions (recorded, not auto-executed)", color = colors.textSecondary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                        FotBulletList(loop.followUpQuestions, color = colors.textSecondary)
                    }
                    FotBulletList(loop.limitations, color = colors.textMuted)
                }
            }
        }
    }
}

/** What the specialists did in the last cycle: timeline, trace, reports, and the profile comparison they used. */
@Composable
internal fun V4SpecialistSections(controller: AutonomousController) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val report = controller.latestV4Report

    Column(modifier = Modifier.fillMaxWidth().testTag("v4_specialist_root"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        // ---------------------------------------------------------------- Activity Timeline
        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Activity Timeline",
            subtitle = "Filtered deterministic timeline of cycle states, tool audit calls, critic, Risk Engine, decision and memory. Missing entries stay absent; nothing is fabricated.",) {
            Column(Modifier.fillMaxWidth().testTag("v4_timeline")) {
                V4FilterRow(listOf("ALL", "STATE", "SPECIALIST", "TOOL", "HYPOTHESIS", "EXPERIMENT", "BACKTEST", "WFO", "CRITIC", "RISK", "DECISION", "MEMORY"), controller.v4TimelineFilter, "v4_timeline_filter") { controller.updateV4TimelineFilter(it) }
                val events = report?.timeline?.filter { controller.v4TimelineFilter == "ALL" || it.kind == controller.v4TimelineFilter }.orEmpty()
                if (report == null) {
                    FotEmptyState(null, "No timeline yet. Run the V4 cycle.", compact = true)
                } else if (events.isEmpty()) {
                    FotEmptyState(null, "No timeline events for filter ${controller.v4TimelineFilter}.", compact = true)
                } else {
                    FotKeyValueRow("Filtered / total", "${events.size} / ${report.timeline.size}")
                    events.take(80).forEachIndexed { index, event ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("v4_timeline_event_$index")) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FotBadge(event.kind, when (event.kind) {
                                    "RISK" -> FotTone.WARNING
                                    "DECISION" -> FotTone.PRIMARY
                                    "CRITIC" -> FotTone.INFO
                                    "MEMORY" -> FotTone.NEUTRAL
                                    else -> FotTone.NEUTRAL
                                })
                                Spacer(Modifier.height(2.dp))
                                Text("  ${event.title}", style = FotTheme.tokens.type.caption, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                            }
                            Text(event.detail, style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                            event.state?.let { Text("state=$it · at=${event.atMs}", style = FotTheme.tokens.type.caption, color = colors.textMuted) }
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------------- Trace Explorer
        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Trace Explorer",
            subtitle = "V3 20-layer trace extended with V4 links: run card, risk audit, tools, memory, durations, warnings, skipped layers, invalidation. Engine versions and evidence references are explicit.",) {
            Column(Modifier.fillMaxWidth().testTag("v4_trace_explorer")) {
                V4FilterRow(listOf("ALL", "IMPLEMENTED", "NOT_TESTED", "NOT_CONFIGURED", "DEGRADED", "UNAVAILABLE", "BLOCKED"), controller.v4TraceFilter, "v4_trace_filter") { controller.updateV4TraceFilter(it) }
                if (report == null) {
                    FotEmptyState(null, "No trace yet. Run the V4 cycle to build the 20-layer trace.", compact = true)
                } else {
                    val trace = report.trace
                    FotKeyValueRow("Trace id / engine", "${trace.traceId} · ${trace.engineVersion}")
                    FotKeyValueRow("Layers covered", "${trace.layers.count { it.state != LayerState.NOT_TESTED }}/${trace.layers.size} · allLayersCovered=${trace.allLayersCovered} · filter=${controller.v4TraceFilter}")
                    FotKeyValueRow("Links", "runCard=${trace.runCardReference} · riskAudit=${trace.riskEvaluationRef} · tools=${trace.toolAuditRefs.size} · memory=${trace.memoryReferences.size}")
                    FotKeyValueRow("Confidence semantics", "Uncalibrated diagnostics; not probability of profit. Risk state is separate and authoritative.")
                    if (trace.warnings.isNotEmpty()) FotBulletList(trace.warnings.take(5), color = colors.warning)
                    val layers = trace.layers.filter { controller.v4TraceFilter == "ALL" || it.state.name == controller.v4TraceFilter }
                    if (layers.isEmpty()) {
                        FotEmptyState(null, "No trace layers with state ${controller.v4TraceFilter}.", compact = true)
                    } else {
                        layers.forEach { layer ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("v4_trace_layer_${layer.layer.number}")) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${layer.layerId}. ${layer.layerName}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    FotBadge(layer.state.name, v4LayerTone(layer.state))
                                }
                                Text(layer.detail, style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                                Text("engine=${layer.engineVersion ?: "n/a"} · timestamp=${layer.timestampMs ?: "n/a"} · durationMs=${layer.durationMs ?: "n/a"} · quality=${layer.quality}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                Text("inputs=${layer.inputReferences.joinToString().ifBlank { "none" }}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                Text("outputs=${layer.outputReferences.joinToString().ifBlank { "none" }}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                if (layer.evidenceRefs.isNotEmpty()) Text("evidence=${layer.evidenceRefs.joinToString()}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                if (layer.warnings.isNotEmpty()) FotBulletList(layer.warnings.take(3), color = colors.warning)
                                if (layer.invalidation.isNotEmpty()) Text("invalidation=${layer.invalidation.joinToString(" | ")}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                if (layer.errorDetails.isNotEmpty()) FotBulletList(layer.errorDetails.take(2), color = colors.negative)
                            }
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------------- Specialist Workspace
        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Specialist Workspace",
            subtitle = "Nine bounded specialists with declared permissions, allowlisted tools, timeout, resource limits and audit requirements. Idle/skipped specialists are never shown as thinking. The independent critic is deterministic and never approves production.",) {
            Column(Modifier.fillMaxWidth().testTag("v4_specialist_workspace")) {
                V4FilterRow(listOf("ALL", "COMPLETED", "SKIPPED", "FAILED", "NOT_RUN"), controller.v4SpecialistFilter, "v4_specialist_filter") { controller.updateV4SpecialistFilter(it) }
                if (report == null) {
                    FotEmptyState(null, "No specialist reports yet. Run the V4 cycle.", compact = true)
                } else {
                    val reports = report.specialistReports.filter { controller.v4SpecialistFilter == "ALL" || it.status.name == controller.v4SpecialistFilter }
                    if (reports.isEmpty()) {
                        FotEmptyState(null, "No specialist is in state ${controller.v4SpecialistFilter}.", compact = true)
                    } else {
                        reports.forEach { specialist ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("v4_specialist_card_${specialist.specialistId}")) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${specialist.title} (${specialist.specialistId})", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    FotBadge(if (specialist.isIdle) "${specialist.status.name} · IDLE" else specialist.status.name, v4SpecialistTone(specialist.status))
                                }
                                Text("Mission: ${specialist.mission}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                                Text("Task: ${specialist.currentTask ?: "none"} · timeoutMs=${specialist.timeoutMs} · resourceLimits=${specialist.resourceLimits}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                Text("Permissions=${specialist.toolPermissions.joinToString().ifBlank { "none" }} · tools=${specialist.toolNames.joinToString().ifBlank { "none" }}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                AgentSkills.byId(specialist.specialistId)?.let { skill ->
                                    Text("Contract in: ${skill.inputContract.take(110)} | out: ${skill.outputContract.take(110)}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                    Text("Failure: ${skill.failureBehavior.take(80)} | audit: ${skill.auditRequirements.take(80)} | evidence required: ${skill.requiredEvidence.joinToString().take(100)}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                }
                                specialist.output?.let { output ->
                                    Text("Output: ${output.summary}", style = FotTheme.tokens.type.caption, color = colors.textPrimary)
                                    Text("Verdict=${output.verdict ?: "n/a"} · uncalibrated diagnostic; not probability", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                    if (output.metrics.isNotEmpty()) Text("Metrics: ${output.metrics.entries.joinToString { "${it.key}=${it.value}" }.take(220)}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                    if (output.warnings.isNotEmpty()) FotBulletList(output.warnings.take(3), color = colors.warning)
                                }
                                Text("Inputs=${specialist.inputReferences.joinToString().take(160).ifBlank { "none" }} · outputs=${specialist.outputReferences.joinToString().take(120).ifBlank { "none" }}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                Text("Evidence=${specialist.evidenceRefs.joinToString().ifBlank { "none" }} · audit=${specialist.toolAuditIds.joinToString().ifBlank { "none" }}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                Text("Started=${specialist.startedAtMs} · completed=${specialist.completedAtMs ?: "n/a"} · durationMs=${specialist.durationMs ?: "n/a"}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                if (specialist.errorState != null) Text("Error state: ${specialist.errorState}", style = FotTheme.tokens.type.caption, color = colors.negative)
                                if (specialist.notes.isNotEmpty()) Text("Notes: ${specialist.notes.joinToString(" | ").take(220)}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                            }
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------------- Profile A/B Comparison
        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Profile A/B Comparison",
            subtitle = "Existing Profile A (active/developing) and Profile B (adaptive composite) engines via V3 ProfileABIntelligence. Provenance and approximation notes are shown; synthetic OHLCV profiles are never presented as real order-flow. Uncalibrated diagnostics, not probability.",) {
            Column(Modifier.fillMaxWidth().testTag("v4_profile_comparison")) {
                if (report == null) {
                    FotEmptyState(null, "No Profile A/B snapshot yet. Run the V4 cycle.", compact = true)
                } else {
                    val snap = report.profileSnapshot
                    val market = report.marketContext
                    val flow = report.orderFlowSnapshot
                    FotKeyValueRow("Step / asOf", snap?.let { "step=${it.stepIndex} · asOf=${it.asOfMs} · dataQuality=${it.dataQuality} · stream=${it.streamState}" } ?: "Profile snapshot unavailable (data-quality abstain or replay unavailable)")
                    FotKeyValueRow("Comparison status", market?.let { "V4=${it.profileComparisonStatus.name} · ProfileAB=${snap?.comparison?.status ?: "n/a"}" } ?: "not evaluated")
                    FotKeyValueRow("Confluence (uncalibrated diagnostic)", "score=${fmt(flow?.profileConfluenceScore ?: snap?.comparison?.confluenceScore, 3)} · divergencePct=${fmt(flow?.profileDivergencePct)} · valueAreaOverlapPct=${fmt(flow?.profileValueAreaOverlapPct)}")
                    FotKeyValueRow("Selected window", snap?.comparison?.selectedWindowId ?: "n/a")
                    Text("Profile A — ${market?.profileASummary?.take(120) ?: "active/developing"}".take(180), color = colors.accent, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                    val profileA = snap?.profileA
                    val profileB = snap?.profileB
                    if (profileA != null) {
                        val p = profileA
                        FotKeyValueRow("Profile A levels", "window=${p.windowLabel} · POC=${p.poc} · VAH=${p.vah} · VAL=${p.valLevel} · HVN=${p.hvn.size} · LVN=${p.lvn.size} · volume=${p.totalVolume} · approx=${p.approximation}")
                        FotKeyValueRow("Profile A metadata", "mode=${p.mode} · valueAreaPct=${fmt(p.valueAreaPct)} · developing=${p.developing} · stability=${fmt(p.stabilityScore, 3)} (uncalibrated)")
                        if (!p.approximationNote.isNullOrBlank()) Text("Approximation note: ${p.approximationNote}", style = FotTheme.tokens.type.caption, color = colors.warning)
                    } else {
                        FotEmptyState(null, "Profile A unavailable at this step.", compact = true)
                    }
                    Text("Profile B — ${market?.profileBSummary?.take(120) ?: "adaptive composite"}".take(180), color = colors.accent, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                    if (profileB != null) {
                        val p = profileB
                        FotKeyValueRow("Profile B levels", "window=${p.windowLabel} · POC=${p.poc} · VAH=${p.vah} · VAL=${p.valLevel} · HVN=${p.hvn.size} · LVN=${p.lvn.size} · volume=${p.totalVolume} · approx=${p.approximation}")
                        FotKeyValueRow("Profile B metadata", "mode=${p.mode} · valueAreaPct=${fmt(p.valueAreaPct)} · developing=${p.developing} · stability=${fmt(p.stabilityScore, 3)} (uncalibrated)")
                        if (!p.approximationNote.isNullOrBlank()) Text("Approximation note: ${p.approximationNote}", style = FotTheme.tokens.type.caption, color = colors.warning)
                    } else {
                        FotEmptyState(null, "Profile B unavailable at this step.", compact = true)
                    }
                    FotKeyValueRow("Levels count", "A=${snap?.levelsA?.size ?: 0} · B=${snap?.levelsB?.size ?: 0}")
                    (snap?.levelsA.orEmpty().take(3) + snap?.levelsB.orEmpty().take(2)).forEach { level ->
                        Text("${level.profileTag} · ${level.label} · ${level.kind} @ ${level.price} · quality=${level.quality} · confidence=${fmt(level.confidence, 2)} (not probability) · invalidate: ${level.invalidationRule.take(80)}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                    }
                    if (!snap?.comparison?.divergenceNotes.isNullOrEmpty()) FotBulletList(snap.comparison.divergenceNotes.take(4), color = colors.textSecondary)
                    if (!snap?.warnings.isNullOrEmpty()) FotBulletList(snap.warnings.take(4), color = colors.warning)
                    FotKeyValueRow("Order-flow provenance", flow?.let { "footprint=${it.footprintProvenance.name} · bigTrade=${it.bigTradeProvenance.name} · orderFlow=${it.orderFlowProvenance.name} · orderBook=${it.orderBookProvenance.name} · classification=${it.orderFlowClassification}" } ?: "unavailable")
                    flow?.let { f ->
                        if (f.warnings.isNotEmpty()) FotBulletList(f.warnings.take(4), color = colors.warning)
                        if (f.notes.isNotEmpty()) FotBulletList(f.notes.take(3), color = colors.textMuted)
                        FotKeyValueRow("Order-flow summaries", "footprint=${f.footprintSummary.take(100)} | bigTrade=${f.bigTradeSummary.take(80)}")
                    }
                }
            }
        }
    }
}

/** Versions, promotion gates and the bounded optimizer. */
@Composable
internal fun V4StrategyEvolutionSection(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val report = controller.latestV4Report
    val optimizer = controller.latestV4OptimizerReport

    Column(modifier = Modifier.fillMaxWidth().testTag("v4_evolution_root"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        // ---------------------------------------------------------------- Strategy Evolution Studio
        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Strategy Evolution Studio",
            subtitle = "12 explicit promotion gates, sequential evidence lifecycle, bounded optimizer over approved valueAreaPct only, immutable draft candidates. No automatic promotion or production replacement; human approval is mandatory.",) {
            Column(Modifier.fillMaxWidth().testTag("v4_strategy_evolution")) {
                QuantActionRow {
                    QuantActionButton("Run bounded optimizer (valueAreaPct only)", "v4_run_bounded_optimizer", runAction) { controller.runV4BoundedOptimizer() }
                    QuantActionButton("Create immutable draft candidate", "v4_create_optimizer_draft", runAction) { controller.createV4OptimizerDraft() }
                }
                FotKeyValueRow("Optimizer status", optimizer?.let { "last run: ${it.status} · evaluated=${it.evaluatedCandidates}/${it.totalGridCandidates} · sampled=${it.sampledGridCandidates} · autoPromotionApplied=${it.autoPromotionApplied}" } ?: "not run in this session")
                if (optimizer != null) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("v4_bounded_optimizer_report")) {
                        FotKeyValueRow("Note", optimizer.note)
                        FotKeyValueRow("Budget flags", "budgetExhausted=${optimizer.budgetExhausted} · cancelled=${optimizer.cancelled} · timedOut=${optimizer.timedOut} · barsTruncated=${optimizer.barsTruncated} · seed=${optimizer.seed}")
                        FotKeyValueRow("Approved keys / sampled", "${optimizer.approvedParameterKeys.joinToString()} · total=${optimizer.totalGridCandidates} · sampled=${optimizer.sampledGridCandidates}")
                        optimizer.bestCandidate?.let { best ->
                            FotKeyValueRow("Best candidate (not promoted)", "valueAreaPct=${fmt(best.parameterValue)} · status=${best.status} · trades=${best.tradeCount ?: "n/a"} · expectancyR=${fmt(best.expectancyR, 3)} · maxDD%=${fmt(best.maxDrawdownPct)}")
                        } ?: FotEmptyState(null, "No valid best candidate from bounded optimizer.", compact = true)
                        optimizer.candidates.forEach { c ->
                            Text("valueAreaPct=${fmt(c.parameterValue)} · ${c.status} · trades=${c.tradeCount ?: "n/a"} · netReturn%=${fmt(c.netReturnPct)} · expectancyR=${fmt(c.expectancyR, 3)} · maxDD%=${fmt(c.maxDrawdownPct)} · PF=${fmt(c.profitFactor)} · objective=${fmt(c.objectiveValue, 3)}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                            c.error?.let { Text(it, style = FotTheme.tokens.type.caption, color = colors.negative) }
                        }
                        Text(optimizer.note, style = FotTheme.tokens.type.caption, color = colors.textMuted)
                        FotBulletList(optimizer.errors, color = colors.negative)
                    }
                } else {
                    FotEmptyState(null, "No bounded optimizer report yet. Optimization accepts approved valueAreaPct only and creates no version until you explicitly request an immutable draft candidate.", compact = true)
                }

                if (report == null) {
                    FotEmptyState(null, "Run the V4 cycle to evaluate the 12 promotion gates from actual cycle evidence.", compact = true)
                } else {
                    report.promotionGateReport?.let { gateReport ->
                        Column(Modifier.fillMaxWidth().padding(top = 4.dp).testTag("v4_promotion_gates")) {
                            FotKeyValueRow("Lifecycle", "current=${gateReport.currentLifecycle.name} · evidenceSupported=${gateReport.evidenceSupportedLifecycle.name} (states cannot be skipped)")
                            FotKeyValueRow("Gates / eligibility", "${gateReport.passedCount}/${gateReport.gates.size} PASS · eligibleForHumanReview=${gateReport.eligibleForHumanReview} · autoPromotionApplied=${gateReport.autoPromotionApplied}")
                            FotKeyValueRow("Production approval", "NOT GRANTED by cycle; explicit human approval required. Critic acceptance is never production approval.")
                            gateReport.gates.forEach { gate ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("v4_gate_${gate.gate.name}"), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(gate.gate.label, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                                        Text(gate.detail, style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                                        Text("evidence=${gate.evidence}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                                    }
                                    FotBadge(gate.status.name, v4GateTone(gate.status))
                                }
                            }
                            Text(gateReport.note, style = FotTheme.tokens.type.caption, color = colors.textMuted)
                        }
                    }
                    FotKeyValueRow("Backtest results", report.backtest?.let { b ->
                        "status=${b.status} · trades=${b.metrics?.tradeCount ?: "n/a"} · netReturn%=${fmt(b.metrics?.netReturnPct)} · maxDD%=${fmt(b.metrics?.maxDrawdownPct)} · lookAheadGuard=${b.lookAheadGuard} · synthetic=${b.dataIsSynthetic}"
                    } ?: "Backtest audit unavailable; no fabricated values.")
                    FotKeyValueRow("WFO / OOS results", "WFO gate=${report.promotionGateReport?.gate(com.fot.core.p23.v4.V4PromotionGate.WALK_FORWARD)?.status?.name ?: "n/a"} · OOS gate=${report.promotionGateReport?.gate(com.fot.core.p23.v4.V4PromotionGate.OUT_OF_SAMPLE)?.status?.name ?: "n/a"} · ${report.experimentSummary.take(170)}")
                    FotKeyValueRow("Robustness / critic", "critic=${report.criticReport?.verdict?.name ?: "n/a"} · MonteCarlo gate=${report.promotionGateReport?.gate(com.fot.core.p23.v4.V4PromotionGate.MONTE_CARLO)?.status?.name ?: "n/a"} · Sensitivity gate=${report.promotionGateReport?.gate(com.fot.core.p23.v4.V4PromotionGate.SENSITIVITY)?.status?.name ?: "n/a"} · simulated robustness statistics, not future probabilities")
                    FotKeyValueRow("Experiment spec", report.experimentSpec?.let { spec ->
                        "id=${spec.experimentId} · valid=${report.experimentSpecValidation?.valid} · seed=${spec.randomSeed} · MC trials=${spec.monteCarloTrials} · grid=${spec.sensitivityGrid.joinToString()} · costs=${spec.costModel.source.ifBlank { "n/a" }}"
                    } ?: "not created")
                    report.experimentMetrics?.let { m ->
                        FotKeyValueRow("Experiment metrics (null = missing)", "trades=${m.tradeCount ?: "null"} · expectancyR=${fmt(m.expectancyR, 3)} · PF=${fmt(m.profitFactor)} · maxDD%=${fmt(m.maxDrawdownPct)} · netReturn%=${fmt(m.netReturnPct)} · winRate%=${fmt(m.winRatePct)}")
                    }
                    FotKeyValueRow("Experiment verdict", "${report.experimentVerdict ?: "NOT_RUN"} · ${report.experimentSummary.take(180)}")
                    if (report.experimentErrors.isNotEmpty()) FotBulletList(report.experimentErrors, color = colors.warning)
                    val versions = controller.versionStore.all().takeLast(8).reversed()
                    Text("Immutable strategy versions (${controller.versionStore.all().size}) — parent/child, hashes and parameter differences", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                    if (versions.isEmpty()) {
                        FotEmptyState(null, "No strategy versions yet. Optimizer/cycle never creates or promotes versions silently; an explicit immutable draft request or Strategy Lab flow is required.", compact = true)
                    } else {
                        versions.forEach { v ->
                            val paramDiff = (v.parametersNew.keys + v.parametersPrevious.keys).distinct().filter { v.parametersNew[it] != v.parametersPrevious[it] }.joinToString { key -> "$key: ${v.parametersPrevious[key] ?: "none"} -> ${v.parametersNew[key] ?: "none"}" }
                            Text("${v.versionId} · state=${v.state.name} · lifecycle=${StrategyLifecycleMapping.fromNative(v).name} · parent=${v.parentVersionId ?: "none"} · paramHash=${v.parameterHash.take(10)} · logicHash=${v.logicHash.take(10)} · archived=${v.archived}${v.archivedReason?.let { " ($it)" } ?: ""}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                            Text("change=${v.changeDescription.ifBlank { v.changeSummary.joinToString("; ").take(160) }} | parameterDiff=${paramDiff.ifBlank { "none recorded" }} | experiments=${v.experimentReferences.joinToString().ifBlank { "none" }}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                        }
                    }
                    if (report.hypotheses.isNotEmpty()) {
                        Text("Pre-registered V4 hypotheses", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                        report.hypotheses.forEach { candidate ->
                            val h = candidate.hypothesis
                            Text("${h.hypothesisId} · priority=${candidate.priority} (${candidate.priorityReason}) · novelty=${fmt(candidate.noveltyScore, 2)} · duplicate=${h.isDuplicate}${candidate.duplicateOf?.let { " of $it" } ?: ""}", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                            Text("${h.hypothesisStatement.take(200)} | Expected: ${h.expectedBehavior.take(140)} | Invalidate: ${h.invalidationLogic.take(120)}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                        }
                    }
                }
            }
        }
    }
}

/** Search over the stored research memory. */
@Composable
internal fun V4MemorySection(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val loop = controller.latestV4LoopReport

    Column(modifier = Modifier.fillMaxWidth().testTag("v4_memory_root"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        // ---------------------------------------------------------------- Memory Explorer
        FotPanelSection( style = FotPanelStyle.CARD,
            title = "Memory Explorer",
            subtitle = "Persisted research memory schema v1-compatible with V4 categories, filters, verification states and integrity audit. Missing/uncertain information is stored explicitly; scores are never probabilities.",) {
            Column(Modifier.fillMaxWidth().testTag("v4_memory_explorer")) {
                val allMemory = controller.p23Facade.researchMemory()
                fun memoryOptions(values: List<String>, selected: String): List<String> =
                    (listOf("ALL") + values.filter { it.isNotBlank() }.distinct().sorted().take(8) + listOfNotNull(selected.takeIf { it != "ALL" && it.isNotBlank() })).distinct()
                Text("Category filter", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                V4FilterRow(listOf("ALL") + ResearchMemoryCategory.entries.map { it.name }, controller.v4MemoryCategoryFilter, "v4_memory_filter") { controller.updateV4MemoryCategoryFilter(it) }
                Text("Strategy filter", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                V4FilterRow(memoryOptions(allMemory.map { it.strategyVersion }, controller.v4MemoryStrategyFilter), controller.v4MemoryStrategyFilter, "v4_memory_strategy_filter") { controller.updateV4MemoryStrategyFilter(it) }
                Text("Symbol filter", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                V4FilterRow(memoryOptions(allMemory.map { it.symbol }, controller.v4MemorySymbolFilter), controller.v4MemorySymbolFilter, "v4_memory_symbol_filter") { controller.updateV4MemorySymbolFilter(it) }
                Text("Timeframe filter", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                V4FilterRow(memoryOptions(allMemory.map { it.timeframe }, controller.v4MemoryTimeframeFilter), controller.v4MemoryTimeframeFilter, "v4_memory_timeframe_filter") { controller.updateV4MemoryTimeframeFilter(it) }
                Text("Regime filter", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                V4FilterRow(memoryOptions(allMemory.map { it.regime }, controller.v4MemoryRegimeFilter), controller.v4MemoryRegimeFilter, "v4_memory_regime_filter") { controller.updateV4MemoryRegimeFilter(it) }
                Text("Validation state filter", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                V4FilterRow(memoryOptions(allMemory.map { it.verificationState }, controller.v4MemoryVerificationFilter), controller.v4MemoryVerificationFilter, "v4_memory_verification_filter") { controller.updateV4MemoryVerificationFilter(it) }
                Text("Search memory (text filter)", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
                BasicTextField(
                    value = controller.v4MemoryTextFilter,
                    onValueChange = { controller.updateV4MemoryTextFilter(it.take(80)) },
                    textStyle = FotTheme.tokens.type.bodyDense.copy(color = colors.textPrimary),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("v4_memory_search_input"),
                )
                QuantActionRow {
                    QuantActionButton("Clear memory filters", "v4_memory_clear_filters", runAction) {
                        controller.updateV4MemoryTextFilter("")
                        controller.updateV4MemoryCategoryFilter("ALL")
                        controller.updateV4MemoryStrategyFilter("ALL")
                        controller.updateV4MemorySymbolFilter("ALL")
                        controller.updateV4MemoryTimeframeFilter("ALL")
                        controller.updateV4MemoryRegimeFilter("ALL")
                        controller.updateV4MemoryVerificationFilter("ALL")
                    }
                }
                val entries = controller.v4MemorySearchResult
                FotKeyValueRow("Stored / matching", "${allMemory.size} stored · ${entries.size} matching · category=${controller.v4MemoryCategoryFilter} · strategy=${controller.v4MemoryStrategyFilter} · symbol=${controller.v4MemorySymbolFilter} · tf=${controller.v4MemoryTimeframeFilter} · regime=${controller.v4MemoryRegimeFilter} · validation=${controller.v4MemoryVerificationFilter} · text='${controller.v4MemoryTextFilter}'")
                if (entries.isEmpty()) {
                    FotEmptyState(null, "No memory records match. Run a V4 cycle/loop or adjust category/text filters. (Memory is queried only from the persisted store; no synthetic counts.)", compact = true)
                } else {
                    entries.forEachIndexed { index, entry ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("v4_memory_entry_$index")) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${entry.category.name} · ${entry.tier?.let { "${it.name.take(2)} ${it.displayName}" } ?: "no tier"}${if (entry.isInvalidated) " · INVALIDATED" else ""} · ${entry.id}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                FotBadge(entry.verificationState.ifBlank { "UNVERIFIED_METADATA" }, if (entry.verificationState.contains("VERIFIED")) FotTone.BULL else FotTone.NEUTRAL)
                            }
                            Text(entry.statement, style = FotTheme.tokens.type.caption, color = colors.textPrimary)
                            Text("symbol=${entry.symbol.ifBlank { "n/a" }} · tf=${entry.timeframe.ifBlank { "n/a" }} · regime=${entry.regime.ifBlank { "n/a" }} · strategy=${entry.strategyVersion.ifBlank { "n/a" }} · quality=${entry.qualityState}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                            Text("dataset=${entry.datasetFingerprint.take(16).ifBlank { "n/a" }} · recorded=${entry.recordedAtMs} · verification=${entry.verificationState.ifBlank { "n/a" }}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                            Text("evidence=${entry.evidenceRefs.joinToString().take(180)} · runCards=${entry.runCardReferences.joinToString().take(120).ifBlank { "none" }}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                            if (entry.limitations.isNotEmpty()) Text("limitations=${entry.limitations.joinToString(" | ").take(200)}", style = FotTheme.tokens.type.caption, color = colors.warning)
                            if (entry.invalidationConditions.isNotEmpty()) Text("invalidation=${entry.invalidationConditions.joinToString(" | ").take(180)}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                            Text("uncertainty=${entry.uncertaintyNote} · ${entry.confidenceSemantics}", style = FotTheme.tokens.type.caption, color = colors.textMuted)
                        }
                    }
                }
            }
        }
    }
}
