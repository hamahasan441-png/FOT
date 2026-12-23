package com.fot.core.p23.v4

import java.util.Locale
import kotlin.math.abs

/**
 * V4 hypothesis with explicit, testable fields. No trade decision uses a hypothesis before its
 * plan and acceptance/rejection criteria are validated.
 */
data class V4Hypothesis(
    val hypothesisId: String,
    val researchQuestion: String,
    val marketCondition: String,
    val targetInstrument: String,
    val targetTimeframe: String,
    val observationWindow: String,
    val hypothesisStatement: String,
    val expectedBehavior: String,
    val alternativeExplanation: String,
    val requiredData: List<String>,
    val entryLogic: String,
    val exitLogic: String,
    val invalidationLogic: String,
    val evaluationMetrics: List<String>,
    val baselineStrategy: String,
    val experimentPlan: String,
    val transactionCostModel: String,
    val acceptanceCriteria: List<String>,
    val rejectionCriteria: List<String>,
    val createdAtMs: Long,
    val strategyVersion: String,
    val regime: String = "UNKNOWN",
    val factorFeatures: List<String> = emptyList(),
    val counterHypothesis: String = "",
    val priority: Int = 0,
    val duplicateOf: String? = null,
) {
    val isDuplicate: Boolean get() = duplicateOf != null
}

data class HypothesisValidation(
    val valid: Boolean,
    val errors: List<String>,
    val warnings: List<String> = emptyList(),
)

data class V4HypothesisCandidate(
    val hypothesis: V4Hypothesis,
    val noveltyScore: Double,
    val priority: Int,
    val priorityReason: String,
    val duplicateOf: String? = null,
)

/**
 * Hypothesis quality gate, deduplication and context-based candidate generation. It reuses the
 * existing research engine (through the orchestrator experiment runner) and does not create a
 * second Hypothesis Engine.
 */
object V4HypothesisEngine {
    const val ENGINE_VERSION = "FOT-V4-hypothesis-engine/1"
    const val SIMILARITY_DUPLICATE_THRESHOLD = 0.82

    private val vagueFragments = listOf(
        "may go up because volume is strong",
        "feels bullish",
        "probably goes up",
        "market seems strong",
        "price might rise",
        "strong volume means",
        "obviously",
        "guaranteed",
        "can't lose",
    )
    private val measurableMarkers = Regex("\\b(when|if|after|above|below|crosses|greater|less|expectancy|drawdown|risk-adjusted|profit factor|mean r|net return|out-of-sample|oos|baseline|percent|pct|ratio|r multiple|threshold)\\b", RegexOption.IGNORE_CASE)
    private val forbiddenPromotions = listOf("auto promote", "auto-promote", "guaranteed profit", "risk free", "risk-free")

