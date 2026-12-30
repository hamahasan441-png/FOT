package com.fot.core.p23.qx

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketConditions
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardPlanner
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.research.HypothesisTemplates
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.AssetClass
import com.fot.core.p23.agent.formulaFields
import kotlinx.serialization.Serializable
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.omega.account.AccountCheck
import com.fot.core.p23.omega.account.AccountFacts
import com.fot.core.p23.omega.account.AccountQuestion
import com.fot.core.p23.omega.account.AccountResult
import com.fot.core.p23.quant.replay.QuoteFills
import com.fot.core.p23.v4.ResearchLoopBudgets
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.core.p23.v4.protocol.ResearchDossier
import com.fot.core.p23.v4.protocol.ResearchProtocol
import com.fot.core.p23.v4.protocol.ResearchProtocolSpec
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule

/** First bounded research bridge: existing, named rule-based hypotheses, not AI-invented strategies. */
@Serializable
enum class QxResearchIdea { ATR_STOP_COMPARISON, STRUCTURE_MOMENTUM_COMPARISON }

@Serializable
data class QxResearchRequest(
    val selection: DatasetSource.Catalog,
    val idea: QxResearchIdea,
    val assetClass: AssetClass,
    val costs: ExecutionCosts,
    /** Explicit open-time boundary reserved outside the development range. Not proof it is unseen. */
    val reservedFromMs: Long,
    val frozenAtMs: Long,
    val seed: Long = 20261221L,
    val aiDraft: QxAiDraft? = null,
    val maxHoldingBars: Int? = null,
    /** See [ResearchProtocolSpec.design]. Plans saved before design 2 have no value and keep design 1. */
    val design: Int = 1,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val timing: WalkForwardTiming? = null,
)

sealed interface QxResearchPreparation {
    class Ready internal constructor(
        val spec: ResearchProtocolSpec,
        val datasetFingerprint: String,
        val developmentBars: Int,
        val reservedFromMs: Long,
    ) : QxResearchPreparation
    data class Blocked(val reason: String) : QxResearchPreparation
}

/**
 * Prepares immutable, explicit development-only experiments on one catalog selection.
 * Reuses the existing strategy factory, hypothesis templates and V4 research protocol.
 * No generated code, broker orders, unapproved promotion or claim of final validation.
 */
class QxResearchBridge(private val resolver: DatasetSourceResolver) {
    companion object {
        const val MIN_BARS = 800
        /** Design 2: more than one year of five-minute bars around the clock. */
        const val MAX_BARS = 120_000
        const val MAX_BARS_DESIGN_1 = 20_000
        const val CURRENT_DESIGN = 4
        /** From design 4 on a test window is long enough for this many trades of the rule. */
        const val TRADES_PER_WINDOW = 10
        /** Design 2 always has a time exit. Without one, no gap between training and test bars is long enough. */
        const val DEFAULT_HOLDING_BARS = 60
        private const val MAX_RUNTIME_MS = 1_800_000L
        private val GRID = listOf(0.8, 1.0, 1.25)

        /** Stop and target around those of [strategy]. */
        private fun stabilityGrid(strategy: StrategyDefinition): List<WalkForwardVariant> {
            val target = strategy.targetRule as? TargetRule.RiskReward ?: return emptyList()
            fun stop(by: Double): Pair<StopRule, Double>? = when (val s = strategy.stopRule) {
                is StopRule.AtrMultiple -> s.copy(multiplier = s.multiplier * by) to s.multiplier * by
                is StopRule.Structure -> s.copy(scale = s.scale * by) to s.scale * by
                is StopRule.Percent -> null
            }
            // A neighbour is measured and never traded, so its target may lie below the smallest one that a strategy may have.
            fun limits(multiple: Double) = strategy.riskRequirements.let { if (multiple < it.minRiskReward) it.copy(minRiskReward = multiple) else it }
            return GRID.flatMap { s -> GRID.mapNotNull { t -> stop(s)?.let { (rule, size) ->
                val multiple = target.multiple * t
                WalkForwardVariant("stop x$s target x$t", strategy.copy(stopRule = rule, targetRule = target.copy(multiple = multiple), riskRequirements = limits(multiple)),
                    mapOf("stop" to size, "target" to multiple))
            } } }
        }

        /** Together with the strategy ID this names the family whose trials are counted. */
        fun hypothesisId(datasetId: String, family: QxRecipeFamily): String =
            "qx-ai-" + com.fot.core.p23.common.Hashing.sha256(datasetId + "|" + family.name).take(16)

        /** The prices that a search on [series] reads. */
        internal fun market(series: com.fot.core.autonomous.execution.MarketSeries) =
            com.fot.core.autonomous.stats.TrialMarket(series.symbol, series.timeframe.label, series.candles.first().openTimeEpochMs, series.candles.last().openTimeEpochMs)
    }

