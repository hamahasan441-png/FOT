package com.fot.core.model

@JvmInline
value class InstrumentId(val value: String)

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
enum class Timeframe(val label: String, val minutes: Int) {
    M1("1m", 1),
    M5("5m", 5),
    M15("15m", 15),
    M30("30m", 30),
    H1("1H", 60),
    H4("4H", 240),
    D1("1D", 1440),
}

data class Instrument(
    val id: InstrumentId,
    val symbol: String,
    val displayName: String,
    val assetClass: AssetClass,
    val quoteCurrency: String,
    val pricePrecision: Int,
    val tickSize: Double,
    val demoOnly: Boolean = true,
)

enum class MarketStatus(val label: String) {
    OPEN("Open"),
    CLOSED("Closed"),
    HALTED("Halted"),
    UNKNOWN("Unknown"),
}

enum class DataFreshness(val label: String) {
    FRESH("Fresh"),
    DELAYED("Delayed"),
    STALE("Stale"),
    INCOMPLETE("Incomplete"),
    UNAVAILABLE("Unavailable"),
    UNKNOWN("Unknown"),
}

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

data class Candle(
    val openTimeEpochMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
)

data class WatchlistRow(
    val instrument: Instrument,
    val quote: Quote,
    val marketStatus: MarketStatus,
    val alertEnabled: Boolean = false,
    val stale: Boolean = quote.freshness != DataFreshness.FRESH,
)

data class FeedStatus(
    val feedName: String,
    val connection: ConnectionState,
    val freshness: DataFreshness,
    val asOfLabel: String,
    val isSynthetic: Boolean = true,
)
