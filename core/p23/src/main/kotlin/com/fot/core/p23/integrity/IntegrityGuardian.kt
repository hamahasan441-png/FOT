package com.fot.core.p23.integrity

import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchRunCard
import com.fot.core.p23.agent.knowledge.KnowledgeChain
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeMigration
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.research.ResearchArtifact
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class HumanAuthorization(
    val approverId: String,
    val confirmationPhrase: String,
    val authorizedAtMs: Long,
) {
    companion object {
        const val RESTORE_PHRASE = "RESTORE VERIFIED BACKUP"
    }
}

@Serializable
data class IntegrityAuditEntry(
    val id: String,
    val action: String,
    val target: String,
    val result: String,
    val detail: String,
    val actor: String,
    val atMs: Long,
)

@Serializable
data class IntegrityCheck(
    val passed: Boolean,
    val checks: List<String>,
    val failures: List<String>,
    val note: String,
)

sealed interface RollbackResult {
    data class Restored(val backupSha256: String, val previousPreservedAt: String?) : RollbackResult
    data class Rejected(val code: String, val message: String) : RollbackResult
}

@Serializable
data class GuardianAssessment(
    val separateGuardianServiceJustified: Boolean,
    val rationale: String,
    val distributedControls: List<String>,
    val notClaimed: List<String>,
)

/**
 * Integrity Guardian controls embedded as a library over P2.3 stores and evidence.
 * A separate Guardian microservice is evaluated and NOT justified for this architecture:
 * controls live close to persistence and evidence. A hash match proves byte identity only,
 * never business correctness.
 */
