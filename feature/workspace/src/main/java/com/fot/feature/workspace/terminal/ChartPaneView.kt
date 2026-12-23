package com.fot.feature.workspace.terminal

import com.fot.core.common.format.EnumLabels
import com.fot.core.common.format.PriceFormatter
import com.fot.core.common.format.TimeFormatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.foundation.focusable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.charts.ChartViewport
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingHit
import com.fot.core.charts.drawing.DrawingHitTester
import com.fot.core.charts.drawing.DrawingMath
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.layout.LabelBox
import com.fot.core.charts.layout.LabelCandidate
import com.fot.core.charts.layout.LabelKind
import com.fot.core.charts.layout.LabelLayout
import com.fot.core.charts.layout.PriceAxis
import com.fot.core.charts.layout.PriceAxisTicks
import com.fot.core.charts.layout.TimeAxis
import com.fot.core.charts.layout.TimeAxisTicks
import com.fot.core.charts.engine.ChartInteraction
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.htf.HtfBar
import com.fot.core.charts.lod.LodBuildResult
import com.fot.core.charts.overlay.TradeColorRole
import com.fot.core.charts.overlay.TradeGlyph
import com.fot.core.charts.overlay.TradeOverlay
import com.fot.core.charts.overlay.TradeOverlaySpec
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartPlot
import com.fot.core.charts.engine.ChartSeriesTransforms
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.engine.PriceScale
import com.fot.core.charts.template.ChartLayers
import com.fot.core.charts.legend.ChartLegend
import com.fot.core.charts.legend.LayerQuality
import com.fot.core.charts.legend.LayerStroke
import com.fot.core.charts.orderflow.FlowPaneLayout
import com.fot.core.charts.orderflow.FlowPaneSpec
import com.fot.core.charts.orderflow.PaneAxis
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.perf.FotPerfTrace
import com.fot.core.designsystem.theme.FotChartTokens
import com.fot.core.designsystem.theme.FotColors
import com.fot.core.designsystem.theme.currentFotWindowClass
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.indicators.IndicatorPane
import com.fot.core.indicators.IndicatorResult
import com.fot.core.intelligence.AiLayer
import com.fot.core.intelligence.EvidenceMarker
import com.fot.core.intelligence.LevelKind
import com.fot.core.intelligence.LevelMark
import com.fot.core.intelligence.PatternMarker
import com.fot.core.intelligence.ScenarioRegion
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.ChartCurvePoint
import com.fot.core.p23.quant.ChartFootprintCell
import com.fot.core.p23.quant.ChartHeatBand
import com.fot.core.p23.quant.ChartLevelLine
import com.fot.core.p23.quant.ChartTradeMarker
import com.fot.core.p23.quant.InstitutionalChartLayer
import com.fot.core.p23.quant.InstitutionalOverlayStyle
import com.fot.core.strategy.smc.SmcEvidence
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Resolves design-system color tokens (persisted in templates/drawings) to theme colors. */
fun FotColors.colorForToken(token: String): Color = when (token) {
    "canvas" -> canvas
    "surface" -> surface
    "raised" -> raised
    "overlay" -> overlay
    "borderSubtle" -> borderSubtle
    "borderStrong" -> borderStrong
    "textPrimary" -> textPrimary
    "textSecondary" -> textSecondary
    "textMuted" -> textMuted
    "primary" -> primary
    "info" -> info
    "warning" -> warning
    "danger" -> danger
    "unknown" -> unknown
    "bull" -> bull
    "bear" -> bear
    "neutralData" -> neutralData
    "chartGrid" -> chartGrid
    "chartCrosshair" -> chartCrosshair
    else -> textSecondary
}

private data class IndicatorComputation(val config: IndicatorDisplayConfig, val result: IndicatorResult)

private data class PaneLayout(
    val pricePlot: ChartPlot,
    val volumePlot: ChartPlot?,
    val subPlots: List<ChartPlot>,
    val subConfigs: List<IndicatorComputation>,
    val axisWidth: Float,
    val axisHeight: Float,
    /** V5 C02: order-flow panes (delta, CVD) below the price plot, each with its own axis. */
    val flowPlots: List<Pair<String, ChartPlot>> = emptyList(),
)

/**
 * V5 D04/C01: delegates to the shared [PriceFormatter] (NaN/∞ render as the em-dash, never "NaN").
 * With a valid [tickSize] the price is rounded to the tick and shown with the tick's decimals.
 */
private fun formatPrice(price: Double, precision: Int, tickSize: Double? = null): String =
    PriceFormatter.format(price, precision.coerceIn(0, 6), tickSize)

/** Fixed-decimals number text without String.format (C01: no String.format inside DrawScope). */
private fun fixed(value: Double, decimals: Int): String = PriceFormatter.format(value, decimals)

/**
 * V5 C01: chart time is UTC. Terminal instruments carry no session profile yet, so the axis shows
 * "UTC" in its corner instead of guessing a zone (prompt §14).
 */
private val ChartTime = TimeFormatter.Utc

/** Reserved areas of a pane, in pixels: the price-axis gutter, time-axis gutter and the chip band. */
/** V5 D02 (`06 §2`, V5-DEC-04): minimum in-canvas text size in sp; every canvas label uses at least this. */
internal const val CHART_TEXT_SP = 10f

internal data class ChartGutters(val axisWidth: Float, val axisHeight: Float, val topInset: Float, val axisTextPx: Float, val bottomInset: Float = 0f)

/** Per-pane caches for axis ticks: recomputed only when the viewport, size or data change. */
private class AxisCache {
    private var timeKey: List<Any>? = null
    private var time: TimeAxis? = null
    private var priceKey: List<Any?>? = null
    private var price: PriceAxis? = null

    /** [space] places after the last bar get the times that the next bars would have. */
    fun time(candles: List<Candle>, space: Int, barMs: Long, firstIndex: Int, pxPerBar: Float, minLabelPx: Float, tfMinutes: Int): TimeAxis {
        val key = listOf(candles.size, space, firstIndex, candles.firstOrNull()?.openTimeEpochMs ?: 0L, candles.lastOrNull()?.openTimeEpochMs ?: 0L, pxPerBar, minLabelPx, tfMinutes)
        if (key != timeKey || time == null) {
            val next = candles.lastOrNull()?.let { last -> List(space) { last.openTimeEpochMs + (it + 1) * barMs } }.orEmpty()
            time = TimeAxisTicks.generate(candles.map { it.openTimeEpochMs } + next, pxPerBar, ChartTime.zone, minLabelPx, tfMinutes)
            timeKey = key
        }
        return time!!
    }

    fun price(low: Double, high: Double, maxTicks: Int, tickSize: Double?, precision: Int): PriceAxis {
        val key = listOf(low, high, maxTicks, tickSize, precision)
        if (key != priceKey || price == null) {
            price = PriceAxisTicks.generate(low, high, maxTicks, tickSize, precision)
            priceKey = key
        }
        return price!!
    }
}

/**
 * Interactive, renderer-neutral chart pane. The Canvas only draws a [ChartGeometry] built from the
 * controller's viewport; pan/zoom/tap/crosshair mutate the shared [com.fot.core.charts.engine.ChartState]
 * through [TerminalController], and drawings are anchored with UTC time + price through
 * [ChartTimePriceMapper]. A text/table alternative is available via `controller.tableMode`.
 */
