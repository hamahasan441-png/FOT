package com.fot.core.intelligence

import com.fot.core.charts.SyntheticCandles
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.RiskVerdict
import com.fot.core.model.SignalDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeterministicEngineTest {
    private val engine = DeterministicIntelligenceEngine()
    private val baseGeneratedAt = SyntheticCandles.DEFAULT_END_TIME_MS + 3_600_000L

    private fun synthetic(n: Int = 180, seed: Long = 42L, volatilityPct: Double = 0.0009): List<Candle> =
        SyntheticCandles.generate(count = n, timeframeMinutes = 60, startPrice = 1.0850, seed = seed, volatilityPct = volatilityPct)

    private fun request(
        candles: List<Candle>,
        symbol: String = "EURUSD",
        timeframe: String = "1H",
        timeframeMinutes: Int = 60,
        generatedAt: Long = baseGeneratedAt,
        strategyVersion: String? = null,
    ): IntelligenceRequest = IntelligenceRequest(
        instrumentSymbol = symbol,
        timeframeLabel = timeframe,
        candles = candles,
        timeframeMinutes = timeframeMinutes,
        feedId = "synthetic-demo-feed",
        feedSourceLabel = "Synthetic demo feed (deterministic fixture)",
        isSyntheticInput = true,
        generatedAtEpochMs = generatedAt,
        strategyVersion = strategyVersion,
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
            Candle(
                openTimeEpochMs = startTime + i * 3_600_000L,
                open = open,
                high = high,
                low = low,
                close = close,
                volume = 1_000.0 + i * 7.0,
            )
        }
    }

    private fun flatCandles(n: Int): List<Candle> {
        val startTime = SyntheticCandles.DEFAULT_END_TIME_MS - n * 3_600_000L
        return (0 until n).map { i ->
            Candle(startTime + i * 3_600_000L, open = 100.0, high = 100.0, low = 100.0, close = 100.0, volume = 0.0)
        }
    }

    @Test
    fun syntheticFixtureProducesValidStructuredAnalysisWithAllThreeScenarios() {
        val analysis = engine.analyze(request(synthetic()))
        val validation = AiOutputValidator.validate(analysis)
        assertTrue("Expected valid analysis but got: ${validation.errors}", validation.valid)

        assertEquals(setOf(ScenarioKind.BULLISH, ScenarioKind.BEARISH, ScenarioKind.SIDEWAYS_NO_TRADE), analysis.hypotheses.map { it.kind }.toSet())
        assertEquals(3, analysis.hypotheses.size)
        assertEquals(analysis.analysisId, analysis.provenance.analysisId)
        assertFalse(analysis.provenance.isAiModelOutput)
        assertTrue(analysis.provenance.providerLabel.contains("no AI model", ignoreCase = true))
        assertEquals(DeterministicIntelligenceEngine.ENGINE_ID, analysis.provenance.engineId)
        assertEquals("EURUSD", analysis.provenance.instrumentSymbol)
        assertEquals("1H", analysis.provenance.timeframeLabel)
        assertEquals("synthetic-demo-feed", analysis.provenance.feedId)
        assertTrue(analysis.provenance.isSyntheticInput)
        assertFalse(analysis.actionableForLiveTrading)
        assertTrue(analysis.finalDecision != SignalDecision.ENTER)
        assertTrue(analysis.finalDecision == SignalDecision.WAIT || analysis.finalDecision == SignalDecision.NO_DECISION)
        assertTrue(analysis.finalDecisionReason.isNotBlank())
        assertTrue(analysis.riskDecision.hasVetoAuthority)
        assertTrue(analysis.warnings.any { it.contains("no AI model", ignoreCase = true) })

        // Probability / confidence separation.
        assertNull(analysis.confidence.estimatedWinProbability)
        assertNull(analysis.confidence.modelConfidence)
        assertNotNull(analysis.confidence.directionalConfidence)
        assertNotNull(analysis.confidence.setupQuality)
        if (analysis.overlays.any { it is PatternMarker }) {
            assertNotNull(analysis.confidence.patternConfidence)
        } else {
            assertNull(analysis.confidence.patternConfidence)
        }
        assertTrue(analysis.confidence.dataQuality in 0.0..100.0)
        analysis.hypotheses.forEach { scenario ->
            assertNull("Win probability must be withheld without calibration: ${scenario.kind}", scenario.estimatedWinProbability)
            assertTrue(scenario.expiresAtEpochMs > analysis.provenance.generatedAtEpochMs)
            assertTrue(scenario.thesis.isNotBlank())
            assertEquals(scenario.supportingEvidenceIds, scenario.supportingEvidenceIds.distinct())
        }

        // Role honesty: exactly 17 roles, external roles NOT_CONFIGURED, no fake model runs.
        assertEquals(17, analysis.roleRuns.size)
        assertEquals(AiRoleId.entries.toSet(), analysis.roleRuns.map { it.roleId }.toSet())
        listOf(AiRoleId.MACRO_CONTEXT_ANALYST, AiRoleId.CROSS_ASSET_ANALYST, AiRoleId.LEARNING_INTELLIGENCE).forEach { id ->
            val run = analysis.roleRuns.first { it.roleId == id }
            assertEquals(RoleRunStatus.NOT_CONFIGURED, run.status)
            assertTrue(run.outputSummary.isNotBlank())
        }
        analysis.roleRuns.forEach { run ->
            assertTrue(run.providerLabel.isNotBlank())
            assertTrue(run.outputSummary.isNotBlank())
            if (run.status == RoleRunStatus.RAN_RULES) {
                assertTrue(run.providerLabel.contains("no AI model", ignoreCase = true))
            }
        }

        // Overlay traceability and layer coverage.
        assertTrue(analysis.overlays.isNotEmpty())
        analysis.overlays.forEach { overlay ->
            assertEquals(analysis.analysisId, overlay.analysisId)
            assertTrue(overlay.id.isNotBlank())
            assertTrue(overlay.expirationEpochMs > analysis.provenance.generatedAtEpochMs)
            assertTrue(AiLayer.entries.contains(overlay.layer))
        }
        assertTrue(analysis.overlays.any { it is ScenarioRegion })
        assertTrue(analysis.overlays.any { it is LevelMark })
        assertTrue(analysis.overlays.any { it is EvidenceMarker })
        val layers = analysis.overlays.map { it.layer }.toSet()
        assertTrue(layers.contains(AiLayer.SCENARIO_REGIONS))
        assertTrue(layers.contains(AiLayer.KEY_LEVELS))
        assertTrue(layers.contains(AiLayer.EVIDENCE_MARKERS))

        // All 10 layers can be toggled independently; visibility filtering removes overlays.
        assertEquals(AiLayer.entries.size, analysis.layerVisibility.size)
        AiLayer.entries.forEach { layer ->
            assertTrue(analysis.layerVisibility[layer] == true)
            val toggled = analysis.withLayerVisibility(layer, false)
            assertFalse(toggled.layerVisibility.getValue(layer))
            assertTrue(toggled.visibleOverlays().none { it.layer == layer })
        }

        // Evidence references are concrete and traceable.
        val evidenceIds = analysis.evidence.map { it.id }.toSet()
        assertTrue(analysis.evidence.all { it.claim.isNotBlank() })
        assertTrue(analysis.evidence.any { it.kind == EvidenceKind.SUPPORT })
        assertTrue(analysis.evidence.any { it.kind == EvidenceKind.MISSING })
        analysis.overlays.filterIsInstance<ScenarioRegion>().forEach { region ->
            assertTrue(region.evidenceIds.isNotEmpty())
            assertTrue(evidenceIds.containsAll(region.evidenceIds))
        }
    }

    @Test
    fun uptrendSelectsBullishBiasWithValidLongBracketButNeverEnters() {
        val candles = trendCandles(120, 100.0, 0.35)
        val analysis = engine.analyze(request(candles, symbol = "TESTUP", timeframe = "1H"))
        val validation = AiOutputValidator.validate(analysis)
        assertTrue("Expected valid analysis but got: ${validation.errors}", validation.valid)

        assertEquals(ScenarioKind.BULLISH, analysis.selectedScenarioKind)
        assertEquals(SignalDecision.WAIT, analysis.finalDecision)
        assertFalse(analysis.actionableForLiveTrading)

        val bullish = analysis.scenario(ScenarioKind.BULLISH)!!
        assertNotNull("Uptrend should produce a long entry zone", bullish.entryZone)
        assertNotNull(bullish.stopLoss)
        assertFalse(bullish.noTradeRecommended)
        val entry = bullish.entryZone!!
        assertTrue(bullish.stopLoss!! < entry.lower)
        assertEquals(2, bullish.takeProfitZones.size)
        assertTrue(bullish.takeProfitZones.all { it.lower > entry.upper })
        assertTrue((bullish.directionalConfidence ?: 0.0) >= 60.0)
        assertNotNull(bullish.invalidation.priceLevel)
        assertTrue(bullish.invalidation.priceLevel!! <= entry.lower)

        val levelKinds = analysis.overlays.filterIsInstance<LevelMark>().map { it.levelKind }.toSet()
        assertTrue(levelKinds.contains(LevelKind.ENTRY))
        assertTrue(levelKinds.contains(LevelKind.STOP_LOSS))
        assertTrue(levelKinds.contains(LevelKind.TAKE_PROFIT))
        assertTrue(levelKinds.contains(LevelKind.INVALIDATION))
        assertTrue(levelKinds.contains(LevelKind.SUPPORT))
        assertTrue(levelKinds.contains(LevelKind.RESISTANCE))

        val entryLevel = analysis.overlays.filterIsInstance<LevelMark>().first { it.levelKind == LevelKind.ENTRY }
        assertEquals(ScenarioKind.BULLISH, entryLevel.scenarioKind)
        assertTrue(entryLevel.price in entry.lower..entry.upper)
        assertTrue(analysis.warnings.any { it.contains("synthetic", ignoreCase = true) })
    }

    @Test
    fun downtrendSelectsBearishBiasWithValidShortBracket() {
        val candles = trendCandles(120, 200.0, -0.35)
        val analysis = engine.analyze(request(candles, symbol = "TESTDN", timeframe = "1H"))
        val validation = AiOutputValidator.validate(analysis)
        assertTrue("Expected valid analysis but got: ${validation.errors}", validation.valid)

        assertEquals(ScenarioKind.BEARISH, analysis.selectedScenarioKind)
        assertEquals(SignalDecision.WAIT, analysis.finalDecision)
        val bearish = analysis.scenario(ScenarioKind.BEARISH)!!
        assertNotNull(bearish.entryZone)
        assertNotNull(bearish.stopLoss)
        assertFalse(bearish.noTradeRecommended)
        val entry = bearish.entryZone!!
        assertTrue(bearish.stopLoss!! > entry.upper)
        assertEquals(2, bearish.takeProfitZones.size)
        assertTrue(bearish.takeProfitZones.all { it.upper < entry.lower })
        assertTrue(bearish.takeProfitZones.zipWithNext().all { (a, b) -> a.upper > b.upper })

        val stopLevel = analysis.overlays.filterIsInstance<LevelMark>().first { it.levelKind == LevelKind.STOP_LOSS }
        assertEquals(ScenarioKind.BEARISH, stopLevel.scenarioKind)
        assertTrue(stopLevel.price > entry.upper)
    }

    @Test
    fun flatSeriesIsHandledWithNoTradeBiasAndDegenerateVolatilityWarning() {
        val candles = flatCandles(60)
        val analysis = engine.analyze(request(candles, symbol = "FLAT", timeframe = "1H"))
        val validation = AiOutputValidator.validate(analysis)
        assertTrue("Expected valid analysis but got: ${validation.errors}", validation.valid)

        assertEquals(ScenarioKind.SIDEWAYS_NO_TRADE, analysis.selectedScenarioKind)
        assertTrue(analysis.finalDecision != SignalDecision.ENTER)
        assertEquals(RiskVerdict.WARNING, analysis.riskDecision.verdict)
        assertFalse(analysis.riskDecision.vetoed)
        assertNull(analysis.scenario(ScenarioKind.BULLISH)!!.entryZone)
        assertNull(analysis.scenario(ScenarioKind.BEARISH)!!.entryZone)
        assertTrue(analysis.hypotheses.all { it.estimatedWinProbability == null })

        // Zero volume means the volume role must be honestly skipped, not invented.
        val volumeRole = analysis.roleRuns.first { it.roleId == AiRoleId.VOLUME_FLOW_ANALYST }
        assertEquals(RoleRunStatus.SKIPPED_NO_DATA, volumeRole.status)
        assertTrue(analysis.evidence.none { it.id == "EV-VOLUME" })
        assertTrue(analysis.riskDecision.reasons.any { it.contains("Degenerate", ignoreCase = true) })
    }

    @Test
    fun insufficientHistoryYieldsNoDecisionNoOverlaysAndVetoedUnknownRisk() {
        val candles = synthetic(n = 5)
        val analysis = engine.analyze(request(candles))
        val validation = AiOutputValidator.validate(analysis)
        assertTrue("Expected valid analysis but got: ${validation.errors}", validation.valid)

        assertEquals(SignalDecision.NO_DECISION, analysis.finalDecision)
        assertEquals(ScenarioKind.SIDEWAYS_NO_TRADE, analysis.selectedScenarioKind)
        assertTrue(analysis.overlays.isEmpty())
        assertEquals(RiskVerdict.UNKNOWN, analysis.riskDecision.verdict)
        assertTrue(analysis.riskDecision.vetoed)
        assertEquals(0.0, analysis.dataQualityScore, 0.0)
        assertEquals(setOf(ScenarioKind.BULLISH, ScenarioKind.BEARISH, ScenarioKind.SIDEWAYS_NO_TRADE), analysis.hypotheses.map { it.kind }.toSet())
        analysis.hypotheses.forEach { scenario ->
            assertNull(scenario.entryZone)
            assertNull(scenario.stopLoss)
            assertTrue(scenario.takeProfitZones.isEmpty())
            assertTrue(scenario.noTradeRecommended)
        }
        assertEquals(17, analysis.roleRuns.size)
        assertTrue(analysis.finalDecisionReason.contains("Insufficient", ignoreCase = true))
        assertEquals(1, analysis.evidence.size)
        assertEquals(EvidenceKind.MISSING, analysis.evidence.first().kind)
    }

    @Test
    fun emptyCandlesAreHandledSafely() {
        val analysis = engine.analyze(request(emptyList()))
        val validation = AiOutputValidator.validate(analysis)
        assertTrue("Expected valid analysis but got: ${validation.errors}", validation.valid)
        assertEquals(SignalDecision.NO_DECISION, analysis.finalDecision)
        assertTrue(analysis.overlays.isEmpty())
        assertTrue(analysis.riskDecision.vetoed)
        assertEquals(17, analysis.roleRuns.size)
        assertTrue(analysis.provenance.generatedAtEpochMs > 0L)
    }

    @Test
    fun invalidOhlcDataIsBlockedAndNeverProducesOverlays() {
        val bad = synthetic(n = 60).mapIndexed { index, c ->
            if (index == 30) c.copy(low = c.high + 5.0) else c
        }
        val analysis = engine.analyze(request(bad))
        val validation = AiOutputValidator.validate(analysis)
        assertTrue("Expected valid analysis but got: ${validation.errors}", validation.valid)

        assertEquals(RiskVerdict.BLOCKED, analysis.riskDecision.verdict)
        assertTrue(analysis.riskDecision.vetoed)
        assertEquals(SignalDecision.NO_DECISION, analysis.finalDecision)
        assertTrue(analysis.overlays.isEmpty())
        assertEquals(0.0, analysis.dataQualityScore, 0.0)
        assertTrue(analysis.warnings.any { it.contains("integrity", ignoreCase = true) })
    }

    @Test
    fun nonFiniteDataIsBlocked() {
        val bad = synthetic(n = 40).mapIndexed { index, c ->
            if (index == 12) c.copy(close = Double.NaN) else c
        }
        val analysis = engine.analyze(request(bad))
        assertEquals(RiskVerdict.BLOCKED, analysis.riskDecision.verdict)
        assertTrue(analysis.riskDecision.vetoed)
        assertEquals(SignalDecision.NO_DECISION, analysis.finalDecision)
        assertTrue(analysis.overlays.isEmpty())
        assertTrue(AiOutputValidator.validate(analysis).valid)
    }

    @Test
    fun engineIsDeterministicForIdenticalRequests() {
        val candles = synthetic(n = 150, seed = 7L)
        val req = request(candles, generatedAt = baseGeneratedAt)
        val a = engine.analyze(req)
        val b = engine.analyze(req)
        assertEquals(a, b)
        assertEquals(a.analysisId, b.analysisId)
        assertEquals(a.overlays, b.overlays)
        assertEquals(a.evidence, b.evidence)
        assertEquals(a.roleRuns, b.roleRuns)
        assertEquals(a.finalDecision, b.finalDecision)
    }

    @Test
    fun analysisIdAndProvenanceRespondToRequestMetadata() {
        val candles = synthetic(n = 80)
        val withStrategy = engine.analyze(request(candles, symbol = "XAUUSD", timeframe = "4H", timeframeMinutes = 240, strategyVersion = "trend-v1"))
        assertTrue(AiOutputValidator.validate(withStrategy).valid)
        assertEquals("XAUUSD", withStrategy.provenance.instrumentSymbol)
        assertEquals("4H", withStrategy.provenance.timeframeLabel)
        assertEquals("trend-v1", withStrategy.provenance.strategyVersion)
        val strategyRole = withStrategy.roleRuns.first { it.roleId == AiRoleId.STRATEGY_RESEARCHER }
        assertEquals(RoleRunStatus.RAN_RULES, strategyRole.status)
        assertTrue(strategyRole.outputSummary.contains("trend-v1"))

        val withoutStrategy = engine.analyze(request(candles, symbol = "XAUUSD", timeframe = "4H", timeframeMinutes = 240))
        val strategyRole2 = withoutStrategy.roleRuns.first { it.roleId == AiRoleId.STRATEGY_RESEARCHER }
        assertEquals(RoleRunStatus.NOT_CONFIGURED, strategyRole2.status)
        assertTrue(withStrategy.analysisId != withoutStrategy.analysisId || withStrategy.analysisId.startsWith("AIA-"))
    }

    @Test
    fun overlaysNeverReferenceIndicesOutsideAvailableCandlesForAnyPrefixSize() {
        val full = synthetic(n = 120, seed = 11L)
        listOf(30, 45, 60, 90, 120).forEach { size ->
            val candles = full.take(size)
            val analysis = engine.analyze(request(candles, generatedAt = baseGeneratedAt))
            val validation = AiOutputValidator.validate(analysis)
            assertTrue("size=$size errors=${validation.errors}", validation.valid)
            val lastIndex = size - 1
            analysis.overlays.forEach { overlay ->
                when (overlay) {
                    is ScenarioRegion -> {
                        assertTrue(overlay.fromIndex in 0..lastIndex && overlay.toIndex in 0..lastIndex)
                    }
                    is LevelMark -> {
                        assertTrue(overlay.fromIndex in 0..lastIndex && overlay.toIndex in 0..lastIndex)
                    }
                    is EvidenceMarker -> assertTrue(overlay.candleIndex in 0..lastIndex)
                    is PatternMarker -> {
                        assertTrue(overlay.fromIndex in 0..lastIndex && overlay.toIndex in 0..lastIndex)
                    }
                }
            }
            analysis.evidence.forEach { ev ->
                ev.candleIndices.forEach { idx -> assertTrue("size=$size idx=$idx", idx in 0..lastIndex) }
            }
            assertEquals(0, analysis.provenance.candleStartIndex)
            assertEquals(lastIndex, analysis.provenance.candleEndIndex)
        }
    }

    @Test
    fun confirmedSwingStructureEvidenceIsIdenticalWhenTruncatedRightAfterConfirmation() {
        // A swing at index i is confirmed by i+2. If the full analysis reports a swing at i, analysing
        // only candles[0..i+2] must report the same swing at i: no future candle influenced its detection.
        val candles = synthetic(n = 140, seed = 23L, volatilityPct = 0.0025)
        val full = engine.analyze(request(candles, generatedAt = baseGeneratedAt))
        val structure = full.evidence.first { it.id == "EV-STRUCTURE" }
        assertTrue("Expected confirmed swings on volatile synthetic data", structure.candleIndices.isNotEmpty())
        structure.candleIndices.filter { it in 27..(candles.size - 3) }.forEach { index ->
            val prefix = candles.take(index + 3)
            val prefixAnalysis = engine.analyze(request(prefix, generatedAt = baseGeneratedAt))
            val prefixStructure = prefixAnalysis.evidence.first { it.id == "EV-STRUCTURE" }
            assertTrue(
                "Swing $index was not detectable without future bars (prefix length ${prefix.size}): ${prefixStructure.candleIndices}",
                prefixStructure.candleIndices.contains(index),
            )
        }
    }

    @Test
    fun structuredOverlaysUseTentativePatternFlagsHonestly() {
        val candles = synthetic(n = 160, seed = 5L, volatilityPct = 0.003)
        val analysis = engine.analyze(request(candles, generatedAt = baseGeneratedAt))
        assertTrue(AiOutputValidator.validate(analysis).valid)
        val patterns = analysis.overlays.filterIsInstance<PatternMarker>()
        patterns.forEach { pattern ->
            if (pattern.toIndex == candles.lastIndex && pattern.patternKind == PatternKind.FVG) {
                assertFalse("Last-bar FVG cannot be confirmed without a later bar", pattern.confirmed)
            }
            assertTrue(pattern.label.isNotBlank())
            assertTrue(pattern.evidenceIds.isNotEmpty())
            assertTrue(pattern.direction == Direction.LONG || pattern.direction == Direction.SHORT || pattern.direction == Direction.NEUTRAL)
        }
    }
}
