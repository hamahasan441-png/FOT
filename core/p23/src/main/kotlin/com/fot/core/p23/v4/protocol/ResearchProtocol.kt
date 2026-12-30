package com.fot.core.p23.v4.protocol

import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.live.ResearchRole
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabExporter
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.FoldPlan
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.MarketStress
import com.fot.core.autonomous.execution.MatchedReturns
import com.fot.core.autonomous.execution.PointInTimeGuard
import com.fot.core.autonomous.execution.RandomEntryTest
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.execution.ResolvedDataset
import com.fot.core.autonomous.execution.RiskAdjustedObjective
import com.fot.core.autonomous.execution.SignalModel
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.StateTest
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardOptimizationReport
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardPlanner
import com.fot.core.autonomous.execution.WalkForwardRatioReport
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.execution.WalkForwardVerdict
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.regime.RegimeLabel
import com.fot.core.autonomous.regime.RegimeModels
import com.fot.core.autonomous.regime.RegimeSampleRule
import com.fot.core.autonomous.regime.RegimeTransitions
import com.fot.core.autonomous.research.CriterionCheck
import com.fot.core.autonomous.research.ExperimentAppendResult
import com.fot.core.autonomous.research.ExperimentDatasetRef
import com.fot.core.autonomous.research.ExperimentRecord
import com.fot.core.autonomous.research.FailureAnalysisReport
import com.fot.core.autonomous.research.FailureIntelligence
import com.fot.core.autonomous.research.Hypothesis
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.research.SuccessAnalysisReport
import com.fot.core.autonomous.research.SuccessContext
import com.fot.core.autonomous.research.SuccessIntelligence
import com.fot.core.autonomous.stats.CostStress
import com.fot.core.autonomous.stats.ParameterStabilitySurface
import com.fot.core.autonomous.stats.StatOutcome
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.autonomous.stats.StatVerdict
import com.fot.core.autonomous.stats.TestSight
import com.fot.core.autonomous.stats.TrialMarket
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.model.AssetClass
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.ResearchRunCard
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.agent.RunCardInput
import com.fot.core.p23.agent.knowledge.ClaimDraft
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.ClaimStance
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.knowledge.LedgerResult
import com.fot.core.p23.agent.knowledge.MarketContextFingerprints
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.p23.v4.ResearchLoopBudgets
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/*
 * V5 R04 Research Protocol Orchestrator (`fot-v5/07 §4`): the directive's 15 steps as one auditable,
 * resumable run over one selected dataset. It runs inside the V4 research-loop budgets
 * (`ResearchLoopBudgets`: runtime and experiment caps are the outer limit) and calls the existing
 * engines; it adds no new statistics. It never promotes, never writes T6 and never trades.
 */

/** What a dataset must carry for the experiment (step 2). Synthetic series carry only (synthetic) volume. */
@Serializable
enum class DatasetCapability { VOLUME, AGGRESSOR_SIDE, BOOK_DEPTH, TRADE_IDS, BID_ASK_QUOTES }

/**
 * One protocol run. Everything that changes a result is in [hash]: re-running the same spec on the same
 * dataset reproduces every step hash. [generatedAtMs] is the timestamp written into every artefact.
 */
data class ResearchProtocolSpec(
    val hypothesis: Hypothesis,
    val dataset: DatasetSource,
    val strategy: StrategyDefinition,
    /** Parameter grid for walk-forward selection, PBO and the stability surface; [strategy] is added when absent. */
    val variants: List<WalkForwardVariant> = emptyList(),
    val splitPlan: WalkForwardConfig = WalkForwardConfig(),
    val costs: ExecutionCosts = ExecutionCosts(),
    val seed: Long = 20_261_220L,
    val statPolicy: StatPolicy = StatPolicy.DEFAULT,
    val requiredCapabilities: Set<DatasetCapability> = emptySet(),
    val assetClass: AssetClass = AssetClass.UNKNOWN,
    val generatedAtMs: Long,
    /** Custom signal model for every variant (null = each variant's DSL); recorded by class name. */
    val signalModel: SignalModel? = null,
    val minBars: Int = 300,
    /** Optional exact fingerprint of the selected research range. Legacy specs keep their original hash. */
    val expectedDatasetFingerprint: String? = null,
    val maxHoldingBars: Int? = null,
    /**
     * How a candidate is judged. In design 1 the walk-forward chooses between candidate and baseline, which
     * cannot say whether the candidate is better. In design 2 the candidate is fixed: it is tested on every
     * window, compared with the baseline on the same bars, and with random entries. In design 3 it must also earn
     * with orders that come later and with bars that are missing. In design 4 every window counts, because nothing is
     * learned from the bars before it, and the windows are as long as the trades of the candidate need. A candidate that is
     * not accepted is rejected only when no edge worth having fits its trades any more ([TestSight]).
     */
    val design: Int = 1,
    /** Design 2: neighbours of [strategy] for the stability surface. They are never selected, so they are no trials. */
    val stabilityGrid: List<WalkForwardVariant> = emptyList(),
) {
    init { require(maxHoldingBars == null || maxHoldingBars > 0); require(design in 1..4) }

    val allVariants: List<WalkForwardVariant>
        get() = if (variants.any { it.definition.id == strategy.id && it.definition.version == strategy.version }) variants
        else listOf(WalkForwardVariant("${strategy.id}@${strategy.version}", strategy)) + variants

    fun hash(): String = Hashing.sha256(
        listOf(
            PROTOCOL_VERSION,
            JSON.encodeToString(Hypothesis.serializer(), hypothesis),
            JSON.encodeToString(DatasetSource.serializer(), dataset),
            JSON.encodeToString(StrategyDefinition.serializer(), strategy),
            allVariants.joinToString(";") { v -> v.label + "=" + JSON.encodeToString(StrategyDefinition.serializer(), v.definition) + v.parameterValues.toSortedMap() },
            JSON.encodeToString(WalkForwardConfig.serializer(), splitPlan),
            JSON.encodeToString(ExecutionCosts.serializer(), costs),
            seed,
            JSON.encodeToString(StatPolicy.serializer(), statPolicy),
            requiredCapabilities.map { it.name }.sorted(),
            assetClass.name,
            generatedAtMs,
            signalModel?.let { it::class.java.name } ?: "dsl",
            minBars,
        ).let { parts -> expectedDatasetFingerprint?.let { parts + "expectedDatasetFingerprint=$it" } ?: parts }
            .let { parts -> if (hypothesis.templateId == "qx-ai-recipe-v1") parts + "qx-candidate-attribution/1" else parts }
            .let { parts -> maxHoldingBars?.let { parts + "holding-bars/v1=$it" } ?: parts }
            .let { parts -> if (design == 1) parts else parts + "design=$design" + stabilityGrid.joinToString(";") { v ->
                v.label + "=" + JSON.encodeToString(StrategyDefinition.serializer(), v.definition) + v.parameterValues.toSortedMap() } }
            .joinToString("\n"),
    )

    companion object {
        const val PROTOCOL_VERSION = "fot-research-protocol-1"
        internal val JSON = Json { encodeDefaults = true; explicitNulls = true }
    }
}

/** [haltAfterStep] simulates process death right after that step is committed (tests and diagnostics). */
data class ProtocolRunOptions(val haltAfterStep: Int? = null, val cancellation: OptimizationCancellation = OptimizationCancellation())

@Serializable
data class ProtocolRunState(val runId: String, val specHash: String, val status: ProtocolRunStatus, val steps: List<ProtocolStepRecord>)

@Serializable
data class ProtocolRunFile(val schemaVersion: Int = SCHEMA_VERSION, val runs: List<ProtocolRunState> = emptyList()) {
    companion object { const val SCHEMA_VERSION = 1 }
}

/** Committed step records, one file, schema v1. Each step is saved before the next starts. */
class ProtocolRunStore(file: File? = null, nowMs: () -> Long = { System.currentTimeMillis() }) {
    private val store = file?.let { P23JsonStore(it, ProtocolRunFile.serializer(), schemaVersion = 1, nowMs = nowMs) }
    private val runs = LinkedHashMap<String, ProtocolRunState>()
    var lastLoadWarning: String? = null
        private set

    init {
        when (val loaded = store?.load()) {
            is StoreLoadResult.Loaded -> loaded.value.runs.forEach { runs[it.runId] = it }
            is StoreLoadResult.Corrupt -> lastLoadWarning = "Protocol run store unreadable: ${loaded.message}; started empty."
            else -> Unit
        }
    }

    @Synchronized fun get(runId: String): ProtocolRunState? = runs[runId]

    @Synchronized fun commit(runId: String, specHash: String, record: ProtocolStepRecord, status: ProtocolRunStatus): Boolean {
        val previous = runs[runId]
        val steps = (previous?.steps.orEmpty().filter { it.step != record.step } + record).sortedBy { it.step }
        runs[runId] = ProtocolRunState(runId, specHash, status, steps)
        return persistOrRollback(runId, previous)
    }

    @Synchronized fun setStatus(runId: String, status: ProtocolRunStatus): Boolean {
        val previous = runs[runId] ?: return true
        runs[runId] = previous.copy(status = status)
        return persistOrRollback(runId, previous)
    }

