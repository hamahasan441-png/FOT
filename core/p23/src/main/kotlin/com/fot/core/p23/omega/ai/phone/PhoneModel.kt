package com.fot.core.p23.omega.ai.phone

import com.fot.core.p23.agent.loop.AgentModel
import com.fot.core.p23.agent.loop.AgentPrompt
import com.fot.core.p23.agent.loop.AgentReply
import com.fot.core.p23.agent.loop.PromptRoom
import com.fot.core.p23.omega.ai.AiProgress
import com.fot.core.p23.omega.ai.AiWire
import com.fot.core.p23.qx.chat.ChatPrompt
import java.math.BigDecimal

/** One question to the model on the phone. Every request stands alone: the model remembers nothing of an earlier one. */
class PhoneRequest(val system: String, val user: String, /** The tools as JSON, or empty. */ val tools: String = "", val output: Int = PhonePrompt.OUTPUT, /** Another request follows soon. */ val more: Boolean = false,
    /** Earlier calls and their results as JSON, or empty. */ val turns: String = "", /** What the model reads after them. */ val then: String = "")

sealed interface PhoneReply {
    /** [tokens] counts the question and the answer together. */
    class Text(val text: String, val tokens: Int = 0) : PhoneReply
    /** [tooLong]: the question did not fit, and a shorter one can. */
    class Failed(val reason: String, val tooLong: Boolean = false) : PhoneReply
}

/** The program that runs the model file. It blocks until the answer is finished. */
interface PhoneEngine {
    /** Tokens that the model file reads and writes together. */
    val context: Int
    fun run(request: PhoneRequest, characters: (Int) -> Unit = {}): PhoneReply
    fun cancel()
}

/** The model on the phone behind the loop of Master AI. No request costs money, so nothing is reserved. */
class PhoneAgentModel(private val engine: PhoneEngine, private val progress: (AiProgress) -> Unit = {}) : AgentModel {
    @Volatile private var scale = 1.0
    override val room: PromptRoom get() = PhonePrompt.room(engine.context, scale)
    override fun cancel() = engine.cancel()

    override fun ask(requestId: String, prompt: AgentPrompt): AgentReply {
        progress(AiProgress("", 0))
        return when (val r = engine.run(PhoneRequest(prompt.system, prompt.user, PhonePrompt.tools(prompt.tools), PhonePrompt.output(prompt), more = true, turns = PhonePrompt.turns(prompt.turns), then = prompt.then)) { progress(AiProgress("", it)) }) {
            is PhoneReply.Failed -> if (r.tooLong && scale > LEAST) { scale *= SHRINK; AgentReply.Failed("The question was too long for the model. FOT makes it shorter.", BigDecimal.ZERO, again = true) } else AgentReply.Failed(r.reason, BigDecimal.ZERO)
            is PhoneReply.Text -> try { AgentReply.Calls(PhonePrompt.calls(r.text, prompt), BigDecimal.ZERO) } catch (e: IllegalArgumentException) { AgentReply.Unreadable(e.message.orEmpty(), BigDecimal.ZERO) }
        }
    }

    companion object {
        private const val SHRINK = 0.75
        private const val LEAST = 0.5

        /** The answer to one question, checked against its evidence as every other answer. */
        fun answer(engine: PhoneEngine, question: ChatPrompt, progress: (AiProgress) -> Unit = {}): ChatPrompt.Result {
            val (rules, rest) = question.messages().partition { it.role == "system" }
            progress(AiProgress("", 0))
            return when (val r = engine.run(PhoneRequest(rules.joinToString("\n") { it.content }, rest.joinToString("\n") { it.content })) { progress(AiProgress("", it)) }) {
                is PhoneReply.Failed -> ChatPrompt.Result.Blocked(if (r.tooLong) "The question and its evidence are too long for the model on this phone." else r.reason)
                is PhoneReply.Text -> question.read(AiWire.plainJson(PhonePrompt.plain(r.text)), reserved = false)
            }
        }
    }
}
