package com.fot.core.p23.marketdata.live.jforex

import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchRequest
import com.fot.core.p23.marketdata.fetch.FetchResponse
import com.fot.core.p23.marketdata.live.JForexBridgeSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLDecoder

/**
 * Answers the questions of [JForexBridgeSource] inside the app, as the Termux bridge does on its port. So the feed, the
 * checks of every answer and the screens are the same for both ways. Nothing leaves the process.
 */
class InAppBridgeTransport(private val market: () -> BankMarket?) : DownloadTransport {
    override fun execute(request: FetchRequest): FetchResponse {
        require(request.url.startsWith("${JForexBridgeSource.ADDRESS}/v1/")) { "Only questions of the bridge are answered here." }
        val (status, body) = try {
            200 to answer(request.url.removePrefix(JForexBridgeSource.ADDRESS))
        } catch (e: BankMarket.Refused) {
            e.status to error(e.code, e.message.orEmpty())
        } catch (e: Exception) {
            500 to error("BRIDGE_FAULT", "The SDK of Dukascopy failed: ${e.javaClass.simpleName}${e.message?.let { ": ${it.take(200)}" } ?: ""}")
        }
        return FetchResponse(status, null, null, null, body.toByteArray().inputStream())
    }

    private fun answer(address: String): String {
        val path = address.substringBefore('?')
        val q = address.substringAfter('?', "").split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val m = market() ?: throw BankMarket.Refused.offline()
        return when (path) {
            "/v1/status" -> buildJsonObject {
                put("version", 1); put("state", m.state.name); put("account", if (m.demo) "DEMO" else "LIVE"); put("serverTime", m.serverTime())
            }.toString()
            "/v1/instrument" -> listing(m.find(symbol(q))).toString()
            "/v1/instruments" -> buildJsonObject { put("instruments", JsonArray(m.all().map(::listing))) }.toString()
            "/v1/bars" -> {
                val minutes = number(q, "minutes", -1L).toInt()
                if (minutes !in MINUTES) throw BankMarket.Refused(400, "BAD_REQUEST", "Dukascopy has no bars of this size here.")
                val limit = number(q, "limit", 500L)
                if (limit !in 1..MAX_BARS) throw BankMarket.Refused(400, "BAD_REQUEST", "limit must be from 1 to $MAX_BARS.")
                val got = m.bars(symbol(q), minutes, limit.toInt(), q["since"]?.let { number(q, "since", 0L) }, q["until"]?.let { number(q, "until", 0L) })
                buildJsonObject {
                    put("serverTime", got.serverTime)
                    put("closed", JsonArray(got.closed.map(::row)))
                    put("open", got.open?.let(::row) ?: JsonNull)
                    got.quote?.let { put("bid", it.bid); put("ask", it.ask); put("quoteTime", it.time) }
                }.toString()
            }
            else -> throw BankMarket.Refused(404, "UNKNOWN_PATH", "This question is not known.")
        }
    }

    private fun listing(l: BankMarket.Listing) = buildJsonObject {
        put("symbol", l.symbol); put("name", l.name); put("type", l.type); put("base", l.base); put("quote", l.quote); put("precision", l.precision)
    }

    private fun row(b: BankMarket.Bar) = buildJsonArray {
        add(JsonPrimitive(b.time)); listOf(b.open, b.high, b.low, b.close, b.volume).forEach { add(JsonPrimitive(it)) }
    }

    private fun error(code: String, message: String) = buildJsonObject { put("code", code); put("message", message) }.toString()

    private fun symbol(q: Map<String, String>): String =
        q["symbol"].orEmpty().uppercase().takeIf { JforexSymbol.matches(it) } ?: throw BankMarket.Refused(400, "BAD_REQUEST", "Use a symbol such as EURUSD.")

    private fun number(q: Map<String, String>, name: String, otherwise: Long): Long =
        q[name]?.let { it.toLongOrNull() ?: throw BankMarket.Refused(400, "BAD_REQUEST", "$name must be a whole number.") } ?: otherwise

    companion object {
        private val MINUTES = setOf(1, 5, 15, 30, 60, 240, 1_440)
        private const val MAX_BARS = 1_000L
        private val JforexSymbol = JForexBridgeSource.SYMBOL
    }
}
