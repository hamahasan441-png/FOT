package com.fot.feature.workspace.terminal

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import com.fot.core.charts.layout.SubPaneScale
import com.fot.core.designsystem.fx.drawGlow
import com.fot.core.designsystem.fx.drawSpark
import com.fot.core.designsystem.fx.rememberFxOnce
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.indicators.IndicatorOutput
import com.fot.core.indicators.IndicatorPane
import com.fot.core.indicators.IndicatorResult
import com.fot.core.model.Candle
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The newest values of an indicator on the market of the chart. [price] is the close behind lines that belong to the prices. */
internal class IndicatorSketch(val lines: List<List<Double?>>, val price: List<Double?>?) {
    companion object {
        const val BARS = 72

        /** Null when no value is known yet. [candles] ends at the last bar that the chart shows, so a replay reads no later value. */
        fun of(result: IndicatorResult, candles: List<Candle>): IndicatorSketch? {
            val from = candles.size - BARS
            fun last(values: List<Double?>) = List(BARS) { values.getOrNull(from + it)?.takeIf(Double::isFinite) }
            val over = result.outputs.filter { it.pane == IndicatorPane.OVERLAY }
            // Lines with a scale of their own cannot stand together, so the first one stands for them.
            val shown = over.ifEmpty { result.outputs.filterNot { it.ownScale }.ifEmpty { result.outputs.take(1) } }.map { last(it.values) }.filter { line -> line.any { it != null } }
            return if (shown.isEmpty()) null else IndicatorSketch(shown, if (over.isEmpty()) null else List(BARS) { candles.getOrNull(from + it)?.close })
        }
    }
}

/** A value of this line for a text: a price with the decimals of its market, any other number with a few digits that count. */
internal fun IndicatorOutput.shortValue(value: Double, precision: Int): String = when {
    pane == IndicatorPane.OVERLAY -> formatPrice(value, precision)
    abs(value) >= 100 -> fixed(value, 1)
    abs(value) >= 1 -> fixed(value, 2)
    else -> fixed(value, 5)
}

/** Draws a sketch from left to right, once. The texts beside it say what it is. */
@Composable
internal fun IndicatorSketchView(sketch: IndicatorSketch?, colorToken: String, modifier: Modifier = Modifier) {
    val t = FotTheme.tokens
    val colors = t.legacyColors
    val drawn = rememberFxOnce(sketch != null, t.fx.time.revealMs, atStart = true)
    Spacer(modifier.height(t.fx.size.sparkline).drawWithCache {
        val beam = t.fx.size.beam.toPx()
        val scale = sketch?.let { SubPaneScale.of(it.lines + listOfNotNull(it.price), 0 until IndicatorSketch.BARS) }
        val step = size.width / IndicatorSketch.BARS
        fun x(i: Int) = (i + 0.5f) * step
        fun path(values: List<Double?>) = Path().also { p ->
            var open = false
            values.forEachIndexed { i, v ->
                if (v == null || scale == null) { open = false; return@forEachIndexed }
                val y = scale.y(v, 0f, size.height)
                if (open) p.lineTo(x(i), y) else { p.moveTo(x(i), y); open = true }
            }
        }
        val price = sketch?.price?.let(::path)
        val lines = sketch?.lines.orEmpty().mapIndexed { i, values -> path(values) to if (i == 0) colors.colorForToken(colorToken) else paletteColor(colors, i) }
        val end = sketch?.lines?.firstOrNull()?.lastOrNull()?.let { v -> scale?.let { Offset(x(IndicatorSketch.BARS - 1), it.y(v, 0f, size.height)) } }
        val thin = Stroke(beam * 0.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val line = Stroke(beam, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind {
            if (sketch == null) return@onDrawBehind drawLine(t.colors.borderSubtle, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), beam * 0.6f)
            val done = drawn.value
            clipRect(right = size.width * done) {
                if (price != null) drawPath(price, t.colors.textMuted.copy(alpha = 0.55f), style = thin)
                lines.forEach { (path, color) -> drawGlow(path, color, beam, 0.7f * t.fx.light); drawPath(path, color, style = line) }
            }
            if (end != null && t.fx.lit && done >= 1f) drawSpark(end, beam, lines.first().second, t.fx.star, 0.8f)
        }
    })
}

/** Sketches of all indicators on the bars of the chart, one after the other and away from the main thread. */
@Composable
internal fun rememberSketches(controller: TerminalController): Map<String, IndicatorSketch> {
    val pane = controller.state.activePane()
    val candles = controller.candlesFor(controller.state.activePaneIndex, pane)
    val found = remember(pane.instrumentId, pane.timeframeLabel) { mutableStateMapOf<String, IndicatorSketch>() }
    // A new bar brings new values. A price that moves inside the last bar does not.
    LaunchedEffect(found, candles.size, candles.lastOrNull()?.openTimeEpochMs) {
        val bars = candles.takeLast(HISTORY)
        for (meta in controller.availableIndicators()) {
            withContext(Dispatchers.Default) { controller.tryIndicator(meta.id, bars)?.let { IndicatorSketch.of(it, bars) } }?.let { found[meta.id] = it }
        }
    }
    return found
}

/** Enough bars for the warm-up of long averages. */
private const val HISTORY = 420
