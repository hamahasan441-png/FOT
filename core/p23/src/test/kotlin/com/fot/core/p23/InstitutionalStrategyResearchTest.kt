package com.fot.core.p23

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.*
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.SimulationRiskContextModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

class InstitutionalStrategyResearchTest {
    private val tick = BigDecimal("0.00001")
    private val dayStart = Instant.parse("2026-06-15T00:00:00Z").toEpochMilli()
    private val hourMs = 3_600_000L

    private fun p5(v: Double): BigDecimal = BigDecimal.valueOf(v).setScale(5, RoundingMode.HALF_UP)
    private fun provenance(volume: VolumeSemantics = VolumeSemantics.OHLCV_BAR_VOLUME, quality: QuantDataQuality = QuantDataQuality.DEGRADED) = QuantProvenance(
        providerId = "synthetic-test", venue = "test", feedId = "synthetic-test-feed", sourceKind = SourceKind.SYNTHETIC_FIXTURE,
        isSynthetic = true, volumeSemantics = volume, capturedAtMs = dayStart, quality = quality, licenseLabel = "Synthetic test data",
        notes = listOf("Synthetic fixture for tests only."),
    )

    private fun chipBars(count: Int = 20): List<QuantBar> {
        val prov = provenance()
        return (0 until count).map { i ->
            val open: Double; val high: Double; val low: Double; val close: Double; val volume: Double
            if (i < 13) {
                val base = 1.10000 + i * 0.00010
                open = base; close = base + 0.00005; high = base + 0.00020; low = base - 0.00010; volume = 600.0
            } else {
                val base = 1.10200 + (i - 13) * 0.00040
                open = base; close = base + 0.00020; high = close + 0.00015; low = base - 0.00010; volume = 100.0
            }
            QuantBar(
                openTimeMs = dayStart + i * hourMs, closeTimeMs = dayStart + (i + 1) * hourMs,
                open = p5(open), high = p5(high), low = p5(low), close = p5(close), volume = BigDecimal.valueOf(volume),
                instrument = "EURUSD", provenance = prov,
            )
        }
    }

    private fun candlesFromBars(bars: List<QuantBar>): List<Candle> = bars.map { b ->
        Candle(b.openTimeMs, b.open.toDouble(), b.high.toDouble(), b.low.toDouble(), b.close.toDouble(), b.volume.toDouble())
    }

    private fun tradeEvents(asOfMs: Long): List<TradeEvent> {
        val prov = provenance(VolumeSemantics.REAL_TRADE_VOLUME)
        val list = ArrayList<TradeEvent>()
        var seq = 1L
        // 25 small trades + 5 large BUY trades in the last hours, rising price on tick.
        for (i in 0 until 25) {
            val ts = asOfMs - 6 * hourMs + i * 600_000L
            val price = p5(1.10300 + i * 0.00001)
            val side = if (i % 5 == 4) AggressorSide.SELL else AggressorSide.BUY
            list.add(
                TradeEvent("small-$i", seq++, ts, price, BigDecimal.valueOf(1L + (i % 3).toLong()), "EURUSD", "test", prov.providerId, side, TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG, false, prov),
            )
        }
        for (i in 0 until 5) {
            val ts = asOfMs - 2 * hourMs + i * 300_000L
            val price = p5(1.10430 + i * 0.00001)
            list.add(
                TradeEvent("big-$i", seq++, ts, price, BigDecimal("50"), "EURUSD", "test", prov.providerId, AggressorSide.BUY, TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG, false, prov),
            )
        }
        return list
    }

    private data class StrategyFixture(
        val input: AdaptiveStrategyInput,
        val bars: List<QuantBar>,
        val profileA: VolumeProfile,
        val profileB: VolumeProfile,
        val trades: List<TradeEvent>,
        val asOfMs: Long,
    )

