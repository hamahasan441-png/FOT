package com.fot.feature.workspace.terminal

import com.fot.core.designsystem.components.FotText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fot.core.charts.orderflow.OrderFlowAvailability
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotSectionHeader
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.intelligence.AiLayer
import java.util.Locale

@Composable
internal fun AiPanel(controller: TerminalController) {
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
internal fun OrderFlowPanel(controller: TerminalController) {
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
            Text(if (controller.isLive() || controller.isDataset()) "Approximation from the volume of whole candles. It is not built from single trades." else "OHLCV approximation from synthetic fixture volume — not exchange volume, not tick delta.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
        }
    }
    snapshot.delta?.let { delta ->
        TerminalCard(modifier = Modifier.fillMaxWidth().testTag("orderflow_delta_card")) {
            Text("Buyers against sellers", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
            Text("Last candle ${"%+,.2f".format(Locale.US, delta.last)} · last ${delta.bars} candles ${"%+,.2f".format(Locale.US, delta.sum)}", color = if (delta.sum >= 0) colors.positive else colors.negative, style = FotTheme.tokens.type.caption)
            Text("Buy volume as the exchange states it, not estimated. Add the indicator Volume Delta to see it under the chart.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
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
        val available = cap.availability == OrderFlowAvailability.AVAILABLE || cap.availability == OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION
        Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).testTag("orderflow_capability_${cap.id}"), verticalAlignment = Alignment.Top) {
            FotBadge(
                text = when (cap.availability) {
                    OrderFlowAvailability.AVAILABLE -> "AVAILABLE"
                    OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION -> "APPROX"
                    OrderFlowAvailability.NOT_CONFIGURED -> "NOT CONFIGURED"
                    OrderFlowAvailability.NOT_AVAILABLE -> "NOT AVAILABLE"
                },
                tone = when (cap.availability) {
                    OrderFlowAvailability.AVAILABLE -> FotTone.PRIMARY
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
internal fun TradePlanningPanel(controller: TerminalController, onOpenCanonical: (String) -> Unit) {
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
    // V5 N03: the "Open P2 Trade Planning screen" button was removed; its P2 workspace route now opens this
    // terminal (N03 §6.5), so the button would have reopened the panel it sits in.
}

@Composable
internal fun VirtualPositionsPanel(onOpenCanonical: (String) -> Unit) {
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
internal fun RiskMonitorPanel(controller: TerminalController, onOpenCanonical: (String) -> Unit) {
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
internal fun MarketEventsPanel(controller: TerminalController) {
    val colors = FotTheme.tokens.colors
    val pane = controller.state.activePane()
    val snapshot = controller.snapshotFor(pane)
    FotText("External economic-calendar / news feed: NOT CONFIGURED. Only local session boundaries are shown; no fake events are generated.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
    TerminalCard(modifier = Modifier.fillMaxWidth().testTag("terminal_market_events"), padding = 8.dp) {
        Text(if (snapshot.isSynthetic) "Synthetic session axis (UTC)" else "Sessions (UTC)", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        Text("Asia 00:00–08:00 · London 07:00–16:00 · New York 12:00–21:00 (approximate, overlapping). Enable the Sessions layer to shade them on the chart.", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
        Text("${if (snapshot.isSynthetic) "Last synthetic candle" else "Last finished candle"}: ${snapshot.asOfLabel}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
        Text("Trading calendar feed: NOT CONFIGURED · Market events: NOT CONFIGURED", color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
    }
    FotFilterChip(
        text = "Session shading layer",
        selected = controller.isLayerVisible(ChartLayers.SESSIONS),
        onClick = { controller.toggleLayer(ChartLayers.SESSIONS) },
        testTag = "terminal_sessions_toggle",
    )
}
