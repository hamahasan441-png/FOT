package com.fot.core.p23.quant

import com.fot.core.charts.legend.ChartLegend
import com.fot.core.charts.legend.LayerQuality
import com.fot.core.charts.legend.LayerQualityState
import com.fot.core.charts.legend.LayerStroke
import com.fot.core.charts.legend.LegendEntry
import com.fot.core.charts.legend.LegendSwatchRole
import com.fot.core.charts.orderflow.FlowPaneLayout
import java.math.BigDecimal

data class ChartLevelLine(
    val layerId: String,
    val price: BigDecimal,
    val label: String,
    val kind: String,
    val source: String,
    // V3 level metadata (optional for backward compatibility with existing callers/tests).
    val profileTag: String? = null,
    val windowId: String? = null,
    val windowStartMs: Long? = null,
    val windowEndMs: Long? = null,
    val computedAtMs: Long? = null,
    val profileVersion: Long? = null,
    val quality: QuantDataQuality? = null,
    val confidence: Double? = null,
    val confidenceSemantics: String = "Uncalibrated profile stability/data confidence; not probability of profit.",
    val invalidationRule: String = "Recalculated point-in-time on each closed bar; superseded when profile window rolls or price closes beyond window boundary.",
    val sourceData: String = "",
    // V5 C02: profile A is SOLID and profile B DASHED, so the two read apart in grayscale.
    val stroke: LayerStroke = LayerStroke.SOLID,
)

data class ChartFootprintCell(
    val barIndex: Int,
    val price: BigDecimal,
    val bidVolume: BigDecimal,
    val askVolume: BigDecimal,
    val delta: BigDecimal,
    val isPoc: Boolean,
    val stackedBuy: Boolean,
    val stackedSell: Boolean,
    val approximation: Boolean,
)

data class ChartTradeMarker(
    val barIndex: Int,
    val price: BigDecimal,
    val side: AggressorSide,
    val kind: String,
    val label: String,
    val strength: Double,
    val proxy: Boolean,
)

data class ChartCurvePoint(val barIndex: Int, val value: Double, val label: String = "")

data class ChartHeatBand(
    val price: BigDecimal,
    val size: BigDecimal,
    val side: AggressorSide,
    val depthFraction: Double,
)

/**
 * Renderer-neutral institutional chart layer consumed by the existing FOT chart canvas. It does
 * not create a second chart engine: the canvas still owns viewport, geometry, pan/zoom, drawings
 * and price mapping; this layer only adds enabled overlays using shared per-overlay styles.
 */
data class InstitutionalChartLayer(
    val overlays: List<InstitutionalOverlayStyle>,
    val levels: List<ChartLevelLine> = emptyList(),
    val footprints: List<ChartFootprintCell> = emptyList(),
    val markers: List<ChartTradeMarker> = emptyList(),
    val cvd: List<ChartCurvePoint> = emptyList(),
    val vwap: List<ChartCurvePoint> = emptyList(),
    val heatBands: List<ChartHeatBand> = emptyList(),
    val approximations: List<String> = emptyList(),
    /** V5 C02: per-bar delta for the delta histogram pane. */
    val delta: List<ChartCurvePoint> = emptyList(),
    /** V5 C02: data quality per layer id (and `dual_hvn:A` / `dual_hvn:B`), derived from engine flags. */
    val qualities: Map<String, LayerQualityState> = emptyMap(),
) {
    fun style(layerId: String): InstitutionalOverlayStyle? = overlays.firstOrNull { it.layerId == layerId }
    fun isVisible(layerId: String): Boolean = style(layerId)?.enabled == true

    /** Quality of a layer; a layer with no derived state is UNAVAILABLE, never assumed genuine. */
    fun quality(layerId: String): LayerQualityState =
        qualities[layerId] ?: LayerQualityState.unavailable(InstitutionalChartLegend.REASON_NO_RESULT)

    /** Visible and not UNAVAILABLE: the canvas draws a layer only when this is true. */
    fun isDrawn(layerId: String): Boolean = isVisible(layerId) && quality(layerId).drawn

    /** Order-flow panes (delta, CVD) the canvas should stack below the price plot, in order. */
    fun flowPanes(): List<String> = listOf(FlowPaneLayout.DELTA, FlowPaneLayout.CVD).filter { isVisible(it) }

    /** Every active order-flow layer, with swatch, stroke and quality state. */
    fun legend(): List<LegendEntry> = InstitutionalChartLegend.entries(this)
}

