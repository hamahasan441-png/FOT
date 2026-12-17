package com.fot.core.p23.agent

import com.fot.core.p23.common.Hashing
import kotlinx.serialization.Serializable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

@Serializable
enum class ToolPermission {
    MARKET_DATA_READ,
    MARKET_DATA_HISTORICAL,
    INDICATOR_READ,
    STRUCTURE_READ,
    RESEARCH_EXECUTE,
    VECTORBT_RESEARCH,
    PAPER_READ,
    PAPER_REQUEST,
    RISK_READ,
    TEMPLATE_PROPOSE,
    TEMPLATE_READ,
    CHART_PROPOSE,
    LEARNING_READ,
}

@Serializable
enum class ToolInputType { STRING, INTEGER, NUMBER, BOOLEAN, STRING_LIST }

@Serializable
data class ToolInputField(
    val name: String,
    val type: ToolInputType,
    val required: Boolean = false,
    val allowedValues: List<String> = emptyList(),
    val minNumber: Double? = null,
    val maxNumber: Double? = null,
    val maxLength: Int = 512,
)

@Serializable
data class ToolResourceLimits(
    val maxInputBytes: Int = 8_192,
    val maxBars: Int = 5_000,
    val maxRecords: Int = 500,
)

@Serializable
data class ToolDescriptor(
    val name: String,
    val description: String,
    val requiredPermission: ToolPermission,
    val inputFields: List<ToolInputField>,
    val outputDescription: String,
    val validationRules: List<String>,
    val timeoutMs: Long,
    val resourceLimits: ToolResourceLimits,
    val auditRequired: Boolean = true,
    val failureBehavior: String,
    val supportedDataSources: List<String>,
    val simulationOnly: Boolean = true,
    val sideEffect: String = "NONE",
)

@Serializable
data class AgentToolCall(
    val toolName: String,
    val agentId: String,
    val input: Map<String, String> = emptyMap(),
    val requestedBars: Int = 0,
    val requestedAtMs: Long = 0L,
)

@Serializable
data class ToolAuditEntry(
    val auditId: String,
    val toolName: String,
    val agentId: String,
    val requiredPermission: String?,
    val outcome: String,
    val inputHash: String,
    val durationMs: Long,
    val atMs: Long,
    val detail: String,
    val simulationOnly: Boolean = true,
)

sealed interface ToolResult {
    val toolName: String
    val agentId: String
    val auditId: String

    data class Success(
        override val toolName: String,
        override val agentId: String,
        override val auditId: String,
        val output: Map<String, String>,
        val simulationOnly: Boolean = true,
        val sideEffect: String = "NONE",
    ) : ToolResult

    data class Failure(
        override val toolName: String,
        override val agentId: String,
        override val auditId: String,
        val code: String,
        val message: String,
        val retryable: Boolean = false,
    ) : ToolResult
}

data class ToolExecutionContext(
    val permissions: Set<ToolPermission>,
    val maxBars: Int? = null,
    val nowMs: Long = 0L,
    val dataSources: Set<String> = emptySet(),
)

fun interface ToolExecutor {
    fun execute(call: AgentToolCall, descriptor: ToolDescriptor): Map<String, String>
}

/**
 * Typed, permission-checked, bounded tool registry. Only registered tools can execute; unknown
 * names, missing permissions, invalid inputs, resource-limit breaches and timeouts fail closed.
 * There is no shell, SQL, code-execution or unrestricted file tool in the registry.
 */