@Composable
fun FotChartPane(
    controller: TerminalController,
    paneIndex: Int,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    institutionalLayer: InstitutionalChartLayer? = null,
    reservedTop: Dp = 0.dp,
    reservedBottom: Dp = 0.dp,
    flowPaneFractions: Map<String, Float> = emptyMap(),
) {
    val colors = FotTheme.tokens.legacyColors
    val state = controller.state
    val pane = state.panes.getOrElse(paneIndex) { state.activePane() }
    val allCandles = controller.candlesFor(paneIndex, pane)
    val snapshot = controller.snapshotFor(pane)
    val instrument = controller.instrumentFor(pane)
    val precision = instrument.pricePrecision
    val tickSize = instrument.tickSize.takeIf { it > 0.0 && it.isFinite() }
    val isActive = state.activePaneIndex == paneIndex
    val transformed = remember(pane.chartType, allCandles) { ChartSeriesTransforms.transform(allCandles, pane.chartType) }
    val displayCandles = transformed.candles
    val total = displayCandles.size
    val viewport = controller.viewportFor(paneIndex, pane, total)
    val barMs = controller.barMs(pane)
    // V5 C03: level of detail. Past the exact-bar cap the pane draws min/max/first/last buckets from the
    // dataset's pyramid (highs and lows exact); index-based layers wait for exact bars.
    var plotWidthPx by remember(paneIndex) { mutableFloatStateOf(0f) }
    val lodEligible = viewport.visibleCount > ChartInteraction.MAX_VISIBLE_BARS && pane.chartType != ChartType.HEIKIN_ASHI && pane.chartType != ChartType.RENKO
    val lodPyramid = if (lodEligible) (controller.lodFor(pane, allCandles) as? LodBuildResult.Ok)?.pyramid else null
    val lodWindow = if (lodPyramid != null && plotWidthPx > 0f) {
        val level = lodPyramid.levelFor(viewport.visibleCount, plotWidthPx.toInt())
        if (level > 0) lodPyramid.window(displayCandles, level, viewport.firstVisibleIndex, viewport.visibleCount) else null
    } else {
        null
    }
    val exactBars = lodWindow == null
    val renderCandles = lodWindow?.bars ?: displayCandles
    val renderViewport = lodWindow?.let { ChartViewport(0, it.bars.size, viewport.space / it.step) } ?: viewport
    val renderBarMs = barMs * (lodWindow?.step ?: 1)
    val crosshairIndex = if (exactBars) controller.crosshairForPane(paneIndex) else null
    val objects = controller.drawingObjects(paneIndex)
    // Prices that drawings show after the last bar. The scale has to hold them, because no bar does.
    val lastOpenMs = allCandles.lastOrNull()?.openTimeEpochMs
    val drawingsShown = controller.isLayerVisible(ChartLayers.DRAWINGS)
    val aheadPrices = remember(objects, lastOpenMs, drawingsShown, pane.chartType) {
        if (lastOpenMs == null || !drawingsShown || pane.chartType == ChartType.RENKO) emptyList()
        else objects.filter { !it.hidden }.flatMap { d -> d.anchors.filter { it.timeMs > lastOpenMs }.map { it.price } }
    }
    val selectedDrawingId = state.selectedDrawingId
    val activeTool = state.activeDrawingTool?.let { name -> DrawingTool.entries.firstOrNull { it.name == name } }
    val visual = controller.visual
    // V5 D02: the chart text scale only enlarges; canvas text never goes below CHART_TEXT_SP.
    val textScale = visual.textScale.coerceIn(1f, 1.6f)
    val chartTokens = FotTheme.tokens.chart
    val densityInfo = LocalDensity.current
    val widestPrice = remember(displayCandles, precision, tickSize) {
        formatPrice(displayCandles.maxOfOrNull { it.high } ?: 0.0, precision, tickSize)
    }
    var chipBandPx by remember(paneIndex) { mutableFloatStateOf(0f) }
    // V5 C01: gutters are reserved areas sized from the axis text (06 §2: chart axis ≥ 10sp), not literals.
    val reservedTopPx = with(densityInfo) { reservedTop.toPx() }
    val reservedBottomPx = with(densityInfo) { reservedBottom.toPx() }
    val gutters = remember(densityInfo, textScale, widestPrice, showHeader, chipBandPx, reservedTopPx, reservedBottomPx) {
        val axisPx = CHART_TEXT_SP * densityInfo.density * densityInfo.fontScale * textScale
        val widest = ChartText.width(widestPrice + "0", 0xFFFFFFFF.toInt(), axisPx)
        ChartGutters(
            axisWidth = widest + 12f * densityInfo.density,
            axisHeight = ChartText.lineHeight(axisPx) + 8f * densityInfo.density,
            topInset = if (showHeader) maxOf(chipBandPx, 24f * densityInfo.density) + 2f * densityInfo.density else maxOf(reservedTopPx, 4f * densityInfo.density),
            axisTextPx = axisPx,
            bottomInset = reservedBottomPx,
        )
    }
    val axisCache = remember(paneIndex) { AxisCache() }
    val levelLabels = remember(paneIndex) { ChartLabelBatch() }
    // V5 C02: delta / CVD panes follow their overlay toggles; heights are clamped to the token limits.
    val flowSpecs = remember(institutionalLayer, flowPaneFractions) {
        if (institutionalLayer == null || pane.chartType.name == "RENKO") {
            emptyList()
        } else {
            institutionalLayer.flowPanes().map { id -> FlowPaneSpec(id, FlowPaneLayout.clampFraction(flowPaneFractions[id] ?: FlowPaneLayout.DEFAULT_FRACTION)) }
        }
    }
    val keyboardInput = currentFotWindowClass().width.atLeast(FotWidthClass.MEDIUM)

    val indicatorComputations: List<IndicatorComputation> =
        if (exactBars && pane.chartType.name != "RENKO" && controller.isLayerVisible(ChartLayers.INDICATORS)) {
            pane.indicators.filter { it.visible }.mapNotNull { cfg ->
                controller.indicatorResult(pane, cfg)?.let { IndicatorComputation(cfg, it) }
            }
        } else {
            emptyList()
        }
    val analysis = controller.analysisFor(pane)
    val smc = if (exactBars && controller.isLayerVisible(ChartLayers.SMC_EVIDENCE)) controller.smcEvidenceFor(pane, limit = 8) else emptyList()
    val backtest = controller.backtest
    // V5 C03: strategy trades (backtest and paper) through one overlay spec, the paper position and HTF bars.
    val tradeOverlays = controller.tradeOverlays(pane)
    val paperChart = controller.paperOverlay(pane)
    val selectedTradeId = controller.selectedTradeId
    val selectedTrade = selectedTradeId?.let { id -> tradeOverlays.firstOrNull { it.tradeId == id } }
    val htfBars = if (exactBars && controller.isLayerVisible(ChartLayers.HTF_OVERLAY) && pane.chartType.name != "RENKO") controller.htfBars(pane, allCandles) else emptyList()

    var pendingAnchors by remember(paneIndex) { mutableStateOf(listOf<DrawingAnchor>()) }
    var crosshairY by remember(paneIndex) { mutableStateOf<Float?>(null) }
    LaunchedEffect(state.activeDrawingTool) {
        if (state.activeDrawingTool == null) pendingAnchors = emptyList()
    }

    val lastDisplay = displayCandles.lastOrNull()
    val crosshairCandle = crosshairIndex?.let { displayCandles.getOrNull(it) }
    val crosshairIndicators = crosshairIndex?.let { idx ->
        indicatorComputations.take(3).mapNotNull { comp ->
            val output = comp.result.outputs.firstOrNull()
            val value = output?.values?.getOrNull(idx) ?: return@mapNotNull null
            "${comp.result.name} ${fixed(value, 2)}"
        }
    }.orEmpty()

    val description = buildString {
        append("Interactive chart, ${controller.symbolOf(pane)}, ${pane.timeframeLabel}, ${pane.chartType.label}. ")
        append(if (snapshot.isSynthetic) "Synthetic demo feed, ${snapshot.liveStatusLabel}. " else "${snapshot.feedIdentity.displayName}, ${snapshot.connectionState.label}. ")
        append("Last close ${lastDisplay?.let { formatPrice(it.close, precision, tickSize) } ?: "unavailable"}. ")
        append("${total} bars, showing ${viewport.visibleCount} from index ${viewport.firstVisibleIndex + 1}. ")
        if (crosshairCandle != null) {
            append("Inspector: open ${formatPrice(crosshairCandle.open, precision, tickSize)}, high ${formatPrice(crosshairCandle.high, precision, tickSize)}, low ${formatPrice(crosshairCandle.low, precision, tickSize)}, close ${formatPrice(crosshairCandle.close, precision, tickSize)}. ")
        } else {
            append("Tap the chart to inspect a candle. ")
        }
        append("${objects.count { !it.hidden }} drawings. ")
        if (aheadPrices.isNotEmpty() && viewport.space > 0) append("${viewport.space} places after the last bar show what drawings expect, not observed prices. ")
        selectedTrade?.let { append("Selected trade ${it.tradeId}, ${it.side.name.lowercase()}, ${it.outcome.label}. ") }
        if (htfBars.isNotEmpty()) append("Higher-timeframe overlay ${controller.htfLabel(pane)}, ${htfBars.size} bars, developing bar shows data to the current bar only. ")
        paperChart?.position?.takeIf { controller.isLayerVisible(ChartLayers.ORDERS_POSITIONS) }?.let { append("${it.sizeLabel()} at ${formatPrice(it.entry.price, precision, tickSize)}. ") }
        lodWindow?.let { append("Aggregated view, ${it.step} bars per drawn bar; highs and lows exact. ") }
        if (transformed.isProvisional) append("Provisional transform. ")
        transformed.notes.forEach { append(it) }
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(colors.canvas)
                .border(1.dp, if (isActive) colors.primary.copy(alpha = 0.7f) else colors.borderSubtle, RoundedCornerShape(4.dp)),
        ) {
            if (controller.tableMode) {
                ChartTableAlternative(controller, paneIndex, pane, allCandles, indicatorComputations)
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("terminal_chart_pane_$paneIndex")
                        .semantics { contentDescription = description }
                        .onSizeChanged { plotWidthPx = (it.width - gutters.axisWidth).coerceAtLeast(1f) }
                        .pointerInput(paneIndex, pane.instrumentId, pane.timeframeLabel, total, state.activeDrawingTool, selectedDrawingId, lodWindow?.step, tradeOverlays.size, renderViewport, aheadPrices) {
                            detectTapGestures { tap ->
                                controller.setActivePane(paneIndex)
                                val geometry = buildPaneLayout(
                                    canvasW = size.width.toFloat(),
                                    canvasH = size.height.toFloat(),
                                    displayCandles = renderCandles,
                                    viewport = renderViewport,
                                    subCount = indicatorComputations.count { comp -> comp.result.outputs.any { it.pane == IndicatorPane.SEPARATE_PANE } }.coerceAtMost(3),
                                    showVolume = controller.isLayerVisible(ChartLayers.VOLUME) && pane.showVolume && pane.chartType.name != "RENKO",
                                    padding = 0.05 * controller.priceStretch,
                                    gutters = gutters,
                                    flowSpecs = flowSpecs,
                                    ahead = aheadPrices,
                                )?.second ?: return@detectTapGestures
                                val absIndex = geometry.absoluteIndexAtX(tap.x)
                                val tool = activeTool
                                if (tool != null) {
                                    val anchorTime = absIndex?.let { renderCandles.getOrNull(it)?.openTimeEpochMs }
                                        ?: ChartTimePriceMapper(geometry, renderBarMs).barTimeForX(tap.x)
                                    val anchor = DrawingAnchor(anchorTime, geometry.priceForY(tap.y))
                                    // A second tap on the last corner ends a path.
                                    val ends = tool.maxAnchors > tool.requiredAnchors && pendingAnchors.size >= tool.requiredAnchors && ChartTimePriceMapper(geometry, renderBarMs).let { m ->
                                        val last = pendingAnchors.last()
                                        (Offset(m.xForAnchor(last.timeMs), m.yForPrice(last.price)) - tap).getDistance() <= DrawingHitTester.TOLERANCE_PX * density
                                    }
                                    val next = if (ends) pendingAnchors else pendingAnchors + anchor
                                    if (ends || next.size >= tool.maxAnchors) {
                                        pendingAnchors = emptyList()
                                        val created = controller.addDrawing(paneIndex, tool, next)
                                        if (created == null) pendingAnchors = emptyList()
                                    } else {
                                        pendingAnchors = next
                                    }
                                    return@detectTapGestures
                                }
                                val mapper = ChartTimePriceMapper(geometry, renderBarMs)
                                val hit = DrawingHitTester.hitTest(controller.drawingObjects(paneIndex), mapper, tap.x, tap.y, plot = geometry.plot)
                                when (hit) {
                                    is DrawingHit.Handle -> controller.selectDrawing(paneIndex, hit.objectId)
                                    is DrawingHit.Body -> controller.selectDrawing(paneIndex, hit.objectId)
                                    null -> controller.selectDrawing(paneIndex, null)
                                }
                                // V5 C03: a tap inside a trade bracket selects that trade (the trade list highlights it).
                                if (hit == null && tradeOverlays.isNotEmpty() && controller.isLayerVisible(ChartLayers.STRATEGY_SIGNALS)) {
                                    val tapTime = absIndex?.let { renderCandles.getOrNull(it)?.openTimeEpochMs } ?: mapper.timeForX(tap.x)
                                    controller.selectTradeAt(pane, tapTime)
                                }
                                if (absIndex != null && exactBars) {
                                    controller.setCrosshair(paneIndex, absIndex)
                                    crosshairY = tap.y
                                }
                            }
                        }
                        .pointerInput(paneIndex, pane.instrumentId, pane.timeframeLabel, total, state.activeDrawingTool) {
                            // The part of a slow move that is less than one bar counts together with the next part.
                            var moved = 0f
                            var scaled = 1f
                            detectTransformGestures { _, pan, zoom, _ ->
                                if (activeTool != null) return@detectTransformGestures
                                val places = controller.viewportFor(paneIndex, pane, total).places.coerceAtLeast(1)
                                val barWidth = (size.width.toFloat() - gutters.axisWidth).coerceAtLeast(60f) / places
                                moved += pan.x
                                val bars = (moved / barWidth).toInt()
                                if (bars != 0) controller.panViewport(paneIndex, pane, total, -bars)
                                moved -= bars * barWidth
                                scaled *= zoom
                                if (abs(scaled - 1f) * places >= 1f) {
                                    controller.zoomViewport(paneIndex, pane, total, 1.0 / scaled)
                                    scaled = 1f
                                }
                                controller.setCrosshair(paneIndex, null)
                                crosshairY = null
                            }
                        }
                        .then(
                            if (keyboardInput) {
                                Modifier
                                    .pointerInput(paneIndex, pane.instrumentId, pane.timeframeLabel, total) {
                                        // V5 C01: mouse wheel / trackpad scroll zooms (down = more bars).
                                        awaitPointerEventScope {
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                if (event.type != PointerEventType.Scroll) continue
                                                val dy = event.changes.sumOf { it.scrollDelta.y.toDouble() }
                                                if (dy != 0.0) {
                                                    controller.zoomViewport(paneIndex, pane, total, if (dy > 0) WHEEL_ZOOM else 1.0 / WHEEL_ZOOM)
                                                    event.changes.forEach { it.consume() }
                                                }
                                            }
                                        }
                                    }
                                    .onKeyEvent { ev ->
                                        if (ev.type != KeyEventType.KeyDown) return@onKeyEvent false
                                        handleChartKey(ev.key, controller, paneIndex, pane, total, viewport.visibleCount)
                                    }
                                    .focusable()
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    if (size.width <= 0f || size.height <= 0f) return@Canvas
                    FotPerfTrace.trace("FotChartDraw") {
                    val subCount = indicatorComputations.count { comp -> comp.result.outputs.any { it.pane == IndicatorPane.SEPARATE_PANE } }.coerceAtMost(3)
                    val built = buildPaneLayout(
                        canvasW = size.width,
                        canvasH = size.height,
                        displayCandles = renderCandles,
                        viewport = renderViewport,
                        subCount = subCount,
                        showVolume = controller.isLayerVisible(ChartLayers.VOLUME) && pane.showVolume && pane.chartType.name != "RENKO",
                        padding = 0.05 * controller.priceStretch,
                        gutters = gutters,
                        flowSpecs = flowSpecs,
                        ahead = aheadPrices,
                    )
                    drawRect(colors.colorForToken(visual.backgroundColorToken))
                    if (built == null) {
                        drawLabel("Awaiting data", 16f, 30f, colors.textMuted, 12f * density * textScale)
                        return@trace
                    }
                    val layout = built.first
                    val geometry = built.second
                    val plot = geometry.plot
                    val mapper = ChartTimePriceMapper(geometry, renderBarMs)
                    val visibleIndices = geometry.firstIndex until (geometry.firstIndex + geometry.candles.size)

                    // Session shading (UTC hours)
                    if (controller.isLayerVisible(ChartLayers.SESSIONS) && pane.chartType.name != "RENKO") {
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            geometry.candles.forEachIndexed { rel, candle ->
                                val hour = ((candle.openTimeEpochMs / 3_600_000L) % 24L + 24L) % 24L
                                val sessionColor = when (hour) {
                                    in 0L..7L -> colors.sessionAsia
                                    in 12L..20L -> colors.sessionNewYork
                                    in 7L..15L -> colors.sessionLondon
                                    else -> null
                                }
                                if (sessionColor != null) {
                                    val x0 = plot.left + rel * geometry.barWidth
                                    drawRect(sessionColor.copy(alpha = 0.10f), Offset(x0, plot.top), Size(geometry.barWidth, plot.height))
                                }
                            }
                        }
                    }

                    // Grid (V5 C01: price ticks are multiples of the instrument tick; time ticks follow a fixed
                    // calendar ladder over bar open times, so weekend gaps never produce day-index labels).
                    val axisPx = gutters.axisTextPx
                    val priceAxis = axisCache.price(
                        geometry.priceLow, geometry.priceHigh,
                        (plot.height / (axisPx * 2.6f)).toInt().coerceIn(2, 10), tickSize, precision,
                    )
                    val timeMinLabelPx = ChartText.width("Wed 00:00", 0xFFFFFFFF.toInt(), axisPx) + 10f * density
                    val timeAxis = axisCache.time(geometry.candles, if (pane.chartType == ChartType.RENKO) 0 else renderViewport.space, renderBarMs, geometry.firstIndex, geometry.barWidth, timeMinLabelPx, pane.timeframe().minutes)
                    if (visual.showGrid && controller.isLayerVisible(ChartLayers.GRID)) {
                        val gridColor = colors.chartGrid.copy(alpha = 0.6f)
                        priceAxis.ticks.forEach { tick ->
                            val y = geometry.yForPrice(tick.price)
                            if (y in plot.top..plot.bottom) drawLine(gridColor, Offset(plot.left, y), Offset(plot.right, y), strokeWidth = 1f)
                        }
                        timeAxis.ticks.forEach { tick ->
                            val x = geometry.xForVisible(tick.index)
                            drawLine(gridColor.copy(alpha = if (tick.major) 0.6f else 0.35f), Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = 1f)
                        }
                    }

                    // Nothing was observed in these places. Only drawings reach into them.
                    if (aheadPrices.isNotEmpty() && renderViewport.space > 0) {
                        val x = geometry.xForRelative(geometry.candles.size - 0.5f).coerceIn(plot.left, plot.right)
                        drawRect(colors.raised.copy(alpha = 0.45f), Offset(x, plot.top), Size(plot.right - x, plot.height))
                        drawLine(colors.textMuted.copy(alpha = 0.7f), Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = 1f * density, pathEffect = dotted())
                    }

                    // Volume histogram
                    val volumePlot = layout.volumePlot
                    if (volumePlot != null) {
                        val maxVol = geometry.candles.maxOfOrNull { it.volume }?.takeIf { it > 0.0 } ?: 1.0
                        drawRect(colors.raised.copy(alpha = 0.35f), Offset(volumePlot.left, volumePlot.top), Size(volumePlot.width, volumePlot.height))
                        clipRect(volumePlot.left, volumePlot.top, volumePlot.right, volumePlot.bottom) {
                            geometry.candles.forEachIndexed { rel, candle ->
                                val isUp = candle.close >= candle.open
                                val h = ((candle.volume / maxVol) * volumePlot.height).toFloat().coerceAtLeast(0.5f)
                                val x = volumePlot.left + rel * geometry.barWidth + geometry.barWidth * 0.2f
                                drawRect(
                                    (if (isUp) colors.bull else colors.bear).copy(alpha = 0.55f),
                                    Offset(x, volumePlot.bottom - h),
                                    Size(geometry.barWidth * 0.6f, h),
                                )
                            }
                        }
                        drawLabel("VOL · ${controller.volumeSemanticsLabel(pane).take(34)}", volumePlot.left + 4f, volumePlot.top + 10f * density, colors.textMuted, CHART_TEXT_SP * density * textScale)
                    }

                    // Price series
                    if (controller.isLayerVisible(ChartLayers.CANDLES)) {
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            drawPriceSeries(geometry, pane.chartType.name, colors, visual.bullColorToken, visual.bearColorToken, visual.backgroundColorToken, visual.showPriceLine)
                        }
                    }

                    // Indicator overlays (price pane)
                    if (indicatorComputations.isNotEmpty()) {
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            indicatorComputations.forEach { comp ->
                                val meta = if (comp.config.formula == null) controller.indicatorMetadata(comp.config.indicatorId) else null
                                comp.result.outputs.forEachIndexed { outIdx, output ->
                                    val isOverlay = output.pane == IndicatorPane.OVERLAY && (meta?.pane == IndicatorPane.OVERLAY || comp.result.outputs.any { it.pane == IndicatorPane.OVERLAY })
                                    if (!isOverlay) return@forEachIndexed
                                    val color = if (outIdx == 0) colors.colorForToken(comp.config.colorToken) else paletteColor(colors, outIdx)
                                    drawSeriesLine(geometry, output.values, color, comp.config.lineWidth * density, dashed = false)
                                }
                                comp.result.profile?.let { profile ->
                                    if (profile.bins.isNotEmpty() && profile.totalVolume > 0.0) {
                                        val maxBin = profile.bins.maxOf { it.volume }.coerceAtLeast(1e-9)
                                        val histWidth = plot.width * 0.16f
                                        val left = plot.right - histWidth
                                        profile.bins.forEach { bin ->
                                            val yTop = geometry.yForPrice(bin.priceHigh)
                                            val yBottom = geometry.yForPrice(bin.priceLow)
                                            val w = ((bin.volume / maxBin) * histWidth).toFloat()
                                            drawRect(
                                                colors.primary.copy(alpha = 0.22f),
                                                Offset(plot.right - w, yTop),
                                                Size(w, (yBottom - yTop).coerceAtLeast(1f)),
                                            )
                                        }
                                        listOfNotNull(profile.pointOfControl?.let { it to colors.warning }, profile.valueAreaHigh?.let { it to colors.info }, profile.valueAreaLow?.let { it to colors.info })
                                            .forEach { (level, color) ->
                                                val y = geometry.yForPrice(level)
                                                drawLine(color.copy(alpha = 0.85f), Offset(left, y), Offset(plot.right, y), strokeWidth = 1f, pathEffect = dashed())
                                            }
                                    }
                                }
                            }
                        }
                    }

                    // AI overlays (chart-native, validated)
                    if (exactBars && pane.chartType.name != "RENKO") {
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            analysis.overlays.forEach { annotation ->
                                if (!controller.aiLayerVisible(annotation.layer)) return@forEach
                                when (annotation) {
                                    is ScenarioRegion -> {
                                        val zone = annotation.priceZone
                                        val yTop = geometry.yForPrice(zone.upper)
                                        val yBottom = geometry.yForPrice(zone.lower)
                                        val x0 = xForIndexClamped(geometry, annotation.fromIndex)
                                        val x1 = xForIndexClamped(geometry, annotation.toIndex)
                                        val scenarioColor = when (annotation.scenarioKind.name) {
                                            "BULLISH" -> colors.bull
                                            "BEARISH" -> colors.bear
                                            else -> colors.neutralData
                                        }
                                        if (x1 >= plot.left && x0 <= plot.right && geometry.showsPrices(zone.lower, zone.upper)) {
                                            val left = x0.coerceIn(plot.left, plot.right)
                                            val right = x1.coerceIn(left, plot.right)
                                            drawRect(scenarioColor.copy(alpha = 0.10f), Offset(left, min(yTop, yBottom)), Size((right - left).coerceAtLeast(4f), abs(yBottom - yTop).coerceAtLeast(2f)))
                                            drawRect(scenarioColor.copy(alpha = 0.55f), Offset(left, min(yTop, yBottom)), Size((right - left).coerceAtLeast(4f), abs(yBottom - yTop).coerceAtLeast(2f)), style = Stroke(1f, pathEffect = dashed()))
                                            levelLabels.add("${annotation.scenarioKind.label.take(22)} · ${annotation.confidenceLabel.take(18)}", left + 4f, min(yTop, yBottom) + 12f * density, scenarioColor.toArgb(), CHART_TEXT_SP * density * textScale, LabelKind.OTHER)
                                        }
                                    }
                                    is LevelMark -> {
                                        val y = geometry.yForPrice(annotation.price)
                                        if (y !in plot.top..plot.bottom) return@forEach
                                        val color = when (annotation.levelKind) {
                                            LevelKind.ENTRY -> colors.info
                                            LevelKind.STOP_LOSS -> colors.danger
                                            LevelKind.TAKE_PROFIT -> colors.bull
                                            LevelKind.INVALIDATION -> colors.warning
                                            LevelKind.SUPPORT -> colors.bull.copy(alpha = 0.8f)
                                            LevelKind.RESISTANCE -> colors.bear.copy(alpha = 0.8f)
                                            LevelKind.LIQUIDITY_TARGET -> colors.unknown
                                        }
                                        val x0 = xForIndexClamped(geometry, annotation.fromIndex).coerceIn(plot.left, plot.right)
                                        val x1 = xForIndexClamped(geometry, annotation.toIndex).coerceIn(x0, plot.right)
                                        if (x1 <= x0) return@forEach
                                        drawLine(color, Offset(x0, y), Offset(x1, y), strokeWidth = 1.4f, pathEffect = dashed())
                                        val text = "${EnumLabels.label(annotation.levelKind)} ${formatPrice(annotation.price, precision, tickSize)}"
                                        val textPx = CHART_TEXT_SP * density * textScale
                                        val kind = when (annotation.levelKind) {
                                            LevelKind.ENTRY, LevelKind.STOP_LOSS, LevelKind.TAKE_PROFIT, LevelKind.INVALIDATION -> LabelKind.POSITION_RISK
                                            LevelKind.SUPPORT, LevelKind.RESISTANCE -> LabelKind.STRUCTURE
                                            LevelKind.LIQUIDITY_TARGET -> LabelKind.OTHER
                                        }
                                        levelLabels.add(text, x1 - ChartText.width(text, color.toArgb(), textPx) - 2f * density, y - 3f * density, color.toArgb(), textPx, kind, canShiftY = true)
                                    }
                                    is EvidenceMarker -> {
                                        val x = geometry.xForAbsoluteIndex(annotation.candleIndex) ?: return@forEach
                                        val y = geometry.yForPrice(annotation.price)
                                        drawCircle(colors.info.copy(alpha = 0.85f), radius = 3.2f * density, center = Offset(x, y))
                                    }
                                    is PatternMarker -> {
                                        val yTop = geometry.yForPrice(annotation.priceZone.upper)
                                        val yBottom = geometry.yForPrice(annotation.priceZone.lower)
                                        val x0 = xForIndexClamped(geometry, annotation.fromIndex).coerceIn(plot.left, plot.right)
                                        val x1 = xForIndexClamped(geometry, annotation.toIndex).coerceIn(x0, plot.right)
                                        val color = if (annotation.direction == Direction.LONG) colors.bull else colors.bear
                                        if (x1 - x0 >= 2f && geometry.showsPrices(annotation.priceZone.lower, annotation.priceZone.upper)) {
                                            drawRect(color.copy(alpha = 0.08f), Offset(x0, min(yTop, yBottom)), Size(x1 - x0, abs(yBottom - yTop).coerceAtLeast(2f)))
                                            drawRect(color.copy(alpha = 0.6f), Offset(x0, min(yTop, yBottom)), Size(x1 - x0, abs(yBottom - yTop).coerceAtLeast(2f)), style = Stroke(1f, pathEffect = dashed()))
                                            levelLabels.add("${EnumLabels.label(annotation.patternKind)}${if (annotation.confirmed) "" else " (provisional)"}", x0 + 3f, min(yTop, yBottom) + 11f * density, color.copy(alpha = 0.9f).toArgb(), CHART_TEXT_SP * density * textScale, LabelKind.STRUCTURE)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // SMC evidence layer
                    if (smc.isNotEmpty() && pane.chartType.name != "RENKO") {
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            smc.take(7).forEach { ev ->
                                val color = if (ev.direction == Direction.LONG) colors.bull else colors.bear
                                val yTop = geometry.yForPrice(ev.zone.high)
                                val yBottom = geometry.yForPrice(ev.zone.low)
                                val x0 = xForIndexClamped(geometry, ev.fromIndex).coerceIn(plot.left, plot.right)
                                val x1 = xForIndexClamped(geometry, ev.toIndex).coerceIn(x0, plot.right)
                                if (x1 - x0 >= 1f && geometry.showsPrices(ev.zone.low, ev.zone.high)) {
                                    drawRect(color.copy(alpha = 0.07f), Offset(x0, min(yTop, yBottom)), Size(x1 - x0, abs(yBottom - yTop).coerceAtLeast(2f)))
                                    drawRect(color.copy(alpha = 0.55f), Offset(x0, min(yTop, yBottom)), Size(x1 - x0, abs(yBottom - yTop).coerceAtLeast(2f)), style = Stroke(1f, pathEffect = dashed()))
                                    levelLabels.add(EnumLabels.label(ev.kind), x0 + 2f, (min(yTop, yBottom) - 3f).coerceAtLeast(plot.top + 10f), color.copy(alpha = 0.9f).toArgb(), CHART_TEXT_SP * density * textScale, LabelKind.STRUCTURE)
                                }
                            }
                        }
                    }

                    // P2.3.1 institutional overlays (same chart canvas/geometry; never a second chart engine).
                    if (exactBars && institutionalLayer != null && pane.chartType.name != "RENKO") {
                        drawInstitutionalChartLayer(geometry, plot, institutionalLayer, colors, chartTokens, levelLabels, density, textScale, precision, tickSize)
                        drawFlowPanes(geometry, layout.flowPlots, institutionalLayer, colors, chartTokens, density, textScale)
                    }

                    // V5 C03: higher-timeframe candles from the same dataset (developing bar dashed, data to the current bar only).
                    if (htfBars.isNotEmpty()) {
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            drawHtfOverlay(geometry, htfBars, colors)
                        }
                    }

                    // V5 C03: strategy trades through the shared overlay spec; backtest, replay and paper look the same.
                    if (tradeOverlays.isNotEmpty() && controller.isLayerVisible(ChartLayers.STRATEGY_SIGNALS) && pane.chartType.name != "RENKO") {
                        val drawn = tradeOverlays.takeLast(MAX_DRAWN_TRADES).let { list -> if (selectedTrade != null && selectedTrade !in list) list + selectedTrade else list }
                        val lastTime = allCandles.lastOrNull()?.openTimeEpochMs ?: 0L
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            drawn.forEach { trade -> drawTradeOverlay(mapper, plot, trade, selected = trade.tradeId == selectedTradeId, lastTimeMs = lastTime, colors = colors) }
                        }
                    }

                    // The bars before this line trained and checked the rule; the trades after it are the test.
                    controller.researchRunOn(pane)?.let { view ->
                        val x = mapper.xForTime(view.window.fromMs) - geometry.barWidth / 2f
                        if (pane.chartType.name != "RENKO" && x in plot.left..plot.right && allCandles.isNotEmpty() && allCandles.last().openTimeEpochMs >= view.window.fromMs) {
                            drawLine(colors.info, Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = 1.2f * density, pathEffect = dashed())
                            drawLabel("Test window ${view.window.number}", x + 4f * density, plot.top + 14f * density, colors.info, CHART_TEXT_SP * density * textScale)
                        }
                    }

                    // V5 C03: open paper position. Entry, stop and target come from the paper engine and the Risk
                    // Engine decision that admitted it; unrealized R uses the engine's planned risk per unit.
                    val position = paperChart?.position
                    if (position != null && controller.isLayerVisible(ChartLayers.ORDERS_POSITIONS) && pane.chartType.name != "RENKO") {
                        val last = allCandles.lastOrNull()?.close
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            val labelPx = CHART_TEXT_SP * density * textScale
                            val entryY = geometry.yForPrice(position.entry.price)
                            if (entryY in plot.top..plot.bottom) {
                                drawLine(colors.info, Offset(plot.left, entryY), Offset(plot.right, entryY), strokeWidth = 1.2f * density)
                                val r = last?.let { position.unrealizedR(it) }
                                val rText = r?.let { " · ${if (it >= 0) "+" else ""}${fixed(it, 2)}R" } ?: " · R unavailable"
                                levelLabels.add("${position.sizeLabel()} ${formatPrice(position.entry.price, precision, tickSize)}$rText", plot.left + 2f * density, entryY - 3f * density, colors.info.toArgb(), labelPx, LabelKind.POSITION_RISK, priority = 1, canShiftY = true)
                            }
                            position.stop?.let { level ->
                                val y = geometry.yForPrice(level)
                                if (y in plot.top..plot.bottom) {
                                    drawLine(colors.danger, Offset(plot.left, y), Offset(plot.right, y), strokeWidth = 1.2f * density, pathEffect = dashed())
                                    levelLabels.add("Paper stop ${formatPrice(level, precision, tickSize)}", plot.left + 2f * density, y - 3f * density, colors.danger.toArgb(), labelPx, LabelKind.POSITION_RISK, priority = 1, canShiftY = true)
                                }
                            }
                            position.target?.let { level ->
                                val y = geometry.yForPrice(level)
                                if (y in plot.top..plot.bottom) {
                                    drawLine(colors.bull, Offset(plot.left, y), Offset(plot.right, y), strokeWidth = 1.2f * density, pathEffect = dashed())
                                    levelLabels.add("Paper target ${formatPrice(level, precision, tickSize)}", plot.left + 2f * density, y - 3f * density, colors.bull.toArgb(), labelPx, LabelKind.POSITION_RISK, canShiftY = true)
                                }
                            }
                        }
                    }

                    // Risk overlays (selected scenario levels)
                    if (controller.isLayerVisible(ChartLayers.RISK_OVERLAYS) && pane.chartType.name != "RENKO") {
                        val scenario = analysis.selectedScenarioKind?.let { analysis.scenario(it) }
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            scenario?.stopLoss?.let { level ->
                                val y = geometry.yForPrice(level)
                                if (y in plot.top..plot.bottom) {
                                    drawLine(colors.danger.copy(alpha = 0.85f), Offset(plot.left + plot.width * 0.6f, y), Offset(plot.right, y), strokeWidth = 1.4f, pathEffect = dashed())
                                    levelLabels.add("Risk stop ${formatPrice(level, precision, tickSize)}", plot.left + plot.width * 0.6f + 2f * density, y - 3f * density, colors.danger.toArgb(), CHART_TEXT_SP * density * textScale, LabelKind.POSITION_RISK, priority = 1, canShiftY = true)
                                }
                            }
                            scenario?.takeProfitZones?.forEach { zone ->
                                val y = geometry.yForPrice(zone.lower)
                                if (y in plot.top..plot.bottom) {
                                    drawLine(colors.bull.copy(alpha = 0.85f), Offset(plot.left + plot.width * 0.6f, y), Offset(plot.right, y), strokeWidth = 1.4f, pathEffect = dashed())
                                    levelLabels.add("Target ${formatPrice(zone.lower, precision, tickSize)}", plot.left + plot.width * 0.6f + 2f * density, y - 3f * density, colors.bull.toArgb(), CHART_TEXT_SP * density * textScale, LabelKind.POSITION_RISK, canShiftY = true)
                                }
                            }
                        }
                    }

                    // Drawings
                    if (controller.isLayerVisible(ChartLayers.DRAWINGS)) {
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            objects.forEach { obj ->
                                drawDrawingObject(geometry, mapper, obj, colors, textScale, selected = obj.id == selectedDrawingId, precision = precision, tickSize = tickSize)
                            }
                            pendingAnchors.forEach { anchor ->
                                val x = mapper.xForAnchor(anchor.timeMs)
                                val y = mapper.yForPrice(anchor.price)
                                drawCircle(colors.primary, radius = 4f * density, center = Offset(x, y))
                                drawLine(colors.primary, Offset(x, y), Offset(x, plot.bottom), strokeWidth = 1f, pathEffect = dashed())
                            }
                        }
                    }

                    // In-plot level labels, placed by priority (C01 LabelLayout): never overprinted.
                    levelLabels.drawAll(drawContext.canvas.nativeCanvas, LabelBox(plot.left, plot.top, plot.right, plot.bottom))

                    // Crosshair lines (its price and time tags are drawn with the axes below).
                    val crossX = crosshairIndex?.let { geometry.xForAbsoluteIndex(it) }
                    if (crossX != null) {
                        val crossColor = colors.chartCrosshair
                        drawLine(crossColor, Offset(crossX, plot.top), Offset(crossX, plot.bottom), strokeWidth = 1f, pathEffect = dashed())
                        val cy = crosshairY
                        if (cy != null && cy in plot.top..plot.bottom) {
                            drawLine(crossColor.copy(alpha = 0.7f), Offset(plot.left, cy), Offset(plot.right, cy), strokeWidth = 1f, pathEffect = dashed())
                        }
                    }

                    // Axes in their reserved gutters.
                    if (visual.showAxes) {
                        drawPriceGutter(
                            geometry = geometry, priceAxis = priceAxis, axisPx = axisPx, colors = colors,
                            lastCandle = geometry.candles.lastOrNull().takeIf { controller.isLayerVisible(ChartLayers.CANDLES) },
                            crosshairPrice = crosshairY?.takeIf { crossX != null && it in plot.top..plot.bottom }?.let { geometry.priceForY(it) },
                            format = { formatPrice(it, precision, tickSize) },
                        )
                        drawTimeGutter(
                            geometry = geometry, timeAxis = timeAxis, gutters = gutters, colors = colors,
                            crosshair = crosshairIndex?.let { idx -> geometry.candleAt(idx)?.let { c -> crossX?.let { x -> x to ChartTime.crosshair(c.openTimeEpochMs, pane.timeframe().minutes) } } },
                        )
                    }

                    // Sub panes for separate-pane indicators
                    if (layout.subPlots.isNotEmpty()) {
                        val separate = indicatorComputations.filter { comp -> comp.result.outputs.any { it.pane == IndicatorPane.SEPARATE_PANE } }.take(3)
                        separate.forEachIndexed { idx, comp ->
                            val subPlot = layout.subPlots.getOrNull(idx) ?: return@forEachIndexed
                            drawRect(colors.raised.copy(alpha = 0.35f), Offset(subPlot.left, subPlot.top), Size(subPlot.width, subPlot.height))
                            drawRect(colors.borderSubtle, Offset(subPlot.left, subPlot.top), Size(subPlot.width, subPlot.height), style = Stroke(1f))
                            val outputs = comp.result.outputs.filter { it.pane == IndicatorPane.SEPARATE_PANE }.ifEmpty { comp.result.outputs }
                            outputs.forEachIndexed { outIdx, output ->
                                val segment = visibleIndices.mapNotNull { absolute ->
                                    output.values.getOrNull(absolute)?.let { value -> absolute to value }
                                }
                                if (segment.isEmpty()) return@forEachIndexed
                                var lo = segment.minOf { it.second }
                                var hi = segment.maxOf { it.second }
                                if (hi <= lo) { hi += 1.0; lo -= 1.0 }
                                val pad = (hi - lo) * 0.12
                                lo -= pad; hi += pad
                                val color = if (outIdx == 0) colors.colorForToken(comp.config.colorToken) else paletteColor(colors, outIdx)
                                val path = Path()
                                var started = false
                                clipRect(subPlot.left, subPlot.top, subPlot.right, subPlot.bottom) {
                                    output.values.forEachIndexed { absolute, value ->
                                        if (absolute !in visibleIndices || value == null) {
                                            started = false
                                            return@forEachIndexed
                                        }
                                        val x = subPlot.left + ((absolute - geometry.firstIndex) + 0.5f) * geometry.barWidth
                                        val y = subPlot.bottom - ((value - lo) / (hi - lo)).toFloat() * subPlot.height
                                        if (!started) { path.moveTo(x, y); started = true } else { path.lineTo(x, y) }
                                    }
                                    if (subPlot.top <= 0f && subPlot.bottom >= 0f) {
                                        // no-op; zero line drawn when 0 is inside the normalized band
                                    }
                                    val zeroY = (subPlot.bottom - ((0.0 - lo) / (hi - lo)).toFloat() * subPlot.height)
                                    if (zeroY in subPlot.top..subPlot.bottom) {
                                        drawLine(colors.textMuted.copy(alpha = 0.4f), Offset(subPlot.left, zeroY), Offset(subPlot.right, zeroY), strokeWidth = 1f)
                                    }
                                    drawPath(path, color, style = Stroke(width = comp.config.lineWidth * density, cap = StrokeCap.Round))
                                }
                                val lastValue = segment.last().second
                                drawLabel(
                                    "${comp.result.name} ${output.label.take(12)} ${fixed(lastValue, 2)}",
                                    subPlot.left + 4f * density,
                                    subPlot.top + 11f * density,
                                    color,
                                    CHART_TEXT_SP * density * textScale,
                                )
                            }
                        }
                    }

                    // Transformed-series notes
                    if (transformed.notes.isNotEmpty()) {
                        drawLabel(
                            if (transformed.isProvisional) "PROVISIONAL TRANSFORM · ${transformed.notes.first().take(58)}" else transformed.notes.first().take(64),
                            plot.left + 4f,
                            plot.top + 2f,
                            colors.warning,
                            CHART_TEXT_SP * density * textScale,
                        )
                    }
                    // V5 C03: say when bars are aggregated, or when the LOD build failed and zoom fell back to the cap.
                    val lodText = lodWindow?.let { "AGGREGATED ×${it.step} · highs and lows exact · zoom in for exact bars" } ?: controller.lodNotice
                    if (lodText != null) {
                        drawLabel(lodText.take(96), plot.left + 4f, plot.bottom - CHART_TEXT_SP * density * textScale - 4f, colors.info, CHART_TEXT_SP * density * textScale)
                    }
                    }
                }
            }

            if (showHeader && !controller.tableMode) {
                // V5 C01: chips live in one band above the plot; the plot starts below it (no chip over an axis).
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(start = 6.dp, top = 4.dp, end = 6.dp)
                        .onSizeChanged { chipBandPx = it.height + 4f * densityInfo.density }
                        .testTag("terminal_chip_band_$paneIndex"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .background(colors.surface.copy(alpha = 0.78f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${controller.symbolOf(pane)} · ${pane.timeframeLabel} · ${pane.chartType.label}",
                            color = colors.textPrimary,
                            style = FotTheme.tokens.type.caption,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.testTag("terminal_pane_header_$paneIndex"),
                        )
                        if (paneIndex == state.activePaneIndex) {
                            Text("  ACTIVE", color = colors.primary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.weight(0.001f))
                    // Provenance chip: never collapsed or hidden (C01 §10).
                    Row(
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .background(colors.canvas.copy(alpha = 0.72f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp)
                            .testTag("terminal_provenance_chip_$paneIndex"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FotBadge(
                            text = controller.feedBadge(pane),
                            tone = if (snapshot.isSynthetic) FotTone.WARNING else FotTone.NEUTRAL,
                        )
                    }
                }
            }

            if (crosshairCandle != null && !controller.tableMode) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 6.dp, bottom = with(densityInfo) { (gutters.axisHeight + gutters.bottomInset).toDp() } + 4.dp)
                        .background(colors.surface.copy(alpha = 0.86f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("terminal_inspector_$paneIndex"),
                ) {
                    val idxLabel = "Bar ${crosshairIndex + 1}/${displayCandles.size}"
                    Text(
                        "$idxLabel  O ${formatPrice(crosshairCandle.open, precision, tickSize)}  H ${formatPrice(crosshairCandle.high, precision, tickSize)}  L ${formatPrice(crosshairCandle.low, precision, tickSize)}  C ${formatPrice(crosshairCandle.close, precision, tickSize)}",
                        color = colors.textPrimary,
                        style = FotTheme.tokens.type.caption,
                    )
                    if (crosshairIndicators.isNotEmpty()) {
                        Text(
                            crosshairIndicators.joinToString("  ·  ") + "  ·  Bid/Ask: not provided by this feed",
                            color = colors.textSecondary,
                            style = FotTheme.tokens.type.caption,
                        )
                    }
                }
            }
        }
    }
}

