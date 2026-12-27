package com.fot.feature.workspace.terminal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.fot.core.common.format.TimeFormatter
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
import com.fot.core.designsystem.fx.fotSurface
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.Direction
import com.fot.core.p23.omega.snrz.SnrzEnd
import com.fot.core.p23.omega.snrz.SnrzMarks
import com.fot.core.p23.omega.snrz.SnrzRoute
import com.fot.core.p23.omega.snrz.SnrzRouteView
import com.fot.core.p23.omega.snrz.SnrzSignal
import com.fot.core.p23.omega.snrz.SnrzTrack
import com.fot.core.p23.omega.snrz.SnrzWords
import com.fot.core.p23.omega.snrz.SnrzZone
import java.util.Locale

/** What SNRZ says now in one short line. A tap opens its page. */
@Composable
internal fun SnrzPill(controller: TerminalController, shown: SnrzShown?, price: (Double) -> String) {
    val t = FotTheme.tokens
    val snrz = controller.snrz
    if (controller.snrzRequest() == null) return
    val route = controller.snrzRoute()
    val view = shown?.view(route)
    val run = shown?.running(route)
    val answer = view?.let { SnrzWords.answer(it, run) } ?: if (shown != null) "NO BARS" else if (snrz.problem != null) "NOT READ" else "READS"
    val line = view?.let { SnrzWords.line(it, run, price) } ?: if (shown != null) "no bars of ${route.analysis.label} or ${route.confirm.label}" else ""
    val spoken = listOf("SNRZ, ${route.analysis.label} with ${route.confirm.label}", answer, line, if (snrz.fresh != null) "New signal" else "").filter { it.isNotEmpty() }.joinToString(". ")
    Box(
        Modifier.heightIn(min = t.space.touchTarget).clickable(role = Role.Button, onClickLabel = "Open SNRZ") { snrz.show(snrz.fresh?.id) }
            .semantics(mergeDescendants = true) { contentDescription = spoken; if (snrz.fresh != null) liveRegion = LiveRegionMode.Polite }.testTag("snrz_pill"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.fotSurface(t.radius.tight).padding(horizontal = t.space.space3, vertical = t.space.space1), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
            FotText("SNRZ ${route.label}", color = t.colors.accent, style = t.type.caption, maxLines = 1)
            FotText(answer, color = tint(run?.side ?: view?.zone?.side), style = t.type.label, maxLines = 1, modifier = Modifier.testTag("snrz_answer"))
            if (snrz.fresh != null) FotText("New", color = t.colors.accent, style = t.type.caption, maxLines = 1, modifier = Modifier.testTag("snrz_new"))
            if (line.isNotEmpty()) FotText(line, color = t.colors.textSecondary, style = t.type.caption, maxLines = 1, modifier = Modifier.testTag("snrz_line"))
        }
    }
}

@Composable
private fun tint(side: Direction?): Color = FotTheme.tokens.colors.run { when (side) { Direction.LONG -> positive; Direction.SHORT -> negative; else -> textPrimary } }

