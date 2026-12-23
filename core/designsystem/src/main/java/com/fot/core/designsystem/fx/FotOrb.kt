package com.fot.core.designsystem.fx

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp
import com.fot.core.charts.ink.InkPath
import com.fot.core.charts.ink.Light
import com.fot.core.designsystem.theme.FotFxTokens
import com.fot.core.designsystem.theme.FotTheme

/** What Master AI does, as its orb shows it. */
enum class OrbMood { REST, WORKS, WAITS, FAILED }

/**
 * Master AI as a ball of light with two rings. While it works, a light runs on each ring and the ball breathes.
 * At rest and under Reduce Motion it stands still. A text beside it always says the same.
 */
@Composable
fun FotOrb(mood: OrbMood, modifier: Modifier = Modifier, size: Dp = FotTheme.tokens.fx.size.orb) {
    val fx = FotTheme.tokens.fx
    val flat = FotTheme.tokens.colors.surfaceOverlay
    val turn = rememberFxLoop(mood == OrbMood.WORKS, fx.time.orbitMs, still = STILL)
    Layout(
        modifier = modifier.size(size).drawWithCache {
            val side = minOf(this.size.width, this.size.height)
            val middle = Offset(this.size.width / 2f, this.size.height / 2f)
            val ball = side * 0.29f
            val color = mood.color(fx)
            val line = (side * 0.03f).coerceAtLeast(1f)
            val body = if (fx.lit) Brush.radialGradient(listOf(fx.star, color, color.copy(alpha = 0.55f), fx.glassBottom), Offset(middle.x - ball * 0.35f, middle.y - ball * 0.4f), ball * 1.75f) else null
            val halo = Brush.radialGradient(listOf(color.copy(alpha = 0.5f * fx.light), color.copy(alpha = 0f)), middle, side / 2f)
            val orbit = InkPath.arc(middle.x, middle.y, side * 0.46f, side * 0.17f, 0f, 360f)
            onDrawBehind {
                val t = turn.value
                val breath = if (mood == OrbMood.WORKS) 0.7f + 0.3f * Light.wave(t * 3f) else 0.75f
                if (fx.lit) drawCircle(halo, side / 2f * (0.9f + 0.1f * breath), middle, alpha = breath)
                for (ring in 0..1) rotate(if (ring == 0) -28f else 32f, middle) {
                    drawInk(orbit, (if (ring == 0) fx.gold else color).copy(alpha = 0.55f), line * 0.7f)
                }
                if (body != null) drawCircle(body, ball, middle) else { drawCircle(flat, ball, middle); drawCircle(color, ball, middle, style = Stroke(line)) }
                if (fx.lit) drawOval(fx.star.copy(alpha = 0.55f), Offset(middle.x - ball * 0.58f, middle.y - ball * 0.72f), Size(ball * 0.5f, ball * 0.28f))
                if (mood == OrbMood.WORKS && fx.lit) {
                    rotate(-28f, middle) { drawCometAround(orbit, Light.turn(t * 2f), 0.22f, fx.gold, fx.star, line, 1f) }
                    rotate(32f, middle) { drawCometAround(orbit, Light.turn(0.4f - t * 3f + 3f), 0.18f, color, fx.star, line, 1f) }
                }
            }
        },
    ) { _, limits -> layout(limits.minWidth, limits.minHeight) {} }
}

private fun OrbMood.color(fx: FotFxTokens) = when (this) {
    OrbMood.REST, OrbMood.WORKS -> fx.violet
    OrbMood.WAITS -> fx.gold
    OrbMood.FAILED -> fx.ember
}

private const val STILL = 0.12f
