package com.fot.core.intelligence

import com.fot.core.model.RiskVerdict
import com.fot.core.model.SignalDecision

data class ValidationResult(val valid: Boolean, val errors: List<String>) {
    companion object {
        fun ok() = ValidationResult(valid = true, errors = emptyList())
        fun failed(errors: List<String>) = ValidationResult(valid = false, errors = errors)
    }
}

/**
 * Validates the structured AI output contract before any output is displayed on the chart.
 *
 * It enforces provenance, the three-scenario requirement, evidence traceability, bracket geometry,
 * calibrated-probability requirements, confidence separation and the risk veto authority.
 * Confidence is never accepted as win probability.
 */
object AiOutputValidator {
    private const val MIN_PROBABILITY_SAMPLE = 1

    fun validate(analysis: MarketAnalysis): ValidationResult {
        val errors = mutableListOf<String>()
        val prov = analysis.provenance
        val generatedAt = prov.generatedAtEpochMs
        val rangeStart = prov.candleStartIndex
        val rangeEnd = prov.candleEndIndex

        // 1. Provenance.
        if (analysis.analysisId.isBlank()) errors += "analysisId must not be blank"
        if (prov.analysisId != analysis.analysisId) errors += "provenance.analysisId must match analysisId"
        if (prov.engineId.isBlank()) errors += "provenance.engineId must not be blank"
        if (prov.engineVersion.isBlank()) errors += "provenance.engineVersion must not be blank"
        if (prov.providerLabel.isBlank()) errors += "provenance.providerLabel must not be blank"
        if (prov.generatedAtEpochMs <= 0L) errors += "provenance.generatedAtEpochMs must be a positive UTC timestamp"
        if (prov.feedId.isBlank()) errors += "provenance.feedId must not be blank"
        if (prov.feedSourceLabel.isBlank()) errors += "provenance.feedSourceLabel must not be blank"
        if (prov.instrumentSymbol.isBlank()) errors += "provenance.instrumentSymbol must not be blank"
        if (prov.timeframeLabel.isBlank()) errors += "provenance.timeframeLabel must not be blank"
        if (prov.candleStartIndex < 0) errors += "provenance.candleStartIndex must be >= 0"
        if (prov.candleEndIndex < prov.candleStartIndex) errors += "provenance.candleEndIndex must be >= candleStartIndex"
        if (prov.candleEndTimeMs < prov.candleStartTimeMs) errors += "provenance.candleEndTimeMs must be >= candleStartTimeMs"
        if (!prov.isAiModelOutput && prov.providerLabel.contains("GPT", ignoreCase = true) && !prov.providerLabel.contains("no AI", ignoreCase = true)) {
            errors += "provenance provider label conflicts with isAiModelOutput=false"
        }
        if (rangeStart < 0 || rangeEnd < rangeStart) {
            // Already reported above; avoid range checks with an invalid range.
        }

        fun inCandleRange(index: Int): Boolean = rangeEnd >= rangeStart && index in rangeStart..rangeEnd

        // 2. Regime, data quality and confidence scale.
        if (analysis.regime.isBlank()) errors += "regime must not be blank"
        if (analysis.regimeConfidenceLabel.isBlank()) errors += "regimeConfidenceLabel must not be blank"
        if (analysis.finalDecisionReason.isBlank()) errors += "finalDecisionReason must not be blank"
        if (analysis.actionableForLiveTrading) {
            errors += "actionableForLiveTrading must be false: Phase 2.1 output is never live-actionable"
        }
        checkScore("dataQualityScore", analysis.dataQualityScore, errors)
        checkScore("confidence.dataQuality", analysis.confidence.dataQuality, errors)
        checkOptionalScore("confidence.directionalConfidence", analysis.confidence.directionalConfidence, errors)
        checkOptionalScore("confidence.setupQuality", analysis.confidence.setupQuality, errors)
        checkOptionalScore("confidence.patternConfidence", analysis.confidence.patternConfidence, errors)
        checkOptionalScore("confidence.modelConfidence", analysis.confidence.modelConfidence, errors)
        checkProbability("confidence.estimatedWinProbability", analysis.confidence.estimatedWinProbability, errors)

        // 3. Evidence.
        val evidenceById = LinkedHashMap<String, EvidenceRef>()
        analysis.evidence.forEach { ev ->
            if (ev.id.isBlank()) errors += "evidence id must not be blank"
            if (!evidenceById.containsKey(ev.id)) evidenceById[ev.id] = ev
            else errors += "duplicate evidence id: ${ev.id}"
            if (ev.claim.isBlank()) errors += "evidence ${ev.id} claim must not be blank"
            ev.candleIndices.forEach { idx ->
                if (rangeEnd >= rangeStart && !inCandleRange(idx)) errors += "evidence ${ev.id} candle index $idx outside range $rangeStart..$rangeEnd"
            }
            ev.priceLevels.forEach { p ->
                if (!p.isFinite() || p <= 0.0) errors += "evidence ${ev.id} price level must be a finite positive price"
            }
        }

        // 4. Role runs.
        val roleById = analysis.roleRuns.groupBy { it.roleId }
        AiRoleId.entries.forEach { role ->
            val runs = roleById[role].orEmpty()
            if (runs.isEmpty()) errors += "missing role run for $role"
            if (runs.size > 1) errors += "duplicate role run for $role"
        }
        analysis.roleRuns.forEach { run ->
            if (run.providerLabel.isBlank()) errors += "role run $run.roleId providerLabel must not be blank"
            if (run.status != RoleRunStatus.RAN_RULES && run.outputSummary.isBlank()) {
                errors += "role run ${run.roleId} with status ${run.status} must explain its failure/skip reason"
            }
        }

        // 5. Hypotheses: all three scenarios exactly once.
        val scenariosByKind = analysis.hypotheses.groupBy { it.kind }
        ScenarioKind.entries.forEach { kind ->
            val list = scenariosByKind[kind].orEmpty()
            if (list.isEmpty()) errors += "missing scenario: $kind"
            if (list.size > 1) errors += "duplicate scenario: $kind"
        }
        analysis.hypotheses.forEach { sc ->
            val label = "scenario ${sc.kind}"
            if (sc.thesis.isBlank()) errors += "$label thesis must not be blank"
            if (sc.expiresAtEpochMs <= generatedAt) errors += "$label expiresAtEpochMs must be after generatedAtEpochMs"
            checkOptionalScore("$label directionalConfidence", sc.directionalConfidence, errors)
            checkOptionalScore("$label setupQuality", sc.setupQuality, errors)
            checkProbability("$label estimatedWinProbability", sc.estimatedWinProbability, errors)
            if (sc.invalidation.description.isBlank()) errors += "$label invalidation description must not be blank"
            if (sc.invalidation.candleIndexRule.isBlank()) errors += "$label invalidation candleIndexRule must not be blank"
            sc.invalidation.priceLevel?.let { level ->
                if (!level.isFinite() || level <= 0.0) errors += "$label invalidation priceLevel must be a finite positive price"
            }

            sc.supportingEvidenceIds.forEach { id ->
                val ev = evidenceById[id]
                if (ev == null) errors += "$label supporting evidence '$id' does not exist"
                else if (ev.kind != EvidenceKind.SUPPORT) errors += "$label supporting evidence '$id' has kind ${ev.kind}, expected SUPPORT"
            }
            sc.contradictingEvidenceIds.forEach { id ->
                val ev = evidenceById[id]
                if (ev == null) errors += "$label contradicting evidence '$id' does not exist"
                else if (ev.kind == EvidenceKind.SUPPORT) errors += "$label contradicting evidence '$id' has kind SUPPORT"
            }

            val entry = sc.entryZone
            if (entry != null) {
                if (!entry.lower.isFinite() || !entry.upper.isFinite() || entry.lower <= 0.0) errors += "$label entry zone must be finite and positive"
                if (entry.lower > entry.upper) errors += "$label entry zone lower must be <= upper"
            }
            when (sc.kind) {
                ScenarioKind.BULLISH -> {
                    if (entry != null) {
                        val stop = sc.stopLoss
                        if (stop == null) errors += "$label with an entry zone must define a stop loss"
                        else {
                            if (!stop.isFinite() || stop <= 0.0) errors += "$label stop loss must be finite and positive"
                            if (stop >= entry.lower) errors += "$label stop loss must be below the entry zone"
                        }
                        if (sc.takeProfitZones.isEmpty()) errors += "$label with an entry zone must define at least one take-profit zone"
                        sc.takeProfitZones.forEach { tp ->
                            if (!tp.lower.isFinite() || !tp.upper.isFinite() || tp.lower <= 0.0) errors += "$label take-profit zone must be finite and positive"
                            if (tp.lower > tp.upper) errors += "$label take-profit zone lower must be <= upper"
                            if (tp.lower <= entry.upper) errors += "$label take-profit zone must be above the entry zone"
                        }
                        val invalidation = sc.invalidation.priceLevel
                        if (invalidation != null && invalidation > entry.lower) errors += "$label invalidation level must not be above the entry zone"
                    } else {
                        if (sc.stopLoss != null) errors += "$label without an entry zone must not define a stop loss"
                        if (sc.takeProfitZones.isNotEmpty()) errors += "$label without an entry zone must not define take-profit zones"
                    }
                }
                ScenarioKind.BEARISH -> {
                    if (entry != null) {
                        val stop = sc.stopLoss
                        if (stop == null) errors += "$label with an entry zone must define a stop loss"
                        else {
                            if (!stop.isFinite() || stop <= 0.0) errors += "$label stop loss must be finite and positive"
                            if (stop <= entry.upper) errors += "$label stop loss must be above the entry zone"
                        }
                        if (sc.takeProfitZones.isEmpty()) errors += "$label with an entry zone must define at least one take-profit zone"
                        sc.takeProfitZones.forEach { tp ->
                            if (!tp.lower.isFinite() || !tp.upper.isFinite() || tp.lower <= 0.0) errors += "$label take-profit zone must be finite and positive"
                            if (tp.lower > tp.upper) errors += "$label take-profit zone lower must be <= upper"
                            if (tp.upper >= entry.lower) errors += "$label take-profit zone must be below the entry zone"
                        }
                        val invalidation = sc.invalidation.priceLevel
                        if (invalidation != null && invalidation < entry.upper) errors += "$label invalidation level must not be below the entry zone"
                    } else {
                        if (sc.stopLoss != null) errors += "$label without an entry zone must not define a stop loss"
                        if (sc.takeProfitZones.isNotEmpty()) errors += "$label without an entry zone must not define take-profit zones"
                    }
                }
                ScenarioKind.SIDEWAYS_NO_TRADE -> {
                    if (entry == null) {
                        if (sc.stopLoss != null) errors += "$label without an entry zone must not define a stop loss"
                        if (sc.takeProfitZones.isNotEmpty()) errors += "$label without an entry zone must not define take-profit zones"
                    }
                }
            }
        }

        // 6. Overlays: traceability, indices, geometry and layer/evidence references.
        val overlayIds = HashSet<String>()
        analysis.overlays.forEach { overlay ->
            val label = "overlay ${overlay.id}"
            if (overlay.id.isBlank()) errors += "overlay id must not be blank"
            if (!overlayIds.add(overlay.id)) errors += "duplicate overlay id: ${overlay.id}"
            if (overlay.analysisId != analysis.analysisId) errors += "$label analysisId does not match analysis"
            if (overlay.expirationEpochMs <= generatedAt) errors += "$label expirationEpochMs must be after generatedAtEpochMs"
            when (overlay) {
                is ScenarioRegion -> {
                    if (overlay.layer != AiLayer.SCENARIO_REGIONS) errors += "$label must use SCENARIO_REGIONS layer"
                    if (rangeEnd >= rangeStart) {
                        if (!inCandleRange(overlay.fromIndex) || !inCandleRange(overlay.toIndex)) errors += "$label indices outside candle range $rangeStart..$rangeEnd"
                        if (overlay.fromIndex > overlay.toIndex) errors += "$label fromIndex must be <= toIndex"
                    }
                    checkZone("$label priceZone", overlay.priceZone, errors)
                    if (overlay.label.isBlank()) errors += "$label label must not be blank"
                    if (overlay.confidenceLabel.isBlank()) errors += "$label confidenceLabel must not be blank"
                    if (overlay.evidenceIds.isEmpty()) errors += "$label must reference evidence"
                    overlay.evidenceIds.forEach { id -> if (!evidenceById.containsKey(id)) errors += "$label references missing evidence '$id'" }
                }
                is LevelMark -> {
                    if (!overlay.price.isFinite() || overlay.price <= 0.0) errors += "$label price must be finite and positive"
                    if (overlay.label.isBlank()) errors += "$label label must not be blank"
                    if (rangeEnd >= rangeStart) {
                        if (!inCandleRange(overlay.fromIndex) || !inCandleRange(overlay.toIndex)) errors += "$label indices outside candle range $rangeStart..$rangeEnd"
                        if (overlay.fromIndex > overlay.toIndex) errors += "$label fromIndex must be <= toIndex"
                    }
                    if (overlay.evidenceIds.isEmpty()) errors += "$label must reference evidence"
                    overlay.evidenceIds.forEach { id -> if (!evidenceById.containsKey(id)) errors += "$label references missing evidence '$id'" }
                }
                is EvidenceMarker -> {
                    if (overlay.layer != AiLayer.EVIDENCE_MARKERS) errors += "$label must use EVIDENCE_MARKERS layer"
                    if (rangeEnd >= rangeStart && !inCandleRange(overlay.candleIndex)) errors += "$label candleIndex ${overlay.candleIndex} outside range $rangeStart..$rangeEnd"
                    if (!overlay.price.isFinite() || overlay.price <= 0.0) errors += "$label price must be finite and positive"
                    if (overlay.label.isBlank()) errors += "$label label must not be blank"
                    val ev = evidenceById[overlay.evidenceId]
                    if (ev == null) errors += "$label references missing evidence '${overlay.evidenceId}'"
                    else if (ev.roleId != overlay.roleId) errors += "$label roleId ${overlay.roleId} does not match evidence role ${ev.roleId}"
                }
                is PatternMarker -> {
                    if (overlay.layer != AiLayer.PATTERNS) errors += "$label must use PATTERNS layer"
                    if (rangeEnd >= rangeStart) {
                        if (!inCandleRange(overlay.fromIndex) || !inCandleRange(overlay.toIndex)) errors += "$label indices outside candle range $rangeStart..$rangeEnd"
                        if (overlay.fromIndex > overlay.toIndex) errors += "$label fromIndex must be <= toIndex"
                    }
                    checkZone("$label priceZone", overlay.priceZone, errors)
                    if (overlay.label.isBlank()) errors += "$label label must not be blank"
                    if (overlay.evidenceIds.isEmpty()) errors += "$label must reference evidence"
                    overlay.evidenceIds.forEach { id -> if (!evidenceById.containsKey(id)) errors += "$label references missing evidence '$id'" }
                }
            }
        }

        // 7. Risk veto and final decision.
        val risk = analysis.riskDecision
        if (risk.policyVersion.isBlank()) errors += "riskDecision.policyVersion must not be blank"
        if (risk.reasons.isEmpty() || risk.reasons.any { it.isBlank() }) errors += "riskDecision.reasons must contain non-blank reasons"
        if (!risk.hasVetoAuthority) errors += "riskDecision must retain veto authority"
        val expectedVetoed = risk.verdict == RiskVerdict.BLOCKED || risk.verdict == RiskVerdict.UNKNOWN
        if (risk.vetoed != expectedVetoed) errors += "riskDecision.vetoed must equal (verdict == BLOCKED || UNKNOWN)"
        if (analysis.selectedScenarioKind != null && scenariosByKind[analysis.selectedScenarioKind].isNullOrEmpty()) {
            errors += "selectedScenarioKind has no matching scenario"
        }
        if (analysis.finalDecision == SignalDecision.ENTER) {
            if (risk.vetoed) errors += "finalDecision ENTER is forbidden while the risk decision vetoes"
            if (analysis.selectedScenarioKind == null || analysis.selectedScenarioKind == ScenarioKind.SIDEWAYS_NO_TRADE) {
                errors += "finalDecision ENTER is forbidden without a directional selected scenario"
            }
            if (risk.verdict == RiskVerdict.BLOCKED || risk.verdict == RiskVerdict.UNKNOWN) {
                errors += "finalDecision ENTER is forbidden with risk verdict ${risk.verdict}"
            }
            if (analysis.actionableForLiveTrading) errors += "finalDecision ENTER is forbidden for live-actionable output"
        }

        return if (errors.isEmpty()) ValidationResult.ok() else ValidationResult.failed(errors.distinct())
    }

