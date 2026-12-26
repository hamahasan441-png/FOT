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
import com.fot.core.model.InstrumentId
import com.fot.core.model.LotSize
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.DatasetTradeDetail
import com.fot.core.p23.marketdata.events.Trade
import com.fot.core.p23.marketdata.fetch.BinanceArchive
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FeedRetryPolicy
import com.fot.core.p23.marketdata.fetch.FetchRequest
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.quant.AggressorSide
import com.fot.core.p23.quant.BookLevel
import com.fot.core.p23.quant.BookSnapshot
import com.fot.core.p23.quant.BookSyncState
import com.fot.core.p23.quant.QuantDataQuality
import com.fot.core.p23.quant.QuantProvenance
import com.fot.core.p23.quant.SourceKind
import com.fot.core.p23.quant.TradeClassificationMethod
import com.fot.core.p23.quant.TradeEvent
import com.fot.core.p23.quant.VolumeSemantics as QuantVolume
import com.fot.core.p23.risk.InstrumentSpec
import com.fot.core.p23.risk.MarketContract
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigDecimal

/** One pair of the exchange. [trades] counts those of the last 24 hours. */
data class ExchangeListing(val symbol: String, val trades: Long)

/**
 * Spot candles, trades and the order book from the public market-data address of Binance (Phase 04). The phone asks the
 * exchange directly: no server of ours, no account and no API key.
 *
 * Only finished bars are handed on as history, measured with the clock of the exchange and not
 * with the clock of the phone. The running bar is returned apart from them, so nothing that can
 * still change reaches an indicator, a backtest or a decision.
 *
 * This class makes one request per call. The caller keeps the request rate and the pauses.
 *
 * Format reference: github.com/binance/binance-spot-api-docs at 2ec5e9ca69bc71f5826e0bf69b052832a0ee766b.
 */
