package com.fot.core.charts.legend

import com.fot.core.charts.orderflow.OrderFlowAvailability
import com.fot.core.charts.orderflow.OrderFlowCapability

/**
 * V5 C02: how genuine the data behind one chart layer is. The value always comes from engine
 * flags and the dataset/capability description, never from a guess in the UI.
 *
 * Rendering grammar (06 §1.3):
 * - GENUINE: full colour.
 * - APPROXIMATED: reduced chroma plus the "≈" glyph.
 * - INFERRED: dotted stroke.
 * - UNAVAILABLE: the layer is hidden and the legend says why.
 */
enum class LayerQuality(val label: String, val severity: Int) {
    GENUINE("Genuine", 0),
    INFERRED("Inferred", 1),
    APPROXIMATED("Approximated", 2),
    UNAVAILABLE("Unavailable", 3),
}

/** Stroke style a layer is drawn with; lets profile A and profile B differ in grayscale, not only by colour. */
enum class LayerStroke { SOLID, DASHED, DOTTED }

data class LayerQualityState(val quality: LayerQuality, val reason: String) {
    val drawn: Boolean get() = quality != LayerQuality.UNAVAILABLE
    val glyph: String? get() = if (quality == LayerQuality.APPROXIMATED) ChartLegend.APPROX_GLYPH else null

    companion object {
        fun genuine(reason: String = "Genuine source data"): LayerQualityState = LayerQualityState(LayerQuality.GENUINE, reason)
        fun approximated(reason: String): LayerQualityState = LayerQualityState(LayerQuality.APPROXIMATED, reason)
        fun inferred(reason: String): LayerQualityState = LayerQualityState(LayerQuality.INFERRED, reason)
        fun unavailable(reason: String): LayerQualityState = LayerQualityState(LayerQuality.UNAVAILABLE, reason)
    }
}

/** Chart colour role a legend swatch uses (06 §1.3 chart roles; resolved to colours by the UI). */
enum class LegendSwatchRole { ACCENT, VALUE_AREA, BULL, BEAR, NEUTRAL, INFO, WARNING, APPROXIMATION }

data class LegendEntry(
    val layerId: String,
    val name: String,
    val swatch: LegendSwatchRole,
    val stroke: LayerStroke,
    val state: LayerQualityState,
    /** Unique row key (a layer can have several rows, e.g. `dual_hvn:A` and `dual_hvn:B`). */
    val key: String = layerId,
) {
    val quality: LayerQuality get() = state.quality
    val reason: String get() = state.reason
}

object ChartLegend {
    const val APPROX_GLYPH = "≈"

    const val REASON_APPROX_NO_AGGRESSOR = "Approximated from quotes: no aggressor side"
    const val REASON_SYNTHETIC = "Synthetic fixture data, not market data"

    /** The more severe of two states wins (UNAVAILABLE > APPROXIMATED > INFERRED > GENUINE). */
    fun worst(a: LayerQualityState, b: LayerQualityState): LayerQualityState = if (b.quality.severity > a.quality.severity) b else a

    fun worstOf(states: Iterable<LayerQualityState>): LayerQualityState? = states.reduceOrNull(::worst)

    /**
     * Synthetic input can never be GENUINE (global invariant 3). A GENUINE or INFERRED state over a
     * synthetic dataset is downgraded to APPROXIMATED; UNAVAILABLE and APPROXIMATED are kept.
     */
    fun capForSynthetic(state: LayerQualityState, synthetic: Boolean): LayerQualityState =
        if (synthetic && state.quality.severity < LayerQuality.APPROXIMATED.severity) {
            LayerQualityState.approximated("$REASON_SYNTHETIC; ${state.reason}")
        } else {
            state
        }

    /** Maps the shell-B [OrderFlowCapability] onto the shared quality vocabulary. */
    fun fromCapability(capability: OrderFlowCapability): LayerQualityState = when (capability.availability) {
        OrderFlowAvailability.AVAILABLE -> LayerQualityState.genuine(capability.note)
        OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION ->
            if (capability.approximation) LayerQualityState.approximated(capability.note) else LayerQualityState.genuine(capability.note)
        OrderFlowAvailability.NOT_AVAILABLE -> LayerQualityState.unavailable(capability.note)
        OrderFlowAvailability.NOT_CONFIGURED -> LayerQualityState.unavailable(capability.note)
    }
}
