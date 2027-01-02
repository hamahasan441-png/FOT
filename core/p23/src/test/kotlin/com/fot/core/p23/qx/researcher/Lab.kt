package com.fot.core.p23.qx.researcher

import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.execution.RandomEntryTest
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome
import com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest
import com.fot.core.p23.omega.found.FoundEngines
import com.fot.core.p23.omega.found.silentLooks
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxDiscoveryResult
import com.fot.core.p23.qx.campaign.Campaigns
import com.fot.core.p23.qx.evolution.ErrorLedger
import com.fot.core.p23.v4.protocol.ResearchProtocol
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.evolution.forwardTests
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.EarlierResearch
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionCheck
import com.fot.core.p23.qx.mission.MissionLogEntry
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.TestPhone
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import java.io.File
import java.math.BigDecimal
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Random

/** A phone with a clock that the test moves. [open] again is a restart. */
internal class Lab(val dir: File, var clock: Long, val markets: List<ResearchSeries>, val archive: (Lab, BinanceArchiveRequest) -> BinanceArchiveOutcome) : Campaigns.Hands {
    val phone = TestPhone(dir) { clock }
    val versions = StrategyVersionStore(File(dir, "versions.json")) { clock }
    val tests = forwardTests(File(dir, "forward"))
    val evolution = StrategyEvolution(versions, phone.plans, phone.bridge, phone.experiments, phone.missions, phone.memory, phone.catalog, tests) { clock }
    val looks = silentLooks(File(dir, "found-looks"))
    val engines = FoundEngines(File(dir, "found.json"), looks, phone.plans, { ResearchProtocol.experiment(phone.experiments, it)?.verdict }, phone.catalog, { ErrorLedger(tests::all, looks::all) }) { clock }
    val researcher = Researcher(File(dir, "researcher.json"), phone.missions, phone.runner, phone.catalog, EarlierResearch(phone.plans, phone.experiments, phone.missions), versions, evolution, tests::all, phone.trials,
        { clock }, { ZoneOffset.UTC }, markets, engines::keepsFrom)
    val campaigns = Campaigns(File(dir, "campaigns.json"), phone.missions, phone.runner, phone.catalog, engines, researcher, { clock }) { ZoneOffset.UTC }
    var hold: String? = null
    val downloads = ArrayList<String>()
    val desk = LinkedHashSet<String>()
    var full: String? = null
    var losers = emptySet<String>()
    /** What a mission does here. The real one runs without it. */
    var run: ((ResearchMission) -> Unit)? = null

    fun open() = Lab(dir, clock, markets, archive).also { it.run = run; it.desk += desk; it.ai = ai; it.spent = spent; it.fetch = fetch }
    fun mine() = phone.missions.all()!!.filter { it.question != null }.sortedBy { it.createdAtMs }

    /** What the AI answers, what it costs and what was asked. A real provider is never asked in a test. */
    var ai: ((String) -> QxDiscoveryResult)? = null
    var spent: BigDecimal? = BigDecimal("1.50")
    val told = ArrayList<Pair<String, String>>()
    val fetched = ArrayList<String>()
    var fetch: (ResearchSeries) -> String? = { "Connect a source for ${it.label} in Settings." }

    override fun hold() = hold
    override fun fetch(market: ResearchSeries): String? { fetched += market.label; return fetch.invoke(market) }
    override fun spentUsd() = spent
    override fun propose(model: String, datasetId: String, goal: String, topic: String, capUsd: String): QxDiscoveryResult { told += goal to capUsd; return ai!!.invoke(goal) }
    override fun run(missionId: String) { run?.invoke(phone.missions.load(missionId)!!) ?: phone.run(missionId); clock += 600_000L }
    override fun place(versionId: String): String? = full ?: null.also { desk += versionId }
    override fun losing() = losers intersect desk
    override fun end(versionId: String) { desk -= versionId }
    override fun download(request: BinanceArchiveRequest): BinanceArchiveOutcome {
        require(request.termsAccepted)
        downloads += "${request.symbol} ${request.timeframe.label} ${request.toMonth}"
        return archive(this, request)
    }
}

/** As in the archive, the file of a month comes on the third day after it. Another [seed] gives other prices. */
internal fun archive(wave: (String) -> Double) = archive(0, wave)
internal fun archive(seed: Long, wave: (String) -> Double) = { lab: Lab, r: BinanceArchiveRequest ->
    val to = YearMonth.parse(r.toMonth).plusMonths(1)
    if (to.atDay(3).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() > lab.clock) BinanceArchiveOutcome.Failed("MONTH_NOT_AVAILABLE", "The archive has no file for ${r.toMonth}.", true)
    else BinanceArchiveOutcome.Imported(importMade(lab.phone, r.symbol, r.timeframe, YearMonth.parse(r.fromMonth), to, wave(r.symbol), seed), 1, emptyList())
}

/** A finished mission without the long tests. */
internal fun Lab.finish(m: ResearchMission, rules: Int, state: MissionState = MissionState.COMPLETE) = phone.missions.save(m.copy(state = state, message = if (state == MissionState.FAILED) "The bars cannot be read." else "",
    candidates = List(minOf(rules, m.budget.maxCandidates)) { i -> MissionCandidate(i + 1, "test", QxAiDraft("d", m.question!!.symbol, m.question!!.timeframe, "m", "a", Idea(listOf(IdeaBank.causes[0])).recipe()), state = CandidateState.TESTED,
        planId = "${m.id}-$i", verdict = "REJECTED", checks = listOf(MissionCheck(RandomEntryTest.METHOD, "FAIL", 0.5, ""))) }, log = m.log + MissionLogEntry(MissionStep.TEST, "", atMs = clock)))

/** Made prices in the form of the archive. With a [wave] they go around their mean, each time in another length, by this part of the price. */
internal fun importMade(phone: TestPhone, symbol: String, timeframe: Timeframe, from: YearMonth, to: YearMonth, wave: Double, seed: Long = 0): ImportResult {
    val step = timeframe.minutes * 60_000L
    val start = from.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val end = to.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    // The same bar has the same price in every download.
    val first = YearMonth.of(2020, 12).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val random = Random(symbol.hashCode().toLong() + seed * 7_919L)
    val mean = ln(1_000.0)
    var price = mean
    var turn = 0.0
    val text = StringBuilder("timestamp,open,high,low,close,volume,turnover,taker_buy_volume\n")
    for (time in first until end step step) {
        val open = price
        var high = price
        var low = price
        repeat(4) {
            turn += 2 * PI / 4 / 60 * (0.4 + 1.2 * random.nextDouble())
            price += 0.004 * random.nextGaussian() + if (wave > 0) 0.05 * (mean + wave * sin(turn) - price) else 0.0
            high = maxOf(high, price); low = minOf(low, price)
        }
        val volume = 100 + 50 * random.nextDouble()
        if (time >= start) text.append("$time,${exp(open)},${exp(high)},${exp(low)},${exp(price)},$volume,${volume * exp(price)},${volume * (0.4 + 0.2 * random.nextDouble())}\n")
    }
    return CsvDatasetImporter(phone.catalog).import(text.toString().byteInputStream(), CsvImportRequest(instrument = symbol, assetClass = AssetClass.CRYPTO, venue = "BINANCE", source = "test", licence = DatasetLicence.PUBLIC_TERMS,
        timeframe = timeframe, volumeSemantics = DatasetVolumeSemantics.EXCHANGE, isSynthetic = false, instrumentType = InstrumentType.SPOT))
}
