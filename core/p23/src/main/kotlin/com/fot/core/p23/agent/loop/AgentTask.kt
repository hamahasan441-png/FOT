package com.fot.core.p23.agent.loop

import com.fot.core.autonomous.live.FoundPlace
import com.fot.core.p23.agent.AgentChart
import com.fot.core.p23.agent.ToolInputField
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.File
import kotlinx.serialization.Serializable

/** What an agent task may use at most. The owner agrees to these numbers and to [usd] before the first request. */
@Serializable
data class AgentLimits(val requests: Int = 10, val toolCalls: Int = 20, val minutes: Int = 15, val usd: String = "0") {
    init {
        require(requests in 2..MAX_REQUESTS && toolCalls in 1..MAX_CALLS && minutes in 1..120) { "The limits of the task are not allowed." }
    }

    companion object {
        const val MAX_REQUESTS = 24
        const val MAX_CALLS = 48
    }
}

@Serializable
enum class AgentTaskState(val label: String, val finished: Boolean = false) {
    READY("Ready"),
    RUNNING("Works"),
    PAUSED("Paused"),
    ASKS("Asks you"),
    DONE("Done", true),
    /** A limit was reached or the model could not go on. What was found stays readable. */
    STOPPED("Stopped", true),
    CANCELLED("Cancelled", true),
}

@Serializable
enum class EvidenceState { STARTED, OK, FAILED, INTERRUPTED }

/** One tool call that FOT ran. Only such calls count as done; what a model says about a call does not. */
@Serializable
data class AgentEvidence(
    val id: String,
    val tool: String,
    val args: Map<String, String>,
    /** The specialist whose permissions the call had. */
    val specialist: String,
    val state: EvidenceState,
    /** The result as text, or why there is none. Times are written as dates and long decimals are rounded. */
    val output: String = "",
    val auditId: String = "",
    /** Number of the request that asked for the call. */
    val request: Int = 0,
    val startedMs: Long = 0,
    val endedMs: Long = 0,
    /** The chart that the call read, or the one that it opened. Empty in tasks of earlier versions, which knew only one. */
    val chart: String = "",
    /** Where on the chart the call found something. It stays on this phone. */
    val places: List<FoundPlace> = emptyList(),
    val failure: TaskFailure? = null,
    /** Host classified the call before dispatch so a process death cannot turn an effect into a read. */
    val readOnly: Boolean? = null,
) {
    /** Equal for calls that ask for the same thing. */
    val key: String get() = key(tool, args)

    companion object {
        private fun escaped(s: String) = s.replace("\\", "\\\\").replace(",", "\\,").replace("=", "\\=")
        fun key(tool: String, args: Map<String, String>): String =
            tool + args.toSortedMap().entries.joinToString(",", "(", ")") { "${escaped(it.key)}=${escaped(it.value)}" }
    }
}

@Serializable
enum class RequestState { SENT, ANSWERED, UNREADABLE, FAILED, LOST }

/** One request to the AI model. It is stored before it is sent, so a request that the app lost still counts. */
@Serializable
data class AgentRequest(
    val number: Int,
    val id: String,
    val purpose: String,
    val state: RequestState,
    val reservedUsd: String = "0",
    val detail: String = "",
    /** The request brought a result, a plan or an answer. */
    val gained: Boolean = false,
    /** What the provider counted. 0 when it said nothing, and in tasks of earlier versions. */
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    /** What the request cost by that count, or empty. */
    val costUsd: String = "",
)

@Serializable
enum class NoteKind { OWNER, CHECK, REFUSED, STORED }

/** Something that the next request must know: a word of the owner, a failed check, or a call that was not run. */
@Serializable
data class AgentNote(val request: Int, val kind: NoteKind, val text: String)

/** The chart that the calls of a task read. Only the model changes it, with OpenChart; when somebody else does, the task waits. */
@Serializable
data class AgentMarket(val symbol: String, val timeframe: String, val feedId: String, val datasetId: String = "", val synthetic: Boolean = false, /** The time of a replay, or 0. */ val asOfMs: Long = 0) {
    val label: String get() = "$symbol $timeframe" + if (asOfMs == 0L) "" else " at ${FotAgentTools.date(asOfMs)}"
    /** Tells the chart from every other one. */
    val name: String get() = "$label, " + if (datasetId.isNotEmpty()) "dataset $datasetId" else if (synthetic) "demo prices" else feedId

    companion object {
        fun of(chart: AgentChart) = chart.series.let { AgentMarket(it.symbol, it.timeframe.label, it.feedId, it.datasetId.orEmpty(), it.isSynthetic, chart.asOfMs) }
    }
}

