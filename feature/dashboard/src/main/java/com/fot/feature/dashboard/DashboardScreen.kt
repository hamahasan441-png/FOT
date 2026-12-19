package com.fot.feature.dashboard

import com.fot.core.designsystem.theme.FotWidthClass
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fot.core.common.FotLabels
import com.fot.core.designsystem.chart.FotSparkline
import com.fot.core.designsystem.components.DirectionBadge
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotConnectionBadge
import com.fot.core.designsystem.components.FotDemoStrip
import com.fot.core.designsystem.components.FotFreshnessBadge
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotMarketWatchRow
import com.fot.core.designsystem.components.FotMetricTile
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotScreenHeader
import com.fot.core.designsystem.components.FotSectionHeader
import com.fot.core.designsystem.components.FotSkeletonCard
import com.fot.core.designsystem.components.FotStateHost
import com.fot.core.designsystem.components.FotSyntheticBadge
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.RiskVerdictBadge
import com.fot.core.designsystem.components.SignalDecisionBadge
import com.fot.core.designsystem.components.SignalStatusBadge
import com.fot.core.designsystem.components.VenueBadge
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.ConnectionState
import com.fot.core.model.DataFreshness
import com.fot.core.model.FotDataState
import com.fot.core.model.Instrument
import com.fot.core.model.SignalSummary
import com.fot.core.model.Venue
import com.fot.core.model.WatchlistRow

/**
 * SCR-01 Main Dashboard. Phone-first (D13-13 UNDECIDED): single column below 840dp,
 * two-column summary grid on larger screens. All values are DEMO / SYNTHETIC fixtures.
 */
@Composable
fun DashboardScreen(
    state: FotDataState = FotDataState.CONTENT,
    onOpenWorkspace: (Instrument) -> Unit = {},
    onOpenMarketWatch: () -> Unit = {},
    onOpenSignals: () -> Unit = {},
    onOpenSignal: (String) -> Unit = {},
    onOpenRisk: () -> Unit = {},
    onOpenVirtual: () -> Unit = {},
    onRefresh: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    val signals = SyntheticFixtures.signals()
    val watchlist = SyntheticFixtures.watchlist(offline = state == FotDataState.OFFLINE, stale = state == FotDataState.STALE)
    val feed = SyntheticFixtures.feedStatus(
        freshness = when (state) {
            FotDataState.OFFLINE -> DataFreshness.STALE
            FotDataState.STALE -> DataFreshness.STALE
            else -> DataFreshness.FRESH
        },
        connection = if (state == FotDataState.OFFLINE) ConnectionState.OFFLINE else ConnectionState.SYNTHETIC,
    )

    Column(modifier = Modifier.fillMaxSize().background(colors.canvas)) {
        FotScreenHeader(
            title = "Main Dashboard",
            subtitle = "Evidence-first overview · demo session",
            actions = {
                FotIconButton(icon = Icons.Filled.Refresh, contentDescription = "Refresh dashboard", onClick = onRefresh, testTag = "dashboard_refresh")
            },
        )
        Column(modifier = Modifier.padding(horizontal = FotSpacing.md)) {
            FotDemoStrip()
        }
        Spacer(Modifier.height(FotSpacing.xs))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FotSpacing.md)
                .padding(bottom = FotSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
        ) {
            FotStateHost(
                state = state,
                emptyTitle = "Nothing to show yet",
                emptyMessage = "Add an instrument to a watchlist, or open Market Watch to start exploring the demo data.",
                emptyActionLabel = "Open Market Watch",
                onEmptyAction = onOpenMarketWatch,
                unavailableReason = "Dashboard data is unavailable in Phase 2. No live feed is connected.",
                onRetry = onRefresh,
                loading = {
                    Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                        FotSkeletonCard("Data health summary", lines = 3)
                        FotSkeletonCard("Active signals", lines = 3)
                        FotSkeletonCard("Watchlist preview", lines = 3)
                    }
                },
                content = { degraded ->
                    DashboardContent(
                        degraded = degraded,
                        signals = signals,
                        watchlist = watchlist,
                        feedConnection = feed.connection,
                        feedFreshness = feed.freshness,
                        onOpenWorkspace = onOpenWorkspace,
                        onOpenMarketWatch = onOpenMarketWatch,
                        onOpenSignals = onOpenSignals,
                        onOpenSignal = onOpenSignal,
                        onOpenRisk = onOpenRisk,
                        onOpenVirtual = onOpenVirtual,
                    )
                },
            )
        }
    }
}

