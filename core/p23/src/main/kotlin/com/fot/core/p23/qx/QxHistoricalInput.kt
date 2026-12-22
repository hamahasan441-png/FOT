package com.fot.core.p23.qx

import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.ResolvedDataset

/** A typed, bounded research input. The original catalog data is never rewritten or repaired. */
sealed interface QxDatasetInput {
    data class Ready(val request: QxAnalysisRequest, val parentFingerprint: String,
                     val parentBars: Int, val analysedBars: Int, val hasExchangeVolume: Boolean = false) : QxDatasetInput
    data class Unavailable(val reason: String) : QxDatasetInput
}

object QxHistoricalInput {
    /**
     * Accept only the explicit resolved catalog selection. The parent fingerprint must match;
     * a separately hashed tail window is selected at the requested historical as-of time.
     * Licence metadata is declared by the catalog, not independently authenticated.
     */
    fun prepare(selection: DatasetSource.Catalog, dataset: ResolvedDataset,
                asOfMs: Long? = null): QxDatasetInput {
        val series = dataset.series
        val provenance = dataset.provenance
        if (provenance.source != selection || provenance.datasetId != selection.datasetId ||
            series.datasetId != selection.datasetId) {
            return QxDatasetInput.Unavailable("Resolved dataset does not match the explicit selection.")
        }
        if (series.isSynthetic || provenance.isSynthetic) {
            return QxDatasetInput.Unavailable("Synthetic data cannot be presented as historical market data.")
        }
        if (provenance.licence.isBlank() || provenance.licence.equals(DatasetProvenance.LICENCE_UNKNOWN, true) ||
            provenance.licence.equals(DatasetProvenance.LICENCE_SYNTHETIC, true)) {
            return QxDatasetInput.Unavailable("Historical dataset has no declared usable licence label.")
        }
        if (provenance.fingerprintVersion != 2 ||
            provenance.fingerprint != DatasetFingerprint.v2(series.candles, series.timeframe.minutes, series.volumeAvailable)) {
            return QxDatasetInput.Unavailable("Resolved dataset fingerprint mismatch or unsupported version.")
        }
        val step = series.timeframe.minutes * 60_000L
        val lastOpen = series.candles.lastOrNull()?.openTimeEpochMs
            ?: return QxDatasetInput.Unavailable("Dataset has no candles.")
        if (lastOpen !in 1L..(Long.MAX_VALUE - step)) {
            return QxDatasetInput.Unavailable("Invalid final candle time.")
        }
        // A bar is usable once it has closed and its source has published it.
        val knownAfter = step + series.publicationLagMs.coerceIn(0L, Long.MAX_VALUE - lastOpen - step)
        val cutoff = asOfMs ?: (lastOpen + knownAfter)
        if (cutoff < knownAfter) return QxDatasetInput.Unavailable("Invalid analysis cutoff.")
        // Check the whole time axis; do not silently sort, deduplicate or conceal chronology errors.
        var previous = 0L
        var end = 0
        for ((index, candle) in series.candles.withIndex()) {
            if (candle.openTimeEpochMs <= previous) {
                return QxDatasetInput.Unavailable("Dataset chronology is invalid.")
            }
            previous = candle.openTimeEpochMs
            if (previous <= cutoff - knownAfter) end = index + 1
        }
        val start = (end - QxAnalysisEngine.MAX_VISIBLE_BARS).coerceAtLeast(0)
        val window = series.candles.subList(start, end).toList()
        if (window.size < 6) return QxDatasetInput.Unavailable("Fewer than six closed bars at the selected cutoff.")
        val fingerprint = DatasetFingerprint.v2(window, series.timeframe.minutes, series.volumeAvailable)
        return QxDatasetInput.Ready(
            QxAnalysisRequest(
                runId = "qx-catalog-${selection.datasetId}-$cutoff",
                symbol = series.symbol, timeframe = series.timeframe, asOfMs = cutoff,
                source = QxSource(selection.datasetId, series.feedLabel, QxSourceKind.DECLARED_HISTORICAL,
                    provenance.licence, series.volumeAvailable),
                candles = window, expectedVisibleFingerprint = fingerprint, extendedMarketEvidence = true,
            ),
            provenance.fingerprint, series.candles.size, window.size,
            series.volumeAvailable && series.volumeSemantics == DatasetVolumeSemantics.EXCHANGE.label,
        )
    }
}
