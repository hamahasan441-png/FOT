package com.fot.core.p23.quant

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.UUID

/** Asset families supported by the P2.3.1 institutional terminal. */
enum class QuantMarketType(val label: String) {
    CRYPTO("Crypto"),
    FOREX("Forex"),
}

/** Data-quality labels used across the institutional quant engines. */
enum class QuantDataQuality(val label: String) {
    VERIFIED("Verified"),
    GOOD("Good"),
    DEGRADED("Degraded"),
    UNKNOWN("Unknown"),
    UNAVAILABLE("Unavailable"),
}

/**
 * Explicit provenance for every market-data event. A synthetic or proxy source is never
 * promoted to a verified exchange or broker feed by the engines.
 */
data class QuantProvenance(
    val providerId: String,
    val venue: String,
    val feedId: String,
    val sourceKind: SourceKind,
    val isSynthetic: Boolean,
    val volumeSemantics: VolumeSemantics,
    val capturedAtMs: Long,
    val quality: QuantDataQuality,
    val licenseLabel: String,
    val notes: List<String> = emptyList(),
)

enum class SourceKind {
    EXCHANGE_TRADE_STREAM,
    EXCHANGE_BOOK_STREAM,
    BROKER_TICK_STREAM,
    BROKER_OHLCV,
    EXCHANGE_OHLCV,
    SYNTHETIC_FIXTURE,
    DERIVED_PROXY,
    UNAVAILABLE,
}

enum class VolumeSemantics(val label: String) {
    REAL_TRADE_VOLUME("Real trade volume"),
    REAL_BASE_VOLUME("Real base-asset volume"),
    REAL_QUOTE_VOLUME("Real quote-currency volume"),
    BROKER_TICK_VOLUME("Broker tick volume (not centralized volume)"),
    OHLCV_BAR_VOLUME("OHLCV bar volume (not trade-by-trade data)"),
    SYNTHETIC_VOLUME("Synthetic fixture volume (not market volume)"),
    UNKNOWN("Unknown volume semantics"),
    /** The source has no volume; bar volume is a placeholder and must not be used (V5 H01). */
    ABSENT("No volume in source (unavailable)"),
}

/** False when the bar's source had no volume (V5 H01): volume engines skip such bars. */
val QuantBar.hasRealVolume: Boolean get() = provenance.volumeSemantics != VolumeSemantics.ABSENT

const val VOLUME_ABSENT_WARNING = "Source has no volume: volume-based analysis is unavailable for these bars; no volume was assumed."

enum class AggressorSide { BUY, SELL, UNKNOWN }

enum class TradeClassificationMethod {
    PROVIDER_MAKER_TAKER_FLAG,
    PROVIDER_AGGRESSOR_FLAG,
    ESTIMATED_UP_TICK,
    ESTIMATED_QUOTE_RULE,
    UNKNOWN,
}

/** A single trade event. OHLCV bars are never converted into TradeEvent objects. */
data class TradeEvent(
    val tradeId: String,
    val sequence: Long?,
    val timestampMs: Long,
    val price: BigDecimal,
    val quantity: BigDecimal,
    val instrument: String,
    val venue: String,
    val providerId: String,
    val aggressorSide: AggressorSide,
    val classificationMethod: TradeClassificationMethod,
    val estimatedSide: Boolean,
    val provenance: QuantProvenance,
) {
    init {
        require(price > BigDecimal.ZERO) { "Trade price must be positive" }
        require(quantity > BigDecimal.ZERO) { "Trade quantity must be positive" }
        require(tradeId.isNotBlank()) { "Trade id is required" }
    }
}

/** A resting order-book level. Book snapshots are only built from real captured books. */
data class BookLevel(val price: BigDecimal, val size: BigDecimal) {
    init {
        require(price > BigDecimal.ZERO) { "Book price must be positive" }
        require(size >= BigDecimal.ZERO) { "Book size must be non-negative" }
    }
}

enum class BookSyncState(val label: String) {
    INITIALIZING("Initializing"),
    SYNCHRONIZED("Synchronized"),
    STALE("Stale"),
    DESYNCHRONIZED("Desynchronized"),
    RECONNECTING("Reconnecting"),
    ERROR("Error"),
    UNKNOWN("Unknown"),
}

data class BookSnapshot(
    val symbol: String,
    val venue: String,
    val providerId: String,
    val timestampMs: Long,
    val bids: List<BookLevel>,
    val asks: List<BookLevel>,
    val sequence: Long?,
    val syncState: BookSyncState,
    val isCompleteSnapshot: Boolean,
    val provenance: QuantProvenance,
) {
    val hasBothSides: Boolean get() = bids.isNotEmpty() && asks.isNotEmpty()
    val isUsable: Boolean
        get() = isCompleteSnapshot && syncState == BookSyncState.SYNCHRONIZED && hasBothSides
}

