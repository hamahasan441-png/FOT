package com.fot.feature.autonomous

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.omega.ai.AiModelRef
import com.fot.core.p23.qx.WalkForwardTiming
import com.fot.core.p23.qx.chat.ChatMessage
import com.fot.core.p23.qx.chat.ChatLanguage
import com.fot.core.p23.qx.mission.levels.LevelRequest
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionForm
import com.fot.core.p23.qx.mission.MissionRunner
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.StrategyTournament
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/** A dataset that a mission can use, as the form shows it. */
internal data class MissionSource(val id: String, val market: String, val timeframe: String, val minutes: Int, val name: String, val bars: Long, val fromMs: Long, val toMs: Long,
    val synthetic: Boolean = false, val provenance: String = "") {
    val firstDay: LocalDate get() = day(fromMs)
    val lastDay: LocalDate get() = day(toMs)

    companion object {
        fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

        /** Null for a dataset without bars. */
        fun of(m: DatasetManifest): MissionSource? = m.resolution.timeframe?.let {
            MissionSource(m.datasetId, m.instrument, it.label, it.minutes, "${m.from} · ${m.venue}", m.recordCount, m.timeRangeUtc.firstEventMs, m.timeRangeUtc.lastEventMs,
                m.isSynthetic, "${m.instrumentType.label} · ${m.licence.label} · ${m.volumeSemantics.label} · ${m.qualityReport.gapCount} gaps · ${m.fingerprint}")
        }
    }
}

/** What the owner has chosen until now. Every choice that no longer fits another one is taken back. */
@Stable
internal class MissionDraft(sources: List<MissionSource>) {
    private var sources: List<MissionSource> by mutableStateOf(sorted(sources))
    var source: MissionSource? by mutableStateOf(null)
        private set
    var firstDay: String by mutableStateOf("")
    var lastDay: String by mutableStateOf("")
    var firstTime by mutableStateOf("00:00")
    var lastTime by mutableStateOf("23:59")
    var idea: String by mutableStateOf("")

    val markets: List<String> get() = sources.map { it.market }.distinct()
    val timeframes: List<MissionSource> get() = sources.filter { it.market == source?.market }.distinctBy { it.timeframe }
    /** Datasets with the same market and timeframe. More than one is a choice between sources. */
    val same: List<MissionSource> get() = sources.filter { it.market == source?.market && it.timeframe == source?.timeframe }

    /** The catalog changed. What the owner wrote stays; only a dataset that is gone is taken back. */
    fun offer(next: List<MissionSource>) {
        sources = sorted(next)
        if (source != null && next.none { it.id == source?.id }) choose(null)
    }

    /** Null lets FOT look for the data that the text asks for. */
    fun chooseMarket(market: String?) = choose(if (market == null) null else sources.filter { it.market == market }.let { of -> of.firstOrNull { it.timeframe == source?.timeframe } ?: of.maxByOrNull { it.bars } })

    fun choose(next: MissionSource?) {
        source = next
        firstTime = "00:00"
        lastTime = "23:59"
        firstDay = next?.firstDay?.toString().orEmpty()
        lastDay = next?.lastDay?.toString().orEmpty()
    }

    /** The last [days] days of the data, or all of them. */
    fun period(days: Long?) {
        val s = source ?: return
        firstTime = "00:00"
        lastTime = "23:59"
        lastDay = s.lastDay.toString()
        firstDay = (if (days == null) s.firstDay else maxOf(s.firstDay, s.lastDay.minusDays(days - 1))).toString()
    }

    fun shows(days: Long?): Boolean = firstTime == "00:00" && lastTime == "23:59" && source?.let { s -> lastDay == s.lastDay.toString() && firstDay == (if (days == null) s.firstDay else maxOf(s.firstDay, s.lastDay.minusDays(days - 1))).toString() } == true

    val firstProblem: String? get() = source?.let { if (read(firstDay) == null) DATE else null }
    val lastProblem: String? get() = source?.let { s -> val to = read(lastDay); val from = read(firstDay); if (to == null) DATE else if (from != null && from > to) "This is before the first day." else null }

    /** Days of data between the two dates, or null while they cannot be read. */
    val days: Long? get() {
        val s = source ?: return null
        val from = maxOf(read(firstDay) ?: return null, s.firstDay)
        val to = minOf(read(lastDay) ?: return null, s.lastDay)
        return (to.toEpochDay() - from.toEpochDay() + 1).takeIf { it > 0 }
    }

