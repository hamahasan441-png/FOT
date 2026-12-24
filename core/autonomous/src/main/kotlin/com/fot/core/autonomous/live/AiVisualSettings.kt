package com.fot.core.autonomous.live

import kotlinx.serialization.Serializable

enum class CursorColors(val label: String) { ROLES("One per role"), ONE("One for all") }

/** What the owner wants to see while Master AI works. No choice here changes a result: the engines do not know about them. */
@Serializable
data class AiVisualSettings(
    /** Shows running research on the chart. Without it research runs at full speed and only its report is shown. */
    val liveView: Boolean = true,
    /** Opens the chart of the tested market when research that the owner started has something to show. */
    val openChart: Boolean = true,
    /** Moves the chart to the bars that are tested. A move of the owner's own hand always wins. */
    val camera: Boolean = true,
    val cursors: Boolean = true,
    val cursorCount: CursorCount = CursorCount.AUTO,
    val cursorColors: CursorColors = CursorColors.ROLES,
    val pace: ResearchPace = ResearchPace.NORMAL,
    val trades: Boolean = true,
    val windows: Boolean = true,
    /** Shows indicators and drawings of Master AI as soon as they are made. */
    val findings: Boolean = true,
    /** Takes the marks of the research from the chart when it is over. Drawings and reports stay. */
    val cleanUp: Boolean = true,
)

/** Which bars the chart should show for a scene. Pure, so the same scene always gives the same place. */
object LiveCamera {
    data class Period(val fromMs: Long, val toMs: Long)

    /** Bars that pass while the eye follows, in seconds. */
    private const val SECONDS_IN_VIEW = 3
    private const val LEAST_BARS = 90

    /** Bars that the chart shows of a test of [bars] bars, so that the place of the test stays readable at [pace]. */
    fun span(bars: Int, pace: ResearchPace): Int {
        if (pace == ResearchPace.TURBO || bars <= LEAST_BARS) return bars
        val perSecond = maxOf(pace.barsPerSecond.toLong(), bars * 1_000L / pace.maxHoldMs)
        return (perSecond * SECONDS_IN_VIEW).coerceIn(LEAST_BARS.toLong(), bars.toLong()).toInt()
    }

    /**
     * The new place of the view, or null when it can stay. [shown] is what the chart shows now and [barMs] the length of a bar.
     * The view moves one page at a time: a chart that slides all the time cannot be read.
     */
    fun next(scene: LiveScene, shown: Period?, barMs: Long, pace: ResearchPace): Period? {
        if (scene.state == RunState.DONE || barMs <= 0) return null
        val test = scene.test?.takeIf { !it.done }
        val window = scene.window
        return when {
            test != null -> {
                val span = span(test.bars, pace) * barMs
                if (span >= test.toMs - test.fromMs) return Period(test.fromMs, test.toMs).takeIf { !holds(shown, it) }
                val size = shown?.let { it.toMs - it.fromMs } ?: 0L
                val fits = size in span / 2..span * 2
                if (shown != null && fits && test.atMs in shown.fromMs..(shown.toMs - size / 12)) return null
                val from = maxOf(test.fromMs - barMs, test.atMs - span / 8)
                Period(from, from + span)
            }
            window != null -> Period(window.trainFromMs, window.testToMs).takeIf { !holds(shown, it) }
            else -> scene.marks.lastOrNull()?.let { m ->
                if (shown != null && m.fromMs >= shown.fromMs && m.toMs <= shown.toMs) null
                else maxOf(m.toMs - m.fromMs, LEAST_BARS / 2 * barMs).let { room -> Period(m.fromMs - room, m.toMs + room) }
            }
        }
    }

    /** [want] is in view and fills at least a third of it. */
    private fun holds(shown: Period?, want: Period) = shown != null && want.fromMs >= shown.fromMs && want.toMs <= shown.toMs && (want.toMs - want.fromMs) * 3 >= shown.toMs - shown.fromMs
}
