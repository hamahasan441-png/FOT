package com.fot.core.p23.v4

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.p23.marketdata.DataQualityState
import java.util.Locale

/** Explicit calibration record. No probability may be presented without one. */
data class CalibrationRecord(
    val modelId: String,
    val version: String,
    val sampleSize: Int,
    val outOfSampleVerified: Boolean,
    val trainingValidationSeparated: Boolean,
    val calibrationError: Double?,
    val brierScore: Double?,
    val driftDetected: Boolean,
    val verifiedAtMs: Long,
    val metricsSource: String,
)

data class CalibrationDecision(
    val allowed: Boolean,
    val probability: Double?,
    val reason: String,
)

/**
 * Display contract for probability fields. Uncalibrated cycles always carry null probability
 * fields with an explanatory reason; no heuristic score is converted into a probability.
 */
data class CalibratedProbabilityDisplay(
    val estimatedProbability: Double?,
    val probability: Double?,
    val calibrated: Boolean,
    val reason: String,
)

/** Maps a calibration decision into explicit display fields that stay null when not calibrated. */
fun calibrationDisplay(decision: CalibrationDecision): CalibratedProbabilityDisplay =
    if (decision.allowed && decision.probability != null) {
        CalibratedProbabilityDisplay(
            estimatedProbability = decision.probability,
            probability = decision.probability,
            calibrated = true,
            reason = decision.reason,
        )
    } else {
        CalibratedProbabilityDisplay(
            estimatedProbability = null,
            probability = null,
            calibrated = false,
            reason = decision.reason,
        )
    }

/**
 * Calibration gate for probability claims. A calibrated model needs OOS verification, separated
 * train/validation data, sufficient sample and acceptable calibration error with no detected drift.
 */
object CalibrationGate {
    const val MIN_SAMPLE = 200
    const val MAX_CALIBRATION_ERROR = 0.05
    const val MAX_BRIER_SCORE = 0.25

    fun probability(record: CalibrationRecord?, candidateProbability: Double? = null): CalibrationDecision {
        if (record == null) return CalibrationDecision(allowed = false, probability = null, reason = "NO_CALIBRATION_RECORD: uncalibrated probability is suppressed.")
        val problems = ArrayList<String>()
        if (record.modelId.isBlank() || record.version.isBlank()) problems.add("model identity/version missing")
        if (record.sampleSize < MIN_SAMPLE) problems.add("sample size ${record.sampleSize} < $MIN_SAMPLE")
        if (!record.outOfSampleVerified) problems.add("out-of-sample calibration not verified")
        if (!record.trainingValidationSeparated) problems.add("training/validation data not separated")
        if (record.driftDetected) problems.add("calibration drift detected")
        val error = record.calibrationError
        if (error == null || !error.isFinite() || error < 0.0 || error > MAX_CALIBRATION_ERROR) problems.add("calibration error missing or > $MAX_CALIBRATION_ERROR")
        val brier = record.brierScore
        if (brier != null && (!brier.isFinite() || brier < 0.0 || brier > MAX_BRIER_SCORE)) problems.add("Brier score missing/invalid or > $MAX_BRIER_SCORE")
        if (record.verifiedAtMs <= 0L) problems.add("verification timestamp missing")
        if (record.metricsSource.isBlank()) problems.add("metrics source missing")
        if (problems.isNotEmpty()) return CalibrationDecision(false, null, "CALIBRATION_NOT_VERIFIED: ${problems.joinToString("; ")}.")
        if (candidateProbability == null) return CalibrationDecision(true, null, "Calibration verified, but no candidate probability was supplied.")
        if (!candidateProbability.isFinite() || candidateProbability < 0.0 || candidateProbability > 1.0) {
            return CalibrationDecision(false, null, "Candidate probability outside [0,1]; suppressed.")
        }
        return CalibrationDecision(true, candidateProbability, "Calibrated on verified out-of-sample data; still not a guarantee.")
    }
}

