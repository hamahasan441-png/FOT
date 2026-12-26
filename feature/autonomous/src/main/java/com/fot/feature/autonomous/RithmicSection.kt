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
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.RithmicAdapter
import com.fot.core.p23.marketdata.live.Broker
import com.fot.core.p23.marketdata.live.Brokers

/**
 * Rithmic: the futures it carries, and what a connection needs. FOT has no connection to it, so there is no login here
 * and no pair can be opened; the list shows what a connection would bring.
 */
@Composable
internal fun RithmicSection() {
    val t = FotTheme.tokens
    val all = Brokers.known(Broker.RITHMIC)
    var filter by rememberSaveable { mutableStateOf("") }
    FotPanelSection(
        style = FotPanelStyle.CARD, title = "Rithmic futures",
        subtitle = "Trades, bid and ask and depth of futures exchanges, through a futures broker or a funded-account firm that clears through Rithmic.",
        testTag = "rithmic",
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            FotNoticeStrip(text = "Not connected. Rithmic lets an app log in only after the app passed its conformance test, and FOT has not taken it. So FOT asks for no Rithmic login.", tone = FotTone.WARNING, modifier = Modifier.testTag("rithmic_state"))
            FotText("What a connection needs", style = t.type.label)
            FotBulletList(RithmicAdapter.needs)
            FotText("${all.size} futures of CME Group that Rithmic carries. The months of each, and the futures of other exchanges, would come from Rithmic after a login.",
                style = t.type.caption, color = t.colors.textSecondary)
            FotTextField(value = filter, onValueChange = { filter = it.take(24) }, label = "Search, for example gold, ES or index", testTag = "rithmic_filter")
            val wanted = filter.trim()
            all.filter { wanted.isEmpty() || it.symbol.contains(wanted, true) || it.name.contains(wanted, true) || it.type.contains(wanted, true) }
                .groupBy { it.type }.forEach { (type, group) ->
                    FotText("$type (${group.size})", style = t.type.caption, color = t.colors.textMuted)
                    group.forEach { FotKeyValueRow(it.symbol, "${it.name}, ${it.exchange}", modifier = Modifier.testTag("rithmic_pair_${it.symbol}")) }
                }
        }
    }
}
