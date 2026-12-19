package com.fot.feature.intelligence

import com.fot.core.designsystem.theme.FotWidthClass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import com.fot.core.designsystem.components.DirectionBadge
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotEvidencePanel
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotRiskPanel
import com.fot.core.designsystem.components.FotSearchField
import com.fot.core.designsystem.components.FotSegmentedTabs
import com.fot.core.designsystem.components.FotStatefulScrollScreen
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.FotTradePlanSummary
import com.fot.core.designsystem.components.FotWarningBanner
import com.fot.core.designsystem.components.RiskVerdictBadge
import com.fot.core.designsystem.components.SignalDecisionBadge
import com.fot.core.designsystem.components.SignalStatusBadge
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Direction
import com.fot.core.model.FotDataState
import com.fot.core.model.FotFormat
import com.fot.core.model.Instrument
import com.fot.core.model.SignalStatus
import com.fot.core.model.SignalSummary

/**
 * SCR-05 Signal Center. Lists, filters and triages demo signals. Expired, invalidated and
 * blocked signals are clearly marked and excluded from actionable counts.
 */
@Composable
fun SignalCenterScreen(
    state: FotDataState = FotDataState.CONTENT,
    signals: List<SignalSummary> = SyntheticFixtures.signals(),
    onBack: (() -> Unit)? = null,
    onOpenSignal: (String) -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    var tabIndex by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    val tabs = listOf("All", "Active", "Candidates", "Closed")
    val actionable = signals.count {
        (it.status == SignalStatus.ACTIVE || it.status == SignalStatus.TRIGGERED) && it.risk != com.fot.core.model.RiskVerdict.BLOCKED
    }

    FotStatefulScrollScreen(
        title = "Signal Center",
        subtitle = "Triage demo signals · not investment advice",
        state = state,
        onBack = onBack,
        onRetry = onRetry,
        emptyTitle = "No signals yet",
        emptyMessage = "Signals appear here only after the Signal Provider exists (Phase 8). No demo signals are loaded in this state.",
        unavailableReason = "Signal Center is unavailable. Signal service NOT_CONFIGURED (Phase 8).",
        loadingLabels = listOf("Signal filters", "Signal cards"),
    ) { degraded ->
        if (degraded) {
            FotWarningBanner("Cached demo signals — live AI updates and new publications are UNAVAILABLE.")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            FotBadge("Actionable demo: $actionable", FotTone.BULL)
            FotBadge("Total fixtures: ${signals.size}", FotTone.NEUTRAL)
            FotTag("DEMO")
        }
        FotSearchField(value = query, onValueChange = { query = it }, placeholder = "Search demo signals by symbol or strategy", testTag = "signal_search")
        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "signal_filter")

        val byTab = when (tabIndex) {
            1 -> signals.filter { it.status == SignalStatus.ACTIVE || it.status == SignalStatus.TRIGGERED }
            2 -> signals.filter { it.status == SignalStatus.CANDIDATE || it.status == SignalStatus.VALIDATING }
            3 -> signals.filter { it.status in setOf(SignalStatus.EXPIRED, SignalStatus.CANCELLED, SignalStatus.INVALIDATED, SignalStatus.COMPLETED) }
            else -> signals
        }
        val filtered = byTab.filter {
            query.isBlank() || it.instrument.symbol.contains(query, ignoreCase = true) || it.strategyName.contains(query, ignoreCase = true)
        }
        if (filtered.isEmpty()) {
            FotEmptyState(
                title = if (query.isBlank()) "No signals match this filter" else "No demo signals match \"$query\"",
                message = if (query.isBlank()) "None of the fixture signals are in this state. Choose All, or clear the filters." else "Clear the search to see all synthetic demo signals.",
                actionLabel = "Clear filters",
                onAction = { query = ""; tabIndex = 0 },
                modifier = Modifier.testTag("signals_no_results"),
            )
        } else {
            filtered.forEach { signal -> SignalListCard(signal) { onOpenSignal(signal.id) } }
        }
        Text(
            "Expired, invalidated and blocked signals stay visible for review but are excluded from actionable counts. Calibrated probability is hidden until at least 200 out-of-sample outcomes exist.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun SignalListCard(signal: SignalSummary, onClick: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val plan = SyntheticFixtures.planDraft(signal)
    FotCard(onClick = onClick, modifier = Modifier.testTag("signal_card_${signal.id}")) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(signal.instrument.symbol, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.width(FotSpacing.xs))
                DirectionBadge(signal.direction)
                Spacer(Modifier.width(FotSpacing.xs))
                FotTag("DEMO")
                Spacer(Modifier.weight(1f))
                SignalDecisionBadge(signal.decision)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                SignalStatusBadge(signal.status)
                RiskVerdictBadge(signal.risk)
                if (signal.preliminary) FotBadge("PRELIMINARY", FotTone.UNKNOWN)
                if (signal.amendmentVersion > 1) FotBadge("AMENDED v${signal.amendmentVersion}", FotTone.WARNING)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Text(signal.summary, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xs))
            Row(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Entry ${FotFormat.price(plan.entry, signal.instrument.pricePrecision)} · SL ${FotFormat.price(plan.stopLoss, signal.instrument.pricePrecision)} · TP1 ${FotFormat.price(plan.takeProfit1, signal.instrument.pricePrecision)}", style = FotTextStyles.numericSmall, color = colors.textSecondary)
                }
            }
            Spacer(Modifier.height(4.dp))
            FotKeyValueRow("Confidence", signal.confidenceLabel, mono = false)
            val publishedText = if (signal.publishedLabel.startsWith("Not")) signal.publishedLabel else "published ${signal.publishedLabel}"
            val expiresText = if (signal.expiresLabel.startsWith("Not")) signal.expiresLabel else "expires ${signal.expiresLabel}"
            Text("${signal.timeframe.label} · ${signal.strategyName} ${signal.strategyVersion} · $publishedText · $expiresText", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }
    }
}

