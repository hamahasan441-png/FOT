package com.fot.core.p23.omega.snrz

import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File

@Serializable data class SnrzBook(val signals: List<SnrzSignal> = emptyList())

/**
 * Every signal of the live markets, saved once and kept. Only its way to the end is added later. The bars that are loaded move
 * on with the time, and a reading that begins at another bar can see the past a little differently, so what was once written is
 * never replaced and nothing is put in before it. The same bar gives the same ID, so nothing is told twice.
 *
 * A signal that was found within [lateMs] carries the time of its alert. An older one is kept without it: nobody could have
 * traded it, and it is not counted among the signals of this phone.
 */
class SnrzLedger(file: File?, private val nowMs: () -> Long = System::currentTimeMillis) {
    private val store = file?.let { P23JsonStore(it, SnrzBook.serializer()) }
    private var book = (store?.load() as? StoreLoadResult.Loaded)?.value ?: SnrzBook()
    @Volatile var warning: String? = null; private set

    @Synchronized fun all(): List<SnrzSignal> = book.signals

    /** Saves the new signals of a live market and gives back those whose alert is due. Each one is given back at most once, after it was saved. */
    @Synchronized fun offer(report: SnrzReport): List<SnrzSignal> {
        if (report.synthetic) return emptyList()
        val mine = book.signals.filter { it.symbol == report.symbol && it.feedId == report.feedId }
        val new = report.routes.values.flatMap { view ->
            var last = mine.filter { it.route == view.route }.maxByOrNull { it.closedMs }
            view.signals.filter { s ->
                // One plan at a time for each pair, also when the one before was found by another reading.
                (last?.let { s.closedMs > it.closedMs && s.closedMs >= (it.endedMs ?: Long.MAX_VALUE) } ?: true).also { if (it) last = s }
            }
        }.map { s -> if (s.end == null && report.asOfMs - s.closedMs in 0..lateMs(s.route)) s.copy(alertedMs = nowMs()) else s }.sortedBy { it.closedMs }
        return if (new.isNotEmpty() && keep(book.signals + new)) new.filter { it.alertedMs != null } else emptyList()
    }

    /** Follows the open signals of a market with its finished bars. */
    @Synchronized fun settle(input: SnrzInput) {
        fun open(s: SnrzSignal) = s.end == null && s.symbol == input.symbol && s.feedId == input.feedId
        if (book.signals.none(::open)) return
        val next = book.signals.map { s -> if (!open(s)) s else input.bars[s.route.confirm]?.let { SnrzWalk.follow(s, it, s.route.confirm.ms, nowMs()) } ?: s }
        if (next != book.signals) keep(next)
    }

    @Synchronized fun clear(): Boolean = keep(emptyList())

    private fun keep(signals: List<SnrzSignal>): Boolean {
        val over = signals.size - MAX
        val next = SnrzBook(if (over <= 0) signals else signals.filter { it.end != null }.take(over).mapTo(HashSet()) { it.id }.let { old -> signals.filterNot { it.id in old } })
        if (store != null && !store.save(next)) { warning = store.lastSaveWarning ?: "The signals of SNRZ could not be saved."; return false }
        warning = null
        book = next
        return true
    }

    companion object {
        const val MAX = 3_000
        /** Android wakes a closed app every 15 minutes at most, so a signal on 5 minutes may be that old. */
        fun lateMs(route: SnrzRoute): Long = maxOf(route.confirm.ms, 20 * 60_000L)
    }
}
