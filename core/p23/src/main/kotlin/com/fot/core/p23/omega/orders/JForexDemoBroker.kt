package com.fot.core.p23.omega.orders

import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.events.AccountSnapshot
import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.marketdata.events.ContractSpec
import com.fot.core.p23.marketdata.events.EventHead
import com.fot.core.p23.marketdata.events.InstrumentKind
import com.fot.core.p23.marketdata.events.OrderUpdate
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.marketdata.live.JForexBridgeSource
import com.fot.core.p23.marketdata.live.jforex.SdkReader
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.math.BigDecimal
import kotlin.math.pow

/**
 * Orders on a **demo** account of Dukascopy through the official JForex SDK. Nobody has tried it on a demo account yet, so [LOCKED] is
 * true and it refuses every order; no screen can use it. The names of the SDK were checked against its version 2.13.99, its behaviour
 * was not. An account with real money is refused in any case: the SDK itself has to say that the account is a demo.
 *
 * This is the only file of FOT that may name the order call of a broker (`tools/omega/check_orders.py`).
 */
class JForexDemoBroker internal constructor(private val sdk: SdkReader, private val prices: (String) -> Quote?, private val locked: Boolean) : OrderBroker {
    constructor(sdk: SdkReader, prices: (String) -> Quote?) : this(sdk, prices, LOCKED)

    override val mode get() = TradeMode.DEMO
    override val holdsStops get() = true
    override val rules get() = "The demo server of Dukascopy fills the orders and holds stop and target, also while the phone is off. A market order may be filled up to $SLIPPAGE_PIPS pips worse, else it is refused."

    private fun api(name: String) = sdk.type("com.dukascopy.api.$name")
    private fun Class<*>.has(name: String, vararg params: Class<*>): Method = getMethod(name, *params)
    private fun Method.on(target: Any, vararg args: Any?): Any? = try { invoke(target, *args) } catch (e: InvocationTargetException) { throw e.targetException }

    private val number = Double::class.javaPrimitiveType!!
    private val whole = Long::class.javaPrimitiveType!!
    private val text = String::class.java
    private val context = api("IContext"); private val engine = api("IEngine"); private val order = api("IOrder"); private val account = api("IAccount")
    private val instrument = api("Instrument"); private val command = api("IEngine\$OrderCommand"); private val history = api("IHistory"); private val currency = api("ICurrency")

    // Every name is looked up at the start, so an SDK that does not fit is noticed before any order.
    private val getEngine = context.has("getEngine"); private val getAccount = context.has("getAccount"); private val getTime = context.has("getTime")
    private val getHistory = context.has("getHistory"); private val getSubscribed = context.has("getSubscribedInstruments")
    private val getType = engine.has("getType"); private val getOrder = engine.has("getOrder", text); private val getOrderById = engine.has("getOrderById", text); private val getOrders = engine.has("getOrders")
    private val submit = engine.has("submitOrder", text, instrument, command, number, number, number, number, number, whole, text)
    private val oldOrders = history.has("getOrdersHistory", instrument, whole, whole)
    private val commandOf = command.has("valueOf", text)
    private val instrumentOf = instrument.has("fromString", text)
    private val o = listOf("getLabel", "getId", "getState", "getInstrument", "isLong", "getAmount", "getRequestedAmount", "getOriginalAmount", "getOpenPrice", "getStopLossPrice", "getTakeProfitPrice", "getFillTime", "close").associateWith { order.has(it) }
    private val setRequested = order.has("setRequestedAmount", number)
    private val a = listOf("getAccountId", "getAccountCurrency", "getBalance", "getEquity", "getUsedMargin", "getAccountState", "isConnected").associateWith { account.has(it) }
    private val i = listOf("getMinTradeAmount", "getMaxTradeAmount", "getTradeAmountIncrement", "getTickScale", "getSecondaryJFCurrency").associateWith { instrument.has(it) }
    private val getCode = currency.has("getCurrencyCode")

    private fun engineOf(c: Any) = getEngine.on(c)!!
    /** The word of the SDK about the account, not the address that was used for the login. */
    private fun isDemo(c: Any) = (getType.on(engineOf(c)) as Enum<*>).name == "DEMO"
    private fun head(symbol: String, atMs: Long) = EventHead(ID, "Dukascopy demo", symbol, atMs, atMs, provenance = DataProvenance(ID, ID, symbol, "account", "own account", atMs))