private fun buildPaneLayout(
    canvasW: Float,
    canvasH: Float,
    displayCandles: List<Candle>,
    viewport: ChartViewport,
    subCount: Int,
    showVolume: Boolean,
    padding: Double,
    gutters: ChartGutters,
    flowSpecs: List<FlowPaneSpec> = emptyList(),
    ahead: List<Double> = emptyList(),
): Pair<PaneLayout, ChartGeometry>? {
    val axisWidth = gutters.axisWidth
    val axisHeight = gutters.axisHeight
    val right = (canvasW - axisWidth).coerceAtLeast(80f)
    val bottom = (canvasH - axisHeight - gutters.bottomInset).coerceAtLeast(80f)
    val subHeight = if (subCount > 0) ((canvasH * 0.20f).coerceAtLeast(44f).coerceAtMost(canvasH * 0.26f)) else 0f
    val volumeHeight = if (showVolume) (canvasH * 0.11f).coerceAtLeast(26f).coerceAtMost(56f) else 0f
    val stackBottom = (bottom - subCount * subHeight - volumeHeight - 2f).coerceAtLeast(48f)
    val split = FlowPaneLayout.split(2f, right, gutters.topInset, stackBottom, canvasH, flowSpecs)
    val flowPlots = flowSpecs.map { it.id }.zip(split.second)
    // Volume and indicator panes stay below the flow panes, at their original positions.
    val priceBottom = stackBottom
    val pricePlot = ChartPlot(left = 2f, top = gutters.topInset, right = right, bottom = split.first.coerceAtLeast(gutters.topInset + 24f))
    val geometry = ChartGeometry.build(displayCandles, viewport, pricePlot, PriceScale.LINEAR, paddingFraction = padding, ahead = ahead) ?: return null
    val volumePlot = if (showVolume) ChartPlot(2f, priceBottom + 2f, right, priceBottom + 2f + volumeHeight) else null
    val subStart = priceBottom + volumeHeight + 4f
    val subPlots = (0 until subCount).map { i ->
        val top = subStart + i * subHeight
        ChartPlot(2f, top, right, top + subHeight - 4f)
    }
    val layout = PaneLayout(
        pricePlot = pricePlot,
        volumePlot = volumePlot,
        subPlots = subPlots,
        subConfigs = emptyList(),
        axisWidth = axisWidth,
        axisHeight = axisHeight,
        flowPlots = flowPlots,
    )
    return layout to geometry
}

