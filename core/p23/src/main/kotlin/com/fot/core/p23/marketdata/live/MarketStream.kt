package com.fot.core.p23.marketdata.live

import com.fot.core.model.Instrument
import com.fot.core.p23.marketdata.DataProvenance
import com.fot.core.p23.marketdata.ProviderConnectionState
import com.fot.core.p23.marketdata.events.ConnectionStatus
import com.fot.core.p23.marketdata.events.DepthUpdate
import com.fot.core.p23.marketdata.events.EventHead
import com.fot.core.p23.marketdata.events.FeedChecks
import com.fot.core.p23.marketdata.events.FeedEvent
import com.fot.core.p23.marketdata.events.Quote
import com.fot.core.p23.marketdata.events.Trade
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.BookLevel
import com.fot.core.p23.quant.TradeClassificationMethod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.Closeable
import java.math.BigDecimal
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** What one open connection tells. Called from the thread of the connection. */
interface SocketEvents {
    fun opened()
    fun text(message: String)
    fun ended(reason: String)
}

/** Opens a connection. Separate, so that tests need no network. */
fun interface SocketOpener { fun open(url: String, events: SocketEvents): Closeable }

object OkHttpSocketOpener : SocketOpener {
    /** The exchange sends a ping every 20 seconds, which OkHttp answers. Its own ping finds a dead line. */
    private val client by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(30, TimeUnit.SECONDS).build() }

    override fun open(url: String, events: SocketEvents): Closeable {
        val socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = events.opened()
            override fun onMessage(webSocket: WebSocket, text: String) = events.text(text)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); events.ended("The exchange closed the stream ($code).") }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                events.ended(if (response != null) "The stream was refused (HTTP ${response.code})." else "The stream was lost (${t.javaClass.simpleName}).")
        })
        return Closeable { socket.cancel() }
    }
}

/**
 * Trades, best prices and book updates of one market as the exchange sends them (public data, no account). The queue is
 * bounded: when the reader is too slow, new events are dropped and counted, and the numbers of the events then show
 * the hole. The reader calls [drain]; that call also opens the connection again, with growing pauses.
 */
class BinanceStream(
    private val instrument: Instrument,
    private val opener: SocketOpener = OkHttpSocketOpener,
    private val nowMs: () -> Long = System::currentTimeMillis,
    capacity: Int = 16_384,
) : Closeable {
    private val queue = ArrayBlockingQueue<FeedEvent>(capacity)
    private val droppedCount = AtomicLong()
    private val unreadableCount = AtomicLong()
    private val lock = Any()
    private var line: Line? = null
    private var tries = 0
    private var nextTryMs = 0L
    private var closed = false

    @Volatile var state = ProviderConnectionState.DISCONNECTED; private set
    @Volatile var problem = ""; private set
    @Volatile var lastEventMs = 0L; private set
    val dropped: Long get() = droppedCount.get()
    val unreadable: Long get() = unreadableCount.get()

    private inner class Line : SocketEvents {
        var socket: Closeable? = null
        @Volatile var over = false
        /** A stream that worked for a while starts with short pauses again. */
        private var openedMs = 0L

        override fun opened() = change(ProviderConnectionState.CONNECTED, "") { openedMs = nowMs() }

        override fun text(message: String) {
            if (over) return
            val now = nowMs()
            val event = try { BinanceMessages.read(message, instrument, now) } catch (_: IllegalArgumentException) { unreadableCount.incrementAndGet(); return } catch (_: NoSuchElementException) { unreadableCount.incrementAndGet(); return }
            if (event is BinanceMessages.Shutdown) { ended("The exchange renews the connection."); return }
            val e = (event as? BinanceMessages.Event)?.event ?: return
            lastEventMs = now
            if (!queue.offer(FeedChecks.check(e))) droppedCount.incrementAndGet()
        }

        override fun ended(reason: String) = change(ProviderConnectionState.RECONNECTING, reason) {
            over = true
            socket?.close()
            line = null
            if (openedMs > 0 && nowMs() - openedMs > STABLE_MS) tries = 0
            nextTryMs = nowMs() + minOf(MAX_PAUSE_MS, FIRST_PAUSE_MS shl minOf(tries, 10))
            tries++
        }

        private fun change(to: ProviderConnectionState, reason: String, more: () -> Unit) = synchronized(lock) {
            if (over || closed || line !== this) return@synchronized
            more()
            state = to
            problem = reason
            val now = nowMs()
            // The reader must see this in the order of the events, so a full queue gives up its oldest one.
            val status = ConnectionStatus(BinanceMessages.head(instrument, now, now, null), to, reason)
            while (!queue.offer(status)) { queue.poll(); droppedCount.incrementAndGet() }
        }
    }

    /** Everything since the last call, in the order of its arrival. */
    fun drain(): List<FeedEvent> {
        connect()
        val out = ArrayList<FeedEvent>()
        queue.drainTo(out)
        return out
    }

    private fun connect() {
        val fresh = synchronized(lock) {
            if (closed || line != null || nowMs() < nextTryMs) return
            Line().also { line = it }
        }
        val socket = opener.open(url(instrument.id.value), fresh)
        synchronized(lock) { fresh.socket = socket; if (fresh.over || closed) socket.close() }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            line?.let { it.over = true; it.socket?.close() }
            line = null
            state = ProviderConnectionState.DISCONNECTED
        }
        queue.clear()
    }

    companion object {
        const val HOST = "wss://data-stream.binance.vision"
        private const val FIRST_PAUSE_MS = 1_000L
        private const val MAX_PAUSE_MS = 60_000L
        private const val STABLE_MS = 60_000L

        fun url(symbol: String): String {
            require(BinanceSpotProvider.SYMBOL.matches(symbol)) { BinanceSpotProvider.SYMBOL_HELP }
            val s = symbol.lowercase()
            return "$HOST/stream?streams=$s@aggTrade/$s@bookTicker/$s@depth@100ms"
        }
    }
}

