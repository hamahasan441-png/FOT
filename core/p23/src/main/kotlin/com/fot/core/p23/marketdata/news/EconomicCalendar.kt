package com.fot.core.p23.marketdata.news

import com.fot.core.p23.common.Hashing
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
enum class ReleaseKind { CPI, EMPLOYMENT, FOMC }

@Serializable
enum class ReleaseStatus { SCHEDULED, CANCELLED }

/** [publishedMs] is when this schedule version was published. No release values are imported. */
@Serializable
data class ReleaseNotice(
    val id: String, val kind: ReleaseKind, val revision: Int, val zone: String,
    val eventMs: Long, val publishedMs: Long, val knownMs: Long,
    val source: String, val status: ReleaseStatus,
)

@Serializable
data class CalendarEdition(
    val digest: String, val rows: Int, val bytes: Int, val fileHash: String, val importedMs: Long,
)

@Serializable
private data class History(
    val schema: Int = 1, val notices: List<ReleaseNotice> = emptyList(),
    val editions: List<CalendarEdition> = emptyList(),
)

/** Index by scheduled time for bounded queries. Select the known revision *before* testing proximity.
 * In particular, a later revision may move a release out of the window, or cancel it altogether.
 */
class CalendarSnapshot internal constructor(val edition: CalendarEdition, notices: List<ReleaseNotice>) {
    private val byEvent = notices.sortedBy { it.eventMs }
    private val byId = notices.groupBy { it.id }

    fun asOf(id: String, decisionMs: Long): ReleaseNotice? =
        byId[id]?.lastOrNull { it.knownMs <= decisionMs && it.publishedMs <= decisionMs }

    /** Empty means unknown. A sparse owner file can never certify an event-free window. */
    fun near(decisionMs: Long): List<ReleaseNotice> {
        val from = decisionMs - 15 * 60_000L
        val until = decisionMs + 30 * 60_000L
        var low = 0
        var high = byEvent.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (byEvent[mid].eventMs < from) low = mid + 1 else high = mid
        }
        return buildList {
            while (low < byEvent.size && byEvent[low].eventMs <= until) {
                val n = byEvent[low++]
                if (n.status == ReleaseStatus.SCHEDULED && asOf(n.id, decisionMs) == n) add(n)
            }
        }
    }
}

/**
 * Revision history within Scheduled news. Separate from undated manual reminders so a reminder
 * entered today cannot become a historical signal. A study pins an immutable prefix of this log.
 */
class EconomicCalendar(private val file: File?, private val nowMs: () -> Long) {
    private val store = file?.let { P23JsonStore(it, History.serializer(), nowMs = nowMs) }
    private var memory = History()
    private val lock = if (file == null) Any() else locks[file.absolutePath.hashCode() and 15]

    data class Imported(val edition: CalendarEdition, val added: Int)

