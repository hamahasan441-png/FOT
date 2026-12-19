package com.fot.feature.workspace

import com.fot.core.designsystem.theme.FotWidthClass
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import com.fot.core.charts.ChartOverlay
import com.fot.core.charts.ChartSeries
import com.fot.core.charts.OverlayKind
import com.fot.core.designsystem.chart.FotCandlePreview
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotConnectionBadge
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotFreshnessBadge
import com.fot.core.designsystem.components.FotInstrumentSelector
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotConfiguredCard
import com.fot.core.designsystem.components.FotScreenScaffold
import com.fot.core.designsystem.components.FotSkeletonCard
import com.fot.core.designsystem.components.FotStateHost
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTimeframeSelector
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.ConnectionState
import com.fot.core.model.DataFreshness
import com.fot.core.model.FotDataState
import com.fot.core.model.FotFormat
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe

private val chartTimeframes = listOf(Timeframe.M1, Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.H4, Timeframe.D1)

/**
 * SCR-03 Institutional Chart. Renderer-neutral preview screen: overlays, table alternative,
 * drawing toolbar (disabled), overlay manager and provenance. D13-05 (renderer) stays UNDECIDED.
 */
@Composable
fun ChartScreen(
    state: FotDataState = FotDataState.CONTENT,
    initialInstrument: Instrument = SyntheticFixtures.defaultInstrument,
    initialTimeframe: Timeframe = Timeframe.H1,
    onBack: (() -> Unit)? = null,
    onOpenWorkspace: (Instrument, Timeframe) -> Unit = { _, _ -> },
) {
    val colors = FotTheme.tokens.colors
    var instrument by remember(initialInstrument) { mutableStateOf(initialInstrument) }
    var timeframe by remember(initialTimeframe) { mutableStateOf(initialTimeframe) }
    var showTable by remember { mutableStateOf(false) }
    var overlayEntry by remember { mutableStateOf(true) }
    var overlayStop by remember { mutableStateOf(true) }
    var overlayTakeProfit by remember { mutableStateOf(true) }
    var showOverlayManager by remember { mutableStateOf(true) }

    val candles = remember(instrument.id, timeframe) { SyntheticFixtures.candles(instrument, timeframe, 180) }
    val plan = SyntheticFixtures.planDraft()
    val overlays = buildList {
        if (overlayEntry) add(ChartOverlay("entry", "Entry ${FotFormat.price(plan.entry, instrument.pricePrecision)}", plan.entry, OverlayKind.ENTRY))
        if (overlayStop) add(ChartOverlay("sl", "SL ${FotFormat.price(plan.stopLoss, instrument.pricePrecision)}", plan.stopLoss, OverlayKind.STOP_LOSS))
        if (overlayTakeProfit) add(ChartOverlay("tp", "TP1 ${FotFormat.price(plan.takeProfit1, instrument.pricePrecision)}", plan.takeProfit1, OverlayKind.TAKE_PROFIT))
    }
    val last = candles.lastOrNull()
    val summary = if (last == null) {
        "No synthetic candles for the selected instrument and timeframe."
    } else {
        "Demo chart summary for ${instrument.symbol} ${timeframe.label}: ${candles.size} synthetic candles. " +
            "Last close ${FotFormat.price(last.close, instrument.pricePrecision)}. " +
            "This is a preview, not a live chart. Renderer selection D13-05 is undecided."
    }

    FotScreenScaffold(
        title = "Institutional Chart",
        subtitle = "Full chart view · renderer-neutral preview",
        onBack = onBack,
        actions = { FotBadge("D13-05 UNDECIDED", FotTone.UNKNOWN) },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = FotSpacing.sm).padding(bottom = FotSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(FotSpacing.sm),
        ) {
            FotStateHost(
                state = state,
                emptyTitle = "No data for this view",
                emptyMessage = "Select another demo instrument or timeframe. No live feed is connected in Phase 2.",
                unavailableReason = "Chart data is unavailable. Licensed feeds are UNDECIDED (D13-03/D13-04).",
                loading = {
                    Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.sm)) {
                        FotSkeletonCard("Chart toolbar", lines = 2)
                        FotSkeletonCard("Chart area loading ${instrument.symbol} ${timeframe.label}", lines = 5)
                    }
                },
                content = { degraded ->
                    // Toolbar.
                    FotCard(padding = FotSpacing.sm) {
                        Column {
                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val wide = FotWidthClass.forWidth(maxWidth).atLeast(FotWidthClass.MEDIUM)
                                if (wide) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                                        FotInstrumentSelector(instrument, SyntheticFixtures.instruments, { instrument = it })
                                        FotTimeframeSelector(chartTimeframes, timeframe, { timeframe = it })
                                        Spacer(Modifier.weight(1f))
                                        FotFreshnessBadge(if (degraded) DataFreshness.STALE else DataFreshness.FRESH)
                                        FotConnectionBadge(if (degraded) ConnectionState.OFFLINE else ConnectionState.SYNTHETIC)
                                    }
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            FotInstrumentSelector(instrument, SyntheticFixtures.instruments, { instrument = it })
                                            Spacer(Modifier.weight(1f))
                                            FotTag("DEMO")
                                        }
                                        FotTimeframeSelector(chartTimeframes, timeframe, { timeframe = it }, modifier = Modifier.fillMaxWidth())
                                        Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                                            FotFreshnessBadge(if (degraded) DataFreshness.STALE else DataFreshness.FRESH)
                                            FotConnectionBadge(if (degraded) ConnectionState.OFFLINE else ConnectionState.SYNTHETIC)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (degraded) {
                        FotCard(background = colors.warning.copy(alpha = 0.08f), borderColor = colors.warning.copy(alpha = 0.4f), padding = FotSpacing.sm) {
                            Text(
                                "Offline / stale — stored demo bars shown as of ${SyntheticFixtures.AS_OF_LABEL}. Live-only indicators and overlays are disabled.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.warning,
                            )
                        }
                    }

                    // Drawing toolbar (disabled, explained).
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("DRAWINGS", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        listOf("Trendline", "Channel", "Fibonacci", "Rectangle", "Measure").forEach { tool ->
                            FotButton(text = tool, onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false)
                        }
                    }
                    Text(
                        "Drawing tools NOT_CONFIGURED — persistence and renderer depend on D13-05 (UNDECIDED); drawings arrive with the approved renderer in Phase 4.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )

                    // Chart / table toggle + overlay toggles.
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                        FotFilterChip(text = if (showTable) "Chart preview" else "Table view", selected = showTable, onClick = { showTable = !showTable }, testTag = "chart_full_table_toggle")
                        FotFilterChip(text = "Overlay manager", selected = showOverlayManager, onClick = { showOverlayManager = !showOverlayManager }, testTag = "overlay_manager_toggle")
                    }
                    FotButton(
                        text = "Open in Workspace",
                        onClick = { onOpenWorkspace(instrument, timeframe) },
                        variant = FotButtonVariant.GHOST,
                        size = FotButtonSize.SMALL,
                        testTag = "chart_open_workspace",
                    )

                    if (showOverlayManager) {
                        FotCard(padding = FotSpacing.sm) {
                            Column {
                                Text("Overlay manager (fixture overlays)", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                Spacer(Modifier.height(FotSpacing.xs))
                                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                                    FotFilterChip(text = "Entry", selected = overlayEntry, onClick = { overlayEntry = !overlayEntry })
                                    FotFilterChip(text = "Stop loss", selected = overlayStop, onClick = { overlayStop = !overlayStop })
                                    FotFilterChip(text = "Take profit", selected = overlayTakeProfit, onClick = { overlayTakeProfit = !overlayTakeProfit })
                                }
                                Spacer(Modifier.height(FotSpacing.xs))
                                Text("Only demo plan levels are available. Signals/orders layers arrive in later phases.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                            }
                        }
                    }

                    // Main chart or table alternative.
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val chartHeight = if (FotWidthClass.forWidth(maxWidth).atLeast(FotWidthClass.EXPANDED)) 420.dp else 280.dp
                        if (showTable) {
                            CandleTableScreen(candles = candles.takeLast(10), modifier = Modifier.height(chartHeight))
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
                                maxBars = 72,
                            )
                        }
                    }

                    // Renderer-neutral capability status.
                    FotNotConfiguredCard(
                        title = "Renderer-neutral preview only",
                        message = "D13-05 is UNDECIDED. This Canvas preview is not a chart-renderer selection. " +
                            "Multi-pane, indicators, drawings and advanced overlays stay disabled until the owner approves a renderer after the spike.",
                    )

                    // Indicator pane + accessible summary.
                    FotCard {
                        Column {
                            Text("Indicator panes", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                            Spacer(Modifier.height(FotSpacing.xs))
                            FotKeyValueRow("Indicators", "NOT_CONFIGURED · D13-10 UNDECIDED", mono = false)
                            FotKeyValueRow("Advanced chart types", "NOT_CONFIGURED · D13-11 UNDECIDED", mono = false)
                            FotKeyValueRow("ICT / SMC overlays", "BLOCKED · D13-15 / D13-16", mono = false)
                            Spacer(Modifier.height(FotSpacing.xs))
                            Text("Chart text alternative", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                            Spacer(Modifier.height(2.dp))
                            Text(summary, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.testTag("chart_text_alternative"))
                        }
                    }

                    // Provenance.
                    FotCard {
                        Column {
                            Text("Provenance & freshness", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                            Spacer(Modifier.height(FotSpacing.xs))
                            FotKeyValueRow("Feed", "Synthetic demo feed", mono = false)
                            FotKeyValueRow("As of", SyntheticFixtures.AS_OF_LABEL, mono = false)
                            FotKeyValueRow("Bars", "${candles.size} synthetic candles", mono = false)
                            FotKeyValueRow("Last close", last?.let { FotFormat.price(it.close, instrument.pricePrecision) } ?: "—")
                            Spacer(Modifier.height(FotSpacing.xs))
                            Text("No feed mixing. One demo source only. Not market data.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun CandleTableScreen(candles: List<com.fot.core.model.Candle>, modifier: Modifier = Modifier) {
    val colors = FotTheme.tokens.colors
    Column(modifier = modifier.fillMaxWidth().testTag("chart_table_alternative")) {
        Text("CHART DATA TABLE · DEMO · TEXT ALTERNATIVE", style = MaterialTheme.typography.labelSmall, color = colors.accent)
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("Time (UTC)", "Open", "High", "Low", "Close").forEachIndexed { i, h ->
                Text(h, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.weight(if (i == 0) 1.5f else 1f))
            }
        }
        Spacer(Modifier.height(4.dp))
        candles.forEach { c ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                Text(c.openTimeEpochMs.toString().takeLast(6), style = FotTextStyles.numericSmall, color = colors.textSecondary, modifier = Modifier.weight(1.5f))
                Text(FotFormat.price(c.open, 5), style = FotTextStyles.numericSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                Text(FotFormat.price(c.high, 5), style = FotTextStyles.numericSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                Text(FotFormat.price(c.low, 5), style = FotTextStyles.numericSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                Text(FotFormat.price(c.close, 5), style = FotTextStyles.numericSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(4.dp))
        Text("Synthetic OHLC rows. Table alternative for the chart preview.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

@Suppress("unused")
private val unusedWidth = 0.dp
