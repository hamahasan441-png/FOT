package com.fot.core.p23.v4

import com.fot.core.autonomous.ai.RiskCheck
import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.paper.PaperSessionSummary
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.risk.CostModel
import com.fot.core.p23.risk.InstrumentSpec
import com.fot.core.p23.risk.RiskContext
import com.fot.core.p23.risk.RiskContextEvaluation
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.RiskFreshnessPolicy
import com.fot.core.p23.risk.RiskPolicyConfig
import com.fot.core.p23.risk.RiskRequest
import com.fot.core.p23.risk.SimulationAccount
import com.fot.core.p23.risk.SimulationRiskContextModel

/**
 * V4 dynamic risk context. It uses the active simulated paper session for account context instead
 * of a flat default account. If no active paper session exists for the symbol, the account stays
 * null, so the deterministic Risk Engine returns UNKNOWN (never PASS). Instrument specs and costs
 * remain explicit SIMULATION_MODEL assumptions and are labelled as such.
 */
object V4RiskContextResolver {
    const val SOURCE = "V4_DYNAMIC_PAPER_CONTEXT"

    fun fromPaperSummary(
        symbol: String,
        series: MarketSeries?,
        summary: PaperSessionSummary?,
        nowMs: Long,
    ): RiskContext? {
        if (series == null) return null
        val normalized = symbol.uppercase()
        val spec: InstrumentSpec? = SimulationRiskContextModel.specFor(normalized)
        val policy = RiskFreshnessPolicy.DEFAULT
        val timeframeMinutes = series.timeframe.minutes
        val maxAge = policy.marketDataMaxAgeMs(timeframeMinutes)
        val maxAccountAge = policy.paperAccountMaxAgeMs(timeframeMinutes)
        val closedAtMs = series.candles.lastOrNull()?.let { it.openTimeEpochMs + series.timeframe.minutes * 60_000L }
        val matchingSummary = summary?.takeIf {
            it.symbol.equals(symbol, ignoreCase = true) && it.simulatedOnly && it.equity.isFinite() && it.equity > 0.0
        }
        val currentDrawdownPct = matchingSummary?.let { s ->
            if (s.highWaterMark.isFinite() && s.highWaterMark > 0.0 && s.equity.isFinite()) {
                ((s.highWaterMark - s.equity) / s.highWaterMark * 100.0).coerceAtLeast(0.0)
            } else null
        }
        val account = matchingSummary?.let { s ->
            SimulationAccount(
                accountId = "paper-session:${s.symbol}:${s.strategyId}@${s.strategyVersion}",
                equity = s.equity.takeIf { it.isFinite() && it > 0.0 },
                dailyPnlPct = s.dailyPnlPct.takeIf { it.isFinite() },
                currentDrawdownPct = currentDrawdownPct?.takeIf { it.isFinite() && it >= 0.0 },
                openExposure = s.openExposure.takeIf { it.isFinite() && it >= 0.0 },
                source = "PAPER_SESSION_ENGINE:${s.symbol}:${s.strategyId}@${s.strategyVersion}",
                simulationOnly = true,
                asOfMs = s.asOfMs?.takeIf { it > 0L },
            )
        }
        val costs = spec?.tickSize?.let { tick ->
            CostModel(
                costs = ExecutionCosts(
                    spreadTicks = 1.0,
                    tickSize = tick,
                    commissionPerUnit = 0.0,
                    commissionPerTrade = 0.0,
                    slippagePct = 0.01,
                    swapPerBar = 0.0,
                    latencyBars = 0,
                ),
                tickSize = tick,
                source = "SIMULATION_MODEL:explicit-cost-assumption",
                asOfMs = nowMs.takeIf { it > 0L },
                note = "Explicit paper-simulation cost assumption only; not observed spread, slippage or venue commission.",
            )
        }
        val feedStatus = when {
            series.candles.isEmpty() -> null
            series.isSynthetic -> "SYNTHETIC"
            else -> "HISTORICAL"
        }
        val futureBeyondTolerance = closedAtMs != null && closedAtMs - nowMs > policy.clockSkewToleranceMs
        val withinWindow = closedAtMs != null && (nowMs <= closedAtMs || nowMs - closedAtMs <= maxAge)
        val dataFresh = nowMs > 0L && closedAtMs != null && closedAtMs > 0L && !futureBeyondTolerance && withinWindow
        val assumptions = buildList {
            add("$SOURCE: account fields read from active simulated paper session when present; absent/mismatched session leaves account missing -> UNKNOWN.")
            if (summary == null) add("No active simulated paper session summary supplied; critical account context missing.")
            else if (matchingSummary == null) add("Active paper session is for ${summary.symbol} or invalid; account context for $normalized is missing.")
            else add("Paper session paused=${matchingSummary.paused}; strategy=${matchingSummary.strategyId}@${matchingSummary.strategyVersion}; account.asOfMs=${matchingSummary.asOfMs}; maxAccountAgeMs=$maxAccountAge; currentDrawdownPct derived from highWaterMark/equity; maxDrawdownPct=${matchingSummary.maxDrawdownPct}.")
            add("Instrument spec uses SIMULATION_MODEL reference contract spec; cost model is explicit simulation assumption, not live venue data.")
            add("Freshness policy: marketDataMaxAgeMs=$maxAge (3 bars × ${timeframeMinutes}m timeframe); paperAccountMaxAgeMs=$maxAccountAge; clockSkewToleranceMs=${policy.clockSkewToleranceMs}; last closed bar=$closedAtMs; dataFresh=$dataFresh.")
            add("Simulation/paper only; no real-money or broker execution exists in FOT.")
        }
        return RiskContext(
            symbol = normalized,
            account = account,
            instrument = spec,
            costModel = costs,
            feedStatus = feedStatus,
            dataSource = "PAPER_SIMULATION:${series.feedId}",
            dataFresh = dataFresh,
            lastDataAtMs = closedAtMs,
            evaluatedAtMs = nowMs.takeIf { it > 0L },
            maxDataAgeMs = maxAge,
            maxAccountAgeMs = maxAccountAge,
            simulationOnly = true,
            assumptions = assumptions,
        )
    }
}

