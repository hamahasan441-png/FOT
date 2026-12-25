package com.fot.core.p23.marketdata

import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import kotlinx.serialization.Serializable

/**
 * Canonical P2.3 market-data contract. Every provider (synthetic demo, Dukascopy Forex,
 * Bitfinex Crypto) normalizes into these types. FOT's existing chart/indicator Candle model is
 * reused for OHLCV so there is one execution/data model.
 */
@Serializable
enum class DataQualityState(val label: String) {
    VALID("VALID"),
    STALE("STALE"),
    DELAYED("DELAYED"),
    DISCONNECTED("DISCONNECTED"),
    GAP_DETECTED("GAP_DETECTED"),
    DUPLICATE("DUPLICATE"),
    CLOCK_SKEW("CLOCK_SKEW"),
    INVALID("INVALID"),
    SYNTHETIC("SYNTHETIC"),
    NOT_CONFIGURED("NOT CONFIGURED"),
}

/** Unknown quality is never valid. SYNTHETIC is usable for simulation/research only. */
fun DataQualityState.usableForSimulation(): Boolean = this == DataQualityState.VALID || this == DataQualityState.SYNTHETIC
fun DataQualityState.usableForLiveRisk(): Boolean = this == DataQualityState.VALID

@Serializable
enum class DataFeedMode { HISTORICAL, STREAMING, SYNTHETIC }

@Serializable
enum class CanonicalEventKind { QUOTE, TRADE, CANDLE, ORDER_BOOK, HEARTBEAT }

@Serializable
enum class ProviderConnectionState { CONNECTED, DISCONNECTED, RECONNECTING, NOT_CONFIGURED, ERROR }

@Serializable
data class ProviderDescriptor(
    val providerId: String,
    val displayName: String,
    val assetClasses: Set<AssetClass>,
    val supportsHistoricalCandles: Boolean,
    val supportsStreaming: Boolean,
    val supportsTicks: Boolean,
    val supportsBidAsk: Boolean,
    val supportsOrderBook: Boolean,
    val volumeSemantics: String,
    val licenseNote: String,
    val publicMarketDataOnly: Boolean = true,
    val priority: Int = 100,
)

@Serializable
data class InstrumentMapping(
    val canonicalSymbol: String,
    val providerId: String,
    val providerSymbol: String,
    val assetClass: AssetClass,
    val priceScale: Double = 1.0,
    val tickSize: Double = 0.00001,
    val sessionProfile: String = "24x7",
    val notes: String = "",
)

@Serializable
data class DataProvenance(
    val providerId: String,
    val feedId: String,
    val providerSymbol: String,
    val sourceRef: String,
    val licenseLabel: String,
    val fetchedAtEpochMs: Long,
    val checksumSha256: String? = null,
    val providerVersion: String? = null,
    /** Revision of the source (file revision, upstream commit, export id); null when unknown. */
    val sourceRevision: String? = null,
)

@Serializable
data class OrderBookLevel(
    val price: Double,
    val size: Double,
    val count: Int? = null,
)

@Serializable
data class OrderBookSnapshot(
    val instrumentId: String,
    val providerId: String,
    val bids: List<OrderBookLevel>,
    val asks: List<OrderBookLevel>,
    val sequence: Long?,
    val isComplete: Boolean,
    val timestampMs: Long,
    val checksum: String? = null,
    val quality: DataQualityState = DataQualityState.VALID,
)

/**
 * One normalized event carrying every metadata field required by the shared market-data contract.
 * Unsupported fields stay null; nothing is fabricated.
 */
