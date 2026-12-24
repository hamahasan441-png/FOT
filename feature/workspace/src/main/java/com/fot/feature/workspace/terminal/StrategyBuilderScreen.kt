package com.fot.feature.workspace.terminal

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.evolution.StrategyFile
import com.fot.core.common.format.PriceFormatter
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
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.StrategyLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Visual strategy builder + research backtest workspace. Rules are composed in the typed strategy
 * DSL (operands, operators, rule trees); no arbitrary user code is executed. Every saved variant is
 * a DRAFT version; promotion requires evidence, risk validation, test reports and owner approval.
 */
@Composable
fun StrategyBuilderScreen(
    controller: TerminalController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FotTheme.tokens.colors
    val draft = controller.builderDraft
    val indicators = controller.builderIndicatorOptions()
    val selectedIndicator = indicators.firstOrNull { it.id == draft.indicatorId }
    var showDetail by remember { mutableStateOf(false) }
    val files = rememberStrategyFiles(controller)
    val priceCrossMode = draft.entryMode in setOf("CROSSES_ABOVE", "CROSSES_BELOW", "ABOVE", "BELOW")
    val thresholdStep = when (draft.indicatorId) {
        "rsi", "cci", "williams_r" -> 5.0
        "zscore" -> 0.5
        "stochastic" -> 5.0
        else -> 1.0
    }
    val ruleModes = controller.builderRuleModes()
    val modeLabel = ruleModes.firstOrNull { it.first == draft.entryMode }?.second ?: draft.entryMode
    val selected = controller.selectedStrategy()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(10.dp)
            .testTag("strategy_builder_screen"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FotButton(text = "Back", onClick = onBack, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "builder_back")
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Strategy Builder", color = colors.textPrimary, style = FotTheme.tokens.type.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    FotBadge(text = "SYNTHETIC RESEARCH ONLY", tone = FotTone.WARNING)
                }
                Text("Typed rule DSL · DRAFT versions · synthetic backtests", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            }
        }

        TerminalCard(modifier = Modifier.fillMaxWidth().padding(top = 0.dp), padding = 8.dp) {
            Text("Lifecycle gates", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            Text(
                StrategyLifecycle.entries.joinToString(" → ") { it.name } + "  (plus REJECTED / ARCHIVED retention)",
                color = colors.textSecondary,
                style = FotTheme.tokens.type.caption,
                modifier = Modifier.padding(top = 2.dp),
            )
            Text(
                "Promotion requires evidence, immutable version, test report, risk validation, owner approval and rollback capability. In synthetic demo mode the maximum reachable state is DRAFT; promotions are blocked.",
                color = colors.warning,
                style = FotTheme.tokens.type.caption,
                modifier = Modifier.padding(top = 2.dp),
            )
        }

        // ------------------------------------------------------------ builder form
        TerminalCard(modifier = Modifier.fillMaxWidth().testTag("builder_form"), padding = 8.dp, borderColor = colors.accent.copy(alpha = 0.4f)) {
            Text("Visual rule builder", color = colors.textPrimary, style = FotTheme.tokens.type.label, fontWeight = FontWeight.SemiBold)
            FotTextField(
                value = draft.name,
                onValueChange = { value -> controller.updateBuilderDraft { it.copy(name = value.take(48)) } },
                label = "Strategy name",
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                testTag = "builder_name",
            )
            Text("Category", color = colors.textMuted, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                StrategyCategory.entries.forEach { category ->
                    FotFilterChip(
                        text = category.name.lowercase().replace('_', ' '),
                        selected = draft.category == category,
                        onClick = { controller.updateBuilderDraft { it.copy(category = category) } },
                        testTag = "builder_category_${category.name}",
                    )
                }
            }
            Text("Indicator (entry/exit dependency)", color = colors.textMuted, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                indicators.forEach { meta ->
                    FotFilterChip(
                        text = meta.name,
                        selected = draft.indicatorId == meta.id,
                        onClick = { controller.updateBuilderDraft { it.copy(indicatorId = meta.id) } },
                        testTag = "builder_indicator_${meta.id}",
                    )
                }
            }
            if (selectedIndicator != null) {
                Text(
                    "${selectedIndicator.description} Warm-up ${selectedIndicator.warmUpBars} bars · params ${selectedIndicator.params.joinToString { "${it.key}=${it.defaultValue}" }} · outputs ${selectedIndicator.outputs.joinToString { it.key }}",
                    color = colors.textMuted,
                    style = FotTheme.tokens.type.caption,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Text("Entry rule (exit uses the inverse condition)", color = colors.textMuted, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ruleModes.forEach { (mode, label) ->
                    FotFilterChip(
                        text = label.substringBefore(" ("),
                        selected = draft.entryMode == mode,
                        onClick = { controller.updateBuilderDraft { it.copy(entryMode = mode) } },
                        testTag = "builder_mode_$mode",
                    )
                }
            }
            Text(modeLabel, color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
            if (!priceCrossMode) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Text("Threshold: ${"%.2f".format(Locale.US, draft.threshold)}", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f).testTag("builder_threshold_value"))
                    FotButton(text = "−", onClick = { controller.updateBuilderDraft { it.copy(threshold = it.threshold - thresholdStep) } }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_threshold_dec")
                    Spacer(Modifier.width(4.dp))
                    FotButton(text = "+", onClick = { controller.updateBuilderDraft { it.copy(threshold = it.threshold + thresholdStep) } }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_threshold_inc")
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                Text("Stop loss: ${"%.2f".format(Locale.US, draft.stopPercent)}%", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f).testTag("builder_stop_value"))
                FotButton(text = "−", onClick = { controller.updateBuilderDraft { it.copy(stopPercent = (it.stopPercent - 0.25).coerceAtLeast(0.25)) } }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_stop_dec")
                Spacer(Modifier.width(4.dp))
                FotButton(text = "+", onClick = { controller.updateBuilderDraft { it.copy(stopPercent = it.stopPercent + 0.25) } }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_stop_inc")
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                Text("Target: ${"%.2f".format(Locale.US, draft.targetRR)}R reward:risk", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f).testTag("builder_target_value"))
                FotButton(text = "−", onClick = { controller.updateBuilderDraft { it.copy(targetRR = (it.targetRR - 0.25).coerceAtLeast(0.5)) } }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_target_dec")
                Spacer(Modifier.width(4.dp))
                FotButton(text = "+", onClick = { controller.updateBuilderDraft { it.copy(targetRR = it.targetRR + 0.25) } }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_target_inc")
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                Text("Risk per trade: ${"%.2f".format(Locale.US, draft.riskPercent)}% of equity", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f).testTag("builder_risk_value"))
                FotButton(text = "−", onClick = { controller.updateBuilderDraft { it.copy(riskPercent = (it.riskPercent - 0.1).coerceAtLeast(0.1)) } }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_risk_dec")
                Spacer(Modifier.width(4.dp))
                FotButton(text = "+", onClick = { controller.updateBuilderDraft { it.copy(riskPercent = it.riskPercent + 0.1) } }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_risk_inc")
            }
            if (selectedIndicator != null) {
                val outputKey = selectedIndicator.outputs.firstOrNull { it.key.contains("hist", ignoreCase = true) }?.key ?: selectedIndicator.outputs.first().key
                Text(
                    "Rule tree: entry = ${draft.entryMode}(${if (priceCrossMode) "close" else "${selectedIndicator.id}.$outputKey"}, ${if (priceCrossMode) "${selectedIndicator.id}.$outputKey" else "constant ${draft.threshold}"}) · exit = inverse · timeframe filter = all · regime filter = synthetic research only",
                    color = colors.textMuted,
                    style = FotTheme.tokens.type.caption,
                    modifier = Modifier.padding(top = 4.dp).testTag("builder_rule_preview"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                FotButton(
                    text = "Save DRAFT version & backtest",
                    onClick = { controller.buildCustomStrategyFromDraft() },
                    size = FotButtonSize.SMALL,
                    testTag = "builder_save_button",
                )
                Text("Runs on ${controller.state.activePane().instrumentId} ${controller.state.activePane().timeframeLabel} of the chart", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            }
            controller.builderMessage?.let { message ->
                Text(message, color = colors.accent, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 3.dp).testTag("builder_message"))
            }
        }

        // ------------------------------------------------------------ backtest result
        controller.strategyError?.let { error -> Text(error, color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("builder_error")) }
        val backtest = controller.backtest
        if (backtest != null) {
            val report = backtest.report
            TerminalCard(modifier = Modifier.fillMaxWidth().testTag("builder_backtest_result"), padding = 8.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Backtest · ${backtest.strategy.name} v${backtest.strategy.version}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    FotBadge(text = report.status.name, tone = if (report.status.name == "OK") FotTone.BULL else FotTone.WARNING)
                }
                Text("${backtest.symbol} ${backtest.timeframeLabel} · lifecycle ${backtest.strategy.lifecycle.name} · engine ${report.engineVersion} · bars ${report.startIndex + 1}–${report.endIndex + 1} · look-ahead guard ${report.lookAheadGuard}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                if (report.errors.isNotEmpty()) {
                    Text(report.errors.joinToString("; "), color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
                }
                report.metrics?.let { m ->
                    Text(
                        "Total return ${"%.2f%%".format(Locale.US, m.totalReturnPct)} · Max drawdown ${"%.2f%%".format(Locale.US, m.maxDrawdownPct)} · Win rate ${m.winRatePct?.let { "%.1f%%".format(Locale.US, it) } ?: "n/a"} · Profit factor ${m.profitFactor?.let { "%.2f".format(Locale.US, it) } ?: "n/a"} · Expectancy ${m.expectancyR?.let { "%.2fR".format(Locale.US, it) } ?: "n/a"} · Avg trade ${m.avgTradeR?.let { "%.2fR".format(Locale.US, it) } ?: "n/a"}",
                        color = colors.textSecondary,
                        style = FotTheme.tokens.type.caption,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                    Text("Trades ${m.tradeCount} · exposure ${"%.1f%%".format(Locale.US, m.exposurePct)} · sample size ${m.sampleSize} bars · costs: commission 5.0/trade + 0.02% slippage", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                }
                Text(report.note, color = colors.textMuted, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
                if (report.trades.isNotEmpty()) {
                    Text("Trades (last ${minOf(5, report.trades.size)})", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                    report.trades.takeLast(5).forEach { trade ->
                        Text(
                            "${trade.direction.name} entry ${PriceFormatter.text(trade.entryPrice)} → exit ${PriceFormatter.text(trade.exitPrice)} · stop ${PriceFormatter.text(trade.stopPrice)} · target ${PriceFormatter.text(trade.targetPrice)} · ${"%+.2fR".format(Locale.US, trade.rMultiple)} · ${trade.exitReason}",
                            color = if (trade.netPnl >= 0) FotTheme.tokens.chart.upCandle else FotTheme.tokens.chart.downCandle,
                            style = FotTheme.tokens.type.caption,
                        )
                    }
                }
            }
        }

        // ------------------------------------------------------------ walk-forward
        val wf = controller.walkForward
        if (wf != null) {
            TerminalCard(modifier = Modifier.fillMaxWidth().testTag("builder_walkforward_result"), padding = 8.dp) {
                Text("Walk-forward analysis", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                Text(
                    "${wf.windows.size} rolling windows · evaluated ${wf.aggregate.evaluatedWindows} · OOS trades ${wf.aggregate.totalOutOfSampleTrades} · OOS win rate ${wf.aggregate.outOfSampleWinRatePct?.let { "%.1f%%".format(Locale.US, it) } ?: "n/a"} · compounded OOS return ${wf.aggregate.compoundedOutOfSampleReturnPct?.let { "%.2f%%".format(Locale.US, it) } ?: "n/a"} · worst OOS drawdown ${wf.aggregate.worstOutOfSampleDrawdownPct?.let { "%.2f%%".format(Locale.US, it) } ?: "n/a"}",
                    color = colors.textSecondary,
                    style = FotTheme.tokens.type.caption,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Text(wf.aggregate.note, color = colors.textMuted, style = FotTheme.tokens.type.caption)
                Text("Look-ahead guard: ${wf.lookAheadGuard} · engine ${wf.engineVersion} · synthetic research only", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            }
        }

        // ------------------------------------------------------------ saved versions / catalog
        FotSectionHeader(title = "Strategies & saved versions (${controller.strategies().size})", eyebrow = "SELECT · BACKTEST · COMPARE")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FotButton(text = "Run backtest for ${selected.name.take(22)}", onClick = { controller.runBacktest(selected.id) }, size = FotButtonSize.SMALL, testTag = "builder_run_backtest")
            FotButton(text = "Walk-forward", onClick = { controller.runWalkForward(selected.id) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_run_walkforward")
            FotButton(text = if (showDetail) "Hide rules" else "Show rules", onClick = { showDetail = !showDetail }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "builder_toggle_detail")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space3), verticalAlignment = Alignment.CenterVertically) {
            var confirm by remember(selected.id) { mutableStateOf(false) }
            FotButton(text = "Save to a file", onClick = { files.save(selected) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_export")
            FotButton(text = "Read a file", onClick = files.open, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "builder_import")
            if (controller.isOwnStrategy(selected.id)) FotButton(
                text = if (confirm) "Delete for good" else "Delete",
                onClick = { if (confirm) controller.deleteOwnStrategy(selected.id) else confirm = true },
                variant = if (confirm) FotButtonVariant.DESTRUCTIVE else FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "builder_delete",
            )
        }
        controller.backtestHistory.takeIf { it.size > 1 }?.let { history ->
            TerminalCard(modifier = Modifier.fillMaxWidth().testTag("builder_compare_card"), padding = 8.dp) {
                Text("Variant comparison", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                history.forEach { item ->
                    val m = item.report.metrics
                    Text(
                        "${item.strategy.name} v${item.strategy.version} · ${item.symbol} ${item.timeframeLabel} · ${item.strategy.lifecycle.name} · ${m?.let { "ret ${"%.2f%%".format(Locale.US, it.totalReturnPct)} · DD ${"%.2f%%".format(Locale.US, it.maxDrawdownPct)} · ${it.tradeCount} trades · expectancy ${it.expectancyR?.let { r -> "%.2fR".format(Locale.US, r) } ?: "n/a"}" } ?: item.report.status.name}",
                        color = colors.textSecondary,
                        style = FotTheme.tokens.type.caption,
                        modifier = Modifier.padding(vertical = 1.dp),
                    )
                }
            }
        }
        controller.strategies().forEach { strategy ->
            val isSelected = strategy.id == controller.selectedStrategyId
            FotCard(
                modifier = Modifier.fillMaxWidth().testTag("builder_strategy_${strategy.id}"),
                padding = 6.dp,
                borderColor = if (isSelected) colors.accent.copy(alpha = 0.6f) else null,
                onClick = {
                    controller.selectStrategy(strategy.id)
                    showDetail = true
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${strategy.name} · v${strategy.version}", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${strategy.id} · ${strategy.category.name} · parent ${strategy.parentVersionId ?: "—"} · reports ${strategy.testReports.size} · ${if (strategy.syntheticResearchOnly) "synthetic research only" else "non-synthetic" }",
                            color = colors.textMuted,
                            style = FotTheme.tokens.type.caption,
                        )
                    }
                    FotBadge(text = strategy.lifecycle.name, tone = if (strategy.lifecycle == StrategyLifecycle.DRAFT) FotTone.INFO else FotTone.NEUTRAL)
                }
                if (showDetail && isSelected) {
                    Text("Entry: ${strategy.entryRules}", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
                    Text("Exit: ${strategy.exitRules}", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
                    strategy.invalidationRules?.let { Text("Invalidation: $it", color = colors.textMuted, style = FotTheme.tokens.type.caption) }
                    Text("Stop: ${strategy.stopRule} · Target: ${strategy.targetRule} · Risk: ${strategy.riskRequirements}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    Text("Indicators: ${strategy.indicatorDependencies.joinToString { "${it.indicatorId}(${it.params})" }.ifBlank { "none" }} · Data: ${strategy.requiredMarketData.joinToString { it.name }}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    Text("Regime assumptions: ${strategy.regimeAssumptions.joinToString("; ").take(180)}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    Text("Known weaknesses: ${strategy.knownWeaknesses.joinToString("; ").take(180)}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    Text("Owner approval: ${strategy.ownerApproval?.let { "present" } ?: "NOT PRESENT"} · Risk validation: ${strategy.riskValidation?.let { "present" } ?: "NOT PRESENT"} · Promotion guard: owner approval + evidence required (blocked in demo)", color = colors.warning, style = FotTheme.tokens.type.caption)
                }
                }
            }
        }
        Text(
            "Backtests and walk-forward runs use the candles of the chart, next-bar-open fills, stop-first intrabar ordering and explicit costs. They are research diagnostics, not evidence of future performance. No strategy is promoted, deployed or connected to a broker.",
            color = colors.textMuted,
            style = FotTheme.tokens.type.caption,
        )
    }
}

private class StrategyFiles(val save: (StrategyDefinition) -> Unit, val open: () -> Unit)

/** The file pickers of Android. FOT needs no permission for them and sees only the file that the owner picks. */
@Composable
private fun rememberStrategyFiles(controller: TerminalController): StrategyFiles {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    // The ID and not the text, because the screen can be made again while the picker is open.
    var saving by rememberSaveable { mutableStateOf<String?>(null) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val strategy = saving?.let(controller::strategyById)
        saving = null
        if (uri != null && strategy != null) scope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(StrategyFile.write(strategy).toByteArray()) } }.isSuccess }
            controller.strategyFileMessage(if (done) "Wrote ${strategy.name} v${strategy.version} to the file." else "The file could not be written.")
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { checkNotNull(resolver.openInputStream(uri)).use { StrategyFile.text(it) } }.getOrNull() }
            if (text == null) controller.strategyFileMessage("The file could not be read.") else controller.importStrategy(text)
        }
    }
    return StrategyFiles(
        save = { s -> saving = s.id; create.launch("${s.name.filter { it.isLetterOrDigit() || it == ' ' }.trim().ifBlank { "strategy" }}.json") },
        open = { open.launch(arrayOf("application/json", "text/*", "application/octet-stream")) },
    )
}
