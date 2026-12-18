package com.fot.core.p23.benchmark

import com.fot.core.model.Timeframe
import com.fot.core.p23.P23TestFixtures
import com.fot.core.p23.quant.AdaptiveProfileConfig
import com.fot.core.p23.quant.FootprintSettingsLibrary
import com.fot.core.p23.quant.InstitutionalChartLayer
import com.fot.core.p23.quant.InstitutionalChartLayerBuilder
import com.fot.core.p23.quant.InstitutionalOverlayStyle
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.InstitutionalReplayEngine
import com.fot.core.p23.quant.InstitutionalTemplates
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.SessionCalendar
import com.fot.core.p23.quant.VolumeDistributionMethod
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import java.io.File
import java.lang.management.ManagementFactory
import java.math.BigDecimal
import java.nio.file.Files
import java.util.Locale

/**
 * V5 G02 JVM micro-benchmark for chart layer construction at 600 visible bars.
 *
 * Report-only: it never asserts a timing or allocation threshold. Outputs a schema-v1 JSON report
 * and a Markdown report, and prints the same numbers. These are JVM numbers, NOT device or
 * emulator performance evidence.
 *
 * Timing and allocated bytes are measured in this JVM with normal TLAB settings. An exact
 * allocation count is measured in a child JVM started with -XX:-UseTLAB, where every allocation
 * emits a JFR ObjectAllocationInNewTLAB/ObjectAllocationOutsideTLAB event; the child counts those
 * events for the same 600-bar layer build.
 */
fun main(args: Array<String>) {
    val options = Options.parse(args)
    if (options.allocCountChild) {
        runAllocationCountChild(options)
        return
    }

    val inputs = buildInputs(bars = options.bars)
    val probe = buildLayer(inputs)
    check(probe.levels.isNotEmpty() && probe.vwap.isNotEmpty()) {
        "600-bar fixture produced an empty chart layer (levels=${probe.levels.size}, vwap=${probe.vwap.size})"
    }

    repeat(options.warmup) { buildLayer(inputs) }
    val threadBean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
    val allocationSupported = threadBean?.isThreadAllocatedMemorySupported == true
    if (allocationSupported && threadBean?.isThreadAllocatedMemoryEnabled == false) {
        threadBean.isThreadAllocatedMemoryEnabled = true
    }

    val timeMs = DoubleArray(options.iterations)
    val allocatedBytes = DoubleArray(options.iterations)
    var sink = 0
    for (iteration in 0 until options.iterations) {
        val threadId = Thread.currentThread().id
        val bytesBefore = if (allocationSupported) threadBean!!.getThreadAllocatedBytes(threadId) else -1L
        val started = System.nanoTime()
        val layer = buildLayer(inputs)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000.0
        val bytesAfter = if (allocationSupported) threadBean!!.getThreadAllocatedBytes(threadId) else -1L
        timeMs[iteration] = elapsedMs
        allocatedBytes[iteration] = if (allocationSupported) (bytesAfter - bytesBefore).toDouble() else Double.NaN
        sink += layer.levels.size + layer.footprints.size + layer.markers.size + layer.vwap.size
    }
    check(sink > 0) { "Chart layer benchmark produced no output" }

    val allocationCountResult = runAllocationCountInChildJvm(options)
    val results = ArrayList<MetricRow>()
    results.add(row(options.journey, "time_ms", "ms", timeMs))
    if (allocationSupported) {
        results.add(row(options.journey, "allocated_bytes", "bytes", allocatedBytes))
    }
    if (allocationCountResult.counts.isNotEmpty()) {
        val counts = DoubleArray(allocationCountResult.counts.size) { allocationCountResult.counts[it].toDouble() }
        results.add(row(options.journey, "allocation_count", "objects", counts))
    } else {
        System.err.println("FOT JVM BENCHMARK: allocation_count unavailable: ${allocationCountResult.failure}")
    }

    val environment = linkedMapOf<String, Any?>(
        "type" to "JVM",
        "label" to "JVM — NOT ACCEPTANCE",
        "emulator" to false,
        "deviceModel" to null,
        "apiLevel" to null,
        "buildType" to "JVM",
        "javaVersion" to System.getProperty("java.version"),
        "javaVendor" to System.getProperty("java.vendor"),
        "os" to "${System.getProperty("os.name")} ${System.getProperty("os.version")}",
        "arch" to System.getProperty("os.arch"),
        "availableProcessors" to Runtime.getRuntime().availableProcessors(),
    )
    val notes = listOf(
        "JVM measurement only; not device, emulator or release-build performance evidence.",
        "time_ms and allocated_bytes: in-process per-iteration samples (warmup=${options.warmup}, measured=${options.iterations}); allocated_bytes uses com.sun.management.ThreadMXBean.getThreadAllocatedBytes.",
        "allocation_count: child JVM with -XX:-UseTLAB, JFR ObjectAllocationInNewTLAB + ObjectAllocationOutsideTLAB event count per layer build (iterations=${allocationCountResult.counts.size}).",
        "Report-only: no timing or allocation threshold is enforced here.",
    )

    val outDir = File(options.outDir).apply { mkdirs() }
    val jsonFile = File(outDir, "chart_layer_micro_benchmark.json")
    val markdownFile = File(outDir, "chart_layer_micro_benchmark.md")
    jsonFile.writeText(toJson(environment, results, options, probe, notes))
    markdownFile.writeText(toMarkdown(environment, results, options, probe, notes))

    println("FOT JVM CHART-LAYER BENCHMARK — JVM — NOT ACCEPTANCE")
    println("bars=${options.bars} warmup=${options.warmup} iterations=${options.iterations} allocationCountIterations=${allocationCountResult.counts.size}")
    println("layer levels=${probe.levels.size} footprints=${probe.footprints.size} markers=${probe.markers.size} vwap=${probe.vwap.size} heatBands=${probe.heatBands.size}")
    results.forEach { r ->
        println(
            String.format(
                Locale.US,
                "%s %s: p50=%.4f p90=%.4f p95=%.4f p99=%.4f samples=%d",
                r.metric, r.unit, r.p50, r.p90, r.p95, r.p99, r.samples,
            ),
        )
    }
    println("json=$jsonFile")
    println("markdown=$markdownFile")
}

