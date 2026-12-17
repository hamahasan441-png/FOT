package com.fot.core.p23.quant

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
) {
    fun style(layerId: String): InstitutionalOverlayStyle? = overlays.firstOrNull { it.layerId == layerId }
    fun isVisible(layerId: String): Boolean = style(layerId)?.enabled == true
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
    ): InstitutionalChartLayer {
        if (step == null) return InstitutionalChartLayer(overlays)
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
            if (p == null) return
            val quality = if (p.approximation) QuantDataQuality.DEGRADED else QuantDataQuality.GOOD
            val src = p.provenance.map { it.providerId }.distinct().joinToString(",").ifBlank { if (p.approximation) "OHLCV bars (approximation)" else "trade events" }
            fun line(layer: String, price: BigDecimal, kind: String): ChartLevelLine = ChartLevelLine(
                layerId = layer, price = price, label = "$tag $kind", kind = kind, source = tag,
                profileTag = tag, windowId = p.windowId, windowStartMs = p.windowStartMs, windowEndMs = p.windowEndMs,
                computedAtMs = p.computedAtMs, profileVersion = p.version, quality = quality, confidence = p.confidence,
                sourceData = "$src; window=${p.windowLabel}",
                invalidationRule = "Recalculated point-in-time on each closed bar; superseded when window ${p.windowId} rolls/resets or selection changes (profile v${p.version}).",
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
        step.footprint?.let { fp ->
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

        val cvd = step.orderFlow?.cvd?.points?.takeLast(60)?.mapNotNull { p ->
            val idx = indexForTime(p.barStartMs) ?: return@mapNotNull null
            ChartCurvePoint(idx, p.cumulativeDelta.toDouble(), "CVD")
        } ?: emptyList()

        val vwap = ArrayList<ChartCurvePoint>()
        if (closePrices.isNotEmpty() && closePrices.size == barTimesMs.size && barVolumes.size == closePrices.size) {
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
        return InstitutionalChartLayer(overlays = overlays, levels = levels, footprints = footprints, markers = markers, cvd = cvd, vwap = vwap, heatBands = heatBands, approximations = approximations)
    }
}
