package com.fot.feature.autonomous

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.desk.AccountPoint
import com.fot.core.p23.desk.DeskEvidence
import com.fot.core.p23.desk.PaperDesk
import com.fot.core.p23.desk.SlotKind
import com.fot.core.p23.desk.SlotScore
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Up to ten strategies on one simulated account, and the switch that keeps them going without the app. */
@Composable
internal fun DeskSection(controller: AutonomousController) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val control = controller.desk
    val desk = control.desk
    val revision = control.revision
    FotPanelSection(title = "Paper desk", style = FotPanelStyle.CARD, testTag = "desk_section",
        subtitle = "Up to ${PaperDesk.SLOTS} strategies at the same time on one simulated account. No order leaves the phone.") {
        if (desk == null) { FotEmptyState(null, "The desk is being read.", compact = true); return@FotPanelSection }
        val state = desk.state
        val board = remember(desk, revision) { desk.board() }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
            FotKeyValueRow("Status", status(control, desk), mono = false, valueColor = if (state.stopped || control.waiting != null) colors.warning else colors.textPrimary)
            if (state.account.isNotEmpty()) Account(control, state.account.last())
            desk.warning?.let { FotNotice(it, tone = colors.warning, testTag = "desk_warning") }
            (control.working ?: control.message)?.let { FotNotice(it, tone = colors.info, testTag = "desk_message") }

            QuantActionRow {
                if (state.stopped) FotButton("Start again", onClick = control::start, enabled = control.working == null, size = FotButtonSize.SMALL, testTag = "desk_start")
                else FotButton("Stop everything", onClick = control::stopEverything, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "desk_stop")
                if (desk.freeSlot() != null) FotButton("Fill free slots with observers", onClick = control::fillWithObservers, enabled = control.working == null, variant = FotButtonVariant.SECONDARY,
                    size = FotButtonSize.SMALL, testTag = "desk_fill")
            }
            Background(control, state.continuous, state.onlyCharging)

            Text("Slots", style = tokens.type.label, color = colors.textSecondary)
            if (state.slots.isEmpty()) Text("No slot is used yet. Observers are simple known rules to compare with; they trade small. A contender is a rule of yours that passed its tests.", style = tokens.type.caption, color = colors.textMuted)
            board.summary?.let { Text(it, Modifier.testTag("desk_board"), style = tokens.type.caption, color = colors.textSecondary) }
            board.scores.forEach { FotHairline(); Slot(control, desk, it) }
            Contenders(controller, control, desk)
        }
    }
}

private fun status(control: DeskController, desk: PaperDesk): String = when {
    desk.state.stopped -> "Stopped by you"
    desk.state.slots.isEmpty() -> "Empty"
    control.waiting != null -> "Waits. ${control.waiting}"
    else -> listOfNotNull("Runs", control.nextLookMs?.let { "next look ${clock(it)}" }).joinToString(" · ")
}

private fun clock(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))
private fun signed(x: Double) = String.format(Locale.ROOT, "%+.2f %%", x)

@Composable
private fun Account(control: DeskController, now: AccountPoint) {
    val colors = FotTheme.tokens.colors
    val limits = PaperDesk.LIMITS
    val risk = now.riskAt(now.timeMs - 1)
    val week = risk.weeklyPnlPct
    FotKeyValueRow("Account", "${fmt(now.equity)} of ${fmt(PaperDesk.START)}")
    FotKeyValueRow("Today / this week", "${signed((now.equity - now.dayStart) / now.dayStart * 100)} / ${signed((now.equity - now.weekStart) / now.weekStart * 100)}")
    FotKeyValueRow("Largest loss from the highest value", signed(-now.drawdownPct))
    FotKeyValueRow("No new trades after a loss of", "${fmtPct(limits.maxDailyLossPct)} in a day, ${fmtPct(limits.maxWeeklyLossPct)} in a week, ${fmtPct(limits.maxDrawdownPct)} from the highest value", mono = false)
    when {
        risk.drawdownPct >= limits.maxDrawdownPct -> {
            FotNotice("The account lost ${fmtPct(limits.maxDrawdownPct)} from its highest value. No strategy opens a trade until you start the count again.", tone = colors.negative, testTag = "desk_limit")
            FotButton("Count from today's value", onClick = control::startNewPeak, enabled = control.working == null, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "desk_new_peak")
        }
        week <= -limits.maxWeeklyLossPct -> FotNotice("The limit of the week is reached. New trades begin on Monday, UTC.", tone = colors.warning, testTag = "desk_limit")
        risk.dailyPnlPct <= -limits.maxDailyLossPct -> FotNotice("The limit of the day is reached. New trades begin tomorrow, UTC.", tone = colors.warning, testTag = "desk_limit")
    }
}

