package com.fot.core.designsystem.fx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.charts.ink.InkPath
import com.fot.core.charts.ink.Light
import com.fot.core.designsystem.theme.FotFxTokens
import com.fot.core.designsystem.theme.FotTheme

private const val STARS = 46
private const val VIOLET_LIGHT = 0.13f
private const val CYAN_LIGHT = 0.055f
private const val GOLD_LIGHT = 0.065f

/** The brightest places of the ground: the middle of each of its three lights. Text has to be readable there too. */
internal fun FotFxTokens.brightGrounds(canvas: Color): List<Color> =
    listOf(violet.copy(alpha = VIOLET_LIGHT), cyan.copy(alpha = CYAN_LIGHT), gold.copy(alpha = GOLD_LIGHT)).map { it.compositeOver(canvas) }

/** The ground of a screen: obsidian with three soft lights and a few still stars. Nothing in it moves. */
@Composable
fun Modifier.fotCanvas(): Modifier {
    val t = FotTheme.tokens
    val fx = t.fx
    if (!fx.lit) return background(t.colors.canvas)
    val ground = t.colors.canvas
    return drawWithCache {
        val far = maxOf(size.width, size.height)
        fun soft(color: Color, alpha: Float, x: Float, y: Float, reach: Float): Brush {
            val at = Offset(size.width * x, size.height * y)
            return Brush.radialGradient(listOf(color.copy(alpha = alpha), color.copy(alpha = alpha * 0.35f), color.copy(alpha = 0f)), at, (far * reach).coerceAtLeast(1f))
        }
        val lights = listOf(soft(fx.violet, VIOLET_LIGHT, 0.05f, 0f, 0.62f), soft(fx.cyan, CYAN_LIGHT, 1.05f, 0.4f, 0.5f), soft(fx.gold, GOLD_LIGHT, 0.45f, 1.08f, 0.55f))
        val dot = 0.6f * density
        onDrawBehind {
            drawRect(ground)
            lights.forEach { drawRect(it) }
            for (i in 0 until STARS) drawCircle(fx.star.copy(alpha = 0.05f + 0.16f * Light.spark(i, 3)), dot * (0.7f + Light.spark(i, 4)), Offset(size.width * Light.spark(i, 1), size.height * Light.spark(i, 2)))
        }
    }
}

/** A heading in metal: white at the top that turns to gold. */
@Composable
fun TextStyle.fotMetal(): TextStyle {
    val t = FotTheme.tokens
    return if (t.fx.lit) copy(brush = Brush.verticalGradient(listOf(t.fx.star, t.fx.goldBright, t.fx.gold))) else copy(color = t.colors.textPrimary)
}

/** A bar of the shell: glass, and a line of gold on the side of the content. A light runs on the line while [flows] moves from 0 to 1. */
@Composable
fun Modifier.fotBar(lineAtBottom: Boolean, flows: State<Float>? = null): Modifier {
    val t = FotTheme.tokens
    val fx = t.fx
    if (!fx.lit) return background(t.colors.surface)
    return drawWithCache {
        val line = 1.dp.toPx()
        val y = if (lineAtBottom) size.height - line else 0f
        val body = Brush.verticalGradient(listOf(fx.glassTop, fx.glassBottom))
        val metal = Brush.horizontalGradient(listOf(fx.goldDeep.copy(alpha = 0.15f), fx.gold.copy(alpha = 0.75f), fx.violet.copy(alpha = 0.6f), fx.goldDeep.copy(alpha = 0.1f)))
        onDrawBehind {
            drawRect(body)
            drawRect(metal, Offset(0f, y), Size(size.width, line))
            if (flows != null) {
                val reach = size.width * 0.22f
                val x = -reach + (size.width + 2f * reach) * flows.value
                val beam = fx.size.beam.toPx()
                drawRect(Brush.horizontalGradient(listOf(fx.violet.copy(alpha = 0f), fx.violet, fx.star, fx.cyan, fx.cyan.copy(alpha = 0f)), x - reach, x + reach), Offset(0f, y - if (lineAtBottom) beam else 0f), Size(size.width, line + beam))
            }
        }
    }
}

