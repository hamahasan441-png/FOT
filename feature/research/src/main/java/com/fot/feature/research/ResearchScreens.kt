package com.fot.feature.research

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
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMetricTile
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotSegmentedTabs
import com.fot.core.designsystem.components.FotStatefulScrollScreen
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.FotDataState

/**
 * SCR-10 Quant Research. Projects, datasets, experiments and job queue. No research backend
 * exists (D13-08 UNDECIDED, Phase 12): job creation is disabled and dataset rows are synthetic.
 */
@Composable
fun QuantResearchScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
    onOpenBacktesting: () -> Unit = {},
    onRetry: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    FotStatefulScrollScreen(
        title = "Quant Research",
        subtitle = "Projects, datasets and experiments · no backend",
        state = state,
        onBack = onBack,
        onRetry = onRetry,
        emptyTitle = "No research projects",
        emptyMessage = "Research projects require the research job service and licensed datasets (Phase 12, D13-04/D13-08 UNDECIDED).",
        unavailableReason = "Quant research UNAVAILABLE. Research service and backend NOT_CONFIGURED (D13-08, Phase 12).",
        loadingLabels = listOf("Projects", "Datasets & experiments"),
        actions = { FotTag("DEMO") },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Offline — cached demo project data. New remote jobs and queue actions are disabled.", FotTone.WARNING)
        }
        FotCard(modifier = Modifier.testTag("research_project_card")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Demo research project (synthetic)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    FotBadge("FIXTURE", FotTone.UNKNOWN)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Layout fixture only. No research job, notebook or backtest has run.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Experiments", "0 recorded")
                FotKeyValueRow("Notebooks / jobs", "NOT_CONFIGURED")
                FotKeyValueRow("Reproducibility manifest", "None — no run exists")
            }
        }

        FotCard {
            Column {
                Text("Datasets & coverage", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Synthetic demo series", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text("Generated bars for layout & renderer benchmarks. Not licensed market data.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                    FotBadge("SYNTHETIC", FotTone.INFO)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Licensed historical data", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text("No provider selected (D13-03/D13-04 UNDECIDED). Dukascopy stays blocked pending a written licence.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                    FotBadge("NOT_CONFIGURED", FotTone.UNKNOWN)
                }
            }
        }

        FotCard {
            Column {
                Text("Job queue", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Queue", "NOT_CONFIGURED · no backend (D13-08)", valueColor = colors.unknown, mono = false)
                FotKeyValueRow("Running jobs", "0")
                FotKeyValueRow("Failed jobs", "0")
                FotKeyValueRow("Job logs", "Not available")
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Failed jobs will show an error, log link and retry policy and will never be silently dropped (Phase 12).", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        FotEmptyState(
            title = "No experiments yet",
            message = "Create a project and dataset first. Experiment creation requires the research service (Phase 12).",
            modifier = Modifier.testTag("research_experiments_empty"),
        )
        FotButton(text = "New experiment", onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth())
        Text("New experiment disabled: research service and backend are NOT_CONFIGURED (D13-08 UNDECIDED, Phase 12).", style = MaterialTheme.typography.bodySmall, color = colors.warning)
        FotButton(text = "Open Backtesting Workspace", onClick = onOpenBacktesting, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, modifier = Modifier.fillMaxWidth())
        Text("Demo fixtures only. No licensed dataset, experiment or reproducibility claim exists in Phase 2.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

/**
 * SCR-11 Backtesting Workspace. Stepper mockup with disabled run/actions and honest
 * NOT AVAILABLE results. Backtesting engine and backend arrive in Phase 12.
 */
@Composable
fun BacktestingWorkspaceScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    var tabIndex by remember { mutableStateOf(0) }
    val tabs = listOf("Equity", "Metrics", "Trades", "Log")
    FotStatefulScrollScreen(
        title = "Backtesting Workspace",
        subtitle = "Configure & inspect walk-forward simulations · not configured",
        state = state,
        onBack = onBack,
        emptyTitle = "No run selected",
        emptyMessage = "Configure a dataset, strategy and cost model to start. The research engine does not exist in Phase 2 (Phase 12).",
        unavailableReason = "Backtesting UNAVAILABLE. Research engine and backend NOT_CONFIGURED (D13-08, Phase 12).",
        loadingLabels = listOf("Run configuration", "Results & manifest"),
        actions = { FotTag("DEMO LAYOUT") },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Offline — configuration drafts are local only. Runs require the backend.", FotTone.WARNING)
        }
        FotCard(modifier = Modifier.testTag("backtest_stepper")) {
            Column {
                Text("Run configuration (fixture)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                listOf(
                    "1  Data" to "Synthetic demo series · 180 bars per symbol · no licensed dataset",
                    "2  Strategy" to "Trend pullback v1.3.0-demo · fixture only, no validated rules",
                    "3  Costs & rules" to "Fixture defaults · fill/cost assumptions UNDECIDED (D13-20)",
                    "4  Run" to "NOT_CONFIGURED · blocked",
                    "5  Results" to "Not available",
                ).forEach { (title, detail) ->
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.width(112.dp))
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                    FotButton(text = "Run backtest", onClick = {}, enabled = false, modifier = Modifier.weight(1f), testTag = "run_backtest_button")
                    FotButton(text = "Cancel", onClick = {}, variant = FotButtonVariant.SECONDARY, enabled = false, modifier = Modifier.weight(1f))
                }
                Text("Run disabled: backtest engine NOT_CONFIGURED (Phase 12); backend NOT_CONFIGURED (D13-08).", style = MaterialTheme.typography.bodySmall, color = colors.warning)
            }
        }

        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "backtest_tab")
        when (tabIndex) {
            0 -> FotEmptyState(
                title = "Equity curve not available",
                message = "No run exists. Backtest charts, drawdown and walk-forward splits appear after the Phase 12 engine runs.",
                modifier = Modifier.testTag("backtest_equity_empty"),
            )
            1 -> FotCard {
                Column {
                    Text("Metrics", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Spacer(Modifier.height(FotSpacing.xs))
                    FotKeyValueRow("Total return", "—", valueColor = colors.textSecondary)
                    FotKeyValueRow("Max drawdown", "—", valueColor = colors.textSecondary)
                    FotKeyValueRow("Profit factor", "—", valueColor = colors.textSecondary)
                    FotKeyValueRow("Sample size", "0 trades")
                    Spacer(Modifier.height(FotSpacing.xs))
                    Text("Missing metrics are shown as NOT AVAILABLE, never as zero performance.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
            2 -> FotEmptyState(
                title = "No trades",
                message = "Trade list and bar-by-bar replay appear after a completed Phase 12 run.",
                modifier = Modifier.testTag("backtest_trades_empty"),
            )
            else -> FotCard {
                Column {
                    Text("Run log & manifest", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Spacer(Modifier.height(FotSpacing.xs))
                    FotKeyValueRow("Log", "No run — nothing logged")
                    FotKeyValueRow("Reproducibility manifest", "None — no run exists")
                    FotKeyValueRow("Look-ahead guard", "Not implemented (Phase 12)")
                    FotKeyValueRow("Cost / fill model", "UNDECIDED (D13-20)")
                    Spacer(Modifier.height(FotSpacing.xs))
                    Text("Validation errors will appear beside fields; run failures will show stage and safe retry. No backtest has run in Phase 2.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
        }
        FotTag("BACKTEST MOCKUP · PHASE 12 REQUIRED")
    }
}

/**
 * SCR-16 Performance Analytics. No closed trades exist in Phase 2, so sample-size requirements
 * block every ratio and chart. Values are shown as unavailable, not zero.
 */
@Composable
fun PerformanceAnalyticsScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
    onOpenBacktesting: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    var tabIndex by remember { mutableStateOf(0) }
    val tabs = listOf("Equity", "Breakdown", "Distribution", "Calibration")
    FotStatefulScrollScreen(
        title = "Performance Analytics",
        subtitle = "Simulated performance · insufficient sample",
        state = state,
        onBack = onBack,
        emptyTitle = "Not enough closed trades",
        emptyMessage = "Performance metrics need a meaningful sample of closed virtual trades. Phase 2 has no trading history (Phase 10 required).",
        unavailableReason = "Performance analytics UNAVAILABLE. No virtual ledger exists (Phase 10).",
        loadingLabels = listOf("KPI row", "Performance charts"),
        actions = { FotTag("DEMO") },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Cached snapshot as of ${SyntheticFixtures.AS_OF_LABEL}. Recalculation requires the backend and is disabled.", FotTone.WARNING)
        }
        FotNoticeStrip("SAMPLE FIXTURE · NOT TRADING RESULTS. No performance statistics are generated because zero closed trades exist.", FotTone.WARNING)
        FotCard {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sample size", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    FotBadge("INSUFFICIENT", FotTone.UNKNOWN)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                    FotMetricTile("Closed trades", "0", note = "Minimum sample applies.", modifier = Modifier.weight(1f))
                    FotMetricTile("Out-of-sample outcomes", "0", note = "≥200 needed for win probability.", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                    FotMetricTile("Expectancy", "—", note = "Not enough closed trades.", modifier = Modifier.weight(1f))
                    FotMetricTile("Profit factor", "—", note = "Not enough closed trades.", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                    FotMetricTile("Hit rate", "—", note = "Not enough closed trades.", modifier = Modifier.weight(1f))
                    FotMetricTile("Max drawdown", "—", note = "Not enough closed trades.", modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Ratios stay hidden until the sample-size requirement is met. No placeholder zero or fabricated curve is shown.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        FotSegmentedTabs(tabs = tabs, selectedIndex = tabIndex, onSelect = { tabIndex = it }, testTagPrefix = "performance_tab")
        when (tabIndex) {
            0 -> FotEmptyState(
                title = "Equity & drawdown chart not available",
                message = "An equity curve needs closed trades and a virtual ledger. Neither exists in Phase 2 (Phase 10 required).",
                modifier = Modifier.testTag("performance_equity_empty"),
            )
            1 -> FotEmptyState(
                title = "No breakdown yet",
                message = "Breakdowns by instrument, session and regime appear after enough closed virtual trades exist. No sample data is fabricated.",
                modifier = Modifier.testTag("performance_breakdown_empty"),
            )
            2 -> FotEmptyState(
                title = "No distribution yet",
                message = "Win/loss and R-multiple distributions need a meaningful sample of closed trades.",
                modifier = Modifier.testTag("performance_distribution_empty"),
            )
            else -> FotCard {
                Column {
                    Text("Calibration", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Spacer(Modifier.height(FotSpacing.xs))
                    FotBadge("PROBABILITY WITHHELD", FotTone.UNKNOWN)
                    Spacer(Modifier.height(FotSpacing.xs))
                    Text(
                        "Calibrated win probability is shown only after at least 200 out-of-sample outcomes. Current count: 0. The app never displays an uncalibrated score as a probability.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(FotSpacing.xs))
                    FotKeyValueRow("Calibration method", "Not defined (Phase 13)")
                    FotKeyValueRow("Reliability diagram", "Not available")
                }
            }
        }
        FotButton(text = "Open Backtesting Workspace", onClick = onOpenBacktesting, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, modifier = Modifier.fillMaxWidth())
        Text("Performance analytics is a Phase 2 layout mockup. It reads no real account and claims no trading results.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
    }
}

@Suppress("unused")
private val unusedNumeric = FotTextStyles.numericSmall