/**
 * Immutable point-in-time risk snapshot. Context, request, policy and evaluation timestamp are
 * captured once. [evaluate] is a pure function of these values, so the final evaluation and its
 * Risk Audit can never observe a context refresh between them.
 */
data class RiskEvaluationSnapshot(
    val context: RiskContext?,
    val request: RiskRequest,
    val policy: RiskPolicyConfig,
    val evaluatedAtMs: Long,
) {
    fun evaluate(): RiskContextEvaluation = RiskContextEvaluator.evaluate(context, request, policy)

    /** Fingerprint binding context, request, policy and evaluation timestamp of this snapshot. */
    val auditFingerprint: String get() = RiskAuditBuilder.fingerprint(context, request, policy, evaluatedAtMs)
}

/** Result of the final risk boundary: one snapshot, its evaluation and the audit built from it. */
data class BoundRiskDecision(
    val snapshot: RiskEvaluationSnapshot,
    val evaluation: RiskContextEvaluation,
    val audit: RiskAuditTrail,
) {
    val state: RiskState get() = evaluation.risk.state

    /** True only when the audit was built from this exact snapshot and matches it field for field. */
    val verifiedBinding: Boolean
        get() = audit.snapshotBound && audit.verifyBinding(snapshot) && audit.finalState == evaluation.risk.state

    /** Exact PASS, complete evidence, verified precedence and verified snapshot binding. */
    val allowsSimulatedEntry: Boolean
        get() = verifiedBinding && audit.allowsSimulatedEntry && evaluation.risk.state == RiskState.PASS
}

