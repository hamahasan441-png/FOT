package com.fot.core.p23

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.template.AiTemplateDraft
import com.fot.core.autonomous.template.TemplateOsService
import com.fot.core.charts.template.ChartTemplate
import com.fot.core.charts.template.ChartTemplateRepository
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.model.AssetClass
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.IntegrationStatus
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.LegacyMarketDataBridge
import com.fot.core.p23.marketdata.ProviderConnectionState
import com.fot.core.p23.marketdata.ProviderHealth
import com.fot.core.p23.quant.*
import com.fot.core.p23.risk.SimulationRiskContextModel
import com.fot.core.p23.v3.*
import com.fot.core.strategy.smc.SmcDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigDecimal

class V3IntelligenceTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun dataset(market: QuantMarketType = QuantMarketType.FOREX, symbol: String = "EURUSD", count: Int = 240): InstitutionalReplayDataset {
        val series = P23TestFixtures.syntheticSeries(symbol = symbol, timeframe = Timeframe.H1, count = count)
        val tick = if (market == QuantMarketType.CRYPTO) BigDecimal("0.5") else BigDecimal("0.00001")
        val session = if (market == QuantMarketType.CRYPTO) SessionCalendar.CRYPTO_UTC_24H else SessionCalendar.FOREX_LONDON
        val profile = ProfileConfig(distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
        val adaptive = AdaptiveProfileConfig(profile = profile, priorSessionsCount = 3, compositeSessionCount = 3, minBarsPerCandidate = 2)
        return InstitutionalReplayDataset(
            series = series, symbol = symbol, marketType = market, quantTimeframe = QuantTimeframe.H1,
            tickSize = tick, sessionDefinition = session, profileConfig = profile, adaptiveConfig = adaptive,
            footprintSettings = FootprintSettingsLibrary.forMarket(market, tick),
            trades = emptyList(), bookSnapshots = emptyList(),
            dataNotes = listOf("Synthetic test fixture only; no trade events or order book."),
        )
    }

    private fun registry(dir: File = temp.newFolder()): Triple<UnifiedTemplateRegistry, ChartTemplateRepository, TemplateOsService> {
        val repo = ChartTemplateRepository(File(dir, "chart_templates.json"), { 1_000L })
        val os = TemplateOsService(repo, File(dir, "template_os.json"), { 1_000L })
        val reg = UnifiedTemplateRegistry(repo, os, File(dir, "v3/template_metadata.properties"))
        return Triple(reg, repo, os)
    }

    // ------------------------------------------------------------------ contracts / stream states

    @Test
    fun streamStateNeverPromotesSyntheticToLiveAndMapsUnconfiguredProviders() {
        val synthetic = dataset().series
        val canonical = LegacyMarketDataBridge.fromMarketSeries(synthetic, 1_000L)
        assertEquals(StreamState.SYNTHETIC, StreamStateResolver.fromDataset(canonical))
        assertFalse("Synthetic dataset must never resolve to LIVE", canonical.isSynthetic && StreamStateResolver.fromDataset(canonical) == StreamState.LIVE)

        val notConfigured = ProviderHealth(
            providerId = "openrouter-gateway", status = IntegrationStatus.NOT_CONFIGURED,
            connection = ProviderConnectionState.NOT_CONFIGURED, detail = "none",
        )
        assertEquals(StreamState.NOT_CONFIGURED, StreamStateResolver.fromProviderHealth(notConfigured))
        val blocked = notConfigured.copy(status = IntegrationStatus.BLOCKED, detail = "license blocked")
        assertEquals(StreamState.BLOCKED, StreamStateResolver.fromProviderHealth(blocked))
        val connectedNoEvidence = notConfigured.copy(status = IntegrationStatus.IMPLEMENTED, connection = ProviderConnectionState.CONNECTED, liveEvidence = false)
        assertEquals(StreamState.DEGRADED, StreamStateResolver.fromProviderHealth(connectedNoEvidence))
        val live = notConfigured.copy(status = IntegrationStatus.CONNECTED, connection = ProviderConnectionState.CONNECTED, liveEvidence = true)
        assertEquals(StreamState.LIVE, StreamStateResolver.fromProviderHealth(live))
    }

