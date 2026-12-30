package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.common.noted
import com.fot.core.p23.agent.AgentChart
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.factory.Artifact
import com.fot.core.p23.agent.factory.ArtifactFactory
import com.fot.core.p23.agent.factory.ArtifactKind
import com.fot.core.p23.agent.factory.ArtifactResult
import com.fot.core.p23.agent.factory.ArtifactState
import com.fot.core.p23.agent.factory.ArtifactStep
import com.fot.core.p23.agent.loop.AgentEvidence
import com.fot.core.p23.agent.loop.AgentLimits
import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentRunner
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.AgentTaskStore
import com.fot.core.p23.agent.loop.EvidenceState
import com.fot.core.p23.agent.loop.FotAgentTools
import com.fot.core.p23.agent.loop.TaskAccess
import com.fot.core.p23.agent.loop.TaskMandate
import com.fot.core.p23.agent.loop.ToolRun
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.agent.loop.WorldFact
import com.fot.core.p23.omega.ai.AiModelRef
import com.fot.core.p23.omega.ai.AiProgress
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.Executors

/** The price of a task with tools. */
sealed interface AgentPrice {
    /** [open] connects the model after the consent of the owner; it sends nothing yet. It tells what the model does during a request. */
    class Offer(val model: String, val provider: String, val requests: Int, val atMostUsd: BigDecimal, val nativeCalls: Boolean, val open: ((AiProgress) -> Unit) -> AgentModel) : AgentPrice {
        /** What it can take at most, in one line. */
        internal val most: String get() = "$requests requests, " + if (AiModelRef.provider(model).local) "no cost" else "USD ${atMostUsd.toPlainString()} together"
    }
    class None(val reason: String) : AgentPrice
}

/**
 * The tasks in which the AI model of the owner works with the tools of FOT. A task starts only after the owner saw
 * its price, and one task runs at a time. Calls come from the main thread; the work runs on one background thread.
 */
class MasterAiTasks internal constructor(private val controller: AutonomousController, private val chat: MasterAiChat, private val store: AgentTaskStore, private val nowMs: () -> Long) {
    /** A task that waits for the consent of the owner. */
    class Offer(val task: AgentTask, val price: AgentPrice.Offer, val limit: String)

    var tasks: List<AgentTask> by mutableStateOf(emptyList())
        private set
    var offer: Offer? by mutableStateOf(null)
        private set
    /** The task that runs or gets its price, or null. */
    var working: String? by mutableStateOf(null)
        private set
    var notice: String? by mutableStateOf(null)
        private set
    /** What the model does during the request that runs, or null. */
    var progress: AiProgress? by mutableStateOf(null)
        private set

    private val worker by lazy { Executors.newSingleThreadExecutor { job -> Thread(job, "fot-agent").apply { isDaemon = true } } }
    @Volatile private var runner: AgentRunner? = null
    /** The model of a task that the owner agreed to in this session. Going on with it needs no new price. */
    private var agreed: Pair<String, AgentModel>? = null
    private var loaded = false

    private fun agentTools(namesAllowed: () -> Boolean) = FotAgentTools(controller.p23Facade, nowMs, privateAllowed = { chat.settings.taskReadsAccount }, moreFacts = ::facts, chart = { controller.onMain { AgentChart(controller.activeSeries(), controller.terminal.state.replayAsOfMs ?: 0L) } }, view = controller.chartControl::keep, namesAllowed = namesAllowed)
    private val tools = agentTools { chat.settings.taskReadsChart }
    /** For steps that the owner repeats. No model reads their results, so they may name the markets of the owner. */
    private val ownTools = agentTools { true }

    fun load() {
        if (loaded) return
        loaded = true
        worker.execute { val found = store.load(); controller.publish { tasks = (tasks + found).distinctBy { it.id } } }
    }

    fun of(questionId: Long): AgentTask? = tasks.firstOrNull { it.questionId == questionId }

