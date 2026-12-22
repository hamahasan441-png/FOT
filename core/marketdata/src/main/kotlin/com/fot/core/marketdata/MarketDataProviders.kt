package com.fot.core.marketdata

import com.fot.core.charts.SyntheticCandles
import com.fot.core.common.FixedClock
import com.fot.core.common.FotClock
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe

/** Port for a market-data provider. Real providers are NOT CONFIGURED in P2.1. */
interface MarketDataProvider {
    val identity: FeedIdentity
    fun capabilities(): ProviderCapabilities
    fun loadHistory(request: HistoryRequest): ProviderResult<List<Candle>>
    fun poll(request: HistoryRequest): ProviderResult<List<MarketDataEvent>>
}

/** Exact missing items for production live market data. Never invent credentials or entitlements. */
object LiveDataRequirements {
    const val STATUS = "NOT CONFIGURED"
    const val PROVIDER_NAME = "Not configured"

    fun missing(): List<String> = listOf(
        "Approved market-data provider selection (D13-03 UNDECIDED)",
        "Licensed market-data agreement and redistribution rights (D13-04 UNDECIDED)",
        "Provider credentials stored through the approved secret mechanism (never in APK, repository or preferences)",
        "Verified asset-class coverage and entitlements per provider (FX, metals, indices, crypto)",
        "Entitlement/attestation validation required by the licence, if any",
    )

    fun describe(): String =
        "Live market data is NOT CONFIGURED (D13-03 / D13-04 UNDECIDED). Missing: " + missing().joinToString("; ") + "."
}

/**
 * Deterministic synthetic DEMO provider.
 * It produces fixture candles only. Ticks and bid/ask are declared unavailable so no synthetic
 * tick or quote data can be misrepresented as real market data. Connection state is always
 * SYNTHETIC_DEMO, never CONNECTED/LIVE.
 */
class SyntheticMarketDataProvider(private val clock: FotClock = FixedClock) : MarketDataProvider {
    override val identity: FeedIdentity = FeedIdentity(
        feedId = FEED_ID,
        displayName = "Synthetic demo feed",
        providerName = "FOT deterministic fixture generator",
        sourceKind = DataSourceKind.SYNTHETIC_DEMO,
        isSynthetic = true,
        licenseLabel = "Internal synthetic fixture — not licensed market data",
        providerLegalNote = "Deterministic synthetic candles for DEMO, tests and screenshots only. Not market data. No tick, bid/ask or order-book data exists.",
    )

    override fun capabilities(): ProviderCapabilities = ProviderCapabilities(
        historicalOhlc = true,
        liveOhlc = true, // synthetic replay only; never presented as live market data
        ticks = false,
        bidAsk = false,
        spread = false,
        volumeSemantics = VolumeSemantics.SYNTHETIC_FIXTURE,
        marketSessions = false,
        tradingCalendar = false,
    )

    override fun loadHistory(request: HistoryRequest): ProviderResult<List<Candle>> {
        if (request.limit <= 0) {
            return ProviderResult.Failure("INVALID_REQUEST", "limit must be positive")
        }
        if (!request.instrument.demoOnly) return refuseRealInstrument(request.instrument)
        val capped = request.limit.coerceAtMost(MAX_BARS)
        val stepMs = request.timeframe.minutes * 60_000L
        val asOf = request.asOfEpochMs
        val series: List<Candle> = if (asOf != null) {
            // Anchor the synthetic window so the last open time is at or before the requested as-of time.
            val alignedEnd = ((asOf / stepMs) + 1L) * stepMs
            generateSeries(request.instrument, request.timeframe, capped, endTimeMs = alignedEnd)
                .filter { it.openTimeEpochMs <= asOf }
        } else {
            generateSeries(request.instrument, request.timeframe, capped + 1).takeLast(capped)
        }
        return ProviderResult.Success(series)
    }

    override fun poll(request: HistoryRequest): ProviderResult<List<MarketDataEvent>> {
        if (request.limit <= 0) {
            return ProviderResult.Failure("INVALID_REQUEST", "limit must be positive")
        }
        if (!request.instrument.demoOnly) return refuseRealInstrument(request.instrument)
        val series = generateSeries(request.instrument, request.timeframe, 2)
        val last = series.last()
        val stepMs = request.timeframe.minutes * 60_000L
        val event = MarketDataEvent.CandleUpdate(
            instrumentId = request.instrument.id,
            timeframe = request.timeframe,
            candle = last,
            providerTimestampMs = last.openTimeEpochMs + stepMs,
            isClosed = true,
        )
        return ProviderResult.Success(listOf(event))
    }

    /** An instrument of a real feed never gets generated bars, whatever state that feed is in. */
    private fun refuseRealInstrument(instrument: Instrument) =
        ProviderResult.Failure("NOT_A_DEMO_INSTRUMENT", "${instrument.symbol} comes from a real feed. No demo bars are generated for it.")

    /** Synthetic simulated update only; documented label must travel with it. */
    val updateLabel: String = "Synthetic simulated bar (deterministic fixture replay, not live market data)"

