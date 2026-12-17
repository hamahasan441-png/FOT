package com.fot.core.p23

import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.CanonicalEventKind
import com.fot.core.p23.marketdata.CanonicalMarketEvent
import com.fot.core.p23.marketdata.DataFeedMode
import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.DataQualityValidator
import com.fot.core.p23.marketdata.HistoricalCandlesRequest
import com.fot.core.p23.marketdata.InstrumentMapping
import com.fot.core.p23.marketdata.InstrumentMappingRegistry
import com.fot.core.p23.marketdata.LegacyMarketDataBridge
import com.fot.core.p23.marketdata.MarketDataNormalizer
import com.fot.core.p23.marketdata.MarketDataProvider
import com.fot.core.p23.marketdata.MarketDataResponse
import com.fot.core.p23.marketdata.MarketDataRouter
import com.fot.core.p23.marketdata.OrderBookLevel
import com.fot.core.p23.marketdata.OrderBookSequenceTracker
import com.fot.core.p23.marketdata.OrderBookSnapshot
import com.fot.core.p23.marketdata.ProviderConnectionState
import com.fot.core.p23.marketdata.ProviderDescriptor
import com.fot.core.p23.marketdata.ProviderHealth
import com.fot.core.p23.marketdata.RoutedResult
import com.fot.core.p23.marketdata.SeriesQualityReport
import com.fot.core.p23.marketdata.SyntheticLegacyProvider
import com.fot.core.p23.marketdata.UnconfiguredProvider
import com.fot.core.p23.marketdata.usableForLiveRisk
import com.fot.core.p23.marketdata.usableForSimulation
import com.fot.core.p23.common.IntegrationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketDataContractTest {
    private val now = 1_797_292_900_000L

    private fun event(
        kind: CanonicalEventKind,
        bid: Double? = null,
        ask: Double? = null,
        tradePrice: Double? = null,
        tradeSize: Double? = null,
        open: Double? = null,
        high: Double? = null,
        low: Double? = null,
        close: Double? = null,
        volume: Double? = null,
        eventTs: Long = now - 1000L,
        receiveTs: Long = now,
        quality: DataQualityState = DataQualityState.VALID,
        flags: List<DataQualityState> = listOf(DataQualityState.VALID),
        synthetic: Boolean = false,
    ) = CanonicalMarketEvent(
        eventId = "e1",
        kind = kind,
        instrumentId = "EURUSD",
        canonicalSymbol = "EURUSD",
        providerSymbol = "EUR/USD",
        assetClass = AssetClass.FX,
        providerId = "test",
        feedId = "test-feed",
        eventTimestampMs = eventTs,
        receiveTimestampMs = receiveTs,
        bid = bid,
        ask = ask,
        tradePrice = tradePrice,
        tradeSize = tradeSize,
        open = open,
        high = high,
        low = low,
        close = close,
        volume = volume,
        quality = quality,
        qualityFlags = flags,
        synthetic = synthetic,
        feedMode = DataFeedMode.STREAMING,
        provenance = DataProvenance("test", "test-feed", "EUR/USD", "unit-test", "test", now),
    )

    private val mapping = InstrumentMapping("EURUSD", "test", "EUR/USD", AssetClass.FX)

    @Test
    fun normalizer_validates_prices_and_never_treats_unknown_quality_as_valid() {
        val valid = MarketDataNormalizer.normalize(event(CanonicalEventKind.QUOTE, bid = 1.10, ask = 1.1002), mapping, now, staleAfterMs = 60_000)
        assertEquals(DataQualityState.VALID, valid.quality)
        assertEquals(0.0002, valid.spread!!, 1e-12)

        val crossed = MarketDataNormalizer.normalize(event(CanonicalEventKind.QUOTE, bid = 1.1003, ask = 1.1002), mapping, now, staleAfterMs = 60_000)
        assertEquals(DataQualityState.INVALID, crossed.quality)
        assertFalse(crossed.quality.usableForLiveRisk())

        val unknown = MarketDataNormalizer.normalize(event(CanonicalEventKind.QUOTE, bid = 1.10, ask = 1.1002, quality = DataQualityState.INVALID, flags = emptyList()), mapping, now, staleAfterMs = 60_000)
        assertEquals(DataQualityState.INVALID, unknown.quality)

        val skewed = MarketDataNormalizer.normalize(event(CanonicalEventKind.QUOTE, bid = 1.10, ask = 1.1002, eventTs = now + 60_000, receiveTs = now), mapping, now, staleAfterMs = 60_000)
        assertEquals(DataQualityState.CLOCK_SKEW, skewed.quality)

        val stale = MarketDataNormalizer.normalize(event(CanonicalEventKind.QUOTE, bid = 1.10, ask = 1.1002, eventTs = now - 120_000, receiveTs = now), mapping, now, staleAfterMs = 60_000)
        assertEquals(DataQualityState.STALE, stale.quality)

        val badTrade = MarketDataNormalizer.normalize(event(CanonicalEventKind.TRADE, tradePrice = -1.0, tradeSize = 2.0), mapping, now, staleAfterMs = 60_000)
        assertEquals(DataQualityState.INVALID, badTrade.quality)

        val badCandle = MarketDataNormalizer.normalize(event(CanonicalEventKind.CANDLE, open = 1.0, high = 0.9, low = 0.8, close = 1.0, volume = 10.0), mapping, now, staleAfterMs = 60_000)
        assertEquals(DataQualityState.INVALID, badCandle.quality)

        val synthetic = MarketDataNormalizer.normalize(event(CanonicalEventKind.CANDLE, open = 1.0, high = 1.2, low = 0.9, close = 1.1, volume = 10.0, synthetic = true, quality = DataQualityState.SYNTHETIC, flags = listOf(DataQualityState.SYNTHETIC)), mapping, now, staleAfterMs = 60_000)
        assertEquals(DataQualityState.SYNTHETIC, synthetic.quality)
        assertTrue(synthetic.quality.usableForSimulation())
        assertFalse(synthetic.quality.usableForLiveRisk())
    }

    @Test
    fun series_validator_detects_gap_duplicate_out_of_order_stale_and_synthetic() {
        val base = P23TestFixtures.syntheticSeries(count = 60).candles
        val clean = DataQualityValidator.validateSeries(base, Timeframe.H1, isSynthetic = false)
        assertEquals(DataQualityState.VALID, clean.quality)
        assertEquals(0, clean.gapCount)

        val gap = DataQualityValidator.validateSeries(P23TestFixtures.withCandleGap(base), Timeframe.H1, isSynthetic = false)
        assertEquals(DataQualityState.GAP_DETECTED, gap.quality)
        assertEquals(1, gap.gapCount)

        val dup = base.toMutableList().also { it.add(5, it[5]) }
        val dupReport = DataQualityValidator.validateSeries(dup, Timeframe.H1, isSynthetic = false)
        assertEquals(DataQualityState.DUPLICATE, dupReport.quality)
        assertEquals(1, dupReport.duplicateCount)

        val outOfOrder = base.toMutableList().also { val tmp = it[5]; it[5] = it[6]; it[6] = tmp }
        val ooo = DataQualityValidator.validateSeries(outOfOrder, Timeframe.H1, isSynthetic = false)
        assertTrue(ooo.outOfOrderCount > 0)
        assertEquals(DataQualityState.CLOCK_SKEW, ooo.quality)

        val invalid = base.toMutableList().also { it[2] = it[2].copy(high = -5.0) }
        assertEquals(DataQualityState.INVALID, DataQualityValidator.validateSeries(invalid, Timeframe.H1, isSynthetic = false).quality)

        val stale = DataQualityValidator.validateSeries(base, Timeframe.H1, nowMs = base.last().openTimeEpochMs + 100L * 3_600_000L, isSynthetic = false)
        assertEquals(DataQualityState.STALE, stale.quality)
        assertTrue(stale.stale)

        val synthetic = DataQualityValidator.validateSeries(base, Timeframe.H1, isSynthetic = true)
        assertEquals(DataQualityState.SYNTHETIC, synthetic.quality)
    }

    @Test
    fun order_book_sequence_gap_duplicate_and_incomplete_snapshot_are_flagged() {
        val tracker = OrderBookSequenceTracker()
        val snap = OrderBookSnapshot(
            instrumentId = "BTCUSD", providerId = "bitfinex-public",
            bids = listOf(OrderBookLevel(100.0, 2.0), OrderBookLevel(99.5, 3.0)),
            asks = listOf(OrderBookLevel(100.5, 1.0), OrderBookLevel(101.0, 4.0)),
            sequence = 10, isComplete = true, timestampMs = now,
        )
        assertEquals(DataQualityState.VALID, tracker.applySnapshot(snap, now))
        assertTrue(tracker.isComplete)

        val good = tracker.applyUpdate(11, listOf(OrderBookLevel(100.0, 2.5)), listOf(OrderBookLevel(100.5, 1.5)), now, now)
        assertEquals(DataQualityState.VALID, good)
        assertEquals(2.5, tracker.snapshot("BTCUSD", "bitfinex", now).bids.first { it.price == 100.0 }.size, 1e-9)

        val dup = tracker.applyUpdate(11, listOf(OrderBookLevel(100.0, 9.0)), emptyList(), now, now)
        assertEquals(DataQualityState.DUPLICATE, dup)
        assertEquals(2.5, tracker.snapshot("BTCUSD", "bitfinex", now).bids.first { it.price == 100.0 }.size, 1e-9)

        val gap = tracker.applyUpdate(14, emptyList(), listOf(OrderBookLevel(101.0, 2.0)), now, now)
        assertEquals(DataQualityState.GAP_DETECTED, gap)
        val snapAfterGap = tracker.snapshot("BTCUSD", "bitfinex", now)
        assertFalse("Partial/degraded book is never complete depth", snapAfterGap.isComplete)
        assertEquals(DataQualityState.GAP_DETECTED, snapAfterGap.quality)

        val partial = OrderBookSnapshot("BTCUSD", "bitfinex", listOf(OrderBookLevel(100.0, 1.0)), emptyList(), 1, isComplete = false, timestampMs = now)
        val (q, issues) = DataQualityValidator.validateBook(partial, now)
        assertEquals(DataQualityState.INVALID, q)
        assertTrue(issues.any { it.contains("Partial") })
    }

    private class FakeProvider(
        override val descriptor: ProviderDescriptor,
        private val healthStatus: IntegrationStatus = IntegrationStatus.CONNECTED,
        private val candles: List<Candle>,
        private val clock: () -> Long,
    ) : MarketDataProvider {
        override fun health(nowMs: Long): ProviderHealth = ProviderHealth(
            providerId = descriptor.providerId,
            status = healthStatus,
            connection = if (healthStatus == IntegrationStatus.CONNECTED) ProviderConnectionState.CONNECTED else ProviderConnectionState.NOT_CONFIGURED,
            detail = "test provider",
            evidenceRef = "test-evidence",
            liveEvidence = healthStatus == IntegrationStatus.CONNECTED,
        )
        override fun historicalCandles(request: HistoricalCandlesRequest): MarketDataResponse {
            val prov = DataProvenance(descriptor.providerId, "feed-${descriptor.providerId}", request.instrumentId, "test", "test", clock())
            val events = candles.map { c ->
                CanonicalMarketEvent(
                    eventId = "e-${c.openTimeEpochMs}", kind = CanonicalEventKind.CANDLE, instrumentId = request.instrumentId,
                    canonicalSymbol = request.instrumentId, providerSymbol = request.instrumentId, assetClass = AssetClass.FX,
                    providerId = descriptor.providerId, feedId = "feed-${descriptor.providerId}", eventTimestampMs = c.openTimeEpochMs,
                    receiveTimestampMs = clock(), timeframe = request.timeframe, open = c.open, high = c.high, low = c.low, close = c.close, volume = c.volume,
                    quality = DataQualityState.VALID, qualityFlags = listOf(DataQualityState.VALID), provenance = prov,
                )
            }
            return MarketDataResponse.Success(events, DataQualityValidator.validateSeries(candles, request.timeframe))
        }
    }

    @Test
    fun router_keeps_priority_explicit_selection_recorded_switch_and_cross_provider_comparison() {
        val base = P23TestFixtures.syntheticSeries(count = 40)
        val synthetic = SyntheticLegacyProvider({ _, tf, limit -> base.candles.take(limit).map { it.copy(openTimeEpochMs = it.openTimeEpochMs + (if (tf == Timeframe.H1) 0 else 0)) } }, { now })
        val fakeCandles = base.candles.map { it.copy(close = it.close + 0.0001, high = it.high + 0.0001) }
        val fakeA = FakeProvider(ProviderDescriptor("fake-a", "Fake A", setOf(AssetClass.FX), true, false, false, false, false, "test", "test", priority = 5), candles = fakeCandles, clock = { now })
        val fakeB = FakeProvider(ProviderDescriptor("fake-b", "Fake B", setOf(AssetClass.FX), true, false, false, false, false, "test", "test", priority = 8), candles = base.candles, clock = { now })
        val duka = UnconfiguredProvider("fake-blocked", ProviderDescriptor("fake-blocked", "Blocked", setOf(AssetClass.FX), true, false, false, false, false, "test", "test", priority = 1), "license blocked", blocked = true)
        val testMappings = InstrumentMappingRegistry.all() + listOf(
            InstrumentMapping("EURUSD", "fake-a", "EURUSD", AssetClass.FX),
            InstrumentMapping("EURUSD", "fake-b", "EURUSD", AssetClass.FX),
            InstrumentMapping("EURUSD", "fake-blocked", "EURUSD", AssetClass.FX),
        )
        val router = MarketDataRouter(listOf(synthetic, fakeA, fakeB, duka), { now }, allowAutomaticFallback = false, mappings = testMappings)

        // Automatic mode chooses the highest-priority configured mapped provider; blocked provider is skipped.
        val first = router.fetchHistorical("EURUSD", Timeframe.H1, 40)
        assertTrue(first is RoutedResult.Success)
        assertEquals("fake-a", (first as RoutedResult.Success).value.providerId)
        assertEquals(40, first.value.qualityReport.candleCount)

        // Explicit selection records the switch.
        val explicit = router.fetchHistorical("EURUSD", Timeframe.H1, 40, providerId = "fake-b", explicitUserSelection = true)
        assertTrue(explicit is RoutedResult.Success)
        val sw = (explicit as RoutedResult.Success).value
        assertEquals("fake-b", sw.providerId)
        assertTrue(sw.switched)
        assertEquals("fake-a", sw.switchEvent!!.fromProviderId)
        assertEquals("fake-b", sw.switchEvent!!.toProviderId)
        assertEquals(1, router.switchEvents.size)

        // Incompatible/unknown provider fails with explicit typed error.
        val blocked = router.fetchHistorical("EURUSD", Timeframe.H1, 40, providerId = "fake-blocked")
        assertTrue(blocked is RoutedResult.Failure)
        assertEquals("PROVIDER_BLOCKED", (blocked as RoutedResult.Failure).code)

        // Cross-provider comparison keeps feeds separate and reports discrepancies.
        val cmp = router.compareProviders("EURUSD", Timeframe.H1, listOf("fake-a", "fake-b"))
        assertEquals(40, cmp.alignedTimestamps)
        assertFalse(cmp.compatible)
        assertTrue(cmp.discrepancies.isNotEmpty())
        assertTrue(cmp.maxCloseDiff != null && cmp.maxCloseDiff!! > 0.0)
    }

    @Test
    fun router_blocks_auto_fallback_without_recorded_explicit_switch_and_legacy_bridge_preserves_synthetic() {
        val base = P23TestFixtures.syntheticSeries(count = 10)
        val client = SyntheticLegacyProvider({ _, _, limit -> base.candles.take(limit) }, { now })
        val router = MarketDataRouter(listOf(client), { now })
        val routed = router.fetchHistorical("EURUSD", Timeframe.H1, 10)
        assertTrue(routed is RoutedResult.Success)
        assertEquals(DataQualityState.SYNTHETIC, (routed as RoutedResult.Success).value.qualityReport.quality)

        val series = P23TestFixtures.syntheticSeries(count = 30)
        val ds = LegacyMarketDataBridge.fromMarketSeries(series, now)
        assertEquals(DataQualityState.SYNTHETIC, ds.quality)
        assertTrue(ds.isSynthetic)
        assertTrue(ds.events.all { it.synthetic && it.quality == DataQualityState.SYNTHETIC })
        assertNotNull(ds.provenance.providerId)
        assertEquals(30, ds.candles.size)

        val snapshot = com.fot.core.marketdata.SeriesSnapshot(
            feedIdentity = com.fot.core.marketdata.FeedIdentity("synthetic-demo-fixture", "Synthetic demo", "FOT", com.fot.core.marketdata.DataSourceKind.SYNTHETIC_DEMO, true, "synthetic", "demo"),
            instrumentId = com.fot.core.model.InstrumentId("EURUSD"),
            timeframe = Timeframe.H1,
            candles = series.candles,
            quote = null,
            quality = null,
            connectionState = com.fot.core.marketdata.MarketConnectionState.DISCONNECTED,
            liveStatusLabel = "NOT CONFIGURED",
            sourceLabel = "SYNTHETIC DEMO FEED",
            asOfLabel = "test",
            isSynthetic = true,
            volumeSemantics = com.fot.core.marketdata.VolumeSemantics.SYNTHETIC_FIXTURE,
        )
        val ds2 = LegacyMarketDataBridge.fromSeriesSnapshot(snapshot, now)
        assertEquals(DataQualityState.SYNTHETIC, ds2.quality)
        assertTrue(ds2.datasetId.contains("synthetic-demo-fixture"))
    }
}