/** V5 C02: legend vocabulary for the institutional order-flow layers. */
object InstitutionalChartLegend {
    const val REASON_NO_RESULT = "Engine returned no result for this layer"
    const val REASON_NO_VOLUME = "No volume in the active series"

    private data class Spec(val layerId: String, val qualityKey: String, val name: String, val swatch: LegendSwatchRole, val stroke: LayerStroke)

    private val SPECS = listOf(
        Spec("footprint", "footprint", "Footprint (bid × ask)", LegendSwatchRole.BULL, LayerStroke.SOLID),
        Spec("dual_hvn", "dual_hvn:A", "Dual HVN · Profile A", LegendSwatchRole.ACCENT, LayerStroke.SOLID),
        Spec("dual_hvn", "dual_hvn:B", "Dual HVN · Profile B", LegendSwatchRole.ACCENT, LayerStroke.DASHED),
        Spec("poc_value", "poc_value", "POC / value area", LegendSwatchRole.VALUE_AREA, LayerStroke.SOLID),
        Spec("big_trade", "big_trade", "Big trades", LegendSwatchRole.WARNING, LayerStroke.SOLID),
        Spec("liquidity_heatmap", "liquidity_heatmap", "Liquidity heat bands", LegendSwatchRole.INFO, LayerStroke.SOLID),
        Spec("market_structure", "market_structure", "Market structure", LegendSwatchRole.NEUTRAL, LayerStroke.SOLID),
        Spec("session_levels", "session_levels", "Session levels", LegendSwatchRole.NEUTRAL, LayerStroke.DASHED),
        Spec("cvd_vwap", "cvd_vwap", "VWAP", LegendSwatchRole.INFO, LayerStroke.SOLID),
        Spec(FlowPaneLayout.DELTA, FlowPaneLayout.DELTA, "Delta histogram", LegendSwatchRole.BULL, LayerStroke.SOLID),
        Spec(FlowPaneLayout.CVD, FlowPaneLayout.CVD, "CVD", LegendSwatchRole.BULL, LayerStroke.SOLID),
    )

    /** Legend layer ids (overlay ids), in legend order. */
    val layerIds: List<String> = SPECS.map { it.layerId }.distinct()

    fun entries(layer: InstitutionalChartLayer): List<LegendEntry> = SPECS.filter { layer.isVisible(it.layerId) }.map { spec ->
        val state = layer.quality(spec.qualityKey)
        // INFERRED layers are drawn dotted (06 §1.3); the legend swatch shows the same stroke.
        val stroke = if (state.quality == LayerQuality.INFERRED) LayerStroke.DOTTED else spec.stroke
        val swatch = if (state.quality == LayerQuality.APPROXIMATED) LegendSwatchRole.APPROXIMATION else spec.swatch
        LegendEntry(spec.layerId, spec.name, swatch, stroke, state, key = spec.qualityKey)
    }
}

