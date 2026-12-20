package com.fot.core.p23

import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StateTransition
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchMemoryFile
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.agent.RunCardInput
import com.fot.core.p23.agent.MemoryRecordResult
import com.fot.core.p23.agent.knowledge.ClaimDraft
import com.fot.core.p23.agent.knowledge.KnowledgeChain
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeMigration
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.knowledge.LedgerQuery
import com.fot.core.p23.agent.knowledge.LedgerResult
import com.fot.core.p23.integrity.IntegrityGuardian
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.model.OwnerApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** V5 R03: seven-tier knowledge ledger over research memory (`fot-v5/07 §3`). */
class KnowledgeLedgerTest {
    private val now = 1_700_000_500_000L

    private fun tempDir(): File = Files.createTempDirectory("fot-r03-").toFile()

    private fun fixtureFile(dir: File): File {
        val text = requireNotNull(javaClass.classLoader.getResource("knowledge/research_memory_v1.json")).readText()
        return File(dir, "research_memory.json").also { it.writeText(text) }
    }

    private fun realCard(runId: String = "run-ledger") = RunCardBuilder.build(
        RunCardInput(
            runId = runId, researchQuestion = "Does the ledger hold?", datasetFingerprint = "fp2:abc", instrument = "EURUSD", timeframe = "1H",
            dataSourceIdentity = "catalog:ds-1", strategyVersion = "s-1", templateVersion = "t-1", engineVersion = "e-1",
            configurationHash = "cfg-1", costsAndAssumptions = "fixed", startedAtMs = 1, finishedAtMs = 2, reproducibilityInfo = "seed=1",
            syntheticResearchOnly = false,
        ),
    )

    private fun draft(synthetic: Boolean = false, licenceUnknown: Boolean = false, runId: String = "run-ledger") = ClaimDraft(
        runId = runId, statement = "Breakouts hold in London session", category = ResearchMemoryCategory.UNTESTED_ASSUMPTION,
        datasetIds = listOf("ds-1"), synthetic = synthetic, licenceUnknown = licenceUnknown,
    )

    private fun ledger(store: ResearchMemoryStore = ResearchMemoryStore(File(tempDir(), "m.json"), { now })) = KnowledgeLedger(store) { now } to store

    private fun accepted(r: LedgerResult): ResearchMemoryEntry {
        assertTrue("expected Accepted, got $r", r is LedgerResult.Accepted)
        return (r as LedgerResult.Accepted).entry
    }

    private fun rejectedCode(r: LedgerResult): String {
        assertTrue("expected Rejected, got $r", r is LedgerResult.Rejected)
        return (r as LedgerResult.Rejected).code
    }

