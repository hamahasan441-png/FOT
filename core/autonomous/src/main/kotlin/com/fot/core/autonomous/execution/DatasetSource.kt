package com.fot.core.autonomous.execution

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.charts.SyntheticCandles
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How a research run selected its data (V5 H02). Serializable so experiments record the selection,
 * not only the result. [Catalog] reads an imported dataset; [Synthetic] generates the labelled demo
 * series deterministically from a seed. There is no other source and no fallback between the two.
 */
@Serializable
sealed interface DatasetSource {
    @Serializable
    @SerialName("catalog")
    data class Catalog(val datasetId: String, val fromMs: Long? = null, val toMs: Long? = null) : DatasetSource

    @Serializable
    @SerialName("synthetic")
    data class Synthetic(
        val seed: Long,
        val label: String,
        val symbol: String = "EURUSD",
        val timeframe: Timeframe = Timeframe.H1,
        val count: Int = 240,
        val startPrice: Double = 1.0850,
    ) : DatasetSource
}

/** Provenance every research artefact records. [fingerprint] is DatasetFingerprint v2 unless [fingerprintVersion] says 1. */
@Serializable
data class DatasetProvenance(
    val datasetId: String,
    val name: String,
    val fingerprintVersion: Int,
    val fingerprint: String,
    val licence: String,
    val isSynthetic: Boolean,
    val source: DatasetSource? = null,
) {
    val fingerprintPrefix: String get() = fingerprint.take(16)

    /** One-line label for report headers and Run Cards. */
    val label: String get() = buildString {
        append(name).append(" · ").append(datasetId)
        append(" · licence ").append(licence)
        append(" · fp ").append(fingerprintPrefix)
        if (isSynthetic) append(" · SYNTHETIC")
    }

    companion object {
        const val LICENCE_SYNTHETIC = "SYNTHETIC"
        const val LICENCE_UNKNOWN = "UNKNOWN"

        /**
         * Provenance for a series handed to an engine directly (the legacy path, kept so existing call
         * sites work). Catalog series keep their dataset ID; anything else is named by its feed and never
         * claims a licence it does not have.
         */
        fun fromSeries(series: MarketSeries, fingerprint: String? = null): DatasetProvenance = DatasetProvenance(
            datasetId = series.datasetId ?: if (series.isSynthetic) "synthetic:${series.feedId}" else "uncataloged:${series.feedId}",
            name = series.feedLabel,
            fingerprintVersion = 2,
            fingerprint = fingerprint ?: DatasetFingerprint.v2(series.candles, series.timeframe.minutes, series.volumeAvailable),
            licence = if (series.isSynthetic) LICENCE_SYNTHETIC else LICENCE_UNKNOWN,
            isSynthetic = series.isSynthetic,
        )

        /** Provenance of a legacy record that predates H02: derived from the fields it stored. */
        fun legacy(feedId: String, feedLabel: String, isSynthetic: Boolean, fingerprint: String): DatasetProvenance = DatasetProvenance(
            datasetId = if (isSynthetic) "synthetic:$feedId" else "uncataloged:$feedId",
            name = feedLabel,
            fingerprintVersion = if (fingerprint.startsWith(DatasetFingerprint.V2_PREFIX)) 2 else 1,
            fingerprint = fingerprint,
            licence = if (isSynthetic) LICENCE_SYNTHETIC else LICENCE_UNKNOWN,
            isSynthetic = isSynthetic,
        )
    }
}

/** A series plus the provenance that travels with it into every engine. */
data class ResolvedDataset(val series: MarketSeries, val provenance: DatasetProvenance)

sealed interface DatasetResolveResult {
    data class Resolved(val dataset: ResolvedDataset) : DatasetResolveResult
    /** No run starts. Never replaced by synthetic data. */
    data class Unavailable(val code: String, val message: String) : DatasetResolveResult
}

/** What the catalog (H01, in `core:p23`) answers for a dataset ID. */
sealed interface CatalogLoad {
    data class Found(val series: MarketSeries, val provenance: DatasetProvenance) : CatalogLoad
    data object Missing : CatalogLoad
    data class Quarantined(val reason: String) : CatalogLoad
    data class Unreadable(val reason: String) : CatalogLoad
}

/** Implemented by the dataset catalog; kept as an interface so engines do not depend on `core:p23`. */
fun interface CatalogDatasetProvider {
    fun load(datasetId: String): CatalogLoad
}

/**
 * Optional range capability for a [CatalogDatasetProvider]. When the provider implements this,
 * the resolver asks only for the requested window instead of loading the full series first and
 * filtering it afterwards. The returned series must already contain only bars inside the range
 * (open time in `[fromMs, toMs]`, either bound may be null); its provenance is still the full
 * dataset provenance, and the resolver recomputes the range fingerprint.
 */
interface CatalogRangeProvider {
    fun loadRange(datasetId: String, fromMs: Long?, toMs: Long?): CatalogLoad
}

/**
 * The one way research engines obtain data (V5 H02). Dataset IDs are validated before lookup; a
 * missing, quarantined or unreadable dataset, or a range outside it, is a typed failure. A catalog
 * source never falls back to synthetic data.
 */
class DatasetSourceResolver(private val catalog: CatalogDatasetProvider? = null) {

    fun resolve(source: DatasetSource): DatasetResolveResult = when (source) {
        is DatasetSource.Synthetic -> resolveSynthetic(source)
        is DatasetSource.Catalog -> resolveCatalog(source)
    }