    override fun account(): AccountSnapshot? = sdk.onReader { c ->
        val x = getAccount.on(c)!!
        val good = a.getValue("isConnected").on(x) == true && (a.getValue("getAccountState").on(x) as Enum<*>).name in GOOD_STATES
        fun money(name: String) = (a.getValue(name).on(x) as Double).takeIf { it.isFinite() }?.let { BigDecimal(it.toString()) }
        if (!good) null
        else AccountSnapshot(head("", getTime.on(c) as Long), a.getValue("getAccountId").on(x) as String, isDemo(c), getCode.on(a.getValue("getAccountCurrency").on(x)!!) as String, money("getBalance"), money("getEquity"), money("getUsedMargin"))
    }

    override fun quote(symbol: String): Quote? = prices(symbol)

    override fun contract(symbol: String): ContractSpec? {
        val x = instrumentOf(symbol) ?: return null
        fun value(name: String) = i.getValue(name).on(x) as Double
        return ContractSpec(symbol, symbol.removePrefix(JForexBridgeSource.PREFIX), "Dukascopy", InstrumentKind.CFD, 10.0.pow(-(i.getValue("getTickScale").on(x) as Int)), 1.0, getCode.on(i.getValue("getSecondaryJFCurrency").on(x)!!) as String,
            value("getTradeAmountIncrement"), value("getMinTradeAmount"), value("getMaxTradeAmount"), sessionId = MarketSessions.FX_WEEKEND_ID, source = ID, readAtMs = 0L)
    }

    /** "DUKASCOPY:EURUSD" is EUR/USD for the SDK. Only pairs of currencies and metals can be ordered here. */
    private fun instrumentOf(symbol: String): Any? {
        val name = symbol.removePrefix(JForexBridgeSource.PREFIX)
        return if (!PAIR.matches(name)) null else instrumentOf.on(instrument, "${name.take(3)}/${name.drop(3)}")
    }

    override fun send(order: OrderRecord): BrokerAnswer {
        if (locked) return BrokerAnswer.Refused(WHY_LOCKED)
        if (order.mode != TradeMode.DEMO || !LABEL.matches(order.id)) return BrokerAnswer.Refused("This is no order for the demo account.")
        val x = instrumentOf(order.ask.symbol) ?: return BrokerAnswer.Refused("${order.ask.symbol} cannot be ordered here.")
        return sdk.onReader { c ->
            val e = engineOf(c)
            when {
                !isDemo(c) -> BrokerAnswer.Refused("This is not a demo account.")
                a.getValue("getAccountId").on(getAccount.on(c)!!) != order.accountId -> BrokerAnswer.Refused("Another account is open now.")
                else -> {
                    // An order with this label is never sent a second time.
                    val there = getOrder.on(e, order.id)
                    val ask = order.ask
                    val kind = commandOf.on(command, ask.side.name + when (ask.kind) { OrderKind.MARKET -> ""; OrderKind.LIMIT -> "LIMIT"; OrderKind.STOP -> "STOP" })
                    known(there ?: submit.on(e, order.id, x, kind, ask.lots / MILLION, ask.price ?: 0.0, SLIPPAGE_PIPS, ask.stop, ask.target, 0L, "FOT")!!)
                }
            }
        }
    }

    override fun find(orderId: String): BrokerAnswer = sdk.onReader { c ->
        val now = getTime.on(c) as Long
        val open = getOrder.on(engineOf(c), orderId)
        // The engine forgets an order whose position is closed. Then only the history has it.
        val found = open ?: (getSubscribed.on(c) as Collection<*>).firstNotNullOfOrNull { x -> (oldOrders.on(getHistory.on(c)!!, x, now - HISTORY_MS, now) as Collection<*>).firstOrNull { it != null && o.getValue("getLabel").on(it) == orderId } }
        found?.let(::known) ?: BrokerAnswer.NotThere
    }

    /** Takes back what is not filled. An order that is filled stays a position, whatever else is asked. */
    override fun cancel(orderId: String): BrokerAnswer {
        if (locked) return BrokerAnswer.Refused(WHY_LOCKED)
        return sdk.onReader { c ->
            val x = getOrder.on(engineOf(c), orderId)
            when {
                x == null -> BrokerAnswer.NotThere
                !isDemo(c) -> BrokerAnswer.Refused("This is not a demo account.")
                else -> {
                    if (state(x) in WAITING) o.getValue("close").on(x)
                    else if (update(x).state == BrokerOrderState.PARTLY_FILLED) setRequested.on(x, 0.0)
                    known(x)
                }
            }
        }
    }