object InstitutionalChartLayerBuilder {
    fun build(
        overlays: List<InstitutionalOverlayStyle>,
        barTimesMs: List<Long>,
        closePrices: List<Double> = emptyList(),
        barVolumes: List<Double> = emptyList(),
        barHighs: List<Double> = emptyList(),
        barLows: List<Double> = emptyList(),
        step: ReplayStepReport? = null,
        syntheticInput: Boolean = false,
    ): InstitutionalChartLayer {
        if (step == null) {
            return InstitutionalChartLayer(overlays, qualities = InstitutionalChartLegend.layerIds.associateWith { LayerQualityState.unavailable(InstitutionalChartLegend.REASON_NO_RESULT) } +
                mapOf("dual_hvn:A" to LayerQualityState.unavailable(InstitutionalChartLegend.REASON_NO_RESULT), "dual_hvn:B" to LayerQualityState.unavailable(InstitutionalChartLegend.REASON_NO_RESULT)))
        }
        val noVolume = barVolumes.isNotEmpty() && barVolumes.none { it.isFinite() && it > 0.0 }
        val indexByTime = HashMap<Long, Int>()
        barTimesMs.forEachIndexed { i, t -> indexByTime[t] = i }
        fun indexForTime(ts: Long): Int? {
            indexByTime[ts]?.let { return it }
            // Fallback: latest bar opening at or before the event time.
            var best: Int? = null
            for (i in barTimesMs.indices) {
                if (barTimesMs[i] <= ts) best = i else break
            }
            return best
        }
        val levels = ArrayList<ChartLevelLine>()
        val a = step.profileA
        val b = step.profileB
        val approximations = ArrayList<String>()
        fun addProfile(p: VolumeProfile?, tag: String, layerId: String) {
            if (p == null || noVolume) return
            val stroke = if (tag == "B") LayerStroke.DASHED else LayerStroke.SOLID
            val quality = if (p.approximation) QuantDataQuality.DEGRADED else QuantDataQuality.GOOD
            val src = p.provenance.map { it.providerId }.distinct().joinToString(",").ifBlank { if (p.approximation) "OHLCV bars (approximation)" else "trade events" }
            fun line(layer: String, price: BigDecimal, kind: String): ChartLevelLine = ChartLevelLine(
                layerId = layer, price = price, label = "$tag $kind", kind = kind, source = tag,
                profileTag = tag, windowId = p.windowId, windowStartMs = p.windowStartMs, windowEndMs = p.windowEndMs,
                computedAtMs = p.computedAtMs, profileVersion = p.version, quality = quality, confidence = p.confidence,
                sourceData = "$src; window=${p.windowLabel}",
                invalidationRule = "Recalculated point-in-time on each closed bar; superseded when window ${p.windowId} rolls/resets or selection changes (profile v${p.version}).",
                stroke = stroke,
            )
            p.poc?.let { levels.add(line("poc_value", it, "POC")) }
            p.vah?.let { levels.add(line("poc_value", it, "VAH")) }
            p.valLevel?.let { levels.add(line("poc_value", it, "VAL")) }
            p.hvn.take(3).forEach { levels.add(line(layerId, it, "HVN")) }
            p.lvn.take(3).forEach { levels.add(line(layerId, it, "LVN")) }
            if (p.approximation) approximations.add("$tag volume profile is OHLCV approximation (not trade-by-trade volume).")
        }
        addProfile(a, "A", "dual_hvn")
        addProfile(b, "B", "dual_hvn")
        // Session levels from Profile A metadata.
        a?.sessionHigh?.let { levels.add(ChartLevelLine("session_levels", it, "SESSION HIGH ${it.toPlainString()}", "SESSION_HIGH", "session")) }
        a?.sessionLow?.let { levels.add(ChartLevelLine("session_levels", it, "SESSION LOW ${it.toPlainString()}", "SESSION_LOW", "session")) }

        val footprints = ArrayList<ChartFootprintCell>()
        step.footprint?.takeUnless { noVolume }?.let { fp ->
            val recentBars = fp.bars.takeLast(10)
            for (bar in recentBars) {
                val idx = indexForTime(bar.startMs) ?: continue
                val levelsShown = if (bar.approximation) bar.levels.take(4) else bar.levels.take(12)
                for (l in levelsShown) {
                    footprints.add(
                        ChartFootprintCell(
                            barIndex = idx, price = l.price, bidVolume = l.bidVolume, askVolume = l.askVolume,
                            delta = l.delta, isPoc = l.isPoc, stackedBuy = l.stackedBuy, stackedSell = l.stackedSell,
                            approximation = bar.approximation,
                        ),
                    )
                }
            }
            if (fp.approximationUsed) approximations.add("Footprint overlay is an OHLCV volume approximation, not Bid x Ask footprint.")
        }

        val markers = ArrayList<ChartTradeMarker>()
        step.bigTrade?.let { bt ->
            bt.events.takeLast(24).forEach { e ->
                val idx = indexForTime(e.timestampMs) ?: return@forEach
                markers.add(ChartTradeMarker(idx, e.price, e.side, "BIG_TRADE", "BIG ${if (e.side == AggressorSide.BUY) "BUY" else "SELL"}", (e.thresholdMultiple.toDouble() / 10.0).coerceIn(0.2, 1.0), proxy = false))
            }
            bt.clusters.filter { it.isProxy }.takeLast(8).forEach { c ->
                val idx = indexForTime(c.endMs) ?: return@forEach
                markers.add(ChartTradeMarker(idx, c.lastPrice, AggressorSide.UNKNOWN, "FOREX_PROXY", "PROXY ${c.side.name} (uncollapsed bar pressure)", c.strength, proxy = true))
            }
        }
        step.structure.overlayMarkers.takeLast(8).forEach { m ->
            val side = if (m.direction == com.fot.core.model.Direction.LONG) AggressorSide.BUY else AggressorSide.SELL
            markers.add(ChartTradeMarker(m.confirmedAtIndex, m.price, side, "STRUCTURE", m.label, 0.6, proxy = false))
        }

        val cvdPoints = step.orderFlow?.takeIf { it.classification != SideClassificationLabel.UNAVAILABLE }?.cvd?.points?.takeLast(60).orEmpty()
        val cvd = ArrayList<ChartCurvePoint>(cvdPoints.size)
        val delta = ArrayList<ChartCurvePoint>(cvdPoints.size)
        for (p in cvdPoints) {
            val idx = indexForTime(p.barStartMs) ?: continue
            cvd.add(ChartCurvePoint(idx, p.cumulativeDelta.toDouble(), "CVD"))
            delta.add(ChartCurvePoint(idx, p.delta.toDouble(), "Delta"))
        }

        val vwap = ArrayList<ChartCurvePoint>()
        if (!noVolume && closePrices.isNotEmpty() && closePrices.size == barTimesMs.size && barVolumes.size == closePrices.size) {
            var cumPV = 0.0; var cumV = 0.0
            for (i in closePrices.indices) {
                val typical = if (barHighs.size == closePrices.size && barLows.size == closePrices.size) (barHighs[i] + barLows[i] + closePrices[i]) / 3.0 else closePrices[i]
                val v = barVolumes[i].coerceAtLeast(0.0)
                cumPV += typical * v; cumV += v
                if (cumV > 0.0) vwap.add(ChartCurvePoint(i, cumPV / cumV, "VWAP"))
            }
        }

        val heatBands = ArrayList<ChartHeatBand>()
        step.dom?.takeIf { it.available }?.let { dom ->
            val maxDepth = maxOf(dom.totalBidDepth.toDouble(), dom.totalAskDepth.toDouble(), 1e-9)
            dom.bids.take(6).forEach { l -> heatBands.add(ChartHeatBand(l.price, l.size, AggressorSide.BUY, (l.size.toDouble() / maxDepth).coerceIn(0.05, 1.0))) }
            dom.asks.take(6).forEach { l -> heatBands.add(ChartHeatBand(l.price, l.size, AggressorSide.SELL, (l.size.toDouble() / maxDepth).coerceIn(0.05, 1.0))) }
        }
        val qualities = LayerQualityDerivation.derive(step, noVolume = noVolume, vwapPoints = vwap.size, syntheticInput = syntheticInput)
        return InstitutionalChartLayer(
            overlays = overlays, levels = levels, footprints = footprints, markers = markers, cvd = cvd, vwap = vwap,
            heatBands = heatBands, approximations = approximations, delta = delta, qualities = qualities,
        )
    }
}

