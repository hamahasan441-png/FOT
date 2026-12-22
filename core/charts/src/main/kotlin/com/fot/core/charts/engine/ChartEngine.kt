package com.fot.core.charts.engine

import com.fot.core.charts.ChartViewport
import com.fot.core.indicators.Indicator
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FormulaIndicator
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * P2.1 chart engine primitives. Renderer-neutral and pure Kotlin: no chart SDK is imported
 * here (D13-05 stays UNDECIDED). The UI renders these models with the FOT Compose engine.
 */
@Serializable
enum class ChartType(val label: String) {
    CANDLESTICK("Candles"),
    OHLC_BARS("OHLC bars"),
    LINE("Line"),
    AREA("Area"),
    BASELINE("Baseline"),
    HEIKIN_ASHI("Heikin-Ashi"),
    HOLLOW_CANDLES("Hollow candles"),
    RENKO("Renko"),
}

@Serializable
enum class PriceScale(val label: String) {
    LINEAR("Linear"),
    LOG("Log"),
}

@Serializable
enum class ChartMode(val label: String) {
    FOCUS("Focus"),
    WORKSPACE("Workspace"),
}

@Serializable
enum class ChartPaneLayout(val label: String, val count: Int) {
    SINGLE("1 chart", 1),
    TWO_VERTICAL("2 charts · side by side", 2),
    TWO_HORIZONTAL("2 charts · stacked", 2),
    THREE("3 charts", 3),
    FOUR("4 charts · 2×2 grid", 4),
}

data class TransformedSeries(
    val chartType: ChartType,
    val candles: List<Candle>,
    val notes: List<String>,
    val isProvisional: Boolean = false,
)

/**
 * Chart-type transformations. Every transformation is causal (bar i uses bars 0..i only) and
 * declares its limitations. Renko uses close prices only and is not a time-uniform series.
 */
object ChartSeriesTransforms {
    const val HEIKIN_ASHI_NOTE =
        "Heikin-Ashi is a visual smoothing transform; the most recent bar can change until the bar closes (provisional)."
    const val RENKO_NOTE =
        "Renko bricks are built from closing prices only. Wicks and elapsed time are ignored; bricks are time-compressed and the time axis is non-uniform."

    fun transform(candles: List<Candle>, chartType: ChartType, renkoBoxSize: Double? = null): TransformedSeries = when (chartType) {
        ChartType.CANDLESTICK, ChartType.OHLC_BARS, ChartType.LINE, ChartType.AREA, ChartType.BASELINE, ChartType.HOLLOW_CANDLES ->
            TransformedSeries(chartType, candles, emptyList())
        ChartType.HEIKIN_ASHI ->
            TransformedSeries(chartType, heikinAshi(candles), listOf(HEIKIN_ASHI_NOTE), isProvisional = true)
        ChartType.RENKO -> {
            val box = renkoBoxSize?.takeIf { it.isFinite() && it > 0.0 } ?: defaultRenkoBox(candles)
            TransformedSeries(chartType, renko(candles, box), listOf(RENKO_NOTE), isProvisional = false)
        }
    }

    /** Heikin-Ashi: haClose = (o+h+l+c)/4, haOpen = (prev haOpen + prev haClose)/2, wicks use original extremes. */
    fun heikinAshi(candles: List<Candle>): List<Candle> {
        if (candles.isEmpty()) return emptyList()
        val out = ArrayList<Candle>(candles.size)
        var prevOpen = candles[0].open
        var prevClose = candles[0].close
        for (i in candles.indices) {
            val c = candles[i]
            val haClose = (c.open + c.high + c.low + c.close) / 4.0
            val haOpen = if (i == 0) (c.open + c.close) / 2.0 else (prevOpen + prevClose) / 2.0
            val haHigh = maxOf(c.high, haOpen, haClose)
            val haLow = minOf(c.low, haOpen, haClose)
            out.add(c.copy(open = haOpen, high = haHigh, low = haLow, close = haClose))
            prevOpen = haOpen
            prevClose = haClose
        }
        return out
    }

