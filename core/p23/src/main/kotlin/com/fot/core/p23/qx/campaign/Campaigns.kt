package com.fot.core.p23.qx.campaign

import com.fot.core.model.AssetClass
import com.fot.core.model.InstrumentClassifier
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.omega.found.FoundEngines
import com.fot.core.p23.omega.found.FoundStage
import com.fot.core.p23.quant.factor.FactorMarket
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.FailureCause
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionCritique
import com.fot.core.p23.qx.mission.MissionQuestion
import com.fot.core.p23.qx.mission.MissionRunner
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.QuestionKind
import com.fot.core.p23.qx.mission.QuestionRule
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.researcher.ResearchSeries
import com.fot.core.p23.qx.researcher.Researcher
import com.fot.core.p23.qx.researcher.ResearcherLimits
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.File
import java.math.BigDecimal
import java.time.ZoneId

/**
 * Works on one idea of the owner for many nights. The owner gives one permission; inside of it FOT gets the prices, writes
 * hypotheses, tests them, decides, learns from what failed and chooses the next one, until a limit is reached.
 *
 * The order is fixed: [CampaignStep]. A test is an ordinary mission with the same rules and the same strictness as every
 * other one, so a campaign cannot make a rule pass more easily. What passed becomes a found engine that nobody hears.
 * Before anything new is asked, the engines that are watched are compared with the prices that came since.
 *
 * It never approves an engine, never raises a limit and never sends an order. Every step is saved before it counts, so a
 * restart goes on where it was, and what an AI request may cost is booked before it is sent.
 */
