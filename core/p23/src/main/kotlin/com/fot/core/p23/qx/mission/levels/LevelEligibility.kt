package com.fot.core.p23.qx.mission.levels

import com.fot.core.model.AssetClass
import com.fot.core.p23.marketdata.ExchangeCalendar
import com.fot.core.p23.marketdata.ExpectedClosureRule
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.qx.WalkForwardTiming
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR
import kotlinx.serialization.Serializable

@Serializable
data class LevelCoverage(
    val development: Int, val lastDevelopment: Long, val reserved: Int, val lastReserved: Long,
    val closures: Long, val missing: Long, val holes: List<UtcRange>, val calendar: String,
    val warnings: List<String>,
)

internal object LevelEligibility {
    fun calendar(d: DatasetManifest): ExpectedClosureRule? {
        val explicit = d.sessionCalendar
        if (explicit != null) return requireNotNull(ExchangeCalendar.of(explicit)) { "Invalid exchange calendar." }
        return MarketSessions.FX_WEEKEND.takeIf { d.assetClass in listOf(AssetClass.FX, AssetClass.METAL) && !d.isSynthetic }
    }

    /** The default short study uses the first half of development for fitting and checking,
     * then four disjoint tests. A user-supplied timing keeps exact counts. No final evaluation. */
    private fun short(times: LongArray, budget: MissionBudget, range: UtcRange): LevelSchedule {
        val split = times.size * (100 - budget.holdoutPercent) / 100
        require(split >= 2_000 && split < times.size) { "A short study needs at least 2,000 development bars, plus the reserved bars." }
        val eighth = split / 8
        val sizes = budget.timing ?: WalkForwardTiming(split - 5 * eighth, eighth, eighth)
        sizes.problem(split)?.let { throw IllegalArgumentException(it) }
        require(minOf(sizes.training, sizes.validation, sizes.test) >= 96) { "Allow at least 96 bars per segment for the label and order embargo." }
        val last = times[split]
        val folds = (0 until sizes.windows(split)).map { i ->
            val start = i * sizes.test
            val check = start + sizes.training
            val test = check + sizes.validation
            LevelFold(UtcRange(times[start], times[check]), listOf(UtcRange(times[check], times[test])),
                UtcRange(times[test], times[test + sizes.test]))
        }
        return LevelSchedule(folds, UtcRange(last, range.until))
    }

    fun inspect(
        catalog: FileDatasetCatalog, d: DatasetManifest, range: UtcRange, request: LevelRequest,
        budget: MissionBudget, guard: () -> Unit,
    ): Pair<LevelSchedule, LevelCoverage> {
        require(range.from % BAR == 0L && range.until % BAR == 0L) { "Use exact M5 boundaries, for example 00:00 through 23:59." }
        val slots = (range.until - range.from) / BAR
        require(slots in 1..1_060_000) { "The M5 interval is outside the phone limit of ten years." }
        val times = LongArray(slots.toInt())
        var t = range.from
        var n = 0
        val closure = calendar(d)
        val holes = mutableListOf<UtcRange>()
        var missing = 0L
        var closed = 0L
        fun gap(until: Long) {
            if (t >= until) return
            val count = (until - t) / BAR
            val expected = closure?.closedBars(t, BAR, count) ?: 0L
            closed += expected
            missing += count - expected
            if (count > expected && holes.size < 12) holes += UtcRange(t, until)
        }
        catalog.times(d.datasetId, range.from, range.until - BAR) { at ->
            if (n % 2048 == 0) guard()
            require(at >= t && at % BAR == 0L) { "Duplicate, unordered or misaligned M5 times." }
            gap(at)
            times[n++] = at
            t = at + BAR
        }
        gap(range.until)
        val schedule = request.calendar?.schedule(range) ?: short(times.copyOf(n), budget, range)
        val split = times.binarySearch(schedule.reserve.from, 0, n).let { if (it >= 0) it else -it - 1 }
        require(split >= 2_000) { "Only $split M5 development bars. Import the requested months before testing." }
        val q = d.qualityReport
        val warnings = buildList {
            if (n == split) add("The requested reserve is absent.")
            if (missing > 0) add("$missing M5 slots without a documented closure. No prices were filled.")
            if (q.invalidValueCount > 0 || q.duplicateCount > 0 || q.outOfOrderCount > 0 || d.rejectedRowCount > 0)
                add("The source reported invalid, duplicate, reordered or rejected rows.")
            if (q.clockSkewCount > 0 || q.spikeCount > 0) add("Review source clock skew and price spikes.")
        }
        require(schedule.folds.size <= 32 && schedule.folds.sumOf { it.checks.size } <= 128) {
            "Reduce validation to at most 32 outer and 128 inner windows."
        }
        require(schedule.folds.all { fold -> listOf(fold.fit, fold.test).plus(fold.checks).all { segment ->
            val i = times.binarySearch(segment.from, 0, n).let { if (it >= 0) it else -it - 1 }
            i + 95 < n && times[i + 95] < segment.until
        } }) { "At least one training, checking or testing interval lacks 96 closed M5 bars." }
        val name = d.sessionCalendar?.id ?: if (closure != null) MarketSessions.FX_WEEKEND_ID else "Continuous UTC"
        return schedule to LevelCoverage(split, times[split - 1], n - split, if (n > split) times[n - 1] else 0L,
            closed, missing, holes, name, warnings)
    }
}
