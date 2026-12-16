package com.fot.core.marketdata

import com.fot.core.common.FixedClock
import com.fot.core.common.FotClock
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe

sealed interface FeedSwitchResult {
    data class Switched(
        val previousFeedId: String,
        val activeFeedId: String,
        val requiresExplicitReload: Boolean = true,
    ) : FeedSwitchResult

    data class SameFeed(val feedId: String) : FeedSwitchResult
    data class Rejected(val requestedFeedId: String, val reason: String) : FeedSwitchResult
}

data class PipelineUpdate(
    val key: SeriesKey,
    val feed: FeedIdentity,
    val snapshot: List<Candle>,
    val quality: DataQualityReport,
    val accepted: Int,
    val rejected: Int,
    val rejections: List<String>,
    val quarantined: List<Candle>,
    val connectionState: MarketConnectionState,
    val error: String? = null,
)

/**
 * Provider -> normalizer -> timestamp validation -> duplicate detection -> gap detection ->
 * historical/live merge -> repository. Series are keyed by feed identity, so switching a feed
 * never silently blends prices from two providers.
 */
class MarketDataPipeline(
    initialProvider: MarketDataProvider,
    private val repository: TimeSeriesRepository,
    private val clock: FotClock = FixedClock,
    private val normalizer: MarketDataNormalizer = MarketDataNormalizer(),
    private val timestampValidator: TimestampValidator = TimestampValidator(),
    private val duplicateDetector: DuplicateDetector = DuplicateDetector(),
    private val gapDetector: GapDetector = GapDetector(),
    private val freshnessEvaluator: FreshnessEvaluator = FreshnessEvaluator(),
    private val merger: HistoricalLiveMerger = HistoricalLiveMerger(duplicateDetector),
    val connectionManager: ConnectionManager = ConnectionManager(),
) {
    var provider: MarketDataProvider = initialProvider
        private set
    val activeFeed: FeedIdentity get() = provider.identity
    val capabilities: ProviderCapabilities get() = provider.capabilities()

    var lastQuality: DataQualityReport? = null
        private set
    var lastEventRejections: List<String> = emptyList()
        private set

    val quarantined: MutableList<QuarantinedCandle> = ArrayList()
    val latestQuotes: MutableMap<InstrumentId, MarketDataEvent.QuoteUpdate> = LinkedHashMap()
    val latestTicks: MutableList<MarketDataEvent.TickTrade> = ArrayList()

    private var duplicatesIgnoredTotal = 0
    private var conflictsQuarantinedTotal = 0
    private var clockSkewMs: Long? = null
    private var lastProviderTimestampMs: Long? = null

    init {
        connectionManager.connect(activeFeed)
    }

    /**
     * Explicit feed switch. Only an explicit provider object with a different, configured feed
     * id is accepted. The NOT_CONFIGURED live placeholder is rejected with the exact missing
     * requirements. Series for the previous feed stay isolated under their own feed id.
     */
    fun switchProvider(newProvider: MarketDataProvider): FeedSwitchResult {
        val feed = newProvider.identity
        if (feed.feedId == activeFeed.feedId) return FeedSwitchResult.SameFeed(feed.feedId)
        if (feed.sourceKind == DataSourceKind.NOT_CONFIGURED) {
            return FeedSwitchResult.Rejected(feed.feedId, LiveDataRequirements.describe())
        }
        val previous = activeFeed.feedId
        provider = newProvider
        connectionManager.connect(feed)
        lastQuality = null
        lastEventRejections = emptyList()
        lastProviderTimestampMs = null
        clockSkewMs = null
        duplicatesIgnoredTotal = 0
        conflictsQuarantinedTotal = 0
        return FeedSwitchResult.Switched(previousFeedId = previous, activeFeedId = feed.feedId)
    }

    /** Loads provider history and runs it through the full pipeline. */
    fun loadHistory(
        instrument: Instrument,
        timeframe: Timeframe,
        limit: Int,
        asOfEpochMs: Long? = null,
    ): PipelineUpdate {
        val now = clock.nowEpochMs()
        val request = HistoryRequest(instrument, timeframe, limit, asOfEpochMs)
        return when (val result = provider.loadHistory(request)) {
            is ProviderResult.Failure -> {
                connectionManager.onError(now)
                val key = SeriesKey(activeFeed.feedId, instrument.id, timeframe)
                val quality = buildQuality(
                    instrumentId = instrument.id,
                    timeframe = timeframe,
                    candles = emptyList(),
                    duplicates = duplicatesIgnoredTotal,
                    conflicts = conflictsQuarantinedTotal,
                    extraIssues = listOf("PROVIDER_FAILURE: ${result.code}"),
                )
                lastQuality = quality
                PipelineUpdate(
                    key = key,
                    feed = activeFeed,
                    snapshot = emptyList(),
                    quality = quality,
                    accepted = 0,
                    rejected = 0,
                    rejections = emptyList(),
                    quarantined = emptyList(),
                    connectionState = connectionManager.state,
                    error = result.message,
                )
            }
            is ProviderResult.Success -> ingestHistory(
                instrumentId = instrument.id,
                timeframe = timeframe,
                candles = result.value,
                providerTimestampMs = now,
            )
        }
    }

    fun refresh(instrument: Instrument, timeframe: Timeframe, limit: Int): PipelineUpdate =
        loadHistory(instrument, timeframe, limit)

    /**
     * Historical gap recovery: reloads provider history for the SAME feed identity and merges
     * missing bars into the stored series. Never uses a different feed to fill a gap.
     */
    fun recoverGaps(instrument: Instrument, timeframe: Timeframe, limit: Int): PipelineUpdate =
        loadHistory(instrument, timeframe, limit)

    /** Validates and stores historical candles. Old bar timestamps are not treated as live events. */
    fun ingestHistory(
        instrumentId: InstrumentId,
        timeframe: Timeframe,
        candles: List<Candle>,
        providerTimestampMs: Long = clock.nowEpochMs(),
    ): PipelineUpdate {
        val now = clock.nowEpochMs()
        val key = SeriesKey(activeFeed.feedId, instrumentId, timeframe)
        val existingByTime = LinkedHashMap<Long, Candle>()
        repository.query(key).forEach { existingByTime[it.openTimeEpochMs] = it }
        val pendingByTime = LinkedHashMap<Long, Candle>()
        val accepted = ArrayList<Candle>()
        val quarantinedNew = ArrayList<Candle>()
        val rejections = ArrayList<String>()
        var duplicates = 0
        var conflicts = 0

        for (candle in candles) {
            when (val normalized = normalizer.normalize(activeFeed, instrumentId, timeframe, candle, providerTimestampMs, now)) {
                is NormalizationResult.Rejected -> rejections.add("${normalized.code}: ${normalized.reason}")
                is NormalizationResult.Accepted -> {
                    val incoming = normalized.normalized.candle
                    val existing = pendingByTime[incoming.openTimeEpochMs] ?: existingByTime[incoming.openTimeEpochMs]
                    when (duplicateDetector.classify(existing, incoming)) {
                        DuplicateClassification.NEW -> {
                            pendingByTime[incoming.openTimeEpochMs] = incoming
                            accepted.add(incoming)
                        }
                        DuplicateClassification.DUPLICATE_IDENTICAL -> duplicates++
                        DuplicateClassification.CONFLICT -> {
                            conflicts++
                            quarantinedNew.add(incoming)
                            quarantined.add(QuarantinedCandle(key, incoming, "CONFLICT with existing candle", existing))
                            rejections.add("CONFLICT_QUARANTINED: ${instrumentId.value}@${incoming.openTimeEpochMs}")
                        }
                    }
                }
            }
        }

        if (accepted.isNotEmpty()) {
            repository.upsert(key, accepted.sortedBy { it.openTimeEpochMs })
            connectionManager.onData(now)
        }
        duplicatesIgnoredTotal += duplicates
        conflictsQuarantinedTotal += conflicts
        if (providerTimestampMs > 0L) lastProviderTimestampMs = providerTimestampMs

        val extraIssues = ArrayList<String>()
        extraIssues.addAll(rejections.take(10))
        if (rejections.size > 10) extraIssues.add("REJECTED_EVENTS_MORE: ${rejections.size - 10}")
        val snapshot = repository.query(key)
        val quality = buildQuality(instrumentId, timeframe, snapshot, duplicatesIgnoredTotal, conflictsQuarantinedTotal, extraIssues)
        lastQuality = quality
        return PipelineUpdate(
            key = key,
            feed = activeFeed,
            snapshot = snapshot,
            quality = quality,
            accepted = accepted.size,
            rejected = rejections.size,
            rejections = rejections,
            quarantined = quarantinedNew,
            connectionState = connectionManager.state,
        )
    }

    /**
     * Ingests live updates. Timestamps are validated against the local clock; future,
     * out-of-order and non-positive timestamps are rejected. Quote/tick updates are accepted
     * only if the provider declares those capabilities. Tick data is never fabricated from OHLC.
     */
    fun ingestEvents(
        events: List<MarketDataEvent>,
        localReceivedAtMs: Long = clock.nowEpochMs(),
    ): List<PipelineUpdate> {
        val rejections = ArrayList<String>()
        val acceptedByKey = LinkedHashMap<SeriesKey, MutableList<Candle>>()
        val touchedKeys = LinkedHashMap<SeriesKey, Unit>()
        var batchDuplicates = 0
        var batchConflicts = 0

        for (event in events) {
            val report = timestampValidator.validate(event.providerTimestampMs, localReceivedAtMs, lastProviderTimestampMs)
            if (report.issues.contains(TimestampIssue.CLOCK_SKEW_EXCEEDED)) clockSkewMs = report.clockSkewMs
            if (!report.accepted) {
                rejections.add("TIMESTAMP_REJECTED(${event.instrumentId.value}): ${report.issues.joinToString(",") { it.name }}")
                continue
            }
            lastProviderTimestampMs = event.providerTimestampMs
            when (event) {
                is MarketDataEvent.CandleUpdate -> {
                    val key = SeriesKey(activeFeed.feedId, event.instrumentId, event.timeframe)
                    touchedKeys[key] = Unit
                    val existing = acceptedByKey[key]?.lastOrNull { it.openTimeEpochMs == event.candle.openTimeEpochMs }
                        ?: repository.query(key).firstOrNull { it.openTimeEpochMs == event.candle.openTimeEpochMs }
                    when (val normalized = normalizer.normalize(activeFeed, event.instrumentId, event.timeframe, event.candle, event.providerTimestampMs, localReceivedAtMs)) {
                        is NormalizationResult.Rejected -> rejections.add("${normalized.code}: ${normalized.reason}")
                        is NormalizationResult.Accepted -> {
                            val incoming = normalized.normalized.candle
                            when (duplicateDetector.classify(existing, incoming)) {
                                DuplicateClassification.NEW -> acceptedByKey.getOrPut(key) { ArrayList() }.add(incoming)
                                DuplicateClassification.DUPLICATE_IDENTICAL -> batchDuplicates++
                                DuplicateClassification.CONFLICT -> {
                                    batchConflicts++
                                    quarantined.add(QuarantinedCandle(key, incoming, "CONFLICT with existing candle", existing))
                                    rejections.add("CONFLICT_QUARANTINED: ${event.instrumentId.value}@${incoming.openTimeEpochMs}")
                                }
                            }
                        }
                    }
                }
                is MarketDataEvent.QuoteUpdate -> {
                    val caps = capabilities
                    when {
                        !caps.bidAsk -> rejections.add("QUOTE_REJECTED: provider does not supply bid/ask")
                        event.bid <= 0.0 || event.ask <= 0.0 || event.bid > event.ask ||
                            event.bid.isNaN() || event.ask.isNaN() || event.bid.isInfinite() || event.ask.isInfinite() ->
                            rejections.add("QUOTE_REJECTED: invalid bid/ask")
                        else -> {
                            latestQuotes[event.instrumentId] = event
                            connectionManager.onData(localReceivedAtMs)
                        }
                    }
                }
                is MarketDataEvent.TickTrade -> {
                    when {
                        !capabilities.ticks -> rejections.add("TICK_REJECTED: provider does not supply tick data; tick data is not fabricated from OHLC")
                        event.price <= 0.0 || event.size <= 0.0 -> rejections.add("TICK_REJECTED: invalid trade")
                        else -> {
                            latestTicks.add(event)
                            connectionManager.onData(localReceivedAtMs)
                        }
                    }
                }
            }
        }

        val updates = ArrayList<PipelineUpdate>()
        for (key in touchedKeys.keys) {
            val incoming = acceptedByKey[key].orEmpty()
            val history = repository.query(key)
            var snapshot = history
            var acceptedCount = 0
            var quarantinedNew: List<Candle> = emptyList()
            if (incoming.isNotEmpty()) {
                when (val merged = merger.merge(activeFeed.feedId, history, activeFeed.feedId, incoming)) {
                    is MergeResult.FeedMismatch -> {
                        rejections.add("FEED_MISMATCH: ${merged.historyFeedId} vs ${merged.liveFeedId}")
                    }
                    is MergeResult.Merged -> {
                        batchDuplicates += merged.duplicatesIgnored
                        batchConflicts += merged.conflictsQuarantined.size
                        merged.conflictsQuarantined.forEach { conflict ->
                            quarantined.add(
                                QuarantinedCandle(
                                    key,
                                    conflict,
                                    "CONFLICT with existing candle",
                                    history.firstOrNull { it.openTimeEpochMs == conflict.openTimeEpochMs },
                                ),
                            )
                            rejections.add("CONFLICT_QUARANTINED: ${key.instrumentId.value}@${conflict.openTimeEpochMs}")
                        }
                        repository.upsert(key, incoming)
                        connectionManager.onData(localReceivedAtMs)
                        snapshot = merged.candles
                        acceptedCount = (incoming.size - merged.conflictsQuarantined.size).coerceAtLeast(0)
                        quarantinedNew = merged.conflictsQuarantined
                    }
                }
            }
            val extraIssues = rejections.toList()
            val quality = buildQuality(
                instrumentId = key.instrumentId,
                timeframe = key.timeframe,
                candles = snapshot,
                duplicates = duplicatesIgnoredTotal + batchDuplicates,
                conflicts = conflictsQuarantinedTotal + batchConflicts,
                extraIssues = extraIssues,
            )
            lastQuality = quality
            updates.add(
                PipelineUpdate(
                    key = key,
                    feed = activeFeed,
                    snapshot = snapshot,
                    quality = quality,
                    accepted = acceptedCount,
                    rejected = rejections.size,
                    rejections = rejections.toList(),
                    quarantined = quarantinedNew,
                    connectionState = connectionManager.state,
                ),
            )
        }

        duplicatesIgnoredTotal += batchDuplicates
        conflictsQuarantinedTotal += batchConflicts
        lastEventRejections = rejections.toList()
        return updates
    }

    /** Quality report for the currently stored series of the given instrument/timeframe. */
    fun currentQuality(instrumentId: InstrumentId, timeframe: Timeframe): DataQualityReport {
        val key = SeriesKey(activeFeed.feedId, instrumentId, timeframe)
        return buildQuality(
            instrumentId = instrumentId,
            timeframe = timeframe,
            candles = repository.query(key),
            duplicates = duplicatesIgnoredTotal,
            conflicts = conflictsQuarantinedTotal,
            extraIssues = lastEventRejections,
        )
    }

    private fun buildQuality(
        instrumentId: InstrumentId,
        timeframe: Timeframe,
        candles: List<Candle>,
        duplicates: Int,
        conflicts: Int,
        extraIssues: List<String>,
    ): DataQualityReport {
        val gapReport = gapDetector.detect(candles, timeframe)
        val base = DataQualityEvaluator.build(
            feed = activeFeed,
            capabilities = capabilities,
            instrumentId = instrumentId,
            timeframe = timeframe,
            candles = candles,
            gapReport = gapReport,
            duplicatesIgnored = duplicates,
            conflictsQuarantined = conflicts,
            clockSkewMs = clockSkewMs,
            lastProviderTimestampMs = lastProviderTimestampMs,
            checkedAtMs = clock.nowEpochMs(),
            connection = connectionManager.state,
            freshnessEvaluator = freshnessEvaluator,
        )
        if (extraIssues.isEmpty()) return base
        return base.copy(
            issues = base.issues + extraIssues,
            liveLabelAllowed = base.liveLabelAllowed && extraIssues.isEmpty(),
        )
    }
}
