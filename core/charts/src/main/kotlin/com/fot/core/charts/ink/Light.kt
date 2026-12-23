package com.fot.core.charts.ink

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/**
 * How far a drawing is while the pen of light makes it. [done] runs from 0 to 1. At 1 every line, area and text
 * is whole and the light is out, so the picture is the drawing that stays.
 */
object PenTime {
    private const val LINES_END = 0.74f
    private const val SPREAD = 0.3f
    private const val AREAS_BEGIN = 0.5f
    private const val AREAS_END = 0.92f

    /** Part of line [i] of [n] that is drawn. The lines follow each other like the fingers of a hand. */
    fun line(done: Float, i: Int, n: Int): Float {
        val late = if (n > 1) SPREAD * i / (n - 1) else 0f
        return ease((done - late) / (LINES_END - if (n > 1) SPREAD else 0f))
    }

    fun area(done: Float): Float = ease((done - AREAS_BEGIN) / (AREAS_END - AREAS_BEGIN))
    fun text(done: Float): Float = ((done - LINES_END) / (1f - LINES_END)).coerceIn(0f, 1f)

    /** Brightness of the light: it comes quickly and goes out when the lines are drawn. */
    fun light(done: Float): Float = when {
        done <= 0f || done >= 1f -> 0f
        done < 0.08f -> done / 0.08f
        done > LINES_END -> 1f - (done - LINES_END) / (1f - LINES_END)
        else -> 1f
    }

    /** Slow at both ends, exactly 0 and 1 outside of them. */
    fun ease(t: Float): Float = when {
        t <= 0f -> 0f
        t >= 1f -> 1f
        t < 0.5f -> 4f * t * t * t
        else -> 1f - (2f - 2f * t).let { it * it * it } / 2f
    }
}

/** Small functions of the lights on the chart. They move light only. No price and no bar changes with them. */
object Light {
    /** 1 at the light and 0 from [reach] on. */
    fun near(distance: Float, reach: Float): Float = if (reach <= 0f) 0f else (1f - abs(distance) / reach).coerceAtLeast(0f).let { it * it }

    /** A wave between 0 and 1 with one rise and one fall in a turn. */
    fun wave(turn: Float): Float = 0.5f - 0.5f * kotlin.math.cos(turn * 2f * Math.PI.toFloat())

    /** The part of a number after the point, also for a negative one. */
    fun turn(value: Float): Float = value - floor(value)

    /** A fixed number from 0 to 1 for spark [i]. The same spark always takes the same way. */
    fun spark(i: Int, salt: Int): Float = turn(sin(i * 12.9898f + salt * 78.233f) * 43758.547f)
}

/** How long the owner sees one step of Master AI. Calls can end faster than an eye can follow. */
object StepTime {
    const val STAY_MS = 1_100L
    /** When many steps wait, each is shown for a shorter time. None is left out. */
    const val HURRY_MS = 420L
    /** A finished step shows its result this long. */
    const val RESULT_MS = 260L
    private const val MANY = 3

    fun stay(waiting: Int): Long = if (waiting > MANY) HURRY_MS else STAY_MS
}
