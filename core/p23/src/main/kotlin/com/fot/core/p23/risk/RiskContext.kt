package com.fot.core.p23.risk

import com.fot.core.autonomous.ai.RiskCheck
import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskEvaluation
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

/** Validated, explicitly sourced contract specification for simulation risk sizing. */
@Serializable
data class InstrumentSpec(
    val symbol: String,
    val tickSize: Double?,
    val quantityStep: Double?,
    val minQuantity: Double?,
    val maxQuantity: Double?,
    val contractMultiplier: Double?,
    val assetClass: String?,
    val quoteCurrency: String?,
    val source: String?,
    val verifiedAtMs: Long?,
) {
    /** Returns missing evidence labels. Never fills in defaults. */
    fun missingEvidence(): List<String> = buildList {
        if (symbol.isBlank()) add("instrument.symbol")
        if (tickSize == null) add("instrument.tickSize")
        if (quantityStep == null) add("instrument.quantityStep")
        if (minQuantity == null) add("instrument.minQuantity")
        if (maxQuantity == null) add("instrument.maxQuantity")
        if (contractMultiplier == null) add("instrument.contractMultiplier")
        if (assetClass.isNullOrBlank()) add("instrument.assetClass")
        if (quoteCurrency.isNullOrBlank()) add("instrument.quoteCurrency")
        if (source.isNullOrBlank()) add("instrument.source")
        if (verifiedAtMs == null || verifiedAtMs <= 0L) add("instrument.verifiedAtMs")
    }

    /** Returns invalid specification reasons after missing evidence was already checked. */
    fun validationErrors(expectedSymbol: String): List<String> = buildList {
        if (!symbol.equals(expectedSymbol, ignoreCase = true)) add("Instrument spec symbol '$symbol' does not match '$expectedSymbol'.")
        if (tickSize != null && (!tickSize.isFinite() || tickSize <= 0.0)) add("Instrument tickSize must be finite and positive.")
        if (quantityStep != null && (!quantityStep.isFinite() || quantityStep <= 0.0)) add("Instrument quantityStep must be finite and positive.")
        if (minQuantity != null && (!minQuantity.isFinite() || minQuantity <= 0.0)) add("Instrument minQuantity must be finite and positive.")
        if (maxQuantity != null && (!maxQuantity.isFinite() || maxQuantity <= 0.0)) add("Instrument maxQuantity must be finite and positive.")
        if (minQuantity != null && maxQuantity != null && minQuantity > maxQuantity + 1e-12) add("Instrument minQuantity exceeds maxQuantity.")
        if (contractMultiplier != null && (!contractMultiplier.isFinite() || contractMultiplier <= 0.0)) add("Instrument contractMultiplier must be finite and positive.")
        if (contractMultiplier != null && abs(contractMultiplier - 1.0) > 1e-12) add("Risk Engine currently evaluates quote-currency notional only; contractMultiplier=$contractMultiplier needs an explicit conversion model.")
    }
}

/** Explicit simulation account state. Missing fields stay null and fail closed as UNKNOWN. */
@Serializable
data class SimulationAccount(
    val accountId: String?,
    val equity: Double?,
    val dailyPnlPct: Double?,
    /** Result since Monday, UTC. */
    val weeklyPnlPct: Double?,
    val currentDrawdownPct: Double?,
    val openExposure: Double?,
    val source: String?,
    val simulationOnly: Boolean = true,
    val asOfMs: Long?,
)

/**
 * Explicit cost model. The cost source and tick size must match the instrument specification.
 * Provenance wrapper around the canonical [ExecutionCosts] (V5 R01): it adds source and as-of
 * metadata but no cost arithmetic of its own.
 */
@Serializable
data class CostModel(
    val costs: ExecutionCosts,
    val tickSize: Double?,
    val source: String?,
    val asOfMs: Long?,
    val note: String = "",
) {
    /** The canonical cost model used for every simulated fill. */
    fun toExecutionCosts(): ExecutionCosts = costs
}

