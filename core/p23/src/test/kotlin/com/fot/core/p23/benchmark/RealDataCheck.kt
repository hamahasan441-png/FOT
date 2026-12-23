package com.fot.core.p23.benchmark

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.fetch.BinanceArchive
import com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome
import com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.OkHttpDownloadTransport
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedRunner
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.positions.CftcPositions
import com.fot.core.p23.marketdata.positions.PositionAnswer
import com.fot.core.p23.marketdata.positions.PositionMarket
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.quant.level.LevelStudyOutcome
import com.fot.core.p23.qx.QxFormulaDiscovery
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.TestPhone
import java.io.File
import java.util.Locale

/**
 * Runs the research of the app on real prices: `./gradlew :core:p23:realDataCheck --args="--dir=/tmp/real --accept-terms"`.
 * The files come from the public Binance archive under its terms (CC BY-NC-SA 4.0, personal use). They are
 * never written into the repository. It is not a test: it needs the network and its numbers are market history.
 */
fun main(args: Array<String>) {
    fun value(name: String, default: String) = args.firstOrNull { it.startsWith("--$name=") }?.substringAfter('=') ?: default
    require("--accept-terms" in args) { "Read ${BinanceArchive.TERMS_URL} and pass --accept-terms." }
    val dir = File(value("dir", "build/real-data"))
    val steps = value("steps", "study,models").split(',')
    val phone = TestPhone(dir)
    // The bucket behind data.binance.vision, for networks that reach only this host.
    val base = value("host", BinanceArchive.HOST)
    val http = OkHttpDownloadTransport()
    val transport = DownloadTransport { http.execute(it.copy(url = it.url.replace(BinanceArchive.HOST, base))) }

    if ("positions" in steps) return positions()
    if ("live" in steps) return live(value("symbols", "BTCUSDT").split(','), value("seconds", "150").toLong())

    val pooled = LinkedHashMap<String, ArrayList<LevelModelFamilies.Scores>>()
    for (symbol in value("symbols", "BTCUSDT").split(',')) {
        val request = BinanceArchiveRequest(symbol, Timeframe.valueOf(value("timeframe", "M5")), value("from", "2024-01"), value("to", "2024-12"), termsAccepted = true)
        val clock = System.nanoTime()
        val manifest = phone.catalog.list().firstOrNull { it.instrument == symbol && it.resolution.timeframe == request.timeframe }
            ?: when (val got = BinanceArchive(File(dir, "work"), phone.catalog, transport).run(request)) {
                is BinanceArchiveOutcome.Failed -> error("$symbol: ${got.code} ${got.message}")
                is BinanceArchiveOutcome.Imported -> (got.result as? ImportResult.Success)?.manifest ?: error("$symbol: ${got.result}")
            }
        println("\n## $symbol: ${manifest.recordCount} bars, quality ${manifest.qualityReport.quality}, ${manifest.qualityReport.issues.joinToString(" ")} (${seconds(clock)})")
        val bars = checkNotNull(phone.catalog.candles(manifest.datasetId))
        val series = MarketSeries(symbol, request.timeframe, bars)

        if ("study" in steps) {
            val t = System.nanoTime()
            when (val r = LevelStudy.run(series, ChartDatasets.assumedCosts(manifest), exchangeVolume = true)) {
                is LevelStudyOutcome.Unavailable -> println("Study: ${r.reason}")
                is LevelStudyOutcome.Done -> r.result.run {
                    println("Study (${seconds(t)}): ${tests.size} visits. First part ${f(first.reversed)} reversed, chance ${f(first.chance)}, t ${f(first.tStat)}. Later ${f(later.reversed)}, ${f(later.chance)}, t ${f(later.tStat)}. Holds: $overallHolds. Costs need ${f(costShare)} more.")
                    features.forEach { println("  ${it.feature.name}: first ${f(it.score.selection.mean)} (t ${f(it.score.selection.tStat)}), later ${f(it.score.check.mean)} (t ${f(it.score.check.tStat)}), holds ${it.score.holds}, better side ${it.filtered?.let { s -> "${f(s.excess)} over chance, ${s.tests} visits" }}") }
                    println("  Model: loss ${f(model.lossModel)}, chance ${f(model.lossChance)}, average ${f(model.lossAverage)}, gain p05 ${model.improvementP05?.let(::f)}, better ${model.better}")
                    println("  Left out: $leftOut")
                }
            }
        }
        if ("models" in steps) {
            val t = System.nanoTime()
            val features = LevelStudy.features(com.fot.core.indicators.factor.FactorPanel.fields(bars, true))
            val visits = LevelStudy.visits(series, features).tests
            println("Families (${visits.size - visits.size / 2} later visits):")
            for (s in LevelModelFamilies.compare(bars, visits, features.size)) {
                println("  ${s.name.padEnd(40)} gain ${f(s.mean)}  z ${f(s.z)}  p05 ${f(s.p05)}")
                pooled.getOrPut(s.name) { ArrayList() } += s
            }
            println("  ${seconds(t)}")
        }
        if ("formulas" in steps) {
            val t = System.nanoTime()
            when (val r = QxFormulaDiscovery(phone.catalog, null) { bars[bars.size * 4 / 5].openTimeEpochMs }.run(manifest.datasetId)) {
                is QxFormulaDiscovery.Result.Unavailable -> println("Formulas: ${r.reason}")
                is QxFormulaDiscovery.Result.Done -> {
                    println("Formulas (${seconds(t)}): ${r.search.tried.size} tried on ${r.series.candles.size} bars, ${r.search.held.size} of ${r.search.found.size} checked hold.")
                    for (x in r.search.found) println("  ${if (x in r.search.held) "holds" else "     "} ${x.origin.label.padEnd(8)} first ${f(x.result.first.mean)} (t ${f(x.result.first.tStat)}), later ${f(x.result.later.mean)} (t ${f(x.result.later.tStat)}), shifted ${f(x.result.shiftedP)}, same as ${x.result.explainedBy}: ${x.result.expression.text}")
                }
            }
        }
        if ("mission" in steps) {
            val t = System.nanoTime()
            val mission = phone.create(value("goal", "Discover_why_support_levels_break_or_reverse_on_SYMBOL_${request.timeframe.label.lowercase()}_and_develop_a_robust_strategy").replace("SYMBOL", symbol).replace('_', ' '), MissionBudget(maxCandidates = value("rules", "3").toInt(), maxMinutes = 120))
            val done = phone.run(mission.id) { m -> m.log.lastOrNull()?.let { println("  [${seconds(t)}] ${it.step}: ${it.summary}") } }
            println("Mission (${seconds(t)}): ${done.state} ${done.message}")
            println(done.report)
        }
    }
    if (pooled.values.any { it.size > 1 }) {
        println("\n## All symbols together")
        for ((name, parts) in pooled) {
            val all = LevelModelFamilies.Scores(name, parts.flatMap { it.gain.toList() }.toDoubleArray())
            println("  ${name.padEnd(40)} gain ${f(all.mean)}  z ${f(all.z)}  p05 ${f(all.p05)}  better in ${parts.count { it.mean > 0 }} of ${parts.size}")
        }
    }
}

