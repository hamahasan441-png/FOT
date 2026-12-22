package com.fot.core.p23.marketdata

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.replay.CatalogEventSource
import com.fot.core.p23.quant.replay.EventReplayer
import com.fot.core.p23.quant.replay.ProfileSink
import com.fot.core.p23.quant.replay.ReplayEngineConfig
import com.fot.core.p23.quant.replay.ReplayAvailabilityReport
import com.fot.core.p23.quant.replay.ReplayState
import com.fot.core.p23.quant.replay.UnknownAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigDecimal

/** Phase 04: optional availability-time column through CSV import, catalog storage and replay. */
class AvailabilityColumnImportTest {
    @get:Rule val tmp = TemporaryFolder()

    private val t0 = 1_704_067_200_000L // 2024-01-01T00:00:00Z
    private val h = 3_600_000L
    private val now = 1_765_000_000_000L
    private var count = 0

    private fun catalog() = FileDatasetCatalog(File(tmp.root, "datasets-${count++}")) { now }

    private fun request(timeframe: Timeframe? = null) = CsvImportRequest(
        instrument = "EURUSD", assetClass = AssetClass.FX, venue = "test", source = "unit-test",
        licence = DatasetLicence.PUBLIC_TERMS, timeframe = timeframe, isSynthetic = true,
    )

    private fun run(csv: String, req: CsvImportRequest = request(), c: FileDatasetCatalog = catalog()): ImportResult =
        CsvDatasetImporter(c) { now }.import(csv.byteInputStream(), req, csv.length.toLong(), null)

    private fun ok(r: ImportResult) = (r as ImportResult.Success).manifest

    @Test
    fun availabilityColumnIsParsedStoredReloadedAndUsedByReplay() {
        val csv = "timestamp,price,size,side,available_at\n" +
            "$t0,1.1000,1,buy,${t0 + 50}\n" +
            "${t0 + 100},1.1005,1,sell,2024-01-01T00:00:00.500Z\n" +
            "${t0 + 200},1.1002,1,buy,\n"
        val c = catalog()
        val m = ok(run(csv, c = c))
        assertEquals(3L, m.recordCount)
        assertEquals(0L, m.rejectedRowCount)
        assertTrue(m.ignoredColumns.isEmpty())
        assertTrue(m.qualityReport.issues.none { it.contains("Ignored column") || it.contains("rejected") })

        val stored = c.records(m.datasetId)!!
        assertEquals(t0 + 50, stored.availableAt(0))
        assertEquals(t0 + 500, stored.availableAt(1))
        assertNull(stored.availableAt(2))
        assertEquals(t0 + 500, stored[1].availableAtMs)
        assertEquals("SELL", stored[1].side)

        // Reload from the catalog directory (records.csv round trip).
        val reopened = FileDatasetCatalog(c.baseDir.parentFile) { now }
        val reloaded = reopened.records(m.datasetId)!!
        assertEquals(stored.toRecords(), reloaded.toRecords())

        val source = CatalogEventSource.of(m, reloaded).getOrThrow()
        assertEquals(t0 + 50, source[0].availableAtMs)
        assertEquals(t0 + 500, source[1].availableAtMs)
        assertNull(source[2].availableAtMs)
        val config = ReplayEngineConfig(tickSize = BigDecimal("0.0001"), timeframe = QuantTimeframe.M1, marketType = QuantMarketType.FOREX)

        // At t0+400 the second trade is not available yet and the third states no availability.
        val capped = EventReplayer(source, listOf(ProfileSink(source.identity, config)), asOfMs = t0 + 400)
        assertEquals(1, capped.step(10))
        assertEquals(ReplayAvailabilityReport(applied = 1, withheldNotYetAvailable = 1, withheldUnknown = 1), capped.availability)
        assertNull(capped.error)

        // At t0+500 the second trade is available; the third needs the explicit assumption.
        val open = EventReplayer(source, listOf(ProfileSink(source.identity, config)), asOfMs = t0 + 500, unknownAvailability = UnknownAvailability.ASSUME_EVENT_TIME)
        assertEquals(3, open.step(10))
        assertEquals(1, open.availability.assumedEventTime)
        assertEquals(ReplayState.ENDED, open.state)
    }

