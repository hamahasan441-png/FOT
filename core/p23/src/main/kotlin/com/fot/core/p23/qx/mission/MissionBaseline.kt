package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.AssetClass
import com.fot.core.model.Direction
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.omega.dna.DnaSearch
import com.fot.core.p23.quant.factor.FormulaSearch
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.qx.researcher.SchoolLibrary
import com.fot.core.p23.v4.protocol.ResearchProtocolSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What needs no research at all: doing nothing, holding, and one simple rule. */
@Serializable
data class Benchmark(val name: String, val netReturnPct: Double?, val maxDrawdownPct: Double?, val trades: Int, val expectancyR: Double? = null, val sharpe: Double? = null,
                     /** Why there is no number, or empty. */
                     val problem: String = "")

/**
 * Written once before the first study and never changed. Every rule of the mission is compared with it. The hash covers
 * the instruction, the data, the costs, the versions of the code and the results of the benchmarks.
 */
@Serializable
data class MissionBaseline(
    val idea: String,
    val objective: String,
    val datasetId: String,
    val fingerprint: String,
    val fromMs: Long,
    val toMs: Long,
    val bars: Int,
    val costs: ExecutionCosts,
    /** Together with the bars it fixes every random number of the mission. */
    val seed: String,
    val code: List<String>,
    val benchmarks: List<Benchmark>,
    val frozenAtMs: Long,
    val hash: String = "",
) {
    /** False when anything in it is not what was frozen. */
    val intact: Boolean get() = hash == hashOf(this)

    companion object {
        const val SEED = "fot-omega-1"
        const val OBJECTIVE = "Find a rule whose result after costs is better than doing nothing, holding and a simple trend rule, on bars that were not used to find it."
        const val SEARCH_POLICY = "bounded-discovery-2"
        val CODE = listOf(SEARCH_POLICY, SharedExecutionResult.ENGINE_VERSION, ResearchProtocolSpec.PROTOCOL_VERSION, "design-${QxResearchBridge.CURRENT_DESIGN}", DnaSearch.VERSION, FormulaSearch.VERSION)

        private val json = Json { encodeDefaults = true }
        private fun hashOf(b: MissionBaseline) = Hashing.sha256(json.encodeToString(serializer(), b.copy(hash = "")))

        internal fun levels(m: ResearchMission, nowMs: Long): MissionBaseline {
            val p = checkNotNull(m.levelRun).plan
            val d = checkNotNull(m.data)
            return MissionBaseline(m.goal.text, "Predict a first touch and compare a close back beyond the zone with waiting for confirmation after costs.",
                d.datasetId, d.fingerprint, d.fromMs, d.developmentToMs, d.developmentBars, d.costs, p.request.seed.toString(),
                listOf(p.version, p.hash), listOf(Benchmark("No trade", 0.0, 0.0, 0)), nowMs).let { it.copy(hash = hashOf(it)) }
        }

        fun of(m: ResearchMission, series: MarketSeries, nowMs: Long): MissionBaseline {
            val d = m.data!!
            val c = series.candles
            val schoolIds = if (m.tournament) listOf(StrategyTournament.fingerprint(StrategyTournament.roster(series)), TournamentReview.VERSION)
                else if (m.question != null) listOfNotNull(m.question.group.takeIf { it in SchoolLibrary.byGroup })
                else SchoolLibrary.requested(m.goal.text).map { it.group }
            return MissionBaseline(m.goal.text, OBJECTIVE, d.datasetId, d.fingerprint, d.fromMs, d.developmentToMs, c.size, d.costs, SEED, CODE + schoolIds,
                listOf(Benchmark("No trade", 0.0, 0.0, 0), holding(series, d.costs), simple(series, d.assetClass, d.costs)), nowMs).let { it.copy(hash = hashOf(it)) }
        }

        /** Buys at the first open and sells at the last close, once. */
        private fun holding(series: MarketSeries, costs: ExecutionCosts): Benchmark {
            val c = series.candles
            val price = c.first().open
            val entry = costs.fillPrice(price, Direction.LONG, isEntry = true)
            val exit = costs.fillPrice(c.last().close, Direction.LONG, isEntry = false)
            var peak = price; var fall = 0.0
            for (x in c) { peak = maxOf(peak, x.high); fall = maxOf(fall, (peak - x.low) / peak) }
            return Benchmark("Holding", (exit - entry - costs.commission(1.0, entry) - costs.commission(1.0, exit)) / entry * 100, fall * 100, 1)
        }

        private fun simple(series: MarketSeries, asset: AssetClass, costs: ExecutionCosts): Benchmark {
            val base = ResearchStrategyFactory.baseTrend()
            val run = BacktestLabEngine.run(BacktestLabRequest(base.copy(supportedAssetClasses = base.supportedAssetClasses + asset, supportedTimeframes = base.supportedTimeframes + series.timeframe), series, costs = costs, generatedAtEpochMs = 1L,
                positionManagement = PositionManagement(maxBarsInTrade = QxResearchBridge.DEFAULT_HOLDING_BARS), workspace = SeriesWorkspace(series)))
            val x = run.metrics ?: return Benchmark(SIMPLE, null, null, 0, problem = run.errors.firstOrNull() ?: "The rule could not be tested.")
            return Benchmark(SIMPLE, x.netReturnPct, x.maxDrawdownPct, run.trades.size, x.expectancyR, x.sharpeRatio)
        }

        const val SIMPLE = "Simple trend rule"
    }
}
