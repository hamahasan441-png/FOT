package com.fot.core.autonomous.research

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.FoldPlan
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.RiskAdjustedObjective
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.execution.WalkForwardPlanner
import com.fot.core.autonomous.execution.WindowMode
import com.fot.core.autonomous.live.LiveWindows
import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.live.ResearchRole
import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.PurgeEmbargo
import com.fot.core.autonomous.stats.PurgedSplits
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.strategy.model.StrategyDefinition
import java.util.Locale
import kotlin.random.Random

/**
 * How a strategy may change between two test windows. All of it is chosen before the first window, because the rule of
 * the change is a part of the strategy that is tested.
 */
data class EvolutionRules(
    val mode: WindowMode = WindowMode.ROLLING,
    /** Training and check before each test. */
    val inSampleBars: Int = 400,
    /** The part of [inSampleBars] that training reads. The rest checks the choice. */
    val trainShare: Double = 0.7,
    val testBars: Int = 100,
    val warmUpBars: Int = 50,
    val minTrades: Int = 5,
    /** Changes that may be tried before one test window. */
    val changesPerWindow: Int = 3,
    /** A failure counts when it is found in this many losing trades ... */
    val leastFailures: Int = 3,
    /** ... and in this share of them. */
    val leastFailureShare: Double = 0.25,
    /** A change must beat the version before it by this share of its score, in training and in the check. */
    val leastGain: Double = 0.05,
    val seed: Long = 20_261_224L,
    val bootstrapRuns: Int = 2_000,
) {
    init {
        require(trainShare > 0.0 && trainShare < 1.0 && testBars >= 2 && inSampleBars >= 10 && warmUpBars >= 0) { "The windows are too small." }
        require(minTrades >= 1 && changesPerWindow in 1..StrategyChange.entries.size && leastFailures >= 1 && leastFailureShare in 0.0..1.0 && leastGain >= 0.0) { "The limits of the change are not valid." }
    }

    /** The tests follow each other without a gap, and no bar is tested twice. */
    internal val windows get() = WalkForwardConfig(mode, inSampleBars, testBars, stepBars = testBars, trainValidationRatios = listOf(trainShare), warmUpBars = warmUpBars, minTrades = minTrades, minEvaluatedWindows = 1)
}

data class EvolutionRequest(
    val strategy: StrategyDefinition,
    val series: MarketSeries,
    val rules: EvolutionRules = EvolutionRules(),
    val costs: ExecutionCosts = ExecutionCosts(),
    val positionManagement: PositionManagement = PositionManagement(),
    val initialEquity: Double = 100_000.0,
    val generatedAtEpochMs: Long = 0L,
    val provenance: DatasetProvenance? = null,
    val interrupted: () -> Boolean = { false },
)

/** A change that was tried before a test window, with the scores that decided about it. */
data class TriedChange(val change: StrategyChange, val because: FailureType?, val trainScore: Double?, val checkScore: Double?, val taken: Boolean, val reason: String)

data class EvolutionWindow(
    val plan: FoldPlan,
    /** The version that was frozen before the test. Number 1 is the strategy as it was given. */
    val version: Int,
    val strategy: StrategyDefinition,
    val tried: List<TriedChange>,
    val trades: List<SimulatedTrade>,
    val returnPct: Double,
    /** The same window with the strategy that never changed. */
    val unchangedPct: Double,
    val unchangedTrades: Int,
    /** The same window when the changes are drawn by lot instead of from the failures. */
    val byLotPct: Double,
    /** What went wrong in the losing trades of this window. Observations, not causes. */
    val failures: Map<FailureType, Int>,
)

enum class EvolutionVerdict(val label: String) {
    HELPED("The changes helped on bars that they did not see"),
    HARMED("The changes harmed on bars that they did not see"),
    NOT_SHOWN("No difference is shown"),
    UNCHANGED("No change passed training and the check"),
    TOO_SHORT("Too few test windows for an answer"),
}

