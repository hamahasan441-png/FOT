package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.qx.QxPatternResearch

/** The test of the patterns that have names, on one imported dataset or on all markets of its kind. It goes on while the owner looks at another screen. */
class PatternResearch internal constructor(private val controller: AutonomousController, private val research: () -> QxPatternResearch?) {
    /** The last answer and the dataset it belongs to. */
    var result: Pair<String, QxPatternResearch.Result.Done>? by mutableStateOf(null)
        private set
    private val job = ResearchJob(controller, "fot-patterns")
    val working: String? get() = job.working
    val note: Pair<String, String>? get() = job.note

    fun stop() = job.stop()

    /** How many markets a test of all would read. */
    fun markets(datasetId: String): Int = research()?.markets(datasetId) ?: 0

    fun test(datasetId: String, size: Int, all: Boolean = false) {
        if (working != null) return
        result = null
        job.run(datasetId) { stop ->
            val r = research() ?: return@run "Catalog dataset unavailable."
            val got = try { r.run(datasetId, size, all, stop) } catch (_: InterruptedException) { return@run "Stopped. Nothing was kept, and nothing was counted." }
            when (got) {
                is QxPatternResearch.Result.Unavailable -> got.reason
                is QxPatternResearch.Result.Done -> {
                    // A result that cannot be stored is still shown.
                    val memory = controller.p23Facade.memoryStore
                    val saved = runCatching { r.remember(got, KnowledgeLedger(memory), memory) }.isSuccess
                    controller.publish { result = datasetId to got }
                    controller.memoryChanged()
                    QxPatternResearch.answer(got.study) + if (saved) "" else " The answer could not be saved in Memory."
                }
            }
        }
    }
}