private fun dashed(): PathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)

/** V5 C02: INFERRED layers draw dotted (06 §1.3). */
private fun dotted(): PathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 4f), 0f)

private fun paletteColor(colors: FotColors, index: Int): Color = when (index % 5) {
    0 -> colors.primary
    1 -> colors.info
    2 -> colors.warning
    3 -> colors.bull
    4 -> colors.bear
    else -> colors.textSecondary
}

/** Direct text (sub-pane titles, footprint cells, notes): cached Paint, clamped to the canvas. */
private fun DrawScope.drawLabel(text: String, x: Float, y: Float, color: Color, textPx: Float) {
    if (size.width <= 4f || size.height <= 10f || text.isEmpty()) return
    val argb = color.toArgb()
    val textWidth = ChartText.width(text, argb, textPx)
    val clampedX = x.coerceIn(2f, (size.width - textWidth - 2f).coerceAtLeast(2f))
    val maxY = (size.height - 2f).coerceAtLeast(8f)
    ChartText.draw(drawContext.canvas.nativeCanvas, text, clampedX, y.coerceIn(8f, maxY), argb, textPx)
}

/** Wheel / trackpad zoom factor per scroll notch (C01 desktop input). */
internal const val WHEEL_ZOOM = 1.15

/**
 * V5 C01 keyboard map for Medium+ windows: ←/→ pan a tenth of the visible bars, +/= zoom in,
 * − zoom out, Home/End jump to the first/last bar. Returns true when the key was handled.
 */
