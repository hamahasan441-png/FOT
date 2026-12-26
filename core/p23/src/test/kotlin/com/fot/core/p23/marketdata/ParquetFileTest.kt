package com.fot.core.p23.marketdata

import com.fot.core.model.AssetClass
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetFileImporter
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.ParquetFile
import com.fot.core.model.Timeframe
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringWriter
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The files in test/resources/parquet were written by pyarrow 27 (tools/omega/make_parquet_fixtures.py), and so was
 * each NAME.expected.csv: what pyarrow itself reads from NAME.parquet. Their prices are made up; they test the reader.
 */
class ParquetFileTest {
    @get:Rule val temp = TemporaryFolder()

    private fun bytes(name: String): ByteArray = checkNotNull(javaClass.getResourceAsStream("/parquet/$name")) { "missing fixture $name" }.use { it.readBytes() }
    private fun file(name: String, content: ByteArray = bytes(name)): File = File(temp.root, name).also { it.writeBytes(content) }
    private fun csv(file: File): Pair<String, ParquetFile.Converted> = StringWriter().let { out -> ParquetFile.toCsv(file, out).let { out.toString() to it } }
    private fun lines(text: String) = text.trimEnd('\n').split('\n')

    /** Cells are compared as numbers where they are numbers; a float32 column only to the precision it has. */
    private fun assertSameTable(name: String, expected: String, actual: String, float32: Set<String> = emptySet()) {
        val want = lines(expected)
        val got = lines(actual)
        assertEquals("$name: header", want.first(), got.first())
        assertEquals("$name: rows", want.size, got.size)
        val header = want.first().split(',')
        for (r in 1 until want.size) {
            val a = want[r].split(',')
            val b = got[r].split(',')
            assertEquals("$name row $r: cells", a.size, b.size)
            for (i in a.indices) {
                val at = "$name row $r ${header[i]}"
                when {
                    a[i].isEmpty() -> assertEquals("$at: missing", "", b[i])
                    a[i].toLongOrNull() != null -> assertEquals(at, a[i].toLong(), b[i].toLong())
                    a[i].toDoubleOrNull() != null -> {
                        val tolerance = if (header[i] in float32) Math.ulp(a[i].toFloat()).toDouble() else 0.0
                        assertEquals(at, a[i].toDouble(), b[i].toDouble(), tolerance)
                    }
                    else -> assertEquals(at, a[i], b[i])
                }
            }
        }
    }

    @Test fun snappyWithDictionariesInThreeRowGroupsReadsAsPyarrowReadsIt() {
        val (text, info) = csv(file("ohlcv_snappy.parquet"))
        assertSameTable("ohlcv_snappy", bytes("ohlcv_snappy.expected.csv").decodeToString(), text)
        assertEquals(300L, info.rows)
        assertEquals(3, info.rowGroups)
        assertEquals(setOf("Snappy"), info.codecs)
        assertEquals(listOf("timestamp", "open", "high", "low", "close", "volume"), info.columns)
        assertFalse("whole milliseconds lose nothing", info.subMillisecondCut)
    }

    @Test fun gzipPagesOfVersionTwoKeepMissingValuesEmpty() {
        val (text, info) = csv(file("ohlcv_gzip_v2.parquet"))
        assertSameTable("ohlcv_gzip_v2", bytes("ohlcv_gzip_v2.expected.csv").decodeToString(), text)
        assertEquals(setOf("Gzip"), info.codecs)
        val volumes = lines(text).drop(1).map { it.substringAfterLast(',') }
        assertEquals("every seventh volume is missing", (0 until 200).count { it % 7 == 3 }, volumes.count { it.isEmpty() })
    }

    @Test fun oldInt96TimesWithoutCompressionBecomeEpochMilliseconds() {
        val (text, info) = csv(file("ohlcv_int96.parquet"))
        assertSameTable("ohlcv_int96", bytes("ohlcv_int96.expected.csv").decodeToString(), text)
        assertEquals(setOf("none"), info.codecs)
        assertEquals("2024-03-01T00:00:00Z", java.time.Instant.ofEpochMilli(lines(text)[1].substringBefore(',').toLong()).toString())
    }

    @Test fun ticksWithTextMicrosecondsAndFloat32ReadAsPyarrowReadsThem() {
        val (text, info) = csv(file("ticks_snappy.parquet"))
        assertSameTable("ticks_snappy", bytes("ticks_snappy.expected.csv").decodeToString(), text, float32 = setOf("bid_depth"))
        assertEquals(250L, info.rows)
        assertEquals("a float32 is written as the number it was meant to be", "3.98", lines(text)[1].substringAfterLast(','))
    }

    @Test fun aRowLimitStopsInsideARowGroup() {
        val out = StringWriter()
        val info = ParquetFile.toCsv(file("ohlcv_snappy.parquet"), out, maxRows = 200)
        assertEquals(200L, info.rows)
        val first = lines(bytes("ohlcv_snappy.expected.csv").decodeToString()).take(201).joinToString("\n")
        assertSameTable("limit", first, out.toString())
    }

    @Test fun zstandardIsRefusedByName() {
        try {
            csv(file("ohlcv_zstd.parquet"))
            fail("Zstandard is not read")
        } catch (e: ParquetFile.Refused) {
            assertTrue(e.message, "Zstandard" in e.message.orEmpty())
        }
    }

