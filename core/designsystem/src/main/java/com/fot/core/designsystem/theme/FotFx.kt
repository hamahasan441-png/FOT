package com.fot.core.designsystem.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * V5-DEC-10: surfaces are flat and colours come from [FotColorTokens] only. A movement says that something changed.
 * It is short, nobody waits for it, and Reduce Motion shows its end at once.
 */
@Immutable
data class FotFxTokens(val size: FotFxSizes = FotFxSizes(), val time: FotFxTimes = FotFxTimes())

@Immutable
data class FotFxSizes(
    val sigilSmall: Dp = 18.dp,
    val sigil: Dp = 24.dp,
    val stageMaxWidth: Dp = 440.dp,
    val toolTile: Dp = 76.dp,
    val sparkline: Dp = 34.dp,
    /** A radius that makes both ends round. */
    val pill: Dp = 100.dp,
    /** Width of a drawn line. */
    val beam: Dp = 1.5.dp,
)

/** Milliseconds. */
@Immutable
data class FotFxTimes(
    val pressMs: Int = 90,
    /** A drawing or an indicator that appears. */
    val penMs: Int = 280,
    /** From one new drawing to the next one. */
    val penNextMs: Int = 90,
    /** A drawing that goes away. */
    val leaveMs: Int = 160,
    /** The chart moves to another place. */
    val cameraMs: Int = 320,
    /** A cursor moves to its next place. */
    val cursorMs: Int = 180,
    /** How long the end of a task stays on the chart. */
    val farewellMs: Int = 2_800,
    val screenMs: Int = 160,
)

/** Fast at the beginning and soft at the end. */
val FotSoftLanding: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