internal fun handleChartKey(
    key: Key,
    controller: TerminalController,
    paneIndex: Int,
    pane: com.fot.core.charts.engine.ChartPaneState,
    total: Int,
    visibleCount: Int,
): Boolean {
    val step = max(1, visibleCount / 10)
    when (key) {
        Key.DirectionLeft -> controller.panViewport(paneIndex, pane, total, -step)
        Key.DirectionRight -> controller.panViewport(paneIndex, pane, total, step)
        Key.Plus, Key.Equals, Key.NumPadAdd -> controller.zoomViewport(paneIndex, pane, total, 1.0 / 1.25)
        Key.Minus, Key.NumPadSubtract -> controller.zoomViewport(paneIndex, pane, total, 1.25)
        Key.MoveHome -> controller.panViewport(paneIndex, pane, total, -total)
        Key.MoveEnd -> controller.panViewport(paneIndex, pane, total, total)
        else -> return false
    }
    return true
}

/**
 * Price axis in its gutter: tick labels, the last-price tag and the crosshair price, placed through
 * [LabelLayout] (crosshair and last price win; ticks that would collide are dropped).
 */
private fun DrawScope.drawPriceGutter(
    geometry: ChartGeometry,
    priceAxis: PriceAxis,
    axisPx: Float,
    colors: FotColors,
    lastCandle: Candle?,
    crosshairPrice: Double?,
    format: (Double) -> String,
) {
    val plot = geometry.plot
    val canvas = drawContext.canvas.nativeCanvas
    val left = plot.right + 4f * density
    ChartRenderProbe.lastPriceAxis = priceAxis
    val h = ChartText.lineHeight(axisPx)
    val tickArgb = colors.textSecondary.toArgb()
    val candidates = ArrayList<LabelCandidate>(priceAxis.ticks.size + 2)
    val styles = HashMap<String, Pair<Int, Int?>>() // id -> (text argb, background argb)
    val texts = HashMap<String, String>()
    lastCandle?.let { c ->
        val text = format(c.close)
        val bg = (if (c.close >= c.open) colors.bull else colors.bear).toArgb()
        candidates += LabelCandidate("last", text, ChartText.width(text, tickArgb, axisPx, bold = true) + 6f * density, h, left - 3f * density, geometry.yForPrice(c.close), LabelKind.LAST_PRICE)
        styles["last"] = colors.canvas.toArgb() to bg
        texts["last"] = text
    }
    crosshairPrice?.let { price ->
        val text = format(price)
        candidates += LabelCandidate("cross", text, ChartText.width(text, tickArgb, axisPx, bold = true) + 6f * density, h, left - 3f * density, geometry.yForPrice(price), LabelKind.CROSSHAIR)
        styles["cross"] = colors.canvas.toArgb() to colors.chartCrosshair.toArgb()
        texts["cross"] = text
    }
    priceAxis.ticks.forEachIndexed { i, tick ->
        val y = geometry.yForPrice(tick.price)
        if (y < plot.top || y > plot.bottom) return@forEachIndexed
        val id = "t$i"
        candidates += LabelCandidate(id, tick.label, ChartText.width(tick.label, tickArgb, axisPx), h, left, y, LabelKind.OTHER)
        styles[id] = tickArgb to null
        texts[id] = tick.label
    }
    val placement = LabelLayout.place(candidates, LabelBox(plot.right + 1f, plot.top - h / 2f, size.width, plot.bottom + h / 2f), minGapPx = 1f)
    for (p in placement.placed) {
        val (fg, bg) = styles[p.id] ?: continue
        val bold = bg != null
        if (bg != null) {
            drawRect(Color(bg), Offset(p.box.left, p.box.top), Size(p.box.width.coerceAtMost(size.width - p.box.left), p.box.height))
        }
        val baseline = p.centerY + axisPx * 0.35f
        ChartText.draw(canvas, texts.getValue(p.id), p.box.left + if (bold) 3f * density else 0f, baseline, fg, axisPx, bold)
    }
}

/**
 * Time axis in the bottom gutter: calendar-ladder ticks, the crosshair time and the zone label
 * ("UTC") in the corner under the price axis.
 */
private fun DrawScope.drawTimeGutter(
    geometry: ChartGeometry,
    timeAxis: TimeAxis,
    gutters: ChartGutters,
    colors: FotColors,
    crosshair: Pair<Float, String>?,
) {
    val plot = geometry.plot
    val canvas = drawContext.canvas.nativeCanvas
    val axisPx = gutters.axisTextPx
    ChartRenderProbe.lastTimeAxis = timeAxis
    val top = size.height - gutters.bottomInset - gutters.axisHeight
    val h = ChartText.lineHeight(axisPx)
    val centerY = top + gutters.axisHeight / 2f
    val tickArgb = colors.textSecondary.toArgb()
    val majorArgb = colors.textPrimary.toArgb()
    drawLine(colors.borderSubtle, Offset(plot.left, top), Offset(plot.right, top), strokeWidth = 1f)
    val candidates = ArrayList<LabelCandidate>(timeAxis.ticks.size + 1)
    crosshair?.let { (x, text) ->
        val w = ChartText.width(text, majorArgb, axisPx, bold = true) + 6f * density
        candidates += LabelCandidate("cross", text, w, h, x - w / 2f, centerY, LabelKind.CROSSHAIR)
    }
    timeAxis.ticks.forEachIndexed { i, tick ->
        val x = geometry.xForVisible(tick.index)
        val argb = if (tick.major) majorArgb else tickArgb
        val w = ChartText.width(tick.label, argb, axisPx)
        candidates += LabelCandidate("t$i", tick.label, w, h, x - w / 2f, centerY, LabelKind.OTHER, priority = if (tick.major) 1 else 0)
    }
    val placement = LabelLayout.place(candidates, LabelBox(plot.left, top, plot.right, top + gutters.axisHeight), minGapPx = 4f * density)
    val baselineOffset = axisPx * 0.35f
    for (p in placement.placed) {
        if (p.id == "cross") {
            drawRect(colors.chartCrosshair, Offset(p.box.left, p.box.top), Size(p.box.width, p.box.height))
            ChartText.draw(canvas, p.candidate.text, p.box.left + 3f * density, p.centerY + baselineOffset, colors.canvas.toArgb(), axisPx, bold = true)
        } else {
            val major = timeAxis.ticks.getOrNull(p.id.drop(1).toIntOrNull() ?: -1)?.major == true
            ChartText.draw(canvas, p.candidate.text, p.box.left, p.centerY + baselineOffset, if (major) majorArgb else tickArgb, axisPx)
        }
    }
    // Zone corner label (C01 §14): the axis never shows local time without saying which zone.
    val zoneW = ChartText.width(timeAxis.zoneLabel, tickArgb, axisPx)
    ChartText.draw(canvas, timeAxis.zoneLabel, (plot.right + (size.width - plot.right - zoneW) / 2f).coerceAtLeast(plot.right + 2f), centerY + baselineOffset, colors.textMuted.toArgb(), axisPx)
}

private fun xForIndexClamped(geometry: ChartGeometry, index: Int): Float {
    val rel = index - geometry.firstIndex
    return geometry.plot.left + (rel + 0.5f) * geometry.barWidth
}

private fun DrawScope.drawSeriesLine(
    geometry: ChartGeometry,
    values: List<Double?>,
    color: Color,
    strokeWidth: Float,
    dashed: Boolean,
) {
    val path = Path()
    var started = false
    values.forEachIndexed { absolute, value ->
        if (value == null || absolute < geometry.firstIndex || absolute >= geometry.firstIndex + geometry.candles.size) {
            started = false
            return@forEachIndexed
        }
        val x = geometry.plot.left + ((absolute - geometry.firstIndex) + 0.5f) * geometry.barWidth
        val y = geometry.yForPrice(value)
        if (!started) {
            path.moveTo(x, y)
            started = true
        } else {
            path.lineTo(x, y)
        }
    }
    drawPath(path, color, style = Stroke(width = strokeWidth, cap = StrokeCap.Round, pathEffect = if (dashed) dashed() else null))
}

