package com.fot.core.p23.research

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.MetricsSnapshot
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.StrategyComparisonRow
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.common.IntegrationStatus
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import com.fot.core.autonomous.data.DatasetFingerprint
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs

@Serializable
data class ResearchDataset(
    val datasetId: String,
    val symbol: String,
    val timeframeLabel: String,
    val timeframeMinutes: Int,
    val providerId: String,
    val feedId: String,
    val isSynthetic: Boolean,
    val dataFingerprint: String,
    val quality: DataQualityState,
    val candles: List<Candle>,
    val provenanceNote: String,
    /** V5 H02: licence label of a catalog dataset; null = not recorded (synthetic or pre-H02). */
    val licence: String? = null,
) {
    /** Licence recorded in manifests: the catalog label, else SYNTHETIC or UNKNOWN. */
    val licenceLabel: String get() = licence ?: if (isSynthetic) "SYNTHETIC" else "UNKNOWN"
    val fingerprintVersion: Int get() = if (dataFingerprint.startsWith(DatasetFingerprint.V2_PREFIX)) 2 else 1
}

@Serializable
data class ResearchConfiguration(
    val configurationId: String,
    val strategyId: String,
    val strategyVersion: String,
    val initialEquity: Double,
    val riskPerTradePct: Double,
    val warmUpBars: Int,
    val startIndex: Int,
    val endIndex: Int?,
    val costs: ExecutionCosts,
    val positionManagement: PositionManagement,
    val applyRegimeToShorts: Boolean = true,
    val stopRuleDescription: String,
    val targetRuleDescription: String,
    val entryRuleDescription: String,
    val exitRuleDescription: String,
    val engineVersion: String = SharedExecutionResult.ENGINE_VERSION,
)

@Serializable
data class ResearchExecutionRequest(
    val requestId: String,
    val dataset: ResearchDataset,
    val configuration: ResearchConfiguration,
    val translatorVersion: String = VectorBtTranslator.VERSION,
    val requestedAtMs: Long = 0L,
)

@Serializable
data class ResearchTrade(
    val id: String,
    val direction: Direction,
    val entryIndex: Int,
    val exitIndex: Int,
    val entryTimeMs: Long,
    val exitTimeMs: Long,
    val entryPrice: Double,
    val exitPrice: Double,
    val quantity: Double,
    val stopPrice: Double? = null,
    val targetPrice: Double? = null,
    val fees: Double = 0.0,
    val slippageCost: Double = 0.0,
    val netPnl: Double,
    val rMultiple: Double? = null,
    val exitReason: String = "",
    val spreadCost: Double? = null,
    val entrySignalIndex: Int? = null,
    val ambiguousIntrabar: Boolean? = null,
)

@Serializable
data class ResearchMetrics(
    val totalReturnPct: Double?,
    val netReturnPct: Double?,
    val netProfit: Double?,
    val grossProfit: Double?,
    val grossLoss: Double?,
    val maxDrawdownPct: Double?,
    val tradeCount: Int,
    val winRatePct: Double?,
    val profitFactor: Double?,
    val expectancyR: Double?,
    val sharpeRatio: Double?,
    val exposurePct: Double?,
    val feesTotal: Double?,
    val avgMaeR: Double? = null,
    val avgMfeR: Double? = null,
    val finalEquity: Double? = null,
    val limitations: List<String> = emptyList(),
)

@Serializable
data class ResearchArtifact(
    val artifactId: String,
    val kind: String,
    val sha256: String,
    val contentJson: String,
    val byteSize: Int,
)

@Serializable
enum class ResearchStatus { OK, FAILED, UNSUPPORTED, INCONCLUSIVE, NOT_CONFIGURED, TIMEOUT }

@Serializable
data class ResearchRunManifest(
    val runId: String,
    val requestId: String,
    val providerId: String,
    val providerVersion: String,
    val datasetId: String,
    val datasetFingerprint: String,
    val strategyId: String,
    val strategyVersion: String,
    val engineVersion: String,
    val translatorVersion: String,
    val configHash: String,
    val startedAtMs: Long,
    val finishedAtMs: Long,
    val status: ResearchStatus,
    val reproducibility: String,
    val artifactHashes: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val syntheticResearchOnly: Boolean = true,
    // V5 H02 provenance (null in manifests written before H02).
    val fingerprintVersion: Int? = null,
    val licence: String? = null,
)

@Serializable
data class ResearchExecutionResult(
    val status: ResearchStatus,
    val manifest: ResearchRunManifest,
    val metrics: ResearchMetrics? = null,
    val trades: List<ResearchTrade> = emptyList(),
    val artifacts: List<ResearchArtifact> = emptyList(),
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val providerRawSummary: String = "",
    /** Worker-reported parity status is advisory only; FOT's comparator must demonstrate parity independently. */
    val parityStatus: ParityStatus? = null,
    val parityNote: String = "",
)

@Serializable
data class SupportReport(
    val supported: Boolean,
    val unsupportedFeatures: List<String>,
    val notes: List<String>,
)

interface QuantResearchProvider {
    val providerId: String
    val providerVersion: String
    fun status(nowMs: Long = 0L): IntegrationStatus
    fun supports(request: ResearchExecutionRequest): SupportReport
    fun execute(request: ResearchExecutionRequest): ResearchExecutionResult
}