/**
 * Authoritative final risk boundary. Evaluates and audits one immutable [RiskEvaluationSnapshot].
 * If a caller supplies an evaluation that does not equal the snapshot's own deterministic
 * evaluation, the result is marked UNKNOWN with an explicit binding failure and can never allow
 * a simulated entry.
 */
object RiskDecisionBoundary {
    fun evaluate(
        snapshot: RiskEvaluationSnapshot,
        suppliedEvaluation: RiskContextEvaluation? = null,
        evaluationId: String? = null,
    ): BoundRiskDecision {
        val expected = snapshot.evaluate()
        val evaluation = when {
            suppliedEvaluation == null -> expected
            suppliedEvaluation == expected -> expected
            else -> invalidSnapshotEvaluation(expected)
        }
        val audit = RiskAuditBuilder.buildBound(evaluation, snapshot, evaluationId)
        return BoundRiskDecision(snapshot, evaluation, audit)
    }
}

/** Idempotently degrades a mismatched evaluation to explicit UNKNOWN audit evidence. */
private fun invalidSnapshotEvaluation(expected: RiskContextEvaluation): RiskContextEvaluation {
    val bindingCheck = RiskCheck(
        "RISK_AUDIT_BINDING",
        RiskState.UNKNOWN,
        "Evaluation does not match the immutable risk snapshot; audit evidence is invalid.",
    )
    val checks = if (expected.risk.checks.any { it.name == "RISK_AUDIT_BINDING" }) expected.risk.checks else expected.risk.checks + bindingCheck
    val reasons = (expected.risk.reasons + "RISK_AUDIT_BINDING: ${bindingCheck.detail}").distinct()
    val risk = expected.risk.copy(state = RiskState.UNKNOWN, checks = checks, reasons = reasons)
    return expected.copy(
        risk = risk,
        missingEvidence = (expected.missingEvidence + "riskAudit.binding").distinct(),
        contextComplete = false,
        contextUsed = false,
    )
}

data class RiskAuditTrail(
    val evaluationId: String,
    val policyVersion: String,
    val contextFingerprint: String,
    val contextSource: String,
    val dynamicContextUsed: Boolean,
    val missingInputs: List<String>,
    val blockers: List<String>,
    val assumptions: List<String>,
    val checks: List<RiskCheck>,
    val finalState: RiskState,
    val reasons: List<String>,
    val warnings: List<String>,
    val evaluatedAtMs: Long,
    val simulationOnly: Boolean = true,
    val finalAuthority: String = "Deterministic Risk Engine has final authority. Precedence: BLOCKED > UNKNOWN > WARNING > PASS. Only exact PASS permits a simulated entry. AI cannot override or bypass.",
    /** Fingerprint of the exact request inputs bound into this audit; empty for legacy request-less audits. */
    val requestFingerprint: String = "",
    /** True only when built by [RiskAuditBuilder.buildBound] from the same immutable snapshot that was evaluated. */
    val snapshotBound: Boolean = false,
) {
    /** Recomputes precedence from checks and verifies the engine state used it exactly. */
    fun verifyPrecedence(): Boolean {
        val derived = when {
            checks.any { it.status == RiskState.BLOCKED } -> RiskState.BLOCKED
            checks.any { it.status == RiskState.UNKNOWN } -> RiskState.UNKNOWN
            checks.any { it.status == RiskState.WARNING } -> RiskState.WARNING
            else -> RiskState.PASS
        }
        return derived == finalState
    }

    /** Verifies this audit binds exactly the supplied snapshot (context, request, policy and timestamp). */
    fun verifyBinding(snapshot: RiskEvaluationSnapshot): Boolean {
        if (!snapshotBound) return false
        if (evaluatedAtMs != snapshot.evaluatedAtMs) return false
        if (policyVersion != RiskEngine.POLICY_VERSION) return false
        if (contextFingerprint != snapshot.auditFingerprint) return false
        if (requestFingerprint != RiskAuditBuilder.requestFingerprint(snapshot.request)) return false
        if (checks.any { it.name == "RISK_AUDIT_BINDING" && it.status == RiskState.UNKNOWN }) return false
        return verifyPrecedence()
    }

    val allowsSimulatedEntry: Boolean
        get() = finalState == RiskState.PASS && missingInputs.isEmpty() && blockers.isEmpty() && verifyPrecedence() &&
            (!snapshotBound || (requestFingerprint.isNotBlank() && evaluatedAtMs > 0L))
}