data class EvolutionReport(
    val symbol: String,
    val timeframe: String,
    val rules: EvolutionRules,
    val costs: ExecutionCosts,
    val windows: List<EvolutionWindow>,
    /** Every version that was used in a test, the first one first. */
    val versions: List<StrategyDefinition>,
    /** Every strategy that was scored, for the count of trials. */
    val tested: List<StrategyDefinition>,
    val compoundedPct: Double,
    val unchangedPct: Double,
    val byLotPct: Double,
    /** Range of the mean difference per window to the unchanged strategy, in percent points, or null. */
    val gainRange: Pair<Double, Double>?,
    /** The same against changes by lot. It says whether the diagnosis of the failures is worth something. */
    val gainOverLotRange: Pair<Double, Double>?,
    val purge: PurgeEmbargo,
    val verdict: EvolutionVerdict,
    val reasons: List<String>,
    val dataIsSynthetic: Boolean,
    val stopped: Boolean,
    val lookAheadViolation: String? = null,
)

/**
 * A walk-forward in which the strategy may change between the tests: train and check, freeze, test, look at what failed,
 * change, train again. A version is frozen before its test and stays the same until the last bar of it. The failures of a
 * finished test choose what is tried next, and only older bars decide whether it is taken. The strategy that never
 * changes, and one that changes by lot, run through the same windows.
 */
object EvolvingWalkForward {
    /** The bootstrap of the statistics policy needs this many windows. Below it no difference is claimed. */
    val LEAST_WINDOWS = StatPolicy.DEFAULT.minTrades
    private const val TAIL = 0.025
    private const val MARKS = 3
    /** A failure must become this much more frequent before a change that was refused is tried again. */
    private const val NEW_EVIDENCE = 1.5

    fun run(request: EvolutionRequest): EvolutionReport {
        val series = request.series
        val work = Work(request, SeriesWorkspace(series))
        val rule = PurgedSplits.forHolding(request.positionManagement.maxBarsInTrade)
        val plans = WalkForwardPlanner.plan(series.candles.size, request.rules.windows, request.rules.trainShare).map { PurgedSplits.apply(it, rule) }.filter { it.usable }.map { it.purged }
        work.workspace.signals(request.strategy, null).second?.let { return report(request, emptyList(), work, rule, EvolutionVerdict.TOO_SHORT, false, it.message) }
        val own = Arm(work, null)
        val lot = Arm(work, Random(request.rules.seed))
        val windows = ArrayList<EvolutionWindow>()
        var stopped = false
        ResearchProbe.market(series.live) {
            val live = LiveWindows(series.candles, plans.size, "The strategy may change between the tests")
            for (plan in plans) {
                if (request.interrupted()) { stopped = true; break }
                live.started(plan, 1 + request.rules.changesPerWindow)
                val tried = own.prepare(plan, windows.size)
                ResearchProbe.quietly { lot.prepare(plan, windows.size) }
                live.frozen(plan, "V${own.number}", tried.lastOrNull { it.taken }?.trainScore ?: own.score ?: 0.0)
                val test = work.slice(own.strategy, plan.testStart, plan.testEnd)
                val (unchanged, byLot) = ResearchProbe.quietly { work.slice(request.strategy, plan.testStart, plan.testEnd) to work.slice(lot.strategy, plan.testStart, plan.testEnd) }
                live.finished(plan, "V${own.number}", test.metrics, "The test gave no result.")
                val failures = own.learn(test, plan)
                lot.learn(byLot, plan)
                say(plan, own.number, failures, test)
                windows += EvolutionWindow(plan, own.number, own.strategy, tried, test.trades, work.net(test), work.net(unchanged), unchanged.trades.size, work.net(byLot), failures)
            }
        }
        val gain = range(windows, request.rules) { it.returnPct - it.unchangedPct }
        val verdict = when {
            windows.size < LEAST_WINDOWS -> EvolutionVerdict.TOO_SHORT
            windows.all { it.version == 1 } -> EvolutionVerdict.UNCHANGED
            gain == null -> EvolutionVerdict.NOT_SHOWN
            gain.first > 0 -> EvolutionVerdict.HELPED
            gain.second < 0 -> EvolutionVerdict.HARMED
            else -> EvolutionVerdict.NOT_SHOWN
        }
        return report(request, windows, work, rule, verdict, stopped, null)
    }

    private fun range(windows: List<EvolutionWindow>, rules: EvolutionRules, difference: (EvolutionWindow) -> Double): Pair<Double, Double>? {
        val d = windows.map(difference).toDoubleArray()
        return if (d.all { it == 0.0 }) null else BlockBootstrap.meanRange(d, TAIL, rules.bootstrapRuns, rules.seed)
    }