class AgentToolRegistry(
    private val registry: List<ToolDescriptor> = AgentToolCatalog.all,
) {
    private val byName: Map<String, ToolDescriptor> = registry.associateBy { it.name }
    private val audit = ArrayList<ToolAuditEntry>()

    init {
        require(byName.size == registry.size) { "Duplicate tool names are not allowed." }
        require(registry.none { it.name.isBlank() }) { "Tool names must not be blank." }
        require(registry.all { it.timeoutMs > 0L && it.resourceLimits.maxInputBytes > 0 }) { "Tool timeouts and limits must be positive." }
    }

    fun tools(): List<ToolDescriptor> = registry

    fun descriptor(name: String): ToolDescriptor? = byName[name]

    fun toolsForPermissions(permissions: Set<ToolPermission>): List<ToolDescriptor> =
        registry.filter { it.requiredPermission in permissions }

    @Synchronized
    fun auditLog(): List<ToolAuditEntry> = audit.toList()

    fun invoke(call: AgentToolCall, context: ToolExecutionContext, executor: ToolExecutor): ToolResult {
        val descriptor = byName[call.toolName]
        val inputString = call.input.toSortedMap().entries.joinToString("|") { "${it.key}=${it.value}" }
        val inputHash = Hashing.sha256(inputString).take(24)
        val at = context.nowMs.takeIf { it > 0L } ?: call.requestedAtMs
        fun fail(code: String, message: String, durationMs: Long = 0L): ToolResult.Failure {
            val auditId = record(call, descriptor, descriptor?.requiredPermission?.name, code, inputHash, durationMs, at, message)
            return ToolResult.Failure(call.toolName, call.agentId, auditId, code, message)
        }
        if (descriptor == null) return fail("UNKNOWN_TOOL", "Tool '${call.toolName}' is not registered. LLMs cannot call unregistered capabilities.")
        if (descriptor.requiredPermission !in context.permissions) {
            return fail("PERMISSION_DENIED", "Agent '${call.agentId}' lacks ${descriptor.requiredPermission.name} for ${descriptor.name}.")
        }
        if (inputString.length > descriptor.resourceLimits.maxInputBytes) {
            return fail("RESOURCE_LIMIT_INPUT", "Tool input exceeds ${descriptor.resourceLimits.maxInputBytes} bytes.")
        }
        val effectiveMaxBars = minOf(descriptor.resourceLimits.maxBars, context.maxBars ?: descriptor.resourceLimits.maxBars)
        if (call.requestedBars > effectiveMaxBars) {
            return fail("RESOURCE_LIMIT_BARS", "Requested ${call.requestedBars} bars exceeds limit $effectiveMaxBars.")
        }
        if (context.dataSources.isNotEmpty() && descriptor.supportedDataSources.isNotEmpty() && context.dataSources.intersect(descriptor.supportedDataSources.toSet()).isEmpty()) {
            return fail("UNSUPPORTED_DATA_SOURCE", "Tool ${descriptor.name} does not support the selected data sources.")
        }
        val validationError = validateInput(descriptor, call.input)
        if (validationError != null) return fail("INVALID_INPUT", validationError)

        val started = System.nanoTime()
        val future: Future<Map<String, String>> = try {
            TOOL_EXECUTION_POOL.submit<Map<String, String>> { executor.execute(call, descriptor) }
        } catch (_: RejectedExecutionException) {
            return fail("TOOL_BUSY", "Tool execution capacity is exhausted; request was rejected before execution.")
        }

        val output = try {
            future.get(descriptor.timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            future.cancel(true)
            val durationMs = (System.nanoTime() - started) / 1_000_000L
            return fail("TIMEOUT", "Tool ${descriptor.name} exceeded ${descriptor.timeoutMs} ms; execution was interrupted and output discarded.", durationMs)
        } catch (_: InterruptedException) {
            future.cancel(true)
            Thread.currentThread().interrupt()
            val durationMs = (System.nanoTime() - started) / 1_000_000L
            return fail("INTERRUPTED", "Caller was interrupted while waiting for tool ${descriptor.name}; execution was cancelled.", durationMs)
        } catch (error: ExecutionException) {
            val durationMs = (System.nanoTime() - started) / 1_000_000L
            val cause = error.cause ?: error
            return fail("TOOL_ERROR", "Tool ${descriptor.name} failed: ${cause.javaClass.simpleName}: ${cause.message ?: "unknown error"}", durationMs)
        }

        val durationMs = (System.nanoTime() - started) / 1_000_000L
        if (output.size > descriptor.resourceLimits.maxRecords) {
            return fail("RESOURCE_LIMIT_OUTPUT", "Tool output exceeded ${descriptor.resourceLimits.maxRecords} records.", durationMs)
        }
        val auditId = record(call, descriptor, descriptor.requiredPermission.name, "SUCCESS", inputHash, durationMs, at, "sideEffect=${descriptor.sideEffect}")
        return ToolResult.Success(descriptor.name, call.agentId, auditId, output, descriptor.simulationOnly, descriptor.sideEffect)
    }

    @Synchronized
    private fun record(call: AgentToolCall, descriptor: ToolDescriptor?, permission: String?, result: String, inputHash: String, durationMs: Long, atMs: Long, detail: String): String {
        val auditId = "ta-${audit.size + 1}-${Hashing.sha256("${call.agentId}|${call.toolName}|$inputHash|$result|$atMs").take(8)}"
        audit.add(ToolAuditEntry(auditId, call.toolName, call.agentId, permission, result, inputHash, durationMs, atMs, detail, true))
        if (audit.size > 1_000) audit.removeAt(0)
        return auditId
    }

    private companion object {
        private val threadIds = AtomicInteger()
        /**
         * A bounded daemon pool ensures tool calls have real wall-clock deadlines without
         * creating an unbounded number of worker threads. A stuck, interruption-ignoring tool
         * can consume a slot, but cannot block the caller or grow the process indefinitely.
         */
        private val TOOL_EXECUTION_POOL = ThreadPoolExecutor(
            4,
            4,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(64),
            ThreadFactory { task ->
                Thread(task, "fot-agent-tool-${threadIds.incrementAndGet()}").apply { isDaemon = true }
            },
            ThreadPoolExecutor.AbortPolicy(),
        )
    }

    private fun validateInput(descriptor: ToolDescriptor, input: Map<String, String>): String? {
        val fields = descriptor.inputFields.associateBy { it.name }
        val unknown = input.keys.filter { it !in fields }
        if (unknown.isNotEmpty()) return "Unknown input field(s): ${unknown.joinToString()}."
        for (field in descriptor.inputFields) {
            val value = input[field.name]
            if (value == null) {
                if (field.required) return "Missing required field '${field.name}'."
                continue
            }
            if (value.length > field.maxLength) return "Field '${field.name}' exceeds maxLength ${field.maxLength}."
            if (field.allowedValues.isNotEmpty() && value !in field.allowedValues) return "Field '${field.name}' must be one of ${field.allowedValues.joinToString()}."
            when (field.type) {
                ToolInputType.STRING -> Unit
                ToolInputType.INTEGER -> {
                    val n = value.toLongOrNull() ?: return "Field '${field.name}' must be an integer."
                    if (field.minNumber != null && n < field.minNumber) return "Field '${field.name}' is below minimum ${field.minNumber}."
                    if (field.maxNumber != null && n > field.maxNumber) return "Field '${field.name}' is above maximum ${field.maxNumber}."
                }
                ToolInputType.NUMBER -> {
                    val n = value.toDoubleOrNull() ?: return "Field '${field.name}' must be a number."
                    if (!n.isFinite()) return "Field '${field.name}' must be finite."
                    if (field.minNumber != null && n < field.minNumber) return "Field '${field.name}' is below minimum ${field.minNumber}."
                    if (field.maxNumber != null && n > field.maxNumber) return "Field '${field.name}' is above maximum ${field.maxNumber}."
                }
                ToolInputType.BOOLEAN -> if (value != "true" && value != "false") return "Field '${field.name}' must be true or false."
                ToolInputType.STRING_LIST -> if (value.split(",").any { it.isBlank() }) return "Field '${field.name}' must be a comma-separated list without blank items."
            }
        }
        return null
    }
}

object AgentToolCatalog {
    private const val HIST = "historical"
    private const val SYNTH = "synthetic-demo"
    private const val BITFINEX = "bitfinex-public"
    private const val DUKA = "dukascopy"
    private val allSources = listOf(SYNTH, HIST, BITFINEX, DUKA)

    private fun stringField(name: String, required: Boolean = false, allowed: List<String> = emptyList(), maxLength: Int = 512) =
        ToolInputField(name, ToolInputType.STRING, required, allowedValues = allowed, maxLength = maxLength)

    private fun intField(name: String, required: Boolean = false, min: Double? = null, max: Double? = null) =
        ToolInputField(name, ToolInputType.INTEGER, required, minNumber = min, maxNumber = max)

    private fun numField(name: String, required: Boolean = false, min: Double? = null, max: Double? = null) =
        ToolInputField(name, ToolInputType.NUMBER, required, minNumber = min, maxNumber = max)

    private fun boolField(name: String) = ToolInputField(name, ToolInputType.BOOLEAN)
    private fun listField(name: String, required: Boolean = false) = ToolInputField(name, ToolInputType.STRING_LIST, required)

    private val symbol = stringField("symbol", required = true, maxLength = 24)
    private val timeframe = stringField("timeframe", required = true, allowed = listOf("1m", "5m", "15m", "30m", "1H", "4H", "1D"))
    private val limit = intField("limit", min = 1.0, max = 5000.0)

    val all: List<ToolDescriptor> = listOf(
        ToolDescriptor("GetMarketSnapshot", "Read the latest canonical snapshot for an instrument.", ToolPermission.MARKET_DATA_READ, listOf(symbol, timeframe), "Canonical snapshot metadata, bid/ask/spread, quality state, provenance.", listOf("symbol and timeframe required", "returns quality state; unknown never valid"), 3_000, ToolResourceLimits(maxBars = 1), failureBehavior = "Typed failure; no data fabricated.", supportedDataSources = allSources),
        ToolDescriptor("GetHistoricalCandles", "Read bounded historical candles from the routed canonical provider.", ToolPermission.MARKET_DATA_HISTORICAL, listOf(symbol, timeframe, limit), "Candles plus provenance, quality report and source-switch record.", listOf("limit 1..5000", "explicit provider selection required for external feeds"), 8_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "NOT_CONFIGURED/quality failure returned; no silent provider switch.", supportedDataSources = allSources),
        ToolDescriptor("GetMarketStructure", "Read causal swing/BOS/CHoCH structure from the shared observer.", ToolPermission.STRUCTURE_READ, listOf(symbol, timeframe), "Structure analysis with confirmed swings and events.", listOf("point-in-time only", "subjective interpretations labelled"), 5_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return insufficient-data evidence.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("GetAvailableIndicators", "List indicators supported by FOT's indicator registry.", ToolPermission.INDICATOR_READ, emptyList(), "Available indicator ids and parameters.", listOf("read-only registry query"), 1_000, ToolResourceLimits(), failureBehavior = "Return registry error.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("CalculateIndicator", "Calculate one registered indicator on the visible series.", ToolPermission.INDICATOR_READ, listOf(symbol, timeframe, stringField("indicator", required = true, maxLength = 40), stringField("params", maxLength = 256)), "Indicator values with warm-up state.", listOf("indicator must exist in registry", "no arbitrary expressions"), 5_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return invalid indicator error.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectLiquidity", "Read observer liquidity/swing-pool evidence.", ToolPermission.STRUCTURE_READ, listOf(symbol, timeframe), "Liquidity observations with confirmation and invalidation.", listOf("point-in-time observer evidence only"), 4_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return missing evidence warnings.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectVolatility", "Read volatility metrics and regime evidence.", ToolPermission.INDICATOR_READ, listOf(symbol, timeframe), "ATR/realized volatility and percentile evidence.", listOf("computed from visible candles only"), 4_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return insufficient data.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("CompareTimeframes", "Compare aligned higher timeframe context.", ToolPermission.MARKET_DATA_READ, listOf(symbol, listField("timeframes", required = true)), "Aligned multi-timeframe summary; never merges feeds.", listOf("timeframes must be valid labels", "look-ahead guarded"), 8_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return missing timeframe error.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectSpread", "Read bid/ask spread when the provider supplies it.", ToolPermission.MARKET_DATA_READ, listOf(symbol), "Spread and data-source provenance or NOT_CONFIGURED.", listOf("never fabricate bid/ask", "synthetic provider has no bid/ask"), 2_000, ToolResourceLimits(maxBars = 1), failureBehavior = "Return NOT_CONFIGURED if bid/ask unsupported.", supportedDataSources = allSources),
        ToolDescriptor("GetOrderBook", "Read a complete order book snapshot when supported.", ToolPermission.MARKET_DATA_READ, listOf(symbol, intField("depth", min = 1.0, max = 100.0)), "Complete depth snapshot with sequence/quality or NOT_CONFIGURED.", listOf("partial snapshot is never complete depth", "public market data only"), 3_000, ToolResourceLimits(maxRecords = 100), failureBehavior = "Return NOT_CONFIGURED for OTC Forex or unsupported feeds.", supportedDataSources = listOf(BITFINEX, SYNTH)),
        ToolDescriptor("RunBacktest", "Run the canonical shared FOT execution engine backtest.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, stringField("strategyId", maxLength = 64), intField("maxBars", min = 30.0, max = 5000.0)), "Backtest report id, metrics, reproducibility hash.", listOf("shared execution kernel only", "point-in-time candles", "no future bars"), 30_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return typed FAILED/INSUFFICIENT_DATA.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("RunVectorBTResearch", "Run the isolated VectorBT research worker on a supported configuration.", ToolPermission.VECTORBT_RESEARCH, listOf(symbol, timeframe, stringField("strategyId", maxLength = 64)), "Run manifest, metrics, artifacts; parity status separate.", listOf("worker must be configured", "unsupported features return UNSUPPORTED", "never trusted for promotion without parity"), 60_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return NOT_CONFIGURED/UNSUPPORTED/FAILED.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("RunWalkForward", "Run the existing walk-forward optimizer.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, stringField("strategyId", maxLength = 64)), "Walk-forward verdict and isolation proof.", listOf("frozen validation, isolated test window"), 60_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return typed failure.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("RunReplay", "Run a bounded replay strategy session on the visible prefix.", ToolPermission.RESEARCH_EXECUTE, listOf(symbol, timeframe, intField("bars", min = 10.0, max = 2000.0)), "Replay session summary.", listOf("no future bars", "no real orders"), 30_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return typed failure.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("EvaluateHypothesis", "Run a frozen hypothesis experiment through the existing Hypothesis Engine.", ToolPermission.RESEARCH_EXECUTE, listOf(stringField("hypothesisId", required = true, maxLength = 96)), "Verdict, acceptance/rejection checks, reproducible ref.", listOf("hypothesis must exist and is frozen", "no criteria mutation after results"), 60_000, ToolResourceLimits(maxBars = 5_000), failureBehavior = "Return INCONCLUSIVE with failure evidence.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("InspectPaperPosition", "Read simulated paper positions and session state.", ToolPermission.PAPER_READ, listOf(stringField("symbol", maxLength = 24)), "Simulated position summary; never broker state.", listOf("simulated only"), 2_000, ToolResourceLimits(), failureBehavior = "Return no-session state.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("RequestPaperEntry", "Request a simulated paper entry subject to deterministic Risk Engine veto.", ToolPermission.PAPER_REQUEST, listOf(symbol, stringField("direction", required = true, allowed = listOf("LONG", "SHORT")), numField("entry", required = true, min = 0.0000001), numField("stopLoss", required = true, min = 0.0000001), numField("takeProfit", required = true, min = 0.0000001), numField("quantity", min = 0.0000001)), "Risk-vetted simulated paper request; no real order is sent.", listOf("Risk Engine evaluation required", "BLOCKED/UNKNOWN never passes", "paper trading must be enabled by user"), 5_000, ToolResourceLimits(), failureBehavior = "Deny on risk veto or missing risk input.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "SIMULATED_PAPER_REQUEST"),
        ToolDescriptor("RequestPaperExit", "Request a simulated paper exit subject to risk/paper-engine rules.", ToolPermission.PAPER_REQUEST, listOf(stringField("positionId", required = true, maxLength = 96), stringField("reason", maxLength = 200)), "Simulated exit request status.", listOf("simulated positions only"), 5_000, ToolResourceLimits(), failureBehavior = "Deny when position absent.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "SIMULATED_PAPER_REQUEST"),
        ToolDescriptor("RequestPaperCancellation", "Cancel a pending simulated paper entry.", ToolPermission.PAPER_REQUEST, listOf(stringField("orderId", required = true, maxLength = 96)), "Cancellation status.", listOf("pending simulated orders only"), 3_000, ToolResourceLimits(), failureBehavior = "Deny when order absent.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "SIMULATED_PAPER_REQUEST"),
        ToolDescriptor("InspectRiskPolicy", "Read the deterministic risk policy and latest evaluation.", ToolPermission.RISK_READ, emptyList(), "Policy version and thresholds; read-only.", listOf("read-only; AI cannot modify risk policy"), 2_000, ToolResourceLimits(), failureBehavior = "Return policy read error.", supportedDataSources = allSources),
        ToolDescriptor("CompareTemplates", "Compare chart templates using existing template evaluation evidence.", ToolPermission.TEMPLATE_READ, listOf(symbol, timeframe), "Template comparison rows; never overwrites user templates.", listOf("read-only comparison", "user templates preserved"), 15_000, ToolResourceLimits(maxBars = 2_000), failureBehavior = "Return no-evaluation state.", supportedDataSources = listOf(SYNTH, HIST)),
        ToolDescriptor("ProposeChartLayer", "Propose a visual chart layer as an isolated proposal.", ToolPermission.CHART_PROPOSE, listOf(stringField("layerType", required = true, allowed = listOf("EMA", "SMA", "VWAP", "LEVEL", "ZONE", "MARKER")), stringField("rationale", required = true, maxLength = 500)), "Isolated chart-layer proposal; not applied automatically.", listOf("proposal only; user must apply"), 2_000, ToolResourceLimits(), failureBehavior = "Reject invalid layer type.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "PROPOSAL_ONLY"),
        ToolDescriptor("ProposeTemplateDraft", "Propose an isolated AI template draft.", ToolPermission.TEMPLATE_PROPOSE, listOf(stringField("baseTemplateId", maxLength = 96), stringField("rationale", required = true, maxLength = 500)), "Isolated draft proposal; personal templates unchanged.", listOf("draft only; never overwrites user template"), 3_000, ToolResourceLimits(), failureBehavior = "Reject invalid base template.", supportedDataSources = listOf(SYNTH, HIST), sideEffect = "PROPOSAL_ONLY"),
        ToolDescriptor("InspectLearningHistory", "Read persisted learning records and experiment results.", ToolPermission.LEARNING_READ, listOf(stringField("section", maxLength = 64), intField("limit", min = 1.0, max = 200.0)), "Learning records with evidence refs.", listOf("read-only; counts from stored records only"), 3_000, ToolResourceLimits(maxRecords = 200), failureBehavior = "Return empty state.", supportedDataSources = listOf(SYNTH, HIST)),
    )
}
