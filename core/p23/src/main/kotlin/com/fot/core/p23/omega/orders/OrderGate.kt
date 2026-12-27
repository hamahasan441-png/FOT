package com.fot.core.p23.omega.orders

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.paper.SharedPaperRisk
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.events.AccountSnapshot
import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.marketdata.events.ContractSpec
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.omega.engine.Check
import com.fot.core.p23.omega.engine.CheckState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round

/** Everything that the gate looks at. What is null is not known, and what is not known stops an order. */
class GateInput(
    val ask: OrderAsk,
    val mode: TradeMode,
    val limits: OrderLimits,
    val nowMs: Long,
    /** Why the owner allows no order now, or null. */
    val stopped: String?,
    /** True when the orders and positions of the broker were compared with the own list since the last connection. */
    val compared: Boolean,
    val account: AccountSnapshot?,
    /** What the account lost today, this week and from its highest value. */
    val losses: SharedPaperRisk?,
    val quote: Quote?,
    val contract: ContractSpec?,
    val contractOf: (String) -> ContractSpec?,
    val rate: (String, String) -> Double?,
    /** The fee of one fill in percent, or null when it is not known. */
    val feePct: Double?,
    val positions: List<BrokerPosition>?,
    val closed: List<ClosedPosition>?,
    val records: List<OrderRecord>,
)

/** The fixed checks before every order, in every mode. It has no memory and calls nothing, so the same input gives the same answer. */
object OrderGate {
    const val ACCOUNT_AGE_MS = 60_000L
    /** Two equal orders within this time are one order that was pressed twice. */
    const val TWICE_MS = 10_000L
    private const val DAY_MS = 86_400_000L

