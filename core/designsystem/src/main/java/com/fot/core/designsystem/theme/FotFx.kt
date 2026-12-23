package com.fot.core.designsystem.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * V5-DEC-09 (owner, 2026-12-23): light, glass and movement of the premium look (`06 §11`).
 *
 * A light says that something happens. It never carries a value: each state with a light also has a text or an
 * icon, no price and no bar moves with it, and Reduce Motion shows the end of every movement at once.
 */

/** The lights and the glass. [light] is 1 for the full look and 0 for flat surfaces without any glow. */
@Immutable
data class FotFxTokens(
    val light: Float,
    /** FOT itself, and the metal of its edges. */
    val gold: Color,
    val goldBright: Color,
    val goldDeep: Color,
    /** Master AI. */
    val violet: Color,
    /** Data that is read. */
    val cyan: Color,
    /** Something failed. */
    val ember: Color,
    /** The white middle of a light. */
    val star: Color,
    /** Upper and lower end of a glass surface. Text has to be readable on both. */
    val glassTop: Color,
    val glassBottom: Color,
    val raisedTop: Color,
    val raisedBottom: Color,
    /** The edge of the glass from its upper left to its lower right corner. */
    val edgeTop: Color,
    val edgeBottom: Color,
    val size: FotFxSizes = FotFxSizes(),
    val time: FotFxTimes = FotFxTimes(),
) {
    val lit: Boolean get() = light > 0f

    companion object {
        /** The look without light: every surface has its one plain colour. */
        fun flat(c: FotColorTokens) = FotFxTokens(
            light = 0f, gold = c.accent, goldBright = c.accent, goldDeep = c.accent, violet = c.synthetic, cyan = c.info, ember = c.warning, star = c.textPrimary,
            glassTop = c.surface, glassBottom = c.surface, raisedTop = c.surfaceRaised, raisedBottom = c.surfaceRaised, edgeTop = c.borderSubtle, edgeBottom = c.borderSubtle,
        )
    }
}

@Immutable
data class FotFxSizes(
    val sigilSmall: Dp = 18.dp,
    val sigil: Dp = 24.dp,
    val orb: Dp = 40.dp,
    val orbLarge: Dp = 88.dp,
    val stageMaxWidth: Dp = 440.dp,
    val toolTile: Dp = 76.dp,
    val sparkline: Dp = 34.dp,
    val navLight: Dp = 26.dp,
    /** A radius that makes both ends round. */
    val pill: Dp = 100.dp,
    /** Width of a line of light. */
    val beam: Dp = 1.5.dp,
)

/** Milliseconds. A movement that repeats does so only while something real happens. */
@Immutable
data class FotFxTimes(
    val pressMs: Int = 110,
    val rippleMs: Int = 620,
    val penMs: Int = 1_250,
    /** From one new drawing to the next one. */
    val penNextMs: Int = 260,
    val revealMs: Int = 900,
    val portalMs: Int = 760,
    /** The light that opens another market from left to right. */
    val curtainMs: Int = 460,
    val sweepMs: Int = 1_900,
    val orbitMs: Int = 5_200,
    val edgeMs: Int = 3_800,
    val sheenMs: Int = 760,
    val farewellMs: Int = 2_800,
    /** One step can work for minutes. Its light on the chart rests after this time; the text stays. */
    val lightAtMostMs: Int = 9_000,
    val screenMs: Int = 260,
)

/** Fast at the beginning and soft at the end. */
val FotSoftLanding: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/** The lights of the Obsidian look. */
internal val AuroraFx = FotFxTokens(
    light = 1f,
    gold = Color(0xFFE3BE4E),
    goldBright = Color(0xFFFFE6A3),
    goldDeep = Color(0xFFA67C1E),
    violet = Color(0xFF9A7BFF),
    cyan = Color(0xFF55DDF0),
    ember = Color(0xFFFF7E5C),
    star = Color(0xFFFFF9EC),
    glassTop = Color(0xFF161B22),
    glassBottom = Color(0xFF0E1217),
    raisedTop = Color(0xFF191F27),
    raisedBottom = Color(0xFF141920),
    edgeTop = Color(0xFF4A5563),
    edgeBottom = Color(0xFF1B222A),
)