@Composable
private fun DashboardContent(
    degraded: Boolean,
    signals: List<SignalSummary>,
    watchlist: List<WatchlistRow>,
    feedConnection: ConnectionState,
    feedFreshness: DataFreshness,
    onOpenWorkspace: (Instrument) -> Unit,
    onOpenMarketWatch: () -> Unit,
    onOpenSignals: () -> Unit,
    onOpenSignal: (String) -> Unit,
    onOpenRisk: () -> Unit,
    onOpenVirtual: () -> Unit,
) {
    val colors = FotTheme.tokens.colors
    val activeSignals = signals.filter { it.status == com.fot.core.model.SignalStatus.ACTIVE || it.status == com.fot.core.model.SignalStatus.TRIGGERED }
    val attention = signals.filter { it.risk == com.fot.core.model.RiskVerdict.UNKNOWN || it.risk == com.fot.core.model.RiskVerdict.BLOCKED }

    // Market-status strip: every status is text + badge, no colour-only meaning.
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FotFreshnessBadge(feedFreshness)
        FotConnectionBadge(feedConnection)
        FotTag("DEMO session")
    }

    if (degraded) {
        FotNoticeStrip(
            text = "Cached demo view — values below are as of ${SyntheticFixtures.AS_OF_LABEL}. Live tiles are UNAVAILABLE.",
            tone = FotTone.WARNING,
        )
    }

    // Items needing attention.
    FotSectionHeader(title = "Needs attention", eyebrow = "Review queue")
    FotCard(modifier = Modifier.testTag("attention_card"), borderColor = colors.warning.copy(alpha = 0.4f), background = colors.warning.copy(alpha = 0.05f)) {
        Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Backend not configured", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                FotBadge("NOT_CONFIGURED", FotTone.UNKNOWN, icon = Icons.Filled.Info)
            }
            Text(
                "No backend endpoint exists (D13-08 UNDECIDED). Sign-in, cloud sync, AI and broker features stay disabled.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Chart renderer", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                FotBadge("UNDECIDED", FotTone.UNKNOWN, icon = Icons.Filled.Info)
            }
            Text(
                "D13-05 is UNDECIDED. The workspace shows a renderer-neutral preview only.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (attention.isNotEmpty()) {
                val blocked = attention.first()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${blocked.instrument.symbol} · ${blocked.status.label}", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    RiskVerdictBadge(blocked.risk)
                }
                Text(
                    "Excluded from actionable signals. ${blocked.summary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }

    // Summary tiles.
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val wide = FotWidthClass.forWidth(maxWidth).atLeast(FotWidthClass.EXPANDED)
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                DashboardSummaryColumn(
                    modifier = Modifier.weight(1f),
                    activeSignals = activeSignals,
                    watchlist = watchlist,
                    onOpenWorkspace = onOpenWorkspace,
                    onOpenMarketWatch = onOpenMarketWatch,
                    onOpenSignals = onOpenSignals,
                    onOpenSignal = onOpenSignal,
                    onOpenRisk = onOpenRisk,
                    onOpenVirtual = onOpenVirtual,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                    RegimeAndHealth(onOpenRisk = onOpenRisk)
                    VirtualExposure(onOpenVirtual = onOpenVirtual)
                    QuickActions(onOpenWorkspace = { onOpenWorkspace(SyntheticFixtures.defaultInstrument) }, onOpenSignals = onOpenSignals)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                DashboardSummaryColumn(
                    modifier = Modifier.fillMaxWidth(),
                    activeSignals = activeSignals,
                    watchlist = watchlist,
                    onOpenWorkspace = onOpenWorkspace,
                    onOpenMarketWatch = onOpenMarketWatch,
                    onOpenSignals = onOpenSignals,
                    onOpenSignal = onOpenSignal,
                    onOpenRisk = onOpenRisk,
                    onOpenVirtual = onOpenVirtual,
                )
                RegimeAndHealth(onOpenRisk = onOpenRisk)
                VirtualExposure(onOpenVirtual = onOpenVirtual)
                QuickActions(onOpenWorkspace = { onOpenWorkspace(SyntheticFixtures.defaultInstrument) }, onOpenSignals = onOpenSignals)
            }
        }
    }
}

@Composable
private fun DashboardSummaryColumn(
    modifier: Modifier,
    activeSignals: List<SignalSummary>,
    watchlist: List<WatchlistRow>,
    onOpenWorkspace: (Instrument) -> Unit,
    onOpenMarketWatch: () -> Unit,
    onOpenSignals: () -> Unit,
    onOpenSignal: (String) -> Unit,
    onOpenRisk: () -> Unit,
    onOpenVirtual: () -> Unit,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
            FotMetricTile(
                label = "Active demo signals",
                value = activeSignals.size.toString(),
                delta = "2 actionable · demo",
                deltaTone = FotTone.BULL,
                note = "Excludes expired, invalidated and blocked entries.",
                modifier = Modifier.weight(1f).testTag("metric_active_signals"),
            )
            FotMetricTile(
                label = "Demo equity",
                value = SyntheticFixtures.virtualAccount.equityLabel,
                delta = "+$412.50 · fixture",
                deltaTone = FotTone.BULL,
                note = "Synthetic balance, not trading results.",
                modifier = Modifier.weight(1f).testTag("metric_demo_equity"),
            )
        }

        // Active signal cards.
        FotSectionHeader(
            title = "Active signals",
            eyebrow = "Demo signals",
            trailing = {
                FotButton(text = "View all", onClick = onOpenSignals, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
            },
        )
        activeSignals.forEach { signal ->
            DashboardSignalCard(signal = signal, onClick = { onOpenSignal(signal.id) })
        }

        // Watchlist preview.
        FotSectionHeader(
            title = "Market Watch",
            eyebrow = "Watchlist preview",
            trailing = {
                FotButton(text = "Open", onClick = onOpenMarketWatch, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
            },
        )
        FotCard(padding = 6.dp, modifier = Modifier.testTag("dashboard_watchlist")) {
            Column {
                watchlist.take(3).forEach { row ->
                    FotMarketWatchRow(row = row, onClick = { onOpenWorkspace(row.instrument) })
                }
            }
        }
    }
}

