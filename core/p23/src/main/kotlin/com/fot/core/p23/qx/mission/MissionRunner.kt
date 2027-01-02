package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.MarketStress
import com.fot.core.autonomous.execution.MatchedReturns
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.RandomEntryTest
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.live.LiveMarket
import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.autonomous.live.ResearchRole
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.stats.StatMath
import com.fot.core.autonomous.stats.StatOutcome
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.autonomous.stats.TestSight
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.factory.ArtifactFactory
import com.fot.core.p23.agent.factory.ArtifactResult
import com.fot.core.p23.agent.factory.ArtifactState
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.agent.knowledge.KnowledgeQuery
import com.fot.core.p23.agent.knowledge.KnowledgeSearchResult
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.quotes.QuoteArchive
import com.fot.core.p23.qx.mission.levels.LevelResearch
import com.fot.core.p23.qx.mission.levels.LevelRequest
import com.fot.core.p23.qx.mission.levels.UtcRange
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.omega.dna.DnaBench
import com.fot.core.p23.omega.dna.DnaResult
import com.fot.core.p23.omega.dna.DnaSearch
import com.fot.core.p23.omega.dna.DnaStart
import com.fot.core.p23.omega.dna.DnaTrial
import com.fot.core.p23.omega.dna.Gene
import com.fot.core.p23.omega.dna.GeneKind
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.omega.dna.SearchEnd
import com.fot.core.p23.omega.dna.SearchStore
import com.fot.core.p23.omega.dna.Sides
import com.fot.core.p23.omega.dna.StrategyDna
import com.fot.core.p23.omega.research.ResearchDirector
import com.fot.core.p23.quant.factor.FactorMarket
import com.fot.core.p23.qx.researcher.SchoolLibrary
import com.fot.core.p23.qx.researcher.SchoolReadings
import com.fot.core.p23.quant.level.LevelFeature
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxBrainRegistry
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.QxFactorComparison
import com.fot.core.p23.qx.QxFormulaDiscovery
import com.fot.core.p23.qx.QxFrozenPlanStore
import com.fot.core.p23.qx.QxLevelResearch
import com.fot.core.p23.qx.QxMoveResearch
import com.fot.core.p23.qx.QxPatternResearch
import com.fot.core.p23.qx.QxPlanResult
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxReplayResult
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.qx.QxResearchIdea
import com.fot.core.p23.qx.QxResearchPreparation
import com.fot.core.p23.qx.QxResearchRequest
import com.fot.core.p23.qx.QxShapeResearch
import com.fot.core.p23.qx.QxSpecialists
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.StudyClaims
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.p23.v4.protocol.ProtocolRunStatus
import com.fot.core.p23.v4.protocol.ResearchDossier
import com.fot.core.p23.v4.protocol.ResearchProtocol
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Does the research that one sentence of the owner asks for. It owns the order of the work, the
 * budget and the reserved data. Every number comes from the studies and the protocol that the owner
 * can also start by hand.
 *
 * Nothing is random and nothing is kept only in memory: a mission that is stopped, also by the
 * system, goes on where it was and gives the same result.
 */
