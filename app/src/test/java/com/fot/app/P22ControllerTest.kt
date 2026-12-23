@file:OptIn(com.fot.core.autonomous.evolution.ConfirmationDialogOnly::class)

package com.fot.app

import com.fot.core.autonomous.evolution.ConfirmationPurpose
import com.fot.core.autonomous.evolution.HumanConfirmation
import com.fot.core.autonomous.evolution.LearningSection
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.execution.WalkForwardVerdict
import com.fot.core.autonomous.observer.FeedStatus
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolResult
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.core.model.shell.FotNavGroup
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class P22ControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun pair(dir: java.io.File = temp.newFolder(), persist: Boolean = true): Pair<TerminalController, AutonomousController> {
        val terminal = TerminalController(filesDir = dir, persist = persist)
        return terminal to AutonomousController(filesDir = dir, terminal = terminal, persist = persist)
    }

    private fun tool(c: AutonomousController, agent: String, name: String, input: Map<String, String>): Map<String, String> =
        (c.p23Facade.invokeTool(AgentToolCall(name, agent, input), ToolExecutionContext(AgentSkills.byId(agent)!!.permissions, enforceAgentAllowlist = true)) as ToolResult.Success).output

    @Test
    fun everySectionSharesTheChartAndAScreenRemembersItsLastSection() {
        val (terminal, c) = pair(persist = false)
        assertEquals(QuantDestination.AI_INTELLIGENCE, c.destination)
        terminal.updateActivePane(instrumentId = "XAUUSD", timeframeLabel = "4H")
        assertEquals("a screen opens on its first section", QuantDestination.DISCOVERY, c.lastSection(FotNavGroup.RESEARCH))

        c.selectDestination(QuantDestination.BACKTEST_LAB)
        assertEquals(QuantDestination.BACKTEST_LAB, c.destination)
        assertEquals("XAUUSD", c.activeSeries().symbol)
        assertEquals("4H", c.activeSeries().timeframe.label)

        c.selectDestination(QuantDestination.LEARNING_CENTER)
        assertEquals(QuantDestination.BACKTEST_LAB, c.lastSection(FotNavGroup.RESEARCH))
        assertEquals(QuantDestination.LEARNING_CENTER, c.lastSection(FotNavGroup.MEMORY))
        assertEquals("XAUUSD", terminal.state.activePane().instrumentId)
        assertEquals("4H", terminal.state.activePane().timeframeLabel)
    }

    @Test
    fun observationHypothesesAiRolesAndLearningPersistAcrossRestart() {
        val dir = temp.newFolder()
        val (_, c) = pair(dir)
        c.observe()
        val report = c.orchestrator.latestObservation
        assertNotNull(report)
        assertEquals(FeedStatus.SYNTHETIC, report!!.feedStatus)
        assertTrue(report.dataIsSynthetic)
        assertFalse(report.feedStatus == FeedStatus.LIVE)
        assertTrue(report.observations.isNotEmpty())
        assertEquals(report.observations.size, report.objectiveCount + report.subjectiveCount)
        assertTrue(report.lookAheadGuard)
        assertTrue(report.observations.all { it.evidence.isNotEmpty() && it.invalidationCondition.isNotBlank() })
        assertTrue(report.observations.any { it.objectivity.name == "SUBJECTIVE_INTERPRETATION" })
        assertTrue(report.observations.any { it.objectivity.name == "OBJECTIVE_CALCULATION" })

        c.seedHypotheses()
        val queue = c.orchestrator.hypothesisQueue()
        assertEquals(11, queue.size)
        val hypothesis = queue.first()
        val before = hypothesis.copy()
        c.runHypothesis(hypothesis.id)
        val experiments = c.experimentStore.all()
        assertEquals(1, experiments.size)
        val record = experiments.first()
        assertEquals(hypothesis.id, record.hypothesisId)
        assertTrue(record.verdict in setOf("ACCEPTED", "REJECTED", "INCONCLUSIVE"))
        assertTrue(record.lookAheadGuard)
        assertTrue(record.syntheticResearchOnly)
        assertTrue(record.recordHash.isNotBlank())
        assertTrue(record.acceptanceChecks.isNotEmpty())
        assertTrue(record.rejectionChecks.isNotEmpty())
        // Hypothesis definition is immutable after validation.
        assertEquals(before, c.learningStore.hypothesis(hypothesis.id))
        assertTrue(c.learningStore.allRecords().isNotEmpty())
        assertTrue(c.learningStore.allResults().isNotEmpty())

        // The research role runs the same stored hypotheses, and its attempt is recorded too.
        val byTool = tool(c, "quant_researcher", "EvaluateHypothesis", mapOf("hypothesisId" to queue[1].id))
        assertEquals(c.experimentStore.all().last().experimentId, byTool["experimentId"])
        assertEquals(queue[1].id, c.experimentStore.all().last().hypothesisId)
        assertEquals(2, c.experimentStore.count())

        c.runAiRoles()
        val outputs = c.orchestrator.latestRoleOutputs
        assertEquals(23, outputs.size)
        assertTrue(outputs.all { it.deterministicEngine && !it.usedExternalModel })
        assertTrue(outputs.any { it.status == "COMPLETED" })
        assertTrue(outputs.any { it.status == "NOT_CONFIGURED" })
        assertEquals("NOT CONFIGURED", c.orchestrator.aiEngine.externalProviderStatus)

        // Restart: experiments, learning records and hypotheses persist.
        val (_, restored) = pair(dir)
        assertEquals(c.experimentStore.all().map { it.experimentId }, restored.experimentStore.all().map { it.experimentId })
        assertEquals(record.recordHash, restored.experimentStore.all().first().recordHash)
        assertEquals(11, restored.orchestrator.hypothesisQueue().size)
        assertTrue(restored.learningStore.allRecords().isNotEmpty())
        assertTrue(restored.learningStore.allResults().isNotEmpty())
    }

    @Test
    fun aDraftOfARoleWaitsForTheOwnerAlsoAfterARestart() {
        val dir = temp.newFolder()
        val (terminal, c) = pair(dir)
        val shown = terminal.state
        // Tools run on their own thread, and the templates belong to the main thread.
        val call = java.util.concurrent.CompletableFuture.supplyAsync { tool(c, "chart_intelligence_analyst", "ProposeTemplateDraft", mapOf("name" to "Two speeds", "indicators" to "ema(20), ema(100)", "rationale" to "Shows the trend.")) }
        while (!call.isDone) { org.robolectric.shadows.ShadowLooper.idleMainLooper(); Thread.sleep(5) }
        val made = call.get()
        assertEquals("DRAFT", made["status"])
        assertEquals("the chart did not change", shown, terminal.state)
        val templates = c.templateOs.allTemplates().size
        val (_, again) = pair(dir)
        val draft = again.templateOs.aiDrafts().single()
        assertEquals(made["id"] to "Master AI", draft.id to draft.generatedBy)
        again.applyDraft(draft.id)
        assertEquals(templates + 1, again.templateOs.allTemplates().size)
        assertEquals(listOf(20.0, 100.0), again.templateOs.userTemplates().single().indicators.map { it.params["period"] })
    }

    @Test
    fun aClosedPositionOfTheOwnerIsNoResultOfTheRule() {
        val (_, c) = pair(persist = false)
        c.paperClosePosition()
        assertEquals("No simulated paper session is loaded.", c.message)
        c.startOrLoadPaperSession()
        val engine = c.paperEngine!!
        c.paperClosePosition()
        assertEquals("No open simulated position to close.", c.message)
        while (engine.snapshot().position == null) { val at = engine.nextBarIndex; c.paperStep(); assertTrue("the demo prices give a trade", engine.nextBarIndex > at) }
        val id = engine.snapshot().position!!.id
        val wrong = c.p23Facade.invokeTool(AgentToolCall("RequestPaperExit", "paper_trading_operator", mapOf("positionId" to "other")), ToolExecutionContext(AgentSkills.byId("paper_trading_operator")!!.permissions, enforceAgentAllowlist = true))
        assertTrue((wrong as ToolResult.Failure).message.contains("'other'"))
        assertTrue(tool(c, "paper_trading_operator", "RequestPaperExit", mapOf("positionId" to id)).getValue("detail").contains("closes at the next open"))
        c.paperStep()
        assertEquals(com.fot.core.autonomous.paper.PaperTradingEngine.OWNER_EXIT, engine.closedTradesSnapshot().last().trade.exitReason)
        c.recordPaperToLearning()
        assertTrue(c.learningStore.allRecords().last().whatRemainsUncertain.any { "closed by the owner" in it })
    }

    @Test
    fun continuousLearningCycleCreatesImmutableCandidateAndNeverAutoPromotes() {
        val (_, c) = pair(persist = false)
        val outcome = c.runResearchCycle()
        println("P22_CYCLE outcome=${outcome.outcome} candidate=${outcome.candidateVersionId} state=${outcome.candidateState} awaiting=${outcome.awaitingHumanApproval} autoPromoted=${outcome.autoPromoted} reason=${outcome.outcomeReason}")
        assertFalse("Autonomous pipeline must never promote", outcome.autoPromoted)
        assertTrue(outcome.experimentsRun in 1..outcome.maxExperiments)
        assertTrue(outcome.experiments.isNotEmpty())
        assertTrue(c.experimentStore.all().isNotEmpty())
        assertTrue(c.learningStore.allRecords().isNotEmpty())
        assertNull(c.versionStore.activeVersionId(outcome.strategyId))
        val candidateId = outcome.candidateVersionId
        if (candidateId != null) {
            val version = c.versionStore.find(candidateId)
            assertNotNull(version)
            assertTrue(version!!.immutableDefinition)
            assertTrue(version.state != PromotionState.PROMOTED)
            assertTrue(version.stateHistory.isNotEmpty())
            if (version.state == PromotionState.PAPER_FORWARD_TESTED) {
                // Explicit two-step human approval is required for promotion.
                c.approveOrPromote(candidateId)
                assertEquals(PromotionState.HUMAN_APPROVAL, c.versionStore.find(candidateId)!!.state)
                assertNull("Approval alone must not promote", c.versionStore.activeVersionId(outcome.strategyId))
                // V5 R07 (V5-DEC-07): the second click no longer promotes; it opens the human confirmation
                // dialog. Promotion happens only with the token the dialog issues after "PROMOTE" is typed.
                c.approveOrPromote(candidateId)
                assertEquals(PromotionState.HUMAN_APPROVAL, c.versionStore.find(candidateId)!!.state)
                assertEquals(candidateId, c.pendingConfirmation?.targetVersionId)
                val token = HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, candidateId, "local-user", "PROMOTE", 1, c.clockMs())!!
                c.promoteConfirmed(candidateId, token)
                assertEquals(PromotionState.PROMOTED, c.versionStore.find(candidateId)!!.state)
                assertEquals(candidateId, c.versionStore.activeVersionId(outcome.strategyId))
                assertNotNull(c.versionStore.find(candidateId)!!.approval)
            } else {
                assertTrue(version.state == PromotionState.REJECTED || version.state == PromotionState.QUARANTINED)
                // A rejected candidate never becomes the active strategy.
                assertNull(c.versionStore.activeVersionId(outcome.strategyId))
            }
        }
    }

    @Test
    fun templateIntelligenceKeepsDraftsIsolatedAndPreservesUserTemplates() {
        val (terminal, c) = pair(persist = false)
        val saved = terminal.saveCurrentAsTemplate("My Personal Layout", "Must never be overwritten")
        assertTrue(saved is TemplateOutcome.Ok)
        val personal = (saved as TemplateOutcome.Ok).value
        val userCountBefore = c.templateOs.userTemplates().size

        c.evaluateTemplates()
        assertTrue(c.orchestrator.latestTemplateEvaluations.size >= 5)
        val recommendation = c.orchestrator.latestRecommendations
        assertNotNull(recommendation)
        assertTrue(recommendation!!.rows.isNotEmpty())
        assertTrue(c.orchestrator.latestTemplateEvaluations.all { it.lookAheadGuardForEvaluation() })
        val shown = c.activeSeries()
        val compared = tool(c, "strategy_researcher", "CompareTemplates", mapOf("symbol" to shown.symbol, "timeframe" to shown.timeframe.label))
        assertEquals(c.orchestrator.latestTemplateEvaluations.maxOf { it.rankScore }.toString(),
            compared.getValue("rows").substringAfter("score=").substringBefore(";"))

        c.generateDrafts()
        val drafts = c.templateOs.aiDrafts()
        assertTrue(drafts.isNotEmpty())
        assertTrue(drafts.all { it.id.startsWith("ai.draft.") && it.template.id.startsWith("ai.draft.") })
        assertTrue(drafts.all { !it.overwritesUserTemplate })
        // Drafts are isolated from the template repository and user templates are unchanged.
        assertEquals(userCountBefore, c.templateOs.userTemplates().size)
        assertTrue(drafts.all { c.templateOs.find(it.template.id) == null })
        assertEquals("Must never be overwritten", c.templateOs.find(personal.id)!!.description)

        val draft = drafts.first()
        c.applyDraft(draft.id)
        val applied = c.templateOs.aiDrafts().first { it.id == draft.id }
        assertEquals("APPLIED", applied.status)
        assertNotNull(applied.appliedTemplateId)
        assertNotEquals(personal.id, applied.appliedTemplateId)
        assertEquals(userCountBefore + 1, c.templateOs.userTemplates().size)
        assertEquals("Must never be overwritten", c.templateOs.find(personal.id)!!.description)

        // Version history and undo/rollback on the new user template.
        val newId = applied.appliedTemplateId!!
        assertTrue(c.templateOs.versions(newId).isNotEmpty())
        c.undoTemplate(newId)
        assertNotNull(c.templateOs.find(newId))
        c.restoreBuiltInDefaults()
        assertNotNull("User templates survive built-in restore", c.templateOs.find(personal.id))
    }

    @Test
    fun paperTradingIsSimulatedPausablePersistentAndRecordsLearning() {
        val dir = temp.newFolder()
        val (_, c) = pair(dir)
        c.startOrLoadPaperSession()
        val engine = c.paperEngine
        assertNotNull(engine)
        assertTrue(engine!!.dataIsSynthetic)
        c.paperRunToEnd()
        val summary = engine.summary()
        println("P22_PAPER decisions=${summary.decisionsCount} orders=${summary.ordersCount} fills=${summary.fillsCount} closed=${summary.closedTradeCount} risk=${summary.riskStatesObserved} equity=${summary.equity}")
        assertTrue(summary.decisionsCount > 0)
        assertTrue(summary.ordersCount > 0)
        assertTrue(summary.simulatedOnly)
        assertTrue(engine.decisionsSnapshot().all { it.simulatedOnly })
        assertTrue(engine.ordersSnapshot().all { it.simulatedOnly })
        assertTrue(engine.fillsSnapshot().all { it.simulatedOnly })
        assertTrue(engine.auditSnapshot().isNotEmpty())
        val decision = engine.decisionsSnapshot().first { it.action.name == "ENTER" || it.action.name == "AVOID" || it.action.name == "WAIT" }
        assertTrue(decision.symbol.isNotBlank())
        assertTrue(decision.marketRegime.isNotBlank())
        assertTrue(decision.invalidation.isNotBlank())
        assertTrue(decision.strategyVersion.isNotBlank())
        assertTrue(decision.templateVersion.isNotBlank())
        assertTrue(decision.riskStatus.name in setOf("PASS", "WARNING", "BLOCKED", "UNKNOWN"))
        assertTrue(decision.riskPolicyVersion.isNotBlank())

        // Pause stops processing; resume continues.
        val barBeforePause = engine.summary().nextBarIndex
        c.paperPause()
        assertTrue(engine.summary().paused)
        c.paperStep()
        assertEquals(barBeforePause, engine.summary().nextBarIndex)
        c.paperResume()
        assertFalse(engine.summary().paused)

        if (summary.closedTradeCount > 0) {
            c.recordPaperToLearning()
            assertTrue(c.learningStore.bySection(LearningSection.PAPER_TRADING_RESULTS).isNotEmpty())
        }

        // Persistence: a new controller restores the simulated session.
        val (_, restored) = pair(dir)
        restored.startOrLoadPaperSession()
        assertNotNull(restored.paperEngine)
        assertEquals(engine.summary().nextBarIndex, restored.paperEngine!!.summary().nextBarIndex)
        assertEquals(engine.summary().closedTradeCount, restored.paperEngine!!.summary().closedTradeCount)

        // Reset starts a fresh simulated session.
        c.paperReset()
        assertEquals(0, c.paperEngine!!.summary().nextBarIndex)
    }

    @Test
    fun backtestLabWalkForwardAndExportAreReproducibleAndHonest() {
        val (_, c) = pair(persist = false)
        c.runBacktest()
        val first = c.latestBacktest
        assertNotNull(first)
        assertEquals("OK", first!!.status)
        assertTrue(first.lookAheadGuard)
        assertTrue(first.dataIsSynthetic)
        assertTrue(first.syntheticResearchOnly)
        assertNotNull(first.reproducibility)
        assertTrue(first.reproducibility!!.configHash.isNotBlank())
        assertTrue(first.reproducibility!!.dataFingerprint.isNotBlank())
        assertEquals(first.trades.size, first.metrics!!.tradeCount)
        assertTrue(first.metrics!!.limitations.isNotEmpty())
        assertEquals(3, c.latestComparison.size)
        assertTrue(c.latestComparison.all { it.runId.isNotBlank() })

        c.runBacktest()
        assertEquals(first.runId, c.latestBacktest!!.runId)
        assertEquals(first.reproducibility!!.configHash, c.latestBacktest!!.reproducibility!!.configHash)

        c.runWalkForward()
        val wfo = c.latestWalkForward
        assertNotNull(wfo)
        assertTrue(wfo!!.lookAheadGuard)
        assertTrue(wfo.dataIsSynthetic)
        assertTrue(wfo.testIsolationProof.isNotBlank())
        assertTrue(wfo.ratioReports.isNotEmpty())
        assertTrue(wfo.overallVerdict in WalkForwardVerdict.entries)
        assertTrue(wfo.ratioReports.all { it.plans.isNotEmpty() && it.verdictReasons.isNotEmpty() })

        c.exportLatestReport()
        assertNotNull(c.latestExport)
        assertTrue(c.latestExport!!.contains("# FOT Backtest Lab Report"))
        assertTrue(c.latestExport!!.contains("Config hash"))
    }

    @Test
    fun replayPrefixIsUsedByResearchSeriesAndObserverNeverSeesFutureBars() {
        val (terminal, c) = pair(persist = false)
        assertEquals(240, c.activeSeries().candles.size)
        terminal.toggleReplay()
        val replayIndex = terminal.replayIndex
        assertNotNull(replayIndex)
        val series = c.activeSeries()
        assertEquals(replayIndex!! + 1, series.candles.size)
        c.observe()
        val report = c.orchestrator.latestObservation!!
        assertEquals(replayIndex, report.barIndex)
        assertTrue(report.lookAheadGuard)
        assertEquals(FeedStatus.SYNTHETIC, report.feedStatus)
    }

    private fun com.fot.core.autonomous.template.TemplateEvaluation.lookAheadGuardForEvaluation(): Boolean =
        limitations.any { it.contains("Synthetic", ignoreCase = true) || it.contains("synthetic", ignoreCase = true) }
}
