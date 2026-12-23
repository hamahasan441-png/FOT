package com.fot.core.charts.orderflow

import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.VolumeProfileCalculator
import com.fot.core.indicators.VolumeProfileResult
import com.fot.core.model.Candle

enum class OrderFlowAvailability(val label: String) {
    AVAILABLE("Available · stated by the source"),
    AVAILABLE_OHLCV_APPROXIMATION("Available · OHLCV approximation"),
    NOT_AVAILABLE("Not available · required data absent"),
    NOT_CONFIGURED("Not configured · no licensed provider"),
}

data class OrderFlowCapability(
    val id: String,
    val title: String,
    val availability: OrderFlowAvailability,
    val note: String,
    val approximation: Boolean = false,
)

data class SessionVolumeProfile(
    val sessionLabel: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val profile: VolumeProfileResult,
)

data class OrderFlowSnapshot(
    val capabilities: List<OrderFlowCapability>,
    val profile: VolumeProfileResult?,
    val fixedRangeProfile: VolumeProfileResult?,
    val sessions: List<SessionVolumeProfile>,
    val vwap: List<Double?>,
    val anchoredVwap: List<Double?>,
    val approximationNote: String,
    val volumeSemanticsLabel: String,
    val unavailableLayers: List<String>,
    /** Buyers against sellers. Null when the source does not state the buy volume. */
    val delta: VolumeDelta? = null,
)

/** Volume that buyers took minus volume that sellers took: the last bar and the sum of the last [bars] bars. */
data class VolumeDelta(val last: Double, val sum: Double, val bars: Int)

/**
 * Order-flow / institutional analytics bounded by what the data can legitimately support.
 * With OHLCV bars we expose volume-profile approximations, VWAP and anchored VWAP only.
 * Delta is there when the source states the buy volume of every bar.
 * Footprint, bid/ask imbalance, liquidity heatmap, market depth, auction-market theory
 * and absorption/exhaustion need ticks/order book data and are NOT AVAILABLE (never fabricated
 * from OHLC bars).
 */
object OrderFlowCapabilities {
    const val VOLUME_PROFILE = "volume_profile"
    const val SESSION_VOLUME_PROFILE = "session_volume_profile"
    const val FIXED_RANGE_VOLUME_PROFILE = "fixed_range_volume_profile"
    const val VALUE_AREA = "value_area"
    const val POC = "poc"
    const val VWAP = "vwap"
    const val ANCHORED_VWAP = "anchored_vwap"
    const val DELTA = "delta"
    const val FOOTPRINT = "footprint"
    const val BID_ASK_IMBALANCE = "bid_ask_imbalance"
    const val LIQUIDITY_HEATMAP = "liquidity_heatmap"
    const val MARKET_DEPTH = "market_depth"
    const val AUCTION_MARKET_THEORY = "auction_market_theory"
    const val ABSORPTION_EXHAUSTION = "absorption_exhaustion"