/** Glass over the ground: lighter at the top, with a thin edge that catches the light. [tint] colours it, [edge] is the colour of its edge. */
@Composable
fun Modifier.fotGlass(radius: Dp = FotTheme.tokens.radius.panel, raised: Boolean = false, tint: Color? = null, edge: Color? = null): Modifier {
    val fx = FotTheme.tokens.fx
    val top = if (raised) fx.raisedTop else fx.glassTop
    val bottom = if (raised) fx.raisedBottom else fx.glassBottom
    if (!fx.lit) {
        val shape = RoundedCornerShape(radius)
        return background(top, shape).then(if (tint != null) Modifier.background(tint, shape) else Modifier).border(1.dp, edge ?: fx.edgeTop, shape)
    }
    return drawWithCache {
        val r = CornerRadius(radius.toPx())
        val line = 1.dp.toPx()
        val body = Brush.verticalGradient(listOf(top, bottom))
        val rim = if (edge != null) Brush.linearGradient(listOf(edge, edge.copy(alpha = edge.alpha * 0.45f))) else fx.edgeBrush()
        val shine = Brush.horizontalGradient(listOf(fx.star.copy(alpha = 0f), fx.star.copy(alpha = 0.16f), fx.star.copy(alpha = 0f)))
        onDrawBehind {
            drawRoundRect(body, cornerRadius = r)
            if (tint != null) drawRoundRect(tint, cornerRadius = r)
            drawRoundRect(rim, Offset(line / 2f, line / 2f), Size(size.width - line, size.height - line), r, style = Stroke(line))
            if (size.width > 2f * r.x) drawRect(shine, Offset(r.x, line), Size(size.width - 2f * r.x, line))
        }
    }
}

/** A light draws a picture of results from left to right, once for each [key]. At the end the picture is whole and the light is out. */
@Composable
fun Modifier.fotUnveil(key: Any?): Modifier {
    val fx = FotTheme.tokens.fx
    val run = rememberFxOnce(key, fx.time.revealMs, atStart = true)
    return drawWithContent {
        val done = run.value
        if (done >= 1f) return@drawWithContent drawContent()
        val x = size.width * done
        clipRect(right = x) { this@drawWithContent.drawContent() }
        if (fx.lit) {
            val reach = fx.size.navLight.toPx()
            drawRect(Brush.horizontalGradient(listOf(fx.gold.copy(alpha = 0f), fx.gold.copy(alpha = 0.35f)), x - reach, x), Offset((x - reach).coerceAtLeast(0f), 0f), Size(minOf(reach, x), size.height))
            drawLine(fx.star, Offset(x, 0f), Offset(x, size.height), fx.size.beam.toPx())
        }
    }
}

/** Polished gold for the one main action of a place. A band of light crosses it once while [sheen] runs from 0 to 1. */
@Composable
fun Modifier.fotGold(radius: Dp = FotTheme.tokens.radius.control, sheen: State<Float>? = null): Modifier {
    val fx = FotTheme.tokens.fx
    if (!fx.lit) return background(FotTheme.tokens.colors.accent, RoundedCornerShape(radius))
    return drawWithCache {
        val r = CornerRadius(radius.toPx())
        val line = 1.dp.toPx()
        val body = Brush.verticalGradient(listOf(fx.goldBright, fx.gold, fx.gold))
        val rim = Brush.verticalGradient(listOf(fx.star.copy(alpha = 0.75f), fx.goldDeep))
        val glow = 3f * line
        onDrawBehind {
            drawRoundRect(fx.gold.copy(alpha = 0.12f), Offset(-glow, -glow), Size(size.width + 2 * glow, size.height + 2 * glow), CornerRadius(r.x + glow))
            drawRoundRect(body, cornerRadius = r)
            val run = sheen?.value ?: 1f
            if (run > 0f && run < 1f) {
                val band = size.width * 0.28f
                val x = -band + (size.width + 2f * band) * run
                drawRoundRect(Brush.horizontalGradient(listOf(fx.star.copy(alpha = 0f), fx.star.copy(alpha = 0.75f), fx.star.copy(alpha = 0f)), x - band, x + band), cornerRadius = r)
            }
            drawRoundRect(rim, Offset(line / 2f, line / 2f), Size(size.width - line, size.height - line), r, style = Stroke(line))
        }
    }
}

/** Two lights run around the edge while [turn] moves from 0 to 1 again and again. [strength] 0 shows none. */
@Composable
fun Modifier.fotEdgeLight(turn: State<Float>, strength: () -> Float, radius: Dp = FotTheme.tokens.radius.panel, first: Color? = null, second: Color? = null): Modifier {
    val fx: FotFxTokens = FotTheme.tokens.fx
    if (!fx.lit) return this
    val a = first ?: fx.gold
    val b = second ?: fx.violet
    return drawWithCache {
        val line = fx.size.beam.toPx()
        val way = if (size.width > line && size.height > line) InkPath.around(line, line, size.width - line, size.height - line, radius.toPx()) else null
        onDrawWithContent {
            drawContent()
            val s = strength()
            if (s <= 0f || way == null) return@onDrawWithContent
            drawCometAround(way, turn.value, 0.2f, a, fx.star, line, s)
            drawCometAround(way, Light.turn(turn.value + 0.5f), 0.2f, b, fx.star, line, s)
        }
    }
}
