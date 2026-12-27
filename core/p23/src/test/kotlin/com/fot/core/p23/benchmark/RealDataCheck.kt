package com.fot.core.p23.benchmark

import com.fot.core.autonomous.event.Assumptions
import com.fot.core.autonomous.event.Fidelity
import com.fot.core.autonomous.event.InstrumentSpec
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.SeriesWorkspace
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.execution.StateTest
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.research.EvolutionReport
import com.fot.core.autonomous.research.EvolutionRequest
import com.fot.core.autonomous.research.EvolutionVerdict
import com.fot.core.autonomous.research.EvolvingWalkForward
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.FalseDiscovery
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.marketdata.HistoryRequest
import com.fot.core.marketdata.ProviderResult
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.desk.DeskObservers
import com.fot.core.p23.desk.DeskSeries
import com.fot.core.p23.desk.DeskSpreads
import com.fot.core.p23.desk.DeskTrade
import com.fot.core.p23.desk.InsideBar
import com.fot.core.p23.desk.PaperDesk
import com.fot.core.p23.desk.SlotKind
import com.fot.core.p23.desk.SlotPlan
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.fetch.BinanceArchive
import com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome
import com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest
import com.fot.core.p23.marketdata.fetch.BinanceMarket
import com.fot.core.p23.marketdata.fetch.BinanceTradeArchive
import com.fot.core.p23.marketdata.fetch.DownloadTransport
import com.fot.core.p23.marketdata.fetch.OkHttpDownloadTransport
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.marketdata.live.LiveFeedRunner
import com.fot.core.p23.marketdata.live.LiveMarketFeed
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.marketdata.live.TradeTape
import com.fot.core.p23.marketdata.positions.CftcPositions
import com.fot.core.p23.marketdata.positions.PositionAnswer
import com.fot.core.p23.marketdata.positions.PositionMarket
import com.fot.core.p23.omega.engine.EngineRegistry
import com.fot.core.p23.omega.engine.ScenarioEngine
import com.fot.core.p23.omega.engine.ScenarioFan
import com.fot.core.p23.omega.exam.EngineExam
import com.fot.core.p23.omega.exam.ExamOutcome
import com.fot.core.p23.omega.exam.SignalScore
import com.fot.core.p23.quant.PriceRange
import com.fot.core.p23.quant.VolatilityForecast
import com.fot.core.p23.quant.VolatilityModel
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.quant.level.LevelStudyOutcome
import com.fot.core.p23.quant.pattern.GroupTest
import com.fot.core.p23.quant.pattern.KnownPatternReport
import com.fot.core.p23.quant.pattern.KnownPatternResult
import com.fot.core.p23.quant.pattern.KnownPatternStudy
import com.fot.core.p23.quant.pattern.Likeness
import com.fot.core.p23.quant.pattern.PatternMarket
import com.fot.core.p23.quant.pattern.PatternStudy
import com.fot.core.p23.quant.replay.TradeExecutionStudy
import com.fot.core.p23.quant.scenario.ScenarioModel
import com.fot.core.p23.qx.QxFormulaDiscovery
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.TestPhone
import com.fot.core.p23.qx.researcher.Lab
import com.fot.core.p23.qx.researcher.QuestionBook
import com.fot.core.p23.qx.researcher.ResearchSeries
import com.fot.core.p23.risk.Holding
import com.fot.core.p23.risk.PortfolioAnswer
import com.fot.core.p23.risk.PortfolioRisk
import com.fot.core.p23.zoo.Catalogs
import com.fot.core.strategy.catalog.StrategyCatalog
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
    if ("portfolio" in steps) return portfolio()
    if ("trades" in steps) return trades(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,PAXGUSDT").split(','), Timeframe.valueOf(value("timeframe", "M5")))
    if ("ticks" in steps) return ticks(dir, transport, value("symbols", "BTCUSDT").split(','), java.time.LocalDate.parse(value("from", "2026-12-14")), value("days", "5").toInt())
    if ("patterns" in steps) return patterns(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), listOf(Timeframe.H1, Timeframe.H4))
    if ("named" in steps) return named(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), value("timeframes", "H1,H4").split(',').map(Timeframe::valueOf),
        value("end", "").let { if (it.isEmpty()) System.currentTimeMillis() else java.time.LocalDate.parse(it).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli() })
    if ("range" in steps) return range(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), listOf(Timeframe.H1, Timeframe.H4))
    if ("scenarios" in steps) return scenarios(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), value("timeframes", "H1,H4").split(',').map(Timeframe::valueOf))
    if ("states" in steps) return states(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), listOf(Timeframe.H1, Timeframe.H4))
    if ("fan" in steps) return fan(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), value("timeframes", "H1,H4").split(',').map(Timeframe::valueOf), value("bars", "17500").toInt())
    if ("window" in steps) return window(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), value("timeframes", "H1,H4").split(',').map(Timeframe::valueOf), value("bars", "17500").toInt(), value("ahead", "20").toInt())
    if ("volatility" in steps) return volatility(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), value("timeframes", "H1,H4").split(',').map(Timeframe::valueOf), value("bars", "9990").toInt(), value("skip", "0").toInt())
    if ("trust" in steps) return trust(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), value("timeframes", "H1,H4").split(',').map(Timeframe::valueOf), value("bars", "17500").toInt(), value("every", "4").toInt(), dir, value("learn", "").ifEmpty { null })
    if ("risk" in steps) return risk(value("learn", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT,BNBUSDT,ADAUSDT,DOGEUSDT,LTCUSDT,LINKUSDT").split(','), value("symbols", "ATOMUSDT,XLMUSDT,UNIUSDT,NEARUSDT,FILUSDT,AAVEUSDT,ALGOUSDT,VETUSDT").split(','),
        value("timeframes", "H1,H4").split(',').map(Timeframe::valueOf), value("bars", "17500").toInt(), dir, value("part", "stops"))
    if ("exam" in steps) return exam(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), value("timeframes", "H1,H4").split(',').map(Timeframe::valueOf), value("bars", "9990").toInt())
    if ("evolve" in steps) return evolve(value("symbols", "BTCUSDT,ETHUSDT,XRPUSDT,SOLUSDT,PAXGUSDT").split(','), listOf(Timeframe.H1, Timeframe.H4))
    if ("futures" in steps) return futures(phone, dir, transport, value("symbols", "BTCUSDT").split(','), value("from", "2024-12"), value("to", "2026-11"))
    if ("researcher" in steps) return researcher(dir, transport, java.time.LocalDate.parse(value("from", "2026-12-08")), value("days", "7").toInt())
    if ("desk" in steps) return desk(dir, value("days", "60").toInt())
    if ("snrz" in steps) return SnrzCheck.run(dir, transport, value("symbols", "XAUUSDT.P,XAGUSDT.P,EURUSDT,BTCUSDT.P,ETHUSDT.P,SOLUSDT.P").split(','), value("from", "2026-01"), value("to", "2026-11"))
    if ("snrzlive" in steps) return SnrzCheck.live(dir, transport, value("symbols", "BTCUSDT,PAXGUSDT").split(','), value("seconds", "60").toLong())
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
        if ("exhaustion" in steps) exhaustion(bars)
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

/**
 * What funding takes from the rules of the app, and whether what an exchange states about a perpetual goes with the next
 * move. All formulas of the family are examined once, with the split of the app and nothing chosen after a look.
 */
