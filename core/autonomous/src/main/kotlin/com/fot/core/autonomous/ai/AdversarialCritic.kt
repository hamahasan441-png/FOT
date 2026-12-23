package com.fot.core.autonomous.ai

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
data class CriticProposal(
    val proposalId: String,
    val subject: String,
    val candidateDescription: String = "",
    val hypothesisVerdict: String = "INCONCLUSIVE",
    val fullPeriodExpectancyR: Double? = null,
    val oosTestWindows: Int = 0,
    val oosTestTrades: Int = 0,
    val oosExpectancyR: Double? = null,
    val oosProfitFactor: Double? = null,
    val oosMaxDrawdownPct: Double? = null,
    val maxDrawdownConstraintPct: Double? = null,
    val overfitWarning: Boolean = true,
    val lookAheadGuard: Boolean = false,
    val costsModelled: Boolean = false,
    val alternativeExplanations: List<String> = emptyList(),
    val evidenceRefs: List<String> = emptyList(),
    val riskReviewState: String? = null,
)

@Serializable
data class CriticChallenge(
    val id: String,
    val question: String,
    val passed: Boolean,
    val severity: String,
    val evidence: String,
)

@Serializable
data class CriticReview(
    val reviewId: String,
    val proposalId: String,
    val verdict: String,
    val challenges: List<CriticChallenge>,
    val blockingFailures: List<String>,
    val conditions: List<String>,
    val summary: String,
    val confidence: Double,
    val independentDeterministicReview: Boolean = true,
    val usedExternalModel: Boolean = false,
)

/**
 * Adversarial Critic: independently challenges strategy and market-conclusion proposals.
 * It defaults to rejection when evidence is missing. It is a deterministic rule-based reviewer,
 * not an external AI model.
 */
