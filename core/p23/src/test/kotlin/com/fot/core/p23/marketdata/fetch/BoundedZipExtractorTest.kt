package com.fot.core.p23.marketdata.fetch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Phase 04 regression tests: bounded ZIP extraction and path-traversal refusal. */
class BoundedZipExtractorTest {
    private fun tempDir(): File = Files.createTempDirectory("fot-zip-test").toFile()

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { out ->
            for ((name, content) in entries) {
                out.putNextEntry(ZipEntry(name))
                if (!name.endsWith("/")) out.write(content)
                out.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun extract(zipBytes: ByteArray, dir: File, limits: ZipLimits = ZipLimits()): ZipExtractionOutcome =
        BoundedZipExtractor.extract(zipBytes.inputStream(), dir, limits)

    @Test
    fun extractsRegularFilesAndSkipsDirectoryEntries() {
        val dir = tempDir()
        try {
            val data = "timestamp,open,high,low,close,volume\n1,1,1,1,1,1\n".toByteArray()
            val meta = "{\"provider\":\"owner\"}".toByteArray()
            val bytes = zip("meta/" to ByteArray(0), "data.csv" to data, "meta/manifest.json" to meta)
            val outcome = extract(bytes, File(dir, "out"))
            assertTrue("expected extraction, got $outcome", outcome is ZipExtractionOutcome.Extracted)
            val extracted = outcome as ZipExtractionOutcome.Extracted
            assertEquals(listOf("data.csv", "meta/manifest.json"), extracted.files)
            assertEquals((data.size + meta.size).toLong(), extracted.bytes)
            assertTrue(data.contentEquals(File(dir, "out/data.csv").readBytes()))
            assertTrue(meta.contentEquals(File(dir, "out/meta/manifest.json").readBytes()))
            assertTrue(File(dir, "out/meta").isDirectory)

            // File overload behaves the same.
            val zipFile = File(dir, "archive.zip").apply { writeBytes(bytes) }
            val again = BoundedZipExtractor.extract(zipFile, File(dir, "out2"))
            assertTrue(again is ZipExtractionOutcome.Extracted)
            assertEquals(extracted, again)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun traversalAbsoluteDriveAndBackslashNamesAreRejectedAndCleanUp() {
        val dir = tempDir()
        try {
            val cases = listOf("../evil.txt", "sub/../../evil.txt", "/abs.txt", "a\\b.txt", "C:/evil.txt", "a/./b.txt", "..")
            for (bad in cases) {
                val out = File(dir, "out")
                val outcome = extract(zip("good.csv" to "ok".toByteArray(), bad to "pwned".toByteArray()), out)
                assertTrue("expected rejection for '$bad', got $outcome", outcome is ZipExtractionOutcome.Rejected)
                assertEquals("PATH_TRAVERSAL", (outcome as ZipExtractionOutcome.Rejected).code)
                // Files written before the bad entry are removed again.
                assertFalse("good.csv must be cleaned up for '$bad'", File(out, "good.csv").exists())
                assertFalse(File(dir, "evil.txt").exists())
                assertFalse(File(dir, "abs.txt").exists())
                assertFalse(File(dir, "pwned").exists())
            }
            assertTrue(BoundedZipExtractor.safeRelativePath("data/gold_m5.csv") == "data/gold_m5.csv")
            assertTrue(BoundedZipExtractor.safeRelativePath("") == null)
            assertTrue(BoundedZipExtractor.safeRelativePath("a/../b") == null)
            assertTrue(BoundedZipExtractor.safeRelativePath("a\u0000b") == null)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun entryCountEntrySizeAndTotalSizeLimitsAreEnforced() {
        val dir = tempDir()
        try {
            val many = extract(
                zip("a" to "1".toByteArray(), "b" to "2".toByteArray(), "c" to "3".toByteArray()),
                File(dir, "many"), ZipLimits(maxEntries = 2),
            )
            assertEquals("TOO_MANY_ENTRIES", (many as ZipExtractionOutcome.Rejected).code)
            assertFalse(File(dir, "many/c").exists())

            val big = extract(
                zip("a.csv" to ByteArray(100) { 1 }),
                File(dir, "big"), ZipLimits(maxEntryBytes = 50),
            )
            assertEquals("ENTRY_TOO_LARGE", (big as ZipExtractionOutcome.Rejected).code)
            assertFalse(File(dir, "big/a.csv").exists())

            val total = extract(
                zip("a.csv" to ByteArray(30) { 1 }, "b.csv" to ByteArray(30) { 2 }),
                File(dir, "total"), ZipLimits(maxTotalBytes = 40),
            )
            assertEquals("TOTAL_TOO_LARGE", (total as ZipExtractionOutcome.Rejected).code)
            assertFalse(File(dir, "total/a.csv").exists())
            assertFalse(File(dir, "total/b.csv").exists())

            val badLimits = extract(zip("a" to "1".toByteArray()), File(dir, "bad"), ZipLimits(maxTotalBytes = 0))
            assertEquals("INVALID_LIMITS", (badLimits as ZipExtractionOutcome.Rejected).code)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun invalidArchiveIsRejected() {
        val dir = tempDir()
        try {
            val outcome = extract("this is not a zip archive".toByteArray(), File(dir, "out"))
            assertTrue("expected rejection, got $outcome", outcome is ZipExtractionOutcome.Rejected)
            val rejected = outcome as ZipExtractionOutcome.Rejected
            assertTrue(rejected.code == "ZIP_INVALID" || rejected.code == "ZIP_READ_ERROR")
        } finally {
            dir.deleteRecursively()
        }
    }
}
