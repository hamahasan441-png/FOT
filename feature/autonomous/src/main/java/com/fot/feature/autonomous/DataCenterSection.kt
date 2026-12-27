package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotKeyValueRow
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
    controller.revision
    val t = FotTheme.tokens
    val live = controller.live
    val settings = live.settings
    var frameName by rememberSaveable { mutableStateOf(Timeframe.H1.name) }
    var search by rememberSaveable { mutableStateOf("") }
    val frame = Timeframe.valueOf(frameName)
    val busy = controller.historyBatch != null || controller.brokerHistoryProgress != null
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
            FotTextField(value = search, onValueChange = { search = it.take(24) }, label = "Find a pair of a broker, for example JPY or SOL", testTag = "data_center_search")
            AutoHistoryStatus(controller, "data_center")
            val groups = controller.dataCenterPairs(search)
            val now = controller.terminal.realNowMs()
            groups.forEach { (group, pairs) ->
                FotText("$group (${pairs.size})", style = t.type.label, color = t.colors.textSecondary, modifier = Modifier.testTag("data_center_group_$group"))
                pairs.forEach { symbol ->
                    val kept = controller.storedHistory(symbol, frame)
                    val text = if (kept == null) "Nothing stored" else
                        "${AutoHistory.days(kept)} days to ${DAY.format(Instant.ofEpochMilli(kept.timeRangeUtc.lastEventMs))}" + if (AutoHistory.stale(kept, now)) ", old" else ""
                    FotKeyValueRow(symbol, text, mono = false, modifier = Modifier.testTag("data_center_row_$symbol"))
                }
                QuantActionRow {
                    pairs.forEach { symbol ->
                        QuantActionButton(if (controller.storedHistory(symbol, frame) == null) "Get $symbol" else "Update $symbol", "data_center_get_$symbol", { if (!busy) it() }) {
                            controller.updateHistory(listOf(symbol), frame)
                        }
                    }
                }
            }
            QuantActionRow {
                if (busy) QuantActionButton("Stop", "data_center_stop", { it() }) { controller.cancelBrokerHistory() }
                else QuantActionButton("Update every pair here", "data_center_update_all", { it() }, FotButtonVariant.PRIMARY) {
                    controller.updateHistory(groups.flatMap { it.second }, frame)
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