private fun futures(phone: TestPhone, dir: File, transport: DownloadTransport, symbols: List<String>, from: String, to: String) {
    for (symbol in symbols) {
        val request = BinanceArchiveRequest(symbol, Timeframe.H1, from, to, BinanceMarket.USDM_PERPETUAL, termsAccepted = true, positions = true)
        val clock = System.nanoTime()
        val manifest = phone.catalog.list().firstOrNull { it.instrument == symbol } ?: when (val got = BinanceArchive(File(dir, "work"), phone.catalog, transport).run(request)) {
            is BinanceArchiveOutcome.Failed -> error("$symbol: ${got.code} ${got.message}")
            is BinanceArchiveOutcome.Imported -> { got.notes.forEach { println("$symbol note: $it") }; (got.result as? ImportResult.Success)?.manifest ?: error("$symbol: ${got.result}") }
        }
        val bars = checkNotNull(phone.catalog.candles(manifest.datasetId))
        println("\n## $symbol: ${manifest.recordCount} bars, ${manifest.futuresDetail}, ${manifest.qualityReport.issues.joinToString(" ")} ${manifest.datasetId} (${seconds(clock)})")
        println("A long that was always open paid ${f(bars.sumOf { it.futures?.fundingAtClose ?: 0.0 } * 100)} % of its value.")

        val costs = ChartDatasets.assumedCosts(manifest)
        val free = bars.map { it.copy(futures = null) }
        fun config(close: Boolean) = ExecutionConfig(100_000.0, costs, startIndex = 100, warmUpBars = 0, forceCloseAtEnd = close)
        for (rule in Catalogs.builtInStrategies()) {
            val with = SharedExecutionEngine(rule, bars, symbol, "1H", config(true), Timeframe.H1).run()
            val without = SharedExecutionEngine(rule, free, symbol, "1H", config(true), Timeframe.H1).run()
            check(with.trades.map { it.entryIndex to it.exitIndex } == without.trades.map { it.entryIndex to it.exitIndex }) { "${rule.name}: funding changed a trade" }
            if (with.trades.isEmpty()) continue
            fun mean(r: SharedExecutionResult) = r.trades.map { it.rMultiple }.average()
            println("RULE\t$symbol\t${rule.name}\t${with.trades.size}\t${with.trades.map { it.durationBars }.average()}\t${mean(without)}\t${mean(with)}\t${without.finalEquity}\t${with.finalEquity}")
        }
        // The last bars once more as a paper session. The rule trades both ways and its trades must be those of the backtest.
        val part = bars.takeLast(4_000)
        val rule = ResearchStrategyFactory.baseTrend()
        val open = PaperRiskPolicy(maxRiskPerTradePctCap = 100.0, maxDailyLossPct = 100.0, maxWeeklyLossPct = 100.0, maxDrawdownPct = 100.0, maxExposurePct = 1e9, minRiskReward = 0.01, allowWarningEntries = true)
        val paper = PaperTradingEngine(rule, part, symbol, "1H", Timeframe.H1, costs = costs, riskPolicy = open, startIndex = 100, dataIsSynthetic = false).also { it.runToEnd() }.closedTradesSnapshot().map { it.trade }
        val tested = SharedExecutionEngine(rule, part, symbol, "1H", config(false), Timeframe.H1).run().trades
        println("Paper: ${paper.size} trades, backtest ${tested.size}, largest difference ${paper.zip(tested).maxOfOrNull { (a, b) -> kotlin.math.abs(a.rMultiple - b.rMultiple) }} R, funding of a trade ${paper.maxOfOrNull { it.swapCost / it.initialRiskAmount }} R at most.")

        val study = TimingStudy.of(MarketSeries(symbol, Timeframe.H1, bars), tradedVolume = true) ?: error("too few bars")
        val family = FactorLibrary.all().filter { x -> x.expression.fields.any { it.ofFutures } }
        for (x in family) {
            val r = study.examine(x.expression)
            println("IC\t$symbol\t${x.id}\t" + if (r == null) "not enough values" else "${r.first.mean}\t${r.first.periods}\t${r.later.mean}\t${r.later.periods}\t${r.shiftedP}\t${r.holds(family.size)}\t${r.explainedBy}")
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

/**
 * How well [PortfolioRisk] tells the risk of the next 30 days: 200 random portfolios of ten markets, every 30 days
 * since March 2021, against adding the risks up and against treating the markets as unrelated.
 */
private fun trades(symbols: List<String>, timeframe: Timeframe) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    for (symbol in symbols) {
        val tape = TradeTape(provider, (provider.lookup(symbol) as ProviderResult.Success).value, timeframe)
        println("\n## $symbol, chart ${timeframe.label}")
        repeat(3) { k ->
            val t = System.nanoTime()
            when (val got = tape.step()) {
                is ProviderResult.Failure -> println("  ${got.code} ${got.message}")
                is ProviderResult.Success -> got.value.run {
                    println("  step ${k + 1} (${seconds(t)}): ${this.trades} trades in ${(asOfMs - sinceMs) / 60_000} min, ${footprint.bars.size} bars of ${this.timeframe.label}, rows of ${footprint.settings.rowSize.toPlainString()}, gaps ${footprint.sequenceGapCount}, true footprint ${footprint.isTrueFootprint} ${footprint.warnings}")
                    println("    spread ${dom.spread?.toPlainString()} (${dom.spreadBps?.let(::f)} bps), depth ${f(dom.depthImbalance ?: 0.0)}, big trades ${bigTrade.events.size} from ${bigTrade.threshold?.threshold?.toPlainString()} in ${bigTrade.clusters.size} groups, frames ${heatmap.frames.size}, changes ${heatmap.changes.size}, walls ${heatmap.wallHypotheses.size}, ${orderFlow.classification}")
                    val clock = System.nanoTime(); tape.read(asOfMs); println("    computing alone ${seconds(clock)}")
                    if (k == 2) {
                        // The trades of a bar have to add up to the candle of the exchange.
                        val bars = (provider.barsSince(instrument, this.timeframe, footprint.bars.first().startMs, 100) as ProviderResult.Success).value.associateBy { it.openTimeEpochMs }
                        val differing = footprint.bars.count { b -> bars.getValue(b.startMs).let { c -> kotlin.math.abs(c.volume - b.totalVolume.toDouble()) > 1e-6 * c.volume + 1e-9 || c.boughtVolume?.let { x -> kotlin.math.abs(x - b.askVolume.toDouble()) > 1e-6 * c.volume + 1e-9 } != false || c.high != b.high?.toDouble() || c.low != b.low?.toDouble() } }
                        val first = footprint.bars.first().startMs; val end = footprint.bars.last().endMs
                        val quant = footprint.bars.mapNotNull { b -> bars[b.startMs]?.let { c -> com.fot.core.p23.quant.QuantBar(b.startMs, b.endMs, c.open.toBigDecimal(), c.high.toBigDecimal(), c.low.toBigDecimal(), c.close.toBigDecimal(), c.volume.toBigDecimal(), b.instrument, b.provenance.first()) } }
                        fun profile(q: List<com.fot.core.p23.quant.QuantBar>, t: List<com.fot.core.p23.quant.TradeEvent>) = com.fot.core.p23.quant.VolumeProfileEngine.referenceProfileForWindow(q, t, com.fot.core.p23.quant.ProfileWindowSpec("check", "check", com.fot.core.p23.quant.WindowKind.FIXED_RANGE, first, end), instrument.symbol,
                            com.fot.core.p23.quant.ProfileConfig(bucketTicks = footprint.settings.rowTicks, maxTicksPerBar = 2_000, maxBuckets = 5_000), end, priceIncrement = footprint.settings.tickSize)
                        val real = profile(emptyList(), tape.held()); val guess = profile(quant, emptyList())
                        val a = real.buckets.associate { it.priceLow.toDouble() to it.volume.toDouble() / real.totalVolume.toDouble() }; val b = guess.buckets.associate { it.priceLow.toDouble() to it.volume.toDouble() / guess.totalVolume.toDouble() }
                        println("    volume at price from candles: ${f(100 * (a.keys + b.keys).sumOf { kotlin.math.abs((a[it] ?: 0.0) - (b[it] ?: 0.0)) } / 2)} % of the volume at a wrong price, most traded price ${real.poc?.toPlainString()} and from candles ${guess.poc?.toPlainString()}, rows ${real.buckets.size}")
                        println("    $differing of ${footprint.bars.size} bars differ from the candle of the exchange (volume, buy volume, high, low)")
                    }
                }
            }
            Thread.sleep(3_000)
        }
    }
}

private fun portfolio() {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    val names = listOf("BTCUSDT", "ETHUSDT", "BNBUSDT", "SOLUSDT", "XRPUSDT", "ADAUSDT", "LTCUSDT", "LINKUSDT", "EURUSDT", "PAXGUSDT")
    val from = java.time.Instant.parse("2020-09-01T00:00:00Z").toEpochMilli()
    val days = names.associateWith { n -> (provider.barsSince((provider.lookup(n) as ProviderResult.Success).value, Timeframe.D1, from, 10_000) as ProviderResult.Success).value }
    val times = days.values.map { d -> d.map { it.openTimeEpochMs }.toSet() }.reduce { a, b -> a intersect b }.sorted()
    val bars = days.mapValues { (_, d) -> d.associateBy { it.openTimeEpochMs }.let { m -> times.map(m::getValue) } }
    val random = java.util.Random(7)
    val portfolios = List(200) { k -> names.shuffled(random).take(2 + random.nextInt(5)).let { set -> set.map { it to (if (k % 2 == 0 || random.nextBoolean()) 1.0 else -1.0) / set.size } } }
    val errors = LinkedHashMap<String, ArrayList<Double>>()
    val ratios = ArrayList<Double>()
    val even = ArrayList<Double>(); val same = ArrayList<Double>()
    var windows = 0
    for (now in 180 until times.size - 30 step 30) {
        windows++
        for (p in portfolios) {
            fun next(weights: List<Double>) = (now until now + 30).map { d -> p.indices.map { i -> weights[i] * (bars.getValue(p[i].first)[d + 1].close / bars.getValue(p[i].first)[d].close - 1.0) } }
            fun largest(weights: List<Double>): Double = next(weights).let { r -> val all = r.sumOf { x -> x.sum() * x.sum() }; p.indices.maxOf { i -> r.sumOf { x -> x[i] * x.sum() } / all } - 1.0 / p.size }
            val r = (PortfolioRisk.read(p.map { (n, w) -> Holding(n, w, bars.getValue(n).subList(0, now + 1)) }, false) as PortfolioAnswer.Known).reading
            val real = kotlin.math.sqrt(next(p.map { it.second }).sumOf { x -> x.sum() * x.sum() } / 30)
            val long = p.all { it.second > 0 }
            for ((name, v) in listOf("added up" to r.holdings.sumOf { kotlin.math.abs(it.weight) * it.volatility }, "unrelated" to r.unrelated, "together" to r.volatility)) {
                val e = kotlin.math.ln(real / v)
                errors.getOrPut("$name, all") { ArrayList() } += kotlin.math.abs(e)
                errors.getOrPut("$name, ${if (long) "only long" else "long and short"}") { ArrayList() } += kotlin.math.abs(e)
            }
            if (long) { ratios += real / r.unrelated; same += largest(p.map { it.second }); even += largest(p.map { (n, _) -> r.holdings.single { it.symbol == n }.evenWeight }) }
        }
    }
    println("$windows windows, ${times.size} days")
    errors.forEach { (name, e) -> println("  ${name.padEnd(28)} mean error of the logarithm ${f(e.average())}") }
    println("  only long: the risk that came was ${f(ratios.sorted()[ratios.size / 2])} times the one of unrelated markets (median)")
    println("  largest share of the risk above an even one: same amounts ${f(same.average())}, even risk ${f(even.average())}")
    println("  Ten markets now: " + (PortfolioRisk.read(names.map { Holding(it, 0.1, bars.getValue(it)) }, false) as PortfolioAnswer.Known).reading.run { "bets ${f(bets)}, volatility ${f(volatility)}, closest $closest" })
}

/**
 * Do prices turn after bars that look exhausted? The two rules of `OrderFlowAnalytics` on candles: a long outer
 * wick with a volume in the top tenth of the 100 bars before, and a high above the last five that closes back
 * below it. The price turns when it goes two average ranges back before it goes two on; chance is one half. The
 * last fifth of the bars stays unread.
 */
private fun exhaustion(all: List<com.fot.core.model.Candle>) {
    val bars = all.subList(0, all.size * 4 / 5)
    fun turned(rule: (Int) -> Int): List<Pair<Int, Boolean>> {
        val out = ArrayList<Pair<Int, Boolean>>()
        var i = 100
        while (i < bars.size - 1) {
            val side = rule(i)
            if (side == 0) { i++; continue }
            val target = 2 * (i - 13..i).sumOf { maxOf(bars[it].high, bars[it - 1].close) - minOf(bars[it].low, bars[it - 1].close) } / 14
            val end = (i + 1..minOf(i + 300, bars.lastIndex)).firstOrNull { bars[it].high >= bars[i].close + target || bars[it].low <= bars[i].close - target }
            if (end != null) {
                val up = bars[end].high >= bars[i].close + target; val down = bars[end].low <= bars[i].close - target
                if (up != down) out += i to (if (side > 0) down else up)
            }
            i = end ?: (i + 300)
        }
        return out
    }
    val rules = mapOf<String, (Int) -> Int>(
        "long wick, high volume" to { i ->
            val b = bars[i]; val range = b.high - b.low
            if (range <= 0 || b.volume < bars.subList(i - 100, i).map { it.volume }.sorted()[89]) 0
            else if ((b.high - maxOf(b.open, b.close)) / range >= 0.5) 1 else if ((minOf(b.open, b.close) - b.low) / range >= 0.5) -1 else 0
        },
        "failed auction" to { i ->
            val b = bars[i]; val before = bars.subList(i - 5, i); val high = before.maxOf { it.high }; val low = before.minOf { it.low }
            val above = b.high > high && b.close < high; val below = b.low < low && b.close > low
            if (above == below) 0 else if (above) 1 else -1
        },
    )
    println("Bars that look exhausted:")
    for ((name, rule) in rules) {
        val (first, later) = turned(rule).partition { it.first < bars.size * 3 / 5 }
        fun text(x: List<Pair<Int, Boolean>>): String = (x.count { it.second }.toDouble() / x.size).let { "${x.size} bars, ${f(it)} turned, z ${f((it - 0.5) * 2 * kotlin.math.sqrt(x.size.toDouble()))}" }
        println("  ${name.padEnd(24)} first ${text(first)}; later ${text(later)}")
    }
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

/** The ten observers of the paper desk on the candles of the last [days] days: looked at every four hours and opened again on the way, and in one go after a pause. */
private fun desk(dir: File, days: Int) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    provider.syncClock()
    val now = provider.exchangeNowMs()
    val start = now - days * 86_400_000L
    val instruments = DeskObservers.MARKETS.associateWith { (provider.lookup(it) as ProviderResult.Success).value }
    val plans = DeskObservers.ALL.map { o -> SlotPlan(SlotKind.OBSERVER, o.rule.name, o.rule, DeskSeries(instruments.getValue(o.symbol), o.timeframe), LiveSources.assumedCosts(instruments.getValue(o.symbol))) }
    val all = plans.map { it.series }.distinct().associateWith { s ->
        (provider.barsSince(s.instrument, s.timeframe, start - PaperDesk.WARM_UP * s.stepMs, 100_000) as ProviderResult.Success).value.filter { it.openTimeEpochMs + s.stepMs <= now }
    }
    val minutes = HashMap<Pair<String, Long>, List<Candle>>()
    fun run(name: String, everyMs: Long, withMinutes: Boolean = true): PaperDesk {
        val folder = File(dir, "desk-$name").apply { deleteRecursively() }
        var desk = PaperDesk(folder)
        for (p in plans) check(desk.add(p, all.getValue(p.series).filter { it.openTimeEpochMs + p.series.stepMs <= start }, start) == null)
        val t = System.nanoTime()
        var at = start
        var rounds = 0
        while (at < now) {
            at = minOf(at + everyMs, now)
            desk.round(at, { s, since -> ProviderResult.Success(all.getValue(s).filter { it.openTimeEpochMs >= since && it.openTimeEpochMs + s.stepMs <= at }) },
                { s, bar -> if (withMinutes) minutes.getOrPut(s.label to bar.openTimeEpochMs) { (provider.inside(s.instrument, s.timeframe, bar) as ProviderResult.Success).value } else null })
            check(desk.problems.isEmpty() && desk.broken.isEmpty()) { "${desk.problems} ${desk.broken}" }
            if (++rounds % 200 == 0) desk = PaperDesk(folder)
        }
        println("\n## $name: $rounds rounds in ${seconds(t)}, ${folder.walk().filter { it.isFile }.sumOf { it.length() } / 1024} kB, warning ${desk.warning}")
        return desk
    }
    val often = run("each four hours", 4 * 3_600_000L)
    val once = run("after a pause", now - start)
    println("  ${often.board().summary}")
    for (score in often.board().scores) {
        val slot = score.slot
        val e = score.evidence
        println("  ${slot.number}. ${slot.name}, ${slot.series.label}: ${e.trades.size} trades, mean ${e.meanR?.let { f(it) }} R, costs ${f(e.trades.sumOf { it.costs })}, net ${f(e.trades.sumOf { it.netPnl })}. ${score.text}")
    }
    val last = often.state.account.last()
    println("  account ${f(last.equity)}, largest loss from the highest value ${f(last.drawdownPct)} %")
    fun DeskTrade.timeless() = copy(entryDelayMs = 0)
    val known = often.trades().filter { it.insideBar == InsideBar.MINUTES }
    println("  ${known.size + often.trades().count { it.insideBar == InsideBar.WORST_CASE }} of ${often.trades().size} trades ended in a bar that touched the stop and the target. The minutes said target in ${known.count { it.exitReason == "TAKE_PROFIT" }} and stop in ${known.count { it.exitReason == "STOP_LOSS" }}.")
    val blind = run("without minutes", now - start, withMinutes = false)
    println("  mean of a trade with the minutes ${f(often.trades().map { it.rMultiple }.average())} R, when the stop always counts ${f(blind.trades().map { it.rMultiple }.average())} R")
    for (m in instruments.values) println("  ${m.symbol}: buying and selling for ${PaperDesk.SHARE.toInt()} costs ${f((provider.book(m) as ProviderResult.Success).value.let { DeskSpreads.measure(it, PaperDesk.SHARE) } ?: Double.NaN)} %, one price step is ${f(m.tickSize / all.entries.first { it.key.instrument.symbol == m.symbol }.value.last().close * 100)} %")
    println("  the same trades both ways: ${often.trades().map { it.timeless() } == once.trades().map { it.timeless() }}, the same account: ${often.equity() == once.equity()}")
}

/** Whether shapes without a name, or times that look alike, told the next move of real prices. */
private fun patterns(symbols: List<String>, timeframes: List<Timeframe>) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    var tests = 0
    var similar = 0
    var shapes = 0
    var held = 0
    val delays = ArrayList<Int>()
    val jobs = timeframes.flatMap { frame -> symbols.map { it to frame } }.map { (symbol, frame) ->
        val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
        val step = frame.minutes * 60_000L
        MarketSeries(symbol, frame, (provider.barsSince(instrument, frame, System.currentTimeMillis() - 9_990 * step, 10_000) as ProviderResult.Success).value.dropLast(1), volumeAvailable = true)
    }
    val other = java.util.concurrent.ConcurrentLinkedQueue<String>()
    fun frame(s: MarketSeries) = s.timeframe.label
    val lines = jobs.parallelStream().map { series ->
        val clock = System.nanoTime()
        val study = PatternStudy.of(series, true)
        if (study != null) listOf(16, 24, 48).forEach { size ->
            val g = study.groups(size)
            val t = study.telling(size, 100)
            fun score(t: GroupTest) = t.score?.let { "${f(it.first.mean)} then ${f(it.later.mean)}, chance ${f(it.shiftedP)}${if (g.holds(t)) " HELD, explained by ${it.explainedBy}" else ""}" } ?: "too few"
            other += "${series.symbol} ${frame(series)} $size bars: groups ${score(g.plain)}; with the state ${score(g.byState)}; with the strength ${score(g.byStrength)}; ${t.shapes.size} telling shapes of ${t.compared}, held ${t.shapes.filter { it.holds(t.shapes.size) }.map { "${f(it.firstEdge)} then ${f(it.laterEdge)} in ${it.laterCount} cases" }}"
        }
        series to (if (study == null) emptyList() else listOf(16, 24, 48).flatMap { size -> Likeness.entries.map { study.run(size, it) } }) to seconds(clock)
    }.toList()
    println("\n## Groups of shapes, and shapes chosen by what came after them")
    other.sorted().forEach { println("  $it") }
    for ((x, time) in lines) {
        val (series, results) = x
        println("\n## ${series.symbol} ${series.timeframe.label}: ${series.candles.size} bars, ${results.size} studies in $time")
        for (r in results) {
            tests++
            if (r.similar?.holds(1) == true) similar++
            shapes += r.shapes.size
            held += r.shapes.count { it.holds(r.shapes.size) }
            println("  ${r.size} bars ${r.likeness}: similar times ${r.similar?.let { "${f(it.first.mean)} then ${f(it.later.mean)}, chance ${f(it.shiftedP)}" } ?: "too few"}; ${r.shapes.size} shapes, held ${r.shapes.filter { it.holds(r.shapes.size) }.map { "${f(it.firstEdge)} then ${f(it.laterEdge)} (${it.laterCount}), chance ${f(it.shiftedP)}" }}; unusual ${r.strangeness?.let(::f)}")
        }
        results.firstOrNull()?.shifts?.let { s -> delays += s.map { it.knownAt - it.at }; println("  ${s.size} volatility changes, known after ${s.map { it.knownAt - it.at }} bars, size ${s.map { f(it.ratio) }}") }
    }
    println("\n$tests studies: similar times held $similar times, $held of $shapes shapes held. Chance alone gives at most about ${f(tests * 0.05)} of each, and the same shape counts for both comparisons. A volatility change was known after ${delays.sorted().let { if (it.isEmpty()) "-" else it[it.size / 2] }} bars in the middle.")
}

/** Whether patterns with a name told the next move of real prices: in every market alone, and in all markets together. Bars after [end] are not read. */
private fun named(symbols: List<String>, timeframes: List<Timeframe>, end: Long) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    val costs = ExecutionCosts(slippagePct = 0.02, commissionPct = BinanceSpotProvider.ASSUMED_FEE_PCT)
    fun share(x: Double) = "%+.1f".format(java.util.Locale.ROOT, x * 100)
    fun line(r: KnownPatternResult, compared: Int) = "${r.kind}: ${share(r.first.edge)} points in ${r.first.cases} cases, then ${share(r.later.edge)} in ${r.later.cases} (${r.range?.let { "${share(it.first)} to ${share(it.second)}" }}), chance ${f(r.shiftedP)}, " +
        "against the same moves ${share(r.sameMoves)}, costs need ${share(r.needed - 0.5)}, known after ${r.delay} bars, ${f(r.frequency)} in 1000 bars${if (r.markets.size > 1) ", by market ${r.markets.map(::share)}" else ""}${if (r.holds(compared)) " HELD${if (r.explained) ", but the last moves tell the same" else ""}${if (r.pays) ", pays" else ""}" else ""}"
    var tests = 0
    var held = 0
    for (frame in timeframes) {
        val step = frame.minutes * 60_000L
        val markets = symbols.map { symbol ->
            val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
            PatternMarket(MarketSeries(symbol, frame, (provider.barsSince(instrument, frame, end - 9_990 * step, 100_000) as ProviderResult.Success).value.filter { it.openTimeEpochMs + step <= end }, volumeAvailable = true), costs)
        }
        println("\n## ${frame.label} until ${java.time.Instant.ofEpochMilli(markets.maxOf { it.series.candles.last().openTimeEpochMs })}: bars ${markets.map { it.series.candles.size }}")
        for (size in listOf(16, 24, 48)) {
            // Patterns that do not depend on the size are the same in every row.
            fun own(r: KnownPatternReport) = if (size == 16) r.tested else r.tested.filter { it.kind.sized }
            val clock = System.nanoTime()
            val alone = markets.parallelStream().map { KnownPatternStudy.run(listOf(it), size)!! }.toList()
            tests += alone.sumOf { own(it).size }
            val good = alone.map { r -> r.held.filter { it in own(r) } }
            held += good.sumOf { it.size }
            println("\n### $size bars alone: ${alone.sumOf { own(it).size }} tests in ${seconds(clock)}, held ${good.sumOf { it.size }}")
            alone.forEachIndexed { m, r -> good[m].forEach { println("  ${symbols[m]} ${line(it, r.tested.size)}") } }
            val all = KnownPatternStudy.run(markets, size)!!
            println("### $size bars, all markets together: ${all.tested.size} tests, held ${all.held.size}")
            own(all).forEach { println("  " + line(it, all.tested.size)) }
        }
    }
    println("\n$tests tests in single markets, $held held. The level of every market is 0.05 for all its patterns together.")
}

