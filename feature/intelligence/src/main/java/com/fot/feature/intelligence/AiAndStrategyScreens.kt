package com.fot.feature.intelligence

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotEvidencePanel
import com.fot.core.designsystem.components.FotIntelligenceCard
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotConfiguredCard
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotSegmentedTabs
import com.fot.core.designsystem.components.FotStatefulScrollScreen
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.AgentRun
import com.fot.core.model.EvidenceItem
import com.fot.core.model.FotDataState
import com.fot.core.model.Hypothesis
import com.fot.core.model.Instrument
import com.fot.core.model.StrategySummary

/**
 * SCR-07 AI Intelligence Center. Shows structured fixture agent outputs, hypothesis comparison,
 * provenance and failure states. No AI provider is configured (D13-06/D13-07 UNDECIDED):
 * cloud agents, critic and router are shown as NOT_CONFIGURED, never as analysis.
 */
@Composable
fun AiIntelligenceScreen(
    state: FotDataState = FotDataState.CONTENT,
    instrument: Instrument = SyntheticFixtures.defaultInstrument,
    hypotheses: List<Hypothesis> = SyntheticFixtures.hypotheses(),
    evidence: List<EvidenceItem> = SyntheticFixtures.evidence("SIG-DEMO-001"),
    agentRuns: List<AgentRun> = SyntheticFixtures.agentRuns(),
    onBack: (() -> Unit)? = null,
    onOpenReplay: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    var tabIndex by remember { mutableStateOf(0) }
    val tabs = listOf("Hypotheses", "Evidence", "Agent runs")

    FotStatefulScrollScreen(
        title = "AI Intelligence Center",
        subtitle = "${instrument.symbol} · demo context · no model was called",
        state = state,
        onBack = onBack,
        emptyTitle = "No analysis yet",
        emptyMessage = "Run analysis becomes available after an AI provider route is approved (D13-06/D13-07) and the gateway exists (Phase 7). Deterministic fixtures are used in Phase 2.",
        unavailableReason = "AI analysis is UNAVAILABLE: no AI provider is configured. Deterministic local fixtures remain available.",
        loadingLabels = listOf("Hypothesis matrix", "Agent runs and provenance"),
        actions = { FotTag("DEMO") },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Offline / cached — deterministic fixture analysis only. Cloud AI is UNAVAILABLE.", FotTone.UNKNOWN)
        }
        FotCard(modifier = Modifier.testTag("ai_context_header")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${instrument.symbol} · ${instrument.assetClass.label}", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    FotBadge("SYNTHETIC CONTEXT", FotTone.INFO)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Model routing", "NOT_CONFIGURED · D13-06 / D13-07", mono = false)
                FotKeyValueRow("Providers", "None configured", mono = false)
                FotKeyValueRow("Cloud egress", "Disabled", mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                FotButton(
                    text = "Run analysis",
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Run analysis is disabled: no AI provider route is approved. No request is sent.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.warning,
                    modifier = Modifier.padding(top = 4.dp).testTag("run_analysis_disabled_reason"),
                )
            }
        }
        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "ai_tab")
        when (tabIndex) {
            0 -> {
                FotIntelligenceCard(title = "Hypothesis matrix", eyebrow = "Fixture scenarios") {
                    Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                        hypotheses.forEachIndexed { index, h ->
                            FotCard(
                                background = colors.surfaceRaised,
                                borderColor = if (h.noTrade) colors.unknown.copy(alpha = 0.45f) else colors.borderSubtle,
                                padding = FotSpacing.sm,
                                modifier = Modifier.testTag("ai_hypothesis_$index"),
                            ) {
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(h.title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                                        if (h.noTrade) FotBadge("NO-TRADE", FotTone.UNKNOWN) else FotBadge("SCENARIO", FotTone.NEUTRAL)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(h.scenario, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "Probability: withheld · not calibrated. ${h.probabilityLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
                FotNotConfiguredCard(
                    title = "Critic findings — NOT_CONFIGURED",
                    message = "The independent critic requires an approved provider and route. No critic output is invented. Conflicting evidence is shown in the Evidence tab.",
                    modifier = Modifier.testTag("critic_not_configured"),
                )
            }
            1 -> {
                FotIntelligenceCard(title = "Evidence graph (table view)", eyebrow = "Support · contradict · missing") {
                    FotEvidencePanel(items = evidence)
                }
                FotNoticeStrip("Missing evidence (economic calendar) lowers confidence and blocks auto-publication until resolved in later phases.", FotTone.WARNING)
            }
            else -> {
                Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                    agentRuns.forEach { run ->
                        FotCard(modifier = Modifier.testTag("agent_run_card"), padding = FotSpacing.sm) {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(run.role, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                                    FotBadge(
                                        text = run.status,
                                        tone = when {
                                            run.status.contains("NOT_CONFIGURED") -> FotTone.UNKNOWN
                                            run.status.contains("Not implemented") -> FotTone.NEUTRAL
                                            else -> FotTone.BULL
                                        },
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                FotKeyValueRow("Tier", run.tier, mono = false)
                                FotKeyValueRow("Latency", run.latencyLabel)
                                FotKeyValueRow("Provenance", run.provenance, mono = false)
                            }
                        }
                    }
                    FotCard(padding = FotSpacing.sm) {
                        Column {
                            Text("Router status", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                            Spacer(Modifier.height(FotSpacing.xs))
                            FotKeyValueRow("Providers", "NOT_CONFIGURED", valueColor = colors.unknown)
                            FotKeyValueRow("Fallback chain", "NOT_CONFIGURED", valueColor = colors.unknown)
                            FotKeyValueRow("Prompt / schema versions", "Fixture only — no prompts stored")
                            FotKeyValueRow("Cost / tokens", "No provider calls; nothing metered")
                            Spacer(Modifier.height(FotSpacing.xs))
                            Text("Agent run list is a fixture for layout. Failed agent cards will show error class and fallback status when the gateway exists (Phase 7).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                    }
                    FotButton(text = "Open Decision Replay", onClick = onOpenReplay, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
                }
            }
        }
    }
}

/**
 * SCR-08 Strategy Intelligence. Production/Candidate/Disabled registry view. Strategy controls
 * are disabled: the registry and backend do not exist in Phase 2.
 */
@Composable
fun StrategyIntelligenceScreen(
    state: FotDataState = FotDataState.CONTENT,
    strategies: List<StrategySummary> = SyntheticFixtures.strategies(),
    onBack: (() -> Unit)? = null,
    onOpenStrategy: (String) -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    var tabIndex by remember { mutableStateOf(0) }
    val tabs = listOf("Production", "Candidate", "Disabled")

    FotStatefulScrollScreen(
        title = "Strategy Intelligence",
        subtitle = "Demo strategy registry · no production strategy exists",
        state = state,
        onBack = onBack,
        emptyTitle = "No strategies registered",
        emptyMessage = "Strategy candidates and production versions appear here after the Strategy Intelligence engine exists (Phase 6).",
        unavailableReason = "Strategy registry is unavailable. The strategy service is NOT_CONFIGURED (Phase 6).",
        loadingLabels = listOf("Strategy filters", "Strategy cards"),
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Cached registry view — read-only. Promotion and enable/disable actions need server confirmation.", FotTone.WARNING)
        }
        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "strategy_filter")
        val filtered = when (tabIndex) {
            0 -> strategies.filter { it.stage.contains("Production", ignoreCase = true) }
            1 -> strategies.filter { it.stage.equals("Candidate", ignoreCase = true) }
            else -> strategies.filter { it.stage.contains("Disabled", ignoreCase = true) || it.stage.contains("Retired", ignoreCase = true) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            FotBadge("Fixtures: ${strategies.size}", FotTone.NEUTRAL)
            FotTag("DEMO REGISTRY")
        }
        if (filtered.isEmpty()) {
            FotEmptyState(
                title = "No demo strategies in this stage",
                message = "Choose another stage. Production/candidate promotion requires validation evidence and owner approval (Phase 6).",
                modifier = Modifier.testTag("strategy_empty"),
            )
        } else {
            filtered.forEach { strategy ->
                FotCard(onClick = { onOpenStrategy(strategy.id) }, modifier = Modifier.testTag("strategy_card_${strategy.id}")) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(strategy.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                            FotBadge(strategy.stage, if (strategy.stage.contains("Production")) FotTone.INFO else if (strategy.stage.contains("Disabled")) FotTone.NEUTRAL else FotTone.UNKNOWN)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text("${strategy.version} · ${strategy.family} family", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Regime fit", strategy.regimeFitLabel, mono = false)
                        FotKeyValueRow("Reliability", strategy.reliabilityLabel, mono = false)
                        if (strategy.conflicted) {
                            Spacer(Modifier.height(4.dp))
                            FotBadge("CONFLICT DETECTED", FotTone.DANGER)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(strategy.note, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                            FotButton(text = "Enable", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                            FotButton(text = "Pause", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                        }
                        Text("Enable/pause disabled: strategy control needs the Phase 6 service and audit.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    }
                }
            }
        }
        Text("Strategy fixtures are illustrative only. No backtested or live performance is claimed.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

/**
 * SCR-09 Strategy Detail. Versioned snapshot with rules, performance, experiments, versions and
 * audit tabs. Missing validation data is shown as NOT AVAILABLE, never as zero performance.
 */
@Composable
fun StrategyDetailScreen(
    state: FotDataState = FotDataState.CONTENT,
    strategy: StrategySummary = SyntheticFixtures.strategies().first(),
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    var tabIndex by remember { mutableStateOf(0) }
    val tabs = listOf("Overview", "Rules", "Performance", "Versions", "Audit")

    FotStatefulScrollScreen(
        title = "Strategy Detail",
        subtitle = "${strategy.name} · ${strategy.version} · demo fixture",
        state = state,
        onBack = onBack,
        emptyTitle = "Strategy not found",
        emptyMessage = "This demo strategy does not exist in the fixture registry.",
        unavailableReason = "Strategy detail is unavailable. The strategy service is NOT_CONFIGURED (Phase 6).",
        loadingLabels = listOf("Strategy header", "Strategy tabs"),
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Cached summary and rules visible. Validation runs and promotion actions are disabled.", FotTone.WARNING)
        }
        FotCard(modifier = Modifier.testTag("strategy_header")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(strategy.name, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    FotBadge(strategy.stage, FotTone.INFO)
                }
                Spacer(Modifier.height(2.dp))
                Text("${strategy.version} · ${strategy.family} · demo fixture", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotBadge("NOT APPROVED FOR PRODUCTION", FotTone.UNKNOWN)
                Spacer(Modifier.height(FotSpacing.xs))
                Text("This is a fixture strategy for layout. No validated strategy version exists in Phase 2.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "strategy_tab")
        when (tabIndex) {
            0 -> {
                FotCard {
                    Column {
                        Text("Lifecycle", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        val steps = listOf(
                            "Candidate" to "Fixture registered (demo)",
                            "Validated" to "Not completed — no validation evidence",
                            "Walk-forward" to "Not run — research engine arrives in Phase 12",
                            "Out-of-sample" to "Not run",
                            "Production" to "Not approved · owner decision required",
                        )
                        steps.forEachIndexed { index, (title, detail) ->
                            Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 3.dp)) {
                                Text("${index + 1}.", style = FotTextStyles.numericSmall, color = colors.accent, modifier = Modifier.width(22.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                    Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                }
                            }
                        }
                    }
                }
                FotCard {
                    Column {
                        Text("Regime fit & reliability", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Regime fit", strategy.regimeFitLabel, mono = false)
                        FotKeyValueRow("Reliability", strategy.reliabilityLabel, mono = false)
                        FotKeyValueRow("Sample size", "0 evaluated outcomes — not available", mono = false)
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text("Insufficient sample: no reliability, expectancy or win-rate claim is made.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
            1 -> {
                FotNotConfiguredCard(
                    title = "Rule definition NOT AVAILABLE",
                    message = "The canonical strategy rule specification is built in Phase 6. This mockup shows the layout only; no rule logic or parameter values are invented.",
                )
                FotCard {
                    Column {
                        Text("Parameters", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Parameters", "None defined in Phase 2", mono = false)
                        FotKeyValueRow("Required features", "Phase 5 feature library not implemented", mono = false)
                        FotKeyValueRow("Parameter diff", "Not available", mono = false)
                    }
                }
            }
            2 -> {
                FotCard {
                    Column {
                        Text("Performance", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotBadge("NOT AVAILABLE — INSUFFICIENT SAMPLE", FotTone.UNKNOWN)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Backtest results", "Not available", valueColor = colors.textSecondary)
                        FotKeyValueRow("Walk-forward", "Not available", valueColor = colors.textSecondary)
                        FotKeyValueRow("Expectancy", "—", valueColor = colors.textSecondary)
                        FotKeyValueRow("Profit factor", "—", valueColor = colors.textSecondary)
                        FotKeyValueRow("Hit rate", "—", valueColor = colors.textSecondary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text("Missing validation data is shown as NOT AVAILABLE, not as zero performance. Backtesting arrives in Phase 12.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
                FotButton(text = "Run validation", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
                Text("Run validation disabled: research/backtest engine NOT_CONFIGURED (Phase 12).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            3 -> {
                FotCard {
                    Column {
                        Text("Versions", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotBadge("${strategy.version} · CURRENT · FIXTURE", FotTone.PRIMARY)
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text("Versions are immutable snapshots. Version history and diffs require the strategy registry service (Phase 6). No other versions exist in this fixture.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Promotion / rollback", "Not available", mono = false)
                        FotKeyValueRow("Diff against another version", "Not available", mono = false)
                    }
                }
            }
            else -> {
                FotCard {
                    Column {
                        Text("Audit", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        listOf(
                            "15 Dec 2026 · Fixture strategy registered in demo registry",
                            "15 Dec 2026 · Validation not started (no evidence)",
                            "15 Dec 2026 · Promotion blocked pending Phase 6 / Phase 12",
                        ).forEach { line ->
                            Row(modifier = Modifier.padding(vertical = 2.dp)) {
                                Text("•", color = colors.accent, style = MaterialTheme.typography.bodySmall)
                                Spacer(Modifier.width(6.dp))
                                Text(line, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                            }
                        }
                    }
                }
            }
        }
    }
}
