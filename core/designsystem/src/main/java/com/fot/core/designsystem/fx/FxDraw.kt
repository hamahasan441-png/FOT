package com.fot.core.designsystem.fx

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.fot.core.charts.ink.InkPath
import com.fot.core.designsystem.theme.FotFxTokens

/*
 * Light without blur: a glow is the same line drawn wider and fainter two times. It costs three strokes on every
 * Android version, where a blurred layer would cost an own buffer.
 */

fun InkPath.toPath(): Path = Path().also { p ->
    p.moveTo(points[0], points[1])
    for (i in 2 until points.size step 2) p.lineTo(points[i], points[i + 1])
}

fun DrawScope.drawInk(path: InkPath, color: Color, width: Float, effect: PathEffect? = null) =
    drawPath(path.toPath(), color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect))

/** The glow around a line, without the line. */
fun DrawScope.drawGlow(path: Path, color: Color, width: Float, strength: Float) {
    if (strength <= 0f) return
    drawPath(path, color.copy(alpha = 0.10f * strength), style = Stroke(width * 5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, color.copy(alpha = 0.20f * strength), style = Stroke(width * 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** A point of light with a white middle. */
fun DrawScope.drawSpark(at: Offset, radius: Float, color: Color, star: Color, strength: Float) {
    if (strength <= 0f || radius <= 0f) return
    val halo = radius * 4.5f
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.55f * strength), color.copy(alpha = 0f)), at, halo), halo, at)
    drawCircle(star.copy(alpha = strength), radius, at)
}

/** The light that runs along a line: its tail gets fainter behind it. [at] is its place on the way, 0 to 1. */
fun DrawScope.drawComet(path: InkPath, at: Float, tail: Float, color: Color, star: Color, width: Float, strength: Float) {
    if (strength <= 0f) return
    for (i in 0 until TAIL_PARTS) {
        val from = at - tail * (i + 1) / TAIL_PARTS
        val piece = path.piece(from, at - tail * i / TAIL_PARTS) ?: continue
        val k = 1f - i / TAIL_PARTS.toFloat()
        drawInk(piece, color.copy(alpha = strength * k * k * 0.9f), width * (0.5f + 0.9f * k))
    }
    drawSpark(Offset(path.x(at), path.y(at)), width * 1.1f, color, star, strength)
}

/** The same light on a closed way, where the tail can lie before the beginning. */
fun DrawScope.drawCometAround(path: InkPath, turn: Float, tail: Float, color: Color, star: Color, width: Float, strength: Float) {
    if (turn < tail) {
        val before = tail - turn
        val parts = 3
        for (i in 0 until parts) {
            val piece = path.piece(1f - before * (i + 1) / parts, 1f - before * i / parts) ?: continue
            val k = (before - before * i / parts) / tail * 0.7f
            drawInk(piece, color.copy(alpha = strength * k * k * 0.9f), width * (0.5f + 0.9f * k))
        }
    }
    drawComet(path, turn, minOf(tail, turn), color, star, width, strength)
}

/** A ring that grows and goes out. [run] goes from 0 to 1. */
fun DrawScope.drawRipple(at: Offset, run: Float, from: Float, to: Float, color: Color, width: Float, strength: Float = 1f) {
    if (run <= 0f || run >= 1f) return
    val fade = (1f - run) * (1f - run) * strength
    drawCircle(color.copy(alpha = 0.9f * fade), from + (to - from) * run, at, style = Stroke(width * (1.6f - run)))
}

/** Colour of the edge of a glass surface, from its upper left to its lower right corner. */
fun FotFxTokens.edgeBrush(a: Color = edgeTop, b: Color = edgeBottom): Brush = Brush.linearGradient(listOf(a, b, a.copy(alpha = a.alpha * 0.6f)))

private const val TAIL_PARTS = 9
