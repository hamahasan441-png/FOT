package com.fot.feature.workspace.terminal

import com.fot.core.designsystem.components.FotText
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotSectionHeader
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.indicators.IndicatorCategory
import com.fot.core.model.DataFreshness
import java.util.Locale

val TERMINAL_PANEL_LABELS: Map<String, String> = mapOf(
    "WATCHLIST" to "Watchlist",
    "INDICATORS" to "Indicators",
    "STRATEGIES" to "Strategies",
    "SMC" to "ICT / SMC",
    "AI_INTELLIGENCE" to "AI Intelligence",
    "ORDER_FLOW" to "Order Flow",
    "TRADE_PLANNING" to "Trade Planning",
    "VIRTUAL_POSITIONS" to "Virtual Positions",
    "RISK_MONITOR" to "Risk Monitor",
    "MARKET_EVENTS" to "Market Events",
    "NONE" to "No panel",
)

fun panelLabel(id: String): String = TERMINAL_PANEL_LABELS[id] ?: id

/** Card with a vertical Column body (FotCard itself uses a Box, so stacked children need a Column). */
@Composable
fun TerminalCard(
    modifier: Modifier = Modifier,
    padding: Dp = 8.dp,
    borderColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    FotCard(modifier = modifier, padding = padding, borderColor = borderColor) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}

@Composable
fun TerminalPanelHost(
    panelId: String,
    controller: TerminalController,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    onOpenStrategyBuilder: () -> Unit = {},
    onOpenCanonical: (String) -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.surface)
            .testTag("terminal_panel_$panelId"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                panelLabel(panelId),
                color = colors.textPrimary,
                style = FotTheme.tokens.type.label,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (onClose != null) {
                FotButton(
                    text = "Close",
                    onClick = onClose,
                    variant = FotButtonVariant.GHOST,
                    size = FotButtonSize.SMALL,
                    testTag = "terminal_panel_close_$panelId",
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (panelId) {
                "WATCHLIST" -> WatchlistPanel(controller)
                "INDICATORS" -> IndicatorsPanel(controller)
                "STRATEGIES" -> StrategiesPanel(controller, onOpenStrategyBuilder)
                "SMC" -> SmcPanel(controller)
                "AI_INTELLIGENCE" -> AiPanel(controller)
                "ORDER_FLOW" -> OrderFlowPanel(controller)
                "TRADE_PLANNING" -> TradePlanningPanel(controller, onOpenCanonical)
                "VIRTUAL_POSITIONS" -> VirtualPositionsPanel(onOpenCanonical)
                "RISK_MONITOR" -> RiskMonitorPanel(controller, onOpenCanonical)
                "MARKET_EVENTS" -> MarketEventsPanel(controller)
                else -> Text("Panel not available.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            }
        }
    }
}

@Composable
private fun WatchlistPanel(controller: TerminalController) {
    val colors = FotTheme.tokens.colors
    FotText("Synthetic demo quotes (fixed fixture). Live market feed: NOT CONFIGURED. Tap a row to load it into the active chart pane.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    SyntheticFixtures.watchlist().forEach { row ->
        val instrument = row.instrument
        val selected = controller.state.activePane().instrumentId == instrument.id.value
        FotCard(
            modifier = Modifier.fillMaxWidth().testTag("terminal_watchlist_row_${instrument.id.value}"),
            padding = 8.dp,
            borderColor = if (selected) colors.accent.copy(alpha = 0.6f) else null,
            onClick = { controller.updateActivePane(instrumentId = instrument.id.value) },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(instrument.symbol, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${instrument.assetClass.label} · ${instrument.displayName}",
                        color = colors.textMuted,
                        style = FotTheme.tokens.type.caption,
                        maxLines = 1,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        String.format(Locale.US, "%.${instrument.pricePrecision}f", row.quote.last),
                        color = colors.textPrimary,
                        style = FotTheme.tokens.type.caption,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "${if (row.quote.changePercent >= 0) "+" else ""}${String.format(Locale.US, "%.2f", row.quote.changePercent)}%",
                        color = if (row.quote.changePercent >= 0) FotTheme.tokens.chart.upCandle else FotTheme.tokens.chart.downCandle,
                        style = FotTheme.tokens.type.caption,
                    )
                }
                Spacer(Modifier.width(6.dp))
                FotBadge(
                    text = when (row.quote.freshness) {
                        DataFreshness.FRESH -> "SYNTH"
                        DataFreshness.DELAYED -> "DELAYED"
                        DataFreshness.STALE -> "STALE"
                        DataFreshness.UNAVAILABLE -> "N/A"
                        else -> "UNK"
                    },
                    tone = when (row.quote.freshness) {
                        DataFreshness.FRESH -> FotTone.INFO
                        DataFreshness.DELAYED -> FotTone.WARNING
                        DataFreshness.STALE -> FotTone.WARNING
                        else -> FotTone.UNKNOWN
                    },
                )
            }
        }
    }
}

