package com.fot.core.p23.marketdata.live.jforex

import java.io.File
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Dukascopy through the official JForex SDK inside the app, with the login of the owner. The SDK is loaded by [loader]
 * from the files the owner downloaded, so FOT is built without it and reaches it by reflection. The reader that the SDK
 * runs places no orders and never asks for the order interface. It follows `services/jforex_bridge/JForexMarket.java`.
 */
class JForexEngine(private val loader: ClassLoader, home: File, override val demo: Boolean) : BankMarket, SdkReader {
    private val jnlp = if (demo) DEMO_ADDRESS else LIVE_ADDRESS
    private val quotes = ConcurrentHashMap<Any, BankMarket.Quote>()
    private val followed = LinkedHashSet<Any>()
    @Volatile private var context: Any? = null
    @Volatile private var connected = false
    @Volatile private var loggedIn = false
    @Volatile private var closing = false
    private var user = ""
    private var password = ""
    @Volatile private var recovery: Thread? = null

    private val iClient = type("com.dukascopy.api.system.IClient")
    private val iContext = type("com.dukascopy.api.IContext")
    private val iHistory = type("com.dukascopy.api.IHistory")
    private val instrumentType = type("com.dukascopy.api.Instrument")
    private val periodType = type("com.dukascopy.api.Period")
    private val sideType = type("com.dukascopy.api.OfferSide")
    private val filterType = type("com.dukascopy.api.Filter")
    private val bid = sideType.getField("BID").get(null)
    private val weekends = filterType.getField("WEEKENDS").get(null)
    private val periods = mapOf(1 to "ONE_MIN", 5 to "FIVE_MINS", 15 to "FIFTEEN_MINS", 30 to "THIRTY_MINS", 60 to "ONE_HOUR", 240 to "FOUR_HOURS", 1_440 to "DAILY")
        .mapValues { periodType.getField(it.value).get(null) }
    private val client: Any

    // Class.getMethod can resolve every return type on IClient, including a desktop-only
    // image on an unrelated overload. Resolve only the public methods the demo reader uses.
    // The in-app reader already requires API 26 for D8 and java.lang.invoke.
    private fun method(name: String, result: Class<*>, vararg parameters: Class<*>) =
        MethodHandles.publicLookup().findVirtual(iClient, name, MethodType.methodType(result, parameters.toList()))

    private val listen = method("setSystemListener", Void.TYPE, type("com.dukascopy.api.system.ISystemListener"))
    private val connect = method("connect", Void.TYPE, String::class.java, String::class.java, String::class.java)
    private val disconnect = method("disconnect", Void.TYPE)
    private val instruments = method("getAvailableInstruments", Set::class.java)
    private val online = method("isConnected", java.lang.Boolean.TYPE)
    private val start = method("startStrategy", java.lang.Long.TYPE, type("com.dukascopy.api.IStrategy"))
    private val canReconnect = method("isReconnectAllowed", java.lang.Boolean.TYPE)
    private val reconnectClient = method("reconnect", Void.TYPE)

    init {
        // The SDK keeps its files below the home folder, and the app has none of its own.
        File(home, "JForex").mkdirs()
        System.setProperty("user.home", home.absolutePath)
        // Its log library would read the configuration in the SDK, which writes the talk with the login server everywhere.
        System.setProperty("log4j.defaultInitOverride", "true")
        client = inSdk { type("com.dukascopy.api.system.ClientFactory").getMethod("getDefaultInstance").invoke(null)!! }
        val listener = type("com.dukascopy.api.system.ISystemListener")
        listen.invokeWithArguments(client, proxy(listener) { name, _ ->
            when (name) {
                "onStop" -> context = null
                "onConnect" -> if (!closing) connected = true
                "onDisconnect" -> {
                    connected = false
                    quotes.clear()
                    if (!closing && loggedIn) recover()
                }
            }
            null
        })
    }

