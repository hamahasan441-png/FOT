package com.fot.feature.autonomous

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.charts.activity.ActivityEnd
import com.fot.core.charts.activity.ActivityKind
import com.fot.core.charts.activity.ActivityStep
import com.fot.core.charts.activity.ChartActivity
import com.fot.core.charts.activity.StepState
import com.fot.core.common.noted
import com.fot.core.marketdata.MarketDataService
import com.fot.core.p23.agent.exam.ExamStore
import com.fot.core.p23.agent.knowledge.KnowledgeQuery
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskStore
import com.fot.core.p23.agent.loop.EvidenceState
import com.fot.core.p23.omega.ai.AiModelRef
import com.fot.core.p23.omega.ai.AiOffer
import com.fot.core.p23.omega.ai.AiProgress
import com.fot.core.p23.omega.ai.AiProvider
import com.fot.core.p23.omega.ai.AiSession
import com.fot.core.p23.qx.QxAgentPreview
import com.fot.core.p23.qx.QxAgentSession
import com.fot.core.p23.qx.QxDirectSession
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.QxPreview
import com.fot.core.p23.qx.QxSnapshotStudy
import com.fot.core.p23.qx.chat.ChartTopic
import com.fot.core.p23.qx.chat.ChatAction
import com.fot.core.p23.qx.chat.ChatActionKind
import com.fot.core.p23.qx.chat.ChatAnswers
import com.fot.core.p23.qx.chat.ChatEvidence
import com.fot.core.p23.qx.chat.ChatIntent
import com.fot.core.p23.qx.chat.ChatLanguage
import com.fot.core.p23.qx.chat.ChatMessage
import com.fot.core.p23.qx.chat.ChatPrompt
import com.fot.core.p23.qx.chat.ChatRouter
import com.fot.core.p23.qx.chat.ConversationStore
import com.fot.core.p23.qx.chat.MasterAiSettings
import com.fot.core.p23.qx.chat.MissionCommand
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.security.CredentialSlot
import com.fot.core.security.QxCredentialVault
import com.fot.feature.workspace.terminal.AnswerMark
import com.fot.feature.workspace.terminal.AnswerMarks
import java.math.BigDecimal
import java.util.concurrent.Executors

/** The price of one AI answer. */
sealed interface AiPrice {
    /** [send] sends [exactText] once, after the consent of the owner, and tells what the model does. */
    class Offer(val model: String, val provider: String, val atMostUsd: BigDecimal, val exactText: String, val send: ((AiProgress) -> Unit) -> ChatPrompt.Result) : AiPrice
    class None(val reason: String) : AiPrice
}

/** The AI provider that the owner chose. [price] gets a question and the limit of all costs in USD, and sends neither. */
class AiConnection(
    val price: (ChatPrompt, String) -> AiPrice,
    val mission: MissionModel,
    /** The price of a task with tools: model, number of requests, limit of all costs in USD. */
    val agent: (String, Int, String) -> AgentPrice = { _, _, _ -> AgentPrice.None("This connection has no tools.") },
    /** What all requests of this phone were booked with so far, or null when the record cannot be read. */
    val spent: () -> BigDecimal? = { null },
)

/** Where the key of a provider is kept. */
internal fun AiProvider.vault(context: Context) = QxCredentialVault(context, when (this) {
    AiProvider.OPENROUTER -> CredentialSlot.OPENROUTER
    AiProvider.ANTHROPIC -> CredentialSlot.ANTHROPIC
    AiProvider.OPENAI -> CredentialSlot.OPENAI
    AiProvider.GEMINI -> CredentialSlot.GEMINI
    AiProvider.PHONE -> error("The model of this phone has no key.")
})

/** Who gets the text of a request to [model], for the notice before the consent. */
internal fun receivers(model: String): String = AiModelRef.provider(model).let { if (it == AiProvider.OPENROUTER) "OpenRouter and this provider" else if (it.local) "the model on this phone" else it.label }

/**
 * The connection with the keys and the record of costs of this phone. The name of the model decides which provider is asked, and
 * nothing goes to another one. At OpenRouter the cheapest endpoint that keeps no data is taken. The model of this phone needs
 * neither a key nor a price.
 */
