package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotText
import com.fot.core.common.format.EnumLabels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotTone
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.BigTradeMode
import com.fot.core.p23.quant.BigTradeResult
import com.fot.core.p23.marketdata.live.TradeFlow
import com.fot.core.p23.quant.ReplayStepReport

/** Volume at every price from the loaded trades. Nothing in it is estimated. */
@Composable
internal fun TradeProfilePanel(flow: TradeFlow) {
    val p = flow.profile
    FotPanelSection("Single trades · volume at price", testTag = "trade_profile") {
        FotKeyValueRow("Since", fmtTime(flow.sinceMs))
        FotKeyValueRow("POC", fmtBd(p.poc, 2), valueColor = T.colors.accent)
        FotKeyValueRow("VAH / VAL", "${fmtBd(p.vah, 2)} / ${fmtBd(p.valLevel, 2)}", valueColor = T.colors.info)
        FotKeyValueRow("HVN", p.hvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.positive)
        FotKeyValueRow("LVN", p.lvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.warning)
        FotKeyValueRow("Total volume", fmtSize(p.totalVolume))
    }
}

@Composable
internal fun VolumeProfilePanel(step: ReplayStepReport) {
    val a = step.profileA
    val b = step.profileB
    val adaptive = step.adaptiveProfile
    FotPanelSection("Profile A · Active session / developing") {
        if (a == null) FotNotice("Profile A unavailable.", tone = T.colors.unknown) else {
            FotKeyValueRow("Window", a.windowLabel)
            FotKeyValueRow("POC", fmtBd(a.poc, 2), valueColor = T.colors.accent)
            FotKeyValueRow("VAH", fmtBd(a.vah, 2), valueColor = T.colors.info)
            FotKeyValueRow("VAL", fmtBd(a.valLevel, 2), valueColor = T.colors.info)
            FotKeyValueRow("HVN", a.hvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.positive)
            FotKeyValueRow("LVN", a.lvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.warning)
            FotKeyValueRow("Session high / low", "${fmtBd(a.sessionHigh, 2)} / ${fmtBd(a.sessionLow, 2)}")
            FotKeyValueRow("Developing / approximation", "${a.developing} / ${a.approximation}")
            FotKeyValueRow("Migration", "${a.migration.direction} · POC shift ${fmtBd(a.migration.pocShift, 2)}")
            FotKeyValueRow("Value state", a.migration.valueState.label)
            FotKeyValueRow("Total volume", fmtBd(a.totalVolume, 2))
            FotText(a.approximationNote ?: "Profile computed from trade events or OHLCV with explicit provenance.", color = if (a.approximation) T.colors.warning else T.colors.textSecondary, style = T.type.numericDense)
        }
    }
    FotPanelSection("Profile B · Adaptive composite / reference") {
        if (b == null) FotNotice("Profile B unavailable — needs completed prior session(s) or reference window.", tone = T.colors.unknown) else {
            FotKeyValueRow("Selected window", b.windowLabel)
            FotKeyValueRow("Window start", fmtTime(b.windowStartMs))
            FotKeyValueRow("Window end", fmtTime(b.windowEndMs))
            FotKeyValueRow("Selection reason", b.selectionReason, mono = false)
            FotKeyValueRow("Stability / confidence", "${fmtNum(b.stabilityScore, 2)} / ${fmtNum(b.confidence, 2)}")
            FotKeyValueRow("Previous selection", b.previousSelectionId ?: "none")
            FotKeyValueRow("Proposed selection", b.proposedSelectionId ?: "none")
            FotKeyValueRow("Transition / hysteresis", EnumLabels.label(b.transition))
            FotKeyValueRow("Locked / manual", "${b.locked} / ${b.manualOverride}")
            FotKeyValueRow("Version", b.version.toString())
            FotKeyValueRow("POC / VAH / VAL", "${fmtBd(b.poc, 2)} / ${fmtBd(b.vah, 2)} / ${fmtBd(b.valLevel, 2)}")
            FotKeyValueRow("HVN", b.hvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.positive)
            FotKeyValueRow("LVN", b.lvn.take(4).joinToString(", ") { fmtBd(it, 2) }.ifBlank { "—" }, valueColor = T.colors.warning)
            if (adaptive != null) {
                FotKeyValueRow("Audit entries", adaptive.state.audit.size.toString())
                FotKeyValueRow("Candidates", adaptive.candidates.joinToString(", ") { "${EnumLabels.label(it.kind)}:${fmtNum(it.score, 2)}" })
                if (adaptive.warnings.isNotEmpty()) FotNotice(adaptive.warnings.first(), tone = T.colors.warning)
            }
        }
    }
    FotPanelSection("Profile comparison & confluence") {
        val c = step.confluence
        if (c == null) FotNotice("Confluence unavailable until both profiles exist.", tone = T.colors.unknown) else {
            FotKeyValueRow("Has confluence", if (c.hasConfluence) "YES" else "NO", valueColor = if (c.hasConfluence) T.colors.positive else T.colors.textSecondary)
            FotKeyValueRow("Total score", fmtNum(c.totalScore, 3))
            FotKeyValueRow("POC proximity", "${fmtNum(c.pocProximityTicks, 1)} ticks · score ${fmtNum(c.pocProximityScore, 2)}")
            FotKeyValueRow("HVN overlap", fmtNum(c.hvnOverlapPct, 1, "%"))
            FotKeyValueRow("LVN alignment", fmtNum(c.lvnAlignmentScore, 2))
            FotKeyValueRow("Value-area overlap", fmtNum(c.valueAreaOverlapPct, 1, "%"))
            FotKeyValueRow("Profile divergence", fmtNum(c.divergencePct, 1, "%"))
            FotKeyValueRow("Migration agreement", fmtNum(c.migrationAgreementScore, 2))
            FotKeyValueRow("Structural confluence", "${c.structuralConfluence} · ${c.structuralBias}")
            FotKeyValueRow("Parameters", c.parameters.entries.joinToString("; ") { "${it.key}=${it.value}" }.take(200), mono = false)
            if (c.notes.isNotEmpty()) FotText(c.notes.joinToString(" "), color = T.colors.textMuted, style = T.type.numericDense)
        }
    }
    if (a != null) {
        FotPanelSection("Profile A histogram", trailing = "TOP BUCKETS") {
            val maxVol = a.buckets.maxOfOrNull { it.volume.toDouble() }?.coerceAtLeast(1e-9) ?: 1.0
            val poc = a.poc
            a.buckets.sortedByDescending { it.mid }.take(16).forEach { bucket ->
                val isPoc = poc != null && bucket.priceLow <= poc && bucket.priceHigh >= poc
                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                    FotText(fmtBd(bucket.mid, 2), style = T.type.numericDense, modifier = Modifier.width(58.dp), color = if (isPoc) T.colors.accent else T.colors.textPrimary)
                    Box(Modifier.weight(1f).height(5.dp).background(T.colors.surfaceRaised)) {
                        Box(Modifier.fillMaxWidth((bucket.volume.toDouble() / maxVol).toFloat().coerceIn(0.02f, 1f)).fillMaxHeight().background(if (isPoc) T.colors.accent else T.colors.unknown))
                    }
                }
            }
        }
    }
}

