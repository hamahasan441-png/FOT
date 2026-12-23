package com.fot.core.designsystem.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.theme.FotTheme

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
