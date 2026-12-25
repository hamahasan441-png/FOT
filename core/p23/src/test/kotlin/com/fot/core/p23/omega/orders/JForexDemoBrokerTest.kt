package com.fot.core.p23.omega.orders

import com.fot.core.p23.marketdata.events.BrokerOrderState
import com.fot.core.p23.marketdata.live.jforex.JForexSdk
import com.fot.core.p23.marketdata.live.jforex.SdkReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URLClassLoader

// The names of the bank's interface, as far as the adapter uses them. The test with the real SDK below proves that they are the same.
interface MadeCurrency { fun getCurrencyCode(): String }
class MadeMoney(private val code: String) : MadeCurrency { override fun getCurrencyCode() = code }
class MadePair private constructor(private val name: String) {
    override fun toString() = name
    fun getMinTradeAmount() = 1000.0
    fun getMaxTradeAmount() = 5.0E8
    fun getTradeAmountIncrement() = 1.0
    fun getTickScale() = 5
    fun getSecondaryJFCurrency(): MadeCurrency = MadeMoney(name.substringAfter('/'))
    companion object {
        private val all = HashMap<String, MadePair>()
        @JvmStatic fun fromString(name: String): MadePair? = if (name == "EUR/USD") all.getOrPut(name) { MadePair(name) } else null
    }
}
enum class MadeCommand { BUY, SELL, BUYLIMIT, SELLLIMIT, BUYSTOP, SELLSTOP }
enum class MadeState { CREATED, OPENED, FILLED, CLOSED, CANCELED }
enum class MadeKind { LIVE, DEMO, TEST }
enum class MadeHealth { OK, BLOCKED }
interface MadeOrder {
    fun getLabel(): String; fun getId(): String; fun getState(): MadeState; fun getInstrument(): MadePair; fun isLong(): Boolean
    fun getAmount(): Double; fun getRequestedAmount(): Double; fun getOriginalAmount(): Double; fun getOpenPrice(): Double; fun getStopLossPrice(): Double; fun getTakeProfitPrice(): Double; fun getFillTime(): Long
    fun close(); fun setRequestedAmount(v: Double)
}
interface MadeEngine {
    fun getType(): MadeKind; fun getOrder(label: String): MadeOrder?; fun getOrderById(id: String): MadeOrder?; fun getOrders(): List<MadeOrder>
    fun submitOrder(label: String, i: MadePair, c: MadeCommand, amount: Double, price: Double, slippage: Double, stop: Double, target: Double, until: Long, comment: String): MadeOrder
}
interface MadeAccount {
    fun getAccountId(): String; fun getAccountCurrency(): MadeCurrency; fun getBalance(): Double; fun getEquity(): Double; fun getUsedMargin(): Double; fun getAccountState(): MadeHealth; fun isConnected(): Boolean
}
interface MadeHistory { fun getOrdersHistory(i: MadePair, from: Long, to: Long): List<MadeOrder> }
interface MadeContext { fun getEngine(): MadeEngine; fun getAccount(): MadeAccount; fun getTime(): Long; fun getHistory(): MadeHistory; fun getSubscribedInstruments(): Set<MadePair> }

