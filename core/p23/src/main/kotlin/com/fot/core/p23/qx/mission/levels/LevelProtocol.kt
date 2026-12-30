package com.fot.core.p23.qx.mission.levels

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.ResearchGoal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Every research interval is [from, until) in UTC. The owner form alone uses an inclusive last minute. */
@Serializable
data class UtcRange(val from: Long, val until: Long) {
    init { require(until > from && from >= 0L) }
    operator fun contains(ms: Long) = ms >= from && ms < until
    fun overlaps(other: UtcRange) = from < other.until && other.from < until
    val dates get() = "${day(from)} to ${day(until - 1)} UTC"
    companion object {
        fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
        fun start(month: YearMonth) = month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
    }
}

@Serializable
data class LevelFold(val fit: UtcRange, val checks: List<UtcRange>, val test: UtcRange) {
    init {
        require(checks.isNotEmpty() && fit.until == checks.first().from && checks.last().until == test.from)
        require(checks.zipWithNext().all { (a, b) -> a.until == b.from })
    }
    val development get() = UtcRange(fit.from, test.from)
}

@Serializable
data class CalendarTiming(
    val development: Int = 24,
    val initialFit: Int = 12,
    val step: Int = 3,
    val reserve: Int = 12,
) {
    fun problem(range: UtcRange): String? {
        val first = YearMonth.from(UtcRange.day(range.from))
        val last = YearMonth.from(UtcRange.day(range.until))
        val months = ChronoUnit.MONTHS.between(first, last)
        return when {
            UtcRange.start(first) != range.from || UtcRange.start(last) != range.until ->
                "Use full UTC months, from the first day 00:00 through the last day 23:59."
            step !in 1..12 || initialFit !in 1..36 || development !in (initialFit + 1)..48 ||
                (development - initialFit) % step != 0 || reserve !in 1..24 ->
                "Choose a fitting period and whole inner steps inside development, then a reserve of 1–24 months."
            months < development + step + reserve || months > 120 || (months - reserve - development) % step != 0L ->
                "The dates need $development development months, one or more whole $step-month tests and $reserve reserved months (at most ten years)."
            else -> null
        }
    }

    fun schedule(range: UtcRange): LevelSchedule {
        require(problem(range) == null) { problem(range).orEmpty() }
        val first = YearMonth.from(UtcRange.day(range.from))
        val end = YearMonth.from(UtcRange.day(range.until))
        val stop = end.minusMonths(reserve.toLong())
        val tests = mutableListOf<LevelFold>()
        var start = first
        fun span(month: YearMonth, length: Int) = UtcRange(UtcRange.start(month), UtcRange.start(month.plusMonths(length.toLong())))
        while (start.plusMonths(development.toLong()) < stop) {
            val checks = (initialFit until development step step).map { span(start.plusMonths(it.toLong()), step) }
            tests += LevelFold(span(start, initialFit), checks, span(start.plusMonths(development.toLong()), step))
            start = start.plusMonths(step.toLong())
        }
        return LevelSchedule(tests, UtcRange(UtcRange.start(stop), range.until))
    }

    companion object {
        fun lastComplete(nowMs: Long, months: Long = 60): UtcRange {
            val end = YearMonth.from(UtcRange.day(nowMs))
            return UtcRange(UtcRange.start(end.minusMonths(months)), UtcRange.start(end))
        }
    }
}

@Serializable
data class LevelSchedule(val folds: List<LevelFold>, val reserve: UtcRange) {
    init {
        require(folds.isNotEmpty() && folds.last().test.until <= reserve.from)
        require(folds.zipWithNext().all { (a, b) -> a.test.until <= b.test.from })
    }
    val development get() = UtcRange(folds.first().fit.from, reserve.from)
}

/** The bid-only convention is explicit. A quote study must never silently fall back to candles. */
@Serializable
enum class LevelPrices(val label: String) {
    QUOTES("Bid/ask ticks · midpoint M5"),
    BID("Bid bars · assumed ask"),
    MID("Midpoint bars · assumed spread"),
}