    fun prepare(request: QxResearchRequest): QxResearchPreparation {
        fun blocked(reason: String) = QxResearchPreparation.Blocked(reason)
        val from = request.selection.fromMs ?: return blocked("Explicit development start required.")
        val to = request.selection.toMs ?: return blocked("Explicit development end required.")
        if (from <= 0L || to < from || request.reservedFromMs <= to || request.frozenAtMs <= 0L) {
            return blocked("Invalid development range, reserved boundary or freeze time.")
        }
        if (request.assetClass == AssetClass.UNKNOWN) return blocked("Select the instrument asset class.")
        if (request.design !in 1..CURRENT_DESIGN) return blocked("This plan needs a newer version of the app.")
        if (request.maxHoldingBars != null && request.maxHoldingBars !in 1..60)
            return blocked("Holding horizon must be 1–60 closed bars.")
        val costs = request.costs
        if (!costs.isCostly) {
            return blocked("An explicit non-zero friction assumption is required.")
        }
        val dataset = when (val resolved = resolver.resolve(request.selection)) {
            is DatasetResolveResult.Unavailable -> return blocked(resolved.code + ": " + resolved.message)
            is DatasetResolveResult.Resolved -> resolved.dataset
        }
        val p = dataset.provenance
        val series = dataset.series
        if (p.source != request.selection || p.datasetId != request.selection.datasetId ||
            series.datasetId != p.datasetId) return blocked("Selected dataset identity mismatch.")
        if (p.isSynthetic || series.isSynthetic || p.licence.isBlank() ||
            p.licence.equals(DatasetProvenance.LICENCE_UNKNOWN, true) ||
            p.licence.equals(DatasetProvenance.LICENCE_SYNTHETIC, true)) {
            return blocked("This bridge requires a non-synthetic catalog dataset with a declared licence.")
        }
        val bars = series.candles
        val maxBars = if (request.design == 1) MAX_BARS_DESIGN_1 else MAX_BARS
        if (bars.size !in MIN_BARS..maxBars) return blocked("Development window must contain $MIN_BARS..$maxBars bars.")
        val step = series.timeframe.minutes * 60_000L
        var previous = 0L
        for (bar in bars) {
            val time = bar.openTimeEpochMs
            if (previous > 0L && time - previous in 1 until step)
                return blocked("The bar of ${java.time.Instant.ofEpochMilli(previous)} was not complete when the next one started. Import the data again: the import leaves such bars out.")
            if (time < from || time > to || time <= previous || time > Long.MAX_VALUE - step ||
                time + step > request.reservedFromMs) return blocked("Invalid chronology or candle crosses the reserved boundary.")
            if (!listOf(bar.open, bar.high, bar.low, bar.close).all { it.isFinite() && it > 0.0 } ||
                bar.high < maxOf(bar.open, bar.close, bar.low) || bar.low > minOf(bar.open, bar.close) ||
                (series.volumeAvailable && (!bar.volume.isFinite() || bar.volume < 0.0))) {
                return blocked("Invalid OHLC or declared volume in development range.")
            }
            previous = time
        }
        val fingerprint = DatasetFingerprint.v2(bars, series.timeframe.minutes, series.volumeAvailable)
        if (p.fingerprintVersion != 2 || p.fingerprint != fingerprint) return blocked("Dataset fingerprint mismatch.")
        val base = ResearchStrategyFactory.baseTrend()
        val (templateId, seedCandidate) = when (request.idea) {
            QxResearchIdea.ATR_STOP_COMPARISON -> "stop_loss_model_expectancy" to ResearchStrategyFactory.stopModelCandidate(base)
            QxResearchIdea.STRUCTURE_MOMENTUM_COMPARISON -> "structure_momentum_oos" to ResearchStrategyFactory.structureMomentumCandidate()
        }
        val template = checkNotNull(HypothesisTemplates.byId(templateId))
        val seedHypothesis = HypothesisTemplates.toHypothesis(template, request.frozenAtMs)
        val seed = seedHypothesis.copy(
            requiredDatasets = listOf("Explicit catalog OHLC development window; source-declared licence; no order-flow claim"),
            limitations = seedHypothesis.limitations + listOf(
                "Rule-based seed, not a novel AI discovery.",
                "Reserved boundary ${request.reservedFromMs} is excluded from this protocol; prior access and final holdout isolation are not certified.",
                "Source authenticity and costs are not independently verified.",
            ),
            syntheticResearchOnly = false,
        )
        val draft = request.aiDraft
        if (draft != null && (draft.datasetId != p.datasetId || draft.symbol != series.symbol ||
                draft.timeframe != series.timeframe)) return blocked("AI draft belongs to another dataset, instrument or timeframe.")
        if (draft != null && draft.recipe.errors().isEmpty() && draft.recipe.formula.isNotEmpty())
            draft.recipe.expression().missing(series.formulaFields)?.let { return blocked("The formula needs $it, which this dataset does not have.") }
        val dna = draft?.recipe?.dna
        dna?.reads?.firstOrNull { it !in series.formulaFields }?.let { return blocked("The strategy needs ${it.need}, which this dataset does not have.") }
        if (dna != null && request.maxHoldingBars != null && request.maxHoldingBars != dna.maxBars) return blocked("The strategy states another longest time in a trade.")
        val candidate = if (draft == null) seedCandidate else {
            if (request.assetClass !in base.supportedAssetClasses || series.timeframe !in base.supportedTimeframes)
                return blocked("Baseline does not support this instrument class or timeframe.")
            runCatching { QxRecipeCompiler.compile(draft, request.assetClass, request.frozenAtMs) }
                .getOrElse { return blocked("AI recipe rejected: " + (it.message ?: "invalid recipe")) }
        }
        val h = if (draft == null) seed else seed.copy(
            id = hypothesisId(p.datasetId, draft.recipe.family),
            templateId = "qx-ai-recipe-v1",
            researchQuestion = "Does the proposed ${draft.recipe.family.name} recipe improve cost-adjusted expectancy versus baseline?",
            proposedExplanation = draft.recipe.hypothesis,
            expectedMeasurableEffect = "Higher out-of-sample expectancy after explicit costs versus baseline; not a forecast.",
            strategyConfigurations = listOf(candidate.id + "@" + candidate.version),
            templateConfigurations = listOf("model=" + draft.modelId, "audit=" + draft.auditId, "recipeKey=" + draft.recipe.configurationKey()) +
                (if (draft.comparedSignals > 0) listOf("comparedSignals=" + draft.comparedSignals) else emptyList()),
            baselineComparison = base.id + "@" + base.version,
            testingMethodology = "Frozen candidate versus baseline through existing research protocol; development range only.",
            acceptanceCriteria = listOf("Positive cost-adjusted out-of-sample expectancy exceeding baseline; all scientific gates apply."),
            rejectionCriteria = listOf("Non-positive expectancy, failure to improve on baseline, or invalid scientific evidence."),
            limitations = seed.limitations.filterNot { it == "Rule-based seed, not a novel AI discovery." } + listOf(
                if (draft.comparedSignals > 0) "The formula was chosen from ${draft.comparedSignals} compared signals on data that can include this range, so this test is not independent evidence."
                else "AI hypothesis is untested; no historical candles were sent to the model.",
                "Alternative explanation: " + draft.recipe.alternative,
                (if (dna == null) "Bounded long-only recipe" else "Built from fixed parts") + "; final holdout and cross-run novelty not certified.",
            ),
        )
        request.timing?.let { timing ->
            if (request.design < 2) return blocked("Custom windows require a current research plan.")
            timing.problem(bars.size)?.let { return blocked(it) }
        }
        val test = maxOf(100, bars.size / 50)
        val config = request.timing?.config(request.seed) ?: if (request.design == 1) WalkForwardConfig(inSampleBars = 300, testBars = 100,
            trainValidationRatios = listOf(0.7), minEvaluatedWindows = 2,
            monteCarloRuns = 50, monteCarloSeed = request.seed)
        // Every bar after the first training block belongs to exactly one test window.
        else WalkForwardConfig(inSampleBars = 3 * test, testBars = test, stepBars = test, trainValidationRatios = listOf(0.7),
            minEvaluatedWindows = 3, monteCarloRuns = 1_000, monteCarloSeed = request.seed, tradesPerTest = TRADES_PER_WINDOW.takeIf { request.design >= 4 })
        if (WalkForwardPlanner.plan(bars.size, config, config.trainValidationRatios.first()).size < 2) return blocked("Insufficient planned walk-forward folds.")
        val spec = ResearchProtocolSpec(hypothesis = h, dataset = request.selection,
            strategy = candidate, variants = listOf(WalkForwardVariant("baseline", base),
                WalkForwardVariant("candidate", candidate)),
            splitPlan = config, costs = costs, seed = request.seed, assetClass = request.assetClass,
            maxHoldingBars = request.maxHoldingBars ?: dna?.maxBars ?: DEFAULT_HOLDING_BARS.takeIf { request.design >= 2 }, generatedAtMs = request.frozenAtMs, minBars = MIN_BARS, expectedDatasetFingerprint = fingerprint,
            design = request.design, stabilityGrid = if (request.design == 1) emptyList() else stabilityGrid(candidate))
        return QxResearchPreparation.Ready(spec, fingerprint, bars.size, request.reservedFromMs)
    }