class Campaigns(
    file: File?,
    private val missions: MissionStore,
    private val runner: MissionRunner,
    private val catalog: DatasetCatalog,
    private val engines: FoundEngines,
    /** Gets and chooses the prices of the archive. */
    private val prices: Researcher,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** What the app does for a campaign, besides what it does for the researcher. */
    interface Hands : Researcher.Hands {
        /** Gets the history of a market that is not in the archive, such as gold. Returns what is missing for that, or null when it was asked for. */
        fun fetch(market: ResearchSeries): String?
        /** Asks the model for one rule. All AI costs of this phone may not exceed [capUsd] after it. */
        fun propose(model: String, datasetId: String, goal: String, topic: String, capUsd: String): QxDiscoveryResult
        /** What all AI requests of this phone cost at most so far, or null when that cannot be read. */
        fun spentUsd(): BigDecimal?
    }

    private val store = file?.let { P23JsonStore(it, CampaignBook.serializer()) }
    private val loaded = store?.load()
    @Volatile private var book: CampaignBook = (loaded as? StoreLoadResult.Loaded)?.value ?: CampaignBook()
    /** Why campaigns could not be read or saved, or null. */
    @Volatile var warning: String? = null
        private set

    val all: List<Campaign> get() = book.campaigns
    /** The campaign that is not over. There is one at a time, because all of them share the nights of one phone. */
    val active: Campaign? get() = book.campaigns.lastOrNull { !it.over }
    fun find(id: String): Campaign? = book.campaigns.firstOrNull { it.id == id }

    /** Rules that went through the long test, with those of the mission that still runs. */
    fun tested(c: Campaign): Int = c.rulesTested + (c.testing?.let { h -> missions.load(h.missionId)?.let { (ResearcherLimits.rules(it) - h.tested).coerceAtLeast(0) } } ?: 0)

    @Synchronized private fun save(next: CampaignBook): Boolean {
        if (store != null && !store.save(next)) { warning = store.lastSaveWarning ?: "The campaigns could not be saved."; return false }
        warning = null
        book = next
        return true
    }

    @Synchronized private fun change(id: String, edit: Campaign.() -> Campaign): Boolean = save(book.copy(campaigns = book.campaigns.map { if (it.id == id) it.edit().let { c -> if (c.log.size > MAX_LOG) c.copy(log = c.log.takeLast(MAX_LOG)) else c } else it }))

    private fun night() = ResearcherLimits.night(nowMs(), zone()).toString()
    private fun Campaign.note(kind: CampaignNoteKind, text: String, hypothesis: Int = 0, cost: String = "") = copy(log = log + CampaignNote(nowMs(), night(), kind, text, hypothesis, cost))
    private fun Campaign.with(h: CampaignHypothesis) = copy(hypotheses = if (hypotheses.any { it.number == h.number }) hypotheses.map { if (it.number == h.number) h else it } else hypotheses + h)
    /** Work never takes back a pause of the owner. */
    private fun Campaign.at(step: CampaignStep, now: String) = if (state == CampaignState.PAUSED || over) this else copy(state = CampaignState.RUNNING, step = step, now = now, rests = "", needs = "")

    // ---- The owner

    sealed interface Started {
        class Yes(val campaign: Campaign) : Started
        class No(val reason: String) : Started
    }

    /** Begins a campaign. This is the one permission of the owner, and nothing but a tap of the owner calls it. */
    @Synchronized fun start(idea: String, reading: CampaignReading, permission: Permission): Started {
        active?.let { return Started.No("${it.name} is not over yet. FOT works on one idea at a time.") }
        val text = idea.trim()
        if (text.length !in 8..IdeaReader.MAX_IDEA) return Started.No("Write the idea in 8 to ${IdeaReader.MAX_IDEA} characters.")
        if (reading.causes.isEmpty()) return Started.No("The idea has no reason yet that FOT can test.")
        permission.problem()?.let { return Started.No(it) }
        val c = Campaign(java.util.UUID.randomUUID().toString(), (all.maxOfOrNull { it.number } ?: 0) + 1, nowMs(), text.take(60), text, reading, permission.copy(grantedAtMs = nowMs()), now = "It begins in the next night.")
            .note(CampaignNoteKind.STARTED, "You allowed ${permission.nights} nights, ${permission.rules} rules and ${if (permission.cap.signum() > 0) "$${permission.aiCapUsd} for the AI" else "no AI"} on ${permission.markets.joinToString { it.label }}.")
        return if (save(book.copy(campaigns = (book.campaigns + c).takeLast(MAX_CAMPAIGNS), watching = true))) Started.Yes(c) else Started.No(warning!!)
    }

    fun pause(id: String): Boolean = find(id)?.state == CampaignState.PAUSED || find(id)?.over == false && change(id) { copy(state = CampaignState.PAUSED, now = "Paused by you.").note(CampaignNoteKind.OWNER, "You paused the campaign.") }
    fun goOn(id: String): Boolean = find(id)?.state == CampaignState.PAUSED && watch(true) && change(id) { copy(state = CampaignState.RUNNING, now = "It goes on in the next night.", rests = "").note(CampaignNoteKind.OWNER, "You let it go on.") }
    fun end(id: String): Boolean = find(id)?.over == false && finish(id, "You ended it.")

    /** False after the owner stopped everything. */
    val watching: Boolean get() = book.watching
    @Synchronized fun watch(on: Boolean): Boolean = book.watching == on || save(book.copy(watching = on))
    /** Everything rests until the owner says otherwise: the campaign, and the comparing of found engines with new prices. */
    fun stop(): Boolean = (active?.let { pause(it.id) } ?: true) and watch(false)

    /** Adds what the owner wants to have tested next. Returns why not, or null. */
    @Synchronized fun add(id: String, text: String): String? {
        val c = find(id)?.takeIf { !it.over } ?: return "This campaign is over."
        if (text.trim().length !in 8..IdeaReader.MAX_IDEA) return "Write it in 8 to ${IdeaReader.MAX_IDEA} characters."
        val h = CampaignPlanner.written(c, text) ?: return "FOT did not find a reason in it that it can measure. Name one, for example a fast fall, a new high or little volume."
        if (c.hypotheses.any { it.market == h.market && it.rules.first().recipe.configurationKey() == h.rules.first().recipe.configurationKey() }) return "${h.market.label} was asked this already."
        return if (change(id) { with(h).note(CampaignNoteKind.OWNER, "You added: ${h.claim}", h.number) }) null else warning
    }

    /** What is tested next as far as it is known now. The next result can change it. */
    fun next(c: Campaign): CampaignHypothesis? = if (c.over) null else c.hypotheses.firstOrNull { it.state == HypothesisState.WAITS } ?: CampaignPlanner.next(c) { _, _ -> true }

    /** What the last night brought, or null before the first one. */
    fun report(c: Campaign): CampaignReport? = CampaignReport.of(c, engines.all().filter { it.campaignId == c.id }, next(c), nowMs(), zone())

    /** The owner has read the report of [night]. */
    fun read(id: String, night: String): Boolean = find(id)?.let { it.readNight >= night } == true || change(id) { copy(readNight = night) }

    private fun finish(id: String, why: String): Boolean {
        val c = find(id) ?: return false
        c.testing?.let { h -> missions.load(h.missionId)?.takeIf { !it.over }?.let { runner.cancel(it.id, "The campaign ended.") } }
        return change(id) {
            val open = hypotheses.map { h -> if (h.state == HypothesisState.TESTING) h.copy(state = HypothesisState.UNCLEAR, lesson = "The campaign ended before the test did.", decidedAtMs = nowMs()) else h }
            copy(state = CampaignState.ENDED, endedAtMs = nowMs(), endedWhy = why, now = "", rests = "", needs = "", hypotheses = open).note(CampaignNoteKind.ENDED, "The campaign ended. $why")
        }
    }

    // ---- The work

    private class Prices(val dataset: DatasetManifest?, val problem: String)

    /**
     * Works until there is nothing to do now, a limit is reached or [hands] want a rest, and says why it stopped. With
     * [asked] the owner wants one test now, also in the daytime. The limits are the same.
     */
    fun work(asked: Boolean, hands: Hands): String {
        val why = round(asked, hands)
        active?.let { c -> if (c.rests != why && c.state != CampaignState.PAUSED) change(c.id) { copy(rests = why) } }
        return why
    }

    /** The app may have ended after the owner ended the campaign and before its mission did. An open mission keeps its prices for itself. */
    private fun tidy() {
        val last = book.campaigns.lastOrNull { it.over }?.hypotheses?.lastOrNull { it.over && it.missionId.isNotEmpty() } ?: return
        missions.load(last.missionId)?.takeIf { !it.over }?.let { runner.cancel(it.id, "The campaign ended.") }
    }

    private fun round(asked: Boolean, hands: Hands): String {
        tidy()
        if (!asked && !ResearcherLimits.isNight(nowMs(), zone())) return "It works at night, from ${ResearcherLimits.FROM_HOUR}:00 to ${ResearcherLimits.TO_HOUR}:00."
        if (book.watching) watch(hands)?.let { return it }
        val here = HashMap<ResearchSeries, Prices>()
        var tests = 0
        while (true) {
            book(active ?: return NONE, hands)?.let { return it }
            // Read after that: a request that was still open changes what is left for the AI.
            val c = active ?: return NONE
            if (c.state == CampaignState.PAUSED) return "You paused it."
            hands.hold()?.let { return it }
            val saved = missions.all() ?: return "A saved mission cannot be read. It may reserve data, so nothing new is tested."

            val open = c.testing
            if (open != null) { test(c, open, hands)?.let { return it }; tests++; continue }
            // What the owner asked for is one test.
            if (asked && tests > 0) return "The test is done."

            val done = limit(c)
            if (done != null) { if (!finish(c.id, done)) return warning ?: NOT_SAVED; continue }
            val use = ResearcherLimits.use(saved, nowMs(), zone())
            val budget = use.budget ?: return if (use.rulesLeft == 0) "${ResearcherLimits.RULES_PER_MONTH} rules were tested on this phone this month. More would make every test stricter, so it goes on next month."
                else "${ResearcherLimits.MISSIONS_PER_NIGHT} tests were made this night. It goes on in the next one."

            fun can(s: ResearchSeries, r: QxStrategyRecipe): Boolean {
                val d = here.getOrPut(s) { prepare(c.id, s, hands) }.dataset ?: return false
                return FactorMarket.fields(d).containsAll(r.reads)
            }
            val waits = c.hypotheses.filter { it.state == HypothesisState.WAITS }
            val h = waits.firstOrNull { can(it.market, it.rules.first().recipe) } ?: ask(c, here, hands, ::can) ?: CampaignPlanner.next(c, ::can)
            hands.hold()?.let { return it }
            if (h == null) {
                val missing = here.filterValues { it.dataset == null }
                if (missing.size == c.permission.markets.size || waits.isNotEmpty()) {
                    val text = missing.values.map { it.problem }.distinct().joinToString(" ").ifEmpty { "The prices do not hold what the next hypothesis reads." }
                    if (!change(c.id) { copy(state = CampaignState.NEEDS_YOU, step = CampaignStep.DATA, needs = text, now = "It waits for prices.") }) return warning ?: NOT_SAVED
                    return text
                }
                if (find(c.id)?.let(::mayAsk) == true) return "Every reason that FOT knows was tested. The AI is asked again in the next night."
                if (!finish(c.id, "Every reason that FOT knows for this idea was tested on every market with prices.")) return warning ?: NOT_SAVED
                continue
            }
            val rules = h.rules.filter { can(h.market, it.recipe) }
            val question = MissionQuestion(QuestionKind.CAMPAIGN, "${c.id.take(8)}-${h.number}", h.market.symbol, h.market.timeframe, h.claim, "${h.origin.label}. It would be wrong if: ${h.wrongIf}", rules)
            when (val made = runner.create(question, here.getValue(h.market).dataset!!.datasetId, budget.copy(maxCandidates = minOf(budget.maxCandidates, c.permission.rules - c.rulesTested)))) {
                is MissionRunner.Created.Refused -> return made.reason
                is MissionRunner.Created.Saved -> if (!change(c.id) {
                        at(CampaignStep.TEST, h.claim).with(h.copy(state = HypothesisState.TESTING, missionId = made.mission.id, rules = rules)).copy(nights = (nights + night()).distinct())
                            .note(CampaignNoteKind.PLANNED, "${h.short}: ${h.claim}", h.number)
                    }) { runner.cancel(made.mission.id, NOT_SAVED); return warning ?: NOT_SAVED }
            }
        }
    }

    /** Why the campaign is over now, or null. */
    private fun limit(c: Campaign): String? {
        val p = c.permission
        val last = c.hypotheses.filter { it.over }.sortedBy { it.decidedAtMs }.takeLast(MAX_PROBLEMS)
        return when {
            nowMs() > p.endsAtMs -> "Your permission was for ${Permission.DAYS} days."
            c.rulesTested >= p.rules -> "All ${p.rules} rules that you allowed were tested."
            c.nights.size >= p.nights && night() !in c.nights -> "The ${p.nights} nights that you allowed are over."
            last.size == MAX_PROBLEMS && last.all { it.problem } -> "$MAX_PROBLEMS tests in a row ended without an answer. The last one: ${last.last().lesson}"
            else -> null
        }
    }

    // ---- Prices

    private val order = compareBy<DatasetManifest>({ it.timeRangeUtc.lastEventMs }, { -it.timeRangeUtc.firstEventMs }, { it.datasetId })
    private fun crypto(s: ResearchSeries) = InstrumentClassifier.classify(s.symbol) == AssetClass.CRYPTO

    /** What a mission may read on a market. The bars that an engine is watched with are kept from it. */
    private fun dataset(s: ResearchSeries): DatasetManifest? {
        if (crypto(s)) return prices.forMission(s)
        val free = engines.keepsFrom(s.symbol, s.timeframe) ?: Long.MAX_VALUE
        return others(s).filter { it.timeRangeUtc.lastEventMs + s.timeframe.minutes * 60_000L <= free }.maxWithOrNull(order)
    }

    private fun newest(s: ResearchSeries): DatasetManifest? = if (crypto(s)) prices.dataset(s) else others(s).maxWithOrNull(order)

    /** Datasets of a market that is not in the archive, long enough for a test. */
    private fun others(s: ResearchSeries) = catalog.list().filter { d ->
        d.resolution.timeframe == s.timeframe && ResearchGoal(s.symbol, symbols = listOf(ResearchGoal.plain(s.symbol))).matches(d.instrument) && FactorMarket.blocked(d) == null &&
            d.timeRangeUtc.lastEventMs - d.timeRangeUtc.firstEventMs >= Researcher.MIN_HISTORY_MS
    }

    /** Brings the prices of a market up to date, at most once a night. Returns what is missing for that, or null. */
    private fun refresh(s: ResearchSeries, hands: Hands): String? {
        if (crypto(s)) {
            prices.refresh(s, hands)
            return if (newest(s) != null) null else if (prices.state.termsAcceptedAtMs > 0) "The prices of ${s.label} could not be had from the archive tonight." else Researcher.NO_DATA
        }
        val have = newest(s)
        if (have != null && nowMs() - have.timeRangeUtc.lastEventMs < OLD_MS) return null
        if (book.tried[s.label]?.night == night()) return book.tried[s.label]!!.problem.ifEmpty { null }
        val problem = hands.fetch(s)
        save(book.copy(tried = book.tried + (s.label to FetchTry(night(), problem.orEmpty()))))
        return problem
    }

    private fun prepare(id: String, s: ResearchSeries, hands: Hands): Prices {
        change(id) { at(CampaignStep.DATA, "Gets the prices of ${s.label}.") }
        val before = newest(s)?.datasetId
        val problem = refresh(s, hands) ?: "FOT needs the prices of ${s.label}."
        val d = dataset(s)
        if (d == null && newest(s) != null) return Prices(null, "The prices of ${s.label} since the last test are kept for an engine that FOT watches there.")
        if (d == null) return Prices(null, problem)
        if (prices.costs(d) > Researcher.MAX_COST) return Prices(null, "The costs take too much of a usual target on ${s.label}.")
        newest(s)?.takeIf { it.datasetId != before }?.let { n -> change(id) { note(CampaignNoteKind.DATA, "New prices of ${s.label}: ${n.recordCount} candles.") } }
        return Prices(d, "")
    }

    // ---- One test

    /** Goes on with the test of [h] and decides when it is over. Returns why it stops, or null. */
    private fun test(c: Campaign, h: CampaignHypothesis, hands: Hands): String? {
        var m = missions.load(h.missionId)
        if (m != null && !m.over) {
            val problem = when {
                m.state == MissionState.NEEDS_DATA || m.state == MissionState.NEEDS_ANSWER -> m.message
                m.state == MissionState.RUNNING && !m.goesOn -> "The app ended ${m.restarts} times during this test."
                else -> null
            }
            if (problem != null) m = runner.cancel(m.id, problem)
            else {
                change(c.id) { at(CampaignStep.TEST, h.claim).copy(nights = (nights + night()).distinct()) }
                hands.run(m.id)
                m = missions.load(h.missionId)
                // The owner may have ended the campaign while it ran. The mission was stopped then, but not ended.
                if (find(c.id)?.over != false) { m?.takeIf { !it.over }?.let { runner.cancel(it.id, "The campaign ended.") }; return null }
                if (m?.over != true) return m?.message?.ifEmpty { null } ?: "Its test goes on later."
            }
        }
        change(c.id) { at(CampaignStep.DECIDE, "Decides about ${h.short}.") }
        val decided = decide(c, h, m, hands) ?: return hands.hold() ?: "Its test goes on later."
        val saved = change(c.id) {
            with(decided).at(CampaignStep.LEARN, decided.lesson).note(if (decided.problem) CampaignNoteKind.PROBLEM else CampaignNoteKind.RESULT, "${decided.short} ${decided.state.label.lowercase()}. ${decided.lesson}", decided.number)
        }
        return if (saved) null else warning ?: NOT_SAVED
    }

    /** What the mission says about the hypothesis, or null when the work was stopped before that is known. */
    private fun decide(c: Campaign, h: CampaignHypothesis, m: ResearchMission?, hands: Hands): CampaignHypothesis? {
        val done = h.copy(tested = m?.let(ResearcherLimits::rules) ?: 0, decidedAtMs = nowMs())
        if (m == null) return done.copy(state = HypothesisState.UNCLEAR, lesson = "The saved test is not on this phone any more.", problem = true)
        if (m.state != MissionState.COMPLETE) return done.copy(state = HypothesisState.UNCLEAR, lesson = m.message.ifEmpty { m.state.label }, problem = true)
        val passed = m.accepted.filter { it.planId != null }
        if (passed.isNotEmpty()) {
            val best = passed.maxBy { it.expectancyR ?: 0.0 }
            val rule = QuestionRule(best.origin, best.draft.recipe, best.planId!!)
            val made = engines.make(best.planId, best.origin, m.id, c.id) { hands.hold() != null }
            if (made is FoundEngines.Result.Refused && hands.hold() != null) return null
            val e = made.engine
            val text = when {
                e == null -> "No engine was made of it. ${(made as? FoundEngines.Result.Refused)?.reason.orEmpty()}"
                e.stage == FoundStage.REFUSED -> "It becomes no engine. ${e.steps.last().why}"
                else -> "It is engine ${e.short} now and is watched in silence."
            }
            return done.copy(state = HypothesisState.PASSED, passed = rule, engineId = e?.id.orEmpty(), lesson = "${best.origin}: this rule passed every test. $text")
        }
        val long = m.candidates.filter { it.state == CandidateState.TESTED }
        if (long.isEmpty()) return done.copy(state = HypothesisState.FAILED, cause = FailureCause.NO_EDGE, lesson = "The price never moved the way the reason says, so no rule was worth the long test.")
        val (rule, critique) = nearest(long) ?: return done.copy(state = HypothesisState.FAILED, lesson = "No rule passed.")
        // A test that could not tell is no answer about the hypothesis.
        val unclear = critique.cause == FailureCause.FEW_TRADES || rule.couldNotTell
        return done.copy(state = if (unclear) HypothesisState.UNCLEAR else HypothesisState.FAILED, cause = critique.cause, passed = null, lesson = "${rule.origin} came furthest. ${critique.cause.label}. ${critique.cause.lesson} ${rule.sight}".trim(),
            // The rule that came furthest is the one that a next try changes.
            rules = h.rules.sortedByDescending { it.name == rule.origin })
    }

    /** The failed rule that came furthest in the row of checks. */
    private fun nearest(of: List<MissionCandidate>): Pair<MissionCandidate, MissionCritique>? = of.mapNotNull { c -> (c.critique ?: MissionCritique.of(c))?.let { c to it } }.maxWithOrNull(compareBy({ it.second.cause.ordinal }, { it.first.expectancyR ?: -99.0 }))

    // ---- The AI

    /**
     * Asks the model for a hypothesis, when the owner allowed it and it is its turn. The idea of the owner is tested first, so
     * a model always hears at least one result.
     */
    private fun ask(c: Campaign, here: Map<ResearchSeries, Prices>, hands: Hands, can: (ResearchSeries, QxStrategyRecipe) -> Boolean): CampaignHypothesis? {
        val p = c.permission
        val left = p.cap - c.spent
        val last = c.hypotheses.lastOrNull { it.over } ?: return null
        if (!mayAsk(c)) return null
        // The rules of FOT and the model take turns, as long as FOT has one.
        if (last.origin == HypothesisOrigin.AI && CampaignPlanner.next(c, can) != null) return null
        // A model that cannot be asked is tried once a night.
        if (c.log.any { it.kind == CampaignNoteKind.AI && it.hypothesis == 0 && it.night == night() }) return null
        val s = p.markets.filter { m -> can(m, last.rules.first().recipe) || here[m]?.dataset != null }.minByOrNull { m -> c.hypotheses.count { it.market == m && it.origin == HypothesisOrigin.AI } } ?: return null
        val before = hands.spentUsd()
        if (before == null) { change(c.id) { note(CampaignNoteKind.AI, "The record of AI costs cannot be read, so no model was asked.") }; return null }
        // Saved first: an answer that is lost has still been paid for.
        if (!change(c.id) { at(CampaignStep.PLAN, "Asks the AI for the next hypothesis.").copy(aiOpenFromUsd = before.toPlainString()) }) return null
        val answer = try { hands.propose(p.model, here.getValue(s).dataset!!.datasetId, CampaignPlanner.brief(c, s), c.idea, (before + left).toPlainString()) } catch (_: Exception) { QxDiscoveryResult.Blocked("The model gave no usable answer.") }
        val cost = settle(c.id, hands)
        val h = (answer as? QxDiscoveryResult.Proposed)?.draft?.takeIf { can(s, it.recipe) }?.let { CampaignPlanner.fromAi(find(c.id)!!, s, it) }
        change(c.id) { (if (h != null) with(h) else this).note(CampaignNoteKind.AI, if (h != null) "The AI wrote ${h.short}: ${h.claim}" else "The AI gave no new rule. ${(answer as? QxDiscoveryResult.Blocked)?.reason ?: "It was tested already, or it reads what the prices do not hold."}", h?.number ?: 0, cost) }
        return h
    }

    /** The permission still has money for the AI, and the model gave something in one of the last nights. */
    private fun mayAsk(c: Campaign): Boolean = c.permission.model.isNotBlank() && c.spent < c.permission.cap &&
        c.log.filter { it.kind == CampaignNoteKind.AI }.takeLastWhile { it.hypothesis == 0 }.distinctBy { it.night }.size < MAX_PROBLEMS

    /** Books a request that was open when the app ended. Returns why the campaign cannot go on, or null. */
    private fun book(c: Campaign, hands: Hands): String? {
        if (c.aiOpenFromUsd.isEmpty()) return null
        val cost = settle(c.id, hands)
        if (!find(c.id)?.aiOpenFromUsd.isNullOrEmpty()) return "The record of AI costs cannot be read."
        if (cost.isNotEmpty() && cost != "0") change(c.id) { note(CampaignNoteKind.AI, "The answer of the AI was lost when the app ended. It is still paid for.", cost = cost) }
        return null
    }

    /** Adds what was booked since the request began, also when somebody else asked at the same time: rather too much than too little. */
    private fun settle(id: String, hands: Hands): String {
        val c = find(id) ?: return ""
        val from = c.aiOpenFromUsd.toBigDecimalOrNull() ?: return ""
        val cost = ((hands.spentUsd() ?: return "") - from).max(BigDecimal.ZERO)
        change(id) { copy(aiSpentUsd = (spent + cost).stripTrailingZeros().toPlainString(), aiOpenFromUsd = "") }
        return cost.stripTrailingZeros().toPlainString()
    }

    // ---- The found engines

    /** Compares every watched engine with the prices that came since, before a mission can keep them. */
    private fun watch(hands: Hands): String? {
        for (e in engines.toWatch()) {
            hands.hold()?.let { return it }
            if (e.stage == FoundStage.DRAFT) {
                val r = engines.resume(e.id) { hands.hold() != null }
                if (r is FoundEngines.Result.Done) tell(e.campaignId, "${e.short}: ${r.text}")
                continue
            }
            val s = ResearchSeries(ResearchGoal.plain(e.symbol), e.timeframe)
            refresh(s, hands)
            val d = newest(s) ?: continue
            if (book.looked[e.id] == d.datasetId) continue
            val r = engines.watch(e.id) { hands.hold() != null }
            if (r is FoundEngines.Result.Refused && hands.hold() != null) return hands.hold()
            save(book.copy(looked = book.looked + (e.id to d.datasetId)))
            tell(e.campaignId, "${e.short}: ${if (r is FoundEngines.Result.Done) r.text else (r as FoundEngines.Result.Refused).reason}")
        }
        return null
    }

    private fun tell(id: String, text: String) { if (find(id) != null) change(id) { note(CampaignNoteKind.ENGINE, text) } }

    /** True when there is something to do at night: a campaign that may go on, or an engine that waits for new prices. */
    val hasWork: Boolean get() = active?.let { it.state != CampaignState.PAUSED } == true || book.watching && engines.toWatch().isNotEmpty()

    companion object {
        const val NONE = "No campaign runs."
        private const val NOT_SAVED = "The campaign could not be saved."
        private const val MAX_PROBLEMS = 3
        /** Prices that end longer ago are fetched again. */
        private const val OLD_MS = 35 * 86_400_000L
        private const val MAX_LOG = 400
        private const val MAX_CAMPAIGNS = 40
    }
}
