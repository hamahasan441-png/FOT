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
import androidx.compose.foundation.layout.height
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
import com.fot.core.charts.orderflow.OrderFlowAvailability
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotSectionHeader
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.indicators.IndicatorCategory
import com.fot.core.intelligence.AiLayer
import com.fot.core.intelligence.ScenarioKind
import com.fot.core.model.AssetClass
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

@Composable
private fun IndicatorsPanel(controller: TerminalController) {
    val colors = FotTheme.tokens.colors
    val pane = controller.state.activePane()
    val active = pane.indicators
    FotSectionHeader(title = "Active on ${pane.instrumentId} ${pane.timeframeLabel}", eyebrow = "INDICATORS · ${active.size}/55")
    if (active.isEmpty()) {
        FotText("No indicators on this pane. Add one below. Each indicator exposes its warm-up, calculation version and missing-data behavior.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    }
    active.forEach { cfg ->
        val meta = controller.indicatorMetadata(cfg.indicatorId)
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
        FotText("No ICT/SMC events detected in the current window for ${pane.instrumentId} ${pane.timeframeLabel}.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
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

@Composable
private fun AiPanel(controller: TerminalController) {
    val colors = FotTheme.tokens.colors
    val pane = controller.state.activePane()
    val analysis = controller.analysisFor(pane)
    val prov = analysis.provenance
    FotText("Deterministic local rules (no AI model, no external provider). Structured output validated before display; Risk Engine keeps veto authority. Not live-actionable.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    TerminalCard(modifier = Modifier.fillMaxWidth().testTag("ai_final_decision_card"), padding = 8.dp, borderColor = colors.borderSubtle) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Final decision", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f))
            FotBadge(text = analysis.finalDecision.name, tone = FotTone.WARNING, modifier = Modifier.testTag("ai_final_decision"))
        }
        Text(analysis.finalDecisionReason, color = colors.textPrimary, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
        Text("Risk verdict: ${analysis.riskDecision.verdict.name} (policy ${analysis.riskDecision.policyVersion}) · ${analysis.riskDecision.reasons.joinToString("; ").take(160)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
        Text("Live-actionable: ${analysis.actionableForLiveTrading} · Regime: ${analysis.regime} (${analysis.regimeConfidenceLabel})", color = colors.textMuted, style = FotTheme.tokens.type.caption)
    }
    TerminalCard(modifier = Modifier.fillMaxWidth().testTag("ai_provenance_card"), padding = 8.dp) {
        Text("Traceability", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        Text("Analysis ID: ${prov.analysisId}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
        Text("Engine: ${prov.engineId} v${prov.engineVersion} · ${prov.providerLabel}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
        Text("AI model output: ${prov.isAiModelOutput} · Synthetic input: ${prov.isSyntheticInput} · Feed: ${prov.feedId}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
        Text("Symbol ${prov.instrumentSymbol} · ${prov.timeframeLabel} · bars ${prov.candleStartIndex + 1}–${prov.candleEndIndex + 1} · generated ${com.fot.core.marketdata.MarketDataService.formatUtc(prov.generatedAtEpochMs)}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
    }
    TerminalCard(modifier = Modifier.fillMaxWidth().padding(top = 0.dp), padding = 8.dp) {
        Text("Confidence separation", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        val c = analysis.confidence
        Text(
            "Pattern ${c.patternConfidence?.let { "%.0f".format(Locale.US, it) } ?: "n/a"} · Directional ${c.directionalConfidence?.let { "%.0f".format(Locale.US, it) } ?: "n/a"} · Setup quality ${c.setupQuality?.let { "%.0f".format(Locale.US, it) } ?: "n/a"} · Data quality ${"%.0f".format(Locale.US, c.dataQuality)} · Model confidence ${c.modelConfidence?.let { "%.0f".format(Locale.US, it) } ?: "n/a (no AI model)"}",
            color = colors.textSecondary,
            style = FotTheme.tokens.type.caption,
        )
        Text(
            c.estimatedWinProbability?.let { "Win probability ${"%.1f%%".format(Locale.US, it.value * 100)} (n=${it.sampleSize}, interval ${it.lowerBound}–${it.upperBound}, ref ${it.calibrationEvidenceRef})" }
                ?: "Estimated win probability: not displayed — no calibration evidence. Confidence is not win probability.",
            color = colors.warning,
            style = FotTheme.tokens.type.caption,
            modifier = Modifier.testTag("ai_win_probability"),
        )
    }
    FotSectionHeader(title = "Multi-hypothesis scenarios", eyebrow = "${analysis.hypotheses.size} SCENARIOS")
    analysis.hypotheses.forEach { scenario ->
        TerminalCard(modifier = Modifier.fillMaxWidth().testTag("ai_scenario_${scenario.kind.name}"), padding = 8.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(scenario.kind.label, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (analysis.selectedScenarioKind == scenario.kind) FotBadge(text = "SELECTED", tone = FotTone.INFO)
                if (scenario.noTradeRecommended) {
                    Spacer(Modifier.width(4.dp))
                    FotBadge(text = "NO-TRADE", tone = FotTone.WARNING)
                }
            }
            Text(scenario.thesis, color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
            Text("Supporting ${scenario.supportingEvidenceIds.size} · Contradicting ${scenario.contradictingEvidenceIds.size} · Directional confidence ${scenario.directionalConfidence?.let { "%.0f".format(Locale.US, it) } ?: "n/a"} · Setup quality ${scenario.setupQuality?.let { "%.0f".format(Locale.US, it) } ?: "n/a"}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            scenario.entryZone?.let { zone -> Text("Entry zone ${"%.5f".format(Locale.US, zone.lower)}–${"%.5f".format(Locale.US, zone.upper)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption) }
            if (scenario.stopLoss != null || scenario.takeProfitZones.isNotEmpty()) {
                Text("Stop ${scenario.stopLoss?.let { "%.5f".format(Locale.US, it) } ?: "n/a"} · Targets ${scenario.takeProfitZones.joinToString { "${"%.5f".format(Locale.US, it.lower)}–${"%.5f".format(Locale.US, it.upper)}" }.ifBlank { "none" }} · ${scenario.riskRewardNote}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            }
            Text("Invalidation: ${scenario.invalidation.description}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            if (scenario.triggerConditions.isNotEmpty()) {
                Text("Triggers: ${scenario.triggerConditions.joinToString("; ")}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            }
        }
    }
    FotSectionHeader(title = "Chart layers", eyebrow = "TOGGLE INDEPENDENTLY")
    val layers = AiLayer.entries
    layers.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            pair.forEach { layer ->
                FotFilterChip(
                    text = layer.label.take(22),
                    selected = controller.aiLayerVisible(layer),
                    onClick = { controller.toggleAiLayer(layer) },
                    modifier = Modifier.weight(1f),
                    testTag = "ai_layer_${layer.name}",
                )
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    FotSectionHeader(title = "Evidence (${analysis.evidence.size})", eyebrow = "TRACEABLE CLAIMS")
    analysis.evidence.take(12).forEach { ev ->
        Column(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
            Text("[${ev.kind.name}] ${ev.claim.take(150)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            Text("${ev.roleId.name} · candles ${ev.candleIndices.take(4).joinToString(",")} · levels ${ev.priceLevels.take(3).joinToString { "%.5f".format(Locale.US, it) }}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
        }
    }
    FotSectionHeader(title = "Role runs (${analysis.roleRuns.size}/17)", eyebrow = "BOUNDED ROLES")
    analysis.roleRuns.forEach { run ->
        Text("${run.roleId.name}: ${run.status.label}", color = if (run.status.name == "RAN_RULES") colors.textSecondary else colors.warning, style = FotTheme.tokens.type.caption)
    }
    if (analysis.warnings.isNotEmpty()) {
        Text("Warnings: ${analysis.warnings.joinToString(" · ").take(200)}", color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun OrderFlowPanel(controller: TerminalController) {
    val colors = FotTheme.tokens.colors
    val pane = controller.state.activePane()
    val snapshot = controller.orderFlowFor(pane)
    if (snapshot == null) {
        FotText("No candles available for order-flow analysis.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
        return
    }
    FotText(snapshot.approximationNote, color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    FotBadge(text = snapshot.volumeSemanticsLabel, tone = FotTone.WARNING)
    snapshot.profile?.let { profile ->
        TerminalCard(modifier = Modifier.fillMaxWidth().testTag("orderflow_profile_card"), padding = 8.dp) {
            Text("Volume Profile (${profile.bins.size} bins · ${"%.0f%%".format(Locale.US, profile.valueAreaPercent)} value area)", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            Text("POC ${profile.pointOfControl?.let { "%.5f".format(Locale.US, it) } ?: "n/a"} · VAH ${profile.valueAreaHigh?.let { "%.5f".format(Locale.US, it) } ?: "n/a"} · VAL ${profile.valueAreaLow?.let { "%.5f".format(Locale.US, it) } ?: "n/a"} · Total volume ${String.format(Locale.US, "%.0f", profile.totalVolume)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            Text("OHLCV approximation from synthetic fixture volume — not exchange volume, not tick delta.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
        }
    }
    snapshot.sessions.lastOrNull()?.let { session ->
        TerminalCard(modifier = Modifier.fillMaxWidth(), padding = 8.dp) {
            Text("Latest session profile · ${session.sessionLabel}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            Text("POC ${session.profile.pointOfControl?.let { "%.5f".format(Locale.US, it) } ?: "n/a"} · VAH ${session.profile.valueAreaHigh?.let { "%.5f".format(Locale.US, it) } ?: "n/a"} · VAL ${session.profile.valueAreaLow?.let { "%.5f".format(Locale.US, it) } ?: "n/a"} · ${snapshot.sessions.size} sessions computed", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
        }
    }
    FotSectionHeader(title = "Capability matrix", eyebrow = "DATA-CAPABILITY HONEST")
    snapshot.capabilities.forEach { cap ->
        val available = cap.availability == OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION
        Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).testTag("orderflow_capability_${cap.id}"), verticalAlignment = Alignment.Top) {
            FotBadge(
                text = when (cap.availability) {
                    OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION -> "APPROX"
                    OrderFlowAvailability.NOT_CONFIGURED -> "NOT CONFIGURED"
                    OrderFlowAvailability.NOT_AVAILABLE -> "NOT AVAILABLE"
                },
                tone = when (cap.availability) {
                    OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION -> FotTone.INFO
                    OrderFlowAvailability.NOT_CONFIGURED -> FotTone.WARNING
                    OrderFlowAvailability.NOT_AVAILABLE -> FotTone.NEUTRAL
                },
            )
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(cap.title, color = if (available) colors.textPrimary else colors.textSecondary, style = FotTheme.tokens.type.caption)
                Text(cap.note, color = colors.textMuted, style = FotTheme.tokens.type.caption)
            }
        }
    }
    FotText("Unavailable on this feed: ${snapshot.unavailableLayers.joinToString(", ").ifBlank { "none" }}. OTC FX has no single centralized order book; FOT never fabricates tick, delta or footprint data from OHLC candles.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
}

@Composable
private fun TradePlanningPanel(controller: TerminalController, onOpenCanonical: (String) -> Unit) {
    val colors = FotTheme.tokens.colors
    val pane = controller.state.activePane()
    val analysis = controller.analysisFor(pane)
    val scenario = analysis.selectedScenarioKind?.let { analysis.scenario(it) }
    FotText("Chart-linked planning levels from the latest deterministic analysis. Virtual/paper review only — real order execution is disabled (D13-08 NOT CONFIGURED).", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    if (scenario == null) {
        FotText("No selected long/short scenario: the final decision is ${analysis.finalDecision.name}. Waiting is preferable when evidence is insufficient.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    } else {
        TerminalCard(modifier = Modifier.fillMaxWidth().testTag("terminal_trade_plan_levels"), padding = 8.dp) {
            Text("${scenario.kind.label} · ${scenario.thesis.take(120)}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            Text("Entry zone: ${scenario.entryZone?.let { "${"%.5f".format(Locale.US, it.lower)}–${"%.5f".format(Locale.US, it.upper)}" } ?: "n/a"}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            Text("Stop loss: ${scenario.stopLoss?.let { "%.5f".format(Locale.US, it) } ?: "n/a"} · Invalidation: ${scenario.invalidation.description}", color = colors.negative, style = FotTheme.tokens.type.caption)
            scenario.takeProfitZones.forEach { zone ->
                Text("Take profit: ${"%.5f".format(Locale.US, zone.lower)}–${"%.5f".format(Locale.US, zone.upper)}", color = colors.positive, style = FotTheme.tokens.type.caption)
            }
            Text("${scenario.riskRewardNote} · Setup quality ${scenario.setupQuality?.let { "%.0f".format(Locale.US, it) } ?: "n/a"} · Directional confidence ${scenario.directionalConfidence?.let { "%.0f".format(Locale.US, it) } ?: "n/a"}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
        }
    }
    TerminalCard(modifier = Modifier.fillMaxWidth(), padding = 8.dp) {
        Text("Risk constraints (defaults)", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        Text("Max risk per trade 0.5% · max open positions 1 · max daily loss 2% · min R:R 1.5. Final approval requires human review; Risk Engine can veto.", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
    }
    FotButton(
        text = "Open P2 Trade Planning screen",
        onClick = { onOpenCanonical("trade_plan") },
        variant = FotButtonVariant.SECONDARY,
        size = FotButtonSize.SMALL,
        testTag = "terminal_open_trade_plan",
    )
}

@Composable
private fun VirtualPositionsPanel(onOpenCanonical: (String) -> Unit) {
    val colors = FotTheme.tokens.colors
    FotText("No virtual orders or positions in the chart session. Order placement is not enabled in demo mode; live trading is permanently out of scope.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    TerminalCard(modifier = Modifier.fillMaxWidth().testTag("terminal_virtual_empty"), padding = 8.dp) {
        Text("Virtual positions", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        Text("Use the P2 virtual account screens to review paper orders, positions and history. FOT does not send real broker orders.", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
    }
    FotButton(
        text = "Open virtual positions",
        onClick = { onOpenCanonical("positions") },
        variant = FotButtonVariant.SECONDARY,
        size = FotButtonSize.SMALL,
        testTag = "terminal_open_positions",
    )
}

@Composable
private fun RiskMonitorPanel(controller: TerminalController, onOpenCanonical: (String) -> Unit) {
    val colors = FotTheme.tokens.colors
    val pane = controller.state.activePane()
    val analysis = controller.analysisFor(pane)
    val snapshot = controller.snapshotFor(pane)
    TerminalCard(modifier = Modifier.fillMaxWidth().testTag("terminal_risk_monitor"), padding = 8.dp) {
        Text("Risk veto · ${analysis.riskDecision.verdict.name}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        Text("Veto authority: ${analysis.riskDecision.hasVetoAuthority} · policy ${analysis.riskDecision.policyVersion}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
        analysis.riskDecision.reasons.forEach { reason -> Text("• $reason", color = colors.textSecondary, style = FotTheme.tokens.type.caption) }
        Text("Data quality ${"%.0f".format(Locale.US, analysis.confidence.dataQuality)}/100 · Feed ${snapshot.sourceLabel} · Volume: ${snapshot.volumeSemantics.label}", color = colors.textMuted, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
    }
    FotText("Risk Engine retains veto authority over every signal. No live data or broker connection means risk checks cannot authorize real orders.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    FotButton(
        text = "Open risk monitor",
        onClick = { onOpenCanonical("risk") },
        variant = FotButtonVariant.SECONDARY,
        size = FotButtonSize.SMALL,
        testTag = "terminal_open_risk",
    )
}

@Composable
private fun MarketEventsPanel(controller: TerminalController) {
    val colors = FotTheme.tokens.colors
    val pane = controller.state.activePane()
    val snapshot = controller.snapshotFor(pane)
    FotText("External economic-calendar / news feed: NOT CONFIGURED. Only local session boundaries from the synthetic timestamp axis are shown; no fake events are generated.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    TerminalCard(modifier = Modifier.fillMaxWidth().testTag("terminal_market_events"), padding = 8.dp) {
        Text("Synthetic session axis (UTC)", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        Text("Asia 00:00–08:00 · London 07:00–16:00 · New York 12:00–21:00 (approximate, overlapping). Enable the Sessions layer to shade them on the chart.", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
        Text("Last synthetic candle: ${snapshot.asOfLabel}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
        Text("Trading calendar feed: NOT CONFIGURED · Market events: NOT CONFIGURED", color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
    }
    FotFilterChip(
        text = "Session shading layer",
        selected = controller.isLayerVisible(ChartLayers.SESSIONS),
        onClick = { controller.toggleLayer(ChartLayers.SESSIONS) },
        testTag = "terminal_sessions_toggle",
    )
}