private data class Options(
    val bars: Int = 600,
    val warmup: Int = 30,
    val iterations: Int = 30,
    val allocCountChild: Boolean = false,
    val allocIterations: Int = 5,
    val outDir: String = "build/reports/perf",
    val journey: String = "chart_layer_build_600_bars",
) {
    companion object {
        fun parse(args: Array<String>): Options {
            var options = Options()
            for (arg in args) {
                when {
                    arg == "--alloc-count-child" -> options = options.copy(allocCountChild = true)
                    arg.startsWith("--bars=") -> options = options.copy(bars = arg.substringAfter("=").toInt().coerceIn(60, 5_000))
                    arg.startsWith("--warmup=") -> options = options.copy(warmup = arg.substringAfter("=").toInt().coerceIn(0, 200))
                    arg.startsWith("--iterations=") -> options = options.copy(iterations = arg.substringAfter("=").toInt().coerceIn(1, 500))
                    arg.startsWith("--alloc-iterations=") -> options = options.copy(allocIterations = arg.substringAfter("=").toInt().coerceIn(1, 50))
                    arg.startsWith("--out-dir=") -> options = options.copy(outDir = arg.substringAfter("="))
                }
            }
            return options
        }
    }
}

private data class ChartInputs(
    val overlays: List<InstitutionalOverlayStyle>,
    val barTimesMs: List<Long>,
    val closePrices: List<Double>,
    val barVolumes: List<Double>,
    val barHighs: List<Double>,
    val barLows: List<Double>,
    val step: ReplayStepReport,
)

private fun buildInputs(bars: Int): ChartInputs {
    val series = P23TestFixtures.syntheticSeries(symbol = "EURUSD", timeframe = Timeframe.H1, count = bars)
    val tick = BigDecimal("0.00001")
    val profile = ProfileConfig(distribution = VolumeDistributionMethod.OHLCV_UNIFORM_RANGE)
    val adaptive = AdaptiveProfileConfig(
        profile = profile,
        priorSessionsCount = 3,
        compositeSessionCount = 3,
        minBarsPerCandidate = 2,
    )
    val dataset = InstitutionalReplayDataset(
        series = series,
        symbol = "EURUSD",
        marketType = QuantMarketType.FOREX,
        quantTimeframe = QuantTimeframe.H1,
        tickSize = tick,
        sessionDefinition = SessionCalendar.FOREX_LONDON,
        profileConfig = profile,
        adaptiveConfig = adaptive,
        footprintSettings = FootprintSettingsLibrary.forMarket(QuantMarketType.FOREX, tick),
        trades = emptyList(),
        bookSnapshots = emptyList(),
        dataNotes = listOf("Synthetic benchmark fixture only; no trade events or order book."),
    )
    val step = InstitutionalReplayEngine.replayStep(dataset, bars - 1)
    val quantBars = dataset.quantBars
    return ChartInputs(
        overlays = InstitutionalTemplates.defaultOverlays(QuantMarketType.FOREX),
        barTimesMs = quantBars.map { it.openTimeMs },
        closePrices = quantBars.map { it.close.toDouble() },
        barVolumes = quantBars.map { it.volume.toDouble() },
        barHighs = quantBars.map { it.high.toDouble() },
        barLows = quantBars.map { it.low.toDouble() },
        step = step,
    )
}

