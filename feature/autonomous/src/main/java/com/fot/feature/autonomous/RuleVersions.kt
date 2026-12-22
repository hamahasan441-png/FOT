package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.p23.qx.evolution.ForwardTest
import com.fot.core.p23.qx.evolution.ForwardTestStore
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.evolution.StrategyNode
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** The tested rules of this phone, the versions that were made from them, and their tests on new bars. */
class RuleVersions internal constructor(private val controller: AutonomousController, private val store: ForwardTestStore, private val evolution: StrategyEvolution?) {
    /** Every frozen rule, oldest first. Null before [load], or when the saved plans or missions cannot be read. */
    var family: List<StrategyNode>? by mutableStateOf(null)
        private set
    var tests: List<ForwardTest> by mutableStateOf(emptyList())
        private set
    /** The plan or version that is worked on now. */
    var working: String? by mutableStateOf(null)
        private set
    /** What happened to a plan or version last. */
    var note: Pair<String, String>? by mutableStateOf(null)
        private set
    var problem: String? by mutableStateOf(null)
        private set
    private val asked = AtomicReference<Any?>(null)

    val versions: List<StrategyVersionRecord> get() = controller.versionStore.all().filter(StrategyEvolution::isRule)

    /** Reads files, so it does its work on another thread. */
    fun load() {
        if (evolution == null) return
        thread(name = "fot-rules", isDaemon = true) { read() }
    }

    private fun read() {
        val nodes = runCatching { evolution?.genealogy() }.getOrNull()
        val made = runCatching { store.all() }.getOrNull()
        controller.publish {
            family = nodes
            tests = made.orEmpty()
            problem = when {
                nodes == null -> "The saved plans or missions cannot be read, so the rules are not shown."
                made == null -> "A saved test on new bars cannot be read. No new test starts, because it is not known how often a rule was tested."
                else -> null
            }
        }
    }

    /** Makes a candidate from the tested plan. */
    fun admit(planId: String) = work(planId) { stop -> evolution!!.admit(planId, stop) }

    fun test(versionId: String) = work(versionId) { stop -> evolution!!.forwardTest(versionId, stop) }

    private fun work(id: String, job: (() -> Boolean) -> StrategyEvolution.Result) {
        if (working != null) return
        note = when {
            evolution == null -> id to "Research needs storage, which this session does not have."
            // Both need the whole history in memory.
            controller.missionRunning || controller.replays.working != null -> id to "Another research is running. Try again when it is finished or paused."
            else -> null
        }
        if (note != null) return
        val token = Any()
        asked.set(token)
        working = id
        thread(name = "fot-rules", isDaemon = true) {
            val got = runCatching { job { asked.get() !== token } }.getOrElse { StrategyEvolution.Result.Refused(it.message ?: it.javaClass.simpleName) }
            read()
            controller.publish {
                working = null
                note = id to when (got) {
                    is StrategyEvolution.Result.Done -> got.text
                    is StrategyEvolution.Result.Refused -> got.reason
                }
                controller.revision++
            }
        }
    }

    /** Stops at the next safe point. A result that is already saved stays. */
    fun stop() = asked.set(null)
}
