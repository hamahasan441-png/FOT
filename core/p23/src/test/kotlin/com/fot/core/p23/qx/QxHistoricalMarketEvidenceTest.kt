package com.fot.core.p23.qx

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.ResolvedDataset
import com.fot.core.model.Candle
import com.fot.core.p23.quant.factor.FactorPanels
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import org.junit.Assert.*
import org.junit.Test

class QxHistoricalMarketEvidenceTest {
    private val start = 1_800_000_000_000L
    private val step = 300_000L
    private val selected = DatasetSource.Catalog("historical-fixture")

    private fun dataset(count: Int = 160, volume: Boolean = false): ResolvedDataset {
        val bars = (0 until count).map { i ->
            val p = 100.0 + i * 0.1 + listOf(0.0, 1.0, 2.0, 1.0, 0.0, -1.0, -2.0, -1.0)[i % 8]
            Candle(start + i * step, p, p + 0.8, p - 0.5, p + 0.2, 0.0)
        }
        val series = MarketSeries("XAUUSD", Timeframe.M5, bars, feedId = "fixture",
            feedLabel = "Historical test fixture", isSynthetic = false, volumeAvailable = volume,
            datasetId = selected.datasetId)
        val provenance = DatasetProvenance(selected.datasetId, "Fixture", 2,
            DatasetFingerprint.v2(bars, 5, volume), "TEST_FIXTURE", false, selected)
        return ResolvedDataset(series, provenance)
    }

    @Test fun historicalSelectionProducesBoundedFingerprintAndFourteenResults() {
        val d = dataset(4200)
        val input = QxHistoricalInput.prepare(selected, d) as QxDatasetInput.Ready
        assertEquals(4200, input.parentBars)
        assertEquals(4096, input.analysedBars)
        assertEquals(d.provenance.fingerprint, input.parentFingerprint)
        assertEquals(QxSourceKind.DECLARED_HISTORICAL, input.request.source.kind)
        assertFalse(input.request.source.volumeAvailable)
        val report = QxAnalysisEngine.analyze(input.request)
        assertEquals(QxVerdict.RESEARCH_ONLY, report.verdict)
        assertEquals(input.request.expectedVisibleFingerprint, report.visibleFingerprint)
        assertEquals(setOf("B00","B01","B02","B03","B04","B05","B06","B07","B08","B09","B23","B29","B56","B64"), report.results.map { it.roleId }.toSet())
        assertFalse(report.orderExecutionAuthorized)
        assertFalse(report.providerVerified)
    }

    @Test fun exchangeVolumeMeasurementsAndForwardStudyRequireExplicitCatalogSemantics() {
        val d = dataset(volume = true)
        val bars = d.series.candles.mapIndexed { i, b -> b.copy(volume = 10.0 + i % 11) }
        val semantics = DatasetVolumeSemantics.entries
        for (kind in semantics) {
            val series = d.series.copy(candles = bars, volumeSemantics = kind.label)
            val linked = d.copy(series = series, provenance = d.provenance.copy(fingerprint = DatasetFingerprint.v2(bars, 5, true)))
            val prepared = QxHistoricalInput.prepare(selected, linked, start + 140 * step) as QxDatasetInput.Ready
            val study = QxSnapshotStudy.inspect(prepared)
            assertEquals(140, study.bars.size)
            val id = "qlib158_vma5"
            if (kind == DatasetVolumeSemantics.EXCHANGE) {
                assertEquals(FactorPanels.last(id, bars.take(140)), study.factorValue(id))
                assertNotNull(study.factorValue(id))
                assertTrue(QxFactorStudy.evaluate(id, study).pairs >= 20)
            } else {
                assertNull(study.factorValue(id))
                assertEquals(0, QxFactorStudy.evaluate(id, study).pairs)
            }
            assertNull(QxSnapshotStudy.inspect(prepared.request).factorValue(id))
            assertNotNull(study.factorValue("qlib158_kmid"))
        }
    }

