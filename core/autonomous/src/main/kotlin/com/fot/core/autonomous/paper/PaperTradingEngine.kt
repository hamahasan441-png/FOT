package com.fot.core.autonomous.paper

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskEvaluation
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.AnnotationType
import com.fot.core.autonomous.execution.BarAnnotation
import com.fot.core.autonomous.execution.BarRules
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionFill
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.execution.SharedStrategyEvaluator
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.StrategySignal
import com.fot.core.autonomous.storage.JsonFileStore
import com.fot.core.common.format.PriceFormatter
import com.fot.core.common.noted
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

@Serializable
data class PaperRiskPolicy(
    val maxRiskPerTradePctCap: Double = 5.0,
    val maxDailyLossPct: Double = 2.0,
    /** Loss since Monday, UTC, that stops new simulated entries until the next week. */
    val maxWeeklyLossPct: Double = RiskEngine.DEFAULT_MAX_WEEKLY_LOSS_PCT,
    val maxDrawdownPct: Double = 10.0,
    /** Explicit exposure ceiling in percent of equity. New sessions use a conservative 100% (no leverage) default. */
    val maxExposurePct: Double = DEFAULT_MAX_EXPOSURE_PCT,
    val minRiskReward: Double = 1.5,
    /** WARNING risk states block new simulated entries unless a caller explicitly opts in. */
    val allowWarningEntries: Boolean = false,
    val version: String = CURRENT_VERSION,
) {
    init {
        require(maxRiskPerTradePctCap.isFinite() && maxRiskPerTradePctCap > 0.0 && maxRiskPerTradePctCap <= 100.0) { "maxRiskPerTradePctCap must be finite and in (0,100]" }
        require(maxDailyLossPct.isFinite() && maxDailyLossPct > 0.0 && maxDailyLossPct <= 100.0) { "maxDailyLossPct must be finite and in (0,100]" }
        require(maxWeeklyLossPct.isFinite() && maxWeeklyLossPct > 0.0 && maxWeeklyLossPct <= 100.0) { "maxWeeklyLossPct must be finite and in (0,100]" }
        require(maxDrawdownPct.isFinite() && maxDrawdownPct > 0.0 && maxDrawdownPct <= 100.0) { "maxDrawdownPct must be finite and in (0,100]" }
        require(maxExposurePct.isFinite() && maxExposurePct > 0.0) { "maxExposurePct must be finite and > 0" }
        require(minRiskReward.isFinite() && minRiskReward > 0.0) { "minRiskReward must be finite and > 0" }
        require(version == CURRENT_VERSION || version == DAILY_ONLY_VERSION || version == LEGACY_VERSION) { "Paper risk policy version must be $CURRENT_VERSION (or legacy $DAILY_ONLY_VERSION or $LEGACY_VERSION for explicit migration)" }
    }

    companion object {
        const val CURRENT_VERSION = "fot-paper-risk-policy-2.3.0"
        /** The policy before the weekly limit. */
        const val DAILY_ONLY_VERSION = "fot-paper-risk-policy-2.2.2"
        const val LEGACY_VERSION = "fot-paper-risk-policy-2.2.1"
        const val DEFAULT_MAX_EXPOSURE_PCT = 100.0
        const val LEGACY_DEFAULT_MAX_EXPOSURE_PCT = 1_000.0

        /** A saved policy without a weekly limit gets the default one, or its own daily limit when that is wider, so no day that it allows is cut. */
        private fun withWeek(saved: PaperRiskPolicy) = saved.copy(maxWeeklyLossPct = maxOf(RiskEngine.DEFAULT_MAX_WEEKLY_LOSS_PCT, saved.maxDailyLossPct), version = CURRENT_VERSION)

        /** Explicit legacy policy migration. Custom legacy thresholds are preserved; the old default is tightened and the weekly limit is added. */
        fun migrate(saved: PaperRiskPolicy?, fallback: PaperRiskPolicy = PaperRiskPolicy()): PolicyMigration {
            if (saved == null) {
                val policy = fallback.copy(version = CURRENT_VERSION)
                return PolicyMigration(
                    policy = policy,
                    migrated = true,
                    note = "Paper risk policy migration: no saved policy (pre-P2.2.1 snapshot, legacy default maxExposurePct=${LEGACY_DEFAULT_MAX_EXPOSURE_PCT}%) -> $CURRENT_VERSION; effective maxExposurePct=${policy.maxExposurePct}%, other thresholds preserved.",
                )
            }
            if (saved.version == CURRENT_VERSION) return PolicyMigration(saved, false, null)
            if (saved.version == DAILY_ONLY_VERSION) {
                val policy = withWeek(saved)
                return PolicyMigration(policy, true, "Paper risk policy migration: $DAILY_ONLY_VERSION -> $CURRENT_VERSION; a weekly loss limit of ${policy.maxWeeklyLossPct}% was added; other thresholds preserved.")
            }
            if (saved.version != LEGACY_VERSION) {
                return PolicyMigration(saved.copy(version = CURRENT_VERSION), true, "Paper risk policy migration: unknown legacy label -> $CURRENT_VERSION; thresholds preserved.")
            }
            val wasLegacyDefault = saved.maxRiskPerTradePctCap == 5.0 &&
                saved.maxDailyLossPct == 2.0 &&
                saved.maxDrawdownPct == 10.0 &&
                saved.maxExposurePct == LEGACY_DEFAULT_MAX_EXPOSURE_PCT &&
                saved.minRiskReward == 1.5 &&
                !saved.allowWarningEntries
            val migratedPolicy = if (wasLegacyDefault) {
                withWeek(saved).copy(maxExposurePct = DEFAULT_MAX_EXPOSURE_PCT)
            } else {
                withWeek(saved)
            }
            val note = if (wasLegacyDefault) {
                "Paper risk policy migration: $LEGACY_VERSION -> $CURRENT_VERSION; maxExposurePct ${saved.maxExposurePct}% -> ${migratedPolicy.maxExposurePct}% (legacy default migrated to the conservative new-session default); a weekly loss limit of ${migratedPolicy.maxWeeklyLossPct}% was added; other thresholds preserved."
            } else {
                "Paper risk policy migration: $LEGACY_VERSION -> $CURRENT_VERSION; custom thresholds preserved (maxExposurePct=${migratedPolicy.maxExposurePct}%); new-session default was not applied; a weekly loss limit of ${migratedPolicy.maxWeeklyLossPct}% was added."
            }
            return PolicyMigration(migratedPolicy, true, note)
        }
    }
}

data class PolicyMigration(val policy: PaperRiskPolicy, val migrated: Boolean, val note: String?)

@Serializable
enum class PaperDecisionAction { ENTER, WAIT, CANCEL, EXIT, HOLD, AVOID }

@Serializable
enum class PaperOrderState { PENDING, PARTIALLY_FILLED, FILLED, CANCELLED, REJECTED }

@Serializable
data class PaperDecision(
    val id: String,
    val action: PaperDecisionAction,
    val timestampMs: Long,
    val decisionTimestampMs: Long,
    val symbol: String,
    val timeframeLabel: String,
    val direction: Direction,
    val entry: Double?,
    val stopLoss: Double?,
    val takeProfit: Double?,
    val positionSize: Double?,
    val riskRewardRatio: Double?,
    val marketRegime: String,
    val supportingEvidence: List<String>,
    val counterEvidence: List<String>,
    val invalidation: String,
    val riskStatus: RiskState,
    val riskReasons: List<String>,
    val riskWarnings: List<String>,
    val strategyId: String,
    val strategyVersion: String,
    val templateId: String,
    val templateVersion: String,
    val why: String,
    val simulatedOnly: Boolean = true,
    val riskPolicyVersion: String = PaperRiskPolicy.CURRENT_VERSION,
)

@Serializable
data class PaperOrder(
    val id: String,
    val decisionId: String,
    val symbol: String,
    val direction: Direction,
    val quantity: Double,
    val filledQuantity: Double = 0.0,
    val referencePrice: Double,
    val stopLoss: Double,
    val takeProfit: Double,
    val state: PaperOrderState,
    val createdAtMs: Long,
    val signalBarIndex: Int,
    val dueBarIndex: Int,
    val riskStatusAtDecision: RiskState,
    val reason: String,
    val simulatedOnly: Boolean = true,
)

@Serializable
data class PaperFill(
    val id: String,
    val orderId: String,
    val decisionId: String,
    val tradeId: String? = null,
    val side: String,
    val price: Double,
    val quantity: Double,
    val commission: Double,
    val spreadCost: Double,
    val slippageCost: Double,
    val atMs: Long,
    val barIndex: Int,
    val reason: String,
    val fractionOfOrder: Double = 1.0,
    val simulatedOnly: Boolean = true,
)

@Serializable
data class PaperOpenPosition(
    val id: String,
    val symbol: String,
    val direction: Direction,
    val decisionId: String,
    val entrySignalIndex: Int,
    val entryIndex: Int,
    val entryTimeMs: Long,
    val entryPrice: Double,
    val initialStop: Double,
    val currentStop: Double,
    val target: Double,
    val quantity: Double,
    val intendedQty: Double,
    val remainingUnfilled: Double,
    val riskPerUnit: Double,
    val plannedRiskAmount: Double,
    /** Result of the closed part at fill prices, so after spread and slippage. */
    val realizedGross: Double = 0.0,
    val commission: Double = 0.0,
    val spreadCost: Double = 0.0,
    val slippageCost: Double = 0.0,
    val swapCost: Double = 0.0,
    val barsHeld: Int = 0,
    val partialExitDone: Boolean = false,
    val breakevenDone: Boolean = false,
    val ambiguousIntrabar: Boolean = false,
    val worstPrice: Double,
    val bestPrice: Double,
    val lastExitPrice: Double,
    val entryRegime: String,
    val riskStatusAtEntry: RiskState,
    val templateId: String,
    val templateVersion: String,
    val strategyId: String,
    val strategyVersion: String,
    val entryWhy: String,
    val supportingEvidence: List<String>,
    val counterEvidence: List<String>,
    val invalidation: String,
    val entryContext: Map<String, String> = emptyMap(),
    val fills: List<PaperFill> = emptyList(),
)

@Serializable
data class PaperClosedTrade(
    val trade: SimulatedTrade,
    val decisionId: String,
    val riskStatusAtEntry: RiskState,
    val templateId: String,
    val templateVersion: String,
    val strategyId: String,
    val strategyVersion: String,
    val supportingEvidence: List<String>,
    val counterEvidence: List<String>,
    val invalidation: String,
    val entryWhy: String,
    val simulatedOnly: Boolean = true,
)

@Serializable
data class PaperJournalEntry(
    val id: String,
    val tradeId: String,
    val decisionId: String,
    val symbol: String,
    val direction: Direction,
    val entryPrice: Double,
    val exitPrice: Double,
    val quantity: Double,
    val stopLoss: Double,
    val takeProfit: Double,
    val riskRewardRatio: Double?,
    val riskStatusAtEntry: RiskState,
    val marketRegime: String,
    val strategyVersion: String,
    val templateVersion: String,
    val entryTimeMs: Long,
    val exitTimeMs: Long,
    val netPnl: Double,
    val rMultiple: Double,
    val exitReason: String,
    val entryWhy: String,
    val supportingEvidence: List<String>,
    val counterEvidence: List<String>,
    val invalidation: String,
    val simulatedOnly: Boolean = true,
)

@Serializable
data class PaperAuditEntry(
    val id: String,
    val atMs: Long,
    val barIndex: Int,
    val category: String,
    val message: String,
    val refId: String? = null,
    val simulatedOnly: Boolean = true,
)

@Serializable
data class PaperEquityPoint(
    val barIndex: Int,
    val timeMs: Long,
    val equity: Double,
    val balance: Double,
    val unrealizedPnl: Double,
    val dailyPnlPct: Double,
    val drawdownPct: Double,
)