    fun validate(h: V4Hypothesis): HypothesisValidation {
        val errors = ArrayList<String>()
        val warnings = ArrayList<String>()
        fun req(name: String, value: String, minLen: Int = 1) {
            if (value.trim().length < minLen) errors.add("$name is missing or too short (min $minLen chars).")
        }
        req("hypothesisId", h.hypothesisId, 3)
        req("researchQuestion", h.researchQuestion, 12)
        req("marketCondition", h.marketCondition, 4)
        req("targetInstrument", h.targetInstrument, 2)
        req("targetTimeframe", h.targetTimeframe, 1)
        req("observationWindow", h.observationWindow, 3)
        req("hypothesisStatement", h.hypothesisStatement, 40)
        req("expectedBehavior", h.expectedBehavior, 12)
        req("alternativeExplanation", h.alternativeExplanation, 12)
        req("entryLogic", h.entryLogic, 8)
        req("exitLogic", h.exitLogic, 8)
        req("invalidationLogic", h.invalidationLogic, 8)
        req("baselineStrategy", h.baselineStrategy, 2)
        req("experimentPlan", h.experimentPlan, 12)
        req("transactionCostModel", h.transactionCostModel, 6)
        req("strategyVersion", h.strategyVersion, 1)
        if (h.requiredData.isEmpty() || h.requiredData.any { it.isBlank() }) errors.add("requiredData must list concrete data inputs.")
        if (h.evaluationMetrics.isEmpty() || h.evaluationMetrics.any { it.isBlank() }) errors.add("evaluationMetrics must be explicit and non-empty.")
        if (h.acceptanceCriteria.isEmpty() || h.acceptanceCriteria.any { it.isBlank() }) errors.add("acceptanceCriteria must be explicit and non-empty.")
        if (h.rejectionCriteria.isEmpty() || h.rejectionCriteria.any { it.isBlank() }) errors.add("rejectionCriteria must be explicit and non-empty.")
        if (h.createdAtMs <= 0L) errors.add("createdAtMs must be positive.")
        val combined = listOf(
            h.hypothesisStatement, h.expectedBehavior, h.alternativeExplanation, h.experimentPlan,
            h.acceptanceCriteria.joinToString(" "), h.rejectionCriteria.joinToString(" "),
        ).joinToString(" ").lowercase()
        vagueFragments.forEach { fragment -> if (combined.contains(fragment)) errors.add("Vague/unmeasurable language detected: '$fragment'.") }
        forbiddenPromotions.forEach { fragment -> if (combined.contains(fragment)) errors.add("Forbidden promotion/profit promise language detected: '$fragment'.") }
        if (!measurableMarkers.containsMatchIn(combined)) errors.add("Hypothesis lacks measurable/conditional formulation (thresholds, metrics or comparison to baseline).")
        if (combined.contains("probability of") && !combined.contains("not probability")) warnings.add("Probability wording detected; scores are uncalibrated and never probability of profit.")
        if (h.regime.equals("UNKNOWN", ignoreCase = true)) warnings.add("Market regime is UNKNOWN; hypothesis is not regime-conditioned.")
        if (h.counterHypothesis.isBlank()) warnings.add("No explicit counterHypothesis supplied; alternativeExplanation is still required.")
        if (h.factorFeatures.isEmpty()) warnings.add("No factor features listed; experiment will use structural context only.")
        return HypothesisValidation(valid = errors.isEmpty(), errors = errors.distinct(), warnings = warnings)
    }

    fun similarity(a: V4Hypothesis, b: V4Hypothesis): Double {
        val tokensA = tokens(textOf(a))
        val tokensB = tokens(textOf(b))
        if (tokensA.isEmpty() || tokensB.isEmpty()) return 0.0
        val inter = tokensA.intersect(tokensB).size.toDouble()
        val union = tokensA.union(tokensB).size.toDouble().coerceAtLeast(1.0)
        val jaccard = inter / union
        val structuralBonus = when {
            a.targetInstrument.equals(b.targetInstrument, ignoreCase = true) &&
                a.targetTimeframe.equals(b.targetTimeframe, ignoreCase = true) &&
                a.regime.equals(b.regime, ignoreCase = true) -> 0.08
            else -> 0.0
        }
        return (jaccard + structuralBonus).coerceIn(0.0, 1.0)
    }

    fun findDuplicate(h: V4Hypothesis, existing: List<V4Hypothesis>, threshold: Double = SIMILARITY_DUPLICATE_THRESHOLD): Pair<V4Hypothesis, Double>? {
        var best: Pair<V4Hypothesis, Double>? = null
        for (other in existing) {
            if (other.hypothesisId == h.hypothesisId) continue
            val sim = similarity(h, other)
            if (sim >= threshold && (best == null || sim > best.second)) best = other to sim
        }
        return best
    }

