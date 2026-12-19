package com.fot.feature.workspace.terminal

import android.graphics.Paint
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fot.core.charts.ChartViewport
import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingHit
import com.fot.core.charts.drawing.DrawingHitTester
import com.fot.core.charts.drawing.DrawingObject
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartPlot
import com.fot.core.charts.engine.ChartSeriesTransforms
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.engine.PriceScale
import com.fot.core.charts.template.ChartLayers
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.perf.FotPerfTrace
import com.fot.core.designsystem.theme.FotColors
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
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
)

/** V5 D04: delegates to the shared [PriceFormatter] (NaN/∞ render as the em-dash, never "NaN"). */
private fun formatPrice(price: Double, precision: Int): String =
    PriceFormatter.format(price, precision.coerceIn(0, 6))

/** V5 D04: one UTC time formatter for the chart axis and crosshair (no instrument/session zone exists yet). */
private val ChartTime = TimeFormatter.Utc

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
) {
    val colors = FotTheme.tokens.legacyColors
    val state = controller.state
    val pane = state.panes.getOrElse(paneIndex) { state.activePane() }
    val allCandles = controller.candlesFor(paneIndex, pane)
    val snapshot = controller.snapshotFor(pane)
    val instrument = controller.instrumentFor(pane)
    val precision = instrument.pricePrecision
    val isActive = state.activePaneIndex == paneIndex
    val transformed = remember(pane.chartType, allCandles) { ChartSeriesTransforms.transform(allCandles, pane.chartType) }
    val displayCandles = transformed.candles
    val total = displayCandles.size
    val viewport = controller.viewportFor(paneIndex, pane, total)
    val barMs = controller.barMs(pane)
    val crosshairIndex = controller.crosshairForPane(paneIndex)
    val objects = controller.drawingObjects(paneIndex)
    val selectedDrawingId = state.selectedDrawingId
    val activeTool = state.activeDrawingTool?.let { name -> DrawingTool.entries.firstOrNull { it.name == name } }
    val visual = controller.visual
    val textScale = visual.textScale.coerceIn(0.8f, 1.6f)

    val indicatorComputations: List<IndicatorComputation> =
        if (pane.chartType.name != "RENKO" && controller.isLayerVisible(ChartLayers.INDICATORS)) {
            pane.indicators.filter { it.visible }.mapNotNull { cfg ->
                controller.indicatorResult(pane, cfg)?.let { IndicatorComputation(cfg, it) }
            }
        } else {
            emptyList()
        }
    val analysis = controller.analysisFor(pane)
    val smc = if (controller.isLayerVisible(ChartLayers.SMC_EVIDENCE)) controller.smcEvidenceFor(pane, limit = 8) else emptyList()
    val backtest = controller.backtest
    val trades = backtest?.takeIf { it.symbol == pane.instrumentId && it.timeframeLabel == pane.timeframeLabel }?.report?.trades.orEmpty()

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
            "${comp.result.name} ${"%.2f".format(Locale.US, value)}"
        }
    }.orEmpty()

    val description = buildString {
        append("Interactive chart, ${pane.instrumentId}, ${pane.timeframeLabel}, ${pane.chartType.label}. ")
        append("Synthetic demo feed, ${snapshot.liveStatusLabel}. ")
        append("Last close ${lastDisplay?.let { formatPrice(it.close, precision) } ?: "unavailable"}. ")
        append("${total} bars, showing ${viewport.visibleCount} from index ${viewport.firstVisibleIndex + 1}. ")
        if (crosshairCandle != null) {
            append("Inspector: open ${formatPrice(crosshairCandle.open, precision)}, high ${formatPrice(crosshairCandle.high, precision)}, low ${formatPrice(crosshairCandle.low, precision)}, close ${formatPrice(crosshairCandle.close, precision)}. ")
        } else {
            append("Tap the chart to inspect a candle. ")
        }
        append("${objects.count { !it.hidden }} drawings. ")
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
                        .pointerInput(paneIndex, pane.instrumentId, pane.timeframeLabel, total, state.activeDrawingTool, selectedDrawingId) {
                            detectTapGestures { tap ->
                                controller.setActivePane(paneIndex)
                                val geometry = buildPaneLayout(
                                    canvasW = size.width.toFloat(),
                                    canvasH = size.height.toFloat(),
                                    displayCandles = displayCandles,
                                    viewport = viewport,
                                    subCount = indicatorComputations.count { comp -> comp.result.outputs.any { it.pane == IndicatorPane.SEPARATE_PANE } }.coerceAtMost(3),
                                    showVolume = controller.isLayerVisible(ChartLayers.VOLUME) && pane.showVolume && pane.chartType.name != "RENKO",
                                    padding = 0.05 * controller.priceStretch,
                                )?.second ?: return@detectTapGestures
                                val absIndex = geometry.absoluteIndexAtX(tap.x)
                                val tool = activeTool
                                if (tool != null) {
                                    val anchorTime = absIndex?.let { displayCandles.getOrNull(it)?.openTimeEpochMs }
                                        ?: ChartTimePriceMapper(geometry, barMs).timeForX(tap.x)
                                    val anchor = DrawingAnchor(anchorTime, geometry.priceForY(tap.y))
                                    val next = pendingAnchors + anchor
                                    if (next.size >= tool.requiredAnchors) {
                                        pendingAnchors = emptyList()
                                        val created = controller.addDrawing(paneIndex, tool, next)
                                        if (created == null) pendingAnchors = emptyList()
                                    } else {
                                        pendingAnchors = next
                                    }
                                    return@detectTapGestures
                                }
                                val mapper = ChartTimePriceMapper(geometry, barMs)
                                val hit = DrawingHitTester.hitTest(controller.drawingObjects(paneIndex), mapper, tap.x, tap.y, plot = geometry.plot)
                                when (hit) {
                                    is DrawingHit.Handle -> controller.selectDrawing(paneIndex, hit.objectId)
                                    is DrawingHit.Body -> controller.selectDrawing(paneIndex, hit.objectId)
                                    null -> controller.selectDrawing(paneIndex, null)
                                }
                                if (absIndex != null) {
                                    controller.setCrosshair(paneIndex, absIndex)
                                    crosshairY = tap.y
                                }
                            }
                        }
                        .pointerInput(paneIndex, pane.instrumentId, pane.timeframeLabel, total, state.activeDrawingTool) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                if (activeTool != null) return@detectTransformGestures
                                val barWidth = (size.width.toFloat() - 54f).coerceAtLeast(60f) / viewport.visibleCount.coerceAtLeast(1)
                                val bars = (pan.x / barWidth.coerceAtLeast(1f)).roundToInt()
                                if (bars != 0) controller.panViewport(paneIndex, pane, total, -bars)
                                if (abs(zoom - 1f) > 0.01f) controller.zoomViewport(paneIndex, pane, total, 1.0 / zoom)
                                controller.setCrosshair(paneIndex, null)
                                crosshairY = null
                            }
                        },
                ) {
                    if (size.width <= 0f || size.height <= 0f) return@Canvas
                    FotPerfTrace.trace("FotChartDraw") {
                    val subCount = indicatorComputations.count { comp -> comp.result.outputs.any { it.pane == IndicatorPane.SEPARATE_PANE } }.coerceAtMost(3)
                    val built = buildPaneLayout(
                        canvasW = size.width,
                        canvasH = size.height,
                        displayCandles = displayCandles,
                        viewport = viewport,
                        subCount = subCount,
                        showVolume = controller.isLayerVisible(ChartLayers.VOLUME) && pane.showVolume && pane.chartType.name != "RENKO",
                        padding = 0.05 * controller.priceStretch,
                    )
                    drawRect(colors.colorForToken(visual.backgroundColorToken))
                    if (built == null) {
                        drawLabel("Awaiting data", 16f, 30f, colors.textMuted, 12f * density * textScale)
                        return@trace
                    }
                    val layout = built.first
                    val geometry = built.second
                    val plot = geometry.plot
                    val mapper = ChartTimePriceMapper(geometry, barMs)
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

                    // Grid + price axis
                    if (visual.showGrid && controller.isLayerVisible(ChartLayers.GRID)) {
                        val gridColor = colors.chartGrid.copy(alpha = 0.6f)
                        val gridSteps = 5
                        for (i in 0..gridSteps) {
                            val y = plot.top + (plot.height * i / gridSteps)
                            drawLine(gridColor, Offset(plot.left, y), Offset(plot.right, y), strokeWidth = 1f)
                            if (visual.showAxes) {
                                val price = geometry.priceForY(y)
                                drawLabel(
                                    formatPrice(price, precision),
                                    plot.right + 4f * density,
                                    (y + 3f * density).coerceIn(plot.top + 8f, plot.bottom),
                                    colors.textMuted,
                                    9.5f * density * textScale,
                                )
                            }
                        }
                        val vLines = 5
                        val tfMinutes = pane.timeframe().minutes
                        var previousLabelEpoch: Long? = null
                        for (i in 0..vLines) {
                            val x = plot.left + plot.width * i / vLines
                            drawLine(gridColor.copy(alpha = 0.35f), Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = 1f)
                            val idx = geometry.visibleIndexAtX(x) ?: continue
                            val candle = geometry.candles.getOrNull(idx) ?: continue
                            if (visual.showAxes) {
                                val label = ChartTime.axis(candle.openTimeEpochMs, previousLabelEpoch, tfMinutes)
                                previousLabelEpoch = candle.openTimeEpochMs
                                drawLabel(label, (x - 16f * density).coerceIn(plot.left, plot.right - 56f * density), plot.bottom + 15f * density, colors.textMuted, 9f * density * textScale)
                            }
                        }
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
                        drawLabel("VOL · ${controller.volumeSemanticsLabel(pane).take(34)}", volumePlot.left + 4f, volumePlot.top + 10f * density, colors.textMuted, 8.5f * density * textScale)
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
                                val meta = controller.indicatorMetadata(comp.config.indicatorId)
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
                    if (pane.chartType.name != "RENKO") {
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
                                        if (x1 >= plot.left && x0 <= plot.right) {
                                            val left = x0.coerceIn(plot.left, plot.right)
                                            val right = x1.coerceIn(left, plot.right)
                                            drawRect(scenarioColor.copy(alpha = 0.10f), Offset(left, min(yTop, yBottom)), Size((right - left).coerceAtLeast(4f), abs(yBottom - yTop).coerceAtLeast(2f)))
                                            drawRect(scenarioColor.copy(alpha = 0.55f), Offset(left, min(yTop, yBottom)), Size((right - left).coerceAtLeast(4f), abs(yBottom - yTop).coerceAtLeast(2f)), style = Stroke(1f, pathEffect = dashed()))
                                            drawLabel("${annotation.scenarioKind.label.take(22)} · ${annotation.confidenceLabel.take(18)}", left + 4f, min(yTop, yBottom) + 12f * density, scenarioColor, 8.5f * density * textScale)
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
                                        drawLine(color, Offset(x0, y), Offset(x1, y), strokeWidth = 1.4f, pathEffect = dashed())
                                        drawLabel("${annotation.levelKind.name} ${formatPrice(annotation.price, precision)}", (x1 - 96f * density).coerceIn(plot.left + 2f, plot.right - 100f * density), y - 3f * density, color, 8.5f * density * textScale)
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
                                        if (x1 - x0 >= 2f) {
                                            drawRect(color.copy(alpha = 0.08f), Offset(x0, min(yTop, yBottom)), Size(x1 - x0, abs(yBottom - yTop).coerceAtLeast(2f)))
                                            drawRect(color.copy(alpha = 0.6f), Offset(x0, min(yTop, yBottom)), Size(x1 - x0, abs(yBottom - yTop).coerceAtLeast(2f)), style = Stroke(1f, pathEffect = dashed()))
                                            drawLabel("${annotation.patternKind.name}${if (annotation.confirmed) "" else " provisional"}", x0 + 3f, min(yTop, yBottom) + 11f * density, color.copy(alpha = 0.9f), 8f * density * textScale)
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
                                if (x1 - x0 >= 1f) {
                                    drawRect(color.copy(alpha = 0.07f), Offset(x0, min(yTop, yBottom)), Size(x1 - x0, abs(yBottom - yTop).coerceAtLeast(2f)))
                                    drawRect(color.copy(alpha = 0.55f), Offset(x0, min(yTop, yBottom)), Size(x1 - x0, abs(yBottom - yTop).coerceAtLeast(2f)), style = Stroke(1f, pathEffect = dashed()))
                                    drawLabel(ev.kind.name, x0 + 2f, (min(yTop, yBottom) - 3f).coerceAtLeast(plot.top + 10f), color.copy(alpha = 0.9f), 8f * density * textScale)
                                }
                            }
                        }
                    }

                    // P2.3.1 institutional overlays (same chart canvas/geometry; never a second chart engine).
                    if (institutionalLayer != null && pane.chartType.name != "RENKO") {
                        drawInstitutionalChartLayer(geometry, plot, institutionalLayer, colors, density, textScale, precision)
                    }

                    // Strategy signal markers
                    if (trades.isNotEmpty() && controller.isLayerVisible(ChartLayers.STRATEGY_SIGNALS) && pane.chartType.name != "RENKO") {
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            trades.takeLast(30).forEach { trade ->
                                val entryX = geometry.xForAbsoluteIndex(trade.entryIndex)
                                val exitX = geometry.xForAbsoluteIndex(trade.exitIndex)
                                if (entryX != null) {
                                    val y = geometry.yForPrice(trade.entryPrice)
                                    val up = trade.direction == Direction.LONG
                                    val color = if (up) colors.bull else colors.bear
                                    val path = Path().apply {
                                        if (up) {
                                            moveTo(entryX, y - 2f); lineTo(entryX - 5f, y + 8f); lineTo(entryX + 5f, y + 8f)
                                        } else {
                                            moveTo(entryX, y + 2f); lineTo(entryX - 5f, y - 8f); lineTo(entryX + 5f, y - 8f)
                                        }
                                        close()
                                    }
                                    drawPath(path, color)
                                }
                                if (exitX != null) {
                                    drawCircle(colors.textSecondary, radius = 3f * density, center = Offset(exitX, geometry.yForPrice(trade.exitPrice)))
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
                                    drawLabel("RISK STOP ${formatPrice(level, precision)}", plot.right - 118f * density, y - 3f * density, colors.danger, 8f * density * textScale)
                                }
                            }
                            scenario?.takeProfitZones?.forEach { zone ->
                                val y = geometry.yForPrice(zone.lower)
                                if (y in plot.top..plot.bottom) {
                                    drawLine(colors.bull.copy(alpha = 0.85f), Offset(plot.left + plot.width * 0.6f, y), Offset(plot.right, y), strokeWidth = 1.4f, pathEffect = dashed())
                                    drawLabel("TARGET ${formatPrice(zone.lower, precision)}", plot.right - 118f * density, y - 3f * density, colors.bull, 8f * density * textScale)
                                }
                            }
                        }
                    }

                    // Drawings
                    if (controller.isLayerVisible(ChartLayers.DRAWINGS)) {
                        clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                            objects.forEach { obj ->
                                drawDrawingObject(geometry, mapper, obj, colors, visual.textScale, selected = obj.id == selectedDrawingId)
                            }
                            pendingAnchors.forEach { anchor ->
                                val x = mapper.xForAnchor(anchor.timeMs)
                                val y = mapper.yForPrice(anchor.price)
                                drawCircle(colors.primary, radius = 4f * density, center = Offset(x, y))
                                drawLine(colors.primary, Offset(x, y), Offset(x, plot.bottom), strokeWidth = 1f, pathEffect = dashed())
                            }
                        }
                    }

                    // Crosshair
                    if (crosshairIndex != null && geometry.xForAbsoluteIndex(crosshairIndex) != null) {
                        val x = geometry.xForAbsoluteIndex(crosshairIndex)!!
                        val crossColor = colors.chartCrosshair
                        drawLine(crossColor, Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = 1f, pathEffect = dashed())
                        val cy = crosshairY
                        if (cy != null && cy in plot.top..plot.bottom) {
                            drawLine(crossColor.copy(alpha = 0.7f), Offset(plot.left, cy), Offset(plot.right, cy), strokeWidth = 1f, pathEffect = dashed())
                            drawLabel(formatPrice(geometry.priceForY(cy), precision), plot.right + 4f * density, cy - 4f * density, colors.textPrimary, 9.5f * density * textScale)
                        }
                        val candle = geometry.candleAt(crosshairIndex)
                        if (candle != null) {
                            drawLabel(ChartTime.crosshair(candle.openTimeEpochMs, pane.timeframe().minutes), (x - 28f * density).coerceIn(plot.left, plot.right - 72f * density), plot.bottom + 15f * density, colors.textPrimary, 9f * density * textScale)
                        }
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
                                    "${comp.result.name} ${output.label.take(12)} ${"%.2f".format(Locale.US, lastValue)}",
                                    subPlot.left + 4f * density,
                                    subPlot.top + 11f * density,
                                    color,
                                    8.5f * density * textScale,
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
                            8f * density * textScale,
                        )
                    }
                    }
                }
            }

            if (showHeader && !controller.tableMode) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 6.dp, top = 4.dp, end = 6.dp)
                        .background(colors.surface.copy(alpha = 0.78f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${pane.instrumentId} · ${pane.timeframeLabel} · ${pane.chartType.label}",
                        color = colors.textPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("terminal_pane_header_$paneIndex"),
                    )
                    if (paneIndex == state.activePaneIndex) {
                        Text("  ACTIVE", color = colors.primary, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 60.dp, top = 4.dp)
                        .background(colors.canvas.copy(alpha = 0.72f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FotBadge(
                        text = snapshot.statusBadge,
                        tone = if (snapshot.isSynthetic) FotTone.WARNING else FotTone.NEUTRAL,
                    )
                }
            }

            if (crosshairCandle != null && !controller.tableMode) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 6.dp, bottom = 24.dp)
                        .background(colors.surface.copy(alpha = 0.86f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("terminal_inspector_$paneIndex"),
                ) {
                    val idxLabel = "Bar ${crosshairIndex + 1}/${displayCandles.size}"
                    Text(
                        "$idxLabel  O ${formatPrice(crosshairCandle.open, precision)}  H ${formatPrice(crosshairCandle.high, precision)}  L ${formatPrice(crosshairCandle.low, precision)}  C ${formatPrice(crosshairCandle.close, precision)}",
                        color = colors.textPrimary,
                        fontSize = 9.sp,
                    )
                    if (crosshairIndicators.isNotEmpty()) {
                        Text(
                            crosshairIndicators.joinToString("  ·  ") + "  ·  Bid/Ask: not provided by synthetic feed",
                            color = colors.textSecondary,
                            fontSize = 8.5.sp,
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
): Pair<PaneLayout, ChartGeometry>? {
    val axisWidth = 54f
    val axisHeight = 20f
    val right = (canvasW - axisWidth).coerceAtLeast(80f)
    val bottom = (canvasH - axisHeight).coerceAtLeast(80f)
    val subHeight = if (subCount > 0) ((canvasH * 0.20f).coerceAtLeast(44f).coerceAtMost(canvasH * 0.26f)) else 0f
    val volumeHeight = if (showVolume) (canvasH * 0.11f).coerceAtLeast(26f).coerceAtMost(56f) else 0f
    val priceBottom = (bottom - subCount * subHeight - volumeHeight - 2f).coerceAtLeast(48f)
    val pricePlot = ChartPlot(left = 2f, top = 22f, right = right, bottom = priceBottom)
    val base = ChartGeometry.build(displayCandles, viewport, pricePlot, PriceScale.LINEAR, paddingFraction = padding) ?: return null
    val geometry = ChartGeometry(base.plot, base.candles, base.firstIndex, base.priceLow, base.priceHigh, base.barWidth, PriceScale.LINEAR)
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
    )
    return layout to geometry
}

private fun dashed(): PathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)

private fun paletteColor(colors: FotColors, index: Int): Color = when (index % 5) {
    0 -> colors.primary
    1 -> colors.info
    2 -> colors.warning
    3 -> colors.bull
    4 -> colors.bear
    else -> colors.textSecondary
}

private fun DrawScope.drawLabel(text: String, x: Float, y: Float, color: Color, textPx: Float) {
    if (size.width <= 4f || size.height <= 10f) return
    val paint = Paint().apply {
        this.color = color.toArgb()
        textSize = textPx
        isAntiAlias = true
    }
    val textWidth = paint.measureText(text)
    val clampedX = x.coerceIn(2f, (size.width - textWidth - 2f).coerceAtLeast(2f))
    val maxY = (size.height - 2f).coerceAtLeast(8f)
    drawContext.canvas.nativeCanvas.drawText(text, clampedX, y.coerceIn(8f, maxY), paint)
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
    density: Float,
    textScale: Float,
    precision: Int,
) {
    val chart = com.fot.core.designsystem.theme.LegacyInstitutionalTokens.chart
    fun style(layerId: String): InstitutionalOverlayStyle? = layer.overlays.firstOrNull { it.layerId == layerId && it.enabled }
    val labelPx = 8f * density * textScale
    clipRect(plot.left, plot.top, plot.right, plot.bottom) {
        // 1. Liquidity heat bands (observed DOM only; nothing drawn when DOM unavailable).
        style("liquidity_heatmap")?.let { st ->
            layer.heatBands.forEach { band: ChartHeatBand ->
                val y = geometry.yForPrice(band.price.toDouble())
                if (y in plot.top..plot.bottom) {
                    val width = plot.width * 0.20f * band.depthFraction.toFloat().coerceIn(0.08f, 1f)
                    val tint = if (band.side == AggressorSide.SELL) chart.heatmapAsk else chart.heatmapBid
                    val alpha = (st.opacity * (0.12f + 0.38f * band.depthFraction.toFloat())).coerceIn(0f, 0.65f)
                    drawRect(tint.copy(alpha = alpha), Offset(plot.right - width, y - 2.5f * density), Size(width, 5f * density))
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
                val cellHeight = if (detailed) 9f * density else 4f * density
                val maxTotal = cells.maxOfOrNull { it.bidVolume.add(it.askVolume).add(it.delta.abs()).toDouble() }?.coerceAtLeast(1e-9) ?: 1.0
                cells.forEach { cell: ChartFootprintCell ->
                    val y = geometry.yForPrice(cell.price.toDouble())
                    if (y < plot.top - cellHeight || y > plot.bottom + cellHeight) return@forEach
                    val total = cell.bidVolume.add(cell.askVolume).toDouble()
                    val weight = (total / maxTotal).toFloat().coerceIn(0.08f, 1f)
                    val approximation = cell.approximation
                    val bidColor = if (approximation) chart.grid else chart.footprintBidBackground
                    val askColor = if (approximation) chart.grid else chart.footprintAskBackground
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
                        drawLabel(cell.bidVolume.stripTrailingZeros().toPlainString(), x - halfWidth + 2f * density, y + 3f * density, chart.bid.copy(alpha = 0.95f), 7f * density * textScale)
                        drawLabel(cell.askVolume.stripTrailingZeros().toPlainString(), x + 2f * density, y + 3f * density, chart.ask.copy(alpha = 0.95f), 7f * density * textScale)
                    } else if (detailed && approximation) {
                        drawLabel("approx", x - 14f * density, y + 3f * density, colors.textMuted, 6.5f * density * textScale)
                    }
                }
            }
        }

        // 3. CVD strip (auto-scaled in a reserved strip) and VWAP on the price scale.
        style("cvd_vwap")?.let { st ->
            val vwapColor = parseOverlayColor(st.colorHex, chart.vwap)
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
                    if (y in plot.top..plot.bottom) drawLabel("VWAP", (x - 18f * density).coerceIn(plot.left, plot.right - 30f * density), y - 4f * density, vwapColor.copy(alpha = st.opacity), labelPx)
                }
            }
            if (layer.cvd.size >= 2) {
                val stripBottom = plot.bottom - 2f * density
                val stripTop = plot.bottom - plot.height * 0.18f
                val minV = layer.cvd.minOf { it.value }
                val maxV = layer.cvd.maxOf { it.value }
                val span = (maxV - minV).takeIf { it > 1e-12 } ?: 1.0
                val path = Path()
                var started = false
                layer.cvd.forEach { point: ChartCurvePoint ->
                    val x = geometry.xForAbsoluteIndex(point.barIndex) ?: return@forEach
                    val norm = ((point.value - minV) / span).coerceIn(0.0, 1.0).toFloat()
                    val y = stripBottom - norm * (stripBottom - stripTop)
                    if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
                }
                if (started) drawPath(path, chart.cvd.copy(alpha = st.opacity * 0.9f), style = Stroke(width = (st.thicknessDp * density).coerceAtLeast(1f), cap = StrokeCap.Round))
                drawLabel("CVD auto-scaled (side-classified flow)", plot.left + 4f * density, stripTop + 8f * density, chart.cvd.copy(alpha = st.opacity * 0.85f), 7f * density * textScale)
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
                val dotted = when (line.kind) { "VAH", "VAL", "HVN", "LVN", "SESSION_HIGH", "SESSION_LOW" -> true; else -> false }
                val stroke = (if (line.kind == "POC") st.thicknessDp * 1.35f else st.thicknessDp) * density
                val alpha = (st.opacity * if (dotted) 0.75f else 0.95f).coerceIn(0f, 1f)
                drawLine(color.copy(alpha = alpha), Offset(plot.left, y), Offset(plot.right, y), strokeWidth = stroke.coerceAtLeast(1f), pathEffect = if (dotted) dashed() else null)
                val levelText = if (line.kind == "POC" || line.kind == "VAH" || line.kind == "VAL") "${line.source} ${line.kind} ${formatPrice(line.price.toDouble(), precision)}" else "${line.source} ${line.kind} ${formatPrice(line.price.toDouble(), precision)}"
                drawLabel(levelText.take(24), plot.left + 4f * density, (y - 3f * density).coerceAtLeast(plot.top + 9f * density), color.copy(alpha = alpha), 7.5f * density * textScale)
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
                drawLabel(marker.label, (x + radius + 2f * density).coerceAtMost(plot.right - 54f * density), (y - radius).coerceAtLeast(plot.top + 9f * density), color.copy(alpha = st.opacity), labelPx)
            }
            layer.markers.filter { it.kind == "FOREX_PROXY" }.takeLast(8).forEach { marker: ChartTradeMarker ->
                val x = geometry.xForAbsoluteIndex(marker.barIndex) ?: return@forEach
                val y = geometry.yForPrice(marker.price.toDouble())
                if (y !in plot.top..plot.bottom) return@forEach
                val w = 6f * density
                drawRect(colors.warning.copy(alpha = st.opacity * 0.8f), Offset(x - w / 2f, y - w / 2f), Size(w, w), style = Stroke(1.2f * density))
                drawLabel("PROXY", (x + w).coerceAtMost(plot.right - 36f * density), y + 3f * density, colors.warning.copy(alpha = st.opacity * 0.9f), 6.8f * density * textScale)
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
                drawLabel(marker.label.take(26), (x - 16f * density).coerceIn(plot.left, plot.right - 80f * density), y, tint.copy(alpha = st.opacity * 0.9f), 6.8f * density * textScale)
            }
        }
    }
}