/**
 * SCR-06 Signal Detail. Explains one immutable signal version: thesis, evidence, contradictions,
 * confidence components, risk, plan preview, version history and replay link.
 */
@Composable
fun SignalDetailScreen(
    state: FotDataState = FotDataState.CONTENT,
    signal: SignalSummary = SyntheticFixtures.signal("SIG-DEMO-001"),
    onBack: (() -> Unit)? = null,
    onOpenWorkspace: (Instrument) -> Unit = {},
    onOpenReplay: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    val evidence = SyntheticFixtures.evidence(signal.id)
    val assessment = SyntheticFixtures.riskAssessment(signal)
    val plan = SyntheticFixtures.planDraft(signal)
    val hypotheses = SyntheticFixtures.hypotheses()

    FotStatefulScrollScreen(
        title = "Signal Detail",
        subtitle = "${signal.id} · ${signal.timeframe.label} · demo",
        state = state,
        onBack = onBack,
        emptyTitle = "Signal not found",
        emptyMessage = "This signal does not exist in the demo dataset. Return to Signal Center.",
        unavailableReason = "Signal detail is unavailable. The signal service is NOT_CONFIGURED (Phase 8).",
        loadingLabels = listOf("Signal header", "Evidence & risk", "Trade plan preview"),
    ) { degraded ->
        if (degraded) {
            FotWarningBanner("Cached signal — live risk revalidation and ordering are UNAVAILABLE. Content below is immutable demo data.")
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wide = FotWidthClass.forWidth(maxWidth).atLeast(FotWidthClass.EXPANDED)
            val left: @Composable () -> Unit = {
                SignalHeaderCard(signal, onOpenWorkspace)
                SignalStatusTimeline(signal)
                HypothesesCard(hypotheses)
                EvidenceCard(evidence)
                ConfidenceComponentsCard(signal)
            }
            val right: @Composable () -> Unit = {
                FotRiskPanel(assessment = assessment, title = "Risk assessment (fixture)")
                FotTradePlanSummary(plan = plan)
                VersionHistoryCard(signal)
                ReplayLinkCard(signal, onOpenReplay)
            }
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) { left() }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) { right() }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                    left()
                    right()
                }
            }
        }
        Text(
            "Simulated signal fixture only. No live trading, no broker order and no investment advice. A risk WARNING/BLOCKED/UNKNOWN verdict is shown above actions.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun SignalHeaderCard(signal: SignalSummary, onOpenWorkspace: (Instrument) -> Unit) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = Modifier.testTag("signal_header")) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(signal.instrument.symbol, style = MaterialTheme.typography.headlineMedium, color = colors.textPrimary)
                Spacer(Modifier.width(FotSpacing.xs))
                DirectionBadge(signal.direction)
                Spacer(Modifier.weight(1f))
                FotTag("DEMO")
            }
            Text("${signal.instrument.displayName} · ${signal.timeframe.label} · ${signal.strategyName} ${signal.strategyVersion}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                SignalDecisionBadge(signal.decision)
                SignalStatusBadge(signal.status)
                RiskVerdictBadge(signal.risk)
                if (signal.preliminary) FotBadge("PRELIMINARY", FotTone.UNKNOWN)
                if (signal.amendmentVersion > 1) FotBadge("AMENDED v${signal.amendmentVersion}", FotTone.WARNING)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Text(signal.summary, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Published", signal.publishedLabel, mono = false)
            FotKeyValueRow("Expires", signal.expiresLabel, mono = false)
            FotKeyValueRow("Signal version", "v${signal.amendmentVersion} (immutable fixture)", mono = false)
            if (signal.preliminary) {
                Spacer(Modifier.height(FotSpacing.xs))
                FotNoticeStrip("Not published — missing requirements checklist: critic review (not configured), Gate 1 risk (Phase 9), fresh feed validation.", FotTone.UNKNOWN)
            }
            if (signal.risk != com.fot.core.model.RiskVerdict.PASS) {
                Spacer(Modifier.height(FotSpacing.xs))
                FotNoticeStrip(
                    text = "This signal is not actionable: risk verdict is ${signal.risk.label}.",
                    tone = if (signal.risk == com.fot.core.model.RiskVerdict.WARNING) FotTone.WARNING else if (signal.risk == com.fot.core.model.RiskVerdict.BLOCKED) FotTone.DANGER else FotTone.UNKNOWN,
                )
            }
            Spacer(Modifier.height(FotSpacing.sm))
            FotButton(
                text = "Open instrument in Workspace",
                onClick = { onOpenWorkspace(signal.instrument) },
                variant = FotButtonVariant.SECONDARY,
                size = FotButtonSize.SMALL,
                modifier = Modifier.fillMaxWidth(),
                testTag = "signal_open_workspace",
            )
        }
    }
}

