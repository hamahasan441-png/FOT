package com.fot.core.p23.marketdata

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetFileImporter
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.marketdata.quotes.QuoteManifest
import com.fot.core.p23.marketdata.quotes.QuoteSave
import com.fot.core.p23.qx.mission.levels.Decision
import com.fot.core.p23.qx.mission.levels.LevelFeed
import com.fot.core.p23.qx.mission.levels.LevelReplay
import com.fot.core.p23.qx.mission.levels.LevelRequest
import com.fot.core.p23.qx.mission.levels.UtcRange
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DatasetFileImporterTest {
    @get:Rule val temp = TemporaryFolder()
    private val catalog by lazy { FileDatasetCatalog(temp.newFolder("catalog")) }
    private val work by lazy { File(temp.root, "work") }
    private val importer by lazy { DatasetFileImporter(catalog, work) }

    private fun lzma(raw: ByteArray) = ByteArrayOutputStream().also { out -> LZMAOutputStream(out, LZMA2Options(1), raw.size.toLong()).use { it.write(raw) } }.toByteArray()
    private fun data(write: DataOutputStream.() -> Unit) = lzma(ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray())
    private fun ticks(vararg t: Triple<Int, Int, Int>) = data { t.forEach { (ms, ask, bid) -> writeInt(ms); writeInt(ask); writeInt(bid); writeFloat(0.1f); writeFloat(0.2f) } }
    /** Second, open, close, low, high, volume: the order of the source. */
    private fun candles(vararg c: List<Number>) = data { c.forEach { r -> r.take(5).forEach { writeInt(it.toInt()) }; writeFloat(r[5].toFloat()) } }
    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (name, bytes) -> z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() } }
    }.toByteArray()

    private fun request(symbol: String = "XAUUSD", timeframe: Timeframe? = Timeframe.M1) = CsvImportRequest(
        instrument = symbol, assetClass = if (symbol == "XAUUSD") AssetClass.METAL else AssetClass.FX, venue = "Dukascopy", source = "test",
        licence = DatasetLicence.USER_ASSERTED_LICENSED, timeframe = timeframe, isSynthetic = false)
    private fun run(bytes: ByteArray, request: CsvImportRequest = request()) = importer.import(bytes.inputStream(), request, bytes.size.toLong())
    private fun imported(bytes: ByteArray, request: CsvImportRequest = request()): DatasetManifest = when (val r = run(bytes, request)) {
        is ImportResult.Success -> r.manifest
        is ImportResult.Rejected -> error("${r.code}: ${r.message}")
    }
    private fun refused(bytes: ByteArray, request: CsvImportRequest = request()) = (run(bytes, request) as ImportResult.Rejected).code
    private fun bars(m: DatasetManifest): List<Candle> = checkNotNull(catalog.candles(m.datasetId))
    private fun at(text: String) = Instant.parse(text).toEpochMilli()

    @Test fun ticksBecomeBarsOfBidPricesWithTheNumberOfQuotes() {
        val bytes = zip("XAUUSD/2024/00/31/13h_ticks.bi5" to ticks(Triple(500, 2_063_455, 2_063_145), Triple(30_000, 2_064_100, 2_063_900),
            Triple(59_999, 2_062_500, 2_062_300), Triple(120_000, 2_063_000, 2_062_800)))
        val m = imported(bytes)
        assertEquals(listOf(
            Candle(at("2024-01-31T13:00:00Z"), 2063.145, 2063.9, 2062.3, 2062.3, 3.0),
            Candle(at("2024-01-31T13:02:00Z"), 2062.8, 2062.8, 2062.8, 2062.8, 1.0),
        ), bars(m))
        assertEquals("quotes are counted, nothing was traded", DatasetVolumeSemantics.TICK_COUNT, m.volumeSemantics)
        assertEquals(Hashing.hex(MessageDigest.getInstance("SHA-256").digest(bytes)), m.qualityReport.provenance?.checksumSha256)
        assertTrue(m.qualityReport.issues.toString(), m.qualityReport.issues.any { "0.2275 on average over 4 quotes" in it })
        val costs = ChartDatasets.assumedCosts(m)
        assertEquals("a test on these bars pays the spread that was quoted", 0.2275, costs.halfSpread * 2, 1e-12)
        assertFalse("nothing stays behind", work.exists())
    }

    @Test fun dailyDukascopyExportsUseMidnightUtcAndPreserveQuoteCoverage() {
        val archive = QuoteArchive(File(temp.root, "daily"))
        val reader = DatasetFileImporter(catalog, work, quotes = archive)
        val day = "XAUUSD/2024/01/29_ticks.bi5"
        val bytes = zip(day to ticks(Triple(0, 2_000_100, 2_000_000), Triple(86_399_999, 2_010_200, 2_010_000)))
        val saved = reader.import(bytes.inputStream(), request(timeframe = Timeframe.H1)) as ImportResult.Success
        val candles = bars(saved.manifest)
        assertEquals(listOf(at("2024-02-29T00:00:00Z"), at("2024-02-29T23:00:00Z")), candles.map { it.openTimeEpochMs })
        assertEquals(listOf(2000.0, 2010.0), candles.map { it.close })
        val quotes = (reader.savedQuotes as QuoteSave.Saved).manifest
        assertEquals((0..23).toSet(), quotes.chunks.single().hours)
        assertEquals(2L, quotes.quotes)
        assertEquals(DatasetVolumeSemantics.TICK_COUNT, saved.manifest.volumeSemantics)
        val tick = ticks(Triple(10, 2_000_100, 2_000_000))
        assertEquals("BI5_WITHOUT_DATE", refused(zip("XAUUSD/2023/01/29_ticks.bi5" to tick)))
        assertEquals("BI5_DAMAGED", refused(zip(day to ticks(Triple(86_400_000, 2_000_100, 2_000_000)))))
        assertEquals("BI5_MIXED", refused(zip(day to tick, "XAUUSD/2024/02/01/00h_ticks.bi5" to tick)))
    }

    @Test fun ticksKeepTheirBidAndAsk() {
        val archive = QuoteArchive(File(temp.root, "quotes"))
        val withQuotes = DatasetFileImporter(catalog, work, quotes = archive)
        val bytes = zip("XAUUSD/2024/00/31/13h_ticks.bi5" to ticks(Triple(500, 2_063_455, 2_063_145), Triple(500, 2_063_460, 2_063_150), Triple(30_000, 2_064_100, 2_063_900)),
            "XAUUSD/2024/00/31/14h_ticks.bi5" to ByteArray(0))
        withQuotes.import(bytes.inputStream(), request(), bytes.size.toLong()) as ImportResult.Success
        val saved = withQuotes.savedQuotes as QuoteSave.Saved
        assertEquals(3L, saved.manifest.quotes)
        assertEquals("an hour without a quote is still covered", setOf(13, 14), saved.manifest.chunks.single().hours)
        val read = ArrayList<List<Number>>()
        archive.read(saved.manifest, 0, Long.MAX_VALUE) { q -> read += listOf(q.atMs, q.bid, q.ask, q.bidSize, q.askSize); true }
        val hour = at("2024-01-31T13:00:00Z")
        assertEquals(listOf(listOf<Number>(hour + 500, 2_063_145L, 2_063_455L, 0.2f, 0.1f), listOf<Number>(hour + 500, 2_063_150L, 2_063_460L, 0.2f, 0.1f), listOf<Number>(hour + 30_000, 2_063_900L, 2_064_100L, 0.2f, 0.1f)), read)
        assertEquals(setOf(Hashing.hex(MessageDigest.getInstance("SHA-256").digest(bytes))), saved.manifest.sourceSha256)
        // The same file again changes nothing, and a file without ticks saves none.
        withQuotes.import(bytes.inputStream(), request(), bytes.size.toLong())
        assertEquals(0, (withQuotes.savedQuotes as QuoteSave.Saved).newDays)
        val csv = "timestamp,open,high,low,close\n${at("2024-01-03T00:00:00Z")},1,2,1,1.5".toByteArray()
        withQuotes.import(csv.inputStream(), request("EURUSD", Timeframe.H1), csv.size.toLong())
        assertEquals(null, withQuotes.savedQuotes)
    }

    /** Synthetic BI5 in the provider's actual LZMA record format. The final minute belongs to the next range. */
    @Test fun compressedM1AndM5AgreeAndOrdersUseTheFirstEligibleTick() {
        val records = listOf(
            0 to 1_998_000, 59_999 to 1_998_100, 60_000 to 1_999_000, 120_000 to 1_997_000,
            180_000 to 2_000_000, 240_000 to 1_999_000, 299_999 to 1_999_500,
            300_000 to 2_002_000, 300_249 to 2_001_000,
            300_250 to 2_000_000, 300_250 to 1_998_800,
            300_251 to 2_000_000, 300_251 to 2_001_200,
            360_000 to 2_000_400, 420_000 to 2_000_300, 480_000 to 2_000_200,
            540_000 to 2_000_500, 600_000 to 2_900_000,
        )
        val bytes = zip("XAUUSD/2024/00/31/13h_ticks.bi5" to ticks(*records.map { (ms, bid) ->
            Triple(ms, bid + 200, bid)
        }.toTypedArray()))
        val archive = QuoteArchive(temp.newFolder("quotes"))
        val reader = DatasetFileImporter(catalog, work, quotes = archive)
        fun ingest(timeframe: Timeframe): DatasetManifest {
            val r = request(timeframe = timeframe).copy(isSynthetic = true, volumeSemantics = DatasetVolumeSemantics.TICK_COUNT)
            return (reader.import(bytes.inputStream(), r, bytes.size.toLong()) as ImportResult.Success).manifest
        }
        val hour = at("2024-01-31T13:00:00Z")
        val m1 = bars(ingest(Timeframe.M1))
        val m5 = ingest(Timeframe.M5)
        val saved = reader.savedQuotes as QuoteSave.Saved
        assertEquals(0 to 1, saved.newDays to saved.keptDays)
        assertEquals(1_000, saved.manifest.scale)
        // ThanosAi 03fedd5, providers parser 11.1. Reference UTC seconds become FOT milliseconds.
        val opens = listOf(1998.0, 1999.0, 1997.0, 2000.0, 1999.0, 2002.0, 2000.4, 2000.3, 2000.2, 2000.5, 2900.0)
        val expected = opens.mapIndexed { i, p ->
            val t = (1_706_706_000L + i * 60) * 1_000L
            when (i) {
                0 -> Candle(t, p, 1998.1, p, 1998.1, 2.0)
                4 -> Candle(t, p, 1999.5, p, 1999.5, 2.0)
                5 -> Candle(t, p, p, 1998.8, 2001.2, 6.0)
                else -> Candle(t, p, p, p, p, 1.0)
            }
        }
        assertEquals(expected, m1)
        val joined = m1.chunked(5).map { group ->
            Candle(group.first().openTimeEpochMs, group.first().open, group.maxOf { it.high },
                group.minOf { it.low }, group.last().close, group.sumOf { it.volume })
        }
        assertEquals(joined, bars(m5))
        val range = UtcRange(hour, hour + 600_000L)
        val settings = LevelRequest(
            costs = ExecutionCosts(tickSize = 0.001, slippagePct = 0.0, commissionPerUnit = 0.01),
            cashRisk = 10.0, latencyMs = 250, exploratory = true,
        )
        fun feed(d: DatasetManifest = m5, input: QuoteArchive = archive, r: LevelRequest = settings) =
            LevelFeed(catalog, d, r, input) {}
        val loaded = feed().load(range, 2)
        assertEquals(17L, loaded.quotes)
        assertEquals(2, loaded.bars.size)
        for ((i, bar) in loaded.bars.withIndex()) {
            val b = joined[i]
            assertEquals(b.openTimeEpochMs, bar.openTimeEpochMs)
            assertEquals(b.open + 0.1, bar.open, 1e-10)
            assertEquals(b.high + 0.1, bar.high, 1e-10)
            assertEquals(b.low + 0.1, bar.low, 1e-10)
            assertEquals(b.close + 0.1, bar.close, 1e-10)
            assertEquals(b.volume, bar.volume, 0.0)
        }
        val decision = hour + 300_000
        val jobs = listOf(1, -1).map { side ->
            LevelReplay(settings, listOf(Decision("decision", decision, side, 1.0)), range, extraDelay = if (side > 0) 0 else 1)
        }
        for (result in feed().execute(loaded.bars, range, jobs)) {
            val t = result.trades.single()
            assertFalse(result.incomplete)
            assertEquals("stop", t.reason)
            assertEquals(decision + if (t.direction > 0) 250 else 251, t.entryMs)
            assertEquals("The second quote with that timestamp stops the trade", t.entryMs, t.exitMs)
            assertEquals(if (t.direction > 0) 2000.2 else 2000.0, t.entry, 1e-8)
            assertEquals(if (t.direction > 0) 1998.8 else 2001.4, t.exit, 1e-8)
            assertEquals(-12.0, t.gross, 1e-8)
            assertEquals(2.0, t.spread, 1e-8)
            assertEquals(0.20, t.fees, 1e-8)
            assertEquals(-14.20, t.net, 1e-8)
        }
        assertThrows(IllegalArgumentException::class.java) { feed(m5.copy(source = "te_st")) }
        assertThrows(IllegalArgumentException::class.java) { feed(m5.copy(licence = DatasetLicence.UNKNOWN)) }
        assertThrows(IllegalArgumentException::class.java) { feed(r = settings.copy(costs = settings.costs.copy(tickSize = 0.01))) }
        fun copyArchive(head: QuoteManifest): QuoteArchive = QuoteArchive(temp.newFolder()).also { other ->
            other.open(head.copy(chunks = emptyList())).use { w ->
                w.covers(hour)
                archive.read(saved.manifest, range.from, range.until) { q -> q.atMs == decision + 249 || w.add(q) }
                assertTrue(w.finish() is QuoteSave.Saved)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { feed(input = copyArchive(saved.manifest.copy(sourceSha256 = emptySet()))) }
        assertThrows(IllegalArgumentException::class.java) { feed(input = copyArchive(saved.manifest.copy(scale = 100))) }
        // Removing the interior quote changes none of the bid OHLC values.
        val partial = feed(input = copyArchive(saved.manifest))
        val failure = assertThrows(IllegalArgumentException::class.java) { partial.load(range, 2) }
        assertTrue(failure.message.orEmpty().contains("quote count"))
    }

    @Test fun quotesBesideTheBarsOfACsvGiveTheSpread() {
        val csv = "timestamp,open,high,low,close,bid,ask\n${at("2024-01-03T00:00:00Z")},1,2,1,1.5,1.5,1.7\n${at("2024-01-03T01:00:00Z")},1,2,1,1.5,1.5,1.6"
        assertEquals(0.15, imported(csv.toByteArray(), request("EURUSD", Timeframe.H1)).averageSpread!!, 1e-12)
        val none = imported("timestamp,open,high,low,close\n${at("2024-01-03T00:00:00Z")},1,2,1,1.5".toByteArray(), request("EURUSD", Timeframe.H1))
        assertEquals("no spread is invented", 0.0, ChartDatasets.assumedCosts(none).halfSpread, 0.0)
    }

    /** Written by the LZMA encoder of Python, which states no length. */
    @Test fun aFileOfAnotherEncoderIsRead() {
        val file = Base64.getDecoder().decode("XQAAgAD//////////wAAYARoqGuXEbjqvX8fnJnGnVoq2gu+3yFx0UbODC4j1syhhI1tYQ6JPfsdb4A=")
        assertEquals(listOf(2063.145, 2063.7), bars(imported(zip("d/XAUUSD/2024/05/03/00h_ticks.bi5" to file))).map { it.close })
    }

    @Test fun minuteCandlesOfTheBidSideAreJoinedAndFilledMinutesAreLeftOut() {
        val bid = candles(listOf(0, 110_000, 110_010, 109_990, 110_020, 5.5f), listOf(60, 110_010, 110_030, 110_005, 110_040, 2.5f),
            listOf(120, 110_030, 110_030, 110_030, 110_030, 0f), listOf(300, 110_030, 110_000, 109_980, 110_035, 1f))
        val m = imported(zip("EURUSD/2024/01/29/ASK_candles_min_1.bi5" to bid, "EURUSD/2024/01/29/BID_candles_min_1.bi5" to bid), request("EURUSD", Timeframe.M5))
        assertEquals(listOf(
            Candle(at("2024-02-29T00:00:00Z"), 1.1, 1.1004, 1.0999, 1.1003, 8.0),
            Candle(at("2024-02-29T00:05:00Z"), 1.1003, 1.10035, 1.0998, 1.1, 1.0),
        ), bars(m))
        assertEquals(DatasetVolumeSemantics.QUOTED, m.volumeSemantics)
        val notes = m.qualityReport.issues.joinToString()
        assertTrue(notes, "1 file(s) with ask prices were not used" in notes && "1 candle(s) without a quote were left out" in notes)
    }

    @Test fun aBarThatTheFilesDoNotCoverWholeIsLeftOutButTheWeekendIsNotMissed() {
        fun hour(day: String, h: Int) = "XAUUSD/2024/00/$day/${"%02d".format(Locale.ROOT, h)}h_ticks.bi5" to ticks(Triple(1_000, 2_000_500, 2_000_000 + h))
        // Friday 5 January from 10:00, then Sunday 7 January, when the market opens at 22:00 UTC in Asia's morning hours.
        val files = (10..21).map { hour("05", it) } + (22..23).map { hour("07", it) } + (0..3).map { hour("08", it) } + hour("08", 5)
        val m = imported(zip(*files.toTypedArray()), request(timeframe = Timeframe.H4))
        assertEquals(listOf("2024-01-05T12:00:00Z", "2024-01-05T16:00:00Z", "2024-01-05T20:00:00Z", "2024-01-07T20:00:00Z", "2024-01-08T00:00:00Z").map(::at), bars(m).map { it.openTimeEpochMs })
        val notes = m.qualityReport.issues.joinToString()
        assertTrue(notes, "2 bar(s) at the start or end were left out" in notes && "Files for 1 hour(s) outside the weekend are missing" in notes)
    }

    @Test fun whatCannotBeReadForCertainIsRefusedAndNothingIsStored() {
        val t = ticks(Triple(0, 2_000_100, 2_000_000))
        val c = candles(listOf(0, 2, 2, 1, 3, 1f))
        fun x(name: String) = "XAUUSD/2024/$name"
        assertEquals("BI5_WITHOUT_DATE", refused(t))
        assertEquals("BI5_WITHOUT_DATE", refused(zip("00h_ticks.bi5" to t)))
        assertEquals("month 12 does not exist when January is 00", "BI5_WITHOUT_DATE", refused(zip(x("12/01/00h_ticks.bi5") to t)))
        assertEquals("30 February", "BI5_WITHOUT_DATE", refused(zip(x("01/30/00h_ticks.bi5") to t)))
        assertEquals("BI5_SYMBOL", refused(zip("XAGUSD/2024/00/02/00h_ticks.bi5" to t)))
        assertEquals("BI5_MIXED", refused(zip(x("00/02/00h_ticks.bi5") to t, "XAGUSD/2024/00/02/00h_ticks.bi5" to t)))
        assertEquals("BI5_MIXED", refused(zip(x("00/02/00h_ticks.bi5") to t, x("00/02/BID_candles_min_1.bi5") to c)))
        assertEquals("BI5_MIXED", refused(zip("a/" + x("00/02/00h_ticks.bi5") to t, "b/" + x("00/02/00h_ticks.bi5") to t)))
        assertEquals("BI5_TIMEFRAME", refused(zip(x("00/BID_candles_hour_1.bi5") to c), request(timeframe = Timeframe.M5)))
        assertEquals("TIMEFRAME_REQUIRED", refused(zip(x("00/02/00h_ticks.bi5") to t), request(timeframe = null)))
        assertEquals("BI5_PRICE_SCALE", refused(zip("EURXXX/2024/00/02/00h_ticks.bi5" to t), request("EURXXX")))
        assertEquals("a file that was cut off", "BI5_DAMAGED", refused(zip(x("00/02/00h_ticks.bi5") to t.copyOf(t.size - 6))))
        assertEquals("an error page", "BI5_DAMAGED", refused(zip(x("00/02/00h_ticks.bi5") to "<html>not found</html>".toByteArray())))
        assertEquals("half a record", "BI5_DAMAGED", refused(zip(x("00/02/00h_ticks.bi5") to lzma(ByteArray(30)))))
        assertEquals("times that run back", "BI5_DAMAGED", refused(zip(x("00/02/00h_ticks.bi5") to ticks(Triple(5, 3, 2), Triple(4, 3, 2)))))
        assertEquals("BI5_EMPTY", refused(zip(x("00/06/00h_ticks.bi5") to ByteArray(0))))
        assertEquals("ZIP_WITHOUT_DATA", refused(zip("readme.md" to t)))
        assertEquals("PATH_TRAVERSAL", refused(zip("../a.csv" to t)))
        assertTrue(catalog.list().isEmpty())
        assertFalse(work.exists())
    }

    @Test fun aZipWithCsvFilesIsJoinedWhenTheirColumnsAgree() {
        val head = "timestamp,open,high,low,close,volume"
        fun file(hour: Int) = "$head\n${at("2024-01-03T00:00:00Z") + hour * 3_600_000L},1,2,1,2,5"
        val m = imported(zip("m/b.csv" to file(1).toByteArray(), "m/a.csv" to ("\uFEFF" + file(0)).toByteArray(), "__MACOSX/m/._a.csv" to ByteArray(9)), request("EURUSD", Timeframe.H1))
        assertEquals(listOf(0L, 3_600_000L), bars(m).map { it.openTimeEpochMs - at("2024-01-03T00:00:00Z") })
        assertEquals("ZIP_MIXED_COLUMNS", refused(zip("a.csv" to file(0).toByteArray(), "b.csv" to "time,open\n1,2".toByteArray()), request("EURUSD", Timeframe.H1)))
        assertEquals("one CSV without a ZIP", m.datasetId, imported((file(0) + "\n" + file(1).substringAfter('\n')).toByteArray(), request("EURUSD", Timeframe.H1)).datasetId)
    }

    @Test fun theCsvExportOfDukascopyIsReadWhenItStatesItsTimeZone() {
        fun csv(column: String, zone: String) = ("$column,Open,High,Low,Close,Volume\n" +
            "31.01.2024 13:00:00.000$zone,2063.1,2064,2062,2063,0.5\n31.01.2024 14:00:00.000$zone,2063,2063,2063,2063,0").toByteArray()
        val h1 = request(timeframe = Timeframe.H1)
        val utc = imported(csv("Gmt time", ""), h1)
        assertEquals(at("2024-01-31T13:00:00Z"), bars(utc).first().openTimeEpochMs)
        assertTrue(utc.qualityReport.issues.any { it.startsWith("1 bar(s) have no volume and one price") })
        assertEquals(at("2024-01-31T11:00:00Z"), bars(imported(csv("Local time", " GMT+0200"), h1)).first().openTimeEpochMs)
        val r = run(csv("Local time", ""), h1) as ImportResult.Rejected
        assertEquals("NO_VALID_ROWS TIMESTAMP_NO_OFFSET", "${r.code} ${r.rowErrors.first().code}")
        assertEquals("NO_VALID_ROWS", refused("Gmt time,Open,High,Low,Close\n31.02.2024 13:00:00.000,1,1,1,1".toByteArray(), h1))
    }
}
