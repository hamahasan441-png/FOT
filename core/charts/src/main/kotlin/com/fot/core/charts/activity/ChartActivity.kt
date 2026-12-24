package com.fot.core.charts.activity

import com.fot.core.charts.ink.StepTime

/** What kind of work a step of Master AI is. The chart shows each kind with its own light. */
enum class ActivityKind { THINK, READ, LEVELS, PATTERNS, RESEARCH, FLOW, RISK, KNOWLEDGE, DRAW, OPEN, SHOW, SAVE }

enum class StepState { RUNS, DONE, FAILED }

/** One step that runs or ran: a request to the AI model or a call of a tool. [text] says it in plain words. */
data class ActivityStep(val id: String, val kind: ActivityKind, val text: String, val state: StepState)

enum class ActivityEnd { DONE, STOPPED, ASKS }

/** The work of Master AI as the chart shows it. New steps come at the end of [steps]. [end] is null while it works. */
data class ChartActivity(
    val id: String,
    val steps: List<ActivityStep>,
    val end: ActivityEnd? = null,
    /** The chart shows the market that the work is about. Only then a light may fall on its bars. */
    val onThisChart: Boolean = true,
    val market: String = "",
    /** What the chart says when the work is over. */
    val ending: String = "",
)

/**
 * Chooses the step that the chart shows. A call can end faster than an eye can follow, so each step stays for a while
 * and the next one waits. No step is left out, and none is shown that did not happen.
 */
class StepPlayer {
    private var id: String? = null
    private var index = -1
    private var since = 0L
    /** When the end of the work was seen first. The last step can have run for minutes before. */
    private var ended: Long? = null
    private var over = false

    /** [index] is the place of the step among all steps. [farewell] is true when the work is over and every step was shown. */
    data class Shown(val index: Int, val step: ActivityStep?, val farewell: Boolean = false)

    /** What to show at [nowMs], or null for nothing. */
    fun show(activity: ChartActivity?, nowMs: Long, farewellMs: Long = 0L): Shown? {
        if (activity == null) { id = null; return null }
        if (activity.id != id) {
            // Work that ended before the owner looked at the chart is not played again. Work that goes on is shown from its newest step.
            id = activity.id
            index = activity.steps.lastIndex
            since = nowMs
            over = activity.end != null
        }
        if (activity.end == null) { over = false; ended = null } else if (over) return null else if (ended == null) ended = nowMs
        if (index < 0 && activity.steps.isNotEmpty()) { index = 0; since = nowMs }
        val waiting = activity.steps.lastIndex - index
        if (waiting > 0 && nowMs - since >= StepTime.stay(waiting)) { index++; since = nowMs }
        val farewell = farewellAt()
        if (farewell != null && index >= activity.steps.lastIndex && nowMs >= farewell) {
            if (nowMs >= farewell + farewellMs) { over = true; return null }
            return Shown(index, activity.steps.getOrNull(index), farewell = true)
        }
        return Shown(index, activity.steps.getOrNull(index))
    }

    /** The last step keeps its time also when the work ends at once. */
    private fun farewellAt(): Long? = ended?.let { maxOf(it, since + StepTime.STAY_MS) }

    /** Time until [show] can give another answer without a new step, or null when only a new step can change it. */
    fun nextIn(activity: ChartActivity?, nowMs: Long, farewellMs: Long): Long? {
        if (activity == null || activity.id != id || over) return null
        val waiting = activity.steps.lastIndex - index
        val next = if (waiting > 0) since + StepTime.stay(waiting) else farewellAt()?.let { if (nowMs < it) it else it + farewellMs } ?: return null
        return (next - nowMs).coerceAtLeast(1L)
    }
}