    /** Run on the news worker. Validate the whole import before a single atomic append. */
    fun importCsv(input: InputStream): Imported {
        val raw = input.use { stream ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                require(n > 0 && n <= NewsList.MAX_BYTES - bytes.size()) { "Calendar exceeds the byte limit or cannot be read." }
                bytes.write(buffer, 0, n)
            }
            bytes.toByteArray()
        }
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(raw)).toString().removePrefix("\uFEFF")
        val lines = text.lineSequence().iterator()
        require(lines.hasNext() && lines.next() == HEADER) { "Expected the FOT calendar v1 header." }
        val staged = ArrayList<ReleaseNotice>()
        var number = 1
        for (line in lines) {
            number++
            if (line.isBlank()) continue
            require(staged.size < NewsList.MAX_EVENTS && line.length <= 640) { "Calendar has too many rows or an oversized line." }
            staged += try { parse(line) } catch (_: Exception) {
                throw IllegalArgumentException("Invalid calendar line $number. Check offsets, timezone, publication, known-at and revision.")
            }
        }
        require(staged.isNotEmpty()) { "Calendar has no events." }
        return synchronized(lock) {
            val previous = read()
            val keys = previous.notices.associateBy { it.id to it.revision }.toMutableMap()
            val added = staged.sortedWith(compareBy({ it.id }, { it.revision })).filter { notice ->
                val key = notice.id to notice.revision
                val old = keys.put(key, notice)
                require(old == null || old == notice) { "A stored revision cannot be changed. Append the next revision." }
                old == null
            }
            if (added.isEmpty()) return@synchronized Imported(previous.editions.last(), 0)
            val all = previous.notices + added
            validate(all)
            val edition = CalendarEdition(fingerprint(all), all.size, raw.size, Hashing.sha256(raw), nowMs())
            val next = History(notices = all, editions = previous.editions + edition)
            check(store?.save(next) != false) { "Calendar could not be saved. Prior versions are retained." }
            memory = next
            Imported(edition, added.size)
        }
    }

    /** No implicit fallback to another edition on a missing or damaged file. */
    fun snapshot(digest: String? = null): CalendarSnapshot? = synchronized(lock) {
        val h = read()
        val e = (if (digest == null) h.editions.lastOrNull() else h.editions.firstOrNull { it.digest == digest })
            ?: return@synchronized null
        val notices = h.notices.take(e.rows)
        check(e.digest == fingerprint(notices)) { "The calendar version could not be verified." }
        CalendarSnapshot(e, notices)
    }

    private fun read(): History {
        val result = store?.load() ?: return memory
        if (result is StoreLoadResult.Empty && !result.hadFiles && !damage()) return History()
        check(result is StoreLoadResult.Loaded && !result.recoveredFromBackup) { "Calendar history is unavailable. Check the original file." }
        return result.value.also { h ->
            check(h.schema == 1 && h.notices.isNotEmpty() && h.editions.lastOrNull()?.rows == h.notices.size &&
                h.editions.zipWithNext().all { (a, b) -> a.rows > 0 && a.rows < b.rows } &&
                h.editions.last().digest == fingerprint(h.notices)) { "Calendar history is inconsistent." }
            validate(h.notices)
        }
    }

    private fun damage(): Boolean = file?.let { f ->
        File(f.parentFile, "quarantine").listFiles()?.any { it.name.startsWith("${f.name}.corrupt-") } == true
    } ?: false

    companion object {
        const val FILE_NAME = "news-revisions.json"
        const val HEADER = "version,id,kind,revision,timezone,event,published,known_at,source,status"
        private val locks = Array(16) { Any() }
        private val identifier = Regex("[A-Za-z0-9._-]{1,72}")

        private fun fingerprint(rows: List<ReleaseNotice>): String =
            Hashing.sha256(Json.encodeToString(ListSerializer(ReleaseNotice.serializer()), rows))

        private fun parse(line: String): ReleaseNotice {
            val f = line.split(',').map(String::trim)
            require(f.size == 10 && f[0] == "1" && identifier.matches(f[1]))
            val zone = ZoneId.of(f[4])
            require(zone.id == "UTC" || '/' in zone.id)
            fun timestamp(i: Int, local: Boolean = false): Long {
                val dt = OffsetDateTime.parse(f[i])
                require(dt.year in 1900..2200 && dt.nano % 1_000_000 == 0)
                if (local) require(zone.rules.isValidOffset(dt.toLocalDateTime(), dt.offset))
                return dt.toInstant().toEpochMilli()
            }
            return ReleaseNotice(f[1], ReleaseKind.valueOf(f[2]), f[3].toInt(), zone.id, timestamp(5, true),
                timestamp(6), timestamp(7), f[8], ReleaseStatus.valueOf(f[9]))
        }

        private fun validate(records: List<ReleaseNotice>) {
            require(records.size in 1..NewsList.MAX_EVENTS) { "Calendar history is full." }
            val last = mutableMapOf<String, ReleaseNotice>()
            for (r in records) {
                val prev = last.put(r.id, r)
                require(identifier.matches(r.id) && r.source.length in 1..160 && r.source.none { it.isISOControl() } &&
                    r.source.first() !in "=+@-" && r.publishedMs <= r.knownMs &&
                    r.revision == (prev?.revision ?: 0) + 1 &&
                    (if (prev == null) r.status == ReleaseStatus.SCHEDULED else
                        prev.kind == r.kind && prev.zone == r.zone && prev.knownMs < r.knownMs && prev.publishedMs <= r.publishedMs)) {
                    "Calendar needs a source, valid known-at times and contiguous, ordered revisions."
                }
            }
        }
    }
}