    fun defaultRenkoBox(candles: List<Candle>): Double {
        if (candles.isEmpty()) return 0.01
        val avgRange = candles.takeLast(min(50, candles.size)).map { it.high - it.low }.filter { it.isFinite() && it > 0.0 }.average()
        val fallback = abs(candles.last().close) * 0.002
        val raw = if (avgRange.isFinite() && avgRange > 0.0) avgRange else fallback
        return if (raw.isFinite() && raw > 0.0) raw else 0.0001
    }

    /**
     * Renko bricks: a brick is added when the close moves at least [boxSize] from the last brick close.
     * Multiple bricks may be emitted for a single candle when the move spans several boxes.
     * Brick timestamps are the timestamp of the candle that completed the brick (non-decreasing).
     */
    fun renko(candles: List<Candle>, boxSize: Double): List<Candle> {
        if (candles.isEmpty() || !boxSize.isFinite() || boxSize <= 0.0) return emptyList()
        val out = ArrayList<Candle>()
        var anchor = candles.first().close
        var lastTime = candles.first().openTimeEpochMs
        for (i in 1 until candles.size) {
            val c = candles[i]
            if (!c.close.isFinite()) continue
            var guard = 0
            while (c.close >= anchor + boxSize && guard < 10_000) {
                val open = anchor
                val close = anchor + boxSize
                out.add(Candle(max(lastTime, c.openTimeEpochMs), open, close, open, close, 0.0))
                anchor = close
                lastTime = max(lastTime, c.openTimeEpochMs)
                guard++
            }
            guard = 0
            while (c.close <= anchor - boxSize && guard < 10_000) {
                val open = anchor
                val close = anchor - boxSize
                if (close <= 0.0) break
                out.add(Candle(max(lastTime, c.openTimeEpochMs), open, open, close, close, 0.0))
                anchor = close
                lastTime = max(lastTime, c.openTimeEpochMs)
                guard++
            }
        }
        return out
    }
}

/** Indicator instance configuration saved in templates and chart state. */
@Serializable
data class IndicatorDisplayConfig(
    val indicatorId: String,
    val label: String = "",
    val params: Map<String, Double> = emptyMap(),
    val pane: String = "AUTO",
    val colorToken: String = "primary",
    val lineWidth: Float = 1.5f,
    val visible: Boolean = true,
    val displayOptions: Map<String, String> = emptyMap(),
) {
    /** The formula that this line shows, or null for an indicator of the registry. */
    val formula: String? get() = displayOptions[FormulaIndicator.OPTION]

    /** The calculation behind this line, or null when it is unknown or its formula is not valid. */
    fun indicator(tradedVolume: Boolean = false): Indicator? = formula.let { text ->
        if (text == null) IndicatorRegistry.get(indicatorId)
        else runCatching { FormulaIndicator.of(text, tradedVolume) }.getOrNull()?.takeIf { it.metadata.id == indicatorId }
    }
}

@Serializable
data class ChartPaneState(
    val paneId: String = "main",
    val instrumentId: String = "EURUSD",
    val timeframeLabel: String = "1H",
    val chartType: ChartType = ChartType.CANDLESTICK,
    val showVolume: Boolean = true,
    val indicators: List<IndicatorDisplayConfig> = emptyList(),
    val overlayVisibility: Map<String, Boolean> = emptyMap(),
    val drawingScopeId: String? = null,
) {
    fun timeframe(): Timeframe = Timeframe.entries.firstOrNull { it.label == timeframeLabel } ?: Timeframe.H1
}

/**
 * Shared chart state. Focus Mode and Workspace Mode operate on the SAME state object; switching
 * mode only changes which surrounding panels are shown. Panes can be linked by symbol, timeframe
 * and crosshair while keeping independent chart types and indicators.
 */