/** How often the later price stayed in a range that was taken from earlier bars only. */
private fun range(symbols: List<String>, timeframes: List<Timeframe>) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    for (frame in timeframes) {
        val closes = symbols.map { symbol ->
            val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
            (provider.barsSince(instrument, frame, System.currentTimeMillis() - 9_990 * frame.minutes * 60_000L, 10_000) as ProviderResult.Success).value.dropLast(1).map { it.close }
        }
        println("\n## ${frame.label}: bars ${closes.map { it.size }}, asked for ${f(PriceRange.SHARE * 100)} %")
        for (ahead in listOf(1, 6, 24, 42, 100, 200)) {
            val all = closes.mapNotNull { PriceRange.of(it, ahead) }
            println("  $ahead bars ahead: held ${all.sumOf { it.held }} of ${all.sumOf { it.checked }} times (${f(100.0 * all.sumOf { it.held } / all.sumOf { it.checked })} %), by market ${all.map { "${it.held}/${it.checked}" }}, too rarely in ${all.count { !it.fits }}; width now ${all.map { f((Math.exp(it.width) - 1) * 100) }} %")
        }
    }
}

/** Do the chances of the scenarios say more than what usually happens? Every case is forecast from earlier bars only. */
private fun scenarios(symbols: List<String>, timeframes: List<Timeframe>) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    for (frame in timeframes) {
        val step = frame.minutes * 60_000L
        val markets = symbols.parallelStream().map { symbol ->
            val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
            symbol to (provider.barsSince(instrument, frame, System.currentTimeMillis() - 9_990 * step, 10_000) as ProviderResult.Success).value.dropLast(1)
        }.toList()
        println("\n## ${frame.label}: bars ${markets.map { "${it.first} ${it.second.size}" }}")
        for (ahead in listOf(6, 12, 24, 48)) {
            val clock = System.nanoTime()
            val all = markets.mapNotNull { (symbol, bars) -> ScenarioModel.read(bars, ahead, step)?.let { symbol to it } }
            val c = all.map { it.second.check }
            println("  $ahead bars ahead (${seconds(clock)}): cases ${c.sumOf { it.cases }}, unclear ${c.sumOf { it.unclear }}, misfit ${c.map { f(it.misfit) }}, better than usual ${c.count { it.helps }}, means what it says ${c.map { it.kept }}, knows ${c.count { it.knows }} of ${c.size}")
            all.forEach { (symbol, r) ->
                println("    ${symbol.padEnd(9)} gain ${f(r.check.gain)} t ${f(r.check.t)}, side ${f(r.check.sideGain)} t ${f(r.check.sideT)}; now up ${f(r.chances.up)} down ${f(r.chances.down)} usual ${f(r.usual.up)} ${f(r.usual.down)}; trust ${r.trust.entries.joinToString(" ") { "${it.key} ${f(it.value)}" }}")
            }
        }
    }
}

