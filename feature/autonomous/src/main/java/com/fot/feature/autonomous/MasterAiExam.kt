package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.exam.AgentExam
import com.fot.core.p23.agent.exam.ExamPaper
import com.fot.core.p23.agent.exam.ExamResult
import com.fot.core.p23.agent.exam.ExamStore
import com.fot.core.p23.omega.ai.AiModelRef
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The exam of the AI model that the owner chose. It works on made markets of its own, so it neither reads nor changes
 * anything of the app. Calls come from the main thread; the work runs on one background thread.
 */
class MasterAiExam internal constructor(private val controller: AutonomousController, private val chat: MasterAiChat, private val open: () -> ExamStore, private val nowMs: () -> Long) {
    /** The price that waits for the consent of the owner. */
    var offer: AgentPrice.Offer? by mutableStateOf(null)
        private set
    /** What the exam did until now, or null when none runs. */
    var running: ExamResult? by mutableStateOf(null)
        private set
    var pricing: Boolean by mutableStateOf(false)
        private set
    /** Newest first. */
    var results: List<ExamResult> by mutableStateOf(emptyList())
        private set
    var notice: String? by mutableStateOf(null)
        private set

    private val worker by lazy { Executors.newSingleThreadExecutor { job -> Thread(job, "fot-exam").apply { isDaemon = true } } }
    private val store by lazy(open)
    @Volatile private var exam: AgentExam? = null
    private var loaded = false

    fun load() {
        if (loaded) return
        loaded = true
        worker.execute { val found = store.all(); controller.publish { results = found } }
    }

    /** Why there can be no exam now, or null. */
    val problem: String? get() = if (chat.settings.ready) null else "Choose a model and a limit of all AI costs in Settings first."

    fun price() {
        if (problem != null || pricing || running != null) return
        val s = chat.settings
        pricing = true
        notice = null
        worker.execute {
            val price = runCatching { chat.connection?.agent?.invoke(s.model, AgentExam.REQUESTS, s.limitUsd) }.getOrNull() ?: AgentPrice.None("The AI provider cannot be reached.")
            controller.publish { pricing = false; if (price is AgentPrice.Offer) offer = price else notice = (price as AgentPrice.None).reason }
        }
    }

    fun drop() { offer = null }

    /** The owner agreed to the price. */
    fun start() {
        val o = offer ?: return
        offer = null
        // The owner may have chosen another model after the price was read.
        if (running != null || o.model != chat.settings.model) return
        val model = runCatching { o.open {} }.getOrElse { notice = "The AI provider cannot be reached."; return }
        val next = AgentExam(model, o.model, ExamPaper(SecureRandom().nextLong()), "exam-" + UUID.randomUUID(), nowMs)
        exam = next
        running = ExamResult(o.model, nowMs(), AgentExam.QUESTIONS, emptyList())
        worker.execute {
            val end = runCatching { next.run { now -> controller.publish { if (running != null) running = now } } }
            val kept = end.getOrNull()?.let(store::add)
            val all = store.all()
            controller.publish {
                exam = null
                running = null
                results = all
                notice = if (end.isFailure) "The exam stopped at an unexpected error: ${end.exceptionOrNull()?.javaClass?.simpleName}." else if (kept == false) "The result could not be stored on this phone." else null
            }
        }
    }

    fun stop() { exam?.cancel() }
}

@Composable
internal fun ExamPanel(chat: MasterAiChat) {
    val t = FotTheme.tokens
    val exam = chat.exam
    LaunchedEffect(Unit) { exam.load() }
    val model = chat.settings.model
    val last = exam.results.firstOrNull { it.model == model }
    FotPanelSection(title = "Exam of the AI model", style = FotPanelStyle.CARD, testTag = "ai_exam",
        subtitle = "${AgentExam.QUESTIONS} questions about markets that FOT made, so it knows the answers. The model does not see them.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            exam.problem?.let { Text(it, Modifier.testTag("ai_exam_problem"), style = t.type.caption, color = t.colors.textMuted) }
                ?: FotKeyValueRow(model, last?.text ?: "This model has not taken the exam", mono = false)
            exam.notice?.let { FotNotice(it, tone = t.colors.warning, testTag = "ai_exam_notice") }
            val now = exam.running
            val offer = exam.offer
            when {
                now != null -> {
                    FotNotice("Question ${minOf(now.answers.size + 1, now.questions)} of ${now.questions}. ${now.right} right until now.", tone = t.colors.info, testTag = "ai_exam_running")
                    FotButton("Stop the exam", onClick = exam::stop, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "ai_exam_stop")
                }
                offer != null -> {
                    FotKeyValueRow("Model", offer.model, mono = false)
                    FotKeyValueRow("Provider", offer.provider, mono = false)
                    FotKeyValueRow("At most", offer.most)
                    if (AiModelRef.provider(offer.model).local) FotNotice("Nothing leaves this phone and it costs nothing. It takes about 10 to 30 minutes, needs power and makes the phone warm. Keep FOT open until the end.", tone = t.colors.info)
                    else FotNotice("Only the questions, the made prices and what the tools say about them go to ${receivers(offer.model)}. Nothing of your charts, notes or account does.", tone = t.colors.warning)
                    QuantActionRow {
                        FotButton("Start the exam", onClick = exam::start, size = FotButtonSize.SMALL, testTag = "ai_exam_start")
                        FotButton("Do not start", onClick = exam::drop, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "ai_exam_drop")
                    }
                }
                exam.problem == null -> FotButton(if (chat.settings.local) "Prepare an exam" else if (exam.pricing) "Reading the price" else "Show the price of an exam", onClick = exam::price, enabled = !exam.pricing, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "ai_exam_price")
            }
            if (last != null && last.answers.isNotEmpty() && now == null) {
                var shown by remember(last) { mutableStateOf(false) }
                FotFilterChip("Questions and answers", shown, { shown = !shown }, testTag = "ai_exam_answers")
                if (shown) last.answers.forEachIndexed { i, a ->
                    FotHairline()
                    Text("${i + 1}. ${a.question}", style = t.type.caption, color = t.colors.textSecondary)
                    FotKeyValueRow(a.mark.label, "${a.said ?: "none"}, right is ${a.truth}", mono = false)
                    if (a.reason.isNotBlank()) Text(a.reason, style = t.type.caption, color = t.colors.textMuted)
                }
            }
            Text("A passed exam shows that the model measures before it speaks and says when it does not know. It says nothing about earning money.", style = t.type.caption, color = t.colors.textMuted)
        }
    }
}