    // ------------------------------------------------------------------ unified registry / adapters

    @Test
    fun registryPreservesLegacyAndInstitutionalIdsFamiliesAndUserOps() {
        val (reg, _, os) = registry()
        val all = reg.all()
        val ids = all.map { it.id }.toSet()
        listOf(
            "builtin.clean_price_action", "builtin.ict_pro", "builtin.quant_flow",
            "builtin.ai_intelligence", "builtin.multi_timeframe", "builtin.snrz",
        ).forEach { assertTrue("legacy id preserved: $it", it in ids) }
        listOf(
            "adaptive-dual-hvn-big-trade-pro-crypto-full",
            "adaptive-dual-hvn-big-trade-pro-crypto-conservative",
            "adaptive-dual-hvn-big-trade-pro-forex-full",
            "adaptive-dual-hvn-big-trade-pro-forex-proxy",
            "adaptive-dual-hvn-big-trade-pro-balanced-balanced",
            "adaptive-dual-hvn-big-trade-pro-research-research",
        ).forEach { assertTrue("institutional id preserved: $it", it in ids) }
        assertEquals(14, TemplateFamily.entries.size)
        assertEquals(14, TemplateFamily.entries.map { it.id }.toSet().size)
        assertTrue(reg.byFamily(TemplateFamily.CRYPTO).all { it.id.startsWith("adaptive-dual-hvn-big-trade-pro-crypto") })
        assertTrue(reg.byFamily(TemplateFamily.FOREX).all { it.id.startsWith("adaptive-dual-hvn-big-trade-pro-forex") })
        assertEquals("adaptive-dual-hvn-big-trade-pro-balanced-balanced", reg.byFamily(TemplateFamily.CROSS_MARKET).single().id)
        assertEquals("adaptive-dual-hvn-big-trade-pro-research-research", reg.byFamily(TemplateFamily.RESEARCH_BACKTEST).single().id)
        assertEquals("builtin.ict_pro", reg.byFamily(TemplateFamily.MARKET_STRUCTURE).single().id)
        assertEquals("builtin.quant_flow", reg.byFamily(TemplateFamily.ORDER_FLOW).single().id)
        assertEquals("builtin.multi_timeframe", reg.byFamily(TemplateFamily.MULTI_TIMEFRAME).single().id)
        assertEquals("builtin.snrz", reg.byFamily(TemplateFamily.STRATEGY).single().id)
        // Every template validates, has dependencies, market compatibility and provenance.
        all.forEach { t ->
            val validation = reg.validate(t)
            assertTrue("valid ${t.id}: ${validation.errors}", validation.valid)
            assertTrue("deps ${t.id}", t.engineDependencies.isNotEmpty())
            assertTrue("markets ${t.id}", t.marketCompatibility.isNotEmpty())
            assertTrue("provenance ${t.id}", t.provenance.isNotBlank())
        }
        // Built-ins are preserved/read-only through the registry.
        val builtInEdit = reg.edit("builtin.clean_price_action", "x", 2_000L) { it.copy(description = "bad") }
        assertTrue(builtInEdit is TemplateOutcome.Error)
        assertEquals("BUILTIN_READ_ONLY", (builtInEdit as TemplateOutcome.Error).code)
        // User lifecycle: create, edit, compare versions, duplicate, export, archive persistence.
        val created = reg.create("V3 Personal", "created in test", "builtin.clean_price_action", 2_000L)
        assertTrue(created is TemplateOutcome.Ok)
        val user = (created as TemplateOutcome.Ok).value
        assertFalse(user.isBuiltIn)
        val edited = reg.edit(user.id, "edit description", 3_000L) { it.copy(description = "edited") }
        assertTrue(edited is TemplateOutcome.Ok)
        val versions = reg.versions(user.id)
        assertTrue(versions.size >= 2)
        val comparison = reg.compareVersions(user.id, versions[1].versionId, versions[0].versionId)
        assertNotNull(comparison)
        assertFalse(comparison!!.identical)
        val duplicated = reg.duplicate(user.id, "V3 Personal Copy", 4_000L)
        assertTrue(duplicated is TemplateOutcome.Ok)
        val exported = reg.exportTemplate(user.id)
        assertTrue(exported is TemplateOutcome.Ok)
        assertTrue((exported as TemplateOutcome.Ok).value.contains(user.id))
        // Invalid import fails closed.
        assertTrue(reg.importTemplate("{not valid json") is TemplateOutcome.Error)
        assertTrue(reg.archive("builtin.ict_pro"))
        assertEquals(TemplateLifecycle.ARCHIVED, reg.find("builtin.ict_pro")!!.lifecycle)
        assertTrue(reg.search(includeArchived = false).none { it.id == "builtin.ict_pro" })
        assertTrue(reg.restore("builtin.ict_pro"))
        // Restart persistence of archive metadata and user templates.
        assertTrue(reg.archive("adaptive-dual-hvn-big-trade-pro-forex-proxy"))
        val dir = File(temp.root, "persist_v3").apply { mkdirs() }
        val repo = ChartTemplateRepository(File(dir, "chart_templates.json"), { 1_000L })
        val os2 = TemplateOsService(repo, File(dir, "template_os.json"), { 1_000L })
        val regA = UnifiedTemplateRegistry(repo, os2, File(dir, "v3/template_metadata.properties"))
        assertTrue(regA.create("Persisted User", "d", "builtin.clean_price_action", 10L) is TemplateOutcome.Ok)
        assertTrue(regA.archive("adaptive-dual-hvn-big-trade-pro-forex-proxy"))
        val repoB = ChartTemplateRepository(File(dir, "chart_templates.json"), { 1_000L })
        val osB = TemplateOsService(repoB, File(dir, "template_os.json"), { 1_000L })
        val regB = UnifiedTemplateRegistry(repoB, osB, File(dir, "v3/template_metadata.properties"))
        assertTrue(regB.isArchived("adaptive-dual-hvn-big-trade-pro-forex-proxy"))
        assertTrue(regB.all().any { it.name == "Persisted User" && it.userOwned })
        // AI draft isolation adapter and explicit confirmation.
        val draftTemplate = ChartTemplate(
            id = "ai.draft.v3test", name = "AI Draft Test", description = "isolated draft",
            isBuiltIn = false,
        )
        val draft = AiTemplateDraft(
            id = "ai-draft-v3-1", name = "AI Draft Test", description = "isolated draft",
            baseTemplateId = "builtin.clean_price_action", template = draftTemplate,
            rationale = "deterministic test draft", createdAtEpochMs = 5_000L,
        )
        assertTrue(osB.storeAiDraft(draft) is TemplateOutcome.Ok)
        val stored = regB.find("ai.draft.v3test")
        assertNotNull(stored)
        assertTrue(stored!!.isAiDraft)
        assertEquals(TemplateLifecycle.DRAFT, stored.lifecycle)
        assertEquals(TemplateSource.TEMPLATE_OS, stored.source)
        val unconfirmed = regB.approveAiDraft("ai.draft.v3test", confirmed = false, nowMs = 6_000L)
        assertTrue(unconfirmed is TemplateOutcome.Error)
        assertEquals("CONFIRMATION_REQUIRED", (unconfirmed as TemplateOutcome.Error).code)
        val approved = regB.approveAiDraft("ai.draft.v3test", confirmed = true, nowMs = 7_000L)
        assertTrue(approved is TemplateOutcome.Ok)
        assertTrue(regB.all().any { it.name == "AI Draft Test" && !it.isAiDraft && it.userOwned })
    }