    private fun checkScore(field: String, value: Double, errors: MutableList<String>) {
        if (!value.isFinite() || value < 0.0 || value > 100.0) errors += "$field must be within 0..100"
    }

    private fun checkOptionalScore(field: String, value: Double?, errors: MutableList<String>) {
        if (value != null) checkScore(field, value, errors)
    }

    private fun checkProbability(field: String, probability: CalibratedProbability?, errors: MutableList<String>) {
        if (probability == null) return
        val v = probability.value
        if (!v.isFinite() || v <= 0.0 || v >= 1.0) errors += "$field.value must be a probability between 0 and 1 exclusive"
        if (!probability.lowerBound.isFinite() || !probability.upperBound.isFinite()) {
            errors += "$field bounds must be finite"
        } else {
            if (probability.lowerBound < 0.0 || probability.upperBound > 1.0) errors += "$field bounds must stay within 0..1"
            if (probability.lowerBound > probability.upperBound) errors += "$field lowerBound must be <= upperBound"
            if (v.isFinite() && (v < probability.lowerBound || v > probability.upperBound)) errors += "$field value must lie inside its uncertainty interval"
        }
        if (probability.sampleSize < MIN_PROBABILITY_SAMPLE) errors += "$field requires calibration sample size >= $MIN_PROBABILITY_SAMPLE"
        if (probability.calibrationEvidenceRef.isBlank()) errors += "$field requires a calibration evidence reference"
    }

