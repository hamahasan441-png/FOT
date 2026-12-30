package com.fot.core.p23.benchmark

import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.stats.TestSight
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.FileDatasetCatalog
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxResearchBridge
import com.fot.core.p23.qx.QxResearchIdea
import com.fot.core.p23.qx.QxResearchPreparation
import com.fot.core.p23.qx.QxResearchRequest
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.campaign.Campaigns
import com.fot.core.p23.qx.campaign.IdeaReader
import com.fot.core.p23.qx.campaign.Permission
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.ofCampaign
import com.fot.core.p23.qx.researcher.Lab
import com.fot.core.p23.qx.researcher.ResearchSeries
import com.fot.core.p23.qx.researcher.archive
import com.fot.core.p23.v4.protocol.ProtocolRunStore
import com.fot.core.p23.v4.protocol.ResearchProtocol
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * How often the full test accepts a rule whose truth is known. The prices are made up: 4H bars that move 1.2 % each, and the
 * volume shows a state after which the price may rise. So the edge of the rule that buys in this state is planted, and "no
 * edge" is certain too. It says what FOT can see, and nothing about any real market.
 */
object JudgePower {
    private const val STEP = 4 * 3_600_000L
    private const val START = 1_000_000_000_000L - 1_000_000_000_000L % STEP
    private const val COIN = "COIN"

    /**
     * [begins] is the share of quiet bars after which the state begins, and it lasts for [lasts] bars. The price rises by [drift]
     * in one state, and falls as much in the quiet bars, so that the market as a whole stands still. [market] is a rise of
     * every bar that no rule can know, as in a bull market.
     */
    data class Case(val bars: Int, val begins: Double, val lasts: Int, val drift: Double, val market: Double = 0.0)

    class Result(val accepted: Boolean, val verdict: String, val trades: Int, val tested: Int, val meanR: Double?, val smallestR: Double?, val possibleR: Double?, val failed: List<String>)

    fun run(case: Case, seed: Long, dir: File, design: Int = QxResearchBridge.CURRENT_DESIGN): Result {
        val random = Random(seed)
        var price = 1_000.0
        var left = 0
        val text = StringBuilder("timestamp,open,high,low,close,volume\n")
        for (i in 0 until case.bars) {
            val open = price
            var high = price
            var low = price
            val rise = case.market + if (left > 0) case.drift / case.lasts else -case.drift * case.begins
            repeat(12) { price *= 1 + 0.012 / sqrt(12.0) * random.nextGaussian() + rise / 12; high = maxOf(high, price); low = minOf(low, price) }
            // The close of a bar shows whether the next one is in the state.
            if (left > 0) left-- else if (random.nextDouble() < case.begins) left = case.lasts
            text.append("${START + i * STEP},$open,$high,$low,$price,${if (left > 0) 200 else 100}\n")
        }
        val catalog = FileDatasetCatalog(dir)
        val id = (CsvDatasetImporter(catalog).import(text.toString().byteInputStream(), CsvImportRequest(instrument = COIN, assetClass = AssetClass.CRYPTO, venue = "T", source = "made up", licence = DatasetLicence.PUBLIC_TERMS,
            timeframe = Timeframe.H4, volumeSemantics = DatasetVolumeSemantics.EXCHANGE, isSynthetic = false, instrumentType = InstrumentType.SPOT)) as ImportResult.Success).manifest.datasetId
        val bridge = QxResearchBridge(DatasetSourceResolver(CatalogSeriesProvider(catalog)))
        val end = START + case.bars * STEP
        val recipe = QxStrategyRecipe(QxRecipeFamily.FACTOR_SCORE, 20, 50, 14, 50, atrMultiple = 1.5, targetR = 2.0, formula = "volume", scoreBars = 60, entryScore = 1.0,
            hypothesis = "A jump of the traded volume is followed by a rise of the price.", alternative = "The rise is chance and the costs are larger than it.")
        val prepared = bridge.prepare(QxResearchRequest(DatasetSource.Catalog(id, START, end - STEP), QxResearchIdea.ATR_STOP_COMPARISON, AssetClass.CRYPTO,
            ExecutionCosts(slippagePct = 0.02, commissionPct = 0.1), end, end, design = design, aiDraft = QxAiDraft(id, COIN, Timeframe.H4, "made/up", "none", recipe)))
        val ready = prepared as? QxResearchPreparation.Ready ?: error("$prepared")
        val experiments = ImmutableExperimentStore(null)
        val dossier = bridge.run(ready, ResearchProtocol(experiments, ResearchMemoryStore(null) { START }, ProtocolRunStore(), catalog))
        val e = ResearchProtocol.experiment(experiments, ready.spec.hash()) ?: error("${dossier.stopReasons}")
        return Result(e.verdict == "ACCEPTED", e.verdict, e.metrics.getValue("fullPeriod.trades").toInt(), e.metrics.getValue("oos.trades").toInt(), e.metrics["fullPeriod.expectancyR"],
            e.metrics["verdict.${TestSight.SMALLEST}"], e.metrics["verdict.${TestSight.POSSIBLE}"],
            dossier.verdicts.filter { it.outcome !in setOf("PASS", "RESEARCH_SUPPORTED", "RECORDED") }.map { it.name })
    }

