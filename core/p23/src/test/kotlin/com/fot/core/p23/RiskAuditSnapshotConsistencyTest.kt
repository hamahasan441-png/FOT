package com.fot.core.p23

import com.fot.core.autonomous.ai.RiskCheck
import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.MasterTraderOrchestrator
import com.fot.core.p23.risk.RiskContext
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.RiskPolicyConfig
import com.fot.core.p23.risk.RiskRequest
import com.fot.core.p23.v4.RiskAuditBuilder
import com.fot.core.p23.v4.RiskAuditTrail
import com.fot.core.p23.v4.RiskDecisionBoundary
import com.fot.core.p23.v4.RiskEvaluationSnapshot
import com.fot.core.p23.v4.V4RiskContextResolver
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Workstream B: final risk evaluation and its Risk Audit derive from exactly one immutable
 * point-in-time snapshot (context, request, policy, timestamp).
 */
class RiskAuditSnapshotConsistencyTest {
    private val series: MarketSeries = P23TestFixtures.syntheticSeries(timeframe = Timeframe.M1, count = 120)
    private val closedAt: Long = series.candles.last().openTimeEpochMs + series.timeframe.minutes * 60_000L
    private val now: Long = closedAt + 1_000L
    private val summary by lazy { P23TestFixtures.paperSessionSummary(series, now) }
    private val request = RiskRequest("EURUSD", Direction.LONG, entry = 1.08500, stopLoss = 1.08400, takeProfit = 1.08750, requestedQuantity = 1000.0)
    private val policy = RiskPolicyConfig()

    private fun context(at: Long = now): RiskContext = V4RiskContextResolver.fromPaperSummary("EURUSD", series, summary, at)!!

    private fun snapshot(
        ctx: RiskContext? = context(),
        req: RiskRequest = request,
        pol: RiskPolicyConfig = policy,
        at: Long = now,
    ) = RiskEvaluationSnapshot(ctx, req, pol, at)

    @Test
    fun evaluationAndAuditUseTheSameImmutableSnapshotPolicyAndTimestamp() {
        val snap = snapshot()
        val decision = RiskDecisionBoundary.evaluate(snap)
        assertEquals(RiskState.PASS, decision.state)
        assertTrue(decision.allowsSimulatedEntry)
        assertTrue(decision.verifiedBinding)
        assertSame(snap.context, decision.snapshot.context)
        assertEquals(snap.evaluatedAtMs, decision.audit.evaluatedAtMs)
        assertEquals(RiskEngine.POLICY_VERSION, decision.audit.policyVersion)
        assertEquals(snap.auditFingerprint, decision.audit.contextFingerprint)
        assertEquals(RiskAuditBuilder.requestFingerprint(request), decision.audit.requestFingerprint)
        assertTrue(decision.audit.snapshotBound)
        assertTrue(decision.audit.verifyBinding(snap))
        assertTrue(decision.audit.verifyPrecedence())
        assertEquals(decision.evaluation.risk.state, decision.audit.finalState)
        assertTrue(decision.audit.assumptions.any { it == "equity=100000.0" })
        assertTrue(decision.audit.assumptions.any { it == "accountId=paper-session:EURUSD:base_trend@1.0.0" || it.startsWith("accountId=paper-session:EURUSD:") })
        assertTrue(decision.audit.assumptions.any { it.startsWith("direction=LONG") })
        assertTrue(decision.audit.assumptions.any { it == "requestedQuantity=1000.0" })
        assertTrue(decision.audit.assumptions.any { it == "auditAtMs=$now" })
        assertEquals("${series.symbol}", snap.context!!.symbol)
    }

