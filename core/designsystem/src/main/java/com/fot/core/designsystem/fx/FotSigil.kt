package com.fot.core.designsystem.fx

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.ink.InkPath
import com.fot.core.charts.ink.PenTime
import com.fot.core.designsystem.theme.FotTheme

/**
 * The signs of FOT, drawn with lines in a box from 0 to 1. Each kind of step of Master AI and each drawing tool has
 * its own. A sign can be drawn like a drawing on the chart: line after line.
 */
enum class FotSigil(vararg val lines: InkPath) {
    // Steps of Master AI
    THINK(line(.5f, .06f, .59f, .41f, .94f, .5f, .59f, .59f, .5f, .94f, .41f, .59f, .06f, .5f, .41f, .41f, .5f, .06f), line(.84f, .08f, .84f, .24f), line(.76f, .16f, .92f, .16f)),
    READ(line(.2f, .22f, .2f, .84f), box(.12f, .38f, .28f, .7f), line(.5f, .1f, .5f, .74f), box(.42f, .24f, .58f, .58f), line(.8f, .3f, .8f, .9f), box(.72f, .42f, .88f, .76f)),
    LEVELS(line(.06f, .2f, .94f, .2f), line(.06f, .8f, .94f, .8f), line(.08f, .56f, .26f, .24f, .44f, .76f, .62f, .24f, .8f, .74f, .92f, .46f)),
    PATTERNS(line(.12f, .72f, .33f, .26f, .52f, .62f, .7f, .2f, .88f, .66f), ring(.12f, .72f, .06f), ring(.33f, .26f, .06f), ring(.52f, .62f, .06f), ring(.7f, .2f, .06f), ring(.88f, .66f, .06f)),
    RESEARCH(line(.2f, .1f, .8f, .1f), line(.2f, .9f, .8f, .9f), line(.27f, .1f, .27f, .24f, .5f, .5f, .27f, .76f, .27f, .9f), line(.73f, .1f, .73f, .24f, .5f, .5f, .73f, .76f, .73f, .9f), line(.38f, .8f, .5f, .68f, .62f, .8f)),
    FLOW(line(.3f, .88f, .3f, .14f), line(.14f, .32f, .3f, .14f, .46f, .32f), line(.7f, .12f, .7f, .86f), line(.54f, .68f, .7f, .86f, .86f, .68f)),
    RISK(line(.5f, .1f, .5f, .88f), line(.16f, .26f, .84f, .26f), line(.3f, .88f, .7f, .88f), arc(.16f, .54f, .13f, .13f, 0f, 180f), line(.03f, .54f, .16f, .26f, .29f, .54f), arc(.84f, .54f, .13f, .13f, 0f, 180f), line(.71f, .54f, .84f, .26f, .97f, .54f)),
    KNOWLEDGE(line(.5f, .28f, .3f, .18f, .08f, .22f, .08f, .78f, .3f, .74f, .5f, .84f), line(.5f, .28f, .7f, .18f, .92f, .22f, .92f, .78f, .7f, .74f, .5f, .84f), line(.5f, .28f, .5f, .84f)),
    DRAW(line(.12f, .9f, .4f, .58f), line(.4f, .58f, .38f, .36f, .58f, .16f, .9f, .08f, .84f, .4f, .64f, .6f, .4f, .58f), line(.4f, .58f, .74f, .24f)),
    OPEN(ring(.5f, .5f, .42f), line(.5f, .2f, .6f, .5f, .5f, .8f, .4f, .5f, .5f, .2f), line(.4f, .5f, .6f, .5f)),
    SHOW(line(.08f, .3f, .08f, .08f, .3f, .08f), line(.7f, .08f, .92f, .08f, .92f, .3f), line(.92f, .7f, .92f, .92f, .7f, .92f), line(.3f, .92f, .08f, .92f, .08f, .7f), ring(.5f, .5f, .18f)),
    SAVE(line(.28f, .16f, .72f, .16f, .94f, .4f, .5f, .92f, .06f, .4f, .28f, .16f), line(.06f, .4f, .94f, .4f), line(.28f, .16f, .36f, .4f, .5f, .92f), line(.72f, .16f, .64f, .4f, .5f, .92f)),
    ASK(arc(.5f, .32f, .22f, .22f, 180f, 405f), line(.655f, .475f, .5f, .56f, .5f, .7f), ring(.5f, .87f, .035f)),
    DONE(ring(.5f, .5f, .42f), line(.29f, .52f, .44f, .67f, .72f, .34f)),
    STOPPED(ring(.5f, .5f, .42f), line(.35f, .35f, .65f, .65f), line(.65f, .35f, .35f, .65f)),