/** Builds the eight-stage structured reasoning record from actual cycle evidence. */
object ReasoningCore {
    fun buildRecord(
        question: String,
        hypothesisStatement: String?,
        evidence: List<EvidenceItem>,
        specialistReports: List<SpecialistReport>,
        experimentSummary: String?,
        criticReport: CriticReportV4?,
        riskState: RiskState,
        riskReasons: List<String>,
        decision: CycleDecision,
        decisionReason: String,
        conflict: ConflictResolutionReport?,
        memoryOutcome: String?,
        alternativeExplanation: String,
        nextQuestions: List<String>,
        startedAtMs: Long,
        finishedAtMs: Long,
        nowMs: () -> Long = { finishedAtMs },
    ): ReasoningRecord {
        val supporting = evidence.filter { it.evidenceType == EvidenceType.SUPPORTING }
        val contradicting = evidence.filter { it.evidenceType == EvidenceType.CONTRADICTING }
        val missing = evidence.filter { it.evidenceType in setOf(EvidenceType.MISSING, EvidenceType.STALE, EvidenceType.UNAVAILABLE) }
        val completed = specialistReports.filter { it.status == SpecialistStatus.COMPLETED }
        val stages = listOf(
            ReasoningStageRecord(
                stage = ReasoningStage.OBSERVATION,
                question = "What was observed on closed data?",
                answer = "${evidence.size} typed evidence item(s): ${supporting.size} supporting, ${contradicting.size} contradicting, ${missing.size} missing/stale/unavailable. " +
                    "Evidence: ${evidence.take(6).joinToString("; ") { "${it.sourceEngine}:${it.supportingValue.take(90)}" }.ifBlank { "none" }}",
                evidenceRefs = evidence.take(8).map { it.reference },
                uncertainty = missing.joinToString("; ") { "${it.sourceEngine}: ${it.supportingValue.take(70)}" }.ifBlank { "Uncertainty is separately listed per specialist and risk evaluation." },
                atMs = startedAtMs,
            ),
            ReasoningStageRecord(
                stage = ReasoningStage.INTERPRETATION,
                question = "What do deterministic engines and specialists make of the observation?",
                answer = "${completed.size} specialist report(s) completed (${completed.joinToString(", ") { it.specialistId }.ifBlank { "none" }}). " +
                    (conflict?.let { "Conflict check: ${it.resolution} (${it.conflictCause}); material=${it.materialConflict}." } ?: "Conflict check not available."),
                evidenceRefs = specialistReports.flatMap { it.evidenceRefs }.distinct().take(10),
                uncertainty = "Interpretations are rule-based and uncalibrated; no combined confidence score exists.",
                atMs = startedAtMs,
            ),
            ReasoningStageRecord(
                stage = ReasoningStage.HYPOTHESIS,
                question = "What measurable hypothesis is being tested?",
                answer = hypothesisStatement?.takeIf { it.isNotBlank() } ?: "No frozen hypothesis was available for this cycle.",
                evidenceRefs = listOf("research-question:${question.take(80)}"),
                uncertainty = "Hypothesis criteria are frozen before results are viewed; missing criteria are not invented.",
                atMs = nowMs(),
            ),
            ReasoningStageRecord(
                stage = ReasoningStage.COUNTER_HYPOTHESIS,
                question = "What alternative explanation could produce the same observation?",
                answer = alternativeExplanation.ifBlank { contradicting.joinToString("; ") { it.supportingValue }.ifBlank { "No alternative explanation was generated; this is a limitation." } },
                evidenceRefs = contradicting.map { it.reference }.take(6),
                uncertainty = "Counter-evidence and data limitations must stay visible.",
                atMs = nowMs(),
            ),
            ReasoningStageRecord(
                stage = ReasoningStage.EXPERIMENT,
                question = "What did the bounded experiment show?",
                answer = experimentSummary?.takeIf { it.isNotBlank() } ?: "No experiment result was produced; absence of evidence is not treated as support.",
                evidenceRefs = listOfNotNull(experimentSummary?.let { "experiment:summary" }),
                uncertainty = "Limited sample, synthetic data and model costs limit inference.",
                atMs = nowMs(),
            ),
            ReasoningStageRecord(
                stage = ReasoningStage.VALIDATION,
                question = "What did independent criticism and validation find?",
                answer = criticReport?.let { "Critic verdict=${it.verdict.name}: ${it.recommendation}. Missing evidence=${it.missingEvidence.joinToString("; ").ifBlank { "none listed" }}." } ?: "No critic report available; validation is incomplete.",
                evidenceRefs = criticReport?.evidenceRefs.orEmpty().take(6),
                uncertainty = criticReport?.robustnessConcerns?.joinToString("; ").orEmpty().ifBlank { "Critic concerns unavailable." },
                atMs = nowMs(),
            ),
            ReasoningStageRecord(
                stage = ReasoningStage.DECISION,
                question = "What decision follows under the deterministic risk veto?",
                answer = "${decision.name}: $decisionReason Risk state=${riskState.name}${if (riskReasons.isEmpty()) "" else " (${riskReasons.joinToString("; ").take(220)})"}.",
                evidenceRefs = listOf("risk:${riskState.name}"),
                uncertainty = "Risk Engine is final authority: BLOCKED > UNKNOWN > WARNING > PASS. Only exact PASS permits a simulated entry.",
                atMs = finishedAtMs,
            ),
            ReasoningStageRecord(
                stage = ReasoningStage.MEMORY,
                question = "What is stored for future research?",
                answer = memoryOutcome?.takeIf { it.isNotBlank() } ?: "No memory entry recorded in this cycle.",
                evidenceRefs = listOfNotNull(memoryOutcome?.let { "memory:$it" }),
                uncertainty = nextQuestions.joinToString("; ").ifBlank { "No next research question recorded." },
                atMs = finishedAtMs,
            ),
        )
        return ReasoningRecord(
            stages = stages,
            contradictionsConsidered = contradicting.map { "${it.sourceEngine}: ${it.supportingValue}" } + (conflict?.rationale?.let { listOf(it) } ?: emptyList()),
            alternativeExplanation = alternativeExplanation.ifBlank { "Alternative explanation not available; this is an explicit limitation." },
        )
    }
}