    /** Logs in and waits until prices can be read. A live account needs a PIN, which the SDK asks for with a picture that Android cannot show. */
    fun login(user: String, password: String) {
        this.user = user
        this.password = password
        inSdk {
            connect.invokeWithArguments(client, jnlp, user, password)
            if (!waitFor(120) { isConnected() }) throw TimeoutException("The price server of Dukascopy did not answer within 2 minutes. Try another network, for example Wi-Fi instead of mobile data.")
            connected = true
            openContext()
            loggedIn = true
        }
    }

    fun close() {
        closing = true
        loggedIn = false
        connected = false
        context = null
        user = ""
        password = ""
        recovery?.interrupt()
        quotes.clear()
        runCatching { disconnect.invokeWithArguments(client) }
    }

    override val state: BankMarket.State
        get() = when {
            !closing && connected && context != null -> BankMarket.State.CONNECTED
            loggedIn && !closing -> BankMarket.State.CONNECTING
            else -> BankMarket.State.DISCONNECTED
        }

    override fun serverTime(): Long = context?.let { call(iContext, it, "getTime", arrayOf()) as Long } ?: System.currentTimeMillis()

    override fun find(symbol: String): BankMarket.Listing {
        if (state != BankMarket.State.CONNECTED) throw BankMarket.Refused.offline()
        return listing(instrument(symbol))
    }

    override fun all(): List<BankMarket.Listing> {
        if (state != BankMarket.State.CONNECTED) throw BankMarket.Refused.offline()
        return available().map(::listing).sortedBy { it.symbol }
    }

    override fun bars(symbol: String, minutes: Int, limit: Int, since: Long?, until: Long?): BankMarket.Bars {
        if (state != BankMarket.State.CONNECTED) throw BankMarket.Refused.offline()
        val instrument = instrument(symbol)
        val period = periods[minutes] ?: throw BankMarket.Refused(400, "BAD_REQUEST", "Dukascopy has no bars of $minutes minutes here.")
        follow(instrument)
        return ask { read(instrument, period, limit, since, until) }
    }

    private fun listing(i: Any): BankMarket.Listing {
        fun currency(name: String) = get(get(i, name)!!, "getCurrencyCode") as String
        return BankMarket.Listing(i.toString().replace("/", ""), get(i, "getName") as String, (get(i, "getType") as Enum<*>).name,
            currency("getPrimaryJFCurrency"), currency("getSecondaryJFCurrency"), get(i, "getTickScale") as Int)
    }

    private fun available(): Collection<Any> = (instruments.invokeWithArguments(client) as Collection<*>).filterNotNull()

    private fun instrument(symbol: String): Any = available().firstOrNull { it.toString().replace("/", "") == symbol } ?: throw BankMarket.Refused.unknown(symbol)

    private fun isConnected() = online.invokeWithArguments(client) as Boolean

    /**
     * Prices arrive only for instruments that were asked for. The set is kept in the order of the last question, so when
     * it is full the market that was asked for longest ago is let go. The feed asks again for every market it shows.
     */
    private fun follow(instrument: Any) {
        val next = synchronized(followed) {
            if (instrument in followed) { followed.remove(instrument); followed.add(instrument); return }
            nextFollowed(followed, instrument, MAX_INSTRUMENTS)
        }
        ask { subscribe(next) }
        synchronized(followed) { followed.clear(); followed.addAll(next) }
    }

    private fun subscribe(instruments: Set<Any>) {
        call(iContext, context!!, "setSubscribedInstruments", arrayOf(Set::class.java, Boolean::class.javaPrimitiveType!!), instruments, false)
    }

    private fun openContext() {
        if (closing) return
        if (context == null) startReader()
        // A light reconnect preserves the strategy but can drop its subscriptions.
        val again = synchronized(followed) { LinkedHashSet(followed) }
        if (!closing && again.isNotEmpty()) ask { subscribe(again) }
    }