    /** What the bars alone do not say. */
    private fun facts(): List<WorldFact> = controller.onMain {
        buildList {
            if (controller.terminal.state.replayAsOfMs != null) add(WorldFact("Replay", controller.terminal.replayLabel(), "FOT", "Later bars exist and are hidden. Nothing after this time is known."))
            addAll(controller.chartControl.facts(chat.settings.taskReadsChart))
            chat.settings.about.takeIf { it.isNotBlank() }?.let { add(WorldFact("Note of the owner", it, "the owner", "It tells how the owner works and wants answers. It proves nothing about a market and changes no rule.")) }
            controller.p23Facade.toolBackend.drawings?.own()?.takeIf { it.isNotEmpty() }?.let { own -> add(WorldFact("Drawings of Master AI", own.joinToString { "${it.id} ${it.label}" }.take(600), "FOT", "Earlier drawings, no evidence.")) }
            controller.mission?.takeIf { controller.missionRunning }?.let { add(WorldFact("Research that runs", it.goal.text.take(120), "FOT", "Its result is not known yet.")) }
        }
    }

    fun canStart(questionId: Long): Boolean = working == null && chat.settings.ready && of(questionId) == null && offer?.task?.questionId != questionId

    /** Asks for the price of a task that works on [goal]. */
    fun price(questionId: Long, goal: String) {
        if (!canStart(questionId)) return
        load()
        val s = chat.settings
        val id = "agent-" + UUID.randomUUID()
        notice = null
        ask(id) {
            val market = tools.market() ?: return@ask AgentPrice.None("The chart shows no bars.") to null
            quote(s.model, s.taskRequests, s.limitUsd).let { p -> p to AgentTask(id, goal.trim(), s.model, market, AgentLimits(requests = s.taskRequests, toolCalls = 2 * s.taskRequests, usd = (p as? AgentPrice.Offer)?.atMostUsd?.toPlainString() ?: "0"), nowMs(), questionId = questionId) }
        }
    }

    private fun quote(model: String, requests: Int, limit: String): AgentPrice = runCatching { chat.connection?.agent?.invoke(model, requests, limit) }.noted("Cost of an AI task").getOrNull() ?: AgentPrice.None("The AI provider cannot be reached.")

    private fun current(task: AgentTask): Boolean {
        val settings = chat.settings
        if (!settings.ready || task.model != settings.model) return false
        val contract = task.mandate ?: return true // Older tasks always receive a new offer.
        val access = contract.access
        return contract.matches(task) && access.account == settings.taskReadsAccount &&
            access.chartNames == settings.taskReadsChart && access.phoneLimitUsd == settings.limitUsd &&
            access.ownerNoteHash == Hashing.sha256(settings.about)
    }

    private fun compatible(task: AgentTask, price: AgentPrice.Offer, limit: String): Boolean {
        val contract = task.mandate
        val total = task.limits.usd.toBigDecimalOrNull() ?: return false
        return current(task) && task.model == price.model && chat.settings.limitUsd == limit &&
            price.requests == task.requestsLeft && price.atMostUsd.signum() >= 0 &&
            task.reservedUsd + price.atMostUsd <= total &&
            (contract == null || price.provider == contract.access.endpoint)
    }

    private fun ask(id: String, make: () -> Pair<AgentPrice, AgentTask?>) {
        val limit = chat.settings.limitUsd
        working = id
        offer = null
        worker.execute {
            val made = runCatching(make).getOrElse { AgentPrice.None("The price could not be read.") to null }
            controller.publish {
                working = null
                val price = made.first
                val task = made.second
                if (price is AgentPrice.Offer && task != null) {
                    if (compatible(task, price, limit)) offer = Offer(task, price, limit) else notice = SCOPE_CHANGED
                } else notice = (price as? AgentPrice.None)?.reason
            }
        }
    }

    fun dropOffer() { offer = null }

    /** The owner agreed to the price of [offer]. */
    fun start() {
        val o = offer ?: return
        if (working != null) return
        offer = null
        if (!compatible(o.task, o.price, o.limit) || tasks.any { it.id == o.task.id && it != o.task }) {
            notice = SCOPE_CHANGED
            return
        }
        val s = chat.settings
        val access = TaskAccess(o.price.provider, s.taskReadsAccount, s.taskReadsChart, o.limit, tools.permitted(), Hashing.sha256(s.about))
        val authorized = if (o.task.mandate == null) o.task.copy(mandate = TaskMandate.freeze(o.task, access)) else o.task
        val model = runCatching { o.price.open { p -> controller.publish { if (working == o.task.id) progress = p } } }.getOrElse { notice = "The AI provider cannot be reached."; return }
        agreed = o.task.id to model
        run(authorized, model)
    }