@Serializable
data class ChartState(
    val panes: List<ChartPaneState> = listOf(ChartPaneState()),
    val layout: ChartPaneLayout = ChartPaneLayout.SINGLE,
    val linkedSymbol: Boolean = true,
    val linkedTimeframe: Boolean = true,
    val linkedCrosshair: Boolean = true,
    val sharedDrawings: Boolean = true,
    val mode: ChartMode = ChartMode.FOCUS,
    val templateId: String = "builtin.clean_price_action",
    val visibleBars: Int = 90,
    val rightOffsetBars: Int = 4,
    val activePaneIndex: Int = 0,
    val crosshairIndex: Int? = null,
    val crosshairPaneIndex: Int? = null,
    /**
     * The point in time of a replay, or null. Every pane shows only the candles that had ended by then,
     * whatever its instrument and timeframe.
     */
    val replayAsOfMs: Long? = null,
    val selectedDrawingId: String? = null,
    val activeDrawingTool: String? = null,
    val renkoBoxSize: Double? = null,
) {
    fun activePane(): ChartPaneState = panes.getOrElse(activePaneIndex.coerceIn(0, panes.lastIndex.coerceAtLeast(0))) { ChartPaneState() }
    fun pane(index: Int): ChartPaneState? = panes.getOrNull(index)
}

/** Saved multi-chart / workspace layout state. Templates persist the same layout fields. */
@Serializable
data class SavedChartLayout(
    val id: String,
    val name: String,
    val state: ChartState,
    val savedAtEpochMs: Long,
)

data class ChartInspection(
    val candleIndex: Int,
    val candle: Candle,
    val indicatorValues: Map<String, Double?>,
    val priceText: String,
    val bidAskAvailable: Boolean = false,
    val bid: Double? = null,
    val ask: Double? = null,
    val spread: Double? = null,
    val bidAskNote: String = "Bid/Ask unavailable: the active feed provides no live bid/ask or tick data.",
)

data class BidAsk(val bid: Double, val ask: Double, val sourceLabel: String, val isLive: Boolean)

/** Pointer-independent plot rectangle in pixels (dp converted by the renderer). */
data class ChartPlot(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = (right - left).coerceAtLeast(1f)
    val height: Float get() = (bottom - top).coerceAtLeast(1f)
}

/**
 * Maps price and candle index to screen coordinates for the visible window.
 * Intentionally pure (no Compose types) so drawing anchoring and hit testing are unit-testable.
 */
