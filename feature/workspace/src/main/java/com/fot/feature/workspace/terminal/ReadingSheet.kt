package com.fot.feature.workspace.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.charts.template.ReadingMode
import com.fot.core.common.format.TimeFormatter
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotSheet
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.ChartReading
import com.fot.core.p23.omega.chart.ReadingWords
import com.fot.core.p23.omega.engine.Certainty
import com.fot.core.p23.omega.engine.EngineGroup
import com.fot.core.p23.omega.engine.Evidence
import com.fot.core.p23.omega.engine.SignalRecord
import com.fot.core.p23.omega.engine.Verdict
import com.fot.core.p23.omega.engine.WorldState
import com.fot.core.p23.omega.exam.ExamWords
import com.fot.core.p23.omega.risk.RiskPlan

/** The page behind the answer on the chart. The answer comes first, and everything else is closed until the owner opens it. */
@Composable
internal fun ReadingSheet(controller: TerminalController) {
    val readings = controller.readings
    if (!readings.open) return
    FotSheet(onDismiss = readings::close, title = "Reading", testTag = "reading_sheet") {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("reading_content"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space2)) {
            ReadingContent(controller)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadingContent(controller: TerminalController) {
    val t = FotTheme.tokens
    val readings = controller.readings
    val pane = controller.state.activePane()
    val instrument = controller.instrumentFor(pane)
    val price = remember(instrument) { { v: Double -> formatPrice(v, instrument.pricePrecision, instrument.tickSize.takeIf { it > 0.0 && it.isFinite() }) } }
    val time: (Long) -> String = { TimeFormatter.Utc.record(it) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        ReadingMode.entries.forEach { m -> FotFilterChip(m.label, readings.mode == m, onClick = { readings.choose(m) }, testTag = "reading_mode_${m.name}") }
    }
    FotText(readings.mode.about, color = t.colors.textSecondary, style = t.type.caption)
    val r = controller.readingOf(pane)
    // What the owner tapped comes first. It is found among the evidence or among the saved signals.
    readings.chosen?.let { id ->
        val evidence = r?.evidence?.get(id)
        val signal = r?.signals?.firstOrNull { it.id == id }
        when {
            evidence != null -> EvidenceBlock(evidence, price, time)
            signal != null -> SignalBlock(signal, price, time)
            r != null -> FotNotice("This evidence is not part of the newest reading any more.", testTag = "reading_gone")
        }
    }
    if (r == null) {
        if (readings.mode != ReadingMode.OFF) FotText(readings.problem ?: if (controller.tableMode) "The table shows no reading." else "The engines read the chart now.", color = t.colors.textSecondary, modifier = Modifier.testTag("reading_waits"))
        return
    }
    Answer(controller, r, price, time)
    val facts = remember(r, readings.mode) { ReadingWords.facts(readings.mode, r, price, time) }
    if (facts.isNotEmpty()) Column(Modifier.fillMaxWidth().testTag("reading_facts")) { facts.forEach { FotKeyValueRow(it.name, it.value, mono = false) } }
    TradesRow(readings)
    Compared(controller)
    Voices(r, price, time)
    Unknown(r.world)
    Signals(readings, r, price, time)
    val research = remember(r) { ReadingWords.research(r) }
    if (research.isNotEmpty()) FotDisclosure("What research found here", testTag = "reading_research") { research.forEach { FotKeyValueRow(it.name, it.value, mono = false) } }
    Engines(r)
}

@Composable
private fun Answer(controller: TerminalController, r: ChartReading, price: (Double) -> String, time: (Long) -> String) {
    val t = FotTheme.tokens
    val w = r.world
    Column(Modifier.fillMaxWidth().testTag("reading_answer"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        FotText(w.verdict.label, color = when (w.verdict) { Verdict.BUY -> t.colors.positive; Verdict.SELL -> t.colors.negative; Verdict.NO_TRADE -> t.colors.warning; Verdict.WAIT -> t.colors.textPrimary }, style = t.type.title)
        FotText("${w.symbol}, ${w.timeframe}, after the bar that ended ${time(w.closedMs)}. ${controller.feedBadge(controller.state.activePane())}", color = t.colors.textSecondary, style = t.type.caption)
        w.idea?.let { idea ->
            FotKeyValueRow("Entry", price(idea.entry)); FotKeyValueRow("Stop", price(idea.stop)); idea.target?.let { FotKeyValueRow("Target", price(it)) }
            val costs = controller.readings.costsPct(idea.entry)
            costs?.let { ReadingWords.costs(idea, it) }?.let { FotKeyValueRow("Costs, in and out", it, mono = false, modifier = Modifier.testTag("reading_costs")) }
            val most = controller.readings.costLimitPct()
            if (costs != null && most != null) ReadingWords.expensive(idea, costs, most)?.let { FotNotice(it, testTag = "reading_expensive") }
            val plan = remember(r, costs) { RiskPlan.of(r, costs) }
            plan?.let { p ->
                Column(Modifier.fillMaxWidth().testTag("reading_risk")) { ReadingWords.risk(p, price).forEach { (name, value) -> FotKeyValueRow(name, value, mono = false) } }
                FotText(ReadingWords.riskSource(p.reach), color = t.colors.textMuted, style = t.type.caption)
            }
            // Only the live market can be ordered, never a past one.
            val order = controller.readings.toOrder
            if (order != null && w.verdict in setOf(Verdict.BUY, Verdict.SELL) && !w.synthetic && controller.readingIsLive()) {
                fun take(stop: Double) { controller.readings.close(); order(w.symbol, w.verdict == Verdict.BUY, stop, idea.target) }
                FotButton("Paper order with these levels", onClick = { take(idea.stop) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "reading_order")
                if (plan != null) FotButton("Paper order with the even stop", onClick = { take(plan.evenStop) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "reading_order_even")
            }
        }
        remember(r) { ExamWords.standing(r.judgement, w) }?.let { FotNotice(it.text, tone = if (it.proven) t.colors.info else t.colors.warning, testTag = "reading_standing_text") }
        FotBulletList(w.reasons)
        FotKeyValueRow("Wrong when", w.invalidation, mono = false)
        r.tentative?.takeIf { it.verdict != w.verdict }?.let {
            FotNotice("If the running bar ended now, the answer would be ${it.verdict.label}. It can change with every price and is not saved.", testTag = "reading_tentative")
        }
        w.conflicts.forEach { FotNotice(it) }
        FotText(WorldState.WHAT_IT_IS, color = t.colors.textMuted, style = t.type.caption)
        if (w.synthetic) FotText("These are demo bars. Nothing here is saved or counted.", color = t.colors.synthetic, style = t.type.caption)
    }
}

/** Order flow needs single trades. They cost data, so the owner switches them on. */
@Composable
private fun TradesRow(readings: ChartReadings) {
    if (readings.mode == ReadingMode.SMART || readings.mode == ReadingMode.OFF) return
    val trades = readings.trades?.takeIf { it.offered } ?: return
    val t = FotTheme.tokens
    FotButton(if (trades.on) "Stop the single trades" else "Load the single trades", onClick = { trades.switch(!trades.on) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "reading_trades")
    FotText(trades.message ?: "Big trades, absorption and the order book need them. They use more data.", color = t.colors.textMuted, style = t.type.caption)
}

/** Other live markets next to this one. They are context for the owner and never count for a side. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Compared(controller: TerminalController) {
    if (controller.readings.mode == ReadingMode.OFF || controller.liveOnChart() == null) return
    val t = FotTheme.tokens
    val markets = controller.comparable()
    FotDisclosure("Compare with other markets", testTag = "reading_compare") {
        if (markets.isEmpty()) FotText("Add another live market in the settings of the market data. Then it can be compared here.", color = t.colors.textSecondary, style = t.type.caption)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
            markets.forEach { m ->
                val on = m.id.value in controller.compared
                FotFilterChip(m.displayName, on, onClick = { controller.compare(m.id.value, !on) }, testTag = "reading_compare_${m.symbol}")
            }
        }
        FotText("Up to $MAX_COMPARED. The engines show how alike the markets move and where their last highs or lows disagree. That gives no signal by itself.", color = t.colors.textMuted, style = t.type.caption)
    }
}

@Composable
private fun Voices(r: ChartReading, price: (Double) -> String, time: (Long) -> String) {
    val all = remember(r) { r.world.voices.flatMap { v -> listOfNotNull(v.long, v.short) }.distinctBy { it.id } }
    if (all.isEmpty()) return
    FotDisclosure("Evidence, ${all.size}", testTag = "reading_evidence") {
        FotText("Evidence from the same facts has one voice together.", color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
        all.forEach { EvidenceBlock(it, price, time) }
    }
}

/** One piece of evidence with its source and both times. */
@Composable
private fun EvidenceBlock(e: Evidence, price: (Double) -> String, time: (Long) -> String) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag("reading_evidence_${e.id}"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        FotText(e.text, style = t.type.body)
        FotBadge(e.certainty.label, if (e.certainty == Certainty.CONFIRMED) FotTone.NEUTRAL else FotTone.WARNING)
        FotKeyValueRow("Speaks for", when (e.side) { Direction.LONG -> "Up"; Direction.SHORT -> "Down"; else -> "Neither side" }, mono = false)
        FotKeyValueRow("Engine", e.speaker, mono = false)
        FotKeyValueRow("Happened", time(e.eventMs))
        FotKeyValueRow("Known from", time(e.knownMs))
        e.price?.let { FotKeyValueRow("Price", price(it)) }
        e.invalidation?.let { FotKeyValueRow("Not true beyond", price(it)) }
        FotKeyValueRow("Source", e.sources.joinToString(", ").ifEmpty { "Not known" })
        FotKeyValueRow("ID", e.id)
    }
}

@Composable
private fun Unknown(w: WorldState) {
    if (w.unknown.isEmpty()) return
    FotDisclosure("Not known, ${w.unknown.size}", testTag = "reading_unknown") { FotBulletList(w.unknown) }
}

@Composable
private fun Signals(readings: ChartReadings, r: ChartReading, price: (Double) -> String, time: (Long) -> String) {
    val t = FotTheme.tokens
    var asks by remember { mutableStateOf(false) }
    FotDisclosure("Saved signals, ${r.signals.size}", testTag = "reading_signals") {
        FotText(r.track.words, style = t.type.label, modifier = Modifier.testTag("reading_track"))
        FotText("A signal is saved when a live bar ends while the chart is open. It never changes afterwards. Signals of the past, of a dataset or of the demo are not counted.", color = t.colors.textMuted, style = t.type.caption)
        r.signals.takeLast(LISTED).reversed().forEach { SignalBlock(it, price, time) }
        if (r.signals.isEmpty() && r.track.finished + r.track.open == 0) return@FotDisclosure
        if (!asks) FotButton("Delete all signals", onClick = { asks = true }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "reading_forget")
        else {
            FotText("This deletes the saved signals of every market. It cannot be undone.", color = t.colors.warning, style = t.type.caption)
            FotButton("Delete them", onClick = { asks = false; readings.forgetSignals() }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "reading_forget_yes")
            FotButton("Keep them", onClick = { asks = false }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "reading_forget_no")
        }
    }
}

@Composable
private fun SignalBlock(s: SignalRecord, price: (Double) -> String, time: (Long) -> String) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag("reading_signal_${s.id}")) {
        FotText("${if (s.side == Direction.LONG) "Buy" else "Sell"}, ${s.timeframe}, ${time(s.closedMs)}", color = if (s.side == Direction.LONG) t.colors.positive else t.colors.negative, style = t.type.body)
        FotText("Entry ${price(s.price)}, stop ${price(s.stop)}, target ${price(s.target)}", color = t.colors.textSecondary, style = t.type.caption)
        val end = s.end
        FotText(if (end == null) "It still runs." else "${end.label}${s.result?.let { ". Result ${"%+.2f".format(java.util.Locale.ROOT, it)} times the risk, without costs" }.orEmpty()}.", color = t.colors.textSecondary, style = t.type.caption)
        FotBulletList(s.reasons)
        FotText("ID ${s.id}", color = t.colors.textMuted, style = t.type.caption)
    }
}

@Composable
private fun Engines(r: ChartReading) {
    val t = FotTheme.tokens
    FotDisclosure("The 24 engines", testTag = "reading_engines") {
        val lines = remember(r) { ReadingWords.engines(r).groupBy { it.first.group } }
        r.judgement?.takeIf { it.muted.isNotEmpty() }?.let { FotText("${it.muted.size} engines show what they found, but may not speak for a side. ${it.voters.about}", color = t.colors.textSecondary, style = t.type.caption, modifier = Modifier.testTag("reading_silent")) }
        EngineGroup.entries.forEach { g ->
            FotText(g.label, color = t.colors.accent, style = t.type.label)
            lines[g].orEmpty().forEach { (id, words) -> FotKeyValueRow("${id.number} ${id.label}", words, mono = false) }
        }
        FotText("Found by FOT", color = t.colors.accent, style = t.type.label)
        // They count as one voice, so the owner sees them together.
        if (r.readings.found.isEmpty()) FotKeyValueRow("Found engines", "Silent", mono = false, modifier = Modifier.testTag("reading_found"))
        else r.readings.found.forEach { FotKeyValueRow(ReadingWords.way(it.side).replaceFirstChar(Char::uppercase), it.text, mono = false, modifier = Modifier.testTag("reading_found")) }
        FotText("They calculated for ${r.tookMs} ms on this phone.${ReadingWords.slowest(r.readings)}", color = t.colors.textMuted, style = t.type.caption, modifier = Modifier.testTag("reading_engine_time"))
    }
}

private const val LISTED = 20