    val fromMs get() = utcMinute(firstDay, firstTime)
    val toMs get() = utcMinute(lastDay, lastTime)?.plus(59_999L)

    val timeProblem: String? get() {
        val s = source ?: return null
        if (firstProblem != null || lastProblem != null) return null
        val from = fromMs ?: return "Write a start time like 09:30."
        val to = toMs ?: return "Write an end time like 17:00."
        if (from > to) return "The end time is before the start."
        if (to < s.fromMs || from > s.toMs) return "Choose a time range that overlaps this dataset."
        return null
    }

    val ready: Boolean get() = if (source == null) idea.isNotBlank() else days != null && timeProblem == null

    /** Gaps and existing reservations can reduce this upper bound. Only the engine knows the actual count. */
    fun maximumDevelopmentBars(reserve: Int): Long? {
        val s = source ?: return null
        if (!ready || s.minutes <= 0) return null
        val from = maxOf(fromMs ?: return null, s.fromMs)
        val to = minOf(toMs ?: return null, s.toMs)
        val span = (to - from) * (100 - reserve) / 100
        return minOf(s.bars, span / (s.minutes * 60_000L) + 1)
    }

    /** The last selected minute is inclusive. */
    fun form(budget: MissionBudget, model: String): MissionForm? {
        val s = source ?: return null
        if (!ready) return null
        return MissionForm(s.id, fromMs ?: return null, toMs ?: return null, idea, budget, model)
    }

    companion object {
        private const val DATE = "Write a day like 2025-01-31."

        fun utcMinute(day: String, time: String): Long? {
            val date = read(day) ?: return null
            val clock = time.trim()
            if (clock.length != 5) return null
            val minute = try { LocalTime.parse(clock) } catch (_: DateTimeParseException) { return null }
            return date.atTime(minute).toInstant(ZoneOffset.UTC).toEpochMilli()
        }

        /** Keeps the choices when Android ends the app in the background. A dataset that is gone by then is not chosen again. */
        fun saver(sources: List<MissionSource>): Saver<MissionDraft, Any> = listSaver(
            save = { listOf(it.source?.id.orEmpty(), it.firstDay, it.lastDay, it.idea, it.firstTime, it.lastTime) },
            restore = { saved ->
                val (id, first, last, idea) = saved
                MissionDraft(sources).apply {
                    this.idea = idea
                    sources.firstOrNull { it.id == id }?.let {
                        choose(it)
                        firstDay = first
                        lastDay = last
                        firstTime = saved.getOrNull(4) ?: "00:00"
                        lastTime = saved.getOrNull(5) ?: "23:59"
                    }
                }
            },
        )
        private fun sorted(all: List<MissionSource>) = all.sortedWith(compareBy({ it.market }, { it.minutes }, { it.name }))
        private fun read(text: String): LocalDate? = try { LocalDate.parse(text.trim()).takeIf { it.year in 1..9999 } } catch (_: DateTimeParseException) { null }
    }
}

/**
 * A new mission. With a chosen market the owner sets the exact bars and the idea may stay empty; without one the text says
 * what to look for and FOT looks for the data.
 */