@Composable
internal fun BigTradePanel(step: ReplayStepReport) {
    val bt: BigTradeResult? = step.bigTrade
    FotPanelSection("Big Trade intelligence", trailing = "ADAPTIVE THRESHOLD MODEL") {
        if (bt == null) {
            FotNotice("Big Trade UNAVAILABLE.", tone = T.colors.unknown)
            return@FotPanelSection
        }
        val modeTone = when (bt.mode) {
            BigTradeMode.VERIFIED_TRADE_MODE -> FotTone.BULL
            BigTradeMode.FOREX_PROXY_MODE -> FotTone.WARNING
            BigTradeMode.UNAVAILABLE_MODE -> FotTone.UNKNOWN
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            FotBadge(bt.mode.name, modeTone, modifier = Modifier.testTag("bigtrade_mode_badge"))
            FotBadge("DQ ${qualityLabel(bt.dataQuality)}", qualityTone(bt.dataQuality))
        }
        Spacer(Modifier.height(3.dp))
        FotKeyValueRow("True trade data", if (bt.isTrueTradeData) "YES" else "NO")
        FotKeyValueRow("Proxy used", if (bt.proxyUsed) "YES — explicitly labelled" else "NO")
        FotKeyValueRow("Confidence", fmtNum(bt.confidence, 2))
        bt.warnings.take(2).forEach { FotNotice(it, tone = when (bt.mode) { BigTradeMode.VERIFIED_TRADE_MODE -> T.colors.warning; else -> T.colors.warning }) }
        FotText("Mode policy: Verified trade mode needs provider-verified trade events; Forex proxy mode labels uncollapsed bar/tick pressure as proxy; Unavailable mode fabricates nothing.", color = T.colors.textMuted, style = T.type.numericDense)
    }
    if (bt != null) {
        FotPanelSection("Threshold model") {
            val th = bt.threshold
            if (th == null) FotText("No threshold model available (insufficient samples or unavailable mode).", color = T.colors.textMuted, style = T.type.label)
            else {
                FotKeyValueRow("Sample size", th.sampleSize.toString())
                FotKeyValueRow("Median / MAD", "${fmtBd(th.median, 3)} / ${fmtBd(th.mad, 3)}")
                FotKeyValueRow("Percentile", "${fmtNum(th.percentile, 1)} · ${fmtBd(th.percentileValue, 3)}")
                FotKeyValueRow("Threshold", fmtBd(th.threshold, 3), valueColor = T.colors.accent)
                FotKeyValueRow("Method", "${th.thresholdMethod} · vol ${th.volatilityRegime}", mono = false)
                FotKeyValueRow("Symbol / venue / session", "${th.symbol} / ${th.venue} / ${th.session}", mono = false)
                FotKeyValueRow("Timeframe / market", "${th.timeframe.label} / ${EnumLabels.label(th.marketType)}")
            }
        }
        FotPanelSection("Metrics") {
            val m = bt.metrics
            FotKeyValueRow("Big buy / sell count", "${m.bigBuyCount} / ${m.bigSellCount}")
            FotKeyValueRow("Buy / sell volume", "${fmtBd(m.bigBuyVolume, 2)} / ${fmtBd(m.bigSellVolume, 2)}")
            FotKeyValueRow("Net delta", fmtBd(m.netDelta, 2))
            FotKeyValueRow("Average trade size", fmtBd(m.averageTradeSize, 3))
            FotKeyValueRow("Aggregate notional", fmtBd(m.aggregateNotional, 2))
            FotKeyValueRow("Avg cluster duration", m.averageClusterDurationMs?.let { "${it / 1000} s" } ?: "—")
        }
        FotPanelSection("Clusters & events", trailing = "${bt.events.size} events · ${bt.clusters.size} clusters") {
            if (bt.events.isEmpty() && bt.clusters.isEmpty()) {
                FotEmptyState("No Big Trade clusters", if (bt.mode == BigTradeMode.UNAVAILABLE_MODE) "Provider-verified trade stream is NOT CONFIGURED for this market. Nothing is fabricated from candles." else "No activity crossed the adaptive threshold in this window.", compact = true)
            }
            bt.clusters.takeLast(10).reversed().forEach { c ->
                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FotBadge(EnumLabels.label(c.side) + if (c.isProxy) " PROXY" else "", if (c.isProxy) FotTone.WARNING else if (c.side == AggressorSide.BUY) FotTone.BULL else FotTone.BEAR)
                        FotText("${fmtTime(c.startMs)} · ${c.tradeCount} trades", color = T.colors.textSecondary, style = T.type.numericDense, modifier = Modifier.weight(1f))
                    }
                    FotText("net ${fmtBd(c.netDelta, 2)} · disp ${fmtBd(c.priceDisplacement, 2)} · impact ${fmtNum(c.priceImpactBps, 2)} bps", style = T.type.numericDense)
                    FotText("${c.interpretation.label} · strength ${fmtNum(c.strength, 2)} · conf ${fmtNum(c.confidence, 2)}", color = if (c.interpretation.name == "NORMAL") T.colors.textSecondary else T.colors.warning, style = T.type.numericDense)
                    FotText(c.interpretationNote, color = T.colors.textMuted, style = T.type.numericDense)
                }
                if (c != bt.clusters.takeLast(10).reversed().last()) FotHairline()
            }
        }
        FotPanelSection("Events feed", trailing = "BOUNDED") {
            if (bt.events.isEmpty()) FotText("No verified individual Big Trade events.", color = T.colors.textMuted, style = T.type.label)
            bt.events.takeLast(10).reversed().forEach { e ->
                FotKeyValueRow("${EnumLabels.label(e.side)}${if (e.sideEstimated) " (EST)" else ""} ${fmtClock(e.timestampMs)}", "${fmtBd(e.price, 2)} × ${fmtBd(e.quantity, 3)} · ${fmtBd(e.thresholdMultiple, 1)}× threshold")
            }
        }
    }
}