    private fun persistOrRollback(runId: String, previous: ProtocolRunState?): Boolean {
        val s = store ?: return true
        if (s.save(ProtocolRunFile(runs = runs.values.toList()))) return true
        if (previous == null) runs.remove(runId) else runs[runId] = previous
        return false
    }
}

/**
 * The orchestrator. [ledger], [versions] and [trials] are optional: without them steps 13–15 are
 * SKIPPED_WITH_REASON (and the trial count falls back to this run's grid), never faked.
 */
class ResearchProtocol(
    private val experiments: ImmutableExperimentStore,
    private val memory: ResearchMemoryStore,
    private val runs: ProtocolRunStore = ProtocolRunStore(),
    private val catalog: DatasetCatalog? = null,
    private val ledger: KnowledgeLedger? = null,
    private val versions: StrategyVersionStore? = null,
    private val trials: TrialRegistry? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val resolver = DatasetSourceResolver(catalog?.let(::CatalogSeriesProvider))

    /** Mutable state handed from step to step inside one run. */
    private class Ctx(val spec: ResearchProtocolSpec, val specHash: String, val runId: String, val interrupted: () -> Boolean) {
        var dataset: ResolvedDataset? = null
        val work by lazy { SeriesWorkspace(dataset!!.series) }
        var licenceCap: KnowledgeTier? = null
        var backtest: BacktestLabReport? = null
        var lookAheadAtExecution: String? = null
        var failure: FailureAnalysisReport? = null
        var success: SuccessAnalysisReport? = null
        var labels: List<RegimeLabel> = emptyList()
        var wfo: WalkForwardOptimizationReport? = null
        var best: WalkForwardRatioReport? = null
        var guardRan = false
        var sight: TestSight? = null
        val verdicts = ArrayList<DossierVerdict>()
        val stopReasons = ArrayList<String>()
        val downgradeReasons = ArrayList<String>()
        val regimeRows = ArrayList<DossierRegimeRow>()
        val attribution = LinkedHashMap<String, Int>()
        val comparison = ArrayList<DossierComparisonRow>()
        var contradiction = false
        var experimentId: String? = null
        var experimentVerdict: String = "INCONCLUSIVE"
        var runCard: ResearchRunCard? = null
        var claimId: String? = null
        var tierOutcome: String? = null
        var draftVersionId: String? = null

        fun verdict(step: Int, v: StatVerdict?, name: String, missingReason: String) {
            verdicts += if (v == null) DossierVerdict(step, name, StatOutcome.INCONCLUSIVE.name, null, spec.statPolicy.version, null, missingReason)
            else DossierVerdict(step, name, v.outcome.name, v.value, v.policyVersion, v.sampleSize, v.reason)
        }

        fun passed(name: String): Boolean = verdicts.lastOrNull { it.name == name }?.outcome == StatOutcome.PASS.name
        /** A value that is only recorded is no check: it can neither pass nor fail. */
        val checks: List<DossierVerdict> get() = verdicts.filter { it.outcome != RECORDED }
        fun passed(check: DossierVerdict): Boolean = check.outcome == StatOutcome.PASS.name || check.outcome == WalkForwardVerdict.RESEARCH_SUPPORTED.name
        fun failed(name: String): Boolean = verdicts.lastOrNull { it.name == name }?.outcome == StatOutcome.FAIL.name
    }

    private data class StepResult(val status: ProtocolStepStatus, val artefactIds: List<String>, val hashes: List<String>, val reason: String)

    fun run(spec: ResearchProtocolSpec, budgets: ResearchLoopBudgets = ResearchLoopBudgets(), options: ProtocolRunOptions = ProtocolRunOptions()): ResearchDossier {
        val b = budgets.sanitized()
        // A test that is slowed for the eye of the owner must not lose its time budget.
        fun clock() = nowMs() - ResearchProbe.heldMs()
        val started = clock()
        val specHash = spec.hash()
        val runId = "r04-${specHash.take(16)}${suffix(ENGINE)}"
        val ctx = Ctx(spec, specHash, runId) {
            options.cancellation.isCancelled || clock() - started > b.maxRuntimeMs
        }
        val stored = runs.get(runId)
        val steps = ArrayList<ProtocolStepRecord>()
        var status = ProtocolRunStatus.COMPLETE

        for ((index, def) in STEPS.withIndex()) {
            val step = index + 1
            if (options.cancellation.isCancelled) { ctx.stopReasons += "CANCELLED before step $step."; status = ProtocolRunStatus.INCOMPLETE; break }
            if (clock() - started > b.maxRuntimeMs) { ctx.stopReasons += "TIME_BUDGET_REACHED before step $step (cap ${b.maxRuntimeMs} ms); resumable."; status = ProtocolRunStatus.INCOMPLETE; break }
            quarantineStop(ctx, step)?.let { r ->
                val rec = ProtocolStepRecord(step, def, ProtocolStepStatus.STOPPED, emptyList(), emptyList(), r).withHash()
                steps += rec; ctx.stopReasons += "Step $step: $r"; status = ProtocolRunStatus.ABORTED
                runs.commit(runId, specHash, rec, status)
                return@run dossier(ctx, steps, status)
            }
            val result = runCatching { shown(step, def, ctx) { execute(step, ctx, b) } }.getOrElse { e ->
                StepResult(ProtocolStepStatus.STOPPED, emptyList(), emptyList(), "ENGINE_FAILURE: ${e::class.simpleName}: ${e.message ?: "no message"}")
            }
            if ((step == 9 && spec.maxHoldingBars != null || spec.design >= 2) && ctx.interrupted()) {
                ctx.stopReasons += if (spec.design >= 2) "Stopped in step $step. The run can be repeated and gives the same result."
                    else "Stopped before committing paired evaluation. Resume from the previous completed step."
                status = ProtocolRunStatus.INCOMPLETE
                break
            }
            val rec = ProtocolStepRecord(step, def, result.status, result.artefactIds, result.hashes, result.reason).withHash()
            val previous = stored?.steps?.firstOrNull { it.step == step }
            if (previous != null && previous.recordHash != rec.recordHash) {
                ctx.stopReasons += "RESUME_MISMATCH at step $step: the recomputed record differs from the committed one (${previous.recordHash.take(12)} vs ${rec.recordHash.take(12)})."
                steps += rec
                status = ProtocolRunStatus.ABORTED
                runs.setStatus(runId, status)
                return dossier(ctx, steps, status)
            }
            steps += rec
            if (result.status == ProtocolStepStatus.STOPPED) {
                ctx.stopReasons += "Step $step ($def): ${result.reason}"
                status = ProtocolRunStatus.ABORTED
            }
            val runStatus = if (status == ProtocolRunStatus.ABORTED) status else if (step == STEPS.size) ProtocolRunStatus.COMPLETE else ProtocolRunStatus.INCOMPLETE
            if (previous == null && !runs.commit(runId, specHash, rec, runStatus)) {
                ctx.stopReasons += "PERSISTENCE_FAILURE: step $step could not be committed; the run is not resumable past step ${step - 1}."
                return dossier(ctx, steps, ProtocolRunStatus.ABORTED)
            }
            if (status == ProtocolRunStatus.ABORTED) break
            if (options.haltAfterStep == step && step < STEPS.size) {
                ctx.stopReasons += "HALTED after step $step (simulated process death); resumable."
                status = ProtocolRunStatus.INCOMPLETE
                break
            }
        }
        if (status == ProtocolRunStatus.COMPLETE) runs.setStatus(runId, status)
        return dossier(ctx, steps, status)
    }

    private fun quarantineStop(ctx: Ctx, step: Int): String? {
        val source = ctx.spec.dataset as? DatasetSource.Catalog ?: return null
        if (step < 3 || catalog == null) return null
        return if (catalog.get(source.datasetId) == null) "DATASET_QUARANTINED: dataset ${source.datasetId} was removed or quarantined after selection." else null
    }

    /** Tells a watching chart which step runs. The repeats of a statistical check are counted and not shown one by one. */
    private fun shown(step: Int, name: String, c: Ctx, work: () -> StepResult): StepResult {
        if (ResearchProbe.current() == null) return work()
        val role = when (step) { 5, 6, 7 -> ResearchRole.RISK; 8, 9, 10, 11 -> ResearchRole.VALIDATION; else -> ResearchRole.MASTER_AI }
        fun say(kind: ResearchEventKind, text: String) {
            val bars = c.dataset?.series?.candles
            ResearchProbe.current()?.emit(kind, "protocol-$step", bars?.firstOrNull()?.openTimeEpochMs, bars?.lastOrNull()?.openTimeEpochMs, text = text, source = c.runId)
        }
        val run = { ResearchProbe.role(role) {
            say(ResearchEventKind.STAGE_STARTED, name)
            val result = if (step in 9..11) ResearchProbe.quietly(work) else work()
            if (step == 5) sayFailures(c)
            if (step == 12) say(if (c.experimentVerdict == "ACCEPTED") ResearchEventKind.CANDIDATE_VALIDATED else ResearchEventKind.CANDIDATE_REJECTED,
                "${c.spec.strategy.name}: ${c.experimentVerdict.lowercase()}." + c.checks.filterNot(c::passed).take(2).joinToString("") { " ${it.reason.take(140)}" })
            say(ResearchEventKind.STAGE_COMPLETED, "$name: ${result.reason}")
            result
        } }
        return c.dataset?.let { ResearchProbe.market(it.series.live, run) } ?: run()
    }

    /** The worst trades with a finding, at the bars where they happened. */
    private fun sayFailures(c: Ctx) {
        val found = c.failure?.findings?.filter { it.tradeId != null }?.groupBy { it.tradeId } ?: return
        c.backtest?.trades.orEmpty().filter { it.id in found && it.rMultiple < 0 }.sortedBy { it.rMultiple }.take(MAX_SHOWN_FAILURES).forEach { t ->
            ResearchProbe.current()?.emit(ResearchEventKind.FAILURE_DETECTED, t.id, t.entryTimeMs, t.exitTimeMs, t.entryPrice, t.exitPrice,
                found.getValue(t.id).first().title, mapOf("r" to t.rMultiple), c.failure!!.analysisId)
        }
    }

    private fun execute(step: Int, c: Ctx, b: ResearchLoopBudgets): StepResult = when (step) {
        1 -> stepHypothesis(c)
        2 -> stepDataset(c)
        3 -> stepDefinition(c, b)
        4 -> stepExecute(c)
        5 -> stepTradeAnalysis(c)
        6 -> stepConditions(c)
        7 -> stepRegimes(c)
        8 -> stepLeakage(c)
        9 -> stepWalkForward(c)
        10 -> stepOutOfSample(c)
        11 -> stepRobustness(c)
        12 -> stepRecord(c)
        13 -> stepCompare(c)
        14 -> stepFinding(c)
        15 -> stepImprovement(c)
        else -> error("unknown step $step")
    }

    // ---- 1 Hypothesis -------------------------------------------------------------------------
    private fun stepHypothesis(c: Ctx): StepResult {
        val h = c.spec.hypothesis
        val hash = Hashing.sha256(ResearchProtocolSpec.JSON.encodeToString(Hypothesis.serializer(), h))
        return when {
            !h.frozenBeforeValidation -> StepResult(ProtocolStepStatus.STOPPED, listOf("hypothesis:${h.id}"), listOf(hash), "CRITERIA_NOT_FROZEN: acceptance criteria must be frozen before validation.")
            h.acceptanceCriteria.isEmpty() || h.rejectionCriteria.isEmpty() -> StepResult(ProtocolStepStatus.STOPPED, listOf("hypothesis:${h.id}"), listOf(hash), "CRITERIA_MISSING: a hypothesis needs frozen acceptance and rejection criteria.")
            else -> StepResult(ProtocolStepStatus.DONE, listOf("hypothesis:${h.id}"), listOf(hash), "Frozen hypothesis with ${h.acceptanceCriteria.size} acceptance and ${h.rejectionCriteria.size} rejection criteria.")
        }
    }

    // ---- 2 Dataset selection ------------------------------------------------------------------
    private fun stepDataset(c: Ctx): StepResult {
        val resolved = when (val r = resolver.resolve(c.spec.dataset)) {
            is DatasetResolveResult.Unavailable -> return StepResult(ProtocolStepStatus.STOPPED, emptyList(), emptyList(), "${r.code}: ${r.message}")
            is DatasetResolveResult.Resolved -> r.dataset
        }
        val p = resolved.provenance
        if (c.spec.expectedDatasetFingerprint != null && (p.fingerprint != c.spec.expectedDatasetFingerprint ||
            p.fingerprintVersion != 2 || DatasetFingerprint.v2(resolved.series.candles,
                resolved.series.timeframe.minutes, resolved.series.volumeAvailable) != c.spec.expectedDatasetFingerprint)) {
            return StepResult(ProtocolStepStatus.STOPPED, listOf(p.datasetId), listOf(p.fingerprint),
                "DATASET_FINGERPRINT_MISMATCH: selected research data changed; do not resume or execute this frozen specification.")
        }
        val have = capabilitiesOf(c.spec.dataset)
        val missing = c.spec.requiredCapabilities - have
        if (missing.isNotEmpty()) {
            return StepResult(ProtocolStepStatus.STOPPED, listOf(p.datasetId), listOf(p.fingerprint),
                "CAPABILITY_MISMATCH: the experiment requires ${missing.sorted().joinToString()}; dataset ${p.datasetId} has ${have.sorted().joinToString().ifBlank { "none" }}.")
        }
        val bars = resolved.series.candles.size
        if (bars < c.spec.minBars) return StepResult(ProtocolStepStatus.STOPPED, listOf(p.datasetId), listOf(p.fingerprint), "INSUFFICIENT_BARS: $bars bars (< ${c.spec.minBars}).")
        val folds = if (c.spec.design < 4) c.spec.splitPlan.trainValidationRatios.flatMap { WalkForwardPlanner.plan(bars, c.spec.splitPlan, it) }
            else { c.dataset = resolved; windows(c.spec, resolved, c.work) }
        if (folds.isEmpty()) return StepResult(ProtocolStepStatus.STOPPED, listOf(p.datasetId), listOf(p.fingerprint), "SPLIT_PLAN_EMPTY: no walk-forward fold fits $bars bars.")
        val splitHash = Hashing.sha256(folds.joinToString(";") { "${it.ratio}:${it.trainStart}-${it.trainEnd}/${it.validationStart}-${it.validationEnd}/${it.testStart}-${it.testEnd}" })
        c.dataset = resolved
        val licenceUnknown = p.licence == DatasetProvenance.LICENCE_UNKNOWN || p.licence == DatasetLicence.UNKNOWN.name
        if (p.isSynthetic || licenceUnknown) {
            c.licenceCap = KnowledgeTier.T4_BACKTEST_RESULT
            c.downgradeReasons += if (p.isSynthetic) "Synthetic dataset: any finding is capped at T4." else "Licence unknown: any finding is capped at T4."
        }
        return StepResult(ProtocolStepStatus.DONE, listOf(p.datasetId, "split:${splitHash.take(16)}"), listOf(p.fingerprint, splitHash),
            "Dataset ${p.label}; $bars bars; ${folds.size} planned folds; capabilities ${have.sorted().joinToString().ifBlank { "none" }}.")
    }

    private fun capabilitiesOf(source: DatasetSource): Set<DatasetCapability> = when (source) {
        is DatasetSource.Synthetic -> setOf(DatasetCapability.VOLUME)
        is DatasetSource.Catalog -> catalog?.get(source.datasetId)?.capabilities?.let { cap ->
            buildSet {
                if (cap.hasVolume) add(DatasetCapability.VOLUME)
                if (cap.hasAggressorSide) add(DatasetCapability.AGGRESSOR_SIDE)
                if (cap.hasBookDepth) add(DatasetCapability.BOOK_DEPTH)
                if (cap.hasTradeIds) add(DatasetCapability.TRADE_IDS)
                if (cap.hasBidAskQuotes) add(DatasetCapability.BID_ASK_QUOTES)
            }
        }.orEmpty()
    }

    // ---- 3 Experiment definition --------------------------------------------------------------
    private fun stepDefinition(c: Ctx, b: ResearchLoopBudgets): StepResult {
        if (b.maxExperiments < 1) return StepResult(ProtocolStepStatus.STOPPED, emptyList(), listOf(c.specHash), "EXPERIMENT_BUDGET_ZERO: the V4 loop budget allows no experiment.")
        val invalid = (c.spec.allVariants + c.spec.stabilityGrid).mapNotNull { v -> StrategyValidator.validate(v.definition).takeIf { it.isNotEmpty() }?.let { "${v.label}: ${it.joinToString("; ")}" } }
        if (invalid.isNotEmpty()) return StepResult(ProtocolStepStatus.STOPPED, emptyList(), listOf(c.specHash), "SPEC_INVALID: ${invalid.joinToString(" | ").take(400)}")
        c.experimentId = experimentId(c.specHash)
        return StepResult(ProtocolStepStatus.DONE, listOf(c.experimentId!!), listOf(c.specHash),
            "Experiment spec ${c.specHash.take(16)}: ${c.spec.allVariants.size} configuration(s), seed ${c.spec.seed}, policy ${c.spec.statPolicy.version}.")
    }

    // ---- 4 Execute ----------------------------------------------------------------------------
    private fun request(c: Ctx, strategy: StrategyDefinition = c.spec.strategy, costs: ExecutionCosts = c.spec.costs): BacktestLabRequest =
        backtestRequest(c.spec, c.dataset!!, c.work, strategy, costs)

    private fun stepExecute(c: Ctx): StepResult {
        val report = BacktestLabEngine.run(request(c))
        val hash = Hashing.sha256(BacktestLabExporter.toJson(report))
        if (report.status != "OK") {
            val lookAhead = report.errors.firstOrNull { it.contains(PointInTimeGuard.LOOK_AHEAD_DETECTED) }
            if (lookAhead != null) {
                c.lookAheadAtExecution = lookAhead
                return StepResult(ProtocolStepStatus.INCONCLUSIVE, listOf(report.runId), listOf(hash), "The kernel refused to execute: look-ahead detected (judged at step 8).")
            }
            return StepResult(ProtocolStepStatus.STOPPED, listOf(report.runId), listOf(hash), "KERNEL_ERROR: ${report.status} ${report.errors.joinToString("; ").take(300)}")
        }
        c.backtest = report
        val n = report.trades.size
        return StepResult(ProtocolStepStatus.DONE, listOf(report.runId), listOf(hash),
            if (n == 0) "Executed; 0 closed trades (later statistics are INCONCLUSIVE)." else "Executed; $n closed trades, net ${fmt(report.metrics?.netReturnPct)}%, expectancy ${fmt(report.metrics?.expectancyR, 3)} R.")
    }

    // ---- 5 Trade analysis ---------------------------------------------------------------------
    private fun stepTradeAnalysis(c: Ctx): StepResult {
        val report = c.backtest ?: return StepResult(ProtocolStepStatus.SKIPPED_WITH_REASON, emptyList(), emptyList(), "No execution result (see step 4).")
        if (report.trades.isEmpty()) return StepResult(ProtocolStepStatus.SKIPPED_WITH_REASON, emptyList(), emptyList(), "No closed trades to attribute.")
        val d = c.dataset!!
        val failure = FailureIntelligence.analyzeBacktestReport(report, d.series.candles, d.series.dataWarnings, experimentId = c.experimentId,
            hypothesisId = c.spec.hypothesis.id, generatedAtEpochMs = c.spec.generatedAtMs)
        val success = SuccessIntelligence.analyzeTrades(report.trades, SuccessContext(report.symbol, report.timeframeLabel, d.series.candles, c.experimentId,
            c.spec.hypothesis.id, c.spec.hypothesis.templateId, generatedAtEpochMs = c.spec.generatedAtMs, syntheticResearchOnly = d.provenance.isSynthetic))
        c.failure = failure
        c.success = success
        failure.findingsByType.toSortedMap().forEach { (k, v) -> c.attribution["failure:$k"] = v }
        success.findings.groupingBy { it.category }.eachCount().toSortedMap().forEach { (k, v) -> c.attribution["success:$k"] = v }
        val fh = Hashing.sha256(JSON.encodeToString(FailureAnalysisReport.serializer(), failure))
        val sh = Hashing.sha256(JSON.encodeToString(SuccessAnalysisReport.serializer(), success))
        return StepResult(ProtocolStepStatus.DONE, listOf(failure.analysisId, success.analysisId), listOf(fh, sh),
            "${failure.findings.size} failure finding(s), ${success.findings.size} success pattern(s); root cause: ${failure.rootCauseConclusion.take(120)}")
    }

    // ---- 6 Conditions -------------------------------------------------------------------------
    private fun stepConditions(c: Ctx): StepResult {
        val d = c.dataset!!
        c.labels = RegimeModels.DEFAULT.classifyAll(d.series.candles)
        val trades = c.backtest?.trades.orEmpty()
        val table = trades.groupBy { (c.labels.getOrNull(it.entrySignalIndex) ?: RegimeLabel.UNKNOWN).name + "/" + it.direction.name }.mapValues { it.value.size }.toSortedMap()
        val hash = Hashing.sha256(table.entries.joinToString(";") { "${it.key}=${it.value}" } + "|" + RegimeModels.DEFAULT.tag)
        return StepResult(ProtocolStepStatus.DONE, listOf("conditions:${hash.take(16)}"), listOf(hash),
            if (trades.isEmpty()) "No trades; regime labels computed for ${c.labels.size} bars with ${RegimeModels.DEFAULT.tag}." else "Entry conditions (regime/direction): ${table.entries.joinToString { "${it.key} ${it.value}" }}.")
    }

    // ---- 7 Regime comparison ------------------------------------------------------------------
    private fun stepRegimes(c: Ctx): StepResult {
        val d = c.dataset!!
        val tag = RegimeModels.DEFAULT.tag
        val matrix = RegimeTransitions.matrix(c.labels, tag, d.provenance.datasetId)
        val trades = c.backtest?.trades.orEmpty()
        val eval = RegimeTransitions.evaluate(trades, c.labels, tag, policy = c.spec.statPolicy)
        fun label(trade: SimulatedTrade) = c.labels.getOrNull(trade.entrySignalIndex) ?: RegimeLabel.UNKNOWN
        trades.groupBy(::label).toSortedMap(compareBy { it.ordinal }).forEach { (label, list) ->
            val bucket = RegimeSampleRule.bucket(label.name, list.map { it.netPnl }, list.map { it.rMultiple }, c.spec.statPolicy)
            c.regimeRows += DossierRegimeRow(label.name, bucket.n, if (bucket.sufficient) bucket.avgR else null, bucket.display)
        }
        val worst = StateTest.run(trades.map { it.copy(entryRegime = label(it).name) }, c.spec.statPolicy)
        worst?.let { c.verdicts += DossierVerdict(7, MARKET_STATE, RECORDED, it.p, c.spec.statPolicy.version, trades.size, it.text()) }
        val hash = Hashing.sha256(JSON.encodeToString(ListSerializer(DossierRegimeRow.serializer()), c.regimeRows) + "|" + matrix.regimeChanges + "|" + eval.transitional.display + "|" + eval.stable.display + "|" + worst?.text())
        return StepResult(ProtocolStepStatus.DONE, listOf("regimes:${hash.take(16)}"), listOf(hash),
            "Model $tag; ${matrix.regimeChanges} regime changes; transitional ${eval.transitional.display}; stable ${eval.stable.display}. ${worst?.text() ?: "Too few trades to compare the states."}")
    }

    // ---- 8 Overfitting and leakage ------------------------------------------------------------
    private fun stepLeakage(c: Ctx): StepResult {
        val d = c.dataset!!
        c.lookAheadAtExecution?.let { return StepResult(ProtocolStepStatus.STOPPED, listOf("leakage"), emptyList(), "LEAKAGE_DETECTED: $it") }
        val trialCount = trials?.recordAll(c.spec.strategy.id, c.spec.hypothesis.id, c.spec.allVariants.map { v -> trialHash(v.definition) },
            TrialMarket(d.series.symbol, d.series.timeframe.label, d.series.candles.first().openTimeEpochMs, d.series.candles.last().openTimeEpochMs), c.specHash)
        val fixed = c.spec.design >= 2
        val wfo = WalkForwardOptimizer.run(walkForwardRequest(c.spec, d, c.work).copy(
            familyTrialCount = trialCount?.trials ?: c.spec.allVariants.size.takeIf { fixed }, trialCountVerified = trialCount?.verified ?: true))
        // The optimizer runs the point-in-time guard once per configuration over the whole series before any fold.
        wfo.lookAheadViolation?.let { return StepResult(ProtocolStepStatus.STOPPED, listOf("leakage"), emptyList(), "LEAKAGE_DETECTED: $it") }
        if (PointInTimeGuard.enabled || fixed) {
            c.guardRan = true
            c.verdicts += DossierVerdict(8, "LOOK_AHEAD", StatOutcome.PASS.name, null, LOOK_AHEAD_POLICY, null, "Point-in-time guard found no look-ahead in ${c.spec.allVariants.size} configuration(s).")
        } else {
            c.verdicts += DossierVerdict(8, "LOOK_AHEAD", StatOutcome.INCONCLUSIVE.name, null, LOOK_AHEAD_POLICY, null, "Point-in-time guard is disabled in this build; leakage not checked.")
            c.downgradeReasons += "Look-ahead guard disabled in this build: the finding stays at T4."
        }
        c.wfo = wfo
        c.best = wfo.ratioReports.firstOrNull { it.ratioLabel == wfo.recommendedRatio } ?: wfo.ratioReports.firstOrNull()
        c.verdict(8, wfo.pbo?.verdict, "PBO", "PBO not computed (fewer than two configurations or too few bars).")
        c.verdict(8, c.best?.deflatedSharpe?.verdict, "DEFLATED_SHARPE", "Deflated Sharpe not computed.")
        c.verdict(8, c.best?.purgeVerdict, "PURGE_EMBARGO", "Purge and embargo verdict not computed.")
        c.verdicts += DossierVerdict(8, "TRIAL_COUNT", if (trialCount == null || trialCount.verified) RECORDED else StatOutcome.INCONCLUSIVE.name,
            (trialCount?.trials ?: (c.spec.allVariants.size * c.spec.splitPlan.trainValidationRatios.size)).toDouble(), c.spec.statPolicy.version, null,
            if (trialCount == null) "No trial registry connected: trials = configurations × ratios of this run." else "Trial registry family ${trialCount.family}: ${trialCount.trials} configuration(s).")
        val step = c.verdicts.filter { it.step == 8 }
        val hash = Hashing.sha256(JSON.encodeToString(ListSerializer(DossierVerdict.serializer()), step))
        val allInconclusive = step.filter { it.name in setOf("PBO", "DEFLATED_SHARPE", "PURGE_EMBARGO") }.all { it.outcome == StatOutcome.INCONCLUSIVE.name }
        return StepResult(if (allInconclusive) ProtocolStepStatus.INCONCLUSIVE else ProtocolStepStatus.DONE, listOf("validity:${hash.take(16)}"), listOf(hash),
            step.joinToString("; ") { "${it.name} ${it.outcome}" })
    }

    // ---- 9 Walk-forward -----------------------------------------------------------------------
    private fun stepWalkForward(c: Ctx): StepResult {
        val wfo = c.wfo ?: return StepResult(ProtocolStepStatus.SKIPPED_WITH_REASON, emptyList(), emptyList(), "No walk-forward run (see step 8).")
        val best = c.best
        c.verdicts += DossierVerdict(9, "WALK_FORWARD", wfo.overallVerdict.name, best?.evaluatedTestWindows?.toDouble(), c.spec.statPolicy.version, best?.windowCount, wfo.verdictReasons.joinToString("; ").take(400))
        c.verdict(9, best?.consistency?.verdict, "WFO_CONSISTENCY", "Walk-forward consistency not computed.")
        // Mixed-variant WFO measures the selection procedure, not the fixed candidate.
        // Do not attribute a baseline-selected fold's outcome to an AI recipe.
        val qxCandidate = c.spec.hypothesis.templateId == "qx-ai-recipe-v1"
        val fixed = c.spec.design >= 2
        if (fixed) matchedComparison(c)
        else if (qxCandidate) c.verdicts += DossierVerdict(9, "CANDIDATE_BASELINE_COMPARISON",
            StatOutcome.INCONCLUSIVE.name, null, "qx-candidate-attribution/1", null,
            "Mixed-variant WFO is not a matched, fixed-candidate versus baseline OOS comparison.")
        val matched = if (!fixed && qxCandidate && c.spec.maxHoldingBars != null) fixedPair(c) else null
        matched?.let { c.verdicts += it }
        val summary = wfo.ratioReports.joinToString(";") { r ->
            r.ratioLabel + ":" + r.folds.joinToString(",") { f -> "${f.plan.index}/${f.selectedVariant}/${f.validationPassed}/${f.testReport?.trades?.size ?: -1}/${fmt(f.testReport?.metrics?.netReturnPct, 6)}" }
        } + "|" + wfo.overallVerdict + (if (fixed) c.verdicts.filter { it.step == 9 }.joinToString("|", "|") { "${it.name}=${it.outcome}/${it.value}" } else if (qxCandidate) "|qx-candidate-attribution/1" else "")
        val hash = Hashing.sha256(if (matched == null) summary else summary + JSON.encodeToString(DossierVerdict.serializer(), matched))
        val tooFew = (best?.evaluatedTestWindows ?: 0) < c.spec.splitPlan.minEvaluatedWindows
        val status = if (tooFew || wfo.overallVerdict == WalkForwardVerdict.INCONCLUSIVE) ProtocolStepStatus.INCONCLUSIVE else ProtocolStepStatus.DONE
        return StepResult(status, listOf("wfo:${hash.take(16)}"), listOf(hash),
            "Verdict ${wfo.overallVerdict}; ratio ${best?.ratioLabel ?: "none"}; ${best?.evaluatedTestWindows ?: 0} of ${best?.windowCount ?: 0} test windows evaluated" + if (tooFew) " (too few folds)." else ".")
    }

    /** Design 2: candidate, baseline and holding the instrument over all test windows, which follow each other without gaps. */
    private fun matchedComparison(c: Ctx) {
        val plans = c.best?.plans.orEmpty()
        val baseline = c.spec.allVariants.firstOrNull { it.definition != c.spec.strategy }?.definition
        val returns = if (plans.isEmpty() || baseline == null) null else {
            val base = request(c)
            MatchedReturns.measure(base, base.copy(strategy = baseline), plans.first().testStart, plans.last().testEnd, periods(c.spec, plans.size))
        }
        c.verdict(9, returns?.verdict(c.spec.statPolicy, c.spec.seed), MatchedReturns.METHOD, "No matched test windows.")
        if (plans.isNotEmpty()) {
            val bars = c.dataset!!.series.candles
            val held = (bars[plans.last().testEnd].close / bars[plans.first().testStart].open - 1) * 100
            c.verdicts += DossierVerdict(9, "HOLD_RETURN_PCT", RECORDED, held, c.spec.statPolicy.version, plans.size, "Price change over all test windows, without costs. For context, no gate.")
        }
    }

    private fun fixedPair(c: Ctx): DossierVerdict {
        fun result(reason: String, delta: Double? = null, pairs: Int = 0) =
            DossierVerdict(9, "FIXED_PAIR_NET_RETURN_PP", if (delta == null) StatOutcome.INCONCLUSIVE.name else RECORDED,
                delta, "paired-fold-net-return/1", pairs, reason)
        val spec = c.spec
        val baseline = spec.variants.singleOrNull { it.label == "baseline" }?.definition
            ?: return result("Frozen baseline unavailable.")
        val candidate = spec.variants.singleOrNull { it.label == "candidate" }?.definition
        if (candidate == null || candidate != spec.strategy || spec.signalModel != null || !c.guardRan)
            return result("Need fixed DSL strategies and a completed point-in-time check.")
        val folds = c.wfo?.ratioReports?.singleOrNull()?.folds ?: return result("One frozen split ratio required.")
        if (folds.size < spec.splitPlan.minEvaluatedWindows || folds.any { it.trainReports.isEmpty() } ||
            folds.zipWithNext().any { (a, b) -> a.plan.testEnd >= b.plan.testStart })
            return result("Need complete usable, disjoint purged test windows.")
        val base = request(c)
        var sum = 0.0
        for (fold in folds) {
            if (c.interrupted()) return result("Paired evaluation interrupted.")
            fun score(strategy: StrategyDefinition): Double? {
                val report = BacktestLabEngine.run(base.copy(strategy = strategy,
                    startIndex = fold.plan.testStart, endIndex = fold.plan.testEnd))
                return report.metrics?.netReturnPct?.takeIf { report.status == "OK" && it.isFinite() }
            }
            val left = score(baseline) ?: return result("Baseline missing at fold " + fold.plan.index)
            val right = score(candidate) ?: return result("Candidate missing at fold " + fold.plan.index)
            sum += right - left
        }
        val mean = sum / folds.size
        return if (mean.isFinite()) result("Mean candidate minus baseline net return in percentage points on all " +
            folds.size + " development test windows: " + fmt(mean, 6) + ". Descriptive paired result.", mean, folds.size)
        else result("Non-finite paired return.")
    }

    // ---- 10 Out-of-sample ---------------------------------------------------------------------
    private fun stepOutOfSample(c: Ctx): StepResult {
        val best = c.best ?: return StepResult(ProtocolStepStatus.SKIPPED_WITH_REASON, emptyList(), emptyList(), "No walk-forward run (see step 8).")
        val m = best.aggregateTestMetrics
        val line = "trades=${best.totalTestTrades};expR=${fmt(m?.expectancyR, 6)};net=${fmt(best.compoundedTestReturnPct, 6)};dd=${fmt(best.worstTestDrawdownPct, 6)}"
        val hash = Hashing.sha256(line)
        if (best.totalTestTrades == 0) return StepResult(ProtocolStepStatus.INCONCLUSIVE, listOf("oos:${hash.take(16)}"), listOf(hash), "No out-of-sample test trades.")
        return StepResult(ProtocolStepStatus.DONE, listOf("oos:${hash.take(16)}"), listOf(hash),
            "OOS ${best.totalTestTrades} trades, expectancy ${fmt(m?.expectancyR, 3)} R, compounded ${fmt(best.compoundedTestReturnPct)}%, worst drawdown ${fmt(best.worstTestDrawdownPct)}%.")
    }

    // ---- 11 Monte Carlo and sensitivity -------------------------------------------------------
    private fun stepRobustness(c: Ctx): StepResult {
        val report = c.backtest
        c.verdict(11, c.best?.stationaryMonteCarlo?.verdict, "BLOCK_BOOTSTRAP", "Block bootstrap not computed (no out-of-sample trades).")
        val grid = gridOf(c)
        if (grid == null) {
            c.verdicts += DossierVerdict(11, "PARAMETER_STABILITY", StatOutcome.INCONCLUSIVE.name, null, c.spec.statPolicy.version, c.spec.allVariants.size, "No parameter grid (variants carry no parameter values).")
        } else {
            val (points, chosen) = grid
            c.verdict(11, ParameterStabilitySurface.evaluate(points, chosen, c.spec.statPolicy).verdict, "PARAMETER_STABILITY", "Stability surface not computed.")
        }
        if (report == null) {
            c.verdicts += DossierVerdict(11, "COST_STRESS", StatOutcome.INCONCLUSIVE.name, null, c.spec.statPolicy.version, 0, "No execution result.")
        } else {
            val stress = CostStress.run(c.spec.costs, c.spec.statPolicy, report.trades.size) { costs -> BacktestLabEngine.run(request(c, costs = costs)).metrics?.netReturnPct }
            c.verdict(11, stress.verdict, "COST_STRESS", "Cost stress not computed.")
            if (c.spec.design >= 2) {
                val random = RandomEntryTest.compare(request(c), report, c.spec.seed, c.spec.statPolicy, c.interrupted)
                c.verdict(11, random?.verdict, RandomEntryTest.METHOD, "Interrupted.")
                if (c.spec.design >= 4) sight(c, random)
            }
            if (c.spec.design >= 3) {
                c.verdict(11, MarketStress.latency(request(c), report, c.spec.statPolicy, c.interrupted), MarketStress.LATENCY, "Interrupted.")
                c.verdict(11, MarketStress.missing(request(c), report, c.spec.seed, c.spec.statPolicy, c.interrupted), MarketStress.MISSING, "Interrupted.")
                val shift = MarketStress.shift(report.trades.map { it.copy(entryRegime = (c.labels.getOrNull(it.entrySignalIndex) ?: RegimeLabel.UNKNOWN).name) }, c.spec.statPolicy)
                c.verdicts += DossierVerdict(11, MarketStress.SHIFT, RECORDED, shift.value, shift.policyVersion, shift.sampleSize, shift.reason)
            }
        }
        val step = c.verdicts.filter { it.step == 11 }
        val hash = Hashing.sha256(JSON.encodeToString(ListSerializer(DossierVerdict.serializer()), step))
        return StepResult(if (step.all { it.outcome == StatOutcome.INCONCLUSIVE.name }) ProtocolStepStatus.INCONCLUSIVE else ProtocolStepStatus.DONE,
            listOf("robustness:${hash.take(16)}"), listOf(hash), step.joinToString("; ") { "${it.name} ${it.outcome}" })
    }

    /** What the test windows could show at all, and what they leave possible. */
    private fun sight(c: Ctx, random: RandomEntryTest.Compared?) {
        val r = c.best?.folds.orEmpty().flatMap { it.testReport?.trades.orEmpty() }.map { it.rMultiple }.toDoubleArray()
        c.sight = TestSight.of(r, c.best?.deflatedSharpe?.trials ?: 1, random?.advantageR, random?.spreadR, c.spec.statPolicy)
        val s = c.sight ?: return
        for ((name, value) in listOf(TestSight.SMALLEST to s.smallestR, TestSight.POSSIBLE to s.possibleR)) c.verdicts += DossierVerdict(11, name, RECORDED, value, c.spec.statPolicy.version, s.trades, s.text())
    }

    /** Grid coordinates from the variants' parameter values (index of each value in its sorted distinct list). */
    private fun gridOf(c: Ctx): Pair<Map<List<Int>, Double?>, List<Int>>? {
        val variants = (if (c.spec.design >= 2) c.spec.stabilityGrid else c.spec.allVariants).filter { it.parameterValues.isNotEmpty() }
        if (variants.size < 2) return null
        val keys = variants.flatMap { it.parameterValues.keys }.distinct().sorted()
        val axes = keys.associateWith { k -> variants.mapNotNull { it.parameterValues[k] }.distinct().sorted() }
        fun coord(v: WalkForwardVariant): List<Int>? = keys.map { k -> v.parameterValues[k]?.let { axes.getValue(k).indexOf(it) } ?: return null }
        val points = LinkedHashMap<List<Int>, Double?>()
        for (v in variants) {
            val xy = coord(v) ?: continue
            points[xy] = RiskAdjustedObjective.score(BacktestLabEngine.run(request(c, strategy = v.definition)).metrics)
        }
        val selected = c.wfo?.ratioReports?.flatMap { r -> r.folds.mapNotNull { it.selectedVariant } }?.groupingBy { it }?.eachCount()?.maxByOrNull { it.value }?.key
        val chosen = (if (c.spec.design >= 2) variants.firstOrNull { it.definition == c.spec.strategy } else variants.firstOrNull { it.label == selected })?.let(::coord) ?: points.keys.first()
        return points to chosen
    }

    private fun gates(c: Ctx): List<String> = GATES + (if (c.spec.design >= 2) DESIGN_2_GATES else emptyList()) + (if (c.spec.design >= 3) DESIGN_3_GATES else emptyList())

    // ---- 12 Record ----------------------------------------------------------------------------
    private fun stepRecord(c: Ctx): StepResult {
        val d = c.dataset!!
        val p = d.provenance
        val experimentId = c.experimentId!!
        val gates = gates(c)
        val wfoVerdict = c.wfo?.overallVerdict
        c.experimentVerdict = when {
            c.spec.design >= 2 -> when {
                wfoVerdict == WalkForwardVerdict.RESEARCH_SUPPORTED && gates.all(c::passed) -> "ACCEPTED"
                // Too few trades to tell are no evidence against the rule.
                c.spec.design >= 4 && c.sight?.open != false -> "INCONCLUSIVE"
                wfoVerdict == WalkForwardVerdict.REJECTED || c.failed(MatchedReturns.METHOD) || c.failed(RandomEntryTest.METHOD) -> "REJECTED"
                else -> "INCONCLUSIVE"
            }
            c.spec.hypothesis.templateId == "qx-ai-recipe-v1" &&
                !c.passed("CANDIDATE_BASELINE_COMPARISON") -> "INCONCLUSIVE"
            wfoVerdict == WalkForwardVerdict.REJECTED -> "REJECTED"
            wfoVerdict == WalkForwardVerdict.RESEARCH_SUPPORTED && gates.all(c::passed) -> "ACCEPTED"
            else -> "INCONCLUSIVE"
        }
        if (c.spec.design == 1 && c.spec.hypothesis.templateId == "qx-ai-recipe-v1" && !c.passed("CANDIDATE_BASELINE_COMPARISON"))
            c.downgradeReasons += if (c.spec.maxHoldingBars == null) "AI recipe outcome is inconclusive until matched candidate-versus-baseline OOS evidence exists."
            else "Paired returns are descriptive. Candidate-specific net expectancy and uncertainty still require validation."
        val m = c.backtest?.metrics
        val metrics = linkedMapOf<String, Double>()
        m?.let { metrics["fullPeriod.trades"] = it.tradeCount.toDouble(); it.expectancyR?.let { v -> metrics["fullPeriod.expectancyR"] = v }; metrics["fullPeriod.netReturnPct"] = it.netReturnPct; metrics["fullPeriod.maxDrawdownPct"] = it.maxDrawdownPct }
        c.best?.let { metrics["oos.trades"] = it.totalTestTrades.toDouble(); metrics["oos.testWindows"] = it.evaluatedTestWindows.toDouble(); it.aggregateTestMetrics?.expectancyR?.let { v -> metrics["oos.expectancyR"] = v } }
        c.verdicts.forEach { v -> v.value?.takeIf { it.isFinite() }?.let { metrics["verdict.${v.name}"] = it } }
        val record = ExperimentRecord(
            experimentId = experimentId, hypothesisId = c.spec.hypothesis.id, templateId = c.spec.hypothesis.templateId, experimentType = "R04_RESEARCH_PROTOCOL",
            reproducibleRef = "spec:${c.specHash}", createdAtEpochMs = c.spec.generatedAtMs,
            datasets = listOf(ExperimentDatasetRef(d.series.symbol, d.series.timeframe.label, d.series.feedId, d.series.feedLabel, p.isSynthetic, d.series.candles.size, p.fingerprint, p)),
            strategyConfigurations = c.spec.allVariants.map { it.label }, templateConfigurations = c.spec.hypothesis.templateConfigurations,
            baselineComparison = c.spec.hypothesis.baselineComparison, testingMethodology = "V5 R04 research protocol (${ResearchProtocolSpec.PROTOCOL_VERSION}), 15 steps; ${c.spec.hypothesis.testingMethodology}",
            acceptanceCriteria = c.spec.hypothesis.acceptanceCriteria, rejectionCriteria = c.spec.hypothesis.rejectionCriteria,
            acceptanceChecks = c.checks.map { CriterionCheck("${it.name} (${it.policyVersion})", c.passed(it), it.reason.take(300), category = "PROTOCOL_GATE") },
            rejectionChecks = emptyList(), verdict = c.experimentVerdict,
            summary = "Research protocol ${c.runId}: walk-forward ${wfoVerdict ?: "not run"}; experiment verdict ${c.experimentVerdict}.",
            metrics = metrics, baselineDetail = c.spec.hypothesis.baselineComparison, candidateDetail = "${c.spec.strategy.id}@${c.spec.strategy.version}",
            oosDetail = c.best?.let { "${it.totalTestTrades} OOS trades over ${it.evaluatedTestWindows} windows" } ?: "not evaluated",
            alternativeExplanations = listOf("Sampling noise and regime composition can explain a single-dataset result."),
            limitations = buildList { addAll(c.spec.hypothesis.limitations); addAll(c.downgradeReasons) },
            syntheticResearchOnly = p.isSynthetic, lookAheadGuard = c.guardRan,
        )
        val stored = when (val r = experiments.append(record)) {
            is ExperimentAppendResult.Ok -> r.record
            is ExperimentAppendResult.AlreadyExists -> r.existing
            is ExperimentAppendResult.Rejected -> return StepResult(ProtocolStepStatus.STOPPED, listOf(experimentId), emptyList(), "PERSISTENCE_FAILURE: ${r.message}. No tier change is proposed.")
        }
        val card = RunCardBuilder.build(
            RunCardInput(
                runId = c.runId, researchQuestion = c.spec.hypothesis.researchQuestion, datasetFingerprint = p.fingerprint, instrument = d.series.symbol,
                timeframe = d.series.timeframe.label, dataSourceIdentity = p.label, strategyVersion = "${c.spec.strategy.id}@${c.spec.strategy.version}",
                templateVersion = c.spec.hypothesis.templateId, engineVersion = "${ResearchProtocolSpec.PROTOCOL_VERSION}; ${c.wfo?.engineVersion ?: "wfo-not-run"}",
                configurationHash = c.specHash, costsAndAssumptions = c.spec.costs.toString(), startedAtMs = c.spec.generatedAtMs, finishedAtMs = c.spec.generatedAtMs,
                resultMetrics = metrics.mapValues { it.value.toString() }, warnings = c.downgradeReasons.toList(),
                reproducibilityInfo = "spec=${c.specHash.take(16)}; seed=${c.spec.seed}; dataset=${p.fingerprintPrefix}; policy=${c.spec.statPolicy.version}",
                status = "COMPLETED", syntheticResearchOnly = p.isSynthetic, datasetId = p.datasetId, fingerprintVersion = p.fingerprintVersion, licence = p.licence,
            ),
        )
        if (!memory.recordRunCard(card)) return StepResult(ProtocolStepStatus.STOPPED, listOf(experimentId), listOf(stored.recordHash), "PERSISTENCE_FAILURE: Run Card ${card.runId} could not be stored. No tier change is proposed.")
        c.runCard = card
        return StepResult(ProtocolStepStatus.DONE, listOf(experimentId, "runcard:${card.cardHash}"), listOf(stored.recordHash, card.cardHash),
            "Experiment ${experimentId} (${c.experimentVerdict}) and its Run Card stored.")
    }

    // ---- 13 Compare ---------------------------------------------------------------------------
    private fun stepCompare(c: Ctx): StepResult {
        if (ledger == null) return StepResult(ProtocolStepStatus.SKIPPED_WITH_REASON, emptyList(), emptyList(), "No knowledge ledger connected.")
        val d = c.dataset!!
        val version = "${c.spec.strategy.id}@${c.spec.strategy.version}"
        val related = memory.all().filter { e ->
            e.runId != c.runId && e.symbol.equals(d.series.symbol, true) && e.timeframe.equals(d.series.timeframe.label, true) &&
                (e.strategyVersion == version || e.statement.contains(c.spec.hypothesis.id))
        }.sortedBy { it.id }
        val ours = c.experimentVerdict
        for (e in related) {
            val theirs = ClaimStance.of(e.category).name
            val relation = when {
                e.isInvalidated -> "INVALIDATED"
                theirs == "INCONCLUSIVE" || ours == "INCONCLUSIVE" -> "RELATED"
                theirs == ours -> "SUPPORTS"
                else -> "CONTRADICTS"
            }
            if (relation == "CONTRADICTS") { c.contradiction = true; c.downgradeReasons += "Contradicts claim ${e.id} (${e.tier?.name ?: "no tier"}); T5 withheld until resolved." }
            c.comparison += DossierComparisonRow(e.id, e.tier?.name, e.statement.take(200), relation)
        }
        val hash = Hashing.sha256(c.comparison.joinToString(";") { "${it.claimId}:${it.relation}" })
        return StepResult(ProtocolStepStatus.DONE, related.map { it.id }, listOf(hash),
            "${related.size} related claim(s); ${c.comparison.count { it.relation == "CONTRADICTS" }} contradiction(s).")
    }

    // ---- 14 Finding ---------------------------------------------------------------------------
    private fun stepFinding(c: Ctx): StepResult {
        val l = ledger ?: return StepResult(ProtocolStepStatus.SKIPPED_WITH_REASON, emptyList(), emptyList(), "No knowledge ledger connected; no claim recorded.")
        val d = c.dataset!!
        val p = d.provenance
        val card = c.runCard!!
        val category = when (c.experimentVerdict) {
            "ACCEPTED" -> ResearchMemoryCategory.VERIFIED_FINDING
            "REJECTED" -> ResearchMemoryCategory.REJECTED_HYPOTHESIS
            else -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
        }
        val statement = "Hypothesis ${c.spec.hypothesis.id} on ${p.datasetId} (${d.series.symbol} ${d.series.timeframe.label}): experiment ${c.experimentVerdict}, walk-forward ${c.wfo?.overallVerdict ?: "not run"}."
        val existing = memory.all().firstOrNull { it.runId == c.runId && it.tier != null }
        val entry = existing ?: run {
            val draft = ClaimDraft(
                runId = c.runId, statement = statement, category = category, datasetIds = listOf(p.datasetId), synthetic = p.isSynthetic,
                licenceUnknown = p.licence == DatasetProvenance.LICENCE_UNKNOWN || p.licence == DatasetLicence.UNKNOWN.name, symbol = d.series.symbol,
                timeframe = d.series.timeframe.label, strategyVersion = "${c.spec.strategy.id}@${c.spec.strategy.version}", limitations = c.downgradeReasons.toList(),
                evidenceContext = evidenceContext(c),
            )
            when (val r = l.record(draft, KnowledgeTier.T4_BACKTEST_RESULT, listOf("${KnowledgeLedger.EXPERIMENT_PREFIX}${c.experimentId}", "${KnowledgeLedger.RUN_CARD_PREFIX}${card.cardHash}"), ACTOR)) {
                is LedgerResult.Accepted -> r.entry
                is LedgerResult.Rejected -> return StepResult(ProtocolStepStatus.STOPPED, emptyList(), emptyList(), "LEDGER_REJECTED: ${r.code}: ${r.message}")
            }
        }
        c.claimId = entry.id
        val gates = gates(c)
        val unmet = gates.filterNot(c::passed)
        val blockers = buildList {
            if (c.experimentVerdict != "ACCEPTED") add("experiment verdict ${c.experimentVerdict}")
            if (unmet.isNotEmpty()) add("gates not met: ${unmet.joinToString()}")
            if (c.contradiction) add("contradicts an existing claim")
            c.licenceCap?.let { add("capped at ${it.name}") }
        }
        var tier = entry.tier
        if (tier == KnowledgeTier.T4_BACKTEST_RESULT && blockers.isEmpty()) {
            val evidence = listOf("${KnowledgeLedger.WFO_PREFIX}${c.experimentId}", "${KnowledgeLedger.STATS_PREFIX}${c.experimentId}")
            when (val r = l.propose(entry.id, KnowledgeTier.T5_OOS_VALIDATED, evidence, ACTOR)) {
                is LedgerResult.Accepted -> tier = r.entry.tier
                is LedgerResult.Rejected -> c.downgradeReasons += "T5 proposal rejected by the ledger: ${r.code}."
            }
        } else if (blockers.isNotEmpty()) {
            c.downgradeReasons += "Finding stays at ${tier?.name}: ${blockers.joinToString("; ")}."
        }
        c.tierOutcome = tier?.name
        val hash = Hashing.sha256("$statement|${tier?.name}|${category.name}|${c.experimentId}|${card.cardHash}")
        return StepResult(ProtocolStepStatus.DONE, listOf("claim-content:${hash.take(16)}"), listOf(hash),
            "Claim recorded at ${tier?.displayName ?: "no tier"}${if (blockers.isEmpty()) "." else " (${blockers.joinToString("; ")})."}")
    }

    /** Evidence range for R06 applicability: OOS (or full-period) trades per entry regime and the entry volatility range. */
    private fun evidenceContext(c: Ctx): ClaimEvidenceContext {
        val d = c.dataset!!
        val trades = c.best?.folds?.flatMap { it.testReport?.trades.orEmpty() }?.takeIf { it.isNotEmpty() } ?: c.backtest?.trades.orEmpty()
        val regimeSamples = trades.groupingBy { c.labels.getOrNull(it.entrySignalIndex) ?: RegimeLabel.UNKNOWN }.eachCount().filterKeys { it != RegimeLabel.UNKNOWN }
        val vols = trades.mapNotNull { MarketContextFingerprints.volatilityPercentile(d.series.candles, it.entrySignalIndex) }
        return ClaimEvidenceContext(
            instrument = d.series.symbol, assetClass = c.spec.assetClass, timeframe = d.series.timeframe.label, regimeSamples = regimeSamples,
            volatilityPercentileMin = vols.minOrNull(), volatilityPercentileMax = vols.maxOrNull(), sampleUnit = "trades", regimeModel = RegimeModels.DEFAULT.tag,
            dataToMs = d.series.candles.lastOrNull()?.let { it.openTimeEpochMs + d.series.timeframe.minutes * 60_000L },
        )
    }

    // ---- 15 Improvement proposal --------------------------------------------------------------
    private fun stepImprovement(c: Ctx): StepResult {
        val store = versions ?: return StepResult(ProtocolStepStatus.SKIPPED_WITH_REASON, emptyList(), emptyList(), "No strategy version store connected; no draft created.")
        val s = c.spec.strategy
        val draftDefinition = s.copy(version = "${s.version}-r04-${c.specHash.take(8)}")
        val versionId = "${draftDefinition.id}@${draftDefinition.version}"
        val proposals = buildList {
            c.failure?.findingsByType?.entries?.sortedByDescending { it.value }?.take(3)?.forEach { add("Investigate ${it.key} (${it.value} finding(s)).") }
            c.verdicts.filter { it.outcome == StatOutcome.FAIL.name }.forEach { add("Address ${it.name} failure: ${it.reason.take(120)}") }
            if (isEmpty()) add("No specific weakness found; re-test on an independent dataset.")
        }
        val record = store.find(versionId) ?: when (val r = store.createDraftVersion(
            definition = draftDefinition, reasonForModification = "Research protocol ${c.runId} improvement proposal (draft only; definition unchanged).",
            changeSummary = proposals, parentVersionId = store.find("${s.id}@${s.version}")?.versionId, experimentIds = listOfNotNull(c.experimentId), nowMs = c.spec.generatedAtMs,
        )) {
            is VersionStoreResult.Ok -> r.record
            is VersionStoreResult.Error -> return StepResult(ProtocolStepStatus.SKIPPED_WITH_REASON, emptyList(), emptyList(), "Draft not created: ${r.code}: ${r.message.take(200)}")
        }
        c.draftVersionId = record.versionId
        return StepResult(ProtocolStepStatus.DONE, listOf(record.versionId), listOf(record.definitionHash),
            "Draft candidate ${record.versionId} (state ${record.state.name}; never promoted by the protocol): ${proposals.joinToString(" ")}")
    }

    // ---- Dossier ------------------------------------------------------------------------------
    private fun dossier(c: Ctx, steps: List<ProtocolStepRecord>, status: ProtocolRunStatus): ResearchDossier {
        val d = c.dataset
        val p = d?.provenance
        val summary = buildString {
            append("Hypothesis ${c.spec.hypothesis.id} (\"${c.spec.hypothesis.researchQuestion.take(140)}\")")
            append(" on ${p?.label ?: "no dataset"}. ")
            when (status) {
                ProtocolRunStatus.COMPLETE -> append("All 15 steps recorded. ")
                ProtocolRunStatus.INCOMPLETE -> append("INCOMPLETE: ${steps.size} of 15 steps recorded; the run can be resumed. ")
                ProtocolRunStatus.ABORTED -> append("ABORTED at step ${steps.lastOrNull()?.step ?: 0}: ${c.stopReasons.lastOrNull() ?: "stop condition"}. ")
            }
            c.backtest?.let { append("Full period: ${it.trades.size} trades. ") }
            c.wfo?.let { append("Walk-forward: ${it.overallVerdict}. ") }
            if (c.checks.isNotEmpty()) append("${c.checks.count(c::passed)} of ${c.checks.size} checks passed. ")
            c.tierOutcome?.let { append("Finding held at $it${c.licenceCap?.let { cap -> " (capped at ${cap.name})" } ?: ""}. ") }
            append("Simulated research only; no promotion; no statistic here is a probability of profit.")
        }
        return ResearchDossier(
            runId = c.runId, specHash = c.specHash, protocolVersion = ResearchProtocolSpec.PROTOCOL_VERSION, status = status,
            hypothesisId = c.spec.hypothesis.id, researchQuestion = c.spec.hypothesis.researchQuestion,
            strategyVersion = "${c.spec.strategy.id}@${c.spec.strategy.version}", policyVersion = c.spec.statPolicy.version, seed = c.spec.seed,
            dataset = p, licenceCap = c.licenceCap?.name, summary = summary, steps = steps, verdicts = c.verdicts.toList(),
            stopReasons = c.stopReasons.toList(), downgradeReasons = c.downgradeReasons.distinct(), regimeTable = c.regimeRows.toList(),
            attribution = c.attribution.toMap(), comparison = c.comparison.toList(), experimentId = c.experimentId.takeIf { steps.any { it.step == 12 && it.status == ProtocolStepStatus.DONE } },
            runCardHash = c.runCard?.cardHash, claimId = c.claimId, tierOutcome = c.tierOutcome, draftVersionId = c.draftVersionId,
            limitations = buildList {
                addAll(c.spec.hypothesis.limitations)
                add("Simulated research on historical or synthetic data; past results do not predict future results.")
                if (p?.isSynthetic == true) add("Synthetic dataset: never market evidence.")
            },
        ).withHash()
    }

    companion object {
        const val ACTOR = "research-protocol"
        val GATES = listOf("LOOK_AHEAD", "PBO", "DEFLATED_SHARPE", "PURGE_EMBARGO", "WFO_CONSISTENCY", "BLOCK_BOOTSTRAP", "COST_STRESS")
        val DESIGN_2_GATES = listOf(MatchedReturns.METHOD, RandomEntryTest.METHOD, "PARAMETER_STABILITY")
        val DESIGN_3_GATES = listOf(MarketStress.LATENCY, MarketStress.MISSING)
        const val LOOK_AHEAD_POLICY = "fot-point-in-time-guard"
        val STEPS = listOf(
            "Hypothesis", "Dataset selection", "Experiment definition", "Execute", "Trade analysis", "Conditions", "Regime comparison",
            "Overfitting and leakage", "Walk-forward", "Out-of-sample", "Monte Carlo and sensitivity", "Record", "Compare", "Finding", "Improvement proposal",
        )
        private val JSON = Json { encodeDefaults = true; explicitNulls = true }
        private const val RECORDED = "RECORDED"
        private const val MAX_SHOWN_FAILURES = 5
        /** The market state in which the rule did worst. The value says how often chance alone shows such a difference. */
        const val MARKET_STATE = "MARKET_STATE"

        /** How the trial registry names a configuration. Everything that shows its result must use the same name. */
        fun trialHash(strategy: StrategyDefinition): String = Hashing.sha256(JSON.encodeToString(StrategyDefinition.serializer(), strategy))

        /**
         * Raise this when a change of the code gives the same plan another record. The test
         * `anotherRecordForTheSamePlanNeedsANewEngineNumber` notices it.
         * The plan then gets a new run and a new experiment, and what an earlier version of the app stored stays as it is.
         */
        const val ENGINE = 5
        private const val PERIODS = 48
        private fun suffix(engine: Int) = if (engine == 1) "" else "-e$engine"

        /** The experiment that a run of the specification [specHash] writes. */
        fun experimentId(specHash: String, engine: Int = ENGINE) = "r04-exp-${specHash.take(16)}${suffix(engine)}"

        /** The result of the specification [specHash] from the newest version of the app that tested it. */
        fun experiment(experiments: ImmutableExperimentStore, specHash: String): ExperimentRecord? =
            (ENGINE downTo 1).firstNotNullOfOrNull { experiments.find(experimentId(specHash, it)) }

        /** How a run tests one strategy. A later look at its trades uses the same request. */
        internal fun backtestRequest(spec: ResearchProtocolSpec, d: ResolvedDataset, work: SeriesWorkspace, strategy: StrategyDefinition = spec.strategy, costs: ExecutionCosts = spec.costs) =
            BacktestLabRequest(positionManagement = PositionManagement(maxBarsInTrade = spec.maxHoldingBars), strategy = strategy, series = d.series, costs = costs, warmUpBars = spec.splitPlan.warmUpBars,
                generatedAtEpochMs = spec.generatedAtMs, provenance = d.provenance, signalModel = spec.signalModel, workspace = work)

        /** The test windows of a run. */
        internal fun windows(spec: ResearchProtocolSpec, d: ResolvedDataset, work: SeriesWorkspace): List<FoldPlan> =
            if (spec.design < 4) WalkForwardPlanner.plan(d.series.candles.size, spec.splitPlan, spec.splitPlan.trainValidationRatios.first())
            else WalkForwardOptimizer.plans(walkForwardRequest(spec, d, work), spec.splitPlan.trainValidationRatios.first())

        /**
         * Equal parts of all test windows in which a run is compared with another one. Long windows for a slow rule are few, so
         * from design 4 on the number of parts does not depend on them.
         */
        internal fun periods(spec: ResearchProtocolSpec, windows: Int): Int = if (spec.design < 4) windows else maxOf(windows, PERIODS)

        /** The walk-forward of a run without its trial count, which changes only the deflated Sharpe ratio. */
        internal fun walkForwardRequest(spec: ResearchProtocolSpec, d: ResolvedDataset, work: SeriesWorkspace): WalkForwardOptimizationRequest {
            val fixed = spec.design >= 2
            val candidate = spec.allVariants.first { it.definition == spec.strategy }
            return WalkForwardOptimizationRequest(
                positionManagement = PositionManagement(maxBarsInTrade = spec.maxHoldingBars),
                variants = if (fixed) listOf(candidate) else spec.allVariants, comparison = if (fixed) spec.allVariants - candidate else emptyList(),
                minValidationShare = if (fixed) spec.statPolicy.minPositiveFoldShare else null, workspace = work, fixedRule = spec.design >= 4,
                series = d.series, config = spec.splitPlan, costs = spec.costs, generatedAtEpochMs = spec.generatedAtMs,
                statPolicy = spec.statPolicy, provenance = d.provenance, signalModel = spec.signalModel,
            )
        }

        private fun fmt(v: Double?, d: Int = 2): String = v?.let { String.format(java.util.Locale.ROOT, "%.${d}f", it) } ?: "n/a"
    }
}
