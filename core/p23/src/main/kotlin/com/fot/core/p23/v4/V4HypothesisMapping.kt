package com.fot.core.p23.v4

import com.fot.core.autonomous.research.Hypothesis

/**
 * V5 R01: maps a [V4Hypothesis] onto the canonical core:autonomous [Hypothesis].
 *
 * V4-only fields with no canonical slot are kept as `key=value` entries in
 * [Hypothesis.templateConfigurations] so nothing is dropped. Fields V4 does not record are left
 * empty or marked unassessed rather than invented.
 */
fun V4Hypothesis.toCanonicalHypothesis(): Hypothesis = Hypothesis(
    id = hypothesisId,
    templateId = V4_TEMPLATE_ID,
    researchQuestion = researchQuestion,
    proposedExplanation = hypothesisStatement,
    expectedMeasurableEffect = expectedBehavior,
    requiredDatasets = requiredData,
    strategyConfigurations = listOf(strategyVersion).filter { it.isNotBlank() },
    templateConfigurations = listOf(
        "marketCondition" to marketCondition,
        "targetInstrument" to targetInstrument,
        "targetTimeframe" to targetTimeframe,
        "observationWindow" to observationWindow,
        "entryLogic" to entryLogic,
        "exitLogic" to exitLogic,
        "invalidationLogic" to invalidationLogic,
        "transactionCostModel" to transactionCostModel,
        "regime" to regime,
        "evaluationMetrics" to evaluationMetrics.joinToString("|"),
        "factorFeatures" to factorFeatures.joinToString("|"),
        "priority" to priority.toString(),
        "duplicateOf" to (duplicateOf ?: ""),
    ).filter { it.second.isNotBlank() }.map { (k, v) -> "$k=$v" },
    baselineComparison = baselineStrategy,
    testingMethodology = experimentPlan,
    acceptanceCriteria = acceptanceCriteria,
    rejectionCriteria = rejectionCriteria,
    limitations = listOfNotNull(
        alternativeExplanation.takeIf { it.isNotBlank() }?.let { "Alternative explanation: $it" },
        counterHypothesis.takeIf { it.isNotBlank() }?.let { "Counter-hypothesis: $it" },
    ),
    reproducibleExperimentRef = "",
    plannedExperimentId = "",
    dataFeasibility = "UNASSESSED (mapped from V4 hypothesis)",
    missingDataRequirements = emptyList(),
    createdAtEpochMs = createdAtMs,
)

const val V4_TEMPLATE_ID = "v4-hypothesis"
