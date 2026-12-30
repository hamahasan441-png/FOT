package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.ai.AdversarialCriticEngine
import com.fot.core.autonomous.ai.CriticProposal
import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.evolution.CandidateRiskReview
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.OosBaseline
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.MatchedReturns
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.paper.PaperForwardEvaluator
import com.fot.core.autonomous.research.ExperimentRecord
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.marketdata.MarketDataService
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.qx.QxFrozenPlan
import com.fot.core.p23.qx.QxFrozenPlanStore
import com.fot.core.p23.qx.QxPlanResult
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxReplayResult
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.StudyClaims
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.SeenData
import com.fot.core.p23.quant.MarketChanges
import com.fot.core.p23.v4.protocol.ResearchProtocol
import com.fot.core.strategy.dsl.RuleText
import com.fot.core.strategy.model.MarketDataNeed
import java.util.Locale

/**
 * The way of a tested rule to an approved one: it becomes a version of the rules for its market, it is
 * compared with the approved version on new bars, and it runs in the paper engine. Every step needs
 * evidence of its own. Nothing here approves, promotes or changes an approved version; that is done by
 * the owner in the confirmation dialog.
 */
class StrategyEvolution(
    private val versions: StrategyVersionStore,
    private val plans: QxFrozenPlanStore,
    private val bridge: QxResearchBridge,
    private val experiments: ImmutableExperimentStore,
    private val missions: MissionStore,
    private val memory: ResearchMemoryStore,
    private val catalog: DatasetCatalog,
    private val tests: ForwardTestStore,
    private val budget: ErrorLedger = ErrorLedger(tests::all),
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    sealed interface Result {
        /** [test] is set after a forward test. */
        data class Done(val version: StrategyVersionRecord, val text: String, val test: ForwardTest? = null) : Result
        data class Refused(val reason: String) : Result
    }

    // ---- From a tested plan to a version

    /** Takes the plan [planId] as a candidate for its market. Tests it again to record its trades, which takes seconds. */
    fun admit(planId: String, interrupted: () -> Boolean = { false }): Result {
        val plan = plans.all()?.firstOrNull { it.specHash == planId } ?: return Result.Refused("The plan is not on this phone, or the saved plans cannot be read.")
        val draft = plan.request.aiDraft ?: return Result.Refused("Only a written rule can become a version.")
        if (plan.request.design < 2) return Result.Refused("This plan was tested with an older, weaker test. Test the rule again.")
        val experiment = ResearchProtocol.experiment(experiments, planId) ?: return Result.Refused("The rule has no finished test.")
        if (experiment.verdict != "ACCEPTED") return Result.Refused("The rule did not pass every test, so it stays a research result.")
        val tried = missions.all() ?: return Result.Refused("The saved missions cannot be read, so it is not known how the rule did on untouched bars.")
        val last = tried.firstNotNullOfOrNull { m -> m.holdout?.takeIf { h -> m.candidates.any { it.number == h.candidate && it.planId == planId } }?.let { m to it } }
        if (last != null && last.second.outcome == HoldoutOutcome.NOT_CONFIRMED) return Result.Refused("The rule failed on untouched bars.")
        val id = strategyId(draft.symbol, draft.timeframe)
        val versionId = "$id@${planId.take(12)}"
        var v = versions.find(versionId)
        if (v == null) {
            val read = SeenData(catalog, memory, plans, missions).until(draft.symbol, plan.request.selection.datasetId) ?: return Result.Refused("Earlier research cannot be read, so it is not known which data it used.")
            // A rule that FOT found by itself is confirmed only by prices that did not exist then.
            val known = if (tried.any { m -> m.question != null && m.candidates.any { it.planId == planId } }) maxOf(read, nowMs()) else read
            val definition = when (val p = plans.restore(planId)) {
                is QxPlanResult.Ready -> p.prepared.spec.strategy
                is QxPlanResult.Blocked -> return Result.Refused(p.reason)
                is QxPlanResult.Saved -> error("Unexpected plan state.")
            }
            val parent = parentPlan(planId, tried)?.let { "$id@${it.take(12)}" }?.takeIf { versions.find(it) != null }
                ?: versions.find("${definition.id}@${definition.version}-r04-${planId.take(8)}")?.versionId
            v = when (val made = versions.createDraftVersion(definition.copy(id = id, version = planId.take(12), name = "${draft.symbol} ${draft.timeframe.label}: ${draft.recipe.summary()}"),
                "The rule passed every test of its plan.", listOf("${draft.recipe.summary()}, tested on ${experiment.metrics["oos.trades"]?.toInt() ?: 0} trades"),
                parametersNew = mapOf(PLAN to planId, KNOWN_TO to known.toString(), HOLDING to (plan.request.maxHoldingBars ?: QxResearchBridge.DEFAULT_HOLDING_BARS).toString()), parentVersionId = parent, experimentIds = listOf(experiment.experimentId), nowMs = nowMs())) {
                is VersionStoreResult.Ok -> made.record
                is VersionStoreResult.Error -> return Result.Refused(made.message)
            }
        }
        if (v.state == PromotionState.REJECTED || v.state == PromotionState.QUARANTINED) return Result.Refused("This version was rejected: ${v.rejectionOrQuarantineReason}")
        // A stopped admission goes on where it was.
        if (v.oosBaseline == null) {
            val prepared = (plans.restore(planId) as? QxPlanResult.Ready)?.prepared ?: return Result.Refused("The data of this plan is not available.")
            val replay = when (val r = bridge.replay(prepared, experiment, interrupted)) {
                is QxReplayResult.Ready -> r.replay
                is QxReplayResult.Unavailable -> return Result.Refused(r.reason)
            }
            if (replay.sameAsStored != true) return Result.Refused("The rule gives other trades today than in its stored test. Test it again.")
            val trades = replay.windows.filter { it.counted }.flatMap { it.trades }
            step(versions.attachResearchMetadata(versionId, OosBaseline(trades.map { it.rMultiple }, experiment.experimentId, trades.groupingBy { it.entryRegime }.eachCount(), nowMs()), null, nowMs()))?.let { return it }
        }
        if (versions.find(versionId)!!.state == PromotionState.DRAFT) step(versions.submitCandidate(versionId, nowMs()))?.let { return it }
        fun number(name: String) = experiment.metrics[name]?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "?"
        if (versions.find(versionId)!!.state == PromotionState.CANDIDATE)
            step(versions.recordBacktest(versionId, evidence("BACKTEST", experiment.experimentId, "${number("fullPeriod.trades")} trades over the development bars, ${number("fullPeriod.netReturnPct")} % after costs.", "PASSED"), nowMs()))?.let { return it }
        if (versions.find(versionId)!!.state == PromotionState.BACKTESTED)
            step(versions.recordWalkForward(versionId, evidence("WALK_FORWARD", experiment.experimentId, "Passed every test of the plan: ${number("oos.trades")} trades in the test windows, mean ${number("oos.expectancyR")} R.", "RESEARCH_SUPPORTED"), nowMs()))?.let { return it }
        if (versions.find(versionId)!!.state == PromotionState.WALK_FORWARD_VALIDATED && last?.second?.outcome == HoldoutOutcome.CONFIRMED) {
            val (mission, h) = last
            step(versions.recordOutOfSample(versionId, evidence("OUT_OF_SAMPLE", "mission:${mission.id}", "Confirmed once on untouched bars: ${h.trades} trades. ${h.reason}", "PASSED"), nowMs()))?.let { return it }
        }
        val ready = versions.find(versionId)!!
        return Result.Done(ready, if (ready.state == PromotionState.WALK_FORWARD_VALIDATED) "The rule is a candidate now. It has not been confirmed on untouched bars yet, so it needs new bars."
            else "The rule is a candidate now. New bars show whether it does better than the approved version.")
    }

    private fun step(r: VersionStoreResult): Result.Refused? = (r as? VersionStoreResult.Error)?.let { Result.Refused(it.message) }

    private fun evidence(kind: String, ref: String, summary: String, verdict: String, policy: String? = null) =
        EvidenceRef(kind, ref, summary, passed = true, verdict = verdict, reproducibleRef = ref, createdAtEpochMs = nowMs(), syntheticResearchOnly = false, policyVersion = policy)

    // ---- New bars

    /** Compares [versionId] with the approved version, or with the simple trend rule when it is that version or there is none. */
    fun forwardTest(versionId: String, interrupted: () -> Boolean = { false }): Result {
        fun no(reason: String) = Result.Refused(reason)
        val v = versions.find(versionId) ?: return no("The version is not on this phone.")
        val planId = v.parametersNew[PLAN] ?: return no("This version did not come from a tested plan.")
        if (!testable(v)) return no("A version in the state ${v.state.name.lowercase().replace('_', ' ')} is not tested any more.")
        val all = plans.all() ?: return no("The saved plans cannot be read.")
        val plan = all.firstOrNull { it.specHash == planId } ?: return no("The plan of this version is not on this phone.")
        val before = tests.all() ?: return no("An earlier forward test cannot be read, so it is not known how often this version was tested.")
        val rival = versions.activeVersion(v.strategyId)?.takeIf { it.versionId != versionId }
        val rivalPlan = rival?.let { r -> all.firstOrNull { it.specHash == r.parametersNew[PLAN] } ?: return no("The plan of the approved version ${r.versionId} is not on this phone.") }
        val draft = plan.request.aiDraft!!
        // A version that passed a test was kept because of those bars. The next test starts after them.
        fun known(version: StrategyVersionRecord): Long? = version.parametersNew[KNOWN_TO]?.toLongOrNull()?.let { read ->
            maxOf(read, before.lastOrNull { it.versionId == version.versionId && it.outcome == ForwardOutcome.BETTER }?.let { it.toMs + draft.timeframe.minutes * 60_000L } ?: 0L)
        }
        val from = maxOf(known(v) ?: return no("It is not known which data this version has seen."), rival?.let { known(it) ?: return no("It is not known which data the approved version has seen.") } ?: 0L)
        /** The market that this rule compares with its own, or null. */
        fun other(p: QxFrozenPlan, version: StrategyVersionRecord) =
            if (MarketDataNeed.OTHER_MARKET in version.definition.requiredMarketData) catalog.get(p.request.selection.datasetId)?.other?.instrument.orEmpty() else null
        val others = listOfNotNull(other(plan, v), rival?.let { other(rivalPlan!!, it) }).distinctBy(ResearchGoal::plain)
        if ("" in others) return no("It is not known any more which other market the rule compares, because its dataset is gone.")
        if (others.size > 1) return no("This version compares ${others[0]} and the approved one ${others[1]}, so no bars can test both.")
        val beside = others.firstOrNull()
        val data = NewBars(catalog, plans::developmentLimit).after(draft.symbol, draft.timeframe, from, WARM_UP, ForwardVerdict.WINDOWS, MarketDataNeed.fields(v.definition.requiredMarketData + rival?.definition?.requiredMarketData.orEmpty()), beside, plans::developmentLimitFrom)
            ?: return no("There are no new bars of ${draft.symbol} ${draft.timeframe.label}${beside?.let { " with $it beside it" }.orEmpty()} after ${MarketDataService.formatUtc(from)}. Import a newer history of this market. Bars that a plan or a mission keeps for its last test are not used.")
        val s = data.series
        val first = data.first
        val end = s.candles.lastIndex
        val need = StatPolicy.DEFAULT.minTrades
        if (s.candles.size - maxOf(first, WARM_UP) < ForwardVerdict.WINDOWS)
            return no("Not enough new bars after indicator warm-up. A test needs $need trades on new bars.")
        val work = SeriesWorkspace(s)
        fun request(p: QxFrozenPlan, version: StrategyVersionRecord) = BacktestLabRequest(version.definition, s, costs = p.request.costs, warmUpBars = WARM_UP, generatedAtEpochMs = v.createdAtEpochMs,
            positionManagement = management(version), workspace = work, startIndex = first, endIndex = end)
        val candidate = request(plan, v)
        val own = MatchedReturns.returns(candidate, first, end, ForwardVerdict.WINDOWS) ?: return no("The new bars could not be tested.")
        // Only the number of trades is told here. A result that was seen would have to count as a look.
        val mine = before.filter { it.versionId == versionId }.takeLastWhile { it.outcome != ForwardOutcome.BETTER }
        val fresh = own.trades.size - (mine.lastOrNull()?.takeIf { it.fromMs >= from }?.trades ?: 0)
        if (fresh < need) return no("The rule made $fresh trades on ${end - first + 1} new bars" + (if (mine.isEmpty()) "" else " since its last test") + ". A test needs $need.")
        if (interrupted()) return no("Stopped.")
        val other = MatchedReturns.returns(if (rival != null) request(rivalPlan!!, rival) else candidate.copy(strategy = ResearchStrategyFactory.baseTrend()), first, end, ForwardVerdict.WINDOWS)
            ?: return no("The rule to compare with could not be tested.")
        val name = if (rival == null) "simple trend rule" else "approved version"
        val level = budget.level(versionId) ?: return no("An earlier test cannot be read, so it is not known how much luck this one may have.")
        val judged = ForwardVerdict.judge(own.returns, other.returns, mine.size + 1, plan.request.seed, name, level) ?: return no("The new bars could not be tested.")
        if (interrupted()) return no("Stopped.")
        val run = PaperForwardEvaluator.run(v.definition, s, first, costs = plan.request.costs, positionManagement = management(v), maxBars = end - first + 1)
        val paper = PaperRun(run.tradeCount, (run.equity / candidate.initialEquity - 1) * 100, run.maxDrawdownPct, run.returnedByRiskBlock, run.passed, run.reason)
        val test = ForwardTest(strategyId = v.strategyId, versionId = versionId, opponentId = rival?.versionId.orEmpty(), look = mine.size + 1, datasetId = data.datasetId, fingerprint = data.fingerprint,
            fromMs = s.candles[first].openTimeEpochMs, toMs = s.candles[end].openTimeEpochMs, bars = end - first + 1, rMultiples = own.trades.map { it.rMultiple }, regimes = own.trades.groupingBy { it.entryRegime }.eachCount(),
            returnPct = own.netReturnPct, opponentPct = other.netReturnPct, holdPct = (s.candles[end].close / s.candles[first].open - 1) * 100, mean = judged.mean, low = judged.own.first, high = judged.own.second,
            difference = judged.difference, differenceLow = judged.differenceRange.first, differenceHigh = judged.differenceRange.second, outcome = judged.outcome, reason = judged.reason, paper = paper, atMs = nowMs(),
            market = MarketChanges.compare(tested(plan), s.candles.subList(first, end + 1)), level = level, chance = judged.chance).let(tests::add) ?: return no("The test could not be saved, so its result does not count.")
        remember(test, draft.symbol, draft.timeframe, plan)
        return decide(v, plan, test, own.trades)
    }

    /** The bars that the rule was tested on, or none when they are gone. */
    private fun tested(plan: QxFrozenPlan): List<Candle> = plan.request.selection.let { sel ->
        (CatalogSeriesProvider(catalog).loadRange(sel.datasetId, sel.fromMs, sel.toMs) as? CatalogLoad.Found)?.series?.candles.orEmpty()
    }

    private fun remember(t: ForwardTest, symbol: String, timeframe: Timeframe, plan: QxFrozenPlan) {
        val claims = StudyClaims(KnowledgeLedger(memory, nowMs), "forward:${t.id}", "strategy-evolution", listOf(t.datasetId), symbol,
            ClaimEvidenceContext(symbol, plan.request.assetClass, timeframe.label, dataToMs = t.toMs + timeframe.minutes * 60_000L), t.look, listOf("Costs are assumed.", "One instrument and one period."))
        val against = t.opponentId.ifEmpty { "the simple trend rule" }
        claims.add("${t.versionId} on ${t.bars} new bars against $against: ${t.outcome.label.lowercase()}. ${t.trades} trades. ${t.reason}", when (t.outcome) {
            ForwardOutcome.BETTER -> ResearchMemoryCategory.VERIFIED_FINDING
            ForwardOutcome.WORSE -> ResearchMemoryCategory.REJECTED_HYPOTHESIS
            ForwardOutcome.UNDECIDED -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
        }, if (t.outcome == ForwardOutcome.WORSE) KnowledgeSubject.NEGATIVE else KnowledgeSubject.STRATEGY, t.versionId)
    }

    /** What the result means for the version. An approved version is never changed. */
    private fun decide(v: StrategyVersionRecord, plan: QxFrozenPlan, t: ForwardTest, trades: List<SimulatedTrade>): Result {
        fun done(text: String) = Result.Done(versions.find(v.versionId)!!, text, t)
        val ref = "forward:${t.id}"
        val against = if (t.opponentId.isEmpty()) "the simple trend rule" else "the approved version"
        if (v.state == PromotionState.PROMOTED) return done(when (t.outcome) {
            ForwardOutcome.BETTER -> "The approved version still does better than $against and than doing nothing."
            ForwardOutcome.WORSE -> "The approved version does worse than $against or loses money. It was not changed. You can go back to an earlier version or compare a candidate."
            ForwardOutcome.UNDECIDED -> "The new bars do not show whether the approved version still works."
        })
        return when (t.outcome) {
            ForwardOutcome.UNDECIDED -> done("The new bars decide nothing. The candidate waits for more of them.")
            ForwardOutcome.WORSE -> {
                step(versions.rejectVersion(v.versionId, "Worse than $against, or a loss, on new bars ($ref).", nowMs()))?.let { return it }
                done("The candidate does worse than $against or loses money. It is rejected, and the result stays in the memory.")
            }
            ForwardOutcome.BETTER -> when (v.state) {
                PromotionState.WALK_FORWARD_VALIDATED -> {
                    step(versions.recordOutOfSample(v.versionId, evidence("OUT_OF_SAMPLE", ref, "Better than $against on ${t.bars} new bars. ${t.reason}", "PASSED"), nowMs()))?.let { return it }
                    done("Better than $against. This is the first confirmation on new bars; one more test with later bars is needed.")
                }
                PromotionState.OUT_OF_SAMPLE_VALIDATED -> {
                    if (!t.paper.passed) return done("Better than $against, but the paper engine with its risk limits made no profit: ${t.paper.reason}")
                    step(versions.recordPaperForward(v.versionId, evidence("PAPER_FORWARD", ref, "Better than $against on ${t.bars} new bars. Paper engine: ${t.paper.trades} trades, ${signed(t.paper.returnPct)}.", "PASSED"), nowMs()))?.let { return it }
                    review(v, plan, t, trades)
                }
                else -> review(v, plan, t, trades)
            }
        }
    }

    /** The risk engine and the critic. Both must pass before the owner is asked. */
    private fun review(v: StrategyVersionRecord, plan: QxFrozenPlan, t: ForwardTest, trades: List<SimulatedTrade>): Result {
        fun done(text: String) = Result.Done(versions.find(v.versionId)!!, text, t)
        val ref = "forward:${t.id}"
        if (versions.find(v.versionId)!!.state != PromotionState.PAPER_FORWARD_TESTED) return done("Better than its opponent on the new bars.")
        val risk = CandidateRiskReview.review(trades, 100_000.0, v.definition, 100.0, synthetic = false)
        if (!risk.passed) return done("The candidate passed on new bars, but not the risk review: ${risk.summary}")
        step(versions.recordRiskReview(v.versionId, evidence("RISK_VALIDATION", ref, risk.summary, "PASSED", RiskEngine.POLICY_VERSION), nowMs()))?.let { return it }
        val experiment = ResearchProtocol.experiment(experiments, plan.specHash)
        val critic = AdversarialCriticEngine.review(CriticProposal("forward-${t.id.take(12)}", v.versionId, v.name, experiment?.verdict ?: "INCONCLUSIVE",
            fullPeriodExpectancyR = experiment?.metrics?.get("oos.expectancyR"), oosTestWindows = 1, oosTestTrades = t.trades, oosExpectancyR = t.rMultiples.average(), overfitWarning = experiment?.verdict != "ACCEPTED",
            lookAheadGuard = experiment?.lookAheadGuard == true, costsModelled = plan.request.costs.isCostly, alternativeExplanations = listOfNotNull(plan.request.aiDraft?.recipe?.alternative),
            evidenceRefs = listOfNotNull(experiment?.experimentId, ref), riskReviewState = risk.state.name))
        if (critic.verdict != "APPROVE") return done("The candidate passed on new bars, but not the critic: ${critic.summary}")
        step(versions.recordCriticReview(v.versionId, evidence("CRITIC_REVIEW", critic.reviewId, critic.summary, critic.verdict), nowMs()))?.let { return it }
        return done("The candidate passed every step. It becomes the approved version only when you approve and confirm it.")
    }

    // ---- Where the rules come from

    /** Every rule that was frozen on this phone, oldest first, or null when the saved plans or missions cannot be read. */
    fun genealogy(): List<StrategyNode>? {
        val tried = missions.all() ?: return null
        val made = versions.all().filter { PLAN in it.parametersNew }.associateBy { it.parametersNew.getValue(PLAN) }
        return plans.all()?.mapNotNull { p ->
            val draft = p.request.aiDraft ?: return@mapNotNull null
            val (mission, candidate) = home(p.specHash, tried) ?: (null to null)
            StrategyNode(p.specHash, draft.symbol, draft.timeframe, draft.recipe, RuleText.parts(QxRecipeCompiler.compile(draft, p.request.assetClass, p.request.frozenAtMs)), candidate?.origin ?: "Written by hand or by an AI model", parentPlan(p.specHash, tried), p.request.frozenAtMs,
                ResearchProtocol.experiment(experiments, p.specHash), mission?.holdout?.takeIf { it.candidate == candidate?.number }?.outcome, made[p.specHash])
        }?.sortedWith(compareBy({ it.createdAtMs }, { it.planId }))
    }

    private fun home(planId: String, tried: List<ResearchMission>): Pair<ResearchMission, MissionCandidate>? =
        tried.sortedBy { it.createdAtMs }.firstNotNullOfOrNull { m -> m.candidates.firstOrNull { it.planId == planId }?.let { m to it } }

    private fun parentPlan(planId: String, tried: List<ResearchMission>): String? =
        home(planId, tried)?.let { (m, c) -> c.refines?.let { n -> m.candidates.firstOrNull { it.number == n }?.planId } }

    companion object {
        /** Entries of [StrategyVersionRecord.parametersNew]. */
        const val PLAN = "plan"
        const val KNOWN_TO = "knownToMs"
        private const val HOLDING = "maxBarsInTrade"
        /** Bars that warm the indicators up before the first trade of a test or of a live chart. */
        internal val WARM_UP = WalkForwardConfig().warmUpBars.coerceAtLeast(200)
        private val TESTABLE = setOf(PromotionState.WALK_FORWARD_VALIDATED, PromotionState.OUT_OF_SAMPLE_VALIDATED, PromotionState.PAPER_FORWARD_TESTED, PromotionState.HUMAN_APPROVAL, PromotionState.PROMOTED)

        /** How a version ends its trades. It is part of the test, but the definition of a rule has no place for it. */
        fun management(version: StrategyVersionRecord) = PositionManagement(maxBarsInTrade = version.parametersNew[HOLDING]?.toIntOrNull())

        /** True for a version that came from a tested rule. */
        fun isRule(version: StrategyVersionRecord) = PLAN in version.parametersNew

        /** True when [version] was made for this market. */
        fun fits(version: StrategyVersionRecord, symbol: String, timeframe: Timeframe) = version.strategyId == strategyId(symbol, timeframe)

        fun testable(version: StrategyVersionRecord) = !version.archived && version.state in TESTABLE

        /** All rules for one market and bar length are versions of one strategy, so one of them can be the approved one. */
        fun strategyId(symbol: String, timeframe: Timeframe) = "rule.${ResearchGoal.plain(symbol).lowercase()}.${timeframe.label.lowercase()}"

        /** The market and bar length of a rule version, read back from [strategyId], or null for any other strategy. */
        fun market(version: StrategyVersionRecord): Pair<String, Timeframe>? {
            val (rule, symbol, label) = version.strategyId.split('.').takeIf { it.size == 3 } ?: return null
            val timeframe = Timeframe.entries.find { it.label.lowercase() == label }
            return if (rule == "rule" && timeframe != null) symbol.uppercase() to timeframe else null
        }

        private fun signed(x: Double) = String.format(Locale.ROOT, "%+.1f %%", x)
    }
}

/** One frozen rule, with the rule it was changed from and what became of it. */
class StrategyNode(
    val planId: String,
    val symbol: String,
    val timeframe: Timeframe,
    val recipe: QxStrategyRecipe,
    /** What the rule is made of, each part with its name. */
    val parts: List<Pair<String, String>>,
    val origin: String,
    val parentPlanId: String?,
    val createdAtMs: Long,
    val experiment: ExperimentRecord?,
    val holdout: HoldoutOutcome?,
    val version: StrategyVersionRecord?,
)
