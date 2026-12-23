package com.fot.core.marketdata

import com.fot.core.model.Candle
import com.fot.core.model.DataFreshness
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe

/**
 * Provider-independent market-data identity and contracts (P2.1).
 *
 * Hard rules:
 * - A LIVE label is only allowed for a licensed, non-synthetic feed that is connected and fresh.
 * - Synthetic, delayed, stale, disconnected or not-configured feeds never show LIVE.
 * - Feed identity is preserved through the pipeline; incompatible feeds are never merged.
 * - Real providers stay NOT CONFIGURED (D13-03 / D13-04 remain UNDECIDED). No credentials exist here.
 */
enum class DataSourceKind(val label: String) {
    SYNTHETIC_DEMO("Synthetic demo feed"),
    LIVE_LICENSED("Licensed live feed"),
    DELAYED_LICENSED("Licensed delayed feed"),
    /** History from a file or an authorized download. It has no connection and is never live. */
    IMPORTED_FILE("Imported history"),
    NOT_CONFIGURED("Not configured"),
}

/**
 * What "volume" means for a feed.
 * OTC FX broker volume is tick volume from one broker, not centralized exchange volume.
 */
enum class VolumeSemantics(val label: String) {
    CENTRALIZED_EXCHANGE("Centralized exchange volume"),
    BROKER_TICK("Broker tick volume (not centralized exchange volume)"),
    QUOTED("Quoted volume (offered, not traded)"),
    SYNTHETIC_FIXTURE("Synthetic fixture volume (not market volume)"),
    UNKNOWN("Volume of unknown meaning"),
    UNSUPPORTED("Volume not supported by this feed"),
}

data class FeedIdentity(
    val feedId: String,
    val displayName: String,
    val providerName: String,
    val sourceKind: DataSourceKind,
    val isSynthetic: Boolean,
    val licenseLabel: String,
    val providerLegalNote: String,
) {
    /** Static badge. It never says LIVE; use [badgeFor] when freshness/connection are known. */
    val displayBadge: String
        get() = when (sourceKind) {
            DataSourceKind.SYNTHETIC_DEMO -> "SYNTHETIC DEMO FEED"
            DataSourceKind.NOT_CONFIGURED -> "NOT CONFIGURED"
            DataSourceKind.DELAYED_LICENSED -> "DELAYED FEED"
            DataSourceKind.IMPORTED_FILE -> if (isSynthetic) "IMPORTED SYNTHETIC DATA" else "IMPORTED HISTORY"
            DataSourceKind.LIVE_LICENSED -> if (isSynthetic) "SYNTHETIC DEMO FEED" else "LICENSED FEED"
        }

    /** True only for a non-synthetic licensed live feed. */
    val isLiveCapable: Boolean
        get() = sourceKind == DataSourceKind.LIVE_LICENSED && !isSynthetic

    /** The word LIVE is allowed only for a live-capable feed with fresh data and a connected state. */
    fun liveLabelAllowed(freshness: DataFreshness, connection: MarketConnectionState?): Boolean =
        isLiveCapable && freshness == DataFreshness.FRESH && connection == MarketConnectionState.CONNECTED

    fun badgeFor(freshness: DataFreshness, connection: MarketConnectionState?): String = when (sourceKind) {
        DataSourceKind.SYNTHETIC_DEMO -> "SYNTHETIC DEMO FEED"
        DataSourceKind.NOT_CONFIGURED -> "NOT CONFIGURED"
        DataSourceKind.DELAYED_LICENSED -> "DELAYED FEED"
        DataSourceKind.IMPORTED_FILE -> displayBadge
        DataSourceKind.LIVE_LICENSED -> when {
            isSynthetic -> "SYNTHETIC DEMO FEED"
            !liveLabelAllowed(freshness, connection) -> when (freshness) {
                DataFreshness.FRESH -> "LICENSED FEED"
                else -> "LICENSED FEED · ${freshness.label.uppercase()}"
            }
            else -> "LIVE"
        }
    }
}

data class ProviderCapabilities(
    val historicalOhlc: Boolean,
    val liveOhlc: Boolean,
    val ticks: Boolean,
    val bidAsk: Boolean,
    val spread: Boolean,
    val volumeSemantics: VolumeSemantics,
    val marketSessions: Boolean,
    val tradingCalendar: Boolean,
)

data class HistoryRequest(
    val instrument: Instrument,
    val timeframe: Timeframe,
    val limit: Int = 240,
    val asOfEpochMs: Long? = null,
    /** Only bars that open at or after this time. A live feed uses it to ask for the bars it does not have yet. */
    val sinceEpochMs: Long? = null,
)

/** Port result. Failures are explicit values; providers do not throw across the port. */
sealed interface ProviderResult<out T> {
    data class Success<T>(val value: T) : ProviderResult<T>
    data class Failure(
        val code: String,
        val message: String,
        val isTransient: Boolean = false,
        val missingRequirement: String? = null,
        /** Wait the provider asked for before the next request, when it gave one. */
        val retryAfterMs: Long? = null,
    ) : ProviderResult<Nothing>
}

/** Normalized provider events. Provider timestamps are UTC epoch milliseconds. */
sealed interface MarketDataEvent {
    val instrumentId: InstrumentId
    val providerTimestampMs: Long

    data class CandleUpdate(
        override val instrumentId: InstrumentId,
        val timeframe: Timeframe,
        val candle: Candle,
        override val providerTimestampMs: Long,
        val isClosed: Boolean,
    ) : MarketDataEvent

    data class QuoteUpdate(
        override val instrumentId: InstrumentId,
        val bid: Double,
        val ask: Double,
        override val providerTimestampMs: Long,
    ) : MarketDataEvent

    data class TickTrade(
        override val instrumentId: InstrumentId,
        val price: Double,
        val size: Double,
        val side: String?,
        override val providerTimestampMs: Long,
    ) : MarketDataEvent
}
