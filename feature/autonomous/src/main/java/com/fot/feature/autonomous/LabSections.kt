package com.fot.feature.autonomous

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.autonomous.live.LiveSearch
import com.fot.core.autonomous.live.LiveTrade
import com.fot.core.autonomous.live.LiveWindow
import com.fot.core.autonomous.live.WindowPhase
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.p23.qx.mission.LabBranch
import com.fot.core.p23.qx.mission.LabSuggestion
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.components.color
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.omega.dna.DnaTrial
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.omega.dna.SearchEnd
import com.fot.core.p23.qx.mission.StrategyTournament
import com.fot.core.p23.qx.mission.TournamentReview
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.DevelopmentLessons
import com.fot.core.p23.qx.mission.HoldoutOutcome
import com.fot.core.p23.qx.mission.Hypothesis
import com.fot.core.p23.qx.mission.MissionReport
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.HypothesisGraph
import com.fot.core.p23.qx.mission.HypothesisStatus
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.core.p23.qx.mission.ResearchMission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/* The sections of the OMEGA Lab. Each one shows stored results or events of the engines, and says so when there are none. */

@Composable
private fun Small(text: String, color: Color = FotTheme.tokens.colors.textMuted, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) = FotText(text, modifier, color, FotTheme.tokens.type.caption, lines)

/** A section says that it reads, not that there is nothing, until its data is there. */
@Composable
internal fun LabReading() = Small("Reading what is stored.")

@Composable
private fun Empty(title: String, text: String) = FotEmptyState(title, text, compact = true)

// ------------------------------------------------------------------ now

/** The test that runs: its capital, its trades and the last notes of the engines. */
@Composable
internal fun LabNow(controller: AutonomousController, m: ResearchMission, choose: (LabSection) -> Unit = {}) {
    val t = FotTheme.tokens
    val scene = LabView.sceneOf(m, controller.research.scene)
    val search = LabView.searching(m, scene, controller.missionRunning)
    val tried = m.levelRun?.usedTrials
        ?: (m.searches.sumOf { it.trials } + (search?.tried ?: 0))
    val tested = m.levelRun?.testedRules
        ?: m.candidates.count { it.state == CandidateState.TESTED }
    Row(Modifier.fillMaxWidth().testTag("lab_dashboard"), horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        listOf(
            LabSection.STRATEGIES to ("Trials" to tried),
            LabSection.COMPARE to ("Tested rules" to tested),
            LabSection.EVIDENCE to ("Steps done" to m.log.size),
        ).forEach { (target, metric) ->
            Column(Modifier.weight(1f).heightIn(min = t.space.touchTarget)
                .clickable(role = Role.Button, onClickLabel = "Open ${target.label}") { choose(target) }
                .testTag("lab_metric_${target.name.lowercase()}")) {
                FotText(metric.second.toString(), style = t.type.section, color = t.colors.accent)
                Small(metric.first, t.colors.textSecondary)
            }
        }
    }
    if (m.goal.deepResearch) {
        FotText("Deep research", style = t.type.label, modifier = Modifier.testTag("lab_deep_plan"))
        FotKeyValueRow("Requested history", m.goal.days?.let { "$it days" } ?: "All available")
        m.data?.let { data ->
            FotKeyValueRow("Selected data", "${data.instrument} ${data.timeframe.label}", mono = false)
            Small("${day(data.fromMs)} – ${day(data.lastMs)} · ${data.datasetId}")
            if (data.holdoutFromMs > 0) {
                val status = m.holdout?.outcome?.label ?: when {
                    data.holdoutProblem.isNotEmpty() -> "Unavailable"
                    m.state.finished -> "Unused"
                    else -> "Reserved"
                }
                FotKeyValueRow("Final holdout", status, mono = false)
                if (data.holdoutProblem.isNotEmpty()) Small(data.holdoutProblem)
            }
        }
    }
    if (m.state == MissionState.COMPLETE) {
        if (m.levelRun != null) LevelOutcomePanel(m, choose) else LabOutcome(m, choose)
        return
    }
    if (m.canSuggest) FotButton("Add an idea", { choose(LabSection.QUEUE) }, variant = FotButtonVariant.GHOST,
        size = FotButtonSize.COMPACT, testTag = "lab_add_idea")
    search?.let { SearchNow(it) }
    if (scene == null) {
        val last = m.log.lastOrNull()
        if (last == null) Empty("Nothing ran yet", "The first step shows here as soon as it starts.")
        else { FotText(last.step.label, style = t.type.label, color = t.colors.textSecondary); FotText(last.summary, style = t.type.body, modifier = Modifier.testTag("lab_last_step")) }
        return
    }
    val test = scene.test
    if (test != null) {
        FotKeyValueRow(test.name.ifEmpty { "Test" }, if (test.done) "Done, ${test.bars} bars" else "Bar ${test.bar} of ${test.bars}", mono = false)
        if (test.bars > 0) FotMeter(if (test.done) 1f else (test.bar.toFloat() / test.bars).coerceIn(0f, 1f))
        if (test.inRisk) {
            if (test.risk.size > 1) RiskCurve(test.risk)
            FotKeyValueRow("This window", "${LabView.signed(test.risk.last())} R · largest fall ${LabView.signed(-(test.drawdownR ?: 0.0))} R")
        } else {
            if (test.equity.size > 1) CapitalChart(test.equity)
            FotKeyValueRow("Result until now", "${LabView.signed(test.returnPct)} %, largest fall ${LabView.signed(-abs(test.drawdownPct))} %")
        }
    }
    if (scene.closed > 0) {
        FotKeyValueRow("Trades until now", "${scene.closed}, ${scene.wins} with a gain, ${LabView.signed(scene.totalR, 1)} R")
        FotKeyValueRow("Win rate · average R", "${capital(100.0 * scene.wins / scene.closed)}% · ${LabView.signed(scene.totalR / scene.closed, 3)} R")
    }
    val trades = scene.trades.filter { it.r != null }.takeLast(TRADES).reversed()
    trades.forEach { TradeRow(controller, it) }
    FotText("Steps of the engines", style = t.type.label, color = t.colors.textSecondary)
    scene.notes.takeLast(NOTES).reversed().forEach { n -> Small("${clock(n.atMs)}  ${n.role.label}: ${n.text}", t.colors.textSecondary) }
}