    @Test fun asOfCutoffExcludesOpenAndFutureBars() {
        val input = QxHistoricalInput.prepare(selected, dataset(), start + 80 * step) as QxDatasetInput.Ready
        assertEquals(80, input.analysedBars)
        assertEquals(start + 79 * step, input.request.candles.last().openTimeEpochMs)
        val a = QxAnalysisEngine.analyze(input.request)
        val future = dataset().series.candles.drop(80)
        val b = QxAnalysisEngine.analyze(input.request.copy(candles = input.request.candles + future))
        assertEquals(a, b)
        assertTrue(a.results.all { it.asOfMs == start + 80 * step })
    }

    @Test fun rejectsWrongSelectionUnknownLicenceSyntheticAndTampering() {
        val d = dataset()
        val bad = listOf(
            d.copy(provenance = d.provenance.copy(licence = "UNKNOWN")),
            d.copy(provenance = d.provenance.copy(isSynthetic = true)),
            d.copy(series = d.series.copy(isSynthetic = true)),
            d.copy(series = d.series.copy(candles = d.series.candles.dropLast(1))),
            d.copy(provenance = d.provenance.copy(source = null)),
        )
        for (invalid in bad) assertTrue(QxHistoricalInput.prepare(selected, invalid) is QxDatasetInput.Unavailable)
        assertTrue(QxHistoricalInput.prepare(DatasetSource.Catalog("other"), d) is QxDatasetInput.Unavailable)
    }

    @Test fun blockedExtendedInputReportsAllSelectedRolesUnavailable() {
        val input = QxHistoricalInput.prepare(selected, dataset()) as QxDatasetInput.Ready
        val report = QxAnalysisEngine.analyze(input.request.copy(expectedVisibleFingerprint = "bad"))
        assertEquals(QxVerdict.NO_DATA, report.verdict)
        assertEquals(14, report.results.size)
        assertTrue(report.results.filter { it.roleId in QxMarketEvidence.roleIds }.all { it.status == QxRoleStatus.UNAVAILABLE })
    }

    @Test fun higherTimeframeDropsPartialLeadingAndTrailingBucketsAndRejectsInternalHoles() {
        val bars = dataset(700).series.candles
        val h = QxMarketEvidence.higher(Timeframe.M5, bars.drop(1)).single()
        assertEquals(Timeframe.H1, h.timeframe)
        assertEquals(57, h.candles.size)
        assertEquals(start + 12 * step, h.candles.first().openTimeEpochMs)
        assertEquals(bars[695].close, h.candles.last().close, 0.0)
        assertTrue(QxMarketEvidence.higher(Timeframe.M5, bars.filterIndexed { i, _ -> i != 25 }).isEmpty())
        val input = QxHistoricalInput.prepare(selected, dataset(700)) as QxDatasetInput.Ready
        val report = QxAnalysisEngine.analyze(input.request)
        for (role in listOf("B06", "B08", "B23", "B29"))
            assertEquals(QxRoleStatus.AVAILABLE, report.results.single { it.roleId == role }.status)
    }

    @Test fun anomalyReferenceExcludesTestObservationAndHandlesFlatHistory() {
        val bars = dataset(65).series.candles
        assertNull(QxReturnEvidence.measure(bars.drop(1)))
        val stats = QxReturnEvidence.measure(bars)!!
        val shock = QxReturnEvidence.measure(bars.dropLast(1) + bars.last().copy(close = 150.0))!!
        assertEquals(stats.median, shock.median, 0.0)
        assertEquals(stats.mad, shock.mad, 0.0)
        assertTrue(shock.sigma > stats.sigma)
        val flat = QxReturnEvidence.measure(bars.map { it.copy(close = 100.0) })!!
        assertNull(flat.robustZ)
        assertEquals(0.0, flat.blockError, 0.0)
        assertEquals(0.0, flat.sigma, 0.0)
    }

    @Test fun gapIsNotSilentlyRepaired() {
        val d = dataset()
        val series = d.series.copy(candles = d.series.candles.filterIndexed { i, _ -> i != 20 })
        val updated = d.copy(series = series,
            provenance = d.provenance.copy(fingerprint = DatasetFingerprint.v2(series.candles, 5, false)))
        val input = QxHistoricalInput.prepare(selected, updated) as QxDatasetInput.Ready
        assertEquals(QxVerdict.NO_DATA, QxAnalysisEngine.analyze(input.request).verdict)
    }
}
