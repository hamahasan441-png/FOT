package com.fot.core.designsystem.fx

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.fot.core.designsystem.theme.FotSoftLanding
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.fotReducedMotion

private const val PRESSED = 0.965f

/** True when movements may be shown. */
@Composable
fun fxMoves(): Boolean = !fotReducedMotion()

/**
 * Runs from 0 to 1 again and again while [active] is true, and stands at [still] otherwise or under Reduce Motion.
 * Read it only while drawing: then a movement draws one layer again and composes nothing.
 */
@Composable
fun rememberFxLoop(active: Boolean, periodMs: Int, still: Float = 0f): State<Float> {
    if (!active || !fxMoves()) return remember(still) { mutableFloatStateOf(still) }
    return rememberInfiniteTransition(label = "fx").animateFloat(0f, 1f, infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Restart), label = "fx")
}

/** Runs once from 0 to 1 whenever [key] changes. It stands at 1 (the end) before the first change and under Reduce Motion. */
@Composable
fun rememberFxOnce(key: Any?, durationMs: Int, atStart: Boolean = false): State<Float> {
    val moves = fxMoves()
    val shown = remember { BooleanArray(1) }
    // It is 0 in the same picture that brings the new key, so the end is never seen before the beginning.
    val run = remember(key) { Animatable(if (moves && (atStart || shown[0])) 0f else 1f) }
    SideEffect { shown[0] = true }
    LaunchedEffect(run) { if (run.value < 1f) run.animateTo(1f, tween(durationMs, easing = FotSoftLanding)) }
    return if (moves) run.asState() else remember { mutableFloatStateOf(1f) }
}

/** A surface that gives way a little under the finger. */
@Composable
fun Modifier.fotPress(source: InteractionSource): Modifier {
    if (!fxMoves()) return this
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) PRESSED else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press")
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** Lets a new part of the screen come in softly from below. [order] makes neighbours follow each other. */
@Composable
fun Modifier.fotArrive(order: Int = 0): Modifier {
    if (!fxMoves()) return this
    val time = FotTheme.tokens.fx.time
    val rise = FotTheme.tokens.space.space4
    val run = remember { Animatable(0f) }
    LaunchedEffect(Unit) { run.animateTo(1f, tween(time.screenMs, delayMillis = order.coerceIn(0, 8) * time.screenMs / 6, easing = FotSoftLanding)) }
    return graphicsLayer {
        alpha = run.value
        translationY = (1f - run.value) * rise.toPx()
    }
}