enum class QuantTimeframe(val label: String, val minutes: Int) {
    M1("1m", 1),
    M3("3m", 3),
    M5("5m", 5),
    M15("15m", 15),
    M30("30m", 30),
    H1("1H", 60),
    H4("4H", 240),
    D1("1D", 1440),
    CUSTOM("Custom", 0);

    val durationMs: Long get() = minutes * 60_000L
}

/** Minimal immutable OHLCV bar used by engines that accept bar data as a fallback. */
data class QuantBar(
    val openTimeMs: Long,
    val closeTimeMs: Long,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
    val instrument: String,
    val provenance: QuantProvenance,
    /** The part of [volume] that buyers took, when the exchange states it. */
    val boughtVolume: BigDecimal? = null,
) {
    init {
        require(open > BigDecimal.ZERO && high > BigDecimal.ZERO && low > BigDecimal.ZERO && close > BigDecimal.ZERO) {
            "Bar prices must be positive"
        }
        require(high >= low) { "Bar high must be >= low" }
        require(volume >= BigDecimal.ZERO) { "Bar volume must be non-negative" }
        require(closeTimeMs >= openTimeMs) { "Bar close time must be >= open time" }
    }
}

object QuantMath {
    val MC: MathContext = MathContext(16, RoundingMode.HALF_UP)
    val ZERO: BigDecimal = BigDecimal.ZERO
    val ONE: BigDecimal = BigDecimal.ONE
    val HUNDRED: BigDecimal = BigDecimal(100)

    fun bd(value: Double): BigDecimal = BigDecimal.valueOf(value)
    fun bd(value: String): BigDecimal = BigDecimal(value)

    fun ratio(numerator: BigDecimal, denominator: BigDecimal): BigDecimal =
        if (denominator.compareTo(ZERO) == 0) ZERO else numerator.divide(denominator, MC)

    fun pct(numerator: BigDecimal, denominator: BigDecimal): BigDecimal =
        ratio(numerator, denominator).multiply(HUNDRED)

    fun sqrt(value: BigDecimal): BigDecimal {
        if (value <= ZERO) return ZERO
        return value.sqrt(MC)
    }

    fun abs(value: BigDecimal): BigDecimal = value.abs()

    fun max(a: BigDecimal, b: BigDecimal): BigDecimal = if (a >= b) a else b
    fun min(a: BigDecimal, b: BigDecimal): BigDecimal = if (a <= b) a else b

    fun quantize(value: BigDecimal, tickSize: BigDecimal): BigDecimal {
        require(tickSize > ZERO) { "Tick size must be positive" }
        return value.divide(tickSize, 0, RoundingMode.HALF_UP).multiply(tickSize)
    }

    fun floorToTick(value: BigDecimal, tickSize: BigDecimal): BigDecimal {
        require(tickSize > ZERO) { "Tick size must be positive" }
        return value.divide(tickSize, 0, RoundingMode.FLOOR).multiply(tickSize)
    }

    fun isOnTick(value: BigDecimal, tickSize: BigDecimal): Boolean =
        value.remainder(tickSize).compareTo(ZERO) == 0

    /** Robust dispersion: median absolute deviation scaled to a normal-consistent estimate. */
    fun median(values: List<BigDecimal>): BigDecimal? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else sorted[mid - 1].add(sorted[mid]).divide(BigDecimal(2), MC)
    }

    fun mad(values: List<BigDecimal>, median: BigDecimal): BigDecimal? {
        if (values.isEmpty()) return null
        val deviations = values.map { (it - median).abs() }.sorted()
        val mid = deviations.size / 2
        val raw = if (deviations.size % 2 == 1) deviations[mid] else deviations[mid - 1].add(deviations[mid]).divide(BigDecimal(2), MC)
        return raw.multiply(BigDecimal("1.4826"), MC)
    }

    fun percentile(values: List<BigDecimal>, percentile: Double): BigDecimal? = percentileOfSorted(values.sorted(), percentile)

    fun percentileOfSorted(sorted: List<BigDecimal>, percentile: Double): BigDecimal? {
        if (sorted.isEmpty()) return null
        val p = percentile.coerceIn(0.0, 100.0) / 100.0
        val pos = p * (sorted.size - 1)
        val lower = pos.toInt()
        val upper = kotlin.math.min(sorted.size - 1, lower + 1)
        val weight = BigDecimal.valueOf(pos - lower)
        return sorted[lower].multiply(BigDecimal.ONE.subtract(weight)).add(sorted[upper].multiply(weight))
    }

    fun stableId(prefix: String, vararg parts: Any?): String {
        val raw = parts.joinToString("|") { it?.toString() ?: "" }
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { "%02x".format(it) }
        return "${prefix}_$hex"
    }

    fun newTraceId(prefix: String): String = "${prefix}_${UUID.randomUUID().toString().take(12)}"
}
