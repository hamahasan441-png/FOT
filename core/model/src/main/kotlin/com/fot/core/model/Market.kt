package com.fot.core.model

import kotlinx.serialization.Serializable

@Serializable
@JvmInline
value class InstrumentId(val value: String)

@Serializable
enum class AssetClass(val label: String) {
    FX("FX"),
    METAL("Metal"),
    INDEX("Index"),
    CRYPTO("Crypto"),
    EQUITY("Equity"),
    FUTURE("Future"),
    UNKNOWN("Unknown"),
}

/** Display timeframes available in Phase 2. This set is not an approved instrument/timeframe universe. */
@Serializable
enum class Timeframe(val label: String, val minutes: Int) {
    M1("1m", 1),
    M5("5m", 5),
    M15("15m", 15),
    M30("30m", 30),
    H1("1H", 60),
    H4("4H", 240),
    D1("1D", 1440),
}

@Serializable
data class Instrument(
    val id: InstrumentId,
    val symbol: String,
    val displayName: String,
    val assetClass: AssetClass,
    val quoteCurrency: String,
    val pricePrecision: Int,
    val tickSize: Double,
    val demoOnly: Boolean = true,
    /** The amounts that the exchange accepts, or null when nobody has read them. */
    val lot: LotSize? = null,
)

/** The smallest and largest amount of one order and the step between amounts, as the exchange stated them at [readAtMs]. */
@Serializable
data class LotSize(val step: Double, val min: Double, val max: Double, val readAtMs: Long)

@Serializable
enum class MarketStatus(val label: String) {
    OPEN("Open"),
    CLOSED("Closed"),
    HALTED("Halted"),
    UNKNOWN("Unknown"),
}

@Serializable
enum class DataFreshness(val label: String) {
    FRESH("Fresh"),
    DELAYED("Delayed"),
    STALE("Stale"),
    INCOMPLETE("Incomplete"),
    UNAVAILABLE("Unavailable"),
    UNKNOWN("Unknown"),
}

@Serializable
enum class ConnectionState(val label: String) {
    CONNECTED("Connected"),
    RECONNECTING("Reconnecting"),
    OFFLINE("Offline"),
    ERROR("Error"),
    READ_ONLY("Read-only"),
    DEMO("Demo"),
    NOT_CONFIGURED("Not configured"),
    SYNTHETIC("Synthetic demo feed"),
}

@Serializable
data class Quote(
    val instrumentId: InstrumentId,
    val bid: Double,
    val ask: Double,
    val last: Double,
    val changePercent: Double,
    val asOfEpochMs: Long,
    val freshness: DataFreshness,
    val isSynthetic: Boolean = true,
) {
    val spread: Double get() = ask - bid
}

@Serializable
data class Candle(
    val openTimeEpochMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    /** What was paid for [volume], in the quote currency. Null when the source does not state it. */
    val tradedValue: Double? = null,
    /** The part of [volume] that buyers took from the order book. Null when the source does not state it. */
    val boughtVolume: Double? = null,
) {
    /** Volume that buyers took minus volume that sellers took, or null when the source does not state it. */
    val volumeDelta: Double? get() = boughtVolume?.let { 2 * it - volume }
}

/** These bars in time order as one bar. A detail that one of them lacks is not known for the whole. */
fun List<Candle>.asOneBar(openTimeEpochMs: Long = first().openTimeEpochMs): Candle {
    fun total(of: (Candle) -> Double?): Double? {
        var sum = 0.0
        for (c in this) sum += of(c) ?: return null
        return sum
    }
    return Candle(openTimeEpochMs, first().open, maxOf { it.high }, minOf { it.low }, last().close, sumOf { it.volume },
        total { it.tradedValue }, total { it.boughtVolume })
}

@Serializable
data class WatchlistRow(
    val instrument: Instrument,
    val quote: Quote,
    val marketStatus: MarketStatus,
    val alertEnabled: Boolean = false,
    val stale: Boolean = quote.freshness != DataFreshness.FRESH,
)

@Serializable
data class FeedStatus(
    val feedName: String,
    val connection: ConnectionState,
    val freshness: DataFreshness,
    val asOfLabel: String,
    val isSynthetic: Boolean = true,
)
