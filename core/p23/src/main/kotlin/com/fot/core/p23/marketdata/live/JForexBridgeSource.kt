package com.fot.core.p23.marketdata.live

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.marketdata.DataSourceKind
import com.fot.core.marketdata.FeedIdentity
import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.MarketDataEvent
import com.fot.core.marketdata.ProviderCapabilities
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentClassifier
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchRequest
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.risk.InstrumentSpec
import com.fot.core.p23.risk.MarketContract
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** One instrument of the bank. */
data class BridgeListing(val symbol: String, val name: String, val type: String)

/** What the bridge says about its login. */
data class BridgeStatus(val state: String, val demo: Boolean) {
    val connected: Boolean get() = state == "CONNECTED"
}

/**
 * Prices of Dukascopy from the JForex bridge that the owner runs on the same phone (`services/jforex_bridge`). The
 * bridge holds the official SDK and the login of the bank; the app knows neither. It asks the loopback address only,
 * with the [pairingCode] that the bridge shows. The bridge has no function for orders.
 *
 * The candles are made of bid prices, as in JForex.
 */
class JForexBridgeSource(
    private val transport: DownloadTransport,
    private val localNowMs: () -> Long = { System.currentTimeMillis() },
    private val pairingCode: () -> String?,
) : LiveBarSource {

    override val identity: FeedIdentity = IDENTITY

    @Volatile override var clockOffsetMs: Long? = null
        private set

    /** The bridge is on this phone, so asking it often costs nobody anything. */
    override val everyMs: Long get() = 2_000L

    override fun exchangeNowMs(): Long = localNowMs() + (clockOffsetMs ?: 0L)

    override fun capabilities(): ProviderCapabilities = ProviderCapabilities(
        historicalOhlc = true, liveOhlc = true, ticks = false, bidAsk = true, spread = true,
        volumeSemantics = VolumeSemantics.QUOTED, marketSessions = false, tradingCalendar = false,
    )

    /** Whether the bridge runs, takes the code and is logged in. */
    fun status(): ProviderResult<BridgeStatus> = get("status") { BridgeStatus(it.text("state"), it.text("account") == "DEMO") }

    /** Every instrument the account can see, sorted by symbol. */
    fun instruments(): ProviderResult<List<BridgeListing>> = get("instruments") { root ->
        root.getValue("instruments").jsonArray.map { it.jsonObject }.map { BridgeListing(it.text("symbol"), it.text("name"), it.text("type")) }
            .filter { SYMBOL.matches(it.symbol) }
    }

    override fun syncClock(): ProviderResult<Long> {
        val before = localNowMs()
        return get("status") { root ->
            (root.text("serverTime").toLong() - (before + localNowMs()) / 2L).also { clockOffsetMs = it }
        }
    }

    /** [symbol] is the name of the bank without a slash, for example EURUSD or XAUUSD. */
    override fun lookup(symbol: String): ProviderResult<Instrument> {
        if (!SYMBOL.matches(symbol)) return ProviderResult.Failure("INVALID_SYMBOL", SYMBOL_HELP)
        return get("instrument?symbol=$symbol") { root ->
            val precision = root.text("precision").toInt()
            require(precision in 0..8 && root.text("symbol") == symbol)
            Instrument(
                id = InstrumentId(PREFIX + symbol), symbol = PREFIX + symbol, displayName = "${root.text("name")}, Dukascopy",
                // The bank has no kind of its own for coins, so the name is asked first.
                assetClass = InstrumentClassifier.classify(symbol.replace(".IDX", "")).takeIf { it != AssetClass.UNKNOWN } ?: when (root.text("type")) {
                    "FOREX" -> AssetClass.FX
                    "METAL" -> AssetClass.METAL
                    else -> AssetClass.UNKNOWN
                },
                quoteCurrency = root.text("quote"), pricePrecision = precision, tickSize = BigDecimal.ONE.movePointLeft(precision).toDouble(), demoOnly = false,
            )
        }
    }

    override fun bars(request: HistoryRequest): ProviderResult<LiveBars> {
        val symbol = request.instrument.id.value.removePrefix(PREFIX)
        if (!LiveSources.isJForex(request.instrument) || !SYMBOL.matches(symbol)) return ProviderResult.Failure("INVALID_SYMBOL", SYMBOL_HELP)
        if (request.limit <= 0) return ProviderResult.Failure("INVALID_REQUEST", "limit must be positive")
        val barMs = request.timeframe.minutes * 60_000L
        val query = buildString {
            append("bars?symbol=").append(symbol).append("&minutes=").append(request.timeframe.minutes)
            append("&limit=").append(request.limit.coerceAtMost(LiveSources.MAX_LIMIT))
            request.sinceEpochMs?.let { append("&since=").append(it) }
            request.asOfEpochMs?.let { append("&until=").append(it) }
        }
        return get(query) { root ->
            val until = minOf(root.text("serverTime").toLong(), request.asOfEpochMs ?: Long.MAX_VALUE)
            val closed = root.getValue("closed").jsonArray.map { candle(it.jsonArray) }
            require(closed.zipWithNext().all { (a, b) -> b.openTimeEpochMs > a.openTimeEpochMs })
            require(closed.all { it.openTimeEpochMs % barMs == 0L && it.openTimeEpochMs + barMs <= until })
            val open = root.getValue("open").takeIf { it !is JsonNull }?.let { candle(it.jsonArray) }
            val bid = root["bid"]?.jsonPrimitive?.content?.toDouble()
            val ask = root["ask"]?.jsonPrimitive?.content?.toDouble()
            val offer = bid != null && ask != null && bid > 0 && ask >= bid && ask.isFinite()
            LiveBars(closed, open, bid.takeIf { offer }, ask.takeIf { offer }, root["quoteTime"]?.jsonPrimitive?.content?.toLong())
        }
    }

    /** The bank says when its last price came, and only then the age is known. */
    override fun offer(instrument: Instrument): ProviderResult<LiveOffer> {
        if (clockOffsetMs == null) (syncClock() as? ProviderResult.Failure)?.let { return it }
        return when (val got = bars(HistoryRequest(instrument, Timeframe.M1, limit = 1))) {
            is ProviderResult.Failure -> got
            is ProviderResult.Success -> got.value.let { b ->
                if (b.bid == null || b.ask == null || b.offerMs == null) ProviderResult.Failure("NO_OFFER", "The bank gives no price of ${instrument.symbol} now.")
                else {
                    val timing = BankFeedHealth(b.offerMs, exchangeNowMs(), 0, 0, 0, 0, null)
                    val issue = timing.issue(true)
                    if (issue != null) ProviderResult.Failure("STALE_OFFER", issue, isTransient = true)
                    else ProviderResult.Success(LiveOffer(b.bid, b.ask, timing.ageMs()!!.coerceAtLeast(0)))
                }
            }
        }
    }

    /** A time grid alone cannot distinguish sessions from missing bars. BankGapCheck verifies recent holes against the bank. */
    override fun closedAt(instrument: Instrument, timeMs: Long): Boolean = true

    override fun loadHistory(request: HistoryRequest): ProviderResult<List<Candle>> = when (val got = bars(request)) {
        is ProviderResult.Failure -> got
        is ProviderResult.Success -> ProviderResult.Success(got.value.closed)
    }

    override fun poll(request: HistoryRequest): ProviderResult<List<MarketDataEvent>> = when (val got = bars(request)) {
        is ProviderResult.Failure -> got
        is ProviderResult.Success -> ProviderResult.Success(got.value.closed.map { bar ->
            MarketDataEvent.CandleUpdate(request.instrument.id, request.timeframe, bar, providerTimestampMs = bar.openTimeEpochMs + request.timeframe.minutes * 60_000L, isClosed = true)
        })
    }

    private fun candle(row: JsonArray): Candle {
        fun number(index: Int): Double = row[index].jsonPrimitive.content.toDouble().also { require(it.isFinite()) }
        val low = number(3)
        require(low > 0 && number(5) >= 0 && low <= minOf(number(1), number(4)) && number(2) >= maxOf(number(1), number(4)))
        return Candle(row[0].jsonPrimitive.content.toLong(), number(1), number(2), low, number(4), number(5))
    }

    private fun <T> get(question: String, read: (JsonObject) -> T): ProviderResult<T> {
        val code = pairingCode()?.takeIf { CODE.matches(it) } ?: return ProviderResult.Failure("NOT_PAIRED", "Enter the pairing code that the bridge shows.")
        return try {
            transport.execute(FetchRequest("$ADDRESS/v1/$question", mapOf("Authorization" to "Bearer $code"))).use { response ->
                val root = readBounded(response)?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
                when {
                    root == null -> unreadable()
                    response.status == 200 -> runCatching { ProviderResult.Success(read(root)) }.getOrElse { unreadable() }
                    else -> {
                        val message = runCatching { root.text("message") }.getOrNull()?.take(300) ?: "The bridge refused the request (HTTP ${response.status})."
                        ProviderResult.Failure(runCatching { root.text("code") }.getOrDefault("HTTP_${response.status}"), message, isTransient = response.status >= 500 || response.status == 401)
                    }
                }
            }
        } catch (_: IOException) {
            ProviderResult.Failure(BinanceSpotProvider.NETWORK_ERROR, "The bridge does not answer. Start it in Termux and keep it open.", isTransient = true)
        }
    }

    private fun readBounded(response: FetchResponse): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = response.body.read(buffer)
            if (read < 0) return out.toString("UTF-8")
            if (out.size() + read > MAX_BODY_BYTES) return null
            out.write(buffer, 0, read)
        }
    }

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

    private fun unreadable() = ProviderResult.Failure("UNREADABLE_ANSWER", "The answer of the bridge could not be read.", isTransient = true)

    companion object {
        const val FEED_ID = "dukascopy-jforex-bridge"
        /** In front of the symbol in every ID, so EURUSD of the bank and EURUSD of the demo stay apart. */
        const val PREFIX = "DUKASCOPY:"
        const val SYMBOL_HELP = "Use the name of Dukascopy without a slash, for example EURUSD, XAUUSD or USA500.IDXUSD."
        const val ADDRESS = "http://127.0.0.1:47615"
        private const val MAX_BODY_BYTES = 1024 * 1024

        val SYMBOL = Regex("[A-Z0-9.]{3,24}")
        val CODE = Regex("[a-z2-7]{32}")

        /** The SDK inside the app needs no pairing. The source still sends a code, and the in-app answers ignore it. */
        const val IN_APP_CODE = "inappinappinappinappinappinappin"

        /** The commission of the bank for a small account, as assumed here, in percent of the traded value of each fill. */
        const val ASSUMED_FEE_PCT = 0.0035

        /** What a trade is assumed to cost: the commission, and 0.015 % for half the spread and slippage. Not observed fills. */
        fun assumedCosts(instrument: Instrument) = ExecutionCosts(tickSize = instrument.tickSize, slippagePct = 0.015, commissionPct = ASSUMED_FEE_PCT)

        /** The bridge does not read which amounts the bank accepts, so they stay unknown and the risk stays unknown too. */
        fun contract(instrument: Instrument) = MarketContract(
            InstrumentSpec(instrument.symbol.uppercase(), instrument.tickSize, null, null, null, 1.0, instrument.assetClass.name, instrument.quoteCurrency, "$FEED_ID:instrument", null),
            assumedCosts(instrument), "$FEED_ID:assumed-costs", "Assumed: a commission of 0.0035 % and 0.015 % for spread and slippage. Not observed fills.",
        )

        val IDENTITY = FeedIdentity(
            feedId = FEED_ID, displayName = "Dukascopy", providerName = "Dukascopy through the JForex bridge of the owner", sourceKind = DataSourceKind.LIVE_LICENSED, isSynthetic = false,
            licenseLabel = "Account terms of Dukascopy, accepted by the owner",
            providerLegalNote = "Bid prices of one bank, read with the login of the owner for personal use. Volume is what the bank quoted, not what was traded. Finished bars only.",
        )
    }
}

/** Reaches the bridge and nothing else: every address except [JForexBridgeSource.ADDRESS] is refused, and no proxy is asked. */
class LoopbackTransport : DownloadTransport {
    private val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    override fun execute(request: FetchRequest): FetchResponse {
        require(request.url.startsWith("${JForexBridgeSource.ADDRESS}/")) { "Only the bridge on this phone is permitted." }
        val builder = Request.Builder().url(requireNotNull(request.url.toHttpUrlOrNull()))
        request.headers.forEach { (name, value) -> builder.header(name, value) }
        val response = http.newCall(builder.build()).execute()
        return FetchResponse(response.code, null, null, null, response.body?.byteStream() ?: ByteArray(0).inputStream())
    }
}