fun directConnection(context: Context, controller: AutonomousController): AiConnection {
    val app = context.applicationContext
    val chat = controller.chat
    fun direct() = AiSession(qxBudgetLedger(app), prices = { chat.settings.price(it) }, readKey = { it.vault(app).read() })
    val router = routerConnection(app)
    fun routed(model: String) = AiModelRef.provider(model) == AiProvider.OPENROUTER
    /** The file that [model] names, when it works on this phone. */
    fun local(model: String) = AiModelRef.parse(model)?.takeIf { it.provider.local }?.id
    return AiConnection(
        price = { question, limit ->
            local(question.model)?.let { PhoneModels.of(app).answerOffer(question, it) } ?: if (routed(question.model)) router.price(question, limit) else direct().let { session ->
                when (val o = session.priceAnswer(question, limit)) {
                    is AiOffer.Blocked -> AiPrice.None(o.reason)
                    is AiOffer.Ready -> AiPrice.Offer(question.model, o.ref.provider.label, o.atMostUsd, question.text()) { session.send(o, question, it) }
                }
            }
        },
        mission = { idea, limit -> if (local(idea.model) != null) QxDiscoveryResult.Blocked(NO_PROPOSALS) else if (routed(idea.model)) router.mission(idea, limit) else direct().propose(idea, limit) },
        agent = { model, requests, limit ->
            local(model)?.let { PhoneModels.of(app).agentOffer(model, it, requests) } ?: if (routed(model)) router.agent(model, requests, limit) else direct().let { session ->
                when (val o = session.priceTask(model, requests, limit)) {
                    is AiOffer.Blocked -> AgentPrice.None(o.reason)
                    is AiOffer.Ready -> AgentPrice.Offer(model, o.ref.provider.label, o.requests, o.atMostUsd, nativeCalls = true) { session.open(o, progress = it) }
                }
            }
        },
        spent = { qxBudgetLedger(app).total() },
    )
}

/** A strategy of the search is a long form with exact names and limits, too much for the room of a model on the phone. */
internal const val NO_PROPOSALS = "The model on this phone cannot propose strategies for a mission. Choose a model of a provider, or set the AI proposals to 0."

private fun routerConnection(app: Context): AiConnection {
    fun session() = QxDirectSession(qxBudgetLedger(app)) { QxCredentialVault(app).read() }
    return AiConnection(
        price = { question, limit ->
            val session = session()
            when (val p = session.preview(question, limit)) {
                is QxPreview.Blocked -> AiPrice.None(p.reason)
                is QxPreview.Ready -> p.choices.minBy { it.reservedUsd }.let { q -> AiPrice.Offer(q.model, q.provider, q.reservedUsd, q.prompt) { session.send(question, q, consent = true) } }
            }
        },
        mission = { idea, limit ->
            val session = session()
            when (val p = session.preview(idea, limit)) {
                is QxPreview.Blocked -> QxDiscoveryResult.Blocked(p.reason)
                is QxPreview.Ready -> session.send(p.choices.minBy { it.reservedUsd }, consent = true)
            }
        },
        agent = { model, requests, limit ->
            val session = QxAgentSession(qxBudgetLedger(app)) { QxCredentialVault(app).read() }
            when (val p = session.preview(model, requests, limit)) {
                is QxAgentPreview.Blocked -> AgentPrice.None(p.reason)
                is QxAgentPreview.Ready -> p.choices.first().let { q -> AgentPrice.Offer(q.model, q.provider, q.requests, q.atMostUsd, q.nativeCalls) { session.open(q) } }
            }
        },
    )
}

/**
 * The conversation with Master AI. FOT answers from its own calculations, its stored results and the
 * state of the research. The AI model of the owner can explain the same evidence; it gets nothing else.
 * Calls come from the main thread; the work runs on one background thread.
 */
class MasterAiChat internal constructor(private val controller: AutonomousController, private val store: ConversationStore, taskStore: AgentTaskStore, private val nowMs: () -> Long, examStore: () -> ExamStore = { ExamStore(null) }) {
    /** An AI answer that waits for the consent of the owner. */
    class Offer(val questionId: Long, val evidenceLines: Int, val price: AiPrice.Offer)