class BinanceSpotProvider(
    private val transport: DownloadTransport,
    private val localNowMs: () -> Long = { System.currentTimeMillis() },
) : LiveBarSource {

    override val identity: FeedIdentity = IDENTITY

    /** Exchange clock minus phone clock, or null before [syncClock] succeeded. */
    @Volatile override var clockOffsetMs: Long? = null
        private set

    override fun exchangeNowMs(): Long = localNowMs() + (clockOffsetMs ?: 0L)

    override fun capabilities(): ProviderCapabilities = ProviderCapabilities(
        historicalOhlc = true,
        liveOhlc = true,
        ticks = false,
        bidAsk = false,
        spread = false,
        volumeSemantics = VolumeSemantics.CENTRALIZED_EXCHANGE,
        marketSessions = false,
        tradingCalendar = false,
    )

    /** Reads the clock of the exchange. Half of the round trip is counted as travel time. */
    override fun syncClock(): ProviderResult<Long> {
        val before = localNowMs()
        return when (val got = get("$HOST/api/v3/time")) {
            is ProviderResult.Failure -> got
            is ProviderResult.Success -> {
                val server = runCatching { got.value.jsonObject["serverTime"]!!.jsonPrimitive.content.toLong() }.getOrNull()
                    ?: return unreadable()
                val offset = server - (before + localNowMs()) / 2L
                clockOffsetMs = offset
                ProviderResult.Success(offset)
            }
        }
    }

    /** Checks that the exchange trades [symbol] and reads its price step. */
    override fun lookup(symbol: String): ProviderResult<Instrument> {
        if (!SYMBOL.matches(symbol)) return ProviderResult.Failure("INVALID_SYMBOL", SYMBOL_HELP)
        return when (val got = get("$HOST/api/v3/exchangeInfo?symbol=$symbol&showPermissionSets=false")) {
            is ProviderResult.Failure -> got
            is ProviderResult.Success -> runCatching { instrument(symbol, got.value) }.getOrElse { unreadable() }
        }
    }

    /** Every pair that trades now, the ones with the most trades of the last 24 hours first. */
    fun markets(): ProviderResult<List<ExchangeListing>> = when (val got = get("$HOST/api/v3/ticker/24hr?type=MINI&symbolStatus=TRADING")) {
        is ProviderResult.Failure -> got
        is ProviderResult.Success -> runCatching {
            val rows = got.value.jsonArray.map { it.jsonObject }.map { ExchangeListing(it.text("symbol"), it.text("count").toLong()) }
            // A new listing without one trade has no price to look at.
            ProviderResult.Success(rows.filter { SYMBOL.matches(it.symbol) && it.trades > 0 }.sortedWith(compareByDescending(ExchangeListing::trades).thenBy(ExchangeListing::symbol)))
        }.getOrElse { unreadable() }
    }

    private fun instrument(symbol: String, root: JsonElement): ProviderResult<Instrument> {
        val info = root.jsonObject["symbols"]!!.jsonArray.map { it.jsonObject }.single { it.text("symbol") == symbol }
        val status = info.text("status")
        if (status != "TRADING") return ProviderResult.Failure("NOT_TRADING", "$symbol is not trading now (status $status).")
        val base = info.text("baseAsset")
        val quote = info.text("quoteAsset")
        fun filter(type: String) = info["filters"]!!.jsonArray.map { it.jsonObject }.singleOrNull { it.text("filterType") == type }
        val tick = filter("PRICE_FILTER")!!.text("tickSize").toBigDecimal().stripTrailingZeros()
        val lot = runCatching { filter("LOT_SIZE")!!.let { f -> LotSize(f.text("stepSize").toDouble(), f.text("minQty").toDouble(), f.text("maxQty").toDouble(), exchangeNowMs()) } }
            .getOrNull()?.takeIf { it.step > 0.0 && it.min > 0.0 && it.max >= it.min }
        if (tick <= BigDecimal.ZERO || base.isBlank() || quote.isBlank()) return unreadable()
        return ProviderResult.Success(
            Instrument(
                id = InstrumentId(symbol),
                symbol = symbol,
                displayName = "$base/$quote, Binance spot",
                assetClass = AssetClass.CRYPTO,
                quoteCurrency = quote,
                pricePrecision = tick.scale().coerceIn(0, 12),
                tickSize = tick.toDouble(),
                demoOnly = false,
                lot = lot,
            ),
        )
    }

    /** One candle request. Without `sinceEpochMs` the newest bars are returned. */
    override fun bars(request: HistoryRequest): ProviderResult<LiveBars> {
        val symbol = request.instrument.id.value
        if (!SYMBOL.matches(symbol)) return ProviderResult.Failure("INVALID_SYMBOL", SYMBOL_HELP)
        if (request.limit <= 0) return ProviderResult.Failure("INVALID_REQUEST", "limit must be positive")
        val url = buildString {
            append(HOST).append("/api/v3/klines?symbol=").append(symbol)
            append("&interval=").append(BinanceArchive.interval(request.timeframe))
            append("&limit=").append(request.limit.coerceAtMost(MAX_LIMIT))
            request.sinceEpochMs?.let { append("&startTime=").append(it) }
            request.asOfEpochMs?.let { append("&endTime=").append(it) }
        }
        return when (val got = get(url)) {
            is ProviderResult.Failure -> got
            is ProviderResult.Success -> {
                val rows = runCatching { got.value.jsonArray.map { candle(it.jsonArray) } }.getOrNull() ?: return unreadable()
                if (rows.zipWithNext().any { (a, b) -> b.openTimeEpochMs <= a.openTimeEpochMs }) return unreadable()
                val closedUntil = minOf(exchangeNowMs() - SETTLE_MS, request.asOfEpochMs ?: Long.MAX_VALUE)
                val (closed, open) = rows.partition { it.openTimeEpochMs + request.timeframe.minutes * 60_000L <= closedUntil }
                ProviderResult.Success(LiveBars(closed, open.lastOrNull()))
            }
        }
    }

    /**
     * One request for at most [MAX_LIMIT] trades, oldest first: from the trade number [fromId] on, from the time
     * [sinceMs] on, or the newest ones. One entry holds what one order took at one price.
     */
    fun trades(instrument: Instrument, fromId: Long? = null, sinceMs: Long? = null): ProviderResult<List<TradeEvent>> {
        val symbol = instrument.id.value
        if (!SYMBOL.matches(symbol)) return ProviderResult.Failure("INVALID_SYMBOL", SYMBOL_HELP)
        val from = fromId?.let { "&fromId=$it" } ?: sinceMs?.let { "&startTime=$it" }.orEmpty()
        return when (val got = get("$HOST/api/v3/aggTrades?symbol=$symbol&limit=$MAX_LIMIT$from")) {
            is ProviderResult.Failure -> got
            is ProviderResult.Success -> runCatching {
                val source = provenance(SourceKind.EXCHANGE_TRADE_STREAM, QuantVolume.REAL_TRADE_VOLUME)
                val rows = got.value.jsonArray.map { it.jsonObject }.map { row ->
                    val id = row.text("a").toLong()
                    // "m" says that the buyer was waiting in the book, so the seller took the price.
                    val seller = row.text("m").toBooleanStrict()
                    TradeEvent(id.toString(), id, row.text("T").toLong(), row.text("p").exact(), row.text("q").exact(), symbol, VENUE, FEED_ID,
                        if (seller) AggressorSide.SELL else AggressorSide.BUY, TradeClassificationMethod.PROVIDER_AGGRESSOR_FLAG, estimatedSide = false, provenance = source)
                }
                require(rows.zipWithNext().all { (a, b) -> b.sequence!! > a.sequence!! && b.timestampMs >= a.timestampMs })
                ProviderResult.Success(rows)
            }.getOrElse { unreadable() }
        }
    }

    /** The best [levels] prices on both sides of the order book now. The answer has no time, so it gets the one of its arrival. */
    fun book(instrument: Instrument, levels: Int = BOOK_LEVELS): ProviderResult<BookSnapshot> {
        val symbol = instrument.id.value
        if (!SYMBOL.matches(symbol)) return ProviderResult.Failure("INVALID_SYMBOL", SYMBOL_HELP)
        return when (val got = get("$HOST/api/v3/depth?symbol=$symbol&limit=$levels")) {
            is ProviderResult.Failure -> got
            is ProviderResult.Success -> runCatching {
                fun side(name: String) = got.value.jsonObject.getValue(name).jsonArray.map { it.jsonArray }
                    .map { BookLevel(it[0].jsonPrimitive.content.exact(), it[1].jsonPrimitive.content.exact()) }
                ProviderResult.Success(BookSnapshot(symbol, VENUE, FEED_ID, exchangeNowMs(), side("bids"), side("asks"), got.value.jsonObject.text("lastUpdateId").toLong(),
                    BookSyncState.SYNCHRONIZED, isCompleteSnapshot = true, provenance = bookSource()))
            }.getOrElse { unreadable() }
        }
    }

    /** The exchange answers with the book of this moment, so the age is what the way here can have taken. */
    override fun offer(instrument: Instrument): ProviderResult<LiveOffer> {
        val asked = System.nanoTime()
        return when (val got = book(instrument, OFFER_LEVELS)) {
            is ProviderResult.Failure -> got
            is ProviderResult.Success -> got.value.let { b ->
                if (!b.hasBothSides) ProviderResult.Failure("NO_OFFER", "The book of ${instrument.symbol} is empty.")
                else ProviderResult.Success(LiveOffer(b.bids.first().price.toDouble(), b.asks.first().price.toDouble(), (System.nanoTime() - asked) / 1_000_000))
            }
        }
    }

    internal fun bookSource() = provenance(SourceKind.EXCHANGE_BOOK_STREAM, QuantVolume.UNKNOWN)

    /** A trade of the stream in the form that [trades] gives. */
    internal fun trade(t: Trade) = TradeEvent(t.id, t.head.sequence, t.head.eventMs, t.price, t.size, t.head.instrumentId, VENUE, FEED_ID, t.taker, t.method, estimatedSide = false,
        provenance = provenance(SourceKind.EXCHANGE_TRADE_STREAM, QuantVolume.REAL_TRADE_VOLUME))

    private fun provenance(kind: SourceKind, volume: QuantVolume) = QuantProvenance(FEED_ID, VENUE, FEED_ID, kind, isSynthetic = false,
        volumeSemantics = volume, capturedAtMs = exchangeNowMs(), quality = QuantDataQuality.GOOD, licenseLabel = IDENTITY.licenseLabel)

    override fun loadHistory(request: HistoryRequest): ProviderResult<List<Candle>> = when (val got = bars(request)) {
        is ProviderResult.Failure -> got
        is ProviderResult.Success -> ProviderResult.Success(got.value.closed)
    }

    override fun poll(request: HistoryRequest): ProviderResult<List<MarketDataEvent>> = when (val got = bars(request)) {
        is ProviderResult.Failure -> got
        is ProviderResult.Success -> ProviderResult.Success(
            got.value.closed.map { bar ->
                MarketDataEvent.CandleUpdate(
                    instrumentId = request.instrument.id,
                    timeframe = request.timeframe,
                    candle = bar,
                    providerTimestampMs = bar.openTimeEpochMs + request.timeframe.minutes * 60_000L,
                    isClosed = true,
                )
            },
        )
    }

    private fun candle(row: JsonArray): Candle {
        fun number(index: Int): Double = row[index].jsonPrimitive.content.toDouble().also { require(it.isFinite()) }
        require(row.size >= MIN_COLUMNS)
        val low = number(3)
        val volume = number(5)
        require(low > 0 && volume >= 0 && low <= minOf(number(1), number(4)) && number(2) >= maxOf(number(1), number(4)))
        // A detail that contradicts its bar is left out, as in an import.
        return Candle(row[0].jsonPrimitive.content.toLong(), number(1), number(2), low, number(4), volume,
            tradedValue = number(7).takeIf { DatasetTradeDetail.turnoverFits(it, volume, low, number(2)) },
            boughtVolume = number(9).takeIf { DatasetTradeDetail.boughtFits(it, volume) })
    }

    private fun get(url: String): ProviderResult<JsonElement> = try {
        transport.execute(FetchRequest(url)).use { response ->
            if (response.status == 200) {
                val text = readBounded(response)
                if (text == null) unreadable() else runCatching { ProviderResult.Success(Json.parseToJsonElement(text)) }.getOrElse { unreadable() }
            } else {
                failure(response)
            }
        }
    } catch (_: IOException) {
        ProviderResult.Failure(NETWORK_ERROR, "The exchange could not be reached. Check the internet connection.", isTransient = true)
    }

    private fun failure(response: FetchResponse): ProviderResult.Failure {
        val status = response.status
        val asked = response.retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0L }
            ?.let { minOf(it, FeedRetryPolicy.MAX_RETRY_AFTER_MS / 1_000L) * 1_000L }
        return when {
            status == 429 -> ProviderResult.Failure(RATE_LIMITED, "The exchange asked for a pause.", isTransient = true, retryAfterMs = asked ?: 60_000L)
            status == 418 -> ProviderResult.Failure(RATE_LIMITED, "The exchange blocked this connection for a while.", isTransient = true, retryAfterMs = asked ?: BAN_MS)
            status == 403 -> ProviderResult.Failure(RATE_LIMITED, "The exchange refused this connection.", isTransient = true, retryAfterMs = asked ?: BAN_MS)
            // Not a fault to work around: the exchange does not serve this place.
            status == 451 -> ProviderResult.Failure(NOT_OFFERED, "The exchange does not offer this service at your location.")
            status >= 500 -> ProviderResult.Failure("HTTP_$status", "The exchange has a fault (HTTP $status).", isTransient = true, retryAfterMs = asked)
            status == 400 && errorCode(response) == INVALID_SYMBOL_CODE -> ProviderResult.Failure("UNKNOWN_SYMBOL", "The exchange does not know this symbol.")
            else -> ProviderResult.Failure("HTTP_$status", "The exchange refused the request (HTTP $status).")
        }
    }

    private fun errorCode(response: FetchResponse): Int? = runCatching {
        Json.parseToJsonElement(readBounded(response)!!).jsonObject["code"]!!.jsonPrimitive.content.toInt()
    }.getOrNull()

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

    /** The number as written, without the zeros at its end, so equal prices are equal keys. */
    private fun String.exact(): BigDecimal = toBigDecimal().stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.contentOrNull.orEmpty()

    private fun unreadable() = ProviderResult.Failure("UNREADABLE_ANSWER", "The answer of the exchange could not be read.", isTransient = true)

    companion object {
        const val FEED_ID = "binance-spot-public"
        const val TERMS_URL = "https://www.binance.com/en/terms"
        const val NETWORK_ERROR = "NETWORK_ERROR"
        const val RATE_LIMITED = "RATE_LIMITED"
        const val NOT_OFFERED = "NOT_OFFERED"
        const val MAX_LIMIT = LiveSources.MAX_LIMIT
        const val BOOK_LEVELS = 100
        private const val OFFER_LEVELS = 5
        internal const val VENUE = "Binance spot"
        const val SYMBOL_HELP = "Use the exchange symbol in capital letters without separators, for example BTCUSDT."

        private const val HOST = "https://data-api.binance.vision"
        private const val INVALID_SYMBOL_CODE = -1121
        private const val MIN_COLUMNS = 11
        private const val MAX_BODY_BYTES = 1024 * 1024
        /** The shortest ban the exchange documents. */
        private const val BAN_MS = 120_000L
        /** Last trades of a bar can be booked just after its end. */
        const val SETTLE_MS = 1_000L

        val SYMBOL = Regex("[A-Z0-9]{2,20}")

        /** The regular spot fee before any discount, in percent of the traded value of each fill. */
        const val ASSUMED_FEE_PCT = 0.1

        /** What a trade is assumed to cost: the fee, a spread of one price step and 0.02 % slippage. Not observed fills. */
        fun assumedCosts(instrument: Instrument) =
            ExecutionCosts(spreadTicks = 1.0, tickSize = instrument.tickSize, slippagePct = 0.02, commissionPct = ASSUMED_FEE_PCT)

        /** The contract as the exchange states it. Amounts that were never read stay unknown, so the risk stays unknown too. */
        fun contract(instrument: Instrument) = MarketContract(
            InstrumentSpec(instrument.symbol.uppercase(), instrument.tickSize, instrument.lot?.step, instrument.lot?.min, instrument.lot?.max, 1.0,
                "CRYPTO", instrument.quoteCurrency, "$FEED_ID:exchangeInfo", instrument.lot?.readAtMs),
            assumedCosts(instrument), "$FEED_ID:assumed-costs",
            "Assumed: the regular fee of the exchange, a spread of one price step and slippage. Not observed fills.",
        )

        val IDENTITY = FeedIdentity(
            feedId = FEED_ID,
            displayName = "Binance spot",
            providerName = "Binance public market data",
            sourceKind = DataSourceKind.LIVE_LICENSED,
            isSynthetic = false,
            licenseLabel = "Binance terms, accepted by the owner",
            providerLegalNote = "Public spot candles, read by this phone for personal use. Volume is what this exchange executed, not the whole market. Finished bars only.",
        )
    }
}