    private fun startReader() {
        val strategy = type("com.dukascopy.api.IStrategy")
        start.invokeWithArguments(client, proxy(strategy) { name, args ->
            when (name) {
                "onStart" -> if (!closing) context = args!![0]
                "onStop" -> {
                    context = null
                    quotes.clear()
                    if (!closing && loggedIn) recover()
                }
                "onTick" -> if (!closing && connected) {
                    val tick = args!![1]!!
                    quotes[args[0]!!] = BankMarket.Quote(get(tick, "getBid") as Double, get(tick, "getAsk") as Double, get(tick, "getTime") as Long)
                }
            }
            null
        })
        if (!waitFor(30) { context != null }) throw TimeoutException("The price reader did not start.")
    }

    private fun recover() {
        synchronized(this) {
            if (closing || recovery?.isAlive == true) return
            recovery = Thread({
                try { reconnect() } finally {
                    synchronized(this) {
                        recovery = null
                        // A second disconnect can arrive just as the first recovery finishes.
                        if (loggedIn && !closing && (!connected || context == null)) recover()
                    }
                }
            }, "fot-jforex-reconnect").apply { isDaemon = true; contextClassLoader = loader; start() }
        }
    }

    /** First the light way, which keeps the session; after five tries a new login with the same account. */
    private fun reconnect() {
        var pause = 3L
        var turn = 1
        while (!closing) {
            try {
                TimeUnit.SECONDS.sleep(pause)
                if (closing) return
                if (!isConnected()) {
                    if (turn <= 5 && canReconnect.invokeWithArguments(client) as Boolean) reconnectClient.invokeWithArguments(client)
                    else connect.invokeWithArguments(client, jnlp, user, password)
                }
                if (waitFor(20) { closing || isConnected() } && !closing) { connected = true; openContext(); return }
            } catch (_: InterruptedException) {
                return
            } catch (_: Exception) {
            }
            pause = minOf(pause * 2, 60)
            turn++
        }
    }

    private fun read(instrument: Any, period: Any, limit: Int, since: Long?, until: Long?): BankMarket.Bars {
        val c = context ?: throw BankMarket.Refused.offline()
        val history = call(iContext, c, "getHistory", arrayOf())!!
        val now = call(iContext, c, "getTime", arrayOf()) as Long
        val step = get(period, "getInterval") as Long
        fun barStart(t: Long) = call(iHistory, history, "getBarStart", arrayOf(periodType, Long::class.javaPrimitiveType!!), period, t) as Long
        val running = barStart(now)
        var newest = running - step
        if (until != null) newest = minOf(newest, barStart(until + 1) - step)
        val closed = ArrayList<BankMarket.Bar>()
        if (since == null) {
            bars(history, instrument, period, limit, newest).forEach { closed += bar(it) }
        } else {
            var from = barStart(since)
            if (from < since) from += step
            // The filter leaves out the flat bars of a closed market, so one stretch can hold fewer bars than it is long.
            while (closed.size < limit && from <= newest) {
                val to = minOf(newest, from + (limit - 1L) * step)
                for (b in range(history, instrument, period, from, to)) if (closed.size < limit) closed += bar(b)
                from = to + step
            }
            if (closed.size == limit && closed.last().time < newest) return BankMarket.Bars(closed, null, null, now)
        }
        // A historical request must not depend on a live tick being available.
        if (until != null) return BankMarket.Bars(closed, null, null, now)
        val open = call(iHistory, history, "getBar", arrayOf(instrumentType, periodType, sideType, Int::class.javaPrimitiveType!!), instrument, period, bid, 0)
        val quote = quotes[instrument] ?: call(iHistory, history, "getLastTick", arrayOf(instrumentType), instrument)?.let {
            BankMarket.Quote(get(it, "getBid") as Double, get(it, "getAsk") as Double, get(it, "getTime") as Long)
        }
        val running0 = open?.let(::bar)?.takeIf { it.time == running }
        return BankMarket.Bars(closed, running0, quote, now)
    }

    private fun bars(history: Any, instrument: Any, period: Any, count: Int, newest: Long): List<Any> =
        (call(iHistory, history, "getBars", arrayOf(instrumentType, periodType, sideType, filterType, Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!),
            instrument, period, bid, weekends, count, newest, 0) as List<*>).filterNotNull()

