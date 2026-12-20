package com.fot.core.charts.orderflow

import com.fot.core.charts.engine.ChartPlot
import kotlin.math.abs
import kotlin.math.max

/** V5 C02: an order-flow sub pane (delta histogram, CVD line) stacked below the price plot. */
data class FlowPaneSpec(val id: String, val heightFraction: Float)

/**
 * Splits the space between the price plot and the time axis into independent order-flow panes.
 * Pure geometry so the "independent axes" acceptance criterion is unit-testable.
 */
object FlowPaneLayout {
    const val DELTA = "delta_pane"
    const val CVD = "cvd_pane"
    const val MIN_FRACTION = 0.08f
    const val MAX_FRACTION = 0.24f
    const val DEFAULT_FRACTION = 0.13f
    /** The price plot keeps at least this share of the canvas whatever panes are open. */
    const val MIN_PRICE_FRACTION = 0.35f

    fun clampFraction(fraction: Float): Float =
        if (fraction.isNaN()) DEFAULT_FRACTION else fraction.coerceIn(MIN_FRACTION, MAX_FRACTION)

    /**
     * @param priceTop top of the price plot.
     * @param stackBottom bottom of the stack (above volume/indicator panes and the time axis).
     * @return the shortened price-plot bottom and one plot per spec, top to bottom, or the input
     *   unchanged when there is no room (each pane needs at least [minPanePx]).
     */
    fun split(
        left: Float,
        right: Float,
        priceTop: Float,
        stackBottom: Float,
        canvasHeight: Float,
        specs: List<FlowPaneSpec>,
        gap: Float = 4f,
        minPanePx: Float = 28f,
    ): Pair<Float, List<ChartPlot>> {
        if (specs.isEmpty()) return stackBottom to emptyList()
        val heights = specs.map { (clampFraction(it.heightFraction) * canvasHeight).coerceAtLeast(minPanePx) }
        val needed = heights.sum() + gap * specs.size
        val minPrice = canvasHeight * MIN_PRICE_FRACTION
        val available = stackBottom - priceTop - minPrice
        val scale = if (needed <= available) 1f else (available / needed)
        if (scale <= 0f || heights.any { it * scale < minPanePx }) return stackBottom to emptyList()
        var cursor = stackBottom
        val plots = ArrayList<ChartPlot>(specs.size)
        for (h in heights.asReversed()) {
            val bottom = cursor
            val top = bottom - h * scale
            plots.add(ChartPlot(left, top, right, bottom))
            cursor = top - gap
        }
        plots.reverse()
        return cursor to plots
    }
}

/** A pane's own value axis: maps values to y inside one plot and never shares scale with another pane. */
data class PaneAxis(val low: Double, val high: Double) {
    init { require(high > low) { "axis range must be positive" } }

    fun y(value: Double, plot: ChartPlot): Float =
        (plot.bottom - ((value - low) / (high - low)).toFloat() * plot.height).coerceIn(plot.top, plot.bottom)

    /** y of the zero line, or null when zero is outside the axis range. */
    fun zeroY(plot: ChartPlot): Float? = if (0.0 in low..high) y(0.0, plot) else null

    companion object {
        /** Symmetric about zero (delta histogram): bars grow up and down from a centred zero line. */
        fun symmetric(values: Iterable<Double>, padFraction: Double = 0.1): PaneAxis {
            val m = values.filter { it.isFinite() }.maxOfOrNull { abs(it) } ?: 0.0
            val extent = if (m <= 0.0) 1.0 else m * (1.0 + padFraction)
            return PaneAxis(-extent, extent)
        }

        /** Data range padded, always including zero so the CVD baseline stays visible. */
        fun including0(values: Iterable<Double>, padFraction: Double = 0.1): PaneAxis {
            val finite = values.filter { it.isFinite() }
            var lo = minOf(0.0, finite.minOrNull() ?: 0.0)
            var hi = max(0.0, finite.maxOrNull() ?: 0.0)
            if (hi - lo <= 0.0) { lo -= 1.0; hi += 1.0 }
            val pad = (hi - lo) * padFraction
            return PaneAxis(lo - pad, hi + pad)
        }
    }
}
