package com.fot.core.intelligence

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.RiskVerdict
import com.fot.core.model.SignalDecision

/** Independent, toggleable chart layers produced by the intelligence layer. */
enum class AiLayer(val label: String) {
    SCENARIO_REGIONS("Scenario regions"),
    ENTRY_ZONES("Entry zones"),
    STOP_LOSS("Stop loss"),
    TAKE_PROFIT("Take profit"),
    INVALIDATION("Invalidation levels"),
    KEY_LEVELS("Key support/resistance"),
    LIQUIDITY_TARGETS("Liquidity targets"),
    PATTERNS("Detected patterns (heuristic)"),
    EVIDENCE_MARKERS("Evidence markers"),
    CONFIDENCE("Confidence / uncertainty"),
}

enum class ScenarioKind(val label: String) {
    BULLISH("Bullish scenario"),
    BEARISH("Bearish scenario"),
    SIDEWAYS_NO_TRADE("Sideways / no-trade scenario"),
}

enum class EvidenceKind { SUPPORT, CONTRADICT, MISSING, INVALIDATION }

enum class LevelKind { ENTRY, STOP_LOSS, TAKE_PROFIT, INVALIDATION, SUPPORT, RESISTANCE, LIQUIDITY_TARGET }

enum class PatternKind(val label: String) {
    FVG("Fair value gap candidate"),
    ORDER_BLOCK("Order block candidate"),
    LIQUIDITY_SWEEP("Liquidity sweep candidate"),
    CONSOLIDATION("Consolidation range"),
    TREND_PULLBACK("Trend pullback"),
    RANGE_REJECTION("Range rejection"),
}

/**
 * Traceability header required on every analysis. Phase 2.1 never has a model-backed provider, so
 * [isAiModelOutput] is false and [providerLabel] names the deterministic local rule engine.
 * Timestamps and candle indices are stored in UTC epoch milliseconds / zero-based indices.
 */
data class AnalysisProvenance(
    val analysisId: String,
    val engineId: String,
    val engineVersion: String,
    val providerLabel: String,
    val isAiModelOutput: Boolean,
    val isSyntheticInput: Boolean,
    val generatedAtEpochMs: Long,
    val feedId: String,
    val feedSourceLabel: String,
    val instrumentSymbol: String,
    val timeframeLabel: String,
    val candleStartIndex: Int,
    val candleEndIndex: Int,
    val candleStartTimeMs: Long,
    val candleEndTimeMs: Long,
    val strategyVersion: String? = null,
)

/**
 * A win probability may only exist with calibration evidence, a positive sample size and an
 * uncertainty interval. It is a different quantity from confidence scores and must never be
 * derived from them.
 */
data class CalibratedProbability(
    val value: Double,
    val sampleSize: Int,
    val lowerBound: Double,
    val upperBound: Double,
    val calibrationEvidenceRef: String,
)

/**
 * Confidence fields are deliberately separate. All values are on a 0..100 rule/quality scale
 * unless stated otherwise. [estimatedWinProbability] is null unless calibrated evidence exists.
 * [modelConfidence] is null when no AI model produced the analysis.
 */
data class ConfidenceSet(
    val patternConfidence: Double?,
    val directionalConfidence: Double?,
    val setupQuality: Double?,
    val estimatedWinProbability: CalibratedProbability?,
    val dataQuality: Double,
    val modelConfidence: Double?,
)

data class EvidenceRef(
    val id: String,
    val roleId: AiRoleId,
    val claim: String,
    val kind: EvidenceKind,
    val candleIndices: List<Int> = emptyList(),
    val priceLevels: List<Double> = emptyList(),
    val indicatorRefs: List<String> = emptyList(),
    val supportsScenario: ScenarioKind? = null,
)

data class PriceZone(
    val lower: Double,
    val upper: Double,
)

data class InvalidationCondition(
    val description: String,
    val priceLevel: Double?,
    val candleIndexRule: String,
    val confirmedByClose: Boolean,
)

data class Scenario(
    val kind: ScenarioKind,
    val thesis: String,
    val triggerConditions: List<String>,
    val supportingEvidenceIds: List<String>,
    val contradictingEvidenceIds: List<String>,
    val invalidation: InvalidationCondition,
    val entryZone: PriceZone?,
    val stopLoss: Double?,
    val takeProfitZones: List<PriceZone>,
    val riskRewardNote: String,
    val directionalConfidence: Double?,
    val setupQuality: Double?,
    val estimatedWinProbability: CalibratedProbability?,
    val expiresAtEpochMs: Long,
    val noTradeRecommended: Boolean,
)