@Composable
internal fun LiquidityPanel(step: ReplayStepReport) {
    val dom = step.dom
    FotPanelSection("DOM / order book", trailing = "SYNC STATE & STALENESS") {
        if (dom == null || !dom.available) {
            FotEmptyState("DOM UNAVAILABLE", dom?.reason ?: "No synchronized observed order book. Missing depth is never fabricated or reconstructed from candles.", compact = true)
            if (dom != null) {
                FotKeyValueRow("Sync state", EnumLabels.label(dom.syncState), valueColor = T.colors.warning)
                FotKeyValueRow("Staleness", dom.stalenessMs?.let { "$it ms" } ?: "UNKNOWN")
            }
        } else {
            FotKeyValueRow("Sync state", EnumLabels.label(dom.syncState), valueColor = T.colors.positive)
            FotKeyValueRow("Observed book", if (dom.isObservedBook) "YES" else "NO")
            FotKeyValueRow("Stale", if (dom.isStale) "YES" else "NO")
            DomTable(dom)
        }
    }
    FotPanelSection("Liquidity heatmap", trailing = "HISTORICAL RESTING LIQUIDITY") {
        val heat = step.heatmap
        if (heat == null || !heat.historyAvailable) {
            FotEmptyState("HEATMAP UNAVAILABLE", heat?.historyNote ?: "Requires captured historical book events. Reconstructing depth from candles is prohibited.", compact = true)
        } else {
            FotKeyValueRow("Observed book events only", if (heat.observedBookEventsOnly) "YES" else "NO")
            FotKeyValueRow("Frames", heat.frames.size.toString())
            FotKeyValueRow("Potential walls (hypotheses)", heat.wallHypotheses.size.toString())
            FotKeyValueRow("Changes between looks", heat.changes.size.toString())
            FotKeyValueRow("Sweep hypotheses", heat.sweeps.size.toString())
            heat.wallHypotheses.takeLast(6).reversed().forEach { w ->
                FotKeyValueRow("Wall ${fmtBd(w.price, 2)}", "${EnumLabels.label(w.side)} · avg size ${fmtSize(w.averageSize)} · ${w.persistenceFrames} frames · ${EnumLabels.label(w.status)}")
            }
            FotNotice("Wall labels are derived hypotheses from observed book snapshots, not confirmed intent.", tone = T.colors.textSecondary)
        }
    }
    FotPanelSection("Sweeps & liquidity events") {
        val sweeps = step.orderFlow?.liquiditySweeps.orEmpty()
        val structSweeps = step.structure.liquiditySweeps
        if (sweeps.isEmpty() && structSweeps.isEmpty()) FotEmptyState("No sweep events", "Liquidity sweep hypotheses require trade/flow events; no event is fabricated from synthetic OHLCV alone.", compact = true)
        sweeps.takeLast(5).forEach { h -> FotKeyValueRow("Flow sweep", EnumLabels.label(h.status)) }
        structSweeps.takeLast(5).forEach { s -> FotKeyValueRow("Structure sweep", "${EnumLabels.label(s.kind)} @ ${fmtBd(s.price, 2)} · ${s.note.take(60)}") }
    }
    FotPanelSection("Time & Sales", trailing = "FILTER · SEARCH · PAUSE · AUTO-SCROLL") {
        val ts = step.timeSales
        if (ts == null) FotEmptyState("TIME & SALES UNAVAILABLE", "Requires trade-event stream with timestamp, price, size, side and venue provenance. No rows are created from OHLCV.", compact = true)
        else {
            FotKeyValueRow("Buffered / filtered", "${ts.totalBuffered} / ${ts.filteredOut}")
            FotKeyValueRow("Paused / auto-scroll", "${ts.paused} / ${ts.autoScroll}")
            FotText(ts.note, color = T.colors.textMuted, style = T.type.numericDense)
        }
    }
    FotPanelSection("Market structure", trailing = "REUSES SMC DETECTOR · NO REPAINT") {
        val s = step.structure
        FotKeyValueRow("Bias", EnumLabels.label(s.bias), valueColor = if (s.bias.name.contains("BULL")) T.colors.positive else if (s.bias.name.contains("BEAR")) T.colors.negative else T.colors.unknown)
        FotKeyValueRow("HH / HL / LH / LL", "${s.hh.size} / ${s.hl.size} / ${s.lh.size} / ${s.ll.size}")
        FotKeyValueRow("BOS / CHoCH / MSS", "${s.bos.size} / ${s.choch.size} / ${s.mss.size}")
        FotKeyValueRow("Breakout / failed / reclaim", "${s.breakouts.size} / ${s.failedBreakouts.size} / ${s.reclaims.size}")
        FotKeyValueRow("Displacement / sweeps", "${s.displacement.size} / ${s.liquiditySweeps.size}")
        FotKeyValueRow("Multi-timeframe", s.multiTimeframeAlignment, mono = false)
        FotKeyValueRow("HTF confirmation", s.higherTimeframeConfirmation, mono = false)
        FotText(s.note, color = T.colors.textMuted, style = T.type.numericDense)
    }
}

