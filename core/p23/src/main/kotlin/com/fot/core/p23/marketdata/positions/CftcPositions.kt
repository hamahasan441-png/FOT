package com.fot.core.p23.marketdata.positions

import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.FetchRequest
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * A futures market of the report "Commitments of Traders" and the chart symbols that it belongs to.
 * With [inverse] the contract is the second currency of the pair: more yen contracts mean a lower USDJPY.
 */
enum class PositionMarket(val code: String, val label: String, val inverse: Boolean, vararg names: String) {
    GOLD("088691", "gold", false, "XAUUSD", "GOLD", "PAXGUSD", "XAUTUSD"),
    SILVER("084691", "silver", false, "XAGUSD", "SILVER"),
    PLATINUM("076651", "platinum", false, "XPTUSD", "PLATINUM"),
    PALLADIUM("075651", "palladium", false, "XPDUSD", "PALLADIUM"),
    COPPER("085692", "copper", false, "XCUUSD", "COPPER"),
    OIL("067651", "WTI crude oil", false, "XTIUSD", "USOIL", "WTI"),
    EURO("099741", "euro", false, "EURUSD"),
    POUND("096742", "British pound", false, "GBPUSD"),
    AUSTRALIA("232741", "Australian dollar", false, "AUDUSD"),
    NEW_ZEALAND("112741", "New Zealand dollar", false, "NZDUSD"),
    YEN("097741", "Japanese yen", true, "USDJPY"),
    FRANC("092741", "Swiss franc", true, "USDCHF"),
    CANADA("090741", "Canadian dollar", true, "USDCAD"),
    MEXICO("095741", "Mexican peso", true, "USDMXN"),
    SP500("13874+", "S&P 500", false, "SPX", "SPX500", "SP500", "US500", "USA500"),
    NASDAQ("20974+", "Nasdaq 100", false, "NDX", "NAS100", "US100", "USTEC"),
    DOW("12460+", "Dow Jones", false, "DJI", "DJ30", "US30", "WS30"),
    BITCOIN("133741", "bitcoin", false, "BTCUSD", "XBTUSD", "BTC"),
    ETHER("146021", "ether", false, "ETHUSD", "ETH"),
    SOLANA("177741", "solana", false, "SOLUSD", "SOL"),
    XRP("176740", "XRP", false, "XRPUSD", "XRP");

    private val names = names.toSet()

    /** Metals and oil are in the report that names managed money, everything else in the one that names leveraged funds. */
    private val commodity get() = this in GOLD..OIL
    internal val dataset get() = if (commodity) "72hh-3qpy" else "gpe5-46if"
    internal val longs get() = if (commodity) "m_money_positions_long_all" else "lev_money_positions_long"
    internal val shorts get() = if (commodity) "m_money_positions_short_all" else "lev_money_positions_short"
    val holders: String get() = if (commodity) "managed money" else "leveraged funds"

    companion object {
        /** The market of a chart symbol, or null. USDT and USDC count as dollars, and one more letter as a broker suffix. */
        fun of(symbol: String): PositionMarket? {
            val name = symbol.trim().uppercase().substringAfterLast(':').filter { it.isLetterOrDigit() }
            val forms = listOf(name, name.removeSuffix("T"), name.removeSuffix("C"), name.removeSuffix("USD")) + if (name.length == 7) listOf(name.dropLast(1)) else emptyList()
            return forms.firstNotNullOfOrNull { form -> entries.firstOrNull { form in it.names } }
        }
    }
}

/** One report. It counts the contracts at the end of [day], but nobody knew it before [publishedAtMs]. */
@Serializable
data class PositionReport(val day: String, val publishedAtMs: Long, val openInterest: Long, val longs: Long, val shorts: Long) {
    /** Long minus short contracts of the funds as a share of all open contracts. */
    val net: Double get() = (longs - shorts).toDouble() / openInterest
}

/** What was known at one time. [rank] is the share of the [compared] reports of the year before it with a lower [net], or null when there are too few. */
class PositionReading(val market: PositionMarket, val report: PositionReport, val before: PositionReport?, val rank: Double?, val compared: Int, val old: Boolean) {
    val net: Double get() = report.net
}

sealed interface PositionAnswer {
    class Known(val reading: PositionReading) : PositionAnswer
    /** [off] is true while the owner has not switched the report on. */
    class None(val reason: String, val off: Boolean = false) : PositionAnswer
}

@Serializable
data class PositionHistory(val fetchedAtMs: Long, val reports: List<PositionReport>)

@Serializable
data class PositionState(val enabled: Boolean = false, val markets: Map<PositionMarket, PositionHistory> = emptyMap())

/**
 * Positions of large traders from the public service of the CFTC, an authority of the United
 * States. It needs no account and no key. One request loads one market. The report came once a week
 * until December 2026 and comes twice a week since then.
 *
 * The time when the service stored a report is its publication time. So a chart that ends in the past
 * gets the report that was public then, also in the weeks of 2025 when the reports came late. Reports
 * from before September 2022 were stored together, so they count as published in that month.
 *
 * It describes who holds what. `PHASE04_POSITIONS.md` has the test: it gives no signal.
 */