@Serializable
data class PaperPendingExit(val reason: String, val dueIndex: Int)

@Serializable
data class PaperAccountState(
    val initialEquity: Double,
    val balance: Double,
    val realizedPnl: Double,
    val unrealizedPnl: Double,
    val equity: Double,
    val highWaterMark: Double,
    val dailyStartEquity: Double,
    val dailyDayKey: Long,
    val dailyPnlPct: Double,
    val maxDrawdownPct: Double,
    val openExposure: Double,
    /** Number of the week since a Monday in 1969, and what the account had when it began. Absent in sessions saved before the weekly limit. */
    val weeklyWeekKey: Long? = null,
    val weeklyStartEquity: Double? = null,
) {
    /** Result since the start of the week in percent when the account is worth [now]. */
    fun weeklyPnlPct(now: Double = equity): Double = weeklyStartEquity?.takeIf { it > 0.0 }?.let { (now - it) / it * 100.0 } ?: 0.0
}

@Serializable
data class PaperCounters(
    val decision: Int = 0,
    val order: Int = 0,
    val fill: Int = 0,
    val trade: Int = 0,
    val audit: Int = 0,
    val journal: Int = 0,
)

@Serializable
data class PaperEngineSnapshot(
    val schemaVersion: Int = 1,
    val accountId: String = PaperTradingEngine.LOCAL_ACCOUNT_ID,
    val strategyId: String,
    val strategyVersion: String,
    val templateId: String,
    val templateVersion: String,
    val symbol: String,
    val timeframeLabel: String,
    val feedLabel: String,
    val dataIsSynthetic: Boolean,
    val nextBarIndex: Int,
    val startIndex: Int,
    val paused: Boolean,
    val account: PaperAccountState,
    val pendingEntry: PaperOrder? = null,
    val pendingExit: PaperPendingExit? = null,
    val position: PaperOpenPosition? = null,
    val decisions: List<PaperDecision> = emptyList(),
    val orders: List<PaperOrder> = emptyList(),
    val fills: List<PaperFill> = emptyList(),
    val closedTrades: List<PaperClosedTrade> = emptyList(),
    val journal: List<PaperJournalEntry> = emptyList(),
    val audit: List<PaperAuditEntry> = emptyList(),
    val equityCurve: List<PaperEquityPoint> = emptyList(),
    val counters: PaperCounters = PaperCounters(),
    val riskPolicy: PaperRiskPolicy? = null,
    val costs: ExecutionCosts? = null,
    val positionManagement: PositionManagement? = null,
    val note: String = PaperTradingEngine.NOTE,
    /** Time of the bar that has number 0. Absent in sessions saved before it was recorded. */
    val firstBarTimeMs: Long? = null,
)

@Serializable
data class PaperSessionSummary(
    val symbol: String,
    val strategyId: String,
    val strategyVersion: String,
    val templateId: String,
    val templateVersion: String,
    val initialEquity: Double,
    val balance: Double,
    val equity: Double,
    val realizedPnl: Double,
    val unrealizedPnl: Double,
    val equityReturnPct: Double,
    val highWaterMark: Double,
    val maxDrawdownPct: Double,
    val dailyPnlPct: Double,
    val weeklyPnlPct: Double,
    val openExposure: Double,
    val paused: Boolean,
    val nextBarIndex: Int,
    val totalBars: Int,
    val decisionsCount: Int,
    val enterDecisions: Int,
    val waitDecisions: Int,
    val avoidDecisions: Int,
    val cancelDecisions: Int,
    val exitDecisions: Int,
    val ordersCount: Int,
    val fillsCount: Int,
    val closedTradeCount: Int,
    val openPosition: PaperOpenPosition?,
    val winRatePct: Double?,
    val expectancyR: Double?,
    val riskStatesObserved: Map<String, Int>,
    val auditCount: Int,
    val simulatedOnly: Boolean = true,
    val note: String = PaperTradingEngine.NOTE,
    /** Additive timestamp of the last processed bar close; null when no bar was processed. */
    val asOfMs: Long? = null,
)

/** What an account that several sessions share has lost, in percent. [drawdownPct] is counted from its highest value. */
data class SharedPaperRisk(
    val dailyPnlPct: Double,
    val weeklyPnlPct: Double,
    val drawdownPct: Double,
    /** Why no entry is allowed at this time, whatever the numbers say. */
    val entriesStopped: String? = null,
)

data class PaperStepResult(
    val barIndex: Int,
    val timeMs: Long,
    val decision: PaperDecision?,
    val newOrder: PaperOrder?,
    val newFill: PaperFill?,
    val closedTrade: PaperClosedTrade?,
    val account: PaperAccountState,
    val paused: Boolean,
    val message: String,
)

class PaperEngineLoadResult(val snapshot: PaperEngineSnapshot?, val warning: String?)

/** JSON persistence for paper trading state. Corrupt or newer schema files fall back safely with a warning. */
class PaperTradingStore(file: File? = null) {
    private val store: JsonFileStore<PaperEngineSnapshot>? = file?.let {
        JsonFileStore(
            file = it,
            serializer = PaperEngineSnapshot.serializer(),
            schemaSupported = { s -> s.schemaVersion == 1 },
            schemaWarning = { s -> "Unsupported paper session schema ${s.schemaVersion}" },
        )
    }
    var lastLoadWarning: String? = null
        private set
    var lastPersistWarning: String? = null
        private set

    fun load(): PaperEngineLoadResult {
        val s = store ?: return PaperEngineLoadResult(null, null)
        if (!s.exists) {
            lastLoadWarning = null
            return PaperEngineLoadResult(null, null)
        }
        val sentinel = PaperEngineSnapshot(
            schemaVersion = 0,
            strategyId = "", strategyVersion = "", templateId = "", templateVersion = "",
            symbol = "", timeframeLabel = "", feedLabel = "", dataIsSynthetic = true,
            nextBarIndex = 0, startIndex = 0, paused = false,
            account = PaperAccountState(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -1L, 0.0, 0.0, 0.0),
        )
        val snap = s.load { sentinel }
        lastLoadWarning = s.lastLoadWarning
        return PaperEngineLoadResult(snap.takeIf { it.schemaVersion == 1 && (s.lastLoadWarning == null || s.recovered) }, s.lastLoadWarning)
    }

    fun save(snapshot: PaperEngineSnapshot): Boolean {
        val s = store ?: return true
        val ok = s.save(snapshot)
        lastPersistWarning = s.persistWarning
        return ok
    }
}

/**
 * Autonomous simulated paper-trading engine.
 *
 * It shares the causal strategy evaluator, regime classifier, execution cost model, trade model
 * and deterministic RiskEngine with the Backtest Lab and Replay. It never sends a real order and
 * has no brokerage interface. Pausing stops all autonomous processing until the user resumes.
 * A session may be read on one thread while another one processes bars.
 *
 * Fill rules mirror the shared execution kernel: signals at bar close, eligible next-open fills
 * with latency, stop-first OHLC ambiguity, explicit spread/slippage/commission/swap, deterministic
 * partial fills when enabled, planned partial exits, breakeven and ATR trailing.
 */
