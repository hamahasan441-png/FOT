package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.p23.qx.evolution.ErrorLedger
import com.fot.core.p23.qx.evolution.ForwardTest
import com.fot.core.p23.qx.evolution.ForwardTestStore
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.evolution.StrategyNode
import kotlin.concurrent.thread

/** The tested rules of this phone, the versions that were made from them, and their tests on new bars. */
class RuleVersions internal constructor(private val controller: AutonomousController, private val store: ForwardTestStore, private val ledger: ErrorLedger, private val evolution: StrategyEvolution?) {
    /** Every frozen rule, oldest first. Null before [load], or when the saved plans or missions cannot be read. */
    var family: List<StrategyNode>? by mutableStateOf(null)
        private set
    var tests: List<ForwardTest> by mutableStateOf(emptyList())
        private set
    /** What all tests on new bars together may still get wrong. */
    var budget: ErrorLedger.State? by mutableStateOf(null)
        private set
    private val job = ResearchJob(controller, "fot-rules")
    /** The plan or version that is worked on now. */
    val working: String? get() = job.working
    /** What happened to a plan or version last. */
    val note: Pair<String, String>? get() = job.note
    var problem: String? by mutableStateOf(null)
        private set

    val versions: List<StrategyVersionRecord> get() = controller.versionStore.all().filter(StrategyEvolution::isRule)

    /** Reads files, so it does its work on another thread. */
    fun load() {
        if (evolution == null) return
        thread(name = "fot-rules", isDaemon = true) { read() }
    }

    private fun read() {
        val nodes = runCatching { evolution?.genealogy() }.getOrNull()
        val made = runCatching { store.all() }.getOrNull()
        val left = runCatching { ledger.state() }.getOrNull()
        controller.publish {
            budget = left
            family = nodes
            tests = made.orEmpty()
            problem = when {
                nodes == null -> "The saved plans or missions cannot be read, so the rules are not shown."
                made == null || left == null -> "A saved test on new bars cannot be read. No new test starts, because it is not known how often a rule was tested."
                else -> null
            }
        }
    }

    /** Makes a candidate from the tested plan. */
    fun admit(planId: String) = work(planId) { stop -> evolution!!.admit(planId, stop) }

    fun test(versionId: String) = work(versionId) { stop -> evolution!!.forwardTest(versionId, stop) }

    private fun work(id: String, step: (() -> Boolean) -> StrategyEvolution.Result) {
        if (evolution == null) return job.refuse(id, "Research needs storage, which this session does not have.")
        job.run(id) { stop ->
            val got = step(stop)
            read()
            when (got) {
                is StrategyEvolution.Result.Done -> got.text
                is StrategyEvolution.Result.Refused -> got.reason
            }
        }
    }

    fun stop() = job.stop()
}