    // ------------------------------------------------------------------ resolver

    @Test
    fun resolverIsExplainableBoundedNeverAutoAppliesAndReturnsUnknownWhenEvidenceInsufficient() {
        val (reg, _, _) = registry()
        val resolver = TemplateIntelligenceResolver()
        val forexFull = "adaptive-dual-hvn-big-trade-pro-forex-full"
        val context = ResolverContext(
            market = QuantMarketType.FOREX, instrument = "EURUSD", timeframe = "1H", session = "London",
            volatilityRegime = "HIGH", trendRegime = "TREND", streamState = StreamState.SYNTHETIC,
            dataQuality = DataQualityState.SYNTHETIC, availableEngines = EngineVersions.implementedEngines,
            userSelectedProfile = "Balanced", strategyConstraints = mapOf("maxRisk" to "1%"),
            historicalEvidence = mapOf(
                forexFull to HistoricalValidationEvidence(forexFull, oosTrades = 14, verdict = "RESEARCH_SUPPORTED_OOS", coverage = 0.9, note = "unit test evidence"),
            ),
        )
        val report = resolver.resolve(reg.all(), context)
        assertTrue(report.explicitConfirmationRequired)
        assertFalse(report.autoApplied)
        assertTrue(report.note.contains("never silently applies", ignoreCase = true))
        assertEquals(forexFull, report.recommendedTemplateId)
        val recommended = report.recommendations.first { it.templateId == forexFull }
        assertEquals(TemplateFitStatus.COMPATIBLE, recommended.fitStatus)
        assertNotNull(recommended.suitabilityScore)
        assertTrue(recommended.suitabilityScore!! in 0.0..1.0)
        assertTrue(recommended.scoreLabel.contains("not probability of profit", ignoreCase = true))
        assertTrue(recommended.reasons.any { it.contains("Historical OOS evidence accepted") })
        assertTrue(recommended.dataLimitations.any { it.contains("SYNTHETIC") })
        assertTrue(recommended.dataLimitations.any { it.contains("tick/bar volume", ignoreCase = true) || it.contains("proxy", ignoreCase = true) || it.contains("OHLCV approximation", ignoreCase = true) })
        assertTrue(recommended.confidenceLimitations.any { it.contains("not a probability of profit", ignoreCase = true) })
        assertTrue(recommended.parameterRecommendations.isNotEmpty())
        assertTrue(recommended.parameterRecommendations.all { it.bounded && it.min <= it.recommendedValue && it.recommendedValue <= it.max })
        // Wrong market is hard-incompatible.
        val crypto = report.recommendations.first { it.templateId == "adaptive-dual-hvn-big-trade-pro-crypto-full" }
        assertEquals(TemplateFitStatus.INCOMPATIBLE, crypto.fitStatus)
        assertTrue(crypto.missingDependencies.isEmpty())
        // Same-market template with no historical evidence is UNKNOWN with null score.
        val proxy = report.recommendations.first { it.templateId == "adaptive-dual-hvn-big-trade-pro-forex-proxy" }
        assertEquals(TemplateFitStatus.UNKNOWN, proxy.fitStatus)
        assertNull(proxy.suitabilityScore)
        assertTrue(proxy.confidenceLimitations.any { it.contains("UNKNOWN") })
        // Insufficient OOS sample remains UNKNOWN.
        val weak = resolver.resolve(
            listOf(reg.find(forexFull)!!),
            context.copy(historicalEvidence = mapOf(forexFull to HistoricalValidationEvidence(forexFull, oosTrades = 4, verdict = "RESEARCH_SUPPORTED_OOS"))),
        )
        assertEquals(TemplateFitStatus.UNKNOWN, weak.recommendations.single().fitStatus)
        assertNull(weak.recommendedTemplateId)
        // Missing engine dependency is INCOMPATIBLE with diagnostics.
        val noEngines = resolver.resolve(listOf(reg.find(forexFull)!!), context.copy(availableEngines = emptySet()))
        val rec = noEngines.recommendations.single()
        assertEquals(TemplateFitStatus.INCOMPATIBLE, rec.fitStatus)
        assertTrue(rec.missingDependencies.isNotEmpty())
        assertTrue(noEngines.missingDependencies.containsKey(forexFull))
        // Risk BLOCKED cannot be overridden by resolver.
        val riskBlocked = resolver.resolve(listOf(reg.find(forexFull)!!), context.copy(strategyConstraints = mapOf("riskStatus" to "BLOCKED")))
        assertEquals(TemplateFitStatus.INCOMPATIBLE, riskBlocked.recommendations.single().fitStatus)
        assertTrue(riskBlocked.recommendations.single().reasons.any { it.contains("Risk constraints are BLOCKED") })
    }

