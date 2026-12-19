package com.fot.feature.workspace

import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.common.format.TimeFormatter
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import com.fot.core.charts.ChartOverlay
import com.fot.core.charts.ChartSeries
import com.fot.core.charts.OverlayKind
import com.fot.core.designsystem.chart.FotCandlePreview
import com.fot.core.designsystem.components.DirectionBadge
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotConnectionBadge
import com.fot.core.designsystem.components.FotDemoStrip
import com.fot.core.designsystem.components.FotEvidencePanel
import com.fot.core.designsystem.components.FotFreshnessBadge
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotInstrumentSelector
import com.fot.core.designsystem.components.FotIntelligenceCard
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMarketWatchRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotNotConfiguredCard
import com.fot.core.designsystem.components.FotRiskPanel
import com.fot.core.designsystem.components.FotScreenHeader
import com.fot.core.designsystem.components.FotSegmentedTabs
import com.fot.core.designsystem.components.FotSkeletonCard
import com.fot.core.designsystem.components.FotStateHost
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTimeframeSelector
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.FotTradePlanSummary
import com.fot.core.designsystem.components.RiskVerdictBadge
import com.fot.core.designsystem.components.SignalDecisionBadge
import com.fot.core.designsystem.components.SignalStatusBadge
import com.fot.core.designsystem.components.VenueBadge
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Candle
import com.fot.core.model.ConnectionState
import com.fot.core.model.DataFreshness
import com.fot.core.model.FotDataState
import com.fot.core.model.FotFormat
import com.fot.core.model.Hypothesis
import com.fot.core.model.Instrument
import com.fot.core.model.SignalSummary
import com.fot.core.model.Timeframe
import java.util.Locale

private val workspaceTimeframes = listOf(Timeframe.M5, Timeframe.M15, Timeframe.M30, Timeframe.H1, Timeframe.H4, Timeframe.D1)
private val bottomTabs = listOf("Orders", "Positions", "History", "Risk", "Events")