    // Main screens
    SETTINGS(line(.08f, .24f, .5f, .24f), line(.74f, .24f, .92f, .24f), ring(.62f, .24f, .11f), line(.08f, .5f, .2f, .5f), line(.44f, .5f, .92f, .5f), ring(.32f, .5f, .11f), line(.08f, .76f, .56f, .76f), line(.8f, .76f, .92f, .76f), ring(.68f, .76f, .11f)),

    // Catalogs. Patterns and knowledge have the signs of their steps.
    ALPHA(line(.9f, .14f, .76f, .46f, .58f, .74f, .36f, .84f, .16f, .72f, .09f, .5f, .16f, .28f, .36f, .16f, .58f, .26f, .76f, .54f, .9f, .86f)),
    STRATEGY(line(.08f, .92f, .3f, .56f, .5f, .68f, .69f, .35f), ring(.78f, .22f, .16f), ring(.78f, .22f, .05f)),
    ALGORITHM(ring(.5f, .5f, .3f), ring(.5f, .5f, .11f), line(.5f, .06f, .5f, .2f), line(.81f, .19f, .71f, .29f), line(.94f, .5f, .8f, .5f), line(.81f, .81f, .71f, .71f), line(.5f, .94f, .5f, .8f), line(.19f, .81f, .29f, .71f), line(.06f, .5f, .2f, .5f), line(.19f, .19f, .29f, .29f)),
    MODEL(line(.21f, .3f, .42f, .44f), line(.21f, .7f, .42f, .56f), line(.58f, .44f, .79f, .3f), line(.58f, .56f, .79f, .7f), ring(.14f, .26f, .08f), ring(.14f, .74f, .08f), ring(.5f, .5f, .1f), ring(.86f, .26f, .08f), ring(.86f, .74f, .08f)),
    INDICATOR(line(.06f, .64f, .22f, .36f, .4f, .56f, .6f, .2f, .78f, .38f, .94f, .1f), line(.06f, .54f, .34f, .5f, .62f, .38f, .94f, .28f), line(.06f, .88f, .94f, .88f)),
    SKILL(line(.1f, .9f, .56f, .44f), line(.7f, .08f, .75f, .25f, .92f, .3f, .75f, .35f, .7f, .52f, .65f, .35f, .48f, .3f, .65f, .25f, .7f, .08f), line(.26f, .16f, .26f, .32f), line(.18f, .24f, .34f, .24f)),
    TOOL(line(.14f, .92f, .56f, .44f), line(.38f, .26f, .56f, .1f, .9f, .42f, .74f, .6f, .38f, .26f)),
    REFUTED(line(.08f, .3f, .3f, .66f, .52f, .36f, .72f, .7f, .92f, .44f), line(.16f, .9f, .84f, .1f)),

    // Drawing tools
    HORIZONTAL_LINE(line(.05f, .5f, .95f, .5f), ring(.5f, .5f, .09f), line(.5f, .2f, .5f, .3f), line(.5f, .7f, .5f, .8f)),
    VERTICAL_LINE(line(.5f, .05f, .5f, .95f), ring(.5f, .5f, .09f), line(.2f, .5f, .3f, .5f), line(.7f, .5f, .8f, .5f)),
    TRENDLINE(line(.2f, .8f, .8f, .2f), ring(.14f, .86f, .08f), ring(.86f, .14f, .08f)),
    EXTENDED_LINE(line(.04f, .92f, .96f, .08f), ring(.35f, .637f, .07f), ring(.65f, .363f, .07f)),
    RAY(line(.2f, .8f, .94f, .1f), ring(.14f, .86f, .08f), line(.7f, .09f, .94f, .1f, .92f, .34f)),
    PATH(line(.1f, .8f, .34f, .3f, .56f, .64f, .9f, .14f), ring(.1f, .8f, .055f), ring(.34f, .3f, .055f), ring(.56f, .64f, .055f), ring(.9f, .14f, .055f)),
    PARALLEL_CHANNEL(line(.06f, .62f, .74f, .1f), line(.26f, .9f, .94f, .38f), line(.23f, .76f, .84f, .29f)),
    RECTANGLE(box(.12f, .24f, .88f, .76f), ring(.12f, .24f, .055f), ring(.88f, .76f, .055f)),
    PRICE_ZONE(line(.06f, .3f, .94f, .3f), line(.06f, .7f, .94f, .7f), line(.14f, .7f, .3f, .3f), line(.42f, .7f, .58f, .3f), line(.7f, .7f, .86f, .3f)),
    FIBONACCI_RETRACEMENT(line(.1f, .14f, .9f, .14f), line(.1f, .4f, .9f, .4f), line(.1f, .55f, .9f, .55f), line(.1f, .68f, .9f, .68f), line(.1f, .9f, .9f, .9f), line(.16f, .9f, .84f, .14f)),
    FIBONACCI_EXTENSION(line(.06f, .92f, .4f, .54f, .5f, .7f), line(.34f, .54f, .94f, .54f), line(.34f, .32f, .94f, .32f), line(.34f, .12f, .94f, .12f), line(.66f, .46f, .66f, .18f), line(.58f, .27f, .66f, .18f, .74f, .27f)),
    FIBONACCI_FAN(line(.08f, .92f, .56f, .08f), line(.08f, .92f, .86f, .16f), line(.08f, .92f, .94f, .46f), line(.08f, .92f, .94f, .74f), arc(.08f, .92f, .4f, .4f, -62f, -12f)),
    TEXT_ANNOTATION(line(.18f, .88f, .5f, .12f, .82f, .88f), line(.3f, .62f, .7f, .62f)),
    LONG_POSITION(line(.14f, .58f, .14f, .1f, .86f, .1f, .86f, .58f), line(.06f, .58f, .94f, .58f), line(.14f, .58f, .14f, .9f, .86f, .9f, .86f, .58f), line(.5f, .5f, .5f, .2f), line(.37f, .33f, .5f, .2f, .63f, .33f)),
    SHORT_POSITION(line(.14f, .42f, .14f, .1f, .86f, .1f, .86f, .42f), line(.06f, .42f, .94f, .42f), line(.14f, .42f, .14f, .9f, .86f, .9f, .86f, .42f), line(.5f, .5f, .5f, .8f), line(.37f, .67f, .5f, .8f, .63f, .67f)),
    MEASUREMENT(line(.08f, .74f, .74f, .08f, .92f, .26f, .26f, .92f, .08f, .74f), line(.24f, .58f, .34f, .68f), line(.4f, .42f, .47f, .49f), line(.56f, .26f, .66f, .36f)),
    ;