private fun DrawScope.drawPriceSeries(
    geometry: ChartGeometry,
    chartTypeName: String,
    colors: FotColors,
    bullToken: String,
    bearToken: String,
    backgroundToken: String,
    showPriceLine: Boolean,
) {
    val plot = geometry.plot
    val bull = colors.colorForToken(bullToken)
    val bear = colors.colorForToken(bearToken)
    val background = colors.colorForToken(backgroundToken)
    when (chartTypeName) {
        "LINE", "AREA", "BASELINE" -> {
            val closes = geometry.candles.mapIndexed { rel, c -> Offset(geometry.xForVisible(rel), geometry.yForPrice(c.close)) }
            if (closes.isEmpty()) return
            val linePath = Path().apply {
                moveTo(closes.first().x, closes.first().y)
                closes.drop(1).forEach { lineTo(it.x, it.y) }
            }
            if (chartTypeName == "AREA") {
                val fill = Path().apply {
                    moveTo(closes.first().x, plot.bottom)
                    closes.forEach { lineTo(it.x, it.y) }
                    lineTo(closes.last().x, plot.bottom)
                    close()
                }
                drawPath(fill, colors.primary.copy(alpha = 0.16f))
            }
            if (chartTypeName == "BASELINE") {
                val baseline = geometry.candles.first().open
                val baseY = geometry.yForPrice(baseline)
                drawLine(colors.textMuted.copy(alpha = 0.6f), Offset(plot.left, baseY), Offset(plot.right, baseY), strokeWidth = 1f, pathEffect = dashed())
                val upFill = Path().apply {
                    moveTo(closes.first().x, baseY)
                    closes.forEach { lineTo(it.x, it.y) }
                    lineTo(closes.last().x, baseY)
                    close()
                }
                drawPath(upFill, if (geometry.candles.last().close >= baseline) bull.copy(alpha = 0.14f) else bear.copy(alpha = 0.14f))
            }
            drawPath(linePath, colors.primary, style = Stroke(width = 1.6f * density, cap = StrokeCap.Round))
        }
        "OHLC_BARS" -> {
            geometry.candles.forEachIndexed { rel, c ->
                val x = geometry.xForVisible(rel)
                val color = if (c.close >= c.open) bull else bear
                val yHigh = geometry.yForPrice(c.high)
                val yLow = geometry.yForPrice(c.low)
                val yOpen = geometry.yForPrice(c.open)
                val yClose = geometry.yForPrice(c.close)
                drawLine(color, Offset(x, yHigh), Offset(x, yLow), strokeWidth = 1.2f * density)
                val tick = (geometry.barWidth * 0.32f).coerceAtMost(5f * density)
                drawLine(color, Offset(x - tick, yOpen), Offset(x, yOpen), strokeWidth = 1.4f * density)
                drawLine(color, Offset(x, yClose), Offset(x + tick, yClose), strokeWidth = 1.4f * density)
            }
        }
        else -> {
            // CANDLESTICK, HOLLOW_CANDLES, HEIKIN_ASHI, RENKO
            val hollow = chartTypeName == "HOLLOW_CANDLES"
            val bodyWidth = (geometry.barWidth * 0.66f).coerceAtLeast(1.2f).coerceAtMost(16f * density)
            geometry.candles.forEachIndexed { rel, c ->
                val x = geometry.xForVisible(rel)
                val isUp = c.close >= c.open
                val color = if (isUp) bull else bear
                val yHigh = geometry.yForPrice(c.high)
                val yLow = geometry.yForPrice(c.low)
                val yOpen = geometry.yForPrice(c.open)
                val yClose = geometry.yForPrice(c.close)
                drawLine(color, Offset(x, yHigh), Offset(x, yLow), strokeWidth = 1.1f * density)
                val top = min(yOpen, yClose)
                val height = abs(yClose - yOpen).coerceAtLeast(1f)
                val left = x - bodyWidth / 2f
                if (hollow) {
                    drawRect(background, Offset(left, top), Size(bodyWidth, height))
                    drawRect(color, Offset(left, top), Size(bodyWidth, height), style = Stroke(width = 1.2f * density))
                } else {
                    drawRect(color, Offset(left, top), Size(bodyWidth, height))
                }
            }
        }
    }
    if (showPriceLine && geometry.candles.isNotEmpty()) {
        val last = geometry.candles.last()
        val y = geometry.yForPrice(last.close)
        val lineColor = if (last.close >= last.open) bull else bear
        drawLine(lineColor.copy(alpha = 0.7f), Offset(plot.left, y), Offset(plot.right, y), strokeWidth = 1f, pathEffect = dashed())
    }
}

private fun parseOverlayColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

private fun DrawScope.drawInstitutionalChartLayer(
    geometry: ChartGeometry,
    plot: ChartPlot,
    layer: InstitutionalChartLayer,
    colors: FotColors,
    chart: FotChartTokens,
    labels: ChartLabelBatch,
    density: Float,
    textScale: Float,
    precision: Int,
    tickSize: Double?,
) {
    // V5 C02: an UNAVAILABLE layer is hidden (the legend says why); layers built without quality states draw as before.
    fun style(layerId: String): InstitutionalOverlayStyle? =
        layer.overlays.firstOrNull { it.layerId == layerId && it.enabled }?.takeIf { layer.qualities.isEmpty() || layer.quality(layerId).drawn }
    fun inferred(layerId: String): Boolean = layer.qualities.isNotEmpty() && layer.quality(layerId).quality == LayerQuality.INFERRED
    val labelPx = CHART_TEXT_SP * density * textScale
    clipRect(plot.left, plot.top, plot.right, plot.bottom) {
        // 1. Liquidity heat bands (observed DOM only; nothing drawn when DOM unavailable).
        style("liquidity_heatmap")?.let { st ->
            layer.heatBands.forEach { band: ChartHeatBand ->
                val y = geometry.yForPrice(band.price.toDouble())
                if (y in plot.top..plot.bottom) {
                    val width = plot.width * 0.20f * band.depthFraction.toFloat().coerceIn(0.08f, 1f)
                    val tint = if (band.side == AggressorSide.SELL) chart.heatmapAsk else chart.heatmapBid
                    val alpha = (st.opacity * (0.12f + 0.38f * band.depthFraction.toFloat())).coerceIn(0f, 0.65f)
                    if (inferred("liquidity_heatmap")) {
                        drawRect(tint.copy(alpha = (alpha * 1.6f).coerceAtMost(0.9f)), Offset(plot.right - width, y - 2.5f * density), Size(width, 5f * density), style = Stroke(1f * density, pathEffect = dotted()))
                    } else {
                        drawRect(tint.copy(alpha = alpha), Offset(plot.right - width, y - 2.5f * density), Size(width, 5f * density))
                    }
                }
            }
        }

        // 2. Footprint ladder. Approximation cells are visibly marked and never presented as Bid x Ask.
        style("footprint")?.let { st ->
            val byBar = layer.footprints.groupBy { it.barIndex }
            val detailed = geometry.barWidth >= 54f * density
            for ((barIndex, cells) in byBar) {
                val x = geometry.xForAbsoluteIndex(barIndex) ?: continue
                if (x < plot.left - geometry.barWidth || x > plot.right + geometry.barWidth) continue
                val halfWidth = (geometry.barWidth * 0.46f).coerceIn(6f * density, 42f * density)
                // V5 D02: detailed cells are tall enough for 10sp volume text.
                val cellHeight = if (detailed) 12f * density else 4f * density
                val maxTotal = cells.maxOfOrNull { it.bidVolume.add(it.askVolume).add(it.delta.abs()).toDouble() }?.coerceAtLeast(1e-9) ?: 1.0
                cells.forEach { cell: ChartFootprintCell ->
                    val y = geometry.yForPrice(cell.price.toDouble())
                    if (y < plot.top - cellHeight || y > plot.bottom + cellHeight) return@forEach
                    val total = cell.bidVolume.add(cell.askVolume).toDouble()
                    val weight = (total / maxTotal).toFloat().coerceIn(0.08f, 1f)
                    val approximation = cell.approximation
                    // V5 C02: approximated cells use the approximation role (reduced chroma) plus the "≈" glyph.
                    val bidColor = if (approximation) chart.approximation else chart.footprintBidBackground
                    val askColor = if (approximation) chart.approximation else chart.footprintAskBackground
                    drawRect(bidColor.copy(alpha = (st.opacity * (0.25f + 0.55f * weight)).coerceIn(0f, 0.85f)), Offset(x - halfWidth, y - cellHeight / 2f), Size(halfWidth, cellHeight))
                    drawRect(askColor.copy(alpha = (st.opacity * (0.25f + 0.55f * weight)).coerceIn(0f, 0.85f)), Offset(x, y - cellHeight / 2f), Size(halfWidth, cellHeight))
                    if (cell.isPoc) {
                        drawRect(chart.poc.copy(alpha = st.opacity), Offset(x - halfWidth, y - cellHeight / 2f), Size(halfWidth * 2f, cellHeight), style = Stroke(1.2f * density))
                    }
                    if (cell.stackedBuy || cell.stackedSell) {
                        val tint = if (cell.stackedBuy) chart.upCandle else chart.downCandle
                        drawRect(tint.copy(alpha = st.opacity * 0.8f), Offset(x - 1.5f * density, y - cellHeight / 2f), Size(3f * density, cellHeight))
                    }
                    if (detailed && !approximation) {
                        drawLabel(cell.bidVolume.stripTrailingZeros().toPlainString(), x - halfWidth + 2f * density, y + 3f * density, chart.bid.copy(alpha = 0.95f), CHART_TEXT_SP * density * textScale)
                        drawLabel(cell.askVolume.stripTrailingZeros().toPlainString(), x + 2f * density, y + 3f * density, chart.ask.copy(alpha = 0.95f), CHART_TEXT_SP * density * textScale)
                    } else if (detailed && approximation) {
                        drawLabel(ChartLegend.APPROX_GLYPH, x - 3f * density, y + 3f * density, colors.textMuted, CHART_TEXT_SP * density * textScale)
                    }
                }
            }
        }

        // 3. VWAP on the price scale. V5 C02: CVD and delta draw in their own panes (drawFlowPanes).
        style("cvd_vwap")?.let { st ->
            // VWAP is a bar approximation (typical price × bar volume): reduced chroma plus "≈" in its label.
            val approxVwap = layer.qualities.isNotEmpty() && layer.quality("cvd_vwap").quality == LayerQuality.APPROXIMATED
            val vwapColor = parseOverlayColor(st.colorHex, chart.vwap).let { if (approxVwap) it.copy(alpha = it.alpha * 0.75f) else it }
            if (layer.vwap.size >= 2) {
                val path = Path()
                var started = false
                layer.vwap.forEach { point: ChartCurvePoint ->
                    val x = geometry.xForAbsoluteIndex(point.barIndex) ?: return@forEach
                    val y = geometry.yForPrice(point.value)
                    if (y !in plot.top..plot.bottom) return@forEach
                    if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
                }
                if (started) drawPath(path, vwapColor.copy(alpha = st.opacity), style = Stroke(width = (st.thicknessDp * density).coerceAtLeast(1f), cap = StrokeCap.Round))
                val last = layer.vwap.lastOrNull { geometry.xForAbsoluteIndex(it.barIndex) != null }
                if (last != null) {
                    val x = geometry.xForAbsoluteIndex(last.barIndex)!!
                    val y = geometry.yForPrice(last.value)
                    if (y in plot.top..plot.bottom) labels.add(if (approxVwap) "VWAP ${ChartLegend.APPROX_GLYPH}" else "VWAP", x - 18f * density, y - 4f * density, vwapColor.copy(alpha = st.opacity).toArgb(), labelPx, LabelKind.SESSION_LEVEL, canShiftY = true)
                }
            }
        }

        // 4. POC/VAH/VAL, HVN/LVN and session levels. Each group follows its own overlay toggle/style.
        val groupedLevels = layer.levels.groupBy { it.layerId }
        for ((layerId, lines) in groupedLevels) {
            val st = style(layerId) ?: continue
            val color = parseOverlayColor(st.colorHex, if (layerId == "session_levels") chart.sessionLevel else chart.poc)
            lines.take(28).forEach { line: ChartLevelLine ->
                val y = geometry.yForPrice(line.price.toDouble())
                if (y < plot.top || y > plot.bottom) return@forEach
                // V5 C02 grammar: the stroke comes from the model (profile A SOLID, profile B DASHED), session
                // levels are dashed, INFERRED layers dotted; secondary kinds (VA, HVN/LVN) draw lighter, not dashed.
                val secondary = when (line.kind) { "VAH", "VAL", "HVN", "LVN" -> true; else -> false }
                val effect = when {
                    inferred(layerId) -> dotted()
                    layerId == "session_levels" -> dashed()
                    line.stroke == LayerStroke.DASHED -> dashed()
                    line.stroke == LayerStroke.DOTTED -> dotted()
                    else -> null
                }
                val stroke = (if (line.kind == "POC") st.thicknessDp * 1.35f else st.thicknessDp) * density
                val alpha = (st.opacity * if (secondary) 0.75f else 0.95f).coerceIn(0f, 1f)
                drawLine(color.copy(alpha = alpha), Offset(plot.left, y), Offset(plot.right, y), strokeWidth = stroke.coerceAtLeast(1f), pathEffect = effect)
                val levelText = "${line.source} ${EnumLabels.label(line.kind)} ${formatPrice(line.price.toDouble(), precision, tickSize)}"
                val kind = when (line.kind) {
                    "POC" -> LabelKind.POC
                    "VAH", "VAL" -> LabelKind.VALUE_AREA
                    "HVN", "LVN" -> LabelKind.HVN_LVN
                    "SESSION_HIGH", "SESSION_LOW" -> LabelKind.SESSION_LEVEL
                    else -> LabelKind.OTHER
                }
                labels.add(levelText.take(32), plot.left + 4f * density, y - 3f * density, color.copy(alpha = alpha).toArgb(), CHART_TEXT_SP * density * textScale, kind, canShiftY = true)
            }
        }

        // 5. Big Trade and market-structure markers.
        style("big_trade")?.let { st ->
            layer.markers.filter { it.kind == "BIG_TRADE" }.takeLast(24).forEach { marker: ChartTradeMarker ->
                val x = geometry.xForAbsoluteIndex(marker.barIndex) ?: return@forEach
                val y = geometry.yForPrice(marker.price.toDouble())
                if (y !in plot.top..plot.bottom) return@forEach
                val color = if (marker.side == AggressorSide.BUY) chart.bigTradeBuy else chart.bigTradeSell
                val radius = (3.5f + 3f * marker.strength.toFloat().coerceIn(0f, 1f)) * density
                drawCircle(color.copy(alpha = st.opacity), radius = radius, center = Offset(x, y))
                drawCircle(color.copy(alpha = st.opacity), radius = radius + 2f * density, center = Offset(x, y), style = Stroke(1f * density))
                labels.add(marker.label, x + radius + 2f * density, y - radius, color.copy(alpha = st.opacity).toArgb(), labelPx, LabelKind.OTHER, canShiftY = true)
            }
            layer.markers.filter { it.kind == "FOREX_PROXY" }.takeLast(8).forEach { marker: ChartTradeMarker ->
                val x = geometry.xForAbsoluteIndex(marker.barIndex) ?: return@forEach
                val y = geometry.yForPrice(marker.price.toDouble())
                if (y !in plot.top..plot.bottom) return@forEach
                val w = 6f * density
                drawRect(colors.warning.copy(alpha = st.opacity * 0.8f), Offset(x - w / 2f, y - w / 2f), Size(w, w), style = Stroke(1.2f * density))
                // V5 C02: proxy markers are hatched so they never read as verified big trades.
                drawLine(colors.warning.copy(alpha = st.opacity * 0.7f), Offset(x - w / 2f, y + w / 2f), Offset(x + w / 2f, y - w / 2f), strokeWidth = 1f * density)
                drawLine(colors.warning.copy(alpha = st.opacity * 0.7f), Offset(x - w / 2f, y), Offset(x, y - w / 2f), strokeWidth = 1f * density)
                drawLine(colors.warning.copy(alpha = st.opacity * 0.7f), Offset(x, y + w / 2f), Offset(x + w / 2f, y), strokeWidth = 1f * density)
                drawLabel("PROXY", (x + w).coerceAtMost(plot.right - 36f * density), y + 3f * density, colors.warning.copy(alpha = st.opacity * 0.9f), CHART_TEXT_SP * density * textScale)
            }
        }
        style("market_structure")?.let { st ->
            val color = parseOverlayColor(st.colorHex, chart.structure)
            layer.markers.filter { it.kind == "STRUCTURE" }.takeLast(8).forEach { marker: ChartTradeMarker ->
                val x = geometry.xForAbsoluteIndex(marker.barIndex) ?: return@forEach
                if (x !in plot.left..plot.right) return@forEach
                val y = geometry.yForPrice(marker.price.toDouble()).coerceIn(plot.top + 10f * density, plot.bottom - 4f * density)
                val tint = if (marker.side == AggressorSide.BUY) chart.upCandle else chart.downCandle
                drawLine(color.copy(alpha = st.opacity * 0.55f), Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = 0.7f * density)
                // C01 (V-03): the engine label is "KIND bull @ 1.08527"; show the kind through EnumLabels and the price at tick precision.
                val kindToken = marker.label.substringBefore(' ').ifBlank { marker.kind }
                val text = "${EnumLabels.label(kindToken)} ${if (marker.side == AggressorSide.BUY) "bull" else "bear"} ${formatPrice(marker.price.toDouble(), precision, tickSize)}"
                labels.add(text, x - 16f * density, y, tint.copy(alpha = st.opacity * 0.9f).toArgb(), CHART_TEXT_SP * density * textScale, LabelKind.STRUCTURE, canShiftY = true)
            }
        }
    }
}