    @Test
    fun badAvailabilityRowsAreRejectedAndCounted() {
        val csv = "timestamp,open,high,low,close,volume,available_at\n" +
            "$t0,1.1,1.2,1.0,1.15,100,${t0 + h}\n" +
            "${t0 + h},1.1,1.2,1.0,1.15,100,not-a-time\n" +
            "${t0 + 2 * h},1.1,1.2,1.0,1.15,100,${t0 + h}\n" +
            "${t0 + 3 * h},1.1,1.2,1.0,1.15,100,2024-01-01T00:00:00\n" +
            "${t0 + 4 * h},1.1,1.2,1.0,1.15,100,${t0 + 4 * h + 10}\n" +
            "${t0 + 5 * h},1.1,1.2,1.0,1.15,100,${t0 + 6 * h - 1}\n"
        val m = ok(run(csv, request(Timeframe.H1)))
        assertEquals(2L, m.recordCount)
        assertEquals(4L, m.rejectedRowCount)
        val codes = m.rowErrorsSample.map { it.code }
        assertEquals(2, codes.count { it == "INVALID_AVAILABILITY" })
        assertEquals(1, codes.count { it == "AVAILABILITY_BEFORE_EVENT" })
        // An hourly bar cannot be known ten milliseconds after it opened; the last instant inside the bar is its close.
        assertEquals(1, codes.count { it == "AVAILABILITY_BEFORE_BAR_CLOSE" })
        assertEquals(0L, m.availability!!.maxLagMs)

        val allBad = run("timestamp,open,high,low,close,volume,available_at\n${t0 + h},1.1,1.2,1.0,1.15,100,${t0}\n", request(Timeframe.H1))
        assertTrue(allBad is ImportResult.Rejected)
        assertEquals("NO_VALID_ROWS", (allBad as ImportResult.Rejected).code)
    }

    @Test
    fun oldRecordsFileWithoutAvailabilityColumnStillLoads() {
        val c = catalog()
        val m = ok(run("timestamp,open,high,low,close,volume\n$t0,1.1,1.2,1.0,1.15,100\n${t0 + h},1.1,1.2,1.0,1.15,120\n", request(Timeframe.H1), c))
        val file = File(File(c.baseDir, m.datasetId), FileDatasetCatalog.RECORDS_FILE)
        val oldLines = file.readLines().map { line ->
            if (line.startsWith("t,")) "t,open,high,low,close,volume,bid,ask,price,size,side"
            else line.substring(0, line.lastIndexOf(','))
        }
        file.writeText(oldLines.joinToString("\n") + "\n")
        val table = c.records(m.datasetId)!!
        assertEquals(2, table.size)
        assertNull(table.availableAt(0))
        assertNull(table.availableAt(1))
        assertEquals(100.0, table.value(0, com.fot.core.p23.marketdata.catalog.RecordTable.VOLUME)!!, 0.0)
        assertEquals(120.0, table.value(1, com.fot.core.p23.marketdata.catalog.RecordTable.VOLUME)!!, 0.0)
    }

    @Test
    fun availabilityIsPartOfTheDatasetIdentityButNotOfThePriceFingerprint() {
        val without = "timestamp,price,size,side\n$t0,1.1,1,buy\n${t0 + 100},1.1005,1,sell\n"
        val with = "timestamp,price,size,side,available_at\n$t0,1.1,1,buy,${t0 + 50}\n${t0 + 100},1.1005,1,sell,${t0 + 500}\n"
        val later = "timestamp,price,size,side,available_at\n$t0,1.1,1,buy,${t0 + 50}\n${t0 + 100},1.1005,1,sell,${t0 + 900}\n"
        val c = catalog()
        val a = ok(run(without, c = c))
        val b = ok(run(with, c = c))
        val d = ok(run(later, c = c))
        assertEquals(a.fingerprint, b.fingerprint)
        // The same prices known at other times are three datasets, not one.
        assertEquals(3, setOf(a.datasetId, b.datasetId, d.datasetId).size)
        assertNull(a.availability)
        assertEquals(400L, b.availability!!.maxLagMs)
        assertEquals(800L, d.availability!!.maxLagMs)
        assertNull(c.records(a.datasetId)!!.availableAt(0))
        assertEquals(t0 + 50, c.records(b.datasetId)!!.availableAt(0))
        assertTrue((run(with, c = c) as ImportResult.Success).deduplicated)
    }

    @Test
    fun duplicateRowsWithDifferentAvailabilityCountAsConflicting() {
        val header = "timestamp,open,high,low,close,volume,available_at\n"
        val row = "$t0,1.1,1.2,1.0,1.15,100"
        val same = ok(run(header + "$row,${t0 + h}\n$row,${t0 + h}\n", request(Timeframe.H1)))
        assertTrue(same.qualityReport.duplicateCount >= 1)
        assertTrue(same.qualityReport.issues.none { it.contains("conflicting values") })
        val conflict = ok(run(header + "$row,${t0 + h}\n$row,${t0 + h + 20}\n", request(Timeframe.H1)))
        assertTrue(conflict.qualityReport.duplicateCount >= 1)
        assertTrue(conflict.qualityReport.issues.any { it.contains("duplicate timestamp(s) carry conflicting values") })
    }
}