class UnconfiguredQuantResearchProvider(
    override val providerId: String = "vectorbt-worker",
    override val providerVersion: String = "unconfigured",
    private val detail: String = "VectorBT Python worker is not configured on this runtime.",
    private val state: IntegrationStatus = IntegrationStatus.NOT_CONFIGURED,
) : QuantResearchProvider {
    override fun status(nowMs: Long): IntegrationStatus = state
    override fun supports(request: ResearchExecutionRequest): SupportReport = SupportReport(false, listOf("EXTERNAL_WORKER_NOT_CONFIGURED"), listOf(detail))
    override fun execute(request: ResearchExecutionRequest): ResearchExecutionResult =
        VectorBtAdapter.failureResult(request, providerId, providerVersion, state, "WORKER_NOT_CONFIGURED", detail, 0L)
}

object VectorBtAdapter {
    const val PROVIDER_ID = "vectorbt-worker"

    fun toDataset(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>,
        providerId: String,
        feedId: String,
        isSynthetic: Boolean,
        quality: DataQualityState,
        provenanceNote: String,
    ): ResearchDataset {
        val fingerprint = datasetFingerprint(candles, timeframe.minutes)
        return ResearchDataset(
            datasetId = "ds-$providerId-$symbol-${timeframe.label}-${candles.size}-${fingerprint.take(8)}",
            symbol = symbol,
            timeframeLabel = timeframe.label,
            timeframeMinutes = timeframe.minutes,
            providerId = providerId,
            feedId = feedId,
            isSynthetic = isSynthetic,
            dataFingerprint = fingerprint,
            quality = quality,
            candles = candles,
            provenanceNote = provenanceNote,
        )
    }

    /** Delegates to the single v2 dataset fingerprint (V5 H01); legacy values verify via [DatasetFingerprint.matches]. */
    fun datasetFingerprint(candles: List<Candle>, timeframeMinutes: Int, volumeAvailable: Boolean = true): String =
        DatasetFingerprint.v2(candles, timeframeMinutes, volumeAvailable)

    fun toConfiguration(
        strategy: StrategyDefinition,
        initialEquity: Double = 100_000.0,
        costs: ExecutionCosts = ExecutionCosts(),
        riskPerTradePct: Double = strategy.riskRequirements.maxRiskPerTradePercent,
        warmUpBars: Int = 50,
        startIndex: Int = 0,
        endIndex: Int? = null,
        positionManagement: PositionManagement = PositionManagement(),
    ): ResearchConfiguration {
        val json = Json { encodeDefaults = true }
        val stopDesc = json.encodeToString(StopRule.serializer(), strategy.stopRule)
        val targetDesc = json.encodeToString(TargetRule.serializer(), strategy.targetRule)
        val configId = "cfg-${strategy.id}-${strategy.version}-${Hashing.sha256(stopDesc + targetDesc + costs.toString() + positionManagement.toString()).take(8)}"
        return ResearchConfiguration(
            configurationId = configId,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
            initialEquity = initialEquity,
            riskPerTradePct = riskPerTradePct,
            warmUpBars = warmUpBars,
            startIndex = startIndex,
            endIndex = endIndex,
            costs = costs,
            positionManagement = positionManagement,
            stopRuleDescription = stopDesc,
            targetRuleDescription = targetDesc,
            entryRuleDescription = strategy.entryRules.toString(),
            exitRuleDescription = strategy.exitRules.toString(),
        )
    }

    fun configurationHash(configuration: ResearchConfiguration, datasetFingerprint: String): String {
        val json = Json { encodeDefaults = true }
        return Hashing.sha256(
            listOf(
                json.encodeToString(ResearchConfiguration.serializer(), configuration),
                datasetFingerprint,
                SharedExecutionResult.ENGINE_VERSION,
                VectorBtTranslator.VERSION,
            ).joinToString("|"),
        )
    }

    fun failureResult(
        request: ResearchExecutionRequest,
        providerId: String,
        providerVersion: String,
        status: ResearchStatus,
        code: String,
        message: String,
        nowMs: Long,
    ): ResearchExecutionResult {
        val configHash = configurationHash(request.configuration, request.dataset.dataFingerprint)
        val manifest = ResearchRunManifest(
            runId = "vbt-${Hashing.sha256(request.requestId + configHash).take(12)}",
            requestId = request.requestId,
            providerId = providerId,
            providerVersion = providerVersion,
            datasetId = request.dataset.datasetId,
            datasetFingerprint = request.dataset.dataFingerprint,
            fingerprintVersion = request.dataset.fingerprintVersion,
            licence = request.dataset.licenceLabel,
            strategyId = request.configuration.strategyId,
            strategyVersion = request.configuration.strategyVersion,
            engineVersion = request.configuration.engineVersion,
            translatorVersion = request.translatorVersion,
            configHash = configHash,
            startedAtMs = request.requestedAtMs,
            finishedAtMs = nowMs,
            status = status,
            reproducibility = "run=$code; dataset=${request.dataset.dataFingerprint.take(16)}; config=${configHash.take(16)}",
            errors = listOf("$code: $message"),
        )
        return ResearchExecutionResult(status = status, manifest = manifest, warnings = listOf(message), errors = listOf("$code: $message"))
    }

