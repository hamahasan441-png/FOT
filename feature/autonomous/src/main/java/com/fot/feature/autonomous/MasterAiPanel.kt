package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.fot.core.common.LogRedactor
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.FotAiMark
import com.fot.core.designsystem.fx.AiMood
import com.fot.core.designsystem.fx.fotSurface
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.EvidenceState
import com.fot.core.p23.omega.ai.AiModelRef
import com.fot.core.p23.qx.chat.ChatMessage
import com.fot.core.p23.qx.chat.MasterAiSettings
import com.fot.core.p23.qx.mission.MissionReport
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.ResearchGoal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SHOWN_TURNS = 4

/** Ask Master AI by text or voice. The newest question stands first, with its answers below it. */
@Composable
internal fun MasterAiPanel(controller: AutonomousController, onOpenChart: () -> Unit, onShowPlace: () -> Unit, onSection: (QuantDestination) -> Unit) {
    val space = FotTheme.tokens.space
    val colors = FotTheme.tokens.colors
    val context = LocalContext.current.applicationContext
    val chat = controller.chat
    val speaker = rememberSpeaker()
    var text by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var turns by remember { mutableIntStateOf(SHOWN_TURNS) }
    DisposableEffect(chat, speaker) {
        if (chat.connection == null) chat.connection = directConnection(context, controller)
        chat.speak = { speaker.speak(it, speechLanguageOf(it, chat.settings.speechLanguage)) }
        onDispose { chat.speak = null }
    }
    LaunchedEffect(Unit) { controller.loadMissions(); chat.tasks.load() }
    // True while the text is a transcript that the owner did not send yet.
    var spoken by rememberSaveable { mutableStateOf(false) }
    fun take(heard: String) { text = heard.take(ResearchGoal.MAX_TEXT); spoken = true; problem = null }
    val listen = rememberSpeechInput({ chat.settings.speechLanguage }, onText = ::take, onProblem = { problem = it })
    LaunchedEffect(chat.heard) { chat.heard?.let { if (it.understood) take(it.text) else problem = it.text; chat.heard = null } }
    fun ask(question: String) { problem = null; speaker.stop(); chat.send(question); text = ""; spoken = false }

    FotPanelSection(title = "Ask Master AI", style = FotPanelStyle.CARD, testTag = "master_ai_chat",
        subtitle = "Ask in English or Kurdish about the chart, the knowledge or a research. Answers show the evidence they rest on.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(space.space3)) {
            AiHero(controller, chat)
            FotTextField(text, { text = it.take(ResearchGoal.MAX_TEXT) }, "Question or instruction", singleLine = false, testTag = "chat_input",
                placeholder = "Where are support and resistance?")
            if (spoken) Text("The speech app understood this. Check it before you send it.", Modifier.testTag("chat_transcript"), style = FotTheme.tokens.type.caption, color = colors.info)
            QuantActionRow {
                FotButton("Send", onClick = { ask(text) }, enabled = text.isNotBlank() && !chat.busy, size = FotButtonSize.SMALL, testTag = "chat_send")
                FotButton("Speak", onClick = listen, enabled = !chat.busy, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_speak")
                if (controller.campaigns.missing == null) FotButton("Test it as an idea", onClick = { controller.campaigns.newIdea(text); text = ""; spoken = false }, enabled = text.isNotBlank() && !chat.busy, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_idea")
                if (spoken) FotButton("Discard", onClick = { text = ""; spoken = false }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chat_discard")
                if (speaker.speaking) FotButton("Stop reading", onClick = speaker::stop, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chat_stop_reading")
                if (chat.messages.isNotEmpty()) FotButton("Clear", onClick = chat::clear, enabled = !chat.busy, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chat_clear")
            }
            if (chat.messages.isEmpty()) QuantActionRow {
                listOf("What is the trend?", "Where are support and resistance?", "What is known about gold?", "What can you do? Help", "ڕەوتی بازاڕ چییە لە چارتەکە؟").forEachIndexed { i, q ->
                    FotFilterChip(q, false, { ask(q) }, testTag = "chat_example_$i")
                }
            }
            if (chat.busy) Text(chat.progress?.words ?: "Working…", style = FotTheme.tokens.type.caption, color = colors.warning, modifier = Modifier.testTag("chat_busy"))
            listOfNotNull(problem, speaker.problem, chat.notice, chat.tasks.notice).forEach { FotNotice(it, tone = colors.warning, testTag = "chat_notice") }
            chat.offer?.let { AiOffer(chat, it) }
            chat.tasks.offer?.let { TaskOffer(chat, it) }
            val questions = chat.messages.filter { it.fromOwner }.asReversed()
            // A mark of the chart can belong to an earlier question.
            LaunchedEffect(chat.source) {
                val s = chat.source ?: return@LaunchedEffect
                val at = chat.messages.firstOrNull { it.id == s.answer }?.let { a -> questions.indexOfFirst { it.id == a.answers } } ?: -1
                if (at < 0) chat.sourceSeen(s) else if (at >= turns) turns = at + 1
            }
            questions.take(turns).forEach { q ->
                Turn(controller, chat, q, chat.messages.filter { it.answers == q.id }, onOpenChart, onShowPlace, onSection) { speaker.speak(it, speechLanguageOf(it, chat.settings.speechLanguage)) }
            }
            if (questions.size > turns) FotButton("Show earlier questions (${questions.size - turns})", onClick = { turns += SHOWN_TURNS }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chat_earlier")
        }
    }
}

@Composable
private fun Turn(controller: AutonomousController, chat: MasterAiChat, question: ChatMessage, answers: List<ChatMessage>, onOpenChart: () -> Unit, onShowPlace: () -> Unit, onSection: (QuantDestination) -> Unit, read: (String) -> Unit) {
    val space = FotTheme.tokens.space
    val type = FotTheme.tokens.type
    val colors = FotTheme.tokens.colors
    Column(Modifier.fillMaxWidth().testTag("chat_turn_${question.id}"), verticalArrangement = Arrangement.spacedBy(space.space2)) {
        Text(question.text, style = type.label, color = colors.textSecondary)
        chat.tasks.of(question.id)?.let { TaskProgress(chat.tasks, it, onOpenChart); TaskProposals(controller, it, onSection) }
        if (chat.tasks.canStart(question.id)) QuantActionRow {
            FotButton("Let ${AiModelRef.name(chat.settings.model)} work on it with tools", onClick = { chat.tasks.price(question.id, question.text) }, enabled = !chat.busy, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_task_${question.id}")
        }
        answers.forEach { a ->
            FotBadge(if (a.model.isEmpty()) "FOT" else a.model, if (a.model.isEmpty()) FotTone.INFO else FotTone.WARNING)
            SelectionContainer { Text(a.text, style = type.body, color = colors.textPrimary, modifier = Modifier.testTag("chat_answer_${a.id}").semantics { liveRegion = LiveRegionMode.Polite }) }
            if (a.source.isNotEmpty()) Text(a.source, style = type.caption, color = colors.textMuted)
            a.warnings.forEach { FotNotice(it, tone = colors.warning) }
            if (a.missionId.isNotEmpty()) MissionProgress(controller, a.missionId, onOpenChart, onSection)
            var review by rememberSaveable(a.id, a.atMs) { mutableStateOf(false) }
            var open by remember(a.id) { mutableStateOf(false) }
            val wanted = chat.source?.takeIf { it.answer == a.id }
            LaunchedEffect(wanted) { if (wanted != null) open = true }
            QuantActionRow {
                a.actions.forEach { action -> FotButton(action.label, onClick = {
                    if (chat.needsForm(action)) review = !review else chat.act(a, action)
                }, enabled = !chat.busy, size = FotButtonSize.SMALL, testTag = "chat_action_${action.kind.name.lowercase()}") }
                if (a.evidence.isNotEmpty()) FotFilterChip("Evidence (${a.evidence.size})", open, { open = !open }, testTag = "chat_evidence_${a.id}")
                if (chat.canAsk(a)) FotButton("Ask ${AiModelRef.name(chat.settings.model)}", onClick = { chat.askModel(a) }, enabled = !chat.busy, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_ask_model_${a.id}")
                FotButton("Read aloud", onClick = { read(a.text) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chat_read_${a.id}")
                if (a.source.isNotEmpty() && a.evidence.any { it.ref.startsWith("B") }) FotButton("Show the chart", onClick = onOpenChart, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
            }
            if (review && a.actions.any(chat::needsForm)) {
                NewMission(controller, chat.missionModel(), proposal = a) {
                    controller.newestMission?.let { made -> chat.linked(question, a, made) }
                    review = false
                }
            }
            if (open) a.evidence.forEach { e ->
                val marks = controller.terminal.marks
                val chosen = e.places.isNotEmpty() && marks.answer == a.id && "E${marks.chosen}" == e.id
                val here = remember(a.id, e.id) { BringIntoViewRequester() }
                LaunchedEffect(wanted) { if (wanted?.id == e.id) { withFrameNanos { }; here.bringIntoView(); chat.sourceSeen(wanted) } }
                Column(Modifier.fillMaxWidth().bringIntoViewRequester(here).then(if (chosen) Modifier.fotSurface(FotTheme.tokens.radius.tight, raised = true, edge = colors.accent).padding(space.space2) else Modifier)
                    .testTag("chat_evidence_line_${e.id}").semantics { selected = chosen }) {
                    Text("${e.id} · ${e.text}", style = type.caption, color = colors.textPrimary)
                    Text(e.ref + if (e.share.isEmpty()) " · stays on this phone" else if (a.taskId.isNotEmpty()) " · the model read it" else "", style = type.caption, color = colors.textMuted)
                    if (e.places.isNotEmpty()) FotButton("Show mark ${e.id.removePrefix("E")} on the chart" + if (e.places.size > 1) " (${e.places.size} places)" else "", onClick = { if (chat.showOnChart(a, e)) onShowPlace() },
                        variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_evidence_show_${e.id}")
                }
            }
        }
    }
}

/** The state of a research as it is now, not as it was when the message was written. */
@Composable
private fun MissionProgress(controller: AutonomousController, id: String, onOpenChart: () -> Unit, onSection: (QuantDestination) -> Unit) {
    val running = controller.missionRunning && controller.mission?.id == id
    val m = controller.mission?.takeIf { it.id == id } ?: controller.missions.firstOrNull { it.id == id } ?: return
    Column(Modifier.fillMaxWidth().testTag("chat_mission_$id"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space3)) {
            FotAiMark(if (running) AiMood.WORKS else if (m.state == MissionState.COMPLETE) AiMood.DONE else AiMood.REST)
            m.badge(running).let { (text, tone) -> FotBadge(text, tone) }
        }
        FotMeter(m.log.size / MissionStep.entries.size.toFloat())
        if (!m.state.finished) m.nextStep?.let { FotKeyValueRow(if (running) "Now" else "Next", it.label, mono = false) }
        if (m.message.isNotEmpty()) FotNotice(m.message, tone = FotTheme.tokens.colors.warning)
        if (m.state == MissionState.COMPLETE) FotNotice(MissionReport.conclusion(m), tone = FotTheme.tokens.colors.info)
        if (m.state == MissionState.COMPLETE) EvidenceButtons(controller, m, "chat_mission", onOpenChart)
        QuantActionRow {
            if (running) FotButton("Pause", onClick = controller::pauseMission, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_mission_pause")
            FotButton("Open the research", onClick = { controller.showMission(id); onSection(QuantDestination.DISCOVERY) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chat_mission_open")
        }
    }
}

/** Where the price comes from, and what is known about the text that leaves the phone. */
private fun priceNote(model: String): String = AiModelRef.provider(model).let { p ->
    (if (p.local) "" else if (p.checked) "The price is an estimate from the public price list. " else "The price is the highest one at the price that you entered in Settings. ") + p.privacy
}

@Composable
private fun AiOffer(chat: MasterAiChat, offer: MasterAiChat.Offer) {
    val colors = FotTheme.tokens.colors
    var shown by remember(offer) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("chat_offer"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space2)) {
        FotKeyValueRow("Model", offer.price.model, mono = false)
        FotKeyValueRow("Provider", offer.price.provider, mono = false)
        FotKeyValueRow("At most", "USD ${offer.price.atMostUsd.toPlainString()}")
        FotNotice("Your question and ${offer.evidenceLines} evidence lines go to ${receivers(offer.price.model)}. The evidence can hold price levels of the chart. ${priceNote(offer.price.model)}", tone = colors.warning)
        QuantActionRow {
            FotButton("Send once", onClick = chat::sendOffer, enabled = !chat.busy, size = FotButtonSize.SMALL, testTag = "chat_offer_send")
            FotButton("Do not send", onClick = chat::dropOffer, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_offer_drop")
            FotFilterChip("Exact text", shown, { shown = !shown }, testTag = "chat_offer_text")
        }
        if (shown) SelectionContainer { Text(offer.price.exactText, style = FotTheme.tokens.type.caption, color = colors.textSecondary) }
    }
}

@Composable
private fun TaskOffer(chat: MasterAiChat, offer: MasterAiTasks.Offer) {
    val colors = FotTheme.tokens.colors
    Column(Modifier.fillMaxWidth().testTag("chat_task_offer"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space2)) {
        FotKeyValueRow("Task", offer.task.goal.take(120), mono = false)
        FotKeyValueRow("Market", offer.task.market.label, mono = false)
        FotKeyValueRow("Model", offer.price.model, mono = false)
        FotKeyValueRow("Provider", offer.price.provider, mono = false)
        FotKeyValueRow("At most", offer.price.most)
        FotNotice("The model chooses tools of FOT and reads their results. Your question, the results and facts about the chart go to ${receivers(offer.price.model)}, " +
            (if (chat.settings.taskReadsAccount) "also your simulated account and research notes, as you allowed in Settings. " else "not your simulated account, your notes or knowledge that you imported. ") +
            (if (chat.settings.taskReadsChart) "Your drawings and the names of your markets go there too, as you allowed in Settings. " else "Of your drawings only their number goes there. ") +
            (if (chat.settings.about.isNotBlank()) "Your note about yourself goes there too. " else "") +
            "It may open another market, bar size or earlier moment on your chart, draw there, store formulas and steps, and write down missions and downloads that wait for you. You can bring your chart back, undo a drawing and retire what was stored. It cannot start a mission or a download, ask for orders, change risk limits or run code. ${priceNote(offer.price.model)}", tone = colors.warning)
        if (!offer.price.nativeCalls) FotNotice("This model has no tool calls of its own and writes them as text. It may need more requests.", tone = colors.info)
        QuantActionRow {
            FotButton("Start", onClick = chat.tasks::start, enabled = chat.tasks.working == null, size = FotButtonSize.SMALL, testTag = "chat_task_start")
            FotButton("Do not start", onClick = chat.tasks::dropOffer, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_task_drop")
        }
    }
}

/** What the provider counted for the requests of a task, or null when it counted nothing. */
private fun spent(t: AgentTask): String? = t.requests.filter { it.costUsd.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { r ->
    "${r.sumOf { it.inputTokens }} tokens read, ${r.sumOf { it.outputTokens }} written, USD ${r.sumOf { it.costUsd.toBigDecimal() }.stripTrailingZeros().toPlainString()}"
}

/** What a task did until now. The list holds calls that FOT ran, not calls that the model talks about. */
@Composable
private fun TaskProgress(tasks: MasterAiTasks, t: AgentTask, onOpenChart: () -> Unit) {
    val type = FotTheme.tokens.type
    val colors = FotTheme.tokens.colors
    val running = tasks.working == t.id
    var reply by rememberSaveable(t.id) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().testTag("chat_task_progress_${t.questionId}"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space3)) {
            FotAiMark(t.state.mood(running))
            FotBadge(t.state.label, when (t.state) { AgentTaskState.DONE -> FotTone.BULL; AgentTaskState.STOPPED, AgentTaskState.CANCELLED -> FotTone.WARNING; else -> FotTone.INFO })
        }
        if (!t.state.finished) FotMeter(t.requests.size / t.limits.requests.toFloat())
        FotKeyValueRow("Used", "${t.requests.size} of ${t.limits.requests} requests, ${t.evidence.size} tool calls" + if (AiModelRef.provider(t.model).local) "" else ", USD ${t.reservedUsd.stripTrailingZeros().toPlainString()} reserved")
        if (!t.state.finished) t.plan.forEach { Text(it, style = type.caption, color = colors.textSecondary) }
        spent(t)?.let { FotKeyValueRow("Counted by the provider", it) }
        TaskSteps(t, running, tasks.progress.takeIf { running })
        if (t.revisions.size > 1 || t.choices.isNotEmpty()) {
            var showHistory by rememberSaveable(t.id, "plan") { mutableStateOf(false) }
            FotButton(if (showHistory) "Hide decisions" else "Plan and evidence", onClick = { showHistory = !showHistory },
                variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chat_task_history")
            if (showHistory) {
                t.revisions.forEach { r ->
                    Text("v${r.version} · ${r.why} · ${r.detail} ${r.evidence.joinToString()}", style = type.caption, color = colors.textSecondary)
                }
                t.choices.forEach { Text(it, style = type.caption, color = colors.textSecondary) }
            }
        }
        if (t.message.isNotEmpty()) FotNotice(t.message, tone = if (t.state == AgentTaskState.ASKS) colors.info else colors.warning, testTag = "chat_task_message")
        if (t.state == AgentTaskState.DONE && !t.reviewed) Text("No independent check accepted this answer.", style = type.caption, color = colors.warning)
        if (t.evidence.any { it.tool in MasterAiTasks.ON_CHART && it.state == EvidenceState.OK }) QuantActionRow {
            FotButton("Show the chart", onClick = onOpenChart, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_task_chart")
            if (!running && t.viewBefore.isNotEmpty()) FotButton("Bring back my chart", onClick = { tasks.bringBack(t) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_task_chart_back")
        }
        if (!running && tasks.canKeep(t)) {
            var name by rememberSaveable(t.id, "keep") { mutableStateOf("") }
            FotTextField(name, { name = it.take(40) }, "Name for these steps", testTag = "chat_task_keep_name")
            QuantActionRow { FotButton("Keep the steps", onClick = { tasks.keepSteps(t, name) }, enabled = name.isNotBlank(), variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_task_keep") }
        }
        if (t.state == AgentTaskState.ASKS && !running) FotTextField(reply, { reply = it.take(500) }, "Your answer", singleLine = false, testTag = "chat_task_reply")
        if (!t.state.finished) QuantActionRow {
            if (running) FotButton("Pause", onClick = tasks::pause, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_task_pause")
            else if (t.state == AgentTaskState.ASKS) FotButton("Answer", onClick = { tasks.answer(t, reply); reply = "" }, enabled = reply.isNotBlank() && tasks.working == null, size = FotButtonSize.SMALL, testTag = "chat_task_answer")
            else FotButton("Go on", onClick = { tasks.goOn(t) }, enabled = tasks.working == null, size = FotButtonSize.SMALL, testTag = "chat_task_go_on")
            FotButton("End the task", onClick = { tasks.cancel(t) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "chat_task_cancel")
        }
    }
}

/** What a task wrote down for the owner. Nothing of it runs before the owner starts it on its own page. */
@Composable
private fun TaskProposals(controller: AutonomousController, t: AgentTask, onSection: (QuantDestination) -> Unit) {
    val waiting = MasterAiTasks.proposed(t).filter { id -> controller.missions.any { it.id == id && it.waitsForOwner } }
    val download = MasterAiTasks.suggested(t) && controller.suggestedDownload != null
    if (waiting.isEmpty() && !download) return
    QuantActionRow {
        waiting.forEach { id -> FotButton("Look at the proposed mission", onClick = { controller.showMission(id); onSection(QuantDestination.DISCOVERY) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_task_mission_$id") }
        if (download) FotButton("Look at the proposed download", onClick = { onSection(QuantDestination.RESEARCH_DATA) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "chat_task_download")
    }
}

/** Settings of the conversation: consent, permissions, research budget and speech. */
@Composable
internal fun MasterAiSettingsSection(chat: MasterAiChat) {
    val colors = FotTheme.tokens.colors
    val s = chat.settings
    FotPanelSection(title = "Master AI", style = FotPanelStyle.CARD, testTag = "master_ai_settings", subtitle = "Answers from FOT need no model and no network. A model can explain the same evidence in its own words.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space3)) {
            if (s.ready) QuantActionRow {
                FotFilterChip(if (s.local) "Let the model answer every question too" else "Send without asking each time", s.mayAnswerAtOnce, { chat.changeSettings(s.copy(answerAtOnce = !s.mayAnswerAtOnce)) }, testTag = "master_ai_at_once")
            }
            if (s.local) FotNotice("Your model works on this phone. Nothing is sent and no answer costs money, but each one takes time and power.", tone = colors.info)
            else FotNotice(if (s.mayAnswerAtOnce) "You agreed: every question goes to ${s.model} with its evidence, until USD ${s.limitUsd} are reserved. A new model, price or limit ends this consent." else "Every AI answer waits for your consent and shows its price.", tone = if (s.mayAnswerAtOnce) colors.warning else colors.info)
            if (s.mayAnswerAtOnce && !s.local) Numbers("AI proposals of a research that you start in the conversation", listOf(0, 1, 2, 3), s.proposals, "master_ai_proposals") { chat.changeSettings(s.copy(proposals = it)) }
            Numbers("Requests of a task with tools at most", listOf(4, 10, 20), s.taskRequests, "master_ai_task_requests") { chat.changeSettings(s.copy(taskRequests = it)) }
            QuantActionRow { FotFilterChip("A task may read my simulated account and research notes", s.taskReadsAccount, { chat.changeSettings(s.copy(taskReadsAccount = !s.taskReadsAccount)) }, testTag = "master_ai_task_account") }
            QuantActionRow { FotFilterChip("A task may read my drawings and the names of my markets and datasets", s.taskReadsChart, { chat.changeSettings(s.copy(taskReadsChart = !s.taskReadsChart)) }, testTag = "master_ai_task_chart") }
            var about by rememberSaveable(s.about) { mutableStateOf(s.about) }
            FotTextField(about, { about = it.take(MasterAiSettings.MAX_ABOUT) }, "What every task should know about you", singleLine = false, testTag = "master_ai_about",
                placeholder = "I trade gold on H1 in the London session and want short answers.",
                supportingText = "It goes to your AI model with each task and no other time. Write no keys and no account numbers. An empty field sends nothing.")
            // A key that was pasted by mistake is taken out before it is stored.
            val note = LogRedactor.redact(about.trim())
            FotButton("Save the note", onClick = { chat.changeSettings(s.copy(about = note)) }, enabled = note != s.about, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "master_ai_about_save")
            Numbers("Rules to test at most", listOf(1, 3, 6, 12), s.rules, "master_ai_rules") { chat.changeSettings(s.copy(rules = it)) }
            Numbers("Minutes at most", listOf(15, 60, 240), s.minutes, "master_ai_minutes") { chat.changeSettings(s.copy(minutes = it)) }
            Text("Voice and language", style = FotTheme.tokens.type.label, color = colors.textSecondary)
            QuantActionRow { SPEECH_LANGUAGES.forEach { (tag, name) -> FotFilterChip(name, s.speechLanguage == tag, { chat.changeSettings(s.copy(speechLanguage = tag)) }, testTag = "master_ai_language_${tag.ifEmpty { "phone" }}") } }
            QuantActionRow { FotFilterChip("Read answers aloud", s.readAloud, { chat.changeSettings(s.copy(readAloud = !s.readAloud)) }, testTag = "master_ai_read_aloud") }
            Text("Speech is understood by the speech app of this phone, which can send the sound to its maker. That app decides which languages it knows; many know no Kurdish.", style = FotTheme.tokens.type.caption, color = colors.textMuted)
        }
    }
}

@Composable
private fun Numbers(label: String, options: List<Int>, chosen: Int, tag: String, choose: (Int) -> Unit) {
    Text(label, style = FotTheme.tokens.type.label, color = FotTheme.tokens.colors.textSecondary)
    QuantActionRow { options.forEach { n -> FotFilterChip(n.toString(), n == chosen, { choose(n) }, testTag = "${tag}_$n") } }
}