class ChartGeometry(
    val plot: ChartPlot,
    val candles: List<Candle>,
    val firstIndex: Int,
    val priceLow: Double,
    val priceHigh: Double,
    val barWidth: Float,
    val priceScale: PriceScale = PriceScale.LINEAR,
) {
    private val logLow = if (priceLow > 0.0) log10(priceLow) else Double.NaN
    private val logHigh = if (priceHigh > 0.0) log10(priceHigh) else Double.NaN
    private val useLog = priceScale == PriceScale.LOG && priceLow > 0.0 && priceHigh > priceLow && logLow.isFinite() && logHigh.isFinite()

    fun yForPrice(price: Double): Float {
        val fraction = when {
            useLog && price > 0.0 -> (log10(price) - logLow) / (logHigh - logLow)
            priceHigh > priceLow -> (price - priceLow) / (priceHigh - priceLow)
            else -> 0.5
        }.coerceIn(0.0, 1.0)
        return plot.bottom - (fraction * plot.height).toFloat()
    }

    fun priceForY(y: Float): Double {
        val fraction = (1.0 - ((y - plot.top) / plot.height)).coerceIn(0.0, 1.0)
        return if (useLog) {
            10.0.pow(logLow + fraction * (logHigh - logLow))
        } else {
            priceLow + fraction * (priceHigh - priceLow)
        }
    }

    fun xForRelative(relativeIndex: Float): Float = plot.left + (relativeIndex + 0.5f) * barWidth

    fun xForVisible(relativeIndex: Int): Float = xForRelative(relativeIndex.toFloat())

    fun xForAbsoluteIndex(index: Int): Float? {
        val rel = index - firstIndex
        if (rel < 0 || rel >= candles.size) return null
        return xForVisible(rel)
    }

    fun visibleIndexAtX(x: Float): Int? {
        if (candles.isEmpty() || x < plot.left || x > plot.right) return null
        val rel = ((x - plot.left) / barWidth).toInt().coerceIn(0, candles.size - 1)
        return rel
    }

    fun absoluteIndexAtX(x: Float): Int? = visibleIndexAtX(x)?.let { firstIndex + it }

    fun candleAt(index: Int): Candle? = candles.getOrNull(index - firstIndex)

    companion object {
        fun build(
            candles: List<Candle>,
            viewport: ChartViewport,
            plot: ChartPlot,
            priceScale: PriceScale = PriceScale.LINEAR,
            paddingFraction: Double = 0.05,
        ): ChartGeometry? {
            if (candles.isEmpty()) return null
            val clamped = viewport.clamp(candles.size)
            if (clamped.visibleCount == 0) return null
            val visible = candles.subList(clamped.firstVisibleIndex, clamped.firstVisibleIndex + clamped.visibleCount)
            var lo = Double.MAX_VALUE
            var hi = -Double.MAX_VALUE
            for (c in visible) {
                if (c.low < lo) lo = c.low
                if (c.high > hi) hi = c.high
            }
            if (!lo.isFinite() || !hi.isFinite()) return null
            if (hi <= lo) {
                val pad = if (lo == 0.0) 1.0 else abs(lo) * 0.002
                lo -= pad
                hi += pad
            } else {
                val pad = (hi - lo) * paddingFraction
                lo -= pad
                hi += pad
            }
            if (priceScale == PriceScale.LOG && lo <= 0.0) lo = max(hi * 0.0001, 1e-9)
            val barWidth = plot.width / clamped.visibleCount.toFloat()
            return ChartGeometry(plot, visible, clamped.firstVisibleIndex, lo, hi, barWidth, priceScale)
        }
    }
}

/**
 * Converts drawing anchors (absolute time in UTC ms + price) to screen pixels and back.
 * Drawings therefore stay anchored to the same time/price when zooming, scrolling or changing
 * the visible history. Time is extrapolated linearly beyond the visible bars using the bar interval.
 */
class ChartTimePriceMapper(
    private val geometry: ChartGeometry,
    private val barIntervalMs: Long,
) {
    /** The drawn bars; the first one is at [ChartGeometry.firstIndex]. */
    private val candles: List<Candle> = geometry.candles

    fun xForTime(timeMs: Long): Float =
        if (candles.isEmpty() || barIntervalMs <= 0L) geometry.plot.left else geometry.xForRelative(barsAfterFirst(timeMs).toFloat())

    fun xForAnchor(anchorTimeMs: Long): Float = xForTime(anchorTimeMs)

    fun timeForX(x: Float): Long {
        if (candles.isEmpty() || barIntervalMs <= 0L) return 0L
        val rel = (x - geometry.plot.left) / geometry.barWidth - 0.5
        val bar = kotlin.math.floor(rel).toInt().coerceIn(0, candles.lastIndex)
        return candles[bar].openTimeEpochMs + ((rel - bar) * barIntervalMs).toLong()
    }

    /** The place of [timeMs] in bars. A market that closes has fewer bars than its clock time allows, so bars are counted, not hours. */
    private fun barsAfterFirst(timeMs: Long): Double {
        val found = candles.binarySearchBy(timeMs) { it.openTimeEpochMs }
        val bar = (if (found >= 0) found else -found - 2).coerceIn(0, candles.lastIndex)
        val rest = (timeMs - candles[bar].openTimeEpochMs).toDouble() / barIntervalMs
        return bar + if (bar < candles.lastIndex) rest.coerceAtMost(1.0) else rest
    }

    fun yForPrice(price: Double): Float = geometry.yForPrice(price)

    fun priceForY(y: Float): Double = geometry.priceForY(y)
}

