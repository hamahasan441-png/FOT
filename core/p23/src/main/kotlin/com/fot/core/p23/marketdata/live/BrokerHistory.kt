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
        if (toMs <= fromMs) return Outcome.Failed("INVALID_RANGE", "The end must be after the start.")
        val expected = ((toMs - fromMs) / step).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (expected > MAX_BARS) return Outcome.Failed("TOO_MANY_BARS", "That is about $expected bars of ${timeframe.label}, and at most $MAX_BARS are kept at once. Choose a longer bar or fewer days.")
        val bars = ArrayList<Candle>()
        var from = Math.floorDiv(fromMs + step - 1, step) * step
        while (from < toMs) {
            if (cancelled()) return Outcome.Failed("CANCELLED", "Cancelled. Nothing was saved.")
            val page = when (val got = source.bars(HistoryRequest(instrument, timeframe, limit = LiveSources.MAX_LIMIT, sinceEpochMs = from, asOfEpochMs = toMs))) {
                is ProviderResult.Failure -> return Outcome.Failed(got.code, "${instrument.displayName}: ${got.message}")
                is ProviderResult.Success -> got.value.closed.filter { it.openTimeEpochMs >= from && it.openTimeEpochMs + step <= toMs }
            }
            // No bar up to the end: the market was closed, or the source has nothing older.
            if (page.isEmpty()) break
            bars += page
            progress(Progress(bars.size, expected))
            from = page.last().openTimeEpochMs + step
        }
        if (bars.isEmpty()) return Outcome.Failed("NO_BARS", "${instrument.displayName} has no finished bar of ${timeframe.label} in this time.")
        if (!workDir.isDirectory && !workDir.mkdirs()) return storage()
        val file = File(workDir, "broker-bars-${nowMs()}.csv")
        return try {
            file.bufferedWriter(Charsets.UTF_8).use { out ->
                out.write("timestamp,open,high,low,close,volume\n")
                bars.forEach { b -> out.write("${b.openTimeEpochMs},${b.open},${b.high},${b.low},${b.close},${b.volume}\n") }
            }
            Outcome.Saved(CsvDatasetImporter(catalog, nowMs).importFile(file, request(instrument, timeframe, bars)), bars.size)
        } catch (_: IOException) {
            storage()
        } finally {
            file.delete()
        }
    }

    private fun request(instrument: Instrument, timeframe: Timeframe, bars: List<Candle>): CsvImportRequest {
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
            sourceRevision = "bars:${bars.first().openTimeEpochMs}..${bars.last().openTimeEpochMs}",
            notes = listOf(if (bank) "Bid prices of Dukascopy, read with the login of the owner. Volume is what the bank quoted, not what was traded." else "Finished bars of ${feed.displayName}."),
        )
    }

    private fun storage() = Outcome.Failed("STORAGE_ERROR", "The phone could not store the bars. Free some space and try again.")

    companion object {
        /** At most this many bars in one dataset, so that the import fits into the memory of a phone. */
        const val MAX_BARS = 250_000
    }
}