private const val FORMULA_CHARS = 300

@Composable
private fun IndicatorsPanel(controller: TerminalController) {
    val colors = FotTheme.tokens.colors
    val pane = controller.state.activePane()
    val active = pane.indicators
    FotSectionHeader(title = "Active on ${controller.symbolOf(pane)} ${pane.timeframeLabel}", eyebrow = "INDICATORS · ${active.size}/55")
    if (active.isEmpty()) {
        FotText("No indicators on this pane. Add one below. Each indicator exposes its warm-up, calculation version and missing-data behavior.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    }
    active.forEach { cfg ->
        val meta = remember(cfg.indicatorId, cfg.formula) { controller.metadataOf(cfg) }
        TerminalCard(modifier = Modifier.fillMaxWidth().testTag("indicator_active_${cfg.indicatorId}"), padding = 8.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cfg.label.ifBlank { meta?.name ?: cfg.indicatorId }, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${cfg.indicatorId} · v${meta?.calculationVersion ?: "?"} · warm-up ${meta?.warmUpBars ?: 0} bars",
                        color = colors.textMuted,
                        style = FotTheme.tokens.type.caption,
                    )
                }
                FotFilterChip(
                    text = if (cfg.visible) "Shown" else "Hidden",
                    selected = cfg.visible,
                    onClick = { controller.toggleIndicatorVisible(cfg.indicatorId) },
                    testTag = "indicator_toggle_${cfg.indicatorId}",
                )
                Spacer(Modifier.width(4.dp))
                FotButton(
                    text = "Remove",
                    onClick = { controller.removeIndicator(cfg.indicatorId) },
                    variant = FotButtonVariant.GHOST,
                    size = FotButtonSize.SMALL,
                    testTag = "indicator_remove_${cfg.indicatorId}",
                )
            }
            meta?.params?.forEach { spec ->
                val value = cfg.params[spec.key] ?: spec.defaultValue
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Text("${spec.label}: ${if (spec.integerOnly) value.toInt().toString() else "%.2f".format(Locale.US, value)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f))
                    FotButton(
                        text = "−",
                        onClick = { controller.updateIndicatorParam(cfg.indicatorId, spec.key, value - spec.step) },
                        variant = FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        testTag = "indicator_param_dec_${cfg.indicatorId}_${spec.key}",
                    )
                    Spacer(Modifier.width(4.dp))
                    FotButton(
                        text = "+",
                        onClick = { controller.updateIndicatorParam(cfg.indicatorId, spec.key, value + spec.step) },
                        variant = FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        testTag = "indicator_param_inc_${cfg.indicatorId}_${spec.key}",
                    )
                }
            }
            controller.indicatorResult(pane, cfg)?.warnings?.takeIf { it.isNotEmpty() }?.let { warnings ->
                Text(warnings.joinToString(" · "), color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }

    var category by remember { mutableStateOf<IndicatorCategory?>(null) }
    var showLibrary by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        FotSectionHeader(title = "Indicator library (${controller.availableIndicators().size})", modifier = Modifier.weight(1f))
        FotButton(
            text = if (showLibrary) "Hide" else "Add indicator",
            onClick = { showLibrary = !showLibrary },
            variant = FotButtonVariant.SECONDARY,
            size = FotButtonSize.SMALL,
            testTag = "terminal_add_indicator",
        )
    }
    if (showLibrary) {
        var formula by remember { mutableStateOf("") }
        var problem by remember { mutableStateOf<String?>(null) }
        FotTextField(formula, { formula = it.take(FORMULA_CHARS); problem = null }, "Your own formula, such as close / mean(close, 20)",
            errorText = problem, testTag = "indicator_formula")
        FotButton("Draw this formula", onClick = { problem = controller.addFormula(formula); if (problem == null) formula = "" }, enabled = formula.isNotBlank(),
            variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "indicator_formula_add")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FotFilterChip(text = "All", selected = category == null, onClick = { category = null }, testTag = "indicator_cat_all")
            IndicatorCategory.entries.forEach { cat ->
                FotFilterChip(
                    text = cat.name.lowercase().replaceFirstChar { it.uppercase() },
                    selected = category == cat,
                    onClick = { category = cat },
                    testTag = "indicator_cat_${cat.name.lowercase()}",
                )
            }
        }
        controller.availableIndicators().filter { category == null || it.category == category }.forEach { meta ->
            val added = active.any { it.indicatorId == meta.id }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(meta.name, color = colors.textPrimary, style = FotTheme.tokens.type.caption)
                    Text("${meta.id} · ${meta.category.name.lowercase()} · warm-up ${meta.warmUpBars} · ${meta.pane.name.lowercase().replace('_', ' ')}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                }
                FotButton(
                    text = if (added) "Added" else "Add",
                    onClick = { controller.addIndicator(meta.id) },
                    variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL,
                    enabled = !added,
                    testTag = "indicator_add_${meta.id}",
                )
            }
        }
    }
}

