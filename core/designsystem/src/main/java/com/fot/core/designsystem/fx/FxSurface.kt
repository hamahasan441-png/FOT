package com.fot.core.designsystem.fx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.theme.FotTheme

/** The ground of a screen. */
@Composable
fun Modifier.fotCanvas(): Modifier = background(FotTheme.tokens.colors.canvas)

/** A bar of the shell: a flat surface with a thin line on the side of the content. */
@Composable
fun Modifier.fotBar(lineAtBottom: Boolean): Modifier {
    val c = FotTheme.tokens.colors
    return drawBehind {
        val line = 1.dp.toPx()
        drawRect(c.surface)
        drawRect(c.borderSubtle, Offset(0f, if (lineAtBottom) size.height - line else 0f), Size(size.width, line))
    }
}

/** A flat surface with a thin edge. [tint] colours it, [edge] is the colour of its edge. */
@Composable
fun Modifier.fotSurface(radius: Dp = FotTheme.tokens.radius.panel, raised: Boolean = false, tint: Color? = null, edge: Color? = null): Modifier {
    val c = FotTheme.tokens.colors
    val shape = RoundedCornerShape(radius)
    return background(if (raised) c.surfaceRaised else c.surface, shape)
        .then(if (tint != null) Modifier.background(tint, shape) else Modifier)
        .border(1.dp, edge ?: c.borderSubtle, shape)
}

/** The surface of the one main action of a place. */
@Composable
fun Modifier.fotAccentSurface(radius: Dp = FotTheme.tokens.radius.control): Modifier = background(FotTheme.tokens.colors.accent, RoundedCornerShape(radius))