    fun deduplicate(candidates: List<V4Hypothesis>, existing: List<V4Hypothesis>, threshold: Double = SIMILARITY_DUPLICATE_THRESHOLD): List<V4HypothesisCandidate> {
        val seen = existing.toMutableList()
        return candidates.map { h ->
            val dup = findDuplicate(h, seen, threshold)
            val linked = if (dup != null) h.copy(duplicateOf = dup.first.hypothesisId) else h
            if (dup == null) seen.add(h)
            val novelty = (1.0 - (dup?.second ?: 0.0)).coerceIn(0.0, 1.0)
            val validation = validate(linked)
            val priority = when {
                dup != null -> 0
                !validation.valid -> 1
                else -> 3 + (if (linked.regime != "UNKNOWN") 1 else 0) + (if (linked.requiredData.isNotEmpty() && linked.transactionCostModel.isNotBlank()) 1 else 0)
            }
            V4HypothesisCandidate(
                hypothesis = linked,
                noveltyScore = novelty,
                priority = priority,
                priorityReason = when {
                    dup != null -> "Near-duplicate of ${dup.first.hypothesisId} (similarity=${"%.2f".format(Locale.ROOT, dup.second)}); linked, not re-queued."
                    !validation.valid -> "Validation failed: ${validation.errors.firstOrNull()}"
                    else -> "Valid, novel enough, explicit costs/metrics and regime context."
                },
                duplicateOf = dup?.first?.hypothesisId,
            )
        }.sortedWith(compareByDescending<V4HypothesisCandidate> { it.priority }.thenByDescending { it.noveltyScore }.thenBy { it.hypothesis.hypothesisId })
    }

