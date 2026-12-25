package com.fot.core.common

import java.util.concurrent.CancellationException

/** An error that FOT caught and went on after. The same error at the same place is counted, not repeated. */
data class HandledError(val place: String, val kind: String, val text: String, val times: Int, val firstMs: Long, val lastMs: Long)

/**
 * The errors that the app survived since it was opened, so that none disappears in silence. The owner sees them in the
 * diagnostics. They stay in memory, hold no key or address, and nothing sends them anywhere.
 */
object HandledErrors {
    const val MOST = 50
    private val kept = LinkedHashMap<Pair<String, String>, HandledError>()

    /** [place] says in plain words what did not work. Work that was ended on purpose is no error. */
    fun note(place: String, error: Throwable, nowMs: Long = System.currentTimeMillis()) {
        if (error is CancellationException || error is InterruptedException) return
        val kind = error.javaClass.simpleName.ifEmpty { "Error" }
        val text = LogRedactor.redact(error.message.orEmpty()).take(200)
        synchronized(kept) {
            // Taken out and put back, so the newest one is the last.
            val before = kept.remove(place to kind)
            if (before == null && kept.size >= MOST) kept.remove(kept.keys.first())
            kept[place to kind] = HandledError(place, kind, text, (before?.times ?: 0) + 1, before?.firstMs ?: nowMs, nowMs)
        }
    }

    /** The newest first. */
    fun all(): List<HandledError> = synchronized(kept) { kept.values.reversed() }

    fun clear() = synchronized(kept) { kept.clear() }
}

/** Keeps the error of a [runCatching] whose caller goes on without the result. */
fun <T> Result<T>.noted(place: String): Result<T> = onFailure { HandledErrors.note(place, it) }