    /** What the owner said on another screen, or why it was not understood. */
    class Heard(val text: String, val understood: Boolean)

    /** Set until the panel of the conversation has taken it over. */
    internal var heard: Heard? by mutableStateOf(null)

    var messages: List<ChatMessage> by mutableStateOf(store.messages())
        private set
    var settings: MasterAiSettings by mutableStateOf(store.settings())
        private set
    var busy: Boolean by mutableStateOf(false)
        private set
    var offer: Offer? by mutableStateOf(null)
        private set
    /** What the model does while an answer is written, or null. */
    var progress: AiProgress? by mutableStateOf(null)
        private set
    /** A message about the conversation itself, such as a model that did not answer. */
    var notice: String? by mutableStateOf(store.problem)
        private set
    /** Set by the screen, because the key and the cost record need the application. */
    var connection: AiConnection? = null
    /** Reads an answer aloud when the owner wants that. Set by the screen. */
    internal var speak: ((String) -> Unit)? = null

    /** A source that a mark of the chart opened. Each tap makes a new one, so the same source can be opened again. */
    internal class Source(val answer: Long, val id: String)
    internal var source: Source? by mutableStateOf(null)
        private set

    init { controller.terminal.marks.openSource = { answer, number -> source = Source(answer, "E$number") } }

    /** The sheet has shown the source of a mark. */
    internal fun sourceSeen(s: Source) { if (source === s) source = null }

    /** Work of the model with the tools of FOT. */
    val tasks: MasterAiTasks = MasterAiTasks(controller, this, taskStore, nowMs)
    /** Shows whether the model measures and admits what it does not know. */
    val exam: MasterAiExam = MasterAiExam(controller, this, examStore, nowMs)

    private val worker by lazy { Executors.newSingleThreadExecutor { task -> Thread(task, "fot-chat").apply { isDaemon = true } } }

    /** What FOT or the model does for the question that was asked last, for the chart. */
    internal var work: ChartActivity? by mutableStateOf(null)
        private set

    private fun begin(question: Long, kind: ActivityKind, text: String) {
        val id = AiSteps.questionId(question)
        val before = work?.takeIf { it.id == id }?.steps.orEmpty().map { if (it.state == StepState.RUNS) it.copy(state = StepState.DONE) else it }
        busy = true
        work = ChartActivity(id, before + ActivityStep("Q${before.size + 1}", kind, text, StepState.RUNS))
        controller.latestWork = id
    }

    private fun end(good: Boolean, words: String) {
        busy = false
        work = work?.let { w -> w.copy(steps = w.steps.dropLast(1) + w.steps.takeLast(1).map { it.copy(state = if (good) StepState.DONE else StepState.FAILED) }, end = if (good) ActivityEnd.DONE else ActivityEnd.STOPPED, ending = words) }
    }

    fun changeSettings(next: MasterAiSettings) {
        settings = next
        offer = null
        worker.execute { store.saveSettings(next) }
    }

    fun clear() {
        if (busy) return
        messages = emptyList()
        controller.terminal.marks.clear()
        source = null
        offer = null
        notice = null
        save()
    }

    fun send(text: String) {
        val question = text.trim().take(ResearchGoal.MAX_TEXT)
        if (question.isEmpty() || busy) return
        offer = null
        notice = null
        val asked = add(ChatMessage(nextId(), nowMs(), fromOwner = true, text = question))
        answer(asked)
    }

