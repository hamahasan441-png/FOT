package com.fot.core.autonomous.ai

import com.fot.core.model.Direction
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs

@Serializable
enum class RiskState { PASS, WARNING, BLOCKED, UNKNOWN }

@Serializable
data class RiskInput(
    val symbol: String = "",
    val direction: Direction = Direction.NEUTRAL,
    val entry: Double? = null,
    val stopLoss: Double? = null,
    val takeProfit: Double? = null,
    val accountEquity: Double? = null,
    val requestedQuantity: Double? = null,
    val openExposure: Double = 0.0,
    val dailyPnlPct: Double = 0.0,
    /** Result since Monday, UTC. Null when the caller has no week to look at; then the weekly limit is not checked. */
    val weeklyPnlPct: Double? = null,
    val currentDrawdownPct: Double = 0.0,
    val maxRiskPerTradePct: Double = 1.0,
    val maxDailyLossPct: Double = 2.0,
    val maxWeeklyLossPct: Double = RiskEngine.DEFAULT_MAX_WEEKLY_LOSS_PCT,
    val maxDrawdownPct: Double = 10.0,
    val maxExposurePct: Double = 100.0,
    val minRiskReward: Double = 1.5,
    val spreadCostEstimate: Double = 0.0,
    val swapCostEstimate: Double = 0.0,
    val commissionCostEstimate: Double = 0.0,
    val slippageCostEstimate: Double = 0.0,
    val feedStatus: String = "SYNTHETIC",
    val dataFresh: Boolean = true,
    /** Why the owner allows no entry now. Left out of saved text while there is no reason, so older hashes stay the same. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val entriesStopped: String? = null,
)

@Serializable
data class RiskCheck(
    val name: String,
    val status: RiskState,
    val detail: String,
)

@Serializable
data class RiskEvaluation(
    val state: RiskState,
    val checks: List<RiskCheck>,
    val reasons: List<String>,
    val warnings: List<String>,
    val riskRewardRatio: Double? = null,
    val riskAmount: Double? = null,
    val riskPerUnit: Double? = null,
    val recommendedQuantity: Double? = null,
    val notionalExposure: Double? = null,
    val exposurePct: Double? = null,
    val policyVersion: String = RiskEngine.POLICY_VERSION,
    val deterministic: Boolean = true,
) {
    /** PASS only when the state is exactly PASS. UNKNOWN is never PASS and never allowed to open a position. */
    val isPass: Boolean get() = state == RiskState.PASS
    /** Only an exact PASS is approved by default. WARNING requires an explicit paper policy opt-in. */
    val approvedForSimulatedPaper: Boolean get() = state == RiskState.PASS
    val unknownTreatedAsPass: Boolean get() = state == RiskState.UNKNOWN && isPass
}

/**
 * Deterministic risk engine shared by paper trading, promotion gates and risk review evidence.
 * State precedence: BLOCKED > UNKNOWN > WARNING > PASS. UNKNOWN never becomes PASS and blocks
 * simulated new positions. Every rule and threshold is explicit in [RiskEvaluation.checks].
 */
object RiskEngine {
    const val POLICY_VERSION = "fot-risk-engine-2.3.0"
    /** Two and a half days at the daily limit. */
    const val DEFAULT_MAX_WEEKLY_LOSS_PCT = 5.0
    private val acceptedFeeds = setOf("SYNTHETIC", "HISTORICAL", "LIVE", "SYNTHETIC_DEMO")
    private const val EXPOSURE_WARNING_FRACTION = 0.8