    private fun range(history: Any, instrument: Any, period: Any, from: Long, to: Long): List<Any> =
        (call(iHistory, history, "getBars", arrayOf(instrumentType, periodType, sideType, filterType, Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!),
            instrument, period, bid, weekends, from, to) as List<*>).filterNotNull()

    private fun bar(b: Any) = BankMarket.Bar(get(b, "getTime") as Long, get(b, "getOpen") as Double, get(b, "getHigh") as Double, get(b, "getLow") as Double, get(b, "getClose") as Double, get(b, "getVolume") as Double)

    /** For the locked adapter of demo orders. Prices never need it. */
    override fun <T> onReader(work: (context: Any) -> T): T = ask { work(context ?: throw BankMarket.Refused.offline()) }

    /** The SDK allows its data only on the thread of the reader. */
    private fun <T> ask(question: () -> T): T {
        val c = context ?: throw BankMarket.Refused.offline()
        @Suppress("UNCHECKED_CAST")
        val answer = call(iContext, c, "executeTask", arrayOf(Callable::class.java), Callable { question() }) as Future<T>
        try {
            return answer.get(ANSWER_SECONDS, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            answer.cancel(true)
            throw BankMarket.Refused(503, "SLOW_ANSWER", "Dukascopy is still loading these bars. The next request asks again.")
        } catch (e: ExecutionException) {
            (e.cause as? BankMarket.Refused)?.let { throw it }
            throw BankMarket.Refused(503, "NO_ANSWER", "Dukascopy did not return these bars. Try again.")
        }
    }

    override fun type(name: String): Class<*> = Class.forName(name, true, loader)

    /** Runs [work] with the loader of the SDK as the loader of the thread, which the SDK uses to find its parts. */
    private fun <T> inSdk(work: () -> T): T {
        val thread = Thread.currentThread()
        val before = thread.contextClassLoader
        thread.contextClassLoader = loader
        try {
            return work()
        } finally {
            thread.contextClassLoader = before
        }
    }

    private fun proxy(type: Class<*>, handle: (String, Array<Any?>?) -> Any?): Any =
        Proxy.newProxyInstance(loader, arrayOf(type), InvocationHandler { self, method: Method, args ->
            when (method.name) {
                "equals" -> self === args?.get(0)
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "FOT reader"
                else -> handle(method.name, args)
            }
        })

    companion object {
        const val DEMO_ADDRESS = "https://platform.dukascopy.com/demo/jforex.jnlp"
        const val LIVE_ADDRESS = "https://platform.dukascopy.com/live/jforex.jnlp"
        internal const val MAX_INSTRUMENTS = 20
        private const val ANSWER_SECONDS = 40L

        /** [followed] with [added] as the newest, and without the oldest ones beyond [max]. */
        internal fun <T> nextFollowed(followed: Collection<T>, added: T, max: Int): LinkedHashSet<T> =
            LinkedHashSet(followed.filter { it != added }.takeLast(max - 1)).apply { add(added) }

        private fun call(type: Class<*>, target: Any, name: String, params: Array<Class<*>>, vararg args: Any?): Any? = try {
            type.getMethod(name, *params).invoke(target, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }

        /** A getter without arguments on the public type that declares it. */
        private fun get(target: Any, name: String): Any? {
            val method = generateSequence(target.javaClass) { it.superclass }.flatMap { sequenceOf(it) + it.interfaces.asSequence() }
                .mapNotNull { k -> runCatching { k.getMethod(name) }.getOrNull()?.takeIf { java.lang.reflect.Modifier.isPublic(k.modifiers) } }.first()
            return try { method.invoke(target) } catch (e: InvocationTargetException) { throw e.targetException }
        }

        private fun waitFor(seconds: Int, done: () -> Boolean): Boolean {
            repeat(seconds * 5) {
                if (done()) return true
                Thread.sleep(200)
            }
            return done()
        }
    }
}