    /** Caller supplies the existing persistent protocol instance; this bridge owns no duplicate store. */
    fun run(prepared: QxResearchPreparation.Ready, protocol: ResearchProtocol,
            options: ProtocolRunOptions = ProtocolRunOptions()): ResearchDossier =
        protocol.run(prepared.spec, ResearchLoopBudgets(maxCycles = 1, maxExperiments = 1,
            maxRuntimeMs = if (prepared.spec.design == 1) 120_000L else MAX_RUNTIME_MS), options)

    /**
     * Trades the test windows of the plan with an account of the owner. It writes nothing, and it reads no reserved bar.
     * [rateId] names the dataset with the exchange rate when the account has another currency than the prices.
     */
    fun account(prepared: QxResearchPreparation.Ready, question: AccountQuestion, catalog: DatasetCatalog, rateId: String?): AccountResult {
        val dataset = when (val found = resolver.resolve(prepared.spec.dataset)) {
            is DatasetResolveResult.Unavailable -> return AccountResult.Unavailable(found.message)
            is DatasetResolveResult.Resolved -> found.dataset
        }
        val bars = dataset.series.candles
        if (dataset.provenance.fingerprint != prepared.datasetFingerprint || bars.last().openTimeEpochMs >= prepared.reservedFromMs) return AccountResult.Unavailable("The data of this plan has changed.")
        val spec = prepared.spec
        val work = SeriesWorkspace(dataset.series)
        val windows = ResearchProtocol.windows(spec, dataset, work).ifEmpty { return AccountResult.Unavailable("The plan has no test window.") }
        val terms = question.terms
        val from = windows.first().testStart
        val to = windows.last().testEnd
        val rate = if (!terms.needsRate) null else rateId?.let { AccountFacts.rates(catalog, it, terms.quoteCurrency, terms.currency, bars[from].openTimeEpochMs, bars[to].openTimeEpochMs) }
            ?: return AccountResult.Unavailable("There is no dataset with the exchange rate from ${terms.quoteCurrency} to ${terms.currency} for this time. Import one first.")
        val hours = dataset.provenance.datasetId?.let(catalog::get)?.let(AccountFacts::hours)
        return AccountCheck.run(ResearchProtocol.backtestRequest(spec, dataset, work), from, to, question, MarketConditions(hours, rate))
    }

