package com.fot.core.p23.quant

import com.fot.core.charts.legend.ChartLegend
import com.fot.core.charts.legend.LayerQualityState
import com.fot.core.charts.legend.LayerStroke
import com.fot.core.charts.orderflow.FlowPaneLayout
import com.fot.core.charts.orderflow.OrderFlowCapabilities
import com.fot.core.charts.orderflow.OrderFlowSnapshot
import java.math.BigDecimal

/**
 * V5 C02 "one render model". [InstitutionalChartLayer] is the only model the chart canvas draws
 * (`drawInstitutionalChartLayer`); [OrderFlowSnapshot] has a single consumer, the shell-B
 * order-flow side panel, and is never drawn on the canvas. The snapshot path is therefore the
 * deprecated one: any canvas use goes through this adapter, so both paths share one set of levels,
 * curves and quality states.
 */
object OrderFlowSnapshotAdapter {
    const val SOURCE = "OHLCV"

    /** Overlay id each shell-B capability feeds. */
    val CAPABILITY_TO_LAYER: Map<String, String> = linkedMapOf(
        OrderFlowCapabilities.FOOTPRINT to "footprint",
        OrderFlowCapabilities.VOLUME_PROFILE to "dual_hvn",
        OrderFlowCapabilities.POC to "poc_value",
        OrderFlowCapabilities.SESSION_VOLUME_PROFILE to "session_levels",
        OrderFlowCapabilities.VWAP to "cvd_vwap",
        OrderFlowCapabilities.DELTA to FlowPaneLayout.DELTA,
        OrderFlowCapabilities.LIQUIDITY_HEATMAP to "liquidity_heatmap",
    )

    fun toLayer(
        snapshot: OrderFlowSnapshot,
        overlays: List<InstitutionalOverlayStyle>,
        syntheticInput: Boolean = false,
    ): InstitutionalChartLayer {
        val levels = ArrayList<ChartLevelLine>()
        snapshot.profile?.let { p ->
            fun line(price: Double?, kind: String) {
                if (price == null || !price.isFinite()) return
                levels.add(
                    ChartLevelLine(
                        layerId = "poc_value", price = BigDecimal.valueOf(price), label = kind, kind = kind, source = SOURCE,
                        profileTag = "A", sourceData = snapshot.approximationNote, stroke = LayerStroke.SOLID,
                    ),
                )
            }
            line(p.pointOfControl, "POC")
            line(p.valueAreaHigh, "VAH")
            line(p.valueAreaLow, "VAL")
        }
        val vwap = snapshot.vwap.mapIndexedNotNull { i, v -> v?.takeIf { it.isFinite() }?.let { ChartCurvePoint(i, it, "VWAP") } }

        val byId = snapshot.capabilities.associateBy { it.id }
        val qualities = LinkedHashMap<String, LayerQualityState>()
        for ((capability, layerId) in CAPABILITY_TO_LAYER) {
            val cap = byId[capability] ?: continue
            qualities[layerId] = ChartLegend.capForSynthetic(ChartLegend.fromCapability(cap), syntheticInput)
        }
        qualities[FlowPaneLayout.DELTA]?.let { qualities[FlowPaneLayout.CVD] = it }
        qualities["dual_hvn"]?.let { qualities["dual_hvn:A"] = it }
        // Shell B computes one profile; there is no profile B on this path.
        qualities["dual_hvn:B"] = LayerQualityState.unavailable("Single-profile source: no profile B")
        qualities["market_structure"] = LayerQualityState.unavailable("Not computed by the order-flow snapshot")
        qualities["big_trade"] = LayerQualityState.unavailable(LayerQualityDerivation.REASON_NO_TRADE_SIZES)

        return InstitutionalChartLayer(
            overlays = overlays,
            levels = levels,
            vwap = vwap,
            approximations = listOf(snapshot.approximationNote).filter { it.isNotBlank() },
            qualities = qualities,
        )
    }
}
