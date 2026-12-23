package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotText
import com.fot.core.common.format.EnumLabels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotTone
import com.fot.core.p23.quant.InstitutionalWalkForwardReport
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.ScenarioOutlook
import com.fot.core.p23.quant.StrategyDecision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun MasterTraderPanel(controller: InstitutionalTerminalController, step: ReplayStepReport, autonomousController: AutonomousController?) {
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    val decision: StrategyDecision? = step.decision
    designDecision(decision)
    FotPanelSection("Master Trader institutional view", trailing = "HYPOTHESIS · EVIDENCE · RISK VETO") {
        FotNotice("Master Trader observes, analyses and proposes. The deterministic Risk Engine has final authority; AI is optional and never bypasses safeguards. No setup is mandatory.", tone = T.colors.info)
    }
    FotPanelSection("Current hypothesis & scenarios") {
        if (decision == null) {
            FotNotice("Strategy ABSTAIN: no decision for this bar.", tone = T.colors.unknown)
        } else {
            FotKeyValueRow("Dominant scenario", EnumLabels.label(decision.dominantScenario))
            FotKeyValueRow("Confidence", fmtNum(decision.confidence, 2) + " (pattern/setup evidence, not probability)")
            decision.scenarios.forEach { sc ->
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        FotBadge(sc.outlook.name, when (sc.outlook) { ScenarioOutlook.BULLISH -> FotTone.BULL; ScenarioOutlook.BEARISH -> FotTone.BEAR; ScenarioOutlook.NEUTRAL -> FotTone.NEUTRAL }, modifier = Modifier.testTag("scenario_${sc.outlook.name.lowercase(Locale.US)}"))
                        if (sc.active) FotBadge("ACTIVE", FotTone.PRIMARY)
                        FotText(sc.title, style = T.type.label, modifier = Modifier.weight(1f), maxLines = 2)
                    }
                    FotText("Conditions: ${sc.conditions.joinToString("; ").take(240)}", color = T.colors.textSecondary, style = T.type.numericDense)
                    FotText("Invalidation: ${sc.invalidation}", color = T.colors.warning, style = T.type.numericDense)
                }
            }
        }
    }
    if (decision != null) {
        FotPanelSection("Evidence") {
            if (decision.evidence.isEmpty()) FotText("No supporting evidence passed all required gates.", color = T.colors.textMuted, style = T.type.label)
            decision.evidence.take(8).forEach { FotText("+ $it", color = T.colors.textPrimary, style = T.type.numericDense, modifier = Modifier.padding(vertical = 1.dp)) }
        }
        FotPanelSection("Counter-evidence & critique") {
            if (decision.counterEvidence.isEmpty()) FotText("No counter-evidence recorded.", color = T.colors.textMuted, style = T.type.label)
            decision.counterEvidence.take(8).forEach { FotText("− $it", color = T.colors.warning, style = T.type.numericDense, modifier = Modifier.padding(vertical = 1.dp)) }
        }
        FotPanelSection("Risk verdict & paper decision") {
            RealRiskDisplay(decision)
            FotKeyValueRow("Action", EnumLabels.label(decision.action), valueColor = if (decision.action.name == "ENTER_PAPER") T.colors.positive else T.colors.textSecondary)
            FotKeyValueRow("Risk status", EnumLabels.label(decision.riskStatus), valueColor = if (decision.riskStatus == RiskState.PASS) T.colors.positive else T.colors.negative)
            if (decision.riskReasons.isNotEmpty()) decision.riskReasons.forEach { FotText("• $it", color = T.colors.textSecondary, style = T.type.numericDense) }
            FotKeyValueRow("Invalidation", decision.invalidation, valueColor = T.colors.warning, mono = false)
            FotKeyValueRow("Strategy status", "${decision.strategyVersionLabel} · ${decision.strategyVersion}")
        }
    }
    FotPanelSection("Master Trader cycle", trailing = "AUTONOMOUS CONTROLLER") {
        if (autonomousController == null) {
            FotNotice("Autonomous controller not attached on this route.", tone = T.colors.unknown)
        } else {
            FotButton(
                text = if (running) "Running analysis..." else "Run Master Trader cycle (paper only)",
                onClick = {
                    if (!running) {
                        running = true
                        scope.launch {
                            runCatching { withContext(Dispatchers.Default) { autonomousController.runMasterCycle() } }
                            running = false
                        }
                    }
                },
                enabled = !running, loading = running, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL,
                modifier = Modifier.fillMaxWidth(), testTag = "institutional_run_master_cycle",
            )
            val report = autonomousController.latestMasterReport
            if (report == null) {
                FotText("No Master Trader cycle run yet in this session.", color = T.colors.textMuted, style = T.type.label)
            } else {
                FotKeyValueRow("Cycle", report.cycleId.take(16))
                FotKeyValueRow("Status", report.status, mono = false)
                FotKeyValueRow("Action", EnumLabels.label(report.action))
                FotKeyValueRow("Risk", "${EnumLabels.label(report.risk.state)} · ${report.risk.reasons.firstOrNull() ?: "deterministic evaluation"}", mono = false)
                FotKeyValueRow("Regime", report.regime)
                FotKeyValueRow("Data quality", "${EnumLabels.label(report.dataQuality)}${if (report.simulatedOnly) " · SIMULATED ONLY" else ""}")
                report.institutionalStrategy?.let { inst ->
                    FotKeyValueRow("Institutional action", "${inst.action} · risk ${inst.riskStatus}", valueColor = if (inst.action == "ENTER_PAPER") T.colors.positive else T.colors.textSecondary)
                    FotKeyValueRow("Institutional scenario", inst.dominantScenario)
                    FotKeyValueRow("Strategy version", inst.strategyVersion)
                    FotKeyValueRow("Big Trade mode", inst.bigTradeMode)
                    FotKeyValueRow("Profile configuration", inst.profileConfiguration, mono = false)
                    FotText("Evidence: ${inst.evidence.take(3).joinToString("; ").take(220).ifBlank { "none" }}", color = T.colors.textSecondary, style = T.type.numericDense)
                    FotText("Counter-evidence: ${inst.counterEvidence.take(3).joinToString("; ").take(220).ifBlank { "none" }}", color = T.colors.warning, style = T.type.numericDense)
                    FotText("Invalidation: ${inst.invalidation}", color = T.colors.warning, style = T.type.numericDense)
                }
                report.warnings.take(3).forEach { FotNotice(it, tone = T.colors.warning) }
            }
        }
    }
    FotPanelSection("Decision history") {
        val history = controller.terminalHistorySnapshot()
        if (history.isEmpty()) FotText("Decision history is recorded per decision ID when the bar changes (replay step or refresh).", color = T.colors.textMuted, style = T.type.label)
        history.take(10).forEach { h -> FotKeyValueRow(h.first, h.second) }
    }
}

