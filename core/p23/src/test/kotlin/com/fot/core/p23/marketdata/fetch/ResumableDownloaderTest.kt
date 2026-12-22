package com.fot.core.p23.marketdata.fetch

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

/** Phase 04 regression tests: resumable HTTPS download, checksum verification, bounded size and cancellation. */
class ResumableDownloaderTest {
    private val url = "https://data.example.invalid/gold-m5.csv"
    private val payload = ByteArray(200_000) { i -> (i % 251).toByte() }
    private val sha = sha256(payload)

    private class FakeTransport : DownloadTransport {
        val requests = ArrayList<FetchRequest>()
        var handler: (FetchRequest) -> FetchResponse = { FetchResponse(500, null, null, null, ByteArrayInputStream(ByteArray(0))) }
        override fun execute(request: FetchRequest): FetchResponse {
            requests.add(request)
            return handler(request)
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun body(bytes: ByteArray) = ByteArrayInputStream(bytes)

    private fun tempDir(): File = Files.createTempDirectory("fot-download-test").toFile()

    @Test
    fun freshDownloadVerifiesChecksumAndLeavesNoTempFiles() {
        val dir = tempDir()
        try {
            val transport = FakeTransport()
            transport.handler = { FetchResponse(200, null, "\"v1\"", "Mon, 21 Dec 2026 00:00:00 GMT", body(payload)) }
            val destination = File(dir, "gold.csv")
            val outcome = ResumableDownloader(transport).download(DownloadSpec(url, destination, expectedSha256 = sha))
            assertTrue("expected success, got $outcome", outcome is DownloadOutcome.Success)
            val success = outcome as DownloadOutcome.Success
            assertEquals(destination, success.file)
            assertEquals(payload.size.toLong(), success.bytes)
            assertEquals(sha, success.sha256)
            assertEquals(0L, success.resumedFrom)
            assertTrue(payload.contentEquals(destination.readBytes()))
            assertFalse(File(dir, "gold.csv" + ResumableDownloader.PART_SUFFIX).exists())
            assertFalse(File(dir, "gold.csv" + ResumableDownloader.STATE_SUFFIX).exists())
            assertEquals(url, transport.requests.single().url)
            assertTrue(transport.requests.single().headers.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resumeSendsRangeAndIfRangeAndAppendsToThePartialFile() {
        val dir = tempDir()
        try {
            val destination = File(dir, "gold.csv")
            val part = File(dir, "gold.csv" + ResumableDownloader.PART_SUFFIX)
            val stateFile = File(dir, "gold.csv" + ResumableDownloader.STATE_SUFFIX)
            val first = 40_000
            part.writeBytes(payload.copyOfRange(0, first))
            stateFile.writeText("{\"url\":\"$url\",\"ifRange\":\"\\\"v1\\\"\"}")
            val transport = FakeTransport()
            transport.handler = { request ->
                assertEquals("bytes=$first-", request.headers["Range"])
                assertEquals("\"v1\"", request.headers["If-Range"])
                FetchResponse(206, "bytes $first-${payload.size - 1}/${payload.size}", "\"v1\"", null, body(payload.copyOfRange(first, payload.size)))
            }
            val outcome = ResumableDownloader(transport).download(DownloadSpec(url, destination, expectedSha256 = sha))
            assertTrue("expected success, got $outcome", outcome is DownloadOutcome.Success)
            val success = outcome as DownloadOutcome.Success
            assertEquals(first.toLong(), success.resumedFrom)
            assertEquals(payload.size.toLong(), success.bytes)
            assertEquals(sha, success.sha256)
            assertTrue(payload.contentEquals(destination.readBytes()))
            assertFalse(part.exists())
            assertFalse(stateFile.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aPartialFileThatCouldBelongToAnotherVersionIsNotContinued() {
        val dir = tempDir()
        try {
            val destination = File(dir, "gold.csv")
            // The server gave no ETag and no date, and the caller has no checksum: a changed file would go unnoticed.
            File(dir, "gold.csv" + ResumableDownloader.PART_SUFFIX).writeBytes(ByteArray(40_000) { 9 })
            File(dir, "gold.csv" + ResumableDownloader.STATE_SUFFIX).writeText("{\"url\":\"$url\"}")
            val transport = FakeTransport()
            transport.handler = { FetchResponse(200, null, null, null, body(payload)) }
            val outcome = ResumableDownloader(transport).download(DownloadSpec(url, destination))
            assertTrue("$outcome", outcome is DownloadOutcome.Success)
            assertTrue(transport.requests.single().headers.isEmpty())
            assertTrue(payload.contentEquals(destination.readBytes()))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aShortBodyIsNeverAcceptedAsACompleteFile() {
        val dir = tempDir()
        try {
            val destination = File(dir, "gold.csv")
            val transport = FakeTransport()
            // The connection closes early without an error, first on a full and then on a resumed response.
            transport.handler = { FetchResponse(200, null, "\"v1\"", null, body(payload.copyOf(50_000)), contentLength = payload.size.toLong()) }
            val first = ResumableDownloader(transport).download(DownloadSpec(url, destination)) as DownloadOutcome.Failure
            assertEquals(ResumableDownloader.INTERRUPTED, first.code)
            assertTrue(first.resumable)
            assertFalse(destination.exists())
            transport.handler = { FetchResponse(206, "bytes 50000-${payload.size - 1}/${payload.size}", "\"v1\"", null, body(payload.copyOfRange(50_000, 90_000))) }
            assertEquals(ResumableDownloader.INTERRUPTED, (ResumableDownloader(transport).download(DownloadSpec(url, destination)) as DownloadOutcome.Failure).code)
            assertFalse(destination.exists())
            transport.handler = { FetchResponse(206, "bytes 90000-${payload.size - 1}/${payload.size}", "\"v1\"", null, body(payload.copyOfRange(90_000, payload.size))) }
            val done = ResumableDownloader(transport).download(DownloadSpec(url, destination)) as DownloadOutcome.Success
            assertEquals(sha, done.sha256)
            assertEquals(90_000L, done.resumedFrom)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aChangedFileLeavesNoOldBytesAndTheServersWaitIsReported() {
        val dir = tempDir()
        try {
            val destination = File(dir, "gold.csv")
            val part = File(dir, "gold.csv" + ResumableDownloader.PART_SUFFIX)
            part.writeBytes(ByteArray(40_000) { 9 })
            File(dir, "gold.csv" + ResumableDownloader.STATE_SUFFIX).writeText("{\"url\":\"$url\",\"ifRange\":\"\\\"v1\\\"\"}")
            var partWhileReading = -1L
            val transport = FakeTransport()
            transport.handler = {
                FetchResponse(200, null, "\"v2\"", null, object : InputStream() {
                    override fun read(): Int = -1
                    override fun read(b: ByteArray, off: Int, len: Int): Int { partWhileReading = part.length(); throw IOException("lost") }
                })
            }
            assertEquals(ResumableDownloader.INTERRUPTED, (ResumableDownloader(transport).download(DownloadSpec(url, destination)) as DownloadOutcome.Failure).code)
            assertEquals(0L, partWhileReading)
            transport.handler = { FetchResponse(429, null, null, null, body(ByteArray(0)), retryAfter = "7") }
            val busy = ResumableDownloader(transport).download(DownloadSpec(url, destination)) as DownloadOutcome.Failure
            assertEquals(7_000L, busy.retryAfterMs)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun serverIgnoringRangeRestartsFromZero() {
        val dir = tempDir()
        try {
            val destination = File(dir, "gold.csv")
            val part = File(dir, "gold.csv" + ResumableDownloader.PART_SUFFIX)
            val stateFile = File(dir, "gold.csv" + ResumableDownloader.STATE_SUFFIX)
            part.writeBytes(payload.copyOfRange(0, 40_000))
            stateFile.writeText("{\"url\":\"$url\",\"ifRange\":\"\\\"v1\\\"\"}")
            val transport = FakeTransport()
            transport.handler = { FetchResponse(200, null, "\"v2\"", null, body(payload)) }
            val outcome = ResumableDownloader(transport).download(DownloadSpec(url, destination, expectedSha256 = sha))
            val success = outcome as DownloadOutcome.Success
            assertEquals(0L, success.resumedFrom)
            assertEquals(payload.size.toLong(), success.bytes)
            assertTrue(payload.contentEquals(destination.readBytes()))
            assertEquals("bytes=40000-", transport.requests.single().headers["Range"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rangeNotSatisfiableDiscardsPartialFileAndRetriesOnceWithoutRange() {
        val dir = tempDir()
        try {
            val destination = File(dir, "gold.csv")
            val part = File(dir, "gold.csv" + ResumableDownloader.PART_SUFFIX)
            val stateFile = File(dir, "gold.csv" + ResumableDownloader.STATE_SUFFIX)
            part.writeBytes(payload.copyOfRange(0, 40_000))
            stateFile.writeText("{\"url\":\"$url\",\"ifRange\":\"\\\"v1\\\"\"}")
            val transport = FakeTransport()
            transport.handler = { request ->
                if (request.headers.containsKey("Range")) FetchResponse(416, "bytes */1000", null, null, body(ByteArray(0)))
                else FetchResponse(200, null, "\"v1\"", null, body(payload))
            }
            val outcome = ResumableDownloader(transport).download(DownloadSpec(url, destination, expectedSha256 = sha))
            assertTrue("expected success, got $outcome", outcome is DownloadOutcome.Success)
            assertEquals(2, transport.requests.size)
            assertTrue(transport.requests[0].headers.containsKey("Range"))
            assertTrue(transport.requests[1].headers.isEmpty())
            assertEquals(0L, (outcome as DownloadOutcome.Success).resumedFrom)
            assertTrue(payload.contentEquals(destination.readBytes()))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun interruptedTransferKeepsPartialFileAndNextCallCompletesIt() {
        val dir = tempDir()
        try {
            val destination = File(dir, "gold.csv")
            val transport = FakeTransport()
            val failAfter = 100_000
            transport.handler = { FetchResponse(200, null, "\"v1\"", null, FailingStream(payload, failAfter)) }
            val downloader = ResumableDownloader(transport)
            val first = downloader.download(DownloadSpec(url, destination, expectedSha256 = sha))
            assertTrue("expected interruption, got $first", first is DownloadOutcome.Failure)
            val failure = first as DownloadOutcome.Failure
            assertEquals(ResumableDownloader.INTERRUPTED, failure.code)
            assertTrue(failure.resumable)
            assertFalse(destination.exists())
            val part = File(dir, "gold.csv" + ResumableDownloader.PART_SUFFIX)
            assertEquals(failAfter.toLong(), part.length())
            assertTrue(File(dir, "gold.csv" + ResumableDownloader.STATE_SUFFIX).isFile)

            transport.handler = { request ->
                assertEquals("bytes=$failAfter-", request.headers["Range"])
                assertEquals("\"v1\"", request.headers["If-Range"])
                FetchResponse(206, "bytes $failAfter-${payload.size - 1}/${payload.size}", "\"v1\"", null, body(payload.copyOfRange(failAfter, payload.size)))
            }
            val second = downloader.download(DownloadSpec(url, destination, expectedSha256 = sha))
            assertTrue("expected success, got $second", second is DownloadOutcome.Success)
            assertEquals(failAfter.toLong(), (second as DownloadOutcome.Success).resumedFrom)
            assertEquals(sha, second.sha256)
            assertTrue(payload.contentEquals(destination.readBytes()))
            assertFalse(part.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancellationStopsReadingAndKeepsPartialFileForResume() {
        val dir = tempDir()
        try {
            val destination = File(dir, "gold.csv")
            val transport = FakeTransport()
            transport.handler = { FetchResponse(200, null, "\"v1\"", null, body(payload)) }
            val downloader = ResumableDownloader(transport)
            var checks = 0
            val first = downloader.download(DownloadSpec(url, destination, expectedSha256 = sha), cancelled = { checks++; checks > 1 })
            assertTrue("expected cancellation, got $first", first is DownloadOutcome.Failure)
            val cancelled = first as DownloadOutcome.Failure
            assertEquals(ResumableDownloader.CANCELLED, cancelled.code)
            assertTrue(cancelled.resumable)
            assertFalse(destination.exists())
            val part = File(dir, "gold.csv" + ResumableDownloader.PART_SUFFIX)
            val kept = part.length()
            assertTrue("partial file should hold the first chunk, held $kept", kept > 0L && kept < payload.size)

            transport.handler = { request ->
                val from = kept.toInt()
                assertEquals("bytes=$kept-", request.headers["Range"])
                FetchResponse(206, "bytes $kept-${payload.size - 1}/${payload.size}", "\"v1\"", null, body(payload.copyOfRange(from, payload.size)))
            }
            val second = downloader.download(DownloadSpec(url, destination, expectedSha256 = sha))
            assertTrue("expected success, got $second", second is DownloadOutcome.Success)
            assertEquals(kept, (second as DownloadOutcome.Success).resumedFrom)
            assertTrue(payload.contentEquals(destination.readBytes()))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun checksumMismatchAndOversizeDiscardThePartialFile() {
        val dir = tempDir()
        try {
            val transport = FakeTransport()
            transport.handler = { FetchResponse(200, null, "\"v1\"", null, body(payload)) }
            val downloader = ResumableDownloader(transport)
            val badSha = "0".repeat(64)
            val mismatch = downloader.download(DownloadSpec(url, File(dir, "a.csv"), expectedSha256 = badSha))
            assertTrue(mismatch is DownloadOutcome.Failure)
            val mismatchFailure = mismatch as DownloadOutcome.Failure
            assertEquals(ResumableDownloader.CHECKSUM_MISMATCH, mismatchFailure.code)
            assertFalse(mismatchFailure.resumable)
            assertFalse(File(dir, "a.csv").exists())
            assertFalse(File(dir, "a.csv" + ResumableDownloader.PART_SUFFIX).exists())
            assertFalse(File(dir, "a.csv" + ResumableDownloader.STATE_SUFFIX).exists())

            val tooLarge = downloader.download(DownloadSpec(url, File(dir, "b.csv"), maxBytes = 100_000L))
            assertTrue(tooLarge is DownloadOutcome.Failure)
            assertEquals(ResumableDownloader.TOO_LARGE, (tooLarge as DownloadOutcome.Failure).code)
            assertFalse(tooLarge.resumable)
            assertFalse(File(dir, "b.csv").exists())
            assertFalse(File(dir, "b.csv" + ResumableDownloader.PART_SUFFIX).exists())
            assertFalse(File(dir, "b.csv" + ResumableDownloader.STATE_SUFFIX).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun invalidUrlsChecksumsLimitsAndRedirectsAreRejectedWithoutWritingFiles() {
        val dir = tempDir()
        try {
            val transport = FakeTransport()
            val downloader = ResumableDownloader(transport)
            val destination = File(dir, "x.csv")
            val insecure = downloader.download(DownloadSpec("http://data.example.invalid/x.csv", destination))
            assertEquals(ResumableDownloader.INSECURE_URL, (insecure as DownloadOutcome.Failure).code)
            val malformed = downloader.download(DownloadSpec("not a url", destination))
            assertEquals(ResumableDownloader.INVALID_URL, (malformed as DownloadOutcome.Failure).code)
            val credentials = downloader.download(DownloadSpec("https://user:secret@data.example.invalid/x.csv", destination))
            assertEquals(ResumableDownloader.INVALID_URL, (credentials as DownloadOutcome.Failure).code)
            val badSha = downloader.download(DownloadSpec(url, destination, expectedSha256 = "abc"))
            assertEquals(ResumableDownloader.INVALID_CHECKSUM, (badSha as DownloadOutcome.Failure).code)
            val badLimit = downloader.download(DownloadSpec(url, destination, maxBytes = 0L))
            assertEquals(ResumableDownloader.INVALID_LIMITS, (badLimit as DownloadOutcome.Failure).code)
            assertEquals(0, transport.requests.size)
            assertFalse(destination.exists())

            transport.handler = { FetchResponse(302, null, null, null, body(ByteArray(0))) }
            val redirect = downloader.download(DownloadSpec(url, destination))
            assertEquals("HTTP_302", (redirect as DownloadOutcome.Failure).code)
            assertFalse(redirect.resumable)
            assertFalse(destination.exists())
            assertEquals(1, transport.requests.size)

            val transportOkHttp = OkHttpDownloadTransport()
            try {
                transportOkHttp.execute(FetchRequest("http://data.example.invalid/x.csv"))
                fail("cleartext download must be refused before any network call")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun contentRangeMismatchIsRejectedAndPartialFileDiscarded() {
        val dir = tempDir()
        try {
            val destination = File(dir, "gold.csv")
            val part = File(dir, "gold.csv" + ResumableDownloader.PART_SUFFIX)
            val stateFile = File(dir, "gold.csv" + ResumableDownloader.STATE_SUFFIX)
            part.writeBytes(payload.copyOfRange(0, 40_000))
            stateFile.writeText("{\"url\":\"$url\",\"ifRange\":\"\\\"v1\\\"\"}")
            val transport = FakeTransport()
            transport.handler = { FetchResponse(206, "bytes 10-199999/200000", "\"v1\"", null, body(payload.copyOfRange(10, payload.size))) }
            val outcome = ResumableDownloader(transport).download(DownloadSpec(url, destination, expectedSha256 = sha))
            assertEquals(ResumableDownloader.RANGE_MISMATCH, (outcome as DownloadOutcome.Failure).code)
            assertFalse(destination.exists())
            assertFalse(part.exists())
            assertFalse(stateFile.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun verifiedDownloadFlowsIntoTheExistingCatalogWithItsChecksumAsProvenance() {
        val dir = tempDir()
        try {
            val csv = "timestamp,open,high,low,close,volume\n1704067200000,1.1,1.2,1.0,1.15,5\n1704070800000,1.15,1.25,1.1,1.2,6\n"
            val bytes = csv.toByteArray(Charsets.UTF_8)
            val csvSha = sha256(bytes)
            val url2 = "https://data.example.invalid/eurusd-h1.csv"
            val transport = FakeTransport()
            transport.handler = { FetchResponse(200, null, "\"v1\"", null, body(bytes)) }
            val downloaded = ResumableDownloader(transport).download(DownloadSpec(url2, File(dir, "eurusd.csv"), expectedSha256 = csvSha))
            assertTrue(downloaded is DownloadOutcome.Success)
            val file = (downloaded as DownloadOutcome.Success).file
            val now = 1_765_000_000_000L
            val catalog = FileDatasetCatalog(File(dir, "catalog")) { now }
            val request = CsvImportRequest(
                instrument = "EURUSD", assetClass = AssetClass.FX, venue = "owner-file", source = "downloaded-file",
                licence = DatasetLicence.USER_ASSERTED_LICENSED, timeframe = Timeframe.H1,
                volumeSemantics = DatasetVolumeSemantics.UNKNOWN, isSynthetic = false, sourceChecksumSha256 = csvSha,
            )
            val result = CsvDatasetImporter(catalog) { now }.importFile(file, request)
            assertTrue("import failed: $result", result is ImportResult.Success)
            val manifest = (result as ImportResult.Success).manifest
            assertEquals(csvSha, manifest.qualityReport.provenance?.checksumSha256)
            assertEquals(2L, manifest.recordCount)

            // A malformed checksum is ignored instead of being stored as provenance.
            val badRequest = request.copy(sourceChecksumSha256 = "not-a-checksum")
            val freshCatalog = FileDatasetCatalog(File(dir, "catalog-bad-sha")) { now }
            val second = CsvDatasetImporter(freshCatalog) { now }.import(bytes.inputStream(), badRequest, bytes.size.toLong(), null)
            val secondManifest = (second as ImportResult.Success).manifest
            assertNull(secondManifest.qualityReport.provenance?.checksumSha256)
        } finally {
            dir.deleteRecursively()
        }
    }

    private class FailingStream(private val data: ByteArray, private val failAfter: Int) : InputStream() {
        private var pos = 0
        override fun read(): Int = if (pos < data.size) data[pos++].toInt() and 0xff else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= failAfter) throw IOException("connection reset")
            val n = minOf(len, failAfter - pos, data.size - pos)
            if (n <= 0) return -1
            System.arraycopy(data, pos, b, off, n)
            pos += n
            return n
        }
    }
}