    fun check(x: GateInput): GateResult {
        val checks = ArrayList<Check>()
        val warnings = ArrayList<String>()
        fun add(name: String, ok: Boolean?, good: String, bad: String) = checks.add(Check(name, if (ok == null) CheckState.UNKNOWN else if (ok) CheckState.PASS else CheckState.BLOCK, if (ok == true) good else bad))
        val a = x.ask
        val now = x.nowMs

        add("Stop button", x.stopped == null, "Orders are allowed.", "Orders are stopped: ${x.stopped}")
        x.limits.problems().let { p -> add("Limits", p.isEmpty(), "The limits are complete.", p.joinToString(" ")) }
        val open = x.records.filter { it.working }
        val lost = open.filter { it.state == BrokerOrderState.UNCERTAIN }
        add("Compared with the broker", if (x.compared && lost.isEmpty()) true else null, "All orders are known.",
            if (lost.isNotEmpty()) "${lost.size} order(s) have no answer yet. They are looked up, not sent again." else "The orders of the broker were not compared since the last connection.")

        // ---- The account
        val account = x.account
        val equity = account?.equity?.toDouble()?.takeIf { it.isFinite() && it > 0 }
        val rightKind = when { account == null -> null; x.mode == TradeMode.PAPER -> true; else -> account.demo }
        add("Account", if (account == null || !account.head.usable || now - account.head.eventMs > ACCOUNT_AGE_MS || equity == null || rightKind == null) null else rightKind,
            "${x.mode.label} account ${account?.accountId}.", if (rightKind == false) "This is not a demo account." else "The account is not known, or its state is old.")

        // ---- The contract and the size
        val c = x.contract?.takeIf { it.problems().isEmpty() }
        val sizes = listOf(a.lots, a.stop, a.target, a.price ?: 1.0).all { it.isFinite() && it > 0 }
        add("Numbers", sizes && (a.kind == OrderKind.MARKET) == (a.price == null), "Size and prices are complete.", "Size, stop, target and price must be positive, and only a limit or stop order has a price.")
        if (c == null) checks += Check("Contract", CheckState.UNKNOWN, "The rules of ${a.symbol} are not known.")
        else if (sizes) {
            val bad = buildList {
                if (c.minLots != null && a.lots < c.minLots * (1 - 1e-9)) add("The smallest amount is ${plain(c.minLots)}.")
                if (c.maxLots != null && a.lots > c.maxLots * (1 + 1e-9)) add("The largest amount is ${plain(c.maxLots)}.")
                if (c.lotStep != null && !onStep(a.lots, c.lotStep)) add("The amount goes in steps of ${plain(c.lotStep)}.")
                if (listOfNotNull(a.stop, a.target, a.price).any { !onStep(it, c.tickSize) }) add("Prices go in steps of ${plain(c.tickSize)}.")
                if (c.expiryMs != null && now >= c.expiryMs) add("The contract has expired.")
            }
            add("Contract", bad.isEmpty(), "Size and prices fit the rules of the market.", bad.joinToString(" "))
            val hours = c.sessionId?.let(MarketSessions::byId)
            add("Trading hours", if (c.sessionId != null && hours == null) null else hours?.isClosed(now) != true, if (hours == null) "The market names no closing hours." else "The market is open.", if (c.sessionId != null && hours == null) "The trading hours are not known." else "The market is closed now.")
        }

        // ---- The price
        val q = x.quote?.takeIf { it.head.usable }
        val bid = q?.bid?.toDouble(); val offer = q?.ask?.toDouble()
        val age = q?.let { now - it.head.eventMs }
        add("Fresh price", if (age == null) null else age in -1_000L..x.limits.quoteAgeMs, "The price is ${seconds(age ?: 0)} old.", if (age == null) "There is no price." else "The price is ${seconds(age)} old. At most ${seconds(x.limits.quoteAgeMs)} are allowed.")
        val buy = a.side == OrderSide.BUY
        val entry = when { a.kind != OrderKind.MARKET -> a.price; bid == null || offer == null -> null; buy -> offer; else -> bid }
        if (a.kind != OrderKind.MARKET && a.price != null && bid != null && offer != null) {
            // On the wrong side such an order would be filled at once, and the owner wanted to wait.
            val waits = when (a.kind) { OrderKind.LIMIT -> if (buy) a.price < offer else a.price > bid; else -> if (buy) a.price > offer else a.price < bid }
            add("Side of the price", waits, "The order waits for its price.", "At this price the ${a.kind.label.lowercase()} order would be filled at once.")
        }
        if (entry != null && bid != null && offer != null && sizes) {
            val part = (offer - bid) / max(abs(entry - a.stop), 1e-12) * 100
            add("Spread", part <= x.limits.spreadOfStopPct, "The spread is ${pct(part)} of the way to the stop.", "The spread is ${pct(part)} of the way to the stop. At most ${pct(x.limits.spreadOfStopPct)} are allowed.")
            // What the way in and out takes for sure, against what may be lost. A near stop makes it large.
            val cost = ((offer - bid) + (entry + a.stop) * (x.feePct ?: 0.0) / 100) / max(abs(entry - a.stop), 1e-12) * 100
            add("Costs against the risk", cost <= x.limits.costOfRiskPct, "Spread and fees take ${pct(cost)} of the risk.", "Spread and fees take ${pct(cost)} of the risk. At most ${pct(x.limits.costOfRiskPct)} are allowed. A farther stop makes this part smaller.")
        }

        // ---- Size, losses and exposure, by the risk engine that every other part of the app uses
        val money = if (account == null || c == null) null else x.rate(c.quoteCurrency, account.currency)?.takeIf { it.isFinite() && it > 0 }
        if (c != null && account != null && money == null) checks += Check("Currency", CheckState.UNKNOWN, "The rate from ${c.quoteCurrency} to ${account.currency} is not known.")
        val units = if (c == null) null else a.lots * c.multiplier
        val fees = if (entry == null || units == null) null else (entry + a.stop) * units * (x.feePct ?: 0.0) / 100
        if (x.feePct == null) warnings += "The fee is not known and not counted."
        val risk = if (entry == null || units == null || money == null || fees == null) null else (abs(entry - a.stop) * units + fees) * money
        val values = account?.let { exposure(it.currency, x.positions, x.records, x.contractOf, x.rate) }
        if (values == null) checks += Check("Open positions", CheckState.UNKNOWN, "The value of what is open is not known.")
        if (x.losses == null) checks += Check("Losses", CheckState.UNKNOWN, "The losses of the day are not known.")
        if (sizes && entry != null && units != null && money != null && equity != null && values != null && x.losses != null) {
            val r = RiskEngine.evaluate(RiskInput(
                symbol = a.symbol, direction = a.side.direction, entry = entry, stopLoss = a.stop, takeProfit = a.target, accountEquity = equity / money, requestedQuantity = units,
                openExposure = values.values.sum() / money, dailyPnlPct = x.losses.dailyPnlPct, weeklyPnlPct = x.losses.weeklyPnlPct, currentDrawdownPct = x.losses.drawdownPct,
                maxRiskPerTradePct = x.limits.riskPct, maxDailyLossPct = x.limits.dayLossPct, maxWeeklyLossPct = x.limits.weekLossPct, maxDrawdownPct = x.limits.drawdownPct,
                maxExposurePct = x.limits.leverage * 100, minRiskReward = x.limits.rewardToRisk, spreadCostEstimate = (offer!! - bid!!) * units, commissionCostEstimate = fees!!, feedStatus = "LIVE", dataFresh = age != null && age <= x.limits.quoteAgeMs,
            ))
            r.checks.forEach { k ->
                if (k.status == RiskState.WARNING) warnings += k.detail
                checks += Check(NAMES[k.name] ?: k.name, when (k.status) { RiskState.BLOCKED -> CheckState.BLOCK; RiskState.UNKNOWN -> CheckState.UNKNOWN; else -> CheckState.PASS }, k.detail)
            }
            val most = equity * x.limits.riskPct / 100
            add("Loss at the stop with fees", risk!! <= most * (1 + 1e-9), "${cash(risk)} of at most ${cash(most)} ${account.currency}.", "${cash(risk)} ${account.currency}. At most ${cash(most)} are allowed.")
            val here = ((values[a.symbol] ?: 0.0) + entry * units * money) / equity
            add("One market", here <= x.limits.oneMarket * (1 + 1e-9), "${a.symbol} would be ${times(here)} the account.", "${a.symbol} would be ${times(here)} the account. At most ${times(x.limits.oneMarket)} are allowed.")
        }

        // ---- How often, twice, and after a loss
        val sent = x.records
        val minute = sent.count { now - it.sentMs < 60_000 }; val day = sent.count { now - it.sentMs < DAY_MS }
        add("Number of orders", minute < x.limits.ordersPerMinute && day < x.limits.ordersPerDay && open.size < x.limits.openOrders, "$minute in the last minute, $day in 24 hours, ${open.size} open.",
            "$minute in the last minute, $day in 24 hours, ${open.size} open. The limits are ${x.limits.ordersPerMinute}, ${x.limits.ordersPerDay} and ${x.limits.openOrders}.")
        add("Not twice", sent.none { it.ask == a && now - it.sentMs in 0 until TWICE_MS }, "It is a new order.", "The same order was sent a moment ago.")
        if (!x.limits.moreAfterLoss) checks += afterLoss(x, bid, offer)
        return GateResult(checks, warnings, risk, account?.currency)
    }