@Composable
private fun RealRiskDisplay(decision: StrategyDecision) {
    val p = decision.riskProposal
    if (p == null) {
        FotText("No paper proposal. Checks: ${decision.riskChecks.joinToString("; ").take(220)}", color = T.colors.textSecondary, style = T.type.numericDense)
    } else {
        FotKeyValueRow("Proposal", "${EnumLabels.label(p.direction)} entry ${fmtBd(p.entry, 2)} stop ${fmtBd(p.stopLoss, 2)} target ${fmtBd(p.takeProfit, 2)}")
        FotKeyValueRow("R:R", fmtNum(decision.riskRewardRatio, 2))
        FotKeyValueRow("Risk checks", decision.riskChecks.joinToString("; ").take(220), mono = false)
    }
}

@Composable
private fun designDecision(decision: StrategyDecision?) {
    // Reserved slot to keep composition stable if decision becomes null; nothing is fabricated.
    if (decision == null) FotText("ABSTAIN — no model guess presented as market fact.", color = T.colors.unknown, style = T.type.numericDense)
}

@Composable
internal fun StrategyResearchPanel(
    controller: InstitutionalTerminalController,
    researchBusy: Boolean,
    onRunResearch: () -> Unit,
    onStepReplay: (Int) -> Unit,
) {
    val bundle = controller.researchBundle
    FotPanelSection("Research configuration") {
        val tpl = controller.currentTemplate()
        FotKeyValueRow("Template", tpl.name, mono = false)
        FotKeyValueRow("Profile preset", tpl.profilePreset)
        FotKeyValueRow("Market", EnumLabels.label(controller.currentMarketType()))
        FotKeyValueRow("Execution mode", tpl.executionMode, mono = false)
        FotKeyValueRow("Research status", controller.researchStatus, mono = false)
        FotText("Walk-forward, out-of-sample and A–G ablation use the shared execution engine and point-in-time data. Synthetic fixtures are INCONCLUSIVE for edge claims.", color = T.colors.textSecondary, style = T.type.numericDense)
        Spacer(Modifier.height(6.dp))
        FotButton(
            text = if (researchBusy) "Running ablation + walk-forward..." else "Run A–G ablation + walk-forward",
            onClick = onRunResearch, enabled = !researchBusy, loading = researchBusy,
            modifier = Modifier.fillMaxWidth(), testTag = "institutional_run_research",
        )
    }
    if (bundle == null) {
        FotPanelSection("Results") { FotEmptyState("Research not run", "Run the ablation suite to compute variants A–G, walk-forward folds, metrics and a JVM performance probe.", compact = true) }
        return
    }
    FotPanelSection("A–G ablation", trailing = bundle.ablation.verdict) {
        FotText(bundle.ablation.verdictNote, color = if (bundle.ablation.verdict == "INCONCLUSIVE") T.colors.warning else T.colors.textSecondary, style = T.type.label)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
            FotText("VAR", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.width(28.dp))
            FotText("N", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.width(26.dp))
            FotText("NET %", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.weight(1f))
            FotText("DD %", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.width(42.dp))
            FotText("PF", style = T.type.numericDense, color = T.colors.textSecondary, modifier = Modifier.width(38.dp))
        }
        bundle.ablation.rows.forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                FotText(row.variant.code, style = T.type.numericDense, color = T.colors.accent, modifier = Modifier.width(28.dp))
                FotText(row.tradeCount.toString(), style = T.type.numericDense, modifier = Modifier.width(26.dp))
                FotText(fmtNum(row.netReturnPct, 2), style = T.type.numericDense, modifier = Modifier.weight(1f), color = if ((row.netReturnPct ?: 0.0) >= 0) T.colors.positive else T.colors.negative)
                FotText(fmtNum(row.maxDrawdownPct, 2), style = T.type.numericDense, modifier = Modifier.width(42.dp))
                FotText(fmtNum(row.profitFactor, 2), style = T.type.numericDense, modifier = Modifier.width(38.dp))
            }
            FotText("${row.variant.label} · ${EnumLabels.label(row.status)} · ${row.note}", color = T.colors.textMuted, style = T.type.numericDense, modifier = Modifier.padding(bottom = 3.dp))
        }
        bundle.ablation.warnings.forEach { FotNotice(it, tone = T.colors.warning) }
    }
    FotPanelSection("Walk-forward · out-of-sample", trailing = bundle.walkForward.verdict) {
        val wf: InstitutionalWalkForwardReport = bundle.walkForward
        FotKeyValueRow("Variant", wf.variant.label, mono = false)
        FotKeyValueRow("Folds / test trades", "${wf.folds.size} / ${wf.totalTestTrades}")
        FotKeyValueRow("Compounded test return", fmtNum(wf.compoundedTestReturnPct, 2, "%"))
        FotKeyValueRow("Point-in-time OOS", if (wf.pointInTimeOos) "YES" else "NO")
        FotText(wf.verdictNote, color = if (wf.verdict == "INCONCLUSIVE") T.colors.warning else T.colors.textSecondary, style = T.type.label)
        wf.folds.take(6).forEach { f ->
            FotKeyValueRow("Fold ${f.fold}", "TA ${fmtNum(f.selectedValueAreaPct, 0, "%")} · train ${f.trainTrades} · test ${f.testTrades} · ret ${fmtNum(f.testNetReturnPct, 2, "%")} · DD ${fmtNum(f.testMaxDrawdownPct, 2, "%")}")
        }
        wf.limitations.take(2).forEach { FotText("• $it", color = T.colors.textMuted, style = T.type.numericDense) }
    }
    FotPanelSection("Adaptive full strategy backtest", trailing = bundle.adaptiveBacktest.status) {
        val r = bundle.adaptiveBacktest
        FotKeyValueRow("Data mode", r.dataMode, mono = false)
        FotKeyValueRow("Evaluated bars", r.evaluatedBars.toString())
        FotKeyValueRow("Decisions E/W/A/X", "${r.entryPaperDecisions}/${r.waitDecisions}/${r.abstainDecisions}/${r.exitDecisions}")
        FotKeyValueRow("Look-ahead guard / point-in-time", "${r.lookAheadGuard} / ${r.pointInTimeData}")
        FotKeyValueRow("Synthetic only", r.syntheticOnly.toString())
        FotKeyValueRow("Config hash", r.configHash.take(16))
        FotKeyValueRow("Data fingerprint", r.dataFingerprint.take(16))
        val m = r.metrics
        if (m != null) {
            FotKeyValueRow("Trades / sample", "${m.tradeCount} / ${m.sampleSize}")
            FotKeyValueRow("Net return / DD", "${fmtNum(m.netReturnPct, 2, "%")} / ${fmtNum(m.maxDrawdownPct, 2, "%")}")
            FotKeyValueRow("Profit factor / expectancy R", "${fmtNum(m.profitFactor, 2)} / ${fmtNum(m.expectancyR, 2)}")
        }
        r.limitations.take(2).forEach { FotText("• $it", color = T.colors.textMuted, style = T.type.numericDense) }
        r.warnings.take(2).forEach { FotNotice(it, tone = T.colors.warning) }
    }
    FotPanelSection("Performance probe", trailing = "JVM SYNTHETIC BENCHMARK") {
        val perf = bundle.performance
        perf.measurements.forEach { m ->
            FotKeyValueRow(m.name, "${m.elapsedMs.let { String.format(Locale.US, "%.2f", it) }} ms · ${String.format(Locale.US, "%.0f", m.operationsPerSecond)} ops/s")
            FotText(m.note, color = T.colors.textMuted, style = T.type.numericDense)
        }
        FotText(perf.disclaimer, color = T.colors.warning, style = T.type.numericDense)
        FotText("Bounded structures: ${perf.boundedStructures.joinToString(", ")}", color = T.colors.textMuted, style = T.type.numericDense)
    }
}