@Serializable
data class LevelRequest(
    val calendar: CalendarTiming? = CalendarTiming(),
    val prices: LevelPrices = LevelPrices.QUOTES,
    val cashRisk: Double = 100.0,
    val latencyMs: Long = 250,
    val costs: ExecutionCosts = ExecutionCosts(spreadTicks = 0.0, tickSize = 0.001, slippagePct = 0.002, commissionPerUnit = 0.03),
    val exploratory: Boolean = false,
    val priorView: Boolean = false,
    val seed: Long = 6_302L,
    /** Optional descriptive annotation only. The owner chooses this edition before authorization. */
    val calendarDigest: String? = null,
) {
    fun problem(budget: MissionBudget, range: UtcRange): String? = when {
        calendarDigest != null && !calendarDigest.matches(Regex("[a-f0-9]{64}")) -> "Select a verified calendar edition."
        budget.aiProposals != 0 -> "This frozen comparison uses local calculations only. Choose zero AI proposals."
        range.from % BAR != 0L || range.until % BAR != 0L -> "Use complete M5 intervals."
        budget.searchTrials == 0 -> "Set a strategy search budget for the inner comparisons."
        budget.maxCandidates < 2 -> "At least two rules are needed to compare a challenger with the baseline."
        !cashRisk.isFinite() || cashRisk !in 0.01..1_000_000.0 -> "Enter a planned cash risk from 0.01 to 1,000,000."
        latencyMs !in 0..60_000 || prices != LevelPrices.QUOTES && latencyMs != 0L ->
            "Set latency to 0 for bars or 0–60,000 milliseconds for quotes."
        costs.tickSize !in 0.00000001..100.0 || costs.slippagePct > 5 || costs.commissionPct > 5 ||
            costs.commissionPerUnit > 10_000 || costs.commissionPerTrade > 10_000 || costs.spreadTicks > 100_000 ||
            costs.allowPartialFills || costs.latencyBars != 0 -> "Invalid price increment, cost or execution setting."
        prices == LevelPrices.QUOTES && costs.spreadTicks != 0.0 -> "Quoted prices already include the spread."
        prices != LevelPrices.QUOTES && costs.spreadTicks <= 0.0 -> "Enter an assumed positive spread for bar replay."
        calendar != null && budget.timing != null -> "Choose calendar months or bar counts."
        calendar == null && !exploratory -> "A shorter bar-count study is exploratory. The final interval stays closed."
        calendar == null && range.until - range.from > 10L * 366 * DAY -> "Choose at most ten years."
        calendar != null -> calendar.problem(range) ?: exposureProblem(range)
        else -> null
    }

    private fun exposureProblem(range: UtcRange): String? =
        if (priorView && !exploratory) "Previously viewed history is exploratory. Choose a new reserve or enable exploratory only."
        else if (calendar != null && calendar.schedule(range).folds.size > 32) "Use at most 32 outer tests."
        else null

    fun sourceProblem(d: DatasetManifest): String? = when {
        d.resolution.timeframe != Timeframe.M5 -> "Choose a single M5 dataset for the level study."
        d.licence == DatasetLicence.UNKNOWN -> "Declare the permitted use of this data before starting."
        d.other != null -> "Select one feed without another market joined to it."
        d.isSynthetic && !exploratory -> "Synthetic data can only run an exploratory engineering check."
        !d.isSynthetic && isGold(d.instrument) && d.instrumentType != InstrumentType.SPOT ->
            "The gold preset needs XAUUSD spot. A CFD or a future is a different instrument."
        d.availability?.maxLagMs?.let { it > 0 } == true -> "The bars were published after their close."
        else -> null
    }

    companion object {
        internal const val DAY = 86_400_000L
        const val BAR = 300_000L
        // Foxtrader 64a81ea, SNR_OMEGA_VALIDATION.md. One split, no reliable edge for that configuration.
        val FOX_UNTIL: Long = UtcRange.start(YearMonth.of(2026, 1))
        val FOX_FROM: Long = UtcRange.start(YearMonth.of(2018, 1))
        const val FOX_EVIDENCE = "Foxtrader SNR OMEGA • XAUUSD M5 • single holdout through 2025-12-31 • 70 trades, −0.039 R/trade, 95% interval [−0.355, +0.291]. No reliable edge for that setup."
        fun isGold(symbol: String) = ResearchGoal.plain(symbol.substringAfterLast(':')) in setOf("XAUUSD", "GOLD")
        fun exposed(symbol: String, reserve: UtcRange): Boolean =
            isGold(symbol) && reserve.overlaps(UtcRange(FOX_FROM, FOX_UNTIL))

        fun exposureNote(symbol: String, reserve: UtcRange): String? {
            if (!exposed(symbol, reserve)) return null
            val a = YearMonth.of(2026, 1)
            val months = ChronoUnit.MONTHS.between(YearMonth.from(UtcRange.day(reserve.from)), YearMonth.from(UtcRange.day(reserve.until)))
            return "$FOX_EVIDENCE The reserve overlaps that history. Earliest possible new start 2026-01-01" +
                (if (months > 0) ", end ${a.plusMonths(months).atDay(1)} exclusive" else "") +
                ". Check other exposure, wait for new data or explicitly choose exploratory only."
        }

        fun suggested(goal: ResearchGoal): Boolean {
            val s = goal.text.lowercase()
            return goal.matches("XAUUSD") && goal.timeframe == Timeframe.M5 &&
                listOf("support", "resistance", "s/r", "bounce", "level", "پشتگیری", "بەرگری", "ئاست").any { it in s }
        }
    }
}

