package com.fot.core.p23.marketdata.fetch

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The archive layout of the publisher, served by an in-memory transport. No test opens a socket. */
class BinanceArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = YearMonth.of(2026, 12).atDay(22).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private val files = HashMap<String, ByteArray>()
    private val requested = ArrayList<String>()
    private var intercept: (FetchRequest) -> FetchResponse? = { null }
    private var slept = 0L
    private var clock = now

    private val transport = DownloadTransport { r ->
        requested += r.url
        intercept(r) ?: files[r.url]?.let { FetchResponse(200, null, "\"${Hashing.sha256(it).take(8)}\"", null, ByteArrayInputStream(it), it.size.toLong()) }
            ?: FetchResponse(404, null, null, null, ByteArrayInputStream(ByteArray(0)))
    }
    private val work by lazy { File(tmp.root, "work") }
    private val catalog by lazy { FileDatasetCatalog(File(tmp.root, "datasets")) { now } }
    private fun archive() = BinanceArchive(work, catalog, transport, nowMs = { clock }, sleep = { slept += it; clock += it })

    private fun start(month: YearMonth) = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun rows(month: YearMonth, unit: Long, hours: Int = month.lengthOfMonth() * 24): String = buildString {
        for (i in 0 until hours) {
            val open = start(month) + i * 3_600_000L
            val p = 100.0 + i % 50
            append("${open * unit},$p,${p + 2},${p - 1},${p + 1},${10 + i},${(open + 3_600_000L) * unit - 1},${(10 + i) * (p + 0.5)},13,5.0,500.0,0\n")
        }
    }

    private fun zip(name: String, text: String): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { it.putNextEntry(ZipEntry(name)); it.write(text.toByteArray()); it.closeEntry() }
    }.toByteArray()

    private fun url(month: YearMonth, path: String = "spot", symbol: String = "BTCUSDT") =
        "https://data.binance.vision/data/$path/monthly/klines/$symbol/1h/$symbol-1h-$month.zip"

    private fun publish(month: YearMonth, text: String, path: String = "spot") {
        val name = "BTCUSDT-1h-$month"
        val bytes = zip("$name.csv", text)
        files[url(month, path)] = bytes
        files[url(month, path) + ".CHECKSUM"] = "${Hashing.sha256(bytes)}  $name.zip\n".toByteArray()
    }

    private fun request(from: String = "2024-12", to: String = "2025-01", market: BinanceMarket = BinanceMarket.SPOT, terms: Boolean = true, symbol: String = "BTCUSDT") =
        BinanceArchiveRequest(symbol, Timeframe.H1, from, to, market, terms)

    private val dec = YearMonth.of(2024, 12)
    private val jan = YearMonth.of(2025, 1)

    @Test
    fun twoMonthsBecomeOneRealDatasetAcrossTheChangeToMicroseconds() {
        publish(dec, rows(dec, 1))
        publish(jan, rows(jan, 1_000)) // spot files count microseconds from January 2025
        val steps = ArrayList<BinanceArchiveProgress>()
        val outcome = archive().run(request(), progress = steps::add) as BinanceArchiveOutcome.Imported
        val m = (outcome.result as ImportResult.Success).manifest
        assertEquals(2L * 31 * 24, m.recordCount)
        assertEquals(0L, m.rejectedRowCount)
        assertEquals(0, m.qualityReport.gapCount) // the two months join without a gap
        assertEquals(start(dec), m.timeRangeUtc.firstEventMs)
        assertEquals("BTCUSDT", m.instrument)
        assertEquals("BINANCE", m.venue)
        assertEquals(AssetClass.CRYPTO, m.assetClass)
        assertEquals(InstrumentType.SPOT, m.instrumentType)
        assertEquals(DatasetVolumeSemantics.EXCHANGE, m.volumeSemantics)
        assertEquals(DatasetLicence.PUBLIC_TERMS, m.licence)
        assertTrue(m.licenceText.contains("CC BY-NC-SA 4.0"))
        assertFalse(m.isSynthetic)
        assertTrue(m.sourceRevision!!.startsWith("archives:2024-12..2025-01:"))
        val first = catalog.records(m.datasetId)!![0]
        assertEquals(100.0, first.open!!, 0.0)
        assertEquals(10.0, first.volume!!, 0.0)
        assertEquals(1005.0, first.turnover!!, 0.0)
        assertEquals(5.0, first.takerBuyVolume!!, 0.0)
        assertEquals(m.recordCount, m.tradeDetail!!.rowsWithTurnover)
        assertEquals(0L, m.tradeDetail!!.valuesDropped)
        assertTrue(outcome.notes.isEmpty())
        assertEquals(2, steps.last().monthsDone)
        assertFalse("work files are deleted after the import", work.exists())
        assertNull(archive().unfinished())
    }

    @Test
    fun futuresAreAnotherInstrumentAndTheirHeaderRowIsSkipped() {
        publish(dec, rows(dec, 1))
        publish(dec, "open_time,open,high,low,close,volume,close_time,quote_volume,count,taker_buy_volume,taker_buy_quote_volume,ignore\n" + rows(dec, 1), path = "futures/um")
        val spot = (archive().run(request(to = "2024-12")) as BinanceArchiveOutcome.Imported).result as ImportResult.Success
        val perp = (archive().run(request(to = "2024-12", market = BinanceMarket.USDM_PERPETUAL)) as BinanceArchiveOutcome.Imported).result as ImportResult.Success
        assertEquals(spot.manifest.fingerprint, perp.manifest.fingerprint)
        assertFalse(perp.deduplicated)
        assertTrue(spot.manifest.datasetId != perp.manifest.datasetId)
        assertEquals(InstrumentType.PERPETUAL, perp.manifest.instrumentType)
    }

    @Test
    fun aCancelledRunContinuesWithoutDownloadingFinishedMonthsAgain() {
        publish(dec, rows(dec, 1))
        publish(jan, rows(jan, 1_000))
        var cancel = false
        intercept = { r -> if (r.url == url(jan) + ".CHECKSUM") cancel = true; null }
        val stopped = archive().run(request(), cancelled = { cancel }) as BinanceArchiveOutcome.Failed
        assertEquals(ResumableDownloader.CANCELLED, stopped.code)
        assertTrue(stopped.resumable)
        assertTrue(catalog.list().isEmpty())
        // A mistyped new request does not cost the owner the finished months.
        archive().run(request(from = "2024-1"))
        // A new process sees the unfinished request on disk.
        assertEquals(request(), archive().unfinished())
        intercept = { null }
        requested.clear()
        val outcome = archive().run(archive().unfinished()!!) as BinanceArchiveOutcome.Imported
        assertTrue(outcome.result is ImportResult.Success)
        assertFalse("December was verified before", url(dec) in requested)
        assertTrue(url(jan) in requested)
    }

    @Test
    fun aDamagedOrReplacedArchiveIsNeverImported() {
        publish(dec, rows(dec, 1))
        val good = files.getValue(url(dec))
        files[url(dec)] = zip("BTCUSDT-1h-2024-12.csv", rows(dec, 1, hours = 10))
        val outcome = archive().run(request(to = "2024-12")) as BinanceArchiveOutcome.Failed
        assertEquals(ResumableDownloader.CHECKSUM_MISMATCH, outcome.code)
        assertTrue(catalog.list().isEmpty())
        files[url(dec)] = good
        assertTrue((archive().run(request(to = "2024-12")) as BinanceArchiveOutcome.Imported).result is ImportResult.Success)
    }

    @Test
    fun aMissingMonthFailsInsteadOfLeavingAHole() {
        publish(dec, rows(dec, 1))
        val outcome = archive().run(request()) as BinanceArchiveOutcome.Failed
        assertEquals("MONTH_NOT_AVAILABLE", outcome.code)
        assertTrue(outcome.message.contains("2025-01"))
        assertTrue(catalog.list().isEmpty())
    }

    @Test
    fun passingFailuresAreRetriedAndTheServersWaitIsKept() {
        publish(dec, rows(dec, 1))
        var failures = 0
        intercept = { r ->
            when {
                r.url != url(dec) || failures >= 2 -> null
                failures++ == 0 -> FetchResponse(503, null, null, null, ByteArrayInputStream(ByteArray(0)), retryAfter = "9")
                else -> throw IOException("reset")
            }
        }
        assertTrue((archive().run(request(to = "2024-12")) as BinanceArchiveOutcome.Imported).result is ImportResult.Success)
        assertTrue("waited $slept ms", slept >= 9_000L + 2_000L)
        // A lasting failure gives up after four attempts and keeps the job.
        intercept = { FetchResponse(503, null, null, null, ByteArrayInputStream(ByteArray(0))) }
        requested.clear()
        val outcome = archive().run(request(to = "2024-12")) as BinanceArchiveOutcome.Failed
        assertEquals("HTTP_503", outcome.code)
        assertEquals(4, requested.size)
        assertEquals(request(to = "2024-12"), archive().unfinished())
        archive().discard()
        assertNull(archive().unfinished())
    }

    @Test
    fun aFileWithAnotherLayoutOrIntervalIsRefused() {
        fun code(text: String): String {
            publish(dec, text)
            return (archive().run(request(to = "2024-12")) as BinanceArchiveOutcome.Failed).code
        }
        assertEquals(BinanceArchive.ARCHIVE_FORMAT, code("a,b,c\n"))
        assertEquals(BinanceArchive.ARCHIVE_FORMAT, code(""))
        assertEquals(BinanceArchive.ARCHIVE_FORMAT, code(rows(jan, 1))) // another month
        assertEquals(BinanceArchive.ARCHIVE_FORMAT, code("${start(dec)},1,2,0.5,1,5,${start(dec) + 59_999},1,1,1,1,0\n")) // a one-minute candle
        assertFalse(work.exists())
        // One interrupted candle is kept and reported.
        val lines = rows(dec, 1).trimEnd().split("\n").toMutableList()
        lines[5] = lines[5].split(',').toMutableList().also { it[6] = (it[6].toLong() - 100_000).toString() }.joinToString(",")
        publish(dec, lines.joinToString("\n"))
        val outcome = archive().run(request(to = "2024-12")) as BinanceArchiveOutcome.Imported
        assertTrue(outcome.notes.single().startsWith("1 candle(s)"))
    }

    @Test
    fun badRequestsNeverReachTheNetwork() {
        fun code(r: BinanceArchiveRequest) = (archive().run(r) as BinanceArchiveOutcome.Failed).code
        assertEquals("TERMS_NOT_ACCEPTED", code(request(terms = false)))
        assertEquals("INVALID_SYMBOL", code(request(symbol = "../../x")))
        assertEquals("INVALID_SYMBOL", code(request(symbol = "BTC/USDT")))
        assertEquals("INVALID_MONTH", code(request(from = "2024-13")))
        assertEquals("INVALID_MONTH", code(request(from = "")))
        assertEquals("INVALID_RANGE", code(request(from = "2025-02")))
        assertEquals("INVALID_RANGE", code(request(from = "2010-01")))
        assertEquals("MONTH_NOT_COMPLETE", code(request(to = "2026-12")))
        assertTrue(requested.isEmpty())
        assertFalse(work.exists())
    }
}