    override fun close(positionId: String): BrokerAnswer {
        if (locked) return BrokerAnswer.Refused(WHY_LOCKED)
        return sdk.onReader { c ->
            val x = getOrderById.on(engineOf(c), positionId)
            when {
                x == null || state(x) != "FILLED" -> BrokerAnswer.NotThere
                !isDemo(c) -> BrokerAnswer.Refused("This is not a demo account.")
                else -> { o.getValue("close").on(x); known(x) }
            }
        }
    }

    override fun book(): BrokerBook? = sdk.onReader { c ->
        val all = (getOrders.on(engineOf(c)) as Collection<*>).filterNotNull()
        // How closed trades ended is not read, so the gate treats it as not known.
        BrokerBook(all.map(::update), all.filter { state(it) == "FILLED" }.map(::position), null)
    }

    private fun state(x: Any) = (o.getValue("getState").on(x) as Enum<*>).name
    private fun value(x: Any, name: String) = o.getValue(name).on(x) as Double
    private fun words(x: Any, name: String) = o.getValue(name).on(x) as String?
    private fun symbol(x: Any) = JForexBridgeSource.PREFIX + o.getValue("getInstrument").on(x).toString().replace("/", "")
    private fun units(millions: Double) = BigDecimal(millions.toString()).multiply(BigDecimal(MILLION)).stripTrailingZeros()
    private fun known(x: Any) = BrokerAnswer.Known(update(x))

    private fun update(x: Any): OrderUpdate {
        val now = value(x, "getAmount"); val asked = value(x, "getRequestedAmount")
        val state = when (state(x)) {
            "OPENED" -> BrokerOrderState.ACCEPTED
            "FILLED" -> if (now < asked * (1 - 1e-9)) BrokerOrderState.PARTLY_FILLED else BrokerOrderState.FILLED
            "CLOSED" -> BrokerOrderState.FILLED
            "CANCELED" -> BrokerOrderState.CANCELLED
            // CREATED: sent by the SDK, and the server has not answered yet.
            else -> BrokerOrderState.UNCERTAIN
        }
        val filled = when (state) { BrokerOrderState.PARTLY_FILLED -> now; BrokerOrderState.FILLED -> if (state(x) == "CLOSED") value(x, "getOriginalAmount") else now; else -> 0.0 }
        return OrderUpdate(head(symbol(x), o.getValue("getFillTime").on(x) as Long), words(x, "getLabel").orEmpty(), words(x, "getId"), state, units(filled), value(x, "getOpenPrice").takeIf { filled > 0 && it > 0 }?.let { BigDecimal(it.toString()) })
    }

    private fun position(x: Any) = BrokerPosition(words(x, "getId").orEmpty(), words(x, "getLabel"), symbol(x), if (o.getValue("isLong").on(x) == true) OrderSide.BUY else OrderSide.SELL, units(value(x, "getAmount")).toDouble(),
        value(x, "getOpenPrice"), value(x, "getStopLossPrice").takeIf { it > 0 }, value(x, "getTakeProfitPrice").takeIf { it > 0 }, o.getValue("getFillTime").on(x) as Long)

    companion object {
        const val ID = "dukascopy-demo"
        /** Becomes false only after a run of `docs/DEMO_ORDER_TRIAL.md` on a demo account, by a change of this line. No setting and no screen changes it. */
        const val LOCKED = true
        const val WHY_LOCKED = "Demo orders are locked. Nobody has tried them on a demo account yet."
        private const val SLIPPAGE_PIPS = 5.0
        /** The SDK takes amounts in millions and tells the smallest amount in units. */
        private const val MILLION = 1_000_000.0
        private const val HISTORY_MS = 7L * 24 * 60 * 60_000
        private val WAITING = setOf("CREATED", "OPENED")
        private val GOOD_STATES = setOf("OK", "OK_NO_MARGIN_CALL")
        private val PAIR = Regex("[A-Z]{6}")
        private val LABEL = Regex("[A-Za-z][A-Za-z0-9_]{7,63}")
    }
}