    /** Goes on with a paused task. After a restart of the app the rest of it gets a new price first. */
    fun goOn(task: AgentTask) {
        if (working != null || task.state.finished || task.state == AgentTaskState.ASKS) return
        notice = null
        if (!current(task) || tasks.firstOrNull { it.id == task.id } != task) { notice = SCOPE_CHANGED; return }
        val model = agreed?.takeIf { it.first == task.id }?.second
        if (model != null) return run(task, model)
        if (task.requestsLeft < 1) { notice = "No request of this task is left."; return }
        val limit = chat.settings.limitUsd
        ask(task.id) { quote(task.model, task.requestsLeft, limit) to task }
    }

    fun answer(task: AgentTask, text: String) {
        if (working != null || text.isBlank() || task.state != AgentTaskState.ASKS || tasks.none { it == task }) return
        val next = AgentRunner.answered(task, text)
        put(next)
        worker.execute { store.save(next) }
        goOn(next)
    }

    fun pause() { runner?.pause() }

    /** Ends a task for good. What it found stays readable. */
    fun cancel(task: AgentTask) {
        val now = runner
        if (working == task.id && now != null) now.cancel()
        else if (working == null && !task.state.finished) {
            val ended = task.copy(state = AgentTaskState.CANCELLED, message = "You cancelled the task.", updatedMs = nowMs())
            put(ended)
            worker.execute { store.save(ended) }
        }
    }

    // ------------------------------------------------------------------ stored formulas and steps

    /** Results of the stored steps that ran last without a model. */
    class Repeat(val number: Int, val of: Artifact, val market: String, val results: List<AgentEvidence>, val finished: Boolean)
    private var repeats = 0
    var repeat: Repeat? by mutableStateOf(null)
        private set
    /** Grows with every change of the stored items. */
    var artifactsRevision: Int by mutableStateOf(0)
        private set
    private val factory get() = controller.p23Facade.artifacts

    /** Reading the revision draws the button again after a change of the stored items. */
    fun canKeep(task: AgentTask): Boolean = artifactsRevision >= 0 && task.state.finished && steps(task).isNotEmpty() && factory.all().none { it.taskId == task.id }

    /** The calls that ran, without drawing and storing. */
    private fun steps(task: AgentTask): List<ArtifactStep> = task.evidence.filter { it.state == EvidenceState.OK && it.tool !in NO_STEP }.map { ArtifactStep(it.tool, it.args) }.distinct().take(ArtifactFactory.MAX_STEPS)

    /** The owner keeps the steps of a finished task. */
    fun keepSteps(task: AgentTask, name: String) {
        notice = when (val r = factory.saveWorkflow(name, steps(task), task.goal.take(200), "owner", task.id)) {
            is ArtifactResult.Refused -> r.reason
            is ArtifactResult.Stored -> "Stored as ${r.artifact.id}. Memory shows it."
        }
        artifactsRevision++
    }

    fun retire(item: Artifact) { factory.retire(item.id, item.state == ArtifactState.READY); artifactsRevision++ }

    /** Something was stored outside of a task. Main thread. */
    internal fun artifactsChanged() { artifactsRevision++ }

    /** Runs stored steps on the visible chart. No model takes part and nothing leaves the phone. */
    fun repeat(item: Artifact) {
        if (working != null || item.kind != ArtifactKind.WORKFLOW) return
        val market = tools.market() ?: run { notice = "The chart shows no bars."; return }
        working = item.id
        notice = null
        val number = ++repeats
        repeat = Repeat(number, item, market.label, emptyList(), false)
        controller.latestWork = AiSteps.repeatId(number)
        val cancellation = ToolCancellation().also { repeating = it }
        worker.execute {
            val results = ArrayList<AgentEvidence>()
            controller.research.run(AiSteps.repeatId(number), "Runs the stored steps of ${item.name}", active = { !cancellation.isCancelled }) { for ((i, step) in item.steps.withIndex()) {
                val started = nowMs()
                val run = when {
                    cancellation.isCancelled -> break
                    tools.market() != market -> ToolRun(false, "The chart shows something else now.", "", "")
                    else -> runCatching { ownTools.run(step.tool, step.args, cancellation) }.getOrElse { ToolRun(false, "The step stopped: ${it.javaClass.simpleName}", "", "") }
                }
                results += AgentEvidence("E${i + 1}", step.tool, step.args, run.specialist, if (run.ok) EvidenceState.OK else EvidenceState.FAILED, run.output, run.auditId, startedMs = started, endedMs = nowMs())
                val now = results.toList()
                controller.publish { repeat = Repeat(number, item, market.label, now, false) }
            } }
            controller.publish { repeat = Repeat(number, item, market.label, results, true); working = null; repeating = null }
        }
    }