    @Test
    fun contextProviderReturningChangingDataIsReadOncePerSnapshotAndCannotMutateAuditInputs() {
        var clock = now
        val facade = P23Facade(
            filesDir = File(System.getProperty("java.io.tmpdir"), "fot-risk-snap-" + System.nanoTime()),
            nowMs = { clock }, persist = false,
            syntheticSeries = { _, tf, limit -> P23TestFixtures.syntheticSeries(timeframe = tf, count = limit).candles },
        )
        facade.toolBackend.currentSeries = { series }
        facade.toolBackend.activePaperSummary = { summary }
        val calls = ArrayList<Int>()
        fun ctxFor(n: Int, at: Long): RiskContext {
            val base = V4RiskContextResolver.fromPaperSummary("EURUSD", series, summary, at)!!
            return base.copy(account = base.account!!.copy(accountId = "acct-$n", equity = 100_000.0 - n * 1_000.0, source = "PAPER_SESSION_ENGINE:acct-$n"))
        }
        facade.toolBackend.v4RiskContextProvider = { _, _, _, at ->
            calls.add(calls.size + 1)
            ctxFor(calls.size, at)
        }
        val decision = facade.evaluateV4PaperRiskSnapshot(
            "EURUSD", Direction.LONG, 1.085, 1.084, 1.0875, 1000.0, series = series, atMs = now, policy = policy,
        )
        assertEquals("provider must be resolved exactly once for a snapshot", 1, calls.size)
        val firstContext = ctxFor(1, now)
        assertEquals(decision.audit.contextFingerprint, RiskAuditBuilder.fingerprint(firstContext, request, policy, now))
        assertTrue(decision.audit.assumptions.contains("accountId=acct-1"))
        assertFalse(decision.audit.assumptions.contains("accountId=acct-2"))
        assertTrue(decision.audit.verifyBinding(decision.snapshot))
        assertEquals(RiskState.PASS, decision.state)
        assertTrue(decision.allowsSimulatedEntry)

        // Simulate a later context refresh: the already-built snapshot/evaluation/audit stay identical.
        val laterContext = ctxFor(2, now)
        assertNotEquals(laterContext, decision.snapshot.context)
        val reEvaluated = decision.snapshot.evaluate()
        assertEquals(decision.evaluation, reEvaluated)
        assertTrue(decision.audit.verifyBinding(decision.snapshot))
        assertEquals(decision.audit.contextFingerprint, decision.snapshot.auditFingerprint)
    }

    @Test
    fun coordinatorFinalAuditBindsTheFinalSnapshotNotTheEarlierAnalysisContext() {
        val v4Series = P23TestFixtures.syntheticSeries(timeframe = Timeframe.M1, count = 240)
        val v4Closed = v4Series.candles.last().openTimeEpochMs + v4Series.timeframe.minutes * 60_000L
        val v4Summary = P23TestFixtures.paperSessionSummary(v4Series, v4Closed + 1_000L)
        var clock = v4Closed + 100L
        val ticker: () -> Long = { clock += 1L; clock }
        val facade = P23Facade(
            filesDir = File(System.getProperty("java.io.tmpdir"), "fot-v4-audit-snap-" + System.nanoTime()),
            nowMs = ticker, persist = false,
            syntheticSeries = { _, tf, limit -> P23TestFixtures.syntheticSeries(timeframe = tf, count = limit).candles },
        )
        facade.toolBackend.currentSeries = { v4Series }
        facade.toolBackend.activePaperSummary = { v4Summary }
        val calls = ArrayList<Pair<Int, Long>>()
        facade.toolBackend.v4RiskContextProvider = { symbol, marketSeries, paperSummary, at ->
            val base = V4RiskContextResolver.fromPaperSummary(symbol, marketSeries, paperSummary, at)
            if (base == null) null else {
                val n = calls.size + 1
                calls.add(n to at)
                base.copy(account = base.account!!.copy(accountId = "acct-$n", source = "PAPER_SESSION_ENGINE:acct-$n"))
            }
        }
        val orchestrator = AutonomousOrchestrator(clock = ticker)
        val master = MasterTraderOrchestrator(facade, orchestrator, ticker, paperTradingEnabled = { true }, criticGateEnabled = true)
        val report = master.runV4Cycle(v4Series)
        assertTrue("expected several context resolutions across the cycle, got ${calls.size}", calls.size >= 2)
        val finalCall = calls.last()
        val finalAccountId = "acct-${finalCall.first}"
        // The final audit timestamp is the exact final snapshot timestamp (one captured value).
        assertEquals(finalCall.second, report.riskAudit.evaluatedAtMs)
        assertTrue(report.riskAudit.snapshotBound)
        assertTrue(report.riskAudit.requestFingerprint.isNotBlank())
        // Audit assumptions carry the final context account, never the first analysis context account.
        assertTrue(report.riskAudit.assumptions.contains("accountId=$finalAccountId"))
        assertFalse(report.riskAudit.assumptions.contains("accountId=acct-1"))
        assertEquals(report.riskAudit.evaluatedAtMs, report.evidence.first { it.evidenceId == "risk-1" }.confirmationTimestampMs)
        assertEquals(report.riskAudit.finalState, report.riskEvaluation.state)
        assertFalse(report.warnings.any { it.contains("Risk audit snapshot binding/precedence verification failed") })
        assertTrue(report.riskAudit.verifyPrecedence())
        assertEquals(report.riskAudit.finalState, report.riskEvaluation.state)
    }

