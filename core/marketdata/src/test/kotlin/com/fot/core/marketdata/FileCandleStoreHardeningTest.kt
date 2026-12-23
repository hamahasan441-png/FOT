package com.fot.core.marketdata

import com.fot.core.model.Candle
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Phase 03 regression tests: atomic replacement, crash recovery and bounded tail queries for [FileCandleStore]. */
class FileCandleStoreHardeningTest {
    private val key = SeriesKey("feed-a", InstrumentId("EURUSD"), Timeframe.M5)
    private val step = Timeframe.M5.minutes * 60_000L
    private val anchor = 1_700_000_000_000L

    private fun candle(i: Int, close: Double = 1.1000 + i * 0.0001): Candle =
        Candle(anchor + i * step, 1.0990 + i * 0.0001, 1.1020 + i * 0.0001, 1.0980 + i * 0.0001, close, 100.0 + i)

    private fun tempDir(): File = Files.createTempDirectory("fot-candles-hardening").toFile()

    @Test
    fun limitedQueryReturnsOnlyTheLastCandlesInAscendingOrder() {
        val dir = tempDir()
        try {
            val store = FileCandleStore(dir)
            val candles = (0 until 500).map { candle(it) }
            assertEquals(500, store.upsert(key, candles))
            assertEquals(candles.takeLast(3), store.query(key, limit = 3))
            assertEquals(candles.takeLast(1), store.query(key, limit = 1))
            assertEquals(candles, store.query(key, limit = 500))
            assertEquals(candles, store.query(key, limit = 10_000))
            assertEquals(candles, store.query(key, limit = null))
            assertTrue(store.query(key, limit = 0).isEmpty())
            assertTrue(store.query(key, limit = -5).isEmpty())
            assertEquals(candles.last(), store.latest(key))
            // limit semantics survive a reload from disk.
            assertEquals(candles.takeLast(7), FileCandleStore(dir).query(key, limit = 7))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun tradeDetailsOfABarSurviveARestartAndOlderFilesStillLoad() {
        val dir = tempDir()
        try {
            val bars = listOf(candle(0), candle(1).copy(tradedValue = 111.5, boughtVolume = 40.25), candle(2).copy(boughtVolume = 0.0))
            FileCandleStore(dir).upsert(key, bars)
            assertEquals(bars, FileCandleStore(dir).query(key))
            val rows = dir.listFiles()!!.single().readLines().filter { it.isNotBlank() }.map { it.substringAfterLast('|').split(',').size }
            assertEquals("a bar without details is written as before", listOf(6, 8, 8), rows.takeLast(3))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun upsertReplacesTheFileWithoutLeavingTempFiles() {
        val dir = tempDir()
        try {
            val store = FileCandleStore(dir)
            val first = candle(0)
            val second = candle(1)
            store.upsert(key, listOf(first))
            val onlyFirst = File(dir, store.keys().single().let { "${it.feedId}__${it.instrumentId.value}__${it.timeframe.name}.csv" })
            assertTrue(onlyFirst.isFile)
            assertEquals(1, store.upsert(key, listOf(second)))
            assertFalse(File(onlyFirst.path + ".tmp").exists())
            assertFalse(File(onlyFirst.path + ".bak").exists())
            val reloaded = FileCandleStore(dir)
            assertEquals(listOf(first, second), reloaded.query(reloaded.keys().single()))
            assertNull(reloaded.lastLoadError)
            assertEquals(0, reloaded.corruptLineCount)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun interruptedSwapIsRecoveredFromBackupAndPartialTempIsDiscarded() {
        val dir = tempDir()
        try {
            val store = FileCandleStore(dir)
            val c0 = candle(0)
            val c1 = candle(1)
            store.upsert(key, listOf(c0, c1))
            val csv = dir.listFiles { f -> f.name.endsWith(".csv") }!!.single()
            // Simulate a crash between "old target moved to .bak" and "temp renamed to target":
            // only the backup holds the last complete file.
            val backup = File(csv.path + ".bak")
            assertTrue(csv.renameTo(backup))
            // And a partial temp file was left behind by the interrupted write.
            File(csv.path + ".tmp").writeText("partial garbage")

            val recovered = FileCandleStore(dir)
            assertNull(recovered.lastLoadError)
            assertEquals(listOf(c0, c1), recovered.query(key))
            assertTrue(csv.isFile)
            assertFalse(backup.exists())
            assertFalse(File(csv.path + ".tmp").exists())
            assertEquals(0, recovered.corruptLineCount)

            // New writes still work after recovery.
            val c2 = candle(2)
            assertEquals(1, recovered.upsert(key, listOf(c2)))
            assertEquals(listOf(c0, c1, c2), FileCandleStore(dir).query(key))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun backupIsRemovedWhenTheCompleteTargetStillExists() {
        val dir = tempDir()
        try {
            val store = FileCandleStore(dir)
            val c0 = candle(0)
            store.upsert(key, listOf(c0))
            val csv = dir.listFiles { f -> f.name.endsWith(".csv") }!!.single()
            File(csv.path + ".bak").writeText("stale backup")

            val reloaded = FileCandleStore(dir)
            assertEquals(listOf(c0), reloaded.query(key))
            assertFalse(File(csv.path + ".bak").exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