/** The switch for the background. Android 13 and later ask the owner before an app may show its notification. */
@Composable
private fun Background(control: DeskController, continuous: Boolean, onlyCharging: Boolean) {
    val tokens = FotTheme.tokens
    var hidden by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed -> hidden = !allowed; control.setContinuous(true) }
    QuantActionRow {
        FotFilterChip("Go on when the app is closed", continuous, {
            if (!continuous && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else control.setContinuous(!continuous)
        }, testTag = "desk_background")
        if (continuous) FotFilterChip("Only while it charges", onlyCharging, { control.setOnlyCharging(!onlyCharging) }, testTag = "desk_charging")
    }
    Text(
        if (continuous) "A notification stays while the desk runs, and it has a stop button. The phone wakes up when a candle ends, which uses battery."
        else "The desk follows the market while the app is open. After a pause it takes every missed candle in, and the trades are the same.",
        style = tokens.type.caption, color = tokens.colors.textMuted,
    )
    if (hidden) FotNotice("Android hides the notification of FOT. The desk runs all the same; stop it here or allow notifications in the settings of the phone.", tone = tokens.colors.warning, testTag = "desk_hidden")
}

@Composable
private fun Slot(control: DeskController, desk: PaperDesk, score: SlotScore) {
    val tokens = FotTheme.tokens
    val colors = tokens.colors
    val slot = score.slot
    val evidence = score.evidence
    Column(Modifier.fillMaxWidth().testTag("desk_slot_${slot.number}"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
            Text("${slot.number}. ${slot.name}", Modifier.weight(1f), style = tokens.type.body, color = colors.textPrimary)
            FotBadge(slot.kind.label, if (slot.kind == SlotKind.CONTENDER) FotTone.INFO else FotTone.NEUTRAL)
        }
        FotKeyValueRow("Market", slot.series.label)
        FotKeyValueRow("Now", slot.session.position?.let { "${it.direction.name.lowercase().replaceFirstChar(Char::uppercase)} from ${fmt(it.entryPrice)}, stop ${fmt(it.currentStop)}, target ${fmt(it.target)}" }
            ?: if (slot.session.pendingEntry != null) "Enters at the next open" else "No open trade", mono = false)
        FotKeyValueRow("Finished trades", result(evidence), mono = false)
        Text(score.text, Modifier.testTag("desk_verdict_${slot.number}"), style = tokens.type.caption, color = colors.textSecondary)
        if (evidence.leftOut > 0) Text("${evidence.leftOut} more do not count: you closed them, or the app traded differently then.", style = tokens.type.caption, color = colors.textMuted)
        (slot.ending?.let { "It ends when its open trade is closed. $it." } ?: desk.broken[slot.id] ?: desk.problems[slot.series])
            ?.let { Text(it, style = tokens.type.caption, color = colors.warning) }
        FotButton(if (slot.ending == null) "End" else "End now at the last price", onClick = { control.remove(slot) }, enabled = control.working == null, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "desk_end_${slot.number}")
    }
}

/** In R, the amount that a trade puts at risk, so that small and large trades compare. */
private fun result(e: DeskEvidence): String = when (val mean = e.meanR) {
    null -> "None yet"
    else -> "${e.trades.size}, on average ${String.format(Locale.ROOT, "%+.2f", mean)} R"
}

@Composable
private fun Contenders(controller: AutonomousController, control: DeskController, desk: PaperDesk) {
    val tokens = FotTheme.tokens
    val ready = remember(controller.revision, control.revision) { control.contenders() }
    FotHairline()
    Text("Contenders", style = tokens.type.label, color = tokens.colors.textSecondary)
    when {
        ready.isEmpty() -> Text("No tested rule waits for a slot. A rule from a research mission can take one after it passed its tests.", style = tokens.type.caption, color = tokens.colors.textMuted)
        desk.freeSlot() == null -> Text("${ready.size} tested ${if (ready.size == 1) "rule waits" else "rules wait"} for a slot. End an observer first.", style = tokens.type.caption, color = tokens.colors.textMuted)
        else -> ready.forEach { v ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(v.name, Modifier.weight(1f), style = tokens.type.body, color = tokens.colors.textPrimary)
                FotButton("Add", onClick = { control.addContender(v) }, enabled = control.working == null, size = FotButtonSize.SMALL, testTag = "desk_add_${v.strategyVersion}")
            }
        }
    }
}
