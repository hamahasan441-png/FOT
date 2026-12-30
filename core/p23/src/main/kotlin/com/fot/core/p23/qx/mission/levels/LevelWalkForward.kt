package com.fot.core.p23.qx.mission.levels

import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.DAY
import java.time.YearMonth
import com.fot.core.p23.quant.factor.EquationPoint
import com.fot.core.p23.quant.factor.SparseEquation

internal fun Map<String, Int>.plusCounts(other: Map<String, Int>): Map<String, Int> =
    (keys + other.keys).associateWith { (this[it] ?: 0) + (other[it] ?: 0) }

internal class LevelWalkForward(
    private val plan: LevelPlan, private val feed: LevelFeed, private val sample: LevelSample,
    private val placebo: LevelSample, private val guard: () -> Unit,
    private val calendar: com.fot.core.p23.marketdata.news.CalendarSnapshot? = null,
) {
    private val source = "mission:${plan.missionId}"
    private val request = plan.request

    /** Locate the last rolling development window. This has no access to the reserve. */
    fun finalWindow(): LevelFold {
        val timing = checkNotNull(plan.request.calendar)
        val test = plan.schedule.reserve
        val start = YearMonth.from(UtcRange.day(test.from)).minusMonths(timing.development.toLong())
        fun at(n: Int) = UtcRange.start(start.plusMonths(n.toLong()))
        return LevelFold(UtcRange(at(0), at(timing.initialFit)),
            (timing.initialFit until timing.development step timing.step).map { UtcRange(at(it), at(it + timing.step)) }, test)
    }

    private fun days(range: UtcRange) = sample.days.filter { it < range.until && it + DAY > range.from }.filter { day ->
        val i = sample.bars.binarySearchBy(maxOf(range.from, day)) { it.openTimeEpochMs }.let { if (it >= 0) it else -it - 1 }
        i < sample.bars.size && sample.bars[i].openTimeEpochMs < minOf(range.until, day + DAY)
    }

    /** All comparisons use identical clocks. No global winner or outer score is an input. */
    fun choose(i: Int, fold: LevelFold): LevelChoice {
        val trials = mutableListOf<InnerTrial>()
        for (check in fold.checks) {
            guard()
            val fit = LevelForecast.fit(sample, UtcRange(fold.fit.from, check.from))
            val n = days(check).size
            val jobs = plan.rules.map { rule -> LevelReplay(request, LevelRules.signals(rule, sample, check, fit).decisions, check) }
            val run = feed.execute(sample.bars, check, jobs)
            for ((j, rule) in plan.rules.withIndex()) {
                val r = run[j]
                trials += InnerTrial(check, rule, n, r.trades.size, r.trades.sumOf { it.r }, fit.card, r.incomplete)
            }
        }
        val reasons = linkedMapOf<String, String>()
        var winner = LevelRule.ABSTAIN
        var best = 0.0
        for (rule in plan.rules) {
            val checks = trials.filter { it.rule == rule }
            val n = checks.sumOf { it.days }
            val total = checks.sumOf { it.netR }
            reasons[rule.name] = when {
                n == 0 || checks.any { it.incomplete } -> "Incomplete execution"
                checks.sumOf { it.trades } == 0 -> "No trades"
                total <= 0.0 -> "Non-positive inner net R"
                else -> {
                    val score = total / n
                    if (score > best) { best = score; winner = rule }
                    "Mean inner daily net R $score"
                }
            }
        }
        // The last chronological inner check is also the only validation for the independent
        // equation comparator. Never search formulas at final access or score them on the reserve.
        val equation = if (i >= plan.schedule.folds.size) null else {
            val check = fold.checks.last()
            val until = sample.before(check.until)
            val points = sample.events.asSequence()
                .filter { it.approach.at >= fold.fit.from && it.approach.at < until &&
                    sample.bars[it.end].openTimeEpochMs + BAR <= until }
                .mapNotNull { it.point() }.toList()
            SparseEquation.fit(sample.bars, points, sample.before(check.from), sample.after(check.from), until,
                plan.equationBudget, request.seed + i, guard)
        }
        val selected = LevelForecast.fit(sample, fold.development)
        return LevelChoice(plan.hash, i, fold, trials, winner, selected.card, reasons,
            equation = equation, forecast = selected.snapshot()).freeze()
    }

    /** Rebuild with the identical development prefix as warmup, only after the durable OPENED record. */
    fun finalRecord(choice: LevelChoice, raw: LevelFeedBars, closure: com.fot.core.p23.marketdata.ExpectedClosureRule?): LevelRecord {
        check(choice.window == finalWindow() && sample.bars.last().openTimeEpochMs < plan.schedule.reserve.from &&
            raw.bars.first().openTimeEpochMs >= plan.schedule.reserve.from)
        val all = sample.bars + raw.bars
        return LevelWalkForward(plan, feed, LevelEvents.sample(all, closure) { guard() },
            LevelEvents.sample(all, closure, true) { guard() }, guard, calendar).evaluate(choice, final = true)
    }

    private fun Observed.point(): EquationPoint? = outcome?.let {
        EquationPoint(approach.index, approach.at, sample.bars[end].openTimeEpochMs + BAR, it == LevelOutcome.BOUNCE)
    }

    private data class Scenario(val name: String, val signals: Signals, val cost: Double = 1.0, val delay: Long = 0)

    fun evaluate(choice: LevelChoice, final: Boolean = false): LevelRecord {
        check(choice.intact && choice.plan == plan.hash)
        val window = choice.window
        val test = window.test
        check(if (final) window == finalWindow() else test.until <= plan.schedule.reserve.from && plan.schedule.folds[choice.index] == window)
        val model = LevelForecast.restore(choice.card, checkNotNull(choice.forecast))
        val signals = (plan.rules + LevelRule.TREND + LevelRule.ABSTAIN)
            .associateWith { LevelRules.signals(it, sample, test, model) }
        val winner = signals.getValue(choice.rule)
        // The shifted control reuses yesterday's decisions at the same UTC time. It cannot consult today's outcome.
        val shifted = winner.decisions.filter { it.at + DAY <= test.until - 14 * BAR }
            .map { it.copy(id = "shift/${it.id}", at = it.at + DAY) }
        // Sham directions at exactly the selected decision times. The randomization depends
        // only on the approved seed, past event ID and time, so truncation cannot change a sign.
        val sham = winner.decisions.map { d ->
            val rng = java.util.Random(request.seed xor d.at xor (d.id.hashCode().toLong() shl 17))
            d.copy(id = "sham/${d.id}", sign = if (rng.nextBoolean()) 1 else -1)
        }
        val scenarios = buildList {
            for ((rule, s) in signals) if (!final || rule in listOf(choice.rule, LevelRule.RECLAIM, LevelRule.ABSTAIN, LevelRule.TREND))
                add(Scenario(rule.name, s))
            for ((name, factor) in costGrid) add(Scenario(name, winner, cost = factor))
            add(Scenario(SHAM, Signals(sham, emptyMap())))
            add(Scenario(DELAY, winner, delay = if (request.prices == LevelPrices.QUOTES) 1_000 else BAR))
            add(Scenario(SHIFT, Signals(shifted, emptyMap())))
            add(Scenario(PLACEBO, LevelRules.signals(choice.rule, placebo, test, model)))
        }
        val readyAt = sample.after(test.from)
        val rows = sample.events.asSequence()
            .filter { it.approach.at >= readyAt && it.approach.at < test.until }
            .map { row ->
                // Neither a training label nor a score can come from the next evaluation window.
                if (sample.bars[row.end].openTimeEpochMs + BAR <= test.until) row else {
                    val end = sample.bars.binarySearchBy(test.until) { it.openTimeEpochMs }.let { if (it >= 0) it - 1 else -it - 2 }
                    Observed(row.approach, row.touch?.takeIf { it <= end }, end, null, "window boundary")
                }
            }.toList()
        val forecasts = rows.map { row ->
            val a = row.approach
            LevelPrediction(a.id, a.level.source.name, a.level.support, a.level.formed, a.level.active, a.at,
                a.level.price, a.atr, a.regime, a.inputs().toList(), model.predict(a),
                row.touch?.let { sample.bars[it].openTimeEpochMs + BAR }, sample.bars[row.end].openTimeEpochMs + BAR,
                row.outcome, row.censored, calendar?.near(a.at)?.also { check(it.size <= 32) { "Too many calendar entries at one decision." } })
        }
        val watch = if (final) null else ResearchProbe.current()?.let { LevelWatch(it, source, choice, forecasts, sample.bars.count { b -> b.openTimeEpochMs in test }) }
        watch?.start()
        val jobs = scenarios.map { s -> LevelReplay(request, s.signals.decisions, test, s.cost, s.delay,
            watch.takeIf { s.name == choice.rule.name }) }
        val results = feed.execute(sample.bars, test, jobs, watch)
        val ledgers = scenarios.mapIndexed { i, s ->
            val r = results[i]
            s.name to LevelLedger(r.trades, s.signals.rejected.plusCounts(r.excluded), r.incomplete)
        }.toMap()
        val scores = model.score(rows, request.seed + choice.index)
        val equation = choice.equation?.let { SparseEquation.score(it, sample.bars, rows.mapNotNull { r -> r.point() }, guard) }
        val record = LevelRecord(plan.missionId, plan.synthetic, choice, days(test), forecasts, scores, ledgers, equation)
        watch?.done(record.chosen)
        return record
    }

    companion object {
        const val COST15 = "spread and slippage ×1.5"
        const val COST20 = "spread and slippage ×2"
        const val DELAY = "extra 1 second on ticks or one M5 bar on bars"
        const val SHIFT = "one UTC day later"
        const val PLACEBO = "levels displaced outwards by 1 ATR at activation"
        const val SHAM = "same session and decision time with seeded sham direction"
        val costGrid = linkedMapOf(
            "spread and slippage ×1.25" to 1.25, COST15 to 1.5,
            "spread and slippage ×1.75" to 1.75, COST20 to 2.0,
            "spread and slippage ×2.5" to 2.5, "spread and slippage ×3" to 3.0,
        )
        val controls = costGrid.keys.toList() + listOf(DELAY, SHIFT, PLACEBO, SHAM)
    }
}