@Composable
private fun SearchNow(s: LiveSearch) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag("lab_search"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        FotKeyValueRow("Search for strategies", "${s.tried} of at most ${s.planned}", mono = false)
        FotMeter(if (s.planned > 0) s.tried / s.planned.toFloat() else null)
        val recent = s.scores.filter { it.isFinite() }
        if (recent.size > 1) {
            Small("Recent development scores · t statistic")
            val span = recent.maxOf { abs(it) }.coerceAtLeast(1.0)
            Canvas(Modifier.fillMaxWidth().height(t.space.touchTarget).testTag("lab_scores").semantics {
                contentDescription = "Last ${recent.size} scores, newest ${LabView.signed(recent.last())}"
            }) {
                val width = size.width / recent.size
                val middle = size.height / 2f
                drawLine(t.colors.borderControl, Offset(0f, middle), Offset(size.width, middle))
                recent.forEachIndexed { index, score ->
                    val x = width * (index + 0.5f)
                    drawLine(if (score >= 0) t.colors.accent else t.colors.negative,
                        Offset(x, middle), Offset(x, middle * (1f - (score / span).toFloat())), (width * 0.8f).coerceAtLeast(1f))
                }
            }
        }
        Small("${s.kept} were the best of their kind when they came." + (s.best?.let { " The best result is ${LabView.signed(it, 1)} standard errors above zero, before luck is counted." } ?: ""))
        Small("Last one: ${s.last}", t.colors.textSecondary)
    }
}

/** A tap shows the trade on the chart, with some bars around it. */
@Composable
private fun TradeRow(controller: AutonomousController, trade: LiveTrade) {
    val t = FotTheme.tokens
    val r = trade.r ?: return
    val exit = trade.exitMs ?: return
    Row(
        Modifier.fillMaxWidth().heightIn(min = t.space.touchTarget).clickable(role = Role.Button, onClickLabel = "Show this trade on the chart") {
            val around = AROUND * controller.labTerminal.barMs()
            controller.research.lookAt(controller.labTerminal, trade.entryMs - around, exit + around)
        }.testTag("lab_trade_${trade.id}"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space3),
    ) {
        FotText(if (trade.long) "Long" else "Short", color = if (trade.long) t.colors.positive else t.colors.negative, style = t.type.label)
        Small("${day(trade.entryMs)} · ${trade.reason.lowercase().replace('_', ' ')}", modifier = Modifier.weight(1f), lines = 1)
        FotText("${LabView.signed(r)} R", color = if (r > 0) t.colors.positive else t.colors.negative, style = t.type.label)
    }
}

// ------------------------------------------------------------------ queue

@Composable
internal fun LabQueue(controller: AutonomousController, m: ResearchMission) {
    val t = FotTheme.tokens
    LabIdea(controller, m)
    LabView.queue(m, controller.missionRunning, controller.research.scene).forEach { task ->
        val tone = when (task.state) { LabTaskState.DONE -> FotTone.BULL; LabTaskState.NOW -> FotTone.PRIMARY; else -> FotTone.NEUTRAL }
        Column(Modifier.fillMaxWidth().padding(start = if (task.inside) t.space.space5 else t.space.space0).semantics(mergeDescendants = true) { }, verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FotText(task.name, Modifier.weight(1f), if (task.state == LabTaskState.WAITS || task.state == LabTaskState.LEFT_OUT) t.colors.textMuted else t.colors.textPrimary, t.type.body)
                Small(task.state.label, tone.color())
            }
            if (task.detail.isNotEmpty()) Small(task.detail, t.colors.textSecondary)
            if (task.state == LabTaskState.NOW) task.part?.let { FotMeter(it) }
        }
    }
}

