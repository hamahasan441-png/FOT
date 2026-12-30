package com.fot.core.p23.qx.researcher

import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome
import com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest
import com.fot.core.p23.quant.factor.FactorMarket
import com.fot.core.p23.qx.evolution.ForwardOutcome
import com.fot.core.p23.qx.evolution.ForwardTest
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.EarlierResearch
import com.fot.core.p23.qx.mission.MissionReport
import com.fot.core.p23.qx.mission.MissionRunner
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionQuestion
import com.fot.core.p23.qx.mission.QuestionKind
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.ofResearcher
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

@Serializable
enum class NoteKind { ASKED, ANSWER, FOUND, DESK, DATA, PROBLEM }

/** One line of the diary of the researcher. */
@Serializable
data class ResearcherNote(val atMs: Long, val kind: NoteKind, val text: String, val missionId: String = "")

/** When FOT put a version on the paper desk, and when it took it off because it lost money, or 0. */
@Serializable
data class DeskStay(val fromMs: Long, val endedAtMs: Long = 0L)

@Serializable
data class ResearcherState(
    val on: Boolean = false,
    /** When the owner switched it on last. */
    val sinceMs: Long = 0L,
    val onlyCharging: Boolean = true,
    /** When the owner accepted the terms of the archive for the downloads of the researcher, or 0. Without it nothing is downloaded. */
    val termsAcceptedAtMs: Long = 0L,
    /** Set when the owner switches it on again: a mission that was paused may go on. */
    val goOn: Boolean = false,
    /** Plans that passed, with the version that was made from them, or empty when none could be made. */
    val taken: Map<String, String> = emptyMap(),
    val desk: Map<String, DeskStay> = emptyMap(),
    /** Why a version could not get a place on the desk yet. */
    val waits: Map<String, String> = emptyMap(),
    /** The dataset that a version was compared with last. */
    val checked: Map<String, String> = emptyMap(),
    /** The part of a usual target that the costs take, for each dataset. */
    val costs: Map<String, Double> = emptyMap(),
    /** The night in which a market was asked for from the archive last. */
    val tried: Map<String, String> = emptyMap(),
    /** The start of the newest mission whose answer is in the diary. */
    val toldUntilMs: Long = 0L,
    /** Why FOT switched the researcher off by itself, or empty. */
    val stoppedWhy: String = "",
    val notes: List<ResearcherNote> = emptyList(),
    /** Empty preserves the questions of earlier installations. */
    val school: String = "",
)

/** One thing that FOT looks at in its own work. */
data class SelfCheck(val name: String, val ok: Boolean, val text: String)

/**
 * Researches without being asked: it chooses a question, gets the prices for it, tests the rules, makes a candidate of
 * what passed, lets it trade on paper and compares it with new prices. The owner sets the switch and the limits.
 *
 * It decides nothing that belongs to the owner: no version is approved, no limit is raised, no AI request is paid and no
 * order leaves the phone. What it did is counted from the saved missions, so a restart forgets nothing.
 */