/** A bank server that does what its documents say. It is made for the test and proves nothing about the real one. */
private class MadeBank : SdkReader, MadeContext, MadeEngine, MadeAccount, MadeHistory {
    var kind = MadeKind.DEMO; var health = MadeHealth.OK; var id = "DEMO2abc"; var fillsAtOnce = true
    val calls = ArrayList<String>(); val all = LinkedHashMap<String, Order>()
    inner class Order(private val name: String, private val pair: MadePair, val c: MadeCommand, val asked0: Double, val price: Double, val stop: Double, val target: Double) : MadeOrder {
        var now = MadeState.CREATED; var filled = 0.0; var asked = asked0
        override fun getLabel() = name; override fun getId() = "7$name"; override fun getState() = now; override fun getInstrument() = pair; override fun isLong() = c.name.startsWith("BUY")
        override fun getAmount() = if (now == MadeState.CLOSED) 0.0 else filled
        override fun getRequestedAmount() = asked; override fun getOriginalAmount() = asked0; override fun getOpenPrice() = if (price > 0) price else 1.1; override fun getStopLossPrice() = stop; override fun getTakeProfitPrice() = target; override fun getFillTime() = T0
        override fun close() { calls += "close $name"; now = if (now == MadeState.FILLED) MadeState.CLOSED else MadeState.CANCELED }
        override fun setRequestedAmount(v: Double) { calls += "requested $name $v"; asked = filled }
    }
    override fun type(name: String): Class<*> = when (name.removePrefix("com.dukascopy.api.")) {
        "IContext" -> MadeContext::class.java; "IEngine" -> MadeEngine::class.java; "IOrder" -> MadeOrder::class.java; "IAccount" -> MadeAccount::class.java; "Instrument" -> MadePair::class.java
        "IEngine\$OrderCommand" -> MadeCommand::class.java; "IHistory" -> MadeHistory::class.java; "ICurrency" -> MadeCurrency::class.java; else -> throw ClassNotFoundException(name)
    }
    override fun <T> onReader(work: (context: Any) -> T): T = work(this)
    override fun getEngine() = this; override fun getAccount() = this; override fun getTime() = T0; override fun getHistory() = this; override fun getSubscribedInstruments() = setOf(MadePair.fromString("EUR/USD")!!)
    override fun getType() = kind
    private fun live() = all.values.filter { it.getState() != MadeState.CLOSED && it.getState() != MadeState.CANCELED }
    override fun getOrder(label: String) = live().firstOrNull { it.getLabel() == label }
    override fun getOrderById(id: String) = live().firstOrNull { it.getId() == id }
    override fun getOrders(): List<MadeOrder> = live()
    override fun getOrdersHistory(i: MadePair, from: Long, to: Long): List<MadeOrder> = all.values.filter { it.getState() == MadeState.CLOSED }
    override fun submitOrder(label: String, i: MadePair, c: MadeCommand, amount: Double, price: Double, slippage: Double, stop: Double, target: Double, until: Long, comment: String): MadeOrder {
        calls += "submit $label $i $c $amount $price $stop $target"
        return Order(label, i, c, amount, price, stop, target).also { if (fillsAtOnce) { it.now = MadeState.FILLED; it.filled = amount }; all[label] = it }
    }
    override fun getAccountId() = id; override fun getAccountCurrency(): MadeCurrency = MadeMoney("USD"); override fun getBalance() = 50_000.0; override fun getEquity() = 50_010.5; override fun getUsedMargin() = 0.0
    override fun getAccountState() = health; override fun isConnected() = true
}

/** The adapter of demo orders against a made bank. The real demo server was never asked. */
class JForexDemoBrokerTest {
    private val eur = "DUKASCOPY:EURUSD"
    private val bank = MadeBank()
    private fun open() = JForexDemoBroker(bank, { quote(it, 1.0999, 1.1, T0) }, locked = false)
    private fun order(id: String = "fot_0123456789", kind: OrderKind = OrderKind.MARKET, price: Double? = null, side: OrderSide = OrderSide.BUY) =
        OrderRecord(id, TradeMode.DEMO, bank.id, OrderAsk(eur, side, kind, 2_000.0, 1.09, 1.13, price), T0)

    @Test
    fun theAdapterThatTheAppHasRefusesEveryOrder() {
        val b = JForexDemoBroker(bank) { null }
        assertTrue(JForexDemoBroker.LOCKED)
        assertEquals(JForexDemoBroker.WHY_LOCKED, (b.send(order()) as BrokerAnswer.Refused).reason)
        assertTrue(b.cancel("x") is BrokerAnswer.Refused && b.close("x") is BrokerAnswer.Refused)
        assertTrue("nothing reached the bank", bank.calls.isEmpty())
    }

    @Test
    fun anAccountWithRealMoneyIsRefusedWhateverTheLoginSaid() {
        for (kind in listOf(MadeKind.LIVE, MadeKind.TEST)) {
            bank.kind = kind
            assertEquals("This is not a demo account.", (open().send(order()) as BrokerAnswer.Refused).reason)
            assertEquals(false, open().account()!!.demo)
        }
        assertTrue(bank.calls.isEmpty())
    }

