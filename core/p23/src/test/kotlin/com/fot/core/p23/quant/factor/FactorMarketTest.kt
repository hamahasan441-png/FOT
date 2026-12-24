package com.fot.core.p23.quant.factor

import com.fot.core.indicators.factor.Factor
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorNeed
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetFuturesDetail
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.marketdata.catalog.RecordTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Random

class FactorMarketTest {
    @get:Rule val tmp = TemporaryFolder()
    private val catalog by lazy { FileDatasetCatalog(tmp.root) }
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % 3_600_000L
    private val step = 3_600_000L

    private fun import(symbol: String, rows: List<String>, detail: Boolean = true, synthetic: Boolean = false, timeframe: Timeframe = Timeframe.H1): DatasetManifest {
        val header = "timestamp,open,high,low,close,volume" + if (detail) ",turnover,taker_buy_volume" else ""
        val request = CsvImportRequest(instrument = symbol, assetClass = AssetClass.CRYPTO, venue = "T", source = "test",
            licence = DatasetLicence.PUBLIC_TERMS, timeframe = timeframe,
            volumeSemantics = if (synthetic) DatasetVolumeSemantics.SYNTHETIC else DatasetVolumeSemantics.EXCHANGE,
            isSynthetic = synthetic, instrumentType = InstrumentType.SPOT)
        val text = header + "\n" + rows.joinToString("\n") { if (detail) it else it.split(',').take(6).joinToString(",") }
        return (CsvDatasetImporter(catalog).import(text.byteInputStream(), request) as ImportResult.Success).manifest
    }

    private fun rows(k: Int, bars: Int = 60, skip: Int = -1) = (0 until bars).filter { it != skip }.map { i ->
        val p = 100.0 + k * 10 + (i * (k + 3)) % 7
        "${start + i * step},$p,${p + 2},${p - 2},${p + 1},10,${10 * (p + 0.5)},4"
    }

    private fun load(id: String, limit: (String) -> Long? = { Long.MAX_VALUE }) = FactorMarket.load(catalog, id, developmentLimit = limit)

    @Test fun datasetsShareOneAxisAndMissingBarsStayMissing() {
        val first = import("A", rows(0))
        for (k in 1..4) import("S$k", rows(k, skip = if (k == 2) 30 else -1))
        val market = load(first.datasetId) as FactorMarket.Ready
        assertEquals(listOf("A", "S1", "S2", "S3", "S4"), market.panel.instruments.sorted())
        assertEquals("A", market.panel.instruments.first())
        assertEquals(60, market.panel.size)
        val close = market.panel.column(FactorField.CLOSE)
        assertTrue(close[market.panel.instruments.indexOf("S2")][30].isNaN())
        assertEquals(1, close.sumOf { row -> row.count { it.isNaN() } })
        assertEquals(100.5, market.panel.column(FactorField.VWAP)[0][0], 1e-12)
        for (f in FactorLibrary.all()) assertEquals(f.id, FactorNeed.PERPETUAL !in f.needs, market.blockReason(f) == null)
        assertEquals("Requires the funding rate of a perpetual in every dataset.", market.blockReason(FactorLibrary.find("futures_funding")!!))
    }

    @Test fun whatAnExchangeStatesAboutPerpetualsIsCompared() {
        fun perpetual(k: Int, positions: Boolean): DatasetManifest {
            val rows = rows(k).mapIndexed { i, r -> "${r.split(',').take(6).joinToString(",")},0,0,${k * 0.0001},${if (positions) "${1_000 * k + i}" else ""},1.5,2" }
            val request = CsvImportRequest(instrument = "P$k", assetClass = AssetClass.CRYPTO, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.H1,
                volumeSemantics = DatasetVolumeSemantics.EXCHANGE, isSynthetic = false, instrumentType = InstrumentType.PERPETUAL, statesFutures = true)
            return (CsvDatasetImporter(catalog).import(("timestamp,open,high,low,close,volume,${DatasetFuturesDetail.COLUMNS.joinToString(",")}\n" + rows.joinToString("\n")).byteInputStream(), request) as ImportResult.Success).manifest
        }
        val ids = (1..5).map { perpetual(it, positions = true).datasetId }
        val panel = (load(ids[0]) as FactorMarket.Ready).panel
        assertEquals(listOf(1, 2, 3, 4, 5).map { it * 0.0001 }, panel.instruments.indices.map { panel.column(FactorField.FUNDING)[it][30] }.sorted())
        assertEquals(3_030.0, panel.column(FactorField.OPEN_INTEREST)[panel.instruments.indexOf("P3")][30], 0.0)
        assertEquals(1.5 to 2.0, panel.column(FactorField.LONG_SHORT)[0][0] to panel.column(FactorField.TOP_LONG_SHORT)[0][0])
        // One dataset without open interest: no formula reads it, and the funding is still compared.
        perpetual(6, positions = false)
        val market = load(ids[0]) as FactorMarket.Ready
        assertEquals("Requires the open interest of a perpetual in every dataset.", market.blockReason(FactorLibrary.find("futures_interest_move")!!))
        assertNull(market.blockReason(FactorLibrary.find("futures_funding")!!))
    }

    @Test fun thePanelEndsBeforeEveryReservation() {
        val ids = (0..4).map { import("S$it", rows(it)).datasetId }
        val reserved = start + 40 * step
        val market = load(ids[0]) { if (it == ids[3]) reserved else Long.MAX_VALUE } as FactorMarket.Ready
        assertEquals(reserved, market.openTimes.last() + step)
        assertTrue(load(ids[0]) { null } is FactorMarket.Unavailable)
    }

