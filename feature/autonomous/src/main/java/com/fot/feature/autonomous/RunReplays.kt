package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.p23.omega.account.AccountAnswer
import com.fot.core.p23.omega.account.AccountQuestion
import com.fot.core.p23.omega.account.AccountResult
import com.fot.core.p23.quant.replay.QuoteFills
import com.fot.core.p23.qx.QxReplayResult
import com.fot.core.p23.qx.QxRunReplay
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** One question about the shown rule: its answer, or why there is none. */
class RunQuestion<T> internal constructor() {
    var answer: T? by mutableStateOf(null)
        internal set
    var problem: String? by mutableStateOf(null)
        internal set
    var working by mutableStateOf(false)
        internal set

    internal fun clear() { answer = null; problem = null; working = false }
}

/**
 * The trades of one tested rule. They are not stored: a frozen plan always gives the same ones, so they are
 * computed when the owner asks. One run is kept, because a year of bars needs much memory.
 */
class RunReplays internal constructor(private val controller: AutonomousController) {
    var shown: QxRunReplay? by mutableStateOf(null)
        private set
    /** The plan that is computed now. */
    var working: String? by mutableStateOf(null)
        private set
    /** The plan that could not be shown, and why. */
    var problem: Pair<String, String>? by mutableStateOf(null)
        private set
    /** The shown rule with an account of the owner, and at the bid and ask that are saved for its days. */
    val account = RunQuestion<AccountAnswer>()
    val quotes = RunQuestion<QuoteFills.Answer.Ready>()
    private val asked = AtomicReference<Any?>(null)

    fun open(planId: String) {
        if (working != null) return
        controller.researchRunning()?.let { problem = planId to "$it Open this when it is finished or paused."; return }
        val token = Any()
        asked.set(token)
        shown = null
        problem = null
        clearQuestions()
        working = planId
        thread(name = "fot-replay", isDaemon = true) {
            val got = runCatching { controller.replayQxPlan(planId) { asked.get() !== token } }
                .getOrElse { QxReplayResult.Unavailable(it.message ?: it.javaClass.simpleName) }
            controller.publish {
                if (asked.get() !== token) return@publish
                working = null
                when (got) {
                    is QxReplayResult.Ready -> shown = got.replay
                    is QxReplayResult.Unavailable -> problem = planId to got.reason
                }
            }
        }
    }

    /** Trades the shown rule with an account. [rateId] is the dataset with the exchange rate, or null. */
    fun askAccount(question: AccountQuestion, rateId: String?) = ask(account) { run, _ ->
        when (val got = controller.accountOf(run.planId, question, rateId)) {
            is AccountResult.Ready -> got.answer to null
            is AccountResult.Unavailable -> null to got.reason
        }
    }

    /** Fills the trades of the shown rule at the saved bid and ask. */
    fun askQuotes() = ask(quotes) { run, closed ->
        when (val got = controller.quotesOf(run.planId, closed)) {
            is QuoteFills.Answer.Ready -> got to null
            is QuoteFills.Answer.Unavailable -> null to got.reason
        }
    }

    /** One question at a time, because each one reads the bars of the plan again. */
    private fun <T> ask(question: RunQuestion<T>, compute: (QxRunReplay, closed: () -> Boolean) -> Pair<T?, String?>) {
        val run = shown ?: return
        if (account.working || quotes.working) return
        question.clear()
        controller.researchRunning()?.let { question.problem = "$it Ask this when it is finished or paused."; return }
        val token = asked.get()
        question.working = true
        thread(name = "fot-replay-question", isDaemon = true) {
            val (answer, problem) = runCatching { compute(run) { asked.get() !== token } }.getOrElse { null to (it.message ?: it.javaClass.simpleName) }
            controller.publish {
                // Another rule is on the page now.
                if (asked.get() !== token) return@publish
                question.working = false
                question.answer = answer
                question.problem = problem
            }
        }
    }

    private fun clearQuestions() { account.clear(); quotes.clear() }

    /** Stops the work or closes what is shown. The chart keeps a window that is open there. */
    fun close() {
        asked.set(null)
        clearQuestions()
        working = null
        shown = null
        problem = null
    }
}