/** Progress follows the execution clock. No events from inner selection or the sealed evaluation. */
internal class LevelWatch(
    private val probe: ResearchProbe, private val source: String, choice: LevelChoice, private val forecasts: List<LevelPrediction>,
    private val bars: Int,
) {
    private val id = "levels-${choice.index + 1}"
    private val title = choice.rule.title
    private val range = choice.window.test
    private var next = 0
    private var last = Long.MIN_VALUE
    private var index = 0
    private var equity = 0.0
    private var peak = 0.0
    private val pace = probe.barPacer(bars)
    private var worst = 0.0

    fun start() = probe.emit(ResearchEventKind.BACKTEST_STARTED, id, range.from, range.until - BAR,
        text = "$title · cumulative net R", values = mapOf("bars" to bars.toDouble(), "netR" to 0.0, "drawdownR" to 0.0), source = source)

    private fun through(at: Long) {
        while (next < forecasts.size && at >= forecasts[next].predictedAt) {
            val p = forecasts[next++]
            probe.emit(ResearchEventKind.PATTERN_DETECTED, p.id, p.activated, p.predictedAt, p.level + p.atr * 0.1, p.level - p.atr * 0.1,
                "${p.source} · ${if (p.support) "support" else "resistance"} · prediction at close", source = source)
        }
    }

    fun bar(at: Long, price: Double) {
        through(at)
        index++
        if (last == Long.MIN_VALUE || at - last >= BAR * 12 || index == bars) {
            last = at
            probe.emit(ResearchEventKind.BARS_TESTED, id, at, price = price, text = "Daily ledger · R",
                values = mapOf("bar" to index.toDouble(), "bars" to bars.toDouble(),
                    "netR" to equity, "drawdownR" to worst), source = source)
        }
        pace()
    }

    fun opened(d: Decision, at: Long, price: Double, stop: Double, target: Double) =
        probe.emit(ResearchEventKind.TRADE_OPENED, "$id/${d.id}", at, price = price,
            values = mapOf("side" to d.sign.toDouble(), "stop" to stop, "target" to target), source = source)

    fun closed(t: LevelTrade) {
        equity += t.r
        peak = maxOf(peak, equity)
        worst = maxOf(worst, peak - equity)
        probe.emit(ResearchEventKind.TRADE_CLOSED, "$id/${t.event}", t.entryMs, t.exitMs, t.entry, t.exit, t.reason,
            mapOf("side" to t.direction.toDouble(), "r" to t.r, "netR" to equity, "drawdownR" to worst), source)
    }

    fun done(ledger: LevelLedger) {
        through(range.until)
        probe.emit(ResearchEventKind.BACKTEST_COMPLETED, id, range.from, range.until - BAR,
            text = "$title · ${ledger.trades.size} trades", values = mapOf("trades" to ledger.trades.size.toDouble(),
                "netR" to equity, "drawdownR" to worst), source = source)
    }
}
