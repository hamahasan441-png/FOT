package com.fot.core.marketdata

import com.fot.core.common.FixedClock
import com.fot.core.common.FotClock
import com.fot.core.model.Candle
import com.fot.core.model.DataFreshness
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Quote
import com.fot.core.model.Timeframe
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SeriesSnapshot(
    val feedIdentity: FeedIdentity,
    val instrumentId: InstrumentId,
    val timeframe: Timeframe,
    val candles: List<Candle>,
    val quote: Quote?,
    val quality: DataQualityReport?,
    val connectionState: MarketConnectionState,
    val liveStatusLabel: String,
    val sourceLabel: String,
    val asOfLabel: String,
    val isSynthetic: Boolean,
    val volumeSemantics: VolumeSemantics,
) {
    /** LIVE only when the feed identity, freshness and connection all allow it. */
    val statusBadge: String
        get() = feedIdentity.badgeFor(quality?.freshness ?: DataFreshness.UNKNOWN, connectionState)

    val isLive: Boolean get() = feedIdentity.liveLabelAllowed(quality?.freshness ?: DataFreshness.UNKNOWN, connectionState)

    companion object {
        /** The snapshot of one pipeline update. No feed so far reports bid and ask, so `quote` stays null. */
        fun of(update: PipelineUpdate, liveStatusLabel: String): SeriesSnapshot {
            val last = update.snapshot.lastOrNull()
            val badge = update.feed.badgeFor(update.quality.freshness, update.connectionState)
            return SeriesSnapshot(
                feedIdentity = update.feed,
                instrumentId = update.key.instrumentId,
                timeframe = update.key.timeframe,
                candles = update.snapshot,
                quote = null,
                quality = update.quality,
                connectionState = update.connectionState,
                liveStatusLabel = liveStatusLabel,
                sourceLabel = "$badge · ${update.quality.freshnessLabel}",
                asOfLabel = if (last != null) MarketDataService.formatUtc(last.openTimeEpochMs) else "No data",
                isSynthetic = update.feed.isSynthetic,
                volumeSemantics = update.quality.volumeSemantics,
            )
        }
    }
}

/**
 * Facade for the market-data foundation. It loads the deterministic synthetic DEMO provider only; live
 * candles come from the pipelines of the live feed. No bid/ask is fabricated because
 * that provider declares bidAsk=false, so `SeriesSnapshot.quote` is null.
 */
class MarketDataService(
    private val clock: FotClock = FixedClock,
    private val registry: MarketDataProviderRegistry = MarketDataProviderRegistry(clock),
    private val repository: TimeSeriesRepository = InMemoryTimeSeriesRepository(),
) {
    private val pipeline = MarketDataPipeline(
        initialProvider = registry.defaultProvider,
        repository = repository,
        clock = clock,
    )

    val activeFeed: FeedIdentity get() = pipeline.activeFeed
    val connectionState: MarketConnectionState get() = pipeline.connectionManager.state
    val lastQuality: DataQualityReport? get() = pipeline.lastQuality
    val liveStatusLabel: String get() = LiveDataRequirements.STATUS
    val currentPipeline: MarketDataPipeline get() = pipeline

    fun describeMissingLiveConfiguration(): String = LiveDataRequirements.describe()

    /** Loads the synthetic demo series (the only configured feed). Explicitly labelled DEMO. */
    fun loadDemoSeries(instrument: Instrument, timeframe: Timeframe, count: Int = 240): SeriesSnapshot {
        val update = pipeline.loadHistory(instrument, timeframe, count)
        return SeriesSnapshot.of(update, LiveDataRequirements.STATUS)
    }

    /** Alias that works for whichever configured feed is active; live remains NOT CONFIGURED. */
    fun loadSeries(instrument: Instrument, timeframe: Timeframe, count: Int = 240): SeriesSnapshot = loadDemoSeries(instrument, timeframe, count)

    fun refresh(instrument: Instrument, timeframe: Timeframe, count: Int = 240): SeriesSnapshot {
        val update = pipeline.refresh(instrument, timeframe, count)
        return SeriesSnapshot.of(update, LiveDataRequirements.STATUS)
    }

    /**
     * Explicit feed switch by feed id. Unknown ids and the NOT_CONFIGURED live feed are rejected.
     * No silent blending happens because series are keyed by feed id.
     */
    fun switchFeed(feedId: String): FeedSwitchResult {
        val target = registry.byId(feedId)
            ?: return FeedSwitchResult.Rejected(feedId, "Unknown feed id '$feedId'. Explicit feed identity is required.")
        return pipeline.switchProvider(target)
    }

    fun latestQuote(instrumentId: InstrumentId): Quote? {
        val feed = pipeline.activeFeed
        if (!pipeline.capabilities.bidAsk) return null
        val raw = pipeline.latestQuotes[instrumentId] ?: return null
        val freshness = lastQuality?.freshness ?: DataFreshness.UNKNOWN
        return Quote(
            instrumentId = instrumentId,
            bid = raw.bid,
            ask = raw.ask,
            last = (raw.bid + raw.ask) / 2.0,
            changePercent = 0.0,
            asOfEpochMs = raw.providerTimestampMs,
            freshness = freshness,
            isSynthetic = feed.isSynthetic,
        )
    }

    companion object {
        /** Reads "2026-05-01" or "2026-05-01 12:30" as UTC. Null for anything else. */
        fun parseUtc(text: String): Long? {
            val clean = text.trim().removeSuffix("UTC").trim()
            if (!Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}( [0-9]{2}:[0-9]{2})?").matches(clean)) return null
            val format = SimpleDateFormat(if (' ' in clean) "yyyy-MM-dd HH:mm" else "yyyy-MM-dd", Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            format.isLenient = false
            return runCatching { format.parse(clean)?.time }.getOrNull()
        }

        fun formatUtc(epochMs: Long): String {
            val format = SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'", Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            return format.format(Date(epochMs))
        }
    }
}
