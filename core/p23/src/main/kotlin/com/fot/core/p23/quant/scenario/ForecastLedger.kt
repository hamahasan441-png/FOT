package com.fot.core.p23.quant.scenario

import com.fot.core.model.Candle
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.math.abs

/** A forecast as it was made. Only its answer is added later, once. */
@Serializable
data class FiledForecast(
    val id: String,
    val author: String,
    val symbol: String,
    val timeframe: String,
    val feedId: String,
    val stepMs: Long,
    /** Open time of the last bar that was read. */
    val lastBarMs: Long,
    val ahead: Int,
    val from: Double,
    val up: Double,
    val down: Double,
    val said: ScenarioChances,
    val usual: ScenarioChances,
    /** What the model of FOT said to the same question. */
    val model: ScenarioChances,
    val modelVersion: String = ScenarioModel.VERSION,
    val reason: String = "",
    val filedAtMs: Long,
    val settledAtMs: Long = 0,
    /** Null while it is open, and for good when the bars do not say what came first. */
    val outcome: ScenarioOutcome? = null,
) {
    val open: Boolean get() = settledAtMs == 0L
    /** The end of the last bar that it is about, when no bar is missing. */
    val endsAtMs: Long get() = lastBarMs + stepMs * (ahead + 1)
    val question: ScenarioQuestion get() = ScenarioQuestion(from, up, down, ahead)
}

@Serializable
data class FollowedMarket(val symbol: String, val timeframe: String, val ahead: Int)

@Serializable
data class LedgerBook(val forecasts: List<FiledForecast> = emptyList(), val followed: List<FollowedMarket> = emptyList())

/** How the forecasts of one author came out. */
class TrackRecord(
    val author: String,
    val open: Int,
    val settled: Int,
    /** Settled forecasts whose bars did not say what came first. They are not judged. */
    val unclear: Int,
    /** Stretches of time without overlap. Forecasts of one stretch share their bars and markets move together, so each stretch is one case. */
    val stretches: Int,
    /** Mean penalty saved against the usual chances, and its t value. */
    val gain: Double,
    val t: Double,
    /** The same against the model of FOT. */
    val againstModel: Double,
    val againstModelT: Double,
    val misfit: Double,
    /** Whether what was said at 70 % came in 65 to 75 % of the cases, or null while there are too few cases. */
    val kept: Boolean?,
) {
    /** Later bars showed that these chances are worse than the usual ones or do not mean what they say. */
    val refuted: Boolean get() = kept == false || stretches >= ScenarioCheck.MIN_CASES && t < -1.645

    val verdict: String get() = when {
        stretches < ScenarioCheck.MIN_CASES -> "too few to judge: $stretches of ${ScenarioCheck.MIN_CASES} separate stretches of time"
        t > 1.645 -> "better than the usual chances"
        t < -1.645 -> "worse than the usual chances"
        else -> "no better than the usual chances"
    }
}

/**
 * Forecasts that were written down before their bars existed, with what came of them. A test on old bars can be read
 * again and again until something fits. This record cannot, so it is what an author, FOT or a model, is judged by.
 */
class ForecastLedger(file: File?, private val nowMs: () -> Long) {
    private val store = file?.let { P23JsonStore(it, LedgerBook.serializer(), 1, nowMs = nowMs) }
    private val lock = Any()
    private var loaded = store == null
    private var book = LedgerBook()
    @Volatile private var lost: String? = null
    @Volatile private var notKept: String? = null
    /** Why older forecasts are missing or the last one was not kept, or null. */
    val problem: String? get() = notKept ?: lost

    private fun book(): LedgerBook {
        if (!loaded) {
            loaded = true
            when (val r = store!!.load()) {
                is StoreLoadResult.Loaded -> book = r.value
                is StoreLoadResult.Empty -> Unit
                is StoreLoadResult.Corrupt -> lost = "The record of forecasts could not be read: ${r.message}"
            }
        }
        return book
    }

    /** False when the change could not be kept. Then nothing changes. */
    private fun keep(next: LedgerBook): Boolean {
        if (store != null && !store.save(next)) { notKept = store.lastSaveWarning; return false }
        notKept = null
        book = next
        return true
    }

    fun all(): List<FiledForecast> = synchronized(lock) { book().forecasts }
    fun followed(): List<FollowedMarket> = synchronized(lock) { book().followed }

