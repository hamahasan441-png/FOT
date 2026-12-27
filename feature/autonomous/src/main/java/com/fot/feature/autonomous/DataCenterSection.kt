package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotListRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.AutoHistory
import com.fot.core.p23.marketdata.live.Broker
import com.fot.core.p23.marketdata.live.Brokers
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val CENTER_FRAMES = listOf(Timeframe.M15, Timeframe.H1, Timeframe.H4, Timeframe.D1)
private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneOffset.UTC)

/**
 * Every pair by group, with the past bars that are stored of it, and where FOT takes more. Tests of the lab and research
 * missions download what they lack by themselves; here the owner can bring pairs up to date before.
 */
@Composable
internal fun DataCenterSection(controller: AutonomousController) {
    val revision = controller.revision
    val t = FotTheme.tokens
    val live = controller.live
    val settings = live.settings
    var frameName by rememberSaveable { mutableStateOf(Timeframe.H1.name) }
    var search by rememberSaveable { mutableStateOf("") }
    val frame = Timeframe.valueOf(frameName)
    val busy = controller.historyBatch != null || controller.brokerHistoryProgress != null
    // The catalog is on the storage of the phone: read once per change, not once per row.
    val datasets = remember(revision) { controller.storedDatasets() }
    val pairs = remember(datasets, search, live.settings, live.offered()) { controller.dataCenterPairs(search, datasets) }
    FotPanelSection(
        style = FotPanelStyle.CARD,
        title = "Data center",
        subtitle = "Past bars of every pair for backtests, walk-forward and research. Forex, metals, indices and commodities come from Dukascopy with your demo login, crypto from the public market data of Binance. The free data feed of the bank is not used: its terms allow no download by an app.",
    ) {
        Column(Modifier.fillMaxWidth().testTag("data_center"), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            FotFilterChip(text = "Download by itself for tests and missions", selected = settings.autoHistory, onClick = { live.setAutoHistory(!settings.autoHistory) }, testTag = "data_center_auto")
            FotKeyValueRow("Dukascopy", if (live.historyReady(Broker.DUKASCOPY)) "Logged in, ready" else "Not logged in. Log in to the demo under Dukascopy, Inside FOT", mono = false, modifier = Modifier.testTag("data_center_source_dukascopy"))
            FotKeyValueRow("Binance", if (live.historyReady(Broker.BINANCE)) "On, ready" else "Off. Accept the terms and switch live data on under Live crypto candles", mono = false, modifier = Modifier.testTag("data_center_source_binance"))
            QuantActionRow { CENTER_FRAMES.forEach { f -> FotFilterChip(f.label, f == frame, { frameName = f.name }, testTag = "data_center_frame_${f.name}") } }
            FotText(
                "A test takes ${AutoHistory.defaultDays(frame)} days of ${frame.label} bars. A stored history that covers most of them and ends within three days is used as it is.",
                style = t.type.caption, color = t.colors.textSecondary,
            )
            FotTextField(
                value = search, onValueChange = { search = it.take(24) }, label = "Search pairs: a symbol or a name, for example JPY, gold or NAS100",
                supportingText = "${pairs.shown} / ${pairs.total} pairs" + if (pairs.matching > pairs.shown) ". The first ${pairs.shown} of ${pairs.matching} are here; write more of the name." else "",
                testTag = "data_center_search",
            )
            AutoHistoryStatus(controller, "data_center")
            val now = controller.terminal.realNowMs()
            if (pairs.shown == 0) FotText("No pair that FOT knows has this name.", style = t.type.caption, color = t.colors.textSecondary, modifier = Modifier.testTag("data_center_none"))
            pairs.groups.forEach { (group, symbols) ->
                FotText("$group (${symbols.size})", style = t.type.label, color = t.colors.textSecondary, modifier = Modifier.testTag("data_center_group_$group"))
                symbols.forEach { symbol ->
                    val kept = AutoHistory.best(symbol, frame, datasets)
                    val text = if (kept == null) "Nothing stored" else
                        "${AutoHistory.days(kept)} days to ${DAY.format(Instant.ofEpochMilli(kept.timeRangeUtc.lastEventMs))}" + if (AutoHistory.stale(kept, now)) ", old" else ""
                    FotListRow(
                        title = Brokers.dukascopy(symbol)?.label ?: symbol,
                        subtitle = (if (Brokers.dukascopy(symbol)?.let { it.short != symbol } == true) "$symbol · " else "") + text,
                        trailingText = if (kept == null) "Get" else "Update",
                        onClick = { controller.updateHistory(listOf(symbol), frame) },
                        enabled = !busy,
                        modifier = Modifier.testTag("data_center_row_$symbol"),
                    )
                }
            }
            QuantActionRow {
                if (busy) QuantActionButton("Stop", "data_center_stop", { it() }) { controller.cancelBrokerHistory() }
                else QuantActionButton("Update every pair here", "data_center_update_all", { it() }, FotButtonVariant.PRIMARY) {
                    controller.updateHistory(pairs.groups.flatMap { it.second }, frame)
                }
            }
        }
    }
}

/** What the automatic download of past bars does now, or did last. */
@Composable
internal fun AutoHistoryStatus(controller: AutonomousController, tag: String) {
    val progress = controller.brokerHistoryProgress
    val note = controller.autoHistoryNote
    controller.historyBatch?.let { FotText("Bringing up to date: $it", style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textSecondary, modifier = Modifier.testTag("${tag}_batch")) }
    when {
        progress != null -> FotInlineLoading(
            label = (note ?: "Downloading past bars.") + if (progress.expected > 0) " ${progress.bars} of about ${progress.expected} bars." else "",
            modifier = Modifier.testTag("${tag}_progress"),
        )
        note != null -> FotNoticeStrip(text = note, tone = FotTone.INFO, modifier = Modifier.testTag("${tag}_note"))
    }
}