    // ------------------------------------------------------------------ Profile A/B + chart metadata

    @Test
    fun profileABLevelsCarryFullMetadataAndRenderThroughExistingChartLayer() {
        val ds = dataset()
        val step = InstitutionalReplayEngine.replayStep(ds, ds.series.candles.lastIndex)
        assertNotNull(step.profileA)
        val snapshot = ProfileABIntelligence.evaluate(ds, step)
        assertNotNull(snapshot.profileA)
        assertNotNull(snapshot.profileB)
        assertTrue(snapshot.levelsA.isNotEmpty())
        assertTrue(snapshot.levelsB.isNotEmpty())
        assertEquals(StreamState.SYNTHETIC, snapshot.streamState)
        assertEquals(QuantDataQuality.DEGRADED, snapshot.dataQuality)
        assertTrue(snapshot.comparison.status in setOf("CONFLUENT", "DIVERGENT", "UNKNOWN"))
        assertTrue(snapshot.comparison.divergenceNotes.isNotEmpty())
        assertTrue(snapshot.levelsA.any { it.kind == "POC" })
        assertTrue(snapshot.levelsB.any { it.kind == "POC" })
        listOf(snapshot.levelsA, snapshot.levelsB).flatten().forEach { l ->
            assertTrue(l.price > BigDecimal.ZERO)
            assertEquals(l.profileTag, l.label.substringBefore(" "))
            assertTrue(l.sourceData.isNotBlank())
            assertTrue(l.windowId.isNotBlank())
            assertTrue(l.windowEndMs >= l.windowStartMs)
            assertTrue(l.computedAtMs > 0L)
            assertTrue(l.profileVersion >= 1L)
            assertTrue(l.quality == QuantDataQuality.DEGRADED || l.quality == QuantDataQuality.GOOD)
            assertTrue(l.confidence in 0.0..1.0)
            assertTrue(l.invalidationRule.contains("Recalculated point-in-time"))
            assertTrue(l.confidenceSemantics.contains("not probability of profit", ignoreCase = true))
        }
        // Existing chart layer builder emits both profiles with metadata, no second chart engine.
        val layer = InstitutionalChartLayerBuilder.build(
            overlays = InstitutionalTemplates.defaultOverlays(QuantMarketType.FOREX),
            barTimesMs = ds.quantBars.map { it.openTimeMs },
            closePrices = ds.quantBars.map { it.close.toDouble() },
            barVolumes = ds.quantBars.map { it.volume.toDouble() },
            barHighs = ds.quantBars.map { it.high.toDouble() },
            barLows = ds.quantBars.map { it.low.toDouble() },
            step = step,
        )
        val aLines = layer.levels.filter { it.profileTag == "A" }
        val bLines = layer.levels.filter { it.profileTag == "B" }
        assertTrue(aLines.isNotEmpty())
        assertTrue(bLines.isNotEmpty())
        (aLines + bLines).forEach { line ->
            assertNotNull(line.windowId)
            assertNotNull(line.computedAtMs)
            assertNotNull(line.profileVersion)
            assertNotNull(line.quality)
            assertNotNull(line.confidence)
            assertTrue(line.invalidationRule.isNotBlank())
            assertTrue(line.sourceData.isNotBlank())
        }
        assertTrue(layer.approximations.any { it.contains("OHLCV approximation", ignoreCase = true) })
    }