    fun all(
        hasVolume: Boolean,
        hasTicks: Boolean = false,
        hasBidAsk: Boolean = false,
        hasDepth: Boolean = false,
        hasBuyVolume: Boolean = false,
    ): List<OrderFlowCapability> {
        val ohlcvNote = if (hasVolume) {
            "Computed from candle volume as an OHLCV approximation (each candle's volume spread uniformly across its high-low range); not tick or order-flow data."
        } else {
            "No volume values in the active series; volume-based analytics are unavailable."
        }
        fun ohlcv(id: String, title: String, approx: Boolean = true) = OrderFlowCapability(
            id = id,
            title = title,
            availability = if (hasVolume) OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION else OrderFlowAvailability.NOT_AVAILABLE,
            note = ohlcvNote,
            approximation = approx,
        )
        fun tickOnly(id: String, title: String, source: Boolean) = OrderFlowCapability(
            id = id,
            title = title,
            availability = if (source) OrderFlowAvailability.NOT_CONFIGURED else OrderFlowAvailability.NOT_AVAILABLE,
            note = if (source) {
                "$title: raw tick/depth data exists but no licensed order-flow analysis provider is configured."
            } else {
                "$title requires tick / bid-ask / order-book data that the active OHLCV feed does not provide. FOT does not fabricate tick data from candles. OTC FX also has no single centralized order book."
            },
        )
        return listOf(
            ohlcv(VOLUME_PROFILE, "Volume Profile"),
            ohlcv(SESSION_VOLUME_PROFILE, "Session Volume Profile"),
            ohlcv(FIXED_RANGE_VOLUME_PROFILE, "Fixed Range Volume Profile"),
            ohlcv(VALUE_AREA, "Value Area High / Low"),
            ohlcv(POC, "Point of Control"),
            OrderFlowCapability(VWAP, "VWAP", if (hasVolume) OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION else OrderFlowAvailability.NOT_AVAILABLE, "Session VWAP resets each UTC day; uses supplied synthetic/broker tick volume.", approximation = true),
            OrderFlowCapability(ANCHORED_VWAP, "Anchored VWAP", if (hasVolume) OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION else OrderFlowAvailability.NOT_AVAILABLE, "Anchored at the selected candle; uses supplied synthetic/broker tick volume.", approximation = true),
            if (hasBuyVolume) OrderFlowCapability(DELTA, "Delta", OrderFlowAvailability.AVAILABLE, "The source states how much of each candle's volume buyers took from the order book.")
            else tickOnly(DELTA, "Delta", hasTicks),
            tickOnly(FOOTPRINT, "Footprint", hasTicks),
            tickOnly(BID_ASK_IMBALANCE, "Bid/Ask imbalance", hasBidAsk),
            tickOnly(LIQUIDITY_HEATMAP, "Liquidity heatmap", hasDepth),
            tickOnly(MARKET_DEPTH, "Market depth", hasDepth),
            tickOnly(AUCTION_MARKET_THEORY, "Auction Market Theory", hasTicks && hasDepth),
            tickOnly(ABSORPTION_EXHAUSTION, "Absorption / exhaustion", hasTicks),
        )
    }
}

object OrderFlowAnalytics {
    private const val DELTA_BARS = 60
    const val OHLCV_APPROXIMATION_NOTE =
        "OHLCV approximation: each candle's volume is spread uniformly across its high-low range. This is not tick/order-flow data and does not identify buyer/seller aggressor."
    const val VOLUME_SEMANTICS_NOTE =
        "Volume is the supplied candle volume (synthetic fixture or broker tick volume), not centralized exchange volume."

    fun hasVolume(candles: List<Candle>): Boolean = candles.any { it.volume.isFinite() && it.volume > 0.0 }

    fun volumeProfile(
        candles: List<Candle>,
        fromIndex: Int = 0,
        toIndex: Int = candles.lastIndex,
        bins: Int = 24,
        valueAreaPercent: Double = 70.0,
        anchorIndex: Int? = null,
    ): VolumeProfileResult? {
        if (!hasVolume(candles) || candles.isEmpty()) return null
        val from = fromIndex.coerceIn(0, candles.lastIndex)
        val to = toIndex.coerceIn(from, candles.lastIndex)
        if (to < from) return null
        return VolumeProfileCalculator.compute(candles, from, to, bins.coerceIn(4, 100), valueAreaPercent.coerceIn(10.0, 95.0), anchorIndex)
    }

