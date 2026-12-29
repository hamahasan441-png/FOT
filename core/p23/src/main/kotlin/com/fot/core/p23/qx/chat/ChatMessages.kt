package com.fot.core.p23.qx.chat

import com.fot.core.autonomous.live.FoundPlace
import com.fot.core.p23.omega.ai.AiModelPrice
import com.fot.core.p23.omega.ai.AiModelRef
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.File
import java.math.BigDecimal
import kotlinx.serialization.Serializable

/**
 * One line that an answer rests on. [ref] names where it comes from. [share] is what may be sent to an
 * AI provider; it is empty for text that stays on the device.
 */
@Serializable
data class ChatEvidence(val id: String, val ref: String, val text: String, val share: String = "", /** Where it stands on the chart. It is never sent. */ val places: List<FoundPlace> = emptyList())

@Serializable
enum class ChatActionKind { START_RESEARCH, OPEN_CHART, CANCEL_MISSION }

@Serializable
data class ChatAction(val kind: ChatActionKind, val label: String, val argument: String = "")

@Serializable
data class ChatMessage(
    val id: Long,
    val atMs: Long,
    val fromOwner: Boolean,
    val text: String,
    /** The question that this message answers, or 0. */
    val answers: Long = 0L,
    /** Which bars or entries the answer used. */
    val source: String = "",
    val evidence: List<ChatEvidence> = emptyList(),
    val warnings: List<String> = emptyList(),
    val actions: List<ChatAction> = emptyList(),
    val missionId: String = "",
    /** The task of Master AI that ended with this answer, or empty. */
    val taskId: String = "",
    /** The AI model that wrote the text, or empty when FOT wrote it from its own calculations. */
    val model: String = "",
)

/** What the owner chose for the conversation and for research that the conversation starts. */
@Serializable
data class MasterAiSettings(
    /** The exact model as [AiModelRef.text], or empty. */
    val model: String = "",
    /** Highest total of all AI reservations of this phone, in USD. */
    val limitUsd: String = "",
    /** The owner agreed to send questions to [model] without a confirmation each time, up to [limitUsd]. */
    val answerAtOnce: Boolean = false,
    /** AI proposals of a mission that the conversation starts. They need [answerAtOnce]. */
    val proposals: Int = 0,
    val rules: Int = 6,
    val minutes: Int = 60,
    val readAloud: Boolean = false,
    /** Language tag of the speech app, or empty for the language of the phone. */
    val speechLanguage: String = "",
    /** Requests that a task with tools may use at most. */
    val taskRequests: Int = 10,
    /** The model may read the simulated account and the research notes of the owner during a task. */
    val taskReadsAccount: Boolean = false,
    /** The model may read the drawings of the owner and the names of the owner's markets and datasets during a task. */
    val taskReadsChart: Boolean = false,
    /** Prices of models whose provider does not tell them, as the owner entered them. */
    val prices: List<AiModelPrice> = emptyList(),
    /** What the owner wants every task to know about them, in their own words. It goes to [model] with each task. */
    val about: String = "",
) {
    val limit: BigDecimal? get() = limitUsd.takeIf { Regex("[0-9]{1,6}([.][0-9]{1,8})?").matches(it) }?.toBigDecimal()?.takeIf { it.signum() > 0 }
    /** The model is a file on this phone: nothing is sent and nothing costs money. */
    val local: Boolean get() = model.isNotBlank() && AiModelRef.provider(model).local
    /** A model of a provider also needs a limit of its costs. */
    val ready: Boolean get() = model.isNotBlank() && (local || limit != null)
    /** The consent holds for this model and this limit only. For a model on the phone it is a choice: nothing leaves the phone, but every answer takes time and power. */
    val mayAnswerAtOnce: Boolean get() = answerAtOnce && ready

    /** A deeper local search never increases the owner's allowance for model calls. */
    fun researchBudget(deep: Boolean): MissionBudget {
        val calls = if (mayAnswerAtOnce && !local) proposals else 0
        val budget = MissionBudget(rules, minutes, calls, if (calls > 0) limitUsd else "")
        return if (deep) budget.copy(searchTrials = 1_000) else budget
    }

    fun price(ref: AiModelRef): AiModelPrice? = prices.firstOrNull { it.model == ref.text }

    /** Another model, limit or price ends the consent. */
    fun with(model: String = this.model, limitUsd: String = this.limitUsd, price: AiModelPrice? = null): MasterAiSettings {
        val all = if (price == null) prices else (listOf(price) + prices.filter { it.model != price.model }).take(MAX_PRICES)
        return copy(model = model.trim(), limitUsd = limitUsd.trim(), prices = all, answerAtOnce = answerAtOnce && model.trim() == this.model && limitUsd.trim() == this.limitUsd && all == prices)
    }

    companion object {
        private const val MAX_PRICES = 20
        const val MAX_ABOUT = 400
    }
}

@Serializable
private data class SavedConversation(val messages: List<ChatMessage> = emptyList())

/** The conversation of this device. The newest [MAX_MESSAGES] messages are kept. */
class ConversationStore(directory: File?, nowMs: () -> Long) {
    private val chat = directory?.let { P23JsonStore(File(it, "master_ai_chat.json"), SavedConversation.serializer(), nowMs = nowMs) }
    private val settings = directory?.let { P23JsonStore(File(it, "master_ai_settings.json"), MasterAiSettings.serializer(), nowMs = nowMs) }
    /** Why the last save or load failed, or null. */
    var problem: String? = null
        private set

    @Synchronized fun messages(): List<ChatMessage> = when (val r = chat?.load()) {
        is StoreLoadResult.Loaded -> r.value.messages
        is StoreLoadResult.Corrupt -> { problem = "The earlier conversation cannot be read. ${r.message}"; emptyList() }
        else -> emptyList()
    }

    @Synchronized fun saveMessages(all: List<ChatMessage>) {
        if (chat != null) problem = if (chat.save(SavedConversation(all.takeLast(MAX_MESSAGES)))) null else chat.lastSaveWarning
    }

    @Synchronized fun settings(): MasterAiSettings = when (val r = settings?.load()) {
        is StoreLoadResult.Loaded -> r.value
        is StoreLoadResult.Corrupt -> { problem = "The Master AI settings cannot be read. ${r.message}"; MasterAiSettings() }
        else -> MasterAiSettings()
    }

    @Synchronized fun saveSettings(value: MasterAiSettings) {
        if (settings != null) problem = if (settings.save(value)) null else settings.lastSaveWarning
    }

    companion object { const val MAX_MESSAGES = 200 }
}
