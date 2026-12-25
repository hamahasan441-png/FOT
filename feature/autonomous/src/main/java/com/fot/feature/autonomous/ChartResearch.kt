package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.omega.engine.ResearchState

/** What the missions know about the market on the chart. [read] opens files, so it runs in [work], and the last answer is kept. Main thread. */
internal class ChartResearch(private val read: (symbol: String, timeframe: String) -> ResearchState?, private val work: (() -> Unit) -> Unit, private val publish: (() -> Unit) -> Unit) {
    private var known by mutableStateOf<Pair<Pair<String, String>, ResearchState?>?>(null)
    private var asked: Pair<String, String>? = null

    /** Null until it is read, and when no mission looked at this market. */
    fun of(symbol: String, timeframe: String): ResearchState? {
        val market = symbol to timeframe
        if (asked != market) ask(market)
        return known?.takeIf { it.first == market }?.second
    }

    /** A mission saved something new. */
    fun changed() { asked?.let(::ask) }

    private fun ask(market: Pair<String, String>) {
        asked = market
        work {
            // A file that cannot be read is told by the page of the missions. Here it only means that nothing is known.
            val got = runCatching { read(market.first, market.second) }.getOrNull()
            publish { if (asked == market) known = market to got }
        }
    }
}