private fun buildLayer(inputs: ChartInputs): InstitutionalChartLayer =
    InstitutionalChartLayerBuilder.build(
        overlays = inputs.overlays,
        barTimesMs = inputs.barTimesMs,
        closePrices = inputs.closePrices,
        barVolumes = inputs.barVolumes,
        barHighs = inputs.barHighs,
        barLows = inputs.barLows,
        step = inputs.step,
    )

private data class AllocationCountResult(val counts: List<Long>, val failure: String? = null)

private fun runAllocationCountInChildJvm(options: Options): AllocationCountResult {
    val javaBin = File(System.getProperty("java.home"), "bin/java").absolutePath
    val classpath = System.getProperty("java.class.path")
    val command = listOf(
        javaBin,
        "-XX:-UseTLAB",
        "-cp",
        classpath,
        "com.fot.core.p23.benchmark.ChartLayerBenchmarkKt",
        "--alloc-count-child",
        "--bars=${options.bars}",
        "--warmup=${options.warmup.coerceAtMost(3)}",
        "--alloc-iterations=${options.allocIterations}",
    )
    return try {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        if (exit != 0) {
            AllocationCountResult(emptyList(), "child JVM exited with $exit: ${output.takeLast(500)}")
        } else {
            val counts = output.lineSequence()
                .mapNotNull { line ->
                    val marker = "ALLOC_ITERATION count="
                    if (line.contains(marker)) line.substringAfter(marker).substringBefore(' ').toLongOrNull() else null
                }
                .toList()
            if (counts.isEmpty()) AllocationCountResult(emptyList(), "no allocation counts printed: ${output.takeLast(500)}")
            else AllocationCountResult(counts)
        }
    } catch (error: Throwable) {
        AllocationCountResult(emptyList(), "${error.javaClass.simpleName}: ${error.message}")
    }
}

private fun runAllocationCountChild(options: Options) {
    val inputs = buildInputs(bars = options.bars)
    repeat(options.warmup.coerceAtMost(3)) { buildLayer(inputs) }
    val tempDir = Files.createTempDirectory("fot-alloc-count").toFile()
    try {
        for (iteration in 0 until options.allocIterations) {
            val recording = Recording()
            recording.enable("jdk.ObjectAllocationInNewTLAB")
            recording.enable("jdk.ObjectAllocationOutsideTLAB")
            recording.start()
            val layer = buildLayer(inputs)
            recording.stop()
            val dump = File(tempDir, "iteration-$iteration.jfr")
            recording.dump(dump.toPath())
            recording.close()
            val events = RecordingFile.readAllEvents(dump.toPath())
            val count = events.count { event ->
                val name = event.eventType.name
                name == "jdk.ObjectAllocationInNewTLAB" || name == "jdk.ObjectAllocationOutsideTLAB"
            }
            dump.delete()
            println("ALLOC_ITERATION count=$count levels=${layer.levels.size}")
        }
    } finally {
        tempDir.deleteRecursively()
    }
}

private data class MetricRow(
    val journey: String,
    val metric: String,
    val unit: String,
    val p50: Double,
    val p90: Double,
    val p95: Double,
    val p99: Double,
    val samples: Int,
)

private fun row(journey: String, metric: String, unit: String, samples: DoubleArray): MetricRow {
    val sorted = samples.filter { !it.isNaN() }.sorted()
    return MetricRow(
        journey = journey,
        metric = metric,
        unit = unit,
        p50 = percentile(sorted, 50.0),
        p90 = percentile(sorted, 90.0),
        p95 = percentile(sorted, 95.0),
        p99 = percentile(sorted, 99.0),
        samples = sorted.size,
    )
}

private fun percentile(sorted: List<Double>, percentile: Double): Double {
    if (sorted.isEmpty()) return Double.NaN
    if (sorted.size == 1) return sorted[0]
    val position = (sorted.size - 1) * percentile / 100.0
    val lower = kotlin.math.floor(position).toInt()
    val upper = kotlin.math.ceil(position).toInt()
    if (lower == upper) return sorted[lower]
    return sorted[lower] + (sorted[upper] - sorted[lower]) * (position - lower)
}

private fun round(value: Double): Double = if (value.isNaN()) Double.NaN else Math.round(value * 10_000.0) / 10_000.0