/** The page of SNRZ. The answer of the chosen pair comes first, then every other pair, the zones and the signals. */
@Composable
internal fun SnrzSheet(controller: TerminalController) {
    val snrz = controller.snrz
    if (!snrz.open) return
    FotSheet(onDismiss = snrz::close, title = "SNRZ", testTag = "snrz_sheet") {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("snrz_content"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space2)) {
            SnrzContent(controller)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SnrzContent(controller: TerminalController) {
    val t = FotTheme.tokens
    val snrz = controller.snrz
    val pane = controller.state.activePane()
    val instrument = controller.instrumentFor(pane)
    val price = remember(instrument) { { v: Double -> formatPrice(v, instrument.pricePrecision, instrument.tickSize.takeIf { it > 0.0 && it.isFinite() }) } }
    val time: (Long) -> String = { TimeFormatter.Utc.record(it) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        FotFilterChip("As the chart", snrz.route == null, onClick = { snrz.choose(null) }, testTag = "snrz_route_chart")
        SnrzRoute.entries.forEach { r -> FotFilterChip(r.label, snrz.route == r, onClick = { snrz.choose(r) }, testTag = "snrz_route_${r.name}") }
    }
    FotText("Zones on the first bar size, their confirmation on the second.", color = t.colors.textSecondary, style = t.type.caption)
    val shown = controller.snrzOf(pane)
    if (shown == null) {
        FotText(snrz.problem ?: if (controller.tableMode) "The table shows no zones." else if (!controller.isLayerVisible(com.fot.core.charts.template.ChartLayers.SNRZ)) "The layer is hidden." else "SNRZ reads the bars now.", color = t.colors.textSecondary, modifier = Modifier.testTag("snrz_waits"))
        return
    }
    val route = controller.snrzRoute()
    val view = shown.view(route)
    // What the owner tapped comes first.
    snrz.chosen?.let { id ->
        val signal = shown.find(id)
        val zone = shown.report.frames.values.firstNotNullOfOrNull { f -> f.zones.firstOrNull { SnrzMarks.ZONE + it.id == id } }
        when {
            signal != null && signal.id != shown.running(route)?.id -> SignalBlock(controller, signal, price, time)
            zone != null -> ZoneBlock(zone, price, time)
            signal == null -> FotNotice("This is not part of the newest reading any more.", testTag = "snrz_gone")
        }
    }
    Answer(controller, shown, route, view, price, time)
    FotNotice(SnrzWords.STANDING, testTag = "snrz_standing")
    Pairs(shown, snrz, price)
    if (!shown.report.synthetic) FotText("FOT can tell you new signals while it is closed: Settings, Notifications, SNRZ signals.", color = t.colors.textMuted, style = t.type.caption)
    if (view != null) Zones(shown, route, price, time)
    Signals(controller, shown, route, view, price, time)
    FotDisclosure("How it works", testTag = "snrz_rules") {
        FotBulletList(listOf(
            "The price comes back to a zone of the large bars.", "On the small bars a zone of the same side is made or broken there.", "The price comes back to it and closes in its better half.",
            "The stop lies behind the small zone. The next opposite zone is at least 1.5 times the risk away.", SnrzWords.PLAN, SnrzWords.STRENGTH, SnrzWords.LARGER, "Only finished bars count, so a signal never changes afterwards.",
        ))
    }
}

@Composable
private fun Answer(controller: TerminalController, shown: SnrzShown, route: SnrzRoute, view: SnrzRouteView?, price: (Double) -> String, time: (Long) -> String) {
    val t = FotTheme.tokens
    val run = shown.running(route)
    Column(Modifier.fillMaxWidth().testTag("snrz_page_answer"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        FotText(view?.let { SnrzWords.answer(it, run) } ?: "NO BARS", color = tint(run?.side ?: view?.zone?.side), style = t.type.title)
        val bars = shown.report.frames[route.confirm]
        FotText("${controller.symbolOf(controller.state.activePane())}, ${route.label}${bars?.let { ", after the bar that ended ${time(it.closedMs)}" }.orEmpty()}. ${controller.feedBadge(controller.state.activePane())}", color = t.colors.textSecondary, style = t.type.caption)
        if (run != null) SignalBlock(controller, run, price, time)
        else FotText(view?.let(SnrzWords::words) ?: "This market has no bars of ${route.analysis.label} or ${route.confirm.label} here.", modifier = Modifier.testTag("snrz_words"))
        if (shown.report.synthetic) FotText("These are demo bars. Nothing here is saved or counted. A live market or a dataset with 5-minute bars gives every pair.", color = t.colors.synthetic, style = t.type.caption)
    }
}

/** One signal with its plan and why it was given. */
@Composable
private fun SignalBlock(controller: TerminalController, s: SnrzSignal, price: (Double) -> String, time: (Long) -> String) {
    val t = FotTheme.tokens
    val costs = controller.readings.costsPct(s.entry)
    Column(Modifier.fillMaxWidth().testTag("snrz_signal_${s.id}"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        FotText("${if (s.long) "Buy" else "Sell"}, ${s.route.label}, ${time(s.closedMs)}", color = tint(s.side), style = t.type.body)
        FotKeyValueRow("Entry", price(s.entry))
        FotKeyValueRow(if (s.firstMs == null) "Stop" else "Stop, now at the entry", price(s.stopNow))
        FotKeyValueRow("Target 1, half", "${price(s.first)} (${times(s.times(s.first))})")
        FotKeyValueRow("Target 2, the rest", "${price(s.second)} (${times(s.times(s.second))})")
        if (costs != null) SnrzWords.costs(s, costs)?.let { FotKeyValueRow("Costs, in and out", it, mono = false, modifier = Modifier.testTag("snrz_costs")) }
        val most = controller.readings.costLimitPct()
        if (costs != null && most != null) SnrzWords.expensive(s, costs, most)?.let { FotNotice(it, testTag = "snrz_expensive") }
        FotKeyValueRow("Strength", "${s.strength} of 100, ${s.grade.label.lowercase()}", mono = false)
        FotText(went(s, time), color = t.colors.textSecondary, style = t.type.caption, modifier = Modifier.testTag("snrz_went"))
        FotBulletList(s.reasons)
        // Only the live market can be ordered, and only while the first target is still open.
        val order = controller.readings.toOrder
        if (order != null && s.end == null && s.firstMs == null && !s.synthetic && controller.readingIsLive()) {
            fun take(target: Double) { controller.snrz.close(); order(s.symbol, s.long, s.stop, target) }
            FotButton("Paper order to target 1", onClick = { take(s.first) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "snrz_order_first")
            FotButton("Paper order to target 2", onClick = { take(s.second) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "snrz_order_second")
        }
    }
}

private fun times(v: Double) = "%.1f R".format(Locale.ROOT, v)

private fun went(s: SnrzSignal, time: (Long) -> String): String = when (s.end) {
    null -> if (s.firstMs == null) "It still runs." else "The first target was reached ${time(s.firstMs!!)}. The rest still runs without risk."
    SnrzEnd.LOST -> "${s.end!!.label}, so nobody knows how it ended. It is not counted."
    else -> "${s.end!!.label}.${s.result?.let { " Result ${"%+.2f".format(Locale.ROOT, it)} times the risk, without costs." }.orEmpty()}"
}

/** Every pair at once. A tap chooses it for the chart. */
@Composable
private fun Pairs(shown: SnrzShown, snrz: ChartSnrz, price: (Double) -> String) {
    FotDisclosure("All pairs of bar sizes", initiallyExpanded = true, testTag = "snrz_pairs") {
        SnrzRoute.entries.forEach { r ->
            val v = shown.view(r)
            val run = shown.running(r)
            val words = if (v == null) "No bars of one of its sizes" else "${SnrzWords.answer(v, run)}, ${SnrzWords.line(v, run, price)}"
            FotKeyValueRow(r.label, words, mono = false, valueColor = if (run != null) tint(run.side) else null, modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Show this pair on the chart") { snrz.choose(r) }.testTag("snrz_pair_${r.name}"))
        }
    }
}

@Composable
private fun Zones(shown: SnrzShown, route: SnrzRoute, price: (Double) -> String, time: (Long) -> String) {
    val f = shown.report.frames[route.analysis] ?: return
    val now = f.price ?: return
    val zones = remember(f) { f.zones.filter { it.topic != null && !it.spent }.sortedBy { it.away(now) }.take(LISTED_ZONES) }
    FotDisclosure("Zones of ${route.analysis.label}, ${zones.size} nearest", testTag = "snrz_zones") {
        FotKeyValueRow("Trend of ${route.analysis.label}", when (f.trend) { Direction.LONG -> "Up"; Direction.SHORT -> "Down"; else -> "None" }, mono = false)
        zones.forEach { ZoneBlock(it, price, time) }
    }
}

@Composable
private fun ZoneBlock(z: SnrzZone, price: (Double) -> String, time: (Long) -> String) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().testTag("snrz_zone_${z.id}")) {
        FotText("${z.name}, ${price(z.low)} to ${price(z.high)}", color = tint(z.side), style = t.type.body)
        val what = z.topic?.about(z.side) ?: if (z.side == Direction.LONG) "a plain support" else "a plain resistance"
        FotText("${what.replaceFirstChar(Char::uppercase)}. Drawn from ${z.area.label(z.support)}. ${when (z.touches) { 0 -> "Not visited yet"; 1 -> "Visited once"; else -> "Visited ${z.touches} times" }}${if (z.spent) ", so it counts only as a target" else ""}. Known since ${time(z.sinceMs)}.",
            color = t.colors.textSecondary, style = t.type.caption)
    }
}

@Composable
private fun Signals(controller: TerminalController, shown: SnrzShown, route: SnrzRoute, view: SnrzRouteView?, price: (Double) -> String, time: (Long) -> String) {
    val t = FotTheme.tokens
    val snrz = controller.snrz
    var asks by remember { mutableStateOf(false) }
    var listed by remember(route) { mutableIntStateOf(LISTED) }
    val near = shown.report.frames[route.confirm]?.price
    val costs = near?.let { controller.readings.costsPct(it) }
    val all = shown.signals(route)
    FotDisclosure("Signals of ${route.label}, ${all.size}", testTag = "snrz_signals") {
        if (view != null) {
            FotText("On the bars that are loaded", style = t.type.label)
            FotText(SnrzTrack.of(view.signals, costs).words, color = t.colors.textSecondary, style = t.type.caption, modifier = Modifier.testTag("snrz_past"))
        }
        if (!shown.report.synthetic) {
            FotText("Found in time by this phone, all pairs of this market", style = t.type.label)
            FotText(SnrzTrack.of(shown.saved.filter { it.alertedMs != null }, costs).words, color = t.colors.textSecondary, style = t.type.caption, modifier = Modifier.testTag("snrz_track"))
        }
        if (!shown.report.synthetic) FotText("A signal of a live market is kept for good and never changes. ${shown.saved.size} are saved for this market.", color = t.colors.textMuted, style = t.type.caption, modifier = Modifier.testTag("snrz_kept"))
        all.takeLast(listed).reversed().forEach { Brief(it, price, time) { snrz.show(it.id) } }
        if (all.size > listed) FotButton("Show older signals", onClick = { listed += LISTED }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "snrz_older")
        if (shown.saved.isEmpty()) return@FotDisclosure
        if (!asks) FotButton("Delete all saved signals", onClick = { asks = true }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "snrz_forget")
        else {
            FotText("This deletes the saved SNRZ signals of every market. It cannot be undone.", color = t.colors.warning, style = t.type.caption)
            FotButton("Delete them", onClick = { asks = false; snrz.forgetSignals() }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "snrz_forget_yes")
            FotButton("Keep them", onClick = { asks = false }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "snrz_forget_no")
        }
    }
}

@Composable
private fun Brief(s: SnrzSignal, price: (Double) -> String, time: (Long) -> String, open: () -> Unit) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Show this signal", onClick = open).testTag("snrz_brief_${s.id}")) {
        FotText("${if (s.long) "Buy" else "Sell"} ${price(s.entry)}, ${time(s.closedMs)}", color = tint(s.side), style = t.type.body)
        FotText("${if (s.alertedMs != null) "Found in time. " else ""}Stop ${price(s.stop)}, targets ${price(s.first)} and ${price(s.second)}. ${went(s, time)}", color = t.colors.textSecondary, style = t.type.caption)
    }
}

private const val LISTED = 20
private const val LISTED_ZONES = 8