    private fun report(q: EvolutionRequest, windows: List<EvolutionWindow>, work: Work, purge: PurgeEmbargo, verdict: EvolutionVerdict, stopped: Boolean, violation: String?): EvolutionReport {
        fun compounded(of: (EvolutionWindow) -> Double) = (windows.fold(1.0) { e, w -> e * (1 + of(w) / 100) } - 1) * 100
        val own = compounded { it.returnPct }
        val gain = range(windows, q.rules) { it.returnPct - it.unchangedPct }
        val overLot = range(windows, q.rules) { it.returnPct - it.byLotPct }
        val reasons = buildList {
            if (violation != null) add("Look-ahead was found before any test: $violation")
            if (stopped) add("Stopped after ${windows.size} test windows.")
            add("${verdict.label}: ${windows.size} test windows, ${windows.map { it.version }.distinct().size} versions, ${work.tested.size} strategies scored.")
            if (gain != null) add("Mean difference per window to the unchanged strategy: ${text(gain)} percent points.")
            if (overLot != null) add("Mean difference per window to changes by lot: ${text(overLot)} percent points.")
            if (windows.any { it.version > 1 }) {
                if (overLot == null || overLot.first <= 0) add("It is not shown that the look at the failures chose better than the lot did.")
                val made = windows.sumOf { it.trades.size }
                val before = windows.sumOf { it.unchangedTrades }
                if (own <= 0 && made < before) add("It made $made trades and the unchanged strategy $before. Losing less by trading less is no edge.")
            }
            if (windows.isNotEmpty() && own <= 0) add("The evolving strategy itself lost ${String.format(Locale.ROOT, "%.2f", -own)} % on the tested bars.")
            if (!purge.holdingPeriodKnown) add("The strategy has no longest holding time, so no bars could be left out between training and test.")
            add("This is research on development bars. It approves nothing and promotes nothing.")
        }
        return EvolutionReport(q.series.symbol, q.series.timeframe.label, q.rules, q.costs, windows, windows.map { it.strategy }.distinct(), work.tested.toList(), own, compounded { it.unchangedPct }, compounded { it.byLotPct },
            gain, overLot, purge, verdict, reasons, q.series.isSynthetic, stopped, violation)
    }

    private fun text(r: Pair<Double, Double>) = String.format(Locale.ROOT, "%+.2f to %+.2f", r.first, r.second)

    private fun say(plan: FoldPlan, version: Int, failures: Map<FailureType, Int>, test: BacktestLabReport) {
        val probe = ResearchProbe.current() ?: return
        ResearchProbe.role(ResearchRole.VALIDATION) {
            test.trades.filter { it.netPnl < 0 }.sortedBy { it.rMultiple }.take(MARKS).forEach { t ->
                ResearchProbe.current()?.emit(ResearchEventKind.FAILURE_DETECTED, "window-${plan.index + 1}", t.entryTimeMs, t.exitTimeMs, t.entryPrice, text = "Loss of ${String.format(Locale.ROOT, "%.1f", -t.rMultiple)} R")
            }
        }
        if (failures.isNotEmpty()) probe.emit(ResearchEventKind.STAGE_COMPLETED, "window-${plan.index + 1}",
            text = "V$version, losing trades: ${failures.entries.sortedByDescending { it.value }.take(MARKS).joinToString { "${it.key.label.lowercase()} ${it.value}" }}.")
    }

    /** The tests of one run. Every strategy that gets a score is counted once. */
    private class Work(val request: EvolutionRequest, val workspace: SeriesWorkspace) {
        val tested = LinkedHashSet<StrategyDefinition>()
        private val rules = request.rules

        fun slice(s: StrategyDefinition, from: Int, to: Int): BacktestLabReport = BacktestLabEngine.run(BacktestLabRequest(strategy = s, series = request.series, initialEquity = request.initialEquity,
            costs = request.costs, warmUpBars = rules.warmUpBars, startIndex = from, endIndex = to, positionManagement = request.positionManagement, generatedAtEpochMs = request.generatedAtEpochMs,
            provenance = request.provenance, workspace = workspace))

        fun score(s: StrategyDefinition, from: Int, to: Int): Double? {
            tested += s
            return RiskAdjustedObjective.score(ResearchProbe.quietly { slice(s, from, to) }.metrics, rules.minTrades, null)
        }

        fun net(r: BacktestLabReport): Double = r.metrics?.netReturnPct?.takeIf { r.status == "OK" && it.isFinite() } ?: error("A test window has no result: ${r.errors.joinToString("; ").ifEmpty { r.status }}")
    }