/**
 * Explicit timeframe-aware freshness policy shared by risk context producers and evaluators.
 * Market data and paper-account timestamps each get three timeframe bars of grace; a future
 * timestamp is accepted only inside the clock-skew tolerance and rejected beyond it.
 */
data class RiskFreshnessPolicy(
    val barGraceMultiplier: Long = 3L,
    val clockSkewToleranceMs: Long = 5_000L,
) {
    init {
        require(barGraceMultiplier > 0L) { "barGraceMultiplier must be positive." }
        require(clockSkewToleranceMs >= 0L) { "clockSkewToleranceMs must be non-negative." }
    }

    fun marketDataMaxAgeMs(timeframeMinutes: Int): Long {
        require(timeframeMinutes > 0) { "timeframeMinutes must be positive." }
        return timeframeMinutes.toLong() * 60_000L * barGraceMultiplier
    }

    fun paperAccountMaxAgeMs(timeframeMinutes: Int): Long = marketDataMaxAgeMs(timeframeMinutes)

    companion object {
        val DEFAULT = RiskFreshnessPolicy()
    }
}

/**
 * Complete risk context. Every critical field is nullable so absent information is represented as
 * missing and converted to UNKNOWN by [RiskContextEvaluator], not defaulted to a passing value.
 * [maxAccountAgeMs] is additive and defaults to null so older serialized contexts fail closed.
 */
@Serializable
data class RiskContext(
    val symbol: String = "",
    val account: SimulationAccount? = null,
    val instrument: InstrumentSpec? = null,
    val costModel: CostModel? = null,
    val feedStatus: String? = null,
    val dataSource: String? = null,
    val dataFresh: Boolean? = null,
    val lastDataAtMs: Long? = null,
    val evaluatedAtMs: Long? = null,
    val maxDataAgeMs: Long? = null,
    val maxAccountAgeMs: Long? = null,
    val simulationOnly: Boolean = true,
    val assumptions: List<String> = emptyList(),
)

@Serializable
data class RiskPolicyConfig(
    val maxRiskPerTradePct: Double = 1.0,
    val maxDailyLossPct: Double = 2.0,
    val maxWeeklyLossPct: Double = RiskEngine.DEFAULT_MAX_WEEKLY_LOSS_PCT,
    val maxDrawdownPct: Double = 10.0,
    val maxExposurePct: Double = 100.0,
    val minRiskReward: Double = 1.5,
)

data class RiskRequest(
    val symbol: String,
    val direction: Direction,
    val entry: Double? = null,
    val stopLoss: Double? = null,
    val takeProfit: Double? = null,
    val requestedQuantity: Double? = null,
)

data class RiskContextEvaluation(
    val risk: RiskEvaluation,
    val contextComplete: Boolean,
    val missingEvidence: List<String>,
    val blockers: List<String>,
    val assumptions: List<String>,
    val contextSource: String,
    val contextUsed: Boolean,
)

/**
 * Converts a nullable [RiskContext] into a deterministic [RiskInput] and delegates the final
 * verdict to the canonical [RiskEngine]. No equity, freshness, spread or slippage value is ever
 * supplied by this evaluator; it only transforms explicit context fields.
 */
object RiskContextEvaluator {
    const val SOURCE_SIMULATION_MODEL = "SIMULATION_MODEL"

