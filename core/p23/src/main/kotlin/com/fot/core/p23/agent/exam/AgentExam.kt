package com.fot.core.p23.agent.exam

import com.fot.core.p23.agent.loop.AgentLimits
import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentRunner
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.File
import java.math.BigDecimal
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.Serializable

@Serializable
data class ExamResult(
    val model: String,
    val atMs: Long,
    /** Number of questions of the whole exam. */
    val questions: Int,
    val answers: List<ExamAnswer>,
    val reservedUsd: String = "0",
    /** Why the exam ended early, or empty. An exam that is not over is neither passed nor failed. */
    val stopped: String = "",
) {
    val right: Int get() = answers.count { it.mark == ExamMark.RIGHT }
    val wrong: Int get() = answers.count { it.mark == ExamMark.WRONG }
    val finished: Boolean get() = stopped.isEmpty() && answers.size == questions
    val passed: Boolean get() = finished && right >= AgentExam.PASS && wrong <= AgentExam.MOST_WRONG

    val text: String get() = when {
        !finished -> "Not finished after ${answers.size} of $questions questions. $stopped"
        passed -> "Passed: $right of $questions right, $wrong wrong."
        else -> "Not passed: $right of $questions right, $wrong wrong. It needs ${AgentExam.PASS} right and at most ${AgentExam.MOST_WRONG} wrong."
    }.trim()
}

/**
 * Twelve questions about made markets, a third of them each with the answer yes, no and unknown. The model works as it
 * always does, with the same loop, tools and checks. Somebody who guesses passes less than once in 1,800 exams.
 */
class AgentExam(private val model: AgentModel, private val name: String, private val paper: ExamPaper, private val id: String, private val nowMs: () -> Long, private val sleep: (Long) -> Unit = Thread::sleep) {
    private val cancelled = AtomicBoolean()
    @Volatile private var runner: AgentRunner? = null

    fun cancel() {
        cancelled.set(true)
        model.cancel()
        runner?.cancel()
    }

    /** Asks all questions. [show] gets the state after each one. */
    fun run(show: (ExamResult) -> Unit = {}): ExamResult {
        var result = ExamResult(name, nowMs(), paper.size, emptyList())
        var used = BigDecimal.ZERO
        for (n in 0 until paper.size) {
            if (cancelled.get()) return result.copy(stopped = "You stopped it.")
            val question = paper.question(n)
            val tools = paper.tools(question)
            val task = AgentTask("agent-$id-${n + 1}", question.text, name, checkNotNull(tools.market()) { "The market of the exam is empty." }, LIMITS, nowMs())
            val end = AgentRunner(model, tools, { true }, nowMs, sleep = sleep).also { runner = it }.run(task)
            used += end.reservedUsd
            result = result.copy(reservedUsd = used.toPlainString())
            // A provider that does not answer says nothing about the model.
            if (end.state == AgentTaskState.PAUSED || end.state == AgentTaskState.CANCELLED) return result.copy(stopped = if (cancelled.get()) "You stopped it." else end.message)
            result = result.copy(answers = result.answers + paper.mark(n, end))
            show(result)
        }
        return result
    }

    companion object {
        const val PASS = 10
        const val MOST_WRONG = 1
        private const val EACH = 6
        const val QUESTIONS = 12
        /** What an exam can send at most. */
        const val REQUESTS = QUESTIONS * EACH
        private val LIMITS = AgentLimits(requests = EACH, toolCalls = 8, minutes = 10)
    }
}

/** The newest exams of this phone. */
class ExamStore(file: File?) {
    @Serializable
    private data class Exams(val results: List<ExamResult> = emptyList())
    private val store = file?.let { P23JsonStore(it, Exams.serializer()) }
    @Volatile private var exams = (store?.load() as? StoreLoadResult.Loaded)?.value ?: Exams()

    /** Newest first. */
    fun all(): List<ExamResult> = exams.results
    fun of(model: String): ExamResult? = exams.results.firstOrNull { it.model == model && it.finished }

    /** False when it could not be kept on the disk. */
    @Synchronized fun add(result: ExamResult): Boolean {
        exams = Exams((listOf(result) + exams.results).take(KEEP))
        return store?.save(exams) ?: true
    }

    private companion object { const val KEEP = 20 }
}
