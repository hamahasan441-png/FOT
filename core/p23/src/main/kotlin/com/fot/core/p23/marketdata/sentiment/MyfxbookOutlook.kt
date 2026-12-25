package com.fot.core.p23.marketdata.sentiment

import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.events.EventHead
import com.fot.core.p23.marketdata.events.SentimentSnapshot
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchRequest
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs

/** Where the session of the site is kept. The phone encrypts it. */
interface SessionKeeper {
    fun read(): String?
    fun save(session: String): Boolean
    fun clear(): Boolean
}

/** How the members of the site stood in one market when this phone asked. */
@Serializable
data class CrowdRecord(val atMs: Long, val longPct: Double, val longLots: Double? = null, val shortLots: Double? = null, val positions: Long? = null)

@Serializable
data class CrowdBook(val lastAskedMs: Long = 0, val markets: Map<String, List<CrowdRecord>> = emptyMap())

/**
 * How the members of Myfxbook stand, from the documented interface of the site (https://www.myfxbook.com/api) with the
 * owner's own free account. The site wants the email and the password in the address of one encrypted request. They are
 * sent once and never kept. Only the session that comes back is kept, encrypted, until the owner signs out.
 *
 * The answer names no time, so a value counts from the moment when this phone had it. The site gives no history: what
 * lies behind is only what this phone asked for itself. The members of one site are not the market.
 */
