package com.fot.core.p23.qx.mission.levels

import com.fot.core.p23.common.Hashing
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.qx.mission.ResearchMission
import java.util.Locale

/** All figures in this view come from committed results. No price lookup and no inference. */
object LevelReport {
    private fun number(x: Double?) = x?.let { String.format(Locale.ROOT, "%.5f", it) } ?: "unavailable"
    private fun interval(x: MeanInterval) = "${number(x.mean)} R/day · 95% [${number(x.lower)}, ${number(x.upper)}] · " +
        "${x.days} days, ${x.activeDays} non-zero · ${x.comparisons} comparison(s) ${x.reason}"

    fun conclusion(m: ResearchMission): String {
        val study = m.levelRun
        val v = study?.validation
        val prefix = if (study?.plan?.synthetic == true) "Synthetic engineering fixture. " else ""
        return prefix + when {
            v == null -> m.message.ifBlank { "No completed validation yet." }
            m.holdout?.outcome == HoldoutOutcome.CONFIRMED -> "The frozen procedure passed the historical final check. No strategy was activated."
            m.holdout?.outcome == HoldoutOutcome.NOT_CONFIRMED -> "The final interval did not confirm the procedure. Do not trade this result."
            m.holdout != null -> "Final evidence indeterminate. The reserve cannot be used again."
            !v.passed -> "No established edge. ${v.failures.firstOrNull { it != "Synthetic fixture. Engineering evidence only." }.orEmpty()} Reserve stayed closed."
            else -> "Positive development screen only. There is no final confirmation."
        }
    }

    /** Short status shared by the read-only chat, tools and the Research card. */
    fun snapshot(m: ResearchMission): String = buildString {
        val run = m.levelRun
        val request = m.levelRequest ?: return@buildString
        append("${m.id} · ${m.goal.market} M5 · ${request.prices.label} · ")
        if (run?.plan?.synthetic == true) append("Synthetic · ")
        append(if (m.waitsForOwner) "Awaiting owner" else if (m.queued) "Queued" else m.ending?.label ?: m.state.label)
        if (run != null) {
            append(" · ${run.receipts.size}/${run.plan.schedule.folds.size} outer windows")
            append(" · development through ${UtcRange.day(run.plan.coverage.lastDevelopment)} UTC")
            append(" · reserve ${m.holdout?.outcome?.label ?: "closed"}")
            run.validation?.let { v ->
                append(" · ${v.trials} selection trials · ${run.choices.sumOf { it.equation?.trials?.size ?: 0 }} equation trials · ${v.selected.metrics.trades} trades · ${interval(v.outer)}")
                append(" · ${conclusion(m)}")
            }
        }
        m.nextStep?.takeUnless { m.over }?.let { append(" · next ${it.label}") }
        append(" · ${m.usedMs / 1000}s of ${m.budget.maxMinutes} min · ${m.aiRequests} AI requests.")
        if (m.message.isNotBlank()) append(" ${m.message.take(200)}")
    }

