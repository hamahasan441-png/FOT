package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import com.fot.core.common.format.TimeFormatter
import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotDropdown
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.omega.engine.CheckState
import com.fot.core.p23.omega.orders.ClosedPosition
import com.fot.core.p23.omega.orders.JForexDemoBroker
import com.fot.core.p23.omega.orders.OrderDesk
import com.fot.core.p23.omega.orders.OrderKind
import com.fot.core.p23.omega.orders.OrderLimits
import com.fot.core.p23.omega.orders.OrderRecord
import com.fot.core.p23.omega.orders.OrderSide
import com.fot.core.p23.omega.orders.OrderTicket
import com.fot.core.p23.omega.orders.PaperBroker
import com.fot.core.p23.omega.orders.TradeMode
import java.math.BigDecimal
import java.util.Locale

private fun cash(v: Double) = String.format(Locale.ROOT, "%,.2f", v)
private fun signed(v: Double) = String.format(Locale.ROOT, "%+,.2f", v)
private fun shortest(v: Double) = BigDecimal(v.toString()).stripTrailingZeros().toPlainString()
private val NUMBER = KeyboardOptions(keyboardType = KeyboardType.Decimal)

/** The paper orders of the owner: the mode, the stop button, the form with its checks, and what is open. */
@Composable
internal fun OrdersSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    val orders = controller.orders
    DisposableEffect(orders) { orders.pageShown(true); onDispose { orders.pageShown(false) } }
    val v = orders.view
    FotPanelSection("Your paper orders", style = FotPanelStyle.CARD, testTag = "orders", subtitle = TradeMode.PAPER.about) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            FotTag(orders.badge, Modifier.testTag("orders_mode"), color = if (v?.stopped != null) t.colors.negative else t.colors.accent)
            v?.account?.let { a ->
                FotKeyValueRow("Account", a.accountId)
                FotKeyValueRow("Worth now", a.equity?.let { "${cash(it.toDouble())} ${a.currency}" } ?: "Not known now")
            } ?: FotText("The account is being read.", color = t.colors.textSecondary)
            v?.losses?.let { l -> FotKeyValueRow("Lost today / this week / from the highest value", "${signed(l.dailyPnlPct)} % / ${signed(l.weeklyPnlPct)} % / ${signed(-l.drawdownPct)} %") }
            v?.notes?.forEach { FotNotice(it, testTag = "orders_note") }
            v?.differences?.forEach { FotNotice(it, testTag = "orders_difference") }
            if (v?.stopped != null) {
                FotNotice("Orders are stopped. ${v.stopped}", tone = t.colors.negative, testTag = "orders_stopped")
                FotButton("Allow orders again", orders::allowAgain, enabled = !orders.working, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "orders_allow")
            } else FotButton("Stop all orders", orders::stopAll, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "orders_stop")
            orders.message?.let { FotNotice(it, tone = t.colors.accent, testTag = "orders_message") }
            FotHairline()
            OrderForm(orders)
            if (v != null) {
                Waiting(orders, v.waiting)
                Positions(orders, v.positions, v.account?.currency.orEmpty())
                Closed(v.closed, v.account?.currency.orEmpty())
                FotDisclosure("How paper orders are filled", testTag = "orders_rules") { FotText(PaperBroker.RULES, style = t.type.caption) }
                FotDisclosure("Record", testTag = "orders_history") {
                    if (v.history.isEmpty()) FotText("Nothing was asked yet.", style = t.type.caption)
                    v.history.take(LINES).forEach { FotText("${TimeFormatter.Utc.record(it.atMs)} ${it.what.lowercase().replaceFirstChar(Char::uppercase)}. ${it.text}", style = t.type.caption) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrderForm(orders: OrdersController) {
    val t = FotTheme.tokens
    val d = orders.draft
    val markets = orders.markets
    FotText("New order", style = t.type.label)
    if (markets.isEmpty()) return FotText("Switch live data on in Settings, Market data, and add a market. Orders need its prices.", color = t.colors.textSecondary, style = t.type.caption, modifier = Modifier.testTag("orders_no_market"))
    FotDropdown("Market", d.symbol.ifEmpty { "Choose" }, markets.map { it.displayName }, { d.symbol = markets[it].symbol }, testTag = "orders_market")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
        OrderSide.entries.forEach { s -> FotFilterChip(s.label, d.side == s, { d.side = s }, testTag = "orders_side_${s.name}") }
        OrderKind.entries.forEach { k -> FotFilterChip(k.label, d.kind == k, { d.kind = k }, testTag = "orders_kind_${k.name}") }
    }
    if (d.kind != OrderKind.MARKET) FotTextField(d.price, { d.price = it }, "Price of the order", keyboardOptions = NUMBER, testTag = "orders_price")
    FotTextField(d.stop, { d.stop = it }, "Stop", keyboardOptions = NUMBER, testTag = "orders_stop_price")
    FotTextField(d.target, { d.target = it }, "Target", keyboardOptions = NUMBER, testTag = "orders_target")
    FotTextField(d.lots, { d.lots = it }, "Size", keyboardOptions = NUMBER, testTag = "orders_size")
    QuantActionRow {
        FotButton("Largest allowed size", orders::largest, enabled = !orders.working && d.symbol.isNotEmpty(), variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "orders_largest")
        FotButton("Check", orders::check, enabled = !orders.working && d.symbol.isNotEmpty(), loading = orders.working, size = FotButtonSize.SMALL, testTag = "orders_check")
    }
    orders.ticket?.let { Ticket(orders, it) }
}

/** The result of the check. Only here the owner can send, and only an order that passed. */
@Composable
private fun Ticket(orders: OrdersController, ticket: OrderTicket) {
    val t = FotTheme.tokens
    val r = ticket.result
    Column(Modifier.fillMaxWidth().testTag("orders_ticket"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        if (r.allowed) {
            FotText("${TradeMode.PAPER.label} order: ${OrderDesk.text(ticket.ask)}", style = t.type.body)
            r.risk?.let { FotKeyValueRow("Lost at the stop, with fees", "${cash(it)} ${r.currency.orEmpty()}") }
            r.warnings.forEach { FotNotice(it) }
            FotButton("Send this paper order", orders::send, enabled = !orders.working, size = FotButtonSize.SMALL, testTag = "orders_send")
            FotText("The same checks run again when you send it. After ${OrderDesk.TICKET_MS / 1000} seconds it has to be checked again.", style = t.type.caption, color = t.colors.textMuted)
        } else {
            FotText("This order cannot be sent.", style = t.type.label, color = t.colors.negative)
            Column(Modifier.testTag("orders_reasons")) { FotBulletList(r.stops.map { "${it.name}: ${it.text}" }, color = t.colors.negative) }
        }
        FotDisclosure("All checks, ${r.checks.size}", testTag = "orders_checks") {
            r.checks.forEach { c -> FotKeyValueRow(c.name, when (c.state) { CheckState.PASS -> "Passed"; CheckState.BLOCK -> "Stopped"; CheckState.UNKNOWN -> "Not known" }, mono = false,
                valueColor = if (c.state == CheckState.PASS) null else t.colors.negative) }
        }
    }
}

@Composable
private fun Waiting(orders: OrdersController, all: List<OrderRecord>) {
    val t = FotTheme.tokens
    if (all.isEmpty()) return
    FotHairline()
    FotText("Waiting orders", style = t.type.label)
    all.forEach { o ->
        Column(Modifier.fillMaxWidth().testTag("orders_waiting_${o.id}")) {
            FotText(OrderDesk.text(o.ask), style = t.type.body)
            FotText(if (o.cancelAskedMs != null) "Not confirmed as cancelled yet. It can still be filled." else "${o.state.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)}. ${o.note}".trim(), style = t.type.caption, color = t.colors.textSecondary)
            FotButton("Cancel the order", { orders.cancel(o.id) }, enabled = !orders.working, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "orders_cancel_${o.id}")
        }
    }
}

@Composable
private fun Positions(orders: OrdersController, all: List<OpenPosition>, currency: String) {
    val t = FotTheme.tokens
    if (all.isEmpty()) return
    FotHairline()
    FotText("Open positions", style = t.type.label)
    FotText("Cancelling orders does not close a position. The phone watches the stop only while FOT is open.", style = t.type.caption, color = t.colors.textSecondary)
    all.forEach { o ->
        val p = o.position
        var asks by remember(p.id) { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().testTag("orders_position_${p.id}")) {
            FotText("${p.side.label} ${shortest(p.lots)} ${p.symbol} at ${shortest(p.entry)}", style = t.type.body)
            FotKeyValueRow("Stop / target", "${p.stop?.let(::shortest) ?: "none"} / ${p.target?.let(::shortest) ?: "none"}")
            FotKeyValueRow("If closed now", o.worth?.let { "${signed(it)} $currency" } ?: "Not known now", valueColor = o.worth?.let { if (it < 0) t.colors.negative else t.colors.positive })
            if (!asks) FotButton("Close the position", { asks = true }, enabled = !orders.working, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "orders_close_${p.id}")
            else QuantActionRow {
                FotButton("Close it at the price of now", { asks = false; orders.close(p.id) }, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "orders_close_yes_${p.id}")
                FotButton("Keep it", { asks = false }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
            }
        }
    }
}

@Composable
private fun Closed(all: List<ClosedPosition>, currency: String) {
    if (all.isEmpty()) return
    val t = FotTheme.tokens
    FotDisclosure("Finished trades, ${all.size}", testTag = "orders_closed") {
        all.forEach { c ->
            FotKeyValueRow("${c.side.label} ${shortest(c.lots)} ${c.symbol}, ${c.why.lowercase()}", "${signed(c.result)} $currency", valueColor = if (c.result < 0) t.colors.negative else t.colors.positive)
        }
    }
}

/** The limits of the owner for every order, and what the other modes of an account need. */
@Composable
internal fun OrderLimitsSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    val orders = controller.orders
    DisposableEffect(orders) { orders.pageShown(true); onDispose { orders.pageShown(false) } }
    val saved = orders.view?.limits
    FotPanelSection("Limits for your orders", style = FotPanelStyle.CARD, testTag = "order_limits",
        subtitle = "Every order has to keep all of them. Only you can change them here. No AI and no research can.") {
        if (saved == null) return@FotPanelSection FotText("The limits are being read.", color = t.colors.textSecondary)
        val rows = remember(saved) { LIMITS.map { it to mutableStateOf(shortest(it.get(saved))) } }
        var more by remember(saved) { mutableStateOf(saved.moreAfterLoss) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            rows.forEach { (row, text) -> FotTextField(text.value, { text.value = it }, row.label, keyboardOptions = NUMBER, testTag = "limit_${row.tag}") }
            QuantActionRow { FotFilterChip("Allow larger orders after a loss", more, { more = !more }, testTag = "limit_after_loss") }
            FotText("It is off, because doubling after a loss is the fastest way to lose an account.", style = t.type.caption, color = t.colors.textSecondary)
            val numbers = rows.map { (_, text) -> text.value.trim().replace(',', '.').toDoubleOrNull() }
            val next = if (numbers.any { it == null }) null else rows.foldIndexed(saved.copy(moreAfterLoss = more)) { i, l, (row, _) -> row.set(l, numbers[i]!!) }
            val problem = if (next == null) "Every limit needs a number." else next.problems().firstOrNull()
            problem?.let { FotNotice(it, testTag = "limits_problem") }
            FotButton("Save the limits", { next?.let(orders::change) }, enabled = problem == null && next != saved && !orders.working, size = FotButtonSize.SMALL, testTag = "limits_save")
            orders.message?.let { FotNotice(it, tone = t.colors.accent, testTag = "limits_message") }
            FotHairline()
            NewAccount(orders)
            FotHairline()
            FotText("Where orders can go", style = t.type.label)
            FotKeyValueRow(TradeMode.PAPER.label, "On. ${TradeMode.PAPER.about}", mono = false)
            FotKeyValueRow(TradeMode.DEMO.label, JForexDemoBroker.WHY_LOCKED, mono = false)
            FotKeyValueRow("Real money", "Not part of FOT. No code can send such an order.", mono = false)
        }
    }
}

@Composable
private fun NewAccount(orders: OrdersController) {
    val t = FotTheme.tokens
    var asks by remember { mutableStateOf(false) }
    var money by remember { mutableStateOf("100000") }
    QuantActionRow {
        FotButton("Count losses from now", orders::countFromNow, enabled = !orders.working, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "limits_count")
        if (!asks) FotButton("New paper account", { asks = true }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "account_new")
    }
    if (!asks) return
    FotText("The account of now ends with its open positions. Its trades stay in the record.", style = t.type.caption, color = t.colors.warning)
    FotTextField(money, { money = it }, "Money at the start, US dollars", keyboardOptions = NUMBER, testTag = "account_money")
    QuantActionRow {
        FotButton("Begin it", { asks = false; money.trim().toDoubleOrNull()?.let(orders::newAccount) }, enabled = (money.trim().toDoubleOrNull() ?: 0.0) > 0, size = FotButtonSize.SMALL, testTag = "account_begin")
        FotButton("Keep the account of now", { asks = false }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL)
    }
}

private class LimitRow(val tag: String, val label: String, val get: (OrderLimits) -> Double, val set: (OrderLimits, Double) -> OrderLimits)

private val LIMITS = listOf(
    LimitRow("risk", "Loss of one order at its stop, % of the account", { it.riskPct }, { l, v -> l.copy(riskPct = v) }),
    LimitRow("day", "Loss in one day, %", { it.dayLossPct }, { l, v -> l.copy(dayLossPct = v) }),
    LimitRow("week", "Loss in one week, %", { it.weekLossPct }, { l, v -> l.copy(weekLossPct = v) }),
    LimitRow("drawdown", "Loss from the highest value, %", { it.drawdownPct }, { l, v -> l.copy(drawdownPct = v) }),
    LimitRow("leverage", "Everything open, times the account", { it.leverage }, { l, v -> l.copy(leverage = v) }),
    LimitRow("market", "One market, times the account", { it.oneMarket }, { l, v -> l.copy(oneMarket = v) }),
    LimitRow("spread", "Spread, % of the way to the stop", { it.spreadOfStopPct }, { l, v -> l.copy(spreadOfStopPct = v) }),
    LimitRow("costs", "Spread and fees, in and out, % of the risk", { it.costOfRiskPct }, { l, v -> l.copy(costOfRiskPct = v) }),
    LimitRow("reward", "Target, at least so many times the risk", { it.rewardToRisk }, { l, v -> l.copy(rewardToRisk = v) }),
    LimitRow("age", "Age of the price, seconds", { it.quoteAgeMs / 1000.0 }, { l, v -> l.copy(quoteAgeMs = (v * 1000).coerceIn(0.0, 1e9).toLong()) }),
    LimitRow("minute", "Orders in one minute", { it.ordersPerMinute.toDouble() }, { l, v -> l.copy(ordersPerMinute = whole(v)) }),
    LimitRow("day_orders", "Orders in 24 hours", { it.ordersPerDay.toDouble() }, { l, v -> l.copy(ordersPerDay = whole(v)) }),
    LimitRow("open", "Waiting orders at the same time", { it.openOrders.toDouble() }, { l, v -> l.copy(openOrders = whole(v)) }),
)

/** A part of an order is no number of orders, so it counts as none and the limits say that it is wrong. */
private fun whole(v: Double) = if (v == Math.rint(v) && v in 0.0..1e6) v.toInt() else 0

private const val LINES = 30
