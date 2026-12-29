package com.fot.core.p23.qx

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.TrialCount
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorSyntaxException
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.quant.factor.FormulaOrigin
import com.fot.core.p23.quant.factor.FormulaSearch
import com.fot.core.p23.quant.factor.FormulaSearchResult
import com.fot.core.p23.quant.factor.FoundFormula
import com.fot.core.p23.quant.factor.RankIc
import com.fot.core.p23.quant.factor.TimingResult
import com.fot.core.p23.quant.factor.TimingStudy
import java.util.Locale

/**
 * Looks for formulas that time one imported instrument, stores what it found, and turns a formula into a recipe
 * for the research protocol. Every formula that ran is a trial of the family that the recipe is tested in.
 */
class QxFormulaDiscovery(
    private val catalog: FileDatasetCatalog,
    private val trials: TrialRegistry?,
    /** The first time that the study may read, or null for the oldest bar. */
    private val fromMs: Long?,
    private val developmentLimit: (String) -> Long?,
) {
    constructor(catalog: FileDatasetCatalog, trials: TrialRegistry?, developmentLimit: (String) -> Long?) : this(catalog, trials, null, developmentLimit)

    sealed interface Result {
        data class Unavailable(val reason: String) : Result
        /** [trials] is null when nothing is stored or the search was stopped. */
        class Done(val series: MarketSeries, val samples: Int, val search: FormulaSearchResult, val trials: TrialCount?) : Result
    }

    fun run(datasetId: String, budget: Int = BUDGET, cancelled: () -> Boolean = { false }, progress: (Int, Int) -> Unit = { _, _ -> }): Result =
        with(datasetId) { bars, study ->
            // The same bars always start the same search.
            val seed = Hashing.sha256("$datasetId|${bars.series.candles.last().openTimeEpochMs}").take(15).toLong(16)
            FormulaSearch(study, MAX_TEXT, QxStrategyRecipe.MAX_REACH, seed).run(budget, cancelled, progress)
        }

    /** The same questions for one formula that a person or a model wrote. It counts as a trial too. */
    fun examine(datasetId: String, formula: String): Result {
        val expression = try { FactorLibrary.find(formula.trim())?.expression ?: FactorExpression.parse(formula) } catch (e: FactorSyntaxException) { return Result.Unavailable("Invalid formula: ${e.message}") }
        val reason = when {
            expression.crossSectional -> "The formula compares several instruments. This study looks at one."
            expression.lookback > TimingStudy.MAX_LOOKBACK -> "The formula reaches back more than ${TimingStudy.MAX_LOOKBACK} bars."
            else -> null
        }
        if (reason != null) return Result.Unavailable(reason)
        var missing: String? = null
        val result = with(datasetId) { _, study ->
            missing = expression.missing(study.fields)
            val r = if (missing != null) null else study.examine(expression)
            FormulaSearchResult(listOfNotNull(r?.let { FoundFormula(it, FormulaOrigin.WRITTEN, emptyList()) }), if (missing != null) emptyList() else listOf(expression.signalFingerprint), 0, false)
        }
        return when {
            missing != null -> Result.Unavailable("The formula needs $missing, which this dataset does not have.")
            result is Result.Done && result.search.found.isEmpty() -> Result.Unavailable("The formula has the same or no value on most bars, so nothing can be measured.")
            else -> result
        }
    }

    /** Looks once at each of a few formulas that came with a reason. Every one counts as a trial. One that needs more than the data has is left out. */
    fun compare(datasetId: String, formulas: List<FactorExpression>, cancelled: () -> Boolean = { false }): Result = with(datasetId) { _, study ->
        val usable = formulas.filter { it.missing(study.fields) == null }.distinctBy { it.signalFingerprint }
        FormulaSearchResult(usable.mapNotNull { e -> if (cancelled()) null else study.examine(e)?.let { FoundFormula(it, FormulaOrigin.WRITTEN, emptyList()) } }, usable.map { it.signalFingerprint }, 0, cancelled())
    }

    private fun with(datasetId: String, search: (StudyBars.Ready, TimingStudy) -> FormulaSearchResult): Result {
        val bars = when (val b = StudyBars.load(catalog, datasetId, QxResearchBridge.MAX_BARS, fromMs, developmentLimit)) {
            is StudyBars.Unavailable -> return Result.Unavailable(b.reason)
            is StudyBars.Ready -> b
        }
        val study = TimingStudy.of(bars.series, bars.tradedVolume)
            ?: return Result.Unavailable("The formula search needs at least ${TimingStudy.MIN_BARS} bars. The dataset has ${bars.series.candles.size} that may be read.")
        val found = search(bars, study)
        // Nobody sees the scores of a stopped search, so they cannot influence a choice.
        val count = if (found.cancelled || found.tried.isEmpty()) null else trials?.recordAll(QxRecipeCompiler.strategyId(FAMILY), QxResearchBridge.hypothesisId(datasetId, FAMILY),
            found.tried, QxResearchBridge.market(bars.series))
        return Result.Done(bars.series, study.samples, found, count)
    }

    /** Stores the answer, also when it is negative. The same search again stores nothing. Returns the number of new claims. */
    fun remember(done: Result.Done, ledger: KnowledgeLedger, memory: ResearchMemoryStore): Int {
        val search = done.search
        val datasetId = done.series.datasetId ?: return 0
        val manifest = catalog.get(datasetId) ?: return 0
        if (search.cancelled || search.found.isEmpty()) return 0
        val end = done.series.candles.last().openTimeEpochMs + done.series.timeframe.minutes * 60_000L
        val runId = "formula-search:" + Hashing.sha256((listOf(datasetId, done.series.candles.first().openTimeEpochMs, end) + search.tried.sorted()).joinToString("|")).take(24)
        if (memory.all().any { it.runId == runId }) return 0
        val claims = StudyClaims(ledger, runId, "formula-search", listOf(datasetId), manifest.instrument,
            ClaimEvidenceContext(manifest.instrument, manifest.assetClass, done.series.timeframe.label, sampleUnit = "periods", dataToMs = end),
            search.tried.size, listOf("No costs are deducted.", "A correlation in the past is no proof of a cause."))
        val held = search.held
        var stored = claims.add(answer(search), if (held.isEmpty()) ResearchMemoryCategory.REJECTED_HYPOTHESIS else ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT,
            if (held.isEmpty()) KnowledgeSubject.NEGATIVE else KnowledgeSubject.FACTOR, "formula:search")
        for (f in held) stored += claims.add(line(f.result), ResearchMemoryCategory.UNTESTED_ASSUMPTION, KnowledgeSubject.FACTOR, "formula:${f.result.expression.text.take(150)}")
        return stored
    }

    companion object {
        /** Formulas of one search. */
        const val BUDGET = 240
        const val SOURCE = "local/formula-search"
        /** The score of a rule repeats the formula, so a rule holds a shorter formula than the language allows. */
        private const val MAX_TEXT = 160
        internal val FAMILY = QxRecipeFamily.FACTOR_SCORE

        /** An untested recipe: buy when the score of the formula leaves its usual range on the better side. */
        fun test(done: Result.Done, found: FoundFormula): QxFactorTest? {
            val datasetId = done.series.datasetId ?: return null
            val r = found.result
            val text = r.expression.text
            val side = if (r.low) "Low" else "High"
            val recipe = QxStrategyRecipe(FAMILY, 20, 50, 14, 50, atrMultiple = 1.5, targetR = 2.0,
                hypothesis = "$side values of the formula came before higher prices ${TimingStudy.HORIZON} bars later, also in the later part of the study.",
                alternative = r.explainedBy?.let { "'${it.lowercase()}' explains the effect, and the formula adds nothing to it." } ?: "The effect is chance, or it is smaller than the costs.",
                formula = if (r.low) "-1 * ($text)" else text, scoreBars = TimingStudy.SCORE_BARS, entryScore = 1.0)
            if (recipe.errors().isNotEmpty()) return null
            val candles = done.series.candles
            val from = candles.first().openTimeEpochMs
            val to = candles.last().openTimeEpochMs
            val audit = Hashing.sha256(listOf(datasetId, from, to, recipe.configurationKey()).joinToString("|"))
            return QxFactorTest(QxAiDraft(datasetId, done.series.symbol, done.series.timeframe, SOURCE, audit, recipe, comparedSignals = done.search.tried.size),
                from, to, to + done.series.timeframe.minutes * 60_000L)
        }

        fun answer(search: FormulaSearchResult): String {
            val held = search.held
            val tried = if (search.tried.size == 1 && search.found.size == 1) "It is the only one that was tried, and it was checked on later data." else "${search.tried.size} formulas were tried and ${search.found.size} of them checked on later data."
            // Said as fully as the opposite: "1 held" left open what held.
            val went = "${if (held.size == 1) "1 formula" else "${held.size} formulas"} went with the next move in both parts of the data"
            val beyond = held.count { it.result.explainedBy == null }
            return when {
                held.isEmpty() -> "No formula went with the next move in both parts of the data. $tried"
                beyond == 0 -> "$went, but a simpler cause explains ${if (held.size == 1) "it" else "each of them"}. $tried"
                else -> "$went, ${if (held.size == 1) "" else "$beyond of them "}also beyond the simpler causes. $tried"
            }
        }

        private fun ic(x: RankIc) = String.format(Locale.ROOT, "%+.3f (t %.1f)", x.mean, x.tStat)

        fun line(r: TimingResult): String =
            "${if (r.low) "Low" else "High"} values of ${r.expression.text} came before higher prices: rank correlation ${ic(r.first)} in the first part, ${ic(r.later)} in the later part. " +
                (r.explainedBy?.let { "Little is left when '${it.lowercase()}' is held equal." } ?: "It is still there when the last move, the trend, the size of the moves and the time of the day are held equal.") +
                (r.expression.unitConflict?.let { " Its answer depends on the currency or the size of a lot, because $it" } ?: "")
    }
}
