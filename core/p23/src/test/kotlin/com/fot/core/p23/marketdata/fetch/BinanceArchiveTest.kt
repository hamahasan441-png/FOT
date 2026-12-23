package com.fot.core.p23.marketdata.fetch

import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.DatasetAdapters
import com.fot.core.p23.marketdata.catalog.DatasetFuturesDetail
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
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
import java.time.LocalDate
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

    private fun publish(month: YearMonth, text: String, path: String = "spot") = put(url(month, path), text)

    private fun put(url: String, text: String) {
        val name = url.substringAfterLast('/').removeSuffix(".zip")
        val bytes = zip("$name.csv", text)
        files[url] = bytes
        files["$url.CHECKSUM"] = "${Hashing.sha256(bytes)}  $name.zip\n".toByteArray()
    }

    private fun fundingUrl(month: YearMonth) = "https://data.binance.vision/data/futures/um/monthly/fundingRate/BTCUSDT/BTCUSDT-fundingRate-$month.zip"
    private fun positionsUrl(day: LocalDate) = "https://data.binance.vision/data/futures/um/daily/metrics/BTCUSDT/BTCUSDT-metrics-$day.zip"

    /** Every eight hours, from the first moment of the month on, each payment a little higher than the one before. */
    private fun publishFunding(month: YearMonth) = put(fundingUrl(month), "calc_time,funding_interval_hours,last_funding_rate\n" +
        (0 until month.lengthOfMonth() * 3).joinToString("\n") { "${start(month) + it * 8 * 3_600_000L + 12},8,${rate(month, it)}" })
    private fun rate(month: YearMonth, i: Int) = (month.monthValue * 1_000 + i) / 1e8

    private fun publishPositions(day: LocalDate) = put(positionsUrl(day),
        "create_time,symbol,sum_open_interest,sum_open_interest_value,count_toptrader_long_short_ratio,sum_toptrader_long_short_ratio,count_long_short_ratio,sum_taker_long_short_vol_ratio\n" +
            (0 until 288).joinToString("\n") { "$day %02d:%02d:00,BTCUSDT,${day.dayOfMonth * 1_000 + it},1,1,2.5,1.5,1".format(it / 12, it % 12 * 5) })

    private fun publishPerpetual(month: YearMonth) { publish(month, rows(month, 1), "futures/um"); publishFunding(month) }

    private fun request(from: String = "2024-12", to: String = "2025-01", market: BinanceMarket = BinanceMarket.SPOT, terms: Boolean = true, symbol: String = "BTCUSDT", positions: Boolean = false) =
        BinanceArchiveRequest(symbol, Timeframe.H1, from, to, market, terms, positions)
    private fun imported(r: BinanceArchiveRequest) = archive().run(r) as BinanceArchiveOutcome.Imported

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
        publishFunding(dec)
        val spot = (archive().run(request(to = "2024-12")) as BinanceArchiveOutcome.Imported).result as ImportResult.Success
        val perp = (archive().run(request(to = "2024-12", market = BinanceMarket.USDM_PERPETUAL)) as BinanceArchiveOutcome.Imported).result as ImportResult.Success
        fun prices(r: ImportResult.Success) = catalog.candles(r.manifest.datasetId)!!.map { it.copy(futures = null) }
        assertEquals("the prices of the test are the same", prices(spot), prices(perp))
        assertTrue("the funding is a part of the data", spot.manifest.fingerprint != perp.manifest.fingerprint)
        assertFalse(perp.deduplicated)
        assertTrue(spot.manifest.datasetId != perp.manifest.datasetId)
        assertEquals(InstrumentType.PERPETUAL, perp.manifest.instrumentType)
        assertNull(spot.manifest.futuresDetail)
    }

    @Test
    fun aPerpetualBringsTheFundingOfEveryBar() {
        publishPerpetual(dec)
        publishPerpetual(jan)
        val m = (imported(request(market = BinanceMarket.USDM_PERPETUAL)).result as ImportResult.Success).manifest
        val bars = catalog.candles(m.datasetId)!!
        assertEquals(2 * 31 * 24, bars.size)
        for ((i, bar) in bars.withIndex()) {
            val f = bar.futures!!
            val close = bar.openTimeEpochMs + 3_600_000L
            // The payment of midnight on the first of February is in a file that does not exist yet.
            val last = i == bars.lastIndex
            assertEquals("nothing is paid inside an hour", if (last) null else 0.0, f.fundingInside)
            val month = if (close < start(jan)) dec else jan
            val number = ((close - start(month)) / (8 * 3_600_000L)).toInt()
            assertEquals("bar $i", if (last) null else if (i % 8 == 7) rate(month, number) else 0.0, f.fundingAtClose)
            assertEquals("bar $i", if (last) rate(jan, 92) else rate(month, number), f.fundingRate!!, 1e-15)
            assertNull(f.openInterest)
        }
        assertEquals(DatasetFuturesDetail(m.recordCount - 1, m.recordCount, 0, 0, 0, 0), m.futuresDetail)
        assertTrue("no positions were asked for", requested.none { "metrics" in it })
        assertTrue(m.sourceRevision!!.startsWith("archives:2024-12..2025-01:"))
        // The series says what it lacks, and an old dataset without funding says it for every bar.
        fun warning(manifest: DatasetManifest) = DatasetAdapters.toMarketSeries(manifest, catalog.records(m.datasetId)!!)!!.dataWarnings.single { "funding" in it }
        assertEquals("1 of 1488 bars of this perpetual do not say which funding was paid: results leave it out there.", warning(m))
        assertTrue(warning(m.copy(futuresDetail = null)).startsWith("1488 of 1488"))
    }

    @Test
    fun aPerpetualIsNotImportedWithoutItsFunding() {
        publish(dec, rows(dec, 1), "futures/um")
        val missing = archive().run(request(to = "2024-12", market = BinanceMarket.USDM_PERPETUAL)) as BinanceArchiveOutcome.Failed
        assertEquals("MONTH_NOT_AVAILABLE", missing.code)
        assertTrue(missing.message, "funding" in missing.message)
        put(fundingUrl(dec), "calc_time,funding_interval_hours,last_funding_rate\n1,8,none")
        val other = archive().run(request(to = "2024-12", market = BinanceMarket.USDM_PERPETUAL)) as BinanceArchiveOutcome.Failed
        assertEquals(BinanceArchive.ARCHIVE_FORMAT, other.code)
        assertTrue(other.message, other.message.startsWith("BTCUSDT-fundingRate-2024-12:"))
        assertTrue(catalog.list().isEmpty())
    }

    @Test
    fun positionsComeInOneFileForEveryDayAndAMissingDayStaysMissing() {
        publishPerpetual(dec)
        for (d in 1..31) if (d != 5) publishPositions(dec.atDay(d))
        val steps = ArrayList<BinanceArchiveProgress>()
        val ask = request(to = "2024-12", market = BinanceMarket.USDM_PERPETUAL, positions = true)
        // The phone loses the network on the ninth day.
        intercept = { r -> if (positionsUrl(dec.atDay(9)) in r.url) FetchResponse(503, null, null, null, ByteArrayInputStream(ByteArray(0))) else null }
        val stopped = archive().run(ask) as BinanceArchiveOutcome.Failed
        assertTrue(stopped.resumable && stopped.message.startsWith("2024-12-09"))
        intercept = { null }
        requested.clear()
        val outcome = archive().run(archive().unfinished()!!, progress = steps::add) as BinanceArchiveOutcome.Imported
        assertFalse("finished days stay", positionsUrl(dec.atDay(8)) in requested || url(dec, "futures/um") in requested)
        assertTrue(steps.any { it.step == "Downloading the positions of 2024-12-09" })
        assertEquals(listOf("The archive has no positions for 1 of 31 day(s), the first is 2024-12-05. Their bars have none."), outcome.notes)
        val m = (outcome.result as ImportResult.Success).manifest
        val bars = catalog.candles(m.datasetId)!!
        // The bar that closes at one o'clock reads the row of 00:55. The last bar of a day needs only rows of that day.
        assertEquals(1_000.0 + 11, bars[0].futures!!.openInterest!!, 0.0)
        assertEquals(1_000.0 + 287, bars[23].futures!!.openInterest!!, 0.0)
        assertEquals(2_000.0 + 11, bars[24].futures!!.openInterest!!, 0.0)
        assertEquals(listOf(1.5, 2.5), bars[24].futures!!.run { listOf(longShort, topLongShort) })
        assertEquals("the whole day has none", 24, bars.count { it.futures!!.openInterest == null })
        assertEquals(DatasetFuturesDetail(m.recordCount - 1, m.recordCount, m.recordCount - 24, m.recordCount - 24, m.recordCount - 24, 0), m.futuresDetail)
        assertEquals(setOf(FactorField.FUNDING, FactorField.OPEN_INTEREST, FactorField.LONG_SHORT, FactorField.TOP_LONG_SHORT), FactorPanel.fields(bars, tradedVolume = true).filter { it.ofFutures }.toSet())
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
        assertEquals("NO_POSITIONS", code(request(positions = true)))
        assertTrue(requested.isEmpty())
        assertFalse(work.exists())
    }
}