    @Test fun aFileCutOffAnywhereIsRefusedAndNeverCrashes() {
        val whole = bytes("ohlcv_snappy.parquet")
        for (length in listOf(0, 3, 4, 11, 12, 100, whole.size / 2, whole.size - 9, whole.size - 8, whole.size - 1)) {
            try {
                csv(file("cut.parquet", whole.copyOf(length)))
                fail("a file cut to $length bytes is refused")
            } catch (_: ParquetFile.Refused) {
            }
        }
    }

    /** A damaged byte may leave a readable file, but it never ends with anything but a refusal. */
    @Test fun damagedBytesEndWithARefusalOrARead() {
        for (name in listOf("ohlcv_snappy.parquet", "ohlcv_gzip_v2.parquet", "ticks_snappy.parquet")) {
            val whole = bytes(name)
            val random = Random(7)
            var refused = 0
            repeat(300) {
                val damaged = whole.copyOf()
                repeat(1 + random.nextInt(3)) { val at = random.nextInt(damaged.size); damaged[at] = (damaged[at].toInt() xor (1 + random.nextInt(255))).toByte() }
                try {
                    csv(file("damaged.parquet", damaged))
                } catch (_: ParquetFile.Refused) {
                    refused++
                }
            }
            assertTrue("$name: some damage is noticed ($refused)", refused > 0)
        }
    }

    @Test fun snappyCopiesThatOverlapRepeatTheirSource() {
        // 12 bytes: a literal "abc", then a copy of 9 bytes from 3 back, which overlaps itself.
        val block = byteArrayOf(12, 0x08, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 0x15, 3)
        assertArrayEquals("abcabcabcabc".toByteArray(), ParquetFile.snappy(block, 12))
        for (broken in listOf(byteArrayOf(12, 0x08, 'a'.code.toByte()), byteArrayOf(12, 0x15, 3), byteArrayOf(4, 0x08, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte()))) {
            try {
                ParquetFile.snappy(broken, 12)
                fail("a broken block is refused")
            } catch (_: ParquetFile.Refused) {
            }
        }
    }

    // The importer: the rows go through the CSV checks; the checksum is that of what the owner chose.

    private val catalog by lazy { FileDatasetCatalog(temp.newFolder("catalog")) }
    private val work by lazy { File(temp.root, "work") }
    private val importer by lazy { DatasetFileImporter(catalog, work) }
    private fun request(timeframe: Timeframe? = Timeframe.M5) = CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "test", source = "pyarrow fixture",
        licence = DatasetLicence.USER_ASSERTED_LICENSED, timeframe = timeframe, isSynthetic = true)
    private fun run(bytes: ByteArray, request: CsvImportRequest = request()) = importer.import(bytes.inputStream(), request, bytes.size.toLong())
    private fun imported(bytes: ByteArray, request: CsvImportRequest = request()): DatasetManifest = when (val r = run(bytes, request)) {
        is ImportResult.Success -> r.manifest
        is ImportResult.Rejected -> error("${r.code}: ${r.message}")
    }
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (name, bytes) -> z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() } }
    }.toByteArray()

    @Test fun aParquetFileImportsAsBarsWithItsOwnChecksum() {
        val parquet = bytes("ohlcv_snappy.parquet")
        val m = imported(parquet)
        assertEquals(300L, m.recordCount)
        assertEquals(sha(parquet), m.qualityReport.provenance?.checksumSha256)
        assertTrue(m.qualityReport.issues.toString(), m.qualityReport.issues.any { "Converted from Parquet: 300 rows in 3 row groups, compression Snappy." in it })
        val first = checkNotNull(catalog.candles(m.datasetId)).first()
        val row = lines(bytes("ohlcv_snappy.expected.csv").decodeToString())[1].split(',')
        assertEquals(row[0].toLong(), first.openTimeEpochMs)
        assertEquals(row[4].toDouble(), first.close, 0.0)
        assertFalse("nothing stays behind", work.exists())
    }

    @Test fun parquetInsideAZipImportsAndTheZipIsTheSource() {
        val bytes = zip("gold/ohlcv.parquet" to bytes("ohlcv_gzip_v2.parquet"))
        val m = imported(bytes)
        assertEquals(200L, m.recordCount)
        assertEquals(sha(bytes), m.qualityReport.provenance?.checksumSha256)
        assertFalse(work.exists())
    }

    @Test fun ticksOfBidAndAskImportAndTheTextColumnIsNamedAsIgnored() {
        val m = imported(bytes("ticks_snappy.parquet"), request(timeframe = null))
        assertEquals(250L, m.recordCount)
        assertTrue(m.qualityReport.issues.toString(), m.qualityReport.issues.any { "Ignored column(s): symbol, bid_depth." in it })
    }

    @Test fun whatCannotBeReadIsRefusedWithItsReason() {
        val zstd = run(bytes("ohlcv_zstd.parquet")) as ImportResult.Rejected
        assertEquals("PARQUET_NOT_READABLE", zstd.code)
        assertTrue(zstd.message, "Zstandard" in zstd.message)
        val cut = bytes("ohlcv_snappy.parquet").let { it.copyOf(it.size / 2) }
        assertEquals("PARQUET_NOT_READABLE", (run(cut) as ImportResult.Rejected).code)
        assertEquals("ZIP_MANY_PARQUET", (run(zip("a.parquet" to bytes("ohlcv_snappy.parquet"), "b.parquet" to bytes("ohlcv_int96.parquet"))) as ImportResult.Rejected).code)
        assertFalse(work.exists())
    }
}