    companion object {
        /** Every drawing tool has a sign with its own name. */
        fun of(tool: DrawingTool): FotSigil = valueOf(tool.name)
    }
}

private fun line(vararg xy: Float) = InkPath(xy)
private fun ring(cx: Float, cy: Float, r: Float) = InkPath.ring(cx, cy, r)
private fun arc(cx: Float, cy: Float, rx: Float, ry: Float, from: Float, to: Float) = InkPath.arc(cx, cy, rx, ry, from, to)
private fun box(l: Float, t: Float, r: Float, b: Float) = line(l, t, r, t, r, b, l, b, l, t)

/** The lines of a sign at their place on the screen. */
fun FotSigil.at(left: Float, top: Float, side: Float): List<InkPath> =
    lines.map { p -> InkPath(FloatArray(p.points.size) { i -> p.points[i] * side + if (i % 2 == 0) left else top }) }

/** Draws the part [done] of a sign, line after line. */
fun DrawScope.drawSigil(lines: List<InkPath>, color: Color, width: Float, done: Float = 1f) {
    lines.forEachIndexed { i, whole -> whole.piece(0f, PenTime.line(done, i, lines.size))?.let { drawInk(it, color, width) } }
}

/** A sign as an icon. [run] draws it from 0 to 1; without it the sign stands. */
@Composable
fun FotSigilIcon(sigil: FotSigil, tint: Color, modifier: Modifier = Modifier, size: Dp = FotTheme.tokens.fx.size.sigil, run: State<Float>? = null, description: String? = null) {
    Layout(
        modifier = modifier.size(size)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .drawWithCache {
                val side = minOf(this.size.width, this.size.height)
                val lines = sigil.at((this.size.width - side) / 2f, (this.size.height - side) / 2f, side)
                val width = (side * LINE_PART).coerceAtLeast(1f)
                onDrawBehind { drawSigil(lines, tint, width, run?.value ?: 1f) }
            },
    ) { _, limits -> layout(limits.minWidth, limits.minHeight) {} }
}

/** What Master AI does, as its mark shows it. A text beside it always says the same. */
enum class AiMood(val sigil: FotSigil) { REST(FotSigil.THINK), WORKS(FotSigil.THINK), WAITS(FotSigil.ASK), DONE(FotSigil.DONE), FAILED(FotSigil.STOPPED) }

@Composable
fun FotAiMark(mood: AiMood, modifier: Modifier = Modifier, size: Dp = FotTheme.tokens.fx.size.sigil) {
    val c = FotTheme.tokens.colors
    val tint = when (mood) { AiMood.REST -> c.textSecondary; AiMood.WORKS, AiMood.WAITS -> c.accent; AiMood.DONE -> c.positive; AiMood.FAILED -> c.warning }
    FotSigilIcon(mood.sigil, tint, modifier, size)
}

/** Width of the lines of a sign against its side. */
private const val LINE_PART = 0.068f