    /** Fills the trades of the plan at the bid and ask that are saved for its last days. It writes nothing, and it reads no reserved bar. */
    fun quotes(prepared: QxResearchPreparation.Ready, fills: QuoteFills, cancelled: () -> Boolean = { false }): QuoteFills.Answer {
        val dataset = when (val found = resolver.resolve(prepared.spec.dataset)) {
            is DatasetResolveResult.Unavailable -> return QuoteFills.Answer.Unavailable(found.message)
            is DatasetResolveResult.Resolved -> found.dataset
        }
        if (dataset.provenance.fingerprint != prepared.datasetFingerprint || dataset.series.candles.last().openTimeEpochMs >= prepared.reservedFromMs) return QuoteFills.Answer.Unavailable("The data of this plan has changed.")
        return fills.run(prepared.spec.strategy, dataset.series, prepared.spec.costs, management = PositionManagement(maxBarsInTrade = prepared.spec.maxHoldingBars), cancelled = cancelled)
    }

    /** Tests the plan again to show its trades. It writes nothing, and it reads no reserved bar. */
    fun replay(prepared: QxResearchPreparation.Ready, stored: com.fot.core.autonomous.research.ExperimentRecord?, interrupted: () -> Boolean = { false }): QxReplayResult = replay(prepared, stored, false, interrupted)

    /** [forFile] also gives the capital of every bar, and leaves out the slow comparison of the parts of the rule. */
    fun replay(prepared: QxResearchPreparation.Ready, stored: com.fot.core.autonomous.research.ExperimentRecord?, forFile: Boolean, interrupted: () -> Boolean): QxReplayResult =
        when (val found = resolver.resolve(prepared.spec.dataset)) {
            is DatasetResolveResult.Unavailable -> QxReplayResult.Unavailable(found.message)
            is DatasetResolveResult.Resolved -> QxRunReplay.of(prepared, found.dataset, stored, forFile, interrupted)
        }
}