private fun jsonNumber(value: Double): String =
    if (value.isNaN() || value.isInfinite()) "null" else String.format(Locale.US, "%.4f", value)

private fun jsonString(value: String?): String =
    if (value == null) "null" else "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

private fun toJson(
    environment: Map<String, Any?>,
    results: List<MetricRow>,
    options: Options,
    layer: InstitutionalChartLayer,
    notes: List<String>,
): String {
    val builder = StringBuilder()
    builder.append("{\n")
    builder.append("  \"schemaVersion\": 1,\n")
    builder.append("  \"status\": \"RAN\",\n")
    builder.append("  \"environment\": {\n")
    val envEntries = environment.entries.toList()
    envEntries.forEachIndexed { index, (key, value) ->
        val rendered = when (value) {
            null -> "null"
            is Number, is Boolean -> value.toString()
            else -> jsonString(value.toString())
        }
        builder.append("    \"$key\": $rendered")
        builder.append(if (index == envEntries.lastIndex) "\n" else ",\n")
    }
    builder.append("  },\n")
    builder.append("  \"bars\": ${options.bars},\n")
    builder.append("  \"layer\": {")
    builder.append("\"levels\": ${layer.levels.size}, \"footprints\": ${layer.footprints.size}, ")
    builder.append("\"markers\": ${layer.markers.size}, \"cvd\": ${layer.cvd.size}, ")
    builder.append("\"vwap\": ${layer.vwap.size}, \"heatBands\": ${layer.heatBands.size}, ")
    builder.append("\"approximations\": ${layer.approximations.size}},\n")
    builder.append("  \"results\": [\n")
    results.forEachIndexed { index, r ->
        builder.append("    {")
        builder.append("\"journey\": ${jsonString(r.journey)}, ")
        builder.append("\"metric\": ${jsonString(r.metric)}, ")
        builder.append("\"unit\": ${jsonString(r.unit)}, ")
        builder.append("\"p50\": ${jsonNumber(r.p50)}, ")
        builder.append("\"p90\": ${jsonNumber(r.p90)}, ")
        builder.append("\"p95\": ${jsonNumber(r.p95)}, ")
        builder.append("\"p99\": ${jsonNumber(r.p99)}, ")
        builder.append("\"samples\": ${r.samples}")
        builder.append("}")
        builder.append(if (index == results.lastIndex) "\n" else ",\n")
    }
    builder.append("  ],\n")
    builder.append("  \"notes\": [\n")
    notes.forEachIndexed { index, note ->
        builder.append("    ${jsonString(note)}")
        builder.append(if (index == notes.lastIndex) "\n" else ",\n")
    }
    builder.append("  ]\n")
    builder.append("}\n")
    return builder.toString()
}

private fun toMarkdown(
    environment: Map<String, Any?>,
    results: List<MetricRow>,
    options: Options,
    layer: InstitutionalChartLayer,
    notes: List<String>,
): String {
    val builder = StringBuilder()
    builder.append("# FOT G02 JVM Chart-Layer Micro-Benchmark — JVM — NOT ACCEPTANCE\n\n")
    builder.append("- **Journey:** chart layer construction at ${options.bars} visible bars (`InstitutionalChartLayerBuilder.build`)\n")
    builder.append("- **Warmup / measured iterations:** ${options.warmup} / ${options.iterations}\n")
    builder.append("- **Layer:** levels=${layer.levels.size}, footprints=${layer.footprints.size}, markers=${layer.markers.size}, cvd=${layer.cvd.size}, vwap=${layer.vwap.size}, heatBands=${layer.heatBands.size}\n\n")
    builder.append("## Environment\n\n")
    builder.append("| Field | Value |\n|---|---|\n")
    environment.forEach { (key, value) ->
        builder.append("| $key | ${value ?: "—"} |\n")
    }
    builder.append("\n## Results (report-only; no threshold enforced)\n\n")
    builder.append("| Journey | Metric | Unit | P50 | P90 | P95 | P99 | Samples |\n")
    builder.append("|---|---|---|---:|---:|---:|---:|---:|\n")
    results.forEach { r ->
        builder.append("| ${r.journey} | ${r.metric} | ${r.unit} | ${fmt(r.p50)} | ${fmt(r.p90)} | ${fmt(r.p95)} | ${fmt(r.p99)} | ${r.samples} |\n")
    }
    builder.append("\n## Notes\n\n")
    notes.forEach { builder.append("- $it\n") }
    return builder.toString()
}

private fun fmt(value: Double): String =
    if (value.isNaN() || value.isInfinite()) "—" else String.format(Locale.US, "%.4f", round(value))