    @Test
    fun policyVersionAndThresholdsAreBoundInAuditAndFingerprint() {
        val policyA = RiskPolicyConfig()
        val policyB = RiskPolicyConfig(maxRiskPerTradePct = 0.5, maxDailyLossPct = 1.5, maxDrawdownPct = 8.0, maxExposurePct = 50.0, minRiskReward = 2.0)
        val snapA = snapshot(pol = policyA)
        val snapB = snapshot(pol = policyB)
        val decisionA = RiskDecisionBoundary.evaluate(snapA)
        val decisionB = RiskDecisionBoundary.evaluate(snapB)
        assertEquals(RiskEngine.POLICY_VERSION, decisionA.audit.policyVersion)
        assertEquals(RiskEngine.POLICY_VERSION, decisionB.audit.policyVersion)
        assertNotEquals(decisionA.audit.contextFingerprint, decisionB.audit.contextFingerprint)
        assertTrue(decisionB.audit.assumptions.contains("policy=$policyB"))
        assertTrue(decisionA.audit.verifyBinding(snapA))
        assertTrue(decisionB.audit.verifyBinding(snapB))
        assertFalse(decisionB.audit.verifyBinding(snapA))
        assertFalse(decisionA.audit.verifyBinding(snapB))
    }

    @Test
    fun fingerprintChangesForEveryDecisionCriticalInputAndIsStableForIdenticalInputs() {
        val ctx = context()
        val baseSnap = snapshot(ctx)
        val baseFingerprint = baseSnap.auditFingerprint
        assertEquals("identical canonical inputs must produce the same fingerprint", baseFingerprint, snapshot(context()).auditFingerprint)
        val account = ctx.account!!
        val instrument = ctx.instrument!!
        val costs = ctx.costModel!!
        val mutations: List<Pair<String, RiskEvaluationSnapshot>> = listOf(
            "context.symbol" to snapshot(ctx.copy(symbol = "XAUUSD")),
            "context.simulationOnly" to snapshot(ctx.copy(simulationOnly = false)),
            "account.id" to snapshot(ctx.copy(account = account.copy(accountId = "other-account"))),
            "account.equity" to snapshot(ctx.copy(account = account.copy(equity = 99_000.0))),
            "account.dailyPnlPct" to snapshot(ctx.copy(account = account.copy(dailyPnlPct = -0.5))),
            "account.weeklyPnlPct" to snapshot(ctx.copy(account = account.copy(weeklyPnlPct = -0.5))),
            "account.drawdown" to snapshot(ctx.copy(account = account.copy(currentDrawdownPct = 1.0))),
            "account.openExposure" to snapshot(ctx.copy(account = account.copy(openExposure = 500.0))),
            "account.source" to snapshot(ctx.copy(account = account.copy(source = "PAPER_SESSION_ENGINE:other"))),
            "account.simulationOnly" to snapshot(ctx.copy(account = account.copy(simulationOnly = false))),
            "account.asOfMs" to snapshot(ctx.copy(account = account.copy(asOfMs = account.asOfMs!! - 500L))),
            "instrument.symbol" to snapshot(ctx.copy(instrument = instrument.copy(symbol = "XAUUSD"))),
            "instrument.tickSize" to snapshot(ctx.copy(instrument = instrument.copy(tickSize = 0.00002))),
            "instrument.quantityStep" to snapshot(ctx.copy(instrument = instrument.copy(quantityStep = 0.001))),
            "instrument.minQuantity" to snapshot(ctx.copy(instrument = instrument.copy(minQuantity = 0.01))),
            "instrument.maxQuantity" to snapshot(ctx.copy(instrument = instrument.copy(maxQuantity = 10_000.0))),
            "instrument.contractMultiplier" to snapshot(ctx.copy(instrument = instrument.copy(contractMultiplier = 2.0))),
            "instrument.assetClass" to snapshot(ctx.copy(instrument = instrument.copy(assetClass = "CRYPTO"))),
            "instrument.quoteCurrency" to snapshot(ctx.copy(instrument = instrument.copy(quoteCurrency = "EUR"))),
            "instrument.source" to snapshot(ctx.copy(instrument = instrument.copy(source = "other-spec"))),
            "instrument.verifiedAtMs" to snapshot(ctx.copy(instrument = instrument.copy(verifiedAtMs = instrument.verifiedAtMs!! - 1L))),
            "costModel.tickSize" to snapshot(ctx.copy(costModel = costs.copy(tickSize = 0.00002))),
            "costModel.source" to snapshot(ctx.copy(costModel = costs.copy(source = "other-cost"))),
            "costModel.asOfMs" to snapshot(ctx.copy(costModel = costs.copy(asOfMs = costs.asOfMs!! - 1L))),
            "costModel.costs" to snapshot(ctx.copy(costModel = costs.copy(costs = costs.costs.copy(slippagePct = 0.02)))),
            "feedStatus" to snapshot(ctx.copy(feedStatus = "HISTORICAL")),
            "dataSource" to snapshot(ctx.copy(dataSource = "PAPER_SIMULATION:other-feed")),
            "dataFresh" to snapshot(ctx.copy(dataFresh = false)),
            "lastDataAtMs" to snapshot(ctx.copy(lastDataAtMs = ctx.lastDataAtMs!! - 1L)),
            "context.evaluatedAtMs" to snapshot(ctx.copy(evaluatedAtMs = ctx.evaluatedAtMs!! - 1L)),
            "maxDataAgeMs" to snapshot(ctx.copy(maxDataAgeMs = ctx.maxDataAgeMs!! + 1L)),
            "maxAccountAgeMs" to snapshot(ctx.copy(maxAccountAgeMs = ctx.maxAccountAgeMs!! + 1L)),
            "policy" to snapshot(pol = RiskPolicyConfig(maxRiskPerTradePct = 0.9)),
            "request.symbol" to snapshot(req = request.copy(symbol = "XAUUSD")),
            "request.direction" to snapshot(req = request.copy(direction = Direction.SHORT)),
            "request.entry" to snapshot(req = request.copy(entry = 1.08501)),
            "request.stopLoss" to snapshot(req = request.copy(stopLoss = 1.08401)),
            "request.takeProfit" to snapshot(req = request.copy(takeProfit = 1.08751)),
            "request.quantity" to snapshot(req = request.copy(requestedQuantity = 1000.0001)),
            "auditAtMs" to snapshot(ctx.copy(evaluatedAtMs = now + 1L), at = now + 1L),
            "nullContext" to snapshot(ctx = null),
        )
        val seen = HashMap<String, String>()
        for ((name, snap) in mutations) {
            assertNotEquals("fingerprint must change for $name", baseFingerprint, snap.auditFingerprint)
            val duplicate = seen.put(snap.auditFingerprint, name)
            assertEquals("fingerprints for distinct mutations must differ ($name vs $duplicate)", null, duplicate)
        }
        // Null context is distinct from the base context too.
        assertEquals(baseFingerprint, snapshot(context()).auditFingerprint)
    }

