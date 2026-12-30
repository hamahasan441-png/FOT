package com.fot.core.p23.qx.mission.levels

import com.fot.core.p23.qx.mission.levels.LevelWalkForward.Companion.COST15

internal object LevelAnalysis {
    const val LOCAL_WINNER = "Inner winner or abstain"

    /** Fold scores have different denominators. Preserve denominators separately for touched and binary scores. */
    private fun combine(parts: List<ForecastStats>): ForecastStats {
        fun weighted(size: (ForecastStats) -> Int = { it.count }, value: (ForecastStats) -> Double?): Double? {
            val available = parts.filter { value(it) != null }
            val n = available.sumOf(size)
            return if (n == 0) null else available.sumOf { value(it)!! * size(it) } / n
        }
        fun counts(of: (ForecastStats) -> Map<String, Int>) = parts.map(of).reduce { a, b -> a.plusCounts(b) }
        return ForecastStats(
            counts { it.outcomes }, counts { it.censored }, parts.sumOf { it.count }, parts.sumOf { it.touched },
            weighted { it.brier }, weighted { it.frequencyBrier }, weighted({ it.touched }) { it.touchBrier },
            weighted({ it.touched }) { it.touchFrequencyBrier }, parts.sumOf { it.legacyResolved },
            weighted({ it.legacyResolved }) { it.legacyBinaryBrier },
            (0..4).map { b ->
                fun size(f: ForecastStats) = f.calibration[b].count
                CalibrationBin(parts.sumOf(::size), weighted(::size) { it.calibration[b].predicted },
                    weighted(::size) { it.calibration[b].observed })
            },
            weighted { it.withoutContextBrier }, weighted { it.shuffledBrier },
        )
    }

    fun development(plan: LevelPlan, records: List<LevelRecord>, issues: String, guard: () -> Unit): LevelVerdict {
        require(records.size == plan.schedule.folds.size)
        records.forEachIndexed { i, r ->
            require(r.choice.intact && r.choice.plan == plan.hash && r.choice.window == plan.schedule.folds[i] &&
                r.choice.index == i && r.mission == plan.missionId)
            val test = r.choice.window.test
            require(r.ledgers.values.all { ledger -> ledger.trades.all { t -> t.decisionMs in test && t.entryMs in test && t.exitMs <= test.until } })
        }
        val days = records.flatMap { it.days }.distinct()
        val primary = records.flatMap { it.chosen.trades }
        val base = records.flatMap { it.ledgers.getValue(LevelRule.RECLAIM.name).trades }
        val seed = plan.request.seed
        val scores = LevelStatistics.interval(LevelStatistics.daily(days, primary), seed, guard = guard)
        val stress = LevelWalkForward.controls.associateWith { key -> records.sumOf { r -> r.ledgers.getValue(key).trades.sumOf { it.r } } }
        val names = listOf(LOCAL_WINNER) + (plan.rules + LevelRule.TREND + LevelRule.ABSTAIN).map { it.name }
        val comparisons = names.map { name ->
            val runs = records.map { if (name == LOCAL_WINNER) it.chosen else it.ledgers.getValue(name) }
            val rejected = runs.map { it.excluded }.reduce { a, b -> a.plusCounts(b) }
            LevelStatistics.compare(name, days, base, runs.flatMap { it.trades }, rejected, seed, names.size - 1, guard)
        }
        val labels = records.flatMap { it.predictions }.associate { it.id to it.regime }
        val regimes = listOf("with trend", "against trend", "range").associateWith { key ->
            val trades = primary.filter { labels[it.event] == key }
            LevelStatistics.interval(LevelStatistics.daily(days, trades), seed, 3, guard)
        }
        val total = comparisons.first().metrics.totalR
        val crossing = when {
            primary.isEmpty() -> null
            total <= 0 -> 1.0
            else -> LevelWalkForward.costGrid.entries.firstOrNull { (name, _) -> stress.getValue(name) <= 0 }?.value
        }
        val wins = records.count { it.chosen.trades.sumOf { t -> t.r } > 0 }
        val failures = buildList {
            if (plan.synthetic) add("Synthetic fixture. Engineering evidence only.")
            if (plan.request.exploratory) add("Exploratory only. No final evaluation was requested.")
            if (plan.request.calendar != CalendarTiming() || records.size != 8) add("The preregistered screen applies only to eight 24/12/3-month windows.")
            if (issues.isNotEmpty()) add(issues)
            addAll(plan.coverage.warnings)
            if (records.any { r -> r.ledgers.values.any { it.incomplete } || r.choice.trials.any { it.incomplete } })
                add("An execution path or order was incomplete.")
            if (primary.isEmpty()) add("No eligible trades in the frozen local selections.")
            if (scores.reason.isNotEmpty()) add(scores.reason)
            if (!scores.positive) add("The daily net R lower confidence bound is unavailable or not positive.")
            if (wins < 5) add("Only $wins positive outer windows. Five required.")
            if (stress.getValue(COST15) <= 0) add("Non-positive net R at 1.5× spread and slippage.")
        }.distinct()
        val excluded = listOf(
            "PBO and DSR omitted. A small, changing set of fitted procedures is not a matrix of independent fixed trials.",
            "No claim of causality. Controls are diagnostics on matched days. The primary hypothesis is the fixed selection procedure.",
            "Prices alone drive signals. No order flow or release values. Missing schedules are unknown.",
        )
        val news = if (plan.request.calendarDigest == null) emptyMap() else records.asSequence()
            .flatMap { it.predictions.asSequence() }.flatMap { p ->
                val notices = checkNotNull(p.calendar)
                check(notices.all { it.knownMs <= p.predictedAt && it.publishedMs <= p.predictedAt })
                notices.map { it.kind.name }.distinct().ifEmpty { listOf("UNKNOWN") }.asSequence()
            }.groupingBy { it }.eachCount()
        return LevelVerdict(scores, wins, stress, crossing, comparisons, regimes, combine(records.map { it.scores }),
            failures, excluded, records.size * plan.rules.size,
            records.sumOf { it.choice.trials.size + it.ledgers.size },
            LevelRule.roster.filterNot { it in plan.rules }.map { "${it.name} excluded by the approved candidate or trial limit" }, news)
    }

    fun final(record: LevelRecord, seed: Long, guard: () -> Unit): LevelFinal {
        val daily = LevelStatistics.daily(record.days, record.chosen.trades)
        val base = LevelStatistics.daily(record.days, record.ledgers.getValue(LevelRule.RECLAIM.name).trades)
        val result = LevelStatistics.interval(daily, seed, guard = guard)
        val paired = LevelStatistics.interval(DoubleArray(daily.size) { daily[it] - base[it] }, seed, 1, guard)
        val stressed = record.ledgers.getValue(COST15).trades.sumOf { it.r }
        val pass = result.positive && stressed > 0 && record.ledgers.values.none { it.incomplete }
        return LevelFinal(record.receipt(), result, paired, stressed, record.scores, pass)
    }
}
