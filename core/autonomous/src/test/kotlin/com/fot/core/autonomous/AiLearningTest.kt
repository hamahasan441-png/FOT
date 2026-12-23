// V5 R07: these tests predate HumanConfirmation and keep exercising the deprecated code-supplied phrase
// path (still accepted only behind the LegacyPhraseConfirmation opt-in, which production code may not use).
@file:OptIn(com.fot.core.autonomous.evolution.LegacyPhraseConfirmation::class)
@file:Suppress("DEPRECATION")

package com.fot.core.autonomous

import com.fot.core.autonomous.ai.AdversarialCriticEngine
import com.fot.core.autonomous.ai.AiIntelligenceEngine
import com.fot.core.autonomous.ai.AiRole
import com.fot.core.autonomous.ai.AiTaskInput
import com.fot.core.autonomous.ai.CriticProposal
import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.evolution.ContinuousLearningPipeline
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.LearningCycleRequest
import com.fot.core.autonomous.evolution.LearningStore
import com.fot.core.autonomous.evolution.LearningStoreResult
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionFill
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WindowMode
import com.fot.core.autonomous.research.CriterionCheck
import com.fot.core.autonomous.research.ExperimentAppendResult
import com.fot.core.autonomous.research.ExperimentRecord
import com.fot.core.autonomous.research.FailureIntelligence
import com.fot.core.autonomous.research.FailureTradeContext
import com.fot.core.autonomous.research.FailureType
import com.fot.core.autonomous.research.HypothesisEngine
import com.fot.core.autonomous.research.HypothesisResearchContext
import com.fot.core.autonomous.research.HypothesisResult
import com.fot.core.autonomous.research.HypothesisTemplates
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.research.SuccessContext
import com.fot.core.autonomous.research.SuccessIntelligence
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.OwnerApproval
import com.fot.core.strategy.model.StrategyDefinition
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiLearningTest {
    private val now = P22TestFixtures.AS_OF

    private fun winTrade(
        id: String,
        netPnl: Double = 120.0,
        rMultiple: Double = 1.2,
        mfeR: Double = 1.2,
        maeR: Double = -0.2,
        regime: String = "TRENDING_UP",
        exitReason: String = "TAKE_PROFIT",
        commission: Double = 0.0,
        spread: Double = 0.0,
        slippage: Double = 0.0,
    ): SimulatedTrade {
        val gross = netPnl + commission + spread + slippage
        return SimulatedTrade(
            id = id,
            symbol = "EURUSD",
            timeframeLabel = "1H",
            strategyId = "test.exec.simple",
            strategyVersion = "1.0.0",
            direction = Direction.LONG,
            entrySignalIndex = 10,
            entryIndex = 11,
            exitIndex = 15,
            entryTimeMs = P22TestFixtures.BASE_TIME + 11 * P22TestFixtures.HOUR_MS,
            exitTimeMs = P22TestFixtures.BASE_TIME + 15 * P22TestFixtures.HOUR_MS,
            entryPrice = 100.0,
            exitPrice = 102.4,
            initialStopPrice = 98.0,
            finalStopPrice = 98.0,
            targetPrice = 102.4,
            quantity = 50.0,
            riskPerUnit = 2.0,
            initialRiskAmount = 100.0,
            grossPnl = gross,
            commission = commission,
            spreadCost = spread,
            slippageCost = slippage,
            swapCost = 0.0,
            netPnl = netPnl,
            rMultiple = rMultiple,
            exitReason = exitReason,
            ambiguousIntrabar = false,
            intrabarAssumption = SharedExecutionResult.INTRABAR_NOTE,
            maeR = maeR,
            mfeR = mfeR,
            durationBars = 5,
            entryRegime = regime,
            partialExited = false,
            fills = listOf(
                ExecutionFill(11, 0L, 100.0, 50.0, "ENTRY", 0.0, 0.0, 0.0, "ENTRY_LONG", 1.0),
                ExecutionFill(15, 0L, 102.4, 50.0, "EXIT", 0.0, 0.0, 0.0, exitReason, 1.0),
            ),
            syntheticResearchOnly = true,
            entryReason = "Test entry signal.",
            exitDetail = "Test exit.",
        )
    }

    @Test fun all_eleven_hypothesis_templates_have_complete_frozen_schema() {
        assertEquals(11, HypothesisTemplates.all.size)
        val ids = HypothesisTemplates.all.map { it.templateId }
        assertEquals(11, ids.distinct().size)
        HypothesisTemplates.all.forEach { t ->
            val h = HypothesisTemplates.toHypothesis(t, now)
            assertTrue(h.id.isNotBlank())
            assertTrue(h.templateId.isNotBlank())
            assertTrue("research question", h.researchQuestion.isNotBlank())
            assertTrue("proposed explanation", h.proposedExplanation.isNotBlank())
            assertTrue("expected measurable effect", h.expectedMeasurableEffect.isNotBlank())
            assertTrue("required datasets", h.requiredDatasets.isNotEmpty() && h.requiredDatasets.all { it.isNotBlank() })
            assertTrue("strategy configurations", h.strategyConfigurations.isNotEmpty() && h.strategyConfigurations.all { it.isNotBlank() })
            assertTrue("template configurations", h.templateConfigurations.isNotEmpty() && h.templateConfigurations.all { it.isNotBlank() })
            assertTrue("baseline comparison", h.baselineComparison.isNotBlank())
            assertTrue("testing methodology", h.testingMethodology.isNotBlank())
            assertTrue("acceptance criteria", h.acceptanceCriteria.isNotEmpty() && h.acceptanceCriteria.none { it.isBlank() })
            assertTrue("rejection criteria", h.rejectionCriteria.isNotEmpty() && h.rejectionCriteria.none { it.isBlank() })
            assertTrue("limitations", h.limitations.isNotEmpty())
            assertTrue("reproducible ref", h.reproducibleExperimentRef.isNotBlank())
            assertTrue(h.plannedExperimentId.isNotBlank())
            assertTrue(h.createdAtEpochMs > 0L)
            assertTrue("hypotheses must be frozen before validation", h.frozenBeforeValidation)
            assertTrue(h.syntheticResearchOnly)
        }
        // toHypothesis never shares mutable state and returns deterministic ids per template.
        assertEquals(HypothesisTemplates.toHypothesis(HypothesisTemplates.all.first(), now), HypothesisTemplates.toHypothesis(HypothesisTemplates.all.first(), now))
    }

    @Test fun learning_store_enforces_immutable_hypotheses_results_and_persists() {
        val dir = P22TestFixtures.tempDir()
        val file = java.io.File(dir, "learning.json")
        val store = LearningStore(file) { now }
        val h = HypothesisTemplates.toHypothesis(HypothesisTemplates.all.first(), now)
        val queued = store.enqueueHypothesis(h)
        assertTrue(queued is LearningStoreResult.Ok)
        assertEquals(1, store.count(com.fot.core.autonomous.evolution.LearningSection.HYPOTHESIS_QUEUE))

        val changed = h.copy(researchQuestion = "Silently changed question after validation")
        val reject = store.saveHypothesis(changed)
        assertTrue(reject is LearningStoreResult.Error)
        assertEquals("HYPOTHESIS_IMMUTABLE", (reject as LearningStoreResult.Error).code)
        assertEquals(h, store.hypothesis(h.id))

        val result = HypothesisResult(
            hypothesisId = h.id,
            experimentId = "exp-test-1",
            verdict = "ACCEPTED",
            summary = "Test result",
            metrics = mapOf("candidate.trades" to 4.0),
            acceptanceChecks = listOf(CriterionCheck(h.acceptanceCriteria.first(), true, "evidence", "ACCEPTANCE")),
            rejectionChecks = emptyList(),
            evidenceExperimentIds = listOf("exp-test-1"),
            alternativeExplanations = listOf("noise"),
            limitations = listOf("synthetic only"),
            remainingUncertainty = listOf("small sample"),
            reproducibleExperimentRef = "exp://exp-test-1",
            completedAtEpochMs = now,
        )
        assertTrue(store.saveResult(result) is LearningStoreResult.OkResult)
        assertEquals(result, store.result(h.id))
        val changedResult = result.copy(summary = "Different summary after seeing data")
        val resReject = store.saveResult(changedResult)
        assertTrue(resReject is LearningStoreResult.Error)
        assertEquals("RESULT_IMMUTABLE", (resReject as LearningStoreResult.Error).code)
        assertEquals(result, store.result(h.id))

        // Persistence across restart.
        val reloaded = LearningStore(file) { now }
        assertEquals(store.allRecords(), reloaded.allRecords())
        assertEquals(store.allHypotheses(), reloaded.allHypotheses())
        assertEquals(store.allResults(), reloaded.allResults())
        assertNull(reloaded.lastLoadWarning)

        // A corrupt file loses the last save only, and says so.
        file.writeText("{ not valid json")
        val recovered = LearningStore(file) { now }
        assertTrue(recovered.lastLoadWarning!!.contains("before the last save"))
        assertEquals(store.allHypotheses(), recovered.allHypotheses())
        assertTrue(recovered.allRecords().isNotEmpty() && store.allRecords().containsAll(recovered.allRecords()))

        // Without any readable state it falls back with a warning, never with fabricated records.
        File(file.path + ".bak").writeText("{ not valid json")
        val corrupt = LearningStore(file) { now }
        assertNotNull(corrupt.lastLoadWarning)
        assertTrue(corrupt.allRecords().isEmpty())
        assertTrue(corrupt.counts().values.all { it == 0 })
    }

    @Test fun experiment_records_are_append_only_hashed_and_persisted() {
        val dir = P22TestFixtures.tempDir()
        val expFile = java.io.File(dir, "experiments.json")
        val store = ImmutableExperimentStore(expFile) { now }
        val template = HypothesisTemplates.byId("sweep_displacement_quality")!!
        val h = HypothesisTemplates.toHypothesis(template, now)
        val series = P22TestFixtures.series(Timeframe.H1, 200)
        val cfg = WalkForwardConfig(
            mode = WindowMode.ROLLING,
            inSampleBars = 100,
            testBars = 30,
            trainValidationRatios = listOf(0.7),
            warmUpBars = 50,
            minTrades = 1,
            minEvaluatedWindows = 1,
            maxDrawdownConstraintPct = 30.0,
            monteCarloRuns = 8,
            monteCarloSeed = 5L,
        )
        val engine = HypothesisEngine(store) { now }
        val context = HypothesisResearchContext(
            primarySeries = series,
            initialEquity = 100_000.0,
            costs = P22TestFixtures.realisticCosts(),
            wfoConfig = cfg,
            generatedAtEpochMs = now,
        )
        val outcome = engine.runExperiment(h, context)
        val record = outcome.record
        assertTrue(outcome.appendedNewRecord)
        assertFalse(outcome.wasAlreadyRecorded)
        assertTrue(record.experimentId.startsWith("exp-sweep-displacement-quality-v1-"))
        assertEquals(h.id, record.hypothesisId)
        assertEquals(series.symbol, record.datasets.first().symbol)
        assertTrue(record.acceptanceCriteria.isNotEmpty())
        assertTrue(record.acceptanceChecks.isNotEmpty())
        assertEquals(record.acceptanceCriteria.size, record.acceptanceChecks.size)
        assertTrue(record.reproducibleRef.startsWith("exp://"))
        assertTrue(record.lookAheadGuard)
        assertTrue(record.syntheticResearchOnly)
        assertTrue("record hash must be a SHA-256 hex digest", Regex("^[0-9a-f]{64}$").matches(record.recordHash))
        assertTrue(record.verdict in setOf("ACCEPTED", "REJECTED", "INCONCLUSIVE"))
        assertTrue(record.summary.isNotBlank())
        assertTrue(outcome.result.acceptanceChecks.isNotEmpty())
        assertEquals(record.experimentId, outcome.result.experimentId)
        assertTrue(outcome.result.limitations.isNotEmpty())
        assertTrue(outcome.result.remainingUncertainty.isNotEmpty())

        // Re-running the identical experiment returns the existing record; nothing is duplicated or edited.
        val again = engine.runExperiment(h, context)
        assertTrue(again.wasAlreadyRecorded)
        assertFalse(again.appendedNewRecord)
        assertEquals(record, again.record)
        assertEquals(record.recordHash, again.record.recordHash)
        assertEquals(1, store.all().size)

        // A modified record with the same id must be refused.
        val tampered = record.copy(summary = "Edited after the fact")
        val denied = store.append(tampered)
        assertTrue(denied is ExperimentAppendResult.Rejected)
        assertEquals(record, store.find(record.experimentId))

        // Persistence and hash integrity check.
        val reloaded = ImmutableExperimentStore(expFile) { now }
        assertEquals(1, reloaded.all().size)
        assertEquals(record.recordHash, reloaded.find(record.experimentId)?.recordHash)
        assertEquals(0, reloaded.hashIntegrityIssues)
    }

    @Test fun ai_engine_has_23_bounded_roles_with_typed_errors_and_no_external_provider() {
        val engine = AiIntelligenceEngine()
        assertEquals(23, AiRole.entries.size)
        assertEquals(AiIntelligenceEngine.ROLES_EXPECTED, AiRole.entries.size)
        assertEquals(23, AiRole.entries.map { it.title }.distinct().size)
        assertEquals("NOT CONFIGURED", engine.externalProviderStatus)
        assertTrue(engine.capabilitySummary().contains("NOT CONFIGURED"))
        assertTrue(engine.capabilitySummary().contains("23"))
        AiRole.entries.forEach { role ->
            assertTrue(role.responsibility.isNotBlank())
            assertTrue("role ${role.name} needs evidence requirements", role.evidenceRequirements.isNotEmpty())
        }

        // Missing evidence must produce a typed ERROR, never a fabricated answer.
        for (role in AiRole.entries) {
            val out = engine.execute(AiTaskInput(role = role, symbol = "EURUSD", timeframeLabel = "1H", request = "test"))
            assertEquals("role ${role.name} without evidence must ERROR", "ERROR", out.status)
            assertEquals("MISSING_REQUIRED_EVIDENCE", out.errorCode)
            assertTrue(out.requiresMoreEvidence)
            assertFalse(out.usedExternalModel)
            assertTrue(out.deterministicEngine)
        }

        // External-data roles are NOT_CONFIGURED even when their local evidence keys are filled.
        val orderFlow = engine.execute(
            AiTaskInput(
                role = AiRole.ORDER_FLOW_AI,
                symbol = "EURUSD",
                timeframeLabel = "1H",
                request = "order flow",
                payload = mapOf("market_observation" to "synthetic observation", "order_flow_data" to "no provider"),
            ),
        )
        assertEquals("NOT_CONFIGURED", orderFlow.status)
        assertEquals("CAPABILITY_NOT_CONFIGURED", orderFlow.errorCode)
        assertNotNull(orderFlow.uncertainty.firstOrNull { it.contains("order-flow") || it.contains("centralized order book") })
        val macro = engine.execute(
            AiTaskInput(
                role = AiRole.MACRO_INTELLIGENCE_AI,
                symbol = "EURUSD",
                timeframeLabel = "1H",
                request = "macro",
                payload = mapOf("market_observation" to "synthetic observation", "macro_data" to "no provider"),
            ),
        )
        assertEquals("NOT_CONFIGURED", macro.status)

        // buildInput records NOT_CONFIGURED for external roles; buildInput does not invent missing evidence.
        val built = engine.buildInput(AiRole.ORDER_FLOW_AI, "EURUSD", "1H", "x", mapOf("market_observation" to "y", "order_flow_data" to "z"))
        assertEquals("NOT_CONFIGURED", built.payload["dataCapability"])
        val built2 = engine.buildInput(AiRole.MARKET_PERCEPTION_AI, "EURUSD", "1H", "x", mapOf("market_observation" to "y"))
        assertFalse(built2.payload.containsKey("dataCapability"))
        assertFalse(built2.payload.containsKey("structure_evidence"))

        // Final Decision Engine can never promote a strategy.
        val promote = engine.execute(
            AiTaskInput(
                role = AiRole.FINAL_DECISION_ENGINE,
                symbol = "EURUSD",
                timeframeLabel = "1H",
                request = "promote",
                payload = mapOf(
                    "risk_evaluation" to "PASS",
                    "critic_review" to "APPROVE",
                    "market_observation" to "trend up",
                    "action" to "PROMOTE_STRATEGY",
                ),
            ),
        )
        assertEquals("DEFERRED_TO_HUMAN_APPROVAL", promote.status)
        assertEquals("HUMAN_APPROVAL_REQUIRED", promote.errorCode)
        assertTrue(promote.summary.contains("HUMAN_APPROVAL"))

        // UNKNOWN risk waits; BLOCKED avoids; PASS + APPROVE only enters simulated paper.
        fun finalDecision(risk: String, critic: String) = engine.execute(
            AiTaskInput(
                role = AiRole.FINAL_DECISION_ENGINE,
                symbol = "EURUSD",
                timeframeLabel = "1H",
                request = "paper decision",
                payload = mapOf(
                    "risk_evaluation" to risk,
                    "critic_review" to critic,
                    "market_observation" to "observed",
                    "risk_state" to risk,
                    "critic_verdict" to critic,
                    "action" to "PAPER_DECISION",
                ),
            ),
        )
        assertTrue(finalDecision("UNKNOWN", "APPROVE").summary.contains("WAIT_UNKNOWN_RISK"))
        assertTrue(finalDecision("BLOCKED", "APPROVE").summary.contains("AVOID_BLOCKED"))
        assertTrue(finalDecision("PASS", "REJECT").summary.contains("WAIT_CRITIC_REJECTED"))
        assertTrue(finalDecision("PASS", "APPROVE").summary.contains("ENTER_SIMULATED_PAPER"))
        assertTrue(finalDecision("WARNING", "APPROVE").summary.contains("WARNING_REQUIRES_POLICY_OPT_IN"))
        assertTrue(finalDecision("PASS", "APPROVE").warnings.any { it.contains("No brokerage order", ignoreCase = true) })

        // Logs are bounded and recorded for every execution.
        val logs = engine.logsSnapshot()
        assertTrue(logs.isNotEmpty())
        assertTrue(logs.size <= 300)
        assertTrue(logs.all { !it.externalModelUsed })
    }

    @Test fun adversarial_critic_rejects_missing_evidence_and_accepts_only_complete_evidence() {
        val weak = CriticProposal(proposalId = "p1", subject = "Weak candidate")
        val weakReview = AdversarialCriticEngine.review(weak)
        assertEquals("REJECT", weakReview.verdict)
        assertTrue(weakReview.blockingFailures.isNotEmpty())
        assertTrue(weakReview.challenges.size >= 8)
        assertFalse(weakReview.usedExternalModel)
        assertTrue(weakReview.independentDeterministicReview)
        assertTrue(weakReview.challenges.any { it.id == "C1_SAMPLE_SIZE" && !it.passed })

        val strong = CriticProposal(
            proposalId = "p2",
            subject = "Strong candidate",
            hypothesisVerdict = "ACCEPTED",
            fullPeriodExpectancyR = 0.20,
            oosTestWindows = 2,
            oosTestTrades = 5,
            oosExpectancyR = 0.15,
            oosProfitFactor = 1.6,
            oosMaxDrawdownPct = 8.0,
            maxDrawdownConstraintPct = 30.0,
            overfitWarning = false,
            lookAheadGuard = true,
            costsModelled = true,
            alternativeExplanations = listOf("noise", "regime shift"),
            evidenceRefs = listOf("exp-1", "bt-1", "risk-1"),
            riskReviewState = "PASS",
        )
        val strongReview = AdversarialCriticEngine.review(strong)
        assertEquals("APPROVE", strongReview.verdict)
        assertTrue(strongReview.blockingFailures.isEmpty())
        assertTrue(strongReview.conditions.any { it.contains("HUMAN_APPROVAL") })
        assertTrue(strongReview.summary.contains("NOT CONFIGURED"))

        // A poor OOS result or risk warning blocks approval even when everything else is complete.
        val badOos = AdversarialCriticEngine.review(strong.copy(oosExpectancyR = -0.1))
        assertEquals("REJECT", badOos.verdict)
        assertTrue(badOos.blockingFailures.contains("C2_OOS_SURVIVAL"))
        val warningRisk = AdversarialCriticEngine.review(strong.copy(riskReviewState = "WARNING"))
        assertEquals("REJECT", warningRisk.verdict)
        assertTrue(warningRisk.blockingFailures.contains("C8_RISK_REVIEW"))
        val overfit = AdversarialCriticEngine.review(strong.copy(overfitWarning = true))
        assertEquals("REJECT", overfit.verdict)
        assertTrue(overfit.blockingFailures.contains("C3_OVERFIT_DEGRADATION"))
    }

    @Test fun risk_engine_precedence_unknown_never_pass_and_blocks_unsafe_trades() {
        // UNKNOWN on missing data; never PASS.
        val empty = RiskEngine.evaluate(RiskInput())
        assertEquals(RiskState.UNKNOWN, empty.state)
        assertFalse(empty.isPass)
        assertFalse(empty.unknownTreatedAsPass)
        assertFalse(empty.approvedForSimulatedPaper)
        assertNull(empty.recommendedQuantity)

        val validInput = RiskInput(
            symbol = "EURUSD",
            direction = Direction.LONG,
            entry = 100.0,
            stopLoss = 98.0,
            takeProfit = 104.0,
            accountEquity = 100_000.0,
            maxRiskPerTradePct = 1.0,
            maxDailyLossPct = 2.0,
            maxDrawdownPct = 10.0,
            maxExposurePct = 1_000.0,
            minRiskReward = 1.5,
            feedStatus = "SYNTHETIC",
            dataFresh = true,
        )
        val valid = RiskEngine.evaluate(validInput)
        assertEquals(RiskState.PASS, valid.state)
        assertTrue(valid.isPass)
        assertEquals(2.0, valid.riskRewardRatio!!, 1e-9)
        assertEquals(1000.0, valid.riskAmount!!, 1e-9)
        assertEquals(2.0, valid.riskPerUnit!!, 1e-9)
        // recommended quantity = budget / riskPerUnit = 1000 / 2 = 500.
        assertEquals(500.0, valid.recommendedQuantity!!, 1e-9)
        assertTrue(valid.checks.isNotEmpty())

        // Stale data -> UNKNOWN, never PASS.
        val stale = RiskEngine.evaluate(validInput.copy(dataFresh = false))
        assertEquals(RiskState.UNKNOWN, stale.state)
        assertFalse(stale.isPass)
        // Unknown feed -> UNKNOWN.
        val unknownFeed = RiskEngine.evaluate(validInput.copy(feedStatus = "UNKNOWN"))
        assertEquals(RiskState.UNKNOWN, unknownFeed.state)
        // Invalid bracket -> BLOCKED.
        assertEquals(RiskState.BLOCKED, RiskEngine.evaluate(validInput.copy(stopLoss = 101.0)).state)
        assertEquals(RiskState.BLOCKED, RiskEngine.evaluate(validInput.copy(takeProfit = 101.0)).state)
        // Minimum R/R -> BLOCKED.
        val lowRr = RiskEngine.evaluate(validInput.copy(takeProfit = 102.0))
        assertEquals(RiskState.BLOCKED, lowRr.state)
        assertTrue(lowRr.reasons.any { it.contains("MIN_RISK_REWARD") })
        // Requested quantity risk over budget -> BLOCKED.
        val tooBig = RiskEngine.evaluate(validInput.copy(requestedQuantity = 1000.0))
        assertEquals(RiskState.BLOCKED, tooBig.state)
        assertTrue(tooBig.reasons.any { it.contains("MAX_RISK_PER_TRADE") })
        // Daily loss limit -> BLOCKED; near limit -> WARNING.
        assertEquals(RiskState.BLOCKED, RiskEngine.evaluate(validInput.copy(dailyPnlPct = -2.0)).state)
        assertEquals(RiskState.WARNING, RiskEngine.evaluate(validInput.copy(dailyPnlPct = -1.7)).state)
        // Drawdown limit -> BLOCKED.
        assertEquals(RiskState.BLOCKED, RiskEngine.evaluate(validInput.copy(currentDrawdownPct = 10.0)).state)
        // Costs >= expected reward -> BLOCKED.
        val costBlocked = RiskEngine.evaluate(validInput.copy(spreadCostEstimate = 5000.0))
        assertEquals(RiskState.BLOCKED, costBlocked.state)
        // Precedence: BLOCKED beats UNKNOWN when both apply.
        val both = RiskEngine.evaluate(validInput.copy(dataFresh = false, stopLoss = 101.0))
        assertEquals(RiskState.BLOCKED, both.state)
        // Warning case: exposure between 80% and 100% of the configured limit.
        val warningExposure = validInput.copy(requestedQuantity = 500.0, maxExposurePct = 10_500.0, maxRiskPerTradePct = 1.0)
        // notional = 500 * 100 = 50,000 => 50% of 100k; not warning with 10,500 limit. Construct a deterministic warning via near daily loss:
        assertEquals(RiskState.WARNING, RiskEngine.evaluate(warningExposure.copy(dailyPnlPct = -1.7)).state)
        assertTrue(RiskEngine.POLICY_VERSION.isNotBlank())
    }

    @Test fun failure_intelligence_classifies_losses_and_stays_honest_about_root_cause() {
        assertEquals(16, FailureType.entries.size)
        assertEquals(16, FailureType.entries.map { it.label }.distinct().size)
        val candles = P22TestFixtures.series(Timeframe.H1, 80).candles
        val ctx = FailureTradeContext(
            symbol = "EURUSD",
            timeframeLabel = "1H",
            candles = candles,
            experimentId = "exp-x",
            hypothesisId = "hyp-x",
            generatedAtEpochMs = now,
            syntheticResearchOnly = true,
        )

        // Clean winning trade: no failure rule fires; system explicitly says root cause unknown.
        val cleanWin = winTrade("clean-win", netPnl = 120.0, rMultiple = 1.2, mfeR = 1.2, maeR = -0.2)
        val cleanReport = FailureIntelligence.analyzeTrade(cleanWin, ctx)
        assertTrue(cleanReport.findings.isEmpty())
        assertTrue(cleanReport.rootCauseConclusion.startsWith("Root cause unknown"))
        assertTrue(cleanReport.summary.contains("Root cause unknown"))
        assertTrue(cleanReport.methodNote.contains("never claims causation", ignoreCase = true))

        // Loss with costs turning a gross winner into a net loser -> EXCESSIVE_COSTS with deterministic evidence conclusion.
        val costLoss = winTrade(
            "cost-loss",
            netPnl = -40.0,
            rMultiple = -0.4,
            mfeR = 0.4,
            maeR = -0.5,
            exitReason = "STOP_LOSS",
            commission = 40.0,
            spread = 5.0,
            slippage = 5.0,
        )
        val costReport = FailureIntelligence.analyzeTrade(costLoss, ctx)
        val costFindings = costReport.findings.filter { it.type == FailureType.EXCESSIVE_COSTS }
        assertTrue(costFindings.isNotEmpty())
        val cf = costFindings.first()
        assertTrue(cf.title.contains("gross winner"))
        assertEquals("HIGH", cf.confidenceLabel)
        assertTrue(cf.rootCauseConclusion.contains("Evidence-supported contributing factor"))
        assertTrue(cf.supportingEvidence.any { it.contains("commission=") })
        assertTrue(cf.counterEvidence.isNotEmpty())
        assertTrue(cf.alternativeExplanations.isNotEmpty())
        assertTrue(cf.reproducibleTest.contains("ReplayStrategySession"))
        assertTrue(cf.proposedCorrection.isNotBlank())
        assertEquals("UNVERIFIED_PROPOSAL", cf.verificationStatus)
        assertTrue(cf.causationNotice.contains("not proof of causation", ignoreCase = true))
        assertTrue(cf.marketConditionsAtEntry.any { it.startsWith("entryRegime=") })
        assertTrue(cf.postEntryChanges.isNotEmpty())
        assertTrue(costReport.summary.contains("finding"))

        // Loss against classified regime -> INCORRECT_MARKET_REGIME but root cause remains unknown.
        val regimeLoss = winTrade(
            "regime-loss",
            netPnl = -100.0,
            rMultiple = -1.0,
            mfeR = 0.3,
            maeR = -1.0,
            regime = "TRENDING_DOWN",
            exitReason = "STOP_LOSS",
        )
        val regimeReport = FailureIntelligence.analyzeTrade(regimeLoss, ctx)
        val regimeFinding = regimeReport.findings.firstOrNull { it.type == FailureType.INCORRECT_MARKET_REGIME }
        assertNotNull(regimeFinding)
        assertEquals(FailureIntelligence.ROOT_CAUSE_UNKNOWN, regimeFinding!!.rootCauseConclusion)
        assertEquals("UNVERIFIED_PROPOSAL", regimeFinding.verificationStatus)
        assertTrue(regimeReport.findings.isNotEmpty())

        // Data quality flags always surface as a finding with unknown root cause.
        val flaggedCtx = ctx.copy(dataQualityFlags = listOf("1 gap detected", "Synthetic fixture volume"))
        val flagged = FailureIntelligence.analyzeTrade(cleanWin, flaggedCtx)
        assertTrue(flagged.findings.any { it.type == FailureType.DATA_QUALITY_FAILURE })
        assertEquals(FailureIntelligence.ROOT_CAUSE_UNKNOWN, flagged.findings.first { it.type == FailureType.DATA_QUALITY_FAILURE }.rootCauseConclusion)

        // Ambiguous intrabar is always flagged with explicit uncertainty.
        val ambiguous = FailureIntelligence.analyzeTrade(cleanWin.copy(ambiguousIntrabar = true, exitReason = "STOP_LOSS", netPnl = -100.0, rMultiple = -1.0), ctx)
        assertTrue(ambiguous.findings.any { it.type == FailureType.EXECUTION_MODEL_FAILURE && it.title.contains("Ambiguous") })

        // Experiment-level analysis (empty trades) reports genuinely inconclusive evidence.
        val record = ExperimentRecord(
            experimentId = "exp-fail-test",
            hypothesisId = "hyp-x",
            templateId = "sweep_displacement_quality",
            experimentType = "BACKTEST_AND_WALK_FORWARD_FILTER_COMPARISON",
            reproducibleRef = "exp://exp-fail-test",
            createdAtEpochMs = now,
            datasets = emptyList(),
            strategyConfigurations = listOf("baseline", "candidate"),
            templateConfigurations = listOf("builtin.quant_flow"),
            baselineComparison = "baseline",
            testingMethodology = "method",
            acceptanceCriteria = listOf("a"),
            rejectionCriteria = listOf("r"),
            acceptanceChecks = listOf(CriterionCheck("a", false, "e", "ACCEPTANCE")),
            rejectionChecks = emptyList(),
            verdict = "INCONCLUSIVE",
            summary = "Inconclusive",
            metrics = mapOf("candidate.trades" to 1.0, "candidate.oos.testWindows" to 0.0, "candidate.oos.trades" to 0.0),
            baselineDetail = "",
            candidateDetail = "",
            oosDetail = "",
            alternativeExplanations = listOf("noise"),
            limitations = listOf("synthetic"),
            lookAheadGuard = true,
        )
        val expReport = FailureIntelligence.analyzeExperiment(record, emptyList(), ctx)
        assertEquals("EXPERIMENT", expReport.scope)
        assertTrue(expReport.findings.any { it.type == FailureType.INSUFFICIENT_STATISTICAL_EVIDENCE })
        assertTrue(expReport.rootCauseConclusion.isNotBlank())
        assertTrue(expReport.findings.isNotEmpty())
    }

    @Test fun success_intelligence_requires_oos_proof_and_never_treats_wins_as_edge() {
        val candles = P22TestFixtures.series(Timeframe.H1, 80).candles
        val trades = listOf(
            winTrade("w1", netPnl = 150.0, rMultiple = 1.5, mfeR = 2.0, maeR = -0.2),
            winTrade("w2", netPnl = 160.0, rMultiple = 1.6, mfeR = 1.9, maeR = -0.3),
            winTrade("w3", netPnl = 140.0, rMultiple = 1.4, mfeR = 1.8, maeR = -0.25),
            winTrade("w4", netPnl = 170.0, rMultiple = 1.7, mfeR = 2.1, maeR = -0.15),
        )
        val sampleContext = SuccessContext(
            symbol = "EURUSD",
            timeframeLabel = "1H",
            candles = candles,
            templateId = "builtin.quant_flow",
            generatedAtEpochMs = now,
            syntheticResearchOnly = true,
        )
        val report = SuccessIntelligence.analyzeTrades(trades, sampleContext)
        assertEquals(4, report.tradesAnalyzed)
        assertEquals(4, report.winningTradesAnalyzed)
        assertTrue(report.findings.isNotEmpty())
        assertTrue(report.findings.any { it.category == "FAVORABLE_REGIME" })
        assertTrue(report.findings.any { it.category == "ENTRY_PATTERN" })
        report.findings.forEach { f ->
            assertEquals("UNVALIDATED_HYPOTHESIS", f.validationStatus)
            assertTrue(f.supportingEvidence.isNotEmpty() || f.observedEvent.isNotBlank())
            assertTrue(f.counterEvidence.isNotEmpty())
            assertTrue(f.alternativeExplanations.isNotEmpty())
            assertTrue(f.statisticalMeaningfulness.contains("Small sample", ignoreCase = true) || f.sampleSize >= 30)
            assertTrue(f.robustnessNote.contains("walk-forward", ignoreCase = true))
            assertTrue(f.reproducibleTest.isNotBlank())
            assertTrue(f.proposedFollowUp.isNotBlank())
            assertTrue(f.causationNotice.contains("not proof of causation", ignoreCase = true))
        }
        assertTrue(report.caveats.contains(SuccessIntelligence.WIN_DOES_NOT_PROVE_EDGE))
        assertTrue(report.summary.contains(SuccessIntelligence.WIN_DOES_NOT_PROVE_EDGE))
        assertTrue(report.methodNote.contains("never proves", ignoreCase = true))

        val oosContext = sampleContext.copy(walkForwardVerdict = "RESEARCH_SUPPORTED", oosTestWindows = 2, baselineTrades = trades.take(2) + winTrade("b1", netPnl = 10.0, rMultiple = 0.1, mfeR = 0.2, maeR = -0.8))
        val oosReport = SuccessIntelligence.analyzeTrades(trades, oosContext)
        assertTrue(oosReport.findings.all { it.validationStatus.startsWith("OOS_RESEARCH_SUPPORTED") })
        assertTrue(oosReport.findings.any { it.category == "FILTER" })

        // No winners: no fabricated success pattern.
        val lossOnly = listOf(winTrade("l1", netPnl = -100.0, rMultiple = -1.0, mfeR = 0.2, maeR = -1.0, exitReason = "STOP_LOSS"))
        val lossReport = SuccessIntelligence.analyzeTrades(lossOnly, sampleContext)
        assertTrue(lossReport.findings.isEmpty())
        assertEquals(0, lossReport.winningTradesAnalyzed)
        assertTrue(lossReport.summary.contains("No winning trades"))
        assertTrue(lossReport.caveats.contains(SuccessIntelligence.WIN_DOES_NOT_PROVE_EDGE))
    }

    @Test fun strategy_versions_are_immutable_gated_and_only_promoted_by_explicit_human_approval() {
        val dir = P22TestFixtures.tempDir()
        val file = java.io.File(dir, "versions.json")
        val store = StrategyVersionStore(file) { now }
        val base = ResearchStrategyFactory.baseTrend()
        val candidate = base.copy(version = "2.0.0-test")

        val draftRes = store.createDraftVersion(
            definition = candidate,
            reasonForModification = "Test immutable version flow",
            changeSummary = listOf("Test change summary"),
            parametersPrevious = mapOf("riskPct" to "0.5"),
            parametersNew = mapOf("riskPct" to "1.0"),
            nowMs = now,
        )
        assertTrue(draftRes is VersionStoreResult.Ok)
        val draft = (draftRes as VersionStoreResult.Ok).record
        val versionId = draft.versionId
        assertEquals("${base.id}@2.0.0-test", versionId)
        assertEquals(PromotionState.DRAFT, draft.state)
        assertEquals("DRAFT", draft.definition.lifecycle.name)
        assertTrue(draft.definitionHash.isNotBlank())
        assertNull(draft.approval)

        // Existing version ids cannot be overwritten.
        val dup = store.createDraftVersion(candidate, "Overwrite attempt", listOf("x"), nowMs = now)
        assertTrue(dup is VersionStoreResult.Error)
        assertEquals("VERSION_EXISTS_IMMUTABLE", (dup as VersionStoreResult.Error).code)
        assertEquals(draft, store.find(versionId))

        // State gates cannot be skipped.
        val badBacktest = store.recordBacktest(versionId, EvidenceRef("BACKTEST", "bt-1", "summary", true, "PASSED", createdAtEpochMs = now), now)
        assertTrue(badBacktest is VersionStoreResult.Error && (badBacktest as VersionStoreResult.Error).code == "INVALID_STATE")
        val badApproval = store.submitForHumanApproval(versionId, OwnerApproval("owner", now, "REF"), now)
        assertTrue(badApproval is VersionStoreResult.Error && (badApproval as VersionStoreResult.Error).code == "INVALID_STATE")
        val badPromote = store.promoteApprovedVersion(versionId, StrategyVersionStore.PROMOTE_CONFIRMATION, now)
        assertTrue(badPromote is VersionStoreResult.Error && (badPromote as VersionStoreResult.Error).code == "INVALID_STATE")
        assertNull(store.activeVersionId(base.id))

        assertTrue(store.submitCandidate(versionId, now) is VersionStoreResult.Ok)
        assertTrue(store.recordBacktest(versionId, EvidenceRef("BACKTEST", "bt-1", "Backtest passed", true, "PASSED", createdAtEpochMs = now), now) is VersionStoreResult.Ok)
        // Wrong walk-forward verdict is refused.
        val wrongVerdict = store.recordWalkForward(versionId, EvidenceRef("WALK_FORWARD", "wf-1", "summary", true, "PASSED", createdAtEpochMs = now), now)
        assertTrue(wrongVerdict is VersionStoreResult.Error && (wrongVerdict as VersionStoreResult.Error).code == "VERDICT_NOT_ACCEPTED")
        // Failed evidence refused.
        val failedEvidence = store.recordWalkForward(versionId, EvidenceRef("WALK_FORWARD", "wf-bad", "failed", false, "RESEARCH_SUPPORTED", createdAtEpochMs = now), now)
        assertTrue(failedEvidence is VersionStoreResult.Error && (failedEvidence as VersionStoreResult.Error).code == "EVIDENCE_NOT_PASSED")
        assertTrue(store.recordWalkForward(versionId, EvidenceRef("WALK_FORWARD", "wf-1", "Walk-forward supported", true, "RESEARCH_SUPPORTED", createdAtEpochMs = now), now) is VersionStoreResult.Ok)
        assertTrue(store.recordOutOfSample(versionId, EvidenceRef("OUT_OF_SAMPLE", "oos-1", "OOS passed", true, "PASSED", createdAtEpochMs = now), now) is VersionStoreResult.Ok)
        assertTrue(store.recordPaperForward(versionId, EvidenceRef("PAPER_FORWARD", "pf-1", "Paper forward passed", true, "PASSED", createdAtEpochMs = now), now) is VersionStoreResult.Ok)
        val vBefore = store.find(versionId)!!
        assertEquals(PromotionState.PAPER_FORWARD_TESTED, vBefore.state)
        assertNull("no active pointer before human approval", store.activeVersionId(base.id))
        // Approval without the supporting risk/critic evidence is refused.
        val missingEvidence = store.submitForHumanApproval(versionId, OwnerApproval("owner-1", now, "APPROVAL-1"), now)
        assertTrue(missingEvidence is VersionStoreResult.Error && (missingEvidence as VersionStoreResult.Error).code == "EVIDENCE_MISSING")
        assertTrue(store.recordRiskReview(versionId, EvidenceRef("RISK_VALIDATION", "risk-1", "Risk review passed", true, "PASSED", createdAtEpochMs = now), now) is VersionStoreResult.Ok)
        // Critic rejection is refused and blocks approval.
        val criticReject = store.recordCriticReview(versionId, EvidenceRef("CRITIC_REVIEW", "critic-bad", "Rejected", false, "REJECT", createdAtEpochMs = now), now)
        assertTrue(criticReject is VersionStoreResult.Error && (criticReject as VersionStoreResult.Error).code == "CRITIC_REJECTED")
        assertTrue(store.recordCriticReview(versionId, EvidenceRef("CRITIC_REVIEW", "critic-1", "Approved", true, "APPROVE", createdAtEpochMs = now), now) is VersionStoreResult.Ok)
        // Human approval requires complete approval fields.
        val invalidApproval = store.submitForHumanApproval(versionId, OwnerApproval("", now, ""), now)
        assertTrue(invalidApproval is VersionStoreResult.Error && (invalidApproval as VersionStoreResult.Error).code == "APPROVAL_INVALID")
        val approvalRes = store.submitForHumanApproval(versionId, OwnerApproval("owner-1", now, "APPROVAL-1"), now)
        assertTrue(approvalRes is VersionStoreResult.Ok)
        assertEquals(PromotionState.HUMAN_APPROVAL, (approvalRes as VersionStoreResult.Ok).record.state)
        assertNull("recording approval alone must not activate the strategy", store.activeVersionId(base.id))
        // Promotion requires the exact phrase.
        val wrongPhrase = store.promoteApprovedVersion(versionId, "PROMOTE", now)
        assertTrue(wrongPhrase is VersionStoreResult.Error && (wrongPhrase as VersionStoreResult.Error).code == "CONFIRMATION_REQUIRED")
        assertNull(store.activeVersionId(base.id))
        val promotedRes = store.promoteApprovedVersion(versionId, StrategyVersionStore.PROMOTE_CONFIRMATION, now)
        assertTrue(promotedRes is VersionStoreResult.Ok)
        val promoted = (promotedRes as VersionStoreResult.Ok).record
        assertEquals(PromotionState.PROMOTED, promoted.state)
        assertEquals(versionId, store.activeVersionId(base.id))
        assertNotNull(promoted.approval)
        val snapshot = store.promotedDefinitionSnapshot(versionId)
        assertNotNull(snapshot)
        assertEquals("PROMOTED", snapshot!!.lifecycle.name)
        assertTrue(snapshot.testReports.isNotEmpty())
        assertNotNull(snapshot.riskValidation)
        assertTrue(snapshot.riskValidation!!.passed)
        assertEquals(RiskEngine.POLICY_VERSION, snapshot.riskValidation!!.policyVersion)
        assertTrue(store.verifyIntegrity().isEmpty())

        // A new candidate that is rejected never replaces the active strategy.
        val second = base.copy(version = "3.0.0-rejected-test")
        val secondDraft = (store.createDraftVersion(second, "Second candidate", listOf("change"), nowMs = now) as VersionStoreResult.Ok).record
        store.submitCandidate(secondDraft.versionId, now)
        val rejected = store.rejectVersion(secondDraft.versionId, "Failed validation review", now)
        assertTrue(rejected is VersionStoreResult.Ok)
        assertEquals(PromotionState.REJECTED, (rejected as VersionStoreResult.Ok).record.state)
        assertEquals("active version must remain unchanged after rejection", versionId, store.activeVersionId(base.id))
        // Promoted versions are immutable and cannot be rejected.
        val rejectPromoted = store.rejectVersion(versionId, "attempt", now)
        assertTrue(rejectPromoted is VersionStoreResult.Error && (rejectPromoted as VersionStoreResult.Error).code == "PROMOTED_IMMUTABLE")

        // Persistence across restart keeps active pointer, evidence and integrity.
        val reloaded = StrategyVersionStore(file) { now }
        assertEquals(versionId, reloaded.activeVersionId(base.id))
        assertEquals(store.all(), reloaded.all())
        assertTrue(reloaded.verifyIntegrity().isEmpty())
        assertNull(reloaded.lastLoadWarning)

        // A corrupt file loses the last save only, and says so.
        file.writeText("not-json")
        val recovered = StrategyVersionStore(file) { now }
        assertTrue(recovered.lastLoadWarning!!.contains("before the last save"))
        assertEquals(store.find(versionId), recovered.find(versionId))
        assertTrue(recovered.verifyIntegrity().isEmpty())

        // Without any readable state it falls back to empty with a warning.
        File(file.path + ".bak").writeText("not-json")
        val corrupt = StrategyVersionStore(file) { now }
        assertNotNull(corrupt.lastLoadWarning)
        assertTrue(corrupt.all().isEmpty())
        assertNull(corrupt.activeVersionId(base.id))
    }

    @Test fun promoted_snapshot_preserves_evidence_risk_policy_version() {
        val dir = P22TestFixtures.tempDir()
        val file = java.io.File(dir, "versions-policy.json")
        val store = StrategyVersionStore(file) { now }
        val base = ResearchStrategyFactory.baseTrend()
        val candidate = base.copy(version = "2.2.2-r04-test")
        val versionId = (store.createDraftVersion(candidate, "R-04 policy version preservation", listOf("Test policy evidence version"), nowMs = now) as VersionStoreResult.Ok).record.versionId
        store.submitCandidate(versionId, now)
        store.recordBacktest(versionId, EvidenceRef("BACKTEST", "bt-r04", "Backtest passed", true, "PASSED", createdAtEpochMs = now), now)
        store.recordWalkForward(versionId, EvidenceRef("WALK_FORWARD", "wf-r04", "WF supported", true, "RESEARCH_SUPPORTED", createdAtEpochMs = now), now)
        store.recordOutOfSample(versionId, EvidenceRef("OUT_OF_SAMPLE", "oos-r04", "OOS passed", true, "PASSED", createdAtEpochMs = now), now)
        store.recordPaperForward(versionId, EvidenceRef("PAPER_FORWARD", "pf-r04", "Paper forward passed", true, "PASSED", createdAtEpochMs = now), now)
        val riskEvidence = EvidenceRef(
            kind = "RISK_VALIDATION",
            refId = "risk-r04",
            summary = "Risk review produced under 2.2.1 policy",
            passed = true,
            verdict = "PASSED",
            reproducibleRef = "risk://fot-risk-engine-2.2.1/run-r04",
            createdAtEpochMs = now,
            policyVersion = "fot-risk-engine-2.2.1",
        )
        assertTrue(store.recordRiskReview(versionId, riskEvidence, now) is VersionStoreResult.Ok)
        store.recordCriticReview(versionId, EvidenceRef("CRITIC_REVIEW", "critic-r04", "Approved", true, "APPROVE", createdAtEpochMs = now), now)
        store.submitForHumanApproval(versionId, OwnerApproval("owner-r04", now, "R04-APPROVAL"), now)
        assertTrue(store.promoteApprovedVersion(versionId, StrategyVersionStore.PROMOTE_CONFIRMATION, now) is VersionStoreResult.Ok)
        val snapshot = store.promotedDefinitionSnapshot(versionId)!!
        assertEquals("fot-risk-engine-2.2.1", snapshot.riskValidation!!.policyVersion)
        assertTrue(RiskEngine.POLICY_VERSION != snapshot.riskValidation!!.policyVersion)
        val reloaded = StrategyVersionStore(file) { now }
        assertEquals("fot-risk-engine-2.2.1", reloaded.promotedDefinitionSnapshot(versionId)!!.riskValidation!!.policyVersion)
        assertTrue(reloaded.verifyIntegrity().isEmpty())

        // Legacy evidence without explicit policyVersion parses the version from the risk ref.
        val legacyVersion = base.copy(version = "2.2.2-r04-legacy")
        val legacyId = (store.createDraftVersion(legacyVersion, "Legacy evidence ref", listOf("Legacy risk ref"), nowMs = now) as VersionStoreResult.Ok).record.versionId
        store.submitCandidate(legacyId, now)
        store.recordBacktest(legacyId, EvidenceRef("BACKTEST", "bt-legacy", "Backtest passed", true, "PASSED", createdAtEpochMs = now), now)
        store.recordWalkForward(legacyId, EvidenceRef("WALK_FORWARD", "wf-legacy", "WF supported", true, "RESEARCH_SUPPORTED", createdAtEpochMs = now), now)
        store.recordOutOfSample(legacyId, EvidenceRef("OUT_OF_SAMPLE", "oos-legacy", "OOS passed", true, "PASSED", createdAtEpochMs = now), now)
        store.recordPaperForward(legacyId, EvidenceRef("PAPER_FORWARD", "pf-legacy", "Paper forward passed", true, "PASSED", createdAtEpochMs = now), now)
        store.recordRiskReview(legacyId, EvidenceRef("RISK_VALIDATION", "risk-legacy", "Legacy risk", true, "PASSED", reproducibleRef = "risk://fot-risk-engine-2.2.0/run-old", createdAtEpochMs = now), now)
        store.recordCriticReview(legacyId, EvidenceRef("CRITIC_REVIEW", "critic-legacy", "Approved", true, "APPROVE", createdAtEpochMs = now), now)
        store.submitForHumanApproval(legacyId, OwnerApproval("owner-legacy", now, "LEGACY-APPROVAL"), now)
        assertTrue(store.promoteApprovedVersion(legacyId, StrategyVersionStore.PROMOTE_CONFIRMATION, now) is VersionStoreResult.Ok)
        assertEquals("fot-risk-engine-2.2.0", store.promotedDefinitionSnapshot(legacyId)!!.riskValidation!!.policyVersion)
    }

    private fun promoteSeedStrategy(store: StrategyVersionStore, base: StrategyDefinition, version: String = "1.0.0-active-seed"): String {
        val def = base.copy(version = version)
        val draft = (store.createDraftVersion(def, "Seed active strategy for pipeline test", listOf("Seed active version"), nowMs = now) as VersionStoreResult.Ok).record
        val id = draft.versionId
        store.submitCandidate(id, now)
        store.recordBacktest(id, EvidenceRef("BACKTEST", "bt-seed", "Seed backtest", true, "PASSED", createdAtEpochMs = now), now)
        store.recordWalkForward(id, EvidenceRef("WALK_FORWARD", "wf-seed", "Seed walk-forward", true, "RESEARCH_SUPPORTED", createdAtEpochMs = now), now)
        store.recordOutOfSample(id, EvidenceRef("OUT_OF_SAMPLE", "oos-seed", "Seed OOS", true, "PASSED", createdAtEpochMs = now), now)
        store.recordPaperForward(id, EvidenceRef("PAPER_FORWARD", "pf-seed", "Seed paper forward", true, "PASSED", createdAtEpochMs = now), now)
        store.recordRiskReview(id, EvidenceRef("RISK_VALIDATION", "risk-seed", "Seed risk review", true, "PASSED", createdAtEpochMs = now), now)
        store.recordCriticReview(id, EvidenceRef("CRITIC_REVIEW", "critic-seed", "Seed critic review", true, "APPROVE", createdAtEpochMs = now), now)
        store.submitForHumanApproval(id, OwnerApproval("owner-test", now, "SEED-APPROVAL"), now)
        store.promoteApprovedVersion(id, StrategyVersionStore.PROMOTE_CONFIRMATION, now)
        return id
    }

    @Test fun continuous_learning_pipeline_records_evidence_and_never_promotes_automatically() {
        val dir = P22TestFixtures.tempDir()
        val expFile = java.io.File(dir, "experiments.json")
        val learningFile = java.io.File(dir, "learning.json")
        val versionFile = java.io.File(dir, "versions.json")
        val series = P22TestFixtures.series(Timeframe.H1, 240)
        val base = ResearchStrategyFactory.baseTrend()
        val costs = P22TestFixtures.realisticCosts()
        val wfoCfg = WalkForwardConfig(
            mode = WindowMode.ROLLING,
            inSampleBars = 100,
            testBars = 30,
            trainValidationRatios = listOf(0.7),
            warmUpBars = 50,
            minTrades = 1,
            minEvaluatedWindows = 1,
            maxDrawdownConstraintPct = 30.0,
            monteCarloRuns = 8,
            monteCarloSeed = 11L,
        )
        val experimentStore = ImmutableExperimentStore(expFile) { now }
        val learningStore = LearningStore(learningFile) { now }
        val versionStore = StrategyVersionStore(versionFile) { now }
        val seedActiveId = promoteSeedStrategy(versionStore, base)
        val hypothesisEngine = HypothesisEngine(experimentStore) { now }
        val pipeline = ContinuousLearningPipeline(hypothesisEngine, learningStore, versionStore) { now }

        val bt = BacktestLabEngine.run(
            BacktestLabRequest(
                strategy = base,
                series = series,
                initialEquity = 100_000.0,
                costs = costs,
                warmUpBars = 50,
                generatedAtEpochMs = now,
            ),
        )
        assertEquals("OK", bt.status)
        val request = LearningCycleRequest(
            trades = bt.trades,
            series = series,
            researchContext = HypothesisResearchContext(
                primarySeries = series,
                initialEquity = 100_000.0,
                costs = costs,
                wfoConfig = wfoCfg,
                generatedAtEpochMs = now,
            ),
            baseStrategy = base,
            maxExperiments = 1,
            nowMs = now,
        )
        val outcome = pipeline.runCycle(request)
        assertEquals(1, outcome.maxExperiments)
        assertTrue("experiments run must stay within the configured bound", outcome.experimentsRun in 1..outcome.maxExperiments)
        assertEquals(outcome.experimentsRun, outcome.experiments.size)
        assertTrue(outcome.derivedHypothesis.id.startsWith("hyp-learn-"))
        assertTrue(outcome.derivedHypothesis.frozenBeforeValidation)
        assertTrue(outcome.derivedHypothesis.acceptanceCriteria.isNotEmpty())
        assertFalse("pipeline must never auto-promote", outcome.autoPromoted)
        assertFalse(outcome.awaitingHumanApproval && outcome.autoPromoted)
        if (outcome.strategyId == base.id) assertEquals("active strategy pointer must not change", seedActiveId, outcome.activeStrategyVersionIdAfter)
        assertEquals(seedActiveId, versionStore.activeVersionId(base.id))
        assertEquals(setOf(seedActiveId), versionStore.promotedVersions().map { it.versionId }.toSet())
        assertTrue(outcome.evidenceRefs.isNotEmpty())
        assertTrue(outcome.outcome in setOf(
            "AWAITING_HUMAN_APPROVAL", "CANDIDATE_QUARANTINED", "CANDIDATE_REJECTED",
            "HYPOTHESIS_INCONCLUSIVE", "HYPOTHESIS_REJECTED", "DIAGNOSTIC_ONLY_NO_CANDIDATE",
            "NO_EXPERIMENT", "VERSION_CREATE_FAILED", "ALREADY_RECORDED",
        ))
        assertFalse(outcome.outcomeReason.isBlank())

        val candidateVersionId = outcome.candidateVersionId
        if (outcome.outcome == "AWAITING_HUMAN_APPROVAL") {
            assertTrue(outcome.awaitingHumanApproval)
            assertEquals("PAPER_FORWARD_TESTED", outcome.candidateState)
            assertNotNull(candidateVersionId)
            val record = versionStore.find(candidateVersionId!!)
            assertNotNull(record)
            assertEquals(PromotionState.PAPER_FORWARD_TESTED, record!!.state)
            assertNull("awaiting human approval must not set active pointer", versionStore.activeVersionId(record.strategyId)?.takeIf { it != seedActiveId })
            val kinds = record.evidence.map { it.kind }.toSet()
            assertTrue("all six evidence gates must be present: $kinds", kinds.containsAll(setOf("BACKTEST", "WALK_FORWARD", "OUT_OF_SAMPLE", "PAPER_FORWARD", "RISK_VALIDATION", "CRITIC_REVIEW")))
            assertTrue(record.evidence.all { it.passed })
            assertTrue(record.stateHistory.any { it.to == PromotionState.WALK_FORWARD_VALIDATED })
            assertTrue(record.stateHistory.any { it.to == PromotionState.OUT_OF_SAMPLE_VALIDATED })
            assertTrue(record.stateHistory.none { it.to == PromotionState.HUMAN_APPROVAL || it.to == PromotionState.PROMOTED })
            assertNotNull(outcome.paperForward)
            assertTrue(outcome.paperForward!!.simulatedOnly)
            assertTrue(outcome.paperForward!!.dataIsSynthetic)
        } else if (candidateVersionId != null) {
            val record = versionStore.find(candidateVersionId)
            assertNotNull(record)
            assertTrue(record!!.state in setOf(PromotionState.QUARANTINED, PromotionState.REJECTED, PromotionState.DRAFT, PromotionState.CANDIDATE, PromotionState.BACKTESTED, PromotionState.WALK_FORWARD_VALIDATED, PromotionState.OUT_OF_SAMPLE_VALIDATED, PromotionState.PAPER_FORWARD_TESTED))
            assertFalse(record.state == PromotionState.PROMOTED || record.state == PromotionState.HUMAN_APPROVAL)
        }

        // Learning records are real, persisted and reloadable.
        assertTrue(learningStore.allRecords().isNotEmpty())
        assertTrue(learningStore.count(com.fot.core.autonomous.evolution.LearningSection.HYPOTHESIS_QUEUE) >= 1)
        assertNotNull(learningStore.result(outcome.derivedHypothesis.id))
        assertNotNull(learningStore.hypothesis(outcome.derivedHypothesis.id))
        val reloadedLearning = LearningStore(learningFile) { now }
        assertEquals(learningStore.allRecords().map { it.id }.toSet(), reloadedLearning.allRecords().map { it.id }.toSet())
        assertTrue(reloadedLearning.counts().values.any { it > 0 })
        val reloadedExperiments = ImmutableExperimentStore(expFile) { now }
        assertEquals(outcome.experimentsRun, reloadedExperiments.all().size)
        assertEquals(0, reloadedExperiments.hashIntegrityIssues)
        val reloadedVersions = StrategyVersionStore(versionFile) { now }
        assertEquals(seedActiveId, reloadedVersions.activeVersionId(base.id))
        assertTrue(reloadedVersions.verifyIntegrity().isEmpty())

        // Bounded maxExperiments: clamped to 1..5 and never exceeds max.
        val tinySeries = P22TestFixtures.series(Timeframe.H1, 70)
        val bounded = pipeline.runCycle(
            LearningCycleRequest(
                trades = emptyList(),
                series = tinySeries,
                baseStrategy = base,
                maxExperiments = 99,
                nowMs = now + 1,
            ),
        )
        assertEquals(5, bounded.maxExperiments)
        assertTrue(bounded.experimentsRun <= 5)
        assertFalse(bounded.autoPromoted)
        assertEquals(seedActiveId, versionStore.activeVersionId(base.id))
    }
}
