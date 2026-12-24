package com.fot.core.designsystem.chart

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.charts.ink.InkPath
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.color
import com.fot.core.designsystem.fx.drawGlow
import com.fot.core.designsystem.fx.drawInk
import com.fot.core.designsystem.fx.drawSpark
import com.fot.core.designsystem.fx.rememberFxOnce
import com.fot.core.designsystem.fx.toPath
import com.fot.core.designsystem.theme.FotTheme

/** The form of a pattern, oldest value first, without prices and times. A light writes it once. */
@Composable
fun FotShapePicture(values: List<Double>, description: String, modifier: Modifier = Modifier, tone: FotTone = FotTone.INFO) {
    if (values.size < 2) return
    val fx = FotTheme.tokens.fx
    val color = tone.color()
    val run = rememberFxOnce(values, fx.time.penMs, atStart = true)
    Spacer(modifier.height(fx.size.sparkline).semantics { contentDescription = description }.drawWithCache {
        val width = fx.size.beam.toPx()
        // The light around the line needs room at the edges.
        val edge = width * 3f
        val low = values.min()
        val span = (values.max() - low).takeIf { it > 0.0 } ?: 1.0
        val line = InkPath(FloatArray(values.size * 2) { i ->
            if (i % 2 == 0) edge + (size.width - 2 * edge) * (i / 2) / (values.size - 1)
            else size.height - edge - ((values[i / 2] - low) / span * (size.height - 2 * edge)).toFloat()
        })
        onDrawBehind {
            val part = run.value
            val piece = line.piece(0f, part) ?: return@onDrawBehind
            drawGlow(piece.toPath(), color, width, fx.light)
            drawInk(piece, color, width)
            if (fx.lit) drawSpark(Offset(line.x(part), line.y(part)), width, color, fx.star, 0.9f)
        }
    })
}