    /** All [seeds] of every case, on [threads] threads. */
    fun run(cases: List<Case>, seeds: Int, dir: File, design: Int = QxResearchBridge.CURRENT_DESIGN, threads: Int = Runtime.getRuntime().availableProcessors().coerceAtMost(4)): Map<Case, List<Result>> {
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val jobs = cases.mapIndexed { n, case -> case to List(seeds) { s -> pool.submit(Callable { run(case, (s + 1) * 7_919L, File(dir, "$design-$n-$s").apply { mkdirs() }, design) }) } }
            return jobs.associate { (case, all) -> case to all.map { it.get() } }
        } finally { pool.shutdownNow() }
    }

    /** The rules that whole campaigns tested and accepted, first look included, on prices without any memory. */
    class Noise(val campaigns: Int, val hypotheses: Int, val rules: Int, val couldNotTell: Int, val accepted: Int)

    /**
     * A campaign chooses its rules with a first look at the same prices that test them, so a rule in it has more luck than one
     * that [run] tests. This counts what [seeds] campaigns of [nights] nights accept on two markets of chance.
     */
    fun noise(seeds: Int, nights: Int, dir: File, threads: Int = Runtime.getRuntime().availableProcessors().coerceAtMost(4)): Noise {
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val markets = listOf(ResearchSeries("BTCUSDT", Timeframe.H4), ResearchSeries("ETHUSDT", Timeframe.H4))
            val texts = listOf("A price far below its average returns to it", "After a fast fall the price comes back", "A steady rise goes on", "Sellers who were turned away bring a rise")
            val tests = List(seeds) { s -> pool.submit(Callable {
                val lab = Lab(File(dir, "noise-$s").apply { mkdirs() }, Instant.parse("2026-12-05T23:00:00Z").toEpochMilli(), markets, archive(s + 1L) { 0.0 })
                lab.researcher.acceptTerms(true)
                val reading = texts.map(IdeaReader::read).mapNotNull { it.reading }.let { it[s % it.size] }
                val began = lab.campaigns.start(texts[s % texts.size], reading, Permission(markets, nights = nights, rules = 100))
                check(began is Campaigns.Started.Yes) { "$began" }
                repeat(nights) { lab.campaigns.work(false, lab); lab.clock += 86_400_000L }
                lab.phone.missions.all()!!.filter { it.ofCampaign }
            }) }.flatMap { it.get() }
            val rules = tests.flatMap { it.candidates }.filter { it.state == CandidateState.TESTED }
            return Noise(seeds, tests.size, rules.size, rules.count { it.couldNotTell }, rules.count { it.verdict == "ACCEPTED" })
        } finally { pool.shutdownNow() }
    }

    fun line(case: Case, all: List<Result>): String {
        fun mean(of: (Result) -> Double?) = all.mapNotNull(of).takeIf { it.isNotEmpty() }?.average()?.let { String.format(Locale.ROOT, "%+.2f", it) } ?: "n/a"
        val failed = all.filterNot { it.accepted }.flatMap { it.failed }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" }
        return "$case: true edge about ${mean { it.meanR }} R, ${mean { it.trades.toDouble() }} trades, ${mean { it.tested.toDouble() }} tested. ACCEPTED ${all.count { it.accepted }} of ${all.size}, rejected ${all.count { it.verdict == "REJECTED" }}, " +
            "could not tell ${all.count { it.verdict == "INCONCLUSIVE" }}. Sees from ${mean { it.smallestR }} R, possible ${mean { it.possibleR }} R. Not passed: $failed"
    }

    /**
     * `gradle :core:p23:judgePower --args="24 4 10500,0.1,4,0.01 10500,0.03,12,0.05,0.0005"`: seeds for each case, the design of the
     * plan, and cases as bars,begins,lasts,drift[,market]. `--args="noise 40 4"`: whole campaigns on prices of chance, with their
     * number and nights.
     */
    @JvmStatic fun main(args: Array<String>) {
        val dir = java.nio.file.Files.createTempDirectory("judge-power").toFile()
        try {
            if (args[0] == "noise") {
                val n = noise(args[1].toInt(), args[2].toInt(), dir)
                println("${n.campaigns} campaigns on prices of chance: ${n.hypotheses} hypotheses, ${n.rules} rules tested, ${n.accepted} ACCEPTED, could not tell ${n.couldNotTell}")
                return
            }
            for (text in args.drop(2)) {
                val p = text.split(',')
                val case = Case(p[0].toInt(), p[1].toDouble(), p[2].toInt(), p[3].toDouble(), p.getOrNull(4)?.toDouble() ?: 0.0)
                println(line(case, run(listOf(case), args[0].toInt(), dir, args[1].toInt()).getValue(case)))
            }
        } finally { dir.deleteRecursively() }
    }
}