    private fun fixture(): StrategyFixture {
        // Wider intrabar ranges give a non-trivial ATR so the simulation cost assumption is realistic relative to risk.
        val bars = chipBars(20).map { it.copy(high = it.high.add(p5(0.00080)), low = it.low.subtract(p5(0.00080))) }
        val asOfMs = dayStart + 20 * hourMs
        val session = SessionDefinition("test-24h", "Test 24h UTC", QuantMarketType.FOREX, "UTC", 0, 1440, allDay = true)
        val profileConfig = ProfileConfig(valueAreaPct = 70.0, bucketTicks = 1, distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
        val profileA = VolumeProfileEngine.developingProfile(
            bars, emptyList(), session, profileConfig, asOfMs, "EURUSD", version = 1L,
        )
        val window = ProfileWindowSpec("ref-window-1", "Adaptive reference window", WindowKind.ROLLING, dayStart, asOfMs)
        val ref = VolumeProfileEngine.referenceProfileForWindow(
            bars, emptyList(), window, "EURUSD", profileConfig, asOfMs, version = 1L, distributionOverride = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE,
        )
        val profileB = ref.copy(
            windowId = "adaptive-ref-primary", windowLabel = "Adaptive composite/reference", selectionReason = "Test reference selection",
            stabilityScore = 0.85, confidence = 0.85,
        )
        val structureActual = MarketStructureAdapter.snapshot(candlesFromBars(bars), "EURUSD", "1H")
        val structure = structureActual.copy(bias = StructureBias.BULLISH, multiTimeframeAlignment = "ALIGNED_BULLISH", higherTimeframeConfirmation = "CONFIRMED_BULLISH")
        val htf = structure.copy(timeframeLabel = "HTF 4H", bias = StructureBias.BULLISH)
        val trades = tradeEvents(asOfMs)
        val footprintSettings = FootprintSettingsLibrary.forMarket(QuantMarketType.FOREX, tick).copy(minImbalanceVolume = BigDecimal("1"), minSampleSize = 1, imbalanceRatio = BigDecimal("2.0"))
        val footprint = FootprintEngine.compute(trades, footprintSettings, QuantTimeframe.H1, FootprintMode.COMBINED, asOfMs = asOfMs)
        val orderFlow = OrderFlowAnalytics.analyze(footprint, OrderFlowConfig(), emptyMap(), trades)
        val bigTrade = BigTradeEngine.compute(
            BigTradeRequest(
                symbol = "EURUSD", venue = "test", marketType = QuantMarketType.FOREX, session = "test", timeframe = QuantTimeframe.H1,
                trades = trades, asOfMs = asOfMs, clusterGapMs = 6 * hourMs, minimumSampleSize = 20, madMultiplier = BigDecimal("3.0"),
            ),
        )
        val confluence = VolumeProfileEngine.computeConfluence(profileA, profileB, ConfluenceConfig(), tick, structureDirection = 1)
        val series = MarketSeries("EURUSD", Timeframe.H1, candlesFromBars(bars), feedId = "synthetic-test-feed", feedLabel = "Synthetic test", isSynthetic = true, volumeSemantics = "Synthetic fixture volume")
        val riskContext = SimulationRiskContextModel.contextFor("EURUSD", series, asOfMs)
        val input = AdaptiveStrategyInput(
            symbol = "EURUSD", marketType = QuantMarketType.FOREX, timeframe = QuantTimeframe.H1, asOfMs = asOfMs,
            bars = bars, profileA = profileA, profileB = profileB, confluence = confluence,
            footprint = footprint, orderFlow = orderFlow, bigTrade = bigTrade, structure = structure,
            higherTimeframeStructure = htf, regime = "TREND", riskContext = riskContext,
        )
        return StrategyFixture(input, bars, profileA, profileB, trades, asOfMs)
    }

    // ------------------------------------------------------------------ profile A / B / confluence

    @Test
    fun profileAValueAreaPocHvnLvnAndPointInTimeNoFutureLeakage() {
        val bars = chipBars(20)
        val asOf = dayStart + 16 * hourMs
        val session = SessionCalendar.CRYPTO_UTC_24H
        val config = ProfileConfig(valueAreaPct = 70.0, bucketTicks = 1, distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
        val partialBars = bars.take(16)
        val base = VolumeProfileEngine.developingProfile(partialBars, emptyList(), session, config, asOf, "EURUSD", version = 1L)
        assertFalse(base.isEmpty)
        assertTrue(base.approximation)
        assertTrue(base.approximationNote!!.contains("approximation", ignoreCase = true))
        assertNotNull(base.poc); assertNotNull(base.vah); assertNotNull(base.valLevel)
        assertTrue(base.valLevel!! < base.poc!! && base.poc!! < base.vah!!)
        val pocBucket = base.buckets.maxByOrNull { it.volume }!!
        assertTrue(pocBucket.volume >= base.buckets.maxOf { it.volume })
        assertTrue(base.buckets.sumOf { it.volume.toDouble() } > 0.0)
        assertEquals(base.mode, ProfileMode.ACTIVE_SESSION_DEVELOPING)
        assertTrue(base.developing)

        // Future bars and trades beyond asOf must not change the point-in-time profile.
        val futureBar = QuantBar(asOf + 1000, asOf + hourMs, p5(2.0), p5(2.1), p5(1.9), p5(2.05), BigDecimal("999999"), "EURUSD", provenance())
        val futureTrade = TradeEvent("future", 1, asOf + 10_000, p5(2.0), BigDecimal("999999"), "EURUSD", "test", "synthetic-test", AggressorSide.BUY, TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG, false, provenance(VolumeSemantics.REAL_TRADE_VOLUME))
        val withFuture = VolumeProfileEngine.developingProfile(bars + futureBar, listOf(futureTrade), session, config, asOf, "EURUSD", version = 1L)
        assertEquals(base.profileId, withFuture.profileId)
        assertEquals(base.poc, withFuture.poc)
        assertEquals(base.vah, withFuture.vah)
        assertEquals(base.valLevel, withFuture.valLevel)
        assertEquals(0, base.totalVolume.compareTo(withFuture.totalVolume))

        // Migration / value acceptance relative to a previous lower value area (derived from the same profile).
        val previous = base.copy(
            profileId = "prev", poc = base.poc!!.subtract(p5(0.00100)), vah = base.valLevel!!, valLevel = base.valLevel!!.subtract(p5(0.00100)), windowId = "prev-window",
        )
        val currentBars = chipBars(20)
        val current = VolumeProfileEngine.developingProfile(currentBars, emptyList(), session, config, dayStart + 20 * hourMs, "EURUSD", previous = previous, version = 2L)
        assertEquals(ValueState.ACCEPTED_ABOVE, current.migration.valueState)
        assertEquals("UP", current.migration.direction)
        assertTrue(current.migration.pocShift!! > BigDecimal.ZERO)
        assertTrue(current.migration.note.contains("acceptance", ignoreCase = true))
        assertEquals(2L, current.version)
        assertTrue(current.audit.single().rule.contains("Profile A"))

        // HVN/LVN computation is deterministic and exposed.
        assertTrue(base.hvn.all { h -> h > BigDecimal.ZERO })
        assertTrue(base.lvn.none { l -> base.hvn.any { h -> h.compareTo(l) == 0 } })
    }

    @Test
    fun adaptiveProfileBSelectsWithHysteresisLockOverrideVersionedAuditAndNoFutureData() {
        // Five prior UTC days with 4 x 6h bars each, distinct value areas, plus current day bars.
        val prov = provenance()
        val bars = ArrayList<QuantBar>()
        val base = Instant.parse("2026-06-08T00:00:00Z").toEpochMilli()
        val sixH = 6 * hourMs
        for (d in 0 until 7) {
            val center = 100.0 + d * 0.6
            for (k in 0 until 4) {
                val open = center + (k - 1.5) * 0.1
                val close = open + 0.05
                val idx = d * 4 + k
                bars.add(
                    QuantBar(
                        openTimeMs = base + idx * sixH, closeTimeMs = base + (idx + 1) * sixH,
                        open = BigDecimal.valueOf(open).setScale(3, RoundingMode.HALF_UP), high = BigDecimal.valueOf(open + 0.2).setScale(3, RoundingMode.HALF_UP),
                        low = BigDecimal.valueOf(open - 0.2).setScale(3, RoundingMode.HALF_UP), close = BigDecimal.valueOf(close).setScale(3, RoundingMode.HALF_UP),
                        volume = BigDecimal.valueOf(100.0 + d * 20 + k * 5), instrument = "BTCUSD", provenance = prov,
                    ),
                )
            }
        }
        val nowMs = base + 6 * 24 * hourMs + 12 * hourMs // day 7 noon UTC
        val profileCfg = ProfileConfig(valueAreaPct = 70.0, bucketTicks = 1, distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
        val adaptiveCfg = AdaptiveProfileConfig(
            profile = profileCfg, priorSessionsCount = 3, rollingWindowMs = 36 * hourMs, compositeSessionCount = 4,
            volatilityReferenceBps = 25.0, volatilityWindowBars = 12,
            hysteresis = HysteresisConfig(minObservations = 3, minStabilityScore = 0.3, switchMargin = 0.02, cooldownMs = 0, minBarsInCurrentSelection = 1, challengeWinsRequired = 2),
            minBarsPerCandidate = 2, regime = "TREND",
        )
        val visibleBars = bars.filter { it.closeTimeMs <= nowMs }
        val windows = VolumeProfileEngine.candidateWindows(visibleBars, nowMs, SessionCalendar.CRYPTO_UTC_24H, adaptiveCfg)
        assertTrue(windows.size >= 4)
        assertTrue(windows.any { it.kind == WindowKind.PRIOR_SESSION })
        assertTrue(windows.any { it.kind == WindowKind.ROLLING })
        assertTrue(windows.any { it.kind == WindowKind.COMPOSITE })

        val first = VolumeProfileEngine.adaptiveReference(bars, emptyList(), SessionCalendar.CRYPTO_UTC_24H, "BTCUSD", adaptiveCfg, nowMs, previousState = null)
        assertNotNull(first.profile)
        assertTrue(first.candidates.count { it.hasSufficientData } >= 2)
        assertEquals(TransitionState.STABLE, first.auditEntry.transition)
        assertEquals(1L, first.auditEntry.version)
        assertNotNull(first.state.selectedWindow)
        assertEquals(first.profile!!.windowId, first.state.selectedWindow!!.windowId)
        assertTrue(first.auditEntry.rule.contains("hysteresis"))
        assertTrue(first.auditEntry.inputsFingerprint.isNotBlank())
        assertTrue(first.state.audit.size == 1)

        // No future leakage: adding far-future bars must not change the selection or candidates at nowMs.
        val futureBars = (0 until 12).map { i ->
            QuantBar(nowMs + i * hourMs, nowMs + (i + 1) * hourMs, BigDecimal("500.0"), BigDecimal("510.0"), BigDecimal("490.0"), BigDecimal("505.0"), BigDecimal("999999"), "BTCUSD", prov)
        }
        val withFuture = VolumeProfileEngine.adaptiveReference(bars + futureBars, emptyList(), SessionCalendar.CRYPTO_UTC_24H, "BTCUSD", adaptiveCfg, nowMs, previousState = null)
        assertEquals(first.state.selectedWindow, withFuture.state.selectedWindow)
        assertEquals(first.candidates.map { it.profile.windowId to it.profile.poc }, withFuture.candidates.map { it.profile.windowId to it.profile.poc })
        assertEquals(first.auditEntry.inputsFingerprint, withFuture.auditEntry.inputsFingerprint)

        // Hysteresis/versioning: second and third observations increment version and audit, no unstable switch.
        val second = VolumeProfileEngine.adaptiveReference(bars, emptyList(), SessionCalendar.CRYPTO_UTC_24H, "BTCUSD", adaptiveCfg, nowMs + 1000, previousState = first.state)
        assertEquals(2L, second.auditEntry.version)
        assertEquals(2, second.state.audit.size)
        assertTrue(second.auditEntry.transition == TransitionState.STABLE || second.auditEntry.transition == TransitionState.NO_CHANGE || second.auditEntry.transition == TransitionState.COOLDOWN)
        val third = VolumeProfileEngine.adaptiveReference(bars, emptyList(), SessionCalendar.CRYPTO_UTC_24H, "BTCUSD", adaptiveCfg, nowMs + 2000, previousState = second.state)
        assertEquals(3L, third.auditEntry.version)
        assertEquals(3, third.state.audit.size)
        assertEquals(second.state.selectedWindow, third.state.selectedWindow)

        // Manual override and user lock are respected and auditable; profile version/audit consistent.
        val chosen = windows.first { it.kind == WindowKind.ROLLING }.windowId
        val override = VolumeProfileEngine.adaptiveReference(
            bars, emptyList(), SessionCalendar.CRYPTO_UTC_24H, "BTCUSD",
            adaptiveCfg.copy(manualOverrideWindowId = chosen), nowMs + 3000, previousState = third.state,
        )
        assertEquals(TransitionState.MANUAL_OVERRIDE, override.auditEntry.transition)
        assertEquals(chosen, override.profile!!.windowId)
        assertTrue(override.profile!!.manualOverride)
        assertTrue(override.auditEntry.manualOverride)
        assertEquals(override.profile!!.version, override.auditEntry.version)

        val lockedId = windows.first { it.kind == WindowKind.COMPOSITE }.windowId
        val locked = VolumeProfileEngine.adaptiveReference(
            bars, emptyList(), SessionCalendar.CRYPTO_UTC_24H, "BTCUSD",
            adaptiveCfg.copy(userLockWindowId = lockedId), nowMs + 4000, previousState = override.state,
        )
        assertEquals(TransitionState.LOCKED, locked.auditEntry.transition)
        assertEquals(lockedId, locked.profile!!.windowId)
        assertTrue(locked.profile!!.locked)
        assertTrue(locked.auditEntry.locked)

        // Insufficient data yields explicit INSUFFICIENT_DATA, no fabricated profile.
        val insufficient = VolumeProfileEngine.adaptiveReference(
            bars.take(2), emptyList(), SessionCalendar.CRYPTO_UTC_24H, "BTCUSD", adaptiveCfg.copy(minBarsPerCandidate = 10),
            base + 12 * hourMs, previousState = null,
        )
        assertEquals(TransitionState.INSUFFICIENT_DATA, insufficient.auditEntry.transition)
        assertNull(insufficient.profile)
        assertTrue(insufficient.warnings.any { it.contains("INSUFFICIENT_DATA") })
    }

    @Test
    fun profileConfluenceComputationExposesParametersAndDetectsDivergence() {
        val bars = chipBars(20)
        val asOf = dayStart + 20 * hourMs
        val cfg = ProfileConfig(valueAreaPct = 70.0, bucketTicks = 1, distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
        val a = VolumeProfileEngine.developingProfile(bars, emptyList(), SessionCalendar.CRYPTO_UTC_24H, cfg, asOf, "EURUSD")
        val b = a.copy(mode = ProfileMode.ADAPTIVE_COMPOSITE_REFERENCE, windowId = "b", windowLabel = "B")
        val c = VolumeProfileEngine.computeConfluence(a, b, ConfluenceConfig(), tick, structureDirection = 0)
        assertTrue(c.hasConfluence)
        assertTrue(c.totalScore > 0.6)
        assertEquals(0.0, c.pocProximityTicks!!, 1e-9)
        assertEquals(100.0, c.valueAreaOverlapPct, 1e-9)
        assertTrue(c.parameters.containsKey("weights"))
        assertTrue(c.parameters.containsKey("pocProximityTicks"))
        assertTrue(c.parameters.containsKey("tickSize"))

        val shifted = b.copy(
            poc = b.poc!!.add(BigDecimal("0.00100")), vah = b.vah!!.add(BigDecimal("0.00100")), valLevel = b.valLevel!!.add(BigDecimal("0.00100")),
        )
        val diverged = VolumeProfileEngine.computeConfluence(a, shifted, ConfluenceConfig(), tick, structureDirection = 0)
        assertFalse(diverged.hasConfluence)
        assertTrue(diverged.pocProximityTicks!! > 4)
        assertEquals(0.0, diverged.valueAreaOverlapPct, 1e-9)
        assertTrue(diverged.notes.isNotEmpty())

        val empty = a.copy(buckets = emptyList(), poc = null, vah = null, valLevel = null)
        val unavailable = VolumeProfileEngine.computeConfluence(empty, b, ConfluenceConfig(), tick)
        assertFalse(unavailable.hasConfluence)
        assertEquals(0.0, unavailable.totalScore, 1e-9)
    }

    // ------------------------------------------------------------------ strategy

    @Test
    fun adaptiveStrategyRequiresAllConfluencesAndRiskPassAndReportsFullDecisionContext() {
        val fx = fixture()
        val input = fx.input
        assertTrue(input.confluence!!.hasConfluence)
        assertTrue(input.orderFlow!!.aggression.netDelta > BigDecimal.ZERO)
        assertEquals(BigTradeMode.VERIFIED_TRADE_MODE, input.bigTrade!!.mode)

        val decision = AdaptiveDualHvnBigTradeStrategy.evaluate(input)
        assertEquals(
            "note=${decision.note} | counter=${decision.counterEvidence} | evidence=${decision.evidence} | risk=${decision.riskStatus}:${decision.riskReasons} | conf=${decision.confidence} | riskChecks=${decision.riskChecks}",
            StrategyAction.ENTER_PAPER, decision.action,
        )
        assertEquals(ScenarioOutlook.BULLISH, decision.dominantScenario)
        assertEquals(com.fot.core.autonomous.ai.RiskState.PASS, decision.riskStatus)
        assertEquals(AdaptiveDualHvnBigTradeStrategy.STRATEGY_ID, decision.strategyId)
        assertEquals(AdaptiveDualHvnBigTradeStrategy.STRATEGY_VERSION, decision.strategyVersion)
        assertEquals(3, decision.scenarios.size)
        assertTrue(decision.scenarios.any { it.outlook == ScenarioOutlook.BULLISH && it.active })
        assertTrue(decision.scenarios.any { it.outlook == ScenarioOutlook.BEARISH })
        assertTrue(decision.scenarios.any { it.outlook == ScenarioOutlook.NEUTRAL })
        assertTrue(decision.evidence.isNotEmpty())
        assertTrue(decision.counterEvidence.isNotEmpty()) // HTF unavailable? Here HTF present; other counters like approximation/proxy exist.
        assertTrue(decision.dataQualityNotes.isNotEmpty())
        assertTrue(decision.confidence >= 0.60)
        assertTrue(decision.invalidation.contains("stop", ignoreCase = true))
        assertTrue(decision.profileConfiguration.contains("Profile A"))
        assertTrue(decision.profileConfiguration.contains("Profile B"))
        assertTrue(decision.bigTradeEvidence.isNotEmpty())
        assertTrue(decision.bigTradeMode == BigTradeMode.VERIFIED_TRADE_MODE)
        assertTrue(decision.structureContext.contains("bias Bullish"))
        assertTrue(decision.higherTimeframeContext.contains("BULLISH") || decision.higherTimeframeContext.contains("Bullish"))
        assertTrue(decision.simulatedOnly)
        assertTrue(decision.reproducibleHash.isNotBlank())
        val proposal = decision.riskProposal!!
        assertEquals(Direction.LONG, proposal.direction)
        assertTrue(proposal.stopLoss < proposal.entry && proposal.entry < proposal.takeProfit)
        assertTrue(decision.riskRewardRatio!! >= 1.5 - 1e-9)
        assertTrue(decision.riskChecks.isNotEmpty())
        // Reproducibility: same input gives identical decision id and hash.
        val again = AdaptiveDualHvnBigTradeStrategy.evaluate(input)
        assertEquals(decision.decisionId, again.decisionId)
        assertEquals(decision.reproducibleHash, again.reproducibleHash)

        // Risk context missing => Risk Engine UNKNOWN veto; never ENTER_PAPER.
        val noRisk = AdaptiveDualHvnBigTradeStrategy.evaluate(input.copy(riskContext = null))
        assertFalse(noRisk.action == StrategyAction.ENTER_PAPER)
        assertEquals(StrategyAction.WAIT, noRisk.action)
        assertEquals(com.fot.core.autonomous.ai.RiskState.UNKNOWN, noRisk.riskStatus)
        assertTrue(noRisk.counterEvidence.any { it.contains("Risk Engine veto") })

        // Risk context fail-closed (non-simulation context) => veto, not PASS.
        val badContext = input.riskContext!!.copy(simulationOnly = false, account = input.riskContext.account?.copy(simulationOnly = false))
        val blocked = AdaptiveDualHvnBigTradeStrategy.evaluate(input.copy(riskContext = badContext))
        assertFalse(blocked.action == StrategyAction.ENTER_PAPER)
        assertTrue(blocked.riskStatus != com.fot.core.autonomous.ai.RiskState.PASS)
        assertTrue(blocked.counterEvidence.any { it.contains("Risk Engine veto") })

        // Risk Engine evaluation confirms the qualifying fixture really passed (not a mocked PASS).
        val evaluator = RiskContextEvaluator.evaluate(
            input.riskContext, com.fot.core.p23.risk.RiskRequest("EURUSD", Direction.LONG, proposal.entry.toDouble(), proposal.stopLoss.toDouble(), proposal.takeProfit.toDouble(), null),
        )
        assertEquals(com.fot.core.autonomous.ai.RiskState.PASS, evaluator.risk.state)
    }

    @Test
    fun bigBuyOrBigSellAloneNeverTriggersEntryAndDataGapsAbstain() {
        val fx = fixture()
        val input = fx.input
        // Big Buy alone: neutral structure, no confluence -> WAIT, never ENTER_PAPER.
        val neutralStruct = input.structure!!.copy(bias = StructureBias.NEUTRAL)
        val bigBuyOnly = AdaptiveDualHvnBigTradeStrategy.evaluate(
            input.copy(structure = neutralStruct, confluence = input.confluence!!.copy(hasConfluence = false), orderFlow = null),
        )
        assertTrue(bigBuyOnly.action == StrategyAction.WAIT || bigBuyOnly.action == StrategyAction.ABSTAIN)
        assertFalse(bigBuyOnly.action == StrategyAction.ENTER_PAPER)
        assertTrue(bigBuyOnly.counterEvidence.any { it.contains("Big Buy") && it.contains("alone") })

        // Big Sell alone with neutral structure and no flow -> never SHORT entry.
        val bearStruct = input.structure!!.copy(bias = StructureBias.BEARISH)
        val sellTrades = fx.trades.map { t ->
            if (t.tradeId.startsWith("big")) t.copy(tradeId = "sell-" + t.tradeId, aggressorSide = AggressorSide.SELL) else t.copy(aggressorSide = AggressorSide.SELL)
        }
        val bigSell = BigTradeEngine.compute(
            BigTradeRequest("EURUSD", "test", QuantMarketType.FOREX, "test", QuantTimeframe.H1, trades = sellTrades, asOfMs = fx.asOfMs, clusterGapMs = 6 * hourMs, minimumSampleSize = 20, madMultiplier = BigDecimal("3.0")),
        )
        assertTrue(bigSell.metrics.netDelta < BigDecimal.ZERO)
        val bigSellOnly = AdaptiveDualHvnBigTradeStrategy.evaluate(
            input.copy(structure = input.structure!!.copy(bias = StructureBias.NEUTRAL), confluence = input.confluence!!.copy(hasConfluence = false), orderFlow = null, bigTrade = bigSell),
        )
        assertFalse(bigSellOnly.action == StrategyAction.ENTER_PAPER)
        assertFalse(bigSellOnly.action == StrategyAction.ENTER_PAPER && bigSellOnly.dominantScenario == ScenarioOutlook.BEARISH)
        assertTrue(bigSellOnly.counterEvidence.any { it.contains("Big Sell") && it.contains("alone") })

        // Missing profiles => ABSTAIN; no setup mandatory.
        val abstain = AdaptiveDualHvnBigTradeStrategy.evaluate(input.copy(profileB = null, bars = emptyList()))
        assertEquals(StrategyAction.ABSTAIN, abstain.action)
        assertTrue(abstain.note.contains("No trade is mandatory"))

        // Open paper position at stop/invalidation => EXIT_PAPER (risk-reducing, no new entry approval claimed).
        val open = OpenPaperPosition(Direction.LONG, input.bars.last().close, input.bars.last().close.add(BigDecimal("0.00100")), input.bars.last().close.subtract(BigDecimal("0.00100")), fx.asOfMs - 1000)
        val exit = AdaptiveDualHvnBigTradeStrategy.evaluate(input.copy(openPosition = open))
        assertEquals(StrategyAction.EXIT_PAPER, exit.action)
        assertFalse(exit.note.contains("ENTER_PAPER"))

        // Pending order whose setup is no longer valid => CANCEL.
        val invalidationStruct = input.structure!!.copy(bias = StructureBias.BEARISH)
        val pending = PendingPaperOrder(Direction.LONG, p5(1.10), p5(1.09), p5(1.12), fx.asOfMs - 1000)
        val cancel = AdaptiveDualHvnBigTradeStrategy.evaluate(input.copy(pendingOrder = pending, structure = invalidationStruct))
        assertEquals(StrategyAction.CANCEL, cancel.action)

        // Missing genuine flow (OHLCV-only approximation) blocks entry.
        val approxFootprint = FootprintEngine.approximateFromOhlcv(
            input.bars, input.footprint!!.settings.copy(allowOhlcvApproximation = true), FootprintMode.VOLUME, asOfMs = fx.asOfMs,
        )
        val approxFlow = OrderFlowAnalytics.analyze(approxFootprint)
        val approxDecision = AdaptiveDualHvnBigTradeStrategy.evaluate(input.copy(footprint = approxFootprint, orderFlow = approxFlow))
        assertFalse(approxDecision.action == StrategyAction.ENTER_PAPER)
        assertTrue(approxDecision.counterEvidence.any { it.contains("OHLCV approximation") || it.contains("Order-flow confirmation UNAVAILABLE") })
    }

    // ------------------------------------------------------------------ replay / backtest / ablation / walk-forward

    @Test
    fun sharedSignalCacheChangesNoResultAndBuildsEachBarOnce() {
        val ds = dataset(barCount = 34)
        val cache = InstitutionalSignalCache(ds)
        val alone = InstitutionalBacktester.runAblation(ds)
        val before = cache.contextsBuilt
        assertEquals(0L, before)
        assertEquals(alone, InstitutionalBacktester.runAblation(ds, cache = cache))
        val once = cache.contextsBuilt
        // 32 decision bars and three shortened datasets of the look-ahead guard, for seven variants together.
        assertTrue("contexts built: $once", once in 32L..32L * 4)
        InstitutionalBacktester.runVariant(ds, BacktestVariant.G_ADAPTIVE_FULL, cache = cache)
        assertEquals(once, cache.contextsBuilt)

        val walk = InstitutionalBacktester.runWalkForward(ds, trainBars = 14, testBars = 6, valueAreaGrid = listOf(68.0, 72.0))
        assertTrue(walk.folds.isNotEmpty())
        assertEquals(walk, InstitutionalBacktester.runWalkForward(ds, trainBars = 14, testBars = 6, valueAreaGrid = listOf(68.0, 72.0), cache = cache))
        // Another dataset must bring its own cache.
        assertTrue(runCatching { InstitutionalBacktester.runVariant(dataset(barCount = 34), BacktestVariant.A_PROFILE_A, cache = cache) }.isFailure)
    }

    private fun dataset(barCount: Int = 36, trades: List<TradeEvent> = emptyList(), books: List<BookSnapshot> = emptyList(), baseTime: Long = dayStart): InstitutionalReplayDataset {
        val prov = provenance(VolumeSemantics.SYNTHETIC_VOLUME)
        val bars = (0 until barCount).map { i ->
            val open = 1.10000 + Math.sin(i / 3.0) * 0.00060 + i * 0.000015
            val close = open + Math.cos(i / 2.0) * 0.00025
            val high = maxOf(open, close) + 0.00020
            val low = minOf(open, close) - 0.00020
            QuantBar(
                openTimeMs = baseTime + i * hourMs, closeTimeMs = baseTime + (i + 1) * hourMs,
                open = p5(open), high = p5(high), low = p5(low), close = p5(close),
                volume = BigDecimal.valueOf(100.0 + 30.0 * Math.sin(i / 4.0) + 50.0),
                instrument = "EURUSD", provenance = prov,
            )
        }
        val candles = bars.map { Candle(it.openTimeMs, it.open.toDouble(), it.high.toDouble(), it.low.toDouble(), it.close.toDouble(), it.volume.toDouble()) }
        val series = MarketSeries(
            symbol = "EURUSD", timeframe = Timeframe.H1, candles = candles, feedId = "synthetic-test-feed",
            feedLabel = "Synthetic test feed", isSynthetic = true, volumeSemantics = "Synthetic fixture volume",
            dataWarnings = listOf("Synthetic fixture series for tests."),
        )
        val session = SessionDefinition("test-24h", "Test 24h UTC", QuantMarketType.FOREX, "UTC", 0, 1440, allDay = true)
        return InstitutionalReplayDataset(
            series = series, symbol = "EURUSD", marketType = QuantMarketType.FOREX, quantTimeframe = QuantTimeframe.H1,
            tickSize = tick, sessionDefinition = session,
            profileConfig = ProfileConfig(valueAreaPct = 70.0, bucketTicks = 1, distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE),
            adaptiveConfig = AdaptiveProfileConfig(
                profile = ProfileConfig(valueAreaPct = 70.0, bucketTicks = 1, distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE),
                priorSessionsCount = 2, rollingWindowMs = 12 * hourMs, compositeSessionCount = 2, volatilityWindowBars = 10,
                hysteresis = HysteresisConfig(minObservations = 2, minStabilityScore = 0.3, switchMargin = 0.05, cooldownMs = 0, minBarsInCurrentSelection = 1, challengeWinsRequired = 1),
                minBarsPerCandidate = 3, maxCandidateSessionsLookback = 6,
            ),
            footprintSettings = FootprintSettingsLibrary.forMarket(QuantMarketType.FOREX, tick).copy(allowOhlcvApproximation = true),
            trades = trades, bookSnapshots = books, dataNotes = listOf("Test dataset, synthetic."),
        )
    }

    @Test
    fun replayIsPointInTimeWithHonestModeLabelsAndNoFutureLeakage() {
        val ds = dataset(60)
        val step = InstitutionalReplayEngine.replayStep(ds, 45)
        assertTrue(step.lookAheadGuard)
        assertNotNull(step.profileA)
        assertNotNull(step.footprint)
        assertTrue(step.footprint!!.approximationUsed)
        assertFalse(step.footprint!!.isTrueFootprint)
        assertEquals(SideClassificationLabel.UNAVAILABLE, step.orderFlow!!.classification)
        assertEquals(BigTradeMode.FOREX_PROXY_MODE, step.bigTrade!!.mode)
        assertFalse(step.bigTrade!!.isTrueTradeData)
        assertFalse(step.heatmap!!.historyAvailable)
        assertNull(step.dom)
        assertNotNull(step.decision)
        assertTrue(step.dataModeNotes.any { it.contains("OHLCV approximation") })
        assertTrue(step.dataModeNotes.any { it.contains("not reconstructed from candles") })
        assertTrue(step.dataModeNotes.any { it.contains("SIMULATION_MODEL") })
        // No future leakage: drastically change bars after index 45; replay step at 45 must be identical.
        val futureMutated = ds.copy(
            quantBarsOverride = ds.quantBars.mapIndexed { i, b -> if (i > 45) b.copy(open = b.open.multiply(BigDecimal(10)), high = b.high.multiply(BigDecimal(10)), low = b.low.multiply(BigDecimal(10)), close = b.close.multiply(BigDecimal(10)), volume = b.volume.multiply(BigDecimal(100))) else b },
            series = ds.series.copy(candles = ds.series.candles.mapIndexed { i, c -> if (i > 45) c.copy(open = c.open * 10, high = c.high * 10, low = c.low * 10, close = c.close * 10, volume = c.volume * 100) else c }),
        )
        val mutatedStep = InstitutionalReplayEngine.replayStep(futureMutated, 45)
        assertEquals(step.profileA!!.profileId, mutatedStep.profileA!!.profileId)
        assertEquals(step.profileA!!.poc, mutatedStep.profileA!!.poc)
        assertEquals(step.adaptiveProfile!!.state.selectedWindow, mutatedStep.adaptiveProfile!!.state.selectedWindow)
        assertEquals(step.adaptiveProfile!!.profile!!.poc, mutatedStep.adaptiveProfile!!.profile!!.poc)
        assertEquals(step.structure.overlayMarkers, mutatedStep.structure.overlayMarkers)
        assertEquals(step.decision!!.reproducibleHash, mutatedStep.decision!!.reproducibleHash)
        assertEquals(step.decision!!.action, mutatedStep.decision!!.action)
    }

    @Test
    fun sharedExecutionBacktestAblationAndWalkForwardAreHonestAndComplete() {
        val ds = dataset(36)
        val g = InstitutionalBacktester.runVariant(ds, BacktestVariant.G_ADAPTIVE_FULL)
        assertEquals("OK", g.status)
        assertTrue(g.lookAheadGuard && g.pointInTimeData)
        assertTrue(g.syntheticOnly)
        assertTrue(g.dataMode.contains("OHLCV-only"))
        assertTrue(g.limitations.any { it.contains("Synthetic fixture") })
        assertTrue(g.limitations.any { it.contains("FOREX_PROXY_MODE") || it.contains("approximation") || it.contains("trade-event") })
        assertFalse(g.configHash.isBlank())
        assertFalse(g.dataFingerprint.isBlank())
        assertNotNull(g.metrics)
        // Every trade's net PnL follows shared execution accounting.
        assertTrue(g.trades.all { kotlin.math.abs((it.grossPnl - it.totalCosts) - it.netPnl) < 1e-6 })

        val f = InstitutionalBacktester.runVariant(ds, BacktestVariant.F_FULL_FOOTPRINT_FLOW_STRUCTURE)
        assertEquals("OK", f.status)
        assertEquals(0, f.trades.size) // no genuine trades supplied, so variant F generates no fabricated signals
        assertTrue(f.limitations.any { it.contains("genuine trade-event") })

        val ablation = InstitutionalBacktester.runAblation(ds)
        assertEquals(7, ablation.rows.size)
        assertEquals(BacktestVariant.entries.toSet(), ablation.rows.map { it.variant }.toSet())
        assertEquals("INCONCLUSIVE", ablation.verdict)
        assertTrue(ablation.verdictNote.contains("INCONCLUSIVE"))
        assertTrue(ablation.warnings.any { it.contains("Synthetic") })
        val fRow = ablation.rows.first { it.variant == BacktestVariant.F_FULL_FOOTPRINT_FLOW_STRUCTURE }
        assertEquals(0, fRow.tradeCount)
        assertTrue(fRow.note.contains("No genuine trade events"))
        val dRow = ablation.rows.first { it.variant == BacktestVariant.D_BIG_TRADE_ONLY }
        assertTrue(dRow.status == "OK")

        val wf = InstitutionalBacktester.runWalkForward(
            ds, variant = BacktestVariant.A_PROFILE_A, trainBars = 10, testBars = 6, valueAreaGrid = listOf(70.0, 75.0),
        )
        assertTrue(wf.folds.isNotEmpty())
        assertTrue(wf.pointInTimeOos)
        assertEquals("INCONCLUSIVE", wf.verdict)
        assertTrue(wf.folds.all { it.testStart == it.trainEnd && it.testStart > it.trainStart })
        assertTrue(wf.folds.all { it.selectedValueAreaPct in listOf(70.0, 75.0) })
        assertTrue(wf.limitations.any { it.contains("strictly after training") })

        val insufficient = InstitutionalBacktester.runWalkForward(ds, trainBars = 500, testBars = 100)
        assertEquals("INCONCLUSIVE", insufficient.verdict)
        assertTrue(insufficient.folds.isEmpty())
    }

    @Test
    fun performanceProbeMeasuresActualRuntimeAndReportsBoundedStructures() {
        val report = InstitutionalPerformanceProbe.run(eventCount = 20_000, incrementalSteps = 300, candleCount = 300)
        println("PERF_PROBE " + report.measurements.joinToString(" | ") { "${it.name}: ops=${it.operations}, ms=${String.format(java.util.Locale.US, "%.2f", it.elapsedMs)}, opsPerSec=${String.format(java.util.Locale.US, "%.0f", it.operationsPerSecond)}" })
        assertEquals(4, report.measurements.size)
        assertTrue(report.measurements.all { it.operations > 0 && it.elapsedMs >= 0.0 && it.operationsPerSecond > 0.0 })
        assertTrue(report.footprintEventsProcessed > 0)
        assertEquals(300, report.incrementalUpdates)
        assertTrue(report.boundedStructures.size >= 4)
        assertTrue(report.optimizationNotes.size >= 3)
        assertTrue(report.disclaimer.contains("Not device"))
    }
}