    // ------------------------------------------------------------------ market structure

    @Test
    fun structureEventsAreCausalPointInTimeWithConfirmationTimestampsAndExplicitMtf() {
        val ds = dataset()
        val candles = ds.series.candles
        val idx = 150
        val barMs = candles[1].openTimeEpochMs - candles[0].openTimeEpochMs
        val events = StructureIntelligence.eventContracts(candles, "EURUSD", "1H", asOfIndex = idx, dataQuality = QuantDataQuality.DEGRADED)
        val expectedCount = SmcDetector.detectAll(candles.take(idx + 1)).count { it.toIndex <= idx }
        assertEquals(expectedCount, events.size)
        events.forEach { e ->
            assertTrue(e.eventTimestampMs <= e.confirmationTimestampMs)
            assertTrue("confirmation must be within closed prefix", e.confirmationTimestampMs <= candles[idx].openTimeEpochMs + barMs)
            assertFalse(e.developing)
            assertTrue(e.repaintSafe)
            assertTrue(e.ruleId.startsWith("SMC-"))
            assertTrue(e.invalidationRule.isNotBlank())
            assertTrue(e.evidence.isNotEmpty())
            assertTrue(e.confidenceSemantics.contains("uncalibrated", ignoreCase = true))
            assertEquals(QuantDataQuality.DEGRADED, e.dataQuality)
        }
        // No repaint: adding future candles must not change events at the same as-of index.
        val futureCandles = candles + (0 until 40).map { i ->
            val base = candles.last().close + i * 0.001
            com.fot.core.model.Candle(candles.last().openTimeEpochMs + (i + 1) * barMs, base, base + 0.002, base - 0.002, base + 0.001, 999.0)
        }
        val afterFuture = StructureIntelligence.eventContracts(futureCandles, "EURUSD", "1H", asOfIndex = idx, dataQuality = QuantDataQuality.DEGRADED)
        assertEquals(events, afterFuture)
        // Explicit MTF alignment: complete HTF groups only, no developing HTF bar.
        val mtfPrefix = StructureIntelligence.multiTimeframe(candles.take(idx + 1), "EURUSD", "1H", asOfIndex = idx, dataQuality = QuantDataQuality.DEGRADED)
        val mtfFull = StructureIntelligence.multiTimeframe(candles, "EURUSD", "1H", asOfIndex = idx, dataQuality = QuantDataQuality.DEGRADED)
        assertEquals(mtfPrefix.eventsLower, mtfFull.eventsLower)
        assertEquals(mtfPrefix.alignment, mtfFull.alignment)
        assertEquals(mtfPrefix.eventsHigher, mtfFull.eventsHigher)
        assertFalse(mtfFull.higherTimeframeDevelopingUsed)
        assertTrue(mtfFull.alignmentRule.contains("complete", ignoreCase = true))
        assertTrue(mtfFull.alignment in setOf("ALIGNED_BULLISH", "ALIGNED_BEARISH", "CONFLICTING", "INSUFFICIENT"))
        assertNotNull(mtfFull.higher)
    }

