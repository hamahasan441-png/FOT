package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.marketdata.ProviderResult
import com.fot.core.p23.marketdata.live.JForexBridgeSource
import com.fot.core.p23.marketdata.live.LiveSources

private val COMMON = listOf("EURUSD", "GBPUSD", "USDJPY", "XAUUSD", "XAGUSD")

/** The two ways to Dukascopy: live prices for the charts through the JForex bridge, and the web platform of the bank. */
@Composable
internal fun DukascopySection(controller: AutonomousController) {
    val live = controller.live
    val settings = live.settings
    val gap = Arrangement.spacedBy(FotTheme.tokens.space.space3)
    var code by remember { mutableStateOf("") }
    var symbol by remember { mutableStateOf("") }
    val context = LocalContext.current

    FotPanelSection(
        style = FotPanelStyle.CARD, title = "Dukascopy live prices",
        subtitle = "The JForex bridge runs in Termux on this phone. It logs in to your demo or live account with the official software of the bank and gives FOT prices only. FOT never sees your login, and the bridge cannot send orders.",
    ) {
        Column(Modifier.fillMaxWidth().testTag("bridge"), verticalArrangement = gap) {
            if (!settings.bridgeActive) {
                FotBulletList(listOf(
                    "Install Termux and start the bridge there. The steps are in services/jforex_bridge/README.md of the FOT repository.",
                    "Log in there with your demo or live account.",
                    "Copy the pairing code that the bridge shows, and connect here.",
                ))
                FotTextField(value = code, onValueChange = { code = it.take(64) }, label = if (settings.pairingCode == null) "Pairing code" else "New pairing code, or empty for the known one", testTag = "bridge_code")
                QuantActionButton("Connect", "bridge_connect", { it() }) { live.connectBridge(code); code = "" }
            } else {
                LaunchedEffect(live) { if (live.bridgeStatus == null) live.checkBridge() }
                when (val s = live.bridgeStatus) {
                    is ProviderResult.Success -> FotKeyValueRow("Bridge", (if (s.value.connected) "Connected, " else "Waiting for the bank, ") + (if (s.value.demo) "demo account" else "live account"), modifier = Modifier.testTag("bridge_status"))
                    is ProviderResult.Failure -> FotNoticeStrip(text = s.message, tone = FotTone.WARNING, modifier = Modifier.testTag("bridge_status"))
                    null -> if (live.checking) FotInlineLoading(label = "Asking the bridge")
                }
                QuantActionRow {
                    QuantActionButton("Check again", "bridge_check", { it() }) { live.checkBridge() }
                    QuantActionButton("Switch off", "bridge_off", { it() }) { live.disconnectBridge(forget = false) }
                    QuantActionButton("Forget the code", "bridge_forget", { it() }) { live.disconnectBridge(forget = true) }
                }
                FotTextField(value = symbol, onValueChange = { symbol = it.uppercase().take(24) }, label = "Symbol, for example EURUSD", testTag = "bridge_symbol")
                QuantActionRow {
                    QuantActionButton("Add symbol", "bridge_add", { it() }) { live.add(symbol, fromBridge = true) }
                    COMMON.filter { name -> settings.instruments.none { it.id.value == JForexBridgeSource.PREFIX + name } }
                        .forEach { name -> QuantActionButton("Add $name", "bridge_add_$name", { it() }) { live.add(name, fromBridge = true) } }
                }
            }
            live.message?.let { FotNoticeStrip(text = it, tone = FotTone.INFO, modifier = Modifier.testTag("bridge_message")) }
            settings.instruments.filter(LiveSources::isJForex).forEach { instrument ->
                val name = instrument.symbol.removePrefix(JForexBridgeSource.PREFIX)
                FotKeyValueRow(instrument.displayName, "price step ${plain(instrument.tickSize)}")
                QuantActionRow {
                    QuantActionButton("Show $name on the chart", "bridge_open_$name", { it() }) { live.openOnChart(instrument.symbol) }
                    QuantActionButton("Remove", "bridge_remove_$name", { it() }) { live.remove(instrument.symbol) }
                }
            }
            LivePanes(controller, bridge = true)
        }
    }

    FotPanelSection(
        style = FotPanelStyle.CARD, title = "Dukascopy web platform",
        subtitle = "The own page of the bank, with your login. FOT reads nothing from it and puts nothing into it, so its prices do not reach the FOT chart. Orders that you place there go to the bank, and on a live account they use real money.",
    ) {
        QuantActionRow {
            BankPage.entries.forEach { page -> QuantActionButton(page.label, "bank_page_${page.name.lowercase()}", { it() }) { context.startActivity(DukascopyWebActivity.intent(context, page)) } }
        }
    }
}