    @Test fun unsuitableDatasetsAreNotUsed() {
        val first = import("A", rows(0))
        for (k in 1..3) import("S$k", rows(k))
        import("FAKE", rows(5), synthetic = true)
        val refused = load(first.datasetId) as FactorMarket.Unavailable
        assertTrue(refused.reason, refused.reason.contains("The catalog has 4"))
        val plain = import("S4", rows(4), detail = false)
        val market = load(first.datasetId) as FactorMarket.Ready
        assertTrue(plain.datasetId in market.datasetIds)
        assertFalse(FactorField.VWAP in market.panel.fields)
        assertTrue(FactorField.VOLUME in market.panel.fields)
        assertTrue(market.blockReason(FactorLibrary.find("alpha101_025")!!)!!.contains("traded value"))
    }

    @Test fun tradeDetailIsStoredCheckedAndPartOfTheIdentity() {
        val with = import("A", rows(0))
        val without = import("A", rows(0), detail = false)
        assertEquals(with.fingerprint, without.fingerprint)
        assertNotEquals(with.datasetId, without.datasetId)
        assertNull(without.tradeDetail)
        assertEquals(60L, with.tradeDetail!!.rowsWithTurnover)
        assertEquals(4.0, catalog.records(with.datasetId)!!.value(59, RecordTable.TAKER_BUY_VOLUME)!!, 0.0)
        assertEquals(with, catalog.get(with.datasetId))
        // A turnover far outside the range of the bar, and more bought than traded.
        val bad = rows(1).toMutableList().also {
            it[3] = it[3].split(',').toMutableList().also { f -> f[6] = "5"; f[7] = "11" }.joinToString(",")
        }
        val checked = import("B", bad)
        assertEquals(60L, checked.recordCount)
        assertEquals(2L, checked.tradeDetail!!.valuesDropped)
        assertEquals(59L, checked.tradeDetail!!.rowsWithTurnover)
        assertTrue(checked.qualityReport.issues.any { it.startsWith("2 turnover or taker buy") })
    }

    /** Ten instruments. With [signal], the traded volume of a bar orders the returns that follow it. */
    private fun market(signal: Boolean, bars: Int = 901): FactorMarket.Ready {
        val random = Random(7)
        val columns = FactorField.entries.associateWith { List(10) { DoubleArray(bars) } }
        for (r in 0 until 10) {
            var price = 100.0
            var drift = 0.0
            for (i in 0 until bars) {
                val open = price
                val volume = 1000.0 + random.nextInt(1000)
                val close = open * (1 + 0.001 * random.nextGaussian())
                // The move after the next open, when a decision at this close can take part.
                price = close * (1 + drift + 0.004 * random.nextGaussian())
                if (i % CrossSectionalStudy.HORIZON == 0) drift = if (signal) (volume - 1500) / 500 * 0.002 else 0.0
                columns.getValue(FactorField.OPEN)[r][i] = open
                columns.getValue(FactorField.CLOSE)[r][i] = close
                columns.getValue(FactorField.HIGH)[r][i] = maxOf(open, close) * 1.001
                columns.getValue(FactorField.LOW)[r][i] = minOf(open, close) * 0.999
                columns.getValue(FactorField.VOLUME)[r][i] = volume
                columns.getValue(FactorField.VWAP)[r][i] = (open + close) / 2
            }
        }
        return FactorMarket.Ready(FactorPanel(List(10) { "S$it" }, bars, columns), List(10) { "ds$it" }, LongArray(bars) { it * step }, step)
    }

    private val sample = listOf("qlib158_kmid", "qlib158_ksft", "qlib158_roc5", "qlib158_std20", "alpha101_012", "gtja191_014")

    @Test fun aPlantedSignalIsFoundAndNoiseIsNot() {
        val volume = Factor("test_volume", FactorExpression.parse("volume"))
        val scaled = Factor("test_same", FactorExpression.parse("3 - 2 * volume"))
        val factors = sample.map { FactorLibrary.find(it)!! } + volume + scaled
        val found = CrossSectionalStudy.screen(market(true), factors)
        assertEquals("the scaled copy is the same signal", factors.size - 1, found.signalsTried)
        assertEquals("test_volume", found.scores.first().id)
        assertTrue(found.scores.first().toString(), found.scores.first().holds)
        assertTrue(found.scores.first().selection.mean > 0.1)
        assertTrue(CrossSectionalStudy.screen(market(false), factors).scores.none { it.holds })
    }

    @Test fun aReturnStartsAfterTheFactorIsKnown() {
        val data = market(false)
        val open = data.panel.column(FactorField.OPEN)
        // The gap from this close to the next open is over before a decision can use it.
        val gap = List(10) { r -> DoubleArray(data.panel.size) { i -> if (i + 1 < data.panel.size) open[r][i + 1] - open[r][i] else Double.NaN } }
        val ic = CrossSectionalStudy.summarize(CrossSectionalStudy.periodIcs(gap, data.panel).toList())!!
        assertTrue(ic.toString(), kotlin.math.abs(ic.tStat) < 3)
        val reached = List(10) { r -> DoubleArray(data.panel.size) { i -> if (i + 4 < data.panel.size) open[r][i + 4] / open[r][i + 1] else Double.NaN } }
        assertTrue(CrossSectionalStudy.periodIcs(reached, data.panel).all { it == 1.0 })
    }

    @Test fun cancellingGivesNoPartialRanking() {
        var calls = 0
        val screen = CrossSectionalStudy.screen(market(false), sample.map { FactorLibrary.find(it)!! }, cancelled = { ++calls > 2 })
        assertTrue(screen.cancelled)
        assertTrue(screen.scores.isEmpty())
    }
}