    private fun answer(asked: ChatMessage) {
        val words = ChatAnswers(ChatLanguage.of(asked.text))
        val known = controller.terminal.instruments.map { it.symbol }
        when (val intent = ChatRouter.route(asked.text, known)) {
            is ChatIntent.Help -> reply(asked, words.help())
            is ChatIntent.Research -> when {
                intent.goal.deepResearch && !com.fot.core.p23.qx.mission.levels.LevelRequest.suggested(intent.goal) ->
                    reply(asked, words.deepResearchPlan(intent.goal, settings))
                else -> reply(asked, words.researchQuestion(intent.goal))
            }
            is ChatIntent.Mission -> command(asked, words, intent.command)
            is ChatIntent.OpenChart -> openChart(asked, words, intent.market)
            is ChatIntent.Chart -> {
                val terminal = controller.terminal
                val shown = terminal.symbolOf(terminal.state.activePane())
                val asks = intent.market
                if (asks.symbols.isNotEmpty() && !asks.matches(shown)) reply(asked, words.otherMarket(shown, asks.market, openAction(words, asks)))
                else readChart(asked, words, intent)
            }
            is ChatIntent.Portfolio -> work(asked, ActivityKind.RISK, "Reads your simulated account") { words.portfolio(controller.portfolio.read()) }
            is ChatIntent.Knowledge -> work(asked, ActivityKind.KNOWLEDGE, "Searches the memory") {
                val vault = controller.p23Facade.knowledge
                words.knowledge(vault.search(query(asked.text)), share = { vault.shareable(it).orEmpty() })
            }
        }
    }

    private fun readChart(asked: ChatMessage, words: ChatAnswers, intent: ChatIntent.Chart) {
        // The bars are taken on the main thread, so a replay or a chart change cannot mix two series.
        val request = controller.visibleChartRequest()
        if (request.candles.isEmpty()) return reply(asked, words.noBars(shownChart()))
        val query = query(asked.text)
        val market = controller.terminal.liveMarket()
        val series = controller.activeSeries()
        val (kind, step) = when (intent.topic) {
            ChartTopic.LEVELS -> ActivityKind.LEVELS to "Looks for support and resistance"
            ChartTopic.SWEEPS -> ActivityKind.LEVELS to "Looks for swept highs and lows"
            ChartTopic.FLOW -> ActivityKind.FLOW to "Reads the single trades"
            ChartTopic.POSITIONS -> ActivityKind.FLOW to "Reads the positions of large traders"
            else -> ActivityKind.READ to "Reads the bars of the chart"
        }
        work(asked, kind, step) {
            runCatching {
                val vault = controller.p23Facade.knowledge
                words.chart(QxSnapshotStudy.inspect(request), intent.topic, vault.search(query), if (intent.topic == ChartTopic.LEVELS) controller.levelForecast(series) else null,
                    if (intent.topic == ChartTopic.POSITIONS) controller.positions.read(series) else null, if (intent.topic == ChartTopic.FLOW) controller.trades.read() else null, market) { vault.shareable(it).orEmpty() }
            }.noted("Reading the chart for Master AI").getOrElse { words.chartFailed() }
        }
    }

    private fun query(text: String): KnowledgeQuery {
        val terminal = controller.terminal
        val pane = terminal.state.activePane()
        return KnowledgeQuery(text = text, instrument = terminal.symbolOf(pane), assetClass = terminal.instrumentFor(pane).assetClass, timeframe = pane.timeframeLabel, limit = 5)
    }

    // ------------------------------------------------------------------ chart and research commands

    private fun chartFor(goal: ResearchGoal): String? {
        val terminal = controller.terminal
        val pane = terminal.state.activePane()
        if (goal.symbols.isEmpty() || goal.matches(terminal.symbolOf(pane))) return pane.instrumentId
        // Candles of an exchange and datasets come before demo prices.
        return terminal.instruments.filter { goal.matches(it.symbol) }.minByOrNull { if (it.demoOnly) 1 else 0 }?.id?.value
    }

    private fun openAction(words: ChatAnswers, goal: ResearchGoal): ChatAction? = chartFor(goal)?.let { id ->
        ChatAction(ChatActionKind.OPEN_CHART, words.openLabel(controller.terminal.instruments.first { it.id.value == id }.symbol), "$id|${goal.timeframe?.label.orEmpty()}")
    }

    private fun openChart(asked: ChatMessage, words: ChatAnswers, goal: ResearchGoal) {
        val id = chartFor(goal)
        if (id == null) reply(asked, words.otherMarket(controller.terminal.symbolOf(controller.terminal.state.activePane()), goal.market, null))
        else { show(id, goal.timeframe?.label.orEmpty()); reply(asked, words.opened(shownChart())) }
    }

    private fun show(instrumentId: String, timeframe: String) = controller.terminal.updateActivePane(instrumentId = instrumentId, timeframeLabel = timeframe.ifEmpty { null })