object RiskAuditBuilder {
    /** Fingerprint of the exact evaluated request inputs. */
    fun requestFingerprint(request: RiskRequest?): String =
        if (request == null) "" else Hashing.sha256(
            listOf(
                "symbol=${request.symbol}",
                "direction=${request.direction}",
                "entry=${request.entry}",
                "stopLoss=${request.stopLoss}",
                "takeProfit=${request.takeProfit}",
                "requestedQuantity=${request.requestedQuantity}",
            ).joinToString("|"),
        )

    /**
     * Fingerprint of every decision-critical input: Risk Engine policy version and thresholds, the
     * full risk context (account, instrument, cost model, feed, freshness window, simulation flags),
     * the exact request and the captured evaluation timestamp. Stable for identical canonical inputs.
     */
    fun fingerprint(context: RiskContext?, request: RiskRequest?, policy: RiskPolicyConfig, atMs: Long): String =
        Hashing.sha256(
            listOf(
                "policyVersion=${RiskEngine.POLICY_VERSION}",
                "policy=$policy",
                "context.symbol=${context?.symbol}",
                "context.simulationOnly=${context?.simulationOnly}",
                "account.id=${context?.account?.accountId}",
                "account.equity=${context?.account?.equity}",
                "account.dailyPnlPct=${context?.account?.dailyPnlPct}",
                "account.currentDrawdownPct=${context?.account?.currentDrawdownPct}",
                "account.openExposure=${context?.account?.openExposure}",
                "account.source=${context?.account?.source}",
                "account.simulationOnly=${context?.account?.simulationOnly}",
                "account.asOfMs=${context?.account?.asOfMs}",
                "instrument.symbol=${context?.instrument?.symbol}",
                "instrument.tickSize=${context?.instrument?.tickSize}",
                "instrument.quantityStep=${context?.instrument?.quantityStep}",
                "instrument.minQuantity=${context?.instrument?.minQuantity}",
                "instrument.maxQuantity=${context?.instrument?.maxQuantity}",
                "instrument.contractMultiplier=${context?.instrument?.contractMultiplier}",
                "instrument.assetClass=${context?.instrument?.assetClass}",
                "instrument.quoteCurrency=${context?.instrument?.quoteCurrency}",
                "instrument.source=${context?.instrument?.source}",
                "instrument.verifiedAtMs=${context?.instrument?.verifiedAtMs}",
                "costModel.tickSize=${context?.costModel?.tickSize}",
                "costModel.source=${context?.costModel?.source}",
                "costModel.asOfMs=${context?.costModel?.asOfMs}",
                "costModel.costs=${context?.costModel?.costs}",
                "feedStatus=${context?.feedStatus}",
                "dataSource=${context?.dataSource}",
                "dataFresh=${context?.dataFresh}",
                "lastDataAtMs=${context?.lastDataAtMs}",
                "evaluatedAtMs=${context?.evaluatedAtMs}",
                "maxDataAgeMs=${context?.maxDataAgeMs}",
                "maxAccountAgeMs=${context?.maxAccountAgeMs}",
                "requestFingerprint=${requestFingerprint(request)}",
                "auditAtMs=$atMs",
            ).joinToString("|"),
        )

    private fun defaultEvaluationId(evaluation: RiskContextEvaluation, context: RiskContext?, atMs: Long): String =
        "risk-${Hashing.sha256("${context?.symbol}|${evaluation.risk.state}|${evaluation.risk.checks.size}|$atMs|${context?.account?.equity}").take(12)}"

