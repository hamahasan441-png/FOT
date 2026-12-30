package com.fot.core.p23.marketdata.news

import com.fot.core.p23.omega.engine.ScheduledNews
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.Locale

/** One announcement whose time is known before. Without a currency it counts for every market. */
@Serializable
data class NewsEvent(val atMs: Long, val title: String, val currency: String = "")

@Serializable
data class NewsBook(
    val events: List<NewsEvent> = emptyList(),
    /** Since when the list is kept. Before it nobody knows what is missing. */
    val sinceMs: Long = 0,
)

/**
 * The announcements that the owner wrote down or read from a file. FOT has no licensed calendar and never invents one, so
 * outside of the time that the list covers the answer is "unknown", never "no news".
 */
class NewsList(file: File?, private val nowMs: () -> Long) {
    /** Historical notices are never inferred from the owner's undated manual reminders. */
    val history = EconomicCalendar(file?.let { File(it.parentFile, EconomicCalendar.FILE_NAME) }, nowMs)
    private val store = file?.let { P23JsonStore(it, NewsBook.serializer()) }
    @Volatile private var book: NewsBook = (store?.load() as? StoreLoadResult.Loaded)?.value ?: NewsBook()
    val events: List<NewsEvent> get() = book.events

    /** What came of a file or of a line: how many are new, and which lines were not understood. */
    data class Taken(val added: Int, val refused: List<String>, val problem: String? = null)

    /** Null when the list says nothing about [asOfMs]. An empty list means that no listed announcement is near. */
    fun near(symbol: String, asOfMs: Long): List<ScheduledNews>? {
        val b = book
        val last = b.events.lastOrNull() ?: return null
        if (asOfMs < minOf(b.sinceMs, b.events.first().atMs) || asOfMs > last.atMs + AFTER_MS) return null
        val currencies = currenciesOf(symbol)
        return b.events.filter { it.atMs in asOfMs - NEAR_MS..asOfMs + NEAR_MS && (it.currency.isEmpty() || currencies.isEmpty() || it.currency in currencies) }
            .map { ScheduledNews(it.atMs, it.title, if (it.currency.isEmpty()) "your list" else "your list, ${it.currency}") }
    }

    fun add(time: String, currency: String, title: String): Taken = event(time, currency, title).fold({ take(listOf(it), emptyList()) }, { Taken(0, emptyList(), it.message) })

    /** Lines of `time,currency,title`. A first line with these names is left out. */
    fun read(input: InputStream): Taken {
        val bytes = input.use { it.readNBytesUpTo(MAX_BYTES + 1) }
        if (bytes.size > MAX_BYTES) return Taken(0, emptyList(), "The file is larger than ${MAX_BYTES / 1_000_000} MB.")
        val refused = ArrayList<String>()
        val found = ArrayList<NewsEvent>()
        String(bytes, Charsets.UTF_8).removePrefix("\uFEFF").lineSequence().forEachIndexed { i, line ->
            if (line.isBlank() || i == 0 && line.trim().startsWith("time", ignoreCase = true)) return@forEachIndexed
            val parts = line.split(',', limit = 3)
            val made = if (parts.size < 3) Result.failure(IllegalArgumentException("It needs time,currency,title.")) else event(parts[0], parts[1], parts[2])
            made.fold({ found += it }, { refused += "Line ${i + 1}: ${it.message}" })
        }
        return take(found, refused)
    }

    fun remove(event: NewsEvent): Boolean = save(book.copy(events = book.events - event))
    fun clear(): Boolean = save(NewsBook())

    private fun event(time: String, currency: String, title: String): Result<NewsEvent> = runCatching {
        val at = requireNotNull(timeOf(time)) { "The time is not like 2026-12-31 13:30 (UTC) or 2026-12-31T13:30+01:00." }
        val money = currency.trim().trim('"').uppercase(Locale.ROOT)
        require(money.isEmpty() || money.length == 3 && money.all { it in 'A'..'Z' }) { "The currency is a code of three letters, such as USD, or empty." }
        val text = title.trim().trim('"').filter { !it.isISOControl() }.trim().take(MAX_TITLE)
        require(text.isNotEmpty()) { "The name of the announcement is missing." }
        NewsEvent(at, text, money)
    }

    private fun take(more: List<NewsEvent>, refused: List<String>): Taken {
        val old = book
        val all = (old.events + more).distinct().sortedWith(compareBy({ it.atMs }, { it.currency }, { it.title }))
        if (all.size > MAX_EVENTS) return Taken(0, refused, "The list can hold $MAX_EVENTS announcements. Delete it before you read another one.")
        val added = all.size - old.events.size
        if (added > 0 && !save(NewsBook(all, if (old.events.isEmpty()) nowMs() else old.sinceMs))) return Taken(0, refused, "The list could not be saved.")
        return Taken(added, refused)
    }

    private fun save(next: NewsBook): Boolean {
        if (store?.save(next) == false) return false
        book = next
        return true
    }

    private fun InputStream.readNBytesUpTo(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        while (out.size() < most) { val n = read(buffer, 0, minOf(buffer.size, most - out.size())); if (n < 0) break; out.write(buffer, 0, n) }
        return out.toByteArray()
    }

    companion object {
        const val FILE_NAME = "news.json"
        const val MAX_EVENTS = 5_000
        const val MAX_BYTES = 2_000_000
        const val MAX_TITLE = 120
        private const val NEAR_MS = 86_400_000L
        private const val AFTER_MS = 15 * 60_000L
        private val CODES = setOf("USD", "EUR", "GBP", "JPY", "CHF", "AUD", "CAD", "NZD", "CNY", "CNH", "SEK", "NOK", "DKK", "SGD", "HKD", "MXN", "ZAR", "TRY", "PLN", "HUF", "CZK", "BRL", "INR", "KRW")

        /** Whose announcements move [symbol]. Empty when the name does not say it. Coins in dollars follow the dollar. */
        fun currenciesOf(symbol: String): Set<String> {
            val name = symbol.substringAfterLast(':').uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }.replace("USDT", "USD").replace("USDC", "USD")
            return listOf(name.take(3), name.takeLast(3)).filterTo(LinkedHashSet()) { it in CODES }
        }

        /** Without an offset the time is UTC. */
        fun timeOf(text: String): Long? {
            val t = text.trim().trim('"').replace(' ', 'T')
            return try {
                when {
                    t.endsWith("Z", ignoreCase = true) -> Instant.parse(t.uppercase(Locale.ROOT).let { if (it.count { c -> c == ':' } == 1) it.dropLast(1) + ":00Z" else it })
                    OFFSET.containsMatchIn(t) -> OffsetDateTime.parse(t).toInstant()
                    else -> LocalDateTime.parse(t).toInstant(ZoneOffset.UTC)
                }.toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
        }

        private val OFFSET = Regex("T.*[+-]\\d\\d:\\d\\d$")
    }
}
