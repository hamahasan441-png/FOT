package com.fot.core.p23.marketdata

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.indicators.factor.FactorField
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.OtherBar
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetAdapters
import com.fot.core.p23.marketdata.catalog.DatasetFuturesDetail
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetOther
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.marketdata.catalog.SideBySide
import com.fot.core.p23.omega.MadeMarkets
import com.fot.core.p23.quant.factor.FactorMarket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SideBySideTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_800_000_000_000L
    private val catalog by lazy { FileDatasetCatalog(tmp.newFolder("datasets")) { now } }
    private val pairs by lazy { SideBySide(catalog) { now } }

    private fun ok(r: ImportResult) = (r as? ImportResult.Success ?: throw AssertionError("$r")).manifest
    private fun refused(r: ImportResult) = (r as? ImportResult.Rejected ?: throw AssertionError("$r")).message

    /** [more] adds the text of further columns to a row. */
    private fun file(name: String, bars: List<Candle>, tf: Timeframe = Timeframe.M15, header: String = "", request: (CsvImportRequest) -> CsvImportRequest = { it }, more: (Int, Candle) -> String = { _, _ -> "" }): DatasetManifest {
        val text = "timestamp,open,high,low,close,volume$header\n" + bars.withIndex().joinToString("\n") { (i, c) -> "${c.openTimeEpochMs},${c.open},${c.high},${c.low},${c.close},${c.volume}" + more(i, c) }
        return ok(CsvDatasetImporter(catalog) { now }.import(text.byteInputStream(), request(CsvImportRequest(instrument = name, assetClass = AssetClass.CRYPTO, venue = "test", source = "$name file",
            licence = DatasetLicence.PUBLIC_TERMS, licenceText = "Terms of $name.", timeframe = tf, volumeSemantics = DatasetVolumeSemantics.EXCHANGE, isSynthetic = false))))
    }

    @Test fun onlyBarsOfTheSameMomentStandTogether() {
        val a = MadeMarkets.walk(2_000, seed = 1)
        val b = MadeMarkets.walk(2_100, seed = 2, start = 40.0)
        val gone = setOf(3, 900, 901, 1_999)
        val first = file("BTCUSDT", a)
        val other = file("ETHUSDT", b.filterIndexed { i, _ -> i !in gone })
        val m = ok(pairs.make(first.datasetId, other.datasetId))
        assertEquals(DatasetOther("ETHUSDT", "test", other.datasetId, first.datasetId, 1_996), m.other)
        assertEquals("BTCUSDT" to 2_000L, m.instrument to m.recordCount)
        assertEquals("Terms of BTCUSDT. ETHUSDT: Terms of ETHUSDT.", m.licenceText)
        assertTrue("${m.qualityReport.issues}", m.qualityReport.issues.any { "4 of 2000 bars have no bar of ETHUSDT" in it })

        val bars = catalog.candles(m.datasetId)!!
        assertEquals(b.take(2_000).mapIndexed { i, c -> if (i in gone) null else OtherBar(c.high, c.low, c.close) }, bars.map { it.other })
        assertEquals("the first market stays as it is", catalog.candles(first.datasetId)!!, bars.map { it.copy(other = null) })
        val records = catalog.records(m.datasetId)!!
        assertEquals(bars, records.candles())
        assertEquals(bars.map { it.other }, records.toRecords().map { it.other })
        assertEquals(bars.subList(890, 911), catalog.candles(m.datasetId, fromMs = bars[890].openTimeEpochMs, toMs = bars[910].openTimeEpochMs))
        assertEquals("the manifest of the file is the one that was made", m, catalog.get(m.datasetId))

        assertEquals("nothing that the first market does not have is mentioned", emptyList<String>(), m.ignoredColumns)

        // What a test computes for its data is what the catalog says, and the other market is a part of it.
        assertEquals(m.fingerprint, BacktestLabEngine.fingerprintSeries(DatasetAdapters.toMarketSeries(m, records)!!))
        assertEquals(first.fingerprint, BacktestLabEngine.fingerprintSeries(DatasetAdapters.toMarketSeries(first, catalog.records(first.datasetId)!!)!!))
        assertFalse(m.fingerprint == first.fingerprint || m.datasetId == first.datasetId)
        val third = file("SOLUSDT", b.filterIndexed { i, _ -> i !in gone })
        assertFalse("the same numbers of another market are another dataset", ok(pairs.make(first.datasetId, third.datasetId)).datasetId == m.datasetId)
        val again = pairs.make(first.datasetId, other.datasetId) as ImportResult.Success
        assertTrue(again.deduplicated && again.manifest == m)

        val others = FactorField.entries.filter { it.ofOther }
        assertTrue(FactorMarket.fields(m).containsAll(others) && FactorMarket.fields(first).none { it.ofOther })
        assertEquals("BTCUSDT file, with ETHUSDT beside it", m.from)
        assertTrue(DatasetAdapters.provenance(m).name, "with ETHUSDT beside it" in DatasetAdapters.provenance(m).name)
    }

    @Test fun whatTheFirstMarketStatesIsKept() {
        val a = MadeMarkets.walk(400, seed = 3)
        val columns = ",turnover,taker_buy_volume," + DatasetFuturesDetail.COLUMNS.joinToString(",")
        val first = file("BTCUSDT", a, header = columns, request = { it.copy(instrumentType = InstrumentType.PERPETUAL, statesFutures = true) }) { i, c ->
            ",${c.volume * (c.high + c.low) / 2},${c.boughtVolume}," + DatasetFuturesDetail.COLUMNS.indices.joinToString(",") { k -> if (k < 3) "0.000${1 + i % 7}" else "${1 + i % 5}.5" }
        }
        val before = catalog.candles(first.datasetId)!!
        assertTrue(before.all { it.futures != null && it.boughtVolume != null && it.tradedValue != null })
        val m = ok(pairs.make(first.datasetId, file("ETHUSDT", MadeMarkets.walk(400, seed = 4)).datasetId))
        assertEquals(before, catalog.candles(m.datasetId)!!.map { it.copy(other = null) })
        assertEquals(listOf(first.futuresDetail, first.tradeDetail, first.instrumentType, first.volumeSemantics, first.availability), listOf(m.futuresDetail, m.tradeDetail, m.instrumentType, m.volumeSemantics, m.availability))
        assertEquals(FactorMarket.fields(first) + FactorField.entries.filter { it.ofOther }, FactorMarket.fields(m))
    }

    @Test fun whatCannotBeComparedIsRefused() {
        val a = file("BTCUSDT", MadeMarkets.walk(500, seed = 5))
        val b = file("ETHUSDT", MadeMarkets.walk(500, seed = 6))
        val m = ok(pairs.make(a.datasetId, b.datasetId))
        assertTrue(refused(pairs.make("ds-none", b.datasetId)).contains("not in the catalog"))
        assertTrue(refused(pairs.make(a.datasetId, a.datasetId)).contains("two different markets"))
        assertTrue(refused(pairs.make(m.datasetId, b.datasetId)).contains("another market beside it already"))
        assertTrue(refused(pairs.make(b.datasetId, m.datasetId)).contains("another market beside it already"))
        assertTrue(refused(pairs.make(a.datasetId, file("SOLUSDT", MadeMarkets.walk(500, seed = 7, tf = Timeframe.H1), Timeframe.H1).datasetId)).contains("same length"))
        val made = file("DOGEUSDT", MadeMarkets.walk(500, seed = 8), request = { it.copy(isSynthetic = true, volumeSemantics = DatasetVolumeSemantics.SYNTHETIC) })
        assertTrue(refused(pairs.make(a.datasetId, made.datasetId)).contains("Made prices"))
        val holes = file("XRPUSDT", MadeMarkets.walk(500, seed = 9).filterIndexed { i, _ -> i % 10 != 5 })
        assertTrue(refused(pairs.make(a.datasetId, holes.datasetId)).contains("Only 450 of 500 bars"))
        assertTrue("the market with holes can still be the first one", pairs.make(holes.datasetId, a.datasetId) is ImportResult.Success)
        val late = file("ADAUSDT", MadeMarkets.walk(500, seed = 10), header = ",available_at") { _, c -> ",${c.openTimeEpochMs + 60 * 60_000L}" }
        assertTrue(refused(pairs.make(a.datasetId, late.datasetId)).contains("published after their close"))
        val day = 86_400_000L
        val later = file("BNBUSDT", MadeMarkets.walk(500, seed = 11).map { it.copy(openTimeEpochMs = it.openTimeEpochMs + 100 * day) })
        assertTrue(refused(pairs.make(a.datasetId, later.datasetId)).contains("no time in common"))
    }

    /** Such a column in a file of the owner may hold anything, so it is no other market. */
    @Test fun aFileCannotStateAnotherMarketItself() {
        val m = file("BTCUSDT", MadeMarkets.walk(50, seed = 12), header = ",other_high,other_low,other_close") { _, _ -> ",3,1,2" }
        assertNull(m.other)
        assertEquals(DatasetOther.COLUMNS, m.ignoredColumns)
        assertTrue(catalog.candles(m.datasetId)!!.all { it.other == null })
    }

    @Test fun datasetsThatShareBarsKnowEachOther() {
        val (a, b, c) = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT").mapIndexed { i, n -> file(n, MadeMarkets.walk(300, seed = 20 + i)).datasetId }
        val ab = ok(pairs.make(a, b)).datasetId
        val cb = ok(pairs.make(c, b)).datasetId
        assertEquals(setOf(a, ab), catalog.sameBars(a))
        assertEquals(setOf(b, ab, cb), catalog.sameBars(b))
        assertEquals(setOf(a, b, ab, cb), catalog.sameBars(ab))
        assertEquals(setOf("ds-none"), catalog.sameBars("ds-none"))
    }
}
