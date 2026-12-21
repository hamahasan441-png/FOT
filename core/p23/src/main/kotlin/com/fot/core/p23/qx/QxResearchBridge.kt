package com.fot.core.p23.qx

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardPlanner
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.research.HypothesisTemplates
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.AssetClass
import kotlinx.serialization.Serializable
import com.fot.core.p23.v4.ResearchLoopBudgets
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.core.p23.v4.protocol.ResearchDossier
import com.fot.core.p23.v4.protocol.ResearchProtocol
import com.fot.core.p23.v4.protocol.ResearchProtocolSpec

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
        const val MAX_BARS = 20_000
    }

    fun prepare(request: QxResearchRequest): QxResearchPreparation {
        fun blocked(reason: String) = QxResearchPreparation.Blocked(reason)
        val from = request.selection.fromMs ?: return blocked("Explicit development start required.")
        val to = request.selection.toMs ?: return blocked("Explicit development end required.")
        if (from <= 0L || to < from || request.reservedFromMs <= to || request.frozenAtMs <= 0L) {
            return blocked("Invalid development range, reserved boundary or freeze time.")
        }
        if (request.assetClass == AssetClass.UNKNOWN) return blocked("Select the instrument asset class.")
        val costs = request.costs
        if (costs.spreadTicks == 0.0 && costs.slippagePct == 0.0 &&
            costs.commissionPerTrade == 0.0 && costs.commissionPerUnit == 0.0 && costs.swapPerBar == 0.0) {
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
        if (bars.size !in MIN_BARS..MAX_BARS) return blocked("Development window must contain $MIN_BARS..$MAX_BARS bars.")
        val step = series.timeframe.minutes * 60_000L
        var previous = 0L
        for (bar in bars) {
            val time = bar.openTimeEpochMs
            if (time < from || time > to || time <= previous || (previous > 0L && time - previous < step) || time > Long.MAX_VALUE - step ||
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
        val (templateId, candidate) = when (request.idea) {
            QxResearchIdea.ATR_STOP_COMPARISON -> "stop_loss_model_expectancy" to ResearchStrategyFactory.stopModelCandidate(base)
            QxResearchIdea.STRUCTURE_MOMENTUM_COMPARISON -> "structure_momentum_oos" to ResearchStrategyFactory.structureMomentumCandidate()
        }
        val template = checkNotNull(HypothesisTemplates.byId(templateId))
        val seedHypothesis = HypothesisTemplates.toHypothesis(template, request.frozenAtMs)
        val h = seedHypothesis.copy(
            requiredDatasets = listOf("Explicit catalog OHLC development window; source-declared licence; no order-flow claim"),
            limitations = seedHypothesis.limitations + listOf(
                "Rule-based seed, not a novel AI discovery.",
                "Reserved boundary ${request.reservedFromMs} is excluded from this protocol; prior access and final holdout isolation are not certified.",
                "Source authenticity and costs are not independently verified.",
            ),
            syntheticResearchOnly = false,
        )
        val config = WalkForwardConfig(inSampleBars = 300, testBars = 100,
            trainValidationRatios = listOf(0.7), minEvaluatedWindows = 2,
            monteCarloRuns = 50, monteCarloSeed = request.seed)
        if (WalkForwardPlanner.plan(bars.size, config, 0.7).size < 2) return blocked("Insufficient planned walk-forward folds.")
        val spec = ResearchProtocolSpec(hypothesis = h, dataset = request.selection,
            strategy = candidate, variants = listOf(WalkForwardVariant("baseline", base),
                WalkForwardVariant("candidate", candidate)),
            splitPlan = config, costs = costs, seed = request.seed, assetClass = request.assetClass,
            generatedAtMs = request.frozenAtMs, minBars = MIN_BARS, expectedDatasetFingerprint = fingerprint)
        return QxResearchPreparation.Ready(spec, fingerprint, bars.size, request.reservedFromMs)
    }

    /** Caller supplies the existing persistent protocol instance; this bridge owns no duplicate store. */
    fun run(prepared: QxResearchPreparation.Ready, protocol: ResearchProtocol,
            options: ProtocolRunOptions = ProtocolRunOptions()): ResearchDossier =
        protocol.run(prepared.spec, ResearchLoopBudgets(maxCycles = 1, maxExperiments = 1,
            maxRuntimeMs = 120_000L), options)
}
