package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.live.LiveScene
import com.fot.core.autonomous.live.WindowPhase
import com.fot.core.marketdata.ProviderResult
import com.fot.core.p23.marketdata.catalog.ChartDataset
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.qx.mission.levels.LevelFeed
import com.fot.core.p23.qx.mission.levels.LevelPrices
import com.fot.core.p23.qx.mission.levels.UtcRange

/** Historical chart policy shared by Lab progress and explicit playback. The ordinary chart
 * has its own selection and no access to this cursor. All times returned here are bar opens. */
object MissionMarket {
    private const val BARS = 960

    fun through(m: ResearchMission, scene: LiveScene?): Long? {
        val d = m.data ?: return null
        if (d.developmentBars <= 0 || d.holdoutFromMs <= d.developmentToMs) return null
        val step = d.timeframe.minutes * 60_000L
        val current = scene?.takeIf { it.runId == m.id }
        val run = m.levelRun
        val test = current?.test
        val w = current?.window
        val end = when {
            m.state.finished -> d.developmentToMs
            w?.phase == WindowPhase.TRAINING -> w.trainToMs
            w != null && (test == null || test.fromMs < w.testFromMs) -> w.testFromMs - step
            test != null && test.done -> test.toMs
            // Some engines report the first quote in a bar. Its OHLC is unknown until it closes.
            test != null -> test.atMs - Math.floorMod(test.atMs, step) - step
            run != null -> run.plan.schedule.folds.getOrNull(run.receipts.size)?.fit?.let { it.until - step } ?: d.developmentToMs
            m.mandate?.form?.levels != null -> return null
            else -> d.developmentToMs
        }
        return minOf(end, d.developmentToMs).takeIf { it >= d.fromMs }
    }

    /** I/O thread only. No fallback to a fixture, another archive, the live feed or the sealed interval. */
    fun read(
        catalog: FileDatasetCatalog, archive: QuoteArchive?, m: ResearchMission, until: Long,
        developmentLimit: (String) -> Long?, guard: () -> Unit = {},
    ): ChartDataset {
        val d = checkNotNull(m.data)
        val step = d.timeframe.minutes * 60_000L
        check(d.developmentBars > 0 && until in d.fromMs..d.developmentToMs && until + step <= d.holdoutFromMs)
        val manifest = checkNotNull(catalog.get(d.datasetId)) { "The authorized file is unavailable." }
        check(manifest.fingerprint == d.fingerprint && manifest.resolution.timeframe == d.timeframe &&
            manifest.instrument == d.instrument) { "Data changed since this study. Restore its exact source." }
        guard()
        val limit = checkNotNull(developmentLimit(d.datasetId)) { "The reservation cannot be verified." }
        check(until + step <= limit) { "Another study reserved these dates." }
        val chart = when (val got = ChartDatasets.loadFrom(catalog, d.datasetId, d.fromMs, until, BARS) { minOf(limit, d.holdoutFromMs) }) {
            is ProviderResult.Failure -> error(got.message)
            is ProviderResult.Success -> got.value
        }
        val original = chart.series.candles.dropWhile { it.openTimeEpochMs < d.fromMs }
        check(original.isNotEmpty()) { "No authorized bars here." }
        val request = m.mandate?.form?.levels
        val bars = if (request?.prices == LevelPrices.QUOTES) {
            val plan = checkNotNull(m.levelRun).plan
            val feed = LevelFeed(catalog, manifest, request, archive, guard)
            val f = checkNotNull(m.mandate).form
            check(plan.intact && plan.request == request && plan.quoteDigest == feed.identity(UtcRange(f.fromMs, f.toMs + 1))) {
                "The approved tick source changed."
            }
            feed.load(UtcRange(original.first().openTimeEpochMs, original.last().openTimeEpochMs + step), original.size).bars
        } else original
        guard()
        val basis = request?.prices?.label ?: manifest.source
        return chart.researchWindow(bars, "OMEGA Lab · $basis · ${d.datasetId}", d.fromMs, until, d.costs)
    }
}