    fun sessionProfiles(candles: List<Candle>, bins: Int = 24, valueAreaPercent: Double = 70.0): List<SessionVolumeProfile> {
        if (!hasVolume(candles)) return emptyList()
        val dayMs = 86_400_000L
        val grouped = candles.mapIndexed { index, c ->
            (c.openTimeEpochMs / dayMs) to index
        }.groupBy({ it.first }, { it.second })
        return grouped.entries.sortedBy { it.key }.mapNotNull { (day, indices) ->
            val from = indices.min()
            val to = indices.max()
            val profile = VolumeProfileCalculator.compute(candles, from, to, bins.coerceIn(4, 100), valueAreaPercent.coerceIn(10.0, 95.0), null)
            SessionVolumeProfile(
                sessionLabel = "UTC day ${utcDayLabel(day)} (synthetic session bucketing)",
                startEpochMs = candles[from].openTimeEpochMs,
                endEpochMs = candles[to].openTimeEpochMs,
                profile = profile,
            )
        }
    }

    private fun utcDayLabel(dayIndex: Long): String {
        val daysSinceEpoch = dayIndex
        // Deterministic civil date from days since 1970-01-01 (Howard Hinnant's algorithm).
        val z = daysSinceEpoch + 719468
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val year = if (m <= 2) y + 1 else y
        return String.format(java.util.Locale.US, "%04d-%02d-%02d", year, m, d)
    }

    fun vwap(candles: List<Candle>): List<Double?> =
        IndicatorRegistry.compute("vwap", IndicatorInput(candles))?.output("vwap") ?: List(candles.size) { null }

    fun anchoredVwap(candles: List<Candle>, anchorIndex: Int): List<Double?> {
        if (candles.isEmpty() || !hasVolume(candles)) return List(candles.size) { null }
        val anchor = anchorIndex.coerceIn(0, candles.lastIndex).toDouble()
        return IndicatorRegistry.compute(
            "anchored_vwap",
            IndicatorInput(candles, params = mapOf("anchorIndex" to anchor)),
        )?.output("anchored_vwap") ?: List(candles.size) { null }
    }

    fun analyze(
        candles: List<Candle>,
        fromIndex: Int = 0,
        toIndex: Int = candles.lastIndex,
        anchorIndex: Int? = null,
        bins: Int = 24,
        valueAreaPercent: Double = 70.0,
    ): OrderFlowSnapshot {
        val hasVolume = hasVolume(candles)
        val delta = volumeDelta(candles)
        val capabilities = OrderFlowCapabilities.all(hasVolume = hasVolume, hasBuyVolume = delta != null)
        val profile = if (hasVolume) volumeProfile(candles, fromIndex, toIndex, bins, valueAreaPercent, anchorIndex) else null
        val sessions = if (hasVolume && candles.isNotEmpty()) sessionProfiles(candles, bins, valueAreaPercent) else emptyList()
        val anchor = anchorIndex ?: (candles.size / 3).coerceAtLeast(0)
        val anchored = if (hasVolume) anchoredVwap(candles, anchor) else List(candles.size) { null }
        return OrderFlowSnapshot(
            capabilities = capabilities,
            profile = profile,
            fixedRangeProfile = if (hasVolume && candles.isNotEmpty()) {
                volumeProfile(candles, fromIndex, toIndex, bins, valueAreaPercent, null)
            } else {
                null
            },
            sessions = sessions,
            vwap = if (hasVolume) vwap(candles) else List(candles.size) { null },
            anchoredVwap = anchored,
            approximationNote = OHLCV_APPROXIMATION_NOTE,
            volumeSemanticsLabel = VOLUME_SEMANTICS_NOTE,
            unavailableLayers = capabilities.filter { it.availability != OrderFlowAvailability.AVAILABLE && it.availability != OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION }.map { it.title },
            delta = delta,
        )
    }

    /** From the bars at the end that all have a buy volume, at most [DELTA_BARS]. */
    fun volumeDelta(candles: List<Candle>): VolumeDelta? {
        val recent = candles.takeLast(DELTA_BARS).takeLastWhile { it.boughtVolume != null }.map { it.volumeDelta!! }
        return if (recent.isEmpty()) null else VolumeDelta(recent.last(), recent.sum(), recent.size)
    }
}
