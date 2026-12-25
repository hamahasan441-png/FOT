package com.fot.feature.workspace.terminal

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import com.fot.core.charts.engine.ChartSlide
import com.fot.core.designsystem.perf.FotFrames
import com.fot.core.designsystem.theme.FotSoftLanding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** Moves the view by a number of bars from the part of a bar that the last move left. */
internal typealias SlideStep = (shift: Float, bars: Float) -> ChartSlide

/**
 * The hand on one chart. Whole bars move in the controller. The part of a bar that is left is read only while drawing, so
 * a slow move draws the chart again and builds nothing else. At rest the chart always stands on whole bars.
 */
@Stable
internal class ChartMotion {
    /** How far the bars stand right of their places, in bars, between -1 and 1. */
    var shift by mutableFloatStateOf(0f)
        private set
    private var run: Job? = null

    /** The chart runs on after the finger left it. */
    val running: Boolean get() = run?.isActive == true

    /** False when there are no more bars that way. */
    fun move(bars: Float, step: SlideStep): Boolean {
        FotFrames.meter.chartMoves()
        val s = step(shift, bars)
        if (s.shift != shift) shift = s.shift
        return !s.stopped
    }

    fun hold() { run?.cancel(); run = null }

    /** The view went to another place by itself. */
    fun reset() { hold(); if (shift != 0f) shift = 0f }

    /** The finger left with [speed] pixels in a second. The chart runs out and lands on the nearest whole bar, or lands at once without [moves]. */
    fun release(scope: CoroutineScope, speed: Float, barPx: () -> Float, decay: DecayAnimationSpec<Float>, landMs: Int, moves: Boolean, step: SlideStep) {
        hold()
        if (!moves) return land(step)
        run = scope.launch {
            if (abs(speed) > 0f) {
                var last = 0f
                AnimationState(0f, speed).animateDecay(decay) {
                    val by = value - last
                    last = value
                    if (!move(by / barPx(), step)) cancelAnimation()
                }
            }
            if (shift != 0f) {
                var last = shift
                AnimationState(shift).animateTo(shift.roundToInt().toFloat(), tween(landMs, easing = FotSoftLanding)) {
                    val by = value - last
                    last = value
                    if (!move(by, step)) cancelAnimation()
                }
            }
            land(step)
        }
    }

    private fun land(step: SlideStep) {
        if (abs(shift) > 0.5f) move(sign(shift) * (ROUNDING - abs(shift)), step)
        if (shift != 0f) shift = 0f
    }

    private companion object { const val ROUNDING = 1.001f }
}

/** What a finger or a wheel does with a chart. */
internal class ChartHand(val touched: () -> Boolean, val moved: (centre: Offset, right: Float, zoom: Float) -> Unit, val left: (speed: Float) -> Unit, val zoomed: (factor: Double, at: Offset) -> Unit)

/** Collects a slow pinch until it changes the view by at least one bar. */
internal class Pinch {
    private var scaled = 1f

    /** The factor for the number of bars in view, or null while it is too small. */
    fun add(zoom: Float, places: Int): Double? {
        scaled *= zoom
        if (scaled <= 0f || abs(scaled - 1f) * places < 1f) return null
        return (1.0 / scaled).also { scaled = 1f }
    }
}

/**
 * One finger moves, two fingers also zoom. [touched] says whether the finger only stops a chart that runs, which is not a
 * tap. [left] gets the speed of the last finger to the right, in pixels in a second.
 */
internal suspend fun PointerInputScope.detectChartMoves(touched: () -> Boolean, moved: (centre: Offset, right: Float, zoom: Float) -> Unit, left: (speed: Float) -> Unit) = awaitEachGesture {
    val first = awaitFirstDown(requireUnconsumed = false)
    if (touched()) first.consume()
    val speed = VelocityTracker()
    speed.addPosition(first.uptimeMillis, Offset.Zero)
    var way = 0f
    var past = false
    var zoomed = 1f
    var panned = Offset.Zero
    var fingers = 1
    var lost: Boolean
    do {
        val event = awaitPointerEvent()
        lost = event.changes.any { it.isConsumed }
        if (!lost) {
            val zoom = event.calculateZoom()
            val pan = event.calculatePan()
            val down = event.changes.count { it.pressed }
            // The middle of the fingers jumps when one comes or goes. That is not speed.
            if (down > 0 && down != fingers) { speed.resetTracking(); fingers = down }
            way += pan.x
            speed.addPosition(event.changes.first().uptimeMillis, Offset(way, 0f))
            if (!past) {
                zoomed *= zoom
                panned += pan
                past = abs(1 - zoomed) * event.calculateCentroidSize(useCurrent = false) > viewConfiguration.touchSlop || panned.getDistance() > viewConfiguration.touchSlop
            }
            if (past) {
                if (zoom != 1f || pan != Offset.Zero) moved(event.calculateCentroid(useCurrent = false), pan.x, zoom)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        }
    } while (!lost && event.changes.any { it.pressed })
    left(if (past && !lost) speed.calculateVelocity().x else 0f)
}
