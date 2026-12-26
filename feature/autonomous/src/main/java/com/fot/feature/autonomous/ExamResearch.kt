package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.exam.ExamDesk
import com.fot.core.p23.omega.exam.ExamOutcome
import com.fot.core.p23.omega.exam.ExamReport
import com.fot.core.p23.omega.exam.Voters

/** Asks the past of the market on the chart whether the engines help, and keeps what came out. */
class ExamResearch internal constructor(private val controller: AutonomousController, private val nowMs: () -> Long) {
    /** The kept exams, the newest first. */
    var reports: List<ExamReport> by mutableStateOf(emptyList())
        private set
    var voters: Voters by mutableStateOf(Voters.ALL)
        private set
    /** Cases that are done, and all of them. Null while the bars are still loaded. */
    var progress: Pair<Int, Int>? by mutableStateOf(null)
        private set
    /** Why something could not be saved, or null. */
    var problem: String? by mutableStateOf(null)
        private set
    private val job = ResearchJob(controller, "fot-exam")
    val working: Boolean get() = job.working != null
    val note: String? get() = job.note?.second
    private val desk: ExamDesk get() = controller.p23Facade.exams

    /** The market on the chart. */
    fun market(): ReadMarket = controller.activeSeries().let { ReadMarket(it.symbol, it.timeframe.label, it.feedId) }

    fun run(most: Int) {
        if (working) return
        progress = null
        val series = controller.activeSeries()
        val costs = controller.chartCosts()
        job.run("exam") { stop ->
            val started = nowMs()
            var told = 0L
            val got = desk.run(series, costs, most, started, controller.datasetCatalog, controller::qxDevelopmentLimit, controller.scenarios::history, { done, all ->
                // The screen cannot show more than this, and each step would wait for it.
                val now = System.nanoTime()
                if (done == all || now - told > STEP_NS) { told = now; controller.publish { progress = done to all } }
            }, stop)
            when (got) {
                is ExamOutcome.Unavailable -> got.reason
                ExamOutcome.Stopped -> "Stopped. Nothing was kept."
                is ExamOutcome.Done -> {
                    val kept = desk.keep(got.report)
                    read()
                    if (kept) "Finished and kept." else "Finished, but it could not be saved. ${desk.problem.orEmpty()}"
                }
            }
        }
    }

    fun stop() = job.stop()

    fun choose(next: Voters) {
        if (next == voters) return
        voters = next
        controller.inBackground { desk.choose(next); read() }
    }

    /** Reads what is kept. */
    fun refresh() = controller.inBackground(::read)

    private fun read() {
        val (r, v, p) = Triple(desk.all(), desk.voters(), desk.problem)
        controller.publish { reports = r; voters = v; problem = p; controller.terminal.readings.reread() }
    }

    private companion object { const val STEP_NS = 200_000_000L }
}
