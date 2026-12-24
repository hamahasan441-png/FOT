package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.fotReducedMotion
import com.fot.core.common.format.EnumLabels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.fx.fotSurface
import com.fot.core.p23.quant.AbsorptionEvent
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.DomAnalytics
import com.fot.core.p23.quant.FlowHypothesisStatus
import com.fot.core.p23.quant.FootprintLevel
import com.fot.core.p23.quant.InstitutionalOverlayStyle
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.core.p23.quant.OrderFlowAnalytics
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.feature.workspace.terminal.FotChartLegend
import java.util.Locale

/** Panels that show more with single trades. */
private val TRADE_PANELS = setOf(InstitutionalWorkspace.FOOTPRINT, InstitutionalWorkspace.ORDER_FLOW, InstitutionalWorkspace.VOLUME_PROFILE, InstitutionalWorkspace.BIG_TRADE, InstitutionalWorkspace.LIQUIDITY)

@Composable
internal fun AnalyticsPanel(
    controller: InstitutionalTerminalController,
    step: ReplayStepReport,
    modifier: Modifier = Modifier,
    marketType: QuantMarketType,
    autonomousController: AutonomousController?,
    researchBusy: Boolean,
    onRunResearch: () -> Unit,
    onAblationStep: (Int) -> Unit,
    onClose: (() -> Unit)?,
    /** V5 N03: the unified Dual HVN workspace shows the dual-HVN view of the Volume Profile data. */
    dualHvn: Boolean = false,
) {
    val motionOn = !fotReducedMotion()
    Column(modifier.fotSurface(T.radius.tight)) {
        Row(Modifier.fillMaxWidth().fotBar(lineAtBottom = true).padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            FotText("${(if (dualHvn) UnifiedTerminalWorkspace.DUAL_HVN.label else controller.workspace.label).uppercase(Locale.US)} · ANALYTICS", color = T.colors.textPrimary, style = T.type.section, modifier = Modifier.weight(1f))
            FotBadge("SIMULATED / RESEARCH", FotTone.WARNING)
            if (onClose != null) FotIconButton(Icons.Filled.MoreHoriz, "Collapse panel", onClose, modifier = Modifier.size(30.dp))
        }
        FotHairline()
        // Outside the animated part, so a change between these panels does not stop the trades.
        val trades = autonomousController?.trades?.takeIf { dualHvn || controller.workspace in TRADE_PANELS }
        if (trades != null) TradeFlowStrip(trades)
        val flow = trades?.flow
        val motion = T.motion
        AnimatedContent(
            targetState = controller.workspace to dualHvn,
            transitionSpec = {
                (fadeIn(tween(motion.effective(motion.workspaceTransitionMs, motionOn))) + slideInVertically(tween(motion.effective(motion.workspaceTransitionMs, motionOn))) { it / 24 })
                    .togetherWith(fadeOut(tween(motion.effective(70, motionOn))))
            },
            label = "institutional_workspace_panel",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { (ws, dual) ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                // V5 C02: legend of every active order-flow layer with its data-quality state.
                controller.chartLayer()?.let { chartLayer ->
                    FotChartLegend(
                        entries = chartLayer.legend(),
                        modifier = Modifier.padding(horizontal = T.space.space3),
                        onPaneResize = controller::resizeFlowPane,
                    )
                }
                val seen = if (flow == null) step else step.with(flow)
                if (flow != null && (dual || ws == InstitutionalWorkspace.VOLUME_PROFILE)) TradeProfilePanel(flow)
                if (dual) DualHvnPanel(step) else when (ws) {
                    InstitutionalWorkspace.TRADING_FOCUS -> FocusPanel(controller, step)
                    InstitutionalWorkspace.FOOTPRINT -> FootprintPanel(controller, seen)
                    InstitutionalWorkspace.ORDER_FLOW -> OrderFlowPanel(seen)
                    InstitutionalWorkspace.VOLUME_PROFILE -> VolumeProfilePanel(step)
                    InstitutionalWorkspace.BIG_TRADE -> BigTradePanel(seen)
                    InstitutionalWorkspace.LIQUIDITY -> LiquidityPanel(seen)
                    InstitutionalWorkspace.MASTER_TRADER -> MasterTraderPanel(controller, step, autonomousController)
                    InstitutionalWorkspace.STRATEGY_RESEARCH -> StrategyResearchPanel(controller, researchBusy, onRunResearch, onAblationStep)
                    InstitutionalWorkspace.REPLAY -> ReplayPanel(controller, step)
                    InstitutionalWorkspace.PAPER_TRADING -> PaperTradingPanel(controller, step)
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Composable
internal fun DecisionSummary(step: ReplayStepReport, compact: Boolean = false) {
    val decision = step.decision
    if (decision == null) {
        FotNotice("No strategy decision available for this bar.", tone = T.colors.unknown)
        return
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        FotBadge(decision.action.name, actionTone(decision.action.name), modifier = Modifier.testTag("institutional_decision_action"))
        FotBadge("RISK ${decision.riskStatus.name}", riskTone(decision.riskStatus), modifier = Modifier.testTag("institutional_decision_risk"))
        FotBadge("DQ ${qualityLabel(decision.dataQuality)}", qualityTone(decision.dataQuality))
    }
    FotKeyValueRow("Dominant scenario", EnumLabels.label(decision.dominantScenario))
    FotKeyValueRow("Confidence", fmtNum(decision.confidence * 100.0, 0, "%"))
    FotKeyValueRow("Strategy", decision.strategyVersion)
    FotKeyValueRow("Profile configuration", decision.profileConfiguration)
    FotKeyValueRow("Big Trade mode", EnumLabels.label(decision.bigTradeMode))
    FotKeyValueRow("R:R", fmtNum(decision.riskRewardRatio, 2))
    FotKeyValueRow("Data quality", qualityLabel(decision.dataQuality))
    if (!compact) {
        if (decision.riskReasons.isNotEmpty()) FotNotice("Risk: ${decision.riskReasons.joinToString("; ").take(260)}", tone = if (decision.riskStatus == RiskState.PASS) T.colors.textSecondary else T.colors.warning)
    }
}

@Composable
private fun FocusPanel(controller: InstitutionalTerminalController, step: ReplayStepReport) {
    FotPanelSection("Decision", trailing = "BIG BUY/SELL ALONE NEVER ENTERS") { DecisionSummary(step) }
    FotPanelSection("Profile A · Developing") {
        val a = step.profileA
        if (a == null) FotNotice("Profile A unavailable.", tone = T.colors.unknown) else {
            FotKeyValueRow("POC", fmtBd(a.poc, 2), valueColor = T.colors.accent)
            FotKeyValueRow("VAH / VAL", "${fmtBd(a.vah, 2)} / ${fmtBd(a.valLevel, 2)}")
            FotKeyValueRow("HVN / LVN", "${a.hvn.size} / ${a.lvn.size}")
            FotKeyValueRow("Session H / L", "${fmtBd(a.sessionHigh, 2)} / ${fmtBd(a.sessionLow, 2)}")
            FotKeyValueRow("Window", a.windowLabel)
            if (a.approximation) FotText("OHLCV volume approximation · not trade-by-trade volume", color = T.colors.warning, style = T.type.numericDense)
        }
    }
    FotPanelSection("Profile B · Adaptive Reference") {
        val b = step.profileB
        val ad = step.adaptiveProfile
        if (b == null) FotNotice("Profile B unavailable (insufficient history).", tone = T.colors.unknown) else {
            FotKeyValueRow("POC", fmtBd(b.poc, 2), valueColor = T.colors.accent)
            FotKeyValueRow("VAH / VAL", "${fmtBd(b.vah, 2)} / ${fmtBd(b.valLevel, 2)}")
            FotKeyValueRow("Selected window", b.windowLabel)
            FotKeyValueRow("Selection reason", b.selectionReason, mono = false)
            FotKeyValueRow("Stability / confidence", "${fmtNum(b.stabilityScore, 2)} / ${fmtNum(b.confidence, 2)}")
            FotKeyValueRow("Transition", EnumLabels.label(b.transition))
            FotKeyValueRow("Version", b.version.toString())
            if (ad != null) FotKeyValueRow("Candidates evaluated", ad.candidates.size.toString())
        }
    }
    FotPanelSection("Chart layers") {
        controller.overlays.forEach { style ->
            OverlayToggleRow(controller, style)
        }
    }
}

@Composable
private fun OverlayToggleRow(controller: InstitutionalTerminalController, style: InstitutionalOverlayStyle) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(parseHex(style.colorHex, T.colors.accent)))
        Spacer(Modifier.width(6.dp))
        FotText(style.label, style = T.type.label, modifier = Modifier.weight(1f), maxLines = 1)
        Surface(
            onClick = { controller.toggleOverlay(style.layerId) },
            shape = RoundedCornerShape(3.dp), color = if (style.enabled) T.colors.accentSubtle else T.colors.surfaceRaised,
            border = BorderStroke(1.dp, if (style.enabled) T.colors.accent else T.colors.borderStrong),
            modifier = Modifier.testTag("overlay_toggle_${style.layerId}"),
        ) {
            FotText(if (style.enabled) "ON" else "OFF", color = if (style.enabled) T.colors.accent else T.colors.textMuted, style = T.type.numericDense, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
        }
    }
}

private fun trueFootprintReasonLabel(reason: String?): String = when (reason) {
    "OHLCV_APPROXIMATION" -> "OHLCV APPROXIMATION"
    "SYNTHETIC_DATA" -> "SYNTHETIC DATA"
    "INFERRED_SIDE" -> "INFERRED SIDE"
    "UNKNOWN_SIDE" -> "SIDE NOT PROVIDER-VERIFIED"
    "NO_ACCEPTED_TRADES" -> "NO ACCEPTED TRADES"
    "INVALID_INTERVAL" -> "INVALID INTERVAL"
    else -> "NOT A TRUE FOOTPRINT"
}

/** The rows around the most traded price, the highest price on top. */
internal fun ladder(levels: List<FootprintLevel>, rows: Int = 24): List<FootprintLevel> {
    val from = (levels.indexOfFirst { it.isPoc }.coerceAtLeast(0) - rows / 2).coerceIn(0, (levels.size - rows).coerceAtLeast(0))
    return levels.drop(from).take(rows)
}

@Composable
private fun FootprintPanel(controller: InstitutionalTerminalController, step: ReplayStepReport) {
    val fp = step.footprint
    FotPanelSection("Footprint mode & data quality") {
        if (fp == null) {
            FotNotice("Footprint UNAVAILABLE: no trade events and approximation disabled.", tone = T.colors.negative, testTag = "footprint_unavailable_notice")
        } else {
            FotKeyValueRow("Mode", EnumLabels.label(fp.mode))
            FotKeyValueRow("Quality", qualityLabel(fp.quality))
            FotKeyValueRow("Genuine trade footprint", if (fp.isTrueFootprint) "YES" else "NO — " + trueFootprintReasonLabel(fp.trueFootprintReason))
            FotKeyValueRow("Events input / accepted", "${fp.inputEventCount} / ${fp.acceptedEventCount}")
            FotKeyValueRow("Duplicate / gap / unknown side", "${fp.duplicateCount} / ${fp.sequenceGapCount} / ${fp.unknownSideCount}")
            FotKeyValueRow("Imbalance ratio / method", "${fp.settings.imbalanceRatio} / ${EnumLabels.label(fp.settings.method)}")
            if (fp.approximationUsed) {
                FotNotice("Displayed ladder is a VOLUME approximation from OHLCV bars, not Bid × Ask. " +
                    if (fp.barSidesStated) "Delta and CVD use the buy volume that the exchange states for every bar." else "Delta/CVD aggressor flow is UNAVAILABLE.", tone = T.colors.warning, testTag = "footprint_approx_notice")
            }
            if (fp.warnings.isNotEmpty()) FotNotice(fp.warnings.first(), tone = T.colors.warning)
        }
    }
    val bar = fp?.bars?.lastOrNull()
    FotPanelSection("Latest bar delta & imbalances", trailing = "BAR ${bar?.let { fmtTime(it.startMs) } ?: "—"}") {
        if (bar == null) {
            FotNotice("No footprint bar.", tone = T.colors.unknown)
        } else {
            FotKeyValueRow("Total volume", fmtBd(bar.totalVolume, 2))
            FotKeyValueRow("Bid / Ask volume", "${fmtBd(bar.bidVolume, 2)} / ${fmtBd(bar.askVolume, 2)}")
            FotKeyValueRow("Delta", fmtBd(bar.delta, 2), valueColor = if (bar.delta.signum() >= 0) T.colors.positive else T.colors.negative)
            FotKeyValueRow("POC", fmtBd(bar.pocPrice, 2), valueColor = T.colors.accent)
            FotKeyValueRow("Trades / levels", "${bar.tradeCount} / ${bar.levels.size}")
            FotKeyValueRow("Imbalances / stacked", "${bar.imbalances.size} / ${bar.stackedImbalances.size}")
            if (bar.approximation) FotText(if (bar.sidesStated) "Imbalances need the volume at every price." else "Delta and imbalances disabled for OHLCV approximation.", color = T.colors.warning, style = T.type.numericDense)
        }
    }
    FotPanelSection("Compact footprint ladder") {
        if (bar == null) {
            FotEmptyState("No footprint data", "Connect a trade-event feed for genuine Bid × Ask cells.", compact = true)
        } else {
            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                FotText("BID", color = T.chart.bid, style = T.type.numericDense, modifier = Modifier.weight(1f))
                FotText("PRICE", color = T.colors.textSecondary, style = T.type.numericDense, modifier = Modifier.width(64.dp))
                FotText("ASK", color = T.chart.ask, style = T.type.numericDense, modifier = Modifier.weight(1f))
                FotText("FLAGS", color = T.colors.textSecondary, style = T.type.numericDense, modifier = Modifier.width(42.dp))
            }
            ladder(bar.levels).forEach { lvl ->
                Row(Modifier.fillMaxWidth().background(if (lvl.isPoc) T.colors.accentSubtle else Color.Transparent).padding(vertical = 1.5.dp)) {
                    FotText(if (bar.approximation) "—" else fmtSize(lvl.bidVolume), color = if (bar.approximation) T.colors.textMuted else T.chart.bid, style = T.type.numericDense, modifier = Modifier.weight(1f))
                    FotText(fmtBd(lvl.price, 2), color = if (lvl.isPoc) T.colors.accent else T.colors.textPrimary, style = T.type.numericDense, modifier = Modifier.width(64.dp))
                    FotText(if (bar.approximation) fmtSize(lvl.totalVolume) else fmtSize(lvl.askVolume), color = if (bar.approximation) T.colors.textSecondary else T.chart.ask, style = T.type.numericDense, modifier = Modifier.weight(1f))
                    val flags = buildString {
                        if (lvl.isPoc) append("POC ")
                        if (lvl.stackedBuy) append("SB ")
                        if (lvl.stackedSell) append("SS ")
                    }.trim()
                    FotText(flags, color = T.colors.accent, style = T.type.numericDense, modifier = Modifier.width(42.dp), maxLines = 1)
                }
            }
        }
    }
    FotPanelSection("Imbalance controls") {
        val s = fp?.settings
        if (s == null) FotNotice("Settings unavailable.", tone = T.colors.unknown) else {
            FotKeyValueRow("Ratio", s.imbalanceRatio.toPlainString())
            FotKeyValueRow("Min volume / sample", "${s.minImbalanceVolume.toPlainString()} / ${s.minSampleSize}")
            FotKeyValueRow("Stacked levels", s.stackedMinLevels.toString())
            FotKeyValueRow("Method", EnumLabels.label(s.method))
            FotKeyValueRow("Tick size", s.tickSize.toPlainString())
            if (s.rowTicks > 1) FotKeyValueRow("Row height", s.rowSize.toPlainString())
            FotText("Instrument-aware settings; no universal ratio is hard-coded.", color = T.colors.textMuted, style = T.type.numericDense)
        }
    }
    FotPanelSection("Time & Sales", trailing = "BOUNDED BUFFER") {
        val ts = step.timeSales
        if (ts == null) FotNotice("Time & Sales UNAVAILABLE — no trade-event stream connected. Rows are never fabricated from candles.", tone = T.colors.unknown, testTag = "time_sales_unavailable_notice")
        else {
            FotKeyValueRow("Rows / total seen", "${ts.rows.size} / ${ts.totalTradesSeen}")
            FotNotice(ts.rows.takeLast(6).joinToString("\n") { "${fmtClock(it.timestampMs)} ${fmtBd(it.price, 2)} × ${fmtSize(it.quantity)} ${EnumLabels.label(it.side)}${if (it.isBigTrade) " BIG" else ""}" }, tone = T.colors.textSecondary)
        }
    }
}

@Composable
private fun OrderFlowPanel(step: ReplayStepReport) {
    val of = step.orderFlow
    FotPanelSection("Order Flow") {
        if (of == null) FotNotice("Order Flow UNAVAILABLE.", tone = T.colors.unknown) else {
            FotKeyValueRow("Classification", EnumLabels.label(of.classification), valueColor = if (of.classification.name == "PROVIDER_VERIFIED") T.colors.positive else T.colors.warning)
            FotKeyValueRow("Note", of.classificationNote, mono = false)
            FotKeyValueRow("Proxy", if (of.isProxy) "YES — explicitly labelled" else "NO")
            FotKeyValueRow("Warnings", of.warnings.firstOrNull() ?: "none", mono = false)
        }
    }
    if (of != null) {
        FotPanelSection("Delta & CVD") {
            val cvd = of.cvd
            FotKeyValueRow("Side classification", EnumLabels.label(cvd.classification))
            FotKeyValueRow("Cumulative delta", fmtBd(cvd.cumulativeDelta, 2), valueColor = if (cvd.cumulativeDelta.signum() >= 0) T.colors.positive else T.colors.negative)
            FotKeyValueRow("Session delta", fmtBd(cvd.sessionDelta, 2))
            FotKeyValueRow("Rolling delta", fmtBd(cvd.rollingDelta, 2))
            FotKeyValueRow("CVD slope", fmtNum(cvd.slope, 4))
            FotKeyValueRow("Divergence", cvd.divergence.label)
            FotKeyValueRow("Price/CVD disagreement", if (cvd.priceCvdDisagreement) "YES" else "NO")
            FotKeyValueRow("Reset mode", EnumLabels.label(cvd.config.resetMode))
            if (cvd.classification.name != "PROVIDER_VERIFIED") FotNotice(cvd.classificationNote, tone = T.colors.warning)
        }
        FotPanelSection("Aggression") {
            val a = of.aggression
            FotKeyValueRow("Buy / sell volume", "${fmtBd(a.buyVolume, 2)} / ${fmtBd(a.sellVolume, 2)}")
            FotKeyValueRow("Unknown volume", fmtBd(a.unknownVolume, 2))
            FotKeyValueRow("Net delta", fmtBd(a.netDelta, 2))
            FotKeyValueRow("Dominant side", EnumLabels.label(a.dominantSide))
            FotKeyValueRow("Buy / sell share", "${fmtNum(a.buyShare?.times(100.0), 1, "%")} / ${fmtNum(a.sellShare?.times(100.0), 1, "%")}")
            if (a.unknownVolume.signum() > 0) FotText("Unknown aggressor side excluded from delta; never classified as BUY or SELL.", color = T.colors.textSecondary, style = T.type.numericDense)
        }
        FotPanelSection("Absorption hypotheses", trailing = "NEVER CONFIRMED FROM TRADES ALONE") {
            if (of.absorptionEvents.isEmpty()) FotText("No absorption hypothesis at this bar.", color = T.colors.textMuted, style = T.type.label)
            of.absorptionEvents.takeLast(4).forEach { ev: AbsorptionEvent ->
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FotBadge(EnumLabels.label(ev.kind), if (ev.kind == AggressorSide.BUY) FotTone.BULL else if (ev.kind == AggressorSide.SELL) FotTone.BEAR else FotTone.UNKNOWN)
                        FotBadge(EnumLabels.label(ev.status), if (ev.status == FlowHypothesisStatus.CONFIRMED) FotTone.PRIMARY else FotTone.WARNING)
                    }
                    FotText(ev.note, color = T.colors.textSecondary, style = T.type.numericDense)
                }
            }
        }
        FotPanelSection("Exhaustion / failed auction / sweeps") {
            val items = of.exhaustionEvents + of.failedAuctions + of.liquiditySweeps + of.displacementEvents + of.tradeClusteringEvents + of.volumeAccelerationEvents
            if (items.isEmpty()) FotText("No flow hypotheses at this bar.", color = T.colors.textMuted, style = T.type.label)
            items.takeLast(6).forEach { h ->
                FotKeyValueRow(h.kind, EnumLabels.label(h.status))
            }
            if (of.exhaustionEvents.isNotEmpty() || of.failedAuctions.isNotEmpty()) FotText(OrderFlowAnalytics.REVERSAL_TEST, color = T.colors.textSecondary, style = T.type.label)
        }
        FotPanelSection("Big Trade clusters") {
            val bt = step.bigTrade
            if (bt == null) FotNotice("Big Trade unavailable.", tone = T.colors.unknown) else {
                FotKeyValueRow("Mode", EnumLabels.label(bt.mode))
                FotKeyValueRow("Events / clusters", "${bt.events.size} / ${bt.clusters.size}")
                if (bt.clusters.isEmpty()) FotText("No above-threshold clusters on this window.", color = T.colors.textMuted, style = T.type.label)
                bt.clusters.takeLast(4).forEach { c ->
                    FotKeyValueRow("${EnumLabels.label(c.side)}${if (c.isProxy) " PROXY" else ""}", "${fmtBd(c.netDelta, 2)} · ${c.interpretation.label} · strength ${fmtNum(c.strength, 2)}")
                }
            }
        }
    }
    val dom = step.dom
    FotPanelSection("DOM / order book", trailing = "OBSERVED SNAPSHOTS ONLY") {
        if (dom == null || !dom.available) {
            FotNotice(dom?.reason ?: "DOM UNAVAILABLE — no synchronized observed order-book source connected; depth is never fabricated.", tone = T.colors.unknown, testTag = "dom_unavailable_notice")
        } else DomTable(dom)
    }
    FotPanelSection("Liquidity heatmap", trailing = "CAPTURED BOOK EVENTS ONLY") {
        val heat = step.heatmap
        if (heat == null || !heat.historyAvailable) {
            FotNotice(heat?.historyNote ?: "Heatmap UNAVAILABLE — historical liquidity cannot be reconstructed from candles.", tone = T.colors.unknown, testTag = "heatmap_unavailable_notice")
        } else {
            FotKeyValueRow("Frames", heat.frames.size.toString())
            FotKeyValueRow("Wall hypotheses", heat.wallHypotheses.size.toString())
            FotKeyValueRow("Changes / sweeps", "${heat.changes.size} / ${heat.sweeps.size}")
            FotNotice(heat.historyNote, tone = T.colors.textSecondary)
        }
    }
    FotPanelSection("Time & Sales") {
        val ts = step.timeSales
        if (ts == null) FotNotice("UNAVAILABLE — requires trade events.", tone = T.colors.unknown, testTag = "orderflow_time_sales_unavailable")
        else FotKeyValueRow("Rows", ts.rows.size.toString())
    }
}

