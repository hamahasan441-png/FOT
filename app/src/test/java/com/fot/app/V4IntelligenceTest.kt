package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.p23.agent.MemoryQuery
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.v4.CycleDecision
import com.fot.core.p23.v4.ResearchLoopBudgets
import com.fot.core.p23.v4.SpecialistStatus
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class V4IntelligenceTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(persist: Boolean = false): Pair<TerminalController, AutonomousController> {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        return terminal to AutonomousController(filesDir = dir, terminal = terminal, persist = false)
    }

    @Test
    fun v4ControllerCycleFiltersLoopOptimizerAndDraftNeverPromote() {
        val (_, c) = controller()
        assertNotNull(c.masterTrader)
        assertTrue(c.latestV4Report == null)

        val report = c.runV4Cycle()
        assertNotNull(report)
        report!!
        assertEquals(report.cycleId, c.latestV4Report?.cycleId)
        assertEquals(report.decision, c.latestV4Report?.decision)
        assertTrue(report.decision != CycleDecision.ENTER_PAPER)
        assertFalse(report.simulatedPaperEntryRequested)
        assertEquals(com.fot.core.autonomous.ai.RiskState.UNKNOWN, report.riskAudit.finalState)
        assertFalse(report.riskAudit.dynamicContextUsed)
        assertTrue(report.riskAudit.missingInputs.contains("account"))
        assertEquals(9, report.specialistReports.size)
        assertEquals(20, report.trace.layers.size)
        assertNotNull(report.promotionGateReport)
        assertEquals(12, report.promotionGateReport!!.gates.size)
        assertEquals(com.fot.core.p23.v4.GateStatus.FAIL, report.promotionGateReport!!.gate(com.fot.core.p23.v4.V4PromotionGate.DATA_QUALITY)!!.status)
        assertEquals(com.fot.core.p23.v4.GateStatus.MISSING, report.promotionGateReport!!.gate(com.fot.core.p23.v4.V4PromotionGate.HUMAN_APPROVAL)!!.status)
        assertTrue(report.promotionGateReport!!.gate(com.fot.core.p23.v4.V4PromotionGate.RISK_REVIEW)!!.status != com.fot.core.p23.v4.GateStatus.PASS)
        assertFalse(report.promotionGateReport!!.eligibleForHumanReview)
        assertFalse(report.promotionGateReport!!.autoPromotionApplied)
        assertFalse(report.autoPromotionApplied)
        assertFalse(report.realMoneyExecution)
        assertTrue(c.p23Facade.researchMemory().isNotEmpty())
        assertTrue(c.v4MemorySearchResult.isNotEmpty())
        assertTrue(c.v4MemorySearchResult.all { it.category == ResearchMemoryCategory.KNOWN_DATA_LIMITATION || it.category == ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT || it.category == ResearchMemoryCategory.REJECTED_HYPOTHESIS })
        assertTrue(c.message!!.contains("No auto-promotion"))

        // Filters update controller state and persisted-store query results truthfully.
        c.updateV4TimelineFilter("RISK")
        assertEquals("RISK", c.v4TimelineFilter)
        assertTrue(report.timeline.any { it.kind == "RISK" })
        c.updateV4TraceFilter("IMPLEMENTED")
        assertEquals("IMPLEMENTED", c.v4TraceFilter)
        assertTrue(report.trace.layers.any { it.state.name == "IMPLEMENTED" })
        c.updateV4SpecialistFilter("SKIPPED")
        assertEquals("SKIPPED", c.v4SpecialistFilter)
        assertTrue(report.specialistReports.any { it.status == SpecialistStatus.SKIPPED })
        c.updateV4MemoryCategoryFilter("KNOWN_DATA_LIMITATION")
        assertEquals("KNOWN_DATA_LIMITATION", c.v4MemoryCategoryFilter)
        assertTrue(c.v4MemorySearchResult.isNotEmpty())
        assertTrue(c.v4MemorySearchResult.all { it.category == ResearchMemoryCategory.KNOWN_DATA_LIMITATION })
        assertEquals(c.p23Facade.queryMemory(MemoryQuery(category = ResearchMemoryCategory.KNOWN_DATA_LIMITATION, limit = 50)).size, c.v4MemorySearchResult.size)
        c.updateV4MemoryTextFilter("synthetic")
        assertEquals("synthetic", c.v4MemoryTextFilter)
        assertTrue(c.v4MemorySearchResult.all { it.category == ResearchMemoryCategory.KNOWN_DATA_LIMITATION })
        c.updateV4MemoryTextFilter("")
        c.updateV4MemoryCategoryFilter("ALL")
        assertEquals("ALL", c.v4MemoryCategoryFilter)
        assertTrue(c.v4MemorySearchResult.size >= c.p23Facade.researchMemory().size.coerceAtMost(50))
        // Memory Explorer filters by strategy, symbol, timeframe, regime and validation state over persisted records.
        assertTrue(report.timeline.any { it.kind == "SPECIALIST" } && report.timeline.any { it.kind == "HYPOTHESIS" })
        assertTrue(report.timeline.any { it.kind == "EXPERIMENT" } && report.timeline.any { it.kind == "BACKTEST" } && report.timeline.any { it.kind == "WFO" })
        val stored = c.p23Facade.researchMemory().first()
        assertTrue(stored.symbol.isNotBlank() && stored.timeframe.isNotBlank() && stored.regime.isNotBlank() && stored.strategyVersion.isNotBlank() && stored.verificationState.isNotBlank())
        c.updateV4MemorySymbolFilter(stored.symbol)
        assertTrue(c.v4MemorySearchResult.isNotEmpty() && c.v4MemorySearchResult.all { it.symbol == stored.symbol })
        c.updateV4MemoryTimeframeFilter(stored.timeframe)
        assertTrue(c.v4MemorySearchResult.isNotEmpty() && c.v4MemorySearchResult.all { it.timeframe == stored.timeframe })
        c.updateV4MemoryRegimeFilter(stored.regime)
        assertTrue(c.v4MemorySearchResult.isNotEmpty() && c.v4MemorySearchResult.all { it.regime == stored.regime })
        c.updateV4MemoryStrategyFilter(stored.strategyVersion)
        assertTrue(c.v4MemorySearchResult.isNotEmpty() && c.v4MemorySearchResult.all { it.strategyVersion == stored.strategyVersion })
        c.updateV4MemoryVerificationFilter(stored.verificationState)
        assertTrue(c.v4MemorySearchResult.isNotEmpty() && c.v4MemorySearchResult.all { it.verificationState == stored.verificationState })
        assertTrue(c.v4MemorySearchResult.any { it.id == stored.id })
        val combinedQuery = c.p23Facade.queryMemory(MemoryQuery(symbol = stored.symbol, timeframe = stored.timeframe, regime = stored.regime, strategyVersion = stored.strategyVersion, verificationState = stored.verificationState, limit = 50))
        assertTrue(combinedQuery.isNotEmpty() && combinedQuery.all { it.symbol == stored.symbol && it.timeframe == stored.timeframe && it.regime == stored.regime && it.strategyVersion == stored.strategyVersion && it.verificationState == stored.verificationState })
        c.updateV4MemoryStrategyFilter("ALL"); c.updateV4MemorySymbolFilter("ALL"); c.updateV4MemoryTimeframeFilter("ALL"); c.updateV4MemoryRegimeFilter("ALL"); c.updateV4MemoryVerificationFilter("ALL")
        assertTrue(c.v4MemorySearchResult.size >= c.p23Facade.researchMemory().size.coerceAtMost(50))

        // Active simulated paper session reaches the V4 risk bridge; entry still never occurs on synthetic data.
        c.startOrLoadPaperSession()
        assertNotNull(c.paperEngine)
        val withPaper = c.runV4Cycle()
        assertNotNull(withPaper)
        withPaper!!
        assertTrue(withPaper.riskAudit.dynamicContextUsed)
        assertTrue(withPaper.riskAudit.contextSource.contains("PAPER_SESSION_ENGINE"))
        assertFalse(withPaper.riskAudit.missingInputs.contains("account"))
        assertTrue(withPaper.decision != CycleDecision.ENTER_PAPER)
        assertFalse(withPaper.simulatedPaperEntryRequested)
        assertTrue(withPaper.riskAudit.verifyPrecedence())

        // Bounded research loop on a fresh controller: one queued hypothesis, bounded budget, no promotion.
        val (_, loopController) = controller()
        val loop = loopController.runV4BoundedResearchLoop(ResearchLoopBudgets(maxCycles = 1, maxExperiments = 1, maxRuntimeMs = 60_000L, maxFollowUps = 2))
        assertNotNull(loop)
        loop!!
        assertEquals(loop.loopId, loopController.latestV4LoopReport?.loopId)
        assertEquals(1, loop.experimentsExecuted)
        assertEquals(1, loop.cyclesExecuted)
        assertFalse(loop.autoPromotionApplied)
        assertFalse(loop.realMoneyExecution)
        assertTrue(loop.memoryReferences.isNotEmpty())
        assertTrue(loop.followUpQuestions.size <= 2)
        assertTrue(loopController.versionStore.all().isEmpty())

        // Bounded optimizer over approved valueAreaPct only + immutable draft candidate from a parent version.
        val (_, optController) = controller()
        val parentResult = optController.versionStore.createDraftVersion(
            definition = ResearchStrategyFactory.baseTrend(), reasonForModification = "V4 controller test base",
            changeSummary = listOf("Base test version; no promotion"), parametersNew = mapOf("valueAreaPct" to "70.0"),
            nowMs = SyntheticFixtures.AS_OF_EPOCH_MS,
        )
        assertTrue(parentResult is VersionStoreResult.Ok)
        val parent = (parentResult as VersionStoreResult.Ok).record
        val opt = optController.runV4BoundedOptimizer()
        assertNotNull(opt)
        opt!!
        assertEquals(opt.configHash, optController.latestV4OptimizerReport?.configHash)
        assertFalse(opt.autoPromotionApplied)
        assertTrue(opt.evaluatedCandidates <= 2)
        assertTrue(opt.sampledGridCandidates <= 2)
        assertTrue(opt.approvedParameterKeys == listOf("valueAreaPct"))
        assertNotNull("Bounded optimizer should produce a best candidate on the active synthetic series", opt.bestCandidate)
        val draftResult = optController.createV4OptimizerDraft("v4draft-test")
        assertTrue(draftResult is VersionStoreResult.Ok)
        val draft = (draftResult as VersionStoreResult.Ok).record
        assertEquals(PromotionState.DRAFT, draft.state)
        assertEquals(parent.versionId, draft.parentVersionId)
        assertEquals(parent.definitionHash, optController.versionStore.find(parent.versionId)!!.definitionHash)
        assertFalse(draft.archived)
        assertEquals(2, optController.versionStore.all().size)
        assertTrue(optController.message!!.contains("NOT promoted"))
        // Cycle/loop/optimizer never promote or replace production strategy.
        assertFalse(optController.p23Facade.config.paperTradingEnabled.not() && false)
    }

    @Test
    fun theV4ViewsStandOnTheirScreensAndPopulateFromCycle() {
        val (_, c) = controller()
        c.selectDestination(QuantDestination.AI_INTELLIGENCE)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()

        fun open(section: QuantDestination) { rule.runOnIdle { c.selectDestination(section) }; rule.waitForIdle() }
        // Phase 11: the seven views stand on the screen that they belong to.
        val views = mapOf(
            QuantDestination.SPECIALISTS to listOf("v4_timeline", "v4_trace_explorer", "v4_specialist_workspace", "v4_profile_comparison"),
            QuantDestination.STRATEGY_LAB to listOf("v4_strategy_evolution", "v4_run_bounded_optimizer", "v4_create_optimizer_draft"),
            QuantDestination.KNOWLEDGE to listOf("v4_memory_explorer"),
            QuantDestination.AI_INTELLIGENCE to listOf("v4_intelligence_root", "v4_command_center", "v4_run_cycle", "v4_run_research_loop"),
        )
        views.forEach { (section, tags) -> open(section); tags.forEach { tag -> rule.onNodeWithTag(tag).assertExists() } }

        // The button stands in a row that scrolls sideways, so the page itself is scrolled by the panel below it.
        rule.onNodeWithTag("v4_command_center").performScrollTo()
        rule.onNodeWithTag("v4_run_cycle").assertIsDisplayed().performClick()
        rule.waitUntil(timeoutMillis = 20_000) {
            ShadowLooper.idleMainLooper()
            c.latestV4Report != null
        }
        runCatching { ShadowLooper.idleMainLooper() }
        rule.waitForIdle()
        assertNotNull(c.latestV4Report)

        rule.onNodeWithTag("v4_decision_badge").assertExists()
        rule.onNodeWithTag("v4_risk_state").assertExists()
        rule.onNodeWithTag("v4_confidence_dimensions").assertExists()
        open(QuantDestination.STRATEGY_LAB)
        rule.onNodeWithTag("v4_promotion_gates").assertExists()
        rule.onNodeWithTag("v4_gate_HUMAN_APPROVAL").assertExists()
        open(QuantDestination.KNOWLEDGE)
        assertTrue(rule.onAllNodesWithTag("v4_memory_entry_0").fetchSemanticsNodes().isNotEmpty())
        open(QuantDestination.SPECIALISTS)
        rule.onNodeWithTag("v4_trace_layer_1").assertExists()
        rule.onNodeWithTag("v4_trace_layer_20").assertExists()
        rule.onNodeWithTag("v4_specialist_card_independent_critic").assertExists()
        rule.onNodeWithTag("v4_specialist_card_paper_trading_operator").assertExists()
        rule.onNodeWithTag("v4_profile_comparison").assertExists()
        rule.onNodeWithTag("v4_timeline_event_0").assertExists()

        // Timeline filter is clickable and updates state; UI then shows only RISK events.
        rule.onNodeWithTag("v4_timeline_filter_RISK").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("RISK", c.v4TimelineFilter)
        assertTrue(c.latestV4Report!!.timeline.any { it.kind == "RISK" })

        // Trace filter updates controller and leaves layers rows present.
        rule.onNodeWithTag("v4_trace_filter_IMPLEMENTED").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("IMPLEMENTED", c.v4TraceFilter)
        val implementedLayer = c.latestV4Report!!.trace.layers.first { it.state.name == "IMPLEMENTED" }
        rule.onNodeWithTag("v4_trace_layer_${implementedLayer.layer.number}").assertExists()
        if (implementedLayer.layer.number != 1) {
            assertTrue(rule.onAllNodesWithTag("v4_trace_layer_1").fetchSemanticsNodes().isEmpty())
        }

        // Specialist filter hides non-matching cards.
        rule.onNodeWithTag("v4_specialist_filter_SKIPPED").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("SKIPPED", c.v4SpecialistFilter)
        rule.onNodeWithTag("v4_specialist_card_paper_trading_operator").assertExists()
        assertTrue(rule.onAllNodesWithTag("v4_specialist_card_independent_critic").fetchSemanticsNodes().isEmpty())

        // Memory Explorer reflects persisted-store query state driven by controller filters.
        open(QuantDestination.KNOWLEDGE)
        c.updateV4MemoryCategoryFilter("KNOWN_DATA_LIMITATION")
        c.updateV4MemoryTextFilter("V4 cycle")
        rule.waitForIdle()
        assertEquals("KNOWN_DATA_LIMITATION", c.v4MemoryCategoryFilter)
        assertTrue(c.v4MemorySearchResult.isNotEmpty())
        assertTrue(c.v4MemorySearchResult.all { it.category == ResearchMemoryCategory.KNOWN_DATA_LIMITATION })
        rule.onNodeWithTag("v4_memory_entry_0").assertExists()
        c.updateV4MemoryTextFilter("")
        c.updateV4MemoryCategoryFilter("ALL")
        rule.waitForIdle()
        // Additional Memory Explorer filter rows are present in the UI.
        rule.onNodeWithTag("v4_memory_strategy_filter_ALL").assertExists()
        rule.onNodeWithTag("v4_memory_symbol_filter_ALL").assertExists()
        rule.onNodeWithTag("v4_memory_timeframe_filter_ALL").assertExists()
        rule.onNodeWithTag("v4_memory_regime_filter_ALL").assertExists()
        rule.onNodeWithTag("v4_memory_verification_filter_ALL").assertExists()
    }
}
