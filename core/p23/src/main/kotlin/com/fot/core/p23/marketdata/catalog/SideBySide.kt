package com.fot.core.p23.marketdata.catalog

import com.fot.core.model.OtherBar
import com.fot.core.p23.marketdata.ExchangeCalendar
import com.fot.core.p23.qx.mission.ResearchGoal
import kotlinx.serialization.Serializable
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.Enumeration

/** The market that stands beside the one of a dataset. */
@Serializable
data class DatasetOther(
    val instrument: String,
    val venue: String,
    /** Where its bars come from. */
    val datasetId: String,
    /** The dataset of the first market, which has the same bars without the other ones. */
    val firstDatasetId: String,
    /** Bars of the first market that have a bar of the other one at the same time. */
    val bars: Long,
) {
    companion object {
        /** The names of the values in a file, in the order of [RecordTable.OTHERS]. */
        val COLUMNS = listOf("other_high", "other_low", "other_close")

        /** The bar when all three values are there. */
        fun bar(value: (Int) -> Double?): OtherBar? {
            return OtherBar(value(0) ?: return null, value(1) ?: return null, value(2) ?: return null)
        }
    }
}

/**
 * Makes a dataset with two markets side by side, so that a rule can compare them in a test. The bars of both stay as they
 * are. Only bars that opened at the same moment stand together, and a missing one is left out, never carried forward.
 */
class SideBySide(private val catalog: FileDatasetCatalog, private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    /** Why the bars of [other] cannot stand beside those of [first], or null. */
    fun refuses(first: DatasetManifest, other: DatasetManifest): String? = when {
        first.resolution.timeframe == null || other.resolution.timeframe == null -> "Only bars can stand side by side."
        first.resolution.timeframe != other.resolution.timeframe -> "Both datasets need bars of the same length."
        ResearchGoal.plain(first.instrument) == ResearchGoal.plain(other.instrument) -> "Choose two different markets."
        first.other != null || other.other != null -> "One of them has another market beside it already."
        first.isSynthetic != other.isSynthetic -> "Made prices and prices of a market cannot stand side by side."
        (other.availability?.maxLagMs ?: 0L) > 0L -> "The bars of ${other.instrument} were published after their close, so they were not known in time."
        shared(first, other).isEmpty() -> "The two datasets have no time in common."
        else -> null
    }

    private fun shared(a: DatasetManifest, b: DatasetManifest) =
        maxOf(a.timeRangeUtc.firstEventMs, b.timeRangeUtc.firstEventMs)..minOf(a.timeRangeUtc.lastEventMs, b.timeRangeUtc.lastEventMs)

    /** Reads both datasets and writes a new one over the time that they share. Not for the main thread. */
    fun make(firstId: String, otherId: String): ImportResult {
        fun no(code: String, message: String) = ImportResult.Rejected(code, message)
        val first = catalog.get(firstId) ?: return no("NOT_FOUND", "The first dataset is not in the catalog.")
        val other = catalog.get(otherId) ?: return no("NOT_FOUND", "The second dataset is not in the catalog.")
        refuses(first, other)?.let { return no("NOT_COMPARABLE", it) }
        val time = shared(first, other)
        val rows = catalog.records(firstId, time.first, time.last) ?: return no("NOT_READABLE", "The bars of ${first.instrument} cannot be read.")
        val beside = catalog.records(otherId, time.first, time.last) ?: return no("NOT_READABLE", "The bars of ${other.instrument} cannot be read.")
        val at = HashMap<Long, Int>(beside.size * 2)
        for (i in 0 until beside.size) at[beside.timestamp(i)] = i
        val found = (0 until rows.size).count { rows.timestamp(it) in at }
        if (rows.size == 0 || found * 20L < rows.size * 19L) return no("DIFFERENT_TIMES", "Only $found of ${rows.size} bars of ${first.instrument} have a bar of ${other.instrument} at the same time. At least 95 % are needed.")

        val futures = first.futuresDetail != null
        val lines = sequence {
            yield((HEAD + (if (futures) DatasetFuturesDetail.COLUMNS else emptyList()) + DatasetOther.COLUMNS).joinToString(",", postfix = "\n"))
            for (i in 0 until rows.size) {
                val j = at[rows.timestamp(i)]
                val values = (if (futures) VALUES + RecordTable.FUTURES else VALUES).map { rows.value(i, it) } + RecordTable.OTHERS.map { k -> j?.let { beside.value(it, OWN.getValue(k)) } }
                yield("${rows.timestamp(i)},${rows.availableAt(i) ?: ""}," + values.joinToString(",", postfix = "\n") { it?.toString().orEmpty() })
            }
        }.iterator()
        val text = SequenceInputStream(object : Enumeration<InputStream> {
            override fun hasMoreElements() = lines.hasNext()
            override fun nextElement(): InputStream = lines.next().byteInputStream()
        })
        return CsvDatasetImporter(catalog, nowMs).import(text, CsvImportRequest(
            instrument = first.instrument, assetClass = first.assetClass, venue = first.venue, source = first.source,
            licence = if (other.licence == DatasetLicence.UNKNOWN) other.licence else first.licence,
            licenceText = if (other.licenceText == first.licenceText) first.licenceText else "${first.licenceText} ${other.instrument}: ${other.licenceText}".trim(),
            timeframe = first.resolution.timeframe, volumeSemantics = first.volumeSemantics, timezoneOfSession = first.timezoneOfSession, isSynthetic = first.isSynthetic,
            instrumentType = first.instrumentType, sourceRevision = "side-by-side:$firstId+$otherId", corporateActionAdjustment = first.corporateActionAdjustment,
            sessionCalendar = first.sessionCalendar?.let { ExchangeCalendar.of(it) ?: return no("CALENDAR", "The session calendar of ${first.instrument} cannot be read.") },
            notes = listOfNotNull("The bars of ${other.instrument} from ${other.source} stand beside the ones of ${first.instrument}.",
                (rows.size - found).takeIf { it > 0 }?.let { "$it of ${rows.size} bars have no bar of ${other.instrument} at the same time." }),
            averageSpread = first.averageSpread, statesFutures = futures,
            other = DatasetOther(other.instrument, other.venue, otherId, firstId, found.toLong())))
    }

    private companion object {
        val HEAD = listOf("timestamp", "available_at", "open", "high", "low", "close", "volume", "turnover", "taker_buy_volume")
        val VALUES = listOf(RecordTable.OPEN, RecordTable.HIGH, RecordTable.LOW, RecordTable.CLOSE, RecordTable.VOLUME, RecordTable.TURNOVER, RecordTable.TAKER_BUY_VOLUME)
        val OWN = mapOf(RecordTable.OTHER_HIGH to RecordTable.HIGH, RecordTable.OTHER_LOW to RecordTable.LOW, RecordTable.OTHER_CLOSE to RecordTable.CLOSE)
    }
}
