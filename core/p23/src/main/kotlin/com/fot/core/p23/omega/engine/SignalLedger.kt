package com.fot.core.p23.omega.engine

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.quant.QuantMath
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.math.sqrt

@Serializable
enum class SignalEnd(val label: String) { TARGET("Target reached first"), STOP("Stop reached first"), TIME("Neither in time"), LOST("The bars after it are missing") }

/** One confirmed reading with a side. Everything but the end is written once and never changed. */
@Serializable
data class SignalRecord(
    val id: String, val symbol: String, val timeframe: String, val feedId: String, val synthetic: Boolean, val rules: String,
    val side: Direction,
    /** The close of the bar that made it. */
    val closedMs: Long, val price: Double, val stop: Double, val target: Double,
    val reasons: List<String>,
    /** When this phone found it. Much later than [closedMs] when the past was loaded. */
    val foundMs: Long,
    /** When an alert was sent, or null. */
    val alertedMs: Long? = null,
    val end: SignalEnd? = null, val endedMs: Long? = null,
    /** The result in units of the risk, from the open of the next bar, without costs. */
    val result: Double? = null,
    /** Earlier books used immediate publication. The bar close remains the event identity. */
    val publicationLagMs: Long = 0L,
) {
    val knownMs: Long get() = Math.addExact(closedMs, publicationLagMs)
}

@Serializable data class SignalBook(val signals: List<SignalRecord> = emptyList())

/** How finished signals went. A price without memory gives a mean of zero before costs. */
class SignalTrack(val finished: Int, val open: Int, val reached: Int, val mean: Double?, val t: Double?) {
    val words: String get() = when {
        finished < MIN -> "$finished finished. At least $MIN are needed to say anything."
        t!! > 1.96 -> "$finished finished, mean ${"%+.2f".format(java.util.Locale.ROOT, mean)} times the risk before costs. That is more than luck usually gives."
        else -> "$finished finished, mean ${"%+.2f".format(java.util.Locale.ROOT, mean)} times the risk before costs. That can be luck."
    }
    companion object { const val MIN = 30 }
}

/**
 * Confirmed signals, saved once. The same bar gives the same ID, so a restart, a reload or a second chart finds the
 * old record and sends nothing again. A signal of a bar that closed long ago is kept as history and gives no alert.
 */
class SignalLedger(file: File?, private val nowMs: () -> Long = System::currentTimeMillis) {
    private val store = file?.let { P23JsonStore(it, SignalBook.serializer()) }
    private var book = (store?.load() as? StoreLoadResult.Loaded)?.value ?: SignalBook()
    @Volatile var warning: String? = null; private set

    sealed interface Offer {
        /** [alert] is true at most once for each signal, and only after it was saved. */
        data class New(val record: SignalRecord, val alert: Boolean) : Offer
        data class Known(val record: SignalRecord) : Offer
        data object None : Offer
    }

    @Synchronized fun all(): List<SignalRecord> = book.signals

    /** [now] is the time at the exchange, when it is known better than from the clock of the phone. */
    @Synchronized fun offer(w: WorldState, barMs: Long, now: Long = nowMs()): Offer {
        val idea = w.idea ?: return Offer.None
        val target = idea.target ?: return Offer.None
        if (w.certainty != Certainty.CONFIRMED || w.verdict !in setOf(Verdict.BUY, Verdict.SELL)) return Offer.None
        if (w.publicationLagMs < 0 || w.closedMs > Long.MAX_VALUE - w.publicationLagMs) return Offer.None
        val published = w.closedMs + w.publicationLagMs
        if (published > w.asOfMs || idea.triggerMs > w.asOfMs || barMs <= 0) return Offer.None
        // Preserve the installed live IDs, but never let a demo occupy a live signal's key.
        val id = QuantMath.stableId(if (w.synthetic) "demo-sig" else "sig", w.feedId, w.symbol, w.timeframe, w.closedMs, idea.side, w.rules)
        book.signals.firstOrNull { it.id == id }?.let { return Offer.Known(it) }
        // While one runs, the next bar with the same side is the same signal.
        book.signals.lastOrNull { it.end == null && it.symbol == w.symbol && it.timeframe == w.timeframe && it.feedId == w.feedId &&
            it.synthetic == w.synthetic && it.rules == w.rules && it.side == idea.side && it.closedMs < w.closedMs }?.let { return Offer.Known(it) }
        val fresh = !w.synthetic && now - published in 0 until barMs
        val record = SignalRecord(id, w.symbol, w.timeframe, w.feedId, w.synthetic, w.rules, idea.side, w.closedMs, idea.entry, idea.stop, target, w.reasons.take(5), now, if (fresh) now else null, publicationLagMs = w.publicationLagMs)
        val saved = keep(book.signals + record)
        // Without the record a restart would send the alert again, so there is none.
        return Offer.New(if (saved) record else record.copy(alertedMs = null), fresh && saved)
    }