    /**
     * Recommended new-entry quantity when no explicit quantity is requested. The quantity is
     * capped by the risk-per-trade budget and, when that budget would breach [maxExposurePct],
     * shrunk to fit below 80% of the exposure limit so the entry remains PASS and leaves
     * headroom for mark-to-market movement. Explicit requested quantities are never resized.
     */
    fun plannedNewEntryQuantity(
        entry: Double,
        stopLoss: Double,
        accountEquity: Double,
        maxRiskPerTradePct: Double,
        maxExposurePct: Double,
        openExposure: Double = 0.0,
    ): Double? {
        if (!entry.isFinite() || entry <= 0.0 || !stopLoss.isFinite() || stopLoss <= 0.0 || !accountEquity.isFinite() || accountEquity <= 0.0) return null
        if (!maxRiskPerTradePct.isFinite() || maxRiskPerTradePct <= 0.0 || maxRiskPerTradePct > 100.0) return null
        if (!maxExposurePct.isFinite() || maxExposurePct <= 0.0 || !openExposure.isFinite() || openExposure < 0.0) return null
        val riskPerUnit = abs(entry - stopLoss)
        if (!riskPerUnit.isFinite() || riskPerUnit <= 0.0) return null
        val budgetQty = accountEquity * maxRiskPerTradePct / 100.0 / riskPerUnit
        val limitNotional = accountEquity * maxExposurePct / 100.0
        val tolerance = 1e-9 * maxOf(1.0, limitNotional)
        if (openExposure + budgetQty * entry <= limitNotional + tolerance) return budgetQty
        val capNotional = limitNotional * EXPOSURE_WARNING_FRACTION * (1.0 - 1e-9) - openExposure
        if (capNotional <= 0.0) return 0.0
        return minOf(budgetQty, capNotional / entry)
    }