    // ------------------------------------------------------------------ cross-engine + 20-layer trace

    @Test
    fun crossEngineOutcomeRiskVetoIsAbsoluteAndCoordinatorCoversAllTwentyLayers() {
        val ds = dataset()
        val step = InstitutionalReplayEngine.replayStep(ds, ds.series.candles.lastIndex)
        val decision = step.decision
        assertNotNull(decision)
        val base = decision!!
        // Risk BLOCKED overrides even ENTER_PAPER and all supporting evidence.
        val blockedDecision = base.copy(action = StrategyAction.ENTER_PAPER, riskStatus = RiskState.BLOCKED, riskReasons = listOf("unit test risk block"))
        val blocked = CrossEngineAggregator.evaluate(step, blockedDecision, dataQualityOverride = QuantDataQuality.GOOD)
        assertEquals(CrossEngineOutcome.BLOCKED, blocked.outcome)
        assertTrue(blocked.riskVetoApplied)
        assertTrue(blocked.explanation.contains("final veto", ignoreCase = true))
        assertTrue(blocked.riskDecision.contains("BLOCKED"))
        assertTrue(blocked.engineVersions.containsKey("risk"))
        assertTrue(blocked.invalidationConditions.isNotEmpty())
        // ENTER_PAPER only when action ENTER_PAPER and Risk PASS; UNKNOWN risk is not ENTER_PAPER.
        val passDecision = base.copy(action = StrategyAction.ENTER_PAPER, riskStatus = RiskState.PASS)
        assertEquals(CrossEngineOutcome.ENTER_PAPER, CrossEngineAggregator.evaluate(step, passDecision, dataQualityOverride = QuantDataQuality.GOOD).outcome)
        assertEquals(CrossEngineOutcome.UNKNOWN, CrossEngineAggregator.evaluate(step, passDecision.copy(riskStatus = RiskState.UNKNOWN), dataQualityOverride = QuantDataQuality.GOOD).outcome)
        assertEquals(CrossEngineOutcome.WAIT, CrossEngineAggregator.evaluate(step, passDecision.copy(riskStatus = RiskState.WARNING), dataQualityOverride = QuantDataQuality.GOOD).outcome)
        assertTrue(CrossEngineAggregator.evaluate(step, null, dataQualityOverride = QuantDataQuality.GOOD).outcome == CrossEngineOutcome.NO_DECISION)
        // Missing/proxy evidence is explicit.
        assertTrue(blocked.missingEvidence.any { it.contains("Genuine Bid x Ask footprint missing") })
        assertTrue(blocked.missingEvidence.any { it.contains("DOM unavailable") })
        assertTrue(blocked.missingEvidence.any { it.contains("Big Trade") || it.contains("FOREX_PROXY_MODE") || it.contains("less heatmap", ignoreCase = true) || it.contains("Liquidity heatmap") })
        assertTrue(blocked.supportingEvidence.any { it.contains("Profile A") })
        // Contradiction detection.
        val of = step.orderFlow!!
        val contraStep = step.copy(
            structure = step.structure.copy(bias = StructureBias.BULLISH),
            orderFlow = of.copy(aggression = of.aggression.copy(netDelta = BigDecimal("-5"))),
        )
        val contra = CrossEngineAggregator.evaluate(contraStep, base, dataQualityOverride = QuantDataQuality.DEGRADED)
        assertTrue(contra.contradictoryEvidence.any { it.contains("Order-flow net delta is negative against BULLISH structure") })

        val dir = temp.newFolder()
        val (reg, _, _) = registry(dir)
        val trace = IntelligenceCoordinator.buildTrace(ds, step, base, registry = reg, memoryCount = 3, externalAiConfigured = false, researchVerdict = "INCONCLUSIVE", researchEvidence = "synthetic run")
        assertTrue(trace.allLayersCovered)
        assertEquals(20, trace.layers.size)
        assertEquals((1..20).toList(), trace.layers.map { it.layer.number })
        assertEquals(StreamState.SYNTHETIC, trace.streamState)
        assertEquals(DataQualityState.SYNTHETIC, trace.dataQuality)
        assertEquals(LayerState.DEGRADED, trace.layerState(IntelligenceLayer.MARKET_DATA_ENGINE))
        assertTrue(trace.layer(IntelligenceLayer.MARKET_DATA_ENGINE)!!.detail.contains("SYNTHETIC"))
        assertEquals(LayerState.NOT_CONFIGURED, trace.layerState(IntelligenceLayer.AI_COGNITIVE_SYSTEM))
        assertEquals(LayerState.IMPLEMENTED, trace.layerState(IntelligenceLayer.QUANT_RESEARCH))
        assertEquals(LayerState.IMPLEMENTED, trace.layerState(IntelligenceLayer.TEMPLATE_INTELLIGENCE))
        assertEquals(LayerState.IMPLEMENTED, trace.layerState(IntelligenceLayer.REPORTING_AND_AUDIT))
        assertEquals(LayerState.DEGRADED, trace.layerState(IntelligenceLayer.FOOTPRINT_INTELLIGENCE))
        assertEquals(LayerState.DEGRADED, trace.layerState(IntelligenceLayer.BIG_TRADE_INTELLIGENCE))
        assertEquals(LayerState.UNAVAILABLE, trace.layerState(IntelligenceLayer.LIQUIDITY_INTELLIGENCE))
        assertEquals(LayerState.IMPLEMENTED, trace.layerState(IntelligenceLayer.CHART_INTELLIGENCE))
        assertNotNull(trace.crossEngine)
        assertTrue(trace.traceId.startsWith("trace-"))
        // Blocked trace reflects BLOCKED at risk and decision layers.
        val blockedTrace = IntelligenceCoordinator.buildTrace(ds, step, blockedDecision, registry = reg)
        assertEquals(LayerState.BLOCKED, blockedTrace.layerState(IntelligenceLayer.DECISION_INTELLIGENCE))
        assertEquals(LayerState.BLOCKED, blockedTrace.layerState(IntelligenceLayer.RISK_ENGINE))
        assertEquals(LayerState.BLOCKED, blockedTrace.layerState(IntelligenceLayer.SIGNAL_PROVIDER))
        assertTrue(blockedTrace.crossEngine!!.riskVetoApplied)
    }