/** Which model says best how much the price will move? Each one is judged on bars that it did not see. [skip] leaves out the newest bars. */
private fun volatility(symbols: List<String>, timeframes: List<Timeframe>, bars: Int, skip: Int) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    for (frame in timeframes) {
        val markets = symbols.map { symbol ->
            val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
            symbol to (provider.barsSince(instrument, frame, System.currentTimeMillis() - (bars + skip) * frame.minutes * 60_000L, bars + skip + 10) as ProviderResult.Success).value.dropLast(1 + skip)
        }
        for (ahead in listOf(1, 6, 12, 24)) {
            val clock = System.nanoTime()
            val all = markets.parallelStream().map { (symbol, list) -> symbol to VolatilityForecast.of(list, ahead, frame.minutes * 60_000L) }.toList().mapNotNull { (s, v) -> v?.let { s to it } }
            println("\n## ${frame.label}, $ahead bars ahead (${seconds(clock)})")
            for (m in VolatilityModel.entries) println("  ${m.name.padEnd(7)} " + all.joinToString("; ") { (s, v) -> v.scores.first { it.model == m }.let { "$s loss ${f(it.loss)} better ${f(100 * it.better)} % t ${f(it.t)} close t ${f(it.tByClose)}" } })
            println("  chosen " + all.joinToString { (s, v) -> "$s ${v.model} (${v.scores.first().cases} cases)" })
        }
    }
}