/**
 * SCR-02 Full Trading Workspace. Hosts the chain from market analysis to trade planning and
 * virtual account review in one context. All content is DEMO / SYNTHETIC fixture data.
 *
 * Responsive behaviour (D13-13 UNDECIDED):
 * - <600dp: stacked phone layout with chart, context tabs and scrollable panels.
 * - 600-1023dp: stacked layout with taller chart and two-column market watch access.
 * - >=1024dp: Market Watch (236dp) + Main Chart + right panel (360dp) + bottom workspace tabs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    state: FotDataState = FotDataState.CONTENT,
    initialInstrument: Instrument = SyntheticFixtures.defaultInstrument,
    initialTimeframe: Timeframe = Timeframe.H1,
    showDemoStrip: Boolean = true,
    onBack: (() -> Unit)? = null,
    onOpenMarketWatch: () -> Unit = {},
    onOpenChart: (Instrument, Timeframe) -> Unit = { _, _ -> },
    onOpenSignal: (String) -> Unit = {},
    onOpenSignals: () -> Unit = {},
    onOpenRisk: () -> Unit = {},
    onOpenOrder: (String) -> Unit = {},
    onOpenPosition: (String) -> Unit = {},
    onOpenReplay: () -> Unit = {},
    onRefresh: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    var instrument by remember(initialInstrument) { mutableStateOf(initialInstrument) }
    var timeframe by remember(initialTimeframe) { mutableStateOf(initialTimeframe) }
    var panelTab by remember { mutableStateOf(0) }
    var bottomTab by remember { mutableStateOf(0) }
    var hypothesisIndex by remember { mutableStateOf(0) }
    var showAllAgents by remember { mutableStateOf(false) }
    var showChartTable by remember { mutableStateOf(false) }
    var showWatchlistSheet by remember { mutableStateOf(false) }

    val signal = SyntheticFixtures.signals().firstOrNull { it.instrument.id == instrument.id && it.decision == com.fot.core.model.SignalDecision.ENTER }
        ?: SyntheticFixtures.signal("SIG-DEMO-001")
    val assessment = SyntheticFixtures.riskAssessment(signal)
    val plan = SyntheticFixtures.planDraft(signal)
    val overlays = buildList {
        if (signal.instrument.id == instrument.id) {
            add(ChartOverlay("entry", "ENTRY ${FotFormat.price(plan.entry, instrument.pricePrecision)}", plan.entry, OverlayKind.ENTRY))
            add(ChartOverlay("sl", "SL ${FotFormat.price(plan.stopLoss, instrument.pricePrecision)}", plan.stopLoss, OverlayKind.STOP_LOSS))
            add(ChartOverlay("tp1", "TP1 ${FotFormat.price(plan.takeProfit1, instrument.pricePrecision)}", plan.takeProfit1, OverlayKind.TAKE_PROFIT))
        }
    }
    val candles = remember(instrument.id, timeframe) { SyntheticFixtures.candles(instrument, timeframe, 150) }
    val degraded = state == FotDataState.OFFLINE || state == FotDataState.STALE

    Column(modifier = Modifier.fillMaxSize().background(colors.canvas)) {
        FotScreenHeader(
            title = "Trading Workspace",
            subtitle = "Analysis → Plan → Virtual review · demo",
            onBack = onBack,
            actions = {
                FotIconButton(icon = Icons.Filled.Refresh, contentDescription = "Refresh workspace", onClick = onRefresh)
            },
        )
        if (showDemoStrip && state != FotDataState.LOADING) {
            Column(modifier = Modifier.padding(horizontal = FotSpacing.md)) { FotDemoStrip() }
        }
        Spacer(Modifier.height(FotSpacing.xs))
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val widthClass = FotWidthClass.forWidth(maxWidth)
            val compact = widthClass == FotWidthClass.COMPACT
            val isExpanded = widthClass.atLeast(FotWidthClass.LARGE)
            Column(modifier = Modifier.fillMaxSize()) {
                WorkspaceGlobalHeader(
                    instrument = instrument,
                    timeframe = timeframe,
                    compact = compact,
                    onInstrumentSelected = { instrument = it },
                    onTimeframeSelected = { timeframe = it },
                    onOpenMarketWatch = { showWatchlistSheet = true },
                    degraded = degraded,
                )
                Spacer(Modifier.height(FotSpacing.xs))
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    FotStateHost(
                        state = state,
                        emptyTitle = "No instrument selected",
                        emptyMessage = "Choose a recent demo instrument or open Market Watch to load a chart context.",
                        emptyActionLabel = "Open Market Watch",
                        onEmptyAction = onOpenMarketWatch,
                        unavailableReason = "Workspace data is unavailable. No licensed feed is configured (D13-03/D13-04 UNDECIDED).",
                        onRetry = onRefresh,
                        loading = {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = FotSpacing.md),
                                verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
                            ) {
                                FotSkeletonCard("Main chart loading", lines = 5)
                                FotSkeletonCard("Intelligence and plan panels", lines = 4)
                            }
                        },
                        content = { isDegraded ->
                            if (isExpanded) {
                                ExpandedWorkspace(
                                    instrument = instrument,
                                    timeframe = timeframe,
                                    candles = candles,
                                    overlays = overlays,
                                    plan = plan,
                                    signal = signal,
                                    assessment = assessment,
                                    degraded = isDegraded,
                                    panelTab = panelTab,
                                    bottomTab = bottomTab,
                                    hypothesisIndex = hypothesisIndex,
                                    showAllAgents = showAllAgents,
                                    showChartTable = showChartTable,
                                    onInstrumentSelected = { instrument = it },
                                    onPanelTab = { panelTab = it },
                                    onBottomTab = { bottomTab = it },
                                    onHypothesis = { hypothesisIndex = it },
                                    onToggleAgents = { showAllAgents = !showAllAgents },
                                    onToggleChartTable = { showChartTable = !showChartTable },
                                    onExpandChart = { onOpenChart(instrument, timeframe) },
                                    onOpenMarketWatch = onOpenMarketWatch,
                                    onOpenSignal = onOpenSignal,
                                    onOpenRisk = onOpenRisk,
                                    onOpenOrder = onOpenOrder,
                                    onOpenPosition = onOpenPosition,
                                    onOpenReplay = onOpenReplay,
                                    onOpenSignals = onOpenSignals,
                                )
                            } else {
                                StackedWorkspace(
                                    instrument = instrument,
                                    timeframe = timeframe,
                                    candles = candles,
                                    overlays = overlays,
                                    plan = plan,
                                    signal = signal,
                                    assessment = assessment,
                                    degraded = isDegraded,
                                    tallChart = !compact,
                                    panelTab = panelTab,
                                    bottomTab = bottomTab,
                                    hypothesisIndex = hypothesisIndex,
                                    showAllAgents = showAllAgents,
                                    showChartTable = showChartTable,
                                    onPanelTab = { panelTab = it },
                                    onBottomTab = { bottomTab = it },
                                    onHypothesis = { hypothesisIndex = it },
                                    onToggleAgents = { showAllAgents = !showAllAgents },
                                    onToggleChartTable = { showChartTable = !showChartTable },
                                    onExpandChart = { onOpenChart(instrument, timeframe) },
                                    onOpenSignal = onOpenSignal,
                                    onOpenRisk = onOpenRisk,
                                    onOpenOrder = onOpenOrder,
                                    onOpenPosition = onOpenPosition,
                                    onOpenReplay = onOpenReplay,
                                    onOpenSignals = onOpenSignals,
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    if (showWatchlistSheet) {
        ModalBottomSheet(onDismissRequest = { showWatchlistSheet = false }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = FotSpacing.md).padding(bottom = FotSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(FotSpacing.xs),
            ) {
                Text("Market Watch · demo instruments", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text("Selecting an instrument replaces the workspace context. Synthetic data only.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                SyntheticFixtures.watchlist().forEach { row ->
                    FotMarketWatchRow(
                        row = row,
                        selected = row.instrument.id == instrument.id,
                        onClick = {
                            instrument = row.instrument
                            showWatchlistSheet = false
                        },
                    )
                }
                FotButton(
                    text = "Open full Market Watch",
                    onClick = {
                        showWatchlistSheet = false
                        onOpenMarketWatch()
                    },
                    variant = FotButtonVariant.SECONDARY,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun WorkspaceGlobalHeader(
    instrument: Instrument,
    timeframe: Timeframe,
    compact: Boolean,
    degraded: Boolean,
    onInstrumentSelected: (Instrument) -> Unit,
    onTimeframeSelected: (Timeframe) -> Unit,
    onOpenMarketWatch: () -> Unit,
) {
    val colors = FotTheme.tokens.colors
    val freshness = if (degraded) DataFreshness.STALE else DataFreshness.FRESH
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = FotSpacing.sm)) {
        if (compact) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FotInstrumentSelector(
                    selected = instrument,
                    instruments = SyntheticFixtures.instruments,
                    onSelect = onInstrumentSelected,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(FotSpacing.xs))
                FotIconButton(
                    icon = Icons.Filled.List,
                    contentDescription = "Open Market Watch sheet",
                    onClick = onOpenMarketWatch,
                    testTag = "workspace_open_watchlist",
                )
            }
            FotTimeframeSelector(
                timeframes = workspaceTimeframes,
                selected = timeframe,
                onSelect = onTimeframeSelected,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FotConnectionBadge(if (degraded) ConnectionState.OFFLINE else ConnectionState.SYNTHETIC)
                FotFreshnessBadge(freshness)
                FotTag("DEMO")
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                FotInstrumentSelector(
                    selected = instrument,
                    instruments = SyntheticFixtures.instruments,
                    onSelect = onInstrumentSelected,
                )
                FotTimeframeSelector(
                    timeframes = workspaceTimeframes,
                    selected = timeframe,
                    onSelect = onTimeframeSelected,
                )
                Spacer(Modifier.weight(1f))
                FotConnectionBadge(if (degraded) ConnectionState.OFFLINE else ConnectionState.SYNTHETIC)
                FotFreshnessBadge(freshness)
                FotBadge("DEMO", FotTone.INFO)
                FotButton(
                    text = "Watchlist",
                    onClick = onOpenMarketWatch,
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                )
            }
            Text(
                "Synthetic demo feed · as of ${SyntheticFixtures.AS_OF_LABEL} · no broker or live market connection",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun StackedWorkspace(
    instrument: Instrument,
    timeframe: Timeframe,
    candles: List<Candle>,
    overlays: List<ChartOverlay>,
    plan: com.fot.core.model.TradePlanDraft,
    signal: SignalSummary,
    assessment: com.fot.core.model.RiskAssessmentRecord,
    degraded: Boolean,
    tallChart: Boolean,
    panelTab: Int,
    bottomTab: Int,
    hypothesisIndex: Int,
    showAllAgents: Boolean,
    showChartTable: Boolean,
    onPanelTab: (Int) -> Unit,
    onBottomTab: (Int) -> Unit,
    onHypothesis: (Int) -> Unit,
    onToggleAgents: () -> Unit,
    onToggleChartTable: () -> Unit,
    onExpandChart: () -> Unit,
    onOpenSignal: (String) -> Unit,
    onOpenRisk: () -> Unit,
    onOpenOrder: (String) -> Unit,
    onOpenPosition: (String) -> Unit,
    onOpenReplay: () -> Unit,
    onOpenSignals: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = FotSpacing.xs)) {
        if (degraded) {
            FotNoticeStrip(
                text = "Offline / stale — stored demo bars shown as of ${SyntheticFixtures.AS_OF_LABEL}. Live overlays and order actions are disabled.",
                tone = FotTone.WARNING,
                modifier = Modifier.padding(bottom = FotSpacing.xs),
            )
        }
        WorkspaceChartArea(
            instrument = instrument,
            timeframe = timeframe,
            candles = candles,
            overlays = overlays,
            showTable = showChartTable,
            chartHeight = if (tallChart) 290.dp else 214.dp,
            onToggleTable = onToggleChartTable,
            onExpand = onExpandChart,
        )
        Spacer(Modifier.height(FotSpacing.xs))
        FotSegmentedTabs(
            tabs = listOf("Intelligence", "Plan", "Workspace"),
            selectedIndex = panelTab,
            onSelect = onPanelTab,
            testTagPrefix = "workspace_tab",
        )
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(top = FotSpacing.xs, bottom = FotSpacing.md),
            verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
        ) {
            when (panelTab) {
                0 -> IntelligencePanel(
                    hypothesisIndex = hypothesisIndex,
                    showAllAgents = showAllAgents,
                    onHypothesis = onHypothesis,
                    onToggleAgents = onToggleAgents,
                )
                1 -> PlanPanel(
                    signal = signal,
                    assessment = assessment,
                    plan = plan,
                    onOpenSignal = onOpenSignal,
                    onOpenReplay = onOpenReplay,
                )
                else -> WorkspaceBottomTabs(
                    bottomTab = bottomTab,
                    onBottomTab = onBottomTab,
                    assessment = assessment,
                    onOpenSignal = onOpenSignal,
                    onOpenRisk = onOpenRisk,
                    onOpenOrder = onOpenOrder,
                    onOpenPosition = onOpenPosition,
                    onOpenSignals = onOpenSignals,
                    compactHeader = false,
                )
            }
        }
    }
}

@Composable
private fun ExpandedWorkspace(
    instrument: Instrument,
    timeframe: Timeframe,
    candles: List<Candle>,
    overlays: List<ChartOverlay>,
    plan: com.fot.core.model.TradePlanDraft,
    signal: SignalSummary,
    assessment: com.fot.core.model.RiskAssessmentRecord,
    degraded: Boolean,
    panelTab: Int,
    bottomTab: Int,
    hypothesisIndex: Int,
    showAllAgents: Boolean,
    showChartTable: Boolean,
    onInstrumentSelected: (Instrument) -> Unit,
    onPanelTab: (Int) -> Unit,
    onBottomTab: (Int) -> Unit,
    onHypothesis: (Int) -> Unit,
    onToggleAgents: () -> Unit,
    onToggleChartTable: () -> Unit,
    onExpandChart: () -> Unit,
    onOpenMarketWatch: () -> Unit,
    onOpenSignal: (String) -> Unit,
    onOpenRisk: () -> Unit,
    onOpenOrder: (String) -> Unit,
    onOpenPosition: (String) -> Unit,
    onOpenReplay: () -> Unit,
    onOpenSignals: () -> Unit,
) {
    val colors = FotTheme.tokens.colors
    Row(
        modifier = Modifier.fillMaxSize().padding(horizontal = FotSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs),
    ) {
        // Market Watch pane (236dp).
        FotCard(
            modifier = Modifier.width(FotSpacing.watchlistWidth).fillMaxHeight().testTag("workspace_watchlist_pane"),
            padding = 8.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("MARKET WATCH", style = MaterialTheme.typography.labelSmall, color = colors.accent, modifier = Modifier.weight(1f))
                    FotTag("DEMO")
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    SyntheticFixtures.watchlist(stale = degraded).forEach { row ->
                        FotMarketWatchRow(
                            row = row,
                            selected = row.instrument.id == instrument.id,
                            onClick = { onInstrumentSelected(row.instrument) },
                        )
                    }
                }
                FotButton(
                    text = "Open Market Watch",
                    onClick = onOpenMarketWatch,
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Main chart + bottom workspace.
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(FotSpacing.xs),
        ) {
            if (degraded) {
                FotNoticeStrip(
                    text = "Cached demo bars as of ${SyntheticFixtures.AS_OF_LABEL}. Live-only overlays disabled.",
                    tone = FotTone.WARNING,
                )
            }
            WorkspaceChartArea(
                instrument = instrument,
                timeframe = timeframe,
                candles = candles,
                overlays = overlays,
                showTable = showChartTable,
                chartHeight = 264.dp,
                onToggleTable = onToggleChartTable,
                onExpand = onExpandChart,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            FotCard(modifier = Modifier.fillMaxWidth().height(196.dp).testTag("workspace_bottom_pane"), padding = 0.dp) {
                Column(modifier = Modifier.fillMaxSize()) {
                    FotSegmentedTabs(
                        tabs = bottomTabs,
                        selectedIndex = bottomTab,
                        onSelect = onBottomTab,
                        testTagPrefix = "bottom_tab",
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(FotSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(FotSpacing.xs),
                    ) {
                        BottomTabContent(
                            bottomTab = bottomTab,
                            assessment = assessment,
                            onOpenSignal = onOpenSignal,
                            onOpenRisk = onOpenRisk,
                            onOpenOrder = onOpenOrder,
                            onOpenPosition = onOpenPosition,
                            onOpenSignals = onOpenSignals,
                        )
                    }
                }
            }
        }

        // Right panel: Intelligence / Plan / Details (360dp).
        FotCard(
            modifier = Modifier.width(FotSpacing.intelligencePanelWidth).fillMaxHeight().testTag("workspace_plan_pane"),
            padding = 0.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                FotSegmentedTabs(
                    tabs = listOf("Intelligence", "Plan", "Details"),
                    selectedIndex = panelTab,
                    onSelect = onPanelTab,
                    testTagPrefix = "right_tab",
                )
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(FotSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
                ) {
                    when (panelTab) {
                        0 -> IntelligencePanel(
                            hypothesisIndex = hypothesisIndex,
                            showAllAgents = showAllAgents,
                            onHypothesis = onHypothesis,
                            onToggleAgents = onToggleAgents,
                        )
                        1 -> PlanPanel(
                            signal = signal,
                            assessment = assessment,
                            plan = plan,
                            onOpenSignal = onOpenSignal,
                            onOpenReplay = onOpenReplay,
                        )
                        else -> DetailsPanel(instrument = instrument, timeframe = timeframe)
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceChartArea(
    instrument: Instrument,
    timeframe: Timeframe,
    candles: List<Candle>,
    overlays: List<ChartOverlay>,
    showTable: Boolean,
    chartHeight: androidx.compose.ui.unit.Dp,
    onToggleTable: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = modifier.testTag("workspace_chart_area"), padding = 8.dp) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MAIN CHART", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                Spacer(Modifier.width(FotSpacing.xs))
                FotTag("${instrument.symbol} · ${timeframe.label}")
                Spacer(Modifier.weight(1f))
                FotButton(
                    text = if (showTable) "Chart" else "Table",
                    onClick = onToggleTable,
                    variant = FotButtonVariant.GHOST,
                    size = FotButtonSize.SMALL,
                    testTag = "chart_table_toggle",
                )
                FotButton(
                    text = "Expand",
                    onClick = onExpand,
                    variant = FotButtonVariant.GHOST,
                    size = FotButtonSize.SMALL,
                    testTag = "chart_expand",
                )
            }
            Spacer(Modifier.height(4.dp))
            if (showTable) {
                CandleTable(candles = candles.takeLast(5), modifier = Modifier.height(chartHeight))
            } else {
                FotCandlePreview(
                    series = ChartSeries(
                        instrumentId = instrument.id,
                        timeframe = timeframe,
                        candles = candles,
                        sourceLabel = SyntheticFixtures.feedStatus().feedName,
                        asOfEpochMs = SyntheticFixtures.AS_OF_EPOCH_MS,
                    ),
                    overlays = overlays,
                    chartHeight = chartHeight,
                    maxBars = 64,
                    showCaption = true,
                )
            }
        }
    }
}

@Composable
private fun CandleTable(candles: List<Candle>, modifier: Modifier = Modifier) {
    val colors = FotTheme.tokens.colors
    Column(
        modifier = modifier.fillMaxWidth().background(colors.surfaceRaised, RoundedCornerShape(FotRadii.control)).padding(8.dp).testTag("chart_table_alternative"),
    ) {
        Text("CHART DATA TABLE · DEMO · TEXT ALTERNATIVE", style = MaterialTheme.typography.labelSmall, color = colors.accent)
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("Time (UTC)", "Open", "High", "Low", "Close").forEachIndexed { i, h ->
                Text(
                    text = h,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(if (i == 0) 1.4f else 1f),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        // V5 D04: axis-mode labels (date on the first row and on each new UTC day, otherwise HH:mm);
        // replaces SimpleDateFormat("dd HH:mm"), which dropped the month.
        // Candle carries no timeframe; the bar spacing gives it (daily bars then show dates).
        val tfMinutes = candles.zipWithNext { a, b -> b.openTimeEpochMs - a.openTimeEpochMs }.filter { it > 0 }.minOrNull()
            ?.let { (it / 60_000L).toInt().coerceAtLeast(1) } ?: 1
        candles.forEachIndexed { i, c ->
            val timeLabel = TimeFormatter.Utc.axis(c.openTimeEpochMs, candles.getOrNull(i - 1)?.openTimeEpochMs, tfMinutes)
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(timeLabel, style = FotTextStyles.numericSmall, color = colors.textSecondary, modifier = Modifier.weight(1.4f))
                Text(FotFormat.price(c.open, 5), style = FotTextStyles.numericSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                Text(FotFormat.price(c.high, 5), style = FotTextStyles.numericSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                Text(FotFormat.price(c.low, 5), style = FotTextStyles.numericSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                Text(FotFormat.price(c.close, 5), style = FotTextStyles.numericSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Table alternative to the chart preview. Synthetic OHLC values for accessibility and tests.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun IntelligencePanel(
    hypothesisIndex: Int,
    showAllAgents: Boolean,
    onHypothesis: (Int) -> Unit,
    onToggleAgents: () -> Unit,
) {
    val colors = FotTheme.tokens.colors
    val hypotheses = SyntheticFixtures.hypotheses()
    val selected = hypotheses.getOrElse(hypothesisIndex) { hypotheses.first() }
    val evidence = SyntheticFixtures.evidence("SIG-DEMO-001")
    val agents = SyntheticFixtures.agentRuns()

    FotIntelligenceCard(
        title = "Regime",
        eyebrow = "Market context · fixture",
        trailing = { FotBadge("Trend · fixture", FotTone.INFO) },
    ) {
        Text(
            "Demo classification only. Deterministic detectors arrive in Phase 5; no AI model ran for this screen.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
    }

    FotIntelligenceCard(title = "Hypotheses", eyebrow = "Scenario comparison") {
        Column {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                hypotheses.forEachIndexed { index, h ->
                    com.fot.core.designsystem.components.FotFilterChip(
                        text = h.title,
                        selected = index == hypothesisIndex,
                        onClick = { onHypothesis(index) },
                        testTag = "hypothesis_$index",
                    )
                }
            }
            Spacer(Modifier.height(FotSpacing.xs))
            HypothesisDetail(selected)
            Spacer(Modifier.height(FotSpacing.xs))
            Text(
                "Probabilities are withheld. Calibrated win probability requires at least 200 out-of-sample outcomes.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }

    FotIntelligenceCard(title = "Evidence & invalidation", eyebrow = "Structured evidence") {
        FotEvidencePanel(items = evidence)
    }

    FotIntelligenceCard(title = "Critic", eyebrow = "Independent review") {
        FotNotConfiguredCard(
            title = "Critic NOT_CONFIGURED",
            message = "AI provider and routing are UNDECIDED (D13-06 / D13-07). No critic output is fabricated or shown as analysis.",
        )
    }

    FotIntelligenceCard(title = "Agent runs", eyebrow = "Provenance") {
        Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
            agents.take(if (showAllAgents) agents.size else 2).forEach { run ->
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(run.role, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text("${run.tier} · ${run.latencyLabel}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        Text(run.provenance, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                    FotBadge(
                        text = run.status,
                        tone = when {
                            run.status.contains("NOT_CONFIGURED") -> FotTone.UNKNOWN
                            run.status.contains("Not implemented") -> FotTone.NEUTRAL
                            else -> FotTone.BULL
                        },
                    )
                }
            }
            FotButton(
                text = if (showAllAgents) "Show fewer runs" else "Show all runs",
                onClick = onToggleAgents,
                variant = FotButtonVariant.GHOST,
                size = FotButtonSize.SMALL,
                testTag = "toggle_agent_runs",
            )
        }
    }
}

@Composable
private fun HypothesisDetail(h: Hypothesis) {
    val colors = FotTheme.tokens.colors
    FotCard(background = colors.surfaceRaised, padding = FotSpacing.sm, borderColor = if (h.noTrade) colors.unknown.copy(alpha = 0.4f) else colors.borderSubtle) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(h.title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                FotBadge(h.probabilityLabel, if (h.noTrade) FotTone.UNKNOWN else FotTone.NEUTRAL)
            }
            Spacer(Modifier.height(4.dp))
            Text(h.scenario, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            if (h.noTrade) {
                Spacer(Modifier.height(4.dp))
                Text("No-trade is always evaluated. Missing evidence or stale data removes the edge.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
    }
}

@Composable
private fun PlanPanel(
    signal: SignalSummary,
    assessment: com.fot.core.model.RiskAssessmentRecord,
    plan: com.fot.core.model.TradePlanDraft,
    onOpenSignal: (String) -> Unit,
    onOpenReplay: () -> Unit,
) {
    val colors = FotTheme.tokens.colors
    FotCard(modifier = Modifier.testTag("plan_signal_header")) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${signal.instrument.symbol} · ${signal.timeframe.label}", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.width(FotSpacing.xs))
                DirectionBadge(signal.direction)
                Spacer(Modifier.weight(1f))
                FotTag("DEMO")
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                SignalDecisionBadge(signal.decision)
                SignalStatusBadge(signal.status)
                RiskVerdictBadge(signal.risk)
            }
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Confidence", "Uncalibrated heuristic · score ${signal.confidenceScore ?: "—"}/100")
            Text("Calibrated probability withheld — fewer than 200 OOS outcomes.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xxs))
            FotKeyValueRow("Published", signal.publishedLabel, mono = false)
            FotKeyValueRow("Expires", signal.expiresLabel, mono = false)
            FotKeyValueRow("Strategy", "${signal.strategyName} ${signal.strategyVersion}", mono = false)
            Spacer(Modifier.height(FotSpacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                FotButton(text = "Signal detail", onClick = { onOpenSignal(signal.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, modifier = Modifier.weight(1f), testTag = "open_signal_detail")
                FotButton(text = "Replay", onClick = onOpenReplay, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, modifier = Modifier.weight(1f))
            }
        }
    }
    FotRiskPanel(assessment = assessment, title = "Risk assessment (fixture)")
    FotTradePlanSummary(plan = plan)
    FotCard() {
        Column {
            Text("Data quality & costs", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Feed", "Synthetic demo feed", mono = false)
            FotKeyValueRow("Freshness", "Fresh (demo) · ${SyntheticFixtures.AS_OF_LABEL}", mono = false)
            FotKeyValueRow("Cost model", "Fixture estimate only", mono = false)
            FotKeyValueRow("Order submission", "Not implemented · no live path", mono = false)
            Spacer(Modifier.height(FotSpacing.xs))
            VenueBadge(plan.venue)
            Spacer(Modifier.height(FotSpacing.xs))
            Text(
                "Human review requires a fresh deterministic Gate 2 risk check. That engine arrives in Phase 9, so Review stays disabled.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
private fun DetailsPanel(instrument: Instrument, timeframe: Timeframe) {
    val colors = FotTheme.tokens.colors
    FotCard {
        Column {
            Text("Instrument (demo)", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Symbol", instrument.symbol)
            FotKeyValueRow("Name", instrument.displayName, mono = false)
            FotKeyValueRow("Asset class", instrument.assetClass.label, mono = false)
            FotKeyValueRow("Quote currency", instrument.quoteCurrency)
            FotKeyValueRow("Price precision", instrument.pricePrecision.toString())
            FotKeyValueRow("Tick size", instrument.tickSize.toString())
            FotKeyValueRow("Timeframe", timeframe.label)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Universe is a demo fixture. D13-17 (instruments) is UNDECIDED.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
    FotCard {
        Column {
            Text("Open decisions affecting this workspace", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            DecisionRow("D13-05", "Chart renderer", "UNDECIDED — preview canvas only")
            DecisionRow("D13-08", "Backend & hosting", "UNDECIDED — backend NOT_CONFIGURED")
            DecisionRow("D13-09", "Cloud sync scope", "UNDECIDED — local fixtures only")
            DecisionRow("D13-10", "Formula language", "UNDECIDED — indicators disabled")
            DecisionRow("D13-13", "Device priority", "UNDECIDED — responsive foundations on all sizes")
        }
    }
}

@Composable
private fun DecisionRow(id: String, title: String, status: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(id, style = FotTextStyles.numericSmall, color = FotTheme.tokens.colors.accent, modifier = Modifier.width(58.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodySmall, color = FotTheme.tokens.colors.textPrimary)
            Text(status, style = MaterialTheme.typography.labelSmall, color = FotTheme.tokens.colors.textSecondary)
        }
    }
}

@Composable
private fun WorkspaceBottomTabs(
    bottomTab: Int,
    onBottomTab: (Int) -> Unit,
    assessment: com.fot.core.model.RiskAssessmentRecord,
    onOpenSignal: (String) -> Unit,
    onOpenRisk: () -> Unit,
    onOpenOrder: (String) -> Unit,
    onOpenPosition: (String) -> Unit,
    onOpenSignals: () -> Unit,
    compactHeader: Boolean = true,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        FotSegmentedTabs(tabs = bottomTabs, selectedIndex = bottomTab, onSelect = onBottomTab, testTagPrefix = "workspace_bottom_tab")
        Spacer(Modifier.height(FotSpacing.xs))
        BottomTabContent(
            bottomTab = bottomTab,
            assessment = assessment,
            onOpenSignal = onOpenSignal,
            onOpenRisk = onOpenRisk,
            onOpenOrder = onOpenOrder,
            onOpenPosition = onOpenPosition,
            onOpenSignals = onOpenSignals,
        )
    }
}

@Composable
private fun BottomTabContent(
    bottomTab: Int,
    assessment: com.fot.core.model.RiskAssessmentRecord,
    onOpenSignal: (String) -> Unit,
    onOpenRisk: () -> Unit,
    onOpenOrder: (String) -> Unit,
    onOpenPosition: (String) -> Unit,
    onOpenSignals: () -> Unit,
) {
    val colors = FotTheme.tokens.colors
    when (bottomTab) {
        0 -> {
            val orders = SyntheticFixtures.virtualOrders()
            orders.forEach { order ->
                FotCard(onClick = { onOpenOrder(order.id) }, modifier = Modifier.testTag("workspace_order_${order.id}"), padding = FotSpacing.sm) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DirectionBadge(order.side)
                        Spacer(Modifier.width(FotSpacing.xs))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${order.instrument.symbol} · ${order.type}", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                            Text("${order.quantityLabel} @ ${order.priceLabel} · ${order.id}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        }
                        FotBadge(order.state.label, FotTone.WARNING)
                    }
                }
            }
            Text("Demo orders only. No order can be submitted in Phase 2; queued orders never auto-execute.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        1 -> {
            val positions = SyntheticFixtures.virtualPositions()
            positions.forEach { pos ->
                FotCard(onClick = { onOpenPosition(pos.id) }, modifier = Modifier.testTag("workspace_position_${pos.id}"), padding = FotSpacing.sm) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DirectionBadge(pos.side)
                        Spacer(Modifier.width(FotSpacing.xs))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${pos.instrument.symbol} · ${pos.quantityLabel}", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                            Text("Entry ${pos.entryLabel} · current ${pos.currentLabel}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        }
                        Text(pos.pnlLabel, style = FotTextStyles.numericSmall, color = colors.positive)
                    }
                }
            }
            VenueBadge(com.fot.core.model.Venue.FOT_VIRTUAL)
            Text("Synthetic demo position. No real funds or broker execution.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        2 -> {
            Text("No closed trades", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text("Trade history appears after positions close. The virtual trading engine arrives in Phase 10.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        3 -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Risk (fixture)", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                RiskVerdictBadge(assessment.verdict)
            }
            Spacer(Modifier.height(4.dp))
            Text("Policy ${assessment.policyVersion} · evaluated ${assessment.evaluatedLabel}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            assessment.reasons.forEach { reason ->
                Text("• $reason", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            FotButton(text = "Open Risk Dashboard", onClick = onOpenRisk, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
        }
        else -> {
            val events = listOf(
                "00:00 UTC · Demo feed snapshot created (synthetic)",
                "00:05 UTC · Signal SIG-DEMO-001 published in fixture",
                "00:08 UTC · Order ORD-DEMO-1001 queued offline in fixture",
                "00:10 UTC · Data freshness checked: BTC/USD stale in fixture",
                "00:12 UTC · Human review blocked: Risk Gate 2 not implemented",
            )
            events.forEach { event ->
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 2.dp)) {
                    Text("•", style = MaterialTheme.typography.bodySmall, color = colors.accent)
                    Spacer(Modifier.width(6.dp))
                    Text(event, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
            FotButton(text = "Open Signal Center", onClick = onOpenSignals, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
        }
    }
}