/** Pure interaction rules for pan, zoom, replay, layout, links and layer ordering. */
object ChartInteraction {
    const val MIN_VISIBLE_BARS = 12
    const val MAX_VISIBLE_BARS = 600
    /** V5 C03: zoom-out limit when a level-of-detail pyramid is available for the dataset. */
    const val MAX_LOD_VISIBLE_BARS = 5_000_000
    const val DEFAULT_VISIBLE_BARS = 90

    fun initialViewport(total: Int, visibleBars: Int = DEFAULT_VISIBLE_BARS, rightOffsetBars: Int = 0): ChartViewport {
        if (total <= 0) return ChartViewport(0, 0)
        val count = visibleBars.coerceIn(MIN_VISIBLE_BARS, MAX_VISIBLE_BARS).coerceAtMost(total)
        val right = rightOffsetBars.coerceAtLeast(0)
        val first = (total - count - right).coerceAtLeast(0)
        return ChartViewport(first, count)
    }

    fun pan(viewport: ChartViewport, total: Int, deltaBars: Int): ChartViewport {
        if (total <= 0) return ChartViewport(0, 0)
        val clamped = viewport.clamp(total)
        return ChartViewport(clamped.firstVisibleIndex + deltaBars, clamped.visibleCount).clamp(total)
    }

    /** factor > 1 shows more bars (zoom out); factor < 1 shows fewer bars (zoom in). */
    fun zoom(viewport: ChartViewport, total: Int, factor: Double, anchorIndex: Int? = null, maxVisibleBars: Int = MAX_VISIBLE_BARS): ChartViewport {
        if (total <= 0) return ChartViewport(0, 0)
        val clamped = viewport.clamp(total)
        // V5 C03: callers pass MAX_LOD_VISIBLE_BARS only when a LOD pyramid exists; otherwise the exact-bar cap applies.
        val cap = maxVisibleBars.coerceIn(MAX_VISIBLE_BARS, MAX_LOD_VISIBLE_BARS)
        val target = (clamped.visibleCount * factor).toInt().coerceIn(MIN_VISIBLE_BARS, cap).coerceAtMost(total)
        val anchor = (anchorIndex ?: (clamped.firstVisibleIndex + target / 2)).coerceIn(0, total - 1)
        val anchorOffset = if (clamped.visibleCount > 0) {
            (anchor - clamped.firstVisibleIndex).toDouble() / clamped.visibleCount
        } else {
            0.5
        }
        val first = (anchor - (anchorOffset * target).toInt()).coerceIn(0, max(0, total - target))
        return ChartViewport(first, target).clamp(total)
    }

    /** How many of [candles], each [barMs] long, had ended at [asOfMs]. */
    fun endedBy(candles: List<Candle>, barMs: Long, asOfMs: Long): Int =
        candles.binarySearchBy(asOfMs - barMs) { it.openTimeEpochMs }.let { if (it >= 0) it + 1 else -it - 1 }

    /** What a replay shows: the candles that had ended at [asOfMs], or all of them without a replay. */
    fun asOfWindow(candles: List<Candle>, barMs: Long, asOfMs: Long?): List<Candle> =
        if (asOfMs == null) candles else candles.take(endedBy(candles, barMs, asOfMs))

    fun stepReplay(total: Int, replayIndex: Int?, delta: Int, rightOffsetBar: Int = 0): Int? {
        if (total <= 0) return null
        val maxIndex = (total - 1 - rightOffsetBar.coerceAtLeast(0)).coerceAtLeast(0)
        val start = replayIndex ?: maxIndex
        val next = start + delta
        return when {
            next >= maxIndex -> null // back to the live/full head
            next < 0 -> 0
            else -> next
        }
    }

