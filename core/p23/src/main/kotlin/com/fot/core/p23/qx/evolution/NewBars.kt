package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.indicators.factor.FactorField
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.quant.factor.FactorMarket
import com.fot.core.p23.qx.mission.ResearchGoal

/** Finds imported bars of a market after a time. Bars that a plan or mission reserves are never returned. */
internal class NewBars(private val catalog: DatasetCatalog, private val developmentLimit: (String) -> Long?) {
    /** The bars from [first] on are new; the ones before them only warm the indicators up. */
    class Found(val series: MarketSeries, val first: Int, val datasetId: String, val fingerprint: String)

    /** From the dataset that goes on longest. Null when it has fewer than [atLeast] new bars. [needs]: only datasets that give these values. A rule that compares two markets needs the same [other] one again. */
    fun after(symbol: String, timeframe: Timeframe, from: Long, warmUp: Int, atLeast: Int, needs: Set<FactorField>, other: String? = null,
              boundedLimit: ((String, Long) -> Long?)? = null): Found? {
        val step = timeframe.minutes * 60_000L
        val name = ResearchGoal.plain(symbol)
        if (other == null && needs.any { it.ofOther }) return null
        val beside = other?.takeIf { needs.any { it.ofOther } }?.let(ResearchGoal::plain)
        val (d, end, readFrom) = catalog.list().filter { beside == null || ResearchGoal.plain(it.other?.instrument.orEmpty()) == beside }.filter { ResearchGoal.plain(it.instrument) == name && it.resolution.timeframe == timeframe && FactorMarket.blocked(it) == null && FactorMarket.fields(it).containsAll(needs) }
            .mapNotNull { d ->
                val cutoff = developmentLimit(d.datasetId) ?: return@mapNotNull null
                // A previously sealed archive can end before this test. Never load any
                // part of it for indicator warm-up, even when a longer file repeats it.
                val freshOnly = cutoff <= from
                val limit = if (freshOnly) boundedLimit?.invoke(d.datasetId, from) ?: return@mapNotNull null else cutoff
                if (limit <= from) return@mapNotNull null
                val end = minOf(d.timeRangeUtc.lastEventMs, if (limit == Long.MAX_VALUE) limit else limit - step)
                Triple(d, end, if (freshOnly) from else from - warmUp * 20L * step)
            }
            .filter { (_, end) -> end >= from }.sortedWith(compareByDescending<Triple<DatasetManifest, Long, Long>> { it.second }.thenBy { it.first.datasetId }).firstOrNull() ?: return null
        // A closed market has far fewer bars than its clock time.
        val load = CatalogSeriesProvider(catalog).loadRange(d.datasetId, readFrom, end) as? CatalogLoad.Found ?: return null
        val bars = load.series.candles
        val first = bars.indexOfFirst { it.openTimeEpochMs >= from }.takeIf { it >= 0 } ?: return null
        val start = maxOf(0, first - warmUp)
        val kept = bars.subList(start, minOf(bars.size, first + MAX_BARS)).toList()
        return if (kept.size - (first - start) < atLeast) null else Found(load.series.copy(candles = kept), first - start, d.datasetId, d.fingerprint)
    }

    companion object {
        const val MAX_BARS = 60_000
    }
}