class CftcPositions(
    file: File?,
    transport: () -> DownloadTransport,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val transport by lazy(transport)
    private val store = file?.let { P23JsonStore(it, PositionState.serializer()) }
    /** Held while the service is asked. The switch of the owner never waits for it. */
    private val requestLock = Any()
    private val stateLock = Any()
    private val failedAt = HashMap<PositionMarket, Pair<Long, String>>()

    @Volatile var state: PositionState = (store?.load() as? StoreLoadResult.Loaded)?.value ?: PositionState()
        private set

    /** False when the choice could not be saved. */
    fun setEnabled(enabled: Boolean): Boolean = change { it.copy(enabled = enabled) }

    /** What was public at [asOfMs] about the market of [symbol]. It asks the service when a new report is due, so never call it on the main thread. */
    fun read(symbol: String, asOfMs: Long = nowMs()): PositionAnswer {
        val market = PositionMarket.of(symbol) ?: return PositionAnswer.None("The positions report has no market for $symbol.")
        if (!state.enabled) return PositionAnswer.None("The positions report is switched off. Switch it on in Settings.", off = true)
        val problem = synchronized(requestLock) { if (due(market)) load(market) else failedAt[market]?.second }
        val history = state.markets[market] ?: return PositionAnswer.None(problem ?: "The report is not loaded yet.")
        return reading(market, history.reports, asOfMs)?.let { PositionAnswer.Known(it) }
            ?: PositionAnswer.None("No report from before the end of this chart is known. The publication times start in September 2022.")
    }

    /** The stored reading of now, without a request. */
    fun stored(symbol: String): PositionReading? = PositionMarket.of(symbol)?.let { m -> state.markets[m]?.let { reading(m, it.reports, nowMs()) } }

    private fun due(market: PositionMarket): Boolean {
        val now = nowMs()
        failedAt[market]?.let { (at, _) -> if (now - at in 0 until RETRY_MS) return false }
        val known = state.markets[market] ?: return true
        // Two reports are at least two days apart.
        return now - known.reports.last().publishedAtMs >= NEXT_MS && now - known.fetchedAtMs !in 0 until REPEAT_MS
    }

    private fun load(market: PositionMarket): String? {
        val problem = try {
            transport.execute(FetchRequest(url(market))).use { response ->
                when {
                    response.status == 429 -> "The service of the CFTC asked for a pause."
                    response.status != 200 -> "The service of the CFTC refused the request (HTTP ${response.status})."
                    else -> {
                        val reports = text(response.body)?.let { parse(it, nowMs()) }
                        if (reports == null) "The answer of the CFTC could not be read."
                        else { change { it.copy(markets = it.markets + (market to PositionHistory(nowMs(), reports))) }; null }
                    }
                }
            }
        } catch (_: IOException) {
            "The service of the CFTC could not be reached. Check the internet connection."
        }
        if (problem == null) failedAt.remove(market) else failedAt[market] = nowMs() to problem
        return problem
    }

    private fun change(next: (PositionState) -> PositionState): Boolean = synchronized(stateLock) {
        state = next(state)
        store?.save(state) ?: true
    }

    companion object {
        const val FILE_NAME = "positions.json"
        const val HOST = "https://publicreporting.cftc.gov"
        private const val MIN_COMPARED = 26
        private const val FIRST_DAY = "2021-08-31"
        private const val YEAR_DAYS = 365L
        private const val NEXT_MS = 47 * 3_600_000L
        private const val REPEAT_MS = 6 * 3_600_000L
        private const val RETRY_MS = 10 * 60_000L
        /** Longer than any wait for a report that comes in time, holidays included. */
        private const val OLD_DAYS = 16L
        private const val MAX_BYTES = 2_000_000

        internal fun url(market: PositionMarket): String {
            fun q(name: String, value: String) = URLEncoder.encode(name, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
            return "$HOST/resource/${market.dataset}.json?" + listOf(
                q("\$select", ":created_at as published,report_date_as_yyyy_mm_dd as day,open_interest_all as open_contracts,${market.longs} as longs,${market.shorts} as shorts"),
                q("\$where", "cftc_contract_market_code='${market.code}' and report_date_as_yyyy_mm_dd>='$FIRST_DAY'"),
                q("\$order", "report_date_as_yyyy_mm_dd"), q("\$limit", "2000"),
            ).joinToString("&")
        }

        /** Every report of an answer in the order of its days, or null when one of them cannot be right. */
        internal fun parse(text: String, nowMs: Long): List<PositionReport>? = runCatching {
            val reports = Json.parseToJsonElement(text).jsonArray.map { row ->
                fun value(name: String) = row.jsonObject.getValue(name).jsonPrimitive.content
                val day = LocalDate.parse(value("day").substringBefore('T'))
                PositionReport(day.toString(), Instant.parse(value("published")).toEpochMilli(), value("open_contracts").toLong(), value("longs").toLong(), value("shorts").toLong()).also { w ->
                    require(w.openInterest > 0 && w.longs in 0..w.openInterest && w.shorts in 0..w.openInterest)
                    require(w.publishedAtMs > day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() && w.publishedAtMs <= nowMs + 86_400_000L)
                }
            }
            require(reports.isNotEmpty() && reports.zipWithNext().all { (a, b) -> a.day < b.day })
            reports
        }.getOrNull()

        /** The newest report that was public at [asOfMs], compared with those before it. */
        internal fun reading(market: PositionMarket, reports: List<PositionReport>, asOfMs: Long): PositionReading? {
            val known = reports.filter { it.publishedAtMs <= asOfMs }
            val last = known.lastOrNull() ?: return null
            val day = LocalDate.parse(last.day)
            val before = known.dropLast(1).filter { it.day >= day.minusDays(YEAR_DAYS).toString() }
            val rank = if (before.size >= MIN_COMPARED) before.count { it.net < last.net }.toDouble() / before.size else null
            return PositionReading(market, last, before.lastOrNull(), rank, before.size, old = asOfMs - day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() > OLD_DAYS * 86_400_000L)
        }

        private fun text(body: java.io.InputStream): String? {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = body.read(buffer)
                if (read < 0) return out.toString("UTF-8")
                if (out.size() + read > MAX_BYTES) return null
                out.write(buffer, 0, read)
            }
        }
    }
}