/** The same with only the bars that a chart holds, again and again through the past. Is the choice of the model worth anything there? */
private fun window(symbols: List<String>, timeframes: List<Timeframe>, bars: Int, ahead: Int) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    for (frame in timeframes) {
        val markets = symbols.map { symbol ->
            val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
            symbol to (provider.barsSince(instrument, frame, System.currentTimeMillis() - bars * frame.minutes * 60_000L, bars + 10) as ProviderResult.Success).value.dropLast(1)
        }
        val clock = System.nanoTime()
        println("\n## ${frame.label}, $ahead bars ahead, 2,000 bars known")
        markets.parallelStream().map { (symbol, list) ->
            val loss = LinkedHashMap<String, ArrayList<Double>>()
            var chosen = 0
            for (end in 2_000 until list.size - ahead step maxOf(ahead, 40)) {
                val v = VolatilityForecast.of(list.subList(end - 2_000, end), ahead, frame.minutes * 60_000L) ?: continue
                val came = VolatilityForecast.sizes(list.subList(end - 300, end + ahead)).takeLast(ahead).sum()
                if (!(came > 0)) continue
                if (v.model != VolatilityModel.FADING) chosen++
                // The usual size of the bars against the moves between closes is the same for all, so the best common factor is taken out later.
                fun add(name: String, sigma: Double) { loss.getOrPut(name) { ArrayList() } += came / (sigma * sigma) }
                add("chosen", v.sigma); v.by.forEach { (m, s) -> add(m.name, s) }
            }
            val scored = loss.mapValues { (_, x) -> val k = x.average(); x.map { (it / k).let { r -> r - kotlin.math.ln(r) - 1 } } }
            val old = scored.getValue("FADING")
            "  $symbol ${old.size} cases, a new model in $chosen: " + scored.entries.joinToString("; ") { (n, l) -> "$n ${f(l.average())} better ${f(100 * (1 - l.average() / old.average()))} % t ${f(VolatilityForecast.sure(DoubleArray(l.size) { old[it] - l[it] }))}" }
        }.toList().forEach(::println)
        println("  ${seconds(clock)}")
    }
}