    @Volatile private var repeating: ToolCancellation? = null
    fun stopRepeat() { repeating?.cancel() }

    private fun put(task: AgentTask) { tasks = listOf(task) + tasks.filter { it.id != task.id } }

    private fun run(task: AgentTask, model: AgentModel) {
        working = task.id
        controller.latestWork = task.id
        put(task)
        val next = AgentRunner(model, tools, store::save, nowMs, show = { t -> controller.publish { put(t); progress = null } },
            stillAuthorized = ::current)
        runner = next
        worker.execute {
            val end = runCatching { controller.research.run(task.id, holdLimitMs = HOLD_LIMIT_MS, active = { task.id == working }) { next.run(withChart(task)) } }
            controller.publish {
                runner = null
                working = null
                progress = null
                artifactsRevision++
                end.onSuccess { t -> put(t); if (t.state == AgentTaskState.DONE) chat.taskDone(t) }
                    .onFailure { notice = "The task stopped: ${it.javaClass.simpleName}" }
            }
        }
    }

    /** A task that goes on needs the chart that it had opened. When that fails, the runner pauses it and says why. */
    private fun withChart(task: AgentTask): AgentTask {
        val m = task.market
        if (task.evidence.none { it.tool in FotAgentTools.OPENS && it.state == EvidenceState.OK } || tools.market() == m) return task
        val before = task.viewBefore.ifEmpty { tools.view() }
        tools.run(FotAgentTools.OPEN, mapOf("market" to m.datasetId.ifEmpty { m.symbol }, "barSize" to m.timeframe, "asOf" to if (m.asOfMs == 0L) "latest" else m.asOfMs.toString()), ToolCancellation())
        return task.copy(viewBefore = before)
    }

    /** Shows again what the owner saw before the task changed the chart. */
    fun bringBack(task: AgentTask) {
        if (working == task.id || task.viewBefore.isEmpty()) return
        if (!controller.chartControl.bringBack(task.viewBefore)) notice = "The earlier view cannot be read any more."
        val next = task.copy(viewBefore = "")
        put(next)
        worker.execute { store.save(next) }
    }

    companion object {
        /** The longest time that the pace of the owner may add to one task. */
        private const val HOLD_LIMIT_MS = 60_000L
        private const val SCOPE_CHANGED = "The model, endpoint, permissions, task or price changed. Restore the agreed settings or start a new task."
        private val NO_STEP = setOf("DrawOnChart", "RemoveDrawing", "SaveFormula", CREATE, DOWNLOAD) + FotAgentTools.VIEW + FotAgentTools.PRIVATE
        private const val CREATE = "CreateMission"
        private const val DOWNLOAD = "SuggestDownload"
        private val MISSION = Regex("(?m)^mission: ([a-f0-9-]{36})$")
        /** The missions that a task wrote down for the owner. */
        internal fun proposed(t: AgentTask): List<String> = t.evidence.filter { it.tool == CREATE && it.state == EvidenceState.OK }.mapNotNull { MISSION.find(it.output)?.groupValues?.get(1) }
        internal fun suggested(t: AgentTask): Boolean = t.evidence.any { it.tool == DOWNLOAD && it.state == EvidenceState.OK }
        /** Calls that the owner can see on the chart. */
        internal val ON_CHART = FotAgentTools.VIEW + "DrawOnChart"
        /** What the owner sees of one call. */
        fun line(e: AgentEvidence): String = "${e.tool}${if (e.args.isEmpty()) "" else e.args.entries.joinToString(", ", " (", ")") { "${it.key}: ${it.value}" }}"
    }
}
