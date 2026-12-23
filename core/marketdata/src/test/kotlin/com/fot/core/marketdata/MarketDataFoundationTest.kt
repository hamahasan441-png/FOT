package com.fot.core.marketdata

import com.fot.core.common.FixedClock
import com.fot.core.model.Candle
import com.fot.core.model.DataFreshness
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class MarketDataFoundationTest {
    private val fx: Instrument = syntheticInstrument("EURUSD")
    private val m5 = Timeframe.M5
    private val step = m5.minutes * 60_000L
    private val anchor = FixedClock.nowEpochMs() // 2026-12-15T00:00:00Z, aligned to 5m

    private fun candle(time: Long, open: Double = 1.1000, close: Double = 1.1010, high: Double = 1.1020, low: Double = 1.0990, volume: Double = 100.0): Candle =
        Candle(openTimeEpochMs = time, open = open, high = high, low = low, close = close, volume = volume)

    private fun <T> ProviderResult<T>.successValue(): T = when (this) {
        is ProviderResult.Success -> value
        is ProviderResult.Failure -> throw AssertionError("Expected success but got $code: $message")
    }

    private fun liveIdentity(feedId: String = "live-test"): FeedIdentity = FeedIdentity(
        feedId = feedId,
        displayName = "Test licensed live feed",
        providerName = "Test provider",
        sourceKind = DataSourceKind.LIVE_LICENSED,
        isSynthetic = false,
        licenseLabel = "Test licence",
        providerLegalNote = "Test only",
    )

    // ---- Identity and LIVE-label rules ----

    @Test
    fun syntheticFeedNeverShowsLiveEvenIfPassedConnectedAndFresh() {
        val synthetic = SyntheticMarketDataProvider().identity
        assertEquals("SYNTHETIC DEMO FEED", synthetic.badgeFor(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
        assertEquals("SYNTHETIC DEMO FEED", synthetic.badgeFor(DataFreshness.FRESH, MarketConnectionState.SYNTHETIC_DEMO))
        assertFalse(synthetic.liveLabelAllowed(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
        assertFalse(synthetic.isLiveCapable)
        assertTrue(synthetic.isSynthetic)
        assertEquals(DataSourceKind.SYNTHETIC_DEMO, synthetic.sourceKind)
    }

    @Test
    fun liveBadgeOnlyForLicensedNonSyntheticConnectedFreshFeed() {
        val live = liveIdentity()
        assertEquals("LIVE", live.badgeFor(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
        assertTrue(live.liveLabelAllowed(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
        assertFalse(live.liveLabelAllowed(DataFreshness.DELAYED, MarketConnectionState.CONNECTED))
        assertFalse(live.liveLabelAllowed(DataFreshness.STALE, MarketConnectionState.CONNECTED))
        assertFalse(live.liveLabelAllowed(DataFreshness.FRESH, MarketConnectionState.RECONNECTING))
        assertEquals("LICENSED FEED · DELAYED", live.badgeFor(DataFreshness.DELAYED, MarketConnectionState.CONNECTED))
        val syntheticFlaggedLive = live.copy(isSynthetic = true)
        assertFalse(syntheticFlaggedLive.liveLabelAllowed(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
        assertEquals("SYNTHETIC DEMO FEED", syntheticFlaggedLive.badgeFor(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
    }

    @Test
    fun delayedAndNotConfiguredFeedsNeverShowLive() {
        val delayed = liveIdentity("delayed").copy(sourceKind = DataSourceKind.DELAYED_LICENSED)
        assertEquals("DELAYED FEED", delayed.badgeFor(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
        assertFalse(delayed.liveLabelAllowed(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
        val notConfigured = NotConfiguredLiveProvider().identity
        assertEquals("NOT CONFIGURED", notConfigured.badgeFor(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
        assertFalse(notConfigured.liveLabelAllowed(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
    }

    // ---- Normalizer ----

    @Test
    fun normalizerAcceptsValidAlignedCandleAndPreservesIdentity() {
        val feed = SyntheticMarketDataProvider().identity
        val c = candle(anchor - step)
        val result = MarketDataNormalizer().normalize(feed, fx.id, m5, c, providerTimestampMs = anchor, receivedAtMs = anchor)
        assertTrue(result is NormalizationResult.Accepted)
        val accepted = result as NormalizationResult.Accepted
        assertEquals(feed.feedId, accepted.normalized.feedId)
        assertEquals(fx.id, accepted.normalized.instrumentId)
        assertEquals(m5, accepted.normalized.timeframe)
        assertEquals(c, accepted.normalized.candle)
        assertEquals(anchor, accepted.normalized.providerTimestampMs)
    }

    @Test
    fun normalizerRejectsInvalidOhlcAndBadTimes() {
        val feed = SyntheticMarketDataProvider().identity
        val n = MarketDataNormalizer()
        val t = anchor - step
        val highBelowBody = n.normalize(feed, fx.id, m5, candle(t, open = 1.10, close = 1.11, high = 1.105, low = 1.09), anchor, anchor)
        assertEquals("HIGH_BELOW_BODY", (highBelowBody as NormalizationResult.Rejected).code)
        val lowAboveBody = n.normalize(feed, fx.id, m5, candle(t, open = 1.10, close = 1.10, high = 1.11, low = 1.105), anchor, anchor)
        assertEquals("LOW_ABOVE_BODY", (lowAboveBody as NormalizationResult.Rejected).code)
        val negative = n.normalize(feed, fx.id, m5, candle(t, open = -1.0, close = 1.0, high = 1.1, low = -1.0), anchor, anchor)
        assertEquals("NON_POSITIVE_PRICE", (negative as NormalizationResult.Rejected).code)
        val nan = n.normalize(feed, fx.id, m5, candle(t).copy(volume = Double.NaN), anchor, anchor)
        assertEquals("NON_FINITE_VALUE", (nan as NormalizationResult.Rejected).code)
        val unaligned = n.normalize(feed, fx.id, m5, candle(t + 1_000L), anchor, anchor)
        assertEquals("UNALIGNED_OPEN_TIME", (unaligned as NormalizationResult.Rejected).code)
        val negVolume = n.normalize(feed, fx.id, m5, candle(t, volume = -1.0), anchor, anchor)
        assertEquals("NEGATIVE_VOLUME", (negVolume as NormalizationResult.Rejected).code)
    }

    // ---- Timestamp validation ----

    @Test
    fun timestampValidatorFlagsFutureSkewAndOutOfOrder() {
        val v = TimestampValidator(maxClockSkewMs = 300_000, maxFutureToleranceMs = 60_000)
        val ok = v.validate(providerTimestampMs = 1_000_000, localReceivedAtMs = 1_000_000)
        assertTrue(ok.accepted)
        assertTrue(ok.issues.isEmpty())

        val future = v.validate(providerTimestampMs = 1_200_000, localReceivedAtMs = 1_000_000)
        assertFalse(future.accepted)
        assertTrue(future.issues.contains(TimestampIssue.FUTURE_PROVIDER_TIMESTAMP))

        val skewBehind = v.validate(providerTimestampMs = 400_000, localReceivedAtMs = 1_000_000)
        assertTrue("Skew is reported but not blocking by itself", skewBehind.accepted)
        assertTrue(skewBehind.issues.contains(TimestampIssue.CLOCK_SKEW_EXCEEDED))
        assertEquals(-600_000L, skewBehind.clockSkewMs)

        val outOfOrder = v.validate(providerTimestampMs = 900_000, localReceivedAtMs = 1_000_000, previousProviderTimestampMs = 1_000_000)
        assertFalse(outOfOrder.accepted)
        assertTrue(outOfOrder.issues.contains(TimestampIssue.OUT_OF_ORDER))

        val nonPositive = v.validate(providerTimestampMs = 0, localReceivedAtMs = 1_000_000)
        assertFalse(nonPositive.accepted)
        assertTrue(nonPositive.issues.contains(TimestampIssue.NON_POSITIVE_TIMESTAMP))
    }

    // ---- Duplicates, gaps, merge ----

    @Test
    fun duplicateDetectorClassifiesNewIdenticalAndConflict() {
        val d = DuplicateDetector()
        val c = candle(anchor)
        assertEquals(DuplicateClassification.NEW, d.classify(null, c))
        assertEquals(DuplicateClassification.DUPLICATE_IDENTICAL, d.classify(c, c.copy()))
        assertEquals(DuplicateClassification.CONFLICT, d.classify(c, c.copy(close = c.close + 0.0005, high = c.high + 0.0005)))
        assertEquals(DuplicateClassification.NEW, d.classify(c, c.copy(openTimeEpochMs = anchor + step)))
    }

    @Test
    fun gapDetectorFindsMissingBars() {
        val c0 = candle(anchor - 4 * step)
        val c1 = candle(anchor - 3 * step)
        val c4 = candle(anchor - step) // one bar missing between c1 (-3 steps) and c4 (-1 step)
        val report = GapDetector().detect(listOf(c0, c1, c4), m5)
        assertEquals(1, report.gaps.size)
        assertEquals(1, report.missingCount)
        assertEquals(c1.openTimeEpochMs, report.gaps[0].afterOpenTimeMs)
        assertEquals(c4.openTimeEpochMs, report.gaps[0].beforeOpenTimeMs)
        assertTrue(GapDetector().detect(listOf(c0, c1), m5).gaps.isEmpty())
        assertTrue(GapDetector().detect(emptyList(), m5).gaps.isEmpty())
    }

    @Test
    fun mergerRefusesFeedMismatchAndQuarantinesConflicts() {
        val merger = HistoricalLiveMerger()
        val c0 = candle(anchor - 3 * step)
        val c1 = candle(anchor - 2 * step, close = 1.1010)
        val mismatch = merger.merge("feed-a", listOf(c0), "feed-b", listOf(c0))
        assertTrue(mismatch is MergeResult.FeedMismatch)
        assertEquals("feed-a", (mismatch as MergeResult.FeedMismatch).historyFeedId)
        assertEquals("feed-b", mismatch.liveFeedId)

        val liveConflict = c1.copy(close = 1.1090, high = 1.1100)
        val c2 = candle(anchor - step)
        val merged = merger.merge("feed-a", listOf(c0, c1), "feed-a", listOf(liveConflict, c1, c2))
        assertTrue(merged is MergeResult.Merged)
        val m = merged as MergeResult.Merged
        assertEquals(listOf(c0, c1, c2), m.candles)
        assertEquals(1, m.duplicatesIgnored)
        assertEquals(listOf(liveConflict), m.conflictsQuarantined)
    }

    // ---- Freshness ----

    @Test
    fun freshnessEvaluatorUsesBarDurationsAndHonestSyntheticLabels() {
        val fresh = FreshnessEvaluator()
        val synthetic = SyntheticMarketDataProvider().identity
        val live = liveIdentity()
        val bar = m5.minutes * 60_000L
        val now = 10_000_000L

        assertEquals(DataFreshness.UNAVAILABLE, fresh.evaluate(synthetic, null, m5, now, hasData = false))
        assertEquals(DataFreshness.FRESH, fresh.evaluate(synthetic, now - 100 * bar, m5, now, hasData = true))
        assertTrue(fresh.freshnessLabel(synthetic, DataFreshness.FRESH).contains("not live"))

        assertEquals(DataFreshness.UNAVAILABLE, fresh.evaluate(NotConfiguredLiveProvider().identity, now, m5, now, hasData = true))
        assertEquals(DataFreshness.FRESH, fresh.evaluate(live, now - bar, m5, now, hasData = true))
        assertEquals(DataFreshness.FRESH, fresh.evaluate(live, now - 2 * bar, m5, now, hasData = true))
        assertEquals(DataFreshness.DELAYED, fresh.evaluate(live, now - 3 * bar, m5, now, hasData = true))
        assertEquals(DataFreshness.STALE, fresh.evaluate(live, now - 6 * bar, m5, now, hasData = true))
        val delayedFeed = live.copy(sourceKind = DataSourceKind.DELAYED_LICENSED)
        assertEquals(DataFreshness.DELAYED, fresh.evaluate(delayedFeed, now - bar, m5, now, hasData = true))
    }

    // ---- Providers ----

    @Test
    fun syntheticProviderProducesDeterministicLabelledDemoDataWithHonestCapabilities() {
        val provider = SyntheticMarketDataProvider()
        val caps = provider.capabilities()
        assertTrue(caps.historicalOhlc)
        assertFalse(caps.ticks)
        assertFalse(caps.bidAsk)
        assertEquals(VolumeSemantics.SYNTHETIC_FIXTURE, caps.volumeSemantics)
        val request = HistoryRequest(fx, m5, limit = 60)
        val first = provider.loadHistory(request)
        val second = provider.loadHistory(request)
        assertTrue(first is ProviderResult.Success)
        assertTrue(second is ProviderResult.Success)
        val series = first.successValue()
        assertEquals(60, series.size)
        assertEquals(series, second.successValue())
        assertTrue(series.all { it.high >= maxOf(it.open, it.close) && it.low <= minOf(it.open, it.close) && it.openTimeEpochMs % step == 0L })
        assertFalse(provider.identity.badgeFor(DataFreshness.FRESH, MarketConnectionState.SYNTHETIC_DEMO).contains("LIVE"))
        assertTrue(provider.identity.displayName.contains("Synthetic"))

        val polled = provider.poll(request)
        assertTrue(polled is ProviderResult.Success)
        val events = polled.successValue()
        assertEquals(1, events.size)
        val event = events.first() as MarketDataEvent.CandleUpdate
        assertTrue(event.isClosed)
        assertEquals(fx.id, event.instrumentId)

        val truncated = provider.loadHistory(HistoryRequest(fx, m5, limit = 10, asOfEpochMs = anchor - 20 * step))
        val truncatedSeries = truncated.successValue()
        assertTrue(truncatedSeries.isNotEmpty())
        assertTrue(truncatedSeries.all { it.openTimeEpochMs <= anchor - 20 * step })
    }

    @Test
    fun notConfiguredLiveProviderFailsClosedWithoutNetwork() {
        val provider = NotConfiguredLiveProvider()
        assertEquals(DataSourceKind.NOT_CONFIGURED, provider.identity.sourceKind)
        assertFalse(provider.capabilities().historicalOhlc)
        assertFalse(provider.capabilities().ticks)
        val history = provider.loadHistory(HistoryRequest(fx, m5, 10))
        assertTrue(history is ProviderResult.Failure)
        val failure = history as ProviderResult.Failure
        assertEquals("LIVE_DATA_NOT_CONFIGURED", failure.code)
        assertTrue(failure.message.contains("NOT CONFIGURED"))
        assertNotNull(failure.missingRequirement)
        assertTrue(failure.missingRequirement!!.contains("D13-03"))
        assertTrue(provider.poll(HistoryRequest(fx, m5, 10)) is ProviderResult.Failure)
        assertEquals("NOT CONFIGURED", MarketDataProviderRegistry.PRODUCTION_LIVE_STATUS)
    }

    // ---- Connection manager ----

    @Test
    fun syntheticAndNotConfiguredNeverReachConnected() {
        val manager = ConnectionManager()
        val synthetic = SyntheticMarketDataProvider().identity
        assertEquals(MarketConnectionState.SYNTHETIC_DEMO, manager.connect(synthetic))
        assertEquals(MarketConnectionState.SYNTHETIC_DEMO, manager.onConnected(synthetic))
        assertEquals(MarketConnectionState.SYNTHETIC_DEMO, manager.onError(1_000L))
        assertEquals(MarketConnectionState.SYNTHETIC_DEMO, manager.onData(2_000L))
        assertFalse(manager.liveLabelAllowed())
        assertFalse(manager.state.provesLiveConnection)

        val notConfigured = NotConfiguredLiveProvider().identity
        assertEquals(MarketConnectionState.NOT_CONFIGURED, manager.connect(notConfigured))
        assertEquals(MarketConnectionState.NOT_CONFIGURED, manager.onConnected(notConfigured))
        assertEquals(MarketConnectionState.NOT_CONFIGURED, manager.onError(1_000L))
        assertFalse(manager.liveLabelAllowed())
    }

    @Test
    fun liveConnectionBackoffAndStaleTransitions() {
        val policy = BackoffPolicy(baseDelayMs = 1_000, multiplier = 2.0, maxDelayMs = 60_000)
        assertEquals(1_000L, policy.delayForAttempt(1))
        assertEquals(2_000L, policy.delayForAttempt(2))
        assertEquals(4_000L, policy.delayForAttempt(3))
        assertEquals(60_000L, policy.delayForAttempt(7))
        assertEquals(60_000L, policy.delayForAttempt(100))

        val manager = ConnectionManager(backoffPolicy = policy, staleThresholdMs = 60_000)
        val live = liveIdentity()
        assertEquals(MarketConnectionState.CONNECTING, manager.connect(live))
        assertEquals(MarketConnectionState.CONNECTED, manager.onConnected(live))
        manager.onData(10_000L)
        assertTrue(manager.liveLabelAllowed())
        assertEquals(MarketConnectionState.STALE, manager.checkStale(10_000L + 60_001L))
        assertFalse(manager.liveLabelAllowed())
        assertEquals(MarketConnectionState.CONNECTED, manager.onData(100_000L))
        assertEquals(MarketConnectionState.RECONNECTING, manager.onError(101_000L))
        assertEquals(1, manager.consecutiveFailures)
        assertEquals(1_000L, manager.nextRetryDelayMs)
        manager.onError(102_000L)
        assertEquals(2_000L, manager.nextRetryDelayMs)
        manager.onError(103_000L)
        assertEquals(4_000L, manager.nextRetryDelayMs)
        assertEquals(MarketConnectionState.CONNECTED, manager.onData(104_000L))
        assertEquals(0, manager.consecutiveFailures)
        assertNull(manager.nextRetryDelayMs)
    }

    // ---- Repository and persistence ----

    @Test
    fun repositoryAsOfNeverExposesFutureCandles() {
        val repo = InMemoryTimeSeriesRepository()
        val key = SeriesKey("feed", fx.id, m5)
        val c0 = candle(anchor - 3 * step)
        val c1 = candle(anchor - 2 * step)
        val c2 = candle(anchor - step)
        assertEquals(3, repo.upsert(key, listOf(c0, c1, c2)))
        assertEquals(0, repo.upsert(key, listOf(c1)))
        assertEquals(listOf(c0, c1, c2), repo.query(key))
        assertEquals(listOf(c1, c2), repo.query(key, limit = 2))
        assertEquals(c2, repo.latest(key))
        assertEquals(listOf(c0, c1), repo.asOf(key, c1.openTimeEpochMs))
        assertEquals(listOf(c0), repo.asOf(key, c0.openTimeEpochMs))
        assertEquals(emptyList<Candle>(), repo.asOf(key, c0.openTimeEpochMs - 1))
        assertEquals(listOf(c0, c1), repo.asOfIndex(key, 1))
        assertEquals(emptyList<Candle>(), repo.asOfIndex(key, -1))
        assertTrue(repo.asOfIndex(key, 99).size == 3)
    }

    @Test
    fun fileCandleStoreRoundTripsAndSkipsCorruptLines() {
        val dir = Files.createTempDirectory("fot-candles").toFile()
        try {
            val key = SeriesKey("synthetic-demo-fixture", fx.id, m5)
            val c0 = candle(anchor - 2 * step)
            val c1 = candle(anchor - step)
            val store = FileCandleStore(dir)
            assertEquals(2, store.upsert(key, listOf(c0, c1)))
            assertEquals(0, store.upsert(key, listOf(c0)))
            val files = dir.listFiles { f -> f.name.endsWith(".csv") } ?: emptyArray()
            assertEquals(1, files.size)
            files[0].appendText("this is not a valid row\n")

            val reloaded = FileCandleStore(dir)
            assertEquals(1, reloaded.corruptLineCount)
            val listKey = reloaded.keys().single()
            assertEquals(key, listKey)
            assertEquals(listOf(c0, c1), reloaded.query(listKey))
            assertEquals(listOf(c0), reloaded.asOf(listKey, c0.openTimeEpochMs))
            assertEquals(c1, reloaded.latest(listKey))
            reloaded.clear(listKey)
            assertTrue(FileCandleStore(dir).keys().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- Replay ----

    @Test
    fun replayControllerNeverLeaksFutureCandles() {
        val c0 = candle(anchor - 3 * step)
        val c1 = candle(anchor - 2 * step)
        val c2 = candle(anchor - step)
        val replay = ReplayController(listOf(c0, c1, c2))
        assertEquals(ReplayState.NOT_STARTED, replay.state)
        assertTrue(replay.visible().isEmpty())
        assertNull(replay.current())

        assertTrue(replay.stepForward())
        assertEquals(listOf(c0), replay.visible())
        assertEquals(ReplayState.PAUSED, replay.state)
        assertEquals(c0, replay.current())

        assertTrue(replay.stepForward())
        assertEquals(listOf(c0, c1), replay.visible())
        assertFalse(replay.visible().any { it.openTimeEpochMs > c1.openTimeEpochMs })

        replay.seek(2)
        assertEquals(listOf(c0, c1, c2), replay.visible())
        assertEquals(ReplayState.AT_END, replay.state)
        assertFalse(replay.stepForward())
        replay.play()
        assertEquals(ReplayState.AT_END, replay.state)

        replay.seek(1)
        replay.play()
        assertEquals(ReplayState.PLAYING, replay.state)
        replay.pause()
        assertEquals(ReplayState.PAUSED, replay.state)
        assertTrue(replay.stepBackward())
        assertEquals(listOf(c0), replay.visible())
        // Stepping back from the first candle moves to NOT_STARTED and reports that no prior candle exists.
        assertFalse(replay.stepBackward())
        assertEquals(ReplayState.NOT_STARTED, replay.state)
        assertTrue(replay.visible().isEmpty())

        replay.seek(1)
        replay.reset()
        assertTrue(replay.visible().isEmpty())
        assertEquals(ReplayState.NOT_STARTED, replay.state)
    }

    // ---- Pipeline and service end-to-end ----

    @Test
    fun pipelineEndToEndWithSyntheticProviderIsLabelledAndNeverAllowsLive() {
        val repo = InMemoryTimeSeriesRepository()
        val provider = SyntheticMarketDataProvider()
        val pipeline = MarketDataPipeline(provider, repo)
        val update = pipeline.loadHistory(fx, m5, 60)
        assertEquals(60, update.accepted)
        assertEquals(60, update.snapshot.size)
        assertNull(update.error)
        assertTrue(update.feed.isSynthetic)
        assertEquals(MarketConnectionState.SYNTHETIC_DEMO, update.connectionState)
        val q = update.quality
        assertTrue(q.isSynthetic)
        assertEquals(DataSourceKind.SYNTHETIC_DEMO, q.sourceKind)
        assertEquals(DataFreshness.FRESH, q.freshness)
        assertEquals(VolumeSemantics.SYNTHETIC_FIXTURE, q.volumeSemantics)
        assertFalse(q.liveLabelAllowed)
        assertTrue(q.issues.any { it.startsWith("SYNTHETIC_DEMO_DATA") })
        assertTrue(q.freshnessLabel.contains("not live"))
        assertEquals(update, update)
        assertEquals(q, pipeline.lastQuality)

        // The repository holds the series under the synthetic feed id only.
        assertEquals(listOf(SeriesKey(provider.identity.feedId, fx.id, m5)), repo.keys())
    }

    @Test
    fun pipelineRejectsInvalidCandlesAndNeverFabricatesTicksOrQuotes() {
        val repo = InMemoryTimeSeriesRepository()
        val provider = SyntheticMarketDataProvider()
        val pipeline = MarketDataPipeline(provider, repo)
        val t0 = anchor - 5 * step
        val invalid = candle(t0, open = 1.10, close = 1.11, high = 1.105, low = 1.09)
        val valid = candle(t0)
        val update = pipeline.ingestHistory(fx.id, m5, listOf(invalid, valid))
        assertEquals(1, update.accepted)
        assertEquals(1, update.rejected)
        assertTrue(update.rejections.any { it.contains("HIGH_BELOW_BODY") })
        assertFalse(update.quality.liveLabelAllowed)

        val now = FixedClock.nowEpochMs()
        val events = listOf(
            MarketDataEvent.QuoteUpdate(fx.id, bid = 1.1000, ask = 1.1005, providerTimestampMs = now),
            MarketDataEvent.TickTrade(fx.id, price = 1.1002, size = 1.0, side = "buy", providerTimestampMs = now),
        )
        val eventUpdates = pipeline.ingestEvents(events, localReceivedAtMs = now)
        assertTrue(eventUpdates.isEmpty())
        assertTrue(pipeline.lastEventRejections.any { it.startsWith("QUOTE_REJECTED") })
        assertTrue(pipeline.lastEventRejections.any { it.startsWith("TICK_REJECTED") })
        assertTrue(pipeline.latestTicks.isEmpty())
        assertTrue(pipeline.latestQuotes.isEmpty())
    }

    @Test
    fun pipelineIngestsNewLiveCandleAndIgnoresIdenticalDuplicate() {
        val repo = InMemoryTimeSeriesRepository()
        val provider = SyntheticMarketDataProvider()
        val pipeline = MarketDataPipeline(provider, repo)
        val update = pipeline.loadHistory(fx, m5, 10)
        val last = update.snapshot.last()
        val nextTime = last.openTimeEpochMs + step
        val lastClose = last.close
        val newCandle = Candle(
            openTimeEpochMs = nextTime,
            open = lastClose,
            high = lastClose * 1.0006,
            low = lastClose * 0.9996,
            close = lastClose * 1.0003,
            volume = 5_000.0,
        )
        val receivedAt = FixedClock.nowEpochMs() + step
        val event = MarketDataEvent.CandleUpdate(fx.id, m5, newCandle, providerTimestampMs = receivedAt, isClosed = true)
        val updates = pipeline.ingestEvents(listOf(event), localReceivedAtMs = receivedAt)
        assertEquals(1, updates.size)
        val merged = updates.single()
        assertEquals(11, merged.snapshot.size)
        assertEquals(1, merged.accepted)
        assertTrue(merged.snapshot.last() == newCandle)
        assertEquals(MarketConnectionState.SYNTHETIC_DEMO, merged.connectionState)
        assertFalse(merged.quality.liveLabelAllowed)

        // Same candle again is an identical duplicate, not a second row.
        val duplicateUpdates = pipeline.ingestEvents(listOf(event), localReceivedAtMs = receivedAt)
        assertEquals(1, duplicateUpdates.size)
        assertEquals(11, duplicateUpdates.single().snapshot.size)
        assertEquals(0, duplicateUpdates.single().accepted)
        assertTrue(duplicateUpdates.single().quality.duplicatesIgnored >= 1)
    }

    @Test
    fun pipelineRejectsFutureAndOutOfOrderEvents() {
        val repo = InMemoryTimeSeriesRepository()
        val pipeline = MarketDataPipeline(SyntheticMarketDataProvider(), repo)
        val base = FixedClock.nowEpochMs()
        val c = Candle(base - step, 1.0850, 1.0855, 1.0845, 1.0852, 10.0)
        val futureEvent = MarketDataEvent.CandleUpdate(fx.id, m5, c, providerTimestampMs = base + 3_600_000L, isClosed = true)
        val updates = pipeline.ingestEvents(listOf(futureEvent), localReceivedAtMs = base)
        assertTrue(updates.isEmpty())
        assertTrue(pipeline.lastEventRejections.any { it.contains("FUTURE_PROVIDER_TIMESTAMP") })

        val first = MarketDataEvent.CandleUpdate(fx.id, m5, c, providerTimestampMs = base, isClosed = true)
        val secondCandle = Candle(base - 2 * step, 1.0850, 1.0855, 1.0845, 1.0852, 10.0)
        val older = MarketDataEvent.CandleUpdate(fx.id, m5, secondCandle, providerTimestampMs = base - step, isClosed = true)
        val ok = pipeline.ingestEvents(listOf(first, older), localReceivedAtMs = base)
        assertEquals(1, ok.size)
        assertTrue(pipeline.lastEventRejections.any { it.contains("OUT_OF_ORDER") })
    }

    @Test
    fun explicitFeedSwitchIsRejectedForNotConfiguredAndUnknownFeeds() {
        val repo = InMemoryTimeSeriesRepository()
        val synthetic = SyntheticMarketDataProvider()
        val pipeline = MarketDataPipeline(synthetic, repo)
        val rejected = pipeline.switchProvider(NotConfiguredLiveProvider())
        assertTrue(rejected is FeedSwitchResult.Rejected)
        val rejection = rejected as FeedSwitchResult.Rejected
        assertTrue(rejection.reason.contains("NOT CONFIGURED"))
        assertTrue(rejection.reason.contains("D13-03"))
        assertEquals(synthetic.identity.feedId, pipeline.activeFeed.feedId)
        assertTrue(pipeline.switchProvider(SyntheticMarketDataProvider()) is FeedSwitchResult.SameFeed)

        val service = MarketDataService(repository = InMemoryTimeSeriesRepository())
        assertTrue(service.switchFeed("live-not-configured") is FeedSwitchResult.Rejected)
        assertTrue(service.switchFeed("does-not-exist") is FeedSwitchResult.Rejected)
        assertEquals(synthetic.identity.feedId, service.activeFeed.feedId)
    }

    @Test
    fun marketDataServiceReturnsHonestSyntheticSnapshotWithoutFabricatedQuote() {
        val service = MarketDataService(repository = InMemoryTimeSeriesRepository())
        val snapshot = service.loadDemoSeries(fx, Timeframe.H1, count = 120)
        assertEquals(120, snapshot.candles.size)
        assertNull(snapshot.quote)
        assertTrue(snapshot.isSynthetic)
        assertTrue(snapshot.feedIdentity.isSynthetic)
        assertEquals(MarketConnectionState.SYNTHETIC_DEMO, snapshot.connectionState)
        assertEquals("NOT CONFIGURED", snapshot.liveStatusLabel)
        assertEquals("SYNTHETIC DEMO FEED", snapshot.statusBadge)
        assertTrue(snapshot.sourceLabel.contains("SYNTHETIC DEMO FEED"))
        assertTrue(snapshot.sourceLabel.contains("not live"))
        assertTrue(snapshot.asOfLabel.endsWith("UTC"))
        assertEquals(VolumeSemantics.SYNTHETIC_FIXTURE, snapshot.volumeSemantics)
        val quality = snapshot.quality
        assertNotNull(quality)
        assertFalse(quality!!.liveLabelAllowed)
        assertTrue(service.latestQuote(fx.id) == null)
        assertTrue(service.describeMissingLiveConfiguration().contains("NOT CONFIGURED"))
    }

    @Test
    fun dataQualityReportBlocksLiveLabelOnGapsAndConflicts() {
        val provider = SyntheticMarketDataProvider()
        val repo = InMemoryTimeSeriesRepository()
        val pipeline = MarketDataPipeline(provider, repo)
        val t0 = anchor - 6 * step
        val t1 = anchor - 5 * step
        val t4 = anchor - 2 * step
        val update = pipeline.ingestHistory(fx.id, m5, listOf(candle(t0), candle(t1), candle(t4)))
        assertEquals(3, update.accepted)
        assertEquals(2, update.quality.missingCount)
        assertTrue(update.quality.issues.any { it.startsWith("MISSING_BARS") })
        assertFalse(update.quality.liveLabelAllowed)

        val conflict = candle(t1, close = 1.1050, high = 1.1060)
        val conflictUpdate = pipeline.ingestHistory(fx.id, m5, listOf(conflict))
        assertEquals(0, conflictUpdate.accepted)
        assertEquals(1, conflictUpdate.rejected)
        assertEquals(1, conflictUpdate.quality.conflictsQuarantined)
        assertEquals(1, pipeline.quarantined.size)
        assertFalse(conflictUpdate.quality.liveLabelAllowed)
    }

    @Test
    fun dataQualityLiveAllowedOnlyForLiveFeedWhenEverythingHealthy() {
        val live = liveIdentity()
        val caps = ProviderCapabilities(
            historicalOhlc = true,
            liveOhlc = true,
            ticks = false,
            bidAsk = true,
            spread = true,
            volumeSemantics = VolumeSemantics.BROKER_TICK,
            marketSessions = true,
            tradingCalendar = true,
        )
        val now = 10_000_000L
        val candles = listOf(candle(now - step), candle(now))
        val report = DataQualityEvaluator.build(
            feed = live,
            capabilities = caps,
            instrumentId = fx.id,
            timeframe = m5,
            candles = candles,
            gapReport = GapReport(emptyList(), 0),
            duplicatesIgnored = 0,
            conflictsQuarantined = 0,
            clockSkewMs = 0L,
            lastProviderTimestampMs = now + step,
            checkedAtMs = now,
            connection = MarketConnectionState.CONNECTED,
        )
        assertTrue(report.liveLabelAllowed)

        val staleReport = report.copy(freshness = DataFreshness.STALE)
        assertFalse(staleReport.feedId.isBlank())
        val disconnected = DataQualityEvaluator.build(
            feed = live,
            capabilities = caps,
            instrumentId = fx.id,
            timeframe = m5,
            candles = candles,
            gapReport = GapReport(emptyList(), 0),
            duplicatesIgnored = 0,
            conflictsQuarantined = 0,
            clockSkewMs = 0L,
            lastProviderTimestampMs = now + step,
            checkedAtMs = now,
            connection = MarketConnectionState.RECONNECTING,
        )
        assertFalse(disconnected.liveLabelAllowed)
    }

    @Test
    fun historicalGapRecoveryFillsMissingBarsFromSameFeedHistory() {
        val provider = SyntheticMarketDataProvider()
        val full = provider.loadHistory(HistoryRequest(fx, m5, limit = 60)).successValue()
        val pipeline = MarketDataPipeline(provider, InMemoryTimeSeriesRepository())
        val withGap = full.take(30) + full.drop(40)
        val initial = pipeline.ingestHistory(fx.id, m5, withGap)
        assertEquals(50, initial.snapshot.size)
        assertEquals(10, initial.quality.missingCount)
        assertTrue(initial.quality.gaps.isNotEmpty())

        val recovered = pipeline.recoverGaps(fx, m5, 60)
        assertEquals(60, recovered.snapshot.size)
        assertEquals(0, recovered.quality.missingCount)
        assertTrue(recovered.quality.gaps.isEmpty())
        assertEquals(full, recovered.snapshot)
    }

    @Test
    fun providerRegistryContainsOnlySyntheticAndNotConfiguredInThisPhase() {
        val registry = MarketDataProviderRegistry(FixedClock)
        assertEquals(2, registry.all.size)
        assertEquals(SyntheticMarketDataProvider.FEED_ID, registry.defaultProvider.identity.feedId)
        assertEquals(NotConfiguredLiveProvider.FEED_ID, registry.notConfiguredLive.identity.feedId)
        assertEquals("NOT CONFIGURED", MarketDataProviderRegistry.PRODUCTION_LIVE_STATUS)
        assertTrue(LiveDataRequirements.missing().any { it.contains("D13-03") })
        assertTrue(LiveDataRequirements.missing().any { it.contains("D13-04") })
        val coverage = LiveMarketCoverage.snapshot()
        assertTrue(coverage.isNotEmpty())
        assertTrue(LiveMarketCoverage.allUnverified)
        assertTrue(coverage.all { it.status == "NOT CONFIGURED" && it.provider == null })
        val tempFile = File(Files.createTempDirectory("fot-probe").toFile(), "x")
        assertFalse(tempFile.exists())
        tempFile.parentFile?.deleteRecursively()
    }

    @Test
    fun anInstrumentOfARealFeedNeverGetsGeneratedBars() {
        val real = fx.copy(demoOnly = false)
        val provider = SyntheticMarketDataProvider()
        assertEquals("NOT_A_DEMO_INSTRUMENT", (provider.loadHistory(HistoryRequest(real, m5)) as ProviderResult.Failure).code)
        assertEquals("NOT_A_DEMO_INSTRUMENT", (provider.poll(HistoryRequest(real, m5)) as ProviderResult.Failure).code)
        assertTrue(MarketDataService().loadDemoSeries(real, m5).candles.isEmpty())
    }

    @Test
    fun aBoundedRepositoryDropsTheOldestBars() {
        val repository = InMemoryTimeSeriesRepository(maxBars = 3)
        val key = SeriesKey("live-test", fx.id, m5)
        repository.upsert(key, (0L..4L).map { candle(anchor + it * step) })
        assertEquals(listOf(2L, 3L, 4L).map { anchor + it * step }, repository.query(key).map { it.openTimeEpochMs })
    }

    @Test
    fun aPermanentErrorSchedulesNoReconnect() {
        val manager = ConnectionManager()
        manager.connect(liveIdentity())
        assertEquals(MarketConnectionState.ERROR, manager.onPermanentError(1L))
        assertNull(manager.nextRetryDelayMs)
        manager.connect(SyntheticMarketDataProvider().identity)
        assertEquals(MarketConnectionState.SYNTHETIC_DEMO, manager.onPermanentError(1L))
    }
}
