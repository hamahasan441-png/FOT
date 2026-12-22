package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.qx.QxFormulaDiscovery

/** The search for formulas that time one imported instrument. It goes on while the owner looks at another screen. */
class FormulaResearch internal constructor(private val controller: AutonomousController, private val discovery: () -> QxFormulaDiscovery?) {
    /** The last answer and the dataset it belongs to. */
    var result: Pair<String, QxFormulaDiscovery.Result.Done>? by mutableStateOf(null)
        private set
    /** Formulas done and planned, while a search runs. */
    var progress: Pair<Int, Int>? by mutableStateOf(null)
        private set
    private val job = ResearchJob(controller, "fot-formulas")
    val working: String? get() = job.working
    val note: Pair<String, String>? get() = job.note

    fun search(datasetId: String) = work(datasetId) { d, stop ->
        var shown = -1
        d.run(datasetId, cancelled = stop) { done, all ->
            val part = done * 20 / all
            if (part != shown) { shown = part; controller.publish { progress = done to all } }
        }
    }

    fun examine(datasetId: String, formula: String) = work(datasetId) { d, _ -> d.examine(datasetId, formula) }
    fun stop() = job.stop()

    private fun work(datasetId: String, step: (QxFormulaDiscovery, () -> Boolean) -> QxFormulaDiscovery.Result) {
        if (working != null) return
        result = null
        job.run(datasetId) { stop ->
            val d = discovery() ?: return@run "Catalog dataset unavailable."
            val got = try { step(d, stop) } finally { controller.publish { progress = null } }
            when (got) {
                is QxFormulaDiscovery.Result.Unavailable -> got.reason
                is QxFormulaDiscovery.Result.Done -> if (got.search.cancelled) "Stopped. Nothing was kept, and nothing was counted." else {
                    // A result that cannot be stored is still shown.
                    val memory = controller.p23Facade.memoryStore
                    val saved = runCatching { d.remember(got, KnowledgeLedger(memory), memory) }.isSuccess
                    controller.publish { result = datasetId to got }
                    controller.memoryChanged()
                    QxFormulaDiscovery.answer(got.search) + if (saved) "" else " The answer could not be saved in Memory."
                }
            }
        }
    }
}