    @Test
    fun auditMismatchOrInvalidProvenanceCannotProduceVerifiedPass() {
        val snap = snapshot()
        val valid = RiskDecisionBoundary.evaluate(snap)
        assertTrue(valid.allowsSimulatedEntry)
        // A valid PASS evaluation from a different context is rejected when supplied for this snapshot.
        val otherCtx = context().let { ctx -> ctx.copy(account = ctx.account!!.copy(equity = 50_000.0)) }
        val other = RiskDecisionBoundary.evaluate(snapshot(otherCtx))
        assertEquals(RiskState.PASS, other.state)
        val forged = RiskDecisionBoundary.evaluate(snap, suppliedEvaluation = other.evaluation)
        assertFalse(forged.verifiedBinding)
        assertFalse(forged.allowsSimulatedEntry)
        assertEquals(RiskState.UNKNOWN, forged.audit.finalState)
        assertTrue(forged.audit.missingInputs.contains("riskAudit.binding"))
        assertTrue(forged.audit.checks.any { it.name == "RISK_AUDIT_BINDING" && it.status == RiskState.UNKNOWN })
        assertTrue(forged.audit.reasons.any { it.startsWith("RISK_AUDIT_BINDING") })
        assertFalse(forged.audit.verifyBinding(snap))
        assertFalse(forged.audit.allowsSimulatedEntry)

        // Tampered audit fields fail binding verification.
        assertFalse(valid.audit.copy(contextFingerprint = "tampered").verifyBinding(snap))
        assertFalse(valid.audit.copy(requestFingerprint = "tampered").verifyBinding(snap))
        assertFalse(valid.audit.copy(evaluatedAtMs = now - 1L).verifyBinding(snap))
        assertFalse(valid.audit.copy(snapshotBound = false).verifyBinding(snap))
        assertFalse(valid.audit.copy(policyVersion = "other-policy").verifyBinding(snap))
        // A decision carrying a snapshot-bound audit with a tampered fingerprint can never allow entry.
        val tamperedDecision = valid.copy(audit = valid.audit.copy(contextFingerprint = "tampered"))
        assertFalse(tamperedDecision.verifiedBinding)
        assertFalse(tamperedDecision.allowsSimulatedEntry)
    }