/**
 * V5 C02: delta histogram and CVD line, each in its own pane with its own axis and zero line
 * ([PaneAxis]); never scaled against price or against each other. Quality states follow 06 §1.3.
 */
private fun DrawScope.drawFlowPanes(
    geometry: ChartGeometry,
    plots: List<Pair<String, ChartPlot>>,
    layer: InstitutionalChartLayer,
    colors: FotColors,
    chart: FotChartTokens,
    density: Float,
    textScale: Float,
) {
    val textPx = CHART_TEXT_SP * density * textScale
    for ((id, plot) in plots) {
        val state = layer.quality(id)
        val st = layer.style(id)
        val opacity = st?.opacity ?: 0.9f
        drawRect(colors.raised.copy(alpha = 0.35f), Offset(plot.left, plot.top), Size(plot.width, plot.height))
        drawRect(colors.borderSubtle, Offset(plot.left, plot.top), Size(plot.width, plot.height), style = Stroke(1f))
        val title = if (id == FlowPaneLayout.DELTA) "Delta" else "CVD"
        val glyph = state.glyph?.let { " $it" } ?: ""
        if (!state.drawn) {
            drawLabel("$title · ${state.quality.label}: ${state.reason}".take(90), plot.left + 4f * density, plot.top + 11f * density, colors.textMuted, textPx)
            continue
        }
        val points = (if (id == FlowPaneLayout.DELTA) layer.delta else layer.cvd).filter { geometry.xForAbsoluteIndex(it.barIndex) != null }
        if (points.isEmpty()) {
            drawLabel("$title$glyph · no points in view", plot.left + 4f * density, plot.top + 11f * density, colors.textMuted, textPx)
            continue
        }
        val axis = if (id == FlowPaneLayout.DELTA) PaneAxis.symmetric(points.map { it.value }) else PaneAxis.including0(points.map { it.value })
        val approx = state.quality == LayerQuality.APPROXIMATED
        val dottedStroke = state.quality == LayerQuality.INFERRED
        val chroma = if (approx) 0.55f else 1f
        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
            axis.zeroY(plot)?.let { zy ->
                drawLine(colors.textMuted.copy(alpha = 0.5f), Offset(plot.left, zy), Offset(plot.right, zy), strokeWidth = 1f)
            }
            if (id == FlowPaneLayout.DELTA) {
                val zero = axis.zeroY(plot) ?: plot.bottom
                val w = (geometry.barWidth * 0.7f).coerceAtLeast(1f)
                for (p in points) {
                    val x = geometry.xForAbsoluteIndex(p.barIndex) ?: continue
                    val y = axis.y(p.value, plot)
                    val tint = (if (p.value >= 0.0) chart.upCandle else chart.downCandle).let { if (approx) chart.approximation else it }
                    val top = minOf(y, zero)
                    val h = abs(zero - y).coerceAtLeast(1f)
                    if (dottedStroke) {
                        drawRect(tint.copy(alpha = opacity * 0.9f), Offset(x - w / 2f, top), Size(w, h), style = Stroke(1f * density, pathEffect = dotted()))
                    } else {
                        drawRect(tint.copy(alpha = opacity * chroma), Offset(x - w / 2f, top), Size(w, h))
                    }
                }
            } else {
                val path = Path()
                var started = false
                for (p in points) {
                    val x = geometry.xForAbsoluteIndex(p.barIndex) ?: continue
                    val y = axis.y(p.value, plot)
                    if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
                }
                val color = (st?.colorHex?.let { parseOverlayColor(it, chart.cvd) } ?: chart.cvd).copy(alpha = opacity * chroma)
                drawPath(path, color, style = Stroke(width = ((st?.thicknessDp ?: 1.4f) * density).coerceAtLeast(1f), cap = StrokeCap.Round, pathEffect = if (dottedStroke) dotted() else null))
            }
        }
        // Own axis: range labels in the right gutter, title with the quality state.
        drawLabel(fixed(axis.high, 0), plot.right + 3f * density, plot.top + textPx, colors.textSecondary, textPx)
        drawLabel(fixed(axis.low, 0), plot.right + 3f * density, plot.bottom - 2f * density, colors.textSecondary, textPx)
        drawLabel("$title$glyph · ${state.quality.label}", plot.left + 4f * density, plot.top + 11f * density, colors.textSecondary, textPx)
    }
}

/** V5 C03: most recent trades drawn per pane (the selected trade is always drawn). */
private const val MAX_DRAWN_TRADES = 60

private fun tradeColor(colors: FotColors, role: TradeColorRole): Color = when (role) {
    TradeColorRole.POSITIVE -> colors.bull
    TradeColorRole.NEGATIVE -> colors.bear
    TradeColorRole.DANGER -> colors.danger
    TradeColorRole.INFO -> colors.info
    TradeColorRole.STRUCTURE -> colors.textSecondary
}

/** V5 C03: one trade, drawn only from [TradeOverlaySpec] so every source looks the same. */
private fun DrawScope.drawTradeOverlay(
    mapper: ChartTimePriceMapper,
    plot: ChartPlot,
    trade: TradeOverlay,
    selected: Boolean,
    lastTimeMs: Long,
    colors: FotColors,
) {
    val x0 = mapper.xForAnchor(trade.entry.timeMs)
    val x1 = trade.exit?.let { mapper.xForAnchor(it.timeMs) } ?: mapper.xForAnchor(lastTimeMs).coerceAtLeast(x0)
    if (x1 < plot.left || x0 > plot.right) return
    val bracket = tradeColor(colors, TradeOverlaySpec.bracketColor(trade.outcome))
    val yEntry = mapper.yForPrice(trade.entry.price)
    val yExit = mapper.yForPrice(trade.exit?.price ?: trade.target ?: trade.entry.price)
    val top = min(yEntry, yExit)
    val height = abs(yExit - yEntry).coerceAtLeast(2f * density)
    drawRect(bracket.copy(alpha = if (selected) 0.30f else 0.12f), Offset(x0, top), Size((x1 - x0).coerceAtLeast(2f * density), height))
    if (selected) drawRect(bracket, Offset(x0, top), Size((x1 - x0).coerceAtLeast(2f * density), height), style = Stroke(width = 1.5f * density))
    val glyph = 5f * density
    TradeOverlaySpec.markers(trade).forEach { m ->
        val color = tradeColor(colors, m.color)
        val x = mapper.xForAnchor(m.timeMs)
        val y = mapper.yForPrice(m.price)
        when (m.glyph) {
            TradeGlyph.TRIANGLE_UP -> drawPath(Path().apply { moveTo(x, y - 2f); lineTo(x - glyph, y + 2f * glyph); lineTo(x + glyph, y + 2f * glyph); close() }, color)
            TradeGlyph.TRIANGLE_DOWN -> drawPath(Path().apply { moveTo(x, y + 2f); lineTo(x - glyph, y - 2f * glyph); lineTo(x + glyph, y - 2f * glyph); close() }, color)
            TradeGlyph.CIRCLE -> drawCircle(color, radius = 0.7f * glyph, center = Offset(x, y))
            TradeGlyph.DIAMOND -> drawPath(Path().apply { moveTo(x, y - glyph); lineTo(x + glyph, y); lineTo(x, y + glyph); lineTo(x - glyph, y); close() }, color)
            TradeGlyph.DASHED_LEVEL -> drawLine(color.copy(alpha = 0.85f), Offset(x0, y), Offset(x1, y), strokeWidth = 1.2f * density, pathEffect = dashed())
            TradeGlyph.DOTTED_LEVEL -> drawLine(color.copy(alpha = 0.85f), Offset(x, y), Offset(x1, y), strokeWidth = 1.2f * density, pathEffect = dotted())
        }
    }
}

