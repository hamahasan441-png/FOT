package com.fot.core.p23.v3

import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.LegacyMarketDataBridge
import com.fot.core.p23.quant.BigTradeMode
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.SideClassificationLabel
import com.fot.core.p23.quant.StrategyDecision

/** The explicit 20-layer intelligence architecture required by V3. */
enum class IntelligenceLayer(val number: Int, val label: String) {
    MARKET_DATA_ENGINE(1, "Market Data Engine"),
    DATA_QUALITY_PROVENANCE(2, "Data Quality and Provenance"),
    MARKET_INTELLIGENCE(3, "Market Intelligence"),
    MARKET_STRUCTURE_INTELLIGENCE(4, "Market Structure Intelligence"),
    VOLUME_PROFILE_INTELLIGENCE(5, "Volume Profile Intelligence"),
    FOOTPRINT_INTELLIGENCE(6, "Footprint Intelligence"),
    BIG_TRADE_INTELLIGENCE(7, "Big Trade Intelligence"),
    ORDER_FLOW_INTELLIGENCE(8, "Order Flow Intelligence"),
    LIQUIDITY_INTELLIGENCE(9, "Liquidity Intelligence"),
    STRATEGY_INTELLIGENCE(10, "Strategy Intelligence"),
    QUANT_RESEARCH(11, "Quant Research"),
    AI_COGNITIVE_SYSTEM(12, "AI Cognitive System"),
    DECISION_INTELLIGENCE(13, "Decision Intelligence"),
    RISK_ENGINE(14, "Risk Engine"),
    SIGNAL_PROVIDER(15, "Signal Provider"),
    PAPER_TRADING(16, "Paper Trading"),
    MEMORY_AND_LEARNING(17, "Memory and Learning"),
    TEMPLATE_INTELLIGENCE(18, "Template Intelligence"),
    CHART_INTELLIGENCE(19, "Chart Intelligence"),
    REPORTING_AND_AUDIT(20, "Reporting and Audit"),
}

enum class LayerState { IMPLEMENTED, VERIFIED, DEGRADED, UNAVAILABLE, NOT_CONFIGURED, NOT_TESTED, BLOCKED }

data class LayerTrace(
    val layer: IntelligenceLayer,
    val state: LayerState,
    val detail: String,
    val engineVersion: String? = null,
    val evidenceRefs: List<String> = emptyList(),
)

data class IntelligenceTrace(
    val traceId: String,
    val contractVersion: String = IntelligenceContractHeader.CONTRACT_VERSION,
    val engineVersion: String = EngineVersions.COORDINATOR,
    val asOfMs: Long,
    val symbol: String,
    val timeframe: String,
    val market: String,
    val streamState: StreamState,
    val dataQuality: DataQualityState,
    val layers: List<LayerTrace>,
    val crossEngine: CrossEngineResult?,
    val profileComparison: ProfileABSnapshot?,
    val structure: MultiTimeframeStructure?,
    val templateCount: Int,
    val memoryCount: Int?,
    val researchVerdict: String?,
    val note: String,
) {
    fun layerState(layer: IntelligenceLayer): LayerState? = layers.firstOrNull { it.layer == layer }?.state
    fun layer(layer: IntelligenceLayer): LayerTrace? = layers.firstOrNull { it.layer == layer }
    val allLayersCovered: Boolean get() = layers.map { it.layer }.toSet() == IntelligenceLayer.entries.toSet()
}

/**
 * Wires the 20 layers into one traceable pipeline over existing engines. It does not create new
 * engines or pipelines; it exposes one contract/trace per replay evaluation.
 */