    @Test
    fun timestampsAreDeterministicAndCoherent() {
        val first = RiskDecisionBoundary.evaluate(snapshot())
        val second = RiskDecisionBoundary.evaluate(snapshot())
        assertEquals(first.evaluation, second.evaluation)
        assertEquals(first.audit.evaluationId, second.audit.evaluationId)
        assertEquals(first.audit.contextFingerprint, second.audit.contextFingerprint)
        assertEquals(first.audit.requestFingerprint, second.audit.requestFingerprint)
        assertEquals(now, first.audit.evaluatedAtMs)
        assertEquals(now, first.snapshot.context!!.evaluatedAtMs)
        assertEquals(closedAt, first.snapshot.context!!.account!!.asOfMs)
        val shiftedNow = now + 1_000L
        val shiftedCtx = context().copy(
            evaluatedAtMs = shiftedNow,
            account = context().account!!.copy(asOfMs = shiftedNow),
            costModel = context().costModel!!.copy(asOfMs = shiftedNow),
        )
        val shifted = RiskDecisionBoundary.evaluate(snapshot(shiftedCtx, at = shiftedNow))
        assertEquals(shiftedNow, shifted.audit.evaluatedAtMs)
        assertNotEquals(first.audit.contextFingerprint, shifted.audit.contextFingerprint)
        assertTrue(shifted.audit.verifyBinding(shifted.snapshot))
    }

    @Test
    fun legacyRequestlessAuditAndOldRiskContextDecodingRemainCompatible() {
        val ctx = context()
        val eval = RiskContextEvaluator.evaluate(ctx, request, policy)
        val legacy = RiskAuditBuilder.build(eval, ctx, policy, now)
        assertFalse(legacy.snapshotBound)
        assertEquals("", legacy.requestFingerprint)
        assertEquals(RiskEngine.POLICY_VERSION, legacy.policyVersion)
        assertTrue(legacy.verifyPrecedence())
        assertTrue(legacy.allowsSimulatedEntry)
        assertFalse(legacy.verifyBinding(snapshot()))
        // Manual legacy construction with only the historical fields still compiles and behaves as before.
        val manual = RiskAuditTrail(
            evaluationId = "risk-pass-1", policyVersion = RiskEngine.POLICY_VERSION, contextFingerprint = "fp",
            contextSource = "PAPER_SESSION_ENGINE:test", dynamicContextUsed = true,
            missingInputs = emptyList(), blockers = emptyList(), assumptions = listOf("simulation only"),
            checks = listOf(RiskCheck("ALL_CHECKS", RiskState.PASS, "All supplied inputs passed.")),
            finalState = RiskState.PASS, reasons = emptyList(), warnings = emptyList(), evaluatedAtMs = now,
        )
        assertTrue(manual.allowsSimulatedEntry)
        assertFalse(manual.verifyBinding(snapshot()))
        // Additive RiskContext decoding: an older serialized context without maxAccountAgeMs still decodes (fail-closed null).
        val oldJson = """
            {"symbol":"EURUSD","feedStatus":"SYNTHETIC","dataSource":"PAPER_SIMULATION:x","dataFresh":true,
             "lastDataAtMs":$now,"evaluatedAtMs":$now,"maxDataAgeMs":180000,"simulationOnly":true}
        """.trimIndent()
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString(RiskContext.serializer(), oldJson)
        assertEquals("EURUSD", decoded.symbol)
        assertNotNull(decoded.evaluatedAtMs)
        assertEquals(null, decoded.maxAccountAgeMs)
        val decodedEval = RiskContextEvaluator.evaluate(decoded, request, policy)
        assertTrue(decodedEval.missingEvidence.contains("maxAccountAgeMs"))
        assertTrue(decodedEval.risk.state != RiskState.PASS)
    }
}
