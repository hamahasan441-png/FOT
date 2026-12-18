package com.fot.feature.intelligence

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fot.core.charts.ChartSeries
import com.fot.core.designsystem.chart.FotCandlePreview
import com.fot.core.designsystem.components.DirectionBadge
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotEvidencePanel
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotRiskPanel
import com.fot.core.designsystem.components.FotSegmentedTabs
import com.fot.core.designsystem.components.FotStatefulScrollScreen
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.RiskVerdictBadge
import com.fot.core.designsystem.components.color
import com.fot.core.designsystem.components.SignalDecisionBadge
import com.fot.core.designsystem.components.SignalStatusBadge
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.FotDataState
import com.fot.core.model.RiskAssessmentRecord
import com.fot.core.model.RiskVerdict
import com.fot.core.model.Timeframe

private data class RiskCell(
    val label: String,
    val bucket: String,
    val exposure: String,
    val verdict: RiskVerdict,
)

/**
 * SCR-17 Risk Dashboard. Limits, exposure, correlated clusters, warnings/vetoes and kill-switch
 * state. The deterministic Risk Engine is Phase 9: all numbers here are labelled fixtures and
 * UNKNOWN is never displayed as PASS.
 */
@Composable
fun RiskDashboardScreen(
    state: FotDataState = FotDataState.CONTENT,
    assessment: RiskAssessmentRecord = SyntheticFixtures.riskAssessment(),
    onBack: (() -> Unit)? = null,
    onRetry: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    var tableView by remember { mutableStateOf(false) }
    val cells = listOf(
        RiskCell("EUR/USD", "FX · USD", "$4,860 notional (fixture)", RiskVerdict.PASS),
        RiskCell("XAU/USD", "Metals", "$6,120 notional (fixture)", RiskVerdict.WARNING),
        RiskCell("NAS100", "Index", "Not assessed (fixture)", RiskVerdict.UNKNOWN),
        RiskCell("BTC/USD", "Crypto", "$1,500 notional (fixture)", RiskVerdict.BLOCKED),
        RiskCell("USD cash", "Cash", "Unallocated (fixture)", RiskVerdict.PASS),
        RiskCell("Correlated cluster", "USD metals + FX", "Cluster limit check not run", RiskVerdict.UNKNOWN),
    )

    FotStatefulScrollScreen(
        title = "Risk Dashboard",
        subtitle = "Policy, limits, exposure and vetoes · fixture view",
        state = state,
        onBack = onBack,
        onRetry = onRetry,
        emptyTitle = "No risk policy or account",
        emptyMessage = "Risk checks appear after the deterministic Risk Engine exists (Phase 9) and a virtual account is configured (D13-19 UNDECIDED).",
        unavailableReason = "Risk engine UNAVAILABLE. Trading surfaces must stay blocked while risk checks cannot run.",
        loadingLabels = listOf("Risk policy", "Limits & exposure", "Veto feed"),
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Offline — cached limits and positions shown as of ${SyntheticFixtures.AS_OF_LABEL}. Risk checks are unavailable; order actions stay blocked.", FotTone.DANGER)
        }
        FotCard(modifier = Modifier.testTag("risk_policy_card")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Risk policy", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    RiskVerdictBadge(assessment.verdict)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Policy version", assessment.policyVersion)
                FotKeyValueRow("Evaluated", assessment.evaluatedLabel, mono = false)
                FotKeyValueRow("Engine", "NOT IMPLEMENTED · Phase 9", valueColor = colors.unknown, mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                Text(
                    "These values are synthetic fixtures for visual review. They are not risk approvals, not real limits and not account data.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        // Limits with numeric readout + meter.
        FotCard {
            Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                Text("Limits usage (fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                LimitRow("Per-trade risk", "0.50% of 2.00% limit used", "22% usage", 0.22f, FotTone.PRIMARY)
                LimitRow("Daily loss", "0.3% of 4.0% limit used", "8% usage", 0.08f, FotTone.PRIMARY)
                LimitRow("Drawdown", "4.0% of 10.0% limit used", "40% usage", 0.40f, FotTone.WARNING)
                Text("Numbers are demo fixtures. Real limit checks arrive with the Risk Engine (Phase 9).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        // Exposure heatmap with accessible table alternative.
        FotCard {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Exposure heatmap", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    FotFilterChip(
                        text = if (tableView) "Heatmap view" else "Table view",
                        selected = tableView,
                        onClick = { tableView = !tableView },
                        testTag = "risk_heatmap_toggle",
                    )
                }
                Spacer(Modifier.height(FotSpacing.xs))
                if (tableView) {
                    Column(modifier = Modifier.testTag("risk_exposure_table")) {
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text("BUCKET", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.weight(1f))
                            Text("EXPOSURE (FIXTURE)", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.weight(1.3f))
                            Text("VERDICT", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.weight(0.9f))
                        }
                        cells.forEach { cell ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(cell.label, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                                Text(cell.exposure, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.weight(1.3f))
                                Row(modifier = Modifier.weight(0.9f)) { RiskVerdictBadge(cell.verdict) }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs), modifier = Modifier.testTag("risk_exposure_heatmap")) {
                        cells.chunked(2).forEach { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                                pair.forEach { cell ->
                                    val tone = when (cell.verdict) {
                                        RiskVerdict.PASS -> FotTone.BULL
                                        RiskVerdict.WARNING -> FotTone.WARNING
                                        RiskVerdict.BLOCKED -> FotTone.DANGER
                                        RiskVerdict.UNKNOWN -> FotTone.UNKNOWN
                                    }
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(FotRadii.control),
                                        color = tone.color().copy(alpha = 0.08f),
                                        border = BorderStroke(1.dp, tone.color().copy(alpha = 0.4f)),
                                    ) {
                                        Column(modifier = Modifier.padding(FotSpacing.sm)) {
                                            Text(cell.label, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                            Text(cell.bucket, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                                            Spacer(Modifier.height(4.dp))
                                            Text(cell.exposure, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                            Spacer(Modifier.height(4.dp))
                                            RiskVerdictBadge(cell.verdict)
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Text("UNKNOWN is shown as UNKNOWN, never green. BLOCKED cells have no override action.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        // Veto / warning feed.
        FotCard {
            Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                Text("Veto & warning feed (fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                FeedRow("SIG-DEMO-004", "BTC/USD short blocked: signal invalidated.", RiskVerdict.BLOCKED)
                FeedRow("SIG-DEMO-003", "NAS100 candidate unknown: no risk check exists yet.", RiskVerdict.UNKNOWN)
                FeedRow("SIG-DEMO-002", "XAU/USD long warning: entry requires a retest.", RiskVerdict.WARNING)
                FeedRow("SIG-DEMO-001", "EUR/USD long: fixture PASS, requires fresh Gate 2 before any order.", RiskVerdict.PASS)
            }
        }

        FotRiskPanel(assessment = assessment, title = "Latest assessment (fixture)")

        // Kill switches.
        FotCard {
            Column {
                Text("Kill switches", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotBadge("SERVER-CONTROLLED · NOT_CONFIGURED", FotTone.UNKNOWN)
                Spacer(Modifier.height(FotSpacing.xs))
                Text(
                    "Kill switches are role-gated on the backend (D13-08 UNDECIDED). The app cannot flip them. Local placeholder state: simulated trading disabled, cloud AI disabled, broker adapters disabled.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(FotSpacing.xs))
                FotButton(text = "Kill switch (server-side only)", onClick = {}, variant = FotButtonVariant.DESTRUCTIVE, enabled = false, modifier = Modifier.fillMaxWidth())
                Text("Disabled on device by design. No backend exists in Phase 2.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
        }

        // Data quality.
        FotCard {
            Column {
                Text("Data freshness inputs", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Demo feed", "Fresh · ${SyntheticFixtures.AS_OF_LABEL}", mono = false)
                FotKeyValueRow("BTC/USD demo quote", "STALE — dependent checks must fail closed", valueColor = colors.warning, mono = false)
                FotKeyValueRow("Economic calendar", "NOT_CONFIGURED — event risk unknown", valueColor = colors.unknown, mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Freshness gates for risk rules arrive with the Risk Engine in Phase 9.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
    }
}

@Composable
private fun LimitRow(label: String, detail: String, usage: String, fraction: Float, tone: FotTone) {
    val colors = FotTheme.tokens.colors
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
            Text(usage, style = FotTextStyles.numericSmall, color = colors.textPrimary)
        }
        Spacer(Modifier.height(2.dp))
        Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Spacer(Modifier.height(4.dp))
        FotMeter(fraction = fraction, tone = tone)
    }
}

@Composable
private fun FeedRow(id: String, text: String, verdict: RiskVerdict) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Text(id, style = FotTextStyles.numericSmall, color = FotTheme.tokens.colors.accent, modifier = Modifier.width(92.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = FotTheme.tokens.colors.textSecondary, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(4.dp))
        RiskVerdictBadge(verdict)
    }
}

/**
 * SCR-21 Learning and Memory Center. Memory candidates stay unvalidated; AI never rewrites
 * history. Experiments and decision-quality reviews need Phases 10 and 13.
 */
@Composable
fun LearningMemoryScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    var tabIndex by remember { mutableStateOf(0) }
    val tabs = listOf("Memory", "Experiments", "Decision quality")

    FotStatefulScrollScreen(
        title = "Learning and Memory Center",
        subtitle = "Unvalidated observations · provenance first",
        state = state,
        onBack = onBack,
        emptyTitle = "No memories yet",
        emptyMessage = "Validated memories appear only after the learning pipeline exists (Phase 13). Observations stay candidates until validated.",
        unavailableReason = "Learning service is NOT_CONFIGURED (Phase 13). Deterministic fixtures remain readable.",
        loadingLabels = listOf("Memory records", "Provenance"),
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Cached read-only view. New learning jobs are disabled.", FotTone.WARNING)
        }
        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "learning_tab")
        when (tabIndex) {
            0 -> {
                FotCard(modifier = Modifier.testTag("learning_memory_notice")) {
                    Column {
                        Text("No validated memories yet", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text(
                            "Observations become candidates, then require support, provenance and statistical validation before they count as memory. All records below are unvalidated fixtures.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                MemoryRecordCard(
                    title = "Trend-pullback follow-through in demo London session",
                    kind = "Episodic candidate · fixture",
                    provenance = "SIG-DEMO-001 · 3 synthetic examples",
                    support = "Low support · not statistically validated",
                )
                MemoryRecordCard(
                    title = "Range-edge sweeps fail back inside the demo range",
                    kind = "Strategy memory candidate · fixture",
                    provenance = "SIG-DEMO-002 · 2 synthetic examples",
                    support = "Conflicting evidence · drift not assessed",
                )
                FotButton(text = "Delete / retain memory", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
                Text("Retention controls disabled: D13-18 UNDECIDED and no memory service exists.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            1 -> {
                FotEmptyState(
                    title = "No learning experiments",
                    message = "Learning experiments require validated memories and closed trades. They arrive in Phase 13 after virtual trading (Phase 10) and backtesting (Phase 12).",
                    modifier = Modifier.testTag("learning_experiments_empty"),
                )
            }
            else -> {
                FotCard {
                    Column {
                        Text("Decision quality vs outcome", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotBadge("INSUFFICIENT DATA — 0 CLOSED TRADES", FotTone.UNKNOWN)
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text(
                            "No closed virtual trades exist in Phase 2, so process-quality review, calibration and hindsight checks are not shown. No sample statistics are fabricated.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
                FotButton(text = "Open Decision Replay", onClick = {}, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
                Text("Replay links appear on each memory record after Phase 13.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
        }
    }
}

@Composable
private fun MemoryRecordCard(title: String, kind: String, provenance: String, support: String) {
    val colors = FotTheme.tokens.colors
    FotCard(padding = FotSpacing.sm) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                FotBadge("UNVALIDATED", FotTone.UNKNOWN)
            }
            Spacer(Modifier.height(2.dp))
            Text(kind, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Provenance", provenance, mono = false)
            FotKeyValueRow("Support", support, mono = false)
            Spacer(Modifier.height(4.dp))
            Text("Candidate memory cannot overwrite history or promote a strategy.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

/**
 * SCR-22 Decision Replay. Mockup of the as-of reconstruction with a separate forward-outcome
 * view. Real replay (hash-verified snapshots, leakage tests) arrives in Phase 13.
 */
@Composable
fun DecisionReplayScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    val signal = SyntheticFixtures.signal("SIG-DEMO-001")
    val steps = listOf(
        "00:00 UTC" to "Context snapshot sealed (fixture) — candles, feed freshness, instrument metadata",
        "00:02 UTC" to "Evidence captured (fixture) — structure, session, divergence, missing calendar",
        "00:04 UTC" to "Strategy selection (fixture) — Trend pullback v1.3.0-demo eligible; conflict check not run",
        "00:05 UTC" to "Decision + risk (fixture) — ENTER / ACTIVE / PASS fixture, plan draft created",
    )
    var stepIndex by remember { mutableStateOf(2) }
    var tabIndex by remember { mutableStateOf(0) }
    val tabs = listOf("Market", "Evidence", "Risk", "Signal", "Orders", "Outcome")

    FotStatefulScrollScreen(
        title = "Decision Replay",
        subtitle = "As-of reconstruction mockup · forward outcome separated",
        state = state,
        onBack = onBack,
        emptyTitle = "No replayable snapshot",
        emptyMessage = "Replay needs recorded artifacts (snapshot, evidence, strategy, risk, signal, order events). None are stored in Phase 2.",
        unavailableReason = "Replay store NOT_CONFIGURED (Phase 13). Hash and manifest fixtures are static demo labels.",
        loadingLabels = listOf("Replay timeline", "As-of panels", "Integrity"),
        actions = { FotBadge("D13-FREE · DEMO", FotTone.INFO) },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Cached replay mockup only — integrity cannot be verified without the replay store.", FotTone.WARNING)
        }
        FotCard(modifier = Modifier.testTag("replay_asof_banner")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("AS-OF CUTOFF", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                    Spacer(Modifier.weight(1f))
                    FotBadge("INTEGRITY NOT VERIFIED", FotTone.UNKNOWN)
                }
                Spacer(Modifier.height(4.dp))
                Text("15 Dec 2026 · 00:05 UTC (fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Replay reconstruction is not implemented (Phase 13). This mockup uses static demo fixtures. No future candle or outcome is shown in the as-of panels.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Snapshot hash", "demo-hash-0000 · not verified")
                FotKeyValueRow("Manifest", "fixture-manifest-v0")
            }
        }

        // Timeline (ordered list of steps).
        FotCard {
            Column {
                Text("Replay timeline", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                steps.forEachIndexed { index, (time, detail) ->
                    val selected = index == stepIndex
                    Surface(
                        onClick = { stepIndex = index },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).testTag("replay_step_$index"),
                        color = if (selected) colors.accent.copy(alpha = 0.12f) else Color.Transparent,
                        shape = RoundedCornerShape(FotRadii.control),
                        border = BorderStroke(1.dp, if (selected) colors.accent.copy(alpha = 0.5f) else colors.borderSubtle),
                    ) {
                        Row(modifier = Modifier.padding(FotSpacing.xs), verticalAlignment = Alignment.Top) {
                            Text("${index + 1}", style = FotTextStyles.numericSmall, color = colors.accent, modifier = Modifier.width(18.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(time, style = MaterialTheme.typography.labelSmall, color = colors.accent)
                                Text(detail, style = MaterialTheme.typography.bodySmall, color = if (selected) colors.textPrimary else colors.textSecondary)
                            }
                            if (selected) FotBadge("VIEWING", FotTone.PRIMARY)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("Selected step: ${steps[stepIndex].first} · fixture. Playback controls are static in Phase 2.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
        }

        // Panel tabs.
        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "replay_tab")
        when (tabIndex) {
            0 -> {
                val all = SyntheticFixtures.candles(signal.instrument, Timeframe.H1, 120)
                val cutoff = all.take(72)
                FotCard {
                    Column {
                        Text("Market snapshot · H1 demo series clipped at cutoff", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotCandlePreview(
                            series = ChartSeries(signal.instrument.id, Timeframe.H1, cutoff, "Synthetic demo feed · as-of cutoff 72 bars", SyntheticFixtures.AS_OF_EPOCH_MS),
                            chartHeight = 190.dp,
                            maxBars = 48,
                            showCaption = false,
                        )
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Bars available at cutoff", "72 synthetic H1 bars (fixture)", mono = false)
                        FotKeyValueRow("Data quality", "Fresh demo · economic calendar MISSING", mono = false)
                        Spacer(Modifier.height(4.dp))
                        Text("No data after the cutoff is passed to this panel. The table alternative is available in the full chart screen.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
            }
            1 -> FotCard {
                Column {
                    Text("Evidence at decision time", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Spacer(Modifier.height(FotSpacing.xs))
                    FotEvidencePanel(SyntheticFixtures.evidence(signal.id))
                }
            }
            2 -> FotRiskPanel(SyntheticFixtures.riskAssessment(signal), title = "Risk at decision time (fixture)")
            3 -> FotCard {
                Column {
                    Text("Signal state at cutoff", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Spacer(Modifier.height(FotSpacing.xs))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                        Text("${signal.instrument.symbol} ${signal.timeframe.label}", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        DirectionBadge(signal.direction)
                    }
                    Spacer(Modifier.height(FotSpacing.xs))
                    Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                        SignalDecisionBadge(signal.decision)
                        SignalStatusBadge(signal.status)
                        RiskVerdictBadge(signal.risk)
                    }
                    Spacer(Modifier.height(FotSpacing.xs))
                    Text(signal.summary, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    Spacer(Modifier.height(FotSpacing.xs))
                    FotKeyValueRow("Signal version", "v${signal.amendmentVersion} · fixture")
                    FotKeyValueRow("Published", signal.publishedLabel, mono = false)
                }
            }
            4 -> FotCard {
                Column {
                    Text("Orders & events at cutoff", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Spacer(Modifier.height(FotSpacing.xs))
                    FotKeyValueRow("Orders linked at cutoff", "None — order creation is Phase 10", mono = false)
                    FotKeyValueRow("Plan draft", "Fixture draft; not risk-approved", mono = false)
                    Spacer(Modifier.height(FotSpacing.xs))
                    Text("Phase 2 never places a virtual or broker order. No order event exists in the replay fixture.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
            else -> {
                FotCard(modifier = Modifier.testTag("replay_outcome_separated"), borderColor = colors.warning.copy(alpha = 0.45f), background = colors.warning.copy(alpha = 0.05f)) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Forward outcome", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                            FotBadge("NOT KNOWN AT DECISION TIME", FotTone.WARNING)
                        }
                        Spacer(Modifier.height(FotSpacing.xs))
                        Text(
                            "Outcome data is stored and displayed separately, after the cutoff. It is never visible to the decision reconstruction. No outcome fixture is shown because no closed virtual trades exist in Phase 2.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Spacer(Modifier.height(FotSpacing.xs))
                        FotKeyValueRow("Outcome", "Not available", valueColor = colors.textSecondary)
                        FotKeyValueRow("Leakage guard", "Design contract only — tested in Phase 13")
                    }
                }
            }
        }
        FotTag("DEMO REPLAY MOCKUP · PHASE 13 REQUIRED")
    }
}