/** The band of the scenarios with the forecast of volatility and without it. A band is good when it is narrow and still holds (Gneiting and Raftery 2007). */
private fun fan(symbols: List<String>, timeframes: List<Timeframe>, bars: Int) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    for (frame in timeframes) {
        val markets = symbols.map { symbol ->
            val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
            symbol to (provider.barsSince(instrument, frame, System.currentTimeMillis() - bars * frame.minutes * 60_000L, bars + 10) as ProviderResult.Success).value.dropLast(1)
        }
        val clock = System.nanoTime()
        println("\n## ${frame.label}, the band of 90 % after ${ScenarioEngine.HORIZON} bars, 2,000 bars known")
        markets.parallelStream().map { (symbol, list) ->
            class Told(var inside: Int = 0, val penalty: ArrayList<Double> = ArrayList())
            val old = Told(); val new = Told()
            for (end in 2_000 until list.size - ScenarioEngine.HORIZON step ScenarioEngine.HORIZON) {
                val known = list.subList(end - 2_000, end)
                val came = kotlin.math.ln(list[end + ScenarioEngine.HORIZON - 1].close)
                fun note(t: Told, f: ScenarioFan) {
                    val low = kotlin.math.ln(f.points.last().low); val high = kotlin.math.ln(f.points.last().high)
                    if (came in low..high) t.inside++
                    t.penalty += high - low + 20 * (maxOf(0.0, low - came) + maxOf(0.0, came - high))
                }
                note(old, ScenarioEngine.fan(known, null)); note(new, ScenarioEngine.fan(known, VolatilityForecast.of(known, ScenarioEngine.HORIZON, frame.minutes * 60_000L)))
            }
            val n = old.penalty.size
            "  $symbol $n cases: inside ${f(100.0 * old.inside / n)} % before and ${f(100.0 * new.inside / n)} % now, penalty ${f(100 * (1 - new.penalty.average() / old.penalty.average()))} % smaller, t ${f(VolatilityForecast.sure(DoubleArray(n) { old.penalty[it] - new.penalty[it] }))}"
        }.toList().forEach(::println)
        println("  ${seconds(clock)}")
    }
}

/** Can a second model say which signals of the World Model to trust? It learns from the finished signals of all markets together. */
private fun trust(symbols: List<String>, timeframes: List<Timeframe>, bars: Int, every: Int, dir: java.io.File, learnIn: String?) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    for (frame in timeframes) {
        val clock = System.nanoTime()
        // To find the signals takes minutes, so they are kept for the next question about them.
        val kept = java.io.File(dir, "signals-${frame.name}-$bars-$every-${symbols.joinToString("-")}.csv")
        val cases = if (kept.exists()) kept.readLines().filter(String::isNotBlank).map(SignalTrust.Case::of) else symbols.map { symbol ->
            val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
            val got = (provider.barsSince(instrument, frame, System.currentTimeMillis() - bars * frame.minutes * 60_000L, bars + 10) as ProviderResult.Success).value.dropLast(1)
            MarketSeries(symbol, frame, got, "binance-spot", "Binance spot", isSynthetic = false, volumeSemantics = "Traded volume of the exchange", volumeAvailable = true)
        }.parallelStream().map { SignalTrust.signals(it, 2 * (BinanceSpotProvider.ASSUMED_FEE_PCT + 0.02), every) }.toList().flatten().also { all -> kept.writeText(all.joinToString("\n") { it.line() }) }
        println("\n## ${frame.label}, ${symbols.size} markets, every $every bars: ${cases.size} signals (${seconds(clock)})")
        val a = SignalTrust.judge(cases)
        if (a == null) { println("  Too few signals."); continue }
        println("  judged ${a.judged} later signals in ${a.folds.size} stretches, learned from ${a.folds.joinToString { it.learned.toString() }}")
        fun tell(name: String, a: SignalTrust.Answer) = println("  ${name.padEnd(26)} rank ${f(a.rank)} (0.5 is luck), mean: all ${f(a.meanAll)}, trusted ${f(a.meanTrusted)}, others ${f(a.meanOther)}; trusted before costs ${f(a.meanTrustedBeforeCosts)}; chance ${f(a.chance)}, beyond the costs ${f(a.chanceBeyondCosts)}; by months: apart t ${f(a.tApart)}, trusted above zero t ${f(a.tTrusted)}")
        tell("Learned, after costs", a)
        tell("Learned, before costs", SignalTrust.judge(cases, worth = { it.result })!!)
        tell("Small costs alone, after", SignalTrust.judge(cases, SignalTrust.CHEAP)!!)
        tell("Small costs alone, before", SignalTrust.judge(cases, SignalTrust.CHEAP) { it.result }!!)
        if (learnIn == null) continue
        // One model for good, from signals that ended before the day of the cut. Nothing after that day went into it.
        val cut = java.time.LocalDate.of(2024, 12, 1).toEpochDay() * 86_400_000L
        val model = SignalTrust.learn(java.io.File(dir, learnIn).readLines().filter(String::isNotBlank).map(SignalTrust.Case::of).filter { it.untilMs < cut }.also { println("  Frozen model from ${it.size} signals") }) { it.afterCosts }
        println("  mean ${model.mean.joinToString { f(it) }}\n  size ${model.size.joinToString { f(it) }}\n  weights ${SignalTrust.FACTS.plus("alone").zip(model.weights.toList()).joinToString { (n, w) -> "$n ${f(w)}" }}\n  middle ${f(model.middle)}")
        for ((name, part) in listOf("all" to cases, "after the cut" to cases.filter { it.fromMs >= cut })) if (part.size >= 100) {
            println("  $name: ${part.size}")
            tell("Frozen, after costs", SignalTrust.judge(model, part) { it.afterCosts })
            tell("Frozen, before costs", SignalTrust.judge(model, part) { it.result })
        }
    }
}

/**
 * The rules of docs/RISK_PLAN.md. [part] "learn" shows the constants of the known markets alone, "stops" judges them on the others,
 * "even" judges the even stop of its section 3 on the markets given with --symbols, and "costs" judges the refusal of expensive signals there. What was read is kept in [dir], so a repeated look costs no time.
 */
private fun risk(learn: List<String>, judge: List<String>, timeframes: List<Timeframe>, bars: Int, dir: File, part: String) {
    val clock = System.nanoTime()
    dir.mkdirs()
    fun load(symbols: List<String>): List<MarketSeries> {
        val provider = BinanceSpotProvider(OkHttpDownloadTransport())
        return timeframes.flatMap { frame -> symbols.map { it to frame } }.map { (symbol, frame) ->
            val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
            val got = (provider.barsSince(instrument, frame, System.currentTimeMillis() - bars * frame.minutes * 60_000L, bars + 10) as ProviderResult.Success).value.dropLast(1)
            MarketSeries(symbol, frame, got, "binance-spot", "Binance spot", isSynthetic = false, volumeSemantics = "Traded volume of the exchange", volumeAvailable = true)
        }
    }
    fun cases(name: String, symbols: List<String>): List<RiskPlanCheck.Case> {
        val file = File(dir, "risk-$name-$bars.csv")
        if (file.exists()) return RiskPlanCheck.kept(file)
        return load(symbols).parallelStream().map { s -> RiskPlanCheck.cases(s).also { println("  ${s.symbol} ${s.timeframe.label}: ${s.candles.size} bars, ${it.size} cases${if (it.size < RiskPlanCheck.MIN_CASES) ", left out" else ""}") } }
            .toList().filter { it.size >= RiskPlanCheck.MIN_CASES }.flatten().also { RiskPlanCheck.keep(file, it) }
    }
    if (part == "costs") {
        val file = File(dir, "risk-signals-$bars.csv")
        val found = if (file.exists()) file.readLines().filter(String::isNotBlank).map(SignalTrust.Case::of)
        else load(judge).parallelStream().map { s -> SignalTrust.signals(s, 2 * (BinanceSpotProvider.ASSUMED_FEE_PCT + 0.02), 4) }.toList().flatten().also { all -> file.writeText(all.joinToString("\n") { it.line() }) }
        println("\n## Signals of ${judge.size} markets (${seconds(clock)})")
        return RiskPlanCheck.refuse(found, 0.20)
    }
    val known = cases("learn", learn)
    val learned = RiskPlanCheck.learn(known)
    println("\n## Learned from ${known.size} cases (${seconds(clock)})")
    RiskPlanCheck.tell(learned)
    if (part == "learn") return
    val even = part == "even"
    val other = cases(if (even) "even" else "judge", judge)
    println("\n## Judged on ${other.size} cases (${seconds(clock)})")
    RiskPlanCheck.judge(other, learned, even)
}

