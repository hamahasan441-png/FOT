package com.fot.core.designsystem.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.charts.ChartMath
import com.fot.core.charts.ChartOverlay
import com.fot.core.charts.ChartSeries
import com.fot.core.charts.OverlayKind
import com.fot.core.common.FotLabels
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.Candle
import com.fot.core.model.FotFormat

/**
 * Renderer-neutral candlestick preview drawn on a Compose Canvas.
 * It is NOT a chart renderer selection (D13-05 remains UNDECIDED). It shows synthetic candles,
 * draws bullish bodies filled and bearish bodies outlined so direction is not colour-only, and
 * exposes a text alternative. The real renderer arrives in Phase 4 after the owner decides.
 */
@Composable
fun FotCandlePreview(
    series: ChartSeries,
    modifier: Modifier = Modifier,
    overlays: List<ChartOverlay> = emptyList(),
    maxBars: Int = 64,
    showCaption: Boolean = true,
    chartHeight: Dp = 220.dp,
) {
    val colors = FotTheme.tokens.colors
    val chart = FotTheme.tokens.chart
    val visible = if (series.candles.size > maxBars) series.candles.takeLast(maxBars) else series.candles
    val range = ChartMath.priceRange(visible)
    val priceText = if (range != null) {
        "${FotFormat.price(range.start, 4)} – ${FotFormat.price(range.endInclusive, 4)}"
    } else {
        "No price range"
    }
    val summary = if (visible.isEmpty()) {
        "Demo chart preview with no data."
    } else {
        "Demo candlestick preview, ${visible.size} synthetic bars for ${series.instrumentId.value} ${series.timeframe.label}. " +
            "Last close ${visible.last().close}. " +
            "Not a live chart. Renderer undecided."
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .clip(RoundedCornerShape(FotRadii.card))
                .background(colors.surface)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(FotRadii.card))
                .testTag("candle_preview")
                .semantics { contentDescription = summary },
        ) {
            if (visible.isEmpty() || range == null) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(FotSpacing.md),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("No data for this instrument / timeframe", style = MaterialTheme.typography.titleSmall, color = colors.textSecondary)
                    Spacer(Modifier.height(4.dp))
                    Text("Choose another demo instrument or timeframe.", style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
                }
            } else {
                Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp)) {
                    val w = size.width
                    val h = size.height
                    val lo = range.start
                    val hi = range.endInclusive
                    val span = (hi - lo).takeIf { it > 0.0 } ?: 1.0
                    fun yOf(price: Double): Float = (h - ((price - lo) / span * h)).toFloat()

                    // Grid: 4 horizontal lines.
                    for (i in 0..4) {
                        val y = h * i / 4f
                        drawLine(chart.grid, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                    }

                    val n = visible.size
                    val step = w / n
                    val bodyWidth = (step * 0.62f).coerceAtLeast(2f)
                    for (i in 0 until n) {
                        val c: Candle = visible[i]
                        val x = step * i + step / 2f
                        val bull = c.close >= c.open
                        val tone = if (bull) chart.upCandle else chart.downCandle
                        val wickWidth = (step * 0.10f).coerceAtLeast(1f)
                        drawLine(tone, Offset(x, yOf(c.high)), Offset(x, yOf(c.low)), strokeWidth = wickWidth)
                        val top = yOf(maxOf(c.open, c.close))
                        val bottom = yOf(minOf(c.open, c.close))
                        val bodyHeight = (bottom - top).coerceAtLeast(1.5f)
                        if (bull) {
                            // Bullish: filled body.
                            drawRoundRect(
                                color = tone,
                                topLeft = Offset(x - bodyWidth / 2f, top),
                                size = Size(bodyWidth, bodyHeight),
                                cornerRadius = CornerRadius(1.5f, 1.5f),
                            )
                        } else {
                            // Bearish: outlined body, so direction is readable without colour.
                            drawRoundRect(
                                color = tone,
                                topLeft = Offset(x - bodyWidth / 2f, top),
                                size = Size(bodyWidth, bodyHeight),
                                cornerRadius = CornerRadius(1.5f, 1.5f),
                                style = Stroke(width = 1.5f),
                            )
                        }
                    }

                    // Renderer-neutral overlays (entry / stop / take profit).
                    overlays.forEach { overlay ->
                        if (overlay.price in lo..hi) {
                            val tone = when (overlay.kind) {
                                OverlayKind.ENTRY -> colors.info
                                OverlayKind.STOP_LOSS -> colors.negative
                                OverlayKind.TAKE_PROFIT -> colors.positive
                                OverlayKind.SIGNAL -> colors.unknown
                                OverlayKind.SESSION -> chart.neutralData
                            }
                            val y = yOf(overlay.price)
                            drawLine(
                                color = tone,
                                start = Offset(0f, y),
                                end = Offset(w, y),
                                strokeWidth = 2f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f),
                            )
                        }
                    }
                }
                // Overlay labels in a readable legend row (no canvas text dependency).
                if (overlays.isNotEmpty()) {
                    Row(
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        overlays.forEach { overlay ->
                            FotBadge(
                                text = overlay.label,
                                tone = when (overlay.kind) {
                                    OverlayKind.ENTRY -> FotTone.INFO
                                    OverlayKind.STOP_LOSS -> FotTone.DANGER
                                    OverlayKind.TAKE_PROFIT -> FotTone.BULL
                                    else -> FotTone.UNKNOWN
                                },
                            )
                        }
                    }
                }
                FotBadge(
                    text = "PREVIEW · RENDERER UNDECIDED",
                    tone = FotTone.UNKNOWN,
                    modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                    icon = Icons.Filled.Info,
                )
            }
        }
        if (showCaption) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${series.sourceLabel} · ${FotLabels.CHART_RENDERER_UNDECIDED}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Demo range ", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                Icon(Icons.Filled.Info, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(3.dp))
                Text(priceText, style = FotTextStyles.numericSmall, color = colors.textSecondary)
            }
        }
    }
}

/** Tiny sparkline placeholder used in compact summary cards. Pure Canvas, no renderer library. */
@Composable
fun FotSparkline(
    values: List<Double>,
    modifier: Modifier = Modifier,
    tone: Color = FotTheme.tokens.colors.accent,
) {
    Canvas(modifier = modifier.semantics { contentDescription = "Sparkline preview (synthetic data)" }) {
        if (values.size < 2) return@Canvas
        val min = values.min()
        val max = values.max()
        val span = (max - min).takeIf { it > 0.0 } ?: 1.0
        val step = size.width / (values.size - 1)
        var prev = Offset(0f, (size.height - ((values[0] - min) / span * size.height)).toFloat())
        for (i in 1 until values.size) {
            val next = Offset(step * i, (size.height - ((values[i] - min) / span * size.height)).toFloat())
            drawLine(tone, prev, next, strokeWidth = 2f)
            prev = next
        }
    }
}