    /** Legacy context-level audit builder. Request inputs are only bound when [request] is supplied. */
    fun build(
        evaluation: RiskContextEvaluation,
        context: RiskContext?,
        policy: RiskPolicyConfig,
        atMs: Long,
        evaluationId: String = defaultEvaluationId(evaluation, context, atMs),
        request: RiskRequest? = null,
    ): RiskAuditTrail = buildInternal(evaluation, context, request, policy, atMs, evaluationId, snapshotBound = false)

    /**
     * Builds an audit bound to one immutable snapshot. If [evaluation] is not exactly the
     * snapshot's own deterministic evaluation, the audit records UNKNOWN invalid binding evidence
     * and can never allow a simulated entry.
     */
    fun buildBound(
        evaluation: RiskContextEvaluation,
        snapshot: RiskEvaluationSnapshot,
        evaluationId: String? = null,
    ): RiskAuditTrail {
        val expected = snapshot.evaluate()
        val effective = if (evaluation == expected) evaluation else invalidSnapshotEvaluation(expected)
        val id = evaluationId ?: defaultEvaluationId(effective, snapshot.context, snapshot.evaluatedAtMs)
        return buildInternal(effective, snapshot.context, snapshot.request, snapshot.policy, snapshot.evaluatedAtMs, id, snapshotBound = true)
    }

    private fun buildInternal(
        evaluation: RiskContextEvaluation,
        context: RiskContext?,
        request: RiskRequest?,
        policy: RiskPolicyConfig,
        atMs: Long,
        evaluationId: String,
        snapshotBound: Boolean,
    ): RiskAuditTrail {
        val fingerprint = fingerprint(context, request, policy, atMs)
        val inputValues = buildList {
            add("symbol=${context?.symbol ?: "missing"}")
            add("accountId=${context?.account?.accountId ?: "missing"}")
            add("equity=${context?.account?.equity ?: "missing"}")
            add("dailyPnlPct=${context?.account?.dailyPnlPct ?: "missing"}")
            add("currentDrawdownPct=${context?.account?.currentDrawdownPct ?: "missing"}")
            add("openExposure=${context?.account?.openExposure ?: "missing"}")
            add("accountAsOfMs=${context?.account?.asOfMs ?: "missing"}")
            add("feedStatus=${context?.feedStatus ?: "missing"}")
            add("dataFresh=${context?.dataFresh ?: "missing"}")
            add("maxDataAgeMs=${context?.maxDataAgeMs ?: "missing"}")
            add("maxAccountAgeMs=${context?.maxAccountAgeMs ?: "missing"}")
            add("instrumentSource=${context?.instrument?.source ?: "missing"}")
            add("costModelSource=${context?.costModel?.source ?: "missing"}")
            add("policy=$policy")
            add("policyVersion=${RiskEngine.POLICY_VERSION}")
            add("auditAtMs=$atMs")
            if (request != null) {
                add("requestSymbol=${request.symbol}")
                add("direction=${request.direction}")
                add("entry=${request.entry}")
                add("stopLoss=${request.stopLoss}")
                add("takeProfit=${request.takeProfit}")
                add("requestedQuantity=${request.requestedQuantity}")
            }
        }
        return RiskAuditTrail(
            evaluationId = evaluationId,
            policyVersion = evaluation.risk.policyVersion,
            contextFingerprint = fingerprint,
            contextSource = evaluation.contextSource,
            dynamicContextUsed = evaluation.contextSource.contains("PAPER_SESSION_ENGINE") || evaluation.contextSource.contains(V4RiskContextResolver.SOURCE),
            missingInputs = evaluation.missingEvidence,
            blockers = evaluation.blockers,
            assumptions = (evaluation.assumptions + inputValues).distinct(),
            checks = evaluation.risk.checks,
            finalState = evaluation.risk.state,
            reasons = evaluation.risk.reasons,
            warnings = evaluation.risk.warnings,
            evaluatedAtMs = atMs,
            requestFingerprint = requestFingerprint(request),
            snapshotBound = snapshotBound,
        )
    }
}