/** A single extra idea can enter the current mission until the first full tests start. */
@Composable
private fun LabIdea(controller: AutonomousController, m: ResearchMission) {
    var sending by remember(m.id) { mutableStateOf(false) }
    var problem by remember(m.id) { mutableStateOf(false) }
    var text by remember(m.id) { mutableStateOf("") }
    val idea = m.suggestion
    if (idea != null) {
        FotKeyValueRow("Added idea", idea.title, mono = false)
        return
    }
    if (problem) Small("The idea could not be saved. Check the mission and storage.")
    if (!m.canSuggest) return
    fun send(branch: LabSuggestion) {
        if (sending) return
        sending = true
        controller.suggestBranch(m.id, branch) { ok -> sending = false; problem = !ok }
    }
    FotText("Add a hypothesis", style = FotTheme.tokens.type.label)
    Small("One extra idea before testing. The original idea, limits and final reserve stay fixed.")
    QuantActionRow {
        LabBranch.entries.filter { it != LabBranch.AI_TEXT }.forEach { kind ->
            FotButton(kind.label, onClick = { send(LabSuggestion(kind)) }, enabled = !sending,
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "lab_branch_${kind.name}")
        }
    }
    if (m.hasFeedbackSlot) {
        FotTextField(text, { text = it.take(240) }, "Another idea for this market", singleLine = false, testTag = "lab_idea")
        Small("This text goes to the selected model with the reserved feedback request. No extra call.")
        FotButton("Send with feedback", onClick = { send(LabSuggestion(LabBranch.AI_TEXT, text.trim())) },
            enabled = text.isNotBlank() && !sending, size = FotButtonSize.SMALL, testTag = "lab_idea_send")
    }
}

// ------------------------------------------------------------------ hypotheses

/** The claims under each other as they came from each other. A tap opens what decides about one. */
@Composable
internal fun LabClaims(m: ResearchMission, searches: List<SavedSearch>) {
    val read by produceState<List<LabClaim>?>(null, m, searches) { value = withContext(Dispatchers.Default) { LabView.claims(HypothesisGraph.of(m, searches)) } }
    var open by remember(m.id) { mutableStateOf<String?>(null) }
    val t = FotTheme.tokens
    val claims = read ?: return LabReading()
    Small("${claims.size} claims. Each one names what would make it false before it is tested, and a refuted one stays.")
    claims.forEach { (h, depth) ->
        val color = h.status.color()
        Column(
            Modifier.fillMaxWidth().padding(start = t.space.space4 * minOf(depth, DEEPEST)).drawBehind { drawLine(color, Offset(0f, 0f), Offset(0f, size.height), t.space.space1.toPx()) }
                .clickable(role = Role.Button, onClickLabel = if (open == h.id) "Close" else "Open") { open = if (open == h.id) null else h.id }
                .heightIn(min = t.space.touchTarget).padding(start = t.space.space3).testTag("lab_claim_${h.id}"),
            verticalArrangement = Arrangement.Center,
        ) {
            FotText(h.claim, style = t.type.body, maxLines = if (open == h.id) Int.MAX_VALUE else 2)
            Small(h.status.label, color)
            if (open == h.id) ClaimDetails(h)
        }
    }
}

@Composable
private fun ClaimDetails(h: Hypothesis) {
    val secondary = FotTheme.tokens.colors.textSecondary
    Small("Why: ${h.rationale}", secondary)
    Small("False when: ${h.falsification}", secondary)
    Small("Decided by: ${h.split}", secondary)
    if (h.features.isNotEmpty()) Small("Reads: ${h.features.joinToString("; ")}", secondary)
    if (h.prerequisites.isNotEmpty()) Small("Needs: ${h.prerequisites.joinToString("; ")}", secondary)
    if (h.parents.size > 1) Small("Made from: ${h.parents.joinToString()}", secondary)
    h.evidence.forEach { Small("For it: $it", secondary) }
    h.failures.forEach { Small("Against it: $it", secondary) }
    if (h.uncertainty.isNotEmpty()) Small(h.uncertainty)
}

@Composable
private fun HypothesisStatus.color(): Color = when (this) {
    HypothesisStatus.OPEN -> FotTheme.tokens.colors.textMuted
    HypothesisStatus.SUPPORTED -> FotTheme.tokens.colors.accent
    HypothesisStatus.REFUTED -> FotTheme.tokens.colors.negative
    HypothesisStatus.UNDECIDED -> FotTheme.tokens.colors.warning
    HypothesisStatus.CONFIRMED -> FotTheme.tokens.colors.positive
}

// ------------------------------------------------------------------ strategies