    /** The value of positions and waiting orders by market, for [size] too, in [currency], or null when one of them cannot be valued. */
    internal fun exposure(currency: String, positions: List<BrokerPosition>?, records: List<OrderRecord>, contractOf: (String) -> ContractSpec?, rateOf: (String, String) -> Double?): Map<String, Double>? {
        if (positions == null) return null
        val out = HashMap<String, Double>()
        fun count(symbol: String, lots: Double, price: Double): Boolean {
            val c = contractOf(symbol) ?: return false
            val rate = rateOf(c.quoteCurrency, currency) ?: return false
            out[symbol] = (out[symbol] ?: 0.0) + lots * c.multiplier * price * rate
            return true
        }
        for (p in positions) if (!count(p.symbol, p.lots, p.entry)) return null
        // An order that waits can be filled at any time, so it counts as if it were.
        for (o in records) if (o.working && !count(o.ask.symbol, o.ask.lots - o.filledLots, o.ask.price ?: max(o.ask.stop, o.ask.target))) return null
        return out
    }

    private fun afterLoss(x: GateInput, bid: Double?, offer: Double?): Check {
        val a = x.ask
        val name = "After a loss"
        if (bid == null || offer == null) return Check(name, CheckState.UNKNOWN, "There is no price.")
        val losing = x.positions?.any { p -> p.symbol == a.symbol && p.side == a.side && if (p.side == OrderSide.BUY) bid < p.entry else offer > p.entry }
        if (losing == true) return Check(name, CheckState.BLOCK, "It would add to a position in ${a.symbol} that loses.")
        val before = x.records.filter { it.ask.symbol == a.symbol && it.filledLots > 0 }.maxByOrNull { it.sentMs }
        val larger = before != null && a.lots > before.filledLots * (1 + 1e-9)
        if (losing == null || larger && x.closed == null) return Check(name, CheckState.UNKNOWN, "It is not known how the last trade in ${a.symbol} ended.")
        val last = x.closed?.filter { it.symbol == a.symbol }?.maxByOrNull { it.closedMs }
        return if (larger && last != null && last.result < 0) Check(name, CheckState.BLOCK, "It is larger than the last order in ${a.symbol}, which lost.") else Check(name, CheckState.PASS, "It does not grow after a loss.")
    }