    // ------------------------------------------------------------------ research evolution

    @Test
    fun researchEvolutionManifestMonteCarloAndSensitivityStayHonestOnSyntheticData() {
        val ds = dataset(count = 200)
        val report = ResearchEvolution.run(
            dataset = ds, variant = BacktestVariant.G_ADAPTIVE_FULL,
            templateId = "adaptive-dual-hvn-big-trade-pro-forex-full",
            includeWalkForward = false, monteCarloTrials = 30, monteCarloSeed = 7L,
            sensitivityGrid = listOf(68.0, 70.0), createdAtMs = 1_700_000_000_000L,
        )
        assertEquals(ResearchVerdict.INCONCLUSIVE, report.verdict)
        assertTrue(report.verdictReasons.any { it.contains("synthetic", ignoreCase = true) })
        assertFalse(report.autoPromotionApplied)
        assertTrue(report.baseBacktest.lookAheadGuard)
        assertTrue(report.baseBacktest.pointInTimeData)
        val manifest = report.manifest
        assertEquals(1, manifest.schemaVersion)
        assertTrue(manifest.experimentId.startsWith("v3-exp-"))
        assertTrue(manifest.reproducibilityHash.length == 64)
        assertTrue(manifest.dataFingerprint.isNotBlank())
        assertTrue(manifest.configHash.isNotBlank())
        assertTrue(manifest.isSynthetic)
        assertTrue(manifest.pointInTime && manifest.lookAheadGuard)
        assertEquals("adaptive-dual-hvn-big-trade-pro-forex-full", manifest.templateId)
        assertEquals(listOf(68.0, 70.0), manifest.sensitivityGrid)
        assertEquals(2, report.sensitivity.size)
        assertTrue(report.sensitivity.all { it.valueAreaPct == 68.0 || it.valueAreaPct == 70.0 })
        assertTrue(report.monteCarlo.note.contains("not a forecast probability", ignoreCase = true))
        assertTrue(report.monteCarlo.verdict == ResearchVerdict.INCONCLUSIVE || report.monteCarlo.verdict == ResearchVerdict.INSUFFICIENT_DATA)
        assertTrue(report.monteCarlo.note.contains(report.monteCarlo.verdict.name))
        assertTrue(report.note.contains("No automatic strategy promotion"))
        // Empty trade set fails honestly as INSUFFICIENT_DATA.
        val emptyMc = ResearchEvolution.monteCarlo(emptyList(), 100_000.0, 50, 1L, true)
        assertEquals(ResearchVerdict.INSUFFICIENT_DATA, emptyMc.verdict)
        assertNull(emptyMc.medianFinalReturnPct)
    }
}
