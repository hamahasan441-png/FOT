package com.fot.core.p23.benchmark

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.toMarketSeries
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Instrument
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.fetch.BinanceArchive
import com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome
import com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest
import com.fot.core.p23.marketdata.fetch.BinanceMarket
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.LiveSeriesState
import com.fot.core.p23.omega.snrz.SnrzEngine
import com.fot.core.p23.omega.snrz.SnrzFrame
import com.fot.core.p23.omega.snrz.SnrzGrade
import com.fot.core.p23.omega.snrz.SnrzInput
import com.fot.core.p23.omega.snrz.SnrzLedger
import com.fot.core.p23.omega.snrz.SnrzMarks
import com.fot.core.p23.omega.snrz.SnrzRequest
import com.fot.core.p23.omega.snrz.SnrzRoute
import com.fot.core.p23.omega.snrz.SnrzSignal
import com.fot.core.p23.omega.snrz.SnrzWalk
import com.fot.core.p23.omega.snrz.SnrzWords
import com.fot.core.p23.qx.mission.TestPhone
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.sqrt

/** The signals of SNRZ on real 5-minute bars, by the rules of docs/SNRZ.md section 2. A market is written as SYMBOL or SYMBOL.P for its perpetual. */
internal object SnrzCheck {
    class Trade(val market: String, val s: SnrzSignal, val r: Double, val costUnit: Double) {
        val month: String = Instant.ofEpochMilli(s.closedMs).atZone(ZoneOffset.UTC).let { "${it.year}-${it.monthValue}" }
        fun after(costPct: Double) = r - costPct / 100 * costUnit
    }

    fun run(dir: File, transport: DownloadTransport, markets: List<String>, from: String, to: String) {
        val phone = TestPhone(dir)
        val bars = markets.map { m -> m to load(phone, dir, transport, m, from, to) }
        val clock = System.nanoTime()
        val all = bars.parallelStream().map { (m, list) -> m to trades(m, list) }.toList()
        println("\nRead in %.1f s".format(Locale.ROOT, (System.nanoTime() - clock) / 1e9))
        println("| Market | Bars of 5m | Signals | First target | Second target | Before costs | After 0.02 % | After 0.10 % | After 0.24 % |\n|---|---|---|---|---|---|---|---|---|")
        for ((k, p) in all.withIndex()) line("${p.first} (${bars[k].second.size})", p.second)
        val every = all.flatMap { it.second }
        line("All", every)
        println("\nt over all, months as groups: before costs ${t(every, 0.0)}, after 0.02 % ${t(every, 0.02)}, after 0.10 % ${t(every, 0.1)}")
        part("Pair", every) { it.s.route.label }
        part("Strength", every) { it.s.grade.label }
        part("Trend", every) { if (it.s.withTrend) "with" else "against" }
        part("Zone", every) { it.s.zone.topic!!.short(it.s.side) }
        part("Confirmation", every) { it.s.confirmation.topic!!.short(it.s.side) }
        val strong = every.filter { it.s.grade == SnrzGrade.STRONG }
        val weak = every.filter { it.s.grade == SnrzGrade.WEAK }
        if (strong.size > 1 && weak.size > 1) {
            fun v(x: List<Trade>) = x.map { it.r }.let { r -> val m = r.average(); r.sumOf { (it - m) * (it - m) } / (r.size - 1) / r.size }
            println("\nStrong minus weak: %+.3f, t %.2f".format(Locale.ROOT, strong.map { it.r }.average() - weak.map { it.r }.average(), (strong.map { it.r }.average() - weak.map { it.r }.average()) / sqrt(v(strong) + v(weak))))
        }
    }

    private fun line(name: String, x: List<Trade>) {
        fun m(c: Double) = if (x.isEmpty()) "" else "%+.3f".format(Locale.ROOT, x.map { it.after(c) }.average())
        fun pct(n: Int) = if (x.isEmpty()) "" else "%.0f %%".format(Locale.ROOT, 100.0 * n / x.size)
        println("| $name | ${x.size} | ${pct(x.count { it.s.firstMs != null })} | ${pct(x.count { it.r > 0 && it.s.end == com.fot.core.p23.omega.snrz.SnrzEnd.SECOND })} | ${m(0.0)} | ${m(0.02)} | ${m(0.1)} | ${m(0.24)} |")
    }

    private fun part(name: String, all: List<Trade>, of: (Trade) -> String) {
        println("\n| $name | Signals | First target | Second target | Before costs | After 0.02 % | After 0.10 % | After 0.24 % |\n|---|---|---|---|---|---|---|---|")
        all.groupBy(of).toSortedMap().forEach { (k, v) -> line("$k (t ${t(v, 0.0)})", v) }
    }

    /** The mean against zero, with the sum of each month as one group. */
    private fun t(all: List<Trade>, cost: Double): String {
        if (all.size < 30) return "too few"
        val mean = all.map { it.after(cost) }.average()
        val groups = all.groupBy { it.month }.values.map { g -> g.sumOf { it.after(cost) - mean } }
        val g = groups.size
        return if (g < 3) "too few" else "%.2f".format(Locale.ROOT, mean * all.size / sqrt(groups.sumOf { it * it } * g / (g - 1)))
    }