/**
 * V5 C02: per-layer data quality from engine flags only (prompt §6.4). Global invariant 3: no
 * synthetic or approximated input yields GENUINE.
 */
object LayerQualityDerivation {
    const val REASON_PROFILE_APPROX = "Approximated from OHLCV bars: volume spread across each bar's range"
    const val REASON_BIG_TRADE_PROXY = "FX proxy: broker bar/tick volume, no verified trade sizes"
    const val REASON_NO_TRADE_SIZES = "No trade sizes in the source data"
    const val REASON_NO_BOOK = "No order-book snapshots in the source data"
    const val REASON_VWAP = "Typical price × bar volume (bar approximation)"
    const val REASON_STRUCTURE = "Swing structure derived from bar highs and lows"
    const val REASON_SESSION = "Session high and low from bar prices"

    fun derive(step: ReplayStepReport, noVolume: Boolean, vwapPoints: Int, syntheticInput: Boolean): Map<String, LayerQualityState> {
        val synthetic = syntheticInput || provenanceSynthetic(step)
        val out = LinkedHashMap<String, LayerQualityState>()
        val noVol = LayerQualityState.unavailable(InstitutionalChartLegend.REASON_NO_VOLUME)
        val none = LayerQualityState.unavailable(InstitutionalChartLegend.REASON_NO_RESULT)

        out["footprint"] = when {
            noVolume -> noVol
            step.footprint == null -> none
            step.footprint.bars.isEmpty() -> LayerQualityState.unavailable("No footprint bars in the window")
            step.footprint.approximationUsed || step.footprint.bars.any { it.approximation } -> LayerQualityState.approximated(ChartLegend.REASON_APPROX_NO_AGGRESSOR)
            else -> LayerQualityState.genuine("Trade events with aggressor side")
        }

        fun profile(p: VolumeProfile?): LayerQualityState = when {
            noVolume -> noVol
            p == null -> none
            p.approximation -> LayerQualityState.approximated(p.approximationNote ?: REASON_PROFILE_APPROX)
            else -> LayerQualityState.genuine("Trade-by-trade volume")
        }
        val a = profile(step.profileA)
        val b = profile(step.profileB)
        out["dual_hvn:A"] = a
        out["dual_hvn:B"] = b
        out["dual_hvn"] = ChartLegend.worst(a, b)
        out["poc_value"] = ChartLegend.worst(a, b)
        out["session_levels"] = if (step.profileA?.sessionHigh != null || step.profileA?.sessionLow != null) {
            LayerQualityState.genuine(REASON_SESSION)
        } else {
            LayerQualityState.unavailable("No session window in the replay step")
        }

        val bt = step.bigTrade
        out["big_trade"] = when {
            bt == null -> none
            bt.proxyUsed -> LayerQualityState.approximated(REASON_BIG_TRADE_PROXY)
            bt.isTrueTradeData -> LayerQualityState.genuine("Trade events with sizes")
            else -> LayerQualityState.unavailable(REASON_NO_TRADE_SIZES)
        }

        val dom = step.dom
        out["liquidity_heatmap"] = when {
            dom == null -> LayerQualityState.unavailable(REASON_NO_BOOK)
            !dom.available -> LayerQualityState.unavailable(dom.reason ?: REASON_NO_BOOK)
            dom.isObservedBook -> LayerQualityState.genuine("Observed order-book snapshots")
            else -> LayerQualityState.inferred(dom.reason ?: "Book depth reconstructed, not observed")
        }

        out["market_structure"] = LayerQualityState.genuine(REASON_STRUCTURE)
        out["cvd_vwap"] = if (noVolume || vwapPoints == 0) noVol else LayerQualityState.approximated(REASON_VWAP)

        val flow = step.orderFlow
        val flowState = when {
            flow == null -> none
            flow.classification == SideClassificationLabel.UNAVAILABLE -> LayerQualityState.unavailable(flow.classificationNote.ifBlank { "Aggressor side unavailable" })
            flow.cvd.points.isEmpty() -> LayerQualityState.unavailable("No delta points in the window")
            flow.isProxy -> LayerQualityState.approximated(flow.classificationNote.ifBlank { ChartLegend.REASON_APPROX_NO_AGGRESSOR })
            flow.classification == SideClassificationLabel.ESTIMATED -> LayerQualityState.inferred(flow.classificationNote.ifBlank { "Aggressor side estimated (tick rule)" })
            else -> LayerQualityState.genuine("Provider-verified aggressor side")
        }
        out[FlowPaneLayout.DELTA] = flowState
        out[FlowPaneLayout.CVD] = flowState

        return out.mapValues { (_, state) -> ChartLegend.capForSynthetic(state, synthetic) }
    }

    /** True when any provenance the engines attached says the data is synthetic. */
    fun provenanceSynthetic(step: ReplayStepReport): Boolean =
        step.profileA?.provenance?.any { it.isSynthetic } == true ||
            step.profileB?.provenance?.any { it.isSynthetic } == true ||
            step.bigTrade?.provenance?.any { it.isSynthetic } == true ||
            step.footprint?.bars?.any { bar -> bar.provenance.any { it.isSynthetic } } == true

    /** Maps an H03 replay gate decision onto the chart quality vocabulary. */
    fun fromReplay(quality: com.fot.core.p23.quant.replay.ReplayLayerQuality, reason: String): LayerQualityState = when (quality) {
        com.fot.core.p23.quant.replay.ReplayLayerQuality.GENUINE -> LayerQualityState.genuine(reason)
        com.fot.core.p23.quant.replay.ReplayLayerQuality.INFERRED -> LayerQualityState.inferred(reason)
        com.fot.core.p23.quant.replay.ReplayLayerQuality.APPROXIMATED -> LayerQualityState.approximated(reason)
        com.fot.core.p23.quant.replay.ReplayLayerQuality.UNAVAILABLE -> LayerQualityState.unavailable(reason)
    }
}
