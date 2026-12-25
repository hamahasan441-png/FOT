package com.fot.core.designsystem.perf

import kotlin.math.ceil

/** What the app did while a frame was made. */
enum class FrameWork(val label: String) { CHART("While the chart moves"), OTHER("Everything else") }

/**
 * How long the measured frames of one kind of work took. The shares are counted in steps of [FrameMeter.STEP_MS] and
 * rounded up, so they never look better than they are.
 */
class FrameTimes(
    val frames: Int, val p50Ms: Double, val p95Ms: Double, val p99Ms: Double,
    /** The slowest one, measured exactly. */
    val worstMs: Double,
    /** Frames that were not ready in time for the screen. */
    val late: Int,
    /** Frames that took much longer than that, by the rule of the Android library. */
    val jank: Int,
)

/**
 * Counts the times of all frames since the app was opened. It keeps numbers only, always the same amount of memory, and makes
 * nothing for a frame. The frames come on one thread; [times] can be asked for on any.
 */
class FrameMeter {
    private class Counts {
        val steps = IntArray(STEPS + 1)
        var frames = 0
        var worstNanos = 0L
        var late = 0
        var jank = 0
    }

    private val counts = Array(FrameWork.entries.size) { Counts() }
    @Volatile private var chartFromNanos = Long.MIN_VALUE
    @Volatile private var chartUntilNanos = Long.MIN_VALUE

    /** Frames in a second that the screen shows now, or null before the first look. */
    @Volatile var screenHz: Float? = null

    /** From the start of the process to the first picture, or null when the process was already there. */
    @Volatile var startMs: Long? = null

    /** The chart follows a finger or runs on. Called for every such move. */
    fun chartMoves(nowNanos: Long = System.nanoTime()) {
        if (nowNanos - NEAR_NANOS > chartUntilNanos) chartFromNanos = nowNanos
        chartUntilNanos = nowNanos
    }

    /** One finished frame. [overNanos] is how much too late it was, where Android says so. */
    fun add(startNanos: Long, tookNanos: Long, overNanos: Long?, jank: Boolean) {
        // The move is told while its frame is made, which began a little earlier.
        val chart = chartUntilNanos != Long.MIN_VALUE && startNanos in chartFromNanos - NEAR_NANOS..chartUntilNanos
        val c = counts[(if (chart) FrameWork.CHART else FrameWork.OTHER).ordinal]
        val late = if (overNanos != null) overNanos > 0 else tookNanos > 1e9 / (screenHz ?: DEFAULT_HZ)
        synchronized(this) {
            c.frames++
            c.steps[ceil(tookNanos / STEP_NANOS).toInt().minus(1).coerceIn(0, STEPS)]++
            if (tookNanos > c.worstNanos) c.worstNanos = tookNanos
            if (late) c.late++
            if (jank) c.jank++
        }
    }

    /** Null while no frame of this kind was measured. */
    @Synchronized fun times(work: FrameWork): FrameTimes? {
        val c = counts[work.ordinal]
        if (c.frames == 0) return null
        val worst = c.worstNanos / 1e6
        fun at(share: Double): Double {
            var left = ceil(c.frames * share).toInt().coerceAtLeast(1)
            for ((i, n) in c.steps.withIndex()) { left -= n; if (left <= 0) return if (i == STEPS) worst else minOf(worst, (i + 1) * STEP_MS) }
            return worst
        }
        return FrameTimes(c.frames, at(0.50), at(0.95), at(0.99), worst, c.late, c.jank)
    }

    @Synchronized fun clear() = counts.forEach { it.steps.fill(0); it.frames = 0; it.worstNanos = 0; it.late = 0; it.jank = 0 }

    companion object {
        const val STEP_MS = 0.25
        private const val STEP_NANOS = STEP_MS * 1e6
        /** Up to 100 ms. Slower frames share the last place. */
        private const val STEPS = 400
        private const val NEAR_NANOS = 100_000_000L
        private const val DEFAULT_HZ = 60f
    }
}

/** The frames of this app since it was opened. */
object FotFrames { val meter = FrameMeter() }