private fun DrawScope.drawDrawingObject(
    geometry: ChartGeometry,
    mapper: ChartTimePriceMapper,
    obj: DrawingObject,
    colors: FotColors,
    textScale: Float,
    selected: Boolean,
) {
    if (obj.hidden) return
    val color = colors.colorForToken(obj.style.colorToken)
    val stroke = obj.style.lineWidth * density
    val fill = color.copy(alpha = obj.style.fillAlpha.coerceIn(0.03f, 0.5f))
    val plot = geometry.plot
    fun pt(anchor: DrawingAnchor): Offset = Offset(mapper.xForAnchor(anchor.timeMs), mapper.yForPrice(anchor.price))
    fun label(text: String, at: Offset, tint: Color = color) {
        if (text.isBlank()) return
        drawLabel(text, at.x + 4f * density, at.y - 4f * density, tint, 9f * density * textScale)
    }
    val a = obj.anchors.getOrNull(0)?.let(::pt)
    val b = obj.anchors.getOrNull(1)?.let(::pt)
    val c = obj.anchors.getOrNull(2)?.let(::pt)

    when (obj.tool) {
        DrawingTool.HORIZONTAL_LINE -> if (a != null) {
            drawLine(color, Offset(plot.left, a.y), Offset(plot.right, a.y), strokeWidth = stroke, pathEffect = dashed())
            label(obj.label.ifBlank { obj.anchors[0].price.let { "%.5f".format(Locale.US, it) } }, Offset(plot.left, a.y))
        }
        DrawingTool.VERTICAL_LINE -> if (a != null) {
            drawLine(color, Offset(a.x, plot.top), Offset(a.x, plot.bottom), strokeWidth = stroke, pathEffect = dashed())
            label(obj.label, Offset(a.x, plot.top + 14f * density))
        }
        DrawingTool.TRENDLINE -> if (a != null && b != null) {
            drawLine(color, a, b, strokeWidth = stroke, cap = StrokeCap.Round)
            label(obj.label, a)
        }
        DrawingTool.EXTENDED_LINE, DrawingTool.RAY -> if (a != null && b != null) {
            val dx = b.x - a.x
            val dy = b.y - a.y
            if (abs(dx) < 0.01f) {
                drawLine(color, Offset(a.x, plot.top), Offset(a.x, plot.bottom), strokeWidth = stroke)
            } else {
                val tLeft = (plot.left - a.x) / dx
                val tRight = (plot.right - a.x) / dx
                val (t0, t1) = if (dx > 0) tLeft to tRight else tRight to tLeft
                val startT = if (obj.tool == DrawingTool.RAY) max(t0, 0f) else t0
                if (t1 >= startT) {
                    drawLine(color, Offset(a.x + dx * startT, a.y + dy * startT), Offset(a.x + dx * t1, a.y + dy * t1), strokeWidth = stroke)
                }
            }
            label(obj.label, a)
        }
        DrawingTool.PARALLEL_CHANNEL -> if (a != null && b != null && c != null) {
            val a2 = Offset(c.x, c.y)
            val b2 = Offset(c.x + (b.x - a.x), c.y + (b.y - a.y))
            val channel = Path().apply {
                moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(b2.x, b2.y); lineTo(a2.x, a2.y); close()
            }
            drawPath(channel, fill)
            drawLine(color, a, b, strokeWidth = stroke)
            drawLine(color, a2, b2, strokeWidth = stroke)
            drawLine(color.copy(alpha = 0.5f), a, a2, strokeWidth = 1f, pathEffect = dashed())
            label(obj.label, a)
        }
        DrawingTool.RECTANGLE, DrawingTool.PRICE_ZONE -> if (a != null && b != null) {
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
            drawLine(color.copy(alpha = 0.5f), a, b, strokeWidth = 1f)
            obj.fibLevels.forEach { level ->
                val price = obj.anchors[0].price + (obj.anchors[1].price - obj.anchors[0].price) * level
                val y = geometry.yForPrice(price)
                drawLine(color.copy(alpha = 0.85f), Offset(left, y), Offset(extendRight, y), strokeWidth = 1f)
                drawLabel("${"%.3f".format(Locale.US, level)}  ${"%.5f".format(Locale.US, price)}", left + 3f * density, y - 2f * density, color, 8f * density * textScale)
            }
            label(obj.label, Offset(left, min(a.y, b.y)))
        }
        DrawingTool.FIBONACCI_FAN -> if (a != null && b != null) {
            obj.fibLevels.forEach { level ->
                val end = Offset(a.x + (b.x - a.x) * level.toFloat(), a.y + (b.y - a.y) * level.toFloat())
                drawLine(color.copy(alpha = 0.8f), a, end, strokeWidth = 1f)
            }
            drawLine(color, a, b, strokeWidth = stroke)
            label(obj.label, a)
        }
        DrawingTool.TEXT_ANNOTATION -> if (a != null) {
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
            drawRect(colors.danger.copy(alpha = 0.14f), Offset(left, riskRectTop), Size(rightEdge - left, riskRectBottom - riskRectTop))
            drawRect(colors.bull.copy(alpha = 0.14f), Offset(left, rewardRectTop), Size(rightEdge - left, rewardRectBottom - rewardRectTop))
            drawLine(colors.info, Offset(left, a.y), Offset(rightEdge, a.y), strokeWidth = stroke)
            drawLine(colors.danger, Offset(left, b.y), Offset(rightEdge, b.y), strokeWidth = 1f, pathEffect = dashed())
            drawLine(colors.bull, Offset(left, c.y), Offset(rightEdge, c.y), strokeWidth = 1f, pathEffect = dashed())
            val reward = abs(c.y - a.y)
            val risk = abs(b.y - a.y).coerceAtLeast(1f)
            drawLabel("${if (longSide) "LONG" else "SHORT"} R:R ${"%.2f".format(Locale.US, reward / risk)}", left + 4f * density, a.y - 4f * density, colors.textPrimary, 8.5f * density * textScale)
            label(obj.label, Offset(left, min(riskRectTop, rewardRectTop)))
        }
        DrawingTool.MEASUREMENT -> if (a != null && b != null) {
            drawLine(color, a, b, strokeWidth = stroke, pathEffect = dashed())
            val delta = obj.anchors[1].price - obj.anchors[0].price
            val pct = if (obj.anchors[0].price != 0.0) delta / obj.anchors[0].price * 100.0 else 0.0
            val bars = (obj.anchors[1].timeMs - obj.anchors[0].timeMs) / 3_600_000L
            drawLabel("Δ ${"%.5f".format(Locale.US, delta)} (${"%.2f".format(Locale.US, pct)}%) · ${abs(bars)}h", min(a.x, b.x), min(a.y, b.y) - 6f * density, colors.textPrimary, 8.5f * density * textScale)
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
    val last = candles.takeLast(30)
    val startIndex = candles.size - last.size
    val firstIndicator = indicators.firstOrNull()
    Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
        Text(
            "Chart table alternative · ${pane.instrumentId} ${pane.timeframeLabel} · Synthetic demo data (not live)",
            color = colors.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "Time (UTC)   O / H / L / C${if (firstIndicator != null) "   ${firstIndicator.result.name}" else ""}",
            color = colors.textMuted,
            fontSize = 9.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
        )
        last.forEachIndexed { i, c ->
            val absolute = startIndex + i
            val ind = firstIndicator?.result?.outputs?.firstOrNull()?.values?.getOrNull(absolute)
            Text(
                "${com.fot.core.marketdata.MarketDataService.formatUtc(c.openTimeEpochMs).take(16)}  " +
                    "${formatPrice(c.open, precision)} / ${formatPrice(c.high, precision)} / ${formatPrice(c.low, precision)} / ${formatPrice(c.close, precision)}" +
                    (if (ind != null) "   ${"%.2f".format(Locale.US, ind)}" else ""),
                color = if (c.close >= c.open) colors.bull else colors.bear,
                fontSize = 8.8.sp,
                modifier = Modifier.testTag("terminal_table_row_$i"),
            )
        }
    }
}