/** Every market of the positions report from the real service. */
private fun positions() {
    val source = CftcPositions(null, { OkHttpDownloadTransport() }).apply { setEnabled(true) }
    val symbols = mapOf(PositionMarket.YEN to "USDJPY", PositionMarket.FRANC to "USDCHF", PositionMarket.CANADA to "USDCAD", PositionMarket.MEXICO to "USDMXN")
    for (m in PositionMarket.entries) {
        val symbol = symbols[m] ?: m.label.let { l -> listOf("XAUUSD", "XAGUSD", "XPTUSD", "XPDUSD", "XCUUSD", "USOIL", "EURUSD", "GBPUSD", "AUDUSD", "NZDUSD", "US500", "NAS100", "US30", "BTCUSDT", "ETHUSDT", "SOLUSDT", "XRPUSDT").single { PositionMarket.of(it)?.label == l } }
        when (val a = source.read(symbol)) {
            is PositionAnswer.None -> println("${m.name}: ${a.reason}")
            is PositionAnswer.Known -> a.reading.run { println("${symbol.padEnd(8)} ${m.label.padEnd(18)} ${source.state.markets.getValue(m).reports.size} reports, ${report.day}, net ${f(net)}, before ${before?.net?.let(::f)}, rank ${rank?.let(::f)} of $compared, old $old") }
        }
        Thread.sleep(1_000)
    }
    println("USDJPY on 2025-11-20: ${(source.read("USDJPY", java.time.Instant.parse("2025-11-20T12:00:00Z").toEpochMilli()) as PositionAnswer.Known).reading.report}")
}