    private fun shownChart(): String = controller.terminal.state.activePane().let { "${controller.terminal.symbolOf(it)} ${it.timeframeLabel}" }

    /** Saved legacy start actions also pass through the current owner form. */
    fun needsForm(action: ChatAction): Boolean {
        if (action.kind != ChatActionKind.START_RESEARCH) return false
        val goal = ResearchGoal.parse(action.argument)
        return !goal.deepResearch || com.fot.core.p23.qx.mission.levels.LevelRequest.suggested(goal)
    }

    fun missionModel() = model()

    fun linked(question: ChatMessage, proposal: ChatMessage, made: ResearchMission) {
        if (messages.none { it.id == proposal.id && it.actions.isNotEmpty() } ||
            made.mandate?.form?.requestId != proposal.researchId()) return
        messages = messages.map { if (it.id == proposal.id) it.copy(actions = emptyList()) else it }
        val words = ChatAnswers(ChatLanguage.of(question.text))
        reply(question, if (made.queued || controller.mission?.id != made.id) words.researchQueued(made.goal, made.budget, made.id)
            else words.researchStarted(made.goal, made.budget, made.id))
    }

    fun act(message: ChatMessage, action: ChatAction) {
        if (busy || needsForm(action) || messages.none { it == message && action in it.actions }) return
        val question = messages.firstOrNull { it.id == message.answers } ?: message
        // An action is used once.
        messages = messages.map { if (it.id == message.id) it.copy(actions = emptyList()) else it }
        when (action.kind) {
            ChatActionKind.START_RESEARCH -> startResearch(question, action.argument, message.text)
            ChatActionKind.CANCEL_MISSION -> { controller.cancelMission(action.argument); save() }
            ChatActionKind.OPEN_CHART -> { show(action.argument.substringBefore('|'), action.argument.substringAfter('|')); answer(question) }
        }
    }

    /** The mission that the owner means: the one that runs, or the newest that is not finished. */
    private fun openMission(): ResearchMission? = controller.mission?.takeIf { controller.missionRunning || !it.state.finished } ?: controller.missions.firstOrNull { !it.state.finished }

    private fun command(asked: ChatMessage, words: ChatAnswers, command: MissionCommand) {
        val linked = if (command == MissionCommand.STATUS) messages.lastOrNull { it.missionId.isNotBlank() }?.missionId else null
        val m = linked?.let { id -> controller.freshMissions().firstOrNull { it.id == id } } ?: openMission()
            ?: controller.missions.firstOrNull()?.takeIf { command == MissionCommand.STATUS }
        val running = controller.missionRunning && controller.mission?.id == m?.id
        when {
            m == null -> reply(asked, words.noMission())
            command == MissionCommand.STATUS -> reply(asked, words.mission(m, running))
            command == MissionCommand.PAUSE && (running || m.state == MissionState.WAITS) -> { controller.pauseMission(); reply(asked, words.pausing(m)) }
            command == MissionCommand.CONTINUE && !controller.missionRunning && !m.waitsForOwner && !m.queued && m.notBeforeMs == null -> { controller.continueMission(m.id, model()); reply(asked, words.continuing(m)) }
            command == MissionCommand.CANCEL -> reply(asked, words.confirmCancel(m, running))
            else -> reply(asked, words.mission(m, running))
        }
    }

    private fun model(): MissionModel = connection?.mission ?: { _, _ -> QxDiscoveryResult.Blocked("The AI provider is not available.") }

    private fun startResearch(asked: ChatMessage, instruction: String, approvedPlan: String? = null) {
        val words = ChatAnswers(ChatLanguage.of(asked.text))
        val s = settings
        val goal = ResearchGoal.parse(instruction, controller.datasetCatalog?.list().orEmpty().map { it.instrument })
        if (goal.deepResearch) {
            // A saved action can outlive a change of model, budget or available instruments.
            val current = words.deepResearchPlan(goal, s)
            if (approvedPlan != current.text) return reply(asked, current)
        }
        val budget = s.researchBudget(goal.deepResearch)
        val waits = controller.missionActive
        controller.authorize(model(), { runner ->
            runner.create(instruction, budget, if (budget.aiProposals > 0) s.model else "", "",
                requestId = asked.researchId(), original = asked.text)
        }) { refused ->
            val made = controller.newestMission
            if (messages.any { it.id == asked.id }) reply(asked, when {
                refused != null || made == null -> words.researchRefused(refused.orEmpty())
                waits -> words.researchQueued(made.goal, budget, made.id)
                else -> words.researchStarted(made.goal, budget, made.id)
            })
        }
    }