@Composable
internal fun DomTable(dom: DomAnalytics) {
    FotKeyValueRow("Venue / sync", "${dom.venue} · ${EnumLabels.label(dom.syncState)}")
    FotKeyValueRow("Best bid / ask", "${fmtBd(dom.bestBid, 2)} / ${fmtBd(dom.bestAsk, 2)}")
    FotKeyValueRow("Spread / bps", "${fmtBd(dom.spread, 2)} / ${fmtNum(dom.spreadBps, 2)}")
    FotKeyValueRow("Depth imbalance", fmtNum(dom.depthImbalance, 2))
    FotKeyValueRow("Staleness ms", dom.stalenessMs?.toString() ?: "—")
    val maxBid = dom.bids.maxOfOrNull { it.size.toDouble() }?.coerceAtLeast(1e-9) ?: 1.0
    val maxAsk = dom.asks.maxOfOrNull { it.size.toDouble() }?.coerceAtLeast(1e-9) ?: 1.0
    Spacer(Modifier.height(3.dp))
    dom.asks.take(5).reversed().forEach { lvl ->
        DepthBar(lvl.price.toPlainString(), lvl.size.toDouble(), maxAsk, T.chart.heatmapAsk, "ASK")
    }
    dom.bids.take(5).forEach { lvl ->
        DepthBar(lvl.price.toPlainString(), lvl.size.toDouble(), maxBid, T.chart.heatmapBid, "BID")
    }
}

@Composable
private fun DepthBar(price: String, size: Double, max: Double, tint: Color, side: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        FotText(side, color = tint, style = T.type.numericDense, modifier = Modifier.width(24.dp))
        FotText(price, style = T.type.numericDense, modifier = Modifier.width(62.dp))
        Box(Modifier.weight(1f).height(6.dp).background(T.colors.surfaceRaised)) {
            Box(Modifier.fillMaxWidth((size / max).toFloat().coerceIn(0.03f, 1f)).fillMaxHeight().background(tint.copy(alpha = 0.55f)))
        }
        FotText(fmtSize(size.toBigDecimal()), style = T.type.numericDense, modifier = Modifier.width(46.dp).padding(start = 4.dp))
    }
}