    fun evaluate(
        context: RiskContext?,
        request: RiskRequest,
        policy: RiskPolicyConfig = RiskPolicyConfig(),
    ): RiskContextEvaluation {
        val missing = ArrayList<String>()
        val blockers = ArrayList<String>()
        if (context == null) {
            missing.add("riskContext")
        } else {
            if (context.symbol.isBlank()) missing.add("context.symbol")
            else if (!context.symbol.equals(request.symbol, ignoreCase = true)) blockers.add("Risk context symbol '${context.symbol}' does not match request '${request.symbol}'.")
            if (!context.simulationOnly) blockers.add("Execution is research/paper only; non-simulation risk context rejected.")
            val account = context.account
            if (account == null) {
                missing.add("account")
            } else {
                if (!account.simulationOnly) blockers.add("Execution is research/paper only; non-simulation account rejected.")
                if (account.accountId.isNullOrBlank()) missing.add("account.accountId")
                if (account.equity == null) missing.add("account.equity")
                else if (!account.equity.isFinite() || account.equity <= 0.0) missing.add("account.equity")
                if (account.dailyPnlPct == null || !account.dailyPnlPct.isFinite()) missing.add("account.dailyPnlPct")
                if (account.weeklyPnlPct == null || !account.weeklyPnlPct.isFinite()) missing.add("account.weeklyPnlPct")
                if (account.currentDrawdownPct == null || !account.currentDrawdownPct.isFinite() || account.currentDrawdownPct < 0.0) missing.add("account.currentDrawdownPct")
                if (account.openExposure == null || !account.openExposure.isFinite() || account.openExposure < 0.0) missing.add("account.openExposure")
                if (account.source.isNullOrBlank()) missing.add("account.source")
                if (account.asOfMs == null || account.asOfMs <= 0L) {
                    missing.add("account.asOfMs")
                } else {
                    val evaluatedAt = context.evaluatedAtMs
                    if (evaluatedAt != null && evaluatedAt > 0L) {
                        val skew = RiskFreshnessPolicy.DEFAULT.clockSkewToleranceMs
                        if (account.asOfMs - evaluatedAt > skew) {
                            missing.add("account.freshness.futureTimestamp")
                        } else if (account.asOfMs < evaluatedAt) {
                            val accountMaxAge = context.maxAccountAgeMs
                            if (accountMaxAge != null && accountMaxAge > 0L && evaluatedAt - account.asOfMs > accountMaxAge) {
                                missing.add("account.freshness.stale")
                            }
                        }
                    }
                }
            }
            val spec = context.instrument
            val specMissing = spec?.missingEvidence().orEmpty()
            if (spec == null) {
                missing.add("instrument")
            } else {
                missing.addAll(specMissing)
                if (specMissing.isEmpty()) blockers.addAll(spec.validationErrors(request.symbol))
            }
            val costModel = context.costModel
            if (costModel == null) {
                missing.add("costModel")
            } else {
                if (costModel.source.isNullOrBlank()) missing.add("costModel.source")
                if (costModel.asOfMs == null || costModel.asOfMs <= 0L) missing.add("costModel.asOfMs")
                if (costModel.tickSize == null || !costModel.tickSize.isFinite() || costModel.tickSize <= 0.0) {
                    missing.add("costModel.tickSize")
                } else if (spec?.tickSize != null && spec.isFinitePositive()) {
                    if (abs(costModel.tickSize - spec.tickSize) > 1e-12) {
                        blockers.add("Cost model tickSize ${costModel.tickSize} does not match instrument tickSize ${spec.tickSize}.")
                    }
                }
                val costs = costModel.costs
                if (spec?.tickSize != null && spec.isFinitePositive() && abs(costs.tickSize - spec.tickSize) > 1e-12) {
                    blockers.add("ExecutionCosts.tickSize ${costs.tickSize} does not match instrument tickSize ${spec.tickSize}.")
                }
                val numeric = listOf(
                    "spreadTicks" to costs.spreadTicks,
                    "tickSize" to costs.tickSize,
                    "commissionPerUnit" to costs.commissionPerUnit,
                    "commissionPerTrade" to costs.commissionPerTrade,
                    "commissionPct" to costs.commissionPct,
                    "slippagePct" to costs.slippagePct,
                    "swapPerBar" to costs.swapPerBar,
                )
                numeric.filter { (_, v) -> !v.isFinite() || v < 0.0 }.forEach { (name, _) -> missing.add("costModel.$name") }
            }
            if (context.feedStatus.isNullOrBlank()) missing.add("feedStatus")
            if (context.dataSource.isNullOrBlank()) missing.add("dataSource")
            if (context.dataFresh == null) missing.add("dataFresh")
            if (context.dataFresh == false) missing.add("dataFresh.false")
            if (context.simulationOnly && !context.assumptions.any { it.contains("SIMULATION_MODEL") || it.contains("simulation", ignoreCase = true) }) {
                // Assumption text is descriptive only; it does not replace explicit context fields.
            }
            if (context.lastDataAtMs == null || context.lastDataAtMs <= 0L) missing.add("lastDataAtMs")
            if (context.evaluatedAtMs == null || context.evaluatedAtMs <= 0L) missing.add("evaluatedAtMs")
            if (context.maxDataAgeMs == null || context.maxDataAgeMs <= 0L) missing.add("maxDataAgeMs")
            if (context.maxAccountAgeMs == null || context.maxAccountAgeMs <= 0L) missing.add("maxAccountAgeMs")
            if (context.lastDataAtMs != null && context.evaluatedAtMs != null && context.lastDataAtMs > 0L && context.evaluatedAtMs > 0L) {
                val skew = RiskFreshnessPolicy.DEFAULT.clockSkewToleranceMs
                val delta = context.evaluatedAtMs - context.lastDataAtMs
                if (delta < -skew) {
                    missing.add("freshnessWindow.invalidOrder")
                }
                val maxAge = context.maxDataAgeMs
                if (delta > 0L && maxAge != null && maxAge > 0L && delta > maxAge) {
                    missing.add("freshnessWindow.stale")
                }
            }
        }

        // Request-level contract validation (tick alignment and quantity step) when a spec is present.
        val spec = context?.instrument
        if (spec != null && spec.missingEvidence().isEmpty()) {
            val tick = spec.tickSize
            if (tick != null && tick > 0.0) {
                listOf("entry" to request.entry, "stopLoss" to request.stopLoss, "takeProfit" to request.takeProfit).forEach { (name, price) ->
                    if (price != null && price.isFinite() && price > 0.0 && !isAligned(price, tick)) {
                        blockers.add("$name=$price is not aligned to instrument tickSize=$tick.")
                    }
                }
            }
            val qty = request.requestedQuantity
            if (qty != null) {
                val step = spec.quantityStep
                val min = spec.minQuantity
                val max = spec.maxQuantity
                if (!qty.isFinite() || qty <= 0.0) {
                    blockers.add("requestedQuantity must be finite and positive.")
                } else {
                    if (step != null && step > 0.0 && !isAligned(qty, step)) blockers.add("requestedQuantity=$qty is not aligned to quantityStep=$step.")
                    if (min != null && qty + 1e-12 < min) blockers.add("requestedQuantity=$qty is below minQuantity=$min.")
                    if (max != null && qty - 1e-12 > max) blockers.add("requestedQuantity=$qty exceeds maxQuantity=$max.")
                }
            }
        }

        val resolvedFresh: Boolean = run {
            val declared = context?.dataFresh ?: false
            val skew = RiskFreshnessPolicy.DEFAULT.clockSkewToleranceMs
            val window = context?.lastDataAtMs != null && context?.evaluatedAtMs != null && context?.maxDataAgeMs != null &&
                context.lastDataAtMs > 0L && context.evaluatedAtMs > 0L && context.maxDataAgeMs > 0L &&
                context.evaluatedAtMs - context.lastDataAtMs >= -skew &&
                (context.evaluatedAtMs <= context.lastDataAtMs || context.evaluatedAtMs - context.lastDataAtMs <= context.maxDataAgeMs)
            declared && window
        }

        val account = context?.account
        val costModel = context?.costModel
        val costs = costModel?.costs
        val equity = account?.equity
        val entry = request.entry
        val stop = request.stopLoss
        val riskPct = policy.maxRiskPerTradePct
        val plannedQty = if (equity != null && entry != null && stop != null &&
            equity.isFinite() && equity > 0.0 && entry.isFinite() && entry > 0.0 && stop.isFinite() && stop > 0.0 &&
            riskPct.isFinite() && riskPct > 0.0 && riskPct <= 100.0 &&
            policy.maxExposurePct.isFinite() && policy.maxExposurePct > 0.0 &&
            (account.openExposure ?: Double.NaN).let { it.isFinite() && it >= 0.0 }
        ) {
            request.requestedQuantity ?: RiskEngine.plannedNewEntryQuantity(
                entry = entry,
                stopLoss = stop,
                accountEquity = equity,
                maxRiskPerTradePct = riskPct,
                maxExposurePct = policy.maxExposurePct,
                openExposure = account.openExposure ?: 0.0,
            )
        } else null

        val costEstimatesValid = resolvedFresh && missing.isEmpty() && blockers.isEmpty() && costs != null && plannedQty != null && entry != null
        val spreadCost: Double
        val slippageCost: Double
        val commissionCost: Double
        val swapCost: Double
        if (costEstimatesValid) {
            // Round-trip cost estimate: half-spread paid on entry and exit, slippage on both fills,
            // commission per trade and per unit on both fills, and one bar of explicit swap/funding.
            spreadCost = costs!!.halfSpread * plannedQty!! * 2.0
            slippageCost = entry!! * (costs.slippagePct / 100.0) * plannedQty!! * 2.0
            commissionCost = costs.commission(plannedQty!!, entry) * 2.0
            swapCost = costs.swapPerBar * plannedQty!!
        } else {
            spreadCost = Double.NaN
            slippageCost = Double.NaN
            commissionCost = Double.NaN
            swapCost = Double.NaN
        }

        val input = RiskInput(
            symbol = request.symbol,
            direction = request.direction,
            entry = entry,
            stopLoss = stop,
            takeProfit = request.takeProfit,
            accountEquity = equity,
            requestedQuantity = request.requestedQuantity,
            openExposure = account?.openExposure ?: Double.NaN,
            dailyPnlPct = account?.dailyPnlPct ?: Double.NaN,
            weeklyPnlPct = account?.weeklyPnlPct ?: Double.NaN,
            currentDrawdownPct = account?.currentDrawdownPct ?: Double.NaN,
            maxRiskPerTradePct = policy.maxRiskPerTradePct,
            maxDailyLossPct = policy.maxDailyLossPct,
            maxWeeklyLossPct = policy.maxWeeklyLossPct,
            maxDrawdownPct = policy.maxDrawdownPct,
            maxExposurePct = policy.maxExposurePct,
            minRiskReward = policy.minRiskReward,
            spreadCostEstimate = spreadCost,
            swapCostEstimate = swapCost,
            commissionCostEstimate = commissionCost,
            slippageCostEstimate = slippageCost,
            feedStatus = context?.feedStatus?.takeIf { it.isNotBlank() } ?: "UNKNOWN",
            dataFresh = resolvedFresh,
        )
        var evaluation = RiskEngine.evaluate(input)
        val checks = ArrayList(evaluation.checks)
        if (blockers.isNotEmpty()) {
            checks.add(RiskCheck("RISK_CONTEXT_CONTRACT", RiskState.BLOCKED, blockers.joinToString(" ")))
        }
        if (missing.isNotEmpty()) {
            checks.add(RiskCheck("RISK_CONTEXT_EVIDENCE", RiskState.UNKNOWN, "Missing/unknown evidence: ${missing.distinct().joinToString(", ")}."))
        }
        val state = when {
            checks.any { it.status == RiskState.BLOCKED } -> RiskState.BLOCKED
            checks.any { it.status == RiskState.UNKNOWN } -> RiskState.UNKNOWN
            checks.any { it.status == RiskState.WARNING } -> RiskState.WARNING
            else -> RiskState.PASS
        }
        val reasons = checks.filter { it.status == RiskState.BLOCKED || it.status == RiskState.UNKNOWN }.map { "${it.name}: ${it.detail}" }
        val warnings = checks.filter { it.status == RiskState.WARNING }.map { "${it.name}: ${it.detail}" }
        evaluation = evaluation.copy(state = state, checks = checks, reasons = reasons, warnings = warnings)
        val assumptions = buildList {
            addAll(context?.assumptions.orEmpty())
            add("RiskEngine policy=${RiskEngine.POLICY_VERSION} thresholds are deterministic; AI cannot modify or bypass them.")
            if (context != null) add("account.source=${account?.source ?: "missing"}; costModel.source=${costModel?.source ?: "missing"}; dataSource=${context.dataSource ?: "missing"}")
        }
        return RiskContextEvaluation(
            risk = evaluation,
            contextComplete = missing.isEmpty() && blockers.isEmpty(),
            missingEvidence = missing.distinct(),
            blockers = blockers.distinct(),
            assumptions = assumptions,
            contextSource = listOfNotNull(context?.dataSource, account?.source, context?.instrument?.source, costModel?.source).takeIf { it.isNotEmpty() }?.joinToString(" | ") ?: "MISSING",
            contextUsed = missing.isEmpty() && blockers.isEmpty(),
        )
    }