    fun of(m: ResearchMission): Pair<String, String> {
        val text = buildString {
            appendLine("# FOT OMEGA · First approach to support and resistance")
            appendLine()
            appendLine(conclusion(m))
            appendLine()
            // Wall time and run state are UI metadata. A restarted report hashes the same
            // scientific content even when the owner paused at a different checkpoint.
            appendLine("${m.goal.market} M5 · ${m.levelRequest?.prices?.label} · ${m.id}")
            val run = m.levelRun ?: return@buildString
            val plan = run.plan
            val c = plan.request.costs
            appendLine("- Owner goal · ${plan.originalGoal.replace('\n', ' ')}")
            appendLine("- Idea · ${plan.idea.replace('\n', ' ').ifBlank { "Open comparison within this protocol" }}")
            appendLine("- Mission ${m.id} · task ${m.mandate?.form?.taskId?.ifBlank { "owner form" }}")
            appendLine("- ${plan.datasetId} · ${plan.fingerprint} · ${plan.feed} · ${plan.revision.ifBlank { "revision unreported" }}")
            appendLine("- ${plan.version} · protocol ${plan.hash} · baseline ${m.baseline?.hash ?: "pending"}")
            appendLine("- Development ${plan.schedule.development.dates} · ${plan.coverage.development} bars · ${run.quoteCount} quotes")
            appendLine("- Reserve ${plan.schedule.reserve.dates} · ${plan.coverage.reserved} timestamps · ${m.holdout?.outcome?.label ?: "closed"}")
            appendLine("- ${plan.request.prices.label} · tick ${c.tickSize} · latency ${plan.request.latencyMs} ms · planned cash risk ${plan.request.cashRisk}")
            appendLine("- Assumed spread ${if (plan.request.prices == LevelPrices.QUOTES) "from quotes" else "${c.spreadTicks} ticks"} · " +
                "slippage ${c.slippagePct}% · per side ${c.commissionPerUnit}/unit, ${c.commissionPerTrade} fixed, ${c.commissionPct}% · swap ${c.swapPerBar} per unit/bar")
            appendLine("- ${plan.coverage.calendar} · ${plan.coverage.closures} expected closed slots · ${plan.coverage.missing} missing")
            appendLine("- ${plan.policy} Seed ${plan.request.seed}.")
            if (plan.request.prices != LevelPrices.QUOTES) appendLine("- Bar replay only. An ambiguous execution counts the stop first. Intrabar timestamps use the close.")
            if (LevelRequest.isGold(m.goal.market)) appendLine("- ${LevelRequest.FOX_EVIDENCE}")
            appendLine("- Earlier viewing outside this installation, reinstallation or restoring an older backup can compromise blindness.")
            val v = run.validation ?: return@buildString
            val f = v.forecast
            val edition = plan.request.calendarDigest
            if (edition == null) appendLine("- Price only. Economic-event coverage is unknown.")
            else {
                appendLine("- Schedule SHA-256 $edition · notices known 30 min before through 15 min after a release.")
                appendLine("- Approaches by known event type ${v.newsCounts}. Types can overlap. UNKNOWN includes missing history.")
                appendLine("- Schedule annotations do not enter fitting, selection or execution.")
            }
            appendLine()
            appendLine("## Pre-touch forecasts on the outer tests")
            appendLine("${f.count} labelled · ${f.touched} touched · ${f.outcomes} · censored ${f.censored}")
            appendLine("Four-outcome Brier · fitted ${number(f.brier)} · frequency ${number(f.frequencyBrier)} · conditional on touch ${number(f.touchBrier)} vs ${number(f.touchFrequencyBrier)}.")
            appendLine("FOT binary comparator · ${f.legacyResolved} resolved · ${number(f.legacyBinaryBrier)}. No context ${number(f.withoutContextBrier)}. Shuffled labels ${number(f.shuffledBrier)}.")
            appendLine("Calibration by top probability · " + f.calibration.joinToString(" | ") { "n=${it.count} ${number(it.predicted)} vs ${number(it.observed)}" })
            appendLine()
            appendLine("## Frozen forecast cards")
            run.choices.forEach { choice ->
                val card = choice.card
                appendLine("- Fold ${choice.index + 1} · ${card.version} · ${card.training.dates} · ${card.fitHash}")
                appendLine("  Fit n=${card.rows} through ${card.trainedThrough}. Calibration n=${card.calibrationRows} from ${card.calibrationFrom ?: "unavailable"}. Temperature ${card.temperature}.")
                appendLine("  ${card.features}. ${if (card.calibrated) "Training means and scales stored in the frozen choice." else "Smoothed frequency fallback."}")
            }
            appendLine()
            appendLine("## Sparse equation comparator")
            appendLine("P(BOUNCE) from closed OHLC. Results are descriptive. Validation chooses terms only within development.")
            for (choice in run.choices) choice.equation?.let { model ->
                val scored = run.receipts[choice.index].equation
                appendLine("- Fold ${choice.index + 1} · ${model.version} · seed ${model.seed} · ${model.trained} fit / ${model.validated} check · ${model.trials.size} trials · ${model.complexity} nodes.")
                appendLine("  Inner Brier ${number(model.selectedError)} vs ${number(model.simpleError)}. Outer ${number(scored?.brier)} vs ${number(scored?.frequencyBrier)} (n=${scored?.n ?: 0}). ${model.reason}")
                if (model.terms.isNotEmpty()) {
                    appendLine("  Start at ${number(model.intercept)}. Add the weighted standardized terms clipped to ±5, then constrain probability to [0,1].")
                    for (t in model.terms) appendLine("  - ${t.expression} · weight ${t.weight} · mean ${t.mean} · scale ${t.scale} · ${t.lookback} prior bars")
                }
            }
            appendLine()
            appendLine("## Outer trades after costs")
            appendLine("${plan.rules.size} rules, ${v.trials} selection trials · ${run.choices.sumOf { it.equation?.trials?.size ?: 0 }} equation trials, ${v.replays} inner and outer replay paths. ${m.aiRequests} AI proposals.")
            appendLine("${interval(v.outer)} · ${v.positiveWindows}/${run.receipts.size} positive windows.")
            appendLine("Paired vs reclaim · ${interval(v.selected.pairedVsBaseline)}")
            appendLine(if (v.selected.pairedVsBaseline.positive && v.passed) "The development comparison supports a difference. Check final paired evidence separately."
                else "Superiority over reclaim is unestablished.")
            appendLine()
            appendLine("|Outer window|Frozen rule|Predictions|Trades|Net R|Receipt|")
            appendLine("|---|---|---:|---:|---:|---|")
            run.receipts.forEach { r ->
                appendLine("|${plan.schedule.folds[r.index].test.dates}|${r.rule.title}|${r.events}|${r.trades}|${number(r.netR)}|${r.sha256}|")
            }
            appendLine()
            appendLine("|Procedure|Trades|Net R|R/trade|PF|Hit share|Max DD R|DD days|Loss streak|Missed wins|Avoided losses|")
            appendLine("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|")
            v.comparisons.forEach { x ->
                val t = x.metrics
                appendLine("|${x.strategy}|${t.trades}|${number(t.totalR)}|${number(t.perTradeR)}|${number(t.profitFactor)}|${number(t.hitRate)}|${number(t.drawdownR)}|${t.drawdownDays}|${t.losingStreak}|${x.missedWinners}|${x.avoidedLosses}|")
            }
            val t = v.selected.metrics
            appendLine()
            appendLine("Exposure share ${number(t.exposure)} · trades/day ${number(t.tradesPerDay)} · best day share of positive days ${number(t.bestDayShareOfGains)} · ambiguous ${t.ambiguousBars}.")
            appendLine("Monthly R · " + t.monthlyR.entries.joinToString { "${it.key} ${number(it.value)}" })
            appendLine("Costs in R · spread ${number(t.spreadR)} · slippage ${number(t.slippageR)} · commission and financing ${number(t.feesR)}.")
            appendLine("First non-positive spread/slippage multiplier on the tested grid · ${v.firstLosingCost?.let { "$it×" } ?: "not observed or no trades"}.")
            v.stress.forEach { (scenario, r) -> appendLine("- $scenario · ${number(r)} R") }
            v.regimes.forEach { (name, value) -> appendLine("- $name contribution · ${interval(value)}") }
            appendLine()
            appendLine("## Decisions and limitations")
            (v.failures + v.rejected + v.excluded).forEach { appendLine("- $it") }
            LevelKnowledge.diagnose(run).forEach { appendLine("- ${it.issue} · ${it.impact} Next study · ${it.nextStudy}") }
            m.holdout?.let { appendLine("- ${it.reason}") }
            run.final?.let { appendLine("- Final daily · ${interval(it.primary)}. Paired · ${interval(it.paired)}. 1.5× costs · ${number(it.oneAndHalfR)} R.") }
            appendLine("Nothing was traded. A historical result cannot approve a strategy.")
        }
        return text to Hashing.sha256("${LevelPlan.VERSION}\n$text")
    }
}