data class ConflictResolutionReport(
    val conflictingOpinions: List<SpecialistOpinion>,
    val underlyingEvidenceIds: List<String>,
    val dataQualityComparison: String,
    val timestampComparison: String,
    val sourceReliabilityComparison: String,
    val timeframeCompatibility: String,
    val conflictCause: String,
    val materialConflict: Boolean,
    val resolution: String,
    val rationale: String,
    val resolvedAtMs: Long,
) {
    val abstainRequired: Boolean get() = materialConflict && resolution == "ABSTAIN"
}

/**
 * Deterministic conflict handling. Opinions are never averaged. Material conflict between
 * comparable, equal-quality, equal-window opinions forces ABSTAIN. Different timeframes/windows
 * are not mislabeled as the same conflict; they stay separate perspectives.
 */
object ConflictResolver {
    private val qualityRank: Map<DataQualityState, Int> = mapOf(
        DataQualityState.VALID to 5,
        DataQualityState.SYNTHETIC to 2,
        DataQualityState.DELAYED to 3,
        DataQualityState.STALE to 1,
        DataQualityState.GAP_DETECTED to 1,
        DataQualityState.DUPLICATE to 1,
        DataQualityState.DISCONNECTED to 0,
        DataQualityState.CLOCK_SKEW to 0,
        DataQualityState.INVALID to 0,
        DataQualityState.NOT_CONFIGURED to 0,
    )