/** V5 C03: higher-timeframe candle outlines over the base bars they aggregate. */
private fun DrawScope.drawHtfOverlay(geometry: ChartGeometry, bars: List<HtfBar>, colors: FotColors) {
    val firstVisible = geometry.firstIndex
    val lastVisible = geometry.firstIndex + geometry.candles.size - 1
    val half = geometry.barWidth / 2f
    bars.forEach { bar ->
        if (bar.lastIndex < firstVisible || bar.firstIndex > lastVisible) return@forEach
        val left = geometry.xForRelative((bar.firstIndex.coerceAtLeast(firstVisible) - firstVisible).toFloat()) - half
        val right = geometry.xForRelative((bar.lastIndex.coerceAtMost(lastVisible) - firstVisible).toFloat()) + half
        val color = (if (bar.close >= bar.open) colors.bull else colors.bear).copy(alpha = 0.7f)
        val yOpen = geometry.yForPrice(bar.open)
        val yClose = geometry.yForPrice(bar.close)
        val stroke = Stroke(width = 1.2f * density, pathEffect = if (bar.complete) null else dashed())
        drawRect(color, Offset(left, min(yOpen, yClose)), Size((right - left).coerceAtLeast(1f), abs(yClose - yOpen).coerceAtLeast(1f)), style = stroke)
        val mid = (left + right) / 2f
        drawLine(color, Offset(mid, geometry.yForPrice(bar.high)), Offset(mid, min(yOpen, yClose)), strokeWidth = 1f * density)
        drawLine(color, Offset(mid, max(yOpen, yClose)), Offset(mid, geometry.yForPrice(bar.low)), strokeWidth = 1f * density)
    }
}

private fun DrawScope.drawDrawingObject(
    geometry: ChartGeometry,
    mapper: ChartTimePriceMapper,
    obj: DrawingObject,
    colors: FotColors,
    textScale: Float,
    selected: Boolean,
    precision: Int,
    tickSize: Double?,
) {
    if (obj.hidden) return
    val color = colors.colorForToken(obj.style.colorToken)
    val stroke = obj.style.lineWidth * density
    val fill = color.copy(alpha = obj.style.fillAlpha.coerceIn(0.03f, 0.5f))
    val plot = geometry.plot
    fun pt(anchor: DrawingAnchor): Offset = Offset(mapper.xForAnchor(anchor.timeMs), mapper.yForPrice(anchor.price))
    fun label(text: String, at: Offset, tint: Color = color) {
        if (text.isBlank()) return
        drawLabel(text, at.x + 4f * density, at.y - 4f * density, tint, CHART_TEXT_SP * density * textScale)
    }
    /** Draws the part of a line that is in the plot. Returns where this part begins, or null when there is none. */
    fun line(from: Offset, to: Offset, tint: Color = color, width: Float = stroke, effect: PathEffect? = null): Offset? {
        val part = plot.clip(from.x, from.y, to.x, to.y) ?: return null
        drawLine(tint, Offset(part[0], part[1]), Offset(part[2], part[3]), strokeWidth = width, cap = StrokeCap.Round, pathEffect = effect)
        return Offset(part[0], part[1])
    }
    /** True when a box between two points reaches into the plot. */
    fun inView(p: Offset, q: Offset) = max(p.x, q.x) >= plot.left && min(p.x, q.x) <= plot.right && max(p.y, q.y) >= plot.top && min(p.y, q.y) <= plot.bottom
    val a = obj.anchors.getOrNull(0)?.let(::pt)
    val b = obj.anchors.getOrNull(1)?.let(::pt)
    val c = obj.anchors.getOrNull(2)?.let(::pt)

    when (obj.tool) {
        DrawingTool.HORIZONTAL_LINE -> if (a != null && a.y in plot.top..plot.bottom) {
            drawLine(color, Offset(plot.left, a.y), Offset(plot.right, a.y), strokeWidth = stroke, pathEffect = dashed())
            label(obj.label.ifBlank { formatPrice(obj.anchors[0].price, precision, tickSize) }, Offset(plot.left, a.y))
        }
        DrawingTool.VERTICAL_LINE -> if (a != null && a.x in plot.left..plot.right) {
            drawLine(color, Offset(a.x, plot.top), Offset(a.x, plot.bottom), strokeWidth = stroke, pathEffect = dashed())
            label(obj.label, Offset(a.x, plot.top + 14f * density))
        }
        DrawingTool.TRENDLINE, DrawingTool.PATH -> {
            val parts = obj.anchors.map(::pt).zipWithNext().mapNotNull { (from, to) -> line(from, to, effect = if (obj.style.dashed) dashed() else null) }
            parts.firstOrNull()?.let { label(obj.label, it) }
        }
        DrawingTool.EXTENDED_LINE, DrawingTool.RAY -> if (a != null && b != null) {
            val dx = b.x - a.x
            val dy = b.y - a.y
            val start = if (abs(dx) < 0.01f) line(Offset(a.x, plot.top), Offset(a.x, plot.bottom)) else {
                val tLeft = (plot.left - a.x) / dx
                val tRight = (plot.right - a.x) / dx
                val (t0, t1) = if (dx > 0) tLeft to tRight else tRight to tLeft
                val startT = if (obj.tool == DrawingTool.RAY) max(t0, 0f) else t0
                if (t1 >= startT) line(Offset(a.x + dx * startT, a.y + dy * startT), Offset(a.x + dx * t1, a.y + dy * t1)) else null
            }
            start?.let { label(obj.label, if (inView(a, a)) a else it) }
        }
        DrawingTool.PARALLEL_CHANNEL -> if (a != null && b != null && c != null) {
            val a2 = Offset(c.x, c.y)
            val b2 = Offset(c.x + (b.x - a.x), c.y + (b.y - a.y))
            val channel = Path().apply {
                moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(b2.x, b2.y); lineTo(a2.x, a2.y); close()
            }
            drawPath(channel, fill)
            val first = line(a, b)
            val second = line(a2, b2)
            line(a, a2, color.copy(alpha = 0.5f), 1f, dashed())
            (first ?: second)?.let { label(obj.label, it) }
        }
        DrawingTool.RECTANGLE, DrawingTool.PRICE_ZONE -> if (a != null && b != null && inView(a, b)) {
            val topLeft = Offset(min(a.x, b.x), min(a.y, b.y))
            val rectSize = Size(abs(b.x - a.x), abs(b.y - a.y))
            drawRect(fill, topLeft, rectSize)
            drawRect(color, topLeft, rectSize, style = Stroke(stroke, pathEffect = if (obj.tool == DrawingTool.PRICE_ZONE) dashed() else null))
            label(obj.label, topLeft)
        }
        DrawingTool.FIBONACCI_RETRACEMENT, DrawingTool.FIBONACCI_EXTENSION -> if (a != null && b != null) {
            val left = min(a.x, b.x)
            val right = max(a.x, b.x)
            val extendRight = if (obj.tool == DrawingTool.FIBONACCI_EXTENSION) right + abs(b.x - a.x) * 0.6f else right
            line(a, b, color.copy(alpha = 0.5f), 1f)
            if (extendRight >= plot.left && left <= plot.right) obj.fibLevels.forEach { level ->
                val price = obj.anchors[0].price + (obj.anchors[1].price - obj.anchors[0].price) * level
                val y = geometry.yForPrice(price)
                if (y !in plot.top..plot.bottom) return@forEach
                drawLine(color.copy(alpha = 0.85f), Offset(left, y), Offset(extendRight, y), strokeWidth = 1f)
                drawLabel("${fixed(level, 3)}  ${formatPrice(price, precision, tickSize)}", left + 3f * density, y - 2f * density, color, CHART_TEXT_SP * density * textScale)
            }
            if (inView(a, b)) label(obj.label, Offset(left, min(a.y, b.y)))
        }
        DrawingTool.FIBONACCI_FAN -> if (a != null && b != null) {
            obj.fibLevels.forEach { level ->
                val end = Offset(a.x + (b.x - a.x) * level.toFloat(), a.y + (b.y - a.y) * level.toFloat())
                line(a, end, color.copy(alpha = 0.8f), 1f)
            }
            line(a, b)?.let { label(obj.label, it) }
        }
        DrawingTool.TEXT_ANNOTATION -> if (a != null && inView(a, a)) {
            val text = obj.label.ifBlank { "Note" }
            drawLabel(text, a.x + 4f * density, a.y - 4f * density, colors.textPrimary, 10f * density * textScale)
            drawLine(color, a, Offset(a.x + 16f * density, a.y - 16f * density), strokeWidth = stroke)
        }
        DrawingTool.LONG_POSITION, DrawingTool.SHORT_POSITION -> if (a != null && b != null && c != null) {
            val longSide = obj.tool == DrawingTool.LONG_POSITION
            val rightEdge = max(a.x, max(b.x, c.x)) + 24f * density
            val riskRectTop = min(a.y, b.y)
            val riskRectBottom = max(a.y, b.y)
            val rewardRectTop = min(a.y, c.y)
            val rewardRectBottom = max(a.y, c.y)
            val left = min(a.x, rightEdge - 40f * density)
            if (!inView(Offset(left, min(riskRectTop, rewardRectTop)), Offset(rightEdge, max(riskRectBottom, rewardRectBottom)))) return
            drawRect(colors.danger.copy(alpha = 0.14f), Offset(left, riskRectTop), Size(rightEdge - left, riskRectBottom - riskRectTop))
            drawRect(colors.bull.copy(alpha = 0.14f), Offset(left, rewardRectTop), Size(rightEdge - left, rewardRectBottom - rewardRectTop))
            drawLine(colors.info, Offset(left, a.y), Offset(rightEdge, a.y), strokeWidth = stroke)
            drawLine(colors.danger, Offset(left, b.y), Offset(rightEdge, b.y), strokeWidth = 1f, pathEffect = dashed())
            drawLine(colors.bull, Offset(left, c.y), Offset(rightEdge, c.y), strokeWidth = 1f, pathEffect = dashed())
            val ratio = DrawingMath.positionRiskReward(obj.tool, obj.anchors[0].price, obj.anchors[1].price, obj.anchors[2].price)?.riskRewardRatio ?: 0.0
            drawLabel("${if (longSide) "LONG" else "SHORT"} R:R ${fixed(ratio, 2)}", left + 4f * density, a.y - 4f * density, colors.textPrimary, CHART_TEXT_SP * density * textScale)
            label(obj.label, Offset(left, min(riskRectTop, rewardRectTop)))
        }
        DrawingTool.MEASUREMENT -> if (a != null && b != null && inView(a, b)) {
            line(a, b, effect = dashed())
            val delta = obj.anchors[1].price - obj.anchors[0].price
            val pct = if (obj.anchors[0].price != 0.0) delta / obj.anchors[0].price * 100.0 else 0.0
            val bars = (obj.anchors[1].timeMs - obj.anchors[0].timeMs) / 3_600_000L
            drawLabel("Δ ${formatPrice(delta, precision, tickSize)} (${fixed(pct, 2)}%) · ${abs(bars)}h", min(a.x, b.x), min(a.y, b.y) - 6f * density, colors.textPrimary, CHART_TEXT_SP * density * textScale)
        }
    }

    if (selected) {
        obj.anchors.forEach { anchor ->
            val p = pt(anchor)
            drawCircle(colors.canvas, radius = 6f * density, center = p)
            drawCircle(colors.focusRing, radius = 6f * density, center = p, style = Stroke(1.8f * density))
            drawCircle(color, radius = 3f * density, center = p)
        }
    }
}

@Composable
private fun ChartTableAlternative(
    controller: TerminalController,
    paneIndex: Int,
    pane: com.fot.core.charts.engine.ChartPaneState,
    candles: List<Candle>,
    indicators: List<IndicatorComputation>,
) {
    val colors = FotTheme.tokens.legacyColors
    val precision = controller.instrumentFor(pane).pricePrecision
    val tickSize = controller.instrumentFor(pane).tickSize.takeIf { it > 0.0 && it.isFinite() }
    val last = candles.takeLast(30)
    val startIndex = candles.size - last.size
    val firstIndicator = indicators.firstOrNull()
    Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
        Text(
            "Chart table alternative · ${controller.symbolOf(pane)} ${pane.timeframeLabel} · ${if (controller.isLive(pane) || controller.isDataset(pane)) controller.feedBadge(pane) else "Synthetic demo data (not live)"}",
            color = colors.textPrimary,
            style = FotTheme.tokens.type.caption,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "Time (UTC)   O / H / L / C${if (firstIndicator != null) "   ${firstIndicator.result.name}" else ""}",
            color = colors.textMuted,
            style = FotTheme.tokens.type.caption,
            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
        )
        last.forEachIndexed { i, c ->
            val absolute = startIndex + i
            val ind = firstIndicator?.result?.outputs?.firstOrNull()?.values?.getOrNull(absolute)
            Text(
                "${com.fot.core.marketdata.MarketDataService.formatUtc(c.openTimeEpochMs).take(16)}  " +
                    "${formatPrice(c.open, precision, tickSize)} / ${formatPrice(c.high, precision, tickSize)} / ${formatPrice(c.low, precision, tickSize)} / ${formatPrice(c.close, precision, tickSize)}" +
                    (if (ind != null) "   ${fixed(ind, 2)}" else ""),
                color = if (c.close >= c.open) colors.bull else colors.bear,
                style = FotTheme.tokens.type.caption,
                modifier = Modifier.testTag("terminal_table_row_$i"),
            )
        }
    }
}