@Composable
private fun DashboardSignalCard(signal: SignalSummary, onClick: () -> Unit) {
    val colors = FotTheme.tokens.colors
    FotCard(onClick = onClick, modifier = Modifier.testTag("dashboard_signal_${signal.id}")) {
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
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                SignalStatusBadge(signal.status)
                RiskVerdictBadge(signal.risk)
                if (signal.preliminary) FotBadge("PRELIMINARY", FotTone.UNKNOWN)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Text(signal.summary, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${signal.timeframe.label} · ${signal.strategyName} ${signal.strategyVersion}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                    modifier = Modifier.weight(1f),
                )
                FotSparkline(
                    values = SyntheticFixtures.candles(signal.instrument, signal.timeframe, 36).map { it.close },
                    modifier = Modifier.width(72.dp).height(24.dp),
                    tone = if (signal.direction == com.fot.core.model.Direction.LONG) FotTheme.tokens.chart.upCandle else FotTheme.tokens.chart.downCandle,
                )
            }
        }
    }
}

@Composable
private fun RegimeAndHealth(onOpenRisk: () -> Unit) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = Modifier.testTag("regime_health_card")) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Regime & data health", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                FotButton(text = "Risk", onClick = onOpenRisk, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                FotBadge("Trend · expanding", FotTone.INFO, icon = Icons.Filled.ShowChart)
                FotBadge("Volatility: normal (fixture)", FotTone.NEUTRAL)
            }
            Spacer(Modifier.height(FotSpacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                FotMetricTile("Regime (fixture)", "Trend", modifier = Modifier.weight(1f), note = "Synthetic classification.")
                FotMetricTile("Data health", "1 stale", deltaTone = FotTone.WARNING, modifier = Modifier.weight(1f), note = "BTC/USD demo feed is stale.")
            }
            Spacer(Modifier.height(FotSpacing.xs))
            VenueBadge(Venue.FOT_VIRTUAL)
            Spacer(Modifier.height(FotSpacing.xs))
            Text(
                "All analytics are demo fixtures. Deterministic analysis engines arrive in Phase 5.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun VirtualExposure(onOpenVirtual: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val account = SyntheticFixtures.virtualAccount
    FotCard(onClick = onOpenVirtual, modifier = Modifier.testTag("virtual_exposure_card")) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Virtual exposure", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                FotBadge("DEMO", FotTone.INFO)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            FotMetricTile(
                label = "Equity (demo)",
                value = account.equityLabel,
                delta = "+$412.50 · fixture",
                deltaTone = FotTone.BULL,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(FotSpacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                FotBadge("Balance $100,000.00", FotTone.NEUTRAL)
                FotBadge("Exposure $12,480.00", FotTone.NEUTRAL)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            VenueBadge(account.venue)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Synthetic demo balances. No real funds, no broker position.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@Composable
private fun QuickActions(onOpenWorkspace: () -> Unit, onOpenSignals: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
        FotButton(
            text = "Open Full Trading Workspace",
            onClick = onOpenWorkspace,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = Icons.Filled.ShowChart,
            testTag = "quick_open_workspace",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            FotButton(
                text = "Signals",
                onClick = onOpenSignals,
                variant = FotButtonVariant.SECONDARY,
                modifier = Modifier.weight(1f),
                leadingIcon = Icons.Filled.Notifications,
            )
            FotButton(
                text = "Virtual",
                onClick = {},
                variant = FotButtonVariant.SECONDARY,
                modifier = Modifier.weight(1f),
                leadingIcon = Icons.Filled.AccountBalance,
                enabled = false,
            )
        }
        Text(
            "No live trading. No real-money execution path exists.",
            style = MaterialTheme.typography.labelSmall,
            color = FotTheme.tokens.colors.textSecondary,
        )
    }
}

@Suppress("unused")
private val syntheticLabel = FotLabels.NO_LIVE_TRADING
