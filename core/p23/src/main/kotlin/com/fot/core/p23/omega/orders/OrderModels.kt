package com.fot.core.p23.omega.orders

import com.fot.core.model.Direction
import com.fot.core.p23.marketdata.events.AccountSnapshot
import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.marketdata.events.ContractSpec
import com.fot.core.p23.marketdata.events.OrderUpdate
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.omega.engine.Check
import com.fot.core.p23.omega.engine.CheckState
import kotlinx.serialization.Serializable

/** Where orders go. Real money is not in this list, because nothing in the app can send such an order (V5-DEC-21). */
@Serializable
enum class TradeMode(val label: String, val about: String) {
    PAPER("Paper", "Fills are made inside FOT. No order leaves the phone."),
    DEMO("Demo", "Orders go to a demo account of the broker. No real money."),
}

@Serializable
enum class OrderSide(val label: String, val direction: Direction) { BUY("Buy", Direction.LONG), SELL("Sell", Direction.SHORT) }

@Serializable
enum class OrderKind(val label: String) { MARKET("Market"), LIMIT("Limit"), STOP("Stop") }

/** What the owner wants to trade. There is no order without a stop and a target. [price] is only for [OrderKind.LIMIT] and [OrderKind.STOP]. */
@Serializable
data class OrderAsk(val symbol: String, val side: OrderSide, val kind: OrderKind, val lots: Double, val stop: Double, val target: Double, val price: Double? = null)

/**
 * One order. It is saved before it is sent, as [BrokerOrderState.UNCERTAIN], so a crash in between leaves an order that has to be
 * looked up and never one that nobody knows of.
 */
@Serializable
data class OrderRecord(
    /** Made by this app before the order is sent. The broker gets it, so the same order can never be there twice. */
    val id: String,
    val mode: TradeMode,
    val accountId: String,
    val ask: OrderAsk,
    val sentMs: Long,
    val state: BrokerOrderState = BrokerOrderState.UNCERTAIN,
    val changedMs: Long = sentMs,
    val brokerId: String? = null,
    val filledLots: Double = 0.0,
    val averagePrice: Double? = null,
    /** The owner wants it gone. Until the broker confirms that, it can still be filled. */
    val cancelAskedMs: Long? = null,
    /** Its end was only concluded, because the broker did not have it. News of the broker still counts. */
    val assumed: Boolean = false,
    val note: String = "",
) {
    val working: Boolean get() = !state.final

    /** The record after news of the broker. News that is older than what is known changes nothing. */
    fun after(u: OrderUpdate, atMs: Long): OrderRecord {
        val filled = u.filled.toDouble()
        if (!assumed && (state.final || rank(u.state) < rank(state) || filled < filledLots)) return this
        val next = copy(state = u.state, assumed = false, brokerId = u.brokerOrderId ?: brokerId, filledLots = filled, averagePrice = u.averagePrice?.toDouble() ?: averagePrice, note = u.reason.ifEmpty { note })
        return if (next == this) this else next.copy(changedMs = atMs)
    }

    private fun rank(s: BrokerOrderState) = when (s) {
        BrokerOrderState.UNCERTAIN -> 0
        BrokerOrderState.ACCEPTED -> 1
        BrokerOrderState.PARTLY_FILLED -> 2
        else -> 3
    }
}

/** An open position as the broker states it. [orderId] is the order of this app that opened it, or null when something else did. */
@Serializable
data class BrokerPosition(
    val id: String, val orderId: String?, val symbol: String, val side: OrderSide, val lots: Double, val entry: Double,
    val stop: Double?, val target: Double?, val openedMs: Long,
)

/** A position that is over. [result] is in the currency of the account, after costs. */
@Serializable
data class ClosedPosition(val id: String, val orderId: String?, val symbol: String, val side: OrderSide, val lots: Double, val entry: Double, val exit: Double, val closedMs: Long, val result: Double, val why: String)

/** Everything that is open at the broker now, and the positions that ended lately. [closed] is null when the broker does not say it. */
class BrokerBook(val orders: List<OrderUpdate>, val positions: List<BrokerPosition>, val closed: List<ClosedPosition>?)

/** What a broker said to one question. No answer is an answer of its own: it never means yes and never means no. */
sealed interface BrokerAnswer {
    class Known(val order: OrderUpdate) : BrokerAnswer
    class Refused(val reason: String) : BrokerAnswer
    /** The broker answered that it has no such order. */
    data object NotThere : BrokerAnswer
    class NoAnswer(val reason: String) : BrokerAnswer
}