    private fun resolveSynthetic(source: DatasetSource.Synthetic): DatasetResolveResult {
        if (source.count < 2 || source.count > MAX_SYNTHETIC_BARS) return DatasetResolveResult.Unavailable(INVALID_SOURCE, "Synthetic count must be 2..$MAX_SYNTHETIC_BARS.")
        if (!source.startPrice.isFinite() || source.startPrice <= 0.0) return DatasetResolveResult.Unavailable(INVALID_SOURCE, "Synthetic start price must be positive.")
        val candles = SyntheticCandles.generate(count = source.count, timeframeMinutes = source.timeframe.minutes, startPrice = source.startPrice, seed = source.seed)
        val series = MarketSeries(
            symbol = source.symbol,
            timeframe = source.timeframe,
            candles = candles,
            feedId = "synthetic-seed-${source.seed}",
            feedLabel = "Synthetic demo (${source.label}, seed ${source.seed})",
            isSynthetic = true,
            dataWarnings = listOf("Synthetic demo data generated from seed ${source.seed}. Never labelled LIVE."),
            datasetId = "synthetic:${source.seed}",
        )
        val provenance = DatasetProvenance(
            datasetId = "synthetic:${source.seed}",
            name = "Synthetic demo (${source.label})",
            fingerprintVersion = 2,
            fingerprint = DatasetFingerprint.v2(candles, source.timeframe.minutes, true),
            licence = DatasetProvenance.LICENCE_SYNTHETIC,
            isSynthetic = true,
            source = source,
        )
        return DatasetResolveResult.Resolved(ResolvedDataset(series, provenance))
    }

    private fun resolveCatalog(source: DatasetSource.Catalog): DatasetResolveResult {
        if (!isValidDatasetId(source.datasetId)) return DatasetResolveResult.Unavailable(INVALID_DATASET_ID, "Dataset ID '${source.datasetId.take(80)}' is not valid.")
        if (source.fromMs != null && source.toMs != null && source.fromMs > source.toMs) {
            return DatasetResolveResult.Unavailable(RANGE_OUTSIDE_DATASET, "Range start is after range end.")
        }
        val provider = catalog ?: return DatasetResolveResult.Unavailable(CATALOG_NOT_CONFIGURED, "No dataset catalog is configured; import a dataset first.")
        val hasBounds = source.fromMs != null || source.toMs != null
        val rangeProvider = provider as? CatalogRangeProvider
        val usesRangeLoad = hasBounds && rangeProvider != null
        val load = runCatching {
            if (usesRangeLoad) rangeProvider!!.loadRange(source.datasetId, source.fromMs, source.toMs) else provider.load(source.datasetId)
        }.getOrElse { CatalogLoad.Unreadable(it.message ?: it::class.java.simpleName) }
        return when (load) {
            CatalogLoad.Missing -> DatasetResolveResult.Unavailable(DATASET_UNAVAILABLE, "Dataset ${source.datasetId} is not in the catalog (deleted or never imported).")
            is CatalogLoad.Quarantined -> DatasetResolveResult.Unavailable(DATASET_QUARANTINED, "Dataset ${source.datasetId} is quarantined: ${load.reason}")
            is CatalogLoad.Unreadable -> DatasetResolveResult.Unavailable(DATASET_UNAVAILABLE, "Dataset ${source.datasetId} could not be read: ${load.reason}")
            is CatalogLoad.Found -> {
                // A range-capable provider already returns only the requested window.
                val loaded = load.series.candles
                val candles = if (usesRangeLoad) loaded else window(loaded, source.fromMs, source.toMs)
                if (candles.isEmpty()) {
                    DatasetResolveResult.Unavailable(RANGE_OUTSIDE_DATASET, "The requested range has no bars in dataset ${source.datasetId}.")
                } else {
                    val ranged = usesRangeLoad || candles.size != loaded.size
                    val series = if (usesRangeLoad) load.series else if (ranged) load.series.copy(candles = candles) else load.series
                    // A sub-range is different data: its fingerprint is recomputed; the dataset ID is kept.
                    val provenance = load.provenance.copy(
                        fingerprint = if (ranged) DatasetFingerprint.v2(candles, series.timeframe.minutes, series.volumeAvailable) else load.provenance.fingerprint,
                        fingerprintVersion = if (ranged) 2 else load.provenance.fingerprintVersion,
                        source = source,
                    )
                    DatasetResolveResult.Resolved(ResolvedDataset(series.copy(datasetId = source.datasetId), provenance))
                }
            }
        }
    }

    companion object {
        const val INVALID_DATASET_ID = "INVALID_DATASET_ID"
        const val INVALID_SOURCE = "INVALID_SOURCE"
        const val DATASET_UNAVAILABLE = "DATASET_UNAVAILABLE"
        const val DATASET_QUARANTINED = "DATASET_QUARANTINED"
        const val RANGE_OUTSIDE_DATASET = "RANGE_OUTSIDE_DATASET"
        const val CATALOG_NOT_CONFIGURED = "CATALOG_NOT_CONFIGURED"
        const val MAX_SYNTHETIC_BARS = 100_000
        private val ID_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")

        fun isValidDatasetId(id: String): Boolean = ID_PATTERN.matches(id) && !id.contains("..")

        /** Bars with open time in [fromMs, toMs]; a view, not a copy. */
        fun window(candles: List<Candle>, fromMs: Long?, toMs: Long?): List<Candle> {
            if (fromMs == null && toMs == null) return candles
            val start = if (fromMs == null) 0 else lowerBound(candles, fromMs)
            val end = if (toMs == null) candles.size else lowerBound(candles, toMs + 1)
            return if (start >= end) emptyList() else candles.subList(start, end)
        }

        private fun lowerBound(candles: List<Candle>, timeMs: Long): Int {
            var lo = 0
            var hi = candles.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (candles[mid].openTimeEpochMs < timeMs) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }
}