@Composable
internal fun NewMission(controller: AutonomousController, ask: MissionModel, proposal: ChatMessage? = null, onStarted: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val context = LocalContext.current.applicationContext
    val original = proposal?.actions?.firstOrNull()?.argument.orEmpty()
    val goal = remember(original) { ResearchGoal.parse(original) }
    val kurdish = ChatLanguage.of(original) == ChatLanguage.KURDISH
    val enabled = controller.power.rules.levelStudies
    var useLevels by rememberSaveable { mutableStateOf(enabled && LevelRequest.suggested(goal)) }
    val levels = useLevels && enabled
    val editor = rememberSaveable(saver = LevelDraft.saver) { LevelDraft() }
    val requestId = rememberSaveable(proposal?.id) { proposal?.researchId() ?: java.util.UUID.randomUUID().toString() }
    val all = remember(controller.revision, enabled) { controller.missionSources(includeLevelFixtures = enabled) }
    val sources = remember(all, levels) { if (levels) all.filter { LevelRequest.isGold(it.market) && it.minutes == 5 } else all.filterNot { it.synthetic } }
    val draft = rememberSaveable(saver = MissionDraft.saver(sources)) {
        MissionDraft(sources).apply {
            idea = original
            if (levels) selectLevels(sources, System.currentTimeMillis())
            else if (proposal != null && goal.symbols.isNotEmpty()) {
                val match = sources.filter { goal.matches(it.market) && (goal.timeframe == null || goal.timeframe?.minutes == it.minutes) }
                if (match.size == 1) { choose(match.single()); period(goal.days?.toLong()) }
            }
        }
    }
    LaunchedEffect(sources) { draft.offer(sources) }
    var rules by rememberSaveable { mutableIntStateOf(if (proposal == null) 6 else controller.chat.settings.rules) }
    // The profile of the owner is only where the form starts.
    var minutes by rememberSaveable { mutableIntStateOf(if (proposal == null) controller.power.rules.profile.minutes else controller.chat.settings.minutes) }
    var trials by rememberSaveable { mutableIntStateOf(controller.power.rules.profile.tries) }
    var reserve by rememberSaveable { mutableIntStateOf(MissionBudget().holdoutPercent) }
    var storage by rememberSaveable { mutableIntStateOf(MissionBudget().maxStorageMb) }
    var requests by rememberSaveable { mutableIntStateOf(0) }
    var fixed by rememberSaveable { mutableStateOf(false) }
    val tournament = !levels && fixed && draft.source != null
    val proposals = if (tournament || levels) 0 else requests
    var model by rememberSaveable { mutableStateOf(controller.chat.settings.model) }
    var usd by rememberSaveable { mutableStateOf("") }
    // Not saved: after a restart the owner agrees to the cost again.
    var consent by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    var custom by rememberSaveable { mutableStateOf(false) }
    var train by rememberSaveable { mutableStateOf("1000") }
    var validation by rememberSaveable { mutableStateOf("400") }
    var test by rememberSaveable { mutableStateOf("200") }
    var later by rememberSaveable { mutableStateOf(false) }
    var startDay by rememberSaveable { mutableStateOf(LocalDate.now(ZoneOffset.UTC).toString()) }
    var startClock by rememberSaveable { mutableStateOf("") }
    val startAt = if (later) MissionDraft.utcMinute(startDay, startClock) else null
    val byCalendar = levels && editor.calendar
    val timing = if (custom && !byCalendar) WalkForwardTiming(train.toIntOrNull() ?: 0, validation.toIntOrNull() ?: 0, test.toIntOrNull() ?: 0) else null
    val required = timing?.let { maxOf(it.minimumBars, MissionRunner.MIN_DEVELOPMENT_BARS.toLong()) }
    val capacity = if (custom) draft.maximumDevelopmentBars(reserve) else null
    val windowProblem = timing?.problem() ?: if (required != null && capacity != null && required > capacity)
        "This range has at most $capacity development bars. These settings require $required. Extend the range or shorten the windows." else null

    if (enabled) QuantActionRow {
        FotFilterChip(if (kurdish) "ئاستی ${levelLtr("XAUUSD M5")}" else "XAUUSD M5 · first approach", levels, {
            useLevels = !levels
            consent = false
            problem = null
            if (useLevels) draft.selectLevels(all, System.currentTimeMillis()) else if (draft.source?.synthetic == true) draft.choose(null)
        }, testTag = "mission_levels")
    }
    MissionDataChoice(draft)
    if (draft.source != null && !levels) QuantActionRow {
        FotFilterChip("Strategy tournament", tournament, { fixed = !fixed; consent = false; problem = null }, testTag = "mission_tournament")
    }
    if (tournament) {
        FotNotice("Compare up to ${StrategyTournament.LIMIT} fixed school configurations on these dates after costs. Missing inputs are skipped. No AI requests or rule changes. See Strategies in the Lab for rankings.", testTag = "mission_tournament_info")
    } else FotTextField(draft.idea, { draft.idea = it.take(ResearchGoal.MAX_TEXT); problem = null }, if (draft.source == null) "What should FOT find out?" else "Your idea (optional)", singleLine = false,
        placeholder = if (draft.source == null) "Research one year of Gold M5 data, discover why support levels break or reverse, and develop a robust strategy." else "Without an idea FOT searches for different kinds of strategies.",
        testTag = "mission_text")

    val levelProblem = if (levels) LevelEditor(controller, draft, editor, MissionBudget(
        rules, minutes, searchTrials = trials, maxStorageMb = storage, holdoutPercent = reserve, timing = timing), kurdish) else null
    if (!byCalendar) {
    Choice("Final holdout (%)", listOf(10, 15, 20, 25, 30, 40, 50), reserve, "mission_holdout") { reserve = it }
    HoldoutPreview(reserve)
    Label("Walk-forward")
    QuantActionRow {
        FotFilterChip("Automatic", !custom, { custom = false }, testTag = "mission_auto_windows")
        FotFilterChip("Custom windows", custom, { custom = true }, testTag = "mission_custom_windows")
    }
    if (timing != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space2)) {
            FotTextField(train, { train = it.take(6) }, "Train", Modifier.weight(1f), testTag = "mission_train")
            FotTextField(validation, { validation = it.take(6) }, "Validate", Modifier.weight(1f), testTag = "mission_validation")
            FotTextField(test, { test = it.take(6) }, "Test", Modifier.weight(1f), testTag = "mission_test_bars")
        }
        if (windowProblem != null) FotNotice(windowProblem, tone = colors.warning, testTag = "mission_window_error")
        else {
            val unit = draft.source?.timeframe?.let { "$it bars" } ?: "bars"
            Text("Lengths in $unit before safety gaps. Each window advances by ${timing.test} bars. At least $required development bars are needed for research with three tests." +
                if (levels) "" else " The rules that FOT tests are fixed, so nothing is learned before a window. Its result is only compared with those bars.",
                style = FotTheme.tokens.type.caption, color = colors.textSecondary, modifier = Modifier.testTag("mission_window_preview"))
            WindowPreview(timing)
        }
    }
    }
    if (!tournament) Choice("Search budget · strategies", listOf(0, 80, 160, 400, 1_000), trials, "mission_trials") { trials = it }
    Choice("Full tests · maximum rules", listOf(1, 3, 6, 12), rules, "mission_rules") { rules = it }
    Choice("Time limit · minutes", listOf(15, 60, 240), minutes, "mission_minutes") { minutes = it }
    Choice("Storage limit · MB", listOf(50, 200, 1_000), storage, "mission_storage") { storage = it }
    if (!tournament && !levels) Choice("AI proposals", listOf(0, 1, 2, 3), proposals, "mission_ai") { requests = it; consent = false }
    if (proposals > 0) {
        FotTextField(model, { model = it.take(200); consent = false }, "Exact model, as in Settings", testTag = "mission_model")
        FotTextField(usd, { usd = it.take(12); consent = false }, "At most, in USD, for all proposals", testTag = "mission_usd")
        FotNotice("FOT sends up to $proposals prompts to ${receivers(model)}, with the key from Settings. Prompts include your idea, study results and matching knowledge. No price series is sent.", tone = colors.warning)
        if (proposals >= 2 && rules >= 3) FotNotice("After the first tests, FOT can use one of these requests to propose a different rule. The model receives rule families, verdicts, trade counts and failed checks. The final holdout stays separate.", tone = colors.warning)
        QuantActionRow { FotFilterChip("I agree to these requests and their cost", consent, { consent = !consent }, testTag = "mission_consent") }
    }
    if (levels) Text(if (kurdish) "سنوور · $minutes خولەک · $storage MB · $trials تاقیکردنەوە · بێ خەرجیی مۆدێل" else
        "Limits · $minutes min · $storage MB · $trials trials · no model cost. Bar memory estimate up to ${((draft.source?.bars ?: 0L).coerceAtMost(1_060_000) * 224 / 1_048_576) + 1} MB plus model and ledger storage.",
        style = FotTheme.tokens.type.caption, color = colors.textSecondary, modifier = Modifier.testTag("level_resources"))
    Label("Start testing and learning")
    QuantActionRow {
        FotFilterChip("Now", !later, { later = false; problem = null }, testTag = "mission_now")
        FotFilterChip("Schedule", later, { later = true; problem = null }, testTag = "mission_later")
    }
    if (later) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space2)) {
            FotTextField(startDay, { startDay = it.take(10); problem = null }, "Date · UTC", Modifier.weight(1f), testTag = "mission_start_day")
            FotTextField(startClock, { startClock = it.take(5); problem = null }, "Time · HH:mm", Modifier.weight(1f), testTag = "mission_start_time")
        }
        val background = if (controller.power.rules.inBackground) "Android may delay background work for power, storage or connectivity."
            else "Background work is off. Keep the app open or reopen it when due."
        Text("One run at or after this UTC time, when the queue is free. $background", style = FotTheme.tokens.type.caption, color = colors.textSecondary)
        if (startAt == null && startClock.isNotBlank()) FotNotice("Use YYYY-MM-DD and HH:mm in UTC.", tone = colors.warning)
    }
    var saving by remember { mutableStateOf(false) }
    FotButton(if (saving) (if (kurdish) "خەریکە پاشەکەوت دەکرێت" else "Saving research…") else if (later) "Schedule research" else if (controller.missionBusy) "Start after the running one" else if (draft.source == null) "Start the mission" else if (kurdish) "تاقیکردنەوە دەست پێ بکە" else "Start Backtest", onClick = {
        // The ledger counts every reservation of this phone, so the limit of a mission starts at the present total.
        val spent = if (proposals > 0) qxBudgetLedger(context).total() else BigDecimal.ZERO
        val limit = usd.trim().toBigDecimalOrNull()
        problem = when {
            later && (startAt == null || startAt <= System.currentTimeMillis()) -> "Choose a future start date and time in UTC."
            proposals > 0 && !consent -> "Agree to the AI requests or set them to 0."
            proposals > 0 && AiModelRef.provider(model).local -> NO_PROPOSALS
            proposals > 0 && AiModelRef.parse(model).let { it == null || !it.provider.checked && controller.chat.settings.price(it)?.valid != true } -> "Choose the AI model and its price in Settings first, or set the proposals to 0."
            proposals > 0 && (limit == null || limit.signum() <= 0) -> "Enter the highest cost in USD, for example 0.50."
            spent == null -> "The record of AI costs cannot be read, so no request can be sent. Set the AI proposals to 0."
            else -> {
                val budget = MissionBudget(rules, minutes, proposals, if (proposals > 0) (spent + limit!!).toPlainString() else "", if (tournament) StrategyTournament.LIMIT else trials, storage, holdoutPercent = reserve, timing = timing)
                val form = draft.form(budget, if (proposals > 0) model else "")?.copy(
                    idea = if (tournament) "" else draft.idea, tournament = tournament,
                    levels = if (levels) editor.request() else null, requestId = requestId, originalGoal = original)
                if (levels && form?.levels == null) "Choose a complete level study and a specific feed."
                else {
                    val text = draft.idea
                    val provider = if (proposals > 0) model else ""
                    saving = true
                    controller.authorize(ask, { runner ->
                        if (form == null) runner.create(text, budget, provider, "", startAt, requestId, original)
                        else runner.create(form, notBeforeMs = startAt)
                    }) { error ->
                        saving = false
                        problem = error
                        if (error == null) onStarted()
                    }
                    null
                }
            }
        }
    }, modifier = Modifier.fillMaxWidth(), enabled = !saving && draft.ready && levelProblem == null && (!levels || draft.source != null) && windowProblem == null && (!later || startAt != null), testTag = "mission_start")
    problem?.let { FotNotice(it, tone = colors.warning, testTag = "mission_problem") }
}

