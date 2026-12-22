package com.fot.core.autonomous.paper

import com.fot.core.marketdata.FileCandleStore
import com.fot.core.marketdata.InMemoryTimeSeriesRepository
import com.fot.core.marketdata.SeriesKey
import com.fot.core.marketdata.TimeSeriesRepository
import com.fot.core.model.Candle
import java.io.File

/**
 * The bars of paper sessions on live instruments (Phase 10). A saved session counts bars from its
 * first one, and the live feed starts elsewhere after every restart. So a session keeps its own bars.
 */
class PaperBarStore(directory: File?) {
    private val store: TimeSeriesRepository by lazy { directory?.let { FileCandleStore(it) } ?: InMemoryTimeSeriesRepository() }

    fun bars(key: SeriesKey): List<Candle> = store.query(key)

    /** Starts a new session: the bars of the old one are forgotten. False when they could not be written. */
    fun replace(key: SeriesKey, bars: List<Candle>): Boolean {
        store.clear(key)
        return add(key, bars)
    }

    fun add(key: SeriesKey, bars: List<Candle>): Boolean {
        val failuresBefore = failures()
        store.upsert(key, bars)
        return failures() == failuresBefore
    }

    private fun failures(): Int = (store as? FileCandleStore)?.writeFailures ?: 0

    companion object {
        /** A session ends here, so that its files stay small enough to write after every bar. */
        const val MAX_BARS = 5_000
    }
}
