package com.fot.core.autonomous.live

import com.fot.core.common.noted
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Keeps the steps of every run on this phone, one file for a run and one line for an event. It shows
 * how a result came about after the app was closed. It is not read by any model and proves nothing by
 * itself: the numbers stay in the reports.
 */
class ResearchJournal(private val folder: File, private val maxRuns: Int = 40, private val maxLines: Int = 4_000) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lines = HashMap<String, Int>()
    private val writer = ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) { Thread(it, "fot-journal").apply { isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }

    fun append(e: ResearchEvent) { writer.execute { runCatching { write(e) }.noted("Journal of the research") } }

    private fun file(runId: String) = File(folder, runId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(100) + ".jsonl")

    private fun write(e: ResearchEvent) {
        val file = file(e.runId)
        val n = lines.getOrPut(e.runId) {
            folder.mkdirs()
            folder.listFiles { f -> f.extension == "jsonl" && f != file }.orEmpty().sortedByDescending { it.lastModified() }.drop(maxRuns - 1).forEach { it.delete() }
            if (file.exists()) file.useLines { it.count() } else 0
        }
        if (n >= maxLines) return
        file.appendText((if (n == maxLines - 1) json.encodeToString(e.copy(text = "The journal of this run is full. Later steps are only in the reports.", values = emptyMap())) else json.encodeToString(e)) + "\n")
        lines[e.runId] = n + 1
    }

    /** Waits until everything that was said so far is written. */
    fun flush() { writer.submit {}.get(5, TimeUnit.SECONDS) }

    /** The steps of [runId], the oldest first. A line that was cut by a crash is left out. */
    fun read(runId: String): List<ResearchEvent> = file(runId).takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { runCatching { json.decodeFromString<ResearchEvent>(it) }.getOrNull() }
}