@Composable
private fun WindowPreview(timing: WalkForwardTiming) {
    val t = FotTheme.tokens
    Canvas(Modifier.fillMaxWidth().height(t.space.touchTarget)) {
        val unit = size.width / timing.minimumBars.toFloat()
        val row = size.height / 3
        repeat(3) { i ->
            var left = i * timing.test * unit
            fun segment(bars: Int, color: androidx.compose.ui.graphics.Color) {
                val width = bars * unit
                drawRect(color, Offset(left, row * i), Size(width, row * 0.75f))
                left += width
            }
            segment(timing.training, t.colors.info)
            segment(timing.validation, t.colors.warning)
            segment(timing.test, t.colors.accent)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Training", color = t.colors.info, style = t.type.caption)
        Text("Validation", color = t.colors.warning, style = t.type.caption)
        Text("Test", color = t.colors.accent, style = t.type.caption)
    }
}

/** Show the requested time split. The engine may reserve more to respect earlier tests. */
@Composable
private fun HoldoutPreview(reserve: Int) {
    val t = FotTheme.tokens
    Canvas(Modifier.fillMaxWidth().height(t.space.space2).testTag("mission_split")) {
        val gap = minOf(t.space.space1.toPx(), size.width)
        val width = size.width - gap
        val training = width * (100 - reserve) / 100f
        val round = CornerRadius(size.height / 2)
        drawRoundRect(t.colors.info, Offset.Zero, Size(training, size.height), round)
        drawRoundRect(t.colors.accent, Offset(training + gap, 0f), Size(width - training, size.height), round)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        Text("Research + walk-forward ${100 - reserve}%", style = t.type.caption, color = t.colors.info, modifier = Modifier.weight(1f))
        Text("Final test $reserve%", style = t.type.caption, color = t.colors.accent)
    }
    Text("Previous tests can leave less time for research.", style = t.type.caption, color = t.colors.textMuted)
}

/** Market, timeframe, source and days. */
@Composable
private fun MissionDataChoice(draft: MissionDraft) {
    val t = FotTheme.tokens
    Label("Market")
    QuantActionRow {
        FotFilterChip("FOT looks for it", draft.source == null, { draft.chooseMarket(null) }, testTag = "mission_market_any")
        draft.markets.forEach { m -> FotFilterChip(m, draft.source?.market == m, { draft.chooseMarket(m) }, testTag = "mission_market_$m") }
    }
    val source = draft.source
    if (source == null) {
        Text(if (draft.markets.isEmpty()) "There are no prices on this phone yet. Import or download them under Data, or write what you need and FOT tells you what is missing."
            else "Choose a market to set the exact days, or write what to find out.", style = t.type.caption, color = t.colors.textMuted)
        return
    }
    Label("Bars")
    QuantActionRow { draft.timeframes.forEach { s -> FotFilterChip(s.timeframe, s.timeframe == source.timeframe, { draft.choose(s) }, testTag = "mission_timeframe_${s.timeframe}") } }
    if (draft.same.size > 1) {
        Label("Source")
        QuantActionRow { draft.same.forEachIndexed { i, s -> FotFilterChip(s.name, s.id == source.id, { draft.choose(s) }, testTag = "mission_source_$i") } }
    }
    Text("${source.name}: ${source.bars} bars, ${source.firstDay} to ${source.lastDay}", style = t.type.caption, color = t.colors.textMuted, modifier = Modifier.testTag("mission_source_text"))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space.space3)) {
        FotTextField(draft.firstDay, { draft.firstDay = it.take(10) }, "First day", Modifier.weight(1f), errorText = draft.firstProblem, testTag = "mission_first_day")
        FotTextField(draft.lastDay, { draft.lastDay = it.take(10) }, "Last day", Modifier.weight(1f), errorText = draft.lastProblem, testTag = "mission_last_day")
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space.space3)) {
        FotTextField(draft.firstTime, { draft.firstTime = it.take(5) }, "From · UTC", Modifier.weight(1f), testTag = "mission_first_time")
        FotTextField(draft.lastTime, { draft.lastTime = it.take(5) }, "Through · UTC", Modifier.weight(1f), testTag = "mission_last_time")
    }
    if (draft.days != null) draft.timeProblem?.let { FotNotice(it, tone = t.colors.warning, testTag = "mission_time_problem") }
    QuantActionRow { PERIODS.forEach { (name, days) -> FotFilterChip(name, draft.shows(days), { draft.period(days) }, testTag = "mission_period_${days ?: "all"}") } }
    draft.days?.let {
        Text("$it calendar days in range · UTC", style = t.type.caption, color = t.colors.textMuted)
    } ?: run {
        if (draft.firstProblem == null && draft.lastProblem == null) {
            FotNotice("Choose days that overlap the selected data.", tone = t.colors.warning, testTag = "mission_no_overlap")
        }
    }
}

private val PERIODS = listOf("All days" to null, "Two years" to 730L, "One year" to 365L, "90 days" to 90L)

@Composable
private fun Label(text: String) = Text(text, style = FotTheme.tokens.type.label, color = FotTheme.tokens.colors.textSecondary)

@Composable
private fun Choice(label: String, options: List<Int>, chosen: Int, tag: String, choose: (Int) -> Unit) {
    Label(label)
    QuantActionRow { options.forEach { n -> FotFilterChip(n.toString(), n == chosen, { choose(n) }, testTag = "${tag}_$n") } }
}
