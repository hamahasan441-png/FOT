package com.fot.core.p23.marketdata.catalog

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.observer.TimeframeAggregator
import com.fot.core.marketdata.DataSourceKind
import com.fot.core.marketdata.FeedIdentity
import com.fot.core.marketdata.MarketConnectionState
import com.fot.core.marketdata.MarketDataService
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.SeriesSnapshot
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import java.math.BigDecimal

/**
 * An imported bar dataset as the chart shows it. Bars that a frozen research plan reserved are left
 * out, so neither the owner nor a research role can see the data that later tests the plan.
 */
class ChartDataset internal constructor(
    val instrument: Instrument,
    val series: MarketSeries,
    val costs: ExecutionCosts,
    /** First time that the chart must not show. */
    val limitMs: Long,
    /** The last bar that was asked for, or null for the newest one. */
    val untilMs: Long?,
    /** Open times of the first and the last bar of the whole dataset that the chart may show. It holds a part of them. */
    val firstMs: Long,
    val lastMs: Long,
    private val base: SeriesSnapshot,
    private val provenance: DatasetProvenance,
) {
    val datasetId: String get() = provenance.datasetId
    val reserved: Boolean get() = limitMs != Long.MAX_VALUE

    private val byTimeframe = HashMap<Timeframe, SeriesSnapshot>()

    /** The bars at [timeframe]. A dataset has no bars below its own timeframe, and none are made up. */
    @Synchronized
    fun at(timeframe: Timeframe): SeriesSnapshot = byTimeframe.getOrPut(timeframe) {
        val own = series.timeframe
        when {
            timeframe == own -> base
            timeframe.minutes > own.minutes && timeframe.minutes % own.minutes == 0 ->
                base.with(timeframe, TimeframeAggregator.aggregate(series.candles, own, timeframe), "${base.sourceLabel}, built from ${own.label} bars")
            else -> base.with(timeframe, emptyList(), "This dataset has ${own.label} bars. It has no ${timeframe.label} bars.")
        }
    }

    /** A Lab pane cannot page out of its authorized slice. It can narrow or reconstruct these
     * prices from the same feed but cannot add bars or change their timestamps. */
    internal fun researchWindow(bars: List<Candle>, source: String, from: Long, end: Long, costs: ExecutionCosts): ChartDataset {
        require(bars.isNotEmpty() && from <= bars.first().openTimeEpochMs && bars.last().openTimeEpochMs <= end && end < limitMs)
        val start = series.candles.binarySearchBy(bars.first().openTimeEpochMs) { it.openTimeEpochMs }
        require(start >= 0 && bars.indices.all { bars[it].openTimeEpochMs == series.candles.getOrNull(start + it)?.openTimeEpochMs })
        val snapshot = base.with(series.timeframe, bars, source)
        return ChartDataset(instrument, series.copy(candles = bars), costs, limitMs, end,
            maxOf(firstMs, from), minOf(lastMs, end), snapshot, provenance)
    }

    /** What a report says about [bars] of this dataset. */
    fun provenanceOf(bars: List<Candle>, timeframe: Timeframe): DatasetProvenance = provenance.copy(
        fingerprint = DatasetFingerprint.v2(bars, timeframe.minutes, series.volumeAvailable), fingerprintVersion = 2,
    )

    private fun SeriesSnapshot.with(timeframe: Timeframe, bars: List<Candle>, source: String) =
        copy(timeframe = timeframe, candles = bars, sourceLabel = source, asOfLabel = ChartDatasets.asOf(bars))
}

object ChartDatasets {
    /** The chart keeps at most this many bars of a dataset, the newest ones. */
    const val MAX_BARS = 5_000
    /** While research runs, the chart may hold all bars that it tests, up to this many. */
    const val MAX_RESEARCH_BARS = 100_000
    private const val PREFIX = "dataset:"

    fun instrumentId(datasetId: String) = PREFIX + datasetId