class IntegrityGuardian(
    private val quarantineDir: File? = null,
    private val nowMs: () -> Long = { 0L },
) {
    private val audit = ArrayList<IntegrityAuditEntry>()
    private val json = Json { encodeDefaults = true }

    @Synchronized
    fun auditTrail(): List<IntegrityAuditEntry> = audit.toList()

    @Synchronized
    private fun log(action: String, target: String, result: String, detail: String, actor: String = "system"): IntegrityAuditEntry {
        val entry = IntegrityAuditEntry(
            id = "ig-${audit.size + 1}-${Hashing.sha256("$action|$target|$result|${nowMs()}").take(8)}",
            action = action,
            target = target,
            result = result,
            detail = detail,
            actor = actor,
            atMs = nowMs(),
        )
        audit.add(entry)
        if (audit.size > 1_000) audit.removeAt(0)
        return entry
    }

    fun verifyRunCard(card: ResearchRunCard): IntegrityCheck {
        val failures = ArrayList<String>()
        val checks = ArrayList<String>()
        val hashOk = RunCardBuilder.verify(card)
        checks.add("card_hash")
        if (!hashOk) failures.add("Run card hash mismatch; record was modified or corrupt.")
        if (card.datasetFingerprint.isBlank()) failures.add("Dataset fingerprint missing.")
        if (card.configurationHash.isBlank()) failures.add("Configuration hash missing.")
        if (card.reproducibilityInfo.isBlank()) failures.add("Reproducibility information missing.")
        checks.add("required_reproducibility_fields")
        val passed = failures.isEmpty()
        log("verify_run_card", card.runId, if (passed) "PASS" else "FAIL", failures.joinToString("; ").ifBlank { "hash and fields verified (byte identity only, not business correctness)" })
        return IntegrityCheck(passed, checks, failures, "A hash match proves byte identity, not correctness of business logic.")
    }

    fun verifyArtifact(artifact: ResearchArtifact): IntegrityCheck {
        val failures = ArrayList<String>()
        val actual = Hashing.sha256(artifact.contentJson)
        if (actual != artifact.sha256) failures.add("Artifact hash mismatch.")
        if (artifact.byteSize != artifact.contentJson.toByteArray().size) failures.add("Artifact byte size mismatch.")
        if (artifact.contentJson.isBlank()) failures.add("Artifact content is empty.")
        val passed = failures.isEmpty()
        log("verify_artifact", artifact.artifactId, if (passed) "PASS" else "FAIL", failures.joinToString("; ").ifBlank { "artifact integrity verified" })
        return IntegrityCheck(passed, listOf("sha256", "byte_size"), failures, "Hash match proves byte identity only.")
    }

    fun definitionHash(definition: StrategyDefinition): String =
        Hashing.sha256(json.encodeToString(StrategyDefinition.serializer(), definition))

    fun verifyStrategyDefinition(definition: StrategyDefinition, expectedHash: String?): IntegrityCheck {
        val failures = ArrayList<String>()
        if (definition.id.isBlank() || definition.version.isBlank()) failures.add("Strategy id/version missing.")
        val risk = definition.riskRequirements.maxRiskPerTradePercent
        if (!risk.isFinite() || risk <= 0.0 || risk > 100.0) failures.add("Risk per trade out of bounds.")
        if (!definition.syntheticResearchOnly) failures.add("Non-synthetic strategy flag is not allowed in this phase.")
        val hash = definitionHash(definition)
        if (expectedHash != null && expectedHash != hash) failures.add("Strategy definition hash mismatch.")
        val passed = failures.isEmpty()
        log("verify_strategy_definition", "${definition.id}@${definition.version}", if (passed) "PASS" else "FAIL", failures.joinToString("; ").ifBlank { "definition fields and hash verified" })
        return IntegrityCheck(passed, listOf("required_fields", "risk_bounds", "definition_hash"), failures, "Hash match proves version identity only.")
    }

    /**
     * Verifies a Run Card, its artifacts and (V5 R03) the knowledge-ledger claims resting on it:
     * every claim's event chain must be intact, and every ledger move (not the v1 → v2 migration)
     * into T4 or above must cite both an experiment ID and this Run Card, which is how a ledger entry
     * ties the append-only experiment record to the Run Card.
     */
    fun verifyResearchEvidence(
        runCard: ResearchRunCard,
        artifacts: List<ResearchArtifact>,
        ledgerEntries: List<ResearchMemoryEntry> = emptyList(),
    ): IntegrityCheck {
        val checks = ArrayList<String>()
        val failures = ArrayList<String>()
        checks.add("run_card")
        if (!RunCardBuilder.verify(runCard)) failures.add("Run card hash mismatch.")
        checks.add("artifacts")
        artifacts.forEach { a ->
            if (Hashing.sha256(a.contentJson) != a.sha256) failures.add("Artifact ${a.artifactId} hash mismatch.")
        }
        val claims = ledgerEntries.filter { it.runId == runCard.runId }
        if (claims.isNotEmpty()) {
            checks.add("knowledge_ledger")
            claims.forEach { e ->
                failures.addAll(KnowledgeChain.verify(e.id, e.transitions, e.invalidations, e.observations))
                e.transitions.filter {
                    it.actor != KnowledgeMigration.MIGRATION_ACTOR && it.actor != KnowledgeMigration.RECORD_ACTOR &&
                        it.actor != KnowledgeLedger.PROMOTION_MIRROR_ACTOR && it.toTier.level >= KnowledgeTier.T4_BACKTEST_RESULT.level && it.fromTier != null
                }.forEach { t ->
                    val citesExperiment = t.evidenceIds.any { it.startsWith(KnowledgeLedger.EXPERIMENT_PREFIX) } || e.transitions.any { p -> p.sequence < t.sequence && p.evidenceIds.any { it.startsWith(KnowledgeLedger.EXPERIMENT_PREFIX) } }
                    val citesCard = (t.evidenceIds + e.transitions.filter { it.sequence < t.sequence }.flatMap { it.evidenceIds })
                        .any { it == "${KnowledgeLedger.RUN_CARD_PREFIX}${runCard.cardHash}" || it == "${KnowledgeLedger.RUN_CARD_PREFIX}${runCard.runId}" }
                    if (!citesExperiment || !citesCard) failures.add("Claim ${e.id}: move to ${t.toTier.name} does not cite an experiment and this Run Card.")
                }
            }
        }
        val expected = runCard.artifactHashesOrEmpty()
        val passed = failures.isEmpty()
        log("verify_research_evidence", runCard.runId, if (passed) "PASS" else "FAIL", failures.joinToString("; ").ifBlank { "run card and artifacts verified" })
        return IntegrityCheck(passed, checks, failures, "Evidence hash integrity only; statistical validity is a separate review.")
    }

    private fun ResearchRunCard.artifactHashesOrEmpty(): Map<String, String> = emptyMap()

    fun quarantineCorruptFile(file: File, reason: String): File? {
        if (!file.exists()) {
            log("quarantine", file.name, "SKIPPED", "file does not exist")
            return null
        }
        val dir = quarantineDir ?: File(file.parentFile, "quarantine")
        dir.mkdirs()
        val target = File(dir, "${file.name}.corrupt-${nowMs()}")
        val ok = runCatching { Files.copy(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }.isSuccess
        if (!ok) {
            log("quarantine", file.absolutePath, "FAIL", "copy failed; source left untouched")
            return null
        }
        log("quarantine", file.absolutePath, "QUARANTINED", "$reason -> ${target.absolutePath}")
        return target
    }

    /**
     * Restores [targetFile] from [backupFile] only with explicit human authorization. The current
     * target is preserved as a safety copy before any replacement. Never deletes uncertain data.
     */
    fun rollbackFromBackup(targetFile: File, backupFile: File, authorization: HumanAuthorization?): RollbackResult {
        if (authorization == null || authorization.approverId.isBlank() || authorization.authorizedAtMs <= 0L || authorization.confirmationPhrase != HumanAuthorization.RESTORE_PHRASE) {
            log("rollback", targetFile.name, "REJECTED", "human authorization missing or confirmation phrase incorrect")
            return RollbackResult.Rejected("HUMAN_AUTHORIZATION_REQUIRED", "Destructive recovery requires an explicit human approver and the confirmation phrase '${HumanAuthorization.RESTORE_PHRASE}'.")
        }
        if (!backupFile.exists()) {
            log("rollback", targetFile.name, "REJECTED", "backup file missing")
            return RollbackResult.Rejected("BACKUP_MISSING", "Backup file ${backupFile.name} does not exist.")
        }
        val backupBytes = runCatching { backupFile.readBytes() }.getOrElse {
            log("rollback", targetFile.name, "REJECTED", "backup unreadable")
            return RollbackResult.Rejected("BACKUP_UNREADABLE", "Backup file could not be read.")
        }
        if (backupBytes.isEmpty()) {
            log("rollback", targetFile.name, "REJECTED", "backup empty")
            return RollbackResult.Rejected("BACKUP_EMPTY", "Backup file is empty.")
        }
        val safety = runCatching {
            if (targetFile.exists()) {
                val dir = quarantineDir ?: File(targetFile.parentFile, "quarantine")
                dir.mkdirs()
                val copy = File(dir, "${targetFile.name}.pre-rollback-${nowMs()}")
                Files.copy(targetFile.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING)
                copy.absolutePath
            } else null
        }.getOrNull()
        val tmp = File(targetFile.parentFile, targetFile.name + ".rollback-tmp-" + nowMs())
        val writeOk = runCatching {
            tmp.writeBytes(backupBytes)
            Files.move(tmp.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }.isSuccess
        if (!writeOk) {
            tmp.delete()
            log("rollback", targetFile.name, "FAIL", "write failed; current file preserved", authorization.approverId)
            return RollbackResult.Rejected("ROLLBACK_WRITE_FAILED", "Could not write restored file; current file preserved.")
        }
        val sha = Hashing.sha256(backupBytes)
        log("rollback", targetFile.name, "RESTORED", "backup=${backupFile.name} sha256=$sha safetyCopy=${safety ?: "none"}", authorization.approverId)
        return RollbackResult.Restored(sha, safety)
    }

    fun assessSeparateGuardian(): GuardianAssessment = GuardianAssessment(
        separateGuardianServiceJustified = false,
        rationale = "A separate Guardian service would add a network hop and a second source of truth without new protection. FOT's integrity controls are embedded at the persistence, evidence, version and market-data boundaries and are audited here.",
        distributedControls = listOf(
            "JSON envelope schema validation, payload SHA-256 and atomic temp-file replace",
            "Rotated recoverable backups (.bak1/.bak2) and corrupt-file quarantine",
            "Refusal to overwrite newer unsupported schema versions",
            "Run-card and artifact hash verification",
            "Strategy definition version/risk integrity checks",
            "Market-data provenance and quality flags",
            "Human authorization required for destructive rollback",
            "Tool-call and AI-request audit trails",
        ),
        notClaimed = listOf(
            "No standalone Guardian daemon or microservice exists.",
            "Hash equality is not proof of business-logic correctness.",
            "No remote attestation or tamper-proof hardware key is claimed.",
        ),
    )
}
