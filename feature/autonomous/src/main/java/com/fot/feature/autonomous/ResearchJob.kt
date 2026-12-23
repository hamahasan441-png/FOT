package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** One piece of research at a time on its own thread, with what it works on and what came out last. */
internal class ResearchJob(private val controller: AutonomousController, private val name: String) {
    var working: String? by mutableStateOf(null)
        private set
    var note: Pair<String, String>? by mutableStateOf(null)
        private set
    private val asked = AtomicReference<Any?>(null)

    /** [job] returns the sentence to show. It gets a function that says whether to stop. */
    fun run(id: String, readsHistory: Boolean = true, job: (() -> Boolean) -> String) {
        if (working != null) return
        // Two of them would keep the whole history in memory twice.
        if (readsHistory) controller.researchRunning()?.let { note = id to "$it Try again when it is finished or paused."; return }
        val token = Any()
        asked.set(token)
        note = null
        working = id
        thread(name = name, isDaemon = true) {
            val text = runCatching { job { asked.get() !== token } }.getOrElse { it.message ?: it.javaClass.simpleName }
            controller.publish {
                working = null
                note = id to text
                controller.revision++
            }
        }
    }

    fun refuse(id: String, reason: String) { note = id to reason }

    /** Stops at the next safe point. A result that is already saved stays. */
    fun stop() = asked.set(null)
}