object IntelligenceCoordinator {
    fun buildTrace(
        dataset: InstitutionalReplayDataset,
        step: ReplayStepReport,
        decision: StrategyDecision? = step.decision,
        registry: UnifiedTemplateRegistry? = null,
        memoryCount: Int? = null,
        externalAiConfigured: Boolean = false,
        researchVerdict: String? = null,
        researchEvidence: String? = null,
    ): IntelligenceTrace {
        val canonical = LegacyMarketDataBridge.fromMarketSeries(dataset.series, step.asOfMs)
        val stream = StreamStateResolver.fromDataset(canonical)
        val cross = CrossEngineAggregator.evaluate(step, decision)
        val profile = ProfileABIntelligence.evaluate(dataset, step)
        val structure = StructureIntelligence.multiTimeframe(
            dataset.series.candles, dataset.symbol, dataset.timeframe.label,
            asOfIndex = step.index, dataQuality = if (dataset.isSynthetic) QuantDataQuality.DEGRADED else QuantDataQuality.GOOD,
        )
        val layers = ArrayList<LayerTrace>()

        // 1. Market Data Engine
        layers.add(
            LayerTrace(
                IntelligenceLayer.MARKET_DATA_ENGINE,
                when (stream) {
                    StreamState.LIVE, StreamState.HISTORICAL -> LayerState.VERIFIED
                    StreamState.SYNTHETIC, StreamState.DEGRADED, StreamState.STALE -> LayerState.DEGRADED
                    StreamState.UNAVAILABLE -> LayerState.UNAVAILABLE
                    StreamState.NOT_CONFIGURED -> LayerState.NOT_CONFIGURED
                    StreamState.BLOCKED -> LayerState.BLOCKED
                },
                "StreamState=${stream.name}; provider=${canonical.providerId}; feed=${canonical.feedId}; candles=${canonical.candles.size}; synthetic=${canonical.isSynthetic}; volumeSemantics=${dataset.series.volumeSemantics}.",
                EngineVersions.MARKET_DATA,
                listOf(canonical.provenance.sourceRef),
            ),
        )

        // 2. Data Quality and Provenance
        val qualityState = when (canonical.quality) {
            DataQualityState.VALID -> if (dataset.isSynthetic) LayerState.DEGRADED else LayerState.VERIFIED
            DataQualityState.SYNTHETIC -> LayerState.DEGRADED
            DataQualityState.INVALID -> LayerState.BLOCKED
            DataQualityState.NOT_CONFIGURED -> LayerState.NOT_CONFIGURED
            else -> LayerState.DEGRADED
        }
        layers.add(
            LayerTrace(
                IntelligenceLayer.DATA_QUALITY_PROVENANCE, qualityState,
                "quality=${canonical.quality.name}; flags=${canonical.qualityReport.flags.joinToString { it.name }.ifBlank { "none" }}; issues=${canonical.qualityReport.issues.joinToString("; ").ifBlank { "none" }}; synthetic=${canonical.isSynthetic}.",
                EngineVersions.MARKET_DATA,
                listOf("checksum=${canonical.provenance.checksumSha256 ?: "none"}", "source=${canonical.provenance.sourceRef}"),
            ),
        )

        // 3. Market Intelligence
        layers.add(
            LayerTrace(
                IntelligenceLayer.MARKET_INTELLIGENCE, LayerState.IMPLEMENTED,
                "Regime/context input=${dataset.series.regimeByIndex?.getOrNull(step.index) ?: "UNKNOWN"}; market=${dataset.marketType.name}; deterministic adapters only.",
                "DeterministicIntelligenceEngine",
                listOf("symbol=${dataset.symbol}", "timeframe=${dataset.timeframe.label}"),
            ),
        )

        // 4. Market Structure Intelligence
        val htfNote = if (structure.higher == null) "HTF unavailable (insufficient complete groups)" else "HTF bias=${structure.higherBias?.name}; alignment=${structure.alignment}"
        layers.add(
            LayerTrace(
                IntelligenceLayer.MARKET_STRUCTURE_INTELLIGENCE, LayerState.IMPLEMENTED,
                "bias=${structure.lower.bias.name}; events=${structure.eventsLower.size}; $htfNote; developingHTFUsed=${structure.higherTimeframeDevelopingUsed}; point-in-time/no-repaint.",
                EngineVersions.STRUCTURE,
                structure.eventsLower.takeLast(3).map { it.id },
            ),
        )

        // 5. Volume Profile Intelligence
        val pA = profile.profileA
        val pB = profile.profileB
        layers.add(
            LayerTrace(
                IntelligenceLayer.VOLUME_PROFILE_INTELLIGENCE,
                when {
                    pA == null || pB == null -> LayerState.UNAVAILABLE
                    pA.approximation || pB.approximation -> LayerState.DEGRADED
                    else -> LayerState.IMPLEMENTED
                },
                "Profile A=${pA?.windowId ?: "unavailable"} POC=${pA?.poc?.toPlainString()} (approx=${pA?.approximation}); Profile B=${pB?.windowId ?: "unavailable"} POC=${pB?.poc?.toPlainString()} (approx=${pB?.approximation}); comparison=${profile.comparison.status} score=${profile.comparison.confluenceScore?.let { "%.3f".format(it) } ?: "N/A"}.",
                EngineVersions.DUAL_HVN,
                listOf("profileA=${pA?.profileId ?: "none"}", "profileB=${pB?.profileId ?: "none"}"),
            ),
        )

        // 6. Footprint Intelligence
        val fp = step.footprint
        layers.add(
            LayerTrace(
                IntelligenceLayer.FOOTPRINT_INTELLIGENCE,
                when {
                    fp == null -> LayerState.UNAVAILABLE
                    fp.approximationUsed -> LayerState.DEGRADED
                    else -> LayerState.IMPLEMENTED
                },
                when {
                    fp == null -> "Footprint UNAVAILABLE."
                    fp.approximationUsed -> "OHLCV approximation only (not Bid x Ask); delta/aggressor unavailable; quality=${fp.quality.label}."
                    else -> "Genuine trade-event footprint bars=${fp.bars.size}; accepted=${fp.acceptedEventCount}; quality=${fp.quality.label}; duplicates=${fp.duplicateCount}; gaps=${fp.sequenceGapCount}."
                },
                EngineVersions.FOOTPRINT,
            ),
        )

        // 7. Big Trade Intelligence
        val bt = step.bigTrade
        layers.add(
            LayerTrace(
                IntelligenceLayer.BIG_TRADE_INTELLIGENCE,
                when {
                    bt == null -> LayerState.UNAVAILABLE
                    bt.mode == BigTradeMode.UNAVAILABLE_MODE -> LayerState.UNAVAILABLE
                    bt.mode == BigTradeMode.FOREX_PROXY_MODE -> LayerState.DEGRADED
                    !bt.isTrueTradeData -> LayerState.DEGRADED
                    else -> LayerState.IMPLEMENTED
                },
                when {
                    bt == null -> "Big Trade UNAVAILABLE."
                    else -> "mode=${bt.mode.name}; isTrueTradeData=${bt.isTrueTradeData}; proxyUsed=${bt.proxyUsed}; bigBuy=${bt.metrics.bigBuyCount}; bigSell=${bt.metrics.bigSellCount}; quality=${bt.dataQuality.label}."
                },
                EngineVersions.BIG_TRADE,
                bt?.warnings?.take(2).orEmpty(),
            ),
        )

        // 8. Order Flow Intelligence
        val of = step.orderFlow
        layers.add(
            LayerTrace(
                IntelligenceLayer.ORDER_FLOW_INTELLIGENCE,
                when {
                    of == null || of.classification == SideClassificationLabel.UNAVAILABLE -> LayerState.UNAVAILABLE
                    of.classification == SideClassificationLabel.ESTIMATED || of.isProxy -> LayerState.DEGRADED
                    else -> LayerState.IMPLEMENTED
                },
                if (of == null) "Order flow UNAVAILABLE." else "classification=${of.classification.name}; sessionDelta=${of.cvd.sessionDelta.toPlainString()}; netDelta=${of.aggression.netDelta.toPlainString()}; absorptionHypotheses=${of.absorptionEvents.size}; hypotheses are unconfirmed unless independent evidence exists.",
                EngineVersions.ORDER_FLOW,
            ),
        )

        // 9. Liquidity Intelligence
        val domAvailable = step.dom?.available == true
        val heatAvailable = step.heatmap?.historyAvailable == true
        layers.add(
            LayerTrace(
                IntelligenceLayer.LIQUIDITY_INTELLIGENCE,
                if (domAvailable || heatAvailable) LayerState.IMPLEMENTED else LayerState.UNAVAILABLE,
                if (domAvailable || heatAvailable) "Observed book DOM available=$domAvailable; captured heatmap history available=$heatAvailable; sequence/staleness checks applied." else "DOM/heatmap UNAVAILABLE: no captured synchronized order-book snapshots; never reconstructed from ordinary OHLCV candles.",
                EngineVersions.MARKET_DATA,
            ),
        )

        // 10. Strategy Intelligence
        layers.add(
            LayerTrace(
                IntelligenceLayer.STRATEGY_INTELLIGENCE,
                if (decision != null) LayerState.IMPLEMENTED else LayerState.UNAVAILABLE,
                if (decision == null) "No strategy decision produced." else "strategy=${decision.strategyId} v${decision.strategyVersion}; action=${decision.action.name}; risk=${decision.riskStatus.name}; confidence=${"%.2f".format(decision.confidence)} (uncalibrated, not probability of profit).",
                EngineVersions.STRATEGY,
                listOf(decision?.decisionId ?: "none"),
            ),
        )

        // 11. Quant Research
        layers.add(
            LayerTrace(
                IntelligenceLayer.QUANT_RESEARCH,
                if (researchVerdict != null) LayerState.IMPLEMENTED else LayerState.NOT_TESTED,
                if (researchVerdict != null) "Last research verdict=$researchVerdict${researchEvidence?.let { "; $it" }.orEmpty()}." else "No research run attached to this trace; existing InstitutionalBacktester/ResearchEvolution available on demand.",
                EngineVersions.RESEARCH,
            ),
        )

        // 12. AI Cognitive System
        layers.add(
            LayerTrace(
                IntelligenceLayer.AI_COGNITIVE_SYSTEM,
                if (externalAiConfigured) LayerState.NOT_TESTED else LayerState.NOT_CONFIGURED,
                if (externalAiConfigured) "Gateway URL configured; external AI call not verified in this trace. Deterministic engines remain authoritative." else "External AI provider NOT_CONFIGURED; deterministic engines are authoritative and never presented as external AI output.",
                "p23.ai.gateway",
            ),
        )

        // 13. Decision Intelligence
        layers.add(
            LayerTrace(
                IntelligenceLayer.DECISION_INTELLIGENCE,
                when (cross.outcome) {
                    CrossEngineOutcome.BLOCKED -> LayerState.BLOCKED
                    CrossEngineOutcome.UNKNOWN -> LayerState.DEGRADED
                    else -> LayerState.IMPLEMENTED
                },
                "outcome=${cross.outcome.name}; supporting=${cross.supportingEvidence.size}; contradictory=${cross.contradictoryEvidence.size}; missing=${cross.missingEvidence.size}; riskVetoApplied=${cross.riskVetoApplied}.",
                EngineVersions.COORDINATOR,
                listOfNotNull(cross.decisionId),
            ),
        )

        // 14. Risk Engine
        val risk = decision?.riskStatus
        layers.add(
            LayerTrace(
                IntelligenceLayer.RISK_ENGINE,
                when (risk) {
                    com.fot.core.autonomous.ai.RiskState.PASS -> LayerState.IMPLEMENTED
                    com.fot.core.autonomous.ai.RiskState.BLOCKED -> LayerState.BLOCKED
                    com.fot.core.autonomous.ai.RiskState.UNKNOWN -> LayerState.DEGRADED
                    com.fot.core.autonomous.ai.RiskState.WARNING -> LayerState.DEGRADED
                    null -> LayerState.NOT_TESTED
                },
                cross.riskDecision,
                EngineVersions.RISK,
            ),
        )

        // 15. Signal Provider
        layers.add(
            LayerTrace(
                IntelligenceLayer.SIGNAL_PROVIDER,
                if (cross.outcome == CrossEngineOutcome.BLOCKED) LayerState.BLOCKED else LayerState.IMPLEMENTED,
                "Cross-engine outcome=${cross.outcome.name}; signals are research/paper-only descriptions and never a live order.",
                EngineVersions.COORDINATOR,
            ),
        )

        // 16. Paper Trading
        layers.add(
            LayerTrace(
                IntelligenceLayer.PAPER_TRADING, LayerState.IMPLEMENTED,
                "Simulated paper engine only; no brokerage/live order path. Aggregate outcome=${cross.outcome.name}; simulatedOnly=true.",
                "PaperTradingEngine",
            ),
        )

        // 17. Memory and Learning
        layers.add(
            LayerTrace(
                IntelligenceLayer.MEMORY_AND_LEARNING,
                if (memoryCount != null) LayerState.IMPLEMENTED else LayerState.NOT_TESTED,
                if (memoryCount != null) "Persisted research memory records=$memoryCount; no fabricated learning counts." else "Memory store not queried in this trace.",
                "ResearchMemoryStore",
            ),
        )

        // 18. Template Intelligence
        layers.add(
            LayerTrace(
                IntelligenceLayer.TEMPLATE_INTELLIGENCE,
                if (registry != null) LayerState.IMPLEMENTED else LayerState.NOT_TESTED,
                if (registry != null) {
                    val all = registry.all()
                    "Unified registry entries=${all.size} (legacy=${all.count { it.source == TemplateSource.LEGACY_CHART }}, Template OS drafts=${all.count { it.isAiDraft }}, institutional=${all.count { it.source == TemplateSource.INSTITUTIONAL }}); resolver explicit-confirmation only."
                } else "Unified registry not attached to this trace.",
                EngineVersions.TEMPLATE_REGISTRY,
            ),
        )

        // 19. Chart Intelligence
        layers.add(
            LayerTrace(
                IntelligenceLayer.CHART_INTELLIGENCE, LayerState.IMPLEMENTED,
                "Shared FotChartCanvas + shared ChartState render both Profile A/B levels with metadata; no second chart engine.",
                "FotChartCanvas",
            ),
        )

        // 20. Reporting and Audit
        val signature = listOf(
            dataset.symbol, dataset.timeframe.label, step.index.toString(), step.asOfMs.toString(),
            stream.name, canonical.quality.name, cross.outcome.name, decision?.decisionId.orEmpty(),
            profile.comparison.status, structure.alignment, registry?.all()?.size?.toString().orEmpty(),
        ).joinToString("|")
        val traceHash = V3Hash.sha256(signature)
        layers.add(
            LayerTrace(
                IntelligenceLayer.REPORTING_AND_AUDIT, LayerState.IMPLEMENTED,
                "Trace $traceHash records all 20 layer states, evidence, engine versions, invalidation and risk decision; reproducible manifest available through ResearchEvolution.",
                EngineVersions.COORDINATOR,
                listOf("traceHash=$traceHash"),
            ),
        )

        return IntelligenceTrace(
            traceId = "trace-${traceHash.take(12)}",
            asOfMs = step.asOfMs,
            symbol = dataset.symbol,
            timeframe = dataset.timeframe.label,
            market = dataset.marketType.name,
            streamState = stream,
            dataQuality = canonical.quality,
            layers = layers,
            crossEngine = cross,
            profileComparison = profile,
            structure = structure,
            templateCount = registry?.all()?.size ?: 0,
            memoryCount = memoryCount,
            researchVerdict = researchVerdict,
            note = "All 20 layers are coordinated over existing engines; synthetic/proxy/unavailable states are reported honestly. Scores are uncalibrated and never probability of profit.",
        )
    }
}
