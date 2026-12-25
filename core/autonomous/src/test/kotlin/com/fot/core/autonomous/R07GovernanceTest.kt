@file:OptIn(com.fot.core.autonomous.evolution.ConfirmationDialogOnly::class)

package com.fot.core.autonomous

import com.fot.core.autonomous.evolution.ConfirmationDialogOnly
import com.fot.core.autonomous.evolution.ConfirmationPurpose
import com.fot.core.autonomous.evolution.DegradationMonitor
import com.fot.core.autonomous.evolution.DegradationPolicy
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.HumanConfirmation
import com.fot.core.autonomous.evolution.LegacyPhraseConfirmation
import com.fot.core.autonomous.evolution.MonitorStatus
import com.fot.core.autonomous.evolution.OosBaseline
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyFlag
import com.fot.core.autonomous.evolution.StrategyReviewSignals
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.ParameterStabilitySurface
import com.fot.core.strategy.model.OwnerApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier
import java.util.Locale

/** V5 R07: degradation monitor, human confirmation token, rollback governance and version schema 2. */
class R07GovernanceTest {
    private val now = 1_700_000_000_000L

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

    private fun promoteToken(id: String) = HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, id, "owner-1", "PROMOTE", 1, now)!!
    private fun rollbackToken(id: String) = HumanConfirmation.issue(ConfirmationPurpose.ROLLBACK, id, "owner-1", "", 2, now)!!

    // ------------------------------------------------------------------ CUSUM

    private fun baseline(rs: List<Double>, regimes: Map<String, Int> = emptyMap()) = OosBaseline(rs, "exp-1", regimes, now)

    @Test
    fun cusumKnownAnswer() {
        // Baseline: 15×(+1R), 15×(−0.5R) → μ = 0.25, σ = sqrt(Σ(x−μ)²/29) = sqrt(30·0.5625/29) = 0.762770...
        val base = baseline(List(15) { 1.0 } + List(15) { -0.5 })
        val sigma = kotlin.math.sqrt(30 * 0.5625 / 29)
        // The slack is half of the edge. The threshold is the one that gives a false alarm in 338 trades.
        val k = 0.25 / 2
        val h = DegradationPolicy.DEFAULT.thresholdSigma(k / sigma) * sigma
        val m = DegradationMonitor("v1", base)
        // Each −1R loss adds (μ − k) − x = 0.25 − k + 1 to S.
        val step = 0.25 - k + 1.0
        var expected = 0.0
        for (i in 1..5) {
            m.update(-1.0)
            expected = maxOf(0.0, expected + step)
            assertEquals(expected, m.state.cusum, 1e-12)
        }
        // After t losses S = t·step; the alarm fires at the first t >= minPaperTrades with S > h.
        val firstAlarm = (1..100).first { it >= 5 && it * step > h }
        val st = DegradationMonitor.evaluate("v1", base, List(firstAlarm) { -1.0 })
        assertEquals(MonitorStatus.DEGRADATION_SUSPECTED, st.status)
        assertEquals(firstAlarm, st.alarmAtTrade)
        assertEquals(MonitorStatus.MONITORING, DegradationMonitor.evaluate("v1", base, List(firstAlarm - 1) { -1.0 }).status)
        // Results at the baseline mean never accumulate.
        assertEquals(0.0, DegradationMonitor.evaluate("v1", base, List(200) { 0.25 }).cusum, 0.0)
    }

    /** A rule that wins twice its risk and had an edge of 0.2 R, which is a usual one. */
    @Test
    fun aLostEdgeIsNoticedInTimeWithoutMoreFalseAlarms() {
        assertEquals("the old threshold belongs to the old slack", 4.0, DegradationPolicy.DEFAULT.thresholdSigma(0.5), 0.01)
        val base = baseline(List(40) { 2.0 } + List(60) { -1.0 })
        assertEquals(0.2, base.mean!!, 1e-9)
        val random = java.util.Random(4)
        fun alarmAfter(wins: Double): Int = DegradationMonitor("v", base).let { m ->
            var n = 1
            while (n < 5_000 && m.update(if (random.nextDouble() < wins) 2.0 else -1.0) != MonitorStatus.DEGRADATION_SUSPECTED) n++
            n
        }
        val gone = List(400) { alarmAfter(1.0 / 3) }.sorted()
        assertTrue("half of the losses are noticed after ${gone[200]} trades", gone[200] in 60..100)
        val same = List(400) { alarmAfter(0.4) }.average()
        assertTrue("a false alarm in $same trades", same in 280.0..420.0)
    }

    @Test
    fun monitorIsInactiveWithAReasonInsteadOfPassing() {
        assertEquals(MonitorStatus.INACTIVE, DegradationMonitor("v", null).state.status)
        assertTrue(DegradationMonitor("v", null).state.reason.contains("No OOS baseline"))
        assertTrue(DegradationMonitor("v", baseline(List(5) { 1.0 })).state.reason.contains("needs 30"))
        assertTrue(DegradationMonitor("v", baseline(List(40) { 1.0 })).state.reason.contains("zero spread"))
        val m = DegradationMonitor("v", baseline(List(15) { 1.0 } + List(15) { -0.5 }))
        assertEquals(MonitorStatus.INACTIVE, m.update(Double.NaN))
        // A non-finite input stops monitoring; it never silently passes afterwards.
        assertEquals(MonitorStatus.INACTIVE, m.update(-5.0))
        assertTrue(m.state.reason.contains("non-finite"))
    }

    @Test
    fun monitorAndSignalsNeverMutateVersions() {
        val dir = P22TestFixtures.tempDir("r07")
        val file = File(dir, "versions.json")
        val store = StrategyVersionStore(file) { now }
        val id = approvedVersion(store, "3.0.0")
        assertTrue(store.promoteApprovedVersion(id, promoteToken(id), now) is VersionStoreResult.Ok)
        val surface = ParameterStabilitySurface.evaluate(mapOf(listOf(0) to 10.0, listOf(1) to 1.0, listOf(2) to 1.2, listOf(3) to 0.9), listOf(0))
        assertTrue(store.attachResearchMetadata(id, baseline(List(15) { 1.0 } + List(15) { -0.5 }, mapOf("TREND" to 25, "RANGE" to 2)), surface, now) is VersionStoreResult.Ok)
        val before = store.all()
        val fileBefore = file.readText()
        val (state, signals) = StrategyReviewSignals.evaluate(store.find(id)!!, List(40) { -1.0 }, currentRegime = "RANGE")
        assertEquals(MonitorStatus.DEGRADATION_SUSPECTED, state.status)
        assertEquals(setOf(StrategyFlag.DEGRADATION_SUSPECTED, StrategyFlag.REGIME_UNFAMILIAR, StrategyFlag.FRAGILE_PARAMETERS), signals.map { it.flag }.toSet())
        assertEquals(before, store.all())
        assertEquals(fileBefore, file.readText())
        assertEquals(id, store.activeVersionId(store.find(id)!!.strategyId))
        assertNull(StrategyReviewSignals.regimeSignal(store.find(id)!!.oosBaseline, "TREND"))
        // The monitor holds no store, engine or controller it could act through.
        val fieldTypes = DegradationMonitor::class.java.declaredFields.map { it.type.name }
        assertTrue(fieldTypes.none { it.contains("Store") || it.contains("Engine") || it.contains("Controller") })
        // Metadata is write-once.
        assertEquals("BASELINE_ALREADY_SET", (store.attachResearchMetadata(id, baseline(listOf(1.0)), null, now) as VersionStoreResult.Error).code)
    }

    /** §11: per-trade update is O(1) and <= 1 ms on JVM (printed for the evidence report). */
    @Test
    fun monitorUpdateBenchmarkJvm() {
        val m = DegradationMonitor("v", baseline(List(15) { 1.0 } + List(15) { -0.5 }), DegradationPolicy(falseAlarmTrades = 1e12))
        repeat(50_000) { m.update(if (it % 2 == 0) 0.4 else -0.3) }
        val n = 1_000_000
        val t0 = System.nanoTime()
        repeat(n) { m.update(if (it % 2 == 0) 0.4 else -0.3) }
        val perUpdateNs = (System.nanoTime() - t0).toDouble() / n
        println("R07 monitor benchmark (JVM): updates=$n perUpdateNs=${"%.1f".format(Locale.ROOT, perUpdateNs)}")
        assertTrue("per update $perUpdateNs ns", perUpdateNs <= 1_000_000.0)
    }

    // ------------------------------------------------------------------ HumanConfirmation

    @Test
    fun tokenCannotBeConstructedOrDecodedOutsideTheDialogFactory() {
        val cls = HumanConfirmation::class.java
        // Kotlin adds a synthetic accessor constructor for the companion; synthetic members cannot be called from source.
        assertTrue("no public constructor", cls.declaredConstructors.filterNot { it.isSynthetic }.all { Modifier.isPrivate(it.modifiers) })
        // Not @Serializable: no generated serializer, so no JSON, tool or AI input can decode one.
        assertTrue(cls.declaredClasses.none { it.simpleName == "\$serializer" })
        assertTrue(HumanConfirmation.Companion::class.java.declaredMethods.none { it.name == "serializer" })
        // The only factory requires the dialog opt-in.
        val issue = HumanConfirmation.Companion::class.java.declaredMethods.single { it.name == "issue" }
        assertNotNull(issue.getAnnotation(ConfirmationDialogOnly::class.java))
        // Every promote/rollback entry point needs a token, except the deprecated phrase path behind its own opt-in.
        val entry = StrategyVersionStore::class.java.declaredMethods.filter { (it.name == "promoteApprovedVersion" || it.name == "rollbackTo") && Modifier.isPublic(it.modifiers) }
        assertTrue(entry.isNotEmpty())
        entry.forEach { m ->
            val takesToken = m.parameterTypes.any { it == HumanConfirmation::class.java }
            assertTrue("${m.name}${m.parameterTypes.toList()} must take a HumanConfirmation or be the legacy opt-in path", takesToken || m.getAnnotation(LegacyPhraseConfirmation::class.java) != null)
        }
        assertTrue(entry.filter { it.name == "rollbackTo" }.all { m -> m.parameterTypes.any { it == HumanConfirmation::class.java } })
    }

    @Test
    fun dialogInputRulesFollowV5Dec07() {
        assertNull(HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, "v", "owner", "promote", 1, now))
        assertNull(HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, "v", " ", "PROMOTE", 1, now))
        assertNull(HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, "", "owner", "PROMOTE", 1, now))
        assertNull(HumanConfirmation.issue(ConfirmationPurpose.ROLLBACK, "v", "owner", "", 1, now))
        assertNotNull(HumanConfirmation.issue(ConfirmationPurpose.ROLLBACK, "v", "owner", "", 2, now))
    }

    @Test
    fun promotionNeedsAMatchingSingleUseToken() {
        val store = StrategyVersionStore(null) { now }
        val id = approvedVersion(store, "4.0.0")
        val sid = store.find(id)!!.strategyId
        assertEquals("CONFIRMATION_PURPOSE_MISMATCH", (store.promoteApprovedVersion(id, rollbackToken(id), now) as VersionStoreResult.Error).code)
        assertEquals("CONFIRMATION_TARGET_MISMATCH", (store.promoteApprovedVersion(id, promoteToken("other@1"), now) as VersionStoreResult.Error).code)
        assertNull(store.activeVersionId(sid))
        val token = promoteToken(id)
        val ok = store.promoteApprovedVersion(id, token, now) as VersionStoreResult.Ok
        assertEquals(PromotionState.PROMOTED, ok.record.state)
        assertEquals(token.tokenId, ok.record.confirmations.single().tokenId)
        assertEquals(ConfirmationPurpose.PROMOTE, ok.record.confirmations.single().purpose)
        assertEquals("CONFIRMATION_REUSED", (store.promoteApprovedVersion(id, token, now) as VersionStoreResult.Error).code)
    }

    @Test
    fun rollbackNeedsReasonAndTokenAndRecordsBoth() {
        val dir = P22TestFixtures.tempDir("r07rb")
        val file = File(dir, "versions.json")
        val store = StrategyVersionStore(file) { now }
        val v1 = approvedVersion(store, "5.0.0")
        assertTrue(store.promoteApprovedVersion(v1, promoteToken(v1), now) is VersionStoreResult.Ok)
        val v2 = approvedVersion(store, "5.1.0")
        assertTrue(store.promoteApprovedVersion(v2, promoteToken(v2), now) is VersionStoreResult.Ok)
        val sid = store.find(v1)!!.strategyId
        assertEquals(v2, store.activeVersionId(sid))

        assertEquals("REASON_REQUIRED", (store.rollbackTo(sid, v1, " ", rollbackToken(v1), now) as VersionStoreResult.Error).code)
        assertEquals("CONFIRMATION_PURPOSE_MISMATCH", (store.rollbackTo(sid, v1, "drawdown", promoteToken(v1), now) as VersionStoreResult.Error).code)
        assertEquals("ALREADY_ACTIVE", (store.rollbackTo(sid, v2, "noop", rollbackToken(v2), now) as VersionStoreResult.Error).code)
        assertEquals(v2, store.activeVersionId(sid))

        val token = rollbackToken(v1)
        assertTrue(store.rollbackTo(sid, v1, "Paper drawdown beyond policy", token, now, warnings = listOf("ledger claim invalidated")) is VersionStoreResult.Ok)
        assertEquals(v1, store.activeVersionId(sid))
        val rb = store.rollbackHistory().single()
        assertEquals(token.tokenId, rb.confirmation?.tokenId)
        assertEquals(listOf("ledger claim invalidated"), rb.warnings)
        // A token names one target: it cannot be pointed at another version.
        assertEquals("CONFIRMATION_TARGET_MISMATCH", (store.rollbackTo(sid, v2, "again", token, now) as VersionStoreResult.Error).code)

        // Reloaded store keeps the records and still refuses the consumed token.
        val reopened = StrategyVersionStore(file) { now }
        assertEquals(v1, reopened.activeVersionId(sid))
        assertEquals(token.tokenId, reopened.rollbackHistory().single().confirmation?.tokenId)
        assertEquals("CONFIRMATION_REUSED", (reopened.rollbackTo(sid, v1, "x", token, now) as VersionStoreResult.Error).code)
    }

    @Test
    fun schemaOneVersionFileLoadsAndMigrates() {
        val dir = P22TestFixtures.tempDir("r07mig")
        val file = File(dir, "versions.json")
        // Write a store, then rewrite it as schema 1 without the R07 fields (exactly what pre-R07 builds wrote).
        val seed = StrategyVersionStore(file) { now }
        val id = approvedVersion(seed, "6.0.0")
        val json = kotlinx.serialization.json.Json.parseToJsonElement(file.readText()) as kotlinx.serialization.json.JsonObject
        val versions = (json["versions"] as kotlinx.serialization.json.JsonArray).map { v ->
            kotlinx.serialization.json.JsonObject((v as kotlinx.serialization.json.JsonObject).filterKeys { it !in setOf("oosBaseline", "stabilitySurface", "confirmations") })
        }
        val v1 = kotlinx.serialization.json.JsonObject(json + mapOf("schemaVersion" to kotlinx.serialization.json.JsonPrimitive(1), "versions" to kotlinx.serialization.json.JsonArray(versions)))
        file.writeText(v1.toString())

        val store = StrategyVersionStore(file) { now }
        assertNull(store.lastLoadWarning?.takeIf { it.contains("Unsupported") })
        val rec = store.find(id)!!
        assertEquals(PromotionState.HUMAN_APPROVAL, rec.state)
        assertNull(rec.oosBaseline)
        assertTrue(rec.confirmations.isEmpty())
        assertTrue(store.promoteApprovedVersion(id, promoteToken(id), now) is VersionStoreResult.Ok)
        assertTrue(File(dir, "versions.json" + StrategyVersionStore.LEGACY_BACKUP_SUFFIX).exists())
        assertTrue(file.readText().contains("\"schemaVersion\":${StrategyVersionStore.SCHEMA_VERSION}"))
        assertFalse(File(dir, "versions.json" + StrategyVersionStore.LEGACY_BACKUP_SUFFIX).readText().contains("confirmations"))
    }
}