/** The way to one account of one broker. Calls may wait for the network and may throw; then the answer counts as [BrokerAnswer.NoAnswer]. */
interface OrderBroker {
    val mode: TradeMode
    /** False when only the phone watches the stop. Then a position has no protection while the phone is off, and the app has to say so. */
    val holdsStops: Boolean
    /** How orders are filled here, in plain words. */
    val rules: String

    fun account(): AccountSnapshot?
    fun quote(symbol: String): Quote?
    fun contract(symbol: String): ContractSpec?
    /** The fee of one fill in percent of its value, or null when it is not known. */
    fun feePct(symbol: String): Double? = null
    /** What one unit of the currency [from] is worth in [to], or null when that is not known. */
    fun rate(from: String, to: String): Double? = if (from == to) 1.0 else null
    fun send(order: OrderRecord): BrokerAnswer
    /** Looks an order up by the ID that this app gave it. */
    fun find(orderId: String): BrokerAnswer
    /** Takes an order back that is not filled yet. It never closes a position. */
    fun cancel(orderId: String): BrokerAnswer
    fun close(positionId: String): BrokerAnswer
    /** Null when it cannot be known now. */
    fun book(): BrokerBook?
}

/** The limits of the owner. Only the owner changes them, on the screen. */
@Serializable
data class OrderLimits(
    /** What one order may lose at its stop, in percent of the account. */
    val riskPct: Double = 0.5,
    val dayLossPct: Double = 2.0,
    val weekLossPct: Double = 5.0,
    val drawdownPct: Double = 10.0,
    /** The value of everything that is open, as a multiple of the account. */
    val leverage: Double = 2.0,
    /** The value of one market, as a multiple of the account. */
    val oneMarket: Double = 1.0,
    /** The spread, in percent of the way to the stop. */
    val spreadOfStopPct: Double = 10.0,
    /** How many times the risk the target must pay at least. */
    val rewardToRisk: Double = 1.0,
    val quoteAgeMs: Long = 5_000,
    val ordersPerMinute: Int = 2,
    val ordersPerDay: Int = 20,
    val openOrders: Int = 5,
    /** Off: no larger order after a loss in the same market, and nothing is added to a position that loses. */
    val moreAfterLoss: Boolean = false,
    /** Spread and fees, in and out, in percent of what is risked. Signals above 20 lost clearly more on markets that were never read before (docs/RISK_PLAN.md). */
    val costOfRiskPct: Double = 20.0,
) {
    /** What cannot be right. Such limits are not saved, and nothing is sent with them. */
    fun problems(): List<String> = buildList {
        fun within(name: String, v: Double, max: Double) { if (!v.isFinite() || v <= 0.0 || v > max) add("$name must be above 0 and at most ${max.toString().removeSuffix(".0")}.") }
        within("The risk of one order", riskPct, 5.0)
        within("The loss of a day", dayLossPct, 20.0)
        within("The loss of a week", weekLossPct, 40.0)
        within("The loss from the highest value", drawdownPct, 50.0)
        within("The leverage", leverage, 30.0)
        within("The part of one market", oneMarket, 30.0)
        within("The spread", spreadOfStopPct, 50.0)
        within("The target against the risk", rewardToRisk, 20.0)
        within("The costs against the risk", costOfRiskPct, 100.0)
        if (quoteAgeMs !in 500..60_000) add("The age of a price must be between half a second and one minute.")
        if (ordersPerMinute !in 1..10 || ordersPerDay !in 1..200 || openOrders !in 1..50) add("The number of orders is out of its range.")
    }
}

/** What the gate found. One check that blocks or is not known stops the order. */
class GateResult(val checks: List<Check>, val warnings: List<String>, /** What is lost at the stop with the fees, in the currency of the account. */ val risk: Double?, val currency: String?) {
    val allowed: Boolean get() = checks.isNotEmpty() && checks.all { it.state == CheckState.PASS }
    val stops: List<Check> get() = checks.filter { it.state != CheckState.PASS }
}

/** An order that was checked and waits for the owner. [id] becomes the ID of the order, so a second press sends nothing. */
class OrderTicket internal constructor(val id: String, val ask: OrderAsk, val result: GateResult, val madeMs: Long)
