package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.qx.QxReplayResult
import com.fot.core.p23.qx.QxRunReplay
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * The trades of one tested rule. They are not stored: a frozen plan always gives the same ones, so they are
 * computed when the owner asks. One run is kept, because a year of bars needs much memory.
 */
class RunReplays internal constructor(private val controller: AutonomousController) {
    var shown: QxRunReplay? by mutableStateOf(null)
        private set
    /** The plan that is computed now. */
    var working: String? by mutableStateOf(null)
        private set
    /** The plan that could not be shown, and why. */
    var problem: Pair<String, String>? by mutableStateOf(null)
        private set
    private val asked = AtomicReference<Any?>(null)

    fun open(planId: String) {
        if (working != null) return
        // Both need the whole history in memory.
        if (controller.rules.working != null) { problem = planId to "A rule is tested on new bars. Open this when it is finished."; return }
        if (controller.missionRunning) { problem = planId to "A mission is running. Its rules can be opened when it is finished or paused."; return }
        val token = Any()
        asked.set(token)
        shown = null
        problem = null
        working = planId
        thread(name = "fot-replay", isDaemon = true) {
            val got = runCatching { controller.replayQxPlan(planId) { asked.get() !== token } }
                .getOrElse { QxReplayResult.Unavailable(it.message ?: it.javaClass.simpleName) }
            controller.publish {
                if (asked.get() !== token) return@publish
                working = null
                when (got) {
                    is QxReplayResult.Ready -> shown = got.replay
                    is QxReplayResult.Unavailable -> problem = planId to got.reason
                }
            }
        }
    }

    /** Stops the work or closes what is shown. The chart keeps a window that is open there. */
    fun close() {
        asked.set(null)
        working = null
        shown = null
        problem = null
    }
}