class MissionRunner(
    private val store: MissionStore,
    private val catalog: FileDatasetCatalog,
    private val bridge: QxResearchBridge,
    private val plans: QxFrozenPlanStore,
    private val experiments: ImmutableExperimentStore,
    private val memory: ResearchMemoryStore,
    private val trials: TrialRegistry?,
    private val knowledge: (KnowledgeQuery) -> KnowledgeSearchResult,
    private val runPlan: (String, OptimizationCancellation) -> ResearchDossier,
    /** Asks the model of the mission for one rule. The text holds the instruction and results of the development data. */
    private val propose: (ResearchMission, DatasetSource.Catalog, String) -> QxDiscoveryResult,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** Keeps the level model of a finished study. */
    private val learn: (QxLevelResearch.Result.Done) -> Unit = {},
    /** Keeps the formulas that held, or null when nothing can be kept. */
    private val artifacts: ArtifactFactory? = null,
    /** Keeps every strategy that a search tries, or null when a stopped search may begin again. */
    private val searches: SearchStore? = null,
    /** What all research of this phone stores now, for the limit of a mission. */
    private val storedBytes: () -> Long = { 0L },
    private val quotes: QuoteArchive? = null,
    private val calendar: com.fot.core.p23.marketdata.news.EconomicCalendar? = null,
) {
    sealed interface Created {
        data class Saved(val mission: ResearchMission, val reused: Boolean = false) : Created
        data class Refused(val reason: String) : Created
    }

    /** [datasetId] is a dataset that the owner chose, or empty to look for one. */
    fun create(text: String, budget: MissionBudget, model: String = "", datasetId: String = "", notBeforeMs: Long? = null,
        requestId: String = "", original: String = ""): Created = try {
        synchronized(creation) {
            store.exclusive("create", { Created.Refused("Another mission is being saved. Check the queue.") }) {
                createText(text, budget, model, datasetId, notBeforeMs, requestId, original)
            }
        }
    } catch (_: java.io.IOException) { Created.Refused("The research folder is unavailable.") }

    private fun createText(text: String, budget: MissionBudget, model: String, datasetId: String, notBeforeMs: Long?,
                           requestId: String, original: String): Created {
        if (requestId.isNotEmpty() && !requestId.matches(Regex("[a-zA-Z0-9._-]{1,128}")) ||
            original.length > ResearchGoal.MAX_TEXT) return Created.Refused("Invalid research request.")
        val mandate = if (requestId.isEmpty()) null else MissionMandate(
            MissionForm(datasetId, 0, 0, text, budget, model, requestId = requestId, originalGoal = original),
            notBeforeMs, "", automaticRange = true).freeze()
        if (mandate != null) store.all()?.firstOrNull { it.mandate?.form?.requestId == requestId }?.let {
            return if (it.mandate == mandate) Created.Saved(it, reused = true)
            else Created.Refused("The original proposal already has a different approved configuration.")
        }
        if (notBeforeMs != null && notBeforeMs <= nowMs()) return Created.Refused("Choose a start time in the future.")
        if (text.trim().length !in 8..ResearchGoal.MAX_TEXT) return Created.Refused("Write what to research in 8 to ${ResearchGoal.MAX_TEXT} characters.")
        budget.problem()?.let { return Created.Refused(it) }
        if (budget.aiProposals > 0 && model.isBlank()) return Created.Refused("AI proposals need a model. Choose one or set the number of proposals to 0.")
        if (store.all() == null) return Created.Refused("An earlier mission cannot be read. It may reserve data, so no new mission starts.")
        val goal = ResearchGoal.parse(text, catalog.list().map { it.instrument }).forMission()
        val mission = ResearchMission(java.util.UUID.randomUUID().toString(), nowMs(), goal, budget, model.trim(), datasetId, mandate = mandate,
            turn = notBeforeMs?.let { MissionTurn.NORMAL }, notBeforeMs = notBeforeMs)
        return runCatching { store.save(mission); Created.Saved(mission) }.getOrElse { Created.Refused(it.message ?: "The mission could not be saved.") }
    }

    /**
     * A mission from the form: one dataset, exact dates and an idea that may be empty. An instruction that names another
     * market or timeframe than the dataset is refused here, before anything runs. [proposedBy] names who wrote it down when it was
     * not the owner. It never starts here.
     */
    fun create(form: MissionForm, proposedBy: String = "", notBeforeMs: Long? = null): Created = try {
        synchronized(creation) {
            store.exclusive("create", { Created.Refused("Another mission is being saved. Check the queue.") }) {
                createOnce(form, proposedBy, notBeforeMs)
            }
        }
    } catch (_: java.io.IOException) { Created.Refused("The research folder is unavailable.") }

    private fun createOnce(form: MissionForm, proposedBy: String, notBeforeMs: Long?): Created {
        if (form.originalGoal.length > ResearchGoal.MAX_TEXT || listOf(form.requestId, form.parentMission, form.taskId).any {
                it.isNotEmpty() && !it.matches(Regex("[a-zA-Z0-9._-]{1,128}"))
            }) return Created.Refused("Invalid goal or proposal reference.")
        val mandate = MissionMandate(form, notBeforeMs, proposedBy).freeze()
        val previous = store.all() ?: return Created.Refused("An earlier mission cannot be read. It may reserve data, so no new mission starts.")
        if (form.requestId.isNotEmpty()) previous.firstOrNull { it.mandate?.form?.requestId == form.requestId }?.let {
            return if (it.mandate == mandate) Created.Saved(it, reused = true)
            else Created.Refused("This version was already saved. Review a new version before changing the scope.")
        }
        if (form.parentMission.isNotEmpty() && previous.none { it.id == form.parentMission })
            return Created.Refused("The parent mission is missing.")
        if (notBeforeMs != null && proposedBy.isNotEmpty()) return Created.Refused("Only the owner can schedule a mission.")
        if (notBeforeMs != null && notBeforeMs <= nowMs()) return Created.Refused("Choose a start time in the future.")
        val d = catalog.get(form.datasetId) ?: return Created.Refused("Choose the data of the mission.")
        val request = form.levels
        if (request == null) refuses(d)?.let { return Created.Refused(it) }
        else {
            if (form.tournament || form.model.isNotBlank()) return Created.Refused("A level study is a local, fixed comparison.")
            if (form.fromMs < 0 || form.toMs <= form.fromMs || form.toMs == Long.MAX_VALUE) return Created.Refused("Invalid M5 date range.")
            val range = UtcRange(form.fromMs, form.toMs + 1)
            request.sourceProblem(d)?.let { return Created.Refused(it) }
            request.problem(form.budget, range)?.let { return Created.Refused(it) }
            val reserve = request.calendar?.schedule(range)?.reserve
            if (reserve != null && !request.exploratory) {
                LevelRequest.exposureNote(d.instrument, reserve)?.let { return Created.Refused(it) }
                if (range.until > nowMs()) return Created.Refused("Wait for the requested UTC months to finish before starting.")
            }
        }
        val step = d.resolution.timeframe!!
        if (form.fromMs >= form.toMs) return Created.Refused("The first day must be before the last one.")
        if (form.toMs < d.timeRangeUtc.firstEventMs || form.fromMs > d.timeRangeUtc.lastEventMs)
            return Created.Refused("The dataset holds ${KnowledgePack.day(d.timeRangeUtc.firstEventMs)} to ${KnowledgePack.day(d.timeRangeUtc.lastEventMs)}, and none of the chosen days.")
        if (form.tournament) {
            if (form.budget.searchTrials < StrategyTournament.LIMIT) return Created.Refused("A tournament needs a budget of ${StrategyTournament.LIMIT} strategies.")
            if (form.budget.aiProposals != 0 || form.idea.isNotBlank()) return Created.Refused("A tournament has a fixed roster. Leave the idea blank and set AI proposals to zero.")
        }
        val idea = form.idea.trim()
        if (idea.length > ResearchGoal.MAX_TEXT) return Created.Refused("Write the idea in at most ${ResearchGoal.MAX_TEXT} characters.")
        form.budget.problem()?.let { return Created.Refused(it) }
        if (form.budget.aiProposals > 0 && form.model.isBlank()) return Created.Refused("AI proposals need a model. Choose one or set the number of proposals to 0.")
        val said = ResearchGoal.parse(idea, catalog.list().map { it.instrument })
        if (said.symbols.isNotEmpty() && !said.matches(d.instrument)) return Created.Refused("The idea is about ${said.market} and the chosen dataset holds ${d.instrument}.")
        if (said.timeframe != null && said.timeframe != step) return Created.Refused("The idea names ${said.timeframe.label} bars and the chosen dataset has ${step.label}.")
        val text = if (request != null) idea.ifEmpty { "Predict bounce or break before the first touch on ${d.instrument} M5 and test confirmation after costs." }
        else if (form.tournament) "Strategy tournament on ${d.instrument} ${step.label} after costs." else idea.ifEmpty { "Find a strategy for ${d.instrument} ${step.label} that holds after costs." }
        // The dates of the form count, whatever length the idea names.
        val goal = said.copy(text = text, topics = if (form.tournament) listOf(MissionTopic.STRATEGIES) else said.topics, market = d.instrument, symbols = listOf(ResearchGoal.plain(d.instrument)), timeframe = step, days = null, fromMs = form.fromMs, toMs = form.toMs)
        val mission = ResearchMission(java.util.UUID.randomUUID().toString(), nowMs(), goal, form.budget, form.model.trim(), d.datasetId, proposedBy = proposedBy, tournament = form.tournament, mandate = mandate,
            turn = notBeforeMs?.let { MissionTurn.NORMAL }, notBeforeMs = notBeforeMs)
        return runCatching { store.save(mission); Created.Saved(mission) }.getOrElse { Created.Refused(it.message ?: "The mission could not be saved.") }
    }

    /** Everything that the searches of a mission have tried, oldest first. */
    fun searched(id: String): List<SavedSearch> = searches?.all(id).orEmpty()

    /** A mission for a question that FOT chose. It never costs AI requests and never opens the reserved bars. */
    fun create(question: MissionQuestion, datasetId: String, budget: MissionBudget): Created {
        budget.copy(aiProposals = 0).problem()?.let { return Created.Refused(it) }
        if (store.all() == null) return Created.Refused("An earlier mission cannot be read. It may reserve data, so no new mission starts.")
        val goal = ResearchGoal(question.text.take(ResearchGoal.MAX_TEXT), question.symbol, listOf(ResearchGoal.plain(question.symbol)), question.timeframe, null, question.topics)
        // The question already froze its candidates. Do not silently run an extra DNA search on transfers.
        val limits = budget.copy(aiProposals = 0, aiCapUsd = "", searchTrials = if (question.fixed) 0 else budget.searchTrials)
        val mission = ResearchMission(java.util.UUID.randomUUID().toString(), nowMs(), goal, limits, datasetId = datasetId, question = question)
        return runCatching { store.save(mission); Created.Saved(mission) }.getOrElse { Created.Refused(it.message ?: "The mission could not be saved.") }
    }

    /** The owner stops a mission that waits for the phone or was interrupted. It no longer goes on by itself. */
    fun pause(id: String): ResearchMission? {
        val m = store.load(id) ?: return null
        return if (m.state == MissionState.WAITS || m.state == MissionState.RUNNING) m.copy(state = MissionState.PAUSED, message = PAUSED).also(store::save) else m
    }

    /** Gives a mission that did not begin, or that the owner paused, a place in the queue. Null takes it out. */
    fun queue(id: String, turn: MissionTurn?): ResearchMission? {
        val m = store.load(id) ?: return null
        return if (m.turn == turn || turn != null && m.state != MissionState.READY && m.state != MissionState.PAUSED) m else m.copy(turn = turn, notBeforeMs = if (turn == null) null else m.notBeforeMs).also(store::save)
    }

    /** Stops a mission for good. What it learned stays. */
    fun cancel(id: String, why: String = "Cancelled by the owner."): ResearchMission? {
        val m = store.load(id) ?: return null
        if (m.state.finished) return m
        return m.copy(state = MissionState.CANCELLED, message = why, turn = null, notBeforeMs = null).also(store::save)
    }

    /** The owner accepts a shorter history than the instruction names, or chooses a dataset. */
    fun answer(id: String, acceptShorter: Boolean = false, datasetId: String = ""): ResearchMission? {
        val m = store.load(id) ?: return null
        if (m.state.finished || m.data != null || m.levelRequest != null) return m
        return m.copy(state = MissionState.READY, message = "", acceptShorter = acceptShorter || m.acceptShorter, datasetId = datasetId.ifEmpty { m.datasetId }).also(store::save)
    }

    /** Works until the mission is complete, needs something or [token] is cancelled. [changed] sees every saved state. */
    fun run(id: String, token: OptimizationCancellation, changed: (ResearchMission) -> Unit = {}): ResearchMission? =
        store.exclusive("run", { store.load(id) }) { runExclusive(id, token, changed) }

    private fun runExclusive(id: String, token: OptimizationCancellation, changed: (ResearchMission) -> Unit): ResearchMission? {
        val m = store.load(id) ?: return null
        if (m.state.finished || (m.notBeforeMs ?: 0L) > nowMs()) return m
        // A saved mission that still runs is one whose app was ended.
        return Work(if (m.state == MissionState.RUNNING) m.copy(restarts = m.restarts + 1) else m, token, changed).run()
    }

    private class Halt(val state: MissionState, message: String) : Exception(message)
    private class Result(val summary: String, val facts: List<String> = emptyList())

    private inner class Work(var m: ResearchMission, val token: OptimizationCancellation, val changed: (ResearchMission) -> Unit) {
        private var clock = working()
        private val spent get() = m.usedMs + (working() - clock).coerceAtLeast(0L)

        /** Time without the pauses that only let the owner follow a test. A slower view must not leave fewer tests in the budget. */
        private fun working() = nowMs() - ResearchProbe.heldMs()
        private val overTime get() = spent >= m.budget.maxMinutes * 60_000L
        private val overStorage get() = m.storedAtStart >= 0 && storedBytes() - m.storedAtStart > m.budget.maxStorageMb * 1_048_576L
        private val usedUp get() = overTime || overStorage
        private val data get() = m.data!!
        private var loaded: MarketSeries? = null
        private val levels by lazy {
            LevelResearch(store, catalog, quotes, calendar, memory, { m }, ::save, ::seenUntil, { plans.developmentLimitFrom(it, checkNotNull(m.mandate).form.fromMs) }, nowMs,
                guard = {
                    pausePoint()
                    if (usedUp) throw Halt(MissionState.FAILED, if (overTime) "Approved time exhausted." else "Approved storage exhausted.")
                },
                remaining = { m.budget.maxStorageMb * 1_048_576L - maxOf(0L, storedBytes() - m.storedAtStart) },
            )
        }

        fun save(next: ResearchMission) {
            val checkpointAt = working()
            val candidate = next.copy(usedMs = m.usedMs + (checkpointAt - clock).coerceAtLeast(0L))
            // A failed write cannot turn the next in-memory result into a committed one.
            m = store.checkpoint(candidate)
            clock = checkpointAt
            changed(m)
        }

        fun run(): ResearchMission {
            try {
                save(m.copy(state = MissionState.RUNNING, message = "", blocked = false, turn = null, notBeforeMs = null, storedAtStart = if (m.storedAtStart < 0) storedBytes() else m.storedAtStart))
                say(ResearchEventKind.RESEARCH_STARTED, m.goal.text)
                while (true) {
                    val step = m.nextStep ?: break
                    pausePoint()
                    val r = watched(step) {
                        if (m.levelRequest != null && step != MissionStep.REPORT) {
                            try {
                                levels.step(step).let { Result(it.first, it.second) }
                            } catch (e: IllegalArgumentException) {
                                throw Halt(MissionState.FAILED, e.message ?: "Invalid level study.")
                            } catch (e: IllegalStateException) {
                                throw Halt(MissionState.FAILED, e.message ?: "Cannot verify the level study.")
                            }
                        } else when (step) {
                        MissionStep.GOAL -> goal()
                        MissionStep.DATA -> findData()
                        MissionStep.QUALITY -> quality()
                        MissionStep.RESERVE -> reserve()
                        MissionStep.BASELINE -> baseline()
                        MissionStep.BEHAVIOUR -> behaviour()
                        MissionStep.KNOWLEDGE -> known()
                        MissionStep.STUDY -> study()
                        MissionStep.SEARCH -> search()
                        MissionStep.CANDIDATES -> candidates()
                        MissionStep.TEST -> test()
                        MissionStep.CRITIQUE -> critique()
                        MissionStep.REFINE -> refine()
                        MissionStep.HOLDOUT -> holdout()
                        MissionStep.LEARN -> learn()
                        MissionStep.REPORT -> report()
                    } }
                    save(m.copy(log = m.log + MissionLogEntry(step, r.summary, r.facts, nowMs()), restarts = 0))
                }
                save(m.copy(state = MissionState.COMPLETE, message = ""))
                say(ResearchEventKind.RESEARCH_COMPLETED, MissionReport.conclusion(m))
            } catch (e: Halt) {
                say(if (e.state == MissionState.FAILED) ResearchEventKind.RESEARCH_COMPLETED else ResearchEventKind.RESEARCH_WAITING, "${e.state.label}. ${e.message}")
                try {
                    save(m.copy(state = e.state, message = e.message.orEmpty(), blocked = e.state == MissionState.FAILED))
                } catch (_: Exception) {
                    m = m.copy(state = MissionState.FAILED, blocked = true,
                        message = "Could not checkpoint the interruption. The last durable checkpoint is authoritative.")
                    changed(m)
                }
            } catch (e: Exception) {
                val text = "${m.nextStep?.label ?: "End"}: ${e.message ?: e.javaClass.simpleName}"
                say(ResearchEventKind.RESEARCH_COMPLETED, text)
                runCatching { save(m.copy(state = MissionState.FAILED, message = text)) }.onFailure { m = m.copy(state = MissionState.FAILED, message = text); changed(m) }
            }
            return m
        }

        // ---- What a watching chart is told

        /** The market of the mission and the bars that may be seen. The reserved bars at the end are never part of an event. */
        private fun live() = m.data?.let { LiveMarket(it.instrument, it.timeframe.label, it.datasetId, m.levelRun?.plan?.synthetic ?: (m.levelRequest != null && catalog.get(it.datasetId)?.isSynthetic == true)) }

        private fun say(kind: ResearchEventKind, text: String, subject: String = "", role: ResearchRole = ResearchRole.MASTER_AI, source: String = "mission:${m.id}") {
            if (ResearchProbe.current() == null) return
            val d = m.data?.takeIf { it.developmentBars > 0 }
            val tell = { ResearchProbe.role(role) { ResearchProbe.current()!!.emit(kind, subject, d?.fromMs, d?.developmentToMs, text = text, source = source) } }
            live()?.let { ResearchProbe.market(it, tell) } ?: tell()
        }

        private fun <T> watched(step: MissionStep, work: () -> T): T {
            if (ResearchProbe.current() == null) return work()
            val role = when (step) {
                MissionStep.BEHAVIOUR -> ResearchRole.STRUCTURE
                MissionStep.QUALITY, MissionStep.RESERVE, MissionStep.TEST, MissionStep.HOLDOUT -> ResearchRole.VALIDATION
                MissionStep.CRITIQUE, MissionStep.REFINE -> ResearchRole.RISK
                MissionStep.SEARCH -> ResearchRole.MATH
                else -> ResearchRole.MASTER_AI
            }
            say(ResearchEventKind.STAGE_STARTED, step.label, step.name, role)
            // The last test reads bars that stay hidden, so none of its trades is shown.
            val show = { if (step == MissionStep.HOLDOUT) ResearchProbe.quietly(work) else work() }
            val result = live()?.let { ResearchProbe.market(it, show) } ?: show()
            say(ResearchEventKind.STAGE_COMPLETED, step.label, step.name, role)
            return result
        }

        private fun sayEvidence(role: ResearchRole, kind: ResearchEventKind, e: MissionEvidence) {
            if (ResearchProbe.current() == null) return
            ResearchProbe.role(role) {
                if (e.drawings.isEmpty()) say(kind, "${e.title}. ${e.formula.ifEmpty { e.text }}", e.formula, role)
                else e.drawings.take(MAX_SAID).forEach { d ->
                    ResearchProbe.current()!!.emit(kind, d.id, d.anchors.minOf { it.timeMs }, d.anchors.maxOf { it.timeMs }, d.anchors.maxOf { it.price }, d.anchors.minOf { it.price }, e.title, source = "mission:${m.id}")
                }
            }
        }

        private fun pausePoint() { 
            if (!token.isCancelled) return
            token.phoneReason?.let { throw Halt(MissionState.WAITS, it) }
            throw Halt(MissionState.PAUSED, PAUSED)
        }

        // ---- What to research and with which data

        private fun goal(): Result {
            val g = m.goal
            if (g.symbols.isEmpty() && m.datasetId.isEmpty()) throw Halt(MissionState.NEEDS_ANSWER, "The instruction names no instrument that FOT knows. Choose a dataset for this mission.")
            m.question?.let { q -> return Result("${if (m.ofCampaign) "A hypothesis of your campaign." else "FOT chose this question by itself."} ${q.why}", listOf("Kind of question: ${q.kind.label}") + q.rules.map { "${it.name}: ${it.recipe.hypothesis}" }) }
            return Result("Research ${g.topics.joinToString { it.label.lowercase() }}" + (if (g.market.isEmpty()) "" else " of ${g.market}") + ".", listOfNotNull(
                g.timeframe?.let { "Timeframe: ${it.label}" } ?: "The instruction names no timeframe.",
                if (g.fromMs != null && g.toMs != null) "History: ${KnowledgePack.day(g.fromMs)} to ${KnowledgePack.day(g.toMs)}, chosen by the owner" else g.days?.let { "History: $it days" } ?: "The instruction names no length of history, so all of it is used.",
                "Specialists: " + QxSpecialists.forMission(g.topics, m.budget.aiProposals > 0).let { ids -> "${ids.size} of ${QxSpecialists.all.size}. " + ids.joinToString { id -> QxBrainRegistry.get(id)!!.name } } + ".",
            ))
        }

        private fun findData(): Result {
            val g = m.goal
            val step = g.timeframe
            val what = listOfNotNull(g.market.ifEmpty { null }, step?.label).joinToString(" ")
            val chosen = if (m.datasetId.isNotEmpty()) {
                val d = catalog.get(m.datasetId) ?: throw Halt(MissionState.NEEDS_DATA, "The chosen dataset is not in the catalog any more.")
                if (g.symbols.isNotEmpty() && !g.matches(d.instrument)) throw Halt(MissionState.NEEDS_ANSWER, "The instruction is about ${g.market} and the chosen dataset holds ${d.instrument}.")
                if (step != null && d.resolution.timeframe != step) throw Halt(MissionState.NEEDS_ANSWER, "The instruction names ${step.label} bars and the chosen dataset has ${d.resolution.label}.")
                listOf(d)
            } else catalog.list().filter { g.matches(it.instrument) && it.resolution.timeframe != null && (step == null || it.resolution.timeframe == step) }
            val usable = chosen.filter { FactorMarket.blocked(it) == null && it.resolution.timeframe != null }
            if (usable.isEmpty()) {
                val refused = chosen.firstOrNull()?.let { " ${it.instrument} ${it.resolution.label} is there, but: ${FactorMarket.blocked(it) ?: "it has no bars."}" }.orEmpty()
                val length = g.days?.let { d -> " with $d days" + (step?.let { " (up to ${d * 1_440L / it.minutes} bars)" } ?: "") }.orEmpty()
                throw Halt(MissionState.NEEDS_DATA, "No dataset for $what$length.$refused FOT downloads it by itself from the source of this market once that is connected under Settings, Market data, and the mission goes on. A CSV file can also be imported in Research data.")
            }
            if (step == null && usable.map { it.resolution.timeframe }.distinct().size > 1)
                throw Halt(MissionState.NEEDS_ANSWER, "There are ${usable.joinToString { it.resolution.label }} bars of ${usable.first().instrument}. Choose a dataset for this mission.")
            val d = usable.sortedWith(compareByDescending<DatasetManifest> { covered(it, g.days) }.thenByDescending { it.timeRangeUtc.lastEventMs }.thenBy { it.other != null }.thenBy { it.datasetId }).first()
            val days = covered(d, null)
            val shorter = g.days != null && days < g.days * (if (g.deepResearch) 1.0 else 0.9)
            if (shorter && !m.acceptShorter)
                throw Halt(MissionState.NEEDS_ANSWER, "${d.instrument} ${d.resolution.label} covers $days of ${g.days} days. Import a longer history, $GO_ON the shorter one.")
            val has = d.timeRangeUtc
            // A weekend or a holiday at either end is no missing data.
            if (!m.acceptShorter && (g.fromMs != null && has.firstEventMs > g.fromMs + MAX_EDGE || g.toMs != null && has.lastEventMs < g.toMs - MAX_EDGE))
                throw Halt(MissionState.NEEDS_ANSWER, "${d.instrument} ${d.resolution.label} holds ${KnowledgePack.day(has.firstEventMs)} to ${KnowledgePack.day(has.lastEventMs)}, which is not all of the chosen days. Import the rest, $GO_ON this part.")
            val last = minOf(has.lastEventMs, g.toMs ?: Long.MAX_VALUE)
            val from = maxOf(has.firstEventMs, g.fromMs ?: 0L, g.days?.let { last - it * DAY + finalBarMs(d) } ?: 0L)
            say(ResearchEventKind.DATASET_REQUESTED, "${d.instrument} ${d.resolution.label}", d.datasetId)
            save(m.copy(data = MissionData(d.datasetId, d.fingerprint, d.instrument, d.assetClass, d.resolution.timeframe!!, ChartDatasets.assumedCosts(d), from, last, other = d.other?.instrument.orEmpty())))
            return Result("${d.instrument} ${d.resolution.label} from ${d.from}, $days days.", listOfNotNull(
                "Dataset ${d.datasetId}", "Licence: ${d.licenceText.ifBlank { d.licence.name }}",
                "Assumed costs: ${costText(data.costs)}. They are not the prices of a broker.",
                if (shorter) "Shorter than the ${g.days} days of the instruction. The owner accepted this." else null))
        }

        // Deep requests count the final completed candle. Preserve the windows of earlier missions.
        private fun finalBarMs(d: DatasetManifest) = if (m.goal.deepResearch) d.resolution.timeframe!!.minutes * 60_000L else 0L

        private fun covered(d: DatasetManifest, atMost: Int?): Int {
            val days = ((d.timeRangeUtc.lastEventMs - d.timeRangeUtc.firstEventMs + finalBarMs(d)) / DAY).toInt()
            return if (atMost == null) days else minOf(days, atMost)
        }

        private fun manifest() = catalog.get(data.datasetId)?.takeIf { it.fingerprint == data.fingerprint }
            ?: throw Halt(MissionState.NEEDS_DATA, "The dataset of this mission is not in the catalog any more. Import it again to continue.")

        private fun quality(): Result {
            val d = manifest()
            val q = d.qualityReport
            val rows = d.recordCount + d.rejectedRowCount
            if (d.rejectedRowCount > rows * MAX_REJECTED) throw Halt(MissionState.FAILED, "${d.rejectedRowCount} of $rows rows of the file were not valid. The data is not good enough for research.")
            // A longer gap is a night, a weekend or a holiday for most markets.
            val missing = q.gaps.filter { it.toTimeMs - it.fromTimeMs < DAY / 2 }.sumOf { it.missingBarsEstimate.toLong() }
            val facts = listOfNotNull("${d.recordCount} bars, ${d.rejectedRowCount} rejected rows", "${q.gapCount} gaps, $missing missing bars in gaps of less than half a day",
                "${q.duplicateCount} duplicates, ${q.outOfOrderCount} out of order, ${q.invalidValueCount} invalid values", "Volume: ${d.volumeSemantics.label}") + q.issues.take(3)
            if (missing > d.recordCount * MAX_MISSING) throw Halt(MissionState.FAILED, "$missing bars are missing between ${d.recordCount} bars. The data is not good enough for research.")
            return Result("${d.recordCount} bars, ${q.gapCount} gaps, quality ${q.quality.name.lowercase().replace('_', ' ')}.", facts)
        }

        private fun reserve(): Result {
            val d = manifest()
            val bar = data.timeframe.minutes * 60_000L
            val others = plans.developmentLimitFrom(d.datasetId, data.fromMs) ?: throw Halt(MissionState.FAILED, "The saved plans cannot be read, so it is not known which data they reserve.")
            val percentage = m.budget.holdoutPercent
            if (percentage !in 10..50) throw Halt(MissionState.FAILED, "Invalid final test percentage.")
            val span = data.lastMs - data.fromMs
            val fraction = 100 - percentage
            val offset = span / 100 * fraction + (span % 100) * fraction / 100
            var boundary = minOf(data.fromMs + offset, others)
            if (boundary <= data.fromMs) throw Halt(MissionState.NEEDS_DATA, "Another reservation leaves no development bars in this range.")
            boundary -= Math.floorMod(boundary - data.fromMs, bar)
            val times = series(data.fromMs, boundary - bar).candles
            if (m.goal.deepResearch && times.size > QxResearchBridge.MAX_BARS)
                throw Halt(MissionState.FAILED, "The development period has ${times.size} bars. The limit is ${QxResearchBridge.MAX_BARS}. Start a new mission with longer candles or fewer days.")
            val kept = times.takeLast(QxResearchBridge.MAX_BARS)
            if (kept.size < MIN_DEVELOPMENT_BARS) throw Halt(MissionState.NEEDS_DATA, "Only ${kept.size} bars are left for development. The research needs $MIN_DEVELOPMENT_BARS. Import a longer history and start a new mission.")
            m.budget.timing?.problem(kept.size)?.let { throw Halt(MissionState.FAILED, it) }
            // Bars that any earlier research has read are no independent test.
            val seen = seenUntil(d) ?: throw Halt(MissionState.FAILED, "Earlier research cannot be read, so it is not known which data it used.")
            val bars = catalog.times(d.datasetId, boundary, data.lastMs) {}
            val problem = when {
                seen > boundary -> "Earlier research already used part of the final interval. Import newer bars to confirm a rule."
                bars >= MIN_HOLDOUT_BARS -> ""
                else -> "Only $bars bars are left at the end, and $MIN_HOLDOUT_BARS are needed."
            }
            save(m.copy(data = data.copy(fromMs = kept.first().openTimeEpochMs, developmentToMs = kept.last().openTimeEpochMs, developmentBars = kept.size,
                holdoutFromMs = boundary, holdoutBars = if (problem.isEmpty()) bars else 0, holdoutProblem = problem)))
            loaded = null
            say(ResearchEventKind.DATASET_VALIDATED, "${kept.size} bars for development.", d.datasetId, ResearchRole.VALIDATION)
            return Result("${kept.size} bars for development, " + (if (problem.isEmpty()) "$bars bars stay untouched for one last test." else "no untouched bars for a last test."),
                listOfNotNull(problem.ifEmpty { null }, if (times.size > kept.size) "The oldest ${times.size - kept.size} bars are not used, because a test holds at most ${QxResearchBridge.MAX_BARS}." else null))
        }

        private fun seenUntil(d: DatasetManifest): Long? = SeenData(catalog, memory, plans, store).until(d.instrument, d.datasetId, exceptMission = m.id)

        private fun series(from: Long, to: Long): MarketSeries = when (val got = CatalogSeriesProvider(catalog).loadRange(data.datasetId, from, to)) {
            is CatalogLoad.Found -> got.series
            else -> throw Halt(MissionState.FAILED, "The bars of the dataset cannot be read.")
        }

        private fun development(): MarketSeries = loaded ?: series(data.fromMs, data.developmentToMs).also { loaded = it }

        /** The studies read a dataset only before this time. */
        private val studyFrom get() = if (m.goal.deepResearch) data.fromMs else m.goal.fromMs

        private fun limit(datasetId: String): Long? = if (datasetId == data.datasetId) data.holdoutFromMs else plans.developmentLimit(datasetId)

        /** Frozen before anything is studied, so no result can change what it is compared with. */
        private fun baseline(): Result {
            if (m.baseline == null) save(m.copy(baseline = MissionBaseline.of(m, development(), nowMs())))
            val b = m.baseline!!
            return Result(b.benchmarks.joinToString(", ", postfix = " on the development bars.") { "${it.name} ${signed(it.netReturnPct)}" },
                listOf("Objective: ${b.objective}") + b.benchmarks.map { x -> if (x.problem.isEmpty()) "${x.name}: ${signed(x.netReturnPct)} after costs, largest fall ${number(x.maxDrawdownPct ?: 0.0)} %, ${x.trades} trades" else "${x.name}: ${x.problem}" } +
                    listOf("Seed ${b.seed}", "Code: ${b.code.joinToString()}", "Hash ${b.hash}"))
        }

        private fun baselineHolds() { if (m.baseline?.intact == false) throw Halt(MissionState.FAILED, "The saved baseline is not the one that was frozen, so nothing can be compared with it.") }

        // ---- What is there to find

        private fun behaviour(): Result {
            val s = development()
            val work = SeriesWorkspace(s)
            val c = s.candles
            val returns = DoubleArray(c.size - 1) { ln(c[it + 1].close / c[it].close) }
            val memoryOfReturns = StatMath.autocorrelation(returns, 1)
            val memoryOfSize = StatMath.autocorrelation(DoubleArray(returns.size) { abs(returns[it]) }, 1)
            val band = 2 / sqrt(returns.size.toDouble())
            val shares = work.regimes.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
            val ranges = work.atr(14).mapIndexedNotNull { i, r -> r?.let { it / c[i].close } }.sorted()
            val range = ranges[ranges.size / 2]
            val cost = 2 * (data.costs.slippagePct + data.costs.commissionPct) / 100
            val direction = when { abs(memoryOfReturns) <= band -> "One bar says nothing about the direction of the next"; memoryOfReturns > 0 -> "A bar tends to be followed by one in the same direction"; else -> "A bar tends to be followed by one in the other direction" }
            return Result("${shares.first().key.lowercase().replace('_', ' ')} is the most frequent regime. $direction.",
                shares.map { "${it.key.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)}: ${percent(it.value.toDouble() / c.size)} of the bars" } + listOf(
                    "Correlation of one return with the next: ${number(memoryOfReturns)}, chance is within ±${number(band)}",
                    "Correlation of the size of one move with the next: ${number(memoryOfSize)}",
                    "Costs of a trade are ${percent(cost / range)} of the average range of a bar"))
        }

        private fun known(): Result {
            val d = manifest()
            val found = knowledge(KnowledgeQuery("${m.goal.topics.joinToString(" ") { it.label }} ${m.goal.text} ${d.instrument}", instrument = d.instrument, assetClass = d.assetClass,
                timeframe = data.timeframe.label, asOfMs = data.holdoutFromMs, limit = 8))
            return Result(if (found.hits.isEmpty()) "Nothing is known about this yet." else "${found.matching} entries match. The ${found.hits.size} best are listed.",
                found.hits.map { "${it.origin.label}: ${it.title.ifBlank { it.text }.take(160)} (${it.evidence})" })
        }

        private fun add(origin: String, draft: QxAiDraft, refines: Int? = null, note: String = "", fromPlan: String = ""): Boolean =
            add(listOf(MissionCandidate(0, origin, draft, refines, note = note, fromPlan = fromPlan))) == 1

        /** Saves all of [found] at once, so an interruption never leaves a part of them. Returns how many are new. */
        private fun add(found: List<MissionCandidate>): Int {
            val known = m.candidates.mapTo(HashSet()) { it.draft.recipe.configurationKey() }
            val new = found.filter { it.draft.recipe.errors().isEmpty() && known.add(it.draft.recipe.configurationKey()) }.mapIndexed { i, c -> c.copy(number = m.candidates.size + 1 + i) }
            if (new.isNotEmpty()) save(m.copy(candidates = m.candidates + new))
            for (c in new) {
                say(ResearchEventKind.HYPOTHESIS_CREATED, c.draft.recipe.hypothesis, "rule-${c.number}")
                say(ResearchEventKind.STRATEGY_GENERATED, "Rule ${c.number}, ${c.origin}: ${c.draft.recipe.summary()}", "rule-${c.number}")
            }
            return new.size
        }

        /** A stopped study gives nothing and counts nothing. It begins again when the mission goes on. */
        private fun <T> stoppable(study: (() -> Boolean) -> T): T = try { study { token.isCancelled } } catch (e: InterruptedException) { pausePoint(); throw e }

        /**
         * The rules of a question, before their long test: does the price move the way the reason says at all? That takes
         * seconds. A rule whose formula goes with the opposite move is not turned around, because its reason is refuted then.
         */
        private fun lookFirst(rules: List<QuestionRule>): Result {
            if (m.question!!.kind == QuestionKind.SCHOOL) {
                val fields = FactorMarket.fields(manifest())
                val eligible = rules.filter { fields.containsAll(it.recipe.reads) }
                if (eligible.isEmpty()) throw Halt(MissionState.NEEDS_DATA, "The school study needs fields absent from this dataset.")
                val batch = eligible.take(m.budget.maxCandidates).map { MissionCandidate(0, it.name, draft(it.recipe)) }
                add(batch)
                return Result("Testing ${batch.size} predeclared directional rules. Short sales are simulated only.",
                    batch.map { it.draft.recipe.summary() } + (rules - eligible.toSet()).map { "${it.name} needs ${it.recipe.reads - fields}." })
            }
            if (m.question!!.asItIs) {
                for (r in rules) add(r.name, draft(r.recipe), fromPlan = r.fromPlan)
                return Result("No study is needed. The rule is tested here exactly as it is.")
            }
            say(ResearchEventKind.SCAN_STARTED, "A first look at ${rules.size} formulas", "formulas", ResearchRole.MATH)
            val discovery = QxFormulaDiscovery(catalog, trials, studyFrom, ::limit)
            val expressions = rules.associateWith { it.recipe.expression() }
            return when (val r = discovery.compare(data.datasetId, expressions.values.toList()) { token.isCancelled }) {
                is QxFormulaDiscovery.Result.Unavailable -> {
                    rules.take(MAX_FROM_STUDY).forEach { add(it.name, draft(it.recipe)) }
                    Result("A first look was not possible, so ${rules(m.candidates.size)} go straight to the test.", listOf(r.reason))
                }
                is QxFormulaDiscovery.Result.Done -> {
                    if (r.search.cancelled) pausePoint()
                    discovery.remember(r, KnowledgeLedger(memory, nowMs), memory)
                    val seen = expressions.mapNotNull { (rule, e) -> r.search.found.find { it.result.expression.signalFingerprint == e.signalFingerprint }?.let { rule to it.result } }
                    val agree = seen.filter { (_, x) -> x.first.mean > 0 && x.later.mean > 0 }.sortedByDescending { (_, x) -> minOf(x.first.tStat, x.later.tStat) }
                    agree.take(MAX_FROM_STUDY).forEach { (rule, _) -> add(rule.name, draft(rule.recipe, compared = r.search.tried.size)) }
                    save(m.copy(evidence = agree.filter { (_, x) -> x.holds(r.search.found.size) && x.explainedBy == null }.map { (rule, x) -> MissionEvidence(rule.name, QxFormulaDiscovery.line(x), formula = x.expression.text, first = x.first.mean, later = x.later.mean) }))
                    Result(if (agree.isEmpty()) "The price never moved the way the reason says, so no rule needs the long test." else "${agree.size} of ${rules.size} rules agree with the price so far. ${rules(m.candidates.size)} go to the long test.",
                        seen.map { (rule, x) -> "${rule.name}: rank correlation with the next move ${number(x.first.mean)} in the first part, ${number(x.later.mean)} in the later part" } +
                            (expressions.keys - seen.map { it.first }.toSet()).map { "${it.name}: nothing could be measured with this data" })
                }
            }
        }

        private fun draft(recipe: QxStrategyRecipe, compared: Int = 0) = QxAiDraft(data.datasetId, data.instrument, data.timeframe, SOURCE, "mission:${m.id}", recipe, comparedSignals = compared)

        private fun study(): Result {
            if (m.tournament) return Result("Fixed school rules only. No additional discovery.")
            m.question?.rules?.takeIf { it.isNotEmpty() }?.let { return lookFirst(it) }
            val facts = ArrayList<String>()
            val evidence = ArrayList<MissionEvidence>()
            var studies = 0
            if (MissionTopic.LEVELS in m.goal.topics) {
                say(ResearchEventKind.SCAN_STARTED, "Visits to price levels", "levels", ResearchRole.LEVELS)
                val research = QxLevelResearch(catalog, trials, studyFrom, ::limit)
                when (val r = research.run(data.datasetId)) {
                    is QxLevelResearch.Result.Unavailable -> facts += "Levels: ${r.reason}"
                    is QxLevelResearch.Result.Done -> {
                        studies++
                        research.remember(r, KnowledgeLedger(memory, nowMs), memory)
                        learn(r)
                        facts += QxLevelResearch.answer(r.study)
                        facts += r.study.held.map(QxLevelResearch::line).ifEmpty { listOf("No feature explained in both parts of the data why a level broke or reversed.") }
                        facts += QxLevelResearch.modelLine(r.study)
                        // The strongest finding of the first part comes first, the plain rule last.
                        r.study.held.take(MAX_FROM_STUDY).forEach { f -> QxLevelResearch.test(r, f)?.let { add("Level study: ${f.feature.label.lowercase()}", it.draft) } }
                        QxLevelResearch.test(r)?.let { add("Level study", it.draft) }
                        evidence += MissionEvidence("Visits to levels", QxLevelResearch.answer(r.study), QxLevelResearch.drawings(r, nowMs())).also { sayEvidence(ResearchRole.LEVELS, ResearchEventKind.PATTERN_DETECTED, it) }
                        r.study.held.filter { it.feature.formula != null }.take(MAX_FROM_STUDY).forEach { evidence += MissionEvidence(it.feature.label, QxLevelResearch.line(it), formula = it.feature.formula!!) }
                    }
                }
            }
            pausePoint()
            if (MissionTopic.FACTORS in m.goal.topics) {
                say(ResearchEventKind.SCAN_STARTED, "Known factors and new formulas", "formulas", ResearchRole.MATH)
                val comparison = QxFactorComparison(catalog, trials, studyFrom, ::limit)
                when (val r = comparison.run(data.datasetId, cancelled = { token.isCancelled })) {
                    is QxFactorComparison.Result.Unavailable -> facts += "Factors: ${r.reason}"
                    is QxFactorComparison.Result.Done -> {
                        if (r.screen.cancelled) pausePoint()
                        studies++
                        comparison.remember(r, KnowledgeLedger(memory, nowMs), memory)
                        val held = r.screen.scores.filter { it.holds }
                        facts += "${held.size} of ${r.screen.signalsTried} factors came before higher or lower returns in both parts of the data."
                        held.take(MAX_FROM_STUDY).forEach { s -> QxFactorComparison.test(r.market, r.screen, s)?.let { add("Factor comparison: ${s.id}", it.draft) } }
                    }
                }
                pausePoint()
                val discovery = QxFormulaDiscovery(catalog, trials, studyFrom, ::limit)
                when (val r = discovery.run(data.datasetId, cancelled = { token.isCancelled })) {
                    is QxFormulaDiscovery.Result.Unavailable -> facts += "Formulas: ${r.reason}"
                    is QxFormulaDiscovery.Result.Done -> {
                        if (r.search.cancelled) pausePoint()
                        studies++
                        discovery.remember(r, KnowledgeLedger(memory, nowMs), memory)
                        facts += QxFormulaDiscovery.answer(r.search)
                        // An effect that a simpler cause explains comes last.
                        val held = r.search.held.sortedBy { it.result.explainedBy != null }.take(MAX_FROM_STUDY)
                        facts += held.map { QxFormulaDiscovery.line(it.result) }
                        held.forEach { f -> QxFormulaDiscovery.test(r, f)?.let { add("Formula search: ${f.origin.label.lowercase()}", it.draft) } }
                        held.filter { it.result.explainedBy == null }.forEach { f ->
                            evidence += MissionEvidence("${if (f.result.low) "Low" else "High"} values came before higher prices", QxFormulaDiscovery.line(f.result), formula = f.result.expression.text, first = f.result.first.mean, later = f.result.later.mean).also { sayEvidence(ResearchRole.MATH, ResearchEventKind.FORMULA_CREATED, it) }
                        }
                    }
                }
            }
            if (MissionTopic.PATTERNS in m.goal.topics) {
                pausePoint()
                studies += patterns(facts, evidence)
            }
            if (MissionTopic.MOVES in m.goal.topics) {
                pausePoint()
                studies += moves(facts, evidence)
            }
            save(m.copy(evidence = evidence))
            return Result(if (studies == 0) "No study could run for these topics." else if (studies == 1) "One study is done." else "$studies studies are done.", facts)
        }

        /** Patterns with a name and patterns without one. FOT has no rule that trades a pattern, so what holds stays a finding. Returns how many studies ran. */
        private fun patterns(facts: MutableList<String>, evidence: MutableList<MissionEvidence>): Int {
            var studies = 0
            val ledger = KnowledgeLedger(memory, nowMs)
            say(ResearchEventKind.SCAN_STARTED, "Patterns with and without a name", "patterns", ResearchRole.PATTERNS)
            val named = QxPatternResearch(catalog, trials, studyFrom, ::limit)
            when (val r = stoppable { stop -> named.run(data.datasetId, PATTERN_BARS, stop = stop) }) {
                is QxPatternResearch.Result.Unavailable -> facts += "Patterns with a name: ${r.reason}"
                is QxPatternResearch.Result.Done -> {
                    studies++
                    named.remember(r, ledger, memory)
                    facts += QxPatternResearch.answer(r.study)
                    facts += r.study.held.map(QxPatternResearch::line)
                    r.study.held.take(MAX_FROM_STUDY).forEach { evidence += MissionEvidence(it.kind.label, QxPatternResearch.line(it), listOf(QxPatternResearch.drawing(r.study.markets.single(), it.last.event, nowMs()))).also { e -> sayEvidence(ResearchRole.PATTERNS, ResearchEventKind.PATTERN_DETECTED, e) } }
                }
            }
            val unnamed = QxShapeResearch(catalog, trials, studyFrom, ::limit)
            when (val r = stoppable { stop -> unnamed.run(data.datasetId, PATTERN_BARS, stop) }) {
                is QxShapeResearch.Result.Unavailable -> facts += "Patterns without a name: ${r.reason}"
                is QxShapeResearch.Result.Done -> {
                    studies++
                    unnamed.remember(r, ledger, memory)
                    facts += QxShapeResearch.answer(r)
                    // What held is shown in any case, and else the shapes that came back most often.
                    val shown = r.shapes.indices.sortedBy { !r.holds(r.shapes[it]) }.take(MAX_SHAPES).sorted().map { it to QxShapeResearch.evidence(r, it, nowMs()) }
                    shown.forEach { (i, e) -> if (r.holds(r.shapes[i])) facts += "${e.title}: ${e.text}"; evidence += e; sayEvidence(ResearchRole.PATTERNS, ResearchEventKind.PATTERN_DETECTED, e) }
                }
            }
            return studies
        }

        /**
         * What came before large moves, against ordinary ones at the same hour. A condition that held stays a finding: it tells
         * when a move is likely or which way, and no rule of FOT trades it yet. Returns how many studies ran.
         */
        private fun moves(facts: MutableList<String>, evidence: MutableList<MissionEvidence>): Int {
            say(ResearchEventKind.SCAN_STARTED, "What comes before large moves", "moves", ResearchRole.STRUCTURE)
            val research = QxMoveResearch(catalog, trials, studyFrom, ::limit)
            return when (val r = stoppable { stop -> research.run(data.datasetId, stop = stop) }) {
                is QxMoveResearch.Result.Unavailable -> { facts += "Large moves: ${r.reason}"; 0 }
                is QxMoveResearch.Result.Done -> {
                    research.remember(r, KnowledgeLedger(memory, nowMs), memory)
                    facts += QxMoveResearch.answer(r.report)
                    facts += r.report.held.map(QxMoveResearch::line)
                    evidence += MissionEvidence("Large moves", QxMoveResearch.answer(r.report), QxMoveResearch.drawings(r, nowMs())).also { sayEvidence(ResearchRole.STRUCTURE, ResearchEventKind.PATTERN_DETECTED, it) }
                    r.report.held.take(MAX_FROM_STUDY).forEach { evidence += MissionEvidence(it.feature.label, QxMoveResearch.line(it)) }
                    1
                }
            }
        }

        // ---- Strategies built from parts

        private val searching get() = MissionTopic.STRATEGIES in m.goal.topics && m.budget.searchTrials > 0

        private val boundedDiscovery get() = MissionBaseline.SEARCH_POLICY in m.baseline?.code.orEmpty()

        private fun search(): Result {
            if (!searching) return Result("This mission does not search for new strategies.")
            if (m.tournament) return tournament()
            val starts = starts()
            val missing = SchoolLibrary.requested(m.goal.text).filter { s -> starts.none { it.origin == s.group } }
            if (missing.isNotEmpty()) throw Halt(MissionState.NEEDS_DATA,
                "Missing inputs for " + missing.joinToString { s ->
                    "${s.title} (${(s.trigger.reads - FactorMarket.fields(manifest())).mapNotNull { it.need }.distinct().joinToString()})"
                })
            val r = searched(1, starts, if (boundedDiscovery) m.budget.discoveryTrials else m.budget.searchTrials, SEARCH_TIME)
            val found = varied(r.chosen, MAX_FROM_STUDY)
            add(found.map { MissionCandidate(0, "Strategy search", built(it.dna, r.trials.size)) })
            val before = searches?.load(m.id, 1)?.prior.orEmpty()
            val learned = if (before.isEmpty()) emptyList() else listOf("Earlier searches gave the first order of the methods: " + before.sortedByDescending { it.gain / it.used }.joinToString { "${it.method.label.replaceFirstChar(Char::lowercase)} ${number(it.gain / it.used)}" } + ".")
            return Result(r.answer(), learned + found.map { "Goes to the long test: ${it.dna.summary()}" } + r.methods.filter { it.used > 0 }.map { "${it.method.label}: used ${it.used} times, worth ${number(it.gain / it.used)} each" })
        }

        private val review get() = m.tournament && TournamentReview.VERSION in m.baseline?.code.orEmpty()

        private fun tournament(): Result {
            baselineHolds()
            val starts = StrategyTournament.roster(development())
            check(StrategyTournament.fingerprint(starts) in m.baseline!!.code) { "The frozen tournament roster changed." }
            check(starts.size <= m.budget.searchTrials) { "The roster exceeds the search budget." }
            val run = searched(1, starts, starts.size, SEARCH_TIME)
            if (run.end != SearchEnd.BUDGET)
                return Result("Tournament incomplete. ${run.trials.size}/${starts.size} tried. No ranking or nominations.")
            val table = StrategyTournament.table(run.trials, review = review)
            val memory = searches?.load(m.id, 1)?.memory
            add(run.chosen.map { MissionCandidate(0, "Tournament #${it.number}", built(it.dna, run.trials.size)) })
            val facts = buildList {
                add(StrategyTournament.POLICY)
                if (review) {
                    add(TournamentReview.POLICY)
                    val skipped = TournamentReview.select(table, m.budget.maxCandidates, memory).skipped
                    add("${skipped.size} rules skipped during nomination. ${table.adjusted.values.count { it <= 0.05 }} passed the approximate Holm screen.")
                    skipped.entries.take(5).forEach { (n, why) ->
                        add("Skipped #$n · $why")
                    }
                }
                table.ranked.take(3).forEachIndexed { index, row -> add("Overall ${index + 1}. #${row.trial.number} ${table.summary(row)}") }
                if (memory != null) {
                    add(memory.overview())
                    memory.comparison(table)?.let { add(it) }
                    for (candidate in run.chosen) memory.views[StrategyTournament.OVERALL]?.get(candidate.number)?.let {
                        add("Memory #${candidate.number} · ${it.text()}")
                    }
                }
                for (context in StrategyTournament.contexts(run.trials)) {
                    val top = StrategyTournament.table(run.trials, context).ranked.firstOrNull()
                    val history = top?.let { memory?.views?.get(context)?.get(it.trial.number) }
                    add("$context (descriptive only) · " + (top?.summary() ?: "no qualifier") +
                        (history?.let { " · earlier ${it.text()}" } ?: ""))
                }
                add("${StrategyTournament.LIMIT - starts.size} configurations lacked inputs. " +
                    table.excluded.groupingBy { it.second }.eachCount().entries.joinToString { "${it.key} ${it.value}" })
            }
            return Result("Strategy tournament · ${run.trials.size} tried, ${table.ranked.size} ranked, ${run.chosen.size} nominated for full tests. Development only.", facts)
        }

        /** Seed a requested study before other trials, under the same search budget. */
        private fun schoolStarts(): List<DnaStart> {
            val studies = SchoolLibrary.requested(m.goal.text)
            if (studies.isEmpty()) return emptyList()
            val fields = FactorMarket.fields(manifest())
            return studies.flatMap { study ->
                study.eligible(fields).values.map { DnaStart(it.recipe.dna!!, study.group) }
            }
        }

        private fun starts(): List<DnaStart> = schoolStarts() + m.goal.topics.flatMap { topic -> when (topic) {
            MissionTopic.TREND -> listOf(GeneKind.AVERAGE_CROSS, GeneKind.CHANNEL_BREAK)
            MissionTopic.REVERSION -> listOf(GeneKind.RSI_TURN, GeneKind.BAND_RETURN)
            MissionTopic.LEVELS -> listOf(GeneKind.LEVEL_TOUCH, GeneKind.STRUCTURE_BREAK)
            MissionTopic.PATTERNS -> listOf(GeneKind.PRICE_GAP, GeneKind.SWEEP)
            MissionTopic.FACTORS, MissionTopic.STRATEGIES, MissionTopic.MOVES -> emptyList()
        } }.map { DnaStart(StrategyDna(Sides.BOTH, Gene(it)), "Known rule: ${it.label.lowercase()}") } + formulas().flatMap { formula ->
            val rule = StrategyDna(Sides.BOTH, Gene(GeneKind.FORMULA_EXTREME, formula = formula))
            val direct = DnaStart(rule, "Formula of a study")
            // Momentum and reversal are distinct trials, never a post-hoc sign flip.
            if (boundedDiscovery && m.budget.searchTrials >= 160)
                listOf(direct, DnaStart(rule.copy(against = true), "Opposite of the formula"))
            else listOf(direct)
        }

        private fun formulas(): List<String> = m.evidence.map { it.formula }.filter { it.isNotEmpty() && Gene(GeneKind.FORMULA_EXTREME, formula = it).errors().isEmpty() }.distinct().take(MAX_FORMULAS)

        /** Rules of different kinds first, the best of each kind before its others. */
        private fun varied(found: List<DnaTrial>, most: Int): List<DnaTrial> = found.groupBy { it.place }.values.flatMap { same -> same.mapIndexed { i, t -> i to t } }.sortedBy { it.first }.map { it.second }.take(most)

        private fun built(dna: StrategyDna, tried: Int) = draft(QxStrategyRecipe.of(dna, "After this happens the price moves far enough in the direction of the trade to pay for the costs: ${dna.trigger.text()}.",
            "It is the best of $tried tried strategies by luck."), compared = tried)

        /**
         * One search on the first part of the development bars. Every trial is counted before anything is chosen from it. A
         * search that was stopped goes on with the trials that are saved, and one that is complete is only read again.
         */
        private fun searched(round: Int, starts: List<DnaStart>, budget: Int, share: Double): DnaResult {
            say(ResearchEventKind.SCAN_STARTED, "Strategies built from parts", "strategies", ResearchRole.MATH)
            val saved = searches?.load(m.id, round)
            val series = development()
            val prior = if (m.tournament) emptyList() else if (saved != null) saved.prior else ResearchDirector.methods(store.all().orEmpty().filter { it.id != m.id })
            val limit = m.budget.maxMinutes * 60_000L * share
            fun expired() = spent >= limit || overStorage
            val snapshot = if (review && saved == null && searches != null)
                TournamentMemory.collect(m, starts, store.all().orEmpty(), { searches.load(it, 1) }) { token.isCancelled || expired() }
            else null
            if (snapshot != null) pausePoint()
            val memory = saved?.memory ?: snapshot?.memory
            val known = saved?.trials ?: snapshot?.replay.orEmpty()
            val tried = LinkedHashMap<Int, DnaTrial>()
            known.forEach { tried[it.number] = it }
            fun keep(end: DnaResult?) {
                val all = tried.values.sortedBy { it.number }
                trials?.recordAll(QxRecipeCompiler.strategyId(QxRecipeFamily.DNA), QxResearchBridge.hypothesisId(data.datasetId, QxRecipeFamily.DNA), all.filter { it.score != null }.map { "dna:" + Hashing.sha256(it.dna.key()).take(40) }, QxResearchBridge.market(series))
                searches?.save(SavedSearch(m.id, round, DnaSearch.VERSION, all, end?.end?.takeIf { it != SearchEnd.CANCELLED }, end?.methods.orEmpty(), end?.chosen.orEmpty().map { it.number }, prior, memory))
            }
            val result = if (saved?.end != null) DnaResult(saved.trials, saved.end, saved.chosen.map { n -> saved.trials.first { it.number == n } }, saved.methods) else {
                val bench = DnaBench(series, data.costs, data.assetClass)
                var fresh = 0
                // Saved before the first try, because another mission can end before this search goes on.
                if (saved == null && (prior.isNotEmpty() || memory != null)) keep(null)
                fun made(t: DnaTrial) {
                    tried[t.number] = t
                    tell(round, budget, t)
                    if (++fresh % SAVE_EVERY == 0) keep(null)
                }

                val run = if (m.tournament) StrategyTournament.run(bench, starts, known, m.budget.maxCandidates, {
                    when {
                        token.isCancelled -> SearchEnd.CANCELLED
                        expired() -> SearchEnd.TIME
                        else -> null
                    }
                }, review, memory, ::made) else DnaSearch.on(bench, formulas(), budget, "${MissionBaseline.SEED}|$round", prior)
                    .run(starts, known, { token.isCancelled }, ::expired, ::made)
                run.also(::keep)
            }
            if (result.end == SearchEnd.CANCELLED) { pausePoint(); error("The search was stopped.") }
            if (m.searches.none { it.round == round }) save(m.copy(searches = m.searches + SearchSummary(round, result.trials.size, result.places, result.trials.count { it.later != null }, result.chosen.size, result.end, result.methods)))
            return result
        }

        private fun tell(round: Int, planned: Int, t: DnaTrial) {
            val probe = ResearchProbe.current() ?: return
            val s = t.score
            val place = mapOf("round" to round.toDouble(), "number" to t.number.toDouble(), "planned" to planned.toDouble())
            val values = if (s == null) place else place + mapOf("trades" to s.trades.toDouble(), "meanR" to s.meanR, "t" to s.t, "kept" to if (t.kept) 1.0 else 0.0)
            ResearchProbe.role(ResearchRole.MATH) { probe.emit(ResearchEventKind.STRATEGY_TRIED, "search-$round-${t.number}", text = t.dna.summary(), values = values, source = "mission:${m.id}") }
        }

        // ---- Rules

        private fun plain(family: QxRecipeFamily, threshold: Int, hypothesis: String, alternative: String) = QxAiDraft(data.datasetId, data.instrument, data.timeframe, SOURCE, "mission:${m.id}",
            QxStrategyRecipe(family, 20, 50, 14, threshold, atrMultiple = 1.5, targetR = 2.0, hypothesis = hypothesis, alternative = alternative))

        private fun candidates(): Result {
            if (m.tournament) return Result("${m.candidates.size} nominations from the overall ranking.", m.candidates.map { "${it.number}. ${it.origin}" })
            val facts = ArrayList<String>()
            if (!m.ofCampaign && MissionTopic.TREND in m.goal.topics) {
                add("Known rule", plain(QxRecipeFamily.EMA_CROSS, 50, "A price that starts to rise faster than its longer average keeps rising for a while.", "The average reacts late, and the move is over when the rule buys."))
                add("Known rule", plain(QxRecipeFamily.EMA_RSI_CONFIRM, 55, "A rise that is confirmed by the strength of recent bars lasts longer than one that is not.", "The confirmation only delays the entry and says nothing new."))
            }
            if (!m.ofCampaign && MissionTopic.REVERSION in m.goal.topics)
                add("Known rule", plain(QxRecipeFamily.RSI_REVERSION, 30, "After a fast fall more sellers are done than usual, and the price returns part of the way.", "A fast fall goes on as often as it returns."))
            val tests = EarlierResearch(plans, experiments, store).tests()
            if (tests == null) facts += "Earlier tests cannot be read, so nothing was taken from them."
            // A question brings its rules with it, and other markets are questions of their own.
            else if (m.question == null) transfer(tests, facts)
            // Reserve one already authorized request for a challenger after the first tests.
            val initial = m.budget.aiProposals - if (feedbackEnabled) 1 else 0
            val lessons = if (m.aiRequests < initial && m.question == null) {
                DevelopmentLessons.summary(m, store.all().orEmpty())
            } else ""
            while (m.aiRequests < initial) {
                pausePoint()
                if (overTime) { facts += "No time is left for more AI proposals."; break }
                // Saved first: an answer that is lost has still been paid for.
                save(m.copy(aiRequests = m.aiRequests + 1))
                val n = m.aiRequests
                if (lessons.isNotEmpty() && lessons !in facts) facts += lessons
                val goal = (m.goal.text.take(300) + (if (lessons.isEmpty()) "" else "\n$lessons") +
                    "\nResults on the development data:\n" + m.log.first { it.step == MissionStep.STUDY }.facts.joinToString("\n") { "- " + it.take(180) } +
                    "\nRules that exist already:\n" + m.candidates.joinToString("\n") { "- " + it.draft.recipe.summary().take(100) }).take(1_000)
                val answer = try { propose(m, range(), goal) } catch (_: Exception) { QxDiscoveryResult.Blocked("the model gave no usable answer.") }
                when (val r = answer) {
                    is QxDiscoveryResult.Blocked -> facts += "AI proposal $n: ${r.reason}"
                    is QxDiscoveryResult.Proposed -> facts += "AI proposal $n: " + if (add("AI proposal", r.draft)) r.draft.recipe.summary() else "the same rule exists already."
                }
            }
            if (m.candidates.isEmpty()) return Result("The studies gave no rule to test.", facts)
            if (tests != null) rank(tests, facts)
            return Result("${rules(m.candidates.size)} can be tested.", facts + m.candidates.map { "${it.number}. ${it.draft.recipe.summary()}" })
        }

        /** A rule that passed on another market is tested here as it is. That asks whether it is more than a fit to one market. */
        private fun transfer(tests: List<TestedRule>, facts: MutableList<String>) {
            val found = EarlierResearch(plans, experiments, store).transfers(tests, data.instrument) { draft.timeframe == data.timeframe && MissionTopic.of(draft.recipe.family) in m.goal.topics }
            for (t in found.take(MAX_TRANSFERS)) {
                val from = "${t.draft.symbol} ${t.draft.timeframe.label}"
                val draft = QxAiDraft(data.datasetId, data.instrument, data.timeframe, SOURCE, "mission:${m.id}", t.draft.recipe.copy(
                    hypothesis = "This rule passed every test on $from. It uses something that is also true for ${data.instrument}.", alternative = "The rule fits only the market where it was found."))
                if (add("Passed on $from", draft, fromPlan = t.planId)) facts += "A rule that passed on $from is tested here without a change."
            }
        }

        /** Saved with the rules, so the results of this mission do not change the order after a restart. */
        private fun rank(tests: List<TestedRule>, facts: MutableList<String>) {
            val record = ResearchRecord(tests)
            val c = record.check ?: return
            facts += String.format(Locale.ROOT, "On %d earlier tests the record of this phone had a log loss of %.3f, and the plain average %.3f. ", c.tests, c.loss, c.lossAverage) +
                if (record.useful) "It decides which rule is tested first." else "It does not decide the order."
            if (record.useful) save(m.copy(candidates = m.candidates.map { it.copy(chance = record.chance(TestedRule("", it.draft, data.assetClass, 0L, "", false).kind)) }))
        }

        private fun range() = DatasetSource.Catalog(data.datasetId, data.fromMs, data.developmentToMs)

        private fun request(draft: QxAiDraft) = QxResearchRequest(range(), QxResearchIdea.ATR_STOP_COMPARISON, data.assetClass, data.costs,
            reservedFromMs = data.holdoutFromMs, frozenAtMs = nowMs(), aiDraft = draft, design = QxResearchBridge.CURRENT_DESIGN, timing = m.budget.timing)

        /**
         * The proposals that were paid for, then the rule whose test teaches most: earlier tests can tell which rules do better, and
         * a kind of rule that this mission tested already teaches less. Between equal ones every source has its turn.
         */
        private fun waiting(): List<MissionCandidate> {
            if (m.tournament) return m.candidates.filter { it.state == CandidateState.WAITING }
            val place = m.candidates.groupBy { it.origin.substringBefore(':') }.flatMap { (origin, rules) -> rules.mapIndexed { i, c -> c.number to if (origin == "AI proposal") -1 else i } }.toMap()
            val alike = m.candidates.filter { it.state == CandidateState.TESTED }.groupingBy(ResearchDirector::kind).eachCount()
            return m.candidates.filter { it.state == CandidateState.WAITING }
                .sortedWith(compareBy({ if (place.getValue(it.number) < 0) 0 else 1 }, { -ResearchDirector.value(it.chance ?: 0.5, alike[ResearchDirector.kind(it)] ?: 0) }, { place.getValue(it.number) }, { it.number }))
        }
        private val tested get() = m.candidates.count { it.state == CandidateState.TESTED || it.state == CandidateState.NOT_VALID }

        private val feedbackEnabled get() = m.hasFeedbackSlot

        private fun feedback(): String? {
            if (!feedbackEnabled || m.aiRequests != m.budget.aiProposals - 1 ||
                tested >= m.budget.maxCandidates || usedUp || m.holdout != null) return null
            val checked = m.candidates.filter { it.state == CandidateState.TESTED }
            val idea = m.suggestion?.takeIf { it.kind == LabBranch.AI_TEXT }?.text
            if (checked.isEmpty() && idea == null) return null
            pausePoint()
            // Only controlled labels and counts leave the device alongside the original idea.
            val evidence = checked.joinToString("\n") { c ->
                val why = MissionCritique.of(c)
                val checks = why?.let { (listOf(it.cause) + it.also).joinToString { cause -> cause.name } }.orEmpty()
                "${c.draft.recipe.family.name}: ${c.verdict}, ${c.trades} trades, $checks"
            }
            val goal = ("Development checks only. Propose a distinct, falsifiable mechanism. " +
                "Avoid parameter tuning and explain what would disprove it.\n" +
                m.goal.text.take(240) + "\n" +
                (idea?.let { "Owner's additional hypothesis for the same market and interval: $it\n" } ?: "") +
                evidence).take(1_000)
            save(m.copy(aiRequests = m.aiRequests + 1))
            val answer = try { propose(m, range(), goal) } catch (_: Exception) {
                QxDiscoveryResult.Blocked("No usable answer.")
            }
            return when (answer) {
                is QxDiscoveryResult.Blocked -> "AI challenger unavailable: ${answer.reason.take(160)}"
                is QxDiscoveryResult.Proposed -> if (add("AI proposal: challenger", answer.draft))
                    "AI challenger added after ${checked.size} development tests." else "AI challenger duplicated a rule or was invalid."
            }
        }

        private fun test(): Result {
            if (m.tournament) {
                testUntil(m.budget.maxCandidates)
                return verdicts("tested")
            }
            // A local branch uses one of the owner's test slots. It never calls a model.
            val branch = m.suggestion?.takeUnless { it.kind == LabBranch.AI_TEXT }
            val slots = if (branch != null && feedbackEnabled) 2 else if (branch != null) 1 else 0
            val initial = m.budget.maxCandidates - maxOf(slots, m.budget.maxCandidates / 3)
            testUntil(maxOf(1, initial))
            if (branch != null && tested < m.budget.maxCandidates && !usedUp) {
                val trigger = when (branch.kind) {
                    LabBranch.SWEEP -> GeneKind.SWEEP
                    LabBranch.BREAKOUT -> GeneKind.CHANNEL_BREAK
                    LabBranch.REVERSION -> GeneKind.BAND_RETURN
                    LabBranch.AI_TEXT -> error("Expected a local rule")
                }
                val recipe = built(StrategyDna(Sides.BOTH, Gene(trigger)), 1)
                val key = recipe.recipe.configurationKey()
                val existing = m.candidates.firstOrNull { it.draft.recipe.configurationKey() == key }
                if (existing == null) add(branch.origin, recipe)
                val chosen = m.candidates.firstOrNull { it.draft.recipe.configurationKey() == key }
                if (chosen != null && chosen.state == CandidateState.WAITING) {
                    pausePoint()
                    test(chosen)
                }
            }
            val note = feedback()
            // A saved challenger is also picked up after a pause or process restart.
            val challenger = waiting().firstOrNull { it.origin == "AI proposal: challenger" }
            if (challenger != null && tested < m.budget.maxCandidates && !usedUp) {
                pausePoint()
                test(challenger)
            }
            val result = verdicts("tested")
            val branchNote = branch?.let { "Owner's branch: ${it.title}. Identical rules use the existing test." }
            return Result(result.summary, listOfNotNull(branchNote, note) + result.facts)
        }

        private fun verdicts(what: String): Result {
            val t = m.candidates.filter { it.state == CandidateState.TESTED }
            return Result(if (t.isEmpty()) "No rule was $what." else "${rules(t.size)} $what: ${t.count { it.verdict == "ACCEPTED" }} passed, ${t.count { it.verdict == "REJECTED" }} rejected, ${t.count { it.verdict == "INCONCLUSIVE" }} undecided.",
                m.candidates.filter { it.state != CandidateState.WAITING }.map { "${it.number}. ${it.verdict.ifEmpty { it.state.name.replace('_', ' ') }.lowercase()}: ${it.why.firstOrNull() ?: it.note.ifEmpty { "It passed every test." }}" })
        }

        private fun testUntil(count: Int) {
            while (tested < count && !usedUp) {
                pausePoint()
                test(waiting().firstOrNull() ?: return)
            }
        }

        private fun put(c: MissionCandidate) = save(m.copy(candidates = m.candidates.map { if (it.number == c.number) c else it }, restarts = if (c.state == CandidateState.WAITING) m.restarts else 0))

        private fun test(c: MissionCandidate) {
            val request = request(c.draft)
            val key = c.draft.recipe.configurationKey()
            // The same rule on the same bars with the same costs is the same experiment, whoever started it.
            val planId = c.planId ?: plans.all()?.firstOrNull { p -> p.request.aiDraft?.recipe?.let { it.errors().isEmpty() && it.configurationKey() == key } == true &&
                p.request.copy(frozenAtMs = 0L, aiDraft = null) == request.copy(frozenAtMs = 0L, aiDraft = null) }?.specHash
                ?: when (val frozen = plans.freeze(request)) {
                    is QxPlanResult.Saved -> frozen.plan.specHash
                    is QxPlanResult.Blocked -> return put(c.copy(state = CandidateState.NOT_VALID, note = frozen.reason))
                    is QxPlanResult.Ready -> error("Unexpected plan state.")
                }
            val current = c.copy(planId = planId)
            put(current)
            val dossier = runPlan(planId, token)
            pausePoint()
            val experiment = dossier.experimentId?.let(experiments::find)
            if (dossier.status != ProtocolRunStatus.COMPLETE || experiment == null)
                return put(current.copy(state = CandidateState.NOT_VALID, note = dossier.stopReasons.firstOrNull() ?: dossier.steps.lastOrNull()?.reason ?: "The test did not finish."))
            val checks = dossier.verdicts.filter { it.name in CHECKS }.map { MissionCheck(it.name, it.outcome, it.value?.takeIf(Double::isFinite), it.reason.take(300)) }
            // Another rule without the worst state would be chosen from the same prices, and on real prices the difference did not last.
            val state = dossier.verdicts.firstOrNull { it.name == ResearchProtocol.MARKET_STATE && (it.value ?: Double.POSITIVE_INFINITY) <= 0.05 }
            val why = checks.filter { it.outcome != "PASS" && it.outcome != "RESEARCH_SUPPORTED" }.map { CHECKS.getValue(it.name) } +
                listOfNotNull(state?.reason)
            put(current.copy(state = CandidateState.TESTED, verdict = experiment.verdict, trades = experiment.metrics["oos.trades"]?.toInt() ?: 0, expectancyR = experiment.metrics["oos.expectancyR"],
                netReturnPct = experiment.metrics["fullPeriod.netReturnPct"], checks = checks, why = if (experiment.verdict == "ACCEPTED") emptyList() else why,
                experimentId = experiment.experimentId, claimId = dossier.claimId, dossierHash = dossier.dossierHash,
                notes = dossier.verdicts.filter { it.name == MarketStress.SHIFT }.map { it.reason.take(300) },
                sight = dossier.verdicts.firstOrNull { it.name == TestSight.POSSIBLE && experiment.verdict != "ACCEPTED" }?.reason.orEmpty(), possibleEdgeR = experiment.metrics["verdict.${TestSight.POSSIBLE}"]))
        }

        /** The first reason why each rule failed. The next step changes only what can become better with a change. */
        private fun critique(): Result {
            val new = m.candidates.filter { it.critique == null }.mapNotNull { c -> MissionCritique.of(c)?.let { c.number to it } }.toMap()
            if (new.isNotEmpty()) save(m.copy(candidates = m.candidates.map { c -> new[c.number]?.let { c.copy(critique = it) } ?: c }))
            for ((n, k) in new) say(ResearchEventKind.FAILURE_DETECTED, "Rule $n. ${k.text()}", "rule-$n", ResearchRole.RISK)
            val failed = m.candidates.filter { it.critique != null }
            if (failed.isEmpty()) return Result("No rule failed.")
            return Result("${rules(failed.size)} failed. " + failed.groupingBy { it.critique!!.cause }.eachCount().entries.sortedByDescending { it.value }.joinToString(", ", postfix = ".") { "${it.key.label.replaceFirstChar(Char::lowercase)}: ${it.value}" }.replaceFirstChar(Char::uppercase),
                failed.map { "${it.number}. ${it.critique!!.text()}" })
        }

        /** A smaller search that begins with the failed rules whose entries beat chance. Null when there is none or no place for its result. */
        private fun retrySeeds() = m.candidates.filter { c ->
            c.state == CandidateState.TESTED && c.refines == null && c.origin != "Evolution" &&
                c.verdict in setOf("REJECTED", "INCONCLUSIVE") && c.passed(RandomEntryTest.METHOD) &&
                (c.critique ?: MissionCritique.of(c))?.permitsRefinement == true
        }.sortedBy { if (it.critique?.cause == FailureCause.COSTS) 0 else 1 }

        private fun evolve(room: Int): DnaResult? {
            if (m.tournament || !searching || room <= 0 || m.question?.kind == QuestionKind.ELSEWHERE || m.ofCampaign) return null
            val spentTrials = m.searches.filter { it.round == 1 }.sumOf { it.trials }
            val remaining = m.budget.refinementTrials(spentTrials)
            if (remaining == 0 || usedUp) return null
            val from = retrySeeds().flatMap { c ->
                val dna = c.draft.recipe.dna ?: return@flatMap emptyList<DnaStart>()
                val origin = "rule-${c.number}"
                val alternatives = if (boundedDiscovery) when (c.critique?.cause) {
                    FailureCause.UNSTABLE -> com.fot.core.p23.omega.dna.DnaChanges.simpler(dna)
                    FailureCause.LATE -> listOf(dna.copy(maxBars = minOf(60, dna.maxBars + 8)))
                    FailureCause.COSTS -> listOf(dna.copy(targetR = minOf(3.0, dna.targetR + 0.5)))
                    else -> emptyList()
                } else emptyList()
                (listOf(dna) + alternatives).map { DnaStart(it, origin) }
            }
            if (from.isEmpty()) return null
            val r = searched(2, from, remaining, 1.0)
            val byNumber = r.trials.associateBy { it.number }
            fun rule(t: DnaTrial, depth: Int = 0): Int? = if (t.origin.startsWith("rule-")) t.origin.removePrefix("rule-").toInt() else if (depth > 50) null else t.parents.firstNotNullOfOrNull { n -> byNumber[n]?.let { rule(it, depth + 1) } }
            add(varied(r.chosen, minOf(room, MAX_FROM_STUDY)).map { MissionCandidate(0, "Evolution", built(it.dna, r.trials.size), rule(it), note = "Made from a rule whose entry was better than chance.") })
            return r
        }

        private fun refine(): Result {
            var evolved: DnaResult? = null
            // On another market only the rule as it is tells something, and a campaign writes its next try down as a hypothesis.
            if (!m.tournament && m.question?.kind != QuestionKind.ELSEWHERE && !m.ofCampaign && m.candidates.none { it.refines != null }) {
                // Only an entry that beats random entries is worth a second try. Changing the others would fit noise.
                for (c in retrySeeds().filter { it.critique?.cause == FailureCause.COSTS }) {
                    if (tested + waiting().count { it.refines != null } >= m.budget.maxCandidates) break
                    val r = c.draft.recipe
                    val stop = minOf(3.0, Math.round(r.atrMultiple * 16) / 10.0)
                    if (stop > r.atrMultiple) r.withStop(stop)?.let { add("Second try of rule ${c.number}", c.draft.copy(recipe = it), c.number,
                        "The entry was better than chance. A wider stop and target make the costs a smaller part of a trade.") }
                }
            }
            if (m.candidates.none { it.origin == "Evolution" }) evolved = evolve(m.budget.maxCandidates - tested - waiting().count { it.refines != null })
            while (tested < m.budget.maxCandidates && !usedUp) {
                pausePoint()
                test(waiting().let { w -> w.firstOrNull { it.refines != null } ?: w.firstOrNull() } ?: break)
            }
            val reason = if (overTime) "The time of the budget was used." else if (overStorage) "The storage of the budget was used." else "The number of rules of the budget was reached."
            waiting().forEach { put(it.copy(state = CandidateState.NOT_TESTED, note = reason)) }
            critique()
            if (m.tournament) return Result("Fixed roster. No retries.", verdicts("tested in total").facts +
                if (review) m.candidates.map(TournamentReview::checks) else emptyList())
            val tries = m.candidates.filter { it.refines != null }
            val all = verdicts("tested in total").let { v -> if (evolved == null) v else Result(v.summary, listOf("Search from rules that nearly passed: ${evolved.answer()}") + v.facts) }
            val none = if (retrySeeds().isNotEmpty()) "No new candidate fit the available search and stop limits."
                else "No failed rule qualified for a retry on these bars. See the failure checks."
            return Result(if (tries.isEmpty()) "$none ${all.summary}" else "${rules(tries.size)} got a second try. ${all.summary}", all.facts + SchoolReadings.controls(m))
        }

        // ---- The last test

        private fun holdout(): Result {
            baselineHolds()
            val opened = m.holdout
            // A process may have stopped after saving the result but before saving the step log.
            if (opened != null && opened.outcome != HoldoutOutcome.OPENED) {
                return Result("Rule ${opened.candidate} on untouched bars: ${opened.outcome.label.lowercase()}.",
                    listOf(opened.reason, "Recovered the recorded result without opening the test again."))
            }
            val best = m.selectedRule ?: run {
                if (opened != null) throw Halt(MissionState.FAILED, "The rule saved for the final test is missing.")
                return Result("No rule passed every test, so the untouched bars stay untouched.")
            }
            val prepared = when (val p = plans.restore(best.planId!!)) {
                is QxPlanResult.Ready -> p.prepared
                is QxPlanResult.Blocked -> throw Halt(MissionState.FAILED, p.reason)
                is QxPlanResult.Saved -> error("Unexpected plan state.")
            }
            val parts = parts(best, prepared)
            pausePoint()
            if (opened == null) {
                if (m.question != null) return Result("Rule ${best.number} passed every test on the development data. $ONLY_NEW", parts)
                if (data.holdoutProblem.isNotEmpty()) return Result("Rule ${best.number} passed every test on the development data, but it cannot be confirmed.", listOf(data.holdoutProblem) + parts)
                val from = holdoutBarsFrom()
                save(m.copy(holdout = HoldoutUse(best.number, data.instrument, from, data.lastMs)))
            }
            val use = m.holdout!!
            if (use.instrument != data.instrument || use.fromMs <= data.developmentToMs ||
                use.fromMs < data.holdoutFromMs || use.toMs != data.lastMs || use.fromMs > use.toMs) {
                throw Halt(MissionState.FAILED, "The final test window does not match the saved reservation.")
            }
            manifest()
            val spec = prepared.spec
            val all = CatalogSeriesProvider(catalog).loadRange(data.datasetId, data.fromMs, use.toMs) as? CatalogLoad.Found ?: throw Halt(MissionState.FAILED, "The bars of the dataset cannot be read.")
            val s = all.series
            val first = s.candles.indexOfFirst { it.openTimeEpochMs >= use.fromMs }
            if (first < 0 || s.candles.size - first < MIN_HOLDOUT_BARS) {
                throw Halt(MissionState.FAILED, "The saved final window no longer has enough bars.")
            }
            val candidate = BacktestLabRequest(spec.strategy, s, costs = spec.costs, warmUpBars = spec.splitPlan.warmUpBars, generatedAtEpochMs = spec.generatedAtMs,
                positionManagement = PositionManagement(maxBarsInTrade = spec.maxHoldingBars), workspace = SeriesWorkspace(s), startIndex = first, endIndex = s.candles.lastIndex)
            val baseline = candidate.copy(strategy = spec.allVariants.first { it.definition != spec.strategy }.definition)
            val run = BacktestLabEngine.run(candidate)
            val base = BacktestLabEngine.run(baseline)
            val matched = MatchedReturns.measure(candidate, baseline, first, s.candles.lastIndex, HOLDOUT_WINDOWS)
            val verdict = matched?.verdict(StatPolicy.DEFAULT, spec.seed)
            val trades = run.trades.size
            val outcome = when {
                verdict == null || trades < StatPolicy.DEFAULT.minTrades -> HoldoutOutcome.UNCERTAIN
                verdict.outcome == StatOutcome.PASS -> HoldoutOutcome.CONFIRMED
                verdict.outcome == StatOutcome.FAIL || matched.candidate.average() <= 0 || matched.candidate.average() <= matched.baseline.average() -> HoldoutOutcome.NOT_CONFIRMED
                else -> HoldoutOutcome.UNCERTAIN
            }
            val reason = if (trades < StatPolicy.DEFAULT.minTrades) "Only $trades trades, and ${StatPolicy.DEFAULT.minTrades} are needed." else verdict?.reason ?: "The bars could not be tested."
            save(m.copy(holdout = use.copy(outcome = outcome, trades = trades, netReturnPct = run.metrics?.netReturnPct, baselineReturnPct = base.metrics?.netReturnPct,
                holdReturnPct = (s.candles.last().close / s.candles[first].open - 1) * 100, reason = reason)))
            return Result("Rule ${best.number} on untouched bars: ${outcome.label.lowercase()}.", listOf("$trades trades, ${signed(run.metrics?.netReturnPct)} after costs. Simple trend rule ${signed(base.metrics?.netReturnPct)}, holding ${signed(m.holdout!!.holdReturnPct)}.",
                reason, "These bars are used now. No later mission counts them as untouched.") + parts)
        }

        /** The test of the chosen rule once more, on the development data only, and then without each of its parts. Nothing is chosen with it. */
        private fun parts(c: MissionCandidate, prepared: QxResearchPreparation.Ready): List<String> = when (val r = bridge.replay(prepared, c.experimentId?.let(experiments::find)) { token.isCancelled }) {
            is QxReplayResult.Unavailable -> listOf("The parts of rule ${c.number} were not measured: ${r.reason}")
            is QxReplayResult.Ready -> listOfNotNull(when (r.replay.sameAsStored) {
                true -> "The test of rule ${c.number} was repeated and gave the same trades."
                false -> throw Halt(MissionState.FAILED, "Replay of rule ${c.number} differed from its saved trades. The final test stays closed.")
                null -> null
            }) + r.replay.numbers.map { "Rule ${c.number}, ${it.name.replaceFirstChar(Char::lowercase)}: ${it.value}. ${it.how}" } + r.replay.parts.orEmpty().map { "What a part of rule ${c.number} adds. ${it.text()}" }
        }

        private fun holdoutBarsFrom(): Long {
            val seen = seenUntil(manifest()) ?: throw Halt(MissionState.FAILED, "Earlier research cannot be read, so it is not known which data it used.")
            val from = data.holdoutFromMs
            if (seen > from || catalog.times(data.datasetId, from, data.lastMs) {} < MIN_HOLDOUT_BARS) throw Halt(MissionState.FAILED, "Other research read the reserved bars while this mission was running. The rule cannot be confirmed with them.")
            return from
        }

        // ---- What stays

        /** A formula that held stays as an indicator with one name, and its purpose says how the rule with it did. */
        private fun keepFormulas(factory: ArtifactFactory, facts: MutableList<String>) {
            val used = m.candidates.filter { it.draft.recipe.formula.isNotEmpty() && it.verdict.isNotEmpty() }.associateWith { it.draft.recipe.expression() }
            val found = m.evidence.filter { it.formula.isNotEmpty() }.map { FactorExpression.parse(it.formula).signalFingerprint }.toSet()
            // An accepted rule can have a formula that no study found: a model wrote it, or it passed on another market.
            val more = used.filter { (c, x) -> c.verdict == "ACCEPTED" && x.signalFingerprint !in found }.entries.distinctBy { it.value.signalFingerprint }
                .map { (c, x) -> MissionEvidence("Entry of rule ${c.number}", c.draft.recipe.summary(), formula = x.text) }
            val kept = (m.evidence + more).map { e ->
                if (e.formula.isEmpty() || e.indicator.isNotEmpty()) return@map e
                val expression = FactorExpression.parse(e.formula)
                val rule = used.filterValues { it.signalFingerprint == expression.signalFingerprint }.keys.maxByOrNull { it.verdict == "ACCEPTED" }
                val last = m.holdout?.takeIf { it.candidate == rule?.number }?.let { ", on untouched bars ${it.outcome.label.lowercase()}" }.orEmpty()
                val purpose = "${e.title}, measured on ${data.instrument} ${data.timeframe.label}. " + (rule?.let { "Rule ${it.number} with it: ${it.verdict.lowercase()}$last." } ?: "No rule with it was tested.")
                val level = LevelFeature.entries.firstOrNull { it.formula == e.formula }
                val name = if (level != null) "level_${level.name.lowercase()}" else "found_" + expression.signalFingerprint.takeLast(8)
                val id = factory.nameOf(expression) ?: when (val r = factory.saveFormula(name, e.formula, purpose, MADE_BY, "mission:${m.id}")) {
                    is ArtifactResult.Stored -> r.artifact.id
                    is ArtifactResult.Refused -> { facts += "The formula of '${e.title}' was not kept: ${r.reason}"; "" }
                }
                // What the owner put aside stays aside.
                if (id.isNotEmpty()) facts += if (factory.find(id)?.state == ArtifactState.RETIRED) "${e.title} is the indicator $id, which is retired and stays so." else "Kept as the indicator $id: $purpose"
                e.copy(indicator = id)
            }
            if (kept != m.evidence) save(m.copy(evidence = kept))
            if (MissionTopic.FACTORS in m.goal.topics && kept.none { it.formula.isNotEmpty() }) facts += "No formula held in both parts of the data without a simpler cause, so no indicator was made."
        }

        private fun learn(): Result {
            val runId = "mission:${m.id}"
            val facts = ArrayList<String>()
            artifacts?.let { keepFormulas(it, facts) }
            if (memory.all().any { it.runId == runId }) return Result("The result was saved before.", facts)
            val ledger = KnowledgeLedger(memory, nowMs)
            val used = m.holdout
            val end = (used?.toMs ?: data.developmentToMs) + data.timeframe.minutes * 60_000L
            val claims = StudyClaims(ledger, runId, "research-mission", listOf(data.datasetId), data.instrument,
                ClaimEvidenceContext(data.instrument, data.assetClass, data.timeframe.label, dataToMs = end), tested, listOf("Costs are assumed.", "One instrument and one period."))
            val where = "${data.instrument} ${data.timeframe.label}"
            var stored = 0
            if (used != null) {
                val c = m.candidates.first { it.number == used.candidate }
                val text = "${c.draft.recipe.summary()} on untouched bars of $where: ${used.outcome.label.lowercase()}. ${used.trades} trades, ${signed(used.netReturnPct)} after costs, simple trend rule ${signed(used.baselineReturnPct)}."
                stored += claims.add(text, when (used.outcome) {
                    HoldoutOutcome.CONFIRMED -> ResearchMemoryCategory.VERIFIED_FINDING
                    HoldoutOutcome.NOT_CONFIRMED -> ResearchMemoryCategory.REJECTED_HYPOTHESIS
                    else -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
                }, if (used.outcome == HoldoutOutcome.NOT_CONFIRMED) KnowledgeSubject.NEGATIVE else KnowledgeSubject.STRATEGY)
                if (used.outcome == HoldoutOutcome.NOT_CONFIRMED && c.claimId != null) {
                    ledger.invalidate(c.claimId, "The rule failed on bars that no earlier test had read.", listOf(runId))
                    facts += "The earlier finding about this rule is marked as refuted."
                }
            } else {
                val t = m.candidates.filter { it.state == CandidateState.TESTED }
                if (t.isNotEmpty()) stored += claims.add("Mission on $where: ${rules(t.size)} tested, ${m.accepted.size} passed every test. " + t.joinToString(" ") { "${it.draft.recipe.summary()}: ${it.verdict.lowercase()}." }.take(900),
                    if (m.accepted.isEmpty() && t.none { it.couldNotTell }) ResearchMemoryCategory.REJECTED_HYPOTHESIS else ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT, if (m.accepted.isEmpty()) KnowledgeSubject.NEGATIVE else KnowledgeSubject.STRATEGY)
            }
            for (c in m.candidates.filter { it.fromPlan.isNotEmpty() && it.state == CandidateState.TESTED }) stored += claims.add(
                "${c.draft.recipe.summary()}: ${c.origin.replaceFirstChar(Char::lowercase)}, and without a change on $where the result is ${c.verdict.lowercase()}.",
                when (c.verdict) { "ACCEPTED" -> ResearchMemoryCategory.UNTESTED_ASSUMPTION; "REJECTED" -> ResearchMemoryCategory.REJECTED_HYPOTHESIS; else -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT },
                if (c.verdict == "REJECTED") KnowledgeSubject.NEGATIVE else KnowledgeSubject.STRATEGY, "transfer:${c.fromPlan.take(12)}")
            // What failed, where, why, and what must change before the same idea is worth another test.
            for (c in m.candidates.filter { it.state == CandidateState.TESTED }) c.critique?.let { k -> stored += claims.add(
                "${c.draft.recipe.summary()} on $where: ${k.text()} The test windows held ${c.trades} trades.",
                if (c.verdict == "REJECTED") ResearchMemoryCategory.REJECTED_HYPOTHESIS else ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT, KnowledgeSubject.NEGATIVE, "failure:${c.planId!!.take(12)}") }
            return Result(if (stored == 0) "There was no result to save." else "The result is saved, also when it is negative.", facts + "Tests with a saved result of their own: ${m.candidates.count { it.claimId != null }}")
        }

        private fun report(): Result {
            baselineHolds()
            val (text, hash) = MissionReport.of(m)
            save(m.copy(report = text, reportHash = hash))
            return Result(MissionReport.conclusion(m))
        }
    }

    companion object {
        private val creation = Any()
        const val SOURCE = "local/research-mission"
        /** Why a mission cannot use a dataset, or null. */
        fun refuses(d: DatasetManifest): String? = if (d.resolution.timeframe == null) "The chosen dataset holds no bars." else FactorMarket.blocked(d)

        /** Why a mission of FOT itself does not open the reserved bars. */
        const val ONLY_NEW = "FOT found it by itself, so only prices that did not exist yet can confirm it. The reserved bars stay untouched for research of the owner."
        private const val PAUSED = "Paused. Everything until here is saved."
        const val HOLDOUT_SHARE = 0.2
        const val MIN_DEVELOPMENT_BARS = 2_000
        const val MIN_HOLDOUT_BARS = 400
        private const val HOLDOUT_WINDOWS = 40
        const val MAX_FROM_STUDY = 3
        /** The search ends when this share of the time is used, so that the tests have the rest. */
        private const val SEARCH_TIME = 0.5
        private const val SAVE_EVERY = 20
        private const val MAX_FORMULAS = 6
        private const val MAX_EDGE = 4 * 86_400_000L
        private const val MAX_SHAPES = 2
        /** Places of one finding that the chart is led to. */
        private const val MAX_SAID = 6
        /** Length of the shapes and size of the patterns that a mission looks for. */
        private const val PATTERN_BARS = 24
        const val MADE_BY = "research mission"
        private const val MAX_TRANSFERS = 2
        private const val MAX_REJECTED = 0.05
        private const val MAX_MISSING = 0.2
        private const val DAY = 86_400_000L

        /** Checks of the protocol, with what it means when one is not passed. */
        internal val CHECKS = linkedMapOf(
            "LOOK_AHEAD" to "The rule may use later bars.",
            RandomEntryTest.METHOD to "Entries at random bars did as well.",
            MatchedReturns.METHOD to "It is not reliably better than a simple trend rule and than doing nothing.",
            "WALK_FORWARD" to "The walk-forward test does not support it.",
            "WFO_CONSISTENCY" to "Too many test windows lost, or results fell after the training part.",
            "COST_STRESS" to "Higher costs remove the profit.",
            MarketStress.LATENCY to "With orders one bar later the profit is gone.",
            MarketStress.MISSING to "Without a few bars the profit is gone.",
            "BLOCK_BOOTSTRAP" to "The trades in another order could end with a loss.",
            "DEFLATED_SHARPE" to "The result can be luck after so many tried rules.",
            "PBO" to "What was better in one part of the data was often worse in the other.",
            "PARAMETER_STABILITY" to "A small change of stop or target changes the result.",
            "PURGE_EMBARGO" to "Training and test bars are not clearly separated.",
        )

        internal fun rules(n: Int) = if (n == 1) "1 rule" else "$n rules"
        internal fun percent(share: Double) = String.format(Locale.ROOT, "%.0f %%", share * 100)
        internal fun number(x: Double) = String.format(Locale.ROOT, "%.3f", x)
        internal fun signed(pct: Double?) = if (pct == null) "no result" else String.format(Locale.ROOT, "%+.1f %%", pct)
        internal fun costText(c: ExecutionCosts) = listOfNotNull("slippage ${c.slippagePct} %", c.commissionPct.takeIf { it > 0 }?.let { "commission $it %" }, c.spreadTicks.takeIf { it > 0 }?.let { "spread $it ticks of ${c.tickSize}" }).joinToString()
    }
}