    fun follow(market: FollowedMarket): Boolean = synchronized(lock) {
        keep(book().copy(followed = book().followed.filterNot { it.symbol == market.symbol && it.timeframe == market.timeframe } + market))
    }

    fun unfollow(symbol: String, timeframe: String): Boolean = synchronized(lock) {
        keep(book().copy(followed = book().followed.filterNot { it.symbol == symbol && it.timeframe == timeframe }))
    }

    /** Files one forecast for an author, a bar and a time ahead. A second one is refused, so nobody can improve on the first. */
    fun file(author: String, symbol: String, timeframe: String, feedId: String, stepMs: Long, reading: ScenarioReading, said: ScenarioChances, reason: String): FiledForecast? = synchronized(lock) {
        val q = reading.question
        val id = "fc-" + Hashing.sha256("$author|$feedId|$symbol|$timeframe|${reading.lastBarMs}|${q.ahead}").take(16)
        if (book().forecasts.any { it.id == id }) return null
        val new = FiledForecast(id, author, symbol, timeframe, feedId, stepMs, reading.lastBarMs, q.ahead, q.from, q.up, q.down, said, reading.usual, reading.chances, reason = reason.take(MAX_REASON), filedAtMs = nowMs())
        if (keep(book().copy(forecasts = trimmed(book().forecasts + new)))) new else null
    }

    /** Open forecasts go last, because without their answer the record would lie. */
    private fun trimmed(list: List<FiledForecast>): List<FiledForecast> {
        var over = list.size - MAX_KEPT
        return if (over <= 0) list else list.filterNot { !it.open && over-- > 0 }.takeLast(MAX_KEPT)
    }

    /** Forecasts whose time is over and that have no answer yet. */
    fun due(): List<FiledForecast> = nowMs().let { now -> all().filter { it.open && it.endsAtMs <= now } }

    /** Answers the open forecasts of one market from its [closed] bars. Returns how many got an answer. */
    fun settle(symbol: String, timeframe: String, feedId: String, closed: List<Candle>): Int = synchronized(lock) {
        var count = 0
        val next = book().forecasts.map { f ->
            if (!f.open || f.symbol != symbol || f.timeframe != timeframe || f.feedId != feedId) return@map f
            val at = closed.binarySearchBy(f.lastBarMs) { it.openTimeEpochMs }
            if (at < 0) return@map f
            // Another price for the same bar is another history. Such a question has no answer here.
            val same = abs(closed[at].close / f.from - 1) < 1e-9
            val answer = if (same) f.question.answer(closed.subList(at + 1, closed.size)) ?: return@map f else ScenarioQuestion.Answer(null, 0)
            count++
            f.copy(outcome = answer.outcome, settledAtMs = nowMs())
        }
        if (count > 0 && keep(book().copy(forecasts = next))) count else 0
    }

    fun tracks(): List<TrackRecord> = all().groupBy { it.author }.map { (author, list) -> track(author, list) }.sortedWith(compareBy({ it.author != FOT }, { it.author }))

    private fun track(author: String, list: List<FiledForecast>): TrackRecord {
        val done = list.filter { it.outcome != null }.sortedBy { it.lastBarMs }
        val stretches = ArrayList<MutableList<FiledForecast>>()
        var end = Long.MIN_VALUE
        for (f in done) {
            if (f.lastBarMs + f.stepMs >= end) { stretches += mutableListOf(f); end = f.endsAtMs } else stretches.last() += f
        }
        fun saved(against: (FiledForecast) -> ScenarioChances) = stretches.map { s -> s.map { against(it).loss(it.outcome!!) - it.said.loss(it.outcome) }.average() }
        val gains = saved { it.usual }
        val model = saved { it.model }
        val check = ScenarioModel.check(done.map { ScenarioModel.Case(it.said, it.usual, it.outcome!!) }, 0)
        return TrackRecord(author, list.count { it.open }, list.count { !it.open }, list.count { !it.open && it.outcome == null }, stretches.size,
            if (gains.isEmpty()) 0.0 else gains.average(), ScenarioModel.tValue(gains), if (model.isEmpty()) 0.0 else model.average(), ScenarioModel.tValue(model), check.misfit, if (stretches.size < ReliabilityBin.ENOUGH) null else check.kept)
    }

    companion object {
        /** The author name of the model of the app. */
        const val FOT = "FOT"
        const val MAX_KEPT = 2_000
        const val MAX_REASON = 300
    }
}
