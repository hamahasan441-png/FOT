package com.fot.core.p23.marketdata.events

import java.util.TreeMap

/**
 * Puts the events of ONE numbered stream in order. An event that comes twice is dropped, one that comes early waits
 * for the missing ones, and when these do not come in time the next event says that some are missing. Nothing is
 * filled in. The waiting room is bounded: when it is full, the hole is declared at once.
 *
 * [dense] means that the numbers of the source have no holes by themselves. Not thread-safe.
 */
class FeedGate(private val dense: Boolean = true, private val room: Int = 256, private val holdMs: Long = 1_000L) {
    private class Held(val event: FeedEvent, val sinceMs: Long)

    private val held = TreeMap<Long, Held>()
    private var last: Long? = null
    private var newestMs = Long.MIN_VALUE

    var passed = 0L; private set
    var duplicates = 0L; private set
    var holes = 0L; private set
    /** How many numbers never came. */
    var missing = 0L; private set
    var outOfOrder = 0L; private set
    val waiting: Int get() = held.size

    /** Takes one event and gives back every event that is now in order. */
    fun offer(event: FeedEvent, nowMs: Long): List<FeedEvent> {
        val number = event.head.sequence ?: return listOf(release(event, false))
        val before = last
        if (before != null && number <= before || held.containsKey(number)) { duplicates++; return emptyList() }
        if (before == null || !dense || number == before + 1) {
            val out = arrayListOf(release(event, false))
            last = number
            follow(out)
            return out
        }
        held[number] = Held(event, nowMs)
        return if (held.size > room) skip() else due(nowMs)
    }

    /** Events that waited long enough. Call it also when nothing new comes. */
    fun due(nowMs: Long): List<FeedEvent> = if (held.isNotEmpty() && held.values.minOf { it.sinceMs } + holdMs <= nowMs) skip() else emptyList()

    /** After a reconnect the numbers may start anywhere. What came before is not connected with what comes now. */
    fun restart() { held.clear(); last = null }

    private fun skip(): List<FeedEvent> {
        val (number, first) = held.pollFirstEntry() ?: return emptyList()
        holes++
        missing += number - (last ?: (number - 1)) - 1
        val out = arrayListOf(release(first.event, true))
        last = number
        follow(out)
        return out
    }

    private fun follow(out: MutableList<FeedEvent>) {
        while (true) {
            val next = held.firstEntry()?.takeIf { it.key == last!! + 1 } ?: return
            held.pollFirstEntry()
            out += release(next.value.event, false)
            last = next.key
        }
    }

    private fun release(event: FeedEvent, afterHole: Boolean): FeedEvent {
        passed++
        val late = event.head.eventMs < newestMs
        if (late) outOfOrder++ else newestMs = event.head.eventMs
        if (!afterHole && !late) return event
        return event.with(event.head.copy(flags = event.head.flags + listOfNotNull(FeedFlag.GAP_BEFORE.takeIf { afterHole }, FeedFlag.OUT_OF_ORDER.takeIf { late })))
    }
}