@Composable
internal fun ReplayPanel(controller: InstitutionalTerminalController, step: ReplayStepReport) {
    val state = controller.terminal.state
    FotPanelSection("Replay controls", trailing = "FUTURE BARS HIDDEN") {
        FotKeyValueRow("Replay state", controller.terminal.replayLabel(), mono = false)
        FotKeyValueRow("Point-in-time as-of", fmtTime(step.asOfMs))
        FotKeyValueRow("Bar index", "${step.index} · ${step.quantTimeframe.label}")
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            FotButton(if (state.replayAsOfMs == null) "Enter replay" else "Exit replay", { controller.terminal.toggleReplay() }, testTag = "replay_toggle", size = FotButtonSize.COMPACT)
            FotIconButton(Icons.Filled.SkipPrevious, "Step back one bar", { controller.terminal.stepReplay(-1) }, testTag = "replay_step_back")
            FotIconButton(Icons.Filled.PlayArrow, "Step forward one bar", { controller.terminal.stepReplay(1) }, tint = T.colors.accent, testTag = "replay_step_forward")
            FotIconButton(Icons.Filled.SkipNext, "Step forward five bars", { controller.terminal.stepReplay(5) }, testTag = "replay_step_forward_5")
        }
        FotText("Replay uses the shared TerminalController viewport and hides future bars. Every engine call receives only data at or before the replay bar.", color = T.colors.textSecondary, style = T.type.numericDense)
    }
    FotPanelSection("Look-ahead & repaint guards") {
        FotKeyValueRow("Look-ahead guard", if (step.lookAheadGuard) "ENFORCED" else "CHECK FAILED", valueColor = if (step.lookAheadGuard) T.colors.positive else T.colors.negative)
        FotKeyValueRow("Profile B history", step.profileB?.windowLabel ?: "unavailable")
        FotKeyValueRow("Profile B audit version", step.profileB?.version?.toString() ?: "—")
        FotKeyValueRow("Adaptive selection", step.adaptiveProfile?.profile?.windowLabel ?: "unavailable")
        FotKeyValueRow("Structure as-of index", step.structure.asOfIndex.toString())
        FotKeyValueRow("Market structure bars", step.structure.barCount.toString())
        FotText("No future-data leakage: Profile B uses only completed prior windows before ${fmtTime(step.asOfMs)}; structure annotations use confirmed-at indices only.", color = T.colors.textMuted, style = T.type.numericDense)
    }
    FotPanelSection("Data modes & provenance") {
        step.dataModeNotes.forEach { note -> FotText("• $note", color = T.colors.textSecondary, style = T.type.numericDense, modifier = Modifier.padding(vertical = 1.dp)) }
    }
    FotPanelSection("Replay reconstruction") {
        FotKeyValueRow("Profile A POC", fmtBd(step.profileA?.poc, 2))
        FotKeyValueRow("Profile B POC", fmtBd(step.profileB?.poc, 2))
        val fpForMode = step.footprint
        FotKeyValueRow("Footprint", when { fpForMode == null -> "Unavailable"; fpForMode.approximationUsed -> "OHLCV APPROX (labelled)"; else -> "GENUINE TRADE EVENTS" })
        FotKeyValueRow("Big Trade", (step.bigTrade?.mode?.let { EnumLabels.label(it) } ?: "Unavailable"))
        FotKeyValueRow("Order flow classification", (step.orderFlow?.classification?.let { EnumLabels.label(it) } ?: "Unavailable"))
        FotKeyValueRow("DOM / Heatmap", "${if (step.dom?.available == true) "OBSERVED" else "UNAVAILABLE"} / ${if (step.heatmap?.historyAvailable == true) "CAPTURED" else "UNAVAILABLE"}")
        FotKeyValueRow("Decision", "${(step.decision?.action?.let { EnumLabels.label(it) } ?: "Abstain")} · risk ${(step.decision?.riskStatus?.let { EnumLabels.label(it) } ?: "Unknown")}")
    }
}