    // ------------------------------------------------------------------ the AI model of the owner

    /** True when the chosen model can explain [message], which FOT wrote. */
    fun canAsk(message: ChatMessage): Boolean = !message.fromOwner && message.model.isEmpty() && settings.model.isNotEmpty() && message.evidence.any { it.share.isNotBlank() } &&
        messages.none { it.answers == message.answers && it.model.isNotEmpty() }

    /** Asks for the price of an AI answer. It is sent when the owner agrees, or at once when the owner agreed in Settings. */
    fun askModel(message: ChatMessage) {
        val question = messages.firstOrNull { it.id == message.answers } ?: return
        val connection = connection ?: return
        val s = settings
        if (busy || !canAsk(message)) return
        val prompt = ChatPrompt.of(s.model, question.text, message) ?: return
        offer = null
        notice = null
        begin(question.id, ActivityKind.THINK, if (s.local) WRITES else "Asks for the price of an answer")
        worker.execute {
            when (val price = runCatching { connection.price(prompt, s.limitUsd) }.getOrElse { AiPrice.None("The AI provider cannot be reached.") }) {
                is AiPrice.None -> controller.publish { end(false, "Master AI cannot ask the model"); notice = price.reason }
                is AiPrice.Offer -> {
                    val waiting = Offer(question.id, prompt.evidence.size, price)
                    if (s.mayAnswerAtOnce || s.local) { controller.publish { begin(question.id, ActivityKind.THINK, WRITES) }; deliver(waiting) } else controller.publish { end(true, "The price of the answer is known"); offer = waiting }
                }
            }
        }
    }

    /** The owner agreed to one request with the price of [offer]. */
    fun sendOffer() {
        val agreed = offer ?: return
        if (busy) return
        offer = null
        begin(agreed.questionId, ActivityKind.THINK, WRITES)
        worker.execute { deliver(agreed) }
    }

    fun dropOffer() { offer = null }

    private fun deliver(o: Offer) {
        val result = runCatching { o.price.send { p -> controller.publish { if (busy) progress = p } } }.getOrElse { ChatPrompt.Result.Blocked(if (AiModelRef.provider(o.price.model).local) "The model stopped at an unexpected error." else "The request stopped. Check the record of costs.") }
        controller.publish {
            progress = null
            end(result is ChatPrompt.Result.Answered, if (result is ChatPrompt.Result.Answered) ANSWERED else "The model gave no answer")
            when (result) {
                is ChatPrompt.Result.Blocked -> notice = result.reason
                is ChatPrompt.Result.Answered -> {
                    read(add(ChatMessage(nextId(), nowMs(), fromOwner = false, text = result.text, answers = o.questionId, evidence = result.cited, warnings = result.warnings, model = o.price.model)))
                }
            }
        }
    }

    /** The answer of a finished task joins the conversation with every call that ran, not only the cited ones. */
    internal fun taskDone(t: AgentTask) {
        if (messages.none { it.id == t.questionId } || messages.any { it.taskId == t.id }) return
        val warnings = t.warnings + listOfNotNull(t.missing.takeIf { it.isNotEmpty() }?.let { "Not known: $it" })
        val evidence = t.evidence.map { e -> ChatEvidence(e.id, "${if (e.state == EvidenceState.OK) "ran" else "failed"} · ${MasterAiTasks.line(e)}" + if (e.id in t.cites) " · cited" else "", e.output, share = e.output, places = e.places) }
        read(add(ChatMessage(nextId(), nowMs(), fromOwner = false, text = t.answer, answers = t.questionId, source = t.market.label, evidence = evidence, warnings = warnings, model = t.model, taskId = t.id)))
    }

