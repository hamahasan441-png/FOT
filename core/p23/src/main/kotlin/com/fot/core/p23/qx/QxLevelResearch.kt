package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.TrialCount
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.quant.factor.FactorMarket
import com.fot.core.p23.quant.level.LevelFeatureResult
import com.fot.core.p23.quant.level.LevelShare
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.quant.level.LevelStudyOutcome
import com.fot.core.p23.quant.level.LevelStudyResult
import java.util.Locale

/**
 * Runs [LevelStudy] on one imported dataset, stores what it found, and turns it into a recipe for the
 * research protocol. Every hypothesis of the study is a trial of the family that the recipe is tested in.
 */
class QxLevelResearch(
    private val catalog: FileDatasetCatalog,
    private val trials: TrialRegistry?,
    private val developmentLimit: (String) -> Long?,
) {
    sealed interface Result {
        data class Unavailable(val reason: String) : Result
        /** [trials] is null when nothing is stored, as in a session without persistence. */
        class Done(val series: MarketSeries, val study: LevelStudyResult, val trials: TrialCount?) : Result
    }

    fun run(datasetId: String): Result {
        val manifest = catalog.get(datasetId) ?: return Result.Unavailable("The selected dataset is not in the catalog.")
        val timeframe = manifest.resolution.timeframe ?: return Result.Unavailable("The selected dataset has no bars.")
        FactorMarket.blocked(manifest)?.let { return Result.Unavailable(it) }
        val limit = developmentLimit(datasetId) ?: return Result.Unavailable("Cannot verify frozen research history.")
        val step = timeframe.minutes * 60_000L
        val end = minOf(manifest.timeRangeUtc.lastEventMs, if (limit == Long.MAX_VALUE) limit else limit - step)
        val loaded = CatalogSeriesProvider(catalog).loadRange(datasetId, null, end) as? CatalogLoad.Found ?: return Result.Unavailable("The records of the dataset cannot be read.")
        val series = loaded.series.copy(candles = loaded.series.candles.takeLast(MAX_BARS))
        val volume = manifest.capabilities.hasVolume && manifest.volumeSemantics == DatasetVolumeSemantics.EXCHANGE
        val study = when (val outcome = LevelStudy.run(series, ChartDatasets.assumedCosts(manifest), volume)) {
            is LevelStudyOutcome.Unavailable -> return Result.Unavailable(outcome.reason)
            is LevelStudyOutcome.Done -> outcome.result
        }
        val count = trials?.recordAll(QxRecipeCompiler.strategyId(FAMILY), QxResearchBridge.hypothesisId(datasetId, FAMILY), study.tried)
        return Result.Done(series, study, count)
    }

    /** Stores the answer, also when it is negative. The same study again stores nothing. Returns the number of new claims. */
    fun remember(done: Result.Done, ledger: KnowledgeLedger, memory: ResearchMemoryStore): Int {
        val datasetId = done.series.datasetId ?: return 0
        val manifest = catalog.get(datasetId) ?: return 0
        val study = done.study
        val bars = done.series.candles
        val step = done.series.timeframe.minutes * 60_000L
        val end = bars.last().openTimeEpochMs + step
        val runId = "level-study:" + Hashing.sha256((listOf(datasetId, bars.first().openTimeEpochMs, end) + study.tried).joinToString("|")).take(24)
        if (memory.all().any { it.runId == runId }) return 0
        val claims = StudyClaims(ledger, runId, "level-study", listOf(datasetId), manifest.instrument,
            ClaimEvidenceContext(manifest.instrument, manifest.assetClass, done.series.timeframe.label, sampleUnit = "level visits", dataToMs = end),
            study.tried.size, listOf("No costs are deducted.", "Levels are confirmed swings of ${com.fot.core.indicators.SwingLevels.SIDE_BARS} bars on each side."))
        var stored = claims.add(answer(study), if (study.overallHolds) ResearchMemoryCategory.UNTESTED_ASSUMPTION else ResearchMemoryCategory.REJECTED_HYPOTHESIS,
            if (study.overallHolds) KnowledgeSubject.MARKET_BEHAVIOR else KnowledgeSubject.NEGATIVE, "level:visit")
        for (f in study.held) stored += claims.add(line(f), ResearchMemoryCategory.UNTESTED_ASSUMPTION, KnowledgeSubject.MARKET_BEHAVIOR, "level:${f.feature.name.lowercase()}")
        stored += claims.add(modelLine(study), if (study.model.better) ResearchMemoryCategory.UNTESTED_ASSUMPTION else ResearchMemoryCategory.REJECTED_HYPOTHESIS,
            if (study.model.better) KnowledgeSubject.ALGORITHM else KnowledgeSubject.NEGATIVE, "level:model")
        return stored
    }

    companion object {
        /** About five months of one-minute bars or more than a year of five-minute bars. */
        const val MAX_BARS = 150_000
        const val SOURCE = "local/level-study"
        private val FAMILY = QxRecipeFamily.LEVEL_BOUNCE

        /**
         * An untested recipe: buy after a bar that visits a support and holds it. [filter] adds the better
         * side of one feature. Null when a strategy cannot compute that feature or too few later visits had it.
         */
        fun test(done: Result.Done, filter: LevelFeatureResult? = null): QxFactorTest? {
            val datasetId = done.series.datasetId ?: return null
            val feature = filter?.feature
            if (feature != null && feature.formula == null) return null
            val low = filter != null && filter.score.selection.mean < 0
            val share = (if (filter == null) done.study.later else filter.filtered) ?: return null
            val recipe = QxStrategyRecipe(FAMILY, 20, 50, 14, 50, atrMultiple = 1.5, targetR = 2.0,
                hypothesis = "After a visit that holds a confirmed level" + (if (feature == null) "" else " with ${if (low) "a low" else "a high"} value of '${feature.label.lowercase()}'") +
                    ", the price reversed ${percent(share.reversed)} of the time in the later part of the study, against ${percent(share.chance)} by chance. Support and resistance are counted together.",
                alternative = "The difference is chance, or it is smaller than the costs of ${percent(done.study.costShare)}.",
                formula = feature?.formula?.let { if (low) "-1 * ($it)" else it }.orEmpty(),
                entryScore = if (filter == null) 0.0 else if (low) -filter.threshold else filter.threshold)
            if (recipe.errors().isNotEmpty()) return null
            // The protocol tests the last bars of a longer study.
            val from = done.series.candles.takeLast(QxResearchBridge.MAX_BARS).first().openTimeEpochMs
            val to = done.series.candles.last().openTimeEpochMs
            val audit = Hashing.sha256(listOf(datasetId, from, to, recipe.configurationKey()).joinToString("|"))
            return QxFactorTest(QxAiDraft(datasetId, done.series.symbol, done.series.timeframe, SOURCE, audit, recipe, comparedSignals = done.study.tried.size),
                from, to, to + done.series.timeframe.minutes * 60_000L)
        }

        fun percent(share: Double): String = String.format(Locale.ROOT, "%.1f %%", share * 100)
        private fun points(share: Double) = String.format(Locale.ROOT, "%+.1f", share * 100)

        private fun compared(s: LevelShare) = "${percent(s.reversed)} of ${s.tests} visits reversed, ${percent(s.chance)} expected by chance"

        fun answer(study: LevelStudyResult): String {
            val all = "First part: ${compared(study.first)}. Later part: ${compared(study.later)}."
            return when {
                !study.overallHolds -> "Levels reversed about as often as chance. $all"
                study.first.excess > 0 -> "Levels reversed more often than chance. $all"
                else -> "Levels broke more often than chance. $all"
            }
        }

        fun line(f: LevelFeatureResult): String {
            val more = f.score.selection.mean > 0
            return "${f.feature.label}: ${if (more) "high" else "low"} values came before more reversals" +
                (f.filtered?.let { ". Later part with such values: ${compared(it)} (${points(it.excess)} points)" } ?: "") + "."
        }

        fun modelLine(study: LevelStudyResult): String {
            val m = study.model
            val numbers = String.format(Locale.ROOT, "Log loss on %d later visits: model %.4f, chance %.4f, average of the past %.4f.", m.tests, m.lossModel, m.lossChance, m.lossAverage)
            return (if (m.better) "A small model predicts the outcome of a visit better than chance and better than the average. " else "A small model does not predict the outcome of a visit reliably better than chance. ") + numbers
        }
    }
}