    private fun InstrumentSpec.isFinitePositive(): Boolean = tickSize?.let { it.isFinite() && it > 0.0 } == true

    fun isAligned(value: Double, step: Double): Boolean {
        if (!value.isFinite() || !step.isFinite() || step <= 0.0) return false
        val units = value / step
        return abs(units - Math.rint(units)) <= 1e-4
    }

    /** [quantity] rounded down to an amount that [spec] accepts, so an order is never larger than the risk allows. */
    fun orderQuantity(quantity: Double?, spec: InstrumentSpec?): Double? {
        val step = spec?.quantityStep?.takeIf { it.isFinite() && it > 0.0 }
        if (quantity == null || !quantity.isFinite() || step == null) return quantity
        val size = BigDecimal.valueOf(step)
        val whole = BigDecimal.valueOf(quantity).divideToIntegralValue(size).multiply(size).toDouble()
        return if (whole > 0.0) whole else quantity
    }

    fun alignToStep(value: Double, step: Double): Double {
        if (!value.isFinite() || !step.isFinite() || step <= 0.0) return value
        return BigDecimal.valueOf(value)
            .divide(BigDecimal.valueOf(step), 12, RoundingMode.HALF_UP)
            .setScale(0, RoundingMode.HALF_UP)
            .multiply(BigDecimal.valueOf(step))
            .toDouble()
    }
}