/** Every try of a search as one point, and the way that led to the chosen one. */
@Composable
internal fun LabStrategies(m: ResearchMission, searches: List<SavedSearch>, now: LiveSearch?) {
    val t = FotTheme.tokens
    now?.let { SearchNow(it) }
    if (searches.isEmpty()) {
        if (now == null) Empty("No search yet", if (m.budget.searchTrials == 0) "The budget of this mission allows no search." else "Every strategy that is tried shows here, also the bad ones.")
        return
    }
    searches.forEach { search ->
        if (m.tournament) {
            TournamentBoard(m, search)
            return@forEach
        }
        val trials = search.trials
        var chosen by remember(m.id, search.round) { mutableStateOf<Int?>(null) }
        val kinds = remember(trials) { LabView.kinds(trials) }
        val shown = trials.firstOrNull { it.number == chosen } ?: kinds.firstOrNull() ?: return@forEach
        val line = remember(trials, shown.number) { LabView.ancestors(trials, shown.number) }
        FotText("Search ${search.round}: ${trials.size} strategies", style = t.type.label, color = t.colors.textSecondary)
        LineageChart(trials, shown.number, line) { chosen = it }
        Small("Left to right is the order of the search. Higher is a steadier gain in the first part of the bars. A ring was tried on the later part too. Tap a point.")
        TrialDetails(shown, line, trials)
        FotText("Best of each kind", style = t.type.label, color = t.colors.textSecondary)
        kinds.take(KINDS).forEach { k ->
            Row(Modifier.fillMaxWidth().heightIn(min = t.space.touchTarget).clickable(role = Role.Button, onClickLabel = "Show how it was made") { chosen = k.number }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space3)) {
                Small(k.dna.summary(), if (k.number == shown.number) t.colors.textPrimary else t.colors.textSecondary, Modifier.weight(1f), 2)
                k.score?.let { s -> Small("${LabView.signed(s.meanR)} R · ${s.trades}", if (s.meanR > 0) t.colors.positive else t.colors.negative) }
            }
        }
    }
}

@Composable
private fun TournamentBoard(m: ResearchMission, search: SavedSearch) {
    val t = FotTheme.tokens
    val trials = search.trials
    FotText("Strategy tournament · ${trials.size} tried", style = t.type.label, modifier = Modifier.testTag("lab_tournament"))
    if (search.end != SearchEnd.BUDGET) {
        Small("Incomplete tournament. No ranking or nominations.")
        return
    }
    val contexts = remember(trials) { listOf(StrategyTournament.OVERALL) + StrategyTournament.contexts(trials) }
    var context by remember(search.missionId) { mutableStateOf(StrategyTournament.OVERALL) }
    val review = TournamentReview.VERSION in m.baseline?.code.orEmpty()
    val table = remember(trials, context, review) { StrategyTournament.table(trials, context, review) }
    val overall = context == StrategyTournament.OVERALL
    val skipped = remember(table, m.budget.maxCandidates) {
        if (overall && review) TournamentReview.select(table, m.budget.maxCandidates, search.memory).skipped else emptyMap()
    }
    var excluded by remember(context, search.missionId) { mutableStateOf(false) }
    var page by remember(context, excluded, search.missionId) { mutableStateOf(0) }
    var selected by remember(context, excluded, page, search.missionId) { mutableStateOf<Int?>(null) }
    Small(StrategyTournament.POLICY)
    if (review && overall) {
        Small(TournamentReview.POLICY, modifier = Modifier.testTag("tournament_review"))
        Small("${table.adjusted.values.count { it <= 0.05 }} passed the approximate Holm screen · ${skipped.size} rules skipped during nomination.")
        search.memory?.let { memory ->
            Small(memory.overview(), modifier = Modifier.testTag("tournament_memory"))
            memory.comparison(table)?.let { Small(it, t.colors.textPrimary) }
        }
        m.candidates.forEach { Small(TournamentReview.checks(it)) }
    }
    QuantActionRow {
        contexts.forEach { name ->
            FotFilterChip(name, context == name, { context = name }, testTag = "tournament_$name")
        }
    }
    if (context != StrategyTournament.OVERALL)
        Small("Existing trades only. Sessions use local entry hours and may overlap. Regimes use the previous bar. Only the overall table nominates rules.")
    Small("First / later · ${StrategyTournament.LIMIT - trials.size} skipped for missing inputs.")
    QuantActionRow {
        FotFilterChip("Ranked · ${table.ranked.size}", !excluded, { excluded = false }, testTag = "tournament_ranked")
        FotFilterChip("Excluded · ${table.excluded.size}", excluded, { excluded = true }, testTag = "tournament_excluded")
    }
    val size = if (excluded) table.excluded.size else table.ranked.size
    if (size == 0) Small(if (excluded) "No exclusions." else "No qualifying rule in this group.")
    val start = page * 8
    for (i in start until minOf(start + 8, size)) {
        val row = if (excluded) table.excluded[i].first else table.ranked[i]
        val trial = row.trial
        val title = if (excluded) "${table.excluded[i].second} · ${StrategyTournament.label(trial)}" else "${i + 1}. ${table.summary(row)}"
        Column(Modifier.fillMaxWidth().heightIn(min = t.space.touchTarget).clickable(role = Role.Button, onClickLabel = "Show rule and scores") {
            selected = if (selected == trial.number) null else trial.number
        }) {
            Small(title, t.colors.textPrimary)
            if (context == StrategyTournament.OVERALL && trial.number in search.chosen) Small("Nominated for full tests · #${trial.number}", t.colors.info)
            skipped[trial.number]?.let { Small(it) }
            if (selected == trial.number) {
                search.memory?.views?.get(context)?.get(trial.number)?.let { Small("Earlier windows · ${it.text()}") }
                Small("Trial #${trial.number} · ${trial.dna.summary()}")
                for ((name, score) in listOf("First" to row.first, "Later" to row.later)) {
                    Small("$name · " + if (score == null) "no result" else
                        "${score.trades} trades · mean ${LabView.signed(score.meanR, 3)} R · robust t ${LabView.signed(score.robust, 3)} · drawdown ${LabView.signed(score.drawdownR, 2)} R")
                }
            }
        }
    }
    if (size > 8) QuantActionRow {
        if (page > 0) FotButton("Previous", { page-- }, variant = FotButtonVariant.GHOST)
        if (start + 8 < size) FotButton("Next", { page++ }, variant = FotButtonVariant.GHOST)
    }
}

