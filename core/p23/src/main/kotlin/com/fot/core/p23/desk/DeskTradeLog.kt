package com.fot.core.p23.desk

import com.fot.core.p23.storage.LineFile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Every finished trade of the desk, one line each. Lines are only added, so a long record stays cheap to keep. */
class DeskTradeLog(file: File?) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lines = LineFile(file)
    private val trades = LinkedHashMap<String, DeskTrade>()

    /** Lines that could not be read. A line that a crash cut is one of them. */
    var unreadable = 0
        private set

    init {
        lines.lines().forEach { line ->
            val trade = runCatching { json.decodeFromString<DeskTrade>(line) }.getOrNull()
            if (trade == null) unreadable++ else trades.putIfAbsent(trade.id, trade)
        }
    }

    @Synchronized fun all(): List<DeskTrade> = trades.values.toList()

    /** Adds the trades that are not known yet. After a crash the same bars give the same trades again, with the same IDs. */
    @Synchronized fun add(new: List<DeskTrade>): Boolean {
        val fresh = new.filter { it.id !in trades }.ifEmpty { return true }
        val written = lines.add(fresh.map { json.encodeToString(it) })
        if (written) fresh.forEach { trades[it.id] = it }
        return written
    }
}