    /** Records a T3 claim and walks it to T5 with the evidence each step needs. */
    private fun claimAtT5(l: KnowledgeLedger): String {
        val id = accepted(l.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, listOf("hypothesis:h-1"), "orchestrator")).id
        accepted(l.propose(id, KnowledgeTier.T4_BACKTEST_RESULT, listOf("experiment:exp-1", "runcard:run-ledger"), "orchestrator"))
        accepted(l.propose(id, KnowledgeTier.T5_OOS_VALIDATED, listOf("wfo:wfo-1", "r02:CSCV_PBO=PASS@p", "r02:DEFLATED_SHARPE=PASS@p"), "orchestrator"))
        return id
    }

    private fun promoted(approved: Boolean = true, state: PromotionState = PromotionState.PROMOTED) = StrategyVersionRecord(
        versionId = "v-9", strategyId = "s-1", strategyVersion = "1.0.9", name = "s", definition = StrategyCatalog.examples().first(),
        definitionHash = "h", state = state, reasonForModification = "r", changeSummary = emptyList(),
        approval = if (approved) OwnerApproval("owner-1", now, "APPROVE v-9") else null,
        stateHistory = if (approved) listOf(StateTransition(PromotionState.HUMAN_APPROVAL, PromotionState.PROMOTED, "owner approved", atEpochMs = now)) else emptyList(),
    )

    // --- Acceptance 1: seven tiers with entry rules ---

    @Test
    fun sevenTiersAreDefinedInOrderWithEntryRules() {
        assertEquals((1..7).toList(), KnowledgeTier.entries.map { it.level })
        KnowledgeTier.entries.forEach {
            assertTrue(it.displayName.isNotBlank())
            assertTrue(it.entryRule.isNotBlank())
            assertTrue(it.mover.isNotBlank())
        }
        assertEquals("Human only", KnowledgeTier.T6_PRODUCTION_APPROVED.mover)
        assertTrue(KnowledgeTier.T7_LIVE_OBSERVATION.entryRule.contains("never upgrades"))
    }

    // --- Migration v1 → v2 ---

    @Test
    fun committedV1FixtureMigratesWithCountParityAndCategoryMapping() {
        val dir = tempDir()
        val file = fixtureFile(dir)
        val original = file.readBytes()
        val store = ResearchMemoryStore(file, { now })
        val report = requireNotNull(store.lastMigration)
        assertTrue(report.notes.joinToString(), report.ok)
        assertEquals(1, report.fromVersion)
        assertEquals(KnowledgeMigration.CURRENT_SCHEMA, report.toVersion)
        assertEquals(report.countsBefore, report.countsAfter)
        assertEquals(10, store.all().size)
        val tiers = store.all().associate { it.id to it.tier }
        assertEquals(KnowledgeTier.T5_OOS_VALIDATED, tiers["mem-1"]) // verified, non-synthetic, completed card
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, tiers["mem-2"]) // synthetic card
        assertEquals(KnowledgeTier.T5_OOS_VALIDATED, tiers["mem-3"])
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, tiers["mem-4"]) // card missing
        assertEquals(KnowledgeTier.T3_RESEARCH_HYPOTHESIS, tiers["mem-5"])
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, tiers["mem-6"])
        assertEquals(KnowledgeTier.T3_RESEARCH_HYPOTHESIS, tiers["mem-7"])
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, tiers["mem-8"])
        assertNull(tiers["mem-9"]) // KNOWN_DATA_LIMITATION: attached limitation
        assertNull(tiers["mem-10"]) // STRATEGY_VERSION_HISTORY: link only
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, store.findById("mem-2")!!.licenceCap)
        assertNull(store.findById("mem-1")!!.licenceCap)
        assertTrue(store.findById("mem-4")!!.ledgerNote.contains("Capped at T4"))
        assertTrue(store.findById("mem-7")!!.ledgerNote.contains("No evidence references"))
        store.all().filter { it.tier != null }.forEach { e ->
            assertEquals(KnowledgeMigration.MIGRATION_ACTOR, e.transitions.single().actor)
            assertEquals(e.recordedAtMs, e.transitions.single().atMs)
        }
        assertTrue(store.verifyIntegrity().joinToString(), store.verifyIntegrity().isEmpty())
        // The v1 file is kept byte-for-byte; a reload reads v2 and does not migrate again.
        assertTrue(original.contentEquals(File(dir, "research_memory.json.v1-before-ledger").readBytes()))
        assertTrue(file.readText().contains("\"schemaVersion\":${KnowledgeMigration.CURRENT_SCHEMA}"))
        val reloaded = ResearchMemoryStore(file, { now + 1 })
        assertNull(reloaded.lastMigration)
        assertEquals(store.all(), reloaded.all())
    }

    @Test
    fun generatedTenThousandEntryStoreKeepsCountParity() {
        val cats = ResearchMemoryCategory.entries
        val entries = (1..10_000).map { i ->
            ResearchMemoryEntry(
                id = "g-$i", runId = "run-${i % 37}", category = cats[i % cats.size], statement = "Generated $i",
                evidenceRefs = if (i % 5 == 0) emptyList() else listOf("experiment:e-$i"), limitations = emptyList(),
                uncertaintyNote = "", recordedAtMs = now - i,
            )
        }
        val started = System.nanoTime()
        val (v2, report) = KnowledgeMigration.migrate(ResearchMemoryFile(entries, listOf(realCard("run-1"))))
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(report.ok)
        assertEquals(report.countsBefore, report.countsAfter)
        assertEquals(entries.map { it.id }, v2.entries.map { it.id })
        assertEquals(KnowledgeMigration.CURRENT_SCHEMA, v2.schemaVersion)
        val noTier = cats.filter { it == ResearchMemoryCategory.KNOWN_DATA_LIMITATION || it == ResearchMemoryCategory.STRATEGY_VERSION_HISTORY }
        assertEquals(entries.count { it.category in noTier }, report.tierCounts["NO_TIER"])
        assertEquals(entries.size, report.tierCounts.values.sum())
        println("R03 migration of 10,000 entries: ${elapsedMs} ms (JVM)")
    }

    @Test
    fun ledgerBenchmarkMigrationAndTierQuery() {
        assumeTrue("Opt-in benchmark: set FOT_BENCHMARK=1", System.getenv("FOT_BENCHMARK") == "1")
        val dir = tempDir()
        val cats = ResearchMemoryCategory.entries
        val entries = (1..10_000).map { i ->
            ResearchMemoryEntry("b-$i", "run-${i % 50}", cats[i % cats.size], "Bench $i", listOf("experiment:e-$i"), emptyList(), "", now - i, symbol = if (i % 2 == 0) "EURUSD" else "GBPUSD")
        }
        val file = File(dir, "bench.json")
        P23JsonStore(file, ResearchMemoryFile.serializer(), schemaVersion = 1, nowMs = { now }).save(ResearchMemoryFile(entries, emptyList(), 1))
        val migrations = (1..5).map {
            File(dir, "bench.json.v1-before-ledger").takeIf { it.exists() }?.copyTo(file, overwrite = true)?.also { File(dir, "bench.json.v1-before-ledger").delete() }
            val t = System.nanoTime(); val s = ResearchMemoryStore(file, { now }); val ms = (System.nanoTime() - t) / 1_000_000.0
            assertTrue(s.lastMigration!!.ok); ms
        }.sorted()
        val store = ResearchMemoryStore(file, { now })
        val l = KnowledgeLedger(store) { now }
        val queries = (1..21).map {
            val t = System.nanoTime()
            l.query(LedgerQuery(minTier = KnowledgeTier.T4_BACKTEST_RESULT, base = com.fot.core.p23.agent.MemoryQuery(symbol = "EURUSD", limit = 1_000)))
            (System.nanoTime() - t) / 1_000_000.0
        }.sorted()
        println("R03 benchmark (JVM): load+migrate 10,000 median=${migrations[2]} ms; tier query median=${queries[10]} ms")
        assertTrue(migrations[2] <= 2_000.0)
        assertTrue(queries[10] <= 50.0)
    }

    @Test
    fun legacyRecordPathGetsATierButNeverAboveT4() {
        val store = ResearchMemoryStore(File(tempDir(), "m.json"), { now })
        store.recordRunCard(realCard("run-r"))
        val r = store.record("run-r", ResearchMemoryCategory.VERIFIED_FINDING, "Verified via record()", listOf("experiment:e-1"))
        val entry = (r as MemoryRecordResult.Recorded).entry
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, entry.tier)
        assertEquals(KnowledgeMigration.RECORD_ACTOR, entry.transitions.single().actor)
        val limitation = (store.record("run-r", ResearchMemoryCategory.KNOWN_DATA_LIMITATION, "Gap in data", listOf("dq:1")) as MemoryRecordResult.Recorded).entry
        assertNull(limitation.tier)
        assertTrue(store.verifyIntegrity().isEmpty())
    }

    // --- Rule 1: one tier at a time, citing evidence ---

    @Test
    fun claimCannotJumpFromT3ToT5AndRejectionLeavesClaimUnchanged() {
        val (l, store) = ledger()
        val claim = accepted(l.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, listOf("hypothesis:h-1"), "user"))
        assertEquals(KnowledgeLedger.ONE_TIER_AT_A_TIME, rejectedCode(l.propose(claim.id, KnowledgeTier.T5_OOS_VALIDATED, listOf("wfo:1", "r02:x"), "orchestrator")))
        assertEquals(KnowledgeLedger.EVIDENCE_REQUIRED, rejectedCode(l.propose(claim.id, KnowledgeTier.T4_BACKTEST_RESULT, emptyList(), "orchestrator")))
        assertEquals(KnowledgeLedger.MISSING_TIER_EVIDENCE, rejectedCode(l.propose(claim.id, KnowledgeTier.T4_BACKTEST_RESULT, listOf("experiment:e-1"), "orchestrator")))
        assertEquals(claim, store.findById(claim.id))
        val t4 = accepted(l.propose(claim.id, KnowledgeTier.T4_BACKTEST_RESULT, listOf("experiment:e-1", "runcard:run-ledger"), "orchestrator"))
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, t4.tier)
        assertEquals(KnowledgeLedger.MISSING_TIER_EVIDENCE, rejectedCode(l.propose(claim.id, KnowledgeTier.T5_OOS_VALIDATED, listOf("wfo:1"), "orchestrator")))
        assertEquals(listOf(null, KnowledgeTier.T3_RESEARCH_HYPOTHESIS), t4.transitions.map { it.fromTier })
        assertEquals(KnowledgeLedger.ONE_TIER_AT_A_TIME, rejectedCode(l.record(draft(), KnowledgeTier.T5_OOS_VALIDATED, listOf("x:1"), "orchestrator")))
        assertEquals(KnowledgeLedger.EVIDENCE_REQUIRED, rejectedCode(l.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, emptyList(), "user")))
    }

    // --- Rule 2: T6 only through the promotion mirror ---

    @Test
    fun t6IsWrittenOnlyByMirroringAHumanApprovedPromotion() {
        val (l, store) = ledger()
        val id = claimAtT5(l)
        assertEquals(KnowledgeLedger.T6_HUMAN_ONLY, rejectedCode(l.propose(id, KnowledgeTier.T6_PRODUCTION_APPROVED, listOf("gates:all"), "orchestrator")))
        assertEquals(KnowledgeLedger.T6_HUMAN_ONLY, rejectedCode(l.record(draft(), KnowledgeTier.T6_PRODUCTION_APPROVED, listOf("gates:all"), "orchestrator")))
        assertEquals(KnowledgeLedger.T6_HUMAN_ONLY, rejectedCode(l.mirrorPromotion(id, promoted(approved = false))))
        assertEquals(KnowledgeLedger.T6_HUMAN_ONLY, rejectedCode(l.mirrorPromotion(id, promoted(state = PromotionState.HUMAN_APPROVAL))))
        assertEquals(KnowledgeTier.T5_OOS_VALIDATED, store.findById(id)!!.tier)
        val t6 = accepted(l.mirrorPromotion(id, promoted()))
        assertEquals(KnowledgeTier.T6_PRODUCTION_APPROVED, t6.tier)
        assertEquals(KnowledgeLedger.PROMOTION_MIRROR_ACTOR, t6.transitions.last().actor)
        assertTrue(t6.transitions.last().evidenceIds.containsAll(listOf("strategy-version:v-9", "approval:APPROVE v-9")))
        assertTrue(store.verifyIntegrity().isEmpty())
        // A lower claim cannot mirror a promotion.
        val t3 = accepted(l.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, listOf("hypothesis:h-2"), "user"))
        assertEquals(KnowledgeLedger.ONE_TIER_AT_A_TIME, rejectedCode(l.mirrorPromotion(t3.id, promoted())))
    }

    @Test
    fun t6OutsideTheMirrorIsAnIntegrityProblem() {
        val (l, store) = ledger()
        val id = claimAtT5(l)
        // Simulate a write that bypasses the ledger: append a correctly chained T6 move by another actor.
        store.updateEntry(id) { e ->
            val d = com.fot.core.p23.agent.knowledge.TierTransition(e.eventCount + 1, e.tier, KnowledgeTier.T6_PRODUCTION_APPROVED, listOf("x:1"), "rogue", now, KnowledgeChain.POLICY_VERSION, "", e.lastEventHash!!, "")
            e.copy(tier = KnowledgeTier.T6_PRODUCTION_APPROVED, transitions = e.transitions + d.copy(hash = KnowledgeChain.transitionHash(id, d)))
        }
        assertTrue(store.verifyIntegrity().any { it.contains("T6 written outside the promotion mirror") })
    }

    @Test
    fun noCodePathOtherThanThePromotionMirrorNamesT6() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val offenders = root.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".git" && it.name != "test" && it.name != "androidTest" }
            .filter { it.isFile && it.extension == "kt" && it.readText().contains("T6_PRODUCTION_APPROVED") }
            .map { it.name }
            .toSet()
        assertEquals(setOf("KnowledgeTier.kt", "KnowledgeLedger.kt", "RunCards.kt"), offenders)
        val ledgerSrc = root.walkTopDown().first { it.name == "KnowledgeLedger.kt" }.readText()
        // Inside the ledger, T6 appears only as a rejection target and in the mirror's transition.
        val writes = Regex("appendTransition\\([^)]*T6_PRODUCTION_APPROVED").findAll(ledgerSrc).count()
        assertEquals(1, writes)
        assertTrue(ledgerSrc.substringAfter("fun mirrorPromotion").contains("T6_PRODUCTION_APPROVED"))
        assertFalse(ledgerSrc.contains("fun approve") || ledgerSrc.contains("fun promote("))
    }

    // --- Rule 3: T7 never upgrades ---

    @Test
    fun liveObservationsAttachToT5OrT6WithoutChangingTheTier() {
        val (l, store) = ledger()
        val t3 = accepted(l.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, listOf("hypothesis:h-1"), "user"))
        assertEquals(KnowledgeLedger.OBSERVATION_REQUIRES_T5, rejectedCode(l.attachObservation(t3.id, "seen live", true, listOf("live:1"))))
        assertEquals(KnowledgeLedger.T7_NEVER_UPGRADES, rejectedCode(l.record(draft(), KnowledgeTier.T7_LIVE_OBSERVATION, listOf("live:1"), "live")))
        val id = claimAtT5(l)
        assertEquals(KnowledgeLedger.T7_NEVER_UPGRADES, rejectedCode(l.propose(id, KnowledgeTier.T7_LIVE_OBSERVATION, listOf("live:1"), "live")))
        val before = store.findById(id)!!
        val after = accepted(l.attachObservation(id, "contradicted in live session", supports = false, evidenceIds = listOf("live:2")))
        assertEquals(before.tier, after.tier)
        assertEquals(before.transitions, after.transitions)
        assertEquals(1, after.observations.size)
        assertFalse(after.observations.single().supports)
        assertTrue(store.verifyIntegrity().isEmpty())
    }

    // --- Rule 4: invalidation is append-only ---

    @Test
    fun invalidationIsAppendOnlyAndAReProposalAddsHistory() {
        val (l, store) = ledger()
        val claim = accepted(l.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, listOf("hypothesis:h-1"), "user"))
        accepted(l.propose(claim.id, KnowledgeTier.T4_BACKTEST_RESULT, listOf("experiment:e-1", "runcard:run-ledger"), "orchestrator"))
        assertEquals(KnowledgeLedger.EVIDENCE_REQUIRED, rejectedCode(l.invalidate(claim.id, "", listOf("x"))))
        val invalid = accepted(l.invalidate(claim.id, "Cost model bug found", listOf("experiment:e-2")))
        assertTrue(invalid.isInvalidated)
        assertEquals(2, invalid.transitions.size)
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, invalid.tier)
        assertTrue(l.query(LedgerQuery(includeInvalidated = false)).none { it.id == claim.id })
        val reopened = accepted(l.propose(claim.id, KnowledgeTier.T5_OOS_VALIDATED, listOf("wfo:w-2", "r02:DEFLATED_SHARPE=PASS@p"), "orchestrator"))
        assertFalse(reopened.isInvalidated)
        assertEquals(1, reopened.invalidations.size)
        assertEquals(listOf(1, 2, 4), reopened.transitions.map { it.sequence })
        assertEquals(3, reopened.invalidations.single().sequence)
        assertTrue(store.verifyIntegrity().isEmpty())
    }

    // --- Rule 5: synthetic or UNKNOWN licence caps at T4 ---

    @Test
    fun syntheticClaimProposedForT5IsRejectedWithTierCapSynthetic() {
        val (l, store) = ledger()
        val claim = accepted(l.record(draft(synthetic = true), KnowledgeTier.T4_BACKTEST_RESULT, listOf("experiment:e-1", "runcard:run-ledger"), "orchestrator"))
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, claim.licenceCap)
        val r = l.propose(claim.id, KnowledgeTier.T5_OOS_VALIDATED, listOf("wfo:w-1", "r02:CSCV_PBO=PASS@p"), "orchestrator")
        assertEquals(KnowledgeLedger.TIER_CAP_SYNTHETIC, rejectedCode(r))
        assertEquals(claim, store.findById(claim.id))
    }

    @Test
    fun unknownLicenceClaimProposedForT5IsRejectedWithTierCapLicence() {
        val (l, _) = ledger()
        val claim = accepted(l.record(draft(licenceUnknown = true), KnowledgeTier.T4_BACKTEST_RESULT, listOf("experiment:e-1", "runcard:run-ledger"), "orchestrator"))
        assertEquals(KnowledgeLedger.TIER_CAP_LICENCE, rejectedCode(l.propose(claim.id, KnowledgeTier.T5_OOS_VALIDATED, listOf("wfo:w-1", "r02:x"), "orchestrator")))
    }

    @Test
    fun migratedSyntheticFindingStaysCappedAtT4() {
        val store = ResearchMemoryStore(fixtureFile(tempDir()), { now })
        val l = KnowledgeLedger(store) { now }
        assertEquals(KnowledgeTier.T4_BACKTEST_RESULT, store.findById("mem-2")!!.tier)
        assertEquals(KnowledgeLedger.TIER_CAP_SYNTHETIC, rejectedCode(l.propose("mem-2", KnowledgeTier.T5_OOS_VALIDATED, listOf("wfo:w", "r02:x"), "orchestrator")))
        assertEquals("NOT_A_TIERED_CLAIM", rejectedCode(l.propose("mem-9", KnowledgeTier.T1_HISTORICAL_OBSERVATION, listOf("x:1"), "user")))
    }

    // --- Integrity chain ---

    @Test
    fun tamperedChainBlocksTransitionsAndFailsIntegrityGuardian() {
        val dir = tempDir()
        val store = ResearchMemoryStore(File(dir, "m.json"), { now })
        val card = realCard()
        store.recordRunCard(card)
        val l = KnowledgeLedger(store) { now }
        val id = accepted(l.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, listOf("hypothesis:h-1"), "user")).id
        accepted(l.propose(id, KnowledgeTier.T4_BACKTEST_RESULT, listOf("experiment:e-1", "runcard:${card.cardHash}"), "orchestrator"))
        val guardian = IntegrityGuardian(null) { now }
        assertTrue(guardian.verifyResearchEvidence(card, emptyList(), store.all()).passed)

        // Edit history without re-hashing (what a tamper looks like).
        store.updateEntry(id) { e -> e.copy(transitions = e.transitions.mapIndexed { i, t -> if (i == 0) t.copy(evidenceIds = listOf("hypothesis:forged")) else t }) }
        assertTrue(store.verifyIntegrity().any { it.contains("hash mismatch") })
        assertFalse(guardian.verifyResearchEvidence(card, emptyList(), store.all()).passed)
        val held = KnowledgeLedger(store) { now }
        assertNotNull(held.integrityHold)
        assertEquals(KnowledgeLedger.INTEGRITY_FAILED, rejectedCode(held.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, listOf("h:2"), "user")))
        assertFalse(held.clearIntegrityHold(""))
        assertTrue(held.clearIntegrityHold("reviewer-1"))
        // The broken claim itself stays blocked after review; other claims may proceed.
        assertEquals(KnowledgeLedger.INTEGRITY_FAILED, rejectedCode(held.propose(id, KnowledgeTier.T5_OOS_VALIDATED, listOf("wfo:1", "r02:x"), "orchestrator")))
    }

    @Test
    fun integrityGuardianRequiresExperimentAndRunCardForLedgerMovesIntoT4() {
        val store = ResearchMemoryStore(File(tempDir(), "m.json"), { now })
        val card = realCard()
        store.recordRunCard(card)
        val l = KnowledgeLedger(store) { now }
        val id = accepted(l.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, listOf("hypothesis:h-1"), "user")).id
        // Cites a different Run Card: chain intact, but the Run Card link is wrong.
        accepted(l.propose(id, KnowledgeTier.T4_BACKTEST_RESULT, listOf("experiment:e-1", "runcard:someone-else"), "orchestrator"))
        val check = IntegrityGuardian(null) { now }.verifyResearchEvidence(card, emptyList(), store.all())
        assertFalse(check.passed)
        assertTrue(check.checks.contains("knowledge_ledger"))
    }

    @Test
    fun tierQueriesFilterByTierAndMinimumTier() {
        val (l, _) = ledger()
        claimAtT5(l)
        accepted(l.record(draft(), KnowledgeTier.T1_HISTORICAL_OBSERVATION, listOf("measure:1"), "engine"))
        accepted(l.record(draft(), KnowledgeTier.T3_RESEARCH_HYPOTHESIS, listOf("hypothesis:h-3"), "user"))
        assertEquals(1, l.query(LedgerQuery(tiers = setOf(KnowledgeTier.T1_HISTORICAL_OBSERVATION))).size)
        assertEquals(listOf(KnowledgeTier.T5_OOS_VALIDATED), l.query(LedgerQuery(minTier = KnowledgeTier.T4_BACKTEST_RESULT)).map { it.tier })
        assertEquals(3, l.query(LedgerQuery()).size)
    }
}
