package com.fot.core.p23.omega.found

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.engine.Certainty
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.Evidence
import com.fot.core.p23.omega.engine.Family
import com.fot.core.p23.omega.engine.FoundVoice

/** Lets the engines with a voice speak on a chart. [engines] are all found engines of this phone. */
class FoundSpeakers(private val engines: () -> List<FoundEngine>) {
    private class Key(val first: Long, val last: Candle?, val size: Int, val feed: String) {
        override fun equals(other: Any?) = other is Key && first == other.first && last == other.last && size == other.size && feed == other.feed
        override fun hashCode() = 31 * first.hashCode() + (last?.hashCode() ?: 0)
    }

    /** A chart asks again with every price, and the finished bars stay the same. */
    private val said = object : LinkedHashMap<Pair<String, Key>, List<Evidence>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Pair<String, Key>, List<Evidence>>) = size > KEPT
    }

    /** The voice for one market, or null when no found engine speaks there. */
    fun of(market: ReadMarket): FoundVoice? {
        val here = engines().filter { it.stage == FoundStage.VOICE && it.fits(market.symbol, market.timeframe) }.sortedBy { it.number }
        return if (here.isEmpty()) null else object : FoundVoice {
            override val names = here.map { it.short }
            override fun speak(x: EngineInput): List<Evidence> = here.flatMap { hear(it, x) }
        }
    }

    private fun hear(e: FoundEngine, x: EngineInput): List<Evidence> {
        val key = e.id to Key(x.bars.firstOrNull()?.openTimeEpochMs ?: 0L, x.last, x.bars.size, x.series.feedId)
        synchronized(said) { said[key] }?.let { return it }
        // A defect in one rule must not stop the reading of the chart.
        val now = try { evidence(e, x) } catch (_: RuntimeException) { emptyList() }
        synchronized(said) { said[key] = now }
        return now
    }

    companion object {
        private const val KEPT = 24
        /** Bars that decide what an engine says now. Older ones change nothing that can be seen. */
        private const val BARS = 1_500

        /** What [e] says at the last finished bar, or nothing when it has no side there. It looks at the voice of nobody. */
        fun evidence(e: FoundEngine, x: EngineInput): List<Evidence> {
            val series = if (x.bars.size <= BARS) x.series else x.series.copy(candles = x.bars.takeLast(BARS), regimeByIndex = null)
            val rule = e.rule()
            if (FoundSides.problem(rule, series) != null) return emptyList()
            val heard = FoundSides.say(rule, series)
            val at = series.candles.lastIndex
            val side = heard.sides[at]
            val from = heard.since[at]
            if (side == Direction.NEUTRAL || from < 0) return emptyList()
            val bar = series.candles[from]
            val event = bar.openTimeEpochMs + x.barMs
            val age = at - from
            val kind = "found.${e.id}"
            return listOf(Evidence(Evidence.idOf(EngineId.DISCOVERY, kind, "${series.feedId}|${series.symbol}|${series.timeframe.label}", event, bar.close), EngineId.DISCOVERY, kind, side,
                // It fades while its time runs out. That is no chance.
                1 - age / (2.0 * FoundSides.HORIZON), Family.FOUND, event, event + series.publicationLagMs, Certainty.CONFIRMED,
                "${e.short}, ${e.name}, took this side ${if (age == 0) "at the last bar" else if (age == 1) "1 bar ago" else "$age bars ago"}. It speaks for ${FoundSides.HORIZON} bars.", bar.close, null, listOf(series.feedId)))
        }
    }
}
