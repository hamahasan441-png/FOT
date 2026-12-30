package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.common.format.plainDigits
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.levels.CalendarTiming
import com.fot.core.p23.qx.mission.levels.LevelPrices
import com.fot.core.p23.qx.mission.levels.LevelRequest
import com.fot.core.p23.qx.mission.levels.UtcRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneOffset

/** Keep a generated date, symbol or quantity together inside right-to-left labels.
 * The two Unicode isolates are a pair even when the value is interpolated. */
internal fun levelLtr(value: String): String = buildString(value.length + 2) {
    append('\u2066')
    append(value)
    append('\u2069')
}

@Stable
internal class LevelDraft {
    var calendar by mutableStateOf(true)
    var calendarDigest by mutableStateOf("")
    var exploratory by mutableStateOf(false)
    var viewed by mutableStateOf(false)
    var prices by mutableStateOf(LevelPrices.QUOTES)
    var months by mutableStateOf("24")
    var fit by mutableStateOf("12")
    var step by mutableStateOf("3")
    var reserve by mutableStateOf("12")
    var cash by mutableStateOf("100")
    var spread by mutableStateOf("")
    var tick by mutableStateOf("0.001")
    var slip by mutableStateOf("0.002")
    var commission by mutableStateOf("0.03")
    var delay by mutableStateOf("250")
    var financing by mutableStateOf("0")
    var percent by mutableStateOf("0")
    var fixed by mutableStateOf("0")

    private val timing get() = CalendarTiming(months.toIntOrNull() ?: 0, fit.toIntOrNull() ?: 0,
        step.toIntOrNull() ?: 0, reserve.toIntOrNull() ?: 0)
    fun request(): LevelRequest? = runCatching {
        LevelRequest(if (calendar) timing else null, prices, cash.toDouble(), if (prices == LevelPrices.QUOTES) delay.toLong() else 0L,
            ExecutionCosts(spreadTicks = if (prices == LevelPrices.QUOTES) 0.0 else spread.toDouble(), tickSize = tick.toDouble(),
                slippagePct = slip.toDouble(), commissionPerUnit = commission.toDouble(), swapPerBar = financing.toDouble(),
                commissionPerTrade = fixed.toDouble(), commissionPct = percent.toDouble()),
            exploratory = exploratory, priorView = viewed, calendarDigest = calendarDigest.ifBlank { null })
    }.getOrNull()

    companion object {
        val saver = listSaver<LevelDraft, String>(
            save = { with(it) { listOf(calendar.toString(), exploratory.toString(), viewed.toString(), prices.name, months, fit, step,
                reserve, cash, spread, tick, slip, commission, delay, financing, percent, fixed, calendarDigest) } },
            restore = { a -> LevelDraft().apply {
                calendar = a[0].toBoolean(); exploratory = a[1].toBoolean(); viewed = a[2].toBoolean()
                prices = LevelPrices.valueOf(a[3]); months = a[4]; fit = a[5]; step = a[6]; reserve = a[7]; cash = a[8]
                spread = a[9]; tick = a[10]; slip = a[11]; commission = a[12]; delay = a[13]
                financing = a[14]; percent = a[15]; fixed = a[16]; calendarDigest = a.getOrNull(17).orEmpty()
            } },
        )
    }
}

internal fun MissionDraft.selectLevels(sources: List<MissionSource>, now: Long) {
    val items = sources.filter { LevelRequest.isGold(it.market) && it.minutes == 5 }
    val chosen = source?.takeIf { it in items } ?: items.sortedWith(
        compareBy<MissionSource> { it.synthetic }.thenByDescending { it.toMs }.thenByDescending { it.bars }).firstOrNull()
    choose(chosen)
    if (chosen != null) fullMonths(now)
}

private fun MissionDraft.fullMonths(now: Long) {
    val span = CalendarTiming.lastComplete(now)
    firstDay = UtcRange.day(span.from).toString()
    lastDay = UtcRange.day(span.until - 1).toString()
    firstTime = "00:00"
    lastTime = "23:59"
}