@Composable
private fun TrialDetails(x: DnaTrial, line: Set<Int>, trials: List<DnaTrial>) {
    val secondary = FotTheme.tokens.colors.textSecondary
    Column(Modifier.fillMaxWidth().testTag("lab_trial"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
        FotText("${x.number}. ${x.dna.summary()}", style = FotTheme.tokens.type.body)
        Small("${x.method.label}." + (if (x.origin.isEmpty()) "" else " ${x.origin}.") + if (line.size > 1) " Made from ${line.drop(1).sorted().joinToString()} of ${trials.size}." else " A beginning of its own.", secondary)
        val s = x.score
        if (s == null) Small("It could not be tested on these bars.", secondary)
        else Small("First part: ${s.trades} trades, ${LabView.signed(s.meanR, 3)} R for each, ${LabView.signed(s.t, 1)} standard errors above zero, largest fall ${LabView.signed(-abs(s.drawdownR), 1)} R", secondary)
        x.later?.let { l -> Small("Later part: ${l.trades} trades, ${LabView.signed(l.meanR, 3)} R for each", if (l.meanR > 0) FotTheme.tokens.colors.positive else FotTheme.tokens.colors.negative) }
    }
}

@Composable
private fun LineageChart(trials: List<DnaTrial>, chosen: Int, line: Set<Int>, onChoose: (Int) -> Unit) {
    val t = FotTheme.tokens
    val points = remember(trials) { trials.filter { it.score != null } }
    if (points.isEmpty()) return
    val best = remember(points) { points.maxOf { it.score!!.t } }
    val high = maxOf(best, 1.0)
    val low = remember(points) { minOf(points.minOf { it.score!!.t }, -1.0) }
    val last = remember(trials) { maxOf(trials.maxOf { it.number }, 2) }
    val byNumber = remember(points) { points.associateBy { it.number } }
    val edges = remember(byNumber, line) {
        line.mapNotNull(byNumber::get).flatMap { child ->
            child.parents.mapNotNull(byNumber::get).map { parent -> parent to child }
        }
    }
    fun x(n: Int, wide: Float) = wide * (0.02f + 0.96f * (n - 1) / (last - 1))
    fun y(v: Double, tall: Float) = tall * (0.06f + 0.88f * ((high - v) / (high - low)).toFloat())
    Canvas(Modifier.fillMaxWidth().height(t.space.touchTarget * CHART_ROWS).semantics { contentDescription = "${points.size} tested strategies, highest t score ${LabView.signed(best, 1)}. Selected strategy $chosen." }
        .testTag("lab_lineage").pointerInput(points) {
            detectTapGestures { at -> points.minByOrNull { p -> val dx = x(p.number, size.width.toFloat()) - at.x; val dy = y(p.score!!.t, size.height.toFloat()) - at.y; dx * dx + dy * dy }?.let { onChoose(it.number) } }
        }) {
        val dot = t.space.space1.toPx()
        drawLine(t.colors.borderControl, Offset(0f, y(0.0, size.height)), Offset(size.width, y(0.0, size.height)), 1f)
        fun at(p: DnaTrial) = Offset(x(p.number, size.width), y(p.score!!.t, size.height))
        for ((parent, child) in edges) drawLine(t.colors.accent, at(parent), at(child), t.fx.size.beam.toPx())
        for (p in points) {
            if (p.number == chosen) drawCircle(t.colors.info, dot * 3.5f, at(p), style = Stroke(t.fx.size.beam.toPx()))
            drawCircle(if (p.number in line) t.colors.accent else if (p.kept) t.colors.textPrimary else t.colors.textMuted.copy(alpha = 0.5f), if (p.number == chosen) dot * 2 else dot, at(p))
            p.later?.let { drawCircle(if (it.meanR > 0) t.colors.positive else t.colors.negative, dot * 2.5f, at(p), style = Stroke(t.fx.size.beam.toPx())) }
        }
    }
}

// ------------------------------------------------------------------ windows

/** The walk-forward windows of the rule that is tested. The bars of a rule that is done are in the comparison. */
@Composable
internal fun LabWindows(controller: AutonomousController, m: ResearchMission, choose: (LabSection) -> Unit) {
    val t = FotTheme.tokens
    val scene = LabView.sceneOf(m, controller.research.scene)
    val windows = scene?.let { it.windows + listOfNotNull(it.window) }.orEmpty()
    m.budget.timing?.let { timing ->
        FotText(timing.description, style = t.type.label, modifier = Modifier.testTag("lab_custom_timing"))
        m.data?.takeIf { it.developmentBars > 0 }?.let {
            Small("${timing.windows(it.developmentBars)} planned windows · lengths before safety gaps")
        }
    }
    m.goal.fromMs?.let { start -> m.goal.toMs?.let { end -> Small("${replayUtc(start)} – ${replayUtc(end)}") } }
    m.data?.takeIf { it.developmentBars > 0 }?.let { data ->
        Column(Modifier.fillMaxWidth().testTag("lab_data_split"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
            val total = data.developmentBars.toLong() + data.holdoutBars
            FotText("Development · ${data.developmentBars} bars", style = t.type.label)
            Small("${day(data.fromMs)} – ${day(data.developmentToMs)}")
            Canvas(Modifier.fillMaxWidth().height(t.space.space3)) {
                drawRect(t.colors.borderControl)
                drawRect(t.colors.accent, size = Size(size.width * data.developmentBars / total, size.height))
            }
            if (data.holdoutBars > 0) Small("Final holdout · ${data.holdoutBars} bars · ${day(data.holdoutFromMs)} – ${day(data.lastMs)}")
            if (data.holdoutProblem.isNotBlank()) Small(data.holdoutProblem)
        }
    }
    m.levelRun?.let {
        LevelWindows(m, it)
        FotButton(m.words("Compare & replay", "بەراورد و دووبارەبینینەوە"), { choose(LabSection.COMPARE) }, size = FotButtonSize.SMALL, testTag = "lab_window_compare")
        return
    }
    if (m.candidates.any { it.state == CandidateState.TESTED }) {
        FotButton("Compare tested rules", { choose(LabSection.COMPARE) }, size = FotButtonSize.SMALL, testTag = "lab_window_compare")
    }
    if (windows.isEmpty()) {
        if (m.state != MissionState.COMPLETE) Empty("No test window is open", "Training and test periods appear here as the rule runs.")
        return
    }
    val tested = windows.filter { it.phase == WindowPhase.TESTED && it.result != null }
    if (tested.isNotEmpty()) {
        FotText("${tested.count { it.result!! > 0 }} of ${tested.size} tested windows gained", style = t.type.label)
    }
    val from = windows.minOf { it.trainFromMs }
    val to = maxOf(windows.maxOf { it.testToMs }, from + 1)
    windows.forEach { WindowRow(it, from, to) }
    Row(horizontalArrangement = Arrangement.spacedBy(t.space.space4)) { Small("Learning", t.colors.textSecondary); Small("Test", t.colors.accent); Small("The space between is the gap.") }
}

@Composable
private fun WindowRow(w: LiveWindow, from: Long, to: Long) {
    val t = FotTheme.tokens
    val result = w.result
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }.testTag("lab_window_${w.number}"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        Row {
            Small("Window ${w.number} of ${w.count} · ${w.phase.label}", t.colors.textSecondary, Modifier.weight(1f))
            result?.let { Small("${LabView.signed(it)} ${w.unit}", if (it > 0) t.colors.positive else t.colors.negative) }
        }
        Small("Train ${day(w.trainFromMs)} – ${day(w.trainToMs)} · Test ${day(w.testFromMs)} – ${day(w.testToMs)}")
        Canvas(Modifier.fillMaxWidth().height(t.space.space3)) {
            fun x(ms: Long) = size.width * ((ms - from) / (to - from).toDouble()).toFloat()
            fun part(a: Long, b: Long, color: Color, hollow: Boolean) = if (hollow) drawRect(color, Offset(x(a), 1f), Size((x(b) - x(a)).coerceAtLeast(2f), size.height - 2f), style = Stroke(1f)) else drawRect(color, Offset(x(a), 0f), Size((x(b) - x(a)).coerceAtLeast(2f), size.height))
            part(w.trainFromMs, w.trainToMs, t.colors.textMuted, hollow = false)
            part(w.testFromMs, w.testToMs, if (result == null) t.colors.accent else if (result > 0) t.colors.positive else t.colors.negative, hollow = w.phase != WindowPhase.TESTED)
        }
    }
}

/** Kept on the Now tab after the live scene has disappeared, including after process death. */
@Composable
private fun LabOutcome(m: ResearchMission, choose: (LabSection) -> Unit) {
    val t = FotTheme.tokens
    val summary = remember(m) { LabView.tally(m) }
    val holdout = m.holdout
    val result = com.fot.core.p23.qx.mission.MissionReport.conclusion(m)
    FotText(result, style = t.type.body, modifier = Modifier.testTag("lab_result"))
    if (holdout != null) {
        FotKeyValueRow("Final test · rule ${holdout.candidate}", holdout.outcome.label)
        holdout.netReturnPct?.let { FotKeyValueRow("After assumed costs", "${LabView.signed(it)} %") }
        holdout.baselineReturnPct?.let { FotKeyValueRow("Baseline", "${LabView.signed(it)} %") }
        Small(holdout.reason)
    } else {
        Small(m.data?.holdoutProblem?.takeIf { it.isNotBlank() } ?: "No final test was run.")
    }
    QuantActionRow {
        if (summary.tested > 0) FotButton("Compare & replay", { choose(LabSection.COMPARE) }, size = FotButtonSize.SMALL, testTag = "lab_compare_results")
        FotButton("Library", { choose(LabSection.LIBRARY) }, size = FotButtonSize.SMALL, variant = FotButtonVariant.SECONDARY, testTag = "lab_open_library")
        FotButton("Lessons", { choose(LabSection.LEARNING) }, size = FotButtonSize.SMALL, variant = FotButtonVariant.SECONDARY, testTag = "lab_lessons")
    }
    FotText("Development · ${summary.tested} rules tested", style = t.type.label)
    if (summary.tested > 0) {
        val description = "${summary.passed} passed · ${summary.rejected} failed · ${summary.undecided} undecided"
        Canvas(Modifier.fillMaxWidth().height(t.space.space3).semantics { contentDescription = description }) {
            val scale = size.width / summary.tested
            val pass = scale * summary.passed
            val fail = scale * summary.rejected
            drawRect(t.colors.borderControl)
            drawRect(t.colors.positive, size = Size(pass, size.height))
            drawRect(t.colors.negative, topLeft = Offset(pass, 0f), size = Size(fail, size.height))
        }
        Small(description)
    }
    if (summary.left > 0) Small("${summary.left} rules without a completed test.")
    FotKeyValueRow("Search trials", "${m.searches.sumOf { it.trials }} / ${m.budget.searchTrials}")
    FotKeyValueRow("Model requests", "${m.aiRequests} / ${m.budget.aiProposals}")
}

// ------------------------------------------------------------------ comparison

/** All figures come from the stored decision. Viewing this section never opens the holdout. */
@Composable
private fun FinalComparison(m: ResearchMission) {
    val t = FotTheme.tokens
    val result = m.holdout
    val selected = m.selectedRule
    Column(Modifier.fillMaxWidth().testTag("lab_final_comparison"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        FotText("Final test", style = t.type.label)
        if (m.state == MissionState.COMPLETE) FotText(MissionReport.conclusion(m), style = t.type.body)
        else if (result == null) Small("Waiting for the development checks to finish.")
        if (selected != null && (result != null || m.state == MissionState.COMPLETE)) {
            Small("Rule ${selected.number} · ${selected.draft.recipe.summary()}", t.colors.textSecondary)
            if (m.accepted.size > 1 && selected.bootstrapFloor != null)
                Small("Of ${m.accepted.size} passing rules, the highest fifth percentile of resampled totals wins. Ties go to the lower rule number.")
        }
        if (result == null) {
            m.data?.holdoutProblem?.takeIf { it.isNotBlank() }?.let { Small(it) }
        } else {
            FotKeyValueRow("Rule ${result.candidate}", result.outcome.label, mono = false)
            Small("${result.instrument} · ${day(result.fromMs)} – ${day(result.toMs)}")
            if (result.outcome != HoldoutOutcome.OPENED) {
                FotKeyValueRow("Closed trades", result.trades.toString())
                ReturnBars(listOf("Rule after costs" to result.netReturnPct, "Simple trend rule" to result.baselineReturnPct, "Holding" to result.holdReturnPct))
                if (result.reason.isNotBlank()) Small(result.reason, t.colors.textSecondary)
            }
        }
    }
}

/** What every rule is compared with, and the tested rules window by window on the same bars. */
@Composable
internal fun LabCompare(controller: AutonomousController, m: ResearchMission, replay: (String) -> Unit) {
    val t = FotTheme.tokens
    FinalComparison(m)
    m.baseline?.let { b ->
        FotText("Frozen before the first study, on all development bars", style = t.type.label, color = t.colors.textSecondary)
        b.benchmarks.forEach { x -> FotKeyValueRow(x.name, x.netReturnPct?.let { "${LabView.signed(it, 1)} %" }.orEmpty().ifEmpty { x.problem.ifEmpty { "No result" } } + (x.maxDrawdownPct?.let { ", largest fall ${LabView.signed(-abs(it), 1)} %" } ?: "") + ", ${x.trades} trades") }
        Small("Hash ${b.hash.take(16)}")
    }
    val tested = m.candidates.filter { it.state == CandidateState.TESTED }
    if (tested.isEmpty()) return Empty("No rule is tested yet", "A tested rule shows here next to the simple trend rule and to holding, in the same windows.")
    tested.forEach { c ->
        FotText("Rule ${c.number}: ${c.draft.recipe.summary()}", style = t.type.body)
        FotKeyValueRow("Development verdict", c.verdict.ifBlank { "Pending" }, mono = false)
        c.bootstrapFloor?.let { FotKeyValueRow("Bootstrap 5th percentile", LabView.signed(it, 4)) }
        c.why.firstOrNull()?.let { Small(it) }
        FotKeyValueRow("In its test windows", listOfNotNull("${c.trades} trades", c.expectancyR?.let { "${LabView.signed(it, 3)} R per trade" }).joinToString())
        c.netReturnPct?.let { FotKeyValueRow("Full development period", "${LabView.signed(it, 1)} %") }
        c.planId?.let { id ->
            if (m.state == com.fot.core.p23.qx.mission.MissionState.COMPLETE && !controller.missionRunning)
                FotButton("Replay candles", onClick = { replay(id) }, size = FotButtonSize.SMALL, testTag = "lab_play_${c.number}")
            RunReplaySection(controller, id) { }
        }
    }
}

// ------------------------------------------------------------------ rejected

@Composable
internal fun LabRejected(m: ResearchMission, searches: List<SavedSearch>) {
    val t = FotTheme.tokens
    val list = remember(m, searches) { LabView.rejected(m, searches) }
    if (list.isEmpty()) return Empty("Nothing was rejected yet", "Rules that fail stay here with the reason, so that the same idea is not tested again without one.")
    list.forEach { r ->
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }.testTag("lab_rejected_${r.id}"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
            FotText(r.claim, style = t.type.body)
            Small(r.why, t.colors.textSecondary)
            if (r.again.isNotEmpty()) Small("Worth another test when ${r.again}.")
        }
    }
}

// ------------------------------------------------------------------ evidence

@Composable
internal fun LabEvidence(controller: AutonomousController, m: ResearchMission) {
    if (m.evidence.isEmpty()) Empty("No evidence yet", "What the studies find shows here with its form, its formula and its places on the chart.") else Findings(controller, m) { }
    if (!controller.missionRunning) SaveMission(controller, m, "lab")
}

// ------------------------------------------------------------------ resources

@Composable
internal fun LabResources(controller: AutonomousController, m: ResearchMission, searches: List<SavedSearch>) {
    class Load(val stored: Long, val phone: PhoneState?, val used: Long, val most: Long, val saved: Long?)
    val load by produceState<Load?>(null, m.id) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                val r = Runtime.getRuntime()
                Load(controller.storedResearch.bytes(), runCatching { controller.power.phone() }.getOrNull(), r.totalMemory() - r.freeMemory(), r.maxMemory(), controller.missionSavedAtMs(m.id))
            }
            delay(LOOK_EVERY_MS)
        }
    }
    val l = load ?: return
    val tried = m.levelRun?.usedTrials ?: maxOf(searches.sumOf { it.trials.size }, LabView.searching(m, controller.research.scene, controller.missionRunning)?.let { s -> searches.filter { it.round != s.round }.sumOf { it.trials.size } + s.tried } ?: 0)
    LabView.counters(m, tried, l.stored, l.phone, l.used, l.most, controller.research.events.dropped.first).forEach { c ->
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
            FotKeyValueRow(c.name, c.text, mono = false)
            c.part?.let { FotMeter(it, tone = if (it >= NEARLY_ALL) FotTone.WARNING else FotTone.PRIMARY) }
        }
    }
    l.saved?.let { FotKeyValueRow("Last checkpoint", clock(it), mono = false) }
    if (m.levelRun == null) Small("Every step and every tested rule is saved at once, and a search every few tries. After a stop the mission goes on from there with the same results.")
    else Small("Selections and tested windows are saved separately. An interrupted final evaluation remains reserved.")
}