class PaperTradingEngine(
    private val strategy: StrategyDefinition,
    candles: List<Candle>,
    private val symbol: String,
    private val timeframeLabel: String,
    private val timeframe: Timeframe?,
    val templateId: String = "builtin.quant_flow",
    val templateVersion: String = "v1",
    val initialEquity: Double = 100_000.0,
    val costs: ExecutionCosts = ExecutionCosts(),
    val positionManagement: PositionManagement = PositionManagement(),
    riskPolicy: PaperRiskPolicy = PaperRiskPolicy(),
    startIndex: Int = 0,
    val feedLabel: String = "Synthetic demo feed",
    val dataIsSynthetic: Boolean = true,
    val accountId: String = LOCAL_ACCOUNT_ID,
    restored: PaperEngineSnapshot? = null,
    private val onSnapshot: ((PaperEngineSnapshot) -> Boolean)? = null,
    /** More bars will come through [append], so an order may wait for a bar that does not exist yet. */
    private val openEnded: Boolean = false,
    /** Set when the session trades a share of an account that others use too. The loss limits then count for that account, as it was at the given time. */
    private val sharedRisk: ((atMs: Long) -> SharedPaperRisk)? = null,
    /** The measured spread in percent of the price for a fill in the bar that begins at the given time, or null when only the one of [costs] is known. */
    private val spreadPctAt: ((barOpenMs: Long) -> Double?)? = null,
) {
    private var candles: List<Candle> = candles

    init {
        require(candles.isNotEmpty()) { "Paper trading requires candles" }
        requireUsable(candles)
        val errors = StrategyValidator.validate(strategy)
        require(errors.isEmpty()) { "Invalid strategy: ${errors.joinToString("; ")}" }
        require(initialEquity.isFinite() && initialEquity > 0.0) { "Initial equity must be finite and positive" }
        val strategyRisk = strategy.riskRequirements.maxRiskPerTradePercent
        require(strategyRisk.isFinite() && strategyRisk > 0.0 && strategyRisk <= 100.0) { "Strategy risk per trade must be finite and in (0,100]" }
    }

    private val lastCandleIndex: Int get() = candles.lastIndex
    private val sessionStartIndex = startIndex.coerceIn(0, lastCandleIndex + 1)
    private val tfMs = (timeframe?.minutes ?: 1) * 60_000L
    private var signals: List<StrategySignal> = SharedStrategyEvaluator.evaluateSeries(strategy, candles, true)
    private var regimes: List<String> = RegimeClassifier.classifySeries(candles)
    private val atrCache = HashMap<Int, List<Double?>>()
    private val initialPolicyMigration: PolicyMigration? = if (riskPolicy.version == PaperRiskPolicy.LEGACY_VERSION) {
        PaperRiskPolicy.migrate(riskPolicy)
    } else null
    val riskPolicy: PaperRiskPolicy = initialPolicyMigration?.policy ?: riskPolicy
    /** The part of the account that one new position may lose at its stop, in percent. */
    val riskPct: Double = minOf(this.riskPolicy.maxRiskPerTradePctCap, strategy.riskRequirements.maxRiskPerTradePercent)

    var nextBarIndex: Int = startIndex.coerceIn(0, lastCandleIndex + 1)
        private set
    var paused: Boolean = false
        private set
    var warnings: List<String> = emptyList()
        private set
    /** The saved session could not be used, so this is a new one. */
    var restoreRejected: Boolean = false
        private set
    var lastPersistWarning: String? = null
        private set

    private var balance: Double = initialEquity
    private var account: PaperAccountState = PaperAccountState(
        initialEquity = initialEquity, balance = initialEquity, realizedPnl = 0.0, unrealizedPnl = 0.0,
        equity = initialEquity, highWaterMark = initialEquity, dailyStartEquity = initialEquity,
        dailyDayKey = -1L, dailyPnlPct = 0.0, maxDrawdownPct = 0.0, openExposure = 0.0,
    )
    private var pendingEntry: PaperOrder? = null
    private var pendingExit: PaperPendingExit? = null
    private var position: PaperOpenPosition? = null
    private var decisions = ArrayList<PaperDecision>()
    private var orders = ArrayList<PaperOrder>()
    private var fills = ArrayList<PaperFill>()
    private var closedTrades = ArrayList<PaperClosedTrade>()
    private var journal = ArrayList<PaperJournalEntry>()
    private var audit = ArrayList<PaperAuditEntry>()
    private var equityCurve = ArrayList<PaperEquityPoint>()
    private var counters = PaperCounters()
    private var lastProcessedTimeMs: Long = 0L

    init {
        if (restored != null) {
            val restoredPolicyMigration = PaperRiskPolicy.migrate(restored.riskPolicy, riskPolicy)
            val normalized = if (restoredPolicyMigration.migrated) restored.copy(riskPolicy = restoredPolicyMigration.policy) else restored
            val mismatch = validateRestoredSnapshot(normalized)
            if (mismatch == null) {
                nextBarIndex = normalized.nextBarIndex
                paused = normalized.paused
                account = normalized.account
                balance = normalized.account.balance
                pendingEntry = normalized.pendingEntry
                pendingExit = normalized.pendingExit
                position = normalized.position
                decisions = ArrayList(normalized.decisions)
                orders = ArrayList(normalized.orders)
                fills = ArrayList(normalized.fills)
                closedTrades = ArrayList(normalized.closedTrades)
                journal = ArrayList(normalized.journal)
                audit = ArrayList(normalized.audit)
                equityCurve = ArrayList(normalized.equityCurve)
                counters = normalized.counters
                lastProcessedTimeMs = equityCurve.lastOrNull()?.timeMs ?: decisions.lastOrNull()?.timestampMs ?: 0L
                if (restoredPolicyMigration.migrated) {
                    addAudit("MIGRATION", restoredPolicyMigration.note ?: "Paper risk policy migrated to ${PaperRiskPolicy.CURRENT_VERSION}.", null)
                }
                val exposurePct = if (account.equity > 0.0) account.openExposure / account.equity * 100.0 else 0.0
                if (exposurePct > riskPolicy.maxExposurePct + 1e-9) {
                    val msg = "Restored session open exposure ${"%.1f".format(Locale.ROOT, exposurePct)}% exceeds paper risk limit ${riskPolicy.maxExposurePct}%. Position and history were not changed. New entries are blocked until exposure is compliant; exits remain allowed."
                    warnings = warnings + msg
                    addAudit("MIGRATION", msg, null)
                }
            } else {
                restoreRejected = true
                warnings = warnings + "Restored paper session rejected ($mismatch); started a fresh simulated session."
            }
        } else if (initialPolicyMigration?.migrated == true) {
            addAudit("MIGRATION", initialPolicyMigration.note ?: "Paper risk policy migrated to ${PaperRiskPolicy.CURRENT_VERSION}.", null)
        }
    }

    private fun requireUsable(bars: List<Candle>) {
        require(bars.zipWithNext().all { (a, b) -> b.openTimeEpochMs > a.openTimeEpochMs }) { "Paper trading requires strictly ordered candles" }
        require(bars.all { it.open.isFinite() && it.high.isFinite() && it.low.isFinite() && it.close.isFinite() && it.open > 0.0 && it.high > 0.0 && it.low > 0.0 && it.close > 0.0 && it.high >= it.low }) { "Paper trading requires finite positive OHLC candles" }
    }

    private fun hasNext(index: Int): Boolean = openEnded || index < lastCandleIndex

    private fun canFill(index: Int): Boolean = openEnded || index <= lastCandleIndex

    @Synchronized
    fun snapshot(): PaperEngineSnapshot = PaperEngineSnapshot(
        accountId = accountId,
        strategyId = strategy.id,
        strategyVersion = strategy.version,
        templateId = templateId,
        templateVersion = templateVersion,
        symbol = symbol,
        timeframeLabel = timeframeLabel,
        feedLabel = feedLabel,
        dataIsSynthetic = dataIsSynthetic,
        nextBarIndex = nextBarIndex,
        startIndex = sessionStartIndex,
        paused = paused,
        account = account,
        pendingEntry = pendingEntry,
        pendingExit = pendingExit,
        position = position,
        decisions = decisions.toList(),
        orders = orders.toList(),
        fills = fills.toList(),
        closedTrades = closedTrades.toList(),
        journal = journal.toList(),
        audit = audit.toList(),
        equityCurve = equityCurve.toList(),
        counters = counters,
        riskPolicy = riskPolicy,
        costs = costs,
        positionManagement = positionManagement,
        firstBarTimeMs = candles.first().openTimeEpochMs,
    )

    @Synchronized
    fun pause(reason: String = "Paused by user"): PaperSessionSummary {
        if (!paused) {
            paused = true
            addAudit("CONTROL", "Autonomous paper trading paused: $reason", null)
            persist()
        }
        return summary()
    }

    @Synchronized
    fun resume(): PaperSessionSummary {
        if (paused) {
            paused = false
            addAudit("CONTROL", "Autonomous paper trading resumed by user", null)
            persist()
        }
        return summary()
    }

    /** Cancels a pending simulated entry. Does not affect an open position. */
    @Synchronized
    fun cancelPendingEntry(reason: String = "Cancelled by user"): PaperOrder? {
        val order = pendingEntry ?: return null
        val cancelled = order.copy(state = PaperOrderState.CANCELLED, reason = reason)
        replaceOrder(cancelled)
        pendingEntry = null
        val original = decisions.firstOrNull { it.id == order.decisionId }
        val cancelDecision = PaperDecision(
            id = nextDecisionId(),
            action = PaperDecisionAction.CANCEL,
            timestampMs = lastProcessedTimeMs,
            decisionTimestampMs = lastProcessedTimeMs,
            symbol = symbol,
            timeframeLabel = timeframeLabel,
            direction = order.direction,
            entry = order.referencePrice,
            stopLoss = order.stopLoss,
            takeProfit = order.takeProfit,
            positionSize = order.quantity,
            riskRewardRatio = original?.riskRewardRatio ?: ratioOrNull(order.referencePrice, order.stopLoss, order.takeProfit),
            marketRegime = currentRegime(),
            supportingEvidence = listOf("Simulated order ${order.id} cancelled before fill."),
            counterEvidence = listOf("Cancellation may miss a valid setup; reason=$reason"),
            invalidation = "Cancelled setup has no position risk.",
            riskStatus = original?.riskStatus ?: RiskState.UNKNOWN,
            riskReasons = listOfNotNull(original?.riskStatus?.let { "Carried risk status at cancellation: ${it.name}" }),
            riskWarnings = listOf("Cancel decision does not open exposure."),
            strategyId = strategy.id,
            strategyVersion = strategy.version,
            templateId = templateId,
            templateVersion = templateVersion,
            why = "Order cancelled: $reason",
            riskPolicyVersion = riskPolicy.version,
        )
        decisions.add(cancelDecision)
        addAudit("CANCEL", "Pending simulated entry ${order.id} cancelled: $reason", cancelDecision.id)
        persist()
        return cancelled
    }

    /**
     * Closes the open simulated position at the next open, with the costs and the volume limit of every other exit.
     * The stop still works until then. Null without a position, or when no later bar can come.
     */
    @Synchronized
    fun requestExit(why: String = "Closed by user"): PaperPendingExit? {
        val pos = position ?: return null
        pendingExit?.let { return it }
        val due = nextBarIndex + costs.latencyBars
        if (!canFill(due)) return null
        cancelPendingEntryOrder("Exit requested: $why")
        val i = nextBarIndex - 1
        val bar = candles[i]
        val dec = recordDecision(
            action = PaperDecisionAction.EXIT, dir = pos.direction, entry = bar.close, stop = pos.currentStop, target = pos.target,
            size = pos.quantity, rr = ratioOrNull(bar.close, pos.currentStop, pos.target), regime = currentRegime(),
            riskState = RiskState.PASS,
            riskReasons = listOf("Risk-reducing exit decision: closing an open simulated position reduces exposure. Entry limits do not block exits."),
            riskWarnings = emptyList(),
            supportingEvidence = listOf("Requested for position ${pos.id}: $why"),
            counterEvidence = listOf("The rule of this strategy did not ask for this exit."),
            invalidation = "No new exposure; exit order reduces position risk.",
            why = "Exit outside the rule: $why",
            bar = bar, i = i,
        )
        val exit = PaperPendingExit(OWNER_EXIT, due)
        pendingExit = exit
        addAudit("ORDER", "Simulated exit order scheduled for position ${pos.id}: reason=$OWNER_EXIT, eligible at bar $due open.", dec.id)
        persist()
        return exit
    }

    /** True when every bar has been processed and the session waits for the next one. */
    val caughtUp: Boolean get() = nextBarIndex > lastCandleIndex

    val lastBarTimeMs: Long get() = candles.last().openTimeEpochMs

    /** When the next bar to process ended, or null when there is none. */
    val nextBarCloseMs: Long? get() = candles.getOrNull(nextBarIndex)?.let { it.openTimeEpochMs + tfMs }

    val equity: Double get() = account.equity

    val openPosition: PaperOpenPosition? get() = position

    val barCount: Int get() = candles.size

    /**
     * Adds the finished [bars] that follow the last known one. They are not processed here.
     * Signals only look back, so the results of earlier bars do not change. Returns the added bars.
     */
    @Synchronized
    fun append(bars: List<Candle>): List<Candle> {
        require(openEnded) { "This paper session has a fixed set of bars" }
        val fresh = bars.filter { it.openTimeEpochMs > lastBarTimeMs }
        if (fresh.isEmpty()) return emptyList()
        requireUsable(fresh)
        candles = candles + fresh
        signals = SharedStrategyEvaluator.evaluateSeries(strategy, candles, true)
        regimes = RegimeClassifier.classifySeries(candles)
        atrCache.clear()
        return fresh
    }

    @Volatile private var savesEachBar = true

    /**
     * Runs unprocessed bars until the end, user pause, or [maxBars] bound. It saves once at the end: a session that
     * ends before goes on from its last save, and the same bars give the same trades.
     */
    fun runToEnd(maxBars: Int = 10_000): Int {
        var processed = 0
        savesEachBar = false
        try {
            while (processed < maxBars) {
                stepNext() ?: break
                processed++
            }
        } finally {
            savesEachBar = true
            if (processed > 0) synchronized(this) { persist() }
        }
        return processed
    }

    /** What a fill in bar [index] at about [price] costs. */
    private fun costsAt(index: Int, price: Double): ExecutionCosts =
        spreadPctAt?.invoke(candles[index].openTimeEpochMs)?.takeIf { it.isFinite() && it >= 0.0 }?.let { costs.copy(spreadTicks = it / 100.0 * price / costs.tickSize) } ?: costs

    /** Entry, stop and target of an order that is filled at the open of [bar], bar [index], or null when they do not fit. */
    private fun bracket(order: PaperOrder, index: Int, bar: Candle): Triple<Double, Double, Double>? {
        val entry = costsAt(index, bar.open).fillPrice(bar.open, order.direction, isEntry = true)
        val stop = rules.stop(order.direction, entry, order.signalBarIndex) ?: return null
        val target = rules.target(order.direction, entry, stop, order.signalBarIndex) ?: return null
        return Triple(entry, stop, target).takeIf { rules.around(order.direction, entry, stop, target) }
    }

    /**
     * The next bar when it touches the stop and the target of a trade, so that the bar alone does not say how the trade
     * ends. [stepNext] can be given the shorter bars inside of it. Without them the stop counts.
     */
    @Synchronized
    fun undecidedBar(): Candle? {
        if (paused || nextBarIndex > lastCandleIndex) return null
        val i = nextBarIndex
        val bar = candles[i]
        val order = pendingEntry
        val both = position?.takeUnless { pendingExit?.let { i >= it.dueIndex } == true }?.let { rules.forced(it.direction, it.currentStop, it.target, bar)?.both }
            ?: order?.takeIf { position == null && i >= it.dueBarIndex && bar.open.isFinite() && bar.open > 0.0 }?.let { o -> bracket(o, i, bar)?.let { (_, stop, target) -> rules.forced(o.direction, stop, target, bar)?.both } }
        return bar.takeIf { both == true }
    }

    /**
     * Processes one closed bar. Returns null when paused or at the end. Causal by construction:
     * only data up to and including the processed bar is used in decisions and fills. [inside]: see [undecidedBar].
     */
    @Synchronized
    fun stepNext(inside: List<Candle>? = null): PaperStepResult? {
        if (paused) return null
        if (nextBarIndex > lastCandleIndex) return null
        val i = nextBarIndex
        val bar = candles[i]
        val closeTimeMs = bar.openTimeEpochMs + tfMs
        lastProcessedTimeMs = closeTimeMs
        var stepDecision: PaperDecision? = null
        var stepOrder: PaperOrder? = null
        var stepFill: PaperFill? = null
        var stepClosed: PaperClosedTrade? = null
        var message = "Bar $i processed."

        // Day rollover for daily loss limit.
        val dayKey = Math.floorDiv(bar.openTimeEpochMs, 86_400_000L)
        if (dayKey != account.dailyDayKey) {
            account = account.copy(dailyDayKey = dayKey, dailyStartEquity = account.equity)
        }
        // Day 0 was a Thursday. A session from before the weekly limit starts its first week here.
        val weekKey = Math.floorDiv(dayKey + 3, 7L)
        if (weekKey != account.weeklyWeekKey) {
            account = account.copy(weeklyWeekKey = weekKey, weeklyStartEquity = account.equity)
        }

        // 1. Pending exit at bar open.
        var pos = position
        if (pos != null && pendingExit != null && i >= pendingExit!!.dueIndex) {
            val exitOrder = pendingExit!!
            val closed = closeQuantity(pos, i, bar.open, exitOrder.reason, 1.0, limitedByVolume = costs.allowPartialFills, detail = "Exit order eligible at bar $i open")
            if (closed) {
                val ct = closedTrades.lastOrNull()
                stepClosed = ct
                val lastFill = fills.lastOrNull()
                stepFill = lastFill
                position = null
                pendingExit = null
                cancelPendingEntryOrder("Position closed at bar $i open (${exitOrder.reason})")
                pos = null
                message = "Position closed at bar $i open (${exitOrder.reason})."
            } else {
                val updatedPos = position!!
                val remaining = pendingExit!!.copy(dueIndex = i + 1)
                pendingExit = remaining
                pos = updatedPos
                stepFill = fills.lastOrNull()
                message = "Partial exit fill at bar $i open; remainder pending."
            }
        }

        // 2. Pending entry at bar open (first fill or partial-fill remainder).
        val order = pendingEntry
        pos = position
        if (pos == null && order != null && order.state != PaperOrderState.CANCELLED && order.state != PaperOrderState.REJECTED && i >= order.dueBarIndex) {
            val fillResult = tryFillEntry(order, i, bar)
            stepDecision = fillResult.decision ?: stepDecision
            stepFill = fillResult.fill ?: stepFill
            stepOrder = fillResult.order
            val p = position
            if (p != null) {
                pos = p
                if (fillResult.message.isNotBlank()) message = fillResult.message
            } else if (fillResult.message.isNotBlank()) {
                message = fillResult.message
            }
        } else if (pos != null && order != null && order.state == PaperOrderState.PARTIALLY_FILLED && pos.remainingUnfilled > pos.intendedQty * 1e-9 && i >= order.dueBarIndex) {
            // Partial fill remainder: re-check total risk and exposure at the bar open using only point-in-time data.
            // Treat the existing position + add-on as one total position; do not count existing exposure twice.
            val baseEval = RiskEngine.evaluate(baseRiskInput(pos.direction, bar.open, pos.currentStop, pos.target, requestedQuantity = pos.quantity, markPrice = bar.open, existingExposure = 0.0, atMs = bar.openTimeEpochMs))
            if (baseEval.unknownTreatedAsPass || baseEval.state == RiskState.BLOCKED || baseEval.state == RiskState.UNKNOWN || (baseEval.state == RiskState.WARNING && !riskPolicy.allowWarningEntries)) {
                cancelOrderInternal(order, "Partial-fill remainder cancelled at bar $i by risk state ${baseEval.state}", order.direction, order.referencePrice, order.stopLoss, order.takeProfit, order.quantity, baseEval, bar)
                stepDecision = decisions.lastOrNull()
            } else {
                val frac = rules.share(bar)
                val budgetQty = baseEval.recommendedQuantity ?: 0.0
                val remainingBudgetQty = (budgetQty - pos.quantity).coerceAtLeast(0.0)
                val addQty = minOf(pos.remainingUnfilled, remainingBudgetQty, pos.remainingUnfilled * frac)
                val eval = if (addQty > 0.0) {
                    RiskEngine.evaluate(baseRiskInput(pos.direction, bar.open, pos.currentStop, pos.target, requestedQuantity = pos.quantity + addQty, markPrice = bar.open, existingExposure = 0.0, atMs = bar.openTimeEpochMs))
                } else baseEval
                if (addQty > 0.0 && !eval.unknownTreatedAsPass && eval.state != RiskState.BLOCKED && eval.state != RiskState.UNKNOWN && !(eval.state == RiskState.WARNING && !riskPolicy.allowWarningEntries)) {
                    val fill = addEntryFill(pos, i, bar.open, addQty, frac, "ENTRY_ADD_${pos.direction.name}", order)
                    if (fill != null) {
                        stepFill = fill
                        // addEntryFill already updated position quantity, average price, fills and remainingUnfilled.
                        val updated = position ?: pos
                        val newRemaining = updated.remainingUnfilled
                        pos = updated
                        val updatedOrder = order.copy(
                            state = if (newRemaining > updated.intendedQty * 1e-9) PaperOrderState.PARTIALLY_FILLED else PaperOrderState.FILLED,
                            filledQuantity = updated.intendedQty - newRemaining,
                            dueBarIndex = i + 1,
                        )
                        replaceOrder(updatedOrder)
                        pendingEntry = if (updatedOrder.state == PaperOrderState.PARTIALLY_FILLED) updatedOrder else null
                        stepOrder = updatedOrder
                        stepFill = fill
                        addAudit("FILL", "Partial entry remainder filled at bar $i open: qty ${fmt(addQty)} @ ${fmt(fill.price)}", order.id)
                        message = "Partial entry remainder filled at bar $i."
                    }
                } else {
                    val reason = if (addQty <= 0.0) "Partial-fill remainder could not be sized within remaining risk budget at bar $i" else "Partial-fill remainder cancelled at bar $i by risk state ${eval.state}"
                    cancelOrderInternal(order, reason, order.direction, order.referencePrice, order.stopLoss, order.takeProfit, order.quantity, eval, bar)
                    stepDecision = decisions.lastOrNull()
                }
            }
        }

        // 3. Intrabar checks.
        pos = position
        if (pos != null) {
            var updated = pos.copy(
                barsHeld = pos.barsHeld + 1,
                bestPrice = maxOf(pos.bestPrice, bar.high),
                worstPrice = minOf(pos.worstPrice, bar.low),
                swapCost = pos.swapCost + (costs.swapPerBar + BarRules.fundingInside(pos.direction, bar)) * pos.quantity,
            )
            if (updated.quantity > 0.0) {
                val forced = rules.forced(updated.direction, updated.currentStop, updated.target, bar, inside)
                if (forced?.both == true) updated = updated.copy(ambiguousIntrabar = true)
                position = updated
                var closed = false
                var pendingAfterBar: PaperPendingExit? = null
                if (forced != null) {
                    val stopped = forced.reason == "STOP_LOSS"
                    val detail = if (stopped) "Stop ${fmt(updated.currentStop)} hit at bar $i" + (if (forced.both) "; the bar touched the target as well and does not say what came first." else ".") else "Target ${fmt(updated.target)} reached at bar $i."
                    closed = closeQuantity(updated, i, forced.price, forced.reason, 1.0, limitedByVolume = costs.allowPartialFills, detail = detail)
                    stepFill = fills.lastOrNull() ?: stepFill
                    if (closed) {
                        stepClosed = closedTrades.lastOrNull()
                        position = null
                        pendingExit = null
                        cancelPendingEntryOrder("Position closed by ${forced.reason} at bar $i")
                        message = "${if (stopped) "Stop-loss" else "Take-profit"} closed simulated trade at bar $i."
                    } else pendingAfterBar = PaperPendingExit(forced.reason, i + 1)
                }
                val livePos = position
                if (!closed && pendingAfterBar == null && livePos != null) {
                    var managed = livePos
                    // Planned partial exit at R (not volume-limited).
                    val part = if (managed.partialExitDone) null else rules.part(managed.direction, managed.entryPrice, managed.riskPerUnit, bar)
                    if (part != null) {
                        managed = managed.copy(partialExitDone = true)
                        position = managed
                        closed = closeQuantity(managed, i, part, "PARTIAL_EXIT_AT_R", positionManagement.partialExitFraction, limitedByVolume = false, detail = "Planned partial exit at ${positionManagement.partialExitAtR}R.")
                        stepFill = fills.lastOrNull() ?: stepFill
                        if (closed) {
                            stepClosed = closedTrades.lastOrNull()
                            position = null
                            pendingExit = null
                            cancelPendingEntryOrder("Position closed by PARTIAL_EXIT_AT_R at bar $i")
                            message = "Partial exit closed remaining simulated position at bar $i."
                        } else {
                            managed = position!!
                        }
                    }
                    if (!closed) {
                        // Both moves of the stop come after the bar and work from the next one on.
                        val breakeven = if (managed.breakevenDone) null else rules.breakeven(managed.direction, managed.entryPrice, managed.riskPerUnit, managed.currentStop, bar)
                        if (breakeven != null) {
                            managed = managed.copy(currentStop = breakeven, breakevenDone = true)
                            position = managed
                            addAudit("POSITION", "Stop moved to breakeven ${fmt(breakeven)} at bar $i.", managed.id)
                        }
                        rules.trailing(managed.direction, managed.currentStop, bar, i)?.let { newStop ->
                            managed = managed.copy(currentStop = newStop)
                            position = managed
                            addAudit("POSITION", "Trailing stop moved to ${fmt(newStop)} at bar $i using ATR(${positionManagement.trailingStopAtrPeriod}).", managed.id)
                        }
                    }
                    if (closed) {
                        position = null
                        pendingExit = null
                        cancelPendingEntryOrder("Position closed at bar $i")
                    }
                }
                if (pendingAfterBar != null) {
                    // Partial stop/target exit: schedule the remainder at the next bar open and cancel any unfilled entry remainder.
                    pendingExit = pendingAfterBar
                    cancelPendingEntryOrder("Exit pending (${pendingAfterBar.reason}) after partial fill at bar $i")
                }
            } else {
                position = updated
            }
        }

        // 4. Funding of what is still open, then the mark-to-market account update at close of bar.
        position?.let { open ->
            val paid = BarRules.fundingAtClose(open.direction, bar) * open.quantity
            if (paid != 0.0) {
                position = open.copy(swapCost = open.swapCost + paid)
                addAudit("FUNDING", "Funding ${if (paid > 0) "paid" else "received"} at bar $i: ${fmt(abs(paid))}.", open.id)
            }
        }
        updateAccountMark(i, bar, closeTimeMs)

        // 5. Close-of-bar autonomous paper decisions (next bar open execution).
        pos = position
        val existingPendingExit = pendingExit
        if (pos == null && pendingEntry == null && hasNext(i)) {
            val sig = signals.getOrNull(i)
            if (sig != null && (sig.longEntry || sig.shortEntry)) {
                val conflict = sig.longEntry && sig.shortEntry
                val dir = when {
                    conflict -> Direction.NEUTRAL
                    sig.longEntry -> Direction.LONG
                    else -> Direction.SHORT
                }
                val regime = regimes.getOrNull(i) ?: "UNKNOWN"
                if (conflict) {
                    val dec = recordDecision(
                        action = PaperDecisionAction.AVOID,
                        dir = dir, entry = bar.close, stop = null, target = null, size = null, rr = null,
                        regime = regime, riskState = RiskState.UNKNOWN, riskReasons = listOf("Conflicting long and short entry rules on one bar."), riskWarnings = emptyList(),
                        supportingEvidence = listOf("Strategy rules matched both directions at bar $i close."),
                        counterEvidence = listOf("Ambiguous direction; no trade forced."),
                        invalidation = "No position opened; setup cancelled on rule conflict.",
                        why = "Avoided simulated trade because long and short rules conflicted.",
                        bar = bar, i = i,
                    )
                    stepDecision = dec
                } else {
                    val stopProp = rules.stop(dir, bar.close, i)
                    val targetProp = if (stopProp != null) rules.target(dir, bar.close, stopProp, i) else null
                    if (stopProp == null || targetProp == null) {
                        val dec = recordDecision(
                            action = PaperDecisionAction.WAIT, dir = dir, entry = bar.close, stop = stopProp, target = targetProp, size = null, rr = null,
                            regime = regime, riskState = RiskState.UNKNOWN,
                            riskReasons = listOf("Stop/target could not be computed from causal indicators at signal bar $i."), riskWarnings = emptyList(),
                            supportingEvidence = listOf("Strategy entry rules matched at bar $i close."),
                            counterEvidence = listOf("Missing volatility/indicator data for bracket."),
                            invalidation = "No position opened; waiting for complete bracket data.",
                            why = "Waited: stop/target unavailable.", bar = bar, i = i,
                        )
                        stepDecision = dec
                    } else {
                        val riskInput = baseRiskInput(dir, bar.close, stopProp, targetProp, requestedQuantity = null, markPrice = bar.close, atMs = closeTimeMs)
                        val eval = RiskEngine.evaluate(riskInput)
                        val action = when {
                            eval.state == RiskState.BLOCKED -> PaperDecisionAction.AVOID
                            eval.state == RiskState.UNKNOWN -> PaperDecisionAction.WAIT
                            eval.state == RiskState.WARNING && !riskPolicy.allowWarningEntries -> PaperDecisionAction.WAIT
                            eval.recommendedQuantity == null || eval.recommendedQuantity <= 0.0 -> PaperDecisionAction.WAIT
                            else -> PaperDecisionAction.ENTER
                        }
                        val support = buildList {
                            add("Strategy entry rules matched at bar $i close (${dir.name}).")
                            add("Causal market regime=$regime.")
                            add("Point-in-time signal; fill eligible at bar ${i + 1 + costs.latencyBars} open.")
                            add("RiskEngine state=${eval.state.name}${eval.riskRewardRatio?.let { ", R/R=${fmt(it)}" } ?: ""}.")
                        }
                        val counter = buildList {
                            add(if (dataIsSynthetic) "Synthetic research data only; no live market, order-flow or macro confirmation." else "Finished market bars only; no order-flow or macro confirmation.")
                            if (regime == "UNKNOWN" || regime == "TRANSITION") add("Regime is $regime; setup may lack directional persistence.")
                            add("No higher-timeframe alignment feed is attached to this paper decision.")
                        }
                        val invalidation = "Stop ${fmt(stopProp)} hit (bar close beyond stop is ambiguous intrabar; stop-first assumption) or strategy exit/invalidation rule fires at a later bar close."
                        val dec = recordDecision(
                            action = action, dir = dir, entry = bar.close, stop = stopProp, target = targetProp,
                            size = eval.recommendedQuantity, rr = eval.riskRewardRatio, regime = regime,
                            riskState = eval.state, riskReasons = eval.reasons, riskWarnings = eval.warnings,
                            supportingEvidence = support, counterEvidence = counter,
                            invalidation = invalidation,
                            why = "Deterministic paper decision: $action (risk ${eval.state.name}) from strategy rules, regime and RiskEngine.",
                            bar = bar, i = i,
                        )
                        stepDecision = dec
                        if (action == PaperDecisionAction.ENTER && eval.recommendedQuantity != null) {
                            val due = i + 1 + costs.latencyBars
                            if (canFill(due)) {
                                val order = PaperOrder(
                                    id = nextOrderId(),
                                    decisionId = dec.id,
                                    symbol = symbol,
                                    direction = dir,
                                    quantity = eval.recommendedQuantity,
                                    referencePrice = bar.close,
                                    stopLoss = stopProp,
                                    takeProfit = targetProp,
                                    state = PaperOrderState.PENDING,
                                    createdAtMs = closeTimeMs,
                                    signalBarIndex = i,
                                    dueBarIndex = due,
                                    riskStatusAtDecision = eval.state,
                                    reason = "Simulated entry order created from decision ${dec.id}",
                                )
                                orders.add(order)
                                pendingEntry = order
                                stepOrder = order
                                addAudit("ORDER", "Simulated entry order ${order.id} created: ${dir.name} qty ${fmt(order.quantity)} eligible at bar $due open (risk ${eval.state.name}).", order.id)
                            } else {
                                addAudit("ORDER", "Signal at bar $i ignored: eligible fill bar $due is beyond available data.", dec.id)
                            }
                        } else {
                            addAudit("RISK", "Decision ${dec.id} action=$action (risk ${eval.state.name}). ${eval.reasons.joinToString("; ")}", dec.id)
                        }
                    }
                }
            }
        } else if (pos != null && existingPendingExit == null) {
            val sig = signals.getOrNull(i)
            if (sig != null) {
                val isLong = pos.direction == Direction.LONG
                val exitSignal = if (isLong) sig.exitLong else sig.exitShort
                val invalidation = if (isLong) sig.invalidationLong else sig.invalidationShort
                if (exitSignal || invalidation) {
                    val due = i + 1 + costs.latencyBars
                    val reason = if (invalidation) "INVALIDATION" else "EXIT_SIGNAL"
                    val regime = regimes.getOrNull(i) ?: "UNKNOWN"
                    val dec = recordDecision(
                        action = PaperDecisionAction.EXIT, dir = pos.direction, entry = bar.close, stop = pos.currentStop, target = pos.target,
                        size = pos.quantity, rr = ratioOrNull(bar.close, pos.currentStop, pos.target), regime = regime,
                        riskState = RiskState.PASS,
                        riskReasons = listOf("Risk-reducing exit decision: closing an open simulated position reduces exposure. Entry limits do not block exits."),
                        riskWarnings = emptyList(),
                        supportingEvidence = listOf("${if (invalidation) "Invalidation" else "Exit"} rule matched at bar $i close for open ${pos.direction.name} position ${pos.id}."),
                        counterEvidence = listOf("Exit may be premature if the move resumes; OHLC fills at next eligible open plus latency."),
                        invalidation = "No new exposure; exit order reduces position risk.",
                        why = "Exit decision scheduled at bar $i close; order eligible at bar $due open.",
                        bar = bar, i = i,
                    )
                    stepDecision = dec
                    if (canFill(due)) {
                        pendingExit = PaperPendingExit(reason, due)
                        addAudit("ORDER", "Simulated exit order scheduled for position ${pos.id}: reason=$reason, eligible at bar $due open.", dec.id)
                    } else {
                        addAudit("ORDER", "Exit signal at bar $i is beyond available data end; position remains open in paper session.", dec.id)
                    }
                }
            }
            if (pendingExit == null && positionManagement.maxBarsInTrade != null && pos.barsHeld >= positionManagement.maxBarsInTrade && hasNext(i)) {
                val due = i + 1 + costs.latencyBars
                pendingExit = PaperPendingExit("TIME_EXIT", due)
                addAudit("ORDER", "Time exit scheduled for position ${pos.id}; max bars ${positionManagement.maxBarsInTrade} reached.", pos.id)
            }
        }

        nextBarIndex = i + 1
        account = account.copy(balance = balance, realizedPnl = balance - initialEquity, equity = account.equity)
        if (savesEachBar) persist()
        return PaperStepResult(
            barIndex = i,
            timeMs = closeTimeMs,
            decision = stepDecision,
            newOrder = stepOrder,
            newFill = stepFill,
            closedTrade = stepClosed,
            account = account,
            paused = paused,
            message = message,
        )
    }

    private data class EntryFillOutcome(val decision: PaperDecision?, val order: PaperOrder?, val fill: PaperFill?, val message: String)

    private fun tryFillEntry(order: PaperOrder, i: Int, bar: Candle): EntryFillOutcome {
        val dir = order.direction
        val rawOpen = bar.open
        if (!rawOpen.isFinite() || rawOpen <= 0.0) {
            return cancelOrderInternal(order, "Invalid open price at fill bar $i", dir, order.referencePrice, order.stopLoss, order.takeProfit, order.quantity, null, bar)
        }
        val (fillPrice, stop, target) = bracket(order, i, bar)
            ?: return cancelOrderInternal(order, "Bracket invalid at fill bar $i open", dir, order.referencePrice, order.stopLoss, order.takeProfit, order.quantity, null, bar)
        val eval = RiskEngine.evaluate(baseRiskInput(dir, fillPrice, stop, target, requestedQuantity = null, markPrice = rawOpen, atMs = bar.openTimeEpochMs))
        if (eval.unknownTreatedAsPass || eval.state == RiskState.BLOCKED || eval.state == RiskState.UNKNOWN || (eval.state == RiskState.WARNING && !riskPolicy.allowWarningEntries) || eval.recommendedQuantity == null || eval.recommendedQuantity <= 0.0) {
            return cancelOrderInternal(order, "Risk re-check at fill bar $i returned ${eval.state.name}; order cancelled", dir, fillPrice, stop, target, order.quantity, eval, bar)
        }
        val frac = rules.share(bar)
        val intendedQty = minOf(order.quantity, eval.recommendedQuantity)
        if (intendedQty <= 0.0) {
            return cancelOrderInternal(order, "Zero fill quantity at bar $i", dir, fillPrice, stop, target, order.quantity, eval, bar)
        }
        val firstQty = intendedQty * frac
        val riskPerUnit = abs(fillPrice - stop)
        val riskAmount = intendedQty * riskPerUnit
        val posId = "paper_trade_${counters.trade + 1}"
        val regime = regimes.getOrNull(order.signalBarIndex) ?: "UNKNOWN"
        val newPos = PaperOpenPosition(
            id = posId,
            symbol = symbol,
            direction = dir,
            decisionId = order.decisionId,
            entrySignalIndex = order.signalBarIndex,
            entryIndex = i,
            entryTimeMs = bar.openTimeEpochMs,
            entryPrice = fillPrice,
            initialStop = stop,
            currentStop = stop,
            target = target,
            quantity = 0.0,
            intendedQty = intendedQty,
            remainingUnfilled = intendedQty,
            riskPerUnit = riskPerUnit,
            plannedRiskAmount = riskAmount,
            worstPrice = fillPrice,
            bestPrice = fillPrice,
            lastExitPrice = fillPrice,
            entryRegime = regime,
            riskStatusAtEntry = eval.state,
            templateId = templateId,
            templateVersion = templateVersion,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
            entryWhy = decisions.firstOrNull { it.id == order.decisionId }?.why ?: "Entry decision ${order.decisionId}",
            supportingEvidence = decisions.firstOrNull { it.id == order.decisionId }?.supportingEvidence ?: emptyList(),
            counterEvidence = decisions.firstOrNull { it.id == order.decisionId }?.counterEvidence ?: emptyList(),
            invalidation = decisions.firstOrNull { it.id == order.decisionId }?.invalidation ?: "Stop ${fmt(stop)}",
            entryContext = mapOf(
                "decisionId" to order.decisionId,
                "signalBarIndex" to order.signalBarIndex.toString(),
                "entryBarIndex" to i.toString(),
                "regime" to regime,
                "riskStateAtEntry" to eval.state.name,
                "riskStateAtDecision" to order.riskStatusAtDecision.name,
                "templateId" to templateId,
                "templateVersion" to templateVersion,
                "fillAssumption" to SharedExecutionResult.INTRABAR_NOTE,
            ),
        )
        position = newPos
        val fill = addEntryFill(position!!, i, rawOpen, firstQty, frac, "ENTRY_${dir.name}", order)
        // addEntryFill already reduced remainingUnfilled by the filled quantity.
        val updatedPos = position!!
        val filledQty = updatedPos.intendedQty - updatedPos.remainingUnfilled
        val updatedOrder = order.copy(
            state = if (updatedPos.remainingUnfilled > updatedPos.intendedQty * 1e-9) PaperOrderState.PARTIALLY_FILLED else PaperOrderState.FILLED,
            filledQuantity = filledQty,
            quantity = intendedQty,
            stopLoss = stop,
            takeProfit = target,
            dueBarIndex = i + 1,
        )
        replaceOrder(updatedOrder)
        pendingEntry = if (updatedOrder.state == PaperOrderState.PARTIALLY_FILLED) updatedOrder else null
        addAudit("FILL", "Simulated entry fill ${fill?.id}: qty ${fmt(filledQty)} @ ${fmt(fillPrice)} (order ${order.id}, risk ${eval.state.name}).", fill?.id)
        return EntryFillOutcome(null, updatedOrder, fill, "Entry filled at bar $i open (${updatedOrder.state.name}).")
    }

    private fun cancelOrderInternal(
        order: PaperOrder,
        reason: String,
        dir: Direction,
        entry: Double,
        stop: Double,
        target: Double,
        size: Double,
        eval: RiskEvaluation?,
        bar: Candle,
    ): EntryFillOutcome {
        val cancelled = order.copy(state = PaperOrderState.CANCELLED, reason = reason)
        replaceOrder(cancelled)
        pendingEntry = null
        val state = eval?.state ?: RiskState.UNKNOWN
        val action = if (state == RiskState.UNKNOWN) PaperDecisionAction.WAIT else PaperDecisionAction.CANCEL
        val dec = recordDecision(
            action = action,
            dir = dir, entry = entry, stop = stop, target = target, size = size, rr = ratioOrNull(entry, stop, target),
            regime = regimes.getOrNull(order.signalBarIndex) ?: "UNKNOWN",
            riskState = state,
            riskReasons = eval?.reasons?.ifEmpty { listOf(reason) } ?: listOf(reason),
            riskWarnings = eval?.warnings ?: emptyList(),
            supportingEvidence = listOf("Pending simulated order ${order.id} was not filled: $reason."),
            counterEvidence = listOf("Order may have been valid under different risk/data conditions."),
            invalidation = "No position opened; order is cancelled/rejected.",
            why = "Simulated order cancelled before/at fill: $reason",
            bar = bar, i = nextBarIndex.coerceAtMost(lastCandleIndex),
        )
        addAudit("CANCEL", "Pending simulated entry ${order.id} cancelled: $reason", dec.id)
        return EntryFillOutcome(dec, cancelled, null, reason)
    }

    private fun addEntryFill(pos: PaperOpenPosition, index: Int, rawPrice: Double, requestedQty: Double, fraction: Double, reason: String, order: PaperOrder): PaperFill? {
        val qty = requestedQty.coerceAtMost(pos.remainingUnfilled.coerceAtLeast(0.0)).coerceAtLeast(0.0)
        if (qty <= 0.0) return null
        val bd = costsAt(index, rawPrice).priceBreakdown(rawPrice, pos.direction, isEntry = true, quantity = qty)
        val commission = costs.commission(qty, bd.price)
        val newQty = pos.quantity + qty
        val avg = if (newQty > 0.0) (pos.entryPrice * pos.quantity + bd.price * qty) / newQty else bd.price
        val fill = PaperFill(
            id = nextFillId(),
            orderId = order.id,
            decisionId = order.decisionId,
            tradeId = pos.id,
            side = "ENTRY",
            price = bd.price,
            quantity = qty,
            commission = commission,
            spreadCost = bd.spreadCost,
            slippageCost = bd.slippageCost,
            atMs = candles[index].openTimeEpochMs,
            barIndex = index,
            reason = reason,
            fractionOfOrder = fraction,
        )
        fills.add(fill)
        val current = position ?: pos
        position = current.copy(
            entryPrice = avg,
            quantity = newQty,
            remainingUnfilled = (current.remainingUnfilled - qty).coerceAtLeast(0.0),
            commission = current.commission + commission,
            spreadCost = current.spreadCost + bd.spreadCost,
            slippageCost = current.slippageCost + bd.slippageCost,
            worstPrice = if (current.barsHeld == 0 && current.quantity == 0.0) avg else current.worstPrice,
            bestPrice = if (current.barsHeld == 0 && current.quantity == 0.0) avg else current.bestPrice,
            lastExitPrice = if (current.quantity == 0.0) avg else current.lastExitPrice,
            fills = current.fills + fill,
        )
        return fill
    }

    private fun closeQuantity(pos: PaperOpenPosition, index: Int, rawPrice: Double, reason: String, requestedFraction: Double, limitedByVolume: Boolean, detail: String): Boolean {
        val live = position ?: return true
        if (live.quantity <= 0.0) return true
        val fraction = if (limitedByVolume) minOf(requestedFraction, rules.share(candles[index])) else requestedFraction
        val qtyToClose = (live.quantity * fraction.coerceIn(1e-9, 1.0)).coerceAtMost(live.quantity)
        if (qtyToClose <= 0.0) return false
        val bd = costsAt(index, rawPrice).priceBreakdown(rawPrice, live.direction, isEntry = false, quantity = qtyToClose)
        val commission = costs.commission(qtyToClose, bd.price)
        val fill = PaperFill(
            id = nextFillId(),
            orderId = pendingExit?.let { "exit_${live.id}_${it.reason}" } ?: "exit_${live.id}_$reason",
            decisionId = live.decisionId,
            tradeId = live.id,
            side = "EXIT",
            price = bd.price,
            quantity = qtyToClose,
            commission = commission,
            spreadCost = bd.spreadCost,
            slippageCost = bd.slippageCost,
            atMs = candles[index].openTimeEpochMs,
            barIndex = index,
            reason = reason,
            fractionOfOrder = fraction,
        )
        fills.add(fill)
        val updated = live.copy(
            quantity = live.quantity - qtyToClose,
            realizedGross = live.realizedGross + BarRules.gain(live.direction, live.entryPrice, bd.price, qtyToClose),
            commission = live.commission + commission,
            spreadCost = live.spreadCost + bd.spreadCost,
            slippageCost = live.slippageCost + bd.slippageCost,
            lastExitPrice = bd.price,
            fills = live.fills + fill,
        )
        position = updated
        addAudit("FILL", "Simulated exit fill ${fill.id}: $reason qty ${fmt(qtyToClose)} @ ${fmt(bd.price)} (trade ${live.id}).", fill.id)
        val fullyClosed = updated.quantity <= updated.intendedQty * 1e-9
        if (fullyClosed) {
            finalizeTrade(updated.copy(quantity = 0.0), index, reason, detail)
            return true
        }
        return false
    }

    private fun finalizeTrade(pos: PaperOpenPosition, exitIndex: Int, reason: String, exitDetail: String) {
        val net = pos.realizedGross - pos.commission - pos.swapCost
        balance += net
        val maeR = if (pos.riskPerUnit > 0.0) {
            if (pos.direction == Direction.LONG) (pos.worstPrice - pos.entryPrice) / pos.riskPerUnit else (pos.entryPrice - pos.bestPrice) / pos.riskPerUnit
        } else null
        val mfeR = if (pos.riskPerUnit > 0.0) {
            if (pos.direction == Direction.LONG) (pos.bestPrice - pos.entryPrice) / pos.riskPerUnit else (pos.entryPrice - pos.worstPrice) / pos.riskPerUnit
        } else null
        val simFills = pos.fills.map { f ->
            ExecutionFill(
                index = f.barIndex, timeMs = f.atMs, price = f.price, quantity = f.quantity, side = f.side,
                commission = f.commission, spreadCost = f.spreadCost, slippageCost = f.slippageCost,
                reason = f.reason, fractionOfOrder = f.fractionOfOrder,
            )
        }
        val filledQty = pos.fills.filter { it.side == "ENTRY" }.sumOf { it.quantity }
        val actualRiskAmount = pos.riskPerUnit * filledQty
        val trade = SimulatedTrade(
            id = pos.id,
            symbol = pos.symbol,
            timeframeLabel = timeframeLabel,
            strategyId = pos.strategyId,
            strategyVersion = pos.strategyVersion,
            direction = pos.direction,
            entrySignalIndex = pos.entrySignalIndex,
            entryIndex = pos.entryIndex,
            exitIndex = exitIndex,
            entryTimeMs = pos.entryTimeMs,
            exitTimeMs = candles[exitIndex].openTimeEpochMs,
            entryPrice = pos.entryPrice,
            exitPrice = pos.lastExitPrice,
            initialStopPrice = pos.initialStop,
            finalStopPrice = pos.currentStop,
            targetPrice = pos.target,
            quantity = filledQty,
            riskPerUnit = pos.riskPerUnit,
            initialRiskAmount = actualRiskAmount,
            grossPnl = pos.realizedGross + pos.spreadCost + pos.slippageCost,
            commission = pos.commission,
            spreadCost = pos.spreadCost,
            slippageCost = pos.slippageCost,
            swapCost = pos.swapCost,
            netPnl = net,
            rMultiple = if (actualRiskAmount > 0.0) net / actualRiskAmount else 0.0,
            exitReason = reason,
            ambiguousIntrabar = pos.ambiguousIntrabar,
            intrabarAssumption = SharedExecutionResult.INTRABAR_NOTE,
            maeR = maeR,
            mfeR = mfeR,
            durationBars = (exitIndex - pos.entryIndex + 1).coerceAtLeast(1),
            entryRegime = pos.entryRegime,
            partialExited = pos.partialExitDone,
            fills = simFills,
            entryContext = pos.entryContext,
            syntheticResearchOnly = dataIsSynthetic,
            entryReason = pos.entryWhy,
            exitDetail = exitDetail,
        )
        val closed = PaperClosedTrade(
            trade = trade,
            decisionId = pos.decisionId,
            riskStatusAtEntry = pos.riskStatusAtEntry,
            templateId = pos.templateId,
            templateVersion = pos.templateVersion,
            strategyId = pos.strategyId,
            strategyVersion = pos.strategyVersion,
            supportingEvidence = pos.supportingEvidence,
            counterEvidence = pos.counterEvidence,
            invalidation = pos.invalidation,
            entryWhy = pos.entryWhy,
        )
        closedTrades.add(closed)
        counters = counters.copy(trade = counters.trade + 1, journal = counters.journal + 1)
        journal.add(
            PaperJournalEntry(
                id = "pjournal_${counters.journal}",
                tradeId = trade.id,
                decisionId = pos.decisionId,
                symbol = symbol,
                direction = trade.direction,
                entryPrice = trade.entryPrice,
                exitPrice = trade.exitPrice,
                quantity = trade.quantity,
                stopLoss = trade.initialStopPrice,
                takeProfit = trade.targetPrice,
                riskRewardRatio = ratioOrNull(trade.entryPrice, trade.initialStopPrice, trade.targetPrice),
                riskStatusAtEntry = pos.riskStatusAtEntry,
                marketRegime = pos.entryRegime,
                strategyVersion = pos.strategyVersion,
                templateVersion = "${pos.templateId}@${pos.templateVersion}",
                entryTimeMs = trade.entryTimeMs,
                exitTimeMs = trade.exitTimeMs,
                netPnl = trade.netPnl,
                rMultiple = trade.rMultiple,
                exitReason = reason,
                entryWhy = pos.entryWhy,
                supportingEvidence = pos.supportingEvidence,
                counterEvidence = pos.counterEvidence,
                invalidation = pos.invalidation,
                simulatedOnly = true,
            ),
        )
        addAudit("TRADE_CLOSED", "Simulated paper trade ${trade.id} closed: ${reason}, net ${fmt(net)} (${fmt(trade.rMultiple)}R).", trade.id)
        position = null
    }

    private fun recordDecision(
        action: PaperDecisionAction,
        dir: Direction,
        entry: Double?,
        stop: Double?,
        target: Double?,
        size: Double?,
        rr: Double?,
        regime: String,
        riskState: RiskState,
        riskReasons: List<String>,
        riskWarnings: List<String>,
        supportingEvidence: List<String>,
        counterEvidence: List<String>,
        invalidation: String,
        why: String,
        bar: Candle,
        i: Int,
    ): PaperDecision {
        val dec = PaperDecision(
            id = nextDecisionId(),
            action = action,
            timestampMs = bar.openTimeEpochMs + tfMs,
            decisionTimestampMs = bar.openTimeEpochMs + tfMs,
            symbol = symbol,
            timeframeLabel = timeframeLabel,
            direction = dir,
            entry = entry,
            stopLoss = stop,
            takeProfit = target,
            positionSize = size,
            riskRewardRatio = rr,
            marketRegime = regime,
            supportingEvidence = supportingEvidence,
            counterEvidence = counterEvidence,
            invalidation = invalidation,
            riskStatus = riskState,
            riskReasons = riskReasons,
            riskWarnings = riskWarnings,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
            templateId = templateId,
            templateVersion = templateVersion,
            why = why,
            riskPolicyVersion = riskPolicy.version,
        )
        decisions.add(dec)
        addAudit("DECISION", "${action.name} decision ${dec.id}: risk=${riskState.name}, why=${why.take(180)}", dec.id)
        return dec
    }

    private fun cancelPendingEntryOrder(reason: String) {
        val pe = pendingEntry ?: return
        if (pe.state == PaperOrderState.PENDING || pe.state == PaperOrderState.PARTIALLY_FILLED) {
            replaceOrder(pe.copy(state = PaperOrderState.CANCELLED, reason = reason))
            addAudit("CANCEL", "Pending simulated entry ${pe.id} cancelled: $reason", pe.id)
        }
        pendingEntry = null
    }

    private fun validateRestoredSnapshot(s: PaperEngineSnapshot): String? {
        if (s.schemaVersion != 1) return "unsupported schema ${s.schemaVersion}"
        if (s.accountId != accountId) return "account identity mismatch"
        if (s.strategyId != strategy.id || s.strategyVersion != strategy.version) return "strategy mismatch"
        if (s.symbol != symbol || s.timeframeLabel != timeframeLabel) return "symbol/timeframe mismatch"
        if (s.templateId != templateId || s.templateVersion != templateVersion) return "template mismatch"
        if (s.dataIsSynthetic != dataIsSynthetic) return "data source mismatch"
        if (s.account.initialEquity != initialEquity) return "initial equity mismatch"
        if (s.costs != null && s.costs != costs) return "cost model mismatch"
        if (s.positionManagement != null && s.positionManagement != positionManagement) return "position management mismatch"
        if (s.riskPolicy != null && s.riskPolicy != riskPolicy) return "risk policy mismatch"
        if (s.nextBarIndex !in 0..(lastCandleIndex + 1)) return "nextBarIndex out of range"
        if (s.startIndex !in 0..(lastCandleIndex + 1)) return "startIndex out of range"
        // Positions in the saved session are bar numbers. They mean nothing for bars of another time.
        if (s.firstBarTimeMs != null && s.firstBarTimeMs != candles.first().openTimeEpochMs) return "the bars are not the ones the session was saved with"
        s.equityCurve.lastOrNull()?.let { last ->
            if (candles.getOrNull(last.barIndex)?.openTimeEpochMs?.plus(tfMs) != last.timeMs) return "the bars are not the ones the session was saved with"
        }
        val a = s.account
        fun near(x: Double, y: Double): Boolean = abs(x - y) <= 1e-6 * maxOf(1.0, abs(x), abs(y))
        if (!a.initialEquity.isFinite() || a.initialEquity <= 0.0) return "invalid initial equity"
        if (!a.balance.isFinite() || !a.realizedPnl.isFinite() || !a.unrealizedPnl.isFinite() || !a.equity.isFinite() || !a.highWaterMark.isFinite() || !a.dailyStartEquity.isFinite() || !a.dailyPnlPct.isFinite() || !a.maxDrawdownPct.isFinite() || !a.openExposure.isFinite()) return "non-finite account value"
        if (a.openExposure < 0.0 || a.maxDrawdownPct < 0.0) return "negative account metric"
        if (a.dailyStartEquity <= 0.0) return "invalid daily start equity"
        if (a.weeklyStartEquity != null && !(a.weeklyStartEquity.isFinite() && a.weeklyStartEquity > 0.0) || (a.weeklyStartEquity == null) != (a.weeklyWeekKey == null)) return "invalid weekly start equity"
        if (!near(a.initialEquity + a.realizedPnl, a.balance)) return "balance inconsistent with realized pnl"
        if (!near(a.balance + a.unrealizedPnl, a.equity)) return "equity inconsistent with balance and unrealized pnl"
        if (a.highWaterMark + 1e-6 * maxOf(1.0, abs(a.highWaterMark), abs(a.equity)) < a.equity) return "high water mark below equity"
        if (s.counters.decision < s.decisions.size || s.counters.order < s.orders.size || s.counters.fill < s.fills.size || s.counters.trade < s.closedTrades.size || s.counters.audit < s.audit.size || s.counters.journal < s.journal.size) return "counters behind records"
        if (s.decisions.map { it.id }.toSet().size != s.decisions.size) return "duplicate decision ids"
        if (s.orders.map { it.id }.toSet().size != s.orders.size) return "duplicate order ids"
        if (s.fills.map { it.id }.toSet().size != s.fills.size) return "duplicate fill ids"
        if (s.closedTrades.map { it.trade.id }.toSet().size != s.closedTrades.size) return "duplicate trade ids"
        if (s.equityCurve.size > s.nextBarIndex) return "equity curve ahead of nextBarIndex"
        if (s.equityCurve.any { !it.equity.isFinite() || !it.balance.isFinite() || !it.unrealizedPnl.isFinite() || !it.dailyPnlPct.isFinite() || !it.drawdownPct.isFinite() }) return "non-finite equity curve"
        if (s.closedTrades.any { !it.trade.netPnl.isFinite() || !it.trade.rMultiple.isFinite() || !it.trade.quantity.isFinite() || it.trade.quantity <= 0.0 }) return "invalid closed trade"
        s.position?.let { p ->
            if (!p.quantity.isFinite() || p.quantity <= 0.0 || !p.intendedQty.isFinite() || p.intendedQty <= 0.0 || !p.entryPrice.isFinite() || p.entryPrice <= 0.0 || !p.currentStop.isFinite() || p.currentStop <= 0.0 || !p.target.isFinite() || p.target <= 0.0 || !p.riskPerUnit.isFinite() || p.riskPerUnit <= 0.0 || !p.remainingUnfilled.isFinite() || p.remainingUnfilled < 0.0) return "invalid open position"
            if (p.quantity > p.intendedQty + 1e-6 * maxOf(1.0, p.intendedQty)) return "open position quantity exceeds intended quantity"
            if (p.remainingUnfilled > p.intendedQty + 1e-6 * maxOf(1.0, p.intendedQty)) return "open position unfilled quantity exceeds intended quantity"
            if (s.nextBarIndex <= s.startIndex) return "open position without processed bar"
            val lastClose = s.nextBarIndex.takeIf { it in 1..candles.size }?.let { candles[it - 1].close } ?: return "open position missing mark bar"
            val expectedExposure = abs(p.quantity * lastClose)
            if (!expectedExposure.isFinite() || !near(a.openExposure, expectedExposure)) return "open exposure inconsistent with open position"
        }
        if (s.position == null && a.openExposure != 0.0) return "open exposure without open position"
        s.pendingEntry?.let { o ->
            if (o.state != PaperOrderState.PENDING && o.state != PaperOrderState.PARTIALLY_FILLED) return "invalid pending order state"
            if (o.direction != Direction.LONG && o.direction != Direction.SHORT) return "invalid pending order direction"
            if (!o.quantity.isFinite() || o.quantity <= 0.0 || !o.filledQuantity.isFinite() || o.filledQuantity < 0.0 || !o.referencePrice.isFinite() || o.referencePrice <= 0.0 || !o.stopLoss.isFinite() || o.stopLoss <= 0.0 || !o.takeProfit.isFinite() || o.takeProfit <= 0.0) return "invalid pending order"
            val bracketOk = if (o.direction == Direction.LONG) o.stopLoss < o.takeProfit else o.stopLoss > o.takeProfit
            if (!bracketOk) return "invalid pending order bracket"
        }
        s.pendingExit?.let { e ->
            if (e.dueIndex < 0 || e.reason.isBlank()) return "invalid pending exit"
            if (s.position == null) return "pending exit without open position"
        }
        if (s.accountId.isBlank()) return "blank account identity"
        return null
    }

    private fun baseRiskInput(
        direction: Direction,
        entry: Double,
        stop: Double,
        target: Double,
        requestedQuantity: Double?,
        markPrice: Double,
        existingExposure: Double = 0.0,
        /** When the order would be made. What the shared account lost later must not decide it. */
        atMs: Long,
    ): RiskInput {
        val equityNow = markEquity(markPrice)
        val shared = sharedRisk?.invoke(atMs)
        val dailyPctNow = if (account.dailyStartEquity > 0.0) (equityNow - account.dailyStartEquity) / account.dailyStartEquity * 100.0 else 0.0
        val drawdownNow = if (account.highWaterMark > 0.0) ((account.highWaterMark - equityNow) / account.highWaterMark * 100.0).coerceAtLeast(0.0) else 0.0
        val riskPerUnitNow = abs(entry - stop)
        val estQty = if (riskPerUnitNow.isFinite() && riskPerUnitNow > 0.0 && equityNow.isFinite() && equityNow > 0.0) {
            if (requestedQuantity == null) {
                RiskEngine.plannedNewEntryQuantity(
                    entry = entry,
                    stopLoss = stop,
                    accountEquity = equityNow,
                    maxRiskPerTradePct = riskPct,
                    maxExposurePct = riskPolicy.maxExposurePct,
                    openExposure = existingExposure,
                ) ?: ((equityNow * riskPct / 100.0) / riskPerUnitNow)
            } else {
                (equityNow * riskPct / 100.0) / riskPerUnitNow
            }
        } else 0.0
        val spreadEstimate = costs.halfSpread * 2.0 * estQty
        val slippageEstimate = entry * (costs.slippagePct / 100.0) * 2.0 * estQty
        val commissionEstimate = costs.commission(estQty, entry) * 2.0
        // One-bar swap assumption; the paper engine applies actual swap per bar held.
        val swapEstimate = costs.swapPerBar * estQty
        return RiskInput(
            symbol = symbol,
            direction = direction,
            entry = entry,
            stopLoss = stop,
            takeProfit = target,
            accountEquity = equityNow,
            requestedQuantity = requestedQuantity,
            openExposure = existingExposure,
            dailyPnlPct = shared?.dailyPnlPct ?: dailyPctNow,
            weeklyPnlPct = shared?.weeklyPnlPct ?: account.weeklyPnlPct(equityNow),
            currentDrawdownPct = shared?.drawdownPct ?: drawdownNow,
            entriesStopped = shared?.entriesStopped,
            maxRiskPerTradePct = riskPct,
            maxDailyLossPct = riskPolicy.maxDailyLossPct,
            maxWeeklyLossPct = riskPolicy.maxWeeklyLossPct,
            maxDrawdownPct = riskPolicy.maxDrawdownPct,
            maxExposurePct = riskPolicy.maxExposurePct,
            minRiskReward = maxOf(riskPolicy.minRiskReward, strategy.riskRequirements.minRiskReward),
            spreadCostEstimate = spreadEstimate,
            swapCostEstimate = swapEstimate,
            commissionCostEstimate = commissionEstimate,
            slippageCostEstimate = slippageEstimate,
            feedStatus = if (dataIsSynthetic) "SYNTHETIC" else "HISTORICAL",
            dataFresh = true,
        )
    }

    private fun markEquity(price: Double): Double {
        val pos = position ?: return balance
        val unreal = BarRules.gain(pos.direction, pos.entryPrice, price, pos.quantity)
        return balance + pos.realizedGross + unreal - pos.commission - pos.swapCost
    }

    private fun updateAccountMark(i: Int, bar: Candle, closeTimeMs: Long) {
        val eq = markEquity(bar.close)
        val hwm = maxOf(account.highWaterMark, eq)
        val dd = if (hwm > 0.0) (hwm - eq) / hwm * 100.0 else 0.0
        val dStart = account.dailyStartEquity
        val dailyPct = if (dStart > 0.0) (eq - dStart) / dStart * 100.0 else 0.0
        val pos = position
        val exposure = pos?.let { abs(it.quantity * bar.close) } ?: 0.0
        account = account.copy(
            balance = balance,
            realizedPnl = balance - initialEquity,
            unrealizedPnl = eq - balance,
            equity = eq,
            highWaterMark = hwm,
            dailyPnlPct = dailyPct,
            maxDrawdownPct = maxOf(account.maxDrawdownPct, dd),
            openExposure = exposure,
        )
        equityCurve.add(PaperEquityPoint(i, closeTimeMs, eq, balance, eq - balance, dailyPct, dd))
    }

    private fun atrSeries(period: Int): List<Double?> = atrCache.getOrPut(period) {
        IndicatorRegistry.compute("atr", IndicatorInput(candles, mapOf("period" to period.toDouble())))?.output("atr") ?: List(candles.size) { null }
    }

    private val rules = BarRules(strategy, costs, positionManagement, { candles }, ::atrSeries)

    private fun ratioOrNull(entry: Double, stop: Double, target: Double): Double? {
        val r = abs(entry - stop)
        return if (r > 0.0) abs(target - entry) / r else null
    }

    private fun currentRegime(): String = regimes.getOrNull((nextBarIndex - 1).coerceIn(0, lastCandleIndex)) ?: "UNKNOWN"

    private fun nextDecisionId(): String {
        counters = counters.copy(decision = counters.decision + 1)
        return "pdec_${counters.decision}"
    }

    private fun nextOrderId(): String {
        counters = counters.copy(order = counters.order + 1)
        return "pord_${counters.order}"
    }

    private fun nextFillId(): String {
        counters = counters.copy(fill = counters.fill + 1)
        return "pfill_${counters.fill}"
    }

    private fun nextAuditId(): String {
        counters = counters.copy(audit = counters.audit + 1)
        return "paudit_${counters.audit}"
    }

    private fun replaceOrder(updated: PaperOrder) {
        val idx = orders.indexOfFirst { it.id == updated.id }
        if (idx >= 0) orders[idx] = updated else orders.add(updated)
    }

    private fun addAudit(category: String, message: String, refId: String?) {
        audit.add(
            PaperAuditEntry(
                id = nextAuditId(),
                atMs = lastProcessedTimeMs,
                barIndex = (nextBarIndex - 1).coerceAtLeast(0),
                category = category,
                message = message,
                refId = refId,
            ),
        )
    }

    private fun persist() {
        val callback = onSnapshot ?: return
        val ok = runCatching { callback(snapshot()) }.noted("Saving paper trading").getOrDefault(false)
        if (ok) {
            lastPersistWarning = null
            warnings = warnings.filterNot { it == PERSIST_WARNING }
        } else {
            lastPersistWarning = PERSIST_WARNING
            if (warnings.none { it == PERSIST_WARNING }) warnings = warnings + PERSIST_WARNING
        }
    }

    @Synchronized
    fun summary(): PaperSessionSummary {
        val closed = closedTrades.map { it.trade }
        val wins = closed.count { it.netPnl > 0.0 }
        return PaperSessionSummary(
            symbol = symbol,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
            templateId = templateId,
            templateVersion = templateVersion,
            initialEquity = initialEquity,
            balance = account.balance,
            equity = account.equity,
            realizedPnl = account.realizedPnl,
            unrealizedPnl = account.unrealizedPnl,
            equityReturnPct = if (initialEquity > 0.0) (account.equity - initialEquity) / initialEquity * 100.0 else 0.0,
            highWaterMark = account.highWaterMark,
            maxDrawdownPct = account.maxDrawdownPct,
            dailyPnlPct = account.dailyPnlPct,
            weeklyPnlPct = account.weeklyPnlPct(),
            openExposure = account.openExposure,
            paused = paused,
            nextBarIndex = nextBarIndex,
            totalBars = candles.size,
            decisionsCount = decisions.size,
            enterDecisions = decisions.count { it.action == PaperDecisionAction.ENTER },
            waitDecisions = decisions.count { it.action == PaperDecisionAction.WAIT },
            avoidDecisions = decisions.count { it.action == PaperDecisionAction.AVOID },
            cancelDecisions = decisions.count { it.action == PaperDecisionAction.CANCEL },
            exitDecisions = decisions.count { it.action == PaperDecisionAction.EXIT },
            ordersCount = orders.size,
            fillsCount = fills.size,
            closedTradeCount = closedTrades.size,
            openPosition = position,
            winRatePct = if (closed.isEmpty()) null else wins.toDouble() / closed.size * 100.0,
            expectancyR = if (closed.isEmpty()) null else closed.sumOf { it.rMultiple } / closed.size,
            riskStatesObserved = decisions.groupingBy { it.riskStatus.name }.eachCount(),
            auditCount = audit.size,
            asOfMs = lastProcessedTimeMs.takeIf { it > 0L },
        )
    }

    @Synchronized
    fun decisionsSnapshot(): List<PaperDecision> = decisions.toList()
    @Synchronized
    fun ordersSnapshot(): List<PaperOrder> = orders.toList()
    @Synchronized
    fun fillsSnapshot(): List<PaperFill> = fills.toList()
    @Synchronized
    fun closedTradesSnapshot(): List<PaperClosedTrade> = closedTrades.toList()
    @Synchronized
    fun journalSnapshot(): List<PaperJournalEntry> = journal.toList()
    @Synchronized
    fun auditSnapshot(): List<PaperAuditEntry> = audit.toList()
    @Synchronized
    fun equityCurveSnapshot(): List<PaperEquityPoint> = equityCurve.toList()

    private fun fmt(v: Double?): String = v?.let { if (it.isNaN() || it.isInfinite()) "n/a" else PriceFormatter.text(it) } ?: "n/a"

    companion object {
        const val LOCAL_ACCOUNT_ID = "local-paper"
        /**
         * Raise it when the same bars would give other trades than before. Results of two versions are never added
         * together, and `PaperSessionRollTest` fails when the trades change without it. Version 2 asks the candles of one
         * minute what came first and uses the measured spread.
         */
        const val ENGINE_VERSION = 2
        /** The reason of an exit that the owner asked for. Such a trade says nothing about the rule. */
        const val OWNER_EXIT = "OWNER_EXIT"
        const val PERSIST_WARNING = "Paper session snapshot could not be saved; in-memory changes may not survive restart."
        const val NOTE = "Autonomous PAPER trading simulation only. No real-money trading, brokerage order routing or live execution exists in this build."
    }
}

