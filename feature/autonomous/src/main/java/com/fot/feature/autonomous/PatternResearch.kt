package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.qx.QxPatternResearch
import com.fot.core.p23.qx.QxShapeResearch

/** The test of the patterns that have names, on one imported dataset or on all markets of its kind, and the search for patterns without one. Both go on while the owner looks at another screen. */
class PatternResearch internal constructor(private val controller: AutonomousController, private val research: () -> QxPatternResearch?, private val unnamed: () -> QxShapeResearch?) {
    /** The last answer and the dataset it belongs to. */
    var result: Pair<String, QxPatternResearch.Result.Done>? by mutableStateOf(null)
        private set
    /** The same for patterns without a name. */
    var shapes: Pair<String, QxShapeResearch.Result.Done>? by mutableStateOf(null)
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
            val got = try { r.run(datasetId, size, all, stop) } catch (_: InterruptedException) { return@run STOPPED }
            when (got) {
                is QxPatternResearch.Result.Unavailable -> got.reason
                is QxPatternResearch.Result.Done -> {
                    val unsaved = keep { ledger, memory -> r.remember(got, ledger, memory) }
                    controller.publish { result = datasetId to got }
                    QxPatternResearch.answer(got.study) + unsaved
                }
            }
        }
    }

    fun search(datasetId: String, size: Int) {
        if (working != null) return
        shapes = null
        job.run(datasetId) { stop ->
            val r = unnamed() ?: return@run "Catalog dataset unavailable."
            val got = try { r.run(datasetId, size, stop) } catch (_: InterruptedException) { return@run STOPPED }
            when (got) {
                is QxShapeResearch.Result.Unavailable -> got.reason
                is QxShapeResearch.Result.Done -> {
                    val unsaved = keep { ledger, memory -> r.remember(got, ledger, memory) }
                    controller.publish { shapes = datasetId to got }
                    QxShapeResearch.answer(got) + unsaved
                }
            }
        }
    }

    /** A result that cannot be stored is still shown, and this says that it is not stored. */
    private fun keep(store: (KnowledgeLedger, ResearchMemoryStore) -> Unit): String {
        val memory = controller.p23Facade.memoryStore
        val saved = runCatching { store(KnowledgeLedger(memory), memory) }.isSuccess
        controller.memoryChanged()
        return if (saved) "" else " The answer could not be saved in Memory."
    }

    private companion object {
        const val STOPPED = "Stopped. Nothing was kept, and nothing was counted."
    }
}