    private fun generateSeries(
        instrument: Instrument,
        timeframe: Timeframe,
        count: Int,
        endTimeMs: Long = SyntheticCandles.DEFAULT_END_TIME_MS,
    ): List<Candle> =
        SyntheticCandles.generate(
            count = count,
            timeframeMinutes = timeframe.minutes,
            startPrice = startPrice(instrument),
            seed = 1_000L + instrument.symbol.hashCode().toLong() * 17L + timeframe.minutes,
            endTimeMs = endTimeMs,
            volatilityPct = volatility(instrument),
            volumeBase = 5_000.0,
        )

    companion object {
        const val FEED_ID = "synthetic-demo-fixture"
        const val MAX_BARS = 100_000

        fun startPrice(instrument: Instrument): Double = when (instrument.id.value.uppercase()) {
            "EURUSD" -> 1.0850
            "XAUUSD" -> 4_302.0
            "NAS100" -> 25_140.0
            "BTCUSD" -> 86_900.0
            else -> 100.0
        }

        fun volatility(instrument: Instrument): Double = when (instrument.id.value.uppercase()) {
            "EURUSD" -> 0.00045
            "XAUUSD" -> 0.00080
            "NAS100" -> 0.00070
            "BTCUSD" -> 0.00160
            else -> 0.0009
        }
    }
}

/**
 * Live provider placeholder. Every call fails closed with NOT_CONFIGURED and names the exact
 * missing provider, licence, credential and entitlement items. It performs no network access.
 */
class NotConfiguredLiveProvider : MarketDataProvider {
    override val identity: FeedIdentity = FeedIdentity(
        feedId = FEED_ID,
        displayName = "Live licensed feed",
        providerName = LiveDataRequirements.PROVIDER_NAME,
        sourceKind = DataSourceKind.NOT_CONFIGURED,
        isSynthetic = false,
        licenseLabel = "No market-data licence configured (D13-04 UNDECIDED)",
        providerLegalNote = LiveDataRequirements.describe(),
    )

    override fun capabilities(): ProviderCapabilities = ProviderCapabilities(
        historicalOhlc = false,
        liveOhlc = false,
        ticks = false,
        bidAsk = false,
        spread = false,
        volumeSemantics = VolumeSemantics.UNSUPPORTED,
        marketSessions = false,
        tradingCalendar = false,
    )

    override fun loadHistory(request: HistoryRequest): ProviderResult<List<Candle>> = failure()

    override fun poll(request: HistoryRequest): ProviderResult<List<MarketDataEvent>> = failure()

    private fun failure(): ProviderResult.Failure = ProviderResult.Failure(
        code = "LIVE_DATA_NOT_CONFIGURED",
        message = LiveDataRequirements.describe(),
        isTransient = false,
        missingRequirement = LiveDataRequirements.missing().joinToString(" | "),
    )

    companion object {
        const val FEED_ID = "live-not-configured"
    }
}

/** Registry of available providers. Production live status is always NOT CONFIGURED here. */
class MarketDataProviderRegistry(clock: FotClock = FixedClock) {
    val synthetic: SyntheticMarketDataProvider = SyntheticMarketDataProvider(clock)
    val notConfiguredLive: NotConfiguredLiveProvider = NotConfiguredLiveProvider()
    val all: List<MarketDataProvider> = listOf(synthetic, notConfiguredLive)
    val defaultProvider: MarketDataProvider = synthetic

    fun byId(feedId: String): MarketDataProvider? = all.firstOrNull { it.identity.feedId == feedId }

    companion object {
        const val PRODUCTION_LIVE_STATUS: String = LiveDataRequirements.STATUS
    }
}

/** Per-asset-class live coverage. Nothing is verified or licensed in P2.1. */
object LiveMarketCoverage {
    data class Coverage(val assetClass: com.fot.core.model.AssetClass, val status: String, val provider: String?, val note: String)

    fun snapshot(): List<Coverage> = com.fot.core.model.AssetClass.entries
        .filter { it != com.fot.core.model.AssetClass.UNKNOWN }
        .map { assetClass ->
            Coverage(
                assetClass = assetClass,
                status = LiveDataRequirements.STATUS,
                provider = null,
                note = "No licensed live provider configured for ${assetClass.label} (D13-03 / D13-04 UNDECIDED).",
            )
        }

    /** True when no asset class has a verified live provider + licence. */
    val allUnverified: Boolean get() = snapshot().all { it.status == LiveDataRequirements.STATUS }
}

/** Convenience factory for a synthetic instrument not present in fixtures (tests, replay). */
fun syntheticInstrument(symbol: String, assetClass: com.fot.core.model.AssetClass = com.fot.core.model.AssetClass.FX): Instrument =
    Instrument(
        id = InstrumentId(symbol),
        symbol = symbol,
        displayName = "$symbol (synthetic demo)",
        assetClass = assetClass,
        quoteCurrency = "USD",
        pricePrecision = 5,
        tickSize = 0.00001,
        demoOnly = true,
    )
