package com.fot.core.p23.marketdata

import com.fot.core.model.DataFreshness
import com.fot.core.marketdata.MarketConnectionState
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.ChartDataset
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChartDatasetTest {
    @get:Rule val temp = TemporaryFolder()
    private val hour = 3_600_000L
    private val start = 1_704_067_200_000L
    private val catalog by lazy { FileDatasetCatalog(temp.newFolder("catalog")) }

    private fun import(rows: Int, asset: AssetClass = AssetClass.CRYPTO, volume: DatasetVolumeSemantics = DatasetVolumeSemantics.EXCHANGE): String {
        val csv = "timestamp,open,high,low,close,volume\n" + (0 until rows).joinToString("\n") { i ->
            val o = 100 + i % 7 + 0.25
            "${start + i * hour},$o,${o + 2},${o - 2},${o + 1},${10 + i % 3}"
        }
        val request = CsvImportRequest(instrument = "COIN", assetClass = asset, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS,
            timeframe = Timeframe.H1, volumeSemantics = volume, isSynthetic = false)
        return (CsvDatasetImporter(catalog).import(csv.byteInputStream(), request) as ImportResult.Success).manifest.datasetId
    }

    private fun show(id: String, limit: Long? = Long.MAX_VALUE): ProviderResult<ChartDataset> = ChartDatasets.load(catalog, id) { limit }
    private fun shown(id: String, limit: Long? = Long.MAX_VALUE) = (show(id, limit) as ProviderResult.Success).value

    @Test fun theChartGetsTheBarsAndTheMeaningOfTheirVolume() {
        val d = shown(import(300))
        val s = d.at(Timeframe.H1)
        assertEquals(300, s.candles.size)
        assertEquals(VolumeSemantics.CENTRALIZED_EXCHANGE, s.volumeSemantics)
        assertEquals("IMPORTED HISTORY", s.statusBadge)
        assertFalse("history is never live", s.feedIdentity.liveLabelAllowed(DataFreshness.FRESH, MarketConnectionState.CONNECTED))
        assertEquals(2, d.instrument.pricePrecision)
        assertEquals(0.01, d.instrument.tickSize, 0.0)
        assertEquals(0.1, d.costs.commissionPct, 0.0)
        assertEquals(VolumeSemantics.UNKNOWN, shown(import(200, AssetClass.FX, DatasetVolumeSemantics.UNKNOWN)).at(Timeframe.H1).volumeSemantics)
    }

    @Test fun higherTimeframesAreBuiltAndLowerOnesAreNotInvented() {
        val d = shown(import(100))
        val four = d.at(Timeframe.H4).candles
        assertEquals(25, four.size)
        val base = d.series.candles
        assertEquals(base[3].close, four[0].close, 0.0)
        assertEquals(base.take(4).maxOf { it.high }, four[0].high, 0.0)
        assertTrue(d.at(Timeframe.M15).candles.isEmpty())
        assertTrue(d.at(Timeframe.M15).sourceLabel.contains("no 15m bars"))
    }

    @Test fun reservedBarsAreNeverGivenToTheChart() {
        val id = import(300)
        val limit = start + 200 * hour
        val d = shown(id, limit)
        // The last bar shown closes exactly where the reserved part starts.
        assertEquals(limit, d.series.candles.last().openTimeEpochMs + hour)
        assertTrue(Timeframe.entries.flatMap { tf -> d.at(tf).candles.map { it.openTimeEpochMs + tf.minutes * 60_000L } }.all { it <= limit })
        assertTrue(d.reserved)
        assertEquals("RESERVE_UNKNOWN", (show(id, null) as ProviderResult.Failure).code)
        assertEquals("RESERVED", (show(id, start) as ProviderResult.Failure).code)
        assertEquals("DATASET_UNAVAILABLE", (show("ds-0000000000000000") as ProviderResult.Failure).code)
    }

    @Test fun anEarlierPartCanBeShownButNoReservedBar() {
        val id = import(300)
        val part = (ChartDatasets.load(catalog, id, start + 99 * hour) { Long.MAX_VALUE } as ProviderResult.Success).value
        assertEquals(100, part.series.candles.size)
        assertTrue(part.at(Timeframe.H1).sourceLabel.contains("until"))
        val reserved = (ChartDatasets.load(catalog, id, start + 250 * hour) { start + 200 * hour } as ProviderResult.Success).value
        assertEquals(200, reserved.series.candles.size)
    }

    @Test fun aLongDatasetShowsItsNewestBars() {
        val d = shown(import(ChartDatasets.MAX_BARS + 50))
        assertEquals(ChartDatasets.MAX_BARS, d.series.candles.size)
        assertEquals(start + 50 * hour, d.series.candles.first().openTimeEpochMs)
    }
}