class Researcher(
    file: File?,
    private val missions: MissionStore,
    private val runner: MissionRunner,
    private val catalog: DatasetCatalog,
    private val earlier: EarlierResearch,
    private val versions: StrategyVersionStore,
    private val evolution: StrategyEvolution,
    private val forwardTests: () -> List<ForwardTest>?,
    private val trials: TrialRegistry?,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** What FOT may ask about. */
    private val markets: List<ResearchSeries> = ResearchSeries.ALL,
    /** The bars of a market from this time on belong to a found engine that is watched there, or null. */
    private val keeps: (String, Timeframe) -> Long? = { _, _ -> null },
) {
    /** What the app does for the researcher. Every call may take long. */
    interface Hands {
        /** Why the work must stop at the next safe point, or null. */
        fun hold(): String?
        fun download(request: BinanceArchiveRequest): BinanceArchiveOutcome
        /** Goes on with a mission until it is finished or has to wait. */
        fun run(missionId: String)
        /** Lets a version trade on the paper desk. Returns why it cannot now, or null. */
        fun place(versionId: String): String?
        /** Versions on the desk that lose more than luck explains. */
        fun losing(): Set<String>
        fun end(versionId: String)
    }

    private val store = file?.let { P23JsonStore(it, ResearcherState.serializer()) }

    @Volatile var state: ResearcherState = (store?.load() as? StoreLoadResult.Loaded)?.value ?: ResearcherState()
        private set

    /** Null when the last change could not be saved. It counts until the app ends. */
    @Volatile var warning: String? = null
        private set

    @Synchronized private fun change(edit: ResearcherState.() -> ResearcherState) {
        state = state.edit().let { s -> if (s.notes.size > MAX_NOTES) s.copy(notes = s.notes.takeLast(MAX_NOTES)) else s }
        warning = if (store == null || store.save(state)) null else store.lastSaveWarning ?: "The state of the researcher could not be saved."
    }

    private fun note(kind: NoteKind, text: String, missionId: String = "") = change { copy(notes = notes + ResearcherNote(nowMs(), kind, text, missionId)) }

    // ---- The owner

    fun switch(on: Boolean) = change { if (on) copy(on = true, sinceMs = nowMs(), goOn = true, stoppedWhy = "") else copy(on = false, goOn = false) }
    fun setOnlyCharging(on: Boolean) = change { copy(onlyCharging = on) }
    fun setSchool(name: String) = change {
        require(name.isEmpty() || name == SchoolLibrary.ALL || name in SchoolLibrary.schools)
        copy(school = name)
    }
    fun acceptTerms(yes: Boolean) = change { copy(termsAcceptedAtMs = if (yes) nowMs() else 0L) }

    // ---- What there is to see

    fun use(): ResearcherUse? = missions.all()?.let { ResearcherLimits.use(it, nowMs(), zone()) }

    /** The questions for now, the next one first, or null when earlier research cannot be read. */
    fun book(): QuestionBook? = missions.all()?.let { book(it) }

    private fun book(all: List<ResearchMission>): QuestionBook? {
        val tests = earlier.tests() ?: return null
        val refused = versions.all().filter { !StrategyEvolution.testable(it) }.mapNotNullTo(HashSet()) { it.parametersNew[StrategyEvolution.PLAN] }
        val selected = state.school
        val datasets = markets.associateWith(::forMission)
        val available = markets.filter { usable(it, datasets[it]) }
        val fields = available.mapNotNull { s -> datasets[s]?.let { s to FactorMarket.fields(it) } }.toMap()
        return QuestionBook(all, earlier.passed(tests).filter { it.planId !in refused }, tests, nowMs(), available, selected, fields)
    }

    /** A market can be asked about when its prices are here or can be had, and when the costs leave something. */
    private fun usable(s: ResearchSeries, d: DatasetManifest? = forMission(s)): Boolean =
        if (d == null) dataset(s) == null && canDownload(s) else (state.costs[d.datasetId] ?: 0.0) <= MAX_COST

    // ---- The work

    /**
     * Works until there is nothing to do now, a limit is reached or [hands] want a rest, and says why it stopped. With
     * [asked] the owner wants one question answered now, also in the daytime; the limits are the same.
     */
    fun work(asked: Boolean, hands: Hands): String {
        val refused = HashSet<String>()
        val began = nowMs()
        while (true) {
            if (!asked && !state.on) return "It is switched off."
            if (!asked && !ResearcherLimits.isNight(nowMs(), zone())) return "It works at night, from ${ResearcherLimits.FROM_HOUR}:00 to ${ResearcherLimits.TO_HOUR}:00."
            hands.hold()?.let { return it }
            val all = missions.all() ?: return "A saved mission cannot be read. It may reserve data, so nothing new is asked."
            val mine = all.filter { it.ofResearcher }
            tell(mine)?.let { return it }

            val open = mine.firstOrNull { !it.over }
            if (open != null) {
                if (open.state == MissionState.PAUSED && !asked && !state.goOn) return "Its mission was paused by you."
                val problem = when {
                    open.state == MissionState.NEEDS_DATA || open.state == MissionState.NEEDS_ANSWER -> open.message
                    // Work that ended the app again and again is not started once more at night.
                    open.state == MissionState.RUNNING && !open.goesOn -> "The app ended ${open.restarts} times during this mission."
                    else -> null
                }
                if (problem != null) { runner.cancel(open.id, problem); continue }
                change { copy(goOn = false) }
                hands.run(open.id)
                val now = missions.load(open.id)
                if (now?.over != true) return now?.message?.ifEmpty { null } ?: "Its mission goes on later."
                continue
            }
            // What the owner asked for is one question. Its answer is told above.
            if (asked && mine.any { it.createdAtMs >= began }) return "The question is answered."

            val winner = mine.filter { it.state == MissionState.COMPLETE }.flatMap { m -> m.accepted.mapNotNull { c -> c.planId?.let { it to m } } }.firstOrNull { it.first !in state.taken }
            if (winner != null) { take(winner.first, winner.second, hands)?.let { return it }; continue }
            desk(hands, refused)
            if (compare(hands)) continue

            val use = ResearcherLimits.use(all, nowMs(), zone())
            val budget = use.budget ?: return if (use.rulesLeft == 0) "${ResearcherLimits.RULES_PER_MONTH} rules were tested this month. More would make every test stricter, so it goes on next month."
                else "${ResearcherLimits.MISSIONS_PER_NIGHT} questions were asked this night. It goes on in the next one."
            val book = book(all) ?: return "Earlier tests cannot be read, so nothing new is asked."
            val q = book.open.firstOrNull { !readAlready(it, all) } ?: return if (markets.none { usable(it) }) NO_DATA else "Every question that FOT knows is answered with the prices so far. New months of prices bring new ones."
            val s = ResearchSeries(q.symbol, q.timeframe)
            refresh(s, hands)
            hands.hold()?.let { return it }
            val d = forMission(s) ?: continue
            if (costs(d) > MAX_COST) {
                note(NoteKind.DATA, "The costs take ${percent(costs(d))} of a usual target on ${s.label}, so this market is not asked.")
                continue
            }
            // The refresh may replace a paired or detailed file with a different set of columns.
            if (q.kind == QuestionKind.SCHOOL || q.kind == QuestionKind.ELSEWHERE) {
                val fields = FactorMarket.fields(d)
                if (q.rules.any { !fields.containsAll(it.recipe.reads) }) continue
            }
            when (val made = runner.create(q, d.datasetId, budget)) {
                is MissionRunner.Created.Refused -> return made.reason
                is MissionRunner.Created.Saved -> note(NoteKind.ASKED, "${q.text} ${q.why}", made.mission.id)
            }
        }
    }

    /** Puts the answers of finished missions into the diary. Returns why the researcher stopped itself, or null. */
    private fun tell(mine: List<ResearchMission>): String? {
        for (m in mine.filter { it.over && it.createdAtMs > state.toldUntilMs }.sortedBy { it.createdAtMs }) {
            change { copy(toldUntilMs = m.createdAtMs) }
            note(if (m.state == MissionState.COMPLETE) NoteKind.ANSWER else NoteKind.PROBLEM, "${m.question!!.text} " + if (m.state == MissionState.COMPLETE) MissionReport.conclusion(m) else "${m.state.label}. ${m.message}", m.id)
        }
        val last = mine.filter { it.over && it.createdAtMs >= state.sinceMs }.sortedBy { it.createdAtMs }.takeLast(MAX_PROBLEMS)
        if (!state.on || last.size < MAX_PROBLEMS || last.any { it.state == MissionState.COMPLETE }) return null
        val why = "$MAX_PROBLEMS missions in a row ended without an answer. The last one: ${last.last().message}"
        note(NoteKind.PROBLEM, "FOT switched its research off. $why")
        change { copy(on = false, stoppedWhy = why) }
        return why
    }

    private fun take(planId: String, m: ResearchMission, hands: Hands): String? {
        val r = evolution.admit(planId) { hands.hold() != null }
        hands.hold()?.let { if (r is StrategyEvolution.Result.Refused) return it }
        when (r) {
            is StrategyEvolution.Result.Done -> {
                change { copy(taken = taken + (planId to r.version.versionId)) }
                note(NoteKind.FOUND, "${r.version.name}: a rule passed every test. It is a candidate now, and only you can approve it.", m.id)
            }
            is StrategyEvolution.Result.Refused -> {
                change { copy(taken = taken + (planId to "")) }
                note(NoteKind.PROBLEM, "A rule passed every test, but it did not become a candidate. ${r.reason}", m.id)
            }
        }
        return null
    }

    /** Takes what loses off the desk and gives the others a place. */
    private fun desk(hands: Hands, refused: MutableSet<String>) {
        for (id in hands.losing()) {
            val stay = state.desk[id]?.takeIf { it.endedAtMs == 0L } ?: continue
            hands.end(id)
            change { copy(desk = desk + (id to stay.copy(endedAtMs = nowMs()))) }
            note(NoteKind.DESK, "${name(id)} left the paper desk, because it lost more than luck explains. It comes back only when new prices speak for it.")
        }
        for (id in state.taken.values.filter { it.isNotEmpty() && it !in refused }.distinct()) {
            if (versions.find(id)?.let(StrategyEvolution::testable) != true) continue
            val stay = state.desk[id]
            val back = stay != null && stay.endedAtMs > 0 && forwardTests().orEmpty().any { it.versionId == id && it.outcome == ForwardOutcome.BETTER && it.toMs > stay.endedAtMs }
            if (stay != null && !back) continue
            val problem = hands.place(id)
            if (problem == null) {
                change { copy(desk = desk + (id to DeskStay(nowMs())), waits = waits - id) }
                note(NoteKind.DESK, if (back) "${name(id)} is back on the paper desk, because it did better on new prices." else "${name(id)} trades on the paper desk now.")
            } else {
                refused += id
                if (state.waits[id] != problem) { change { copy(waits = waits + (id to problem)) }; note(NoteKind.DESK, "${name(id)} waits for a place on the paper desk. $problem") }
            }
        }
    }

    private fun name(versionId: String) = versions.find(versionId)?.name ?: versionId

    /**
     * Compares one version with prices that came after it. This must happen before new missions read these prices,
     * because a mission keeps the end of them for itself. Returns true when something was done.
     */
    private fun compare(hands: Hands): Boolean {
        for (v in versions.all().filter { StrategyEvolution.isRule(it) && StrategyEvolution.testable(it) }) {
            val s = StrategyEvolution.market(v)?.let { (symbol, timeframe) -> markets.find { it.symbol == symbol && it.timeframe == timeframe } } ?: continue
            refresh(s, hands)
            if (hands.hold() != null) return true
            val d = dataset(s) ?: continue
            val known = v.parametersNew[StrategyEvolution.KNOWN_TO]?.toLongOrNull() ?: continue
            if (state.checked[v.versionId] == d.datasetId || d.timeRangeUtc.lastEventMs < known) continue
            val r = evolution.forwardTest(v.versionId) { hands.hold() != null }
            if (r is StrategyEvolution.Result.Refused && hands.hold() != null) return true
            change { copy(checked = checked + (v.versionId to d.datasetId)) }
            note(NoteKind.FOUND, "${v.name} on new prices: " + when (r) { is StrategyEvolution.Result.Done -> r.text; is StrategyEvolution.Result.Refused -> r.reason })
            return true
        }
        return false
    }

    // ---- Prices

    /** The dataset with the newest prices of a market of the exchange that the desk follows. */
    internal fun dataset(s: ResearchSeries, untilMs: Long = Long.MAX_VALUE): DatasetManifest? = catalog.list().filter { d ->
        d.instrumentType == InstrumentType.SPOT && d.assetClass == AssetClass.CRYPTO && ResearchGoal.plain(d.instrument) == s.symbol && d.resolution.timeframe == s.timeframe && FactorMarket.blocked(d) == null && d.timeRangeUtc.lastEventMs + s.timeframe.minutes * 60_000L <= untilMs &&
            d.timeRangeUtc.lastEventMs - d.timeRangeUtc.firstEventMs >= MIN_HISTORY_MS
    }.maxWithOrNull(compareBy({ month(it) }, { -it.timeRangeUtc.firstEventMs }, { it.datasetId }))

    /**
     * What a new mission may read. A mission keeps the end of its prices for itself. While a rule or an engine of this
     * market is compared with new prices, a mission would take these away from it for good, so it gets the ones from before.
     */
    internal fun forMission(s: ResearchSeries): DatasetManifest? {
        val rules = versions.all().filter { StrategyEvolution.isRule(it) && StrategyEvolution.testable(it) && StrategyEvolution.market(it) == s.symbol to s.timeframe }.mapNotNull { v ->
            val known = v.parametersNew[StrategyEvolution.KNOWN_TO]?.toLongOrNull() ?: return@mapNotNull null
            maxOf(known, forwardTests().orEmpty().filter { it.versionId == v.versionId && it.outcome == ForwardOutcome.BETTER }.maxOfOrNull { it.toMs + s.timeframe.minutes * 60_000L } ?: 0L)
        }
        return dataset(s, (rules + listOfNotNull(keeps(s.symbol, s.timeframe))).minOrNull() ?: Long.MAX_VALUE)
    }

    /** True when the same question got its answer from the same prices. */
    private fun readAlready(q: MissionQuestion, all: List<ResearchMission>): Boolean {
        val last = all.filter { it.question?.key == q.key && it.state == MissionState.COMPLETE }.maxByOrNull { it.createdAtMs } ?: return false
        return last.data?.datasetId != null && last.data.datasetId == forMission(ResearchSeries(q.symbol, q.timeframe))?.datasetId
    }

    private fun month(d: DatasetManifest) = YearMonth.from(Instant.ofEpochMilli(d.timeRangeUtc.lastEventMs).atZone(ZoneOffset.UTC))
    private fun wanted() = YearMonth.from(Instant.ofEpochMilli(nowMs()).atZone(ZoneOffset.UTC)).minusMonths(1)
    private fun tonight() = ResearcherLimits.night(nowMs(), zone()).toString()
    private fun canDownload(s: ResearchSeries) = state.termsAcceptedAtMs > 0 && state.tried[s.label] != tonight()

    /** Gets the last complete month from the archive when it is missing. One try for each market and night. */
    internal fun refresh(s: ResearchSeries, hands: Hands) {
        val have = dataset(s)?.let(::month)
        val wanted = wanted()
        if (have != null && have >= wanted || !canDownload(s)) return
        // The file of a month appears a few days after its end.
        for (to in listOf(wanted, wanted.minusMonths(1))) {
            if (have != null && to <= have) break
            val got = hands.download(BinanceArchiveRequest(s.symbol, s.timeframe, to.minusMonths((if (s.timeframe == Timeframe.H4) MONTHS_OF_LONG_BARS else MONTHS_OF_SHORT_BARS) - 1L).toString(), to.toString(), termsAccepted = true))
            if (hands.hold() != null) return
            val problem = when (got) {
                is BinanceArchiveOutcome.Failed -> got.message
                is BinanceArchiveOutcome.Imported -> when (val r = got.result) {
                    is ImportResult.Success -> { note(NoteKind.DATA, "Prices of ${s.label} until $to are here: ${r.manifest.recordCount} candles."); null }
                    is ImportResult.Rejected -> r.message
                }
            }
            if (problem == null) break
            if (got !is BinanceArchiveOutcome.Failed || got.code != "MONTH_NOT_AVAILABLE" || to != wanted) { note(NoteKind.PROBLEM, "Prices of ${s.label} until $to could not be had. $problem"); break }
        }
        change { copy(tried = tried.filterValues { it == tonight() } + (s.label to tonight())) }
    }

    /** The costs of a trade as a part of a target of three usual ranges. The reserved end of the prices is not read. */
    internal fun costs(d: DatasetManifest): Double = state.costs[d.datasetId] ?: run {
        val from = d.timeRangeUtc.firstEventMs
        val to = from + ((d.timeRangeUtc.lastEventMs - from) * (1 - MissionRunner.HOLDOUT_SHARE)).toLong()
        val bars = (CatalogSeriesProvider(catalog).loadRange(d.datasetId, maxOf(from, to - COST_BARS * d.resolution.timeframe!!.minutes * 60_000L), to) as? CatalogLoad.Found)?.series?.candles.orEmpty()
        val ranges = bars.zipWithNext { a, b -> maxOf(b.high - b.low, abs(b.high - a.close), abs(b.low - a.close)) / b.close * 100 }.sorted()
        val c = ChartDatasets.assumedCosts(d)
        val share = if (ranges.isEmpty() || ranges[ranges.size / 2] <= 0) 1.0 else 2 * (c.slippagePct + c.commissionPct) / (TARGET_RANGES * ranges[ranges.size / 2])
        change { copy(costs = costs + (d.datasetId to share)) }
        share
    }

    // ---- What it thinks of its own work

    fun checks(): List<SelfCheck> {
        val all = missions.all() ?: return listOf(SelfCheck("Missions", false, "A saved mission cannot be read. Nothing new is asked."))
        val mine = all.filter { it.ofResearcher }
        val use = ResearcherLimits.use(all, nowMs(), zone())
        return listOf(
            SelfCheck("Limits", use.missionsTonight <= ResearcherLimits.MISSIONS_PER_NIGHT && use.rulesThisMonth <= ResearcherLimits.RULES_PER_MONTH,
                "${use.missionsTonight} of ${ResearcherLimits.MISSIONS_PER_NIGHT} questions this night, ${use.rulesThisMonth} of ${ResearcherLimits.RULES_PER_MONTH} rules this month."),
            counted(mine), prices(), placed(), problems(mine),
        )
    }

    /** Every rule that was tested must be in the register of trials, because the strictness of the tests comes from it. */
    private fun counted(mine: List<ResearchMission>): SelfCheck {
        val plans = mine.flatMap { m -> m.candidates.filter { it.state == CandidateState.TESTED }.mapNotNull { it.planId } }.toSet()
        val entries = trials?.readEntries() ?: return SelfCheck("Count", plans.isEmpty(), "The register of all tests cannot be read, so no rule can pass.")
        val missing = plans - entries.mapNotNull { it.plan }.toSet()
        return SelfCheck("Count", missing.isEmpty(), if (missing.isEmpty()) "All ${plans.size} tested rules are in the register, which holds ${entries.size} trials." else "${missing.size} of ${plans.size} tested rules are not in the register. Their tests are too mild.")
    }

    private fun prices(): SelfCheck {
        val oldest = wanted().minusMonths(1)
        val sets = markets.associateWith(::dataset)
        val none = sets.filterValues { it == null }.keys
        val old = sets.filterValues { it != null && month(it) < oldest }.keys
        val dear = sets.filterValues { it != null && (state.costs[it.datasetId] ?: 0.0) > MAX_COST }.keys
        fun names(s: Set<ResearchSeries>) = s.joinToString { it.label }
        return SelfCheck("Prices", old.isEmpty() && (none.isEmpty() || state.termsAcceptedAtMs > 0), listOfNotNull(
            "${sets.size - none.size} of ${sets.size} markets are on this phone.",
            if (none.isEmpty()) null else if (state.termsAcceptedAtMs > 0) "The others come when a question needs them." else NO_DATA,
            if (old.isEmpty()) null else "Old prices: ${names(old)}.",
            if (dear.isEmpty()) null else "Costs too high for research: ${names(dear)}.",
        ).joinToString(" "))
    }

    /** What became of the rules that passed. */
    private fun placed(): SelfCheck {
        val made = state.taken.values.filter { it.isNotEmpty() }.distinct()
        val fit = made.filter { versions.find(it)?.let(StrategyEvolution::testable) == true }
        val trades = fit.count { state.desk[it]?.endedAtMs == 0L }
        val wait = fit.filter { it !in state.desk }
        return SelfCheck("Rules", wait.isEmpty(), if (made.isEmpty()) "No rule passed every test yet." else listOfNotNull(
            "$trades of the ${made.size} rules that passed ${if (trades == 1) "trades" else "trade"} on paper.",
            fit.count { (state.desk[it]?.endedAtMs ?: 0L) > 0 }.takeIf { it > 0 }?.let { "$it left the desk because of losses." },
            (made.size - fit.size).takeIf { it > 0 }?.let { "$it did not hold on new prices or ${if (it == 1) "was" else "were"} rejected." },
            wait.firstOrNull()?.let { "${wait.size} ${if (wait.size == 1) "waits" else "wait"}. ${state.waits[it].orEmpty()}".trim() },
        ).joinToString(" "))
    }

    private fun problems(mine: List<ResearchMission>): SelfCheck {
        val since = nowMs() - 30 * 86_400_000L
        val failed = mine.filter { it.state == MissionState.FAILED && it.createdAtMs > since }
        return SelfCheck("Problems", failed.isEmpty() && state.stoppedWhy.isEmpty() && warning == null, warning ?: state.stoppedWhy.ifEmpty { null }
            ?: if (failed.isEmpty()) "No mission ended with a problem in the last 30 days." else "${failed.size} missions ended with a problem in the last 30 days. The last one: ${failed.maxBy { it.createdAtMs }.message}")
    }

    private fun percent(x: Double) = String.format(Locale.ROOT, "%.0f %%", x * 100)

    companion object {
        /** Bars of four hours give few trades, so they need more years. All five markets exist since autumn 2020. */
        const val MONTHS_OF_LONG_BARS = 72L
        const val MONTHS_OF_SHORT_BARS = 48L
        internal const val MIN_HISTORY_MS = 365 * 86_400_000L
        /** The paper engine warns from the same share of a target on. */
        const val MAX_COST = 0.25
        /** The usual target of the rules: twice a stop of 1.5 ranges. */
        private const val TARGET_RANGES = 3.0
        private const val COST_BARS = 5_000L
        private const val MAX_PROBLEMS = 3
        private const val MAX_NOTES = 200
        const val NO_DATA = "There are no prices to research. Accept the terms of the archive, or download the history of a market in Research data."
    }
}