    fun failureResult(request: ResearchExecutionRequest, providerId: String, providerVersion: String, state: IntegrationStatus, code: String, message: String, nowMs: Long): ResearchExecutionResult {
        val status = when (state) {
            IntegrationStatus.NOT_CONFIGURED -> ResearchStatus.NOT_CONFIGURED
            IntegrationStatus.BLOCKED -> ResearchStatus.UNSUPPORTED
            IntegrationStatus.UNAVAILABLE -> ResearchStatus.FAILED
            else -> ResearchStatus.NOT_CONFIGURED
        }
        return failureResult(request, providerId, providerVersion, status, code, message, nowMs)
    }
}

@Serializable
data class VectorBtWorkerRequest(
    val protocolVersion: Int = 1,
    val requestId: String,
    val strategyId: String,
    val strategyVersion: String,
    val symbol: String,
    val timeframeMinutes: Int,
    val timestampsMs: List<Long>,
    val open: List<Double>,
    val high: List<Double>,
    val low: List<Double>,
    val close: List<Double>,
    val volume: List<Double>,
    val longEntrySignals: List<Boolean>,
    val longExitSignals: List<Boolean>,
    val shortEntrySignals: List<Boolean>,
    val shortExitSignals: List<Boolean>,
    val initialEquity: Double,
    val riskPerTradePct: Double,
    val feesPerTradePct: Double,
    val fixedFees: Double,
    val slippagePct: Double,
    val stopFractionByBar: List<Double?>,
    val targetFractionByBar: List<Double?>,
    val warmUpBars: Int,
    val startIndex: Int,
    val endIndex: Int?,
    val costsNote: String,
    val limitations: List<String>,
    val commissionPerUnit: Double = 0.0,
    val halfSpread: Double = 0.0,
    val stopDistanceByBar: List<Double?>? = null,
    val targetDistanceByBar: List<Double?>? = null,
)

@Serializable
data class VectorBtWorkerTrade(
    val entryIndex: Int,
    val exitIndex: Int,
    val direction: String,
    val entryPrice: Double,
    val exitPrice: Double,
    val quantity: Double,
    val fees: Double,
    val slippageCost: Double,
    val netPnl: Double,
    val rMultiple: Double?,
    val exitReason: String = "",
    val spreadCost: Double = 0.0,
    val stopPrice: Double? = null,
    val targetPrice: Double? = null,
    val entrySignalIndex: Int? = null,
    val ambiguousIntrabar: Boolean = false,
)

@Serializable
data class VectorBtWorkerResponse(
    val protocolVersion: Int = 1,
    val status: String,
    val engine: String,
    val engineVersion: String,
    val requestId: String,
    val metrics: ResearchMetrics? = null,
    val trades: List<VectorBtWorkerTrade> = emptyList(),
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val parityStatus: String? = null,
    val parityNote: String = "",
    val diagnostics: Map<String, String> = emptyMap(),
)

sealed interface WorkerTransportResult {
    data class Success(val stdout: String, val stderr: String = "") : WorkerTransportResult
    data class Failure(val code: String, val message: String, val stderr: String = "") : WorkerTransportResult
}

interface ResearchWorkerTransport {
    fun run(requestJson: String, timeoutMs: Int): WorkerTransportResult
}

/**
 * Deterministic FOT Strategy Definition -> VectorBT request translation. Signals are generated
 * by FOT's causal shared strategy evaluator so VectorBT only performs portfolio accounting on
 * identical entry/exit timestamps. Unsupported execution features are flagged instead of faked.
 */
object VectorBtTranslator {
    const val VERSION = "fot-vectorbt-translator-1.0.0"

    fun describeUnsupported(configuration: ResearchConfiguration, candles: List<Candle> = emptyList()): List<String> {
        val out = ArrayList<String>()
        val costs = configuration.costs
        if (costs.latencyBars > 0) out.add("LATENCY_BARS_NOT_REPRESENTED")
        if (costs.swapPerBar > 0.0) out.add("SWAP_FINANCING_NOT_REPRESENTED")
        if (candles.any { it.futures?.funded == true }) out.add("FUNDING_NOT_REPRESENTED")
        if (costs.allowPartialFills) out.add("PARTIAL_FILLS_NOT_REPRESENTED")
        val pm = configuration.positionManagement
        if (pm.partialExitAtR != null && pm.partialExitFraction > 0.0) out.add("PARTIAL_EXITS_NOT_REPRESENTED")
        if (pm.breakevenAtR != null) out.add("BREAKEVEN_STOP_MOVE_NOT_REPRESENTED")
        if (pm.trailingStopAtrMultiple != null) out.add("TRAILING_STOP_NOT_REPRESENTED")
        if (pm.maxBarsInTrade != null) out.add("TIME_EXIT_NOT_REPRESENTED")
        return out
    }