/**
 * Chart-native overlay objects. Every overlay carries the analysis ID it belongs to, a layer for
 * independent toggling, and evidence IDs so the user can trace it back to structured evidence.
 */
sealed interface ChartAnnotation {
    val id: String
    val analysisId: String
    val layer: AiLayer
    val expirationEpochMs: Long
}

data class ScenarioRegion(
    override val id: String,
    override val analysisId: String,
    val scenarioKind: ScenarioKind,
    override val layer: AiLayer = AiLayer.SCENARIO_REGIONS,
    val fromIndex: Int,
    val toIndex: Int,
    val priceZone: PriceZone,
    val label: String,
    val confidenceLabel: String,
    val evidenceIds: List<String>,
    override val expirationEpochMs: Long,
) : ChartAnnotation

data class LevelMark(
    override val id: String,
    override val analysisId: String,
    val levelKind: LevelKind,
    override val layer: AiLayer,
    val price: Double,
    val fromIndex: Int,
    val toIndex: Int,
    val label: String,
    val scenarioKind: ScenarioKind?,
    val evidenceIds: List<String>,
    override val expirationEpochMs: Long,
) : ChartAnnotation

data class EvidenceMarker(
    override val id: String,
    override val analysisId: String,
    override val layer: AiLayer = AiLayer.EVIDENCE_MARKERS,
    val candleIndex: Int,
    val price: Double,
    val roleId: AiRoleId,
    val label: String,
    val kind: EvidenceKind,
    val evidenceId: String,
    override val expirationEpochMs: Long,
) : ChartAnnotation

data class PatternMarker(
    override val id: String,
    override val analysisId: String,
    override val layer: AiLayer = AiLayer.PATTERNS,
    val patternKind: PatternKind,
    val direction: Direction,
    val fromIndex: Int,
    val toIndex: Int,
    val priceZone: PriceZone,
    val label: String,
    val confirmed: Boolean,
    val evidenceIds: List<String>,
    override val expirationEpochMs: Long,
) : ChartAnnotation

data class RiskVetoDecision(
    val verdict: RiskVerdict,
    val reasons: List<String>,
    val policyVersion: String,
    val hasVetoAuthority: Boolean = true,
    val vetoed: Boolean = verdict == RiskVerdict.BLOCKED || verdict == RiskVerdict.UNKNOWN,
)

/**
 * Complete structured output of the chart-native intelligence layer. It always carries the three
 * scenarios (bullish, bearish, sideways/no-trade), traceable overlays, role provenance, risk
 * decision and a non-live-actionable final decision. Synthetic/demo mode never emits ENTER.
 */
data class MarketAnalysis(
    val analysisId: String,
    val provenance: AnalysisProvenance,
    val regime: String,
    val regimeConfidenceLabel: String,
    val hypotheses: List<Scenario>,
    val selectedScenarioKind: ScenarioKind?,
    val overlays: List<ChartAnnotation>,
    val evidence: List<EvidenceRef>,
    val roleRuns: List<RoleRunResult>,
    val riskDecision: RiskVetoDecision,
    val finalDecision: SignalDecision,
    val finalDecisionReason: String,
    val actionableForLiveTrading: Boolean = false,
    val dataQualityScore: Double,
    val confidence: ConfidenceSet,
    val warnings: List<String>,
    val layerVisibility: Map<AiLayer, Boolean> = AiLayer.entries.associateWith { true },
) {
    fun scenario(kind: ScenarioKind): Scenario? = hypotheses.firstOrNull { it.kind == kind }

    fun withLayerVisibility(layer: AiLayer, visible: Boolean): MarketAnalysis =
        copy(layerVisibility = layerVisibility + (layer to visible))

    fun visibleOverlays(): List<ChartAnnotation> = overlays.filter { layerVisibility[it.layer] == true }
}

/** Input to the intelligence port. All data is supplied by the caller; the engine never fetches. */
data class IntelligenceRequest(
    val instrumentSymbol: String,
    val timeframeLabel: String,
    val candles: List<Candle>,
    val timeframeMinutes: Int = 60,
    val feedId: String = "synthetic-demo-feed",
    val feedSourceLabel: String = "Synthetic demo feed (deterministic fixture)",
    val isSyntheticInput: Boolean = true,
    val generatedAtEpochMs: Long = (candles.lastOrNull()?.openTimeEpochMs ?: 0L) + (timeframeMinutes.coerceAtLeast(1) * 60_000L),
    val strategyVersion: String? = null,
    val analysisId: String? = null,
)

/** Port for market-intelligence engines. Implementations must return validated structured output. */
interface MarketIntelligencePort {
    fun analyze(request: IntelligenceRequest): MarketAnalysis
}
