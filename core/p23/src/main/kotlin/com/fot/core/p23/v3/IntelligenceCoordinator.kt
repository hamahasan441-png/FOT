package com.fot.core.p23.v3

import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.LegacyMarketDataBridge
import com.fot.core.p23.quant.BigTradeMode
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.SideClassificationLabel
import com.fot.core.p23.quant.StrategyDecision
import java.util.Locale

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
    // V4 additive fields (defaults preserve existing V3 call sites/tests).
    val layerId: Int = layer.number,
    val layerName: String = layer.label,
    val inputReferences: List<String> = emptyList(),
    val outputReferences: List<String> = emptyList(),
    val evidence: List<String> = evidenceRefs,
    val confidenceSemantics: String = "Uncalibrated diagnostics; not probability of profit. Risk state is evaluated separately.",
    val quality: String = state.name,
    val timestampMs: Long? = null,
    val durationMs: Long? = null,
    val warnings: List<String> = emptyList(),
    val invalidation: List<String> = emptyList(),
    val errorDetails: List<String> = emptyList(),
) {
    val executionState: String get() = state.name
}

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
    // V4 additive trace links/fields.
    val inputReferences: List<String> = emptyList(),
    val outputReferences: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val dataSource: String = "",
    val datasetFingerprint: String? = null,
    val strategyVersion: String? = null,
    val configurationHash: String? = null,
    val runCardReference: String? = null,
    val toolAuditRefs: List<String> = emptyList(),
    val memoryReferences: List<String> = emptyList(),
    val riskEvaluationRef: String? = null,
    val deterministic: Boolean = true,
    val startedAtMs: Long = 0L,
    val durationMs: Long = 0L,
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
        traceIdOverride: String? = null,
        startedAtMs: Long? = null,
        finishedAtMs: Long? = null,
        datasetFingerprint: String? = null,
        strategyVersion: String? = null,
        configurationHash: String? = null,
        runCardReference: String? = null,
        toolAuditRefs: List<String> = emptyList(),
        memoryReferences: List<String> = emptyList(),
        riskEvaluationRef: String? = null,
        riskAuditState: com.fot.core.autonomous.ai.RiskState? = null,
        inputReferences: List<String> = emptyList(),
        outputReferences: List<String> = emptyList(),
        extraWarnings: List<String> = emptyList(),
        layerDurationsMs: Map<IntelligenceLayer, Long> = emptyMap(),
        layerWarnings: Map<IntelligenceLayer, List<String>> = emptyMap(),
        skippedLayers: Map<IntelligenceLayer, String> = emptyMap(),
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
                "Profile A=${pA?.windowId ?: "unavailable"} POC=${pA?.poc?.toPlainString()} (approx=${pA?.approximation}); Profile B=${pB?.windowId ?: "unavailable"} POC=${pB?.poc?.toPlainString()} (approx=${pB?.approximation}); comparison=${profile.comparison.status} score=${profile.comparison.confluenceScore?.let { "%.3f".format(Locale.ROOT, it) } ?: "N/A"}.",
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
                    fp.approximationUsed -> "OHLCV approximation only (not Bid x Ask); ${if (fp.barSidesStated) "delta stated by the exchange for whole bars" else "delta/aggressor unavailable"}; quality=${fp.quality.label}."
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
                if (decision == null) "No strategy decision produced." else "strategy=${decision.strategyId} v${decision.strategyVersion}; action=${decision.action.name}; risk=${decision.riskStatus.name}; confidence=${"%.2f".format(Locale.ROOT, decision.confidence)} (uncalibrated, not probability of profit).",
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
        val risk = riskAuditState ?: decision?.riskStatus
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
                if (riskAuditState != null) {
                    "V4 risk audit state=${riskAuditState.name}; evaluationRef=${riskEvaluationRef ?: "none"}; strategy decision risk=${decision?.riskStatus?.name ?: "N/A"}; deterministic precedence BLOCKED > UNKNOWN > WARNING > PASS; AI cannot override. ${cross.riskDecision.take(180)}"
                } else cross.riskDecision,
                EngineVersions.RISK,
                listOfNotNull(riskEvaluationRef, decision?.decisionId),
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

        val enrichedLayers = layers.map { l ->
            val warn = layerWarnings[l.layer].orEmpty()
            val skip = skippedLayers[l.layer]
            val hasIssue = l.state in setOf(LayerState.BLOCKED, LayerState.UNAVAILABLE, LayerState.NOT_CONFIGURED, LayerState.DEGRADED)
            val invalidation = when (l.layer) {
                IntelligenceLayer.RISK_ENGINE -> listOf("Invalidated when account/context/feed/cost inputs change or data becomes stale; Risk Engine re-evaluates every cycle.")
                IntelligenceLayer.DECISION_INTELLIGENCE -> listOf("Invalidated when supporting structure/profile/order-flow/risk evidence changes or material conflict appears.")
                IntelligenceLayer.QUANT_RESEARCH -> listOf("Invalidated when dataset fingerprint, strategy version, config hash or costs change.")
                else -> if (hasIssue) listOf("Layer unavailable/degraded; see detail and warnings. No fabricated replacement.") else emptyList()
            }
            l.copy(
                state = if (skip != null && l.state == LayerState.IMPLEMENTED) LayerState.NOT_TESTED else l.state,
                detail = if (skip != null) "${l.detail} [SKIPPED/NOT_RUN: $skip]" else l.detail,
                inputReferences = (l.inputReferences + listOf("symbol=${dataset.symbol}", "timeframe=${dataset.timeframe.label}") + l.evidenceRefs.take(2)).distinct(),
                outputReferences = l.outputReferences.ifEmpty { l.evidenceRefs.ifEmpty { listOf("layer:${l.layer.name}") } },
                evidence = l.evidence.ifEmpty { l.evidenceRefs },
                quality = l.state.name,
                timestampMs = l.timestampMs ?: step.asOfMs,
                durationMs = l.durationMs ?: layerDurationsMs[l.layer] ?: 0L,
                warnings = warn,
                invalidation = invalidation,
                errorDetails = if (l.state in setOf(LayerState.BLOCKED, LayerState.UNAVAILABLE, LayerState.NOT_CONFIGURED)) listOf(l.detail) else emptyList(),
            )
        }
        val extraSignature = listOfNotNull(
            datasetFingerprint, strategyVersion, configurationHash, runCardReference, riskEvaluationRef,
            riskAuditState?.name, toolAuditRefs.joinToString(), memoryReferences.joinToString(),
            startedAtMs?.toString(), finishedAtMs?.toString(),
        ).joinToString("|")
        val finalHash = if (extraSignature.isBlank()) traceHash else V3Hash.sha256("$signature|$extraSignature")
        return IntelligenceTrace(
            traceId = traceIdOverride ?: "trace-${traceHash.take(12)}",
            asOfMs = step.asOfMs,
            symbol = dataset.symbol,
            timeframe = dataset.timeframe.label,
            market = dataset.marketType.name,
            streamState = stream,
            dataQuality = canonical.quality,
            layers = enrichedLayers,
            crossEngine = cross,
            profileComparison = profile,
            structure = structure,
            templateCount = registry?.all()?.size ?: 0,
            memoryCount = memoryCount,
            researchVerdict = researchVerdict,
            note = "All 20 layers are coordinated over existing engines; synthetic/proxy/unavailable states are reported honestly. Scores are uncalibrated and never probability of profit.",
            inputReferences = (inputReferences + listOf("symbol=${dataset.symbol}", "timeframe=${dataset.timeframe.label}", "dataset=${datasetFingerprint ?: canonical.provenance.checksumSha256 ?: "unhashed"}")).distinct(),
            outputReferences = (outputReferences + listOf("runCard=${runCardReference ?: "pending"}", "trace=$finalHash")).distinct(),
            warnings = (extraWarnings + layerWarnings.values.flatten()).distinct(),
            dataSource = "${canonical.providerId} · ${canonical.feedId} · ${canonical.provenance.sourceRef}",
            datasetFingerprint = datasetFingerprint,
            strategyVersion = strategyVersion,
            configurationHash = configurationHash,
            runCardReference = runCardReference,
            toolAuditRefs = toolAuditRefs,
            memoryReferences = memoryReferences,
            riskEvaluationRef = riskEvaluationRef,
            deterministic = true,
            startedAtMs = startedAtMs ?: 0L,
            durationMs = if (startedAtMs != null && finishedAtMs != null) (finishedAtMs - startedAtMs).coerceAtLeast(0L) else 0L,
        )
    }
}
