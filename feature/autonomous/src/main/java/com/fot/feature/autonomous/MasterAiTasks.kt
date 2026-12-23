package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.agent.loop.AgentEvidence
import com.fot.core.p23.agent.loop.AgentLimits
import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentRunner
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.AgentTaskStore
import com.fot.core.p23.agent.loop.FotAgentTools
import com.fot.core.p23.agent.loop.WorldFact
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.Executors

/** The price of a task with tools. */
sealed interface AgentPrice {
    /** [open] connects the model after the consent of the owner; it sends nothing yet. */
    class Offer(val model: String, val provider: String, val requests: Int, val atMostUsd: BigDecimal, val nativeCalls: Boolean, val open: () -> AgentModel) : AgentPrice
    class None(val reason: String) : AgentPrice
}

/**
 * The tasks in which the AI model of the owner works with the tools of FOT. A task starts only after the owner saw
 * its price, and one task runs at a time. Calls come from the main thread; the work runs on one background thread.
 */
class MasterAiTasks internal constructor(private val controller: AutonomousController, private val chat: MasterAiChat, private val store: AgentTaskStore, private val nowMs: () -> Long) {
    /** A task that waits for the consent of the owner. */
    class Offer(val task: AgentTask, val price: AgentPrice.Offer)

    var tasks: List<AgentTask> by mutableStateOf(emptyList())
        private set
    var offer: Offer? by mutableStateOf(null)
        private set
    /** The task that runs or gets its price, or null. */
    var working: String? by mutableStateOf(null)
        private set
    var notice: String? by mutableStateOf(null)
        private set

    private val worker by lazy { Executors.newSingleThreadExecutor { job -> Thread(job, "fot-agent").apply { isDaemon = true } } }
    @Volatile private var runner: AgentRunner? = null
    /** The model of a task that the owner agreed to in this session. Going on with it needs no new price. */
    private var agreed: Pair<String, AgentModel>? = null
    private var loaded = false

    private val tools = FotAgentTools(controller.p23Facade, nowMs, privateAllowed = { chat.settings.taskReadsAccount }, moreFacts = ::facts, chart = { controller.onMain(controller::activeSeries) })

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
            controller.mission?.takeIf { controller.missionRunning }?.let { add(WorldFact("Research that runs", it.goal.text.take(120), "FOT", "Its result is not known yet.")) }
        }
    }

    fun canStart(questionId: Long): Boolean = working == null && chat.settings.model.isNotBlank() && chat.settings.limit != null && of(questionId) == null && offer?.task?.questionId != questionId

    /** Asks for the price of a task that works on [goal]. */
    fun price(questionId: Long, goal: String) {
        if (!canStart(questionId)) return
        load()
        val s = chat.settings
        val id = "agent-" + UUID.randomUUID()
        notice = null
        ask(id) {
            val market = tools.market() ?: return@ask AgentPrice.None("The chart shows no bars.") to null
            quote(s.taskRequests).let { p -> p to AgentTask(id, goal.trim(), s.model, market, AgentLimits(requests = s.taskRequests, toolCalls = 2 * s.taskRequests, usd = (p as? AgentPrice.Offer)?.atMostUsd?.toPlainString() ?: "0"), nowMs(), questionId = questionId) }
        }
    }

    private fun quote(requests: Int): AgentPrice = runCatching { chat.connection?.agent?.invoke(chat.settings.model, requests, chat.settings.limitUsd) }.getOrNull() ?: AgentPrice.None("The AI provider cannot be reached.")

    private fun ask(id: String, make: () -> Pair<AgentPrice, AgentTask?>) {
        working = id
        offer = null
        worker.execute {
            val made = runCatching(make).getOrElse { AgentPrice.None("The price could not be read.") to null }
            controller.publish {
                working = null
                val price = made.first
                val task = made.second
                if (price is AgentPrice.Offer && task != null) offer = Offer(task, price) else notice = (price as? AgentPrice.None)?.reason
            }
        }
    }

    fun dropOffer() { offer = null }

    /** The owner agreed to the price of [offer]. */
    fun start() {
        val o = offer ?: return
        if (working != null) return
        offer = null
        val model = runCatching(o.price.open).getOrElse { notice = "The AI provider cannot be reached."; return }
        agreed = o.task.id to model
        run(o.task, model)
    }

    /** Goes on with a paused task. After a restart of the app the rest of it gets a new price first. */
    fun goOn(task: AgentTask) {
        if (working != null || task.state.finished || task.state == AgentTaskState.ASKS) return
        notice = null
        val model = agreed?.takeIf { it.first == task.id }?.second
        if (model != null) return run(task, model)
        if (task.requestsLeft < 1) { notice = "No request of this task is left."; return }
        ask(task.id) { quote(task.requestsLeft) to task }
    }

    fun answer(task: AgentTask, text: String) {
        if (working != null || text.isBlank() || task.state != AgentTaskState.ASKS) return
        val next = AgentRunner.answered(task, text)
        put(next)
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

    private fun put(task: AgentTask) { tasks = listOf(task) + tasks.filter { it.id != task.id } }

    private fun run(task: AgentTask, model: AgentModel) {
        working = task.id
        put(task)
        val next = AgentRunner(model, tools, store::save, nowMs, show = { t -> controller.publish { put(t) } })
        runner = next
        worker.execute {
            val end = runCatching { next.run(task) }
            controller.publish {
                runner = null
                working = null
                end.onSuccess { t -> put(t); if (t.state == AgentTaskState.DONE) chat.taskDone(t) }
                    .onFailure { notice = "The task stopped: ${it.javaClass.simpleName}" }
            }
        }
    }

    companion object {
        /** What the owner sees of one call. */
        fun line(e: AgentEvidence): String = "${e.tool}${if (e.args.isEmpty()) "" else e.args.entries.joinToString(", ", " (", ")") { "${it.key}: ${it.value}" }}"
    }
}