@Composable
internal fun PaperTradingPanel(controller: InstitutionalTerminalController, step: ReplayStepReport) {
    val decision = step.decision
    val canRequest = decision != null && decision.action.name == "ENTER_PAPER" && decision.riskStatus == RiskState.PASS && decision.riskProposal != null
    FotPanelSection("Paper trading", trailing = "RESEARCH & PAPER ONLY · NO LIVE BROKER") {
        FotNotice("No live-money trading exists in FOT. Paper entry requests require the strategy action Enter paper and a deterministic Risk Engine Pass. Existing paper-trading engine remains the execution source of truth.", tone = T.colors.info)
        DecisionSummary(step, compact = true)
        Spacer(Modifier.height(6.dp))
        FotButton(
            text = if (canRequest) "Request simulated paper entry" else "Paper entry unavailable (${(decision?.action?.let { EnumLabels.label(it) } ?: "Abstain")} / risk ${(decision?.riskStatus?.let { EnumLabels.label(it) } ?: "Unknown")})",
            onClick = { controller.requestPaperTicket(decision) },
            enabled = canRequest, modifier = Modifier.fillMaxWidth(), testTag = "institutional_request_paper_ticket",
        )
        if (controller.lastActionMessage.isNotBlank()) {
            FotNotice(controller.lastActionMessage, tone = if (canRequest) T.colors.positive else T.colors.warning, testTag = "institutional_action_message")
        }
    }
    FotPanelSection("Risk engine checks") {
        if (decision == null) FotText("No decision.", color = T.colors.textMuted, style = T.type.label)
        else {
            FotKeyValueRow("Risk verdict", EnumLabels.label(decision.riskStatus), valueColor = if (decision.riskStatus == RiskState.PASS) T.colors.positive else T.colors.negative)
            decision.riskChecks.take(10).forEach { FotText("• $it", color = T.colors.textSecondary, style = T.type.numericDense) }
            decision.riskReasons.take(5).forEach { FotText("! $it", color = T.colors.warning, style = T.type.numericDense) }
            RealRiskDisplay(decision)
        }
    }
    FotPanelSection("Simulated paper tickets", trailing = "${controller.paperTickets.size} logged") {
        if (controller.paperTickets.isEmpty()) FotEmptyState("No paper tickets", "Only Enter paper + Risk Pass decisions can log a simulated ticket; nothing is sent to a broker.", compact = true)
        controller.paperTickets.forEach { t ->
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    FotBadge(t.side, if (t.side == "LONG") FotTone.BULL else FotTone.BEAR)
                    FotText("${t.id} · ${t.symbol}", style = T.type.label, modifier = Modifier.weight(1f))
                    FotText("NO BROKER ORDER", color = T.colors.warning, style = T.type.numericDense)
                }
                FotText("entry ${t.entryPrice} · stop ${t.stopPrice} · target ${t.targetPrice} · qty ${t.quantity} · ${fmtTime(t.openedAtMs)}", color = T.colors.textSecondary, style = T.type.numericDense)
                FotText(t.status, color = T.colors.textMuted, style = T.type.numericDense)
            }
            FotHairline()
        }
    }
}
