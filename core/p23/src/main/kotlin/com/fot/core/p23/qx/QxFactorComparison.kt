package com.fot.core.p23.qx

import com.fot.core.autonomous.stats.TrialCount
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.ClaimDraft
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.knowledge.LedgerResult
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.quant.factor.CrossSectionalStudy
import com.fot.core.p23.quant.factor.FactorMarket
import com.fot.core.p23.quant.factor.FactorScore
import com.fot.core.p23.quant.factor.FactorScreen
import com.fot.core.p23.quant.factor.RankIc
import java.util.Locale

/** An untested recipe for the research protocol, and the range that its comparison read. */
class QxFactorTest(val draft: QxAiDraft, val fromMs: Long, val toMs: Long, val reservedFromMs: Long)

/**
 * Compares the factor library across datasets and turns a result into a recipe for one instrument.
 * Every signal that ran is a trial of the family that the recipe is tested in, so the deflated
 * Sharpe ratio of a later test allows for the search that found the formula.
 */
class QxFactorComparison(
    private val catalog: FileDatasetCatalog,
    private val trials: TrialRegistry?,
    private val developmentLimit: (String) -> Long?,
) {
    sealed interface Result {
        data class Unavailable(val reason: String) : Result
        /** [trials] is null when nothing is stored, as in a session without persistence. */
        class Done(val market: FactorMarket.Ready, val screen: FactorScreen, val trials: TrialCount?) : Result
    }

    fun run(datasetId: String, cancelled: () -> Boolean = { false }, progress: (Int, Int) -> Unit = { _, _ -> }): Result {
        val market = when (val loaded = FactorMarket.load(catalog, datasetId, developmentLimit = developmentLimit)) {
            is FactorMarket.Unavailable -> return Result.Unavailable(loaded.reason)
            is FactorMarket.Ready -> loaded
        }
        val screen = CrossSectionalStudy.screen(market, cancelled = cancelled, progress = progress)
        // Nobody sees the scores of a stopped comparison, so they cannot influence a choice.
        val count = if (screen.cancelled) null else trials?.recordAll(QxRecipeCompiler.strategyId(FAMILY),
            QxResearchBridge.hypothesisId(datasetId, FAMILY), screen.tried)
        return Result.Done(market, screen, count)
    }

    /**
     * Stores the result as knowledge: each factor that held, a summary with the failures, and a
     * rejection for a factor that held in an earlier comparison and not in this one. The same
     * comparison again stores nothing. Returns the number of new claims.
     */
    fun remember(done: Result.Done, ledger: KnowledgeLedger, memory: ResearchMemoryStore): Int {
        val market = done.market
        val screen = done.screen
        if (screen.cancelled || screen.scores.isEmpty()) return 0
        val end = market.openTimes.last() + market.barMs
        val runId = "factor-comparison:" + Hashing.sha256((market.datasetIds.sorted() + listOf(market.openTimes.first(), end) + screen.tried.sorted()).joinToString("|")).take(24)
        val before = memory.all()
        if (before.any { it.runId == runId }) return 0
        val timeframe = Timeframe.entries.firstOrNull { it.minutes * 60_000L == market.barMs }?.label.orEmpty()
        val names = market.panel.instruments
        val where = "${names.size} instruments (${names.take(6).joinToString()}${if (names.size > 6) ", …" else ""}), $timeframe"
        val context = ClaimEvidenceContext(instrument = "", assetClass = catalog.get(market.datasetIds.first())?.assetClass ?: AssetClass.UNKNOWN,
            timeframe = timeframe, sampleUnit = "periods", dataToMs = end)
        fun claim(statement: String, category: ResearchMemoryCategory, subject: KnowledgeSubject, factor: String?): Int {
            val draft = ClaimDraft(runId = runId, statement = statement, category = category, datasetIds = market.datasetIds, synthetic = false, licenceUnknown = false,
                timeframe = timeframe, strategyVersion = factor?.let { "factor:$it" }.orEmpty(), evidenceContext = context, subject = subject,
                limitations = listOf("No costs are deducted.", "An order between instruments is not the timing of one instrument."))
            return if (ledger.record(draft, KnowledgeTier.T2_STATISTICAL_DISCOVERY, listOf(runId, "signals-tried:${screen.signalsTried}"), ACTOR) is LedgerResult.Accepted) 1 else 0
        }
        fun ic(x: RankIc) = String.format(Locale.ROOT, "%.3f (t %.1f)", x.mean, x.tStat)
        val (held, failed) = screen.scores.partition { it.holds }
        var stored = held.take(MAX_CLAIMS).sumOf { s ->
            claim("${if (s.selection.mean < 0) "Low" else "High"} values of factor ${s.id} came before higher returns in $where: rank IC ${ic(s.selection)} in the first part and " +
                "${ic(s.check)} in the later part, after a correction for ${screen.signalsTried} signals.", ResearchMemoryCategory.UNTESTED_ASSUMPTION, KnowledgeSubject.FACTOR, s.id)
        }
        val faded = failed.filter { it.adjustedP < 0.05 }.take(MAX_CLAIMS).map { it.id }
        stored += claim("Comparison of ${screen.signalsTried} signals in $where: ${held.size} held in both parts." +
            if (faded.isEmpty()) "" else " Strong in the first part only: ${faded.joinToString()}.",
            if (held.isEmpty()) ResearchMemoryCategory.REJECTED_HYPOTHESIS else ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT,
            if (held.isEmpty()) KnowledgeSubject.NEGATIVE else KnowledgeSubject.FACTOR, null)
        val heldBefore = before.filter { it.category == ResearchMemoryCategory.UNTESTED_ASSUMPTION && it.timeframe == timeframe && it.strategyVersion.startsWith("factor:") }
            .mapTo(HashSet()) { it.strategyVersion.removePrefix("factor:") }
        stored += failed.filter { it.id in heldBefore }.sumOf { s ->
            claim("Factor ${s.id} held in an earlier comparison and not in $where: rank IC ${ic(s.selection)} in the first part and ${ic(s.check)} in the later part.",
                ResearchMemoryCategory.REJECTED_HYPOTHESIS, KnowledgeSubject.NEGATIVE, s.id)
        }
        return stored
    }

    companion object {
        private const val ACTOR = "factor-comparison"
        private const val MAX_CLAIMS = 10
        const val SOURCE = "local/factor-comparison"
        private val FAMILY = QxRecipeFamily.FACTOR_SCORE

        /**
         * A recipe with fixed parameters for the first instrument of [market], or null when one
         * instrument cannot compute the formula. A factor whose low values came before the higher
         * returns is reversed.
         */
        fun test(market: FactorMarket.Ready, screen: FactorScreen, score: FactorScore): QxFactorTest? {
            val factor = FactorLibrary.find(score.id) ?: return null
            val timeframe = Timeframe.entries.firstOrNull { it.minutes * 60_000L == market.barMs } ?: return null
            val low = score.selection.mean < 0
            val recipe = QxStrategyRecipe(FAMILY, 20, 50, 14, 50, atrMultiple = 1.5, targetR = 2.0,
                hypothesis = "${if (low) "Low" else "High"} values of ${factor.id} came before higher returns in a comparison of " +
                    "${market.panel.instruments.size} instruments. The same may hold over time for one of them.",
                alternative = "A comparison between instruments may say nothing about the timing of one instrument.",
                formula = if (low) "-1 * (${factor.expression.text})" else factor.id, scoreBars = 60, entryScore = 1.0)
            if (recipe.errors().isNotEmpty()) return null
            val from = market.openTimes.first()
            val to = market.openTimes.last()
            val audit = Hashing.sha256((market.datasetIds + listOf(from, to, factor.expression.fingerprint)).joinToString("|"))
            return QxFactorTest(QxAiDraft(market.datasetIds.first(), market.panel.instruments.first(), timeframe, SOURCE, audit, recipe,
                comparedSignals = screen.signalsTried), from, to, to + market.barMs)
        }
    }
}