object AdversarialCriticEngine {
    fun review(proposal: CriticProposal): CriticReview {
        val challenges = ArrayList<CriticChallenge>()
        fun challenge(id: String, question: String, passed: Boolean, severity: String, evidence: String) {
            challenges.add(CriticChallenge(id, question, passed, severity, evidence))
        }
        val sampleOk = proposal.oosTestWindows >= 1 && proposal.oosTestTrades >= 2
        challenge(
            "C1_SAMPLE_SIZE",
            "Is the independent out-of-sample sample large enough?",
            sampleOk,
            "BLOCKING",
            "oosTestWindows=${proposal.oosTestWindows} (min 1), oosTestTrades=${proposal.oosTestTrades} (min 2).",
        )
        val verdictOk = proposal.hypothesisVerdict.equals("ACCEPTED", ignoreCase = true) || proposal.hypothesisVerdict.equals("RESEARCH_SUPPORTED", ignoreCase = true)
        val oosExp = proposal.oosExpectancyR
        val oosPf = proposal.oosProfitFactor
        val ddViolation = proposal.maxDrawdownConstraintPct != null && proposal.oosMaxDrawdownPct != null && proposal.oosMaxDrawdownPct > proposal.maxDrawdownConstraintPct
        val oosOk = sampleOk && verdictOk && oosExp != null && oosExp > 0.0 && (oosPf == null || oosPf > 1.0) && !ddViolation
        challenge(
            "C2_OOS_SURVIVAL",
            "Did the edge survive unseen data under the hypothesis verdict and drawdown constraint?",
            oosOk,
            "BLOCKING",
            "hypothesisVerdict=${proposal.hypothesisVerdict}, oosExpectancyR=${fmt(oosExp)}, oosProfitFactor=${fmt(oosPf)}, oosMaxDrawdownPct=${fmt(proposal.oosMaxDrawdownPct)}, constraint=${fmt(proposal.maxDrawdownConstraintPct)}.",
        )
        val degradation = if (proposal.fullPeriodExpectancyR != null && oosExp != null) proposal.fullPeriodExpectancyR - oosExp else null
        val overfitOk = !proposal.overfitWarning && (degradation == null || degradation <= 0.10)
        challenge(
            "C3_OVERFIT_DEGRADATION",
            "Is the result free of overfitting warnings and severe OOS degradation?",
            overfitOk,
            "BLOCKING",
            "overfitWarning=${proposal.overfitWarning}, fullPeriodExpectancyR=${fmt(proposal.fullPeriodExpectancyR)}, oosExpectancyR=${fmt(oosExp)}, degradationR=${fmt(degradation)} (max 0.10).",
        )
        challenge(
            "C4_LOOK_AHEAD",
            "Were point-in-time data and look-ahead controls verified?",
            proposal.lookAheadGuard,
            "BLOCKING",
            "lookAheadGuard=${proposal.lookAheadGuard}.",
        )
        challenge(
            "C5_COST_REALISM",
            "Were realistic costs and execution assumptions modelled?",
            proposal.costsModelled,
            "BLOCKING",
            "costsModelled=${proposal.costsModelled}.",
        )
        challenge(
            "C6_ALTERNATIVE_EXPLANATIONS",
            "Were alternative explanations considered adversarially?",
            proposal.alternativeExplanations.isNotEmpty(),
            "BLOCKING",
            "alternativeExplanations=${proposal.alternativeExplanations.size}: ${proposal.alternativeExplanations.joinToString(" | ").take(240)}",
        )
        challenge(
            "C7_EVIDENCE_REFS",
            "Are at least two reproducible evidence references linked?",
            proposal.evidenceRefs.size >= 2,
            "BLOCKING",
            "evidenceRefs=${proposal.evidenceRefs.size}: ${proposal.evidenceRefs.joinToString().take(240)}",
        )
        challenge(
            "C8_RISK_REVIEW",
            "Did the deterministic risk review pass?",
            proposal.riskReviewState.equals("PASS", ignoreCase = true),
            "BLOCKING",
            "riskReviewState=${proposal.riskReviewState ?: "not supplied"} (PASS required).",
        )
        val blocking = challenges.filter { it.severity == "BLOCKING" && !it.passed }.map { it.id }
        val verdict = if (blocking.isEmpty()) "APPROVE" else "REJECT"
        val conditions = ArrayList<String>()
        conditions.add("Adversarial review is based only on supplied evidence; it cannot verify unmeasured market conditions.")
        if (degradation != null && degradation > 0.0 && degradation <= 0.10) conditions.add("OOS expectancy is lower than full-period expectancy by ${fmt(degradation)}R; monitor closely.")
        if (proposal.oosTestTrades in 2..4) conditions.add("OOS sample has only ${proposal.oosTestTrades} trades; more evidence is needed before any promotion.")
        conditions.add("Approval by this critic is necessary but never sufficient: explicit HUMAN_APPROVAL is still required and promotion is never autonomous.")
        val summary = "Adversarial critic $verdict: ${challenges.count { it.passed }}/${challenges.size} challenges passed" +
            if (blocking.isNotEmpty()) "; blocking failures: ${blocking.joinToString()}. " else ". " +
            "Independent deterministic reviewer; external AI provider NOT CONFIGURED."
        val passedCount = challenges.count { it.passed }
        val confidence = if (verdict == "REJECT" && blocking.size >= 2) 0.92 else if (blocking.isNotEmpty()) 0.85 else 0.72
        return CriticReview(
            reviewId = "critic_${proposal.proposalId}_${proposal.oosTestTrades}_${if (verdict == "APPROVE") "A" else "R"}",
            proposalId = proposal.proposalId,
            verdict = verdict,
            challenges = challenges,
            blockingFailures = blocking,
            conditions = conditions,
            summary = summary + " (${passedCount}/${challenges.size} passed)",
            confidence = confidence,
        )
    }

    private fun fmt(v: Double?): String = v?.let { if (it.isNaN() || it.isInfinite()) "n/a" else "%.4f".format(Locale.ROOT, it) } ?: "n/a"
}