    fun evaluate(input: RiskInput): RiskEvaluation {
        val checks = ArrayList<RiskCheck>()
        fun check(name: String, status: RiskState, detail: String) = checks.add(RiskCheck(name, status, detail))

        // --- Unknown / incomplete critical data ---
        if (input.symbol.isBlank()) check("SYMBOL", RiskState.UNKNOWN, "Symbol is missing.")
        input.entriesStopped?.let { check("ENTRIES_STOPPED", RiskState.BLOCKED, it) }
        if (input.direction == Direction.NEUTRAL) check("DIRECTION", RiskState.UNKNOWN, "Direction is NEUTRAL/unknown.")
        val entry = input.entry
        val stop = input.stopLoss
        val target = input.takeProfit
        val equity = input.accountEquity
        if (entry == null || !entry.isFinite() || entry <= 0.0) check("ENTRY", RiskState.UNKNOWN, "Entry price is missing/non-positive/non-finite.")
        if (stop == null || !stop.isFinite() || stop <= 0.0) check("STOP_LOSS", RiskState.UNKNOWN, "Stop loss is missing/non-positive/non-finite.")
        if (target == null || !target.isFinite() || target <= 0.0) check("TAKE_PROFIT", RiskState.UNKNOWN, "Take profit is missing/non-positive/non-finite.")
        if (equity == null || !equity.isFinite() || equity <= 0.0) check("ACCOUNT_EQUITY", RiskState.UNKNOWN, "Account equity is missing/non-positive/non-finite.")
        val riskPct = input.maxRiskPerTradePct
        if (!riskPct.isFinite() || riskPct <= 0.0 || riskPct > 100.0) check("RISK_POLICY", RiskState.UNKNOWN, "maxRiskPerTradePct must be in (0,100].")
        val exposurePolicyValid = input.maxExposurePct.isFinite() && input.maxExposurePct > 0.0
        if (!exposurePolicyValid) check("EXPOSURE_POLICY", RiskState.UNKNOWN, "maxExposurePct must be finite and > 0.")
        val minRrValid = input.minRiskReward.isFinite() && input.minRiskReward > 0.0
        if (!minRrValid) check("RISK_REWARD_POLICY", RiskState.UNKNOWN, "minRiskReward must be finite and > 0.")
        val costInputs = listOf(
            "spreadCostEstimate" to input.spreadCostEstimate,
            "swapCostEstimate" to input.swapCostEstimate,
            "commissionCostEstimate" to input.commissionCostEstimate,
            "slippageCostEstimate" to input.slippageCostEstimate,
        )
        val costInputsValid = costInputs.all { (_, v) -> v.isFinite() && v >= 0.0 }
        if (!costInputsValid) {
            val bad = costInputs.filter { (_, v) -> !v.isFinite() || v < 0.0 }.joinToString { it.first }
            check("COST_ESTIMATE", RiskState.UNKNOWN, "Cost estimates must be finite and >= 0: $bad.")
        }
        val feed = input.feedStatus.uppercase()
        if (feed !in acceptedFeeds) {
            check("FEED_STATUS", RiskState.UNKNOWN, "Feed status '$feed' is not usable for risk evaluation; state is unknown.")
        } else if (!input.dataFresh) {
            check("DATA_FRESHNESS", RiskState.UNKNOWN, "Data is flagged not fresh; risk cannot pass on stale/unknown data.")
        } else if (feed == "SYNTHETIC" || feed == "SYNTHETIC_DEMO") {
            check("FEED_STATUS", RiskState.PASS, "Synthetic research feed; simulated paper trading only, not live execution.")
        } else {
            check("FEED_STATUS", RiskState.PASS, "Feed status $feed accepted with fresh data flag.")
        }
        if (input.openExposure < 0.0 || !input.openExposure.isFinite()) check("OPEN_EXPOSURE", RiskState.UNKNOWN, "Open exposure must be finite and >= 0.")
        if (!input.dailyPnlPct.isFinite() || !input.currentDrawdownPct.isFinite() || input.currentDrawdownPct < 0.0) {
            check("LOSS_METRICS", RiskState.UNKNOWN, "Daily PnL / drawdown inputs must be finite and drawdown must be >= 0.")
        }

        val hasCore = entry != null && stop != null && target != null && equity != null &&
            entry.isFinite() && stop.isFinite() && target.isFinite() && equity.isFinite() && entry > 0.0 && stop > 0.0 && target > 0.0 && equity > 0.0 &&
            input.direction != Direction.NEUTRAL && riskPct.isFinite() && riskPct > 0.0

        // --- Contract / bracket validity ---
        val riskPerUnit = if (entry != null && stop != null && entry > 0.0 && stop > 0.0) abs(entry - stop) else null
        val rr = if (entry != null && stop != null && target != null && riskPerUnit != null && riskPerUnit > 0.0) abs(target - entry) / riskPerUnit else null
        if (hasCore) {
            val e = entry!!
            val s = stop!!
            val t = target!!
            val bracketOk = when (input.direction) {
                Direction.LONG -> s < e && t > e
                Direction.SHORT -> s > e && t < e
                else -> false
            }
            if (!bracketOk) {
                check("BRACKET", RiskState.BLOCKED, "Invalid bracket for ${input.direction.name}: entry=$e stop=$s target=$t.")
            } else if (minRrValid && rr != null && rr + 1e-9 < input.minRiskReward) {
                check("MIN_RISK_REWARD", RiskState.BLOCKED, "Risk/reward ${"%.3f".format(Locale.ROOT, rr)} is below minimum ${input.minRiskReward}.")
            } else if (minRrValid && rr != null) {
                check("RISK_REWARD", RiskState.PASS, "Risk/reward ${"%.3f".format(Locale.ROOT, rr)} meets minimum ${input.minRiskReward}.")
            }
        }

        // --- Sizing, risk per trade, exposure ---
        var riskAmount: Double? = null
        var recommendedQty: Double? = null
        var notional: Double? = null
        var exposurePctValue: Double? = null
        if (hasCore && riskPerUnit != null && riskPerUnit > 0.0 && riskPct > 0.0 && riskPct <= 100.0) {
            val e = entry!!
            val eq = equity!!
            val budget = eq * riskPct / 100.0
            val rawRec = budget / riskPerUnit
            val rec = if (input.requestedQuantity == null) {
                plannedNewEntryQuantity(e, stop!!, eq, riskPct, input.maxExposurePct, input.openExposure) ?: rawRec
            } else rawRec
            recommendedQty = rec
            val qty = input.requestedQuantity ?: rec
            if (!qty.isFinite() || qty <= 0.0) {
                check("POSITION_SIZE", RiskState.BLOCKED, "Quantity must be finite and > 0 (provided=${input.requestedQuantity}).")
            } else {
                riskAmount = qty * riskPerUnit
                val sizeRisk = riskAmount!!
                if (input.requestedQuantity != null && sizeRisk > budget * (1.0 + 1e-9)) {
                    check("MAX_RISK_PER_TRADE", RiskState.BLOCKED, "Requested size risks ${"%.2f".format(Locale.ROOT, sizeRisk)} > budget ${"%.2f".format(Locale.ROOT, budget)} ($riskPct% of equity).")
                } else {
                    check("MAX_RISK_PER_TRADE", RiskState.PASS, "Risk at stop ${"%.2f".format(Locale.ROOT, sizeRisk)} <= budget ${"%.2f".format(Locale.ROOT, budget)} ($riskPct% of equity).")
                }
                notional = qty * e
                val exposure = input.openExposure + notional!!
                val expPct = exposure / eq * 100.0
                exposurePctValue = expPct
                if (exposurePolicyValid) {
                    val warningLimit = input.maxExposurePct * EXPOSURE_WARNING_FRACTION
                    when {
                        expPct > input.maxExposurePct + 1e-9 * maxOf(1.0, input.maxExposurePct) -> check("MAX_EXPOSURE", RiskState.BLOCKED, "Exposure ${"%.1f".format(Locale.ROOT, expPct)}% of equity exceeds limit ${input.maxExposurePct}%.")
                        expPct > warningLimit + 1e-9 * maxOf(1.0, warningLimit) -> check("MAX_EXPOSURE", RiskState.WARNING, "Exposure ${"%.1f".format(Locale.ROOT, expPct)}% is above 80% of limit ${input.maxExposurePct}%.")
                        else -> check("MAX_EXPOSURE", RiskState.PASS, "Exposure ${"%.1f".format(Locale.ROOT, expPct)}% of equity is within limit ${input.maxExposurePct}%.")
                    }
                }
                // Cost realism relative to expected reward and risk.
                val expectedReward = target?.let { abs(it - e) * qty } ?: 0.0
                val costs = input.spreadCostEstimate + input.swapCostEstimate + input.commissionCostEstimate + input.slippageCostEstimate
                if (costInputsValid) {
                    if (costs > 0.0) {
                        when {
                            expectedReward > 0.0 && costs >= expectedReward -> check("COST_RATIO", RiskState.BLOCKED, "Estimated costs ${"%.2f".format(Locale.ROOT, costs)} >= expected reward ${"%.2f".format(Locale.ROOT, expectedReward)}.")
                            expectedReward > 0.0 && costs >= 0.25 * expectedReward -> check("COST_RATIO", RiskState.WARNING, "Estimated costs are ${"%.1f".format(Locale.ROOT, costs / expectedReward * 100.0)}% of expected reward.")
                            else -> check("COST_RATIO", RiskState.PASS, "Estimated costs are small versus expected reward.")
                        }
                    } else {
                        check("COST_RATIO", RiskState.PASS, "No cost estimate supplied; simulation costs are applied by the paper engine.")
                    }
                }
            }
        }

        // --- Daily loss, weekly loss and drawdown limits ---
        val dailyLoss = input.maxDailyLossPct
        if (!dailyLoss.isFinite() || dailyLoss <= 0.0 || dailyLoss > 100.0) {
            check("DAILY_LOSS_POLICY", RiskState.UNKNOWN, "maxDailyLossPct must be finite and in (0,100].")
        } else if (input.dailyPnlPct <= -dailyLoss) {
            check("MAX_DAILY_LOSS", RiskState.BLOCKED, "Daily PnL ${"%.2f".format(Locale.ROOT, input.dailyPnlPct)}% reached/exceeded limit -$dailyLoss%.")
        } else if (input.dailyPnlPct <= -0.8 * dailyLoss) {
            check("MAX_DAILY_LOSS", RiskState.WARNING, "Daily PnL ${"%.2f".format(Locale.ROOT, input.dailyPnlPct)}% is near limit -$dailyLoss%.")
        } else {
            check("MAX_DAILY_LOSS", RiskState.PASS, "Daily PnL ${"%.2f".format(Locale.ROOT, input.dailyPnlPct)}% is within limit -$dailyLoss%.")
        }
        val weeklyLoss = input.maxWeeklyLossPct
        val week = input.weeklyPnlPct
        if (!weeklyLoss.isFinite() || weeklyLoss <= 0.0 || weeklyLoss > 100.0) {
            check("WEEKLY_LOSS_POLICY", RiskState.UNKNOWN, "maxWeeklyLossPct must be finite and in (0,100].")
        } else if (week != null) {
            val said = "${"%.2f".format(Locale.ROOT, week)}%"
            when {
                !week.isFinite() -> check("MAX_WEEKLY_LOSS", RiskState.UNKNOWN, "Weekly PnL must be finite.")
                week <= -weeklyLoss -> check("MAX_WEEKLY_LOSS", RiskState.BLOCKED, "Weekly PnL $said reached/exceeded limit -$weeklyLoss%.")
                week <= -0.8 * weeklyLoss -> check("MAX_WEEKLY_LOSS", RiskState.WARNING, "Weekly PnL $said is near limit -$weeklyLoss%.")
                else -> check("MAX_WEEKLY_LOSS", RiskState.PASS, "Weekly PnL $said is within limit -$weeklyLoss%.")
            }
        }
        val maxDd = input.maxDrawdownPct
        if (!maxDd.isFinite() || maxDd <= 0.0 || maxDd > 100.0) {
            check("DRAWDOWN_POLICY", RiskState.UNKNOWN, "maxDrawdownPct must be finite and in (0,100].")
        } else if (input.currentDrawdownPct >= maxDd) {
            check("MAX_DRAWDOWN", RiskState.BLOCKED, "Drawdown ${"%.2f".format(Locale.ROOT, input.currentDrawdownPct)}% reached/exceeded limit $maxDd%.")
        } else if (input.currentDrawdownPct >= 0.8 * maxDd) {
            check("MAX_DRAWDOWN", RiskState.WARNING, "Drawdown ${"%.2f".format(Locale.ROOT, input.currentDrawdownPct)}% is near limit $maxDd%.")
        } else {
            check("MAX_DRAWDOWN", RiskState.PASS, "Drawdown ${"%.2f".format(Locale.ROOT, input.currentDrawdownPct)}% is within limit $maxDd%.")
        }

        val state = when {
            checks.any { it.status == RiskState.BLOCKED } -> RiskState.BLOCKED
            checks.any { it.status == RiskState.UNKNOWN } -> RiskState.UNKNOWN
            checks.any { it.status == RiskState.WARNING } -> RiskState.WARNING
            else -> RiskState.PASS
        }
        val reasons = checks.filter { it.status == RiskState.BLOCKED || it.status == RiskState.UNKNOWN }.map { "${it.name}: ${it.detail}" }
        val warnings = checks.filter { it.status == RiskState.WARNING }.map { "${it.name}: ${it.detail}" }
        return RiskEvaluation(
            state = state,
            checks = checks,
            reasons = reasons,
            warnings = warnings,
            riskRewardRatio = rr,
            riskAmount = riskAmount,
            riskPerUnit = riskPerUnit,
            recommendedQuantity = recommendedQty,
            notionalExposure = notional,
            exposurePct = exposurePctValue,
        )
    }
}