    /** Applies linked symbol/timeframe changes across panes. Independent indicators stay per pane. */
    fun updatePane(
        state: ChartState,
        paneIndex: Int,
        instrumentId: String? = null,
        timeframeLabel: String? = null,
        chartType: ChartType? = null,
    ): ChartState {
        if (paneIndex !in state.panes.indices) return state
        val source = state.panes[paneIndex]
        val newSymbol = instrumentId ?: source.instrumentId
        val newTimeframe = timeframeLabel ?: source.timeframeLabel
        val updated = state.panes.mapIndexed { index, pane ->
            when {
                index == paneIndex -> pane.copy(
                    instrumentId = newSymbol,
                    timeframeLabel = newTimeframe,
                    chartType = chartType ?: pane.chartType,
                )
                state.linkedSymbol && state.linkedTimeframe -> pane.copy(instrumentId = newSymbol, timeframeLabel = newTimeframe)
                state.linkedSymbol -> pane.copy(instrumentId = newSymbol)
                state.linkedTimeframe -> pane.copy(timeframeLabel = newTimeframe)
                else -> pane
            }
        }
        return state.copy(panes = updated, crosshairIndex = null)
    }

    fun setLayout(state: ChartState, layout: ChartPaneLayout): ChartState {
        val current = state.panes
        val panes = when {
            current.size > layout.count -> current.take(layout.count)
            current.size < layout.count -> {
                val template = current.firstOrNull() ?: ChartPaneState()
                val extra = (current.size until layout.count).map { i ->
                    template.copy(
                        paneId = "pane_${i + 1}",
                        indicators = emptyList(),
                        drawingScopeId = if (state.sharedDrawings) null else "pane_${i + 1}",
                    )
                }
                current + extra
            }
            else -> current
        }
        return state.copy(layout = layout, panes = panes, activePaneIndex = state.activePaneIndex.coerceIn(0, panes.lastIndex))
    }

    fun updateCrosshair(state: ChartState, paneIndex: Int, index: Int?): ChartState = if (state.linkedCrosshair) {
        state.copy(crosshairIndex = index, crosshairPaneIndex = if (index == null) null else paneIndex)
    } else {
        state
    }

    fun reorderSetting(order: List<String>, id: String, moveUp: Boolean): List<String> {
        val current = order.toMutableList()
        val index = current.indexOf(id)
        if (index < 0) return order
        val target = if (moveUp) index - 1 else index + 1
        if (target !in current.indices) return order
        val item = current.removeAt(index)
        current.add(target, item)
        return current
    }

    fun toggleOverlay(visibility: Map<String, Boolean>, layerId: String, visible: Boolean? = null): Map<String, Boolean> {
        val current = visibility[layerId] ?: true
        return visibility + (layerId to (visible ?: !current))
    }
}

/** Builds crosshair inspection data from a screen coordinate. Never invents bid/ask values. */
object ChartInspector {
    fun inspect(
        geometry: ChartGeometry,
        x: Float,
        indicatorSeries: Map<String, List<Double?>> = emptyMap(),
        bidAsk: BidAsk? = null,
    ): ChartInspection? {
        val absolute = geometry.absoluteIndexAtX(x) ?: return null
        val candle = geometry.candles.getOrNull(absolute - geometry.firstIndex) ?: return null
        val values = indicatorSeries.mapValues { (_, series) -> series.getOrNull(absolute) }
        val liveBidAsk = bidAsk?.takeIf { it.isLive && it.bid > 0.0 && it.ask >= it.bid }
        return ChartInspection(
            candleIndex = absolute,
            candle = candle,
            indicatorValues = values,
            priceText = "O ${candle.open} H ${candle.high} L ${candle.low} C ${candle.close}",
            bidAskAvailable = liveBidAsk != null,
            bid = liveBidAsk?.bid,
            ask = liveBidAsk?.ask,
            spread = liveBidAsk?.let { it.ask - it.bid },
            bidAskNote = if (liveBidAsk != null) {
                "Bid/Ask source: ${liveBidAsk.sourceLabel}"
            } else {
                "Bid/Ask unavailable: the active feed provides no live bid/ask or tick data."
            },
        )
    }
}
