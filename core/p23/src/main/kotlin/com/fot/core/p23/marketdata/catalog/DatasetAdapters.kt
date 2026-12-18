package com.fot.core.p23.marketdata.catalog

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.CatalogDatasetProvider
import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.p23.marketdata.CanonicalDataset
import com.fot.core.p23.marketdata.DataFeedMode
import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.research.ResearchDataset

/**
 * The one place where a catalog dataset becomes an engine input (V5 H01). Every conversion
 * carries the datasetId, fingerprint, synthetic flag, licence and volume availability.
 */
object DatasetAdapters {
    const val FEED_ID = "catalog-import"

    fun toMarketSeries(manifest: DatasetManifest, records: RecordTable): MarketSeries? = toMarketSeries(manifest, records.candles())

    /** Engine provenance for a catalog dataset (V5 H02). Licence is the enum name, so UNKNOWN is detectable. */
    fun provenance(manifest: DatasetManifest): DatasetProvenance = DatasetProvenance(
        datasetId = manifest.datasetId,
        name = "${manifest.instrument} ${manifest.resolution.timeframe?.label ?: "events"} · ${manifest.source}",
        fingerprintVersion = if (manifest.fingerprint.startsWith(DatasetFingerprint.V2_PREFIX)) 2 else 1,
        fingerprint = manifest.fingerprint,
        licence = manifest.licence.name,
        isSynthetic = manifest.isSynthetic,
    )

    fun toMarketSeries(manifest: DatasetManifest, candles: List<Candle>): MarketSeries? {
        val timeframe = manifest.resolution.timeframe ?: return null
        val warnings = buildList {
            if (manifest.isSynthetic) add("Synthetic dataset: research mechanics only.")
            manifest.licenceWarning?.let { add(it) }
            if (!manifest.capabilities.hasVolume) add("Source has no volume: volume-based engines are unavailable.")
            if (manifest.qualityReport.issues.isNotEmpty()) add("Quality: ${manifest.qualityReport.quality.name}; ${manifest.qualityReport.issues.size} issue(s) in the dataset report.")
        }
        return MarketSeries(
            symbol = manifest.instrument,
            timeframe = timeframe,
            candles = candles,
            feedId = FEED_ID,
            feedLabel = "Imported dataset ${manifest.datasetId} (${manifest.source})",
            isSynthetic = manifest.isSynthetic,
            volumeSemantics = manifest.volumeSemantics.label,
            dataWarnings = warnings,
            volumeAvailable = manifest.capabilities.hasVolume,
            datasetId = manifest.datasetId,
        )
    }

    fun toResearchDataset(manifest: DatasetManifest, records: RecordTable): ResearchDataset? {
        val timeframe = manifest.resolution.timeframe ?: return null
        return ResearchDataset(
            datasetId = manifest.datasetId,
            symbol = manifest.instrument,
            timeframeLabel = timeframe.label,
            timeframeMinutes = timeframe.minutes,
            providerId = manifest.sourceManifest?.provider ?: manifest.source,
            feedId = FEED_ID,
            isSynthetic = manifest.isSynthetic,
            dataFingerprint = manifest.fingerprint,
            quality = manifest.qualityReport.quality,
            candles = records.candles(),
            provenanceNote = provenanceNote(manifest),
            licence = manifest.licence.label,
        )
    }

    fun toCanonicalDataset(manifest: DatasetManifest, records: RecordTable): CanonicalDataset? {
        val timeframe = manifest.resolution.timeframe ?: return null
        val provenance = manifest.qualityReport.provenance ?: DataProvenance(
            providerId = manifest.source, feedId = FEED_ID, providerSymbol = manifest.instrument, sourceRef = manifest.source,
            licenseLabel = manifest.licence.label, fetchedAtEpochMs = manifest.importedAtUtc,
        )
        return CanonicalDataset(
            datasetId = manifest.datasetId,
            symbol = manifest.instrument,
            timeframe = timeframe,
            providerId = provenance.providerId,
            feedId = FEED_ID,
            isSynthetic = manifest.isSynthetic,
            mode = if (manifest.isSynthetic) DataFeedMode.SYNTHETIC else DataFeedMode.HISTORICAL,
            candles = records.candles(),
            events = emptyList(),
            provenance = provenance,
            quality = manifest.qualityReport.quality,
            qualityReport = manifest.qualityReport,
        )
    }

    fun provenanceNote(manifest: DatasetManifest): String = buildString {
        append("Dataset ${manifest.datasetId} fingerprint ${manifest.fingerprint.take(20)}; source ${manifest.source}; licence ${manifest.licence.label}")
        if (manifest.licenceText.isNotBlank()) append(" (${manifest.licenceText.take(120)})")
        append("; volume ${manifest.volumeSemantics.label}; synthetic=${manifest.isSynthetic}.")
        manifest.licenceWarning?.let { append(" $it.") }
    }
}

/**
 * The catalog as the engines' dataset provider (V5 H02). Missing and quarantined datasets are
 * reported as such; event-level datasets (no bar resolution) are not bar series.
 */
class CatalogSeriesProvider(private val catalog: DatasetCatalog) : CatalogDatasetProvider {
    override fun load(datasetId: String): CatalogLoad {
        val manifest = catalog.get(datasetId)
            ?: return if ((catalog as? FileDatasetCatalog)?.isQuarantined(datasetId) == true) CatalogLoad.Quarantined("moved to quarantine by the owner") else CatalogLoad.Missing
        if (manifest.resolution.timeframe == null) return CatalogLoad.Unreadable("event-level dataset has no bar resolution (tick replay is H03)")
        val series = if (catalog is FileDatasetCatalog) {
            val candles = catalog.candles(datasetId, manifest.recordCount) ?: return CatalogLoad.Unreadable("records file missing")
            DatasetAdapters.toMarketSeries(manifest, candles)
        } else {
            val records = catalog.records(datasetId) ?: return CatalogLoad.Unreadable("records file missing")
            DatasetAdapters.toMarketSeries(manifest, records)
        } ?: return CatalogLoad.Unreadable("dataset has no bar resolution")
        if (series.candles.isEmpty()) return CatalogLoad.Unreadable("dataset has no OHLC bars")
        return CatalogLoad.Found(series, DatasetAdapters.provenance(manifest))
    }
}
