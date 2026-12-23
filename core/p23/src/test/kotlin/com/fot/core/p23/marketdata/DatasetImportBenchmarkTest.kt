package com.fot.core.p23.marketdata

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

/**
 * V5 H01 section 11 benchmark: 1,000,000 M1 rows. Opt-in (set FOT_BENCHMARK=1) because it takes
 * tens of seconds; results are printed and reported in delivery/H01_EVIDENCE.md.
 */
class DatasetImportBenchmarkTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun importOneMillionM1Rows() {
        assumeTrue("set FOT_BENCHMARK=1 to run", System.getenv("FOT_BENCHMARK") == "1")
        // Run in a child JVM capped at the section 11 heap budget, so the budget is enforced, not sampled.
        val java = File(System.getProperty("java.home"), "bin/java").absolutePath
        val process = ProcessBuilder(java, "-Xmx256m", "-cp", System.getProperty("java.class.path"), DatasetImportBenchmark::class.java.name, tmp.root.absolutePath)
            .redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        val exit = process.waitFor()
        println(output)
        assertEquals("benchmark child JVM failed:\n$output", 0, exit)
        val line = output.lines().single { it.startsWith("H01_BENCHMARK ") }
        val seconds = Regex("seconds=([0-9.]+)").find(line)!!.groupValues[1].toDouble()
        assertTrue("import took $seconds s (budget 60 s)", seconds <= 60.0)
    }
}

/** Child-JVM entry point for [DatasetImportBenchmarkTest]. */
object DatasetImportBenchmark {
    @JvmStatic
    fun main(args: Array<String>) {
        val root = File(args[0])
        val rows = 1_000_000
        val csv = File(root, "m1.csv")
        val t0 = 1_600_000_000_000L - (1_600_000_000_000L % 60_000L)
        csv.bufferedWriter().use { w ->
            w.write("timestamp,open,high,low,close,volume\n")
            var p = 1.10000
            for (i in 0 until rows) {
                val o = p
                val c = 1.10000 + 0.002 * kotlin.math.sin(i / 50.0) // bounded, always positive
                val h = maxOf(o, c) + 0.00004
                val l = minOf(o, c) - 0.00003
                w.write("${t0 + i * 60_000L},${"%.5f".format(java.util.Locale.ROOT, o)},${"%.5f".format(java.util.Locale.ROOT, h)},${"%.5f".format(java.util.Locale.ROOT, l)},${"%.5f".format(java.util.Locale.ROOT, c)},${100 + i % 50}\n")
                p = c
            }
        }
        val rt = Runtime.getRuntime()
        val catalog = FileDatasetCatalog(File(root, "datasets"))
        val request = CsvImportRequest(
            instrument = "EURUSD", assetClass = AssetClass.FX, venue = "bench", source = "benchmark", licence = DatasetLicence.UNKNOWN,
            timeframe = Timeframe.M1, volumeSemantics = DatasetVolumeSemantics.SYNTHETIC, isSynthetic = true,
        )
        val start = System.nanoTime()
        val result = CsvDatasetImporter(catalog).importFile(csv, request)
        val seconds = (System.nanoTime() - start) / 1e9
        check(result is ImportResult.Success) { "import failed: $result" }
        check(result.manifest.recordCount == rows.toLong()) { "expected $rows records, got ${result.manifest.recordCount}" }
        val mb = 1024.0 * 1024.0
        println("H01_BENCHMARK rows=$rows fileMB=${"%.1f".format(Locale.ROOT, csv.length() / mb)} seconds=${"%.2f".format(Locale.ROOT, seconds)} maxHeapMB=${"%.0f".format(Locale.ROOT, rt.maxMemory() / mb)}")
    }
}