@Composable
private fun StrategiesPanel(controller: TerminalController, onOpenStrategyBuilder: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val strategies = controller.strategies()
    val selected = controller.selectedStrategy()
    FotText("15 research examples + builder drafts. Backtests run on synthetic demo candles with costs; synthetic research only — no claim of real performance.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        strategies.forEach { strategy ->
            FotFilterChip(
                text = strategy.name.take(22),
                selected = strategy.id == selected.id,
                onClick = { controller.selectStrategy(strategy.id) },
                testTag = "strategy_chip_${strategy.id}",
            )
        }
    }
    TerminalCard(modifier = Modifier.fillMaxWidth().testTag("strategy_selected_card"), padding = 8.dp) {
        Text("${selected.name} · v${selected.version}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        Text("${selected.category.name} · lifecycle ${selected.lifecycle.name} · ${selected.supportedAssetClasses.joinToString { it.label }} · ${selected.supportedTimeframes.joinToString { it.label }}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
        Text(selected.description, color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
        Text("Weaknesses: ${selected.knownWeaknesses.take(2).joinToString("; ").ifBlank { "documented in catalog" }}", color = colors.textMuted, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        FotButton(
            text = "Run synthetic backtest",
            onClick = { controller.runBacktest(selected.id) },
            size = FotButtonSize.SMALL,
            testTag = "terminal_run_backtest",
        )
        FotButton(
            text = "Walk-forward",
            onClick = { controller.runWalkForward(selected.id) },
            variant = FotButtonVariant.SECONDARY,
            size = FotButtonSize.SMALL,
            testTag = "terminal_run_walkforward",
        )
        FotButton(
            text = "Strategy Builder",
            onClick = onOpenStrategyBuilder,
            variant = FotButtonVariant.SECONDARY,
            size = FotButtonSize.SMALL,
            testTag = "terminal_open_strategy_builder",
        )
    }
    controller.strategyError?.let { Text(it, color = colors.warning, style = FotTheme.tokens.type.caption) }
    controller.backtest?.let { result ->
        val report = result.report
        TerminalCard(modifier = Modifier.fillMaxWidth().testTag("terminal_backtest_result"), padding = 8.dp, borderColor = colors.borderSubtle) {
            Text("Backtest · ${result.strategy.name} · ${result.symbol} ${result.timeframeLabel}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            Text("Status ${report.status.name} · engine ${report.engineVersion} · look-ahead guard ${if (report.lookAheadGuard) "on" else "off"} · synthetic research only", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            if (report.errors.isNotEmpty()) Text(report.errors.joinToString("; "), color = colors.warning, style = FotTheme.tokens.type.caption)
            report.metrics?.let { m ->
                val winRate = m.winRatePct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "n/a"
                val pf = m.profitFactor?.let { String.format(Locale.US, "%.2f", it) } ?: "n/a"
                val exp = m.expectancyR?.let { String.format(Locale.US, "%.2fR", it) } ?: "n/a"
                Text(
                    "Return ${String.format(Locale.US, "%.2f%%", m.totalReturnPct)} · Max DD ${String.format(Locale.US, "%.2f%%", m.maxDrawdownPct)} · Win rate $winRate (n=${m.tradeCount}) · PF $pf · Expectancy $exp · Sample ${m.sampleSize} bars",
                    color = colors.textSecondary,
                    style = FotTheme.tokens.type.caption,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Text(report.note, color = colors.textMuted, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
            // V5 C03: trade list linked to the chart brackets (selection highlights both).
            val pane = controller.state.activePane()
            val overlays = controller.tradeOverlays(pane)
            if (overlays.isNotEmpty()) TradeOverlayList(controller, overlays, Modifier.padding(top = FotTheme.tokens.space.space2))
        }
    }
    controller.walkForward?.let { wf ->
        TerminalCard(modifier = Modifier.fillMaxWidth().testTag("terminal_walkforward_result"), padding = 8.dp) {
            Text("Walk-forward · ${wf.windows.size} windows · evaluated ${wf.aggregate.evaluatedWindows}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            Text(
                "OOS trades ${wf.aggregate.totalOutOfSampleTrades} · compounded OOS return ${wf.aggregate.compoundedOutOfSampleReturnPct?.let { String.format(Locale.US, "%.2f%%", it) } ?: "n/a"} · worst OOS DD ${wf.aggregate.worstOutOfSampleDrawdownPct?.let { String.format(Locale.US, "%.2f%%", it) } ?: "n/a"}",
                color = colors.textSecondary,
                style = FotTheme.tokens.type.caption,
            )
            Text(wf.aggregate.note, color = colors.textMuted, style = FotTheme.tokens.type.caption)
        }
    }
    if (controller.backtestHistory.isNotEmpty()) {
        FotSectionHeader(title = "Variant comparison", eyebrow = "RECENT BACKTESTS")
        controller.backtestHistory.forEach { result ->
            val m = result.report.metrics
            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${result.strategy.name} v${result.strategy.version}", color = colors.textPrimary, style = FotTheme.tokens.type.caption)
                    Text("${result.symbol} ${result.timeframeLabel} · ${result.strategy.lifecycle.name} · ${result.report.status.name}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                }
                Text(
                    m?.let { "Ret ${String.format(Locale.US, "%.2f%%", it.totalReturnPct)} · ${it.tradeCount} trades" } ?: "no metrics",
                    color = colors.textSecondary,
                    style = FotTheme.tokens.type.caption,
                )
            }
        }
    }
    val lifecycleStages = listOf("DRAFT", "CANDIDATE", "BACKTEST", "WALK_FORWARD", "OUT_OF_SAMPLE", "PAPER_FORWARD_TEST", "HUMAN_APPROVAL", "PROMOTED")
    FotText("Lifecycle: ${lifecycleStages.joinToString(" → ")}. Promotion requires evidence, version, test report, risk validation, owner approval and rollback; rejected/archived candidates are retained. No promotion is possible in synthetic demo mode.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
}

@Composable
private fun SmcPanel(controller: TerminalController) {
    val colors = FotTheme.tokens.colors
    val pane = controller.state.activePane()
    val evidence = controller.smcEvidenceFor(pane)
    Row(verticalAlignment = Alignment.CenterVertically) {
        FotText("Deterministic rule detectors; heuristic flags are shown. Labels are not objective facts. ${evidence.size} recent events.", modifier = Modifier.weight(1f), color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
        FotFilterChip(
            text = "Chart layer",
            selected = controller.isLayerVisible(ChartLayers.SMC_EVIDENCE),
            onClick = { controller.toggleLayer(ChartLayers.SMC_EVIDENCE) },
            testTag = "smc_layer_toggle",
        )
    }
    if (evidence.isEmpty()) {
        FotText("No ICT/SMC events detected in the current window for ${controller.symbolOf(pane)} ${pane.timeframeLabel}.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    }
    evidence.forEach { ev ->
        TerminalCard(modifier = Modifier.fillMaxWidth().testTag("smc_event_${ev.id}"), padding = 8.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ev.kind.label, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                FotBadge(
                    text = "${ev.direction.name} · ${ev.status.name}",
                    tone = if (ev.direction.name == "LONG") FotTone.BULL else FotTone.BEAR,
                )
            }
            Text("TF note: ${ev.timeframeNote} · bars ${ev.fromIndex + 1}–${ev.toIndex + 1} · zone ${"%.5f".format(Locale.US, ev.zone.low)}–${"%.5f".format(Locale.US, ev.zone.high)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            Text("Rule ${ev.ruleId}: ${ev.ruleText}", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
            Text("Confirmation: ${ev.status.label} · Invalidation: ${ev.invalidationPrice?.let { "%.5f".format(Locale.US, it) } ?: "rule-defined"}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            ev.evidence.take(3).forEach { line -> Text("• $line", color = colors.textMuted, style = FotTheme.tokens.type.caption) }
            if (ev.isHeuristic) Text("Heuristic detection · subjective: ${ev.subjective}", color = colors.warning, style = FotTheme.tokens.type.caption)
        }
    }
}
