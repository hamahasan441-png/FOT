package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ChartMarket
import com.fot.core.p23.agent.MarketScan
import com.fot.core.p23.agent.ScanRow
import com.fot.core.p23.agent.factory.Artifact
import com.fot.core.p23.agent.factory.ArtifactKind
import com.fot.core.p23.agent.factory.ArtifactResult
import com.fot.core.p23.agent.factory.ArtifactState

/** Which markets of the app meet a condition now, or at the time of the replay that the chart shows. */
class MarketScans internal constructor(private val controller: AutonomousController, private val nowMs: () -> Long) {
    /** [left] is the number of markets that did not fit into the scan. */
    class Result(val condition: String, val timeframe: Timeframe, val asOfMs: Long, val rows: List<ScanRow>, val left: Int)

    var result: Result? by mutableStateOf(null)
        private set
    private val job = ResearchJob(controller, "fot-scan")
    val working: Boolean get() = job.working != null
    val note: String? get() = job.note?.second

    fun stop() = job.stop()

    fun run(text: String, timeframe: Timeframe) {
        if (working) return
        result = null
        val asOf = controller.terminal.state.replayAsOfMs ?: 0L
        job.run(JOB, readsHistory = false) { stop ->
            val condition = controller.p23Facade.artifacts.names.read(text)
            val control = controller.chartControl
            val all = control.markets().sortedBy { it.listed }
            val rows = try {
                MarketScan(control, timeframe, asOf, nowMs()).run(condition, all.take(MarketScan.MAX_MARKETS)) { if (stop()) throw InterruptedException() }
            } catch (_: InterruptedException) { return@run "Stopped." }
            controller.publish { result = Result(text.trim(), timeframe, asOf, rows, (all.size - MarketScan.MAX_MARKETS).coerceAtLeast(0)) }
            val met = rows.count { it.met }
            if (rows.none { it.value != null }) "No market gave an answer." else "$met of ${rows.count { it.value != null }} markets meet it."
        }
    }

    /** Conditions that the owner or Master AI stored. */
    fun stored(): List<Artifact> = controller.p23Facade.artifacts.all().filter { it.kind == ArtifactKind.FORMULA && it.state == ArtifactState.READY }

    /** Stores [text] under [name]. Returns why that is not possible, or null. */
    fun keep(name: String, text: String): String? = when (val r = controller.p23Facade.artifacts.saveFormula(name, text, "A condition for the scan of the markets.", "owner")) {
        is ArtifactResult.Refused -> r.reason
        is ArtifactResult.Stored -> { controller.chat.tasks.artifactsChanged(); null }
    }

    /** Shows [market] with the bars that were scanned. A replay stays where it is. */
    fun open(market: ChartMarket, timeframe: Timeframe) {
        val id = market.datasetId
        if (id != null) return controller.showDatasetOnChart(id, timeframe)
        controller.terminal.updateActivePane(instrumentId = market.key, timeframeLabel = timeframe.label)
    }

    private companion object { const val JOB = "scan" }
}