/** The messages as `web-socket-streams.md` of binance-spot-api-docs describes them, read on 2026-12-25. */
internal object BinanceMessages {
    sealed interface Message
    class Event(val event: FeedEvent) : Message
    object Shutdown : Message
    /** The answer to a request, or a kind that was not asked for. */
    object Other : Message

    fun read(text: String, instrument: Instrument, receivedMs: Long): Message {
        val root = Json.parseToJsonElement(text).jsonObject
        val d = root["data"]?.jsonObject ?: root
        val kind = d["e"]?.jsonPrimitive?.content
        if (kind == "serverShutdown") return Shutdown
        if (kind == null && "u" !in d) return Other
        require(d.text("s") == instrument.id.value) { "Another market." }
        return when (kind) {
            "aggTrade" -> {
                val id = d.text("a").toLong()
                // "m" says that the buyer was waiting in the book, so the seller took the price.
                val taker = if (d.text("m").toBooleanStrict()) AggressorSide.SELL else AggressorSide.BUY
                Event(Trade(head(instrument, d.text("T").toLong(), receivedMs, id), id.toString(), d.number("p"), d.number("q"), taker, TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG))
            }
            "depthUpdate" -> Event(DepthUpdate(head(instrument, d.text("E").toLong(), receivedMs, d.text("u").toLong()), d.text("U").toLong(), d.levels("b"), d.levels("a")))
            // The best prices come without a time, so they get the one of their arrival.
            null -> Event(Quote(head(instrument, receivedMs, receivedMs, d.text("u").toLong()), d.number("b"), d.number("a"), d.number("B"), d.number("A")))
            else -> Other
        }
    }

    fun head(instrument: Instrument, eventMs: Long, receivedMs: Long, sequence: Long?) = EventHead(BinanceSpotProvider.FEED_ID, "Binance spot", instrument.id.value, eventMs, receivedMs, sequence,
        DataProvenance(BinanceSpotProvider.FEED_ID, "binance-spot-stream", instrument.id.value, BinanceStream.HOST, BinanceSpotProvider.IDENTITY.licenseLabel, receivedMs))

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
    private fun JsonObject.number(name: String) = text(name).exact()
    private fun JsonObject.levels(name: String) = getValue(name).jsonArray.map { it.jsonArray }.map { BookLevel(it[0].jsonPrimitive.content.exact(), it[1].jsonPrimitive.content.exact()) }
    private fun String.exact(): BigDecimal = toBigDecimal().stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
}