private fun clock(ms: Long): String = CLOCK.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
private fun day(ms: Long): String = MissionSource.day(ms).toString()
private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

private const val TRADES = 12
private const val NOTES = 12
private const val KINDS = 8
/** Bars before and after a trade that the chart shows with it. */
private const val AROUND = 30L
private const val DEEPEST = 4
private const val CHART_ROWS = 3
private const val LOOK_EVERY_MS = 3_000L
private const val NEARLY_ALL = 0.9f

/** Summarize only the persisted development checks. Never open the reserved dataset here. */
@Composable
internal fun LabLearning(m: ResearchMission, choose: (LabSection) -> Unit) {
    DevelopmentLessons.usedBy(m)?.let { summary ->
        FotText("Earlier checks used in the AI proposal request", style = FotTheme.tokens.type.label)
        Small(summary, modifier = Modifier.testTag("lab_prior_checks"))
    }
    FotButton("View strategy library", { choose(LabSection.LIBRARY) }, size = FotButtonSize.COMPACT,
        variant = FotButtonVariant.SECONDARY, testTag = "lab_learning_library")
    val tested = m.candidates.filter { it.state == CandidateState.TESTED }
    val parents = tested.associateBy { it.number }
    val revisions = tested.filter { it.refines != null }
    FotKeyValueRow("Development rules", tested.size.toString())
    FotKeyValueRow("Retests with a parent", revisions.size.toString())
    Small("These are development results. Only the separate final test can confirm a rule.")
    val failures = tested.mapNotNull { it.critique }
        .flatMap { (listOf(it.cause) + it.also).distinct() }
        .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
    if (failures.isEmpty()) Small("No failed checks recorded yet.")
    for ((cause, count) in failures) {
        FotKeyValueRow(cause.label, count.toString())
        Small(cause.lesson + " Retest when " + cause.retestWhen + ".")
    }
    for (child in revisions) {
        val parent = parents[child.refines ?: continue] ?: continue
        FotKeyValueRow("Rule ${parent.number} → ${child.number}", "${parent.verdict} → ${child.verdict}")
        val before = parent.expectancyR
        val after = child.expectancyR
        if (before != null && after != null) {
            Small("R per trade: ${LabView.signed(before, 3)} → ${LabView.signed(after, 3)} (${parent.trades} → ${child.trades} trades).")
        }
        Small(child.draft.recipe.summary())
    }
}
