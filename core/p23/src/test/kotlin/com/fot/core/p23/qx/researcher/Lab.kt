package com.fot.core.p23.qx.researcher

import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome
import com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest
import com.fot.core.p23.qx.evolution.StrategyEvolution
import com.fot.core.p23.qx.evolution.forwardTests
import com.fot.core.p23.qx.mission.EarlierResearch
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.TestPhone
import java.io.File
import java.time.ZoneOffset

/** A phone with a clock that the test moves. [open] again is a restart. */
internal class Lab(val dir: File, var clock: Long, val markets: List<ResearchSeries>, val archive: (Lab, BinanceArchiveRequest) -> BinanceArchiveOutcome) : Researcher.Hands {
    val phone = TestPhone(dir) { clock }
    val versions = StrategyVersionStore(File(dir, "versions.json")) { clock }
    val tests = forwardTests(File(dir, "forward"))
    val evolution = StrategyEvolution(versions, phone.plans, phone.bridge, phone.experiments, phone.missions, phone.memory, phone.catalog, tests) { clock }
    val researcher = Researcher(File(dir, "researcher.json"), phone.missions, phone.runner, phone.catalog, EarlierResearch(phone.plans, phone.experiments, phone.missions), versions, evolution, tests::all, phone.trials,
        { clock }, { ZoneOffset.UTC }, markets)
    var hold: String? = null
    val downloads = ArrayList<String>()
    val desk = LinkedHashSet<String>()
    var full: String? = null
    var losers = emptySet<String>()
    /** What a mission does here. The real one runs without it. */
    var run: ((ResearchMission) -> Unit)? = null

    fun open() = Lab(dir, clock, markets, archive).also { it.run = run; it.desk += desk }
    fun mine() = phone.missions.all()!!.filter { it.question != null }.sortedBy { it.createdAtMs }

    override fun hold() = hold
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