/** Identity of the procedure, not a result. The request, consent and feed are hashed together before selection. */
@Serializable
data class LevelPlan(
    val missionId: String,
    val originalGoal: String,
    val idea: String,
    val datasetId: String,
    val fingerprint: String,
    val feed: String,
    val revision: String,
    val synthetic: Boolean,
    val request: LevelRequest,
    val schedule: LevelSchedule,
    val budget: MissionBudget,
    val coverage: LevelCoverage,
    val quoteDigest: String,
    val rules: List<LevelRule>,
    val version: String = VERSION,
    val policy: String = POLICY,
    val hash: String = "",
) {
    private fun digest() = Hashing.sha256(JSON.encodeToString(serializer(), copy(hash = "")))
    fun freeze() = copy(hash = digest())
    /** The optional equation probe cannot borrow a trial from rule selection or from the final fit. */
    val trials get() = rules.size * (schedule.folds.size + if (request.exploratory) 0 else 1)
    val equationBudget get() = ((budget.searchTrials - trials).coerceAtLeast(0) / schedule.folds.size)
        .coerceAtMost(com.fot.core.p23.quant.factor.SparseEquation.MAX_TRIALS)
    val maximumTrials get() = trials + equationBudget * schedule.folds.size
    val intact get() = version == VERSION && policy == POLICY && hash == digest()

    companion object {
        const val VERSION = "fot-level-approach-1"
        const val POLICY = "Closed M5 / M15 / H1 UTC, price only. ATR14, approach 0.50, zone 0.10, touch 6, outcome 12, bounce 0.75, break 2. " +
            "Fit on past only. Freeze inner mean daily net R winner, ties by rule order. Purge and embargo 38 observed M5 bars, including the retest and delayed execution horizons. " +
            "One position, 1 ATR stop / 1.5 R target, close after 12 bars or by session end. " +
            "No trade and trend controls. Paired 5-day blocks, 95% lower bound > 0, at least 5/8 positive folds, " +
            "positive at 1.5× costs, 30 active days and 30 complete blocks. No outer tuning. No automatic promotion. " +
            "Prior UTC day, completed 00–08 UTC range and H1 pivot with two later closes. Age limit 72h. " +
            "One approach per level and day, nearest simultaneous level wins. Exit by 20:55 UTC plus latency. " +
            "Spread and slippage grid 1, 1.25, 1.5, 1.75, 2, 2.5, 3. Extra 1s on quotes or M5 bar on bars. " +
            "Controls: prior UTC day, displaced 1 ATR, same-time seeded sham direction. " +
            "Secondary fot-ohlc-sparse-1. Last inner window checks P(BOUNCE), training only, 3 terms, 24 bars, " +
            "unitless OHLC, shrink 0.005, 0.00015 Brier penalty per node. No signal or winner feedback. " +
            "Stationary bootstrap 4000 draws, Bonferroni for secondary comparisons. Final once on a positive inner rule, " +
            "positive 95% lower bound with at least 30 nonzero days, positive at 1.5× and no incomplete replay."
        private val JSON = Json { encodeDefaults = true }
    }
}
