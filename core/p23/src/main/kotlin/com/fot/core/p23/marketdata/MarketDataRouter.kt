package com.fot.core.p23.marketdata

import com.fot.core.p23.common.IntegrationStatus
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import kotlinx.serialization.Serializable

/** Default instrument mappings. Provider symbols are kept explicit; nothing is guessed at call time. */
object InstrumentMappingRegistry {
    val bitfinex: List<InstrumentMapping> = listOf(
        InstrumentMapping("BTCUSD", "bitfinex", "tBTCUSD", AssetClass.CRYPTO, tickSize = 0.5, sessionProfile = "24x7"),
        InstrumentMapping("ETHUSD", "bitfinex", "tETHUSD", AssetClass.CRYPTO, tickSize = 0.01, sessionProfile = "24x7"),
        InstrumentMapping("ETHBTC", "bitfinex", "tETHBTC", AssetClass.CRYPTO, tickSize = 0.00001, sessionProfile = "24x7"),
    )
    val dukascopy: List<InstrumentMapping> = listOf(
        InstrumentMapping("EURUSD", "dukascopy", "EUR/USD", AssetClass.FX, tickSize = 0.00001, sessionProfile = "FX_24x5"),
        InstrumentMapping("GBPUSD", "dukascopy", "GBP/USD", AssetClass.FX, tickSize = 0.00001, sessionProfile = "FX_24x5"),
        InstrumentMapping("USDJPY", "dukascopy", "USD/JPY", AssetClass.FX, priceScale = 1000.0, tickSize = 0.001, sessionProfile = "FX_24x5"),
        InstrumentMapping("XAUUSD", "dukascopy", "XAU/USD", AssetClass.METAL, priceScale = 1000.0, tickSize = 0.01, sessionProfile = "FX_24x5"),
    )
    val synthetic: List<InstrumentMapping> = listOf(
        InstrumentMapping("EURUSD", LegacyMarketDataBridge.SYNTHETIC_PROVIDER, "EURUSD", AssetClass.FX, tickSize = 0.00001),
        InstrumentMapping("XAUUSD", LegacyMarketDataBridge.SYNTHETIC_PROVIDER, "XAUUSD", AssetClass.METAL, tickSize = 0.01),
        InstrumentMapping("NAS100", LegacyMarketDataBridge.SYNTHETIC_PROVIDER, "NAS100", AssetClass.INDEX, tickSize = 0.1),
        InstrumentMapping("BTCUSD", LegacyMarketDataBridge.SYNTHETIC_PROVIDER, "BTCUSD", AssetClass.CRYPTO, tickSize = 0.5, sessionProfile = "24x7"),
    )

    fun all(): List<InstrumentMapping> = synthetic + dukascopy + bitfinex

    fun find(canonicalSymbol: String, providerId: String): InstrumentMapping? =
        all().firstOrNull { it.canonicalSymbol == canonicalSymbol && it.providerId == providerId }

    fun forProvider(providerId: String): List<InstrumentMapping> =
        all().filter { it.providerId == providerId }

    fun forSymbol(canonicalSymbol: String): List<InstrumentMapping> =
        all().filter { it.canonicalSymbol == canonicalSymbol }
}

@Serializable
data class SourceSwitchEvent(
    val fromProviderId: String?,
    val toProviderId: String,
    val instrumentId: String,
    val explicitUserSelection: Boolean,
    val reason: String,
    val timestampMs: Long,
)

@Serializable
data class ProviderQuoteComparison(
    val instrumentId: String,
    val leftProviderId: String,
    val rightProviderId: String,
    val leftPrice: Double?,
    val rightPrice: Double?,
    val diff: Double?,
    val diffBps: Double?,
    val comparable: Boolean,
    val note: String,
)

@Serializable
data class CrossProviderComparison(
    val instrumentId: String,
    val timeframe: Timeframe,
    val providerIds: List<String>,
    val alignedTimestamps: Int,
    val maxCloseDiff: Double?,
    val discrepancies: List<String>,
    val compatible: Boolean,
    val note: String,
)