    fun translate(
        request: ResearchExecutionRequest,
        signals: List<com.fot.core.autonomous.execution.StrategySignal>,
        atrByIndex: List<Double?>? = null,
    ): VectorBtWorkerRequest {
        val ds = request.dataset
        val cfg = request.configuration
        val candles = ds.candles
        val n = candles.size
        fun flag(index: Int): Boolean = index >= n
        val longEntry = List(n) { i -> signals.getOrNull(i)?.longEntry == true && !flag(i) }
        val longExit = List(n) { i -> signals.getOrNull(i)?.exitLong == true || signals.getOrNull(i)?.invalidationLong == true }
        val shortEntry = List(n) { i -> signals.getOrNull(i)?.shortEntry == true }
        val shortExit = List(n) { i -> signals.getOrNull(i)?.exitShort == true || signals.getOrNull(i)?.invalidationShort == true }
        val refPrice = candles.firstOrNull()?.close ?: 1.0
        val parsedStop = parseStop(cfg.stopRuleDescription)
        val parsedTarget = parseTarget(cfg.targetRuleDescription)
        val stopDistance = List(n) { i ->
            when (val rule = parsedStop) {
                is ParsedStop.Atr -> atrByIndex?.getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 }?.let { rule.multiplier * it }
                is ParsedStop.Percent -> null // percentage stop depends on the fill price; worker computes from fill
                null -> null
            }
        }
        val targetDistance = List(n) { i ->
            when (val rule = parsedTarget) {
                is ParsedTarget.Atr -> atrByIndex?.getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 }?.let { rule.multiplier * it }
                is ParsedTarget.RiskReward -> stopDistance[i]?.let { it * rule.multiple }
                is ParsedTarget.Percent -> null // percentage target depends on the fill price
                null -> null
            }
        }
        val stopFraction = List(n) { i ->
            val price = candles.getOrNull(i)?.close ?: refPrice
            when (val rule = parsedStop) {
                is ParsedStop.Atr -> stopDistance[i]?.let { it / price }
                is ParsedStop.Percent -> rule.percent / 100.0
                null -> null
            }
        }
        val targetFraction = List(n) { i ->
            val price = candles.getOrNull(i)?.close ?: refPrice
            when (val rule = parsedTarget) {
                is ParsedTarget.Atr -> targetDistance[i]?.let { it / price }
                is ParsedTarget.Percent -> rule.percent / 100.0
                is ParsedTarget.RiskReward -> targetDistance[i]?.let { it / price }
                null -> null
            }
        }
        val costs = cfg.costs
        return VectorBtWorkerRequest(
            requestId = request.requestId,
            strategyId = cfg.strategyId,
            strategyVersion = cfg.strategyVersion,
            symbol = ds.symbol,
            timeframeMinutes = ds.timeframeMinutes,
            timestampsMs = candles.map { it.openTimeEpochMs },
            open = candles.map { it.open },
            high = candles.map { it.high },
            low = candles.map { it.low },
            close = candles.map { it.close },
            volume = candles.map { it.volume },
            longEntrySignals = longEntry,
            longExitSignals = longExit,
            shortEntrySignals = shortEntry,
            shortExitSignals = shortExit,
            initialEquity = cfg.initialEquity,
            riskPerTradePct = cfg.riskPerTradePct,
            feesPerTradePct = costs.commissionPct,
            fixedFees = costs.commissionPerTrade,
            slippagePct = costs.slippagePct,
            stopFractionByBar = stopFraction,
            targetFractionByBar = targetFraction,
            warmUpBars = cfg.warmUpBars,
            startIndex = cfg.startIndex,
            endIndex = cfg.endIndex,
            costsNote = "Commission: fixed ${costs.commissionPerTrade} per fill + ${costs.commissionPerUnit} per unit per fill + ${costs.commissionPct}% of the traded value. Half-spread: ${costs.halfSpread} per side (spreadTicks=${costs.spreadTicks}, tickSize=${costs.tickSize}). Slippage: ${costs.slippagePct}% per adverse fill. ATR/RR stops use absolute signal-bar distances so entry fill price changes do not alter risk distance.",
            limitations = describeUnsupported(cfg, candles),
            commissionPerUnit = costs.commissionPerUnit,
            halfSpread = costs.halfSpread,
            stopDistanceByBar = stopDistance.takeIf { parsedStop is ParsedStop.Atr },
            targetDistanceByBar = targetDistance.takeIf { parsedStop is ParsedStop.Atr || parsedTarget is ParsedTarget.Atr },
        )
    }

    private sealed interface ParsedStop { data class Atr(val multiplier: Double, val period: Int) : ParsedStop; data class Percent(val percent: Double) : ParsedStop }
    private sealed interface ParsedTarget { data class RiskReward(val multiple: Double) : ParsedTarget; data class Atr(val multiplier: Double, val period: Int) : ParsedTarget; data class Percent(val percent: Double) : ParsedTarget }

    private fun parseRuleObject(description: String): Pair<String, kotlinx.serialization.json.JsonObject>? {
        val trimmed = description.trim()
        if (!trimmed.startsWith("{")) return null
        val obj = runCatching { Json.parseToJsonElement(trimmed) as? kotlinx.serialization.json.JsonObject }.getOrNull() ?: return null
        val type = (obj["type"] ?: obj["kind"])?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: return null
        return type to obj
    }

    private fun numField(obj: kotlinx.serialization.json.JsonObject, name: String): Double? =
        (obj[name] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()

    private fun intField(obj: kotlinx.serialization.json.JsonObject, name: String, default: Int): Int =
        (obj[name] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: default

    private fun parseStop(description: String): ParsedStop? {
        parseRuleObject(description)?.let { (type, obj) ->
            if (type.contains("AtrMultiple", ignoreCase = true)) {
                val m = numField(obj, "multiplier") ?: return null
                return ParsedStop.Atr(m, intField(obj, "atrPeriod", 14))
            }
            if (type.contains("Percent", ignoreCase = true)) {
                val p = numField(obj, "percent") ?: return null
                return ParsedStop.Percent(p)
            }
            return null
        }
        val atr = Regex("AtrMultiple\\(multiplier=([0-9.eE+-]+), atrPeriod=([0-9]+)\\)").find(description)
        if (atr != null) return ParsedStop.Atr(atr.groupValues[1].toDoubleOrNull() ?: return null, atr.groupValues[2].toIntOrNull() ?: 14)
        val pct = Regex("Percent\\(percent=([0-9.eE+-]+)\\)").find(description)
        if (pct != null) return ParsedStop.Percent(pct.groupValues[1].toDoubleOrNull() ?: return null)
        return null
    }

    private fun parseTarget(description: String): ParsedTarget? {
        parseRuleObject(description)?.let { (type, obj) ->
            if (type.contains("RiskReward", ignoreCase = true)) {
                val m = numField(obj, "multiple") ?: return null
                return ParsedTarget.RiskReward(m)
            }
            if (type.contains("AtrMultiple", ignoreCase = true)) {
                val m = numField(obj, "multiplier") ?: return null
                return ParsedTarget.Atr(m, intField(obj, "atrPeriod", 14))
            }
            if (type.contains("Percent", ignoreCase = true)) {
                val p = numField(obj, "percent") ?: return null
                return ParsedTarget.Percent(p)
            }
            return null
        }
        val rr = Regex("RiskReward\\(multiple=([0-9.eE+-]+)\\)").find(description)
        if (rr != null) return ParsedTarget.RiskReward(rr.groupValues[1].toDoubleOrNull() ?: return null)
        val atr = Regex("AtrMultiple\\(multiplier=([0-9.eE+-]+), atrPeriod=([0-9]+)\\)").find(description)
        if (atr != null) return ParsedTarget.Atr(atr.groupValues[1].toDoubleOrNull() ?: return null, atr.groupValues[2].toIntOrNull() ?: 14)
        val pct = Regex("Percent\\(percent=([0-9.eE+-]+)\\)").find(description)
        if (pct != null) return ParsedTarget.Percent(pct.groupValues[1].toDoubleOrNull() ?: return null)
        return null
    }
}

/** Worker-backed VectorBT provider. Never runs inside the Android app. */
class VectorBtWorkerProvider(
    private val transport: ResearchWorkerTransport?,
    override val providerId: String = VectorBtAdapter.PROVIDER_ID,
    override val providerVersion: String = "vectorbt-worker-1.0.0",
    private val signalsProvider: (ResearchExecutionRequest) -> List<com.fot.core.autonomous.execution.StrategySignal>,
    private val atrProvider: ((ResearchExecutionRequest) -> List<Double?>?)? = null,
    private val clock: () -> Long = { 0L },
    private val configured: Boolean = transport != null,
) : QuantResearchProvider {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override fun status(nowMs: Long): IntegrationStatus = if (configured) IntegrationStatus.IMPLEMENTED else IntegrationStatus.NOT_CONFIGURED

    override fun supports(request: ResearchExecutionRequest): SupportReport {
        val unsupported = VectorBtTranslator.describeUnsupported(request.configuration, request.dataset.candles)
        val supported = unsupported.isEmpty() && request.dataset.candles.isNotEmpty()
        val notes = ArrayList<String>()
        if (unsupported.isNotEmpty()) notes.add("Execution features not represented by VectorBT from_signals translation; parity cannot be claimed for these features.")
        if (request.dataset.isSynthetic) notes.add("Dataset is synthetic; research only.")
        notes.add("VectorBT community edition (Apache-2.0 with Commons Clause) has no PRO-only features.")
        return SupportReport(supported, unsupported, notes)
    }

    private fun parseAdvisoryParity(raw: String?): ParityStatus? = when (raw?.trim()?.uppercase()) {
        "MATCH" -> ParityStatus.INCONCLUSIVE // worker alone cannot demonstrate parity
        "MISMATCH" -> ParityStatus.MISMATCH
        "INCONCLUSIVE" -> ParityStatus.INCONCLUSIVE
        "UNSUPPORTED" -> ParityStatus.UNSUPPORTED
        else -> null
    }

    override fun execute(request: ResearchExecutionRequest): ResearchExecutionResult {
        val started = clock()
        val transport = transport
        if (transport == null) {
            return VectorBtAdapter.failureResult(request, providerId, providerVersion, ResearchStatus.NOT_CONFIGURED, "WORKER_NOT_CONFIGURED", "No Python worker transport is configured for VectorBT research on this runtime.", started)
        }
        val support = supports(request)
        if (!support.supported) {
            return VectorBtAdapter.failureResult(
                request, providerId, providerVersion, ResearchStatus.UNSUPPORTED, "UNSUPPORTED_EXECUTION_FEATURES",
                "Supported-case translation gate failed: ${if (request.dataset.candles.isEmpty()) "empty dataset" else support.unsupportedFeatures.joinToString(",")}. No parity claim is made.",
                started,
            ).copy(warnings = support.notes)
        }
        val signals = signalsProvider(request)
        val atr = atrProvider?.invoke(request)
        val workerRequest = VectorBtTranslator.translate(request, signals, atr)
        val requestJson = json.encodeToString(VectorBtWorkerRequest.serializer(), workerRequest)
        val result = transport.run(requestJson, timeoutMs = 60_000)
        val finished = clock()
        return when (result) {
            is WorkerTransportResult.Failure -> when (result.code) {
                "TIMEOUT" -> VectorBtAdapter.failureResult(request, providerId, providerVersion, ResearchStatus.TIMEOUT, "WORKER_TIMEOUT", result.message, finished)
                else -> VectorBtAdapter.failureResult(request, providerId, providerVersion, ResearchStatus.FAILED, result.code, result.message, finished)
            }
            is WorkerTransportResult.Success -> {
                val parsed = runCatching { json.decodeFromString(VectorBtWorkerResponse.serializer(), result.stdout.trim()) }.getOrNull()
                    ?: return VectorBtAdapter.failureResult(request, providerId, providerVersion, ResearchStatus.FAILED, "WORKER_MALFORMED_OUTPUT", "Worker returned malformed JSON.", finished)
                if (parsed.status != "OK" || parsed.metrics == null) {
                    return VectorBtAdapter.failureResult(request, providerId, providerVersion, ResearchStatus.FAILED, "WORKER_FAILED", parsed.errors.joinToString("; ").ifBlank { "Worker status ${parsed.status}" }, finished)
                }
                val configHash = VectorBtAdapter.configurationHash(request.configuration, request.dataset.dataFingerprint)
                val trades = parsed.trades.mapIndexed { idx, t ->
                    val dir = if (t.direction.equals("short", ignoreCase = true)) Direction.SHORT else Direction.LONG
                    ResearchTrade(
                        id = "vbt-trade-${idx + 1}",
                        direction = dir,
                        entryIndex = t.entryIndex,
                        exitIndex = t.exitIndex,
                        entryTimeMs = request.dataset.candles.getOrNull(t.entryIndex)?.openTimeEpochMs ?: 0L,
                        exitTimeMs = request.dataset.candles.getOrNull(t.exitIndex)?.openTimeEpochMs ?: 0L,
                        entryPrice = t.entryPrice,
                        exitPrice = t.exitPrice,
                        quantity = t.quantity,
                        fees = t.fees,
                        slippageCost = t.slippageCost,
                        netPnl = t.netPnl,
                        rMultiple = t.rMultiple,
                        exitReason = t.exitReason,
                        spreadCost = t.spreadCost,
                        entrySignalIndex = t.entrySignalIndex,
                        ambiguousIntrabar = t.ambiguousIntrabar,
                    )
                }
                val artifactPayload = json.encodeToString(VectorBtWorkerResponse.serializer(), parsed)
                val artifact = ResearchArtifact(
                    artifactId = "artifact-${parsed.requestId}",
                    kind = "VECTORBT_RAW_RESULT",
                    sha256 = Hashing.sha256(artifactPayload),
                    contentJson = artifactPayload,
                    byteSize = artifactPayload.toByteArray().size,
                )
                val diagnosticsWarnings = parsed.diagnostics.entries.map { (k, v) -> "worker.diagnostic.$k=$v" }
                val parityWarnings = buildList {
                    if (!parsed.parityStatus.isNullOrBlank()) add("Worker parityStatus=${parsed.parityStatus}: ${parsed.parityNote.ifBlank { "FOT comparator must still verify parity independently." }}")
                }
                val warnings = (parsed.warnings + support.notes + diagnosticsWarnings + parityWarnings + if (request.dataset.isSynthetic) listOf("Synthetic dataset; VectorBT result is not live evidence.") else emptyList()).distinct()
                val manifest = ResearchRunManifest(
                    runId = "vbt-${Hashing.sha256(request.requestId + configHash).take(12)}",
                    requestId = request.requestId,
                    providerId = providerId,
                    providerVersion = parsed.engineVersion.ifBlank { providerVersion },
                    datasetId = request.dataset.datasetId,
                    datasetFingerprint = request.dataset.dataFingerprint,
                    fingerprintVersion = request.dataset.fingerprintVersion,
                    licence = request.dataset.licenceLabel,
                    strategyId = request.configuration.strategyId,
                    strategyVersion = request.configuration.strategyVersion,
                    engineVersion = parsed.engineVersion,
                    translatorVersion = request.translatorVersion,
                    configHash = configHash,
                    startedAtMs = started,
                    finishedAtMs = finished,
                    status = ResearchStatus.OK,
                    reproducibility = "run=${parsed.requestId}; engine=${parsed.engineVersion}; dataset=${request.dataset.dataFingerprint.take(16)}; config=${configHash.take(16)}",
                    artifactHashes = mapOf(artifact.artifactId to artifact.sha256),
                    warnings = warnings,
                )
                ResearchExecutionResult(
                    status = ResearchStatus.OK,
                    manifest = manifest,
                    metrics = parsed.metrics.copy(limitations = (parsed.metrics.limitations + "VectorBT community translation; partial exits/trailing/latency/swap/partial fills are excluded from supported cases.").distinct()),
                    trades = trades,
                    artifacts = listOf(artifact),
                    warnings = warnings,
                    providerRawSummary = "engine=${parsed.engine} ${parsed.engineVersion}; trades=${trades.size}; parityStatus=${parsed.parityStatus ?: "NOT_REPORTED"}",
                    parityStatus = parseAdvisoryParity(parsed.parityStatus),
                    parityNote = parsed.parityNote.ifBlank { "Worker-reported parity is advisory only; FOT comparator must demonstrate parity." },
                )
            }
        }
    }
}

@Serializable
enum class ParityStatus { MATCH, MISMATCH, INCONCLUSIVE, UNSUPPORTED }

@Serializable
data class ParityTolerance(
    val priceRelTolerance: Double = 1e-4,
    val quantityRelTolerance: Double = 1e-6,
    val pnlAbsTolerance: Double = 1e-4,
    val rAbsTolerance: Double = 1e-4,
    val drawdownAbsTolerancePct: Double = 1e-4,
    val metricRelTolerance: Double = 1e-4,
)

@Serializable
data class ParityDifference(val field: String, val fotValue: String, val researchValue: String, val detail: String)

@Serializable
data class ParityReport(
    val status: ParityStatus,
    val comparedTrades: Int,
    val comparedFields: List<String>,
    val differences: List<ParityDifference>,
    val unsupportedFeatures: List<String>,
    val notes: List<String>,
)

/** Independent comparison of FOT shared execution results with normalized VectorBT results. */
object VectorBtParityComparator {
    fun compare(
        fotReport: BacktestLabReport,
        research: ResearchExecutionResult,
        tolerance: ParityTolerance = ParityTolerance(),
        unsupportedFeatures: List<String> = emptyList(),
    ): ParityReport {
        if (unsupportedFeatures.isNotEmpty() || research.status == ResearchStatus.UNSUPPORTED) {
            return ParityReport(
                status = ParityStatus.UNSUPPORTED,
                comparedTrades = 0,
                comparedFields = emptyList(),
                differences = emptyList(),
                unsupportedFeatures = unsupportedFeatures,
                notes = listOf("VectorBT community translation cannot represent: ${unsupportedFeatures.joinToString(", ").ifBlank { research.errors.joinToString("; ") }}. Parity is not claimed."),
            )
        }
        if (research.status != ResearchStatus.OK || research.metrics == null) {
            return ParityReport(
                status = ParityStatus.INCONCLUSIVE,
                comparedTrades = 0,
                comparedFields = emptyList(),
                differences = emptyList(),
                unsupportedFeatures = emptyList(),
                notes = listOf("Research result status=${research.status}; no parity conclusion."),
            )
        }
        val differences = ArrayList<ParityDifference>()
        val fotTrades: List<SimulatedTrade> = fotReport.trades
        val rTrades: List<ResearchTrade> = research.trades
        if (fotTrades.size != rTrades.size) {
            differences.add(ParityDifference("tradeCount", fotTrades.size.toString(), rTrades.size.toString(), "Trade counts differ."))
        }
        val paired = fotTrades.zip(rTrades)
        for ((i, pair) in paired.withIndex()) {
            val (f, r) = pair
            if (f.direction != r.direction) differences.add(ParityDifference("trade[$i].direction", f.direction.name, r.direction.name, "Direction mismatch"))
            if (f.entryIndex != r.entryIndex) differences.add(ParityDifference("trade[$i].entryIndex", f.entryIndex.toString(), r.entryIndex.toString(), "Entry bar mismatch"))
            if (f.exitIndex != r.exitIndex) differences.add(ParityDifference("trade[$i].exitIndex", f.exitIndex.toString(), r.exitIndex.toString(), "Exit bar mismatch"))
            if (!relClose(f.entryPrice, r.entryPrice, tolerance.priceRelTolerance)) differences.add(ParityDifference("trade[$i].entryPrice", f.entryPrice.toString(), r.entryPrice.toString(), "Entry price differs beyond tolerance"))
            if (!relClose(f.exitPrice, r.exitPrice, tolerance.priceRelTolerance)) differences.add(ParityDifference("trade[$i].exitPrice", f.exitPrice.toString(), r.exitPrice.toString(), "Exit price differs beyond tolerance"))
            if (!relClose(f.quantity, r.quantity, tolerance.quantityRelTolerance)) differences.add(ParityDifference("trade[$i].quantity", f.quantity.toString(), r.quantity.toString(), "Quantity differs beyond tolerance"))
            if (!absClose(f.netPnl, r.netPnl, tolerance.pnlAbsTolerance)) differences.add(ParityDifference("trade[$i].netPnl", f.netPnl.toString(), r.netPnl.toString(), "Net PnL differs beyond tolerance"))
            val fR = f.rMultiple
            val rR = r.rMultiple
            if (fR != null && rR != null && !absClose(fR, rR, tolerance.rAbsTolerance)) differences.add(ParityDifference("trade[$i].rMultiple", fR.toString(), rR.toString(), "R multiple differs beyond tolerance"))
            if (!absClose(f.commission, r.fees, tolerance.pnlAbsTolerance)) differences.add(ParityDifference("trade[$i].fees", f.commission.toString(), r.fees.toString(), "Commission/fees differ beyond tolerance"))
            if (!absClose(f.slippageCost, r.slippageCost, tolerance.pnlAbsTolerance)) differences.add(ParityDifference("trade[$i].slippageCost", f.slippageCost.toString(), r.slippageCost.toString(), "Slippage cost differs beyond tolerance"))
            if (r.spreadCost != null && !absClose(f.spreadCost, r.spreadCost, tolerance.pnlAbsTolerance)) differences.add(ParityDifference("trade[$i].spreadCost", f.spreadCost.toString(), r.spreadCost.toString(), "Spread cost differs beyond tolerance"))
            if (r.stopPrice != null && !relClose(f.initialStopPrice, r.stopPrice, tolerance.priceRelTolerance)) differences.add(ParityDifference("trade[$i].stopPrice", f.initialStopPrice.toString(), r.stopPrice.toString(), "Stop price differs beyond tolerance"))
            if (r.targetPrice != null && !relClose(f.targetPrice, r.targetPrice, tolerance.priceRelTolerance)) differences.add(ParityDifference("trade[$i].targetPrice", f.targetPrice.toString(), r.targetPrice.toString(), "Target price differs beyond tolerance"))
            if (r.entrySignalIndex != null) {
                if (r.entrySignalIndex != f.entrySignalIndex) differences.add(ParityDifference("trade[$i].entrySignalIndex", f.entrySignalIndex.toString(), r.entrySignalIndex.toString(), "Entry signal bar mismatch"))
                if (r.entryIndex <= r.entrySignalIndex) differences.add(ParityDifference("trade[$i].fillTiming", r.entrySignalIndex.toString(), r.entryIndex.toString(), "Fill must occur strictly after the signal bar (no lookahead)."))
            }
            if (r.ambiguousIntrabar != null && r.ambiguousIntrabar != f.ambiguousIntrabar) differences.add(ParityDifference("trade[$i].ambiguousIntrabar", f.ambiguousIntrabar.toString(), r.ambiguousIntrabar.toString(), "Intrabar ambiguity flag differs"))
        }
        val fm = fotReport.metrics
        val rm = research.metrics
        if (fm != null) {
            compareMetric(differences, "totalReturnPct", fm.totalReturnPct, rm.totalReturnPct, tolerance)
            compareMetric(differences, "netReturnPct", fm.netReturnPct, rm.netReturnPct, tolerance)
            compareMetric(differences, "maxDrawdownPct", fm.maxDrawdownPct, rm.maxDrawdownPct, tolerance)
            compareMetric(differences, "profitFactor", fm.profitFactor, rm.profitFactor, tolerance)
            compareMetric(differences, "expectancyR", fm.expectancyR, rm.expectancyR, tolerance)
            compareMetric(differences, "winRatePct", fm.winRatePct, rm.winRatePct, tolerance)
            compareMetric(differences, "exposurePct", fm.exposurePct, rm.exposurePct, tolerance)
            compareMetric(differences, "feesTotal", fm.costAttribution?.total, rm.feesTotal, tolerance)
            if (fm.tradeCount != rm.tradeCount) differences.add(ParityDifference("metrics.tradeCount", fm.tradeCount.toString(), rm.tradeCount.toString(), "Metric trade count differs"))
        }
        val fields = listOf("entryTime", "exitTime", "entrySignalIndex", "fillTiming", "direction", "quantity", "entryPrice", "exitPrice", "stopPrice", "targetPrice", "ambiguousIntrabar", "fees", "spreadCost", "slippage", "netPnl", "rMultiple", "maxDrawdown", "tradeCount", "exposure", "returnMetrics", "intrabarAmbiguity")
        val comparableNews = listOf("Exposure, stop/target, costs (fees/spread/slippage), intrabar ambiguity and per-trade timestamps are verified from aligned bar indices; unsupported features are excluded before comparison.")
        return when {
            differences.isNotEmpty() -> ParityReport(ParityStatus.MISMATCH, fotTrades.size, fields, differences, emptyList(), listOf("Results disagree beyond configured tolerances; parity FAILED. Do not use as trusted promotion evidence."))
            research.parityStatus != null && research.parityStatus != ParityStatus.MATCH -> ParityReport(
                status = ParityStatus.INCONCLUSIVE,
                comparedTrades = fotTrades.size,
                comparedFields = fields,
                differences = emptyList(),
                unsupportedFeatures = emptyList(),
                notes = comparableNews + "Parity is INCONCLUSIVE: ${research.parityNote.ifBlank { "worker-reported status=${research.parityStatus}" }}. Field agreement alone does not establish parity.",
            )
            else -> ParityReport(ParityStatus.MATCH, fotTrades.size, fields, emptyList(), emptyList(), comparableNews)
        }
    }

    private fun compareMetric(diffs: MutableList<ParityDifference>, name: String, fot: Double?, research: Double?, tol: ParityTolerance) {
        if (fot == null && research == null) return
        if (fot == null || research == null) {
            diffs.add(ParityDifference("metrics.$name", fot?.toString() ?: "null", research?.toString() ?: "null", "Metric availability differs"))
            return
        }
        val scale = maxOf(1.0, abs(fot), abs(research))
        if (abs(fot - research) > tol.metricRelTolerance * scale) {
            diffs.add(ParityDifference("metrics.$name", fot.toString(), research.toString(), "Metric differs beyond tolerance"))
        }
    }

    private fun relClose(a: Double, b: Double, tol: Double): Boolean = abs(a - b) <= tol * maxOf(1.0, abs(a), abs(b))
    private fun absClose(a: Double, b: Double, tol: Double): Boolean = abs(a - b) <= tol
}