@Serializable
data class CanonicalMarketEvent(
    val eventId: String,
    val kind: CanonicalEventKind,
    val instrumentId: String,
    val canonicalSymbol: String,
    val providerSymbol: String,
    val assetClass: AssetClass,
    val providerId: String,
    val feedId: String,
    val eventTimestampMs: Long,
    val receiveTimestampMs: Long,
    val timeframe: Timeframe? = null,
    val bid: Double? = null,
    val ask: Double? = null,
    val bidVolume: Double? = null,
    val askVolume: Double? = null,
    val tradePrice: Double? = null,
    val tradeSize: Double? = null,
    val tradeSide: String? = null,
    val open: Double? = null,
    val high: Double? = null,
    val low: Double? = null,
    val close: Double? = null,
    val volume: Double? = null,
    val bookBids: List<OrderBookLevel> = emptyList(),
    val bookAsks: List<OrderBookLevel> = emptyList(),
    val bookIsComplete: Boolean = false,
    val sequence: Long? = null,
    val quality: DataQualityState = DataQualityState.INVALID,
    val qualityFlags: List<DataQualityState> = emptyList(),
    val synthetic: Boolean = false,
    val feedMode: DataFeedMode = DataFeedMode.HISTORICAL,
    val session: String? = null,
    val provenance: DataProvenance,
    /**
     * Earliest time this event could be known to a decision (Phase 04). A source-supplied value is
     * kept; [MarketDataNormalizer.normalize] fills it with the receive time when absent. A value
     * before [eventTimestampMs] is flagged CLOCK_SKEW.
     */
    val availableAtMs: Long? = null,
    /** Source revision for this event; falls back to [DataProvenance.sourceRevision]. */
    val sourceRevision: String? = null,
) {
    val spread: Double? get() = if (bid != null && ask != null) ask - bid else null

    /** True only when the source supplied a volume for this event (V5 H01). */
    val hasVolume: Boolean get() = volume != null

    /**
     * OHLC projection plus volume availability (V5 H01). When the source had no volume,
     * [CandleProjection.volumeAvailable] is false and the candle's volume is the documented
     * [CandleProjection.VOLUME_ABSENT_PLACEHOLDER], which volume engines must not compute on.
     */
    fun candleProjectionOrNull(): CandleProjection? {
        val o = open ?: return null
        val h = high ?: return null
        val l = low ?: return null
        val c = close ?: return null
        val v = volume
        return CandleProjection(
            candle = Candle(openTimeEpochMs = eventTimestampMs, open = o, high = h, low = l, close = c, volume = v ?: CandleProjection.VOLUME_ABSENT_PLACEHOLDER),
            volumeAvailable = v != null,
        )
    }

    /**
     * OHLC candle for chart and price consumers. A volume-less source yields the placeholder volume;
     * callers that use volume must call [candleProjectionOrNull] and honour `volumeAvailable`.
     */
    fun candleOrNull(): Candle? = candleProjectionOrNull()?.candle
}

/**
 * A candle and whether its volume is real. `Candle.volume` is non-null model-wide, so a missing
 * volume needs a placeholder; this wrapper keeps the absence explicit instead of passing a silent zero.
 */
data class CandleProjection(val candle: Candle, val volumeAvailable: Boolean) {
    companion object {
        /** Not a measured volume. Present only because `Candle.volume` is non-null. */
        const val VOLUME_ABSENT_PLACEHOLDER: Double = 0.0
    }
}

@Serializable
data class HistoricalCandlesRequest(
    val instrumentId: String,
    val timeframe: Timeframe,
    val limit: Int = 240,
    val startTimeMs: Long? = null,
    val endTimeMs: Long? = null,
)

@Serializable
data class ProviderHealth(
    val providerId: String,
    val status: com.fot.core.p23.common.IntegrationStatus,
    val connection: ProviderConnectionState,
    val lastHeartbeatMs: Long? = null,
    val lastError: String? = null,
    val detail: String = "",
    val evidenceRef: String? = null,
    val liveEvidence: Boolean = false,
)

@Serializable
data class CanonicalDataset(
    val datasetId: String,
    val symbol: String,
    val timeframe: Timeframe,
    val providerId: String,
    val feedId: String,
    val isSynthetic: Boolean,
    val mode: DataFeedMode,
    val candles: List<Candle>,
    val events: List<CanonicalMarketEvent>,
    val provenance: DataProvenance,
    val quality: DataQualityState,
    val qualityReport: SeriesQualityReport,
)

sealed interface MarketDataResponse {
    data class Success(val events: List<CanonicalMarketEvent>, val quality: SeriesQualityReport) : MarketDataResponse
    data class Failure(
        val code: String,
        val message: String,
        val quality: DataQualityState,
        val retryable: Boolean = false,
        val status: com.fot.core.p23.common.IntegrationStatus = com.fot.core.p23.common.IntegrationStatus.UNAVAILABLE,
    ) : MarketDataResponse
}

interface MarketDataProvider {
    val descriptor: ProviderDescriptor
    fun health(nowMs: Long): ProviderHealth
    fun historicalCandles(request: HistoricalCandlesRequest): MarketDataResponse
    fun latestQuote(instrumentId: String): CanonicalMarketEvent? = null
    fun orderBook(instrumentId: String): OrderBookSnapshot? = null
    fun close() {}
}

@Serializable
data class SeriesGap(val fromTimeMs: Long, val toTimeMs: Long, val missingBarsEstimate: Int)

@Serializable
data class SeriesQualityReport(
    val quality: DataQualityState,
    val issues: List<String>,
    val flags: List<DataQualityState>,
    val candleCount: Int,
    val firstEventMs: Long?,
    val lastEventMs: Long?,
    val duplicateCount: Int,
    val outOfOrderCount: Int,
    val gapCount: Int,
    val gaps: List<SeriesGap>,
    val invalidValueCount: Int,
    val clockSkewCount: Int,
    val stale: Boolean,
    val delayed: Boolean,
    val provenance: DataProvenance? = null,
    val isSynthetic: Boolean = false,
    val maxAgeMs: Long? = null,
    /** Missing bar slots that fall in an expected market closure and are not counted as gaps. */
    val expectedClosureBars: Int = 0,
    /** Bars that shoot away and come straight back, and the open times of the first ones. They change nothing in the state. */
    val spikeCount: Int = 0,
    val spikes: List<Long> = emptyList(),
)