@Serializable
data class RoutedCandles(
    val providerId: String,
    val instrumentId: String,
    val timeframe: Timeframe,
    val candles: List<Candle>,
    val events: List<CanonicalMarketEvent>,
    val qualityReport: SeriesQualityReport,
    val provenance: DataProvenance,
    val switched: Boolean,
    val switchEvent: SourceSwitchEvent? = null,
    /** False when any candle event lacked a volume (V5 H01); candle volumes are then placeholders. */
    val volumeAvailable: Boolean = true,
)

sealed interface RoutedResult {
    data class Success(val value: RoutedCandles) : RoutedResult
    data class Failure(val code: String, val message: String, val quality: DataQualityState = DataQualityState.NOT_CONFIGURED) : RoutedResult
}

/**
 * Provider router combining priority, explicit user selection, source health, provenance and
 * recorded switching. Incompatible feeds are never merged or silently blended.
 */
class MarketDataRouter(
    providers: List<MarketDataProvider>,
    private val clock: () -> Long = { 0L },
    private val allowAutomaticFallback: Boolean = false,
    private val mappings: List<InstrumentMapping> = InstrumentMappingRegistry.all(),
) {
    private val providersById: Map<String, MarketDataProvider> = providers.associateBy { it.descriptor.providerId }
    private val explicitSelection = LinkedHashMap<String, String>()
    private val switchLog = ArrayList<SourceSwitchEvent>()
    private var fallbackCount = 0

    val providerIds: List<String> get() = providersById.keys.toList()
    val switchEvents: List<SourceSwitchEvent> get() = switchLog.toList()
    val automaticFallbackCount: Int get() = fallbackCount

    fun provider(providerId: String): MarketDataProvider? = providersById[providerId]

    fun selectProvider(instrumentId: String, providerId: String, explicit: Boolean, reason: String): Boolean {
        val target = providersById[providerId] ?: return false
        val health = target.health(clock())
        if (health.status == IntegrationStatus.NOT_CONFIGURED) return false
        val previous = explicitSelection[instrumentId] ?: orderedProvidersFor(instrumentId, null).firstOrNull()?.descriptor?.providerId
        explicitSelection[instrumentId] = providerId
        if (previous != providerId) {
            switchLog.add(SourceSwitchEvent(previous, providerId, instrumentId, explicit, reason, clock()))
        }
        return true
    }

    fun activeProviderId(instrumentId: String): String? {
        explicitSelection[instrumentId]?.let { return it }
        return orderedProvidersFor(instrumentId, null).firstOrNull()?.descriptor?.providerId
    }

    fun statusSnapshot(nowMs: Long = clock()): List<ProviderHealth> = providersById.values.map { it.health(nowMs) }.sortedBy { it.providerId }

    private fun orderedProvidersFor(instrumentId: String, requireAssetClass: AssetClass?): List<MarketDataProvider> =
        providersById.values
            .filter { p -> p.descriptor.assetClasses.isEmpty() || mappings.any { it.providerId == p.descriptor.providerId && it.canonicalSymbol == instrumentId } }
            .filter { p -> requireAssetClass == null || requireAssetClass in p.descriptor.assetClasses }
            .sortedWith(compareBy<MarketDataProvider> { p -> p.health(clock()).status != IntegrationStatus.CONNECTED && p.health(clock()).status != IntegrationStatus.VERIFIED }.thenBy { it.descriptor.priority }.thenBy { it.descriptor.providerId })

    private fun configured(provider: MarketDataProvider): Boolean {
        val h = provider.health(clock())
        return h.status != IntegrationStatus.NOT_CONFIGURED && h.status != IntegrationStatus.UNAVAILABLE && h.status != IntegrationStatus.BLOCKED
    }

    fun fetchHistorical(
        instrumentId: String,
        timeframe: Timeframe,
        limit: Int = 240,
        providerId: String? = null,
        explicitUserSelection: Boolean = false,
    ): RoutedResult {
        val now = clock()
        val candidates = if (providerId != null) {
            listOfNotNull(providersById[providerId])
        } else {
            orderedProvidersFor(instrumentId, null)
        }
        if (candidates.isEmpty()) {
            return RoutedResult.Failure("PROVIDER_UNKNOWN", "No provider registered for '$providerId' or instrument '$instrumentId'.")
        }
        var switched = false
        var switchEvent: SourceSwitchEvent? = null
        val previous = activeProviderId(instrumentId)
        var chosen: MarketDataProvider? = null
        var lastFailure: RoutedResult.Failure? = null
        for (candidate in candidates) {
            if (!configured(candidate)) {
                val health = candidate.health(now)
                lastFailure = RoutedResult.Failure(
                    code = "PROVIDER_${health.status.name}",
                    message = "${candidate.descriptor.providerId}: ${health.detail.ifBlank { health.status.label }}",
                    quality = if (health.status == IntegrationStatus.BLOCKED) DataQualityState.NOT_CONFIGURED else DataQualityState.NOT_CONFIGURED,
                )
                continue
            }
            if (providerId != null || explicitUserSelection) {
                explicitSelection[instrumentId] = candidate.descriptor.providerId
            }
            chosen = candidate
            break
        }
        val provider = chosen ?: return lastFailure ?: RoutedResult.Failure("NO_PROVIDER", "No configured provider for $instrumentId.")
        if (previous != null && previous != provider.descriptor.providerId) {
            if (!explicitUserSelection && providerId == null && !allowAutomaticFallback) {
                return RoutedResult.Failure("PROVIDER_SWITCH_BLOCKED", "Automatic provider switching is disabled; explicit selection is required.", DataQualityState.NOT_CONFIGURED)
            }
            switched = true
            switchEvent = SourceSwitchEvent(previous, provider.descriptor.providerId, instrumentId, explicitUserSelection || providerId != null, if (explicitUserSelection || providerId != null) "Explicit user selection" else "Automatic fallback after recorded health change", now)
            switchLog.add(switchEvent)
            if (!explicitUserSelection && providerId == null) fallbackCount++
        }
        val mapping = mappings.firstOrNull { it.canonicalSymbol == instrumentId && it.providerId == provider.descriptor.providerId }
            ?: return RoutedResult.Failure("INSTRUMENT_NOT_MAPPED", "No explicit instrument mapping for $instrumentId on ${provider.descriptor.providerId}.")
        return when (val response = provider.historicalCandles(HistoricalCandlesRequest(instrumentId, timeframe, limit))) {
            is MarketDataResponse.Failure -> RoutedResult.Failure(response.code, response.message, response.quality)
            is MarketDataResponse.Success -> {
                if (response.events.isEmpty()) return RoutedResult.Failure("NO_DATA", "Provider returned no data.", response.quality.quality)
                val projections = response.events.mapNotNull { it.candleProjectionOrNull() }
                val candles = projections.map { it.candle }
                val provenance = response.events.first().provenance
                RoutedResult.Success(
                    RoutedCandles(
                        providerId = provider.descriptor.providerId,
                        instrumentId = instrumentId,
                        timeframe = timeframe,
                        candles = candles,
                        events = response.events,
                        qualityReport = response.quality,
                        provenance = provenance,
                        switched = switched,
                        switchEvent = switchEvent,
                        volumeAvailable = projections.isNotEmpty() && projections.all { it.volumeAvailable },
                    ),
                )
            }
        }
    }

    /** Aligns two or more providers on identical timestamps without merging incompatible feeds. */
    fun compareProviders(instrumentId: String, timeframe: Timeframe, providerIds: List<String>, maxCloseDiffTolerance: Double = 0.0): CrossProviderComparison {
        val series = providerIds.map { id ->
            val mapping = mappings.firstOrNull { it.canonicalSymbol == instrumentId && it.providerId == id }
            val provider = providersById[id]
            val candles: List<Candle> = when {
                provider == null || mapping == null -> emptyList()
                !configured(provider) -> emptyList()
                else -> (provider.historicalCandles(HistoricalCandlesRequest(instrumentId, timeframe)) as? MarketDataResponse.Success)
                    ?.events?.mapNotNull { it.candleOrNull() }.orEmpty()
            }
            id to candles
        }
        if (series.any { it.second.isEmpty() }) {
            return CrossProviderComparison(
                instrumentId, timeframe, providerIds, 0, null,
                listOf("One or more providers are not configured or returned no data; comparison is not possible."),
                compatible = false,
                note = "No feed was merged. Configure each provider explicitly before comparing.",
            )
        }
        val maps = series.associate { (id, candles) -> id to candles.associateBy { it.openTimeEpochMs } }
        val common = maps.values.map { it.keys }.reduce { a, b -> a intersect b }.sorted()
        val discrepancies = ArrayList<String>()
        var maxDiff = 0.0
        for (ts in common) {
            val closes = providerIds.map { maps.getValue(it).getValue(ts).close }
            val spread = (closes.maxOrNull() ?: 0.0) - (closes.minOrNull() ?: 0.0)
            if (spread > maxDiff) maxDiff = spread
            if (spread > maxCloseDiffTolerance) discrepancies.add("Timestamp $ts close differs by $spread across providers")
        }
        if (maps.values.any { it.size != common.size }) discrepancies.add("Timestamp sets differ across providers; only aligned timestamps were compared (no merge).")
        return CrossProviderComparison(
            instrumentId = instrumentId,
            timeframe = timeframe,
            providerIds = providerIds,
            alignedTimestamps = common.size,
            maxCloseDiff = maxDiff,
            discrepancies = discrepancies.take(50),
            compatible = discrepancies.isEmpty(),
            note = "Comparison only. Provider datasets stay separate; incompatible feeds are never merged or switched silently.",
        )
    }

    fun compareQuotes(left: CanonicalMarketEvent?, right: CanonicalMarketEvent?, instrumentId: String, leftId: String, rightId: String): ProviderQuoteComparison {
        val lp = left?.let { it.bid ?: it.tradePrice ?: it.close }
        val rp = right?.let { it.bid ?: it.tradePrice ?: it.close }
        val diff = if (lp != null && rp != null) rp - lp else null
        val diffBps = if (diff != null && lp != null && lp > 0.0) diff / lp * 10_000.0 else null
        return ProviderQuoteComparison(instrumentId, leftId, rightId, lp, rp, diff, diffBps, left != null && right != null, "Derived comparison metric; not exchange data.")
    }
}