/**
 * V5 N03: the Dual HVN workspace (`05 §2` row 7). The dual-HVN view of the Volume Profile data: the
 * high-volume nodes of Profile A (active session) and Profile B (adaptive reference) and how they
 * overlap. Same replay step, same engines; a missing profile stays missing.
 */
@Composable
internal fun DualHvnPanel(step: ReplayStepReport) {
    val a = step.profileA
    val b = step.profileB
    val c = step.confluence
    FotPanelSection("Dual HVN · Profile A vs Profile B") {
        FotKeyValueRow("A · active session HVN", a?.hvn?.take(6)?.joinToString(", ") { fmtBd(it, 2) }?.ifBlank { "—" } ?: "Profile A unavailable", valueColor = T.colors.positive)
        FotKeyValueRow("B · adaptive reference HVN", b?.hvn?.take(6)?.joinToString(", ") { fmtBd(it, 2) }?.ifBlank { "—" } ?: "Profile B unavailable", valueColor = T.colors.info)
        FotKeyValueRow("B window", b?.windowLabel ?: "—")
        FotKeyValueRow("POC A / B", "${fmtBd(a?.poc, 2)} / ${fmtBd(b?.poc, 2)}", valueColor = T.colors.accent)
    }
    FotPanelSection("HVN agreement") {
        if (c == null) {
            FotNotice("HVN agreement needs both profiles; it stays unavailable until then.", tone = T.colors.unknown)
        } else {
            FotKeyValueRow("HVN overlap", fmtNum(c.hvnOverlapPct, 1, "%"))
            FotKeyValueRow("POC proximity", "${fmtNum(c.pocProximityTicks, 1)} ticks")
            FotKeyValueRow("Value-area overlap", fmtNum(c.valueAreaOverlapPct, 1, "%"))
            FotKeyValueRow("Structural confluence", "${c.structuralConfluence} · ${c.structuralBias}")
            FotKeyValueRow("Has confluence", if (c.hasConfluence) "YES" else "NO", valueColor = if (c.hasConfluence) T.colors.positive else T.colors.textSecondary)
        }
        FotText("Research view only. HVN agreement is a context score, not a probability of profit.", color = T.colors.textMuted, style = T.type.numericDense)
    }
}