    @Test
    fun anOrderGoesOutOnceWithItsStopAndTarget() {
        val b = open()
        val answer = (b.send(order()) as BrokerAnswer.Known).order
        assertEquals(listOf("submit fot_0123456789 EUR/USD BUY 0.002 0.0 1.09 1.13"), bank.calls)
        assertEquals(BrokerOrderState.FILLED, answer.state)
        assertEquals(2_000.0, answer.filled.toDouble(), 0.0)
        b.send(order())
        assertEquals("the same ID is looked up and not sent again", 1, bank.calls.size)
        val p = b.book()!!.positions.single()
        assertEquals(listOf(eur, 2_000.0, 1.09, 1.13, "fot_0123456789"), listOf(p.symbol, p.lots, p.stop, p.target, p.orderId))
        assertNull("how trades ended is not known here", b.book()!!.closed)
    }

    @Test
    fun aWaitingOrderIsCancelledAndAPositionIsNot() {
        val b = open()
        bank.fillsAtOnce = false
        b.send(order(kind = OrderKind.LIMIT, price = 1.095))
        bank.all.values.single().now = MadeState.OPENED
        assertEquals(BrokerOrderState.ACCEPTED, (b.find("fot_0123456789") as BrokerAnswer.Known).order.state)
        assertEquals(BrokerOrderState.CANCELLED, (b.cancel("fot_0123456789") as BrokerAnswer.Known).order.state)
        bank.calls.clear(); bank.fillsAtOnce = true
        b.send(order("fot_abcdefghij", side = OrderSide.SELL))
        assertEquals(BrokerOrderState.FILLED, (b.cancel("fot_abcdefghij") as BrokerAnswer.Known).order.state)
        assertFalse("a cancel never closes a position", bank.calls.any { it.startsWith("close") })
        assertEquals(1, b.book()!!.positions.size)
        b.close(b.book()!!.positions.single().id)
        assertTrue(b.book()!!.positions.isEmpty())
        assertEquals("a closed order is found in the history", BrokerOrderState.FILLED, (b.find("fot_abcdefghij") as BrokerAnswer.Known).order.state)
        assertEquals(BrokerAnswer.NotThere, b.find("fot_neverseen0"))
    }

    @Test
    fun theRestOfAPartlyFilledOrderIsTakenBackAndThePositionStays() {
        val b = open()
        b.send(order())
        bank.all.values.single().filled = 0.0005
        assertEquals(BrokerOrderState.PARTLY_FILLED, (b.find("fot_0123456789") as BrokerAnswer.Known).order.state)
        b.cancel("fot_0123456789")
        assertEquals("requested fot_0123456789 0.0", bank.calls.last())
        assertEquals(500.0, b.book()!!.positions.single().lots, 0.0)
    }

    @Test
    fun anAccountThatIsBlockedOrAnotherOneGetsNoOrder() {
        bank.health = MadeHealth.BLOCKED
        assertNull(open().account())
        bank.health = MadeHealth.OK
        val made = order()
        bank.id = "DEMO2other"
        assertEquals("Another account is open now.", (open().send(made) as BrokerAnswer.Refused).reason)
        assertTrue(open().send(order(id = "a b")) is BrokerAnswer.Refused)
        assertTrue(bank.calls.isEmpty())
    }

    @Test
    fun theAmountsOfTheBankAreInUnits() {
        val c = open().contract(eur)!!
        assertEquals(listOf(1000.0, 1.0, 5.0E8, 1.0E-5, "USD"), listOf(c.minLots, c.lotStep, c.maxLots, c.tickSize, c.quoteCurrency))
        assertNull(open().contract("DUKASCOPY:USA500IDXUSD"))
    }

    /** Needs the folder of the SDK in FOT_JFOREX_SDK and is skipped without it, because the SDK is no part of FOT. */
    @Test
    fun everyNameIsInTheRealSdk() {
        val dir = System.getenv("FOT_JFOREX_SDK")?.let(::File)
        assumeTrue("FOT_JFOREX_SDK is not set", dir?.isDirectory == true)
        val jars = JForexSdk.LOCKED.map { File(dir, it.name) }.filter { it.isFile }
        val loader = URLClassLoader(jars.map { it.toURI().toURL() }.toTypedArray(), null)
        val b = JForexDemoBroker(object : SdkReader {
            override fun type(name: String): Class<*> = Class.forName(name, true, loader)
            override fun <T> onReader(work: (context: Any) -> T): T = throw IllegalStateException("There is no login here.")
        }) { null }
        val c = b.contract(eur)!!
        assertEquals(listOf(1000.0, 1.0, 1.0E-5, "USD"), listOf(c.minLots, c.lotStep, c.tickSize, c.quoteCurrency))
    }
}
