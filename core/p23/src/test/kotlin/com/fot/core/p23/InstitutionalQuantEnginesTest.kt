package com.fot.core.p23

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.quant.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class InstitutionalQuantEnginesTest {
    private val tick = BigDecimal("0.5")
    private val start = 1_797_292_800_000L

    private fun prov(
        synthetic: Boolean = true,
        volume: VolumeSemantics = VolumeSemantics.REAL_TRADE_VOLUME,
        source: SourceKind = if (synthetic) SourceKind.SYNTHETIC_FIXTURE else SourceKind.EXCHANGE_TRADE_STREAM,
        quality: QuantDataQuality = if (synthetic) QuantDataQuality.DEGRADED else QuantDataQuality.GOOD,
    ) = QuantProvenance(
        providerId = "test-provider", venue = "test-venue", feedId = "test-feed", sourceKind = source,
        isSynthetic = synthetic, volumeSemantics = volume, capturedAtMs = start, quality = quality,
        licenseLabel = "test data",
    )

    private fun trade(
        id: String, ts: Long, price: String, qty: String,
        side: AggressorSide = AggressorSide.BUY,
        seq: Long? = null,
        tradeId: String = id,
        venue: String = "test-venue",
        method: TradeClassificationMethod = if (side == AggressorSide.UNKNOWN) TradeClassificationMethod.UNKNOWN else TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG,
        estimated: Boolean = false,
        p: QuantProvenance = prov(),
    ) = TradeEvent(
        tradeId = id, sequence = seq, timestampMs = ts, price = BigDecimal(price), quantity = BigDecimal(qty),
        instrument = "TESTUSD", venue = venue, providerId = p.providerId, aggressorSide = side,
        classificationMethod = method, estimatedSide = estimated, provenance = p,
    )

    private fun bar(
        i: Int, open: String, high: String, low: String, close: String, volume: String,
        tfMs: Long = 3_600_000L, instrument: String = "EURUSD", p: QuantProvenance = prov(volume = VolumeSemantics.SYNTHETIC_VOLUME),
    ) = QuantBar(
        openTimeMs = start + i * tfMs, closeTimeMs = start + (i + 1) * tfMs,
        open = BigDecimal(open), high = BigDecimal(high), low = BigDecimal(low), close = BigDecimal(close),
        volume = BigDecimal(volume), instrument = instrument, provenance = p,
    )

    // ------------------------------------------------------------------ footprint

    @Test
    fun footprintAggregatesBidAskDeltaDedupesFiltersUnknownAndValidatesTick() {
        val settings = FootprintSettings(tickSize = tick, imbalanceRatio = BigDecimal("3.0"), minImbalanceVolume = BigDecimal("1"), minSampleSize = 1, stackedMinLevels = 3, method = ImbalanceMethod.HORIZONTAL)
        val events = listOf(
            trade("t1", start + 100, "100.0", "5", AggressorSide.BUY, seq = 1),
            trade("t2", start + 200, "100.0", "2", AggressorSide.SELL, seq = 2),
            trade("t3", start + 300, "100.5", "4", AggressorSide.BUY, seq = 3),
            trade("t4", start + 400, "100.5", "1", AggressorSide.SELL, seq = 4),
            trade("t5", start + 500, "100.0", "7", AggressorSide.UNKNOWN, seq = 5),
            trade("t1", start + 100, "100.0", "5", AggressorSide.BUY, seq = 1), // duplicate id
            trade("t6", start + 600, "100.0", "5", AggressorSide.BUY, seq = 2), // duplicate sequence
            trade("t7", start + 150, "100.2", "5", AggressorSide.BUY, seq = 6), // off tick -> invalid
            trade("t8", start + 700, "99.5", "9", AggressorSide.SELL, seq = 9), // sequence gap of 2
            trade("t9", start + 50, "100.0", "3", AggressorSide.SELL, seq = 10), // out-of-order arrival but sorted
        )
        val result = FootprintEngine.compute(events, settings, QuantTimeframe.M1, FootprintMode.BID_ASK)
        assertFalse(result.approximationUsed)
        // Phase 03 repair: fixture trades are synthetic and include an UNKNOWN side, so this is not a true footprint.
        assertFalse(result.isTrueFootprint)
        assertEquals(FootprintEngine.TRUE_FOOTPRINT_SYNTHETIC, result.trueFootprintReason)
        assertEquals(1, result.bars.size)
        assertEquals(2, result.duplicateCount)
        assertEquals(1, result.invalidCount)
        assertEquals(1, result.unknownSideCount)
        assertEquals(2, result.sequenceGapCount)
        assertTrue(result.outOfOrderCount >= 1)
        assertEquals(QuantDataQuality.DEGRADED, result.quality)
        val bar = result.bars.single()
        assertEquals("100.0", bar.pocPrice?.toPlainString())
        val l100 = bar.levels.first { it.price.compareTo(BigDecimal("100.0")) == 0 }
        assertEquals("5", l100.askVolume.toPlainString())
        assertEquals("5", l100.bidVolume.toPlainString()) // t2 bid 2 + t9 bid 3
        assertEquals("7", l100.unknownVolume.toPlainString())
        assertEquals(0, l100.delta.compareTo(BigDecimal.ZERO))
        assertTrue(l100.unknownTradeCount == 1)
        val l995 = bar.levels.first { it.price.compareTo(BigDecimal("99.5")) == 0 }
        assertEquals("9", l995.bidVolume.toPlainString())
        // total bar volume includes unknown side but delta excludes unknown
        assertEquals("31", bar.totalVolume.toPlainString()) // 5+2+4+1+7+9+3 = 31
        assertTrue(result.warnings.any { it.contains("UNKNOWN aggressor") })
        assertTrue(result.warnings.any { it.contains("sequence gap") })
    }

    @Test
    fun footprintHorizontalAndStackedImbalanceAndOhlcvFallback() {
        val settings = FootprintSettings(tickSize = tick, imbalanceRatio = BigDecimal("3.0"), minImbalanceVolume = BigDecimal("2"), minSampleSize = 1, stackedMinLevels = 3, method = ImbalanceMethod.HORIZONTAL)
        // Three consecutive ask-heavy levels (100.5, 100.0, 99.5) => stacked buy imbalance.
        val events = listOf(
            "100.5", "100.0", "99.5",
        ).flatMapIndexed { idx, price ->
            listOf(
                trade("b$idx", start + idx * 100L, price, "1", AggressorSide.SELL, seq = idx * 3L + 1),
                trade("a$idx", start + idx * 100L + 10, price, "6", AggressorSide.BUY, seq = idx * 3L + 2),
            )
        }
        val res = FootprintEngine.compute(events, settings, QuantTimeframe.M1, FootprintMode.STACKED_IMBALANCE)
        val bar = res.bars.single()
        assertTrue(bar.levels.all { it.buyImbalance && !it.sellImbalance })
        assertTrue(bar.levels.all { it.stackedBuy })
        assertTrue(bar.stackedImbalances.any { it.side == AggressorSide.BUY && it.levelCount == 3 })
        assertTrue(bar.imbalances.all { it.stacked && it.consecutiveCount >= 3 })
        assertTrue(bar.imbalances.all { it.minVolumePassed && it.samplePassed && it.ratio != null })

        // OHLCV fallback is blocked by default and explicit when enabled.
        val bars = listOf(bar(0, "100.0", "101.0", "99.5", "100.5", "100"))
        val disabled = FootprintEngine.approximateFromOhlcv(bars, settings)
        assertTrue(disabled.bars.isEmpty())
        assertTrue(disabled.warnings.any { it.contains("disabled") })
        val enabledSet = settings.copy(allowOhlcvApproximation = true)
        val approx = FootprintEngine.approximateFromOhlcv(bars, enabledSet, FootprintMode.VOLUME)
        assertTrue(approx.approximationUsed)
        assertFalse(approx.isTrueFootprint)
        assertTrue(approx.unavailableFields.contains("aggressorSide"))
        assertTrue(approx.bars.single().approximation)
        assertTrue(approx.bars.single().levels.all { it.bidVolume == BigDecimal.ZERO && it.askVolume == BigDecimal.ZERO })
    }

    @Test
    fun footprintDiagonalImbalanceAndPersistenceFailures() {
        val settings = FootprintSettings(tickSize = tick, imbalanceRatio = BigDecimal("3.0"), minImbalanceVolume = BigDecimal("2"), minSampleSize = 1, stackedMinLevels = 2, method = ImbalanceMethod.DIAGONAL_ONE_TICK)
        // Bar 1: ask at 101.0 heavy vs bid at 100.5; ask at 100.5 heavy vs bid at 100.0 => stacked buy.
        // Bar 2: trades lower and sells dominate => prior buy stack fails/reverses.
        val events1 = listOf(
            trade("x1", start + 10, "100.0", "0.5", AggressorSide.SELL, seq = 1),
            trade("x2", start + 20, "100.5", "0.5", AggressorSide.SELL, seq = 2),
            trade("x3", start + 30, "100.5", "8", AggressorSide.BUY, seq = 3),
            trade("x4", start + 40, "101.0", "8", AggressorSide.BUY, seq = 4),
        )
        val bar2Start = start + 60_000L
        val events2 = listOf(
            trade("y1", bar2Start + 10, "100.0", "9", AggressorSide.SELL, seq = 5),
            trade("y2", bar2Start + 20, "99.5", "9", AggressorSide.SELL, seq = 6),
            trade("y3", bar2Start + 30, "99.0", "9", AggressorSide.SELL, seq = 7),
        )
        val res = FootprintEngine.compute(events1 + events2, settings, QuantTimeframe.M1, FootprintMode.IMBALANCE)
        assertEquals(2, res.bars.size)
        val first = res.bars[0]
        assertTrue(first.stackedImbalances.any { it.side == AggressorSide.BUY && it.levelCount >= 2 })
        // Next bar trades below stack => failed/reversed flag on first-bar stack or imbalances.
        assertTrue(first.stackedImbalances.any { it.failed || it.reversed })
        assertTrue(first.imbalances.any { it.failed || it.reversed })
    }

    // ------------------------------------------------------------------ big trade

    @Test
    fun bigTradeAdaptiveVerifiedModeClustersAbsorptionAndExcludesUnknownSide() {
        val trades = ArrayList<TradeEvent>()
        var seq = 1L
        for (i in 0 until 25) {
            trades.add(trade("n$i", start + i * 1000L, "100.0", (1 + i % 3).toString(), if (i % 2 == 0) AggressorSide.BUY else AggressorSide.SELL, seq = seq++))
        }
        for (i in 0 until 4) {
            trades.add(trade("big$i", start + 30_000L + i * 5000L, "100.0", "100", AggressorSide.BUY, seq = seq++))
        }
        trades.add(trade("unk", start + 50_000L, "100.0", "150", AggressorSide.UNKNOWN, seq = seq++))
        val req = BigTradeRequest(
            symbol = "TESTUSD", venue = "test-venue", marketType = QuantMarketType.CRYPTO, session = "24h",
            timeframe = QuantTimeframe.M1, trades = trades, minimumSampleSize = 20, clusterGapMs = 60_000L,
            madMultiplier = BigDecimal("3.0"), percentile = 95.0, asOfMs = start + 120_000L,
        )
        val res = BigTradeEngine.compute(req)
        assertEquals(BigTradeMode.VERIFIED_TRADE_MODE, res.mode)
        // The mechanics run in VERIFIED_TRADE_MODE, but synthetic fixture provenance must not be called genuine live trade data.
        assertFalse(res.isTrueTradeData)
        assertTrue(res.warnings.any { it.contains("Synthetic") })
        assertFalse(res.proxyUsed)
        assertNotNull(res.threshold)
        assertTrue(res.threshold!!.threshold > BigDecimal("3"))
        assertEquals(4, res.events.size)
        assertTrue(res.events.all { it.side == AggressorSide.BUY && it.tradeId.startsWith("big") })
        assertEquals(1, res.metrics.unknownSideLargeCount)
        assertEquals("150", res.metrics.unclassifiedVolume.toPlainString())
        assertEquals(4, res.metrics.bigBuyCount)
        assertEquals(0, res.metrics.bigSellCount)
        assertEquals("400", res.metrics.bigBuyVolume.toPlainString())
        val cluster = res.clusters.single()
        assertTrue(cluster.isProxy.not())
        assertEquals(BigTradeInterpretation.POTENTIAL_BUY_ABSORPTION, cluster.interpretation)
        assertFalse(cluster.absorptionConfirmed)
        assertTrue(cluster.interpretationNote.contains("hypothesis", ignoreCase = true))
        assertTrue(res.warnings.any { it.contains("UNKNOWN aggressor") })
        // Synthetic provenance must not be labelled as verified live trade data.
        assertFalse(res.isTrueTradeData)
        assertTrue(res.warnings.any { it.contains("Synthetic") })
    }

    @Test
    fun bigTradeForexProxyAndCryptoOhlcvUnavailable() {
        val bars = (0 until 30).map { i ->
            val open = 1.1000 + (i % 5) * 0.0001
            val close = open + if (i % 3 == 0) 0.0002 else -0.0001
            QuantBar(
                openTimeMs = start + i * 3_600_000L, closeTimeMs = start + (i + 1) * 3_600_000L,
                open = BigDecimal.valueOf(open), high = BigDecimal.valueOf(open + 0.0003), low = BigDecimal.valueOf(open - 0.0002),
                close = BigDecimal.valueOf(close), volume = BigDecimal.valueOf(if (i == 20) 5000.0 else 1000.0 + (i % 4) * 50.0),
                instrument = "EURUSD",
                provenance = prov(volume = VolumeSemantics.BROKER_TICK_VOLUME, source = SourceKind.BROKER_OHLCV),
            )
        }
        val forex = BigTradeEngine.compute(
            BigTradeRequest("EURUSD", "broker", QuantMarketType.FOREX, "London", QuantTimeframe.H1, bars = bars, minimumSampleSize = 20, madMultiplier = BigDecimal("3.0")),
        )
        assertEquals(BigTradeMode.FOREX_PROXY_MODE, forex.mode)
        assertTrue(forex.proxyUsed)
        assertTrue(forex.events.isEmpty())
        assertFalse(forex.isTrueTradeData)
        assertTrue(forex.clusters.isNotEmpty())
        assertTrue(forex.clusters.all { it.isProxy })
        assertTrue(forex.warnings.any { it.contains("FOREX_PROXY_MODE") && it.contains("not", ignoreCase = true) })
        assertTrue(forex.warnings.any { it.contains("tick volume") })

        val crypto = BigTradeEngine.compute(
            BigTradeRequest("BTCUSD", "exchange", QuantMarketType.CRYPTO, "24h", QuantTimeframe.H1, bars = bars, minimumSampleSize = 20),
        )
        assertEquals(BigTradeMode.UNAVAILABLE_MODE, crypto.mode)
        assertTrue(crypto.events.isEmpty())
        assertTrue(crypto.clusters.isEmpty())
        assertFalse(crypto.isTrueTradeData)
        assertTrue(crypto.warnings.any { it.contains("not trade data") || it.contains("unavailable") })

        val empty = BigTradeEngine.compute(BigTradeRequest("EURUSD", "broker", QuantMarketType.FOREX, "London", QuantTimeframe.H1))
        assertEquals(BigTradeMode.UNAVAILABLE_MODE, empty.mode)
    }

    // ------------------------------------------------------------------ order flow

    @Test
    fun laterBarsNeverChangeTheMarksOfEarlierBars() {
        val settings = FootprintSettings(tickSize = tick, imbalanceRatio = BigDecimal("3.0"), minImbalanceVolume = BigDecimal("1"), minSampleSize = 1, method = ImbalanceMethod.HORIZONTAL)
        val random = java.util.Random(5)
        var price = 2_000
        var seq = 1L
        // The volume grows, so a limit from the whole window would take the marks of the first bars away.
        val events = (0 until 90).flatMap { b ->
            List(6) { k ->
                price += random.nextInt(7) - 3
                trade("r$b-$k", start + b * 60_000L + 10L * (k + 1), BigDecimal(price).multiply(tick).toPlainString(), "${1 + b + random.nextInt(60)}", if (random.nextBoolean()) AggressorSide.BUY else AggressorSide.SELL, seq = seq++)
            }
        }
        fun marks(bars: Int): List<List<Any>> {
            val end = start + bars * 60_000L
            val r = OrderFlowAnalytics.analyze(FootprintEngine.compute(events.filter { it.timestampMs < end }, settings, QuantTimeframe.M1, FootprintMode.COMBINED, asOfMs = end), OrderFlowConfig(absorptionProgressBps = 40.0))
            return listOf(r.absorptionEvents, r.exhaustionEvents, r.failedAuctions)
        }
        val all = marks(90)
        assertTrue(all.toString(), all.all { it.size >= 3 })
        for (bars in listOf(20, 45, 70)) {
            val end = start + bars * 60_000L
            val early = all.map { kind -> kind.filter { (if (it is AbsorptionEvent) it.barStartMs else (it as FlowHypothesis).barStartMs) < end } }
            assertEquals(early, marks(bars))
        }
        assertTrue("the measured result stands next to the mark", (all[1].first() as FlowHypothesis).counterEvidence.contains(OrderFlowAnalytics.REVERSAL_TEST))
    }

    @Test
    fun orderFlowCvdEstimatedLabelsAndAbsorptionRequiresIndependentEvidence() {
        val settings = FootprintSettings(tickSize = tick, imbalanceRatio = BigDecimal("3.0"), minImbalanceVolume = BigDecimal("1"), minSampleSize = 1, method = ImbalanceMethod.HORIZONTAL)
        val events = ArrayList<TradeEvent>()
        var seq = 1L
        // 11 normal bars in first UTC hour, then 1 high-volume tiny-progress absorption bar.
        for (b in 0 until 11) {
            val t = start + b * 60_000L
            events.add(trade("n$b", t + 10, "100.0", "5", AggressorSide.BUY, seq = seq++))
            events.add(trade("m$b", t + 20, "100.0", "1", AggressorSide.SELL, seq = seq++))
        }
        val absorbTs = start + 11 * 60_000L
        events.add(trade("abs1", absorbTs + 10, "100.0", "500", AggressorSide.BUY, seq = seq++))
        events.add(trade("abs2", absorbTs + 20, "100.0", "400", AggressorSide.BUY, seq = seq++))
        events.add(trade("abs3", absorbTs + 30, "100.0", "10", AggressorSide.SELL, seq = seq++))
        val fp = FootprintEngine.compute(events, settings, QuantTimeframe.M1, FootprintMode.COMBINED, asOfMs = absorbTs + 60_000L)
        assertEquals(QuantDataQuality.GOOD, fp.quality)
        val report = OrderFlowAnalytics.analyze(
            fp, OrderFlowConfig(minObservations = 10, activityPercentile = 80.0, absorptionProgressBps = 5.0),
        )
        assertEquals(SideClassificationLabel.PROVIDER_VERIFIED, report.classification)
        assertFalse(report.isProxy)
        assertEquals(fp.bars.size, report.cvd.points.size)
        assertTrue(report.cvd.points.last().cumulativeDelta > BigDecimal.ZERO)
        assertTrue(report.aggression.netDelta > BigDecimal.ZERO)
        val absorb = report.absorptionEvents.singleOrNull { it.barStartMs == absorbTs }
        assertNotNull(absorb)
        assertEquals(AggressorSide.BUY, absorb!!.kind)
        assertEquals(FlowHypothesisStatus.HYPOTHESIS, absorb.status)
        assertFalse(absorb.status == FlowHypothesisStatus.CONFIRMED)
        assertTrue(absorb.counterEvidence.any { it.contains("No independent") })

        val confirmed = OrderFlowAnalytics.analyze(
            fp, OrderFlowConfig(minObservations = 10, activityPercentile = 80.0, absorptionProgressBps = 5.0),
            mapOf(absorbTs to AbsorptionIndependentEvidence(true, "book-ref-1", "Bid depth replenished at 100.0 while buys hit asks.")),
        ).absorptionEvents.single { it.barStartMs == absorbTs }
        assertEquals(FlowHypothesisStatus.CONFIRMED, confirmed.status)
        assertEquals("book-ref-1", confirmed.independentEvidenceRef)

        // Unknown aggressor sides are kept separate and classification is degraded, never assigned to buy/sell.
        val unknownEvents = listOf(trade("u1", start + 10, "100.0", "3", AggressorSide.UNKNOWN), trade("u2", start + 20, "100.0", "2", AggressorSide.BUY))
        val ufp = FootprintEngine.compute(unknownEvents, settings, QuantTimeframe.M1)
        val urep = OrderFlowAnalytics.analyze(ufp)
        assertEquals(SideClassificationLabel.ESTIMATED, urep.classification)
        assertTrue(urep.isProxy)
        assertEquals("3", urep.aggression.unknownVolume.toPlainString())
        assertEquals("2", urep.aggression.buyVolume.toPlainString())

        // OHLCV approximation => delta/CVD UNAVAILABLE, no fabricated flow.
        val approx = FootprintEngine.approximateFromOhlcv(
            listOf(bar(0, "100.0", "100.5", "99.5", "100.0", "50")),
            settings.copy(allowOhlcvApproximation = true), FootprintMode.VOLUME,
        )
        val arep = OrderFlowAnalytics.analyze(approx)
        assertEquals(SideClassificationLabel.UNAVAILABLE, arep.classification)
        assertTrue(arep.cvd.points.isEmpty())
        assertEquals(BigDecimal.ZERO, arep.aggression.netDelta)
        assertTrue(arep.absorptionEvents.isEmpty())
        assertTrue(arep.warnings.any { it.contains("OHLCV approximation") })
    }

    // ------------------------------------------------------------------ DOM / heatmap / T&S

    private fun book(ts: Long, bids: List<Pair<String, String>>, asks: List<Pair<String, String>>, sync: BookSyncState = BookSyncState.SYNCHRONIZED, complete: Boolean = true, seq: Long? = 1L) =
        BookSnapshot(
            symbol = "BTCUSD", venue = "venue", providerId = "provider", timestampMs = ts,
            bids = bids.map { BookLevel(BigDecimal(it.first), BigDecimal(it.second)) },
            asks = asks.map { BookLevel(BigDecimal(it.first), BigDecimal(it.second)) },
            sequence = seq, syncState = sync, isCompleteSnapshot = complete, provenance = prov(),
        )

    @Test
    fun domRejectsUnavailableBooksAndNeverFabricatesDepth() {
        val cfg = DomConfig(maxLevels = 3, tickSize = BigDecimal("0.5"), maxStalenessMs = 1000L)
        val nullDom = DomAnalyticsEngine.analyze(null, cfg, start)
        assertFalse(nullDom.available)
        assertTrue(nullDom.bids.isEmpty() && nullDom.asks.isEmpty())
        assertNull(nullDom.bestBid)

        val stale = book(start - 5000L, listOf("100.0" to "2"), listOf("100.5" to "3"))
        val staleDom = DomAnalyticsEngine.analyze(stale, cfg, start)
        assertFalse(staleDom.available)
        assertTrue(staleDom.isStale)
        assertTrue(staleDom.reason!!.contains("stale"))

        val desync = book(start, listOf("100.0" to "2"), listOf("100.5" to "3"), sync = BookSyncState.DESYNCHRONIZED)
        assertFalse(DomAnalyticsEngine.analyze(desync, cfg, start).available)

        val incomplete = book(start, listOf("100.0" to "2"), listOf("100.5" to "3"), complete = false)
        assertFalse(DomAnalyticsEngine.analyze(incomplete, cfg, start).available)

        val crossed = book(start, listOf("101.0" to "2"), listOf("100.5" to "3"))
        val crossedDom = DomAnalyticsEngine.analyze(crossed, cfg, start)
        assertFalse(crossedDom.available)
        assertTrue(crossedDom.reason!!.contains("Crossed"))

        val valid = book(start, listOf("100.5" to "1", "100.0" to "2", "99.5" to "1"), listOf("101.0" to "2", "101.5" to "1", "102.0" to "1"))
        val dom = DomAnalyticsEngine.analyze(valid, cfg, start + 100)
        assertTrue(dom.available)
        assertTrue(dom.isObservedBook)
        assertEquals("100.5", dom.bestBid!!.toPlainString())
        assertEquals("101.0", dom.bestAsk!!.toPlainString())
        assertEquals("0.5", dom.spread!!.toPlainString())
        assertEquals(3, dom.bids.size)
        assertEquals(3, dom.asks.size)
        assertEquals("4", dom.totalBidDepth.toPlainString())
        assertEquals("4", dom.totalAskDepth.toPlainString())
        assertEquals(0.0, dom.depthImbalance!!, 1e-9)
        assertTrue(dom.bids.first().depthPct > 0.0 && dom.bids.last().depthPct == 1.0)

        // Tracker clears on desync and recovers only on synchronized snapshot.
        val tracker = DomBookTracker(cfg)
        assertTrue(tracker.update(valid, start + 100).available)
        val lost = tracker.update(valid.copy(syncState = BookSyncState.DESYNCHRONIZED, timestampMs = start + 200), start + 200)
        assertFalse(lost.available)
        assertTrue(lost.bids.isEmpty())
        assertEquals(1, tracker.recoveryCount)
        val recovered = tracker.update(valid.copy(timestampMs = start + 300, sequence = 2), start + 300)
        assertTrue(recovered.available)
        assertTrue(recovered.recoveryNote!!.contains("recovery completed"))
    }

    @Test
    fun liquidityHeatmapRequiresCapturedBookEventsAndFlagsHypotheses() {
        val empty = LiquidityHeatmapEngine.build(emptyList())
        assertFalse(empty.historyAvailable)
        assertTrue(empty.frames.isEmpty())
        assertTrue(empty.historyNote.contains("not reconstructed from candles"))

        val snaps = (0 until 4).map { i ->
            book(start + i * 1000L, listOf("100.0" to (100 + i).toString(), "99.5" to "1"), listOf("100.5" to (1 + i).toString(), "101.0" to "2"), seq = i.toLong() + 1)
        }
        val trades = listOf(trade("s1", start + 2500L, "99.5", "5", AggressorSide.SELL, seq = 1))
        val heat = LiquidityHeatmapEngine.build(snaps, trades, HeatmapConfig(maxLevels = 10, tickSize = BigDecimal("0.5"), wallPercentile = 50.0, wallMinFrames = 2))
        assertTrue(heat.historyAvailable)
        assertEquals(4, heat.frames.size)
        assertTrue(heat.observedBookEventsOnly)
        assertTrue(heat.frames.all { it.isObservedBookEvent })
        val wall = heat.wallHypotheses.first { it.price.compareTo(BigDecimal("100.0")) == 0 }
        assertEquals(AggressorSide.BUY, wall.side)
        assertEquals(FlowHypothesisStatus.HYPOTHESIS, wall.status)
        assertTrue(wall.persistenceFrames >= 2)
        assertTrue(heat.sweeps.isNotEmpty())
        assertTrue(heat.changes.isNotEmpty())
        assertNotNull(heat.migration)
    }

    @Test
    fun timeSalesSupportsFilteringSearchPauseBoundedBufferAndBigTradeMarkers() {
        val feed = TimeSalesFeed(maxRows = 5, maxPausedBuffer = 10)
        val events = listOf(
            trade("a1", start + 1, "100.0", "1", AggressorSide.BUY, venue = "venueA"),
            trade("a2", start + 2, "100.5", "10", AggressorSide.SELL, venue = "venueA"),
            trade("a3", start + 3, "101.0", "2", AggressorSide.UNKNOWN, venue = "venueB"),
            trade("a1", start + 1, "100.0", "1", AggressorSide.BUY, venue = "venueA"), // duplicate
        )
        feed.setBigTradeIds(setOf("test-provider|venueA|a2"))
        val first = feed.ingest(events, start + 10)
        assertEquals(3, first.rows.size)
        assertEquals(3L, first.totalTradesSeen)
        assertTrue(first.rows.first { it.tradeId == "a2" }.isBigTrade)
        assertTrue(first.rows.first { it.tradeId == "a3" }.classificationMethod == TradeClassificationMethod.UNKNOWN)

        feed.setFilter(TimeSalesFilter(minSize = BigDecimal("2")))
        assertEquals(2, feed.snapshot(start + 10).rows.size)
        feed.setFilter(TimeSalesFilter(side = AggressorSide.SELL))
        assertEquals(1, feed.snapshot(start + 10).rows.size)
        feed.setFilter(TimeSalesFilter(search = "venueB"))
        assertEquals(1, feed.snapshot(start + 10).rows.size)
        feed.setFilter(TimeSalesFilter(bigTradesOnly = true))
        assertEquals(1, feed.snapshot(start + 10).rows.size)
        feed.setFilter(TimeSalesFilter())

        feed.pause()
        val paused = feed.ingest((1..7).map { trade("p$it", start + 100 + it, "102.0", "1", AggressorSide.BUY) }, start + 200)
        assertTrue(paused.paused)
        assertTrue(paused.rows.none { it.tradeId.startsWith("p") })
        assertEquals(7, paused.bufferedWhilePaused)
        feed.setAutoScroll(false)
        assertFalse(feed.snapshot(start + 200).autoScroll)
        feed.resume()
        val resumed = feed.snapshot(start + 210)
        assertFalse(resumed.paused)
        assertTrue(resumed.rows.any { it.tradeId.startsWith("p") })
        assertTrue(resumed.totalBuffered <= 5) // bounded displayed rows
    }

    // ------------------------------------------------------------------ market structure

    @Test
    fun marketStructureReusesSmcAdapterWithoutRepainting() {
        // Up-trending then breaking structure candles.
        val candles = ArrayList<Candle>()
        var price = 100.0
        for (i in 0 until 60) {
            val drift = if (i < 30) 0.6 else if (i < 45) -0.2 else 0.8
            val open = price
            val close = price + drift + Math.sin(i / 2.0) * 0.25
            val high = maxOf(open, close) + 0.4 + (i % 3) * 0.05
            val low = minOf(open, close) - 0.4 - (i % 2) * 0.05
            candles.add(Candle(start + i * 3_600_000L, open, high, low, close, 100.0 + i))
            price = close
        }
        val snap55 = MarketStructureAdapter.snapshot(candles, "TEST", "1H", asOfIndex = 55)
        val full = MarketStructureAdapter.snapshot(candles, "TEST", "1H", asOfIndex = 55)
        val prefixOnly = MarketStructureAdapter.snapshot(candles.take(56), "TEST", "1H")
        assertEquals(55, snap55.asOfIndex)
        assertEquals(56, snap55.barCount)
        assertEquals(snap55.overlayMarkers, prefixOnly.overlayMarkers)
        assertEquals(snap55.events, prefixOnly.events)
        assertTrue(snap55.overlayMarkers.all { it.confirmedAtIndex <= 55 && it.index <= 55 })
        assertTrue(snap55.events.all { it.toIndex <= 55 })
        val earlier = MarketStructureAdapter.snapshot(candles, "TEST", "1H", asOfIndex = 40)
        assertTrue(earlier.events.all { it.toIndex <= 40 })
        assertTrue(earlier.overlayMarkers.all { it.confirmedAtIndex <= 40 })
        // Events before bar 40 are unchanged when later bars exist (no repainting of confirmed history).
        val earlierFromPrefix = MarketStructureAdapter.snapshot(candles.take(41), "TEST", "1H")
        assertEquals(earlier.events, earlierFromPrefix.events)
        assertTrue(snap55.note.contains("no future data", ignoreCase = true))
    }

    // ------------------------------------------------------------------ session DST

    @Test
    fun sessionCalendarHandlesCrypto24hAndForexDstTransitions() {
        val crypto = SessionCalendar.CRYPTO_UTC_24H
        val w = SessionCalendar.windowAt(crypto, Instant.parse("2026-06-15T10:00:00Z").toEpochMilli())!!
        assertEquals(Instant.parse("2026-06-15T00:00:00Z").toEpochMilli(), w.startMs)
        assertEquals(Instant.parse("2026-06-16T00:00:00Z").toEpochMilli(), w.endMs)
        assertEquals(QuantMarketType.CRYPTO, crypto.market)
        assertTrue(SessionCalendar.defaultsFor(QuantMarketType.CRYPTO).single() == crypto)
        assertTrue(SessionCalendar.defaultsFor(QuantMarketType.FOREX).size == 4)
        assertTrue(SessionCalendar.defaultsFor(QuantMarketType.FOREX).all { it.market == QuantMarketType.FOREX && !it.allDay })

        // US DST starts 2026-03-08 (08:00 local = 12:00 UTC), ends 2026-11-01 (08:00 local = 13:00 UTC).
        val ny = SessionCalendar.FOREX_NEW_YORK
        val spring = SessionCalendar.windowAt(ny, Instant.parse("2026-03-09T13:00:00Z").toEpochMilli())!!
        assertEquals(Instant.parse("2026-03-09T12:00:00Z").toEpochMilli(), spring.startMs)
        assertEquals(Instant.parse("2026-03-09T21:00:00Z").toEpochMilli(), spring.endMs)
        val winter = SessionCalendar.windowAt(ny, Instant.parse("2026-03-06T13:30:00Z").toEpochMilli())!!
        assertEquals(Instant.parse("2026-03-06T13:00:00Z").toEpochMilli(), winter.startMs)
        assertEquals(Instant.parse("2026-03-06T22:00:00Z").toEpochMilli(), winter.endMs)
        val fall = SessionCalendar.windowAt(ny, Instant.parse("2026-11-02T14:00:00Z").toEpochMilli())!!
        assertEquals(Instant.parse("2026-11-02T13:00:00Z").toEpochMilli(), fall.startMs)
        assertEquals(Instant.parse("2026-11-02T22:00:00Z").toEpochMilli(), fall.endMs)
        // London is already GMT on 2026-03-09 (08:00 GMT = 08:00 UTC).
        val london = SessionCalendar.FOREX_LONDON
        val londonSpring = SessionCalendar.windowAt(london, Instant.parse("2026-03-09T09:00:00Z").toEpochMilli())!!
        assertEquals(Instant.parse("2026-03-09T08:00:00Z").toEpochMilli(), londonSpring.startMs)
        // Weekend is closed for Forex definition.
        assertNull(SessionCalendar.windowAt(ny, Instant.parse("2026-03-07T15:00:00Z").toEpochMilli()))
        val latest = SessionCalendar.latestWindowAtOrBefore(ny, Instant.parse("2026-03-07T15:00:00Z").toEpochMilli())
        assertNotNull(latest)
        assertTrue(latest!!.endMs <= Instant.parse("2026-03-07T15:00:00Z").toEpochMilli())
    }

    // ------------------------------------------------------------------ templates

    @Test
    fun institutionalTemplatesCoverSelectedProfilesMarketsAndPreserveUserOverlayConfig() {
        val templates = InstitutionalTemplates.catalog()
        assertEquals(6, templates.size)
        assertTrue(templates.all { it.name.startsWith(InstitutionalTemplates.FAMILY_NAME) })
        assertTrue(templates.all { it.executionMode == "RESEARCH_AND_PAPER_ONLY" })
        assertTrue(templates.any { it.id.contains("crypto-full") && it.profilePreset == "Balanced" })
        assertTrue(templates.any { it.id.contains("crypto-conservative") && it.profilePreset == "Conservative" })
        assertTrue(templates.any { it.id.contains("forex-full") })
        assertTrue(templates.any { it.id.contains("forex-proxy") && it.profilePreset == "Proxy" && it.expectedBigTradeMode == BigTradeMode.FOREX_PROXY_MODE })
        assertTrue(templates.any { it.id.contains("balanced") && it.profilePreset == "Balanced" })
        assertTrue(templates.any { it.id.contains("research") && it.profilePreset == "Research" })
        assertEquals(10, InstitutionalWorkspace.entries.size)
        assertEquals(
            setOf("Trading Focus", "Footprint", "Order Flow", "Volume Profile", "Big Trade", "Liquidity", "Master Trader", "Strategy Research", "Replay", "Paper Trading"),
            InstitutionalWorkspace.entries.map { it.label }.toSet(),
        )
        val t = InstitutionalTemplates.defaultFor(QuantMarketType.CRYPTO)
        val overlayIds = t.overlays.map { it.layerId }.toSet()
        assertTrue(overlayIds.containsAll(setOf("candles", "footprint", "dual_hvn", "big_trade", "liquidity_heatmap", "market_structure", "cvd_vwap", "poc_value", "session_levels", "drawings")))
        assertTrue(t.overlays.all { it.opacity in 0f..1f && it.thicknessDp > 0f && it.settings.isNotEmpty() })
        val user = t.overlays.map { o -> if (o.layerId == "dual_hvn") o.copy(enabled = false, opacity = 0.33f, colorHex = "#123456", thicknessDp = 2.5f, presetId = "my-preset") else o }
        val merged = InstitutionalTemplates.applyToOverlays(t, user)
        val dual = merged.first { it.layerId == "dual_hvn" }
        assertFalse(dual.enabled)
        assertEquals(0.33f, dual.opacity, 0.0001f)
        assertEquals("#123456", dual.colorHex)
        assertEquals(2.5f, dual.thicknessDp, 0.0001f)
        assertEquals("my-preset", dual.presetId)
        // Resetting with null current restores preset defaults without mutating catalog.
        val reset = InstitutionalTemplates.applyToOverlays(t, null).first { it.layerId == "dual_hvn" }
        assertTrue(reset.enabled)
        assertEquals("#D4AF37", reset.colorHex)
        assertEquals(QuantMarketType.FOREX, templates.first { it.id.contains("forex") }.market)
        assertTrue(templates.first { it.id.contains("forex-full") }.sessionDefinition.zoneId == "Europe/London")
        assertTrue(templates.first { it.id.contains("crypto-full") }.sessionDefinition.allDay)
    }
}