/** The live feed of the app against the real exchange: clock, symbols, every timeframe, and new bars as they end. */
private fun live(symbols: List<String>, seconds: Long) {
    var requests = 0
    val http = OkHttpDownloadTransport()
    val provider = BinanceSpotProvider(DownloadTransport { requests++; http.execute(it) })
    println("Clock: ${provider.syncClock()}")
    println("Unknown symbol: ${provider.lookup("NOSUCHUSDT")}")
    val instruments = symbols.map { (provider.lookup(it) as ProviderResult.Success).value }
    for (i in instruments) {
        println("\n## ${i.displayName}, step ${i.tickSize}, ${i.pricePrecision} decimals")
        for (timeframe in Timeframe.entries) {
            val t = System.nanoTime()
            when (val got = provider.bars(HistoryRequest(i, timeframe, 1_000))) {
                is ProviderResult.Failure -> println("  ${timeframe.label}: ${got.code} ${got.message}")
                is ProviderResult.Success -> got.value.run {
                    val steps = closed.zipWithNext().count { (a, b) -> b.openTimeEpochMs - a.openTimeEpochMs != timeframe.minutes * 60_000L }
                    val detail = closed.count { it.tradedValue != null && it.boughtVolume != null }
                    println("  ${timeframe.label.padEnd(4)} ${closed.size} finished, running ${open != null}, holes $steps, with turnover and buyers $detail, last ${closed.last()} (${seconds(t)})")
                }
            }
        }
        val from = System.currentTimeMillis() - 2_500 * 60_000L
        val missing = provider.barsSince(i, Timeframe.M1, from, 5_000)
        println("  Catching up 2,500 minutes: ${(missing as? ProviderResult.Success)?.value?.size ?: missing}")
    }
    println("\n## Feed for $seconds s")
    val before = requests
    val start = System.currentTimeMillis()
    val feed = LiveFeedRunner(LiveMarketFeed(provider)) { updates ->
        for (u in updates) println("  +${(System.currentTimeMillis() - start) / 1_000} s ${u.id.instrument.symbol} ${u.id.timeframe.label}: ${u.snapshot.candles.size} bars, last closed " +
            "${u.snapshot.candles.lastOrNull()?.let { java.time.Instant.ofEpochMilli(it.openTimeEpochMs) }}, price ${u.lastPrice}, ${u.snapshot.statusBadge}, ${u.snapshot.quality?.freshness}, live ${u.snapshot.isLive}, problem ${u.problem}")
    }
    feed.watch(instruments.flatMap { listOf(LiveSeriesId(it, Timeframe.M1), LiveSeriesId(it, Timeframe.M5)) }.toSet())
    feed.start()
    Thread.sleep(seconds * 1_000)
    feed.stop()
    Thread.sleep(1_000)
    println("${requests - before} requests for the feed, $requests in all")
}

private fun f(x: Double) = "%.4f".format(Locale.ROOT, x)
private fun seconds(since: Long) = "%.1f s".format(Locale.ROOT, (System.nanoTime() - since) / 1e9)