    /**
     * Builds a few measurable candidates from actual context values. Values that are unavailable
     * remain explicitly UNKNOWN and never get a fabricated numeric threshold.
     */
    fun generateCandidates(
        symbol: String,
        timeframe: String,
        regime: String,
        profileAName: String,
        profileBName: String,
        profileAPoc: String,
        profileBPoc: String,
        confluenceStatus: String,
        structureBias: String,
        volatility: String,
        session: String,
        qualityLabel: String,
        datasetFingerprint: String,
        createdAtMs: Long,
        baselineStrategyId: String,
        baselineStrategyVersion: String,
        existing: List<V4Hypothesis> = emptyList(),
        observationWindow: String = "Last 240 closed bars point-in-time",
    ): List<V4HypothesisCandidate> {
        val costModel = "Explicit shared execution costs: spread ticks, commission per unit/trade, slippage pct, swap per bar; values recorded in experiment config."
        val metrics = listOf("netReturnPct", "expectancyR", "profitFactor", "maxDrawdownPct", "tradeCount", "oosExpectancyR", "costContribution")
        val data = listOf("closed OHLCV bars", "Profile A developing profile", "Profile B adaptive reference profile", "market structure events", "datasetFingerprint=$datasetFingerprint")
        val regimeText = regime.takeIf { it.isNotBlank() } ?: "UNKNOWN"
        val invalidation = "Invalidate closed-bar structure or profile POC alignment; if the condition is absent on closed bars, or if regime excludes the setup, take no simulated entry."
        val template = listOf(
            Triple(
                "Profile A/B POC alignment with structure confirmation",
                "When $symbol $timeframe closed-bar Profile A POC ($profileAPoc) and Profile B POC ($profileBPoc) confluence status is $confluenceStatus while structure bias is $structureBias during regime $regimeText in session $session, the setup should exceed baseline $baselineStrategyId@$baselineStrategyVersion on risk-adjusted expectancy (mean R) after explicit costs.",
                "Profile alignment and structure bias could mark temporary order-flow imbalance rather than a persistent edge.",
            ),
            Triple(
                "Volatility-conditioned alignment",
                "If $symbol $timeframe is in regime $regimeText with volatility $volatility and Profile A($profileAName)/Profile B($profileBName) POC alignment ($confluenceStatus), then expectancyR should be greater than baseline $baselineStrategyId@$baselineStrategyVersion with max drawdown no worse than the pre-registered threshold after costs.",
                "Volatility clustering and sampling noise may explain outcomes; higher volatility can widen stops and increase slippage.",
            ),
            Triple(
                "Regime transition robustness",
                "When $symbol $timeframe transitions out of regime $regimeText (volatility=$volatility, confluence=$confluenceStatus, structure=$structureBias), the baseline setup should keep positive out-of-sample expectancyR above zero across rolling validation windows with explicit transaction costs.",
                "Regime labels are heuristic and may repaint only in assessment, not in the causal closed-bar input; apparent transition edge may be a window artifact.",
            ),
        )
        val candidates = template.mapIndexed { i, (title, statement, alternative) ->
            val id = "v4-hyp-${com.fot.core.p23.common.Hashing.sha256("$symbol|$timeframe|$regime|$title|$datasetFingerprint|$createdAtMs").take(10)}-$i"
            V4Hypothesis(
                hypothesisId = id,
                researchQuestion = "Does '$title' on $symbol $timeframe improve risk-adjusted expectancy over the frozen baseline under explicit costs?",
                marketCondition = "$regimeText; volatility=$volatility; session=$session; quality=$qualityLabel",
                targetInstrument = symbol,
                targetTimeframe = timeframe,
                observationWindow = observationWindow,
                hypothesisStatement = statement,
                expectedBehavior = "Positive mean expectancyR versus baseline and no worse than pre-registered max drawdown; missing/insufficient sample is INCONCLUSIVE.",
                alternativeExplanation = alternative,
                requiredData = data,
                entryLogic = "Use existing base strategy entry conditions; add the stated closed-bar profile/structure/regime condition only if a human-approved variant is later created. No new strategy is auto-created.",
                exitLogic = "Use existing baseline exits and deterministic stop/target bracket; no discretionary overrides.",
                invalidationLogic = invalidation,
                evaluationMetrics = metrics,
                baselineStrategy = "$baselineStrategyId@$baselineStrategyVersion",
                experimentPlan = "Run the existing Hypothesis Engine on the same dataset window with baseline vs candidate metrics, fixed costs, 200-trial Monte Carlo resampling and walk-forward OOS where the existing orchestrator supports it; never change thresholds after viewing results.",
                transactionCostModel = costModel,
                acceptanceCriteria = listOf(
                    "Sample size >= 10 trades in the research run and >= 10 OOS test trades where WFO applies.",
                    "Positive expectancyR and positive net return after explicit costs, with maxDrawdownPct within the risk policy limit.",
                    "No critical data-quality defects; synthetic data can only be INCONCLUSIVE, never VERIFIED.",
                ),
                rejectionCriteria = listOf(
                    "Non-positive expectancyR or netReturnPct after costs with sufficient sample.",
                    "Max drawdown worse than the pre-registered risk limit.",
                    "Fewer than 10 trades, stale/invalid data, or unresolved critic blocking failure -> REJECTED/INCONCLUSIVE as applicable.",
                ),
                createdAtMs = createdAtMs,
                strategyVersion = "$baselineStrategyId@$baselineStrategyVersion",
                regime = regimeText,
                factorFeatures = listOf("profileA=$profileAName", "profileB=$profileBName", "confluence=$confluenceStatus", "structure=$structureBias", "volatility=$volatility"),
                counterHypothesis = "Alternative explanation: $alternative Also test whether a regime filter or transaction-cost sensitivity removes the effect.",
                priority = 0,
            )
        }
        return deduplicate(candidates, existing)
    }

    private fun textOf(h: V4Hypothesis): String = listOf(
        h.hypothesisStatement, h.marketCondition, h.regime, h.targetInstrument, h.targetTimeframe,
        h.entryLogic, h.exitLogic, h.invalidationLogic, h.evaluationMetrics.joinToString(" "),
        h.acceptanceCriteria.joinToString(" "), h.factorFeatures.joinToString(" "),
    ).joinToString(" ").lowercase()

    private fun tokens(s: String): Set<String> = s.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 && it !in stopWords }.toSet()

    private val stopWords = setOf(
        "the", "and", "for", "with", "that", "this", "from", "into", "when", "while", "should", "than", "then", "only",
        "after", "before", "baseline", "above", "below", "over", "under", "explicit", "costs", "closed", "bars", "bar",
    )
}