    fun datasetId(instrumentId: String): String? = instrumentId.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)

    /** What a pane is called until its dataset is read. It never falls back to a demo instrument. */
    fun placeholder(instrumentId: String) =
        Instrument(InstrumentId(instrumentId), "Dataset", "Imported dataset", AssetClass.UNKNOWN, "", 2, 0.01, demoOnly = false)

    fun emptySnapshot(instrumentId: String, timeframe: Timeframe) = SeriesSnapshot(
        feedIdentity = identity("Imported dataset", "", synthetic = false), instrumentId = InstrumentId(instrumentId), timeframe = timeframe, candles = emptyList(),
        quote = null, quality = null, connectionState = MarketConnectionState.DISCONNECTED, liveStatusLabel = "History",
        sourceLabel = "The dataset is being read", asOfLabel = asOf(emptyList()), isSynthetic = false, volumeSemantics = VolumeSemantics.UNSUPPORTED,
    )

    /** The mean spread that the source quoted. The rest is assumed: 0.02 % slippage, and the regular spot fee for a crypto market. */
    fun assumedCosts(manifest: DatasetManifest) = ExecutionCosts(
        spreadTicks = if (manifest.spreadStep != null) 1.0 else 0.0,
        tickSize = manifest.spreadStep ?: ExecutionCosts().tickSize,
        slippagePct = 0.02,
        commissionPct = if (manifest.assetClass == AssetClass.CRYPTO) BinanceSpotProvider.ASSUMED_FEE_PCT else 0.0,
    )

    /**
     * [developmentLimit] gives the first reserved time of a dataset, or null when that cannot be checked. With [untilMs]
     * the chart gets the bars until this open time, and at most [most] of them. Reads a file.
     */
    fun load(catalog: DatasetCatalog, datasetId: String, untilMs: Long? = null, most: Int = MAX_BARS, developmentLimit: (String) -> Long?): ProviderResult<ChartDataset> =
        loadFrom(catalog, datasetId, Long.MIN_VALUE, untilMs, most, developmentLimit)

    internal fun loadFrom(catalog: DatasetCatalog, datasetId: String, fromMs: Long, untilMs: Long?, most: Int, developmentLimit: (String) -> Long?): ProviderResult<ChartDataset> {
        fun no(code: String, message: String) = ProviderResult.Failure(code, message)
        val manifest = catalog.get(datasetId) ?: return no("DATASET_UNAVAILABLE", "Dataset $datasetId is not in the catalog.")
        val timeframe = manifest.resolution.timeframe ?: return no("NO_BARS", "The dataset has single events and no bars.")
        val limit = developmentLimit(datasetId) ?: return no("RESERVE_UNKNOWN", "It cannot be checked which bars are reserved for a frozen plan, so the chart shows none.")
        val step = timeframe.minutes * 60_000L
        val last = minOf(manifest.timeRangeUtc.lastEventMs, if (limit == Long.MAX_VALUE) limit else limit - step)
        val end = minOf(last, untilMs ?: Long.MAX_VALUE)
        // A market with short sessions has far fewer bars than its clock time allows.
        val load = CatalogSeriesProvider(catalog).loadRange(datasetId, maxOf(fromMs, end - most * 8L * step), end)
        val found = when (load) {
            is CatalogLoad.Found -> load
            is CatalogLoad.Unreadable -> return no("UNREADABLE", "The dataset cannot be read: ${load.reason}.")
            is CatalogLoad.Quarantined -> return no("QUARANTINED", "The dataset is quarantined: ${load.reason}.")
            else -> return no("DATASET_UNAVAILABLE", "Dataset $datasetId is not in the catalog.")
        }
        val bars = found.series.candles.takeLast(most)
        if (bars.isEmpty()) return no("RESERVED", if (untilMs == null) "All bars of this dataset are reserved for a frozen plan." else "The dataset has no bars there.")
        // The manifest has no price step, so it is read from the prices.
        val decimals = bars.takeLast(500).flatMap { listOf(it.open, it.close) }.maxOf { BigDecimal.valueOf(it).stripTrailingZeros().scale() }.coerceIn(0, 8)
        val id = instrumentId(datasetId)
        val name = "${manifest.instrument} ${timeframe.label}, ${manifest.source}"
        val snapshot = SeriesSnapshot(
            feedIdentity = identity(name, manifest.licence.label, manifest.isSynthetic), instrumentId = InstrumentId(id), timeframe = timeframe, candles = bars,
            quote = null, quality = null, connectionState = MarketConnectionState.DISCONNECTED, liveStatusLabel = "History",
            sourceLabel = "Imported dataset $datasetId" + (if (untilMs != null) ", until ${asOf(bars)}" else "") + if (limit != Long.MAX_VALUE) ", without the bars reserved for a frozen plan" else "",
            asOfLabel = asOf(bars), isSynthetic = manifest.isSynthetic,
            volumeSemantics = when (manifest.volumeSemantics) {
                DatasetVolumeSemantics.EXCHANGE -> VolumeSemantics.CENTRALIZED_EXCHANGE
                DatasetVolumeSemantics.TICK_COUNT -> VolumeSemantics.BROKER_TICK
                DatasetVolumeSemantics.QUOTED -> VolumeSemantics.QUOTED
                DatasetVolumeSemantics.SYNTHETIC -> VolumeSemantics.SYNTHETIC_FIXTURE
                DatasetVolumeSemantics.UNKNOWN -> VolumeSemantics.UNKNOWN
                DatasetVolumeSemantics.ABSENT -> VolumeSemantics.UNSUPPORTED
            },
        )
        val instrument = Instrument(InstrumentId(id), manifest.instrument, name, manifest.assetClass, "", decimals, BigDecimal.ONE.movePointLeft(decimals).toDouble(), demoOnly = false)
        return ProviderResult.Success(ChartDataset(instrument, found.series.copy(candles = bars), assumedCosts(manifest), limit, untilMs, manifest.timeRangeUtc.firstEventMs, last, snapshot, found.provenance))
    }

    internal fun asOf(bars: List<Candle>) = bars.lastOrNull()?.let { MarketDataService.formatUtc(it.openTimeEpochMs) } ?: "No data"

    private fun identity(name: String, licence: String, synthetic: Boolean) = FeedIdentity(
        feedId = DatasetAdapters.FEED_ID, displayName = name, providerName = "Import", sourceKind = DataSourceKind.IMPORTED_FILE,
        isSynthetic = synthetic, licenseLabel = licence, providerLegalNote = "History from a file or an authorized download. It is not a live feed.",
    )
}