/**
 * Explicit canonical paper-simulation risk context. Values are labels as SIMULATION_MODEL:
 * they are assumptions for the built-in paper/research simulation, never real account or venue
 * data and never eligible for live-money execution. Missing series or unknown symbol still fail
 * closed through the evaluator.
 */
/** What is known about the contract of one market, and what a simulated trade in it is assumed to cost. */
class MarketContract(val spec: InstrumentSpec, val costs: ExecutionCosts, private val costSource: String, private val costNote: String) {
    internal fun costModel(nowMs: Long) = CostModel(costs = costs, tickSize = costs.tickSize, source = costSource, asOfMs = nowMs.takeIf { it > 0L }, note = costNote)
}

object SimulationRiskContextModel {
    private const val SOURCE = "SIMULATION_MODEL"

    /** Reference simulation contract specs aligned with FOT synthetic fixture instruments. */
    val referenceSpecs: Map<String, InstrumentSpec> = listOf(
        InstrumentSpec("EURUSD", 0.00001, 0.0001, 0.0001, 100_000_000.0, 1.0, "FX", "USD", "$SOURCE:reference-contract-spec", 1_797_292_800_000L),
        InstrumentSpec("XAUUSD", 0.01, 0.01, 0.01, 1_000_000.0, 1.0, "METAL", "USD", "$SOURCE:reference-contract-spec", 1_797_292_800_000L),
        InstrumentSpec("NAS100", 0.1, 0.1, 0.1, 1_000_000.0, 1.0, "INDEX", "USD", "$SOURCE:reference-contract-spec", 1_797_292_800_000L),
        InstrumentSpec("BTCUSD", 0.5, 0.0001, 0.0001, 1_000_000.0, 1.0, "CRYPTO", "USD", "$SOURCE:reference-contract-spec", 1_797_292_800_000L),
    ).associateBy { it.symbol }

