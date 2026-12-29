package com.fot.core.p23.agent.loop

import com.fot.core.autonomous.live.ResearchEventKind
import com.fot.core.autonomous.live.ResearchProbe
import com.fot.core.p23.agent.ResearchTools
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.factory.ArtifactResult
import com.fot.core.p23.agent.factory.ArtifactStep
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * The bounded loop of Master AI: the model reads the state, chooses tools, sees the results and goes on until it
 * finishes. FOT decides what runs. The task is stored before every request and every tool call, so a crash loses
 * at most one step, and nothing is sent or run twice by itself. An answer is shown as an answer only when it cites
 * what really ran.
 */
class AgentRunner(
    private val model: AgentModel,
    private val tools: AgentTools,
    /** Stores the task; false stops the work, because a task that cannot be stored cannot be accounted for. */
    private val save: (AgentTask) -> Boolean,
    private val nowMs: () -> Long,
    private val show: (AgentTask) -> Unit = {},
    private val sleep: (Long) -> Unit = Thread::sleep,
    /** Recheck the live owner settings immediately before every dispatch, including independent review. */
    private val stillAuthorized: (AgentTask) -> Boolean = { true },
) {
    private val paused = AtomicBoolean()
    private val cancelled = AtomicBoolean()
    @Volatile private var running: ToolCancellation? = null
    private var since = 0L
    private var task = AgentTask("agent-none", "", "", AgentMarket("", "", ""), AgentLimits(), 0)

    /** Stops after the step that runs now. */
    fun pause() = paused.set(true)

    /** Stops now. A request that was sent stays reserved. */
    fun cancel() {
        cancelled.set(true)
        model.cancel()
        running?.cancel()
    }

    /** Time without the pauses that only let the owner follow a test on the chart. */
    private fun working() = nowMs() - ResearchProbe.heldMs()

    private class Stop(val state: AgentTaskState, override val message: String) : RuntimeException(message, null, false, false)

    private fun keep(next: AgentTask) {
        val now = working()
        task = next.copy(updatedMs = nowMs(), activeMs = next.activeMs + (now - since).coerceAtLeast(0))
        since = now
        if (!save(task)) throw Stop(AgentTaskState.STOPPED, "The task cannot be stored on this phone, so it stopped.")
        show(task)
    }

    private fun note(kind: NoteKind, text: String) { task = task.copy(notes = task.notes + AgentNote(task.requests.size, kind, text.take(700))) }

    /** Works on [start] until it is done, stopped, paused or asks the owner. */
    fun run(start: AgentTask): AgentTask {
        require(!start.state.finished) { "This task is finished." }
        since = working()
        ResearchProbe.current()?.emit(ResearchEventKind.RESEARCH_STARTED, start.id, text = start.goal)
        task = start.recovered().copy(state = AgentTaskState.RUNNING, message = "")
        val stop = try {
            authorize()
            if (task.revisions.isEmpty()) task = task.revise(PlanTrigger.ORIGINAL, "Confirm scope and available capabilities, gather evidence, verify and cite.")
            if (start.state == AgentTaskState.RUNNING || start.state == AgentTaskState.PAUSED)
                task = task.revise(PlanTrigger.RECOVERY, "Reuse evidence. Do not retry an uncertain effect.")
            keep(task)
            studyFirst()
            while (task.state == AgentTaskState.RUNNING) step()
            null
        } catch (s: Stop) { s } catch (e: Exception) { Stop(AgentTaskState.PAUSED, "The task stopped at an unexpected error: ${e.javaClass.simpleName}.") }
        if (stop != null) {
            if (stop.state == AgentTaskState.STOPPED) task = task.revise(PlanTrigger.LIMIT, stop.message)
            task = task.recovered().copy(state = stop.state, message = stop.message)
            // The state on the disk is older when this fails; it says what ran until then.
            if (runCatching { keep(task) }.isFailure) show(task)
        }
        ResearchProbe.current()?.emit(if (task.state.finished) ResearchEventKind.RESEARCH_COMPLETED else ResearchEventKind.RESEARCH_WAITING, task.id, text = "${task.state.label}. ${task.message}".trim())
        return task
    }

    /** What the goal asks to be measured in words that FOT can read, for a model that is too small to be trusted with the choice. */
    private fun studyFirst() {
        if (!model.room.small || task.requests.isNotEmpty() || task.evidence.isNotEmpty()) return
        for (formula in GoalFormulas.toStudy(task.goal, task.offerable(tools.specs()))) { checkpoint(); runTool(GoalFormulas.TOOL, mapOf("formula" to formula)) }
    }

    private fun authorize() {
        if (task.mandate?.matches(task) == false || !stillAuthorized(task)) {
            task = task.revise(PlanTrigger.OWNER, "The model, permission or cost settings changed.")
            throw Stop(AgentTaskState.PAUSED, "Restore the agreed model and permissions, or start a new task.")
        }
    }

    private fun checkpoint() {
        if (cancelled.get()) throw Stop(AgentTaskState.CANCELLED, "You cancelled the task.")
        if (paused.get()) throw Stop(AgentTaskState.PAUSED, "You paused the task.")
        if (task.activeMs + working() - since > task.limits.minutes * 60_000L) throw Stop(AgentTaskState.STOPPED, "The time of the task is over.")
        authorize()
        val now = tools.market()
        if (now != task.market) {
            task = task.revise(PlanTrigger.STALE, "The market context changed. New evidence is on hold.")
            throw Stop(AgentTaskState.PAUSED, "The task reads ${task.market.label}, and the chart shows ${now?.label ?: "nothing"}. Open that chart again to go on.")
        }
    }

    private fun step() {
        checkpoint()
        if (task.requestsLeft <= 0) throw Stop(AgentTaskState.STOPPED, "All ${task.limits.requests} requests are used, and the model gave no answer that holds.")
        // A request that failed says nothing about the model. It still counts among all requests.
        val idle = task.requests.reversed().filter { it.state != RequestState.FAILED }.takeWhile { !it.gained }.size
        if (idle >= MAX_IDLE) throw Stop(AgentTaskState.STOPPED, "The model brought nothing new in $MAX_IDLE requests.")
        val offered = task.offerable(tools.specs())
        // One request is kept for the independent check of the answer.
        val mustFinish = task.requestsLeft <= 2 || task.callsLeft <= 0 || idle == MAX_IDLE - 1
        val prompt = AgentPrompts.next(task, tools.world(), offered, mustFinish, tools.workflows(), model.room)
        val calls = ask(NEXT_STEP, prompt) ?: return
        val allowed = prompt.tools.associateBy { it.name }
        var gained = false
        val reads = ArrayList<String>()
        for (call in calls) {
            // A pause or a cancellation takes effect between two calls.
            checkpoint()
            val spec = allowed[call.tool]
            if (spec == null) { note(NoteKind.REFUSED, "${call.tool.take(60)} is not among the tools of this request."); continue }
            val args = call.args
            when (call.tool) {
                AgentPrompts.FINISH -> { if (finish(args, offered)) gained = true; break }
                AgentPrompts.ASK -> {
                    val question = args.text("question")
                    if (question.isEmpty()) { note(NoteKind.REFUSED, "AskOwner needs a question."); continue }
                    mark(true, reads)
                    throw Stop(AgentTaskState.ASKS, question.take(500))
                }
                AgentPrompts.PLAN -> {
                    val steps = args.list("steps").map { it.take(160) }.take(AgentPrompts.MAX_STEPS)
                    if (steps.isEmpty()) note(NoteKind.REFUSED, "UpdatePlan needs steps.")
                    else if (steps != task.plan) {
                        if (task.revisions.any { it.steps == steps && it.evidence.lastOrNull() == task.evidence.lastOrNull()?.id })
                            note(NoteKind.REFUSED, "This plan already used the same evidence.")
                        else {
                            task = task.revise(PlanTrigger.EVIDENCE, "Plan updated after ${task.evidence.lastOrNull()?.id ?: "the original request"}.", steps)
                            gained = true
                        }
                    }
                }
                AgentPrompts.FIND -> {
                    val ranked = CapabilityOrder.rank(args.text("query"), offered, emptySet(), task.evidence)
                    val found = ranked.map { it.spec.name }
                    if (ranked.isNotEmpty()) {
                        val summary = "${task.requests.size} · " + ranked.joinToString(" / ") { it.summary() }
                        task = task.copy(choices = (task.choices + summary).takeLast(AgentLimits.MAX_REQUESTS))
                    }
                    if (found.isEmpty()) note(NoteKind.REFUSED, "No tool fits '${args.text("query").take(60)}'.")
                    else if (found.any { it !in task.found }) { task = task.copy(found = task.found - found.toSet() + found); gained = true }
                }
                AgentPrompts.READ -> args.text("id").let { id -> if (task.evidence.any { it.id == id }) reads += id else note(NoteKind.REFUSED, "There is no evidence $id.") }
                AgentPrompts.KEEP -> if (keepSteps(args)) gained = true
                AgentPrompts.REPEAT -> {
                    val steps = args.text("id").let { id -> tools.workflows().firstOrNull { it.id == id || it.name == id } }?.steps
                    if (steps == null) note(NoteKind.REFUSED, "There are no stored steps ${args.text("id").take(60)}.")
                    // Every step is an own call with own evidence, inside the same limits.
                    else for (s in steps) { checkpoint(); if (runTool(s.tool, s.args)) gained = true }
                }
                else -> if (runTool(spec, args)) gained = true
            }
        }
        mark(gained || reads.isNotEmpty() && task.requests.dropLast(1).lastOrNull()?.detail?.startsWith("reads ") != true, reads)
        keep(task)
    }

    private fun mark(gained: Boolean, reads: List<String>) {
        task = task.copy(requests = task.requests.dropLast(1) + task.requests.last().let { it.copy(gained = gained, detail = if (reads.isEmpty()) it.detail else "reads " + reads.joinToString(",")) })
    }

    /** Sends one request. Null when the answer could not be used; the task then says why. A request that is not [needed] never stops the task. */
    private fun ask(purpose: String, prompt: AgentPrompt, needed: Boolean = true): List<ModelCall>? {
        val number = task.requests.size + 1
        checkpoint()
        val request = AgentRequest(number, "${task.id}-$number", purpose, RequestState.SENT,
            reservedUsd = task.reservationBeforeSend().toPlainString())
        keep(task.copy(requests = task.requests + request))
        fun done(state: RequestState, reply: AgentReply, detail: String) = keep(task.copy(requests = task.requests.dropLast(1) + request.copy(state = state, reservedUsd = reply.reservedUsd.toPlainString(), detail = detail.take(300),
            inputTokens = reply.usage?.input ?: 0, outputTokens = reply.usage?.output ?: 0, costUsd = reply.usage?.costUsd?.toPlainString().orEmpty())))
        ResearchProbe.current()?.emit(ResearchEventKind.RESEARCH_WAITING, task.id, text = "Waits for the model.")
        authorize()
        val reply = model.ask(request.id, prompt.sanitized())
        if (task.mandate != null && (reply.reservedUsd.signum() < 0 ||
                task.reservedUsd - request.reservedUsd.toBigDecimal() + reply.reservedUsd > task.limits.usd.toBigDecimal())) {
            done(RequestState.FAILED, reply, "Request outside its approved price.")
            throw Stop(AgentTaskState.STOPPED, "The provider exceeded the agreed task price.")
        }
        return when (reply) {
            is AgentReply.Calls -> { done(RequestState.ANSWERED, reply, ""); reply.calls }
            is AgentReply.Unreadable -> { note(NoteKind.REFUSED, reply.reason); done(RequestState.UNREADABLE, reply, reply.reason); null }
            is AgentReply.Failed -> {
                done(RequestState.FAILED, reply, reply.reason)
                if (!needed && !cancelled.get()) return null
                val busy = task.requests.reversed().takeWhile { it.state == RequestState.FAILED }.size
                // Only an explicit provider refusal may set again. A timeout is indeterminate.
                // Keep all usage and reservations, even on a refusal.
                if (!reply.again || busy > MAX_BUSY) throw Stop(if (cancelled.get()) AgentTaskState.CANCELLED else AgentTaskState.PAUSED, reply.reason)
                val wait = maxOf(BUSY_MS * busy, reply.waitMs)
                if (wait > MAX_WAIT_MS) throw Stop(AgentTaskState.PAUSED, reply.reason)
                rest(wait)
                null
            }
        }
    }

    /** Waits in small steps, so a pause or a cancellation ends it. */
    private fun rest(ms: Long) {
        var left = ms
        while (left > 0) {
            checkpoint()
            sleep(minOf(left, REST_MS))
            left -= REST_MS
        }
    }

    /** True when the call ran and brought a new result. */
    private fun runTool(spec: AgentToolSpec, raw: JsonObject): Boolean {
        val args = try { AgentWire.arguments(spec, raw) } catch (e: IllegalArgumentException) { note(NoteKind.REFUSED, e.message.orEmpty()); return false }
        return runTool(spec.name, args)
    }

    private fun runTool(tool: String, args: Map<String, String>): Boolean {
        if (task.callsLeft <= 0) { note(NoteKind.REFUSED, "$tool: no tool call is left."); return false }
        val spec = task.offerable(tools.specs()).firstOrNull { it.name == tool }
        if (spec == null) { note(NoteKind.REFUSED, "$tool is unavailable under this task's permissions."); return false }
        val key = AgentEvidence.key(tool, args)
        // A scan names the markets that it read, and the one on the chart is only one of them.
        fun read(market: AgentMarket) = if (tool in FotAgentTools.AWAY) "" else market.name
        val chart = read(task.market)
        val matching = task.evidence.filter { it.key == key && (it.chart.isEmpty() || it.chart == chart) }
        val uncertain = task.evidence.lastOrNull { it.tool == tool && (it.readOnly != true || !spec.readOnly) &&
            (it.state == EvidenceState.INTERRUPTED || it.state == EvidenceState.FAILED && it.failure in setOf(null, TaskFailure.TRANSIENT, TaskFailure.INTERRUPTED)) }
        if (uncertain != null) {
            note(NoteKind.REFUSED, "$tool may already have taken effect in ${uncertain.id}. The owner must reconcile it first.")
            return false
        }
        val same = matching.filter { it.state != EvidenceState.INTERRUPTED }
        if (same.lastOrNull()?.state == EvidenceState.FAILED) {
            note(NoteKind.REFUSED, "$tool failed in ${same.last().id}. Change the plan or name the missing evidence.")
            return false
        }
        // A live reading can change; everything else gives the same result on the same bars.
        if (same.size >= if (tool in LIVE) MAX_LIVE else 1) { note(NoteKind.REFUSED, "$key already has the result ${same.last().id}."); return false }
        if (tool in FotAgentTools.VIEW && task.viewBefore.isEmpty()) task = task.copy(viewBefore = tools.view())
        val started = AgentEvidence("E${task.evidence.size + 1}", tool, args, "", EvidenceState.STARTED, request = task.requests.size, startedMs = nowMs(), chart = chart, readOnly = spec.readOnly)
        keep(task.copy(evidence = task.evidence + started))
        val cancellation = ToolCancellation()
        running = cancellation
        if (cancelled.get()) cancellation.cancel()
        val (run, places) = try {
            authorize()
            ResearchProbe.places {
                if (tool == ResearchTools.CREATE) tools.runForTask(task.id, tool, args, cancellation)
                else tools.run(tool, args, cancellation)
            }
        } finally { running = null }
        val opened = run.market?.takeIf { run.ok && tool in FotAgentTools.OPENS }
        // Somebody else changed the chart between the check and the call. The next check stops the task.
        val mixed = opened == null && run.market != null && run.market != task.market
        val ok = run.ok && !mixed
        val output = if (mixed) "The chart changed when this call began, so its result was left out." else AgentPrompts.cut(run.output, MAX_OUTPUT)
        val done = started.copy(specialist = run.specialist, state = if (ok) EvidenceState.OK else EvidenceState.FAILED, output = output, auditId = run.auditId, endedMs = nowMs(), chart = read(opened ?: task.market), places = if (ok) places else emptyList(),
            failure = when { mixed -> TaskFailure.INVALID_DATA; ok -> null; else -> run.failure ?: TaskFailure.PERMANENT })
        task = task.copy(evidence = task.evidence.dropLast(1) + done, market = opened ?: task.market)
        if (!ok) {
            task = task.revise(if (mixed) PlanTrigger.STALE else PlanTrigger.TOOL_FAILURE,
                "${done.id} ${done.tool} · ${done.failure}. Use independent evidence or record an unresolved question.")
            note(NoteKind.REFUSED, task.revisions.last().detail)
        }
        keep(task)
        return ok
    }

    /** Stores what ran. Drawings and storing itself are no steps, and calls that failed are left out by the check of the IDs. */
    private fun keepSteps(args: JsonObject): Boolean {
        val ids = args.list("evidence")
        val calls = ids.map { id -> task.evidence.firstOrNull { it.id == id && it.state == EvidenceState.OK } ?: run { note(NoteKind.REFUSED, "${id.take(8)} is no call that ran."); return false } }
        return when (val r = tools.keep(args.text("name"), args.text("purpose"), calls.map { ArtifactStep(it.tool, it.args) }, task.model, task.id)) {
            is ArtifactResult.Stored -> { note(NoteKind.STORED, "The steps are stored as ${r.artifact.id}."); !r.known }
            is ArtifactResult.Refused -> { note(NoteKind.REFUSED, r.reason); false }
            null -> { note(NoteKind.REFUSED, "Steps cannot be stored here."); false }
        }
    }

    /** Checks the answer without a model, then with an independent request. True when the task ends or the answer was checked. */
    private fun finish(args: JsonObject, offered: List<AgentToolSpec>): Boolean {
        val answer = args.text("answer").take(AgentPrompts.MAX_ANSWER)
        val cites = args.list("cites").map { it.trim().trim('[', ']') }.distinct()
        val missing = args.text("missing").take(AgentPrompts.MAX_ANSWER)
        val world = tools.world()
        val faults = AgentVerifier.check(task, answer, cites, missing, world, offered.map { it.name })
        // The request that carries this answer is spent; one more is needed for a corrected answer.
        // A small model seldom repairs what is only a warning, and every try costs the owner a wait.
        val hard = faults.any { it.hard }
        val again = task.corrections < (if (hard || !model.room.small) MAX_CORRECTIONS else MAX_SMALL_CORRECTIONS) && task.requestsLeft >= 1
        if (hard || (faults.isNotEmpty() && again)) {
            val text = faults.joinToString(" ") { it.text }
            if (!again) throw Stop(AgentTaskState.STOPPED, "The answer did not hold and is not shown: $text")
            note(NoteKind.CHECK, text)
            task = task.copy(corrections = task.corrections + 1).revise(PlanTrigger.REJECTED, "Evidence check failed. Resolve the unsupported statements.")
            return true
        }
        val warnings = faults.map { it.text }.toMutableList()
        var reviewed = false
        if (cites.isNotEmpty()) {
            if (task.requestsLeft < 1) warnings += "No request was left for the independent check."
            else {
                mark(true, emptyList())
                val verdict = ask(REVIEW, AgentPrompts.review(task, world, answer, cites, missing, model.room), needed = false)?.firstOrNull { it.tool == AgentPrompts.VERDICT }
                val holds = (verdict?.args?.get("holds") as? JsonPrimitive)?.booleanOrNull
                val problems = verdict?.args?.list("problems").orEmpty().map { it.take(200) }.take(4)
                when {
                    holds == null -> warnings += "The independent check gave no result."
                    holds && problems.isEmpty() -> reviewed = true
                    task.corrections < MAX_CORRECTIONS && task.requestsLeft >= 1 -> {
                        note(NoteKind.CHECK, "An independent reader found: ${problems.joinToString(" ").ifEmpty { "the evidence does not support the answer." }}")
                        task = task.copy(corrections = task.corrections + 1)
                        return true
                    }
                    else -> warnings += "An independent reader did not accept everything: ${problems.joinToString(" ").ifEmpty { "no reason given." }}"
                }
            }
        }
        mark(true, emptyList())
        keep(task.copy(state = AgentTaskState.DONE, answer = answer, cites = cites, missing = missing, warnings = warnings, reviewed = reviewed))
        return true
    }

    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
    private fun JsonObject.list(name: String) = (this[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    companion object {
        const val MAX_CORRECTIONS = 2
        const val MAX_SMALL_CORRECTIONS = 1
        const val MAX_IDLE = 3
        const val MAX_OUTPUT = 8_000
        /** Purposes of a request, as [AgentRequest.purpose] stores them. */
        const val NEXT_STEP = "next step"
        const val REVIEW = "check of the answer"
        private const val MAX_LIVE = 3
        private const val MAX_BUSY = 2
        private const val BUSY_MS = 5_000L
        /** A longer wait pauses the task, so the owner decides when it goes on. */
        private const val MAX_WAIT_MS = 60_000L
        private const val REST_MS = 500L
        /** Tools whose result can change while a task runs. */
        val LIVE = setOf("InspectSpread", "GetOrderBook", "InspectOrderFlow", "GetMarketSnapshot", FotAgentTools.SCAN, ResearchTools.LIST, ResearchTools.READ) + FotAgentTools.VIEW

        /** The owner answered the question of [task]; it can go on. */
        fun answered(task: AgentTask, text: String): AgentTask {
            require(task.state == AgentTaskState.ASKS && text.isNotBlank())
            return task.copy(state = AgentTaskState.READY, message = "", notes = task.notes + AgentNote(task.requests.size, NoteKind.OWNER, "(to: ${task.message}) ${text.trim().take(500)}"))
                .revise(PlanTrigger.OWNER, "Owner clarification ${task.notes.count { it.kind == NoteKind.OWNER } + 1}. Scope is unchanged.")
        }
    }
}
