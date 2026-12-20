package com.fot.core.p23.v4.protocol

import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.p23.common.Hashing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * V5 R04 Research Dossier (`fot-v5/07 §4`): the machine-readable and human-readable result of one
 * research-protocol run. JSON schema v1 is committed at `fot-v5/schemas/research_dossier_v1.schema.json`.
 */

@Serializable
enum class ProtocolStepStatus { DONE, STOPPED, SKIPPED_WITH_REASON, INCONCLUSIVE }

/** COMPLETE: all 15 steps recorded. INCOMPLETE: halted (budget, process death) and resumable. ABORTED: a stop condition fired. */
@Serializable
enum class ProtocolRunStatus { COMPLETE, INCOMPLETE, ABORTED }

/** One committed step. [recordHash] covers every other field, so a resumed run can prove it reproduced the step. */
@Serializable
data class ProtocolStepRecord(
    val step: Int,
    val name: String,
    val status: ProtocolStepStatus,
    val artefactIds: List<String>,
    val hashes: List<String>,
    val reason: String,
    val recordHash: String = "",
) {
    fun withHash(): ProtocolStepRecord = copy(recordHash = hashOf(this))

    companion object {
        fun hashOf(r: ProtocolStepRecord): String = Hashing.sha256(
            listOf(r.step, r.name, r.status.name, r.artefactIds.joinToString(","), r.hashes.joinToString(","), r.reason).joinToString("|"),
        )
    }
}

/** One verdict in the dossier. [policyVersion] names the policy that judged it. */
@Serializable
data class DossierVerdict(
    val step: Int,
    val name: String,
    val outcome: String,
    val value: Double?,
    val policyVersion: String,
    val sampleSize: Int?,
    val reason: String,
)

/** Regime row; under the minimum sample the metric is null and [note] says so. */
@Serializable
data class DossierRegimeRow(val regime: String, val trades: Int, val avgR: Double?, val note: String)

/** A related ledger claim found at step 13. */
@Serializable
data class DossierComparisonRow(val claimId: String, val tier: String?, val statement: String, val relation: String)

@Serializable
data class ResearchDossier(
    val schemaVersion: Int = SCHEMA_VERSION,
    val format: String = FORMAT,
    val runId: String,
    val specHash: String,
    val protocolVersion: String,
    val status: ProtocolRunStatus,
    val hypothesisId: String,
    val researchQuestion: String,
    val strategyVersion: String,
    val policyVersion: String,
    val seed: Long,
    val dataset: DatasetProvenance?,
    /** Highest tier this run's finding may reach (T4 for synthetic data or an unknown licence); null = uncapped. */
    val licenceCap: String?,
    val summary: String,
    val steps: List<ProtocolStepRecord>,
    val verdicts: List<DossierVerdict>,
    val stopReasons: List<String>,
    val downgradeReasons: List<String>,
    val regimeTable: List<DossierRegimeRow>,
    val attribution: Map<String, Int>,
    val comparison: List<DossierComparisonRow>,
    val experimentId: String?,
    val runCardHash: String?,
    val claimId: String?,
    /** Tier the finding holds after step 14, or null when no claim was recorded. Never T6. */
    val tierOutcome: String?,
    val draftVersionId: String?,
    val limitations: List<String>,
    val noPromotion: Boolean = true,
    val simulatedOnly: Boolean = true,
    val dossierHash: String = "",
) {
    fun withHash(): ResearchDossier = copy(dossierHash = "").let { it.copy(dossierHash = Hashing.sha256(JSON.encodeToString(serializer(), it))) }

    fun toJson(): String = PRETTY.encodeToString(serializer(), this)

    companion object {
        const val SCHEMA_VERSION = 1
        const val FORMAT = "fot-research-dossier"
        private val JSON = Json { encodeDefaults = true; prettyPrint = false; explicitNulls = true }
        private val PRETTY = Json { encodeDefaults = true; prettyPrint = true; explicitNulls = true }
        fun fromJson(text: String): ResearchDossier = Json { ignoreUnknownKeys = false }.decodeFromString(serializer(), text)
    }
}