/** Provider for the built-in deterministic synthetic demo fixture (never LIVE). */
class SyntheticLegacyProvider(
    private val seriesProvider: (String, Timeframe, Int) -> List<Candle>,
    private val clock: () -> Long = { 0L },
    private val mappings: List<InstrumentMapping> = InstrumentMappingRegistry.synthetic,
) : MarketDataProvider {
    override val descriptor: ProviderDescriptor = ProviderDescriptor(
        providerId = LegacyMarketDataBridge.SYNTHETIC_PROVIDER,
        displayName = "FOT Synthetic Demo Fixture",
        assetClasses = setOf(AssetClass.FX, AssetClass.METAL, AssetClass.INDEX, AssetClass.CRYPTO),
        supportsHistoricalCandles = true,
        supportsStreaming = false,
        supportsTicks = false,
        supportsBidAsk = false,
        supportsOrderBook = false,
        volumeSemantics = "Synthetic fixture volume (not market volume)",
        licenseNote = "Built-in deterministic test fixture, not licensed market data.",
        priority = 1000,
    )

    override fun health(nowMs: Long): ProviderHealth = ProviderHealth(
        providerId = descriptor.providerId,
        status = IntegrationStatus.IMPLEMENTED,
        connection = ProviderConnectionState.NOT_CONFIGURED,
        lastHeartbeatMs = null,
        detail = "Synthetic demo fixture only. No live feed.",
        evidenceRef = "builtin-synthetic-fixture",
        liveEvidence = false,
    )

    override fun historicalCandles(request: HistoricalCandlesRequest): MarketDataResponse {
        val mapping = mappings.firstOrNull { it.canonicalSymbol == request.instrumentId }
            ?: return MarketDataResponse.Failure("INSTRUMENT_NOT_MAPPED", "No synthetic mapping for ${request.instrumentId}.", DataQualityState.NOT_CONFIGURED)
        val candles = seriesProvider(request.instrumentId, request.timeframe, request.limit)
        val now = clock().takeIf { it > 0L } ?: (candles.lastOrNull()?.openTimeEpochMs?.plus(request.timeframe.minutes * 60_000L) ?: 0L)
        val provenance = DataProvenance(
            providerId = descriptor.providerId,
            feedId = "synthetic-demo-fixture",
            providerSymbol = mapping.providerSymbol,
            sourceRef = "fot-synthetic-fixture",
            licenseLabel = descriptor.licenseNote,
            fetchedAtEpochMs = now,
            providerVersion = "p23-synthetic-v1",
        )
        val report = DataQualityValidator.validateSeries(candles, request.timeframe, nowMs = null, isSynthetic = true, provenance = provenance)
        val events = candles.mapIndexed { index, c ->
            MarketDataNormalizer.normalize(
                CanonicalMarketEvent(
                    eventId = "syn-$index-${c.openTimeEpochMs}",
                    kind = CanonicalEventKind.CANDLE,
                    instrumentId = request.instrumentId,
                    canonicalSymbol = request.instrumentId,
                    providerSymbol = mapping.providerSymbol,
                    assetClass = mapping.assetClass,
                    providerId = descriptor.providerId,
                    feedId = "synthetic-demo-fixture",
                    eventTimestampMs = c.openTimeEpochMs,
                    receiveTimestampMs = now,
                    timeframe = request.timeframe,
                    open = c.open,
                    high = c.high,
                    low = c.low,
                    close = c.close,
                    volume = c.volume,
                    quality = DataQualityState.SYNTHETIC,
                    qualityFlags = listOf(DataQualityState.SYNTHETIC),
                    synthetic = true,
                    feedMode = DataFeedMode.SYNTHETIC,
                    provenance = provenance,
                ),
                mapping,
                receiveTimestampMs = now,
                staleAfterMs = Long.MAX_VALUE,
            )
        }
        return MarketDataResponse.Success(events, report)
    }
}

/** Explicitly unconfigured external provider placeholder (used for honest status reporting). */
class UnconfiguredProvider(
    providerId: String,
    override val descriptor: ProviderDescriptor,
    private val detail: String,
    private val status: IntegrationStatus = IntegrationStatus.NOT_CONFIGURED,
    private val blocked: Boolean = false,
) : MarketDataProvider {
    override fun health(nowMs: Long): ProviderHealth = ProviderHealth(
        providerId = descriptor.providerId,
        status = if (blocked) IntegrationStatus.BLOCKED else status,
        connection = ProviderConnectionState.NOT_CONFIGURED,
        detail = detail,
        liveEvidence = false,
    )

    override fun historicalCandles(request: HistoricalCandlesRequest): MarketDataResponse =
        MarketDataResponse.Failure(
            code = if (blocked) "LICENSE_BLOCKED" else "PROVIDER_NOT_CONFIGURED",
            message = detail,
            quality = DataQualityState.NOT_CONFIGURED,
            retryable = false,
            status = if (blocked) IntegrationStatus.BLOCKED else IntegrationStatus.NOT_CONFIGURED,
        )
}