/** Do the engines of the chart say anything about the next bars? One exam for each market, and all of them together. */
private fun exam(symbols: List<String>, timeframes: List<Timeframe>, bars: Int) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    val clock = System.nanoTime()
    val reports = timeframes.flatMap { frame -> symbols.map { it to frame } }.map { (symbol, frame) ->
        val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
        val got = (provider.barsSince(instrument, frame, System.currentTimeMillis() - bars * frame.minutes * 60_000L, bars + 10) as ProviderResult.Success).value.dropLast(1)
        MarketSeries(symbol, frame, got, "binance-spot", "Binance spot", isSynthetic = false, volumeSemantics = "Traded volume of the exchange", volumeAvailable = true)
    }.also { println("Loaded in ${seconds(clock)}") }.parallelStream().map { s ->
        when (val r = EngineExam.run(s, true, 2 * (BinanceSpotProvider.ASSUMED_FEE_PCT + 0.02), EngineRegistry.all, { _, _ -> }, { false })) {
            is ExamOutcome.Done -> r.report
            is ExamOutcome.Unavailable -> null.also { println("${s.symbol} ${s.timeframe.label}: ${r.reason}") }
            ExamOutcome.Stopped -> null
        }
    }.toList().filterNotNull()
    fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).toString().take(10)
    for (r in reports) {
        println("\n## ${r.symbol} ${r.timeframe}: ${r.bars} bars, ${day(r.fromMs)} to ${day(r.toMs)}, later part from ${day(r.laterMs)}, ${r.cases} cases")
        for (l in (listOfNotNull(r.together) + r.lines).filter { it.question != null }) {
            println("  ${(l.engine?.name ?: "TOGETHER").padEnd(12)} ${l.verdict.name.padEnd(9)} spoke ${l.spoke}/${l.cases}, first ${l.first?.let(::f)}, later ${l.later?.let(::f)}, chance ${l.chance?.let(::f)}, corrected ${l.corrected?.let(::f)}, gain ${l.gainPct?.let(::f)} %, missed ${l.missed?.let(::f)}. ${l.why}")
        }
    }
    fun line(name: String, x: SignalScore) = println("  SIGNALS ${name.padEnd(12)} ${x.signals} (${x.long} long), target ${x.reachedTarget}, stop ${x.reachedStop}, mean ${x.mean?.let(::f)}, after costs ${x.meanAfterCosts?.let(::f)}, at random ${x.atRandom?.let(::f)}, chance ${x.chance?.let(::f)}, helps ${x.helps}")
    println()
    reports.forEach { line("${it.symbol} ${it.timeframe}", it.signals) }
    println("\n## All ${reports.size} exams together (${seconds(clock)})")
    val all = reports.flatMap { r -> (listOfNotNull(r.together) + r.lines).filter { it.chance != null }.map { r to it } }
    val corrected = FalseDiscovery.adjusted(all.map { it.second.chance!! })
    for ((engine, lines) in all.zip(corrected).groupBy { it.first.second.engine }) {
        val l = lines.map { it.first.second }
        println("  ${(engine?.name ?: "TOGETHER").padEnd(12)} later ${f(l.sumOf { it.later!! * it.cases } / l.sumOf { it.cases })}, same sign as first in ${l.count { it.first!! * it.later!! > 0 }} of ${l.size}, above zero in ${l.count { it.later!! > 0 }}, " +
            "findings after the correction for all ${all.size} ${lines.count { it.second < FalseDiscovery.LIMIT }}, gain ${l.mapNotNull { it.gainPct }.takeIf { it.isNotEmpty() }?.average()?.let(::f)} %, missed ${l.mapNotNull { it.missed }.takeIf { it.isNotEmpty() }?.average()?.let(::f)}")
    }
}

/** Did a strategy do better when it changed between the tests by what failed in them? Every ready strategy, the rules of the tool, one look. */
private fun evolve(symbols: List<String>, timeframes: List<Timeframe>) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    val jobs = timeframes.flatMap { frame -> symbols.map { it to frame } }.flatMap { (symbol, frame) ->
        val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
        val bars = (provider.barsSince(instrument, frame, System.currentTimeMillis() - 9_990 * frame.minutes * 60_000L, 10_000) as ProviderResult.Success).value.dropLast(1)
        val series = MarketSeries(symbol, frame, bars, volumeAvailable = true)
        (listOf(ResearchStrategyFactory.baseTrend()) + StrategyCatalog.examples()).distinctBy { it.id }.filter { frame in it.supportedTimeframes }.map { series to it }
    }
    val costs = ExecutionCosts(slippagePct = 0.01, commissionPct = BinanceSpotProvider.ASSUMED_FEE_PCT)
    val clock = System.nanoTime()
    val all = jobs.parallelStream().map { (series, strategy) -> strategy.id to EvolvingWalkForward.run(EvolutionRequest(strategy, series, costs = costs)) }.toList()
    for ((frame, list) in all.groupBy { it.second.timeframe }) {
        println("\n## $frame: ${list.size} runs, ${list.sumOf { it.second.windows.size }} tests, ${list.sumOf { (_, r) -> r.windows.sumOf { it.tried.size } }} changes tried, ${list.sumOf { (_, r) -> r.versions.size - 1 }} taken")
        println("  ${list.groupingBy { it.second.verdict }.eachCount()}")
        fun compare(name: String, other: (EvolutionReport) -> Double) {
            val d = list.filter { it.second.versions.size > 1 }.map { it.second.compoundedPct - other(it.second) }
            println("  against $name: better in ${d.count { it > 0 }}, worse in ${d.count { it < 0 }} of ${d.size} runs with a change")
        }
        compare("the unchanged strategy") { it.unchangedPct }
        compare("changes by lot") { it.byLotPct }
        val changed = list.map { it.second }.filter { it.versions.size > 1 }
        fun better(r: EvolutionReport) = r.compoundedPct > r.unchangedPct
        println("  of ${changed.count(::better)} better runs ${changed.count { r -> better(r) && r.windows.sumOf { it.trades.size } < r.windows.sumOf { it.unchangedTrades } }} made fewer trades, and ${changed.count { better(it) && it.compoundedPct > 0 }} ended above zero")
        println("  ranges against lot: ${list.count { (it.second.gainOverLotRange?.first ?: 0.0) > 0 }} above and ${list.count { (it.second.gainOverLotRange?.second ?: 0.0) < 0 }} below nothing")
    }
    all.filter { it.second.verdict == EvolutionVerdict.HELPED || it.second.verdict == EvolutionVerdict.HARMED }.forEach { (id, r) ->
        println("  ${r.symbol} ${r.timeframe} $id: ${r.verdict}, ${r.versions.size} versions, ${f(r.compoundedPct)} % against ${f(r.unchangedPct)} % unchanged and ${f(r.byLotPct)} % by lot")
    }
    println("${seconds(clock)} for all runs")
}