/** Everything a task needs to go on after the app was closed. */
@Serializable
data class AgentTask(
    val id: String,
    val goal: String,
    val model: String,
    val market: AgentMarket,
    val limits: AgentLimits,
    val createdMs: Long,
    val updatedMs: Long = createdMs,
    val state: AgentTaskState = AgentTaskState.READY,
    /** Why the task waits or stopped. */
    val message: String = "",
    val plan: List<String> = emptyList(),
    /** Tools that the model found with a search, oldest first. */
    val found: List<String> = emptyList(),
    val requests: List<AgentRequest> = emptyList(),
    val evidence: List<AgentEvidence> = emptyList(),
    val notes: List<AgentNote> = emptyList(),
    val corrections: Int = 0,
    val answer: String = "",
    val cites: List<String> = emptyList(),
    val missing: String = "",
    val warnings: List<String> = emptyList(),
    /** An independent request without the plan and the history accepted the answer. */
    val reviewed: Boolean = false,
    /** Time that the task worked, over all sessions. */
    val activeMs: Long = 0,
    /** The question of the conversation that started the task, or 0. */
    val questionId: Long = 0,
    /** What the owner saw before the task changed the chart for the first time, or empty. */
    val viewBefore: String = "",
    val mandate: TaskMandate? = null,
    val revisions: List<TaskRevision> = emptyList(),
    /** Public capability choices only. Never include a prompt, an argument value or a model trace. */
    val choices: List<String> = emptyList(),
) {
    val requestsLeft: Int get() = limits.requests - requests.size
    val callsLeft: Int get() = limits.toolCalls - evidence.size
    val reservedUsd: java.math.BigDecimal get() = requests.fold(java.math.BigDecimal.ZERO) { a, r -> a + r.reservedUsd.toBigDecimal() }

    /** A task that was at work when the app closed. The lost request is not sent again by itself. */
    fun recovered(): AgentTask = if (state != AgentTaskState.RUNNING) this else copy(
        state = AgentTaskState.PAUSED, message = "FOT was closed while this task worked. Everything that was finished is kept.",
        requests = requests.map { if (it.state == RequestState.SENT) it.copy(state = RequestState.LOST, detail = "FOT was closed before the answer came.") else it },
        evidence = evidence.map { if (it.state == EvidenceState.STARTED) it.copy(state = EvidenceState.INTERRUPTED, failure = TaskFailure.INTERRUPTED, output = "FOT was closed before the result came.") else it },
    )
}

/** A tool as the model sees it. */
class AgentToolSpec(
    val name: String, val description: String, val fields: List<ToolInputField> = emptyList(),
    val state: com.fot.core.p23.agent.ToolCapabilityState = com.fot.core.p23.agent.ToolCapabilityState.AVAILABLE,
    val quality: Int = 0, val cost: Int = 0, val readOnly: Boolean = false,
)

/** One file for every task. The newest [KEEP] tasks stay. */
class AgentTaskStore(private val directory: File?, private val nowMs: () -> Long) {
    private fun store(id: String) = directory?.let { P23JsonStore(File(it, "$id.json"), AgentTask.serializer(), maxSupportedSchemaVersion = 2, nowMs = nowMs) }

    /** True when the task is on the disk, or when nothing is kept in this session. */
    @Synchronized fun save(task: AgentTask): Boolean {
        require(ID.matches(task.id))
        if (task.mandate?.matches(task) == false) return false
        return store(task.id)?.saveAs(task, if (task.mandate == null) 1 else 2) ?: true
    }

    /** All stored tasks, newest first. A task that cannot be read is left out and stays on the disk. */
    @Synchronized fun load(): List<AgentTask> {
        val ids = directory?.listFiles().orEmpty().map { it.name.removeSuffix(".bak1").removeSuffix(".bak2") }
            .filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.filter(ID::matches).distinct()
        val tasks = ids.mapNotNull { id ->
            val loaded = store(id)?.load() as? StoreLoadResult.Loaded ?: return@mapNotNull null
            val task = loaded.value.takeIf { it.id == id }?.recovered() ?: return@mapNotNull null
            // A backup may predate a paid request or a mutation. Keep the evidence readable, never
            // replay from that point automatically, even if the primary disappeared during a restore.
            if (loaded.recoveredFromBackup || task.mandate?.matches(task) == false)
                task.copy(state = AgentTaskState.STOPPED, message = "Recovered record. Check costs and any effects before starting a new task.")
            else task
        }.sortedByDescending { it.createdMs }
        tasks.drop(KEEP).filter { it.state.finished }.forEach { old -> listOf("", ".bak1", ".bak2").forEach { File(directory, "${old.id}.json$it").delete() } }
        return tasks.filterIndexed { i, t -> i < KEEP || !t.state.finished }
    }

    companion object {
        const val KEEP = 20
        val ID = Regex("agent-[a-z0-9-]{4,60}")
    }
}
