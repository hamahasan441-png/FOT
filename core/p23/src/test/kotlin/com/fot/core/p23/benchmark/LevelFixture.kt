package com.fot.core.p23.benchmark

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.*
import com.fot.core.p23.qx.mission.*
import com.fot.core.p23.qx.mission.levels.*
import java.io.File
import java.nio.file.Files
import java.time.YearMonth
import java.util.Random

/**
 * Reproducible, offline engineering exercise of the eight-window path. Generated continuous
 * candles are deliberately unlike exchange history. No network, Android data directory or AI.
 * The ZIP contains derived fixture evidence only. Runtime, UUID and storage paths may vary.
 */
object LevelFixture {
    @JvmStatic fun main(args: Array<String>) {
        val output = File(args.single()).apply { mkdirs() }
        val tmp = Files.createTempDirectory("fot-level-study").toFile()
        try {
            val start = System.nanoTime()
            val range = CalendarTiming.lastComplete(UtcRange.start(YearMonth.of(2026, 12)))
            val bars = (range.until - range.from) / LevelRequest.BAR
            val phone = TestPhone(tmp, stored = { File(tmp, "missions").walk().filter { it.isFile }.sumOf { it.length() } })
            val source = File(tmp, "generated.csv")
            val random = Random(6302L)
            source.bufferedWriter().use { writer ->
                writer.write("timestamp,open,high,low,close,volume\n")
                var cents = 200_000
                for (i in 0L until bars) {
                    val open = cents
                    var high = open
                    var low = open
                    repeat(12) {
                        cents += random.nextInt(61) - 30
                        high = maxOf(high, cents)
                        low = minOf(low, cents)
                    }
                    val at = range.from + i * LevelRequest.BAR
                    writer.write("$at,${open / 100.0},${high / 100.0},${low / 100.0},${cents / 100.0},100\n")
                }
            }
            val metadata = CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL,
                venue = "FIXTURE", source = "synthetic", licence = DatasetLicence.PUBLIC_TERMS,
                timeframe = Timeframe.M5, volumeSemantics = DatasetVolumeSemantics.SYNTHETIC,
                isSynthetic = true, instrumentType = InstrumentType.SPOT)
            val imported = source.inputStream().use { CsvDatasetImporter(phone.catalog).import(it, metadata) }
            check(imported is ImportResult.Success) { "Synthetic import failed $imported" }
            val d = imported.manifest
            check(d.recordCount == bars && d.isSynthetic)
            println("SYNTHETIC 60 UTC months · $bars bars · ${source.length()} bytes · ${d.fingerprint}")
            val request = LevelRequest(prices = LevelPrices.BID, exploratory = true, latencyMs = 0,
                costs = LevelRequest().costs.copy(spreadTicks = 20.0))
            val form = MissionForm(d.datasetId, range.from, range.until - 1, "XAUUSD M5 support or resistance",
                MissionBudget(maxCandidates = 7, searchTrials = 160, maxStorageMb = 128), levels = request,
                requestId = "synthetic-eight-windows")
            val accepted = phone.runner.create(form)
            check(accepted is MissionRunner.Created.Saved) { "Engineering fixture refused $accepted" }
            var last = ""
            val done = phone.run(accepted.mission.id) { snapshot ->
                val key = "${snapshot.nextStep} · ${snapshot.levelRun?.receipts?.size ?: 0}/8"
                if (key != last) println(key)
                last = key
            }
            check(done.state == MissionState.COMPLETE) { done.message }
            val run = checkNotNull(done.levelRun)
            check(run.plan.synthetic && run.plan.schedule.reserve.from == UtcRange.start(YearMonth.of(2025, 12)))
            check(run.receipts.size == 8 && run.choices.all { it.intact && it.window.checks.size == 4 })
            check(run.usedTrials <= form.budget.searchTrials && done.holdout == null && done.aiRequests == 0)
            check(run.validation?.passed == false && done.confirmedRule == null && phone.memory.all().isEmpty())
            val archive = File(output, "synthetic-levels.zip")
            val export = MissionExport(phone.missions, phone.runner::searched, phone.catalog::get,
                { null }, { TestPhone.NOW }) { _, _ -> error("An export cannot start a second evaluation") }
            val result = export.write(done.id, archive.outputStream(), {}) { false }
            check(result is ExportResult.Done)
            File(output, "synthetic-levels.md").writeText(done.report)
            val elapsed = (System.nanoTime() - start) / 1_000_000L
            println("SYNTHETIC · ${run.usedTrials} trials · ${run.receipts.sumOf { it.events }} forecasts · " +
                "${run.receipts.sumOf { it.trades }} selected trades · reserve sealed · ${archive.length()} ZIP bytes · $elapsed ms")
        } finally {
            tmp.deleteRecursively()
        }
    }
}