    /** One way to change the strategy: by what failed, or by lot when [lot] is given. */
    private class Arm(private val work: Work, private val lot: Random?) {
        private val rules = work.request.rules
        var strategy = work.request.strategy
            private set
        var number = 1
            private set
        /** Training score of [strategy] before the current test. */
        var score: Double? = null
            private set
        private var made = 1
        /** Losing trades of the current version in finished tests, and what was found in them. */
        private var losses = 0
        private val found = LinkedHashMap<FailureType, Int>()
        /** Refused changes of the current version, with how often their failure was seen then. */
        private val refused = HashMap<StrategyChange, Int>()

        private fun reasons(): List<Pair<StrategyChange, FailureType?>> {
            if (losses < rules.leastFailures) return emptyList()
            if (lot != null) return StrategyChange.entries.shuffled(lot).map { it to null }
            return found.entries.filter { it.value >= rules.leastFailures && it.value >= losses * rules.leastFailureShare }
                .sortedWith(compareByDescending<Map.Entry<FailureType, Int>> { it.value }.thenBy { it.key.ordinal })
                .flatMap { (type, n) -> StrategyChange.answers(type).filter { c -> refused[c]?.let { n >= it * NEW_EVIDENCE } != false }.map { it to type } }.distinctBy { it.first }
        }

        /** Chooses the version for the next test. It reads the bars before the test only. */
        fun prepare(plan: FoldPlan, finished: Int): List<TriedChange> {
            fun scores(s: StrategyDefinition) = work.score(s, plan.trainStart, plan.trainEnd) to work.score(s, plan.validationStart, plan.validationEnd)
            val (train, check) = scores(strategy)
            score = train
            if (finished == 0) return emptyList()
            val wanted = reasons().mapNotNull { (change, type) -> change.apply(strategy, made + 1)?.let { Triple(change, type, it) } }.take(rules.changesPerWindow)
            val results = wanted.map { (change, type, s) ->
                if (lot == null) ResearchProbe.current()?.emit(ResearchEventKind.HYPOTHESIS_CREATED, "window-${plan.index + 1}", text = "Because of ${type!!.label.lowercase()}: ${change.label}")
                val (t, c) = scores(s)
                Triple(change to type, s, t to c)
            }
            fun better(new: Double?, old: Double?) = new != null && (old == null || new > old + kotlin.math.abs(old) * rules.leastGain)
            val best = results.filter { (_, _, x) -> better(x.first, train) && better(x.second, check) }.maxByOrNull { it.third.first!! }
            val list = results.map { r ->
                val (t, c) = r.third
                TriedChange(r.first.first, r.first.second, t, c, r === best, when {
                    r === best -> "Better in training and in the check."
                    t == null || c == null -> "Fewer than ${rules.minTrades} trades in training or in the check."
                    !better(t, train) -> "Not better in training."
                    !better(c, check) -> "Better in training but not in the check."
                    else -> "Another change was better."
                })
            }
            list.filterNot { it.taken }.forEach { refused[it.change] = it.because?.let { type -> found[type] } ?: 0 }
            if (best != null) {
                strategy = best.second
                made++
                number = made
                score = best.third.first
                losses = 0
                found.clear()
                refused.clear()
            }
            if (lot == null) list.forEach {
                ResearchProbe.current()?.emit(if (it.taken) ResearchEventKind.CANDIDATE_VALIDATED else ResearchEventKind.CANDIDATE_REJECTED, "window-${plan.index + 1}", text = "${it.change.label.replaceFirstChar(Char::uppercase)}: ${it.reason}")
            }
            return list
        }

        /** Looks at the losing trades of a finished test. The bars after it stay unread. */
        fun learn(test: BacktestLabReport, plan: FoldPlan): Map<FailureType, Int> {
            val lost = test.trades.filter { it.netPnl < 0 }
            losses += lost.size
            if (lot != null || lost.isEmpty()) return emptyMap()
            val seen = work.request.series.candles.subList(0, plan.testEnd + 1)
            val here = FailureIntelligence.analyzeBacktestReport(test, seen).findings
                .filter { f -> f.type != FailureType.INSUFFICIENT_STATISTICAL_EVIDENCE && f.tradeId in lost.mapTo(HashSet()) { it.id } }.distinctBy { it.tradeId to it.type }.groupingBy { it.type }.eachCount()
            here.forEach { (type, n) -> found.merge(type, n, Int::plus) }
            return here
        }
    }
}
