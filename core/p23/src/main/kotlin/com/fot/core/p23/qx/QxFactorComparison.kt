package com.fot.core.p23.qx

import com.fot.core.autonomous.stats.TrialCount
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.quant.factor.CrossSectionalStudy
import com.fot.core.p23.quant.factor.FactorMarket
import com.fot.core.p23.quant.factor.FactorScore
import com.fot.core.p23.quant.factor.FactorScreen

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

    companion object {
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
