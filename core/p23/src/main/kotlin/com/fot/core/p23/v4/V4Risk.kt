package com.fot.core.p23.v4

import com.fot.core.autonomous.ai.RiskCheck
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.paper.PaperSessionSummary
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.risk.CostModel
import com.fot.core.p23.risk.InstrumentSpec
import com.fot.core.p23.risk.RiskContext
import com.fot.core.p23.risk.RiskContextEvaluation
import com.fot.core.p23.risk.RiskFreshnessPolicy
import com.fot.core.p23.risk.RiskPolicyConfig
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

    val allowsSimulatedEntry: Boolean get() = finalState == RiskState.PASS && missingInputs.isEmpty() && blockers.isEmpty() && verifyPrecedence()
}

object RiskAuditBuilder {
    fun build(
        evaluation: RiskContextEvaluation,
        context: RiskContext?,
        policy: RiskPolicyConfig,
        atMs: Long,
        evaluationId: String = "risk-${Hashing.sha256("${context?.symbol}|${evaluation.risk.state}|${evaluation.risk.checks.size}|$atMs|${context?.account?.equity}").take(12)}",
    ): RiskAuditTrail {
        val fingerprint = Hashing.sha256(
            listOf(
                context?.symbol, context?.account?.accountId, context?.account?.equity, context?.account?.dailyPnlPct,
                context?.account?.currentDrawdownPct, context?.account?.openExposure, context?.feedStatus,
                context?.dataSource, context?.dataFresh, context?.lastDataAtMs, context?.evaluatedAtMs,
                context?.maxDataAgeMs, context?.maxAccountAgeMs, context?.account?.asOfMs,
                context?.instrument?.source, context?.costModel?.source, policy.toString(),
            ).joinToString("|"),
        )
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
        )
    }
}