    private fun trades(market: String, bars: List<Candle>): List<Trade> {
        val input = SnrzInput.of(market, "real", false, listOf(MarketSeries(market, Timeframe.M5, bars)), Long.MAX_VALUE)
        val report = SnrzEngine.read(input)!!
        return report.signals.mapNotNull { s ->
            // Nobody buys at a close: the entry is the open of the next bar.
            val list = input.bars.getValue(s.route.confirm)
            val next = list.binarySearchBy(s.closedMs) { it.openTimeEpochMs }.let { if (it < 0) -it - 1 else it }
            val open = list.getOrNull(next)?.open ?: return@mapNotNull null
            val risk = if (s.long) open - s.stop else s.stop - open
            if (risk <= 0) return@mapNotNull null
            val end = SnrzWalk.follow(s.copy(entry = open, firstMs = null, end = null, endedMs = null, result = null), list, s.route.confirm.ms, 0)
            Trade(market, end, end.result ?: return@mapNotNull null, open / risk)
        }
    }

    /** The live feed of the app with real prices of this moment, read as the phone reads them. The saved signals stay in [dir] for the next run. */
    fun live(dir: File, transport: DownloadTransport, symbols: List<String>, seconds: Long) {
        val feed = LiveMarketFeed(BinanceSpotProvider(transport), historyBars = 500)
        val markets = symbols.map { Instrument(InstrumentId(it), it, it, AssetClass.CRYPTO, "USDT", 2, 0.01, demoOnly = false) }
        val wanted = markets.flatMapTo(LinkedHashSet()) { m -> SnrzRoute.wanted().map { LiveSeriesId(m, it) } }
        val states = HashMap<LiveSeriesId, LiveSeriesState>()
        val book = SnrzLedger(File(dir, "snrz-live.json"))
        val end = System.currentTimeMillis() + seconds * 1000
        val read = HashMap<Instrument, Any>()
        fun time(ms: Long) = Instant.ofEpochMilli(ms).toString().take(16)
        do {
            val step = feed.step(wanted)
            step.updates.forEach { states[it.id] = it }
            for (m in markets) {
                val series = SnrzRoute.wanted().mapNotNull { states[LiveSeriesId(m, it)]?.snapshot?.toMarketSeries() }.filter { it.candles.isNotEmpty() }
                if (series.isEmpty()) { println("${m.symbol}: ${states.values.firstOrNull { it.id.instrument == m }?.problem ?: "no bars yet"}"); continue }
                val now = System.currentTimeMillis() + (feed.clockOffsetMs ?: 0)
                val request = SnrzRequest(m.id.value, series.first().feedId, false, series, now, live = true)
                val key = series.map { it.candles.last().openTimeEpochMs } to (request.asOfMs < now)
                if (read.put(m, key) == key) continue
                val clock = System.nanoTime()
                val input = request.input()
                book.settle(input)
                val report = SnrzEngine.read(input)!!
                val new = book.offer(report)
                println("\n${m.symbol} at ${time(now)} UTC, ${series.joinToString(" ") { "${it.timeframe.label} ${it.candles.size} until ${time(it.candles.last().openTimeEpochMs + it.timeframe.minutes * 60_000L)}" }}, read in ${(System.nanoTime() - clock) / 1_000_000} ms")
                for ((route, view) in report.routes) {
                    val saved = book.all().filter { it.symbol == m.id.value }
                    val run = SnrzMarks.signals(view, saved).lastOrNull { it.end == null }
                    println("  ${route.label.replace("\u2192", "with")}: ${SnrzWords.answer(view, run)}, ${SnrzWords.line(view, run) { "%.2f".format(Locale.ROOT, it) }}; ${saved.count { it.route == route }} saved")
                }
                new.forEach { println("  NEW ${if (it.long) "BUY" else "SELL"} ${it.route.name} at ${time(it.closedMs)}: entry ${it.entry}, stop ${it.stop}, targets ${it.first} and ${it.second}, strength ${it.strength}. ${it.reasons.first()}") }
            }
            Thread.sleep(((step.nextAtMs ?: 0L) - System.currentTimeMillis()).coerceIn(500, 5_000))
        } while (System.currentTimeMillis() < end)
    }

    private fun load(phone: TestPhone, dir: File, transport: DownloadTransport, market: String, from: String, to: String): List<Candle> {
        val perpetual = market.endsWith(".P")
        val request = BinanceArchiveRequest(market.removeSuffix(".P"), Timeframe.M5, from, to, if (perpetual) BinanceMarket.USDM_PERPETUAL else BinanceMarket.SPOT, termsAccepted = true)
        val note = File(dir, "snrz-$market-$from-$to.id")
        val id = note.takeIf { it.exists() }?.readText() ?: when (val got = BinanceArchive(File(dir, "work"), phone.catalog, transport).run(request)) {
            is BinanceArchiveOutcome.Failed -> error("$market: ${got.code} ${got.message}")
            is BinanceArchiveOutcome.Imported -> (got.result as? ImportResult.Success)?.manifest?.datasetId?.also { note.writeText(it) } ?: error("$market: ${got.result}")
        }
        return checkNotNull(phone.catalog.candles(id))
    }
}
