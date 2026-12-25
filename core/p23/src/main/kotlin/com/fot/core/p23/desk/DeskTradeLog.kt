package com.fot.core.p23.desk

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/** Every finished trade of the desk, one line each. Lines are only added, so a long record stays cheap to keep. */
class DeskTradeLog(private val file: File?) {
    private val json = Json { ignoreUnknownKeys = true }
    private val trades = LinkedHashMap<String, DeskTrade>()

    /** Lines that could not be read. A line that a crash cut is one of them. */
    var unreadable = 0
        private set

    init {
        if (file != null && file.exists()) file.forEachLine { line ->
            if (line.isBlank()) return@forEachLine
            val trade = runCatching { json.decodeFromString<DeskTrade>(line) }.getOrNull()
            if (trade == null) unreadable++ else trades.putIfAbsent(trade.id, trade)
        }
    }

    @Synchronized fun all(): List<DeskTrade> = trades.values.toList()

    /** Adds the trades that are not known yet. After a crash the same bars give the same trades again, with the same IDs. */
    @Synchronized fun add(new: List<DeskTrade>): Boolean {
        val fresh = new.filter { it.id !in trades }.ifEmpty { return true }
        val written = runCatching {
            if (file == null) return@runCatching
            file.parentFile?.mkdirs()
            FileOutputStream(file, true).use { out ->
                // A cut line before must not take the first new one with it.
                val start = if (file.length() > 0 && !endsWithLine(file)) "\n" else ""
                out.write((start + fresh.joinToString("") { json.encodeToString(it) + "\n" }).toByteArray())
                out.fd.sync()
            }
        }.isSuccess
        if (written) fresh.forEach { trades[it.id] = it }
        return written
    }

    private fun endsWithLine(file: File) = java.io.RandomAccessFile(file, "r").use { it.seek(it.length() - 1); it.read() == '\n'.code }
}
