package com.fot.core.p23.marketdata.live

import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import java.io.File
import java.io.IOException

/**
 * Keeps past bars of a connected broker as a dataset, so that a research mission, a scan and a backtest use them like an
 * imported file. The bars are asked for page by page from the source of the live chart and go through
 * [CsvDatasetImporter], with all its checks. Only finished bars are kept.
 */
class BrokerHistory(private val catalog: DatasetCatalog, private val workDir: File, private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    sealed interface Outcome {
        data class Saved(val result: ImportResult, val bars: Int) : Outcome
        data class Failed(val code: String, val message: String) : Outcome
    }

    /** How far a download is: [bars] received, of about [expected]. */
    data class Progress(val bars: Int, val expected: Int)

    /** Asks [source] for the bars of [instrument] from [fromMs] to [toMs] and saves them. Waits for the source, so never on the main thread. */
    fun save(
        source: LiveBarSource, instrument: Instrument, timeframe: Timeframe, fromMs: Long, toMs: Long,
        cancelled: () -> Boolean = { false }, progress: (Progress) -> Unit = {},
    ): Outcome {
        val step = timeframe.minutes * 60_000L
        if (fromMs < 0 || toMs <= fromMs || step <= 0) return Outcome.Failed("INVALID_RANGE", "Choose a valid date range.")
        val expected = ((toMs - fromMs) / step).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (expected > MAX_BARS) return Outcome.Failed("TOO_MANY_BARS", "That is about $expected bars of ${timeframe.label}, and at most $MAX_BARS are kept at once. Choose a longer bar or fewer days.")
        fun stopped() = Outcome.Failed("CANCELLED", "Cancelled. Nothing was saved.")
        if (cancelled()) return stopped()
        if (expected == 0) return Outcome.Failed("NO_BARS", "That range is shorter than one bar.")
        if (!workDir.isDirectory && !workDir.mkdirs() && !workDir.isDirectory) return storage()
        val file = try { File.createTempFile("broker-bars-", ".csv", workDir) } catch (_: IOException) { return storage() }
        var from = Math.floorDiv(fromMs + step - 1, step) * step
        var firstMs = 0L
        var last: Candle? = null
        var count = 0
        var pageSize = LiveSources.MAX_LIMIT
        return try {
            // Keep just the current page and the seam with its predecessor in memory.
            file.bufferedWriter(Charsets.UTF_8).use { out ->
                out.write("timestamp,open,high,low,close,volume\n")
                while (from <= toMs - step) {
                    if (cancelled()) return stopped()
                    val response = source.bars(HistoryRequest(instrument, timeframe, limit = pageSize, sinceEpochMs = from, asOfEpochMs = toMs))
                    if (cancelled()) return stopped()
                    // JForex times out a slow page after 40 s. Keep the cursor and retry with
                    // less work twice. Never retry a login error or write a partial download.
                    if (response is ProviderResult.Failure && response.code == "SLOW_ANSWER" &&
                        LiveSources.isJForex(instrument) && pageSize > LiveSources.MAX_LIMIT / 4) {
                        pageSize /= 2
                        continue
                    }
                    val page = when (response) {
                        is ProviderResult.Failure -> return Outcome.Failed(response.code, "${instrument.displayName}: ${response.message}")
                        is ProviderResult.Success -> response.value.closed
                    }
                    if (page.isEmpty()) break
                    val start = count
                    for (bar in page.sortedBy { it.openTimeEpochMs }) {
                        val at = bar.openTimeEpochMs
                        val previous = last
                        if (previous != null && previous.openTimeEpochMs == at) {
                            if (previous != bar) return Outcome.Failed("CONFLICTING_BAR", "Two different bars have the same timestamp: $at.")
                            continue
                        }
                        if (at < from || at > toMs - step) continue
                        if (at % step != 0L) return Outcome.Failed("BAR_TIME", "A bar is outside the ${timeframe.label} time grid.")
                        if (count == 0) firstMs = at
                        out.write("$at,${bar.open},${bar.high},${bar.low},${bar.close},${bar.volume}\n")
                        count++
                        last = bar
                        from = at + step
                    }
                    if (count == start) {
                        if (page.all { it.openTimeEpochMs < from }) return Outcome.Failed("NO_PROGRESS", "The source repeated an earlier page. No partial history was saved.")
                        break
                    }
                    progress(Progress(count, expected))
                }
            }
            if (cancelled()) return stopped()
            val end = last ?: return Outcome.Failed("NO_BARS", "${instrument.displayName} has no finished bar of ${timeframe.label} in this time.")
            val request = request(instrument, timeframe, firstMs, end.openTimeEpochMs)
            Outcome.Saved(CsvDatasetImporter(catalog, nowMs).importFile(file, request), count)
        } catch (_: IOException) {
            storage()
        } finally {
            file.delete()
        }
    }

    private fun request(instrument: Instrument, timeframe: Timeframe, firstMs: Long, lastMs: Long): CsvImportRequest {
        val bank = LiveSources.isJForex(instrument)
        val feed = LiveSources.identity(instrument)
        return CsvImportRequest(
            instrument = Brokers.symbolAt(instrument),
            assetClass = instrument.assetClass,
            venue = feed.displayName,
            source = "${feed.feedId}:${Brokers.symbolAt(instrument)}",
            licence = if (bank) DatasetLicence.USER_ASSERTED_LICENSED else DatasetLicence.PUBLIC_TERMS,
            licenceText = feed.licenseLabel,
            timeframe = timeframe,
            volumeSemantics = if (bank) DatasetVolumeSemantics.QUOTED else DatasetVolumeSemantics.EXCHANGE,
            isSynthetic = false,
            instrumentType = if (!bank || instrument.assetClass == com.fot.core.model.AssetClass.FX || instrument.assetClass == com.fot.core.model.AssetClass.METAL) InstrumentType.SPOT else InstrumentType.CFD,
            sourceRevision = "bars:$firstMs..$lastMs",
            notes = listOf(if (bank) "Bid prices of Dukascopy, read with the login of the owner. Volume is what the bank quoted, not what was traded." else "Finished bars of ${feed.displayName}."),
        )
    }

    private fun storage() = Outcome.Failed("STORAGE_ERROR", "The phone could not store the bars. Free some space and try again.")

    companion object {
        /** At most this many bars in one dataset, so that the import fits into the memory of a phone. */
        const val MAX_BARS = 250_000
    }
}
