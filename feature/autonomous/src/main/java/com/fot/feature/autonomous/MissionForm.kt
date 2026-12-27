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
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionForm
import com.fot.core.p23.qx.mission.ResearchGoal
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/** A dataset that a mission can use, as the form shows it. */
internal data class MissionSource(val id: String, val market: String, val timeframe: String, val minutes: Int, val name: String, val bars: Long, val fromMs: Long, val toMs: Long) {
    val firstDay: LocalDate get() = day(fromMs)
    val lastDay: LocalDate get() = day(toMs)

    companion object {
        fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

        /** Null for a dataset without bars. */
        fun of(m: DatasetManifest): MissionSource? = m.resolution.timeframe?.let {
            MissionSource(m.datasetId, m.instrument, it.label, it.minutes, "${m.from} · ${m.venue}", m.recordCount, m.timeRangeUtc.firstEventMs, m.timeRangeUtc.lastEventMs)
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
        firstDay = next?.firstDay?.toString().orEmpty()
        lastDay = next?.lastDay?.toString().orEmpty()
    }

    /** The last [days] days of the data, or all of them. */
    fun period(days: Long?) {
        val s = source ?: return
        lastDay = s.lastDay.toString()
        firstDay = (if (days == null) s.firstDay else maxOf(s.firstDay, s.lastDay.minusDays(days - 1))).toString()
    }

    fun shows(days: Long?): Boolean = source?.let { s -> lastDay == s.lastDay.toString() && firstDay == (if (days == null) s.firstDay else maxOf(s.firstDay, s.lastDay.minusDays(days - 1))).toString() } == true

    val firstProblem: String? get() = source?.let { if (read(firstDay) == null) DATE else null }
    val lastProblem: String? get() = source?.let { s -> val to = read(lastDay); val from = read(firstDay); if (to == null) DATE else if (from != null && from > to) "This is before the first day." else null }

    /** Days of data between the two dates, or null while they cannot be read. */
    val days: Long? get() {
        val s = source ?: return null
        val from = maxOf(read(firstDay) ?: return null, s.firstDay)
        val to = minOf(read(lastDay) ?: return null, s.lastDay)
        return (to.toEpochDay() - from.toEpochDay() + 1).takeIf { it > 0 }
    }

    val ready: Boolean get() = if (source == null) idea.isNotBlank() else days != null

    /** Null while a date cannot be read or no data is chosen. The last day counts until its end. */
    fun form(budget: MissionBudget, model: String): MissionForm? {
        val s = source ?: return null
        if (!ready) return null
        val from = read(firstDay) ?: return null
        val to = read(lastDay) ?: return null
        return MissionForm(s.id, from.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() - 1, idea, budget, model)
    }

    companion object {
        private const val DATE = "Write a day like 2025-01-31."

        /** Keeps the choices when Android ends the app in the background. A dataset that is gone by then is not chosen again. */
        fun saver(sources: List<MissionSource>): Saver<MissionDraft, Any> = listSaver(
            save = { listOf(it.source?.id.orEmpty(), it.firstDay, it.lastDay, it.idea) },
            restore = { (id, first, last, idea) ->
                MissionDraft(sources).apply {
                    this.idea = idea
                    sources.firstOrNull { it.id == id }?.let { choose(it); firstDay = first; lastDay = last }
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
internal fun NewMission(controller: AutonomousController, ask: MissionModel, onStarted: () -> Unit) {
    val colors = FotTheme.tokens.colors
    val context = LocalContext.current.applicationContext
    val sources = remember(controller.revision) { controller.missionSources() }
    val draft = rememberSaveable(saver = MissionDraft.saver(sources)) { MissionDraft(sources) }
    LaunchedEffect(sources) { draft.offer(sources) }
    var rules by rememberSaveable { mutableIntStateOf(6) }
    // The profile of the owner is only where the form starts.
    var minutes by rememberSaveable { mutableIntStateOf(controller.power.rules.profile.minutes) }
    var trials by rememberSaveable { mutableIntStateOf(controller.power.rules.profile.tries) }
    var reserve by rememberSaveable { mutableIntStateOf(MissionBudget().holdoutPercent) }
    var storage by rememberSaveable { mutableIntStateOf(MissionBudget().maxStorageMb) }
    var proposals by rememberSaveable { mutableIntStateOf(0) }
    var model by rememberSaveable { mutableStateOf(controller.chat.settings.model) }
    var usd by rememberSaveable { mutableStateOf("") }
    // Not saved: after a restart the owner agrees to the cost again.
    var consent by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    MissionDataChoice(draft)
    FotTextField(draft.idea, { draft.idea = it.take(ResearchGoal.MAX_TEXT); problem = null }, if (draft.source == null) "What should FOT find out?" else "Your idea (optional)", singleLine = false,
        placeholder = if (draft.source == null) "Research one year of Gold M5 data, discover why support levels break or reverse, and develop a robust strategy." else "Without an idea FOT searches for different kinds of strategies.",
        testTag = "mission_text")

    Choice("Final holdout (%)", listOf(10, 15, 20, 25, 30, 40, 50), reserve, "mission_holdout") { reserve = it }
    HoldoutPreview(reserve)
    Choice("Search budget · strategies", listOf(0, 80, 160, 400, 1_000), trials, "mission_trials") { trials = it }
    Choice("Full tests · maximum rules", listOf(1, 3, 6, 12), rules, "mission_rules") { rules = it }
    Choice("Time limit · minutes", listOf(15, 60, 240), minutes, "mission_minutes") { minutes = it }
    Choice("Storage limit · MB", listOf(50, 200, 1_000), storage, "mission_storage") { storage = it }
    Choice("AI proposals", listOf(0, 1, 2, 3), proposals, "mission_ai") { proposals = it; consent = false }
    if (proposals > 0) {
        FotTextField(model, { model = it.take(200); consent = false }, "Exact model, as in Settings", testTag = "mission_model")
        FotTextField(usd, { usd = it.take(12); consent = false }, "At most, in USD, for all proposals", testTag = "mission_usd")
        FotNotice("FOT sends up to $proposals prompts to ${receivers(model)}, with the key from Settings. Prompts include your idea, study results and matching knowledge. No price series is sent.", tone = colors.warning)
        if (proposals >= 2 && rules >= 3) FotNotice("After the first tests, FOT can use one of these requests to propose a different rule. The model receives rule families, verdicts, trade counts and failed checks. The final holdout stays separate.", tone = colors.warning)
        QuantActionRow { FotFilterChip("I agree to these requests and their cost", consent, { consent = !consent }, testTag = "mission_consent") }
    }
    FotButton(if (controller.missionBusy) "Start after the running one" else if (draft.source == null) "Start the mission" else "Start Backtest", onClick = {
        // The ledger counts every reservation of this phone, so the limit of a mission starts at the present total.
        val spent = if (proposals > 0) qxBudgetLedger(context).total() else BigDecimal.ZERO
        val limit = usd.trim().toBigDecimalOrNull()
        problem = when {
            proposals > 0 && !consent -> "Agree to the AI requests or set them to 0."
            proposals > 0 && AiModelRef.parse(model).let { it == null || !it.provider.checked && controller.chat.settings.price(it)?.valid != true } -> "Choose the AI model and its price in Settings first, or set the proposals to 0."
            proposals > 0 && (limit == null || limit.signum() <= 0) -> "Enter the highest cost in USD, for example 0.50."
            spent == null -> "The record of AI costs cannot be read, so no request can be sent. Set the AI proposals to 0."
            else -> {
                val budget = MissionBudget(rules, minutes, proposals, if (proposals > 0) (spent + limit!!).toPlainString() else "", trials, storage, holdoutPercent = reserve)
                val form = draft.form(budget, model)
                if (form == null) controller.createMission(draft.idea, budget, model, "", ask) else controller.createMission(form, ask)
            }
        }
        if (problem == null) onStarted()
    }, modifier = Modifier.fillMaxWidth(), enabled = draft.ready, testTag = "mission_start")
    problem?.let { FotNotice(it, tone = colors.warning, testTag = "mission_problem") }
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
