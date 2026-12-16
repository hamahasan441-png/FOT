package com.fot.core.intelligence

import com.fot.core.charts.SyntheticCandles
import com.fot.core.model.Candle
import com.fot.core.model.RiskVerdict
import com.fot.core.model.SignalDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiOutputValidatorTest {
    private val engine = DeterministicIntelligenceEngine()
    private val generatedAt = SyntheticCandles.DEFAULT_END_TIME_MS + 3_600_000L

    private fun request(candles: List<Candle>): IntelligenceRequest = IntelligenceRequest(
        instrumentSymbol = "EURUSD",
        timeframeLabel = "1H",
        candles = candles,
        timeframeMinutes = 60,
        feedId = "synthetic-demo-feed",
        feedSourceLabel = "Synthetic demo feed (deterministic fixture)",
        isSyntheticInput = true,
        generatedAtEpochMs = generatedAt,
    )

    private fun trendCandles(n: Int, start: Double, step: Double, wiggle: Double = 0.08): List<Candle> {
        val startTime = SyntheticCandles.DEFAULT_END_TIME_MS - n * 3_600_000L
        var prev = start
        return (0 until n).map { i ->
            val open = prev
            val wave = if (i % 5 == 0) -wiggle else wiggle
            val close = (open + step + wave).coerceAtLeast(0.5)
            val high = maxOf(open, close) + 0.15 + wiggle
            val low = minOf(open, close) - 0.15 - wiggle
            prev = close
            Candle(startTime + i * 3_600_000L, open, high, low, close, 1_000.0 + i * 7.0)
        }
    }

    private fun validUptrendAnalysis(): MarketAnalysis {
        val analysis = engine.analyze(request(trendCandles(120, 100.0, 0.35)))
        val validation = AiOutputValidator.validate(analysis)
        assertTrue(validation.errors.toString(), validation.valid)
        assertEquals(ScenarioKind.BULLISH, analysis.selectedScenarioKind)
        assertNotNull(analysis.scenario(ScenarioKind.BULLISH)!!.entryZone)
        return analysis
    }

    private fun validDowntrendAnalysis(): MarketAnalysis {
        val analysis = engine.analyze(request(trendCandles(120, 200.0, -0.35)))
        val validation = AiOutputValidator.validate(analysis)
        assertTrue(validation.errors.toString(), validation.valid)
        assertEquals(ScenarioKind.BEARISH, analysis.selectedScenarioKind)
        assertNotNull(analysis.scenario(ScenarioKind.BEARISH)!!.entryZone)
        return analysis
    }

    private fun errorsOf(analysis: MarketAnalysis): List<String> = AiOutputValidator.validate(analysis).errors

    @Test
    fun engineOutputPassesValidation() {
        val result = AiOutputValidator.validate(validUptrendAnalysis())
        assertTrue(result.errors.toString(), result.valid)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun missingScenarioIsRejected() {
        val analysis = validUptrendAnalysis()
        val mutated = analysis.copy(hypotheses = analysis.hypotheses.filter { it.kind != ScenarioKind.BEARISH })
        val errors = errorsOf(mutated)
        assertFalse(errors.isEmpty())
        assertTrue(errors.any { it.contains("missing scenario: BEARISH") })
    }

    @Test
    fun duplicateAndMissingRoleRunsAreRejected() {
        val analysis = validUptrendAnalysis()
        val missing = analysis.copy(roleRuns = analysis.roleRuns.filter { it.roleId != AiRoleId.FINAL_DECISION_ENGINE })
        assertTrue(errorsOf(missing).any { it.contains("missing role run for FINAL_DECISION_ENGINE") })

        val duplicate = analysis.copy(roleRuns = analysis.roleRuns + analysis.roleRuns.first())
        assertTrue(errorsOf(duplicate).any { it.contains("duplicate role run") })
    }

    @Test
    fun untraceableOverlayAndWrongAnalysisIdAreRejected() {
        val analysis = validUptrendAnalysis()
        val last = analysis.provenance.candleEndIndex
        val untraceable = LevelMark(
            id = "TEST-UNTRACEABLE",
            analysisId = analysis.analysisId,
            levelKind = LevelKind.ENTRY,
            layer = AiLayer.ENTRY_ZONES,
            price = 100.0,
            fromIndex = 0,
            toIndex = last,
            label = "bad evidence link",
            scenarioKind = ScenarioKind.BULLISH,
            evidenceIds = listOf("NO-SUCH-EVIDENCE"),
            expirationEpochMs = generatedAt + 1_000L,
        )
        val errors = errorsOf(analysis.copy(overlays = analysis.overlays + untraceable))
        assertTrue(errors.any { it.contains("references missing evidence 'NO-SUCH-EVIDENCE'") })

        val wrongAnalysis = untraceable.copy(id = "TEST-WRONG-ANALYSIS", analysisId = "OTHER-ANALYSIS", evidenceIds = listOf("EV-DATA"))
        val errors2 = errorsOf(analysis.copy(overlays = analysis.overlays + wrongAnalysis))
        assertTrue(errors2.any { it.contains("analysisId does not match analysis") })
    }

    @Test
    fun overlayIndexOutsideCandleRangeAndExpiredOverlayAreRejected() {
        val analysis = validUptrendAnalysis()
        val last = analysis.provenance.candleEndIndex
        val outOfRange = LevelMark(
            id = "TEST-OUT-OF-RANGE",
            analysisId = analysis.analysisId,
            levelKind = LevelKind.SUPPORT,
            layer = AiLayer.KEY_LEVELS,
            price = 100.0,
            fromIndex = 0,
            toIndex = last + 10,
            label = "out of range",
            scenarioKind = null,
            evidenceIds = listOf("EV-DATA"),
            expirationEpochMs = generatedAt + 1_000L,
        )
        assertTrue(errorsOf(analysis.copy(overlays = analysis.overlays + outOfRange)).any { it.contains("outside candle range") })

        val expired = outOfRange.copy(id = "TEST-EXPIRED", toIndex = last, expirationEpochMs = generatedAt)
        assertTrue(errorsOf(analysis.copy(overlays = analysis.overlays + expired)).any { it.contains("expirationEpochMs must be after") })
    }

    @Test
    fun duplicateOverlayIdIsRejected() {
        val analysis = validUptrendAnalysis()
        val last = analysis.provenance.candleEndIndex
        val duplicateId = analysis.overlays.first().id
        val overlay = LevelMark(
            id = duplicateId,
            analysisId = analysis.analysisId,
            levelKind = LevelKind.SUPPORT,
            layer = AiLayer.KEY_LEVELS,
            price = 100.0,
            fromIndex = 0,
            toIndex = last,
            label = "duplicate id",
            scenarioKind = null,
            evidenceIds = listOf("EV-DATA"),
            expirationEpochMs = generatedAt + 1_000L,
        )
        val errors = errorsOf(analysis.copy(overlays = analysis.overlays + overlay))
        assertTrue(errors.any { it.contains("duplicate overlay id") })
    }

    @Test
    fun evidenceMarkerWithMismatchedRoleOrMissingEvidenceIsRejected() {
        val analysis = validUptrendAnalysis()
        val last = analysis.provenance.candleEndIndex
        val marker = EvidenceMarker(
            id = "TEST-MARKER",
            analysisId = analysis.analysisId,
            layer = AiLayer.EVIDENCE_MARKERS,
            candleIndex = last,
            price = 100.0,
            roleId = AiRoleId.MACRO_CONTEXT_ANALYST, // evidence EV-DATA belongs to QUANT_STATISTICIAN
            label = "wrong role",
            kind = EvidenceKind.SUPPORT,
            evidenceId = "EV-DATA",
            expirationEpochMs = generatedAt + 1_000L,
        )
        val errors = errorsOf(analysis.copy(overlays = analysis.overlays + marker))
        assertTrue(errors.any { it.contains("does not match evidence role") })

        val missing = marker.copy(id = "TEST-MARKER-MISSING", roleId = AiRoleId.QUANT_STATISTICIAN, evidenceId = "EV-NOPE")
        val errors2 = errorsOf(analysis.copy(overlays = analysis.overlays + missing))
        assertTrue(errors2.any { it.contains("references missing evidence 'EV-NOPE'") })
    }

    @Test
    fun scenarioEvidenceKindsAndExistenceAreValidated() {
        val analysis = validUptrendAnalysis()
        val bull = analysis.scenario(ScenarioKind.BULLISH)!!
        val badSupporting = analysis.copy(
            hypotheses = analysis.hypotheses.map {
                if (it.kind == ScenarioKind.BULLISH) bull.copy(supportingEvidenceIds = listOf("EV-MISSING-MACRO")) else it
            },
        )
        assertTrue(errorsOf(badSupporting).any { it.contains("expected SUPPORT") })

        val unknown = analysis.copy(
            hypotheses = analysis.hypotheses.map {
                if (it.kind == ScenarioKind.BULLISH) bull.copy(supportingEvidenceIds = listOf("EV-UNKNOWN")) else it
            },
        )
        assertTrue(errorsOf(unknown).any { it.contains("does not exist") })

        val badContradicting = analysis.copy(
            hypotheses = analysis.hypotheses.map {
                if (it.kind == ScenarioKind.BULLISH) bull.copy(contradictingEvidenceIds = listOf("EV-DATA")) else it
            },
        )
        assertTrue(errorsOf(badContradicting).any { it.contains("has kind SUPPORT") })
    }

    @Test
    fun invalidLongAndShortBracketGeometryIsRejected() {
        val longAnalysis = validUptrendAnalysis()
        val bull = longAnalysis.scenario(ScenarioKind.BULLISH)!!
        val entry = bull.entryZone!!
        val badStop = longAnalysis.copy(
            hypotheses = longAnalysis.hypotheses.map {
                if (it.kind == ScenarioKind.BULLISH) bull.copy(stopLoss = entry.upper + 1.0) else it
            },
        )
        assertTrue(errorsOf(badStop).any { it.contains("stop loss must be below the entry zone") })

        val badTarget = longAnalysis.copy(
            hypotheses = longAnalysis.hypotheses.map {
                if (it.kind == ScenarioKind.BULLISH) bull.copy(takeProfitZones = listOf(PriceZone(entry.lower - 2.0, entry.lower - 1.0))) else it
            },
        )
        assertTrue(errorsOf(badTarget).any { it.contains("take-profit zone must be above the entry zone") })

        val shortAnalysis = validDowntrendAnalysis()
        val bear = shortAnalysis.scenario(ScenarioKind.BEARISH)!!
        val shortEntry = bear.entryZone!!
        val badShortStop = shortAnalysis.copy(
            hypotheses = shortAnalysis.hypotheses.map {
                if (it.kind == ScenarioKind.BEARISH) bear.copy(stopLoss = shortEntry.lower - 1.0) else it
            },
        )
        assertTrue(errorsOf(badShortStop).any { it.contains("stop loss must be above the entry zone") })

        val badShortTarget = shortAnalysis.copy(
            hypotheses = shortAnalysis.hypotheses.map {
                if (it.kind == ScenarioKind.BEARISH) bear.copy(takeProfitZones = listOf(PriceZone(shortEntry.upper + 1.0, shortEntry.upper + 2.0))) else it
            },
        )
        assertTrue(errorsOf(badShortTarget).any { it.contains("take-profit zone must be below the entry zone") })
    }

    @Test
    fun enterWithRiskVetoOrSidewaysSelectionOrLiveActionableIsRejected() {
        val analysis = validUptrendAnalysis()
        val blocked = RiskVetoDecision(RiskVerdict.BLOCKED, listOf("blocked"), "policy", true, true)
        val vetoedEnter = analysis.copy(
            riskDecision = blocked,
            finalDecision = SignalDecision.ENTER,
            selectedScenarioKind = ScenarioKind.BULLISH,
        )
        val errors = errorsOf(vetoedEnter)
        assertTrue(errors.any { it.contains("ENTER is forbidden while the risk decision vetoes") })
        assertTrue(errors.any { it.contains("with risk verdict BLOCKED") })

        val sidewaysEnter = analysis.copy(
            riskDecision = RiskVetoDecision(RiskVerdict.PASS, listOf("ok"), "policy", true, false),
            selectedScenarioKind = ScenarioKind.SIDEWAYS_NO_TRADE,
            finalDecision = SignalDecision.ENTER,
        )
        assertTrue(errorsOf(sidewaysEnter).any { it.contains("without a directional selected scenario") })

        val liveActionable = analysis.copy(actionableForLiveTrading = true)
        assertTrue(errorsOf(liveActionable).any { it.contains("actionableForLiveTrading must be false") })

        val inconsistentVetoFlag = analysis.copy(
            riskDecision = RiskVetoDecision(RiskVerdict.BLOCKED, listOf("blocked"), "policy", true, false),
        )
        assertTrue(errorsOf(inconsistentVetoFlag).any { it.contains("vetoed must equal") })

        val noVetoAuthority = analysis.copy(
            riskDecision = RiskVetoDecision(RiskVerdict.PASS, listOf("ok"), "policy", hasVetoAuthority = false, vetoed = false),
        )
        assertTrue(errorsOf(noVetoAuthority).any { it.contains("veto authority") })
    }

    @Test
    fun uncalibratedAndMalformedWinProbabilitiesAreRejected() {
        val analysis = validUptrendAnalysis()

        val zeroSample = analysis.copy(
            confidence = analysis.confidence.copy(
                estimatedWinProbability = CalibratedProbability(0.6, 0, 0.5, 0.7, "cal-1"),
            ),
        )
        assertTrue(errorsOf(zeroSample).any { it.contains("sample size") })

        val noEvidenceRef = analysis.copy(
            confidence = analysis.confidence.copy(
                estimatedWinProbability = CalibratedProbability(0.6, 120, 0.5, 0.7, " "),
            ),
        )
        assertTrue(errorsOf(noEvidenceRef).any { it.contains("calibration evidence reference") })

        val confidenceScaleAsProbability = analysis.copy(
            confidence = analysis.confidence.copy(
                estimatedWinProbability = CalibratedProbability(62.0, 120, 55.0, 70.0, "cal-1"),
            ),
        )
        val errorsProbScale = errorsOf(confidenceScaleAsProbability)
        assertTrue(errorsProbScale.any { it.contains("between 0 and 1 exclusive") })

        val badBounds = analysis.copy(
            confidence = analysis.confidence.copy(
                estimatedWinProbability = CalibratedProbability(0.6, 120, 0.7, 0.5, "cal-1"),
            ),
        )
        val errorsBounds = errorsOf(badBounds)
        assertTrue(errorsBounds.any { it.contains("lowerBound must be <= upperBound") || it.contains("inside its uncertainty interval") })

        val scenarioProb = analysis.copy(
            hypotheses = analysis.hypotheses.map {
                if (it.kind == ScenarioKind.BULLISH) {
                    it.copy(estimatedWinProbability = CalibratedProbability(0.6, 0, 0.5, 0.7, "cal-1"))
                } else {
                    it
                }
            },
        )
        assertTrue(errorsOf(scenarioProb).any { it.contains("scenario BULLISH estimatedWinProbability requires calibration sample size") })
    }

    @Test
    fun properlyCalibratedProbabilityWithEvidenceIsAccepted() {
        val analysis = validUptrendAnalysis()
        val calibrated = analysis.copy(
            confidence = analysis.confidence.copy(
                estimatedWinProbability = CalibratedProbability(
                    value = 0.55,
                    sampleSize = 120,
                    lowerBound = 0.47,
                    upperBound = 0.63,
                    calibrationEvidenceRef = "calibration-demo-study-001",
                ),
            ),
        )
        val result = AiOutputValidator.validate(calibrated)
        assertTrue(result.errors.toString(), result.valid)
    }

    @Test
    fun outOfBoundsConfidenceAndExpiredScenarioAreRejected() {
        val analysis = validUptrendAnalysis()
        val badConfidence = analysis.copy(
            confidence = analysis.confidence.copy(directionalConfidence = 150.0),
        )
        assertTrue(errorsOf(badConfidence).any { it.contains("directionalConfidence must be within 0..100") })

        val bull = analysis.scenario(ScenarioKind.BULLISH)!!
        val badScenarioScore = analysis.copy(
            hypotheses = analysis.hypotheses.map {
                if (it.kind == ScenarioKind.BULLISH) bull.copy(setupQuality = -1.0) else it
            },
        )
        assertTrue(errorsOf(badScenarioScore).any { it.contains("setupQuality must be within 0..100") })

        val expiredScenario = analysis.copy(
            hypotheses = analysis.hypotheses.map {
                if (it.kind == ScenarioKind.BULLISH) bull.copy(expiresAtEpochMs = generatedAt - 1L) else it
            },
        )
        assertTrue(errorsOf(expiredScenario).any { it.contains("expiresAtEpochMs must be after") })

        val nanQuality = analysis.copy(dataQualityScore = Double.NaN)
        assertTrue(errorsOf(nanQuality).any { it.contains("dataQualityScore must be within 0..100") })
    }

    @Test
    fun duplicateEvidenceIdsAndBlankClaimsAreRejected() {
        val analysis = validUptrendAnalysis()
        val duplicate = analysis.copy(evidence = analysis.evidence + analysis.evidence.first())
        assertTrue(errorsOf(duplicate).any { it.contains("duplicate evidence id") })

        val blankClaim = analysis.copy(
            evidence = analysis.evidence.mapIndexed { index, ev -> if (index == 0) ev.copy(claim = " ") else ev },
        )
        assertTrue(errorsOf(blankClaim).any { it.contains("claim must not be blank") })
    }

    @Test
    fun provenanceProblemsAndBlankFinalReasonAreRejected() {
        val analysis = validUptrendAnalysis()
        val badProvenance = analysis.copy(
            analysisId = " ",
            provenance = analysis.provenance.copy(analysisId = " ", feedId = "", providerLabel = ""),
            finalDecisionReason = " ",
        )
        val errors = errorsOf(badProvenance)
        assertTrue(errors.any { it.contains("analysisId must not be blank") })
        assertTrue(errors.any { it.contains("provenance.feedId must not be blank") })
        assertTrue(errors.any { it.contains("provenance.providerLabel must not be blank") })
        assertTrue(errors.any { it.contains("finalDecisionReason must not be blank") })
    }
}
