package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.fot.core.designsystem.components.FotBulletList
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
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.live.BrokerHistory
import com.fot.core.p23.marketdata.live.JForexBridgeSource
import com.fot.core.p23.marketdata.live.LiveSources

private val COMMON = listOf("EURUSD", "GBPUSD", "USDJPY", "XAUUSD", "XAGUSD")
private const val SHOWN = 40

/** Dukascopy: live and past prices for the charts, through the SDK inside FOT or the Termux bridge, and the web platform of the bank. */
@Composable
internal fun DukascopySection(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    val live = controller.live
    val settings = live.settings
    val gap = Arrangement.spacedBy(FotTheme.tokens.space.space3)
    var termux by remember { mutableStateOf(settings.bridge && !settings.inApp) }
    val context = LocalContext.current
    var showImport by rememberSaveable { mutableStateOf(false) }

    FotPanelSection(
        style = FotPanelStyle.CARD, title = "Dukascopy live prices",
        subtitle = "Live and past candles of the bank with your account, through the official JForex software. It only reads prices and cannot send orders.",
    ) {
        Column(Modifier.fillMaxWidth().testTag("bridge"), verticalArrangement = gap) {
            QuantActionRow {
                QuantActionButton("Inside FOT", "bank_mode_app", { it() }, if (!termux) FotButtonVariant.PRIMARY else FotButtonVariant.SECONDARY) { termux = false }
                QuantActionButton("Termux bridge", "bank_mode_termux", { it() }, if (termux) FotButtonVariant.PRIMARY else FotButtonVariant.SECONDARY) { termux = true }
            }
            if (termux) TermuxSetup(live) else InAppSetup(live)
            if (settings.bridgeActive && settings.inApp != termux && (termux || live.inApp.phase is JForexInApp.Phase.LoggedIn)) {
                Connected(controller)
            }
            QuantActionButton(if (showImport) "Hide file import" else "Import Dukascopy files", "bank_import", { it() }) {
                showImport = !showImport
            }
            if (showImport) DatasetImportSection(controller, runAction, dukascopy = true)
            live.message?.let { FotNoticeStrip(text = it, tone = FotTone.INFO, modifier = Modifier.testTag("bridge_message")) }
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

@Composable
private fun InAppSetup(live: LiveFeedController) {
    val app = live.inApp
    if (!app.available) {
        FotNoticeStrip(text = "The SDK inside FOT needs Android 8 or later. The Termux bridge works on this phone.", tone = FotTone.WARNING)
        return
    }
    when (val phase = app.phase) {
        is JForexInApp.Phase.Working -> FotInlineLoading(label = phase.text)
        is JForexInApp.Phase.Failed -> FotNoticeStrip(text = phase.text, tone = FotTone.WARNING, modifier = Modifier.testTag("bank_failed"))
        else -> {}
    }
    val phase = app.phase
    val installed = app.installed
    if (phase is JForexInApp.Phase.Working) return
    if (phase is JForexInApp.Phase.LoggedIn) {
        QuantActionButton("Log out", "bank_logout", { it() }) { live.logoutInApp() }
        return
    }
    if (!installed) {
        FotBulletList(listOf(
            "FOT downloads the official JForex SDK from Dukascopy, about 35 MB, and checks every file.",
            "The first login turns it into Android code. That takes some minutes, once.",
            "Then log in with your demo account. Login and password stay in memory while FOT runs and are never stored.",
        ))
        QuantActionButton("Download the SDK", "bank_download", { it() }, FotButtonVariant.PRIMARY) { app.download() }
        return
    }
    if (phase is JForexInApp.Phase.Failed) {
        FotText("Repair checks each SDK file, downloads missing or damaged files and rebuilds the Android code on next login.",
            style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textMuted)
        QuantActionButton("Repair SDK", "bank_repair", { it() }) { app.download() }
    }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    FotTextField(value = user, onValueChange = { user = it.take(64) }, label = "Login of the demo account", testTag = "bank_user")
    OutlinedTextField(
        value = password, onValueChange = { if (it.length <= 128) password = it }, modifier = Modifier.fillMaxWidth().testTag("bank_password"),
        singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )
    QuantActionButton("Log in to the demo account", "bank_login", { it() }, FotButtonVariant.PRIMARY) {
        live.loginInApp(user.trim(), password)
        password = ""
    }
    FotText("A live account asks for a PIN with a picture that Android cannot show here. Use the Termux bridge for a live account.",
        style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textMuted)
}

@Composable
private fun TermuxSetup(live: LiveFeedController) {
    val settings = live.settings
    var code by remember { mutableStateOf("") }
    if (settings.bridgeActive && !settings.inApp) return
    FotBulletList(listOf(
        "Install Termux and start the bridge there. The steps are in services/jforex_bridge/README.md of the FOT repository.",
        "Log in there with your demo or live account.",
        "Copy the pairing code that the bridge shows, and connect here.",
    ))
    FotTextField(value = code, onValueChange = { code = it.take(64) }, label = if (settings.pairingCode == null) "Pairing code" else "New pairing code, or empty for the known one", testTag = "bridge_code")
    QuantActionButton("Connect", "bridge_connect", { it() }) { live.connectBridge(code); code = "" }
}

/** Status, every instrument of the bank, and the instruments of the owner. */
@Composable
private fun Connected(controller: AutonomousController) {
    val live = controller.live
    val settings = live.settings
    var symbol by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(live, settings.inApp) {
        if (live.bridgeStatus == null) live.checkBridge()
        if (live.bankInstruments.isEmpty()) live.loadBankInstruments(start = true)
    }
    when (val s = live.bridgeStatus) {
        is ProviderResult.Success -> FotKeyValueRow("Last account check", (if (s.value.connected) "Connected, " else "Waiting for the bank, ") + (if (s.value.demo) "demo account" else "live account"), modifier = Modifier.testTag("bridge_status"))
        is ProviderResult.Failure -> FotNoticeStrip(text = s.message, tone = FotTone.WARNING, modifier = Modifier.testTag("bridge_status"))
        null -> if (live.checking) FotInlineLoading(label = "Asking Dukascopy")
    }
    QuantActionRow {
        QuantActionButton("Check again", "bridge_check", { it() }) { live.checkBridge(); live.loadBankInstruments(start = live.bankInstruments.isEmpty()) }
        if (!settings.inApp) {
            QuantActionButton("Switch off", "bridge_off", { it() }) { live.disconnectBridge(forget = false) }
            QuantActionButton("Forget the code", "bridge_forget", { it() }) { live.disconnectBridge(forget = true) }
        }
    }
    val mine = settings.instruments.filter(LiveSources::isJForex).map { it.symbol.removePrefix(JForexBridgeSource.PREFIX) }.toSet()
    val all = live.bankInstruments
    if (all.isEmpty()) {
        FotTextField(value = symbol, onValueChange = { symbol = it.uppercase().take(24) }, label = "Symbol, for example EURUSD", testTag = "bridge_symbol")
        QuantActionRow {
            QuantActionButton("Add symbol", "bridge_add", { it() }) { live.add(symbol, fromBridge = true) }
            COMMON.filter { it !in mine }.forEach { name -> QuantActionButton("Add $name", "bridge_add_$name", { it() }) { live.add(name, fromBridge = true) } }
        }
    } else {
        FotText("All instruments of the bank: ${all.size}. Add the ones you want; FOT follows at most 20 at a time.", style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textSecondary)
        FotTextField(value = filter, onValueChange = { filter = it.take(24) }, label = "Search, for example USD, gold or index", testTag = "bank_filter")
        val wanted = filter.trim()
        val found = all.filter { it.symbol !in mine && (wanted.isEmpty() || it.symbol.contains(wanted, true) || it.name.contains(wanted, true) || it.type.contains(wanted, true)) }
        found.groupBy { it.type }.toSortedMap().forEach { (type, group) ->
            FotText("$type (${group.size})", style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textMuted)
            QuantActionRow {
                group.take(SHOWN).forEach { item -> QuantActionButton("Add ${item.symbol}", "bridge_add_${item.symbol}", { it() }) { live.add(item.symbol, fromBridge = true) } }
            }
            if (group.size > SHOWN) FotText("${group.size - SHOWN} more. Search to find them.", style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textMuted)
        }
    }
    settings.instruments.filter(LiveSources::isJForex).forEach { instrument ->
        val name = instrument.symbol.removePrefix(JForexBridgeSource.PREFIX)
        FotKeyValueRow(instrument.displayName, "price step ${plain(instrument.tickSize)}")
        QuantActionRow {
            QuantActionButton("Show $name on the chart", "bridge_open_$name", { it() }) { live.openOnChart(instrument.symbol) }
            QuantActionButton("Remove", "bridge_remove_$name", { it() }) { live.remove(instrument.symbol) }
        }
    }
    LivePanes(controller, bridge = true)
    KeepBarsForResearch(controller)
}

private val KEEP_FRAMES = listOf(Timeframe.M1, Timeframe.M5, Timeframe.M15, Timeframe.M30, Timeframe.H1, Timeframe.H4)
private val KEEP_DAYS = listOf(7, 30, 90, 365)

/** Keeps past bars of a pair of the bank as a dataset, so that research missions, scans and backtests can use them. */
@Composable
private fun KeepBarsForResearch(controller: AutonomousController) {
    val t = FotTheme.tokens
    val mine = controller.live.settings.instruments.filter(LiveSources::isJForex)
    if (mine.isEmpty()) return
    var market by rememberSaveable { mutableStateOf(mine.first().id.value) }
    var frame by rememberSaveable { mutableStateOf(Timeframe.H1.label) }
    var days by rememberSaveable { mutableStateOf(90) }
    val chosen = mine.firstOrNull { it.id.value == market } ?: mine.first()
    FotText("Keep past bars for research", style = t.type.label)
    FotText("Research and backtests use saved bars. FOT asks the bank for them and saves them like an imported file.", style = t.type.caption, color = t.colors.textSecondary)
    QuantActionRow { mine.forEach { i -> FotFilterChip(i.symbol.removePrefix(JForexBridgeSource.PREFIX), i.id == chosen.id, { market = i.id.value }, testTag = "keep_market_${i.symbol.removePrefix(JForexBridgeSource.PREFIX)}") } }
    fun fits(f: Timeframe, d: Int) = d * 1440 / f.minutes <= BrokerHistory.MAX_BARS
    val selected = KEEP_FRAMES.first { it.label == frame }
    QuantActionRow {
        KEEP_FRAMES.forEach { f ->
            FotFilterChip(f.label, f == selected, {
                frame = f.label
                if (!fits(f, days)) days = KEEP_DAYS.last { fits(f, it) }
            }, testTag = "keep_frame_${f.name}")
        }
    }
    QuantActionRow { KEEP_DAYS.filter { fits(selected, it) }.forEach { d -> FotFilterChip("$d days", d == days, { days = d }, testTag = "keep_days_$d") } }
    val progress = controller.brokerHistoryProgress
    if (progress != null) {
        FotInlineLoading(label = "Downloading past bars: ${progress.bars} of about ${progress.expected} bars")
        QuantActionButton("Cancel", "keep_cancel", { it() }) { controller.cancelBrokerHistory() }
    } else {
        QuantActionButton("Keep ${chosen.symbol.removePrefix(JForexBridgeSource.PREFIX)} $frame of $days days", "keep_start", { it() }, FotButtonVariant.PRIMARY) {
            controller.startBrokerHistory(chosen, selected, days)
        }
    }
    when (val last = controller.lastBrokerHistory) {
        is BrokerHistory.Outcome.Saved -> when (val r = last.result) {
            is ImportResult.Success -> FotNoticeStrip(text = "Saved ${last.bars} bars of ${r.manifest.instrument} ${r.manifest.resolution.timeframe?.label.orEmpty()}" + (if (r.deduplicated) ", the same as an earlier save" else "") + ". Research can use them now.", tone = FotTone.INFO, modifier = Modifier.testTag("keep_result"))
            is ImportResult.Rejected -> FotNoticeStrip(text = "The bars were not saved: ${r.message}", tone = FotTone.WARNING, modifier = Modifier.testTag("keep_result"))
        }
        is BrokerHistory.Outcome.Failed -> FotNoticeStrip(text = last.message, tone = FotTone.WARNING, modifier = Modifier.testTag("keep_result"))
        null -> {}
    }
}