/** Would it have helped to leave out the market state in which a rule did worst? The state is chosen on the first 60 % of the bars. */
private fun states(symbols: List<String>, timeframes: List<Timeframe>) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    val costs = ExecutionCosts(slippagePct = 0.02, commissionPct = BinanceSpotProvider.ASSUMED_FEE_PCT)
    class Case(val name: String, val first: StateTest.Result, val later: Double, val laterOther: Double, val laterTrades: Int)
    val series = timeframes.flatMap { frame -> symbols.map { it to frame } }.map { (symbol, frame) ->
        val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
        MarketSeries(symbol, frame, (provider.barsSince(instrument, frame, System.currentTimeMillis() - 9_990 * frame.minutes * 60_000L, 10_000) as ProviderResult.Success).value.dropLast(1), volumeAvailable = true)
    }
    val rules = StrategyCatalog.examples().map { it.copy(shortEntryRules = null, shortExitRules = null, shortInvalidationRules = null) } + ResearchStrategyFactory.baseTrend()
    val cases = series.parallelStream().map { s ->
        val work = SeriesWorkspace(s)
        val cut = s.candles.size * 6 / 10
        rules.filter { s.timeframe in it.supportedTimeframes }.mapNotNull { rule ->
            val trades = BacktestLabEngine.run(BacktestLabRequest(rule, s, costs = costs, workspace = work)).trades
            val (first, later) = trades.partition { it.exitIndex < cut }
            val found = StateTest.run(first) ?: return@mapNotNull null
            val (inside, outside) = later.filter { it.entrySignalIndex >= cut }.partition { it.entryRegime == found.state }
            if (inside.size < 10 || outside.size < 10) null
            else Case("${s.symbol} ${s.timeframe.label} ${rule.id}", found, inside.map { it.rMultiple }.average(), outside.map { it.rMultiple }.average(), later.size)
        }
    }.toList().flatten()
    fun sum(name: String, list: List<Case>) = println("$name: ${list.size} rules; the state was worse than the others by ${f(list.map { it.first.otherMeanR - it.first.meanR }.average())} R in the first part and ${f(list.map { it.laterOther - it.later }.average())} R later, worse again in ${list.count { it.laterOther > it.later }}")
    cases.sortedBy { it.first.p }.forEach { println("  ${it.name.padEnd(48)} without ${it.first.state.padEnd(13)} p ${f(it.first.p)}: ${it.first.trades} trades ${f(it.first.meanR)} R, others ${f(it.first.otherMeanR)} R; later ${f(it.later)} R, others ${f(it.laterOther)} R (${it.laterTrades} trades)") }
    sum("All", cases)
    sum("p up to 0.05", cases.filter { it.first.p <= 0.05 })
    sum("p above 0.05", cases.filter { it.first.p > 0.05 })
}

private fun f(x: Double) = "%.4f".format(Locale.ROOT, x)
private fun seconds(since: Long) = "%.1f s".format(Locale.ROOT, (System.nanoTime() - since) / 1e9)

/** Every ready strategy on the single trades of some days, next to the candle engine on 5-minute bars of the same trades. */
private fun ticks(dir: File, transport: DownloadTransport, symbols: List<String>, from: java.time.LocalDate, days: Int) {
    val provider = BinanceSpotProvider(OkHttpDownloadTransport())
    for (symbol in symbols) {
        val instrument = (provider.lookup(symbol) as ProviderResult.Success).value
        val fee = BinanceSpotProvider.ASSUMED_FEE_PCT
        val spec = InstrumentSpec(symbol, instrument.tickSize.toBigDecimal(), (instrument.lot?.step ?: 0.00001).toBigDecimal(), fee, fee)
        val archive = BinanceTradeArchive(File(dir, "trades"), transport)
        val got = when (val r = archive.load(symbol, from, days, termsAccepted = true)) { is BinanceTradeArchive.Result.Failed -> error("$symbol: ${r.code} ${r.message}"); is BinanceTradeArchive.Result.Ready -> r.days }
        val check = BinanceTradeArchive.Check()
        var t = System.nanoTime()
        val all = BinanceTradeArchive.read(got, spec, check).toList()
        println("\n## $symbol $from, $days days: ${check.trades} trades in ${seconds(t)}, ${check.holes} holes (${check.missing} missing), ${check.backwards} out of order")
        val step = 300_000L
        val bars = all.groupBy { Math.floorDiv(it.eventUs / 1000, step) * step }.toSortedMap().map { (open, x) ->
            Candle(open, spec.price(x.first().ticks), spec.price(x.maxOf { it.ticks }), spec.price(x.minOf { it.ticks }), spec.price(x.last().ticks), x.sumOf { it.lots } * spec.lotSize.toDouble())
        }
        // The bars that the exchange published must be the ones that its trades give.
        val published = (provider.barsSince(instrument, Timeframe.M5, bars.first().openTimeEpochMs, 10_000) as ProviderResult.Success).value.associateBy { it.openTimeEpochMs }
        val shared = bars.filter { it.openTimeEpochMs in published }
        println("${bars.size} bars; ${shared.size} also came from the live service, ${shared.count { b -> published.getValue(b.openTimeEpochMs).let { it.open == b.open && it.high == b.high && it.low == b.low && it.close == b.close } }} of them have the same prices")
        val series = MarketSeries(symbol, Timeframe.M5, bars, volumeAvailable = true)
        val costs = ExecutionCosts(slippagePct = 0.02, commissionPct = fee)
        // This measures the filling of orders, so every ready strategy may run on 5-minute bars.
        for (s in StrategyCatalog.examples().map { it.copy(supportedTimeframes = setOf(Timeframe.M5)) }) for (latency in listOf(0L, 250_000L)) {
            t = System.nanoTime()
            val r = runCatching { TradeExecutionStudy.run(s, series, spec, Assumptions(Fidelity.TRADES, orderLatencyUs = latency, reportLatencyUs = latency, dataLatencyUs = latency), costs, all.iterator()) }.getOrElse { println("  ${s.id}: ${it.message}"); continue }
            println("  ${s.id.padEnd(34)} ${latency / 1000} ms: candle ${r.candle.size} trades ${f(r.candleNet)}, on trades ${r.event.size} trades ${f(r.eventNet)}; entry ${f(r.entryGapPct.average())}% exit ${f(r.exitGapPct.average())}% worse, ${r.otherExits} other exits; differences ${r.run.differences.size}, imbalance ${f(r.run.position.imbalance(r.run.lastPrice!!))} (${seconds(t)})")
        }
    }
}

/** [nights] nights of the researcher on real prices, with a clock that jumps from night to night. The desk only notes who came. */
private fun researcher(dir: File, transport: DownloadTransport, first: java.time.LocalDate, nights: Int) {
    val lab = Lab(dir, first.atTime(23, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli(), ResearchSeries.ALL) { lab, r -> BinanceArchive(File(dir, "work"), lab.phone.catalog, transport).run(r) }
    lab.researcher.acceptTerms(true)
    lab.researcher.switch(true)
    repeat(nights) { night ->
        val clock = System.nanoTime()
        lab.clock = first.plusDays(night.toLong()).atTime(23, 0).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        val before = lab.researcher.state.notes.size
        val said = lab.researcher.work(false, lab)
        println("\n## Night ${night + 1} (${seconds(clock)}): $said")
        lab.researcher.state.notes.drop(before).forEach { println("- ${it.kind}: ${it.text}") }
    }
    for (m in lab.mine()) {
        println("\n${m.question!!.text} ${m.usedMs / 1000} s")
        m.candidates.forEach { c -> println("  ${c.origin}: ${c.verdict}, passed ${c.checks.count { it.outcome == "PASS" }} of ${c.checks.size}; ${c.checks.filter { it.outcome != "PASS" }.joinToString { it.name }}") }
    }
    println("\nUse: ${lab.researcher.use()}")
    lab.researcher.checks().forEach { println("${if (it.ok) "ok" else "!!"} ${it.name}: ${it.text}") }
    lab.researcher.book()!!.results.forEach { (g, t) -> println("${QuestionBook.name(g)}: ${t.timed} of ${t.tested}") }
    println("On the desk: ${lab.desk}")
}