@Serializable
data class PaperForwardResult(
    val strategyId: String,
    val strategyVersion: String,
    val symbol: String,
    val timeframeLabel: String,
    val startIndex: Int,
    val endIndex: Int,
    val barsProcessed: Int,
    val decisionCount: Int,
    val tradeCount: Int,
    val openPosition: Boolean,
    val netPnl: Double,
    val equity: Double,
    val expectancyR: Double?,
    val winRatePct: Double?,
    val maxDrawdownPct: Double,
    val riskStatesObserved: Map<String, Int>,
    val passed: Boolean,
    val verdict: String,
    val reason: String,
    val tradeIds: List<String>,
    val simulatedOnly: Boolean = true,
    val dataIsSynthetic: Boolean,
    val returnedByRiskBlock: Int,
    val note: String = PaperTradingEngine.NOTE,
)

/** Runs a bounded simulated paper-forward test on a forward slice of the synthetic series. */
object PaperForwardEvaluator {
    fun run(
        strategy: StrategyDefinition,
        series: MarketSeries,
        startIndex: Int,
        initialEquity: Double = 100_000.0,
        costs: ExecutionCosts = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.0001, slippagePct = 0.01),
        positionManagement: PositionManagement = PositionManagement(),
        riskPolicy: PaperRiskPolicy = PaperRiskPolicy(),
        templateId: String = "builtin.quant_flow",
        templateVersion: String = "v1",
        maxBars: Int = 2_000,
    ): PaperForwardResult {
        val last = series.candles.lastIndex
        val start = startIndex.coerceIn(1, max(1, last))
        val engine = PaperTradingEngine(
            strategy = strategy,
            candles = series.candles,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            timeframe = series.timeframe,
            templateId = templateId,
            templateVersion = templateVersion,
            initialEquity = initialEquity,
            costs = costs,
            positionManagement = positionManagement,
            riskPolicy = riskPolicy,
            startIndex = start,
            feedLabel = series.feedLabel,
            dataIsSynthetic = series.isSynthetic,
        )
        engine.resume()
        val processed = engine.runToEnd(maxBars = maxBars)
        val summary = engine.summary()
        val closed = engine.closedTradesSnapshot().map { it.trade }
        val blockedOrUnknown = engine.decisionsSnapshot().count { it.riskStatus == RiskState.BLOCKED || it.riskStatus == RiskState.UNKNOWN }
        val expR = if (closed.isEmpty()) null else closed.sumOf { it.rMultiple } / closed.size
        val passed = closed.isNotEmpty() && summary.equity > initialEquity && (expR ?: 0.0) > 0.0
        val verdict = if (passed) "PASSED" else "FAILED"
        val reason = when {
            processed == 0 -> "No bars processed in the forward slice."
            closed.isEmpty() -> "No closed simulated paper-forward trades were generated in the forward slice (decisions=${summary.decisionsCount}, risk-blocked/unknown decisions=$blockedOrUnknown)."
            summary.equity <= initialEquity -> "Paper-forward equity ${"%.2f".format(Locale.ROOT, summary.equity)} did not exceed initial equity ${"%.2f".format(Locale.ROOT, initialEquity)}."
            (expR ?: 0.0) <= 0.0 -> "Paper-forward expectancy R was not positive."
            else -> "Closed paper-forward trades=${closed.size}, netPnl=${"%.2f".format(Locale.ROOT, summary.realizedPnl)}, expectancyR=${"%.4f".format(Locale.ROOT, expR)}, equity=${"%.2f".format(Locale.ROOT, summary.equity)}. Synthetic simulation only."
        }
        return PaperForwardResult(
            strategyId = strategy.id,
            strategyVersion = strategy.version,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            startIndex = start,
            endIndex = (start + processed - 1).coerceAtMost(last),
            barsProcessed = processed,
            decisionCount = summary.decisionsCount,
            tradeCount = closed.size,
            openPosition = summary.openPosition != null,
            netPnl = summary.realizedPnl,
            equity = summary.equity,
            expectancyR = expR,
            winRatePct = summary.winRatePct,
            maxDrawdownPct = summary.maxDrawdownPct,
            riskStatesObserved = summary.riskStatesObserved,
            passed = passed,
            verdict = verdict,
            reason = reason,
            tradeIds = closed.map { it.id },
            dataIsSynthetic = series.isSynthetic,
            returnedByRiskBlock = blockedOrUnknown,
        )
    }
}