private fun MissionDraft.exactCoverage() {
    val s = source ?: return
    fun clock(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneOffset.UTC).toLocalTime().toString().take(5)
    firstDay = s.firstDay.toString()
    firstTime = clock(s.fromMs)
    val end = s.toMs + LevelRequest.BAR - 1
    lastDay = UtcRange.day(end).toString()
    lastTime = clock(end)
}

@Composable
private fun Inputs(a: String, x: String, first: (String) -> Unit, b: String, y: String, second: (String) -> Unit, tag: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space2)) {
        FotTextField(x, { first(plainDigits(it).take(14)) }, a, Modifier.weight(1f), testTag = "level_${tag}_a")
        FotTextField(y, { second(plainDigits(it).take(14)) }, b, Modifier.weight(1f), testTag = "level_${tag}_b")
    }
}

/** All entries flow to the same owner Start Backtest button in NewMission. */
@Composable
internal fun LevelEditor(
    controller: AutonomousController, draft: MissionDraft, editor: LevelDraft, budget: MissionBudget, kurdish: Boolean,
): String? {
    fun say(en: String, ku: String) = if (kurdish) ku else en
    val tokens = FotTheme.tokens
    val s = draft.source
    val range = draft.fromMs?.let { a -> draft.toMs?.takeIf { a >= 0 && it > a }?.let { UtcRange(a, it + 1) } }
    val request = editor.request()
    val edition = controller.news.edition
    val current = editor.calendarDigest
    QuantActionRow {
        FotFilterChip(say("Price only", "تەنها نرخ"), current.isEmpty(), { editor.calendarDigest = "" }, testTag = "level_no_news")
        if (edition != null) FotFilterChip(say("Label releases", "نیشانەی ڕاگەیاندنەکان"),
            current == edition.digest, { editor.calendarDigest = edition.digest }, testTag = "level_news")
    }
    Text(if (current.isNotEmpty()) say("Frozen calendar ${current.take(12)} · known schedule only. Decisions remain price only.",
        "ڕۆژژمێری جێگیر ${current.take(12)} · تەنها کاتی زانراو. بڕیار بە نرخە.")
        else say("Unknown event coverage. Import a historical calendar under Settings → Scheduled news to label approaches.",
            "داپۆشینی هەواڵ نادیارە. بۆ نیشانەکان ڕۆژژمێر لە ڕێکخستنەکان هاوردە بکە."),
        style = tokens.type.caption, color = tokens.colors.textSecondary)
    val schedule = if (range == null) null else request?.calendar?.takeIf { it.problem(range) == null }?.schedule(range)
    val overlap = schedule?.reserve?.let { LevelRequest.exposureNote(s?.market ?: "XAUUSD", it) }
    val probe = LevelRequest(prices = editor.prices, exploratory = editor.exploratory)
    var feedIssue by remember(s?.id, editor.prices, editor.exploratory) { mutableStateOf<String?>("Checking feed metadata…") }
    LaunchedEffect(s?.id, editor.prices, editor.exploratory) {
        feedIssue = withContext(Dispatchers.IO) {
            val d = s?.let { controller.datasetCatalog?.get(it.id) }
            when {
                d == null -> say("Import XAUUSD spot M5 under Research data. No download has started.",
                    "داتای ${levelLtr("XAUUSD spot M5")} لە بەشی داتا هاوردە بکە. هیچ داگرتنێک دەستی پێ نەکردووە.")
                !LevelRequest.isGold(d.instrument) -> "Select XAUUSD spot for this preset."
                probe.sourceProblem(d) != null -> probe.sourceProblem(d)
                probe.prices == LevelPrices.QUOTES && controller.quoteArchive?.manifest(d.instrument.uppercase(), d.source) == null ->
                    say("No matching ticks. Import BI5 bid/ask quotes or choose bar replay and enter the spread.",
                        "تیکی گونجاو نییە. داتای ${levelLtr("BI5 bid/ask")} هاوردە بکە یان باری نرخ و سپرێد هەڵبژێرە.")
                else -> null
            }
        }
    }
    Text(say("Predict before touch · test confirmation after costs", "پێشبینی پێش بەرکەوتن · هەڵسەنگاندنی پشتڕاستکردنەوە دوای خەرجی"),
        style = tokens.type.label, color = tokens.colors.textPrimary)
    Text(say("Local price-only study. Closed M5, M15 and H1. No AI requests or trading. The written idea stays with this version. Only the listed rules are tested.",
        "توێژینەوەی ناوخۆ تەنها بە نرخ. مۆمی داخراوی ${levelLtr("M5، M15، H1")}. هیچ داواکارییەکی مۆدێل یان مامەڵەی ڕاستەقینە نییە. تەنها ڕێسا دیاریکراوەکان تاقی دەکرێنەوە."),
        style = tokens.type.caption, color = tokens.colors.textSecondary)
    if (s != null) Text("${s.id} · ${s.provenance}", style = tokens.type.caption, color = tokens.colors.textMuted)
    if (s?.synthetic == true) FotNotice(say("Synthetic engineering fixture only.", "داتای دەستکرد تەنها بۆ تاقیکردنەوەی بەرنامە."),
        tone = tokens.colors.warning, testTag = "level_synthetic")
    QuantActionRow {
        LevelPrices.entries.forEach { p -> FotFilterChip(p.label, editor.prices == p, { editor.prices = p }, testTag = "level_price_${p.name}") }
    }
    QuantActionRow {
        FotFilterChip(say("Calendar months", "مانگی ڕۆژژمێری"), editor.calendar, { editor.calendar = true }, testTag = "level_months")
        FotFilterChip(say("Bar counts · exploratory", "ژمارەی مۆم · پشکنینی سەرەتایی"), !editor.calendar, {
            editor.calendar = false; editor.exploratory = true
        }, testTag = "level_bars")
        if (s != null) {
            FotFilterChip(say("Last 60 completed months", "دوایین ٦٠ مانگی تەواو"), false, {
                editor.calendar = true; draft.fullMonths(System.currentTimeMillis())
            }, testTag = "level_latest")
            FotFilterChip(say("Explore imported range", "پشکنینی مەودای هاوردەکراو"), false, {
                editor.calendar = false; editor.exploratory = true; draft.exactCoverage()
            }, testTag = "level_explore_import")
        }
    }
    if (editor.calendar) {
        Inputs(say("Development · mo", "گەشەپێدان · مانگ"), editor.months, { editor.months = it },
            say("Initial fit · mo", "فێربوون · مانگ"), editor.fit, { editor.fit = it }, "months")
        Inputs(say("Step · mo", "هەنگاو · مانگ"), editor.step, { editor.step = it },
            say("Reserve · mo", "پارێزراو · مانگ"), editor.reserve, { editor.reserve = it }, "period")
        if (schedule != null) {
            val windows = schedule.folds.size
            val checks = schedule.folds.first().checks.size
            Text(say("$windows outer × $checks inner checks · Reserve ${schedule.reserve.dates}",
                "$windows پەنجەرەی دەرەوە × $checks پشکنینی ناوەوە · پارێزراو ${levelLtr(schedule.reserve.dates)}"),
                style = tokens.type.caption, color = tokens.colors.textSecondary, modifier = Modifier.testTag("level_schedule"))
            val count = minOf(s?.bars ?: 0L, (schedule.development.until - schedule.development.from) / LevelRequest.BAR)
            val runs = schedule.folds.sumOf { it.checks.size + 1 }
            // One timestamp and OHLC doubles. This lower-level estimate excludes JVM objects, volume and the tick archive.
            val mib = (count * 40 + 1_048_575L) / 1_048_576L
            if (count > 0) Text(say("Up to $count development bars · $runs replay batches. Time and OHLC alone up to $mib MiB. Allow extra space for evidence and quotes.",
                "تا $count مۆم بۆ گەشەپێدان و $runs کۆمەڵەی دووبارەبینینەوە. کات و نرخەکان بە تەنها تا ${levelLtr("$mib MiB")}. تیک و بەڵگە شوێنی زیاتریان دەوێت."),
                style = tokens.type.caption, color = tokens.colors.textSecondary, modifier = Modifier.testTag("level_resources"))
        }
        QuantActionRow {
            FotFilterChip(say("Exploratory only", "تەنها پشکنینی سەرەتایی"), editor.exploratory, {
                editor.exploratory = !editor.exploratory
            }, testTag = "level_exploratory")
        }
    }
    QuantActionRow {
        FotFilterChip(say("I've seen this reserve", "بەشی کۆتاییم پێشتر بینیوە"), editor.viewed, {
            editor.viewed = !editor.viewed
        }, testTag = "level_viewed")
    }
    if (overlap != null) FotNotice(if (kurdish) "بەشی پارێزراو لەگەڵ پشکنینی ${levelLtr("Foxtrader")} تا ${levelLtr("2025-12-31")} هاوبەشە. زووترین دەستپێک ${levelLtr("2026-01-01")}. " + overlap else overlap,
        tone = tokens.colors.warning, testTag = "level_overlap")
    if (editor.exploratory) Text(say("The reserve stays closed. Results cannot confirm a rule.", "بەشی کۆتایی داخراو دەمێنێتەوە. ئەنجامەکان ڕێسا پشتڕاست ناکەنەوە."),
        style = tokens.type.body, color = tokens.colors.warning)
    Text(say("Fixed risk · stop 1 ATR · target 1.5 R · 12 bars or 20:55 UTC", "مەترسی جێگیر · ${levelLtr("1 ATR")} · ئامانج ${levelLtr("1.5 R")} · ١٢ مۆم یان ${levelLtr("20:55 UTC")}"),
        style = tokens.type.caption, color = tokens.colors.textSecondary)
    Inputs(say("Cash risk", "بڕی مەترسی بە پارە"), editor.cash, { editor.cash = it }, say("Tick size", "قەبارەی تیک"), editor.tick, { editor.tick = it }, "risk")
    if (editor.prices == LevelPrices.QUOTES)
        FotTextField(editor.delay, { editor.delay = plainDigits(it).take(6) }, say("Latency · ms", "دواخستن · ملیچرکە"), testTag = "level_latency")
    else FotTextField(editor.spread, { editor.spread = plainDigits(it).take(14) }, say("Assumed spread · ticks", "سپرێدی خەمڵێنراو · تیک"), testTag = "level_spread")
    Inputs(say("Slippage %", "لادانی نرخ ٪"), editor.slip, { editor.slip = it }, say("Fee / unit / side", "کرێی یەکە بۆ هەر لا"), editor.commission, { editor.commission = it }, "cost")
    Inputs(say("Fixed fee / side", "کرێی جێگیری هەر لا"), editor.fixed, { editor.fixed = it }, say("Fee % / side", "کرێی هەر لا ٪"), editor.percent, { editor.percent = it }, "fee")
    FotTextField(editor.financing, { editor.financing = plainDigits(it).take(14) }, say("Financing / unit / bar", "تێچووی دارایی بۆ یەکە و مۆم"), testTag = "level_financing")
    val error = when {
        feedIssue != null -> feedIssue
        request == null -> say("Complete the numeric cost and execution fields.", "خانە ژمارەییەکانی خەرجی و جێبەجێکردن پڕ بکەوە.")
        range == null -> say("Choose complete UTC dates.", "بەروارەکان بە کاتی ${levelLtr("UTC")} دیاری بکە.")
        request.problem(budget, range) != null -> request.problem(budget, range)
        overlap != null && !request.exploratory -> "Wait for a complete new reserve or choose exploratory only."
        schedule != null && budget.searchTrials < 2 * (schedule.folds.size + if (request.exploratory) 0 else 1) -> "Increase the trial budget for these windows."
        schedule != null && s != null && (s.fromMs > range.from + 4 * DAY || s.toMs < range.until - 4 * DAY) ->
            "The feed does not cover the calendar range. Choose exact dates, explore the import or wait for coverage."
        else -> null
    }
    if (error != null) FotNotice(error, tone = tokens.colors.warning, testTag = "level_prerequisite")
    return error
}

private const val DAY = 86_400_000L
