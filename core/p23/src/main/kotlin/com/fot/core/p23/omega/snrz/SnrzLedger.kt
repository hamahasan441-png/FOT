package com.fot.core.p23.omega.snrz

import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File

@Serializable data class SnrzBook(val signals: List<SnrzSignal> = emptyList())

/**
 * The signals that this phone found in time, saved once. The same bar gives the same ID, so a restart or a second look sends
 * nothing again. A signal that is older than [lateMs] is only drawn: nobody could have traded it.
 */
class SnrzLedger(file: File?, private val nowMs: () -> Long = System::currentTimeMillis) {
    private val store = file?.let { P23JsonStore(it, SnrzBook.serializer()) }
    private var book = (store?.load() as? StoreLoadResult.Loaded)?.value ?: SnrzBook()
    @Volatile var warning: String? = null; private set

    @Synchronized fun all(): List<SnrzSignal> = book.signals

    /** Saves the new signals of a live market and gives back those whose alert is due. Each one is given back at most once, after it was saved. */
    @Synchronized fun offer(report: SnrzReport): List<SnrzSignal> {
        if (report.synthetic) return emptyList()
        val known = book.signals.mapTo(HashSet()) { it.id }
        val new = report.signals.filter { it.id !in known && it.end == null && report.asOfMs - it.closedMs in 0..lateMs(it.route) }.map { it.copy(alertedMs = nowMs()) }
        return if (new.isNotEmpty() && keep(book.signals + new)) new else emptyList()
    }

    /** Follows the open signals of a market with its finished bars. */
    @Synchronized fun settle(input: SnrzInput) {
        fun open(s: SnrzSignal) = s.end == null && s.symbol == input.symbol && s.feedId == input.feedId
        if (book.signals.none(::open)) return
        val next = book.signals.map { s -> if (!open(s)) s else input.bars[s.route.confirm]?.let { SnrzWalk.follow(s, it, s.route.confirm.ms, nowMs()) } ?: s }
        if (next != book.signals) keep(next)
    }

    @Synchronized fun track(costPct: Double? = null): SnrzTrack = SnrzTrack.of(book.signals.filter { !it.synthetic }, costPct)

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
