package com.fot.core.p23.marketdata.catalog

import com.fot.core.autonomous.execution.MarketSeries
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

    fun toMarketSeries(manifest: DatasetManifest, records: RecordTable): MarketSeries? {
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
            candles = records.candles(),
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