    fun specFor(symbol: String): InstrumentSpec? = referenceSpecs[symbol.uppercase()]

    /** The reference contract of a demo instrument with its assumed costs, or null. */
    fun contractFor(symbol: String): MarketContract? = specFor(symbol)?.let { spec ->
        MarketContract(
            spec,
            ExecutionCosts(spreadTicks = 1.0, tickSize = spec.tickSize!!, commissionPerUnit = 0.0, commissionPerTrade = 0.0, slippagePct = 0.01, swapPerBar = 0.0, latencyBars = 0),
            "$SOURCE:explicit-cost-assumption", "Synthetic paper simulation costs only. Not observed spread, slippage or venue commission.",
        )
    }

    fun contextFor(symbol: String, series: MarketSeries?, nowMs: Long, contract: MarketContract? = contractFor(symbol)): RiskContext {
        val normalized = symbol.uppercase()
        val spec = contract?.spec
        val policy = RiskFreshnessPolicy.DEFAULT
        val timeframeMinutes = series?.timeframe?.minutes ?: Timeframe.M1.minutes
        val maxAge = policy.marketDataMaxAgeMs(timeframeMinutes)
        val maxAccountAge = policy.paperAccountMaxAgeMs(timeframeMinutes)
        val closedAtMs = series?.candles?.lastOrNull()?.let { it.openTimeEpochMs + series.timeframe.minutes * 60_000L }
        val futureBeyondTolerance = closedAtMs != null && closedAtMs - nowMs > policy.clockSkewToleranceMs
        val withinWindow = closedAtMs != null && (nowMs <= closedAtMs || nowMs - closedAtMs <= maxAge)
        val windowFresh = nowMs > 0L && closedAtMs != null && closedAtMs > 0L && !futureBeyondTolerance && withinWindow
        val feedStatus = when {
            series == null -> null
            series.isSynthetic -> "SYNTHETIC"
            else -> "HISTORICAL"
        }
        val account = SimulationAccount(
            accountId = "paper-simulation-default",
            equity = 100_000.0,
            dailyPnlPct = 0.0,
            weeklyPnlPct = 0.0,
            currentDrawdownPct = 0.0,
            openExposure = 0.0,
            source = "$SOURCE:paper-default-account",
            simulationOnly = true,
            asOfMs = nowMs.takeIf { it > 0L },
        )
        return RiskContext(
            symbol = normalized,
            account = account,
            instrument = spec,
            costModel = contract?.costModel(nowMs),
            feedStatus = feedStatus,
            dataSource = series?.let { "$SOURCE:${it.feedId}" },
            dataFresh = series != null && windowFresh,
            lastDataAtMs = closedAtMs,
            evaluatedAtMs = nowMs.takeIf { it > 0L },
            maxDataAgeMs = maxAge,
            maxAccountAgeMs = maxAccountAge,
            simulationOnly = true,
            assumptions = listOf(
                "SIMULATION_MODEL: explicit paper account equity, flat PnL/drawdown, reference contract spec and cost assumption are simulation inputs.",
                "Synthetic/historical OHLCV series; not venue execution data.",
                "Freshness policy: marketDataMaxAgeMs=$maxAge (3 bars × ${timeframeMinutes}m timeframe); paperAccountMaxAgeMs=$maxAccountAge; clockSkewToleranceMs=${policy.clockSkewToleranceMs}; last closed bar=$closedAtMs.",
            ),
        )
    }
}