    /**
     * The largest size that keeps [ask] within the risk, the leverage and the part of one market, on the steps of the market. Null when
     * something for it is not known, zero when even the smallest size is too large.
     */
    fun size(ask: OrderAsk, limits: OrderLimits, c: ContractSpec, equity: Double, entry: Double, money: Double, feePct: Double, open: Double, here: Double): Double? {
        val lossOfOne = (abs(entry - ask.stop) + (entry + ask.stop) * feePct / 100) * c.multiplier * money
        val valueOfOne = entry * c.multiplier * money
        if (listOf(lossOfOne, valueOfOne, equity).any { !it.isFinite() || it <= 0 }) return null
        val most = minOf(equity * limits.riskPct / 100 / lossOfOne, (equity * limits.leverage - open) / valueOfOne, (equity * limits.oneMarket - here) / valueOfOne, c.maxLots ?: Double.MAX_VALUE)
        // Without steps the size is cut to four digits, which is never more than allowed.
        val step = c.lotStep ?: return if (most <= 0) 0.0 else java.math.BigDecimal(most).round(java.math.MathContext(4, java.math.RoundingMode.DOWN)).toDouble()
        // Counted in whole steps and written with the digits of the step, so 0.1 + 0.2 stays 0.3.
        val lots = java.math.BigDecimal(step.toString()).multiply(java.math.BigDecimal(kotlin.math.floor(most / step + 1e-9).coerceAtLeast(0.0))).toDouble()
        return if (lots < (c.minLots ?: step) * (1 - 1e-9)) 0.0 else lots
    }

    internal fun onStep(v: Double, step: Double): Boolean = (v / step).let { abs(it - round(it)) < 1e-6 + abs(it) * 1e-15 }

    private fun plain(v: Double) = java.math.BigDecimal(v.toString()).stripTrailingZeros().toPlainString()
    private fun pct(v: Double) = String.format(Locale.ROOT, "%.1f %%", v)
    private fun cash(v: Double) = String.format(Locale.ROOT, "%.2f", v)
    private fun times(v: Double) = String.format(Locale.ROOT, "%.2f times", v)
    private fun seconds(ms: Long) = String.format(Locale.ROOT, "%.1f s", ms / 1000.0)

    private val NAMES = mapOf("MAX_RISK_PER_TRADE" to "Risk of the order", "MAX_EXPOSURE" to "Leverage", "MAX_DAILY_LOSS" to "Loss of the day", "MAX_WEEKLY_LOSS" to "Loss of the week",
        "MAX_DRAWDOWN" to "Loss from the highest value", "RISK_REWARD" to "Target against risk", "MIN_RISK_REWARD" to "Target against risk", "COST_RATIO" to "Costs", "FEED_STATUS" to "Source", "BRACKET" to "Stop and target",
        "POSITION_SIZE" to "Size", "STOP_LOSS" to "Stop", "TAKE_PROFIT" to "Target", "ENTRY" to "Entry", "DATA_FRESHNESS" to "Source")
}