@Composable
private fun SignalStatusTimeline(signal: SignalSummary) {
    val colors = FotTheme.tokens.colors
    val steps = listOf(
        "Candidate" to "Created from a sealed decision snapshot (fixture)",
        "Validating" to "Critic + Gate 1 risk checks (fixture only)",
        signal.status.label to "Current status · ${signal.publishedLabel}",
        "Expiry" to signal.expiresLabel,
    )
    FotCard {
        Column {
            Text("Status timeline", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            steps.forEachIndexed { index, (title, detail) ->
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 4.dp)) {
                    Text("${index + 1}.", style = FotTextStyles.numericSmall, color = colors.accent, modifier = Modifier.width(22.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
            Text("Ordered list semantics: status changes are append-only; published versions are never rewritten.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }
    }
}

@Composable
private fun HypothesesCard(hypotheses: List<com.fot.core.model.Hypothesis>) {
    val colors = FotTheme.tokens.colors
    FotCard {
        Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            Text("Hypotheses & scenarios", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            hypotheses.forEach { h ->
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(h.title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(h.scenario, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        Text(h.probabilityLabel, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    }
                    if (h.noTrade) FotBadge("NO-TRADE", FotTone.UNKNOWN)
                    else FotBadge("SCENARIO", FotTone.NEUTRAL)
                }
            }
        }
    }
}

@Composable
private fun EvidenceCard(evidence: List<com.fot.core.model.EvidenceItem>) {
    FotCard {
        Column {
            Text("Evidence & contradictions", style = MaterialTheme.typography.titleMedium, color = FotTheme.tokens.colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            FotEvidencePanel(items = evidence)
        }
    }
}

@Composable
private fun ConfidenceComponentsCard(signal: SignalSummary) {
    val colors = FotTheme.tokens.colors
    FotCard {
        Column {
            Text("Confidence components", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Heuristic score", signal.confidenceLabel, mono = false)
            FotKeyValueRow("Data quality", "Fresh demo feed · fixture", mono = false)
            FotKeyValueRow("Evidence agreement", "3 support · 1 contradict · 1 missing (fixture)", mono = false)
            FotKeyValueRow("Calibrated probability", "Withheld · needs ≥200 OOS outcomes", mono = false);
            FotKeyValueRow("AI model confidence", "NOT_CONFIGURED · no model ran", mono = false)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Scores are explanatory fixture values, not a probability of profit.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@Composable
private fun VersionHistoryCard(signal: SignalSummary) {
    val colors = FotTheme.tokens.colors
    FotCard {
        Column {
            Text("Version history", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            FotBadge("v${signal.amendmentVersion} · CURRENT · FIXTURE", FotTone.PRIMARY)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Amendments create a new immutable version. Prior versions stay readable and linked to the same decision snapshot. No prior versions exist in this fixture.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@Composable
private fun ReplayLinkCard(signal: SignalSummary, onOpenReplay: () -> Unit) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = Modifier.testTag("replay_link_card")) {
        Column {
            Text("Decision Replay", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Reconstruct what FOT knew at decision time. The later outcome stays in a separate forward view. Replay reconstruction arrives in Phase 13.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xs))
            FotButton(
                text = "Open Decision Replay",
                onClick = onOpenReplay,
                variant = FotButtonVariant.SECONDARY,
                size = FotButtonSize.SMALL,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(FotSpacing.xxs))
            Text("Decision ${signal.id} · fixture snapshot", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }
    }
}

@Suppress("unused")
private val unusedDirection: Direction = Direction.NEUTRAL