    fun resolve(
        opinions: List<SpecialistOpinion>,
        evidenceById: Map<String, EvidenceItem>,
        nowMs: Long,
    ): ConflictResolutionReport {
        val directional = opinions.filter { it.stance != 0 }
        val conflicts = ArrayList<SpecialistOpinion>()
        val evidenceInvolved = LinkedHashSet<String>()
        var material = false
        var abstain = false
        val reasons = ArrayList<String>()
        val qualityNotes = ArrayList<String>()
        val tsNotes = ArrayList<String>()
        val reliabilityNotes = ArrayList<String>()
        val timeframeNotes = ArrayList<String>()
        var causes = LinkedHashSet<String>()

        val groups = directional.groupBy { it.topic.uppercase() }
        for ((topic, group) in groups) {
            val pos = group.filter { it.stance > 0 }
            val neg = group.filter { it.stance < 0 }
            if (pos.isEmpty() || neg.isEmpty()) continue
            for (p in pos) for (n in neg) {
                val tfCompatible = isTimeframeCompatible(p.timeframe, n.timeframe)
                val windowCompatible = isWindowCompatible(p.window, n.window)
                val evP = p.evidenceIds.mapNotNull { evidenceById[it] }
                val evN = n.evidenceIds.mapNotNull { evidenceById[it] }
                val qP = evP.minOfOrNull { qualityRank[it.qualityState] ?: 0 } ?: 0
                val qN = evN.minOfOrNull { qualityRank[it.qualityState] ?: 0 } ?: 0
                val relP = p.sourceReliability + if (evP.isNotEmpty()) 0.5 else 0.0
                val relN = n.sourceReliability + if (evN.isNotEmpty()) 0.5 else 0.0
                val tsDiff = kotlin.math.abs(p.timestampMs - n.timestampMs)
                val tsComparable = tsDiff <= 21_600_000L
                conflicts.add(p)
                conflicts.add(n)
                evidenceInvolved.addAll(p.evidenceIds)
                evidenceInvolved.addAll(n.evidenceIds)
                qualityNotes.add("$topic: ${p.specialistId} qualityRank=$qP vs ${n.specialistId} qualityRank=$qN")
                tsNotes.add("$topic: ${p.specialistId}@${p.timestampMs} vs ${n.specialistId}@${n.timestampMs} (deltaMs=$tsDiff)")
                reliabilityNotes.add("$topic: ${p.specialistId} effectiveReliability=${"%.2f".format(Locale.ROOT, relP)} vs ${n.specialistId}=${"%.2f".format(Locale.ROOT, relN)}")
                timeframeNotes.add("$topic: ${p.timeframe}/${p.window.ifBlank { "unspecified" }} vs ${n.timeframe}/${n.window.ifBlank { "unspecified" }}")

                when {
                    !tfCompatible || !windowCompatible -> {
                        causes.add("DIFFERENT_TIMEFRAME_OR_WINDOW")
                        reasons.add("$topic: opinions are not directly comparable because timeframe/window differ; kept separate, not averaged.")
                    }
                    qP != qN -> {
                        causes.add("DATA_QUALITY_DIFFERENCE")
                        val stronger = if (qP > qN) p.specialistId else n.specialistId
                        reasons.add("$topic: resolved toward $stronger based on strictly higher data quality; low-quality opinion is not used as decision support.")
                    }
                    relP != relN -> {
                        causes.add("SOURCE_RELIABILITY_DIFFERENCE")
                        val stronger = if (relP > relN) p.specialistId else n.specialistId
                        reasons.add("$topic: resolved toward $stronger based on evidence-backed source reliability.")
                    }
                    !tsComparable -> {
                        causes.add("TIMESTAMP_DIFFERENCE")
                        val newer = if (p.timestampMs > n.timestampMs) p.specialistId else n.specialistId
                        reasons.add("$topic: resolved toward newer evidence from $newer; stale opposing opinion is not treated as current.")
                    }
                    else -> {
                        causes.add("REAL_MATERIAL_CONFLICT")
                        material = true
                        abstain = true
                        reasons.add("$topic: material unresolved conflict between ${p.specialistId} and ${n.specialistId} on comparable evidence; abstain instead of averaging or silently overruling.")
                    }
                }
            }
        }
        val uniqueConflicts = conflicts.distinctBy { "${it.specialistId}|${it.topic}|${it.stance}|${it.claim}" }
        val evidenceList = evidenceInvolved.toList()
        val evidenceQualityText = evidenceList.joinToString("; ") { id ->
            val e = evidenceById[id]
            if (e == null) "$id=UNKNOWN(not found in evidence store)" else "$id=${e.qualityState.name}/${e.sourceEngine}"
        }.ifBlank { "No conflicting evidence IDs." }
        val cause = when {
            reasons.isEmpty() -> "NO_CONFLICT"
            material -> "MATERIAL_CONFLICT"
            causes.size > 1 -> causes.joinToString("+")
            else -> causes.firstOrNull() ?: "RESOLVED_DIFFERENCE"
        }
        val resolution = when {
            reasons.isEmpty() -> "RESOLVED"
            abstain -> "ABSTAIN"
            else -> "RESOLVED"
        }
        return ConflictResolutionReport(
            conflictingOpinions = uniqueConflicts,
            underlyingEvidenceIds = evidenceList,
            dataQualityComparison = "Evidence quality: $evidenceQualityText | ${qualityNotes.joinToString(" | ").ifBlank { "No material conflict comparison." }}",
            timestampComparison = tsNotes.joinToString(" | ").ifBlank { "No timestamp conflict comparison." },
            sourceReliabilityComparison = reliabilityNotes.joinToString(" | ").ifBlank { "No reliability conflict comparison." },
            timeframeCompatibility = timeframeNotes.joinToString(" | ").ifBlank { "No timeframe conflict comparison." },
            conflictCause = cause,
            materialConflict = material,
            resolution = resolution,
            rationale = reasons.joinToString(" ").ifBlank { "No conflicting directional opinions on the same topic were found." },
            resolvedAtMs = nowMs,
        )
    }

    private fun isTimeframeCompatible(a: String, b: String): Boolean {
        if (a.equals(b, ignoreCase = true)) return true
        val wild = setOf("", "*", "MULTI", "MULTIPLE", "ANY")
        return a.uppercase() in wild || b.uppercase() in wild
    }

    private fun isWindowCompatible(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return a.isBlank() && b.isBlank() || a.equals(b, ignoreCase = true)
        if (a.equals(b, ignoreCase = true)) return true
        return a.contains(b, ignoreCase = true) || b.contains(a, ignoreCase = true)
    }
}
