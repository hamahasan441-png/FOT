package com.fot.core.p23.qx.mission.levels

import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.qx.mission.HoldoutUse
import com.fot.core.p23.qx.mission.MissionBaseline
import com.fot.core.p23.qx.mission.MissionData
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR

/** The level protocol is a mode of MissionRunner. The worker, checkpoint, log, authority, time and space
 * budgets, cancellation and event stream are shared with ordinary research. No provider is consulted. */
internal class LevelResearch(
    private val store: MissionStore, private val catalog: FileDatasetCatalog, quotes: QuoteArchive?,
    private val history: com.fot.core.p23.marketdata.news.EconomicCalendar?,
    private val memory: com.fot.core.p23.agent.ResearchMemoryStore,
    private val current: () -> ResearchMission, private val save: (ResearchMission) -> Unit,
    private val seen: (DatasetManifest) -> Long?, private val limit: (String) -> Long?,
    private val now: () -> Long, private val guard: () -> Unit, private val remaining: () -> Long,
) {
    private val m get() = current()
    private val request = checkNotNull(m.levelRequest)
    private val form = checkNotNull(m.mandate).form
    private val range = UtcRange(form.fromMs, form.toMs + 1)
    private val d by lazy { checkNotNull(catalog.get(form.datasetId)) { "The authorized dataset is unavailable." } }
    private val feed by lazy { LevelFeed(catalog, d, request, quotes, guard) }
    private val calendar by lazy {
        request.calendarDigest?.let { digest ->
            checkNotNull(history?.snapshot(digest)) { "The authorized calendar is missing. Restore the selected edition." }
        }
    }
    private val data get() = checkNotNull(m.data)
    private val run get() = checkNotNull(m.levelRun)
    private val plan get() = run.plan
    private val source = "mission:${m.id}"
    private val engine by lazy { prepare() }
    private fun update(next: LevelRun) = save(m.copy(levelRun = next, restarts = 0))

    fun step(step: MissionStep): Pair<String, List<String>> {
        guard()
        check(m.mandate?.intact == true && m.datasetId == form.datasetId && m.budget == form.budget &&
            m.goal.fromMs == form.fromMs && m.goal.toMs == form.toMs && m.model.isEmpty() && !m.tournament) {
            "The authorized configuration changed. Review a new version."
        }
        if (request.calendarDigest != null) check(calendar?.edition?.digest == request.calendarDigest)
        check(m.budget.problem() == null && request.problem(m.budget, range) == null)
        if (m.data != null) check(data.fingerprint == d.fingerprint && data.datasetId == d.datasetId &&
            data.costs == request.costs && data.instrument == d.instrument) { "Dataset identity changed." }
        if (m.levelRun != null) {
            run.checkState()
            check(plan.fingerprint == d.fingerprint && plan.request == request && plan.budget == m.budget &&
                plan.missionId == m.id && plan.quoteDigest == feed.identity(range)) { "The feed or the frozen protocol changed." }
        }
        check(m.baseline?.intact != false) { "Damaged baseline. No experiment was rerun." }
        return when (step) {
            MissionStep.GOAL -> "Predict before the touch. Compare confirmation after costs." to
                listOf(m.goal.text, "Local calculations only. No orders, model requests or automatic activation.", range.dates)
            MissionStep.DATA -> data()
            MissionStep.QUALITY -> quality()
            MissionStep.RESERVE -> reserve()
            MissionStep.BASELINE -> baseline()
            MissionStep.BEHAVIOUR -> {
                engine
                "Closed UTC bars and causal level features prepared." to listOf(
                    "${run.overlaps} overlapping approaches resolved by distance and identity. ${run.invalidated} levels expired or crossed.",
                    "${run.quoteCount} development quotes · ${request.prices.label}", "M5 SHA-256 ${run.dataDigest}")
            }
            MissionStep.KNOWLEDGE -> "Only prior exposure and the frozen hypotheses apply." to
                listOfNotNull(if (LevelRequest.isGold(d.instrument)) LevelRequest.FOX_EVIDENCE else null,
                    "No cross-mission winner, imported instructions or future news can enter selection.") + LevelKnowledge.earlier(m, memory)
            MissionStep.STUDY -> "Four outcomes, frequency, regularised model and the existing binary comparator." to
                listOf("The next 6 bars define touch. The 12-bar response starts at the touch. Unknown windows are censored.",
                    "No information from the observed outcome enters an approach.")
            MissionStep.SEARCH -> "${plan.rules.size} permitted rules. Up to ${plan.trials} rule and ${plan.maximumTrials - plan.trials} equation trials of ${m.budget.searchTrials}." to
                (LevelRule.roster - plan.rules.toSet()).map { "${it.name} excluded by budget" }
            MissionStep.CANDIDATES -> {
                for (rule in plan.rules) ResearchProbe.current()?.emit(ResearchEventKind.HYPOTHESIS_CREATED, rule.id, text = rule.hypothesis, source = source)
                "The roster is fixed before scoring." to plan.rules.map { it.hypothesis }
            }
            MissionStep.TEST -> validate()
            MissionStep.CRITIQUE -> {
                val v = checkNotNull(run.validation)
                (if (v.passed) "The frozen procedure passed the development screen." else "Screen did not pass. Reserve stays closed.") to
                    (v.failures + v.excluded + v.rejected + LevelKnowledge.diagnose(run).map { "${it.issue} · ${it.impact} ${it.nextStudy}" })
            }
            MissionStep.REFINE -> "No outer result may change a rule. New ideas require a separate version." to
                listOf("The next experiment must use a new protocol and fresh confirmation.")
            MissionStep.HOLDOUT -> confirm()
            MissionStep.LEARN -> {
                val records = store.levelRecords(m.id)
                val evidence = LevelDrawings.make(records, d.instrument, m.createdAtMs)
                save(m.copy(evidence = evidence))
                "Saved ${records.size} outer ledgers and the reasons for exclusion." to
                    listOf("${plan.hash} · Historical research only. No change to chart alerts, demo or trading policy.",
                        LevelKnowledge.remember(m, memory, now))
            }
            MissionStep.REPORT -> error("The shared report step is required.")
        }
    }

    private fun data(): Pair<String, List<String>> {
        request.sourceProblem(d)?.let { throw IllegalArgumentException(it) }
        check(d.resolution.timeframe == Timeframe.M5 && d.instrument == m.goal.market)
        val data = MissionData(d.datasetId, d.fingerprint, d.instrument, d.assetClass, Timeframe.M5, request.costs,
            range.from, range.until - BAR)
        save(m.copy(data = data))
        return "${d.instrument} M5 · ${if (d.isSynthetic) "Synthetic engineering fixture" else "Imported history"}" to
            listOf("${d.source} · ${d.venue} · ${d.instrumentType.label}", d.datasetId, d.fingerprint, d.licence.label,
                "${d.volumeSemantics.label} · no order flow required")
    }

    private fun quality(): Pair<String, List<String>> {
        val q = d.qualityReport
        val total = d.recordCount + d.rejectedRowCount
        require(total > 0 && d.rejectedRowCount <= total * 0.01) { "More than 1% of the source rows were invalid." }
        feed.identity(range)
        ResearchProbe.current()?.emit(ResearchEventKind.DATASET_VALIDATED, d.datasetId, text = request.prices.label, source = source)
        return "${d.recordCount} bars in the source · ${q.gapCount} gaps" to listOf(
            "${q.duplicateCount} duplicates · ${q.outOfOrderCount} out of order · ${d.rejectedRowCount} rejected",
            "Source revision ${d.sourceRevision ?: "unknown"} · ${d.ingestorVersion}",
            if (request.prices == LevelPrices.QUOTES) "Rebuild bid OHLC and use midpoint signals. Fill on observed bid and ask."
            else "Bar replay. Intrabar order is unknown. A simultaneous stop and target counts as a stop.")
    }

    private fun prior(reserve: UtcRange): String {
        val firstUnseen = checkNotNull(seen(d)) { "Unverifiable earlier use. No research is allowed." }
        return listOfNotNull(
            LevelRequest.exposureNote(d.instrument, reserve),
            if (firstUnseen > reserve.from && !d.isSynthetic) "Earlier research or an imported chart used this instrument through ${UtcRange.day(firstUnseen - 1)}. A full new reserve must start later." else null,
            if (request.priorView) "Owner reports previous exposure." else null,
        ).joinToString(" ")
    }

    private fun reserve(): Pair<String, List<String>> {
        if (m.levelRun == null) {
            val (schedule, coverage) = LevelEligibility.inspect(catalog, d, range, request, m.budget, guard)
            val split = schedule.reserve.from
            val other = checkNotNull(limit(d.datasetId)) { "Cannot read existing reservations." }
            require(other >= split) { "Another reservation begins before the requested boundary. No window was shortened." }
            val exposure = prior(schedule.reserve)
            require(exposure.isEmpty() || request.exploratory) { exposure }
            val issue = listOfNotNull(exposure.ifEmpty { null }, if (request.exploratory) "Exploratory only." else null).joinToString(" ")
            val slots = schedule.folds.size + if (request.exploratory) 0 else 1
            val rules = LevelRule.roster.take(minOf(m.budget.maxCandidates, m.budget.searchTrials / slots))
            require(rules.size >= 2) { "Allow at least ${2 * slots} search trials for these windows." }
            val frozen = LevelPlan(m.id, form.originalGoal.ifBlank { m.goal.text }, form.idea, d.datasetId, d.fingerprint,
                "${d.source} / ${d.venue}", d.sourceRevision.orEmpty(), d.isSynthetic, request, schedule, m.budget,
                coverage, feed.identity(range), rules).freeze()
            val rangeData = data.copy(developmentToMs = coverage.lastDevelopment, developmentBars = coverage.development,
                holdoutFromMs = split, holdoutBars = coverage.reserved, holdoutProblem = issue)
            // Atomic before a single OHLC value is requested.
            save(m.copy(data = rangeData, levelRun = LevelRun(frozen)))
        }
        return "Reserved ${plan.schedule.reserve.dates} · ${data.holdoutBars} timestamps." to
            (listOf("${plan.coverage.calendar} · ${plan.coverage.closures} expected closures · ${data.developmentBars} development bars",
                data.holdoutProblem).filter { it.isNotBlank() } + plan.coverage.warnings)
    }

    private fun baseline(): Pair<String, List<String>> {
        val b = m.baseline ?: MissionBaseline.levels(m, now()).also { save(m.copy(baseline = it)) }
        check(b.intact && plan.hash in b.code)
        return "Frozen ${LevelRule.RECLAIM.title} and the protocol before fitting." to listOf(plan.hash, plan.policy)
    }

    private fun prepare(): LevelWalkForward {
        check(m.baseline?.intact == true && plan.hash in checkNotNull(m.baseline).code)
        val raw = feed.load(plan.schedule.development, data.developmentBars)
        val closure = LevelEligibility.calendar(d)
        val sample = LevelEvents.sample(raw.bars, closure) { guard() }
        val placebo = LevelEvents.sample(raw.bars, closure, true) { guard() }
        if (run.dataDigest.isEmpty()) update(run.copy(dataDigest = raw.digest, quoteCount = raw.quotes,
            overlaps = sample.overlaps, invalidated = sample.invalidated))
        else check(raw.digest == run.dataDigest && raw.quotes == run.quoteCount) { "The development data changed. No scored fold was replaced." }
        return LevelWalkForward(plan, feed, sample, placebo, guard, calendar)
    }

    private fun validate(): Pair<String, List<String>> {
        if (run.validation == null) {
            for ((i, window) in plan.schedule.folds.withIndex()) {
                guard()
                if (i < run.receipts.size) {
                    store.levelArchive.read(m.id, run.receipts[i])
                    continue
                }
                val id = "levels-${i + 1}"
                val probe = ResearchProbe.current()
                val clocks = mapOf("window" to i + 1.0, "windows" to plan.schedule.folds.size.toDouble(),
                    "trainFromMs" to window.fit.from.toDouble(), "trainToMs" to (window.fit.until - BAR).toDouble(),
                    "checkFromMs" to window.checks.first().from.toDouble(), "checkToMs" to (window.checks.last().until - BAR).toDouble(),
                    "testFromMs" to window.test.from.toDouble(), "testToMs" to (window.test.until - BAR).toDouble())
                probe?.emit(ResearchEventKind.WALK_FORWARD_WINDOW_STARTED, id, window.fit.from, window.test.until - BAR,
                    text = "${i + 1}/${plan.schedule.folds.size} · ${window.checks.size} inner checks", values = clocks, source = source)
                val choice = run.choices.getOrNull(i) ?: engine.choose(i, window).also { update(run.copy(choices = run.choices + it)) }
                probe?.emit(ResearchEventKind.WALK_FORWARD_WINDOW_FROZEN, id, window.test.from, window.test.until - BAR,
                    text = choice.rule.title, values = clocks, source = source)
                guard()
                val record = engine.evaluate(choice)
                val receipt = store.levelArchive.commit(record, remaining())
                update(run.copy(receipts = run.receipts + receipt))
                probe?.emit(ResearchEventKind.WALK_FORWARD_WINDOW_COMPLETED, id, window.test.from, window.test.until - BAR,
                    text = "${choice.rule.title} · ${receipt.trades} trades", values = clocks +
                        mapOf("tested" to 1.0, "trades" to receipt.trades.toDouble(), "netR" to receipt.netR), source = source)
            }
            val validation = LevelAnalysis.development(plan, store.levelRecords(m.id), data.holdoutProblem, guard)
            update(run.copy(validation = validation))
        }
        val result = checkNotNull(run.validation)
        return "${run.receipts.size} outer windows. ${result.selected.metrics.trades} trades in ${result.outer.days} UTC days." to
            run.receipts.map { "${it.index + 1}. ${it.rule.title} · ${it.events} forecasts · ${it.trades} trades · ${it.netR} R" }
    }

    private fun confirm(): Pair<String, List<String>> {
        if (!checkNotNull(run.validation).passed) return "Screen failed. The reserve was not opened." to emptyList()
        check(!request.exploratory && !d.isSynthetic && data.holdoutProblem.isEmpty() && plan.coverage.warnings.isEmpty())
        val opened = m.holdout
        if (opened != null) {
            if (opened.outcome == HoldoutOutcome.OPENED) {
                val reason = "Interrupted after access was reserved. The outcome is indeterminate. No second evaluation."
                save(m.copy(holdout = opened.copy(outcome = HoldoutOutcome.UNCERTAIN, reason = reason)))
            }
            return checkNotNull(m.holdout).reason to listOf("Returned the existing reservation.")
        }
        val choice = run.finalChoice ?: engine.choose(run.receipts.size, engine.finalWindow()).also { update(run.copy(finalChoice = it)) }
        if (choice.rule == LevelRule.ABSTAIN || choice.trials.any { it.incomplete })
            return "No eligible final selection. The reserve was not opened." to emptyList()
        guard()
        check(prior(plan.schedule.reserve).isEmpty()) { "The requested reserve is no longer blind." }
        check(engine.finalWindow() == choice.window)
        val use = HoldoutUse(choice.rule.ordinal + 1, data.instrument, data.holdoutFromMs, data.lastMs, reason = "Frozen ${choice.seal}")
        save(m.copy(holdout = use))
        guard()
        val raw = feed.load(plan.schedule.reserve, data.holdoutBars)
        val frozen = engine.finalRecord(choice, raw, LevelEligibility.calendar(d))
        val outcome = LevelAnalysis.final(frozen, request.seed, guard)
        val receipt = store.levelArchive.commit(frozen, remaining())
        check(outcome.receipt == receipt)
        val status = when {
            outcome.passed -> HoldoutOutcome.CONFIRMED
            outcome.primary.lower == null || receipt.incomplete -> HoldoutOutcome.UNCERTAIN
            else -> HoldoutOutcome.NOT_CONFIRMED
        }
        val reason = "${choice.rule.title} · ${status.label}. Historical evaluation only. No activation."
        save(m.copy(holdout = use.copy(outcome = status, trades = receipt.trades, reason = reason), levelRun = run.copy(final = outcome)))
        return reason to listOf("Evaluation ${receipt.sha256}")
    }
}