    /** Looks how open signals of this market ended. [closed] are finished bars. When one bar reached both prices, the stop counts. */
    @Synchronized fun settle(symbol: String, timeframe: String, feedId: String, closed: List<Candle>, barMs: Long): Int {
        var done = 0
        val next = book.signals.map { s ->
            if (s.end != null || s.symbol != symbol || s.timeframe != timeframe || s.feedId != feedId) return@map s
            val from = closed.binarySearchBy(s.knownMs) { it.openTimeEpochMs }.let { if (it < 0) -it - 1 else it }
            // The bars before the signal must be there, else the first ones after it may be missing.
            if (from == 0 && closed.isNotEmpty() && closed.first().openTimeEpochMs > s.knownMs) { done++; return@map s.copy(end = SignalEnd.LOST, endedMs = nowMs()) }
            val r = end(s, closed.subList(from, closed.size), barMs) ?: return@map s
            done++; r
        }
        if (done > 0) keep(next)
        return done
    }

    @Synchronized fun track(symbol: String? = null): SignalTrack = trackOf(book.signals.filter { (symbol == null || it.symbol == symbol) && !it.synthetic })

    @Synchronized fun clear(): Boolean = keep(emptyList())

    private fun keep(signals: List<SignalRecord>): Boolean {
        // Open signals stay, and of the finished ones the newest.
        val over = signals.size - MAX
        val next = SignalBook(if (over <= 0) signals else signals.filter { it.end != null }.take(over).mapTo(HashSet()) { it.id }.let { old -> signals.filterNot { it.id in old } })
        if (store != null && !store.save(next)) { warning = store.lastSaveWarning ?: "The signals could not be saved."; return false }
        warning = null
        book = next
        return true
    }

    companion object {
        const val MAX = 5_000
        const val MAX_BARS = 100

        /** The record with its end, or null while it runs. The entry is the open of the bar after the signal. */
        fun end(s: SignalRecord, after: List<Candle>, barMs: Long): SignalRecord? {
            val first = after.firstOrNull() ?: return null
            require(first.openTimeEpochMs >= s.knownMs) { "A fill cannot precede publication." }
            val long = s.side == Direction.LONG
            val entry = first.open
            val risk = if (long) entry - s.stop else s.stop - entry
            fun over(end: SignalEnd, at: Candle, price: Double) = s.copy(end = end, endedMs = at.openTimeEpochMs + barMs + s.publicationLagMs, result = if (risk > 0) (if (long) price - entry else entry - price) / risk else -1.0)
            if (risk <= 0) return over(SignalEnd.STOP, first, entry)
            for ((n, b) in after.withIndex()) {
                if (if (long) b.open <= s.stop else b.open >= s.stop) return over(SignalEnd.STOP, b, b.open)
                if (if (long) b.low <= s.stop else b.high >= s.stop) return over(SignalEnd.STOP, b, s.stop)
                if (if (long) b.high >= s.target else b.low <= s.target) return over(SignalEnd.TARGET, b, s.target)
                if (n + 1 >= MAX_BARS) return over(SignalEnd.TIME, b, b.close)
            }
            return null
        }

        fun trackOf(all: List<SignalRecord>): SignalTrack {
            val r = all.filter { it.result != null && it.end != SignalEnd.LOST }.map { it.result!! }
            val m = if (r.isEmpty()) null else r.average()
            val sd = if (r.size < 2) 0.0 else sqrt(r.sumOf { (it - m!!) * (it - m) } / (r.size - 1))
            return SignalTrack(r.size, all.count { it.end == null }, all.count { it.end == SignalEnd.TARGET }, m, if (r.size < SignalTrack.MIN) null else if (sd > 0) m!! / (sd / sqrt(r.size.toDouble())) else 0.0)
        }
    }
}