    // ------------------------------------------------------------------ marks on the chart

    /** The marks of [message], each with the number of its source. */
    private fun marks(message: ChatMessage): List<AnswerMark> = message.evidence.flatMap { e -> e.id.removePrefix("E").toIntOrNull()?.let { n -> e.places.map { AnswerMark(n, it) } }.orEmpty() }

    /**
     * Shows where [evidence] stands on the chart, with the other marks of [message]. Opens the market when the chart shows
     * another one. False when the chart cannot show it; [notice] then says why.
     */
    internal fun showOnChart(message: ChatMessage, evidence: ChatEvidence): Boolean {
        val places = evidence.places.ifEmpty { return false }
        val terminal = controller.terminal
        val market = places.first().market
        notice = null
        val until = places.maxOf { it.seenUntilMs }
        val now = terminal.state.replayAsOfMs
        if (now != null && now < until) {
            notice = "The chart stands at ${MarketDataService.formatUtc(now)}. These places were found with bars up to ${MarketDataService.formatUtc(until)}, so they stay hidden until you end Practice."
            return false
        }
        val (from, to) = places.minOf { it.timeMs } to places.maxOf { it.timeMs }
        if (!AnswerMarks.isOn(places.first(), terminal.liveMarket())) {
            if (market.datasetId.isNotEmpty()) controller.showPlacesOnChart(market.datasetId, market.timeframe, from, to)
            else {
                // Without a dataset the chart names a market by its id.
                val id = terminal.instruments.firstOrNull { it.id.value.equals(market.symbol, true) }?.id?.value
                if (id == null) { notice = "${market.symbol} is not in your list of markets now."; return false }
                show(id, market.timeframe)
            }
        }
        val chosen = evidence.id.removePrefix("E").toIntOrNull() ?: 0
        terminal.marks.show(message.id, marks(message), chosen)
        // Bars that still load show the marks when they are there.
        if (AnswerMarks.isOn(places.first(), terminal.liveMarket())) terminal.bringIntoView(from, to)
        return true
    }

    // ------------------------------------------------------------------ messages

    private fun work(asked: ChatMessage, kind: ActivityKind, step: String, make: () -> ChatAnswers.Draft) {
        begin(asked.id, kind, step)
        worker.execute {
            val draft = runCatching(make)
            controller.publish {
                end(draft.isSuccess, if (draft.isSuccess) ANSWERED else "The answer could not be made")
                draft.onSuccess { d ->
                    val m = write(asked, d)
                    // With the consent of the owner the model answers too, and only its answer is read aloud.
                    if (settings.mayAnswerAtOnce && canAsk(m)) askModel(m) else read(m)
                }
                    .onFailure { notice = "The answer could not be made: ${it.message ?: it.javaClass.simpleName}" }
            }
        }
    }

    private fun reply(asked: ChatMessage, d: ChatAnswers.Draft) = read(write(asked, d))

    private fun read(m: ChatMessage) { if (settings.readAloud) speak?.invoke(m.text) }

    private fun write(asked: ChatMessage, d: ChatAnswers.Draft): ChatMessage =
        add(ChatMessage(nextId(), nowMs(), fromOwner = false, text = d.text, answers = asked.id, source = d.source, evidence = d.evidence, warnings = d.warnings, actions = d.actions, missionId = d.missionId))

    private fun nextId() = (messages.lastOrNull()?.id ?: 0L) + 1

    private fun add(m: ChatMessage): ChatMessage {
        messages = (messages + m).takeLast(ConversationStore.MAX_MESSAGES)
        // The marks of an earlier answer stay until a newer one has its own.
        marks(m).ifEmpty { null }?.let { controller.terminal.marks.show(m.id, it) }
        save()
        return m
    }

    private fun save() {
        val all = messages
        worker.execute { store.saveMessages(all); store.problem?.let { p -> controller.publish { notice = p } } }
    }

    private companion object {
        const val WRITES = "Writes the answer"
        const val ANSWERED = "Master AI has an answer"
    }
}

/** Stable across restoration of a conversation, independent of the selected model. */
internal fun ChatMessage.researchId() = "chat-$atMs-$id"