class MyfxbookOutlook(
    file: File?, transport: () -> DownloadTransport, private val keeper: SessionKeeper,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val transport by lazy(transport)
    private val store = file?.let { P23JsonStore(it, CrowdBook.serializer()) }
    private val requests = Any()
    @Volatile private var pauseUntilMs = 0L
    /** Markets that the last answers did not have. */
    @Volatile private var absent: Set<String> = emptySet()
    @Volatile var book: CrowdBook = (store?.load() as? StoreLoadResult.Loaded)?.value ?: CrowdBook()
        private set

    /** Null when it worked, or else what went wrong. */
    fun signIn(email: String, password: String): String? = synchronized(requests) {
        val answer = when (val got = ask("login", "email" to email, "password" to password)) {
            is Got.Problem -> return got.said
            is Got.Answer -> got.json
        }
        val session = (answer["session"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        when {
            session.length !in 8..512 || session.any { it.code !in 33..126 } -> "Myfxbook answered without a session."
            !keeper.save(session) -> "The session could not be saved safely on this phone."
            else -> null
        }
    }

    /** The session ends on this phone in any case. What the phone had asked for stays. */
    fun signOut(): String? = synchronized(requests) {
        val session = keeper.read()
        if (!keeper.clear()) return "The session could not be deleted."
        if (session != null && ask("logout", "session" to session) is Got.Problem) "Signed out on this phone. Myfxbook could not be told." else null
    }

    val signedIn: Boolean get() = keeper.read() != null
    /** The free plan allows 100 requests a day. */
    val due: Boolean get() = nowMs().let { it >= pauseUntilMs && it - book.lastAskedMs !in 0 until EVERY_MS }

    /** True when it is time to ask again, and the site has numbers for [symbol] as far as is known. */
    fun wants(symbol: String): Boolean = due && symbol !in absent

    /** Asks for all markets in one request and keeps the one of [symbol]. Null when it worked. Never call it on the main thread. */
    fun load(symbol: String): String? = synchronized(requests) {
        val session = keeper.read() ?: return "Sign in to Myfxbook first."
        if (!due) return "Myfxbook allows 100 requests a day, so FOT asks at most every ${EVERY_MS / 60_000} minutes."
        // It counts before it is sent, also when no answer comes.
        if (!keep(book.copy(lastAskedMs = nowMs()))) return "The request was not sent, because the phone could not note it."
        val answer = when (val got = ask("get-community-outlook", "session" to session)) {
            is Got.Problem -> { if (got.sessionEnded) keeper.clear(); return got.said }
            is Got.Answer -> got.json
        }
        val all = parse(answer, nowMs()) ?: return "The answer of Myfxbook could not be read."
        val name = nameIn(all.keys, symbol) ?: return "Myfxbook has no numbers for $symbol.".also { absent = absent + symbol }
        val before = book.markets[name].orEmpty()
        // A long list has one value an hour. The newest is always there.
        val kept = if (before.size >= 2 && before.last().atMs - before[before.size - 2].atMs < HOUR_MS) before.dropLast(1) else before
        val markets = (book.markets - name) + (name to (kept + all.getValue(name)).takeLast(MAX_RECORDS))
        return if (keep(book.copy(markets = markets.entries.toList().takeLast(MAX_MARKETS).associate { it.toPair() }))) null else "The numbers could not be saved."
    }

    /** What the phone knew at [asOfMs]. Empty when the newest value is older than [OLD_MS] then, because a crowd of yesterday says nothing about now. */
    fun known(symbol: String, asOfMs: Long = nowMs()): List<SentimentSnapshot> {
        val name = nameIn(book.markets.keys, symbol) ?: return emptyList()
        val until = book.markets.getValue(name).filter { it.atMs <= asOfMs }
        if (asOfMs - (until.lastOrNull()?.atMs ?: return emptyList()) > OLD_MS) return emptyList()
        return until.map { r ->
            val from = DataProvenance("myfxbook", "community-outlook", name, API, "Account of the owner", r.atMs)
            SentimentSnapshot(EventHead("Myfxbook", "Members of the site", symbol, r.atMs, r.atMs, provenance = from), r.atMs, r.longPct, 100 - r.longPct, r.longLots, r.shortLots, r.positions)
        }
    }

    fun forget(): Boolean = synchronized(requests) { keep(CrowdBook(lastAskedMs = book.lastAskedMs)) }

    private fun keep(next: CrowdBook): Boolean { if (store?.save(next) == false) return false; book = next; return true }

    private sealed interface Got {
        class Answer(val json: JsonObject) : Got
        class Problem(val said: String, val sessionEnded: Boolean = false) : Got
    }

    /** No text here names the address, because it holds the password or the session. */
    private fun ask(method: String, vararg values: Pair<String, String>): Got = try {
        val query = values.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }
        transport.execute(FetchRequest("$API/$method.json?$query")).use { r ->
            if (r.status == 429) pauseUntilMs = nowMs() + HOUR_MS
            val json = if (r.status == 200) text(r.body)?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } else null
            val refused = (json?.get("error") as? JsonPrimitive)?.booleanOrNull
            when {
                r.status == 429 -> Got.Problem("Myfxbook asked for a pause. FOT waits one hour.")
                r.status == 403 -> Got.Problem("Myfxbook refused the request (HTTP 403). It may have asked for a check that only a browser can pass. FOT does not go around that.")
                r.status != 200 -> Got.Problem("Myfxbook refused the request (HTTP ${r.status}).")
                json == null || refused == null -> Got.Problem("The answer of Myfxbook could not be read.")
                refused -> {
                    val why = ((json["message"] as? JsonPrimitive)?.contentOrNull ?: "").filter { !it.isISOControl() }.trim().take(120)
                    val ended = method != "login" && "session" in why.lowercase(Locale.ROOT)
                    Got.Problem(if (ended) "Myfxbook ended the session. Sign in again." else "Myfxbook said: ${why.ifEmpty { "no reason" }}", ended)
                }
                else -> Got.Answer(json)
            }
        }
    } catch (_: IOException) {
        Got.Problem("Myfxbook could not be reached. Check the internet connection.")
    }

    private fun text(body: java.io.InputStream): String? {
        val out = ByteArrayOutputStream(); val buffer = ByteArray(8_192)
        while (true) { val n = body.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > MAX_BYTES) return null }
        return out.toString("UTF-8")
    }

    companion object {
        const val FILE_NAME = "myfxbook.json"
        const val API = "https://www.myfxbook.com/api"
        const val EVERY_MS = 15 * 60_000L
        const val OLD_MS = 6 * 3_600_000L
        const val MAX_RECORDS = 500
        const val MAX_MARKETS = 12
        private const val HOUR_MS = 3_600_000L
        private const val MAX_BYTES = 2_000_000

        /**
         * One value for each market. The shares are shares of the lots, so they are calculated from the lots, which are more
         * exact. A market whose numbers contradict each other is left out. Null when the answer has another form.
         */
        internal fun parse(answer: JsonObject, atMs: Long): Map<String, CrowdRecord>? = runCatching {
            answer.getValue("symbols").jsonArray.mapNotNull { row ->
                val o = row as? JsonObject ?: return@mapNotNull null
                fun number(name: String) = (o[name] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 }
                val name = (o["name"] as? JsonPrimitive)?.contentOrNull?.uppercase(Locale.ROOT)?.filter { it.isLetterOrDigit() }?.takeIf { it.length in 3..20 } ?: return@mapNotNull null
                val long = number("longPercentage") ?: return@mapNotNull null
                val short = number("shortPercentage") ?: return@mapNotNull null
                // Whole numbers that the site cuts off, so both together can be 99.
                if (long + short !in 98.0..101.0) return@mapNotNull null
                val longLots = number("longVolume"); val shortLots = number("shortVolume")
                val exact = if (longLots != null && shortLots != null && longLots + shortLots > 0) 100 * longLots / (longLots + shortLots) else null
                if (exact != null && abs(exact - long) > 1.5) return@mapNotNull null
                val count = number("longPositions")?.let { l -> number("shortPositions")?.let { s -> (l + s).toLong() } }
                name to CrowdRecord(atMs, exact ?: (100 * long / (long + short)), longLots, shortLots, count)
            }.toMap()
        }.getOrNull()

        /** The site calls the dollar coins of an exchange USD, and some brokers put a letter behind the name. */
        internal fun nameIn(names: Set<String>, symbol: String): String? {
            val name = symbol.substringAfterLast(':').uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }
            val dollars = name.removeSuffix("USDT").removeSuffix("USDC").let { if (it != name) it + "USD" else name }
            return (listOf(name, dollars) + if (name.length == 7) listOf(name.dropLast(1)) else emptyList()).firstOrNull { it in names }
        }
    }
}