    private fun checkZone(field: String, zone: PriceZone, errors: MutableList<String>) {
        if (!zone.lower.isFinite() || !zone.upper.isFinite() || zone.lower <= 0.0) errors += "$field must be finite and positive"
        if (zone.lower > zone.upper) errors += "$field lower must be <= upper"
    }
}

/**
 * Validation for raw structured responses that a future approved AI provider must return
 * (field names mirror the provider-facing JSON contract). No network call is made here.
 */
object StructuredResponseSchemaValidator {
    val requiredTopLevelFields: List<String> = listOf(
        "analysis_id",
        "provider",
        "model_version",
        "timestamp",
        "feed_identity",
        "symbol",
        "timeframe",
        "candle_range",
        "scenarios",
        "overlays",
        "evidence",
        "invalidation",
        "expiry",
        "risk_veto",
    )

    fun validateFields(fields: Map<String, Any?>): ValidationResult {
        val errors = mutableListOf<String>()
        requiredTopLevelFields.forEach { key ->
            if (!fields.containsKey(key) || fields[key] == null) errors += "missing required field: $key"
        }
        listOf("analysis_id", "provider", "model_version", "symbol", "timeframe").forEach { key ->
            val value = fields[key]
            if (value != null && (value !is String || value.isBlank())) errors += "field '$key' must be a non-blank string"
        }
        val timestamp = fields["timestamp"]
        val expiry = fields["expiry"]
        if (timestamp != null && (timestamp !is Number || timestamp.toLong() <= 0L)) errors += "field 'timestamp' must be a positive epoch-ms number"
        if (expiry != null) {
            if (expiry !is Number) errors += "field 'expiry' must be an epoch-ms number"
            else if (timestamp is Number && expiry.toLong() <= timestamp.toLong()) errors += "field 'expiry' must be after 'timestamp'"
        }
        val feed = fields["feed_identity"]
        if (feed != null) {
            val ok = (feed is String && feed.isNotBlank()) || (feed is Map<*, *> && feed.isNotEmpty()) || (feed is List<*> && feed.isNotEmpty())
            if (!ok) errors += "field 'feed_identity' must be a non-blank string or non-empty object"
        }
        val range = fields["candle_range"]
        if (range != null) {
            if (range !is Map<*, *>) {
                errors += "field 'candle_range' must be an object with start and end"
            } else {
                val start = (range["start"] as? Number)?.toInt()
                val end = (range["end"] as? Number)?.toInt()
                if (start == null || end == null) errors += "field 'candle_range' must contain numeric start and end"
                else {
                    if (start < 0) errors += "field 'candle_range.start' must be >= 0"
                    if (end < start) errors += "field 'candle_range.end' must be >= start"
                }
            }
        }
        val scenarios = fields["scenarios"]
        if (scenarios != null) {
            if (scenarios !is Map<*, *>) {
                errors += "field 'scenarios' must be an object with bullish, bearish and sideways"
            } else {
                listOf("bullish", "bearish", "sideways").forEach { key ->
                    val entry = scenarios[key]
                    if (entry == null) errors += "field 'scenarios.$key' is required"
                    else if (entry !is Map<*, *> || entry.isEmpty()) errors += "field 'scenarios.$key' must be a non-empty object"
                }
            }
        }
        val overlays = fields["overlays"]
        if (overlays != null && overlays !is List<*>) errors += "field 'overlays' must be a list"
        val evidence = fields["evidence"]
        if (evidence != null && evidence !is List<*>) errors += "field 'evidence' must be a list"
        val invalidation = fields["invalidation"]
        if (invalidation != null) {
            val ok = (invalidation is Map<*, *> && invalidation.isNotEmpty()) ||
                (invalidation is List<*> && invalidation.isNotEmpty()) ||
                (invalidation is String && invalidation.isNotBlank())
            if (!ok) errors += "field 'invalidation' must be a non-empty object, list or string"
        }
        val riskVeto = fields["risk_veto"]
        if (riskVeto != null) {
            if (riskVeto !is Map<*, *>) {
                errors += "field 'risk_veto' must be an object with verdict and reasons"
            } else {
                val verdict = riskVeto["verdict"]
                val allowed = setOf("PASS", "WARNING", "BLOCKED", "UNKNOWN")
                if (verdict !is String || verdict !in allowed) errors += "field 'risk_veto.verdict' must be one of $allowed"
                val reasons = riskVeto["reasons"]
                if (reasons !is List<*>) errors += "field 'risk_veto.reasons' must be a list"
            }
        }
        return if (errors.isEmpty()) ValidationResult.ok() else ValidationResult.failed(errors.distinct())
    }

    /** Convenience guard used by tests and future provider adapters. */
    fun assertValid(fields: Map<String, Any?>): Map<String, Any?> {
        val result = validateFields(fields)
        if (!result.valid) throw IllegalArgumentException("Structured AI response failed validation: ${result.errors.joinToString("; ")}")
        return fields
    }
}
