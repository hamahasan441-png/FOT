package com.fot.core.p23

import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.p23.research.ResearchArtifact
import com.fot.core.p23.agent.ResearchRunCard
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.agent.RunCardInput
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.integrity.HumanAuthorization
import com.fot.core.p23.integrity.IntegrityGuardian
import com.fot.core.p23.integrity.RollbackResult
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class IntegrityGuardianTest {
    @Serializable
    data class Payload(val value: String, val count: Int = 0)

    private val now = 1_797_292_900_000L
    private fun tempDir(): File = File(System.getProperty("java.io.tmpdir"), "fot-p23-ig-" + System.nanoTime()).apply { mkdirs() }

    @Test
    fun json_store_is_atomic_has_backups_recovers_backup_quarantines_corruption_and_refuses_newer_schema() {
        val dir = tempDir()
        val file = File(dir, "store.json")
        val store = P23JsonStore(file, Payload.serializer(), 1, nowMs = { now })
        assertTrue(store.load() is StoreLoadResult.Empty)
        assertTrue(store.save(Payload("v1", 1)))
        assertFalse(File(dir, "store.json.tmp").exists())
        val loaded = store.load()
        assertTrue(loaded is StoreLoadResult.Loaded)
        assertEquals(Payload("v1", 1), (loaded as StoreLoadResult.Loaded).value)
        assertFalse(loaded.recoveredFromBackup)

        // Second save creates backup of v1.
        assertTrue(store.save(Payload("v2", 2)))
        assertTrue(File(dir, "store.json.bak1").exists())
        assertEquals(Payload("v2", 2), (store.load() as StoreLoadResult.Loaded).value)

        // Corrupt primary: quarantined, backup recovered, no data deleted.
        file.writeText("{corrupt json")
        val recovered = store.load()
        assertTrue(recovered is StoreLoadResult.Loaded)
        assertTrue((recovered as StoreLoadResult.Loaded).recoveredFromBackup)
        assertEquals(Payload("v1", 1), recovered.value)
        assertTrue(File(dir, "quarantine").listFiles()!!.any { it.name.contains("store.json.corrupt-") })
        assertFalse(file.exists())
        // After load, save still works and writes new primary.
        assertTrue(store.save(Payload("v3", 3)))
        assertEquals(Payload("v3", 3), (store.load() as StoreLoadResult.Loaded).value)

        // Newer schema is never overwritten.
        val newer = File(dir, "newer.json")
        newer.writeText("{\"schemaVersion\":99,\"writtenAtEpochMs\":1,\"payloadSha256\":\"x\",\"payload\":{}}")
        val newerStore = P23JsonStore(newer, Payload.serializer(), 1, nowMs = { now })
        val result = newerStore.load()
        assertTrue(result is StoreLoadResult.Corrupt)
        assertTrue((result as StoreLoadResult.Corrupt).newerSchema)
        assertTrue(newerStore.blockedByNewerSchema)
        assertFalse(newerStore.save(Payload("should-not-write", 0)))
        assertTrue(newer.exists())
        assertTrue(newer.readText().contains("\"schemaVersion\":99"))
        assertNotNull(newerStore.lastSaveWarning)

        // Tampered payload hash is detected.
        val tampered = File(dir, "tampered.json")
        val payloadJson = "{\"value\":\"hello\",\"count\":1}"
        tampered.writeText("{\"schemaVersion\":1,\"writtenAtEpochMs\":1,\"payloadSha256\":\"${"0".repeat(64)}\",\"payload\":$payloadJson}")
        val tamperedStore = P23JsonStore(tampered, Payload.serializer(), 1, nowMs = { now })
        assertTrue(tamperedStore.load() is StoreLoadResult.Corrupt)
    }

    @Test
    fun guardian_verifies_evidence_hash_and_requires_human_authorization_for_rollback() {
        val dir = tempDir()
        val guardian = IntegrityGuardian(File(dir, "quarantine"), { now })
        val card = RunCardBuilder.build(
            RunCardInput(
                runId = "r1", researchQuestion = "q", datasetFingerprint = "fp", instrument = "EURUSD", timeframe = "1H",
                dataSourceIdentity = "synthetic-demo-fixture", strategyVersion = "s@1", templateVersion = "t@1", engineVersion = "e1",
                configurationHash = "cfg", costsAndAssumptions = "costs", startedAtMs = now, finishedAtMs = now + 1,
                reproducibilityInfo = "dataset=fp; config=cfg", status = "COMPLETED",
            ),
        )
        assertTrue(guardian.verifyRunCard(card).passed)
        val tampered: ResearchRunCard = card.copy(resultMetrics = mapOf("fake" to "1"))
        assertFalse(guardian.verifyRunCard(tampered).passed)

        val artifact = ResearchArtifact("a1", "RAW", Hashing.sha256("{\"x\":1}"), "{\"x\":1}", 7)
        assertTrue(guardian.verifyArtifact(artifact).passed)
        assertFalse(guardian.verifyArtifact(artifact.copy(sha256 = "0".repeat(64))).passed)

        val strategy = ResearchStrategyFactory.baseTrend()
        val hash = guardian.definitionHash(strategy)
        assertTrue(guardian.verifyStrategyDefinition(strategy, hash).passed)
        assertFalse(guardian.verifyStrategyDefinition(strategy, "deadbeef").passed)

        // Corrupt file quarantine preserves data.
        val corrupt = File(dir, "uncertain.json").apply { writeText("uncertain user data") }
        val quarantined = guardian.quarantineCorruptFile(corrupt, "test corruption")
        assertNotNull(quarantined)
        assertTrue(quarantined!!.exists())
        assertEquals("uncertain user data", quarantined.readText())
        assertTrue(corrupt.exists())

        // Rollback requires explicit human authorization and confirmation phrase; current target preserved.
        val target = File(dir, "data.json").apply { writeText("current-data") }
        val backup = File(dir, "data.json.bak1").apply { writeText("backup-data") }
        val noAuth = guardian.rollbackFromBackup(target, backup, null)
        assertTrue(noAuth is RollbackResult.Rejected)
        assertEquals("HUMAN_AUTHORIZATION_REQUIRED", (noAuth as RollbackResult.Rejected).code)
        assertEquals("current-data", target.readText())
        val wrongPhrase = guardian.rollbackFromBackup(target, backup, HumanAuthorization("owner", "yes", now))
        assertEquals("HUMAN_AUTHORIZATION_REQUIRED", (wrongPhrase as RollbackResult.Rejected).code)
        val missingBackup = guardian.rollbackFromBackup(target, File(dir, "missing.bak"), HumanAuthorization("owner", HumanAuthorization.RESTORE_PHRASE, now))
        assertEquals("BACKUP_MISSING", (missingBackup as RollbackResult.Rejected).code)
        val restored = guardian.rollbackFromBackup(target, backup, HumanAuthorization("owner", HumanAuthorization.RESTORE_PHRASE, now))
        assertTrue(restored is RollbackResult.Restored)
        assertEquals("backup-data", target.readText())
        val safetyPath = (restored as RollbackResult.Restored).previousPreservedAt
        assertNotNull(safetyPath)
        assertEquals("current-data", File(safetyPath!!).readText())
        assertEquals(Hashing.sha256("backup-data"), restored.backupSha256)
        assertTrue(guardian.auditTrail().any { it.action == "rollback" && it.result == "RESTORED" })
        assertTrue(guardian.auditTrail().any { it.action == "rollback" && it.result == "REJECTED" })

        val assessment = guardian.assessSeparateGuardian()
        assertFalse(assessment.separateGuardianServiceJustified)
        assertTrue(assessment.distributedControls.size >= 6)
        assertTrue(assessment.notClaimed.any { it.contains("not proof of business-logic correctness") })
    }
}
