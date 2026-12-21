@file:OptIn(com.fot.core.autonomous.evolution.ConfirmationDialogOnly::class)

package com.fot.core.p23

import com.fot.core.autonomous.evolution.ConfirmationPurpose
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.HumanConfirmation
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyFlag
import com.fot.core.autonomous.evolution.StrategySignal
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.ParameterStabilitySurface
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentToolRegistry
import com.fot.core.p23.quant.AdaptiveProfileConfig
import com.fot.core.p23.quant.FootprintSettingsLibrary
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.SessionCalendar
import com.fot.core.p23.quant.VolumeDistributionMethod
import com.fot.core.p23.v4.ApprovedParameterRange
import com.fot.core.p23.v4.BoundedOptimizationBudget
import com.fot.core.p23.v4.BoundedStrategyOptimizer
import com.fot.core.p23.v4.GateStatus
import com.fot.core.p23.v4.OptimizerPolicy
import com.fot.core.p23.v4.PromotionEvidence
import com.fot.core.p23.v4.V4PromotionGate
import com.fot.core.p23.v4.V4PromotionGateEvaluator
import com.fot.core.p23.v4.V4ReviewCandidateFactory
import com.fot.core.strategy.model.OwnerApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigDecimal

/** V5 R07: optimizer allowlist policy file, FRAGILE surface on gate SENSITIVITY, review drafts and token reach. */
class R07OptimizerPolicyTest {
    private val now = 1_797_292_900_000L
    private val costs = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.0001, slippagePct = 0.01, latencyBars = 0)
    private val budget = BoundedOptimizationBudget(maxEvaluations = 2, maxGridCandidates = 2, maxBars = 90, timeoutMs = 60_000L)

    private fun dataset(count: Int = 90): InstitutionalReplayDataset {
        val series = P23TestFixtures.syntheticSeries(timeframe = Timeframe.H1, count = count)
        val tick = BigDecimal("0.00001")
        val profile = ProfileConfig(distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
        return InstitutionalReplayDataset(
            series = series, symbol = series.symbol, marketType = QuantMarketType.FOREX,
            quantTimeframe = QuantTimeframe.H1, tickSize = tick,
            sessionDefinition = SessionCalendar.FOREX_LONDON,
            profileConfig = profile, adaptiveConfig = AdaptiveProfileConfig(profile = profile, priorSessionsCount = 3, compositeSessionCount = 2, minBarsPerCandidate = 2),
            footprintSettings = FootprintSettingsLibrary.forMarket(QuantMarketType.FOREX, tick),
            trades = emptyList(), bookSnapshots = emptyList(),
            dataNotes = listOf("R07 test dataset: synthetic OHLCV only."),
        )
    }

    private fun policyDoc(params: String, schema: Int = 1, version: String = "test-policy-1") =
        """{"schemaVersion":$schema,"policyVersion":"$version","parameters":[$params]}"""

    private fun param(name: String, min: Double = 1.0, max: Double = 99.0, step: Double = 0.5, by: String = "owner") =
        """{"parameter":"$name","min":$min,"max":$max,"step":$step,"rationale":"r","approvedBy":"$by","approvedAt":"2026-12-20"}"""

    @Test
    fun bundledPolicyListsOnlyTheOwnerApprovedParameter() {
        val load = OptimizerPolicy.bundled()
        assertTrue(load.toString(), load is OptimizerPolicy.LoadResult.Ok)
        val policy = (load as OptimizerPolicy.LoadResult.Ok).policy
        assertEquals(setOf("valueAreaPct"), policy.keys)
        assertEquals("fot-optimizer-allowlist-1", policy.policyVersion)
        val entry = policy.entry("valueAreaPct")!!
        assertTrue(entry.approvedBy.isNotBlank() && entry.approvedAt.isNotBlank() && entry.rationale.isNotBlank())
    }

    @Test
    fun unlistedParameterIsRefusedWithParameterNotAllowed() {
        val report = BoundedStrategyOptimizer.run(
            dataset = dataset(), approvedRanges = listOf(ApprovedParameterRange("stopLossPct", 0.1, 1.0, 0.1)),
            costs = costs, budget = budget, nowMs = { now },
        )
        assertEquals("REJECTED_UNAPPROVED_PARAMETER", report.status)
        assertTrue(report.errors.toString(), report.errors.any { it.contains(BoundedStrategyOptimizer.PARAMETER_NOT_ALLOWED) && it.contains("stopLossPct") })
        assertEquals(0, report.evaluatedCandidates)
        assertEquals("fot-optimizer-allowlist-1", report.policyVersion)
        assertFalse(report.autoPromotionApplied)
    }

    @Test
    fun rangeOutsidePolicyBoundsIsInvalidSpec() {
        val report = BoundedStrategyOptimizer.run(
            dataset = dataset(), approvedRanges = listOf(ApprovedParameterRange("valueAreaPct", 0.5, 120.0, 2.0)),
            costs = costs, budget = budget, nowMs = { now },
        )
        assertEquals("REJECTED_INVALID_SPEC", report.status)
        assertTrue(report.errors.toString(), report.errors.any { it.contains("PARAMETER_OUT_OF_POLICY_BOUNDS") })
        assertEquals(0, report.evaluatedCandidates)
    }

    @Test
    fun invalidPolicyDocumentsAreRejectedAndTheOptimizerRefusesToRun() {
        val bad = listOf(
            "not json",
            policyDoc(param("a"), schema = 2),
            policyDoc(param("a"), version = ""),
            policyDoc(param("a", min = 5.0, max = 1.0)),
            policyDoc(param("a", step = 0.0)),
            policyDoc(param("a", by = "")),
            policyDoc(param("a") + "," + param("a")),
        )
        for (doc in bad) assertTrue(doc, OptimizerPolicy.parse(doc) is OptimizerPolicy.LoadResult.Invalid)
        val ok = OptimizerPolicy.parse(policyDoc(param("valueAreaPct") + "," + param("bins", 1.0, 10.0, 1.0)))
        assertEquals(setOf("valueAreaPct", "bins"), (ok as OptimizerPolicy.LoadResult.Ok).policy.keys)

        val report = BoundedStrategyOptimizer.run(
            dataset = dataset(), approvedRanges = listOf(ApprovedParameterRange("valueAreaPct", 68.0, 72.0, 2.0)),
            costs = costs, budget = budget, nowMs = { now },
            policyLoad = OptimizerPolicy.LoadResult.Invalid("missing"),
        )
        assertEquals("REJECTED_POLICY_UNAVAILABLE", report.status)
        assertEquals(0, report.evaluatedCandidates)
        assertTrue(report.errors.any { it.startsWith("POLICY_UNAVAILABLE") })
    }

    @Test
    fun fragileStabilitySurfaceFailsTheSensitivityGate() {
        val fragile = ParameterStabilitySurface.evaluate(mapOf(listOf(0) to 10.0, listOf(1) to 1.0, listOf(2) to 1.2, listOf(3) to 0.9), listOf(0))
        assertEquals(true, fragile.fragile)
        val plateau = ParameterStabilitySurface.evaluate(mapOf(listOf(0) to 1.0, listOf(1) to 1.0, listOf(2) to 1.1, listOf(3) to 0.95), listOf(0))
        assertEquals(false, plateau.fragile)
        val gate = { e: PromotionEvidence -> V4PromotionGateEvaluator.evaluate(e, evaluatedAtMs = now).gate(V4PromotionGate.SENSITIVITY)!! }
        val failed = gate(PromotionEvidence(stabilitySurface = fragile))
        assertEquals(GateStatus.FAIL, failed.status)
        assertTrue(failed.evidence, failed.evidence.contains("stability=FRAGILE"))
        // A stable surface is not itself a pass: the sensitivity grid evidence is still required.
        assertEquals(GateStatus.MISSING, gate(PromotionEvidence(stabilitySurface = plateau)).status)
    }

    private fun approvedVersion(store: StrategyVersionStore, version: String): String {
        val base = ResearchStrategyFactory.baseTrend()
        val id = (store.createDraftVersion(base.copy(version = version), "R07 test", listOf("test"), nowMs = now) as VersionStoreResult.Ok).record.versionId
        fun ev(kind: String, verdict: String) = EvidenceRef(kind, "$kind-$version", "$kind passed", true, verdict, createdAtEpochMs = now)
        assertTrue(store.submitCandidate(id, now) is VersionStoreResult.Ok)
        assertTrue(store.recordBacktest(id, ev("BACKTEST", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordWalkForward(id, ev("WALK_FORWARD", "RESEARCH_SUPPORTED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordOutOfSample(id, ev("OUT_OF_SAMPLE", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordPaperForward(id, ev("PAPER_FORWARD", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordRiskReview(id, ev("RISK_VALIDATION", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordCriticReview(id, ev("CRITIC_REVIEW", "APPROVE"), now) is VersionStoreResult.Ok)
        assertTrue(store.submitForHumanApproval(id, OwnerApproval("owner-1", now, "APPROVAL-$version"), now) is VersionStoreResult.Ok)
        return id
    }

    @Test
    fun reviewCandidateIsADraftAndNeverChangesTheActiveVersion() {
        val dir = File(System.getProperty("java.io.tmpdir"), "fot-r07-p23-" + System.nanoTime()).apply { mkdirs() }
        val store = StrategyVersionStore(File(dir, "versions.json")) { now }
        val id = approvedVersion(store, "4.0.0")
        val token = HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, id, "owner-1", "PROMOTE", 1, now)!!
        assertTrue(store.promoteApprovedVersion(id, token, now) is VersionStoreResult.Ok)
        val parent = store.find(id)!!
        val signals = listOf(StrategySignal(StrategyFlag.DEGRADATION_SUSPECTED, "CUSUM 3.1 > 3.0 after 12 paper trades"))

        assertEquals("NO_SIGNAL", (V4ReviewCandidateFactory.startReview(store, parent, emptyList(), "4.0.1", now) as VersionStoreResult.Error).code)
        assertEquals("NEW_VERSION_REQUIRED", (V4ReviewCandidateFactory.startReview(store, parent, signals, "4.0.0", now) as VersionStoreResult.Error).code)

        val draft = (V4ReviewCandidateFactory.startReview(store, parent, signals, "4.0.1", now) as VersionStoreResult.Ok).record
        assertEquals(PromotionState.DRAFT, draft.state)
        assertEquals(id, draft.parentVersionId)
        assertTrue(draft.changeSummary.any { it.contains(StrategyFlag.DEGRADATION_SUSPECTED.label) })
        assertEquals(id, store.activeVersionId(parent.strategyId))
        assertEquals(PromotionState.PROMOTED, store.find(id)!!.state)
        assertEquals("VERSION_EXISTS_IMMUTABLE", (V4ReviewCandidateFactory.startReview(store, parent, signals, "4.0.1", now) as VersionStoreResult.Error).code)
    }

    @Test
    fun onlyTheConfirmationDialogCanIssueATokenAndAgentToolsNeverSeeOne() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val mainSources = root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".git" && it.name != "test" && it.name != "androidTest" && it.name != "fot-v5" }
            .filter { it.isFile && it.extension == "kt" && it.path.contains("${File.separator}main${File.separator}") }
            .toList()
        assertTrue(mainSources.size > 50)
        // Code lines only: KDoc may name the marker when it explains who opts in.
        fun code(f: File) = f.readLines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/*") }.joinToString("\n")
        val issuers = mainSources.filter { Regex("OptIn\\([^)]*ConfirmationDialogOnly::class").containsMatchIn(code(it)) }.map { it.name }.toSet()
        assertEquals(setOf("HumanConfirmationDialog.kt"), issuers)
        assertEquals(emptyList<String>(), mainSources.filter { Regex("OptIn\\([^)]*LegacyPhraseConfirmation::class").containsMatchIn(code(it)) }.map { it.name })
        assertEquals(emptyList<String>(), mainSources.filter { it.readText().contains("PROMOTE_CONFIRMATION") && it.name != "StrategyVersionStore.kt" }.map { it.name })
        // The agent tool layer cannot name or construct a confirmation.
        val agentSources = mainSources.filter { it.path.contains("${File.separator}p23${File.separator}agent${File.separator}") }
        assertTrue(agentSources.isNotEmpty())
        assertEquals(emptyList<String>(), agentSources.filter { it.readText().contains("HumanConfirmation") }.map { it.name })
        val touchesToken = AgentToolRegistry::class.java.declaredMethods.filter { m ->
            m.returnType == HumanConfirmation::class.java || m.parameterTypes.any { it == HumanConfirmation::class.java }
        }
        assertEquals(emptyList<String>(), touchesToken.map { it.name })
    }
}
