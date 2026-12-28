package com.fot.core.p23

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.observer.StructureAnalyzer
import com.fot.core.autonomous.stats.TrialMarket
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.template.AiTemplateDraft
import com.fot.core.autonomous.template.TemplateOsService
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.PaperOrders
import com.fot.core.p23.agent.StoredHypotheses
import com.fot.core.p23.agent.TemplateDrafts
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.positions.PositionAnswer
import com.fot.core.p23.marketdata.positions.PositionMarket
import com.fot.core.p23.marketdata.positions.PositionReading
import com.fot.core.p23.marketdata.positions.PositionReport
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxRecipeFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class MarketReadToolsTest {
    private val hour = 3_600_000L
    private val start = 1_600_000_000_000L - 1_600_000_000_000L % (24 * hour)
    private val market = mapOf("symbol" to "COIN", "timeframe" to "1H")

    /** Random test prices with the metadata of an imported dataset. */
    private fun series(bars: Int = 1_200, volume: Boolean = true): MarketSeries {
        val random = Random(5)
        var price = 100.0
        return MarketSeries("COIN", Timeframe.H1, List(bars) { i ->
            val open = price
            price = open * (1 + 0.004 * random.nextGaussian())
            Candle(start + i * hour, open, maxOf(open, price) * 1.001, minOf(open, price) * 0.999, price, 100.0 + random.nextInt(50))
        }, isSynthetic = false, volumeAvailable = volume, datasetId = "set-1",
            volumeSemantics = if (volume) DatasetVolumeSemantics.EXCHANGE.label else "none")
    }

    private fun facade(series: MarketSeries, now: Long = series.candles.last().openTimeEpochMs + hour) =
        P23Facade(filesDir = null, nowMs = { now }).also { it.toolBackend.currentSeries = { series } }

    private fun P23Facade.call(agent: String, tool: String, input: Map<String, String> = market): ToolResult =
        invokeTool(AgentToolCall(tool, agent, input), ToolExecutionContext(AgentSkills.byId(agent)!!.permissions, enforceAgentAllowlist = true))

    private fun P23Facade.ok(agent: String, tool: String, input: Map<String, String> = market): Map<String, String> =
        (call(agent, tool, input) as? ToolResult.Success ?: throw AssertionError("${call(agent, tool, input)}")).output

    private fun P23Facade.refused(agent: String, tool: String, input: Map<String, String>): String =
        (call(agent, tool, input) as ToolResult.Failure).message

    @Test fun aBarThatIsStillOpenIsNotRead() {
        val s = series()
        val beforeClose = s.candles.last().openTimeEpochMs + hour - 1
        for (tool in listOf("GetMarketStructure", "InspectLiquidity", "InspectVolatility")) {
            val open = facade(s, beforeClose).ok("market_structure_researcher", tool)
            assertEquals(tool, facade(s.copy(candles = s.candles.dropLast(1))).ok("market_structure_researcher", tool), open)
            assertEquals(s.candles.last().openTimeEpochMs.toString(), open["asOfMs"])
        }
    }

    @Test fun structureAndIndicatorsAgreeWithTheirEngines() {
        val s = series()
        val f = facade(s)
        assertEquals(StructureAnalyzer.analyze(s.candles).bias, f.ok("market_structure_researcher", "GetMarketStructure")["bias"])
        val atr = f.ok("chart_intelligence_analyst", "CalculateIndicator", market + mapOf("indicator" to "atr", "params" to "period=14"))
        val expected = IndicatorRegistry.compute("atr", IndicatorInput(s.candles, mapOf("period" to 14.0)))!!.output("atr")!!.last()
        assertEquals(expected.toString(), atr["lastValue"])
        assertEquals(atr["lastValue"], f.ok("market_structure_researcher", "InspectVolatility")["atr14"])
        val listed = f.ok("chart_intelligence_analyst", "GetAvailableIndicators", emptyMap()).getValue("indicators").split(",")
        assertEquals(IndicatorRegistry.ids(), listed)
    }

    @Test fun positionsAreTheOnesThatWerePublicAtTheEndOfTheBars() {
        val s = series()
        val f = facade(s, s.candles.last().openTimeEpochMs + hour - 1)
        assertEquals("NO_REPORT", f.ok("market_structure_researcher", "InspectPositioning")["status"])
        val asked = ArrayList<Pair<String, Long?>>()
        f.toolBackend.positions = { symbol, at ->
            asked += symbol to at
            PositionAnswer.Known(PositionReading(PositionMarket.YEN, PositionReport("2020-10-27", 5L, 1_000, 300, 100), null, null, 0, old = false))
        }
        val out = f.ok("market_structure_researcher", "InspectPositioning")
        assertEquals("the open bar does not count", listOf<Pair<String, Long?>>("COIN" to s.candles.last().openTimeEpochMs), asked)
        assertEquals("0.2", out["netShareOfOpen"])
        assertTrue(out["note"], out.getValue("note").contains("bet on a lower COIN") && out.getValue("note").contains("no signal"))
        f.toolBackend.currentSeries = { s.copy(isSynthetic = true) }
        f.ok("market_structure_researcher", "InspectPositioning")
        assertEquals("demo bars have no real date", null, asked.last().second)
    }

    @Test fun higherTimeframesUseWholeClosedBars() {
        val f = facade(series(bars = 1_202))
        val out = f.ok("market_structure_researcher", "CompareTimeframes", mapOf("symbol" to "COIN", "timeframes" to "4H,1D"))
        assertTrue(out["4H"], out.getValue("4H").contains("closedBars=300; barsWithGaps=0"))
        assertTrue(out["1D"], out.getValue("1D").contains("closedBars=50; barsWithGaps=0"))
        val gap = series().let { s -> s.copy(candles = s.candles.filterIndexed { i, _ -> i != 601 }) }
        assertTrue(facade(gap).ok("market_structure_researcher", "CompareTimeframes", mapOf("symbol" to "COIN", "timeframes" to "4H")).getValue("4H").contains("barsWithGaps=1"))
        assertTrue(f.refused("market_structure_researcher", "CompareTimeframes", mapOf("symbol" to "COIN", "timeframes" to "15m")).contains("cannot be built"))
    }

    @Test fun requestsThatTheSeriesCannotAnswerAreRefused() {
        val f = facade(series(volume = false))
        fun indicator(vararg input: Pair<String, String>) = f.refused("chart_intelligence_analyst", "CalculateIndicator", market + input)
        fun factor(formula: String) = f.refused("quant_researcher", "CalculateFactor", market + ("formula" to formula))
        assertTrue(f.refused("market_structure_researcher", "GetMarketStructure", market + ("symbol" to "OTHER")).contains("shows COIN"))
        assertTrue(f.refused("market_structure_researcher", "GetMarketStructure", market + ("timeframe" to "4H")).contains("shows 1H"))
        assertTrue(indicator("indicator" to "obv").contains("needs volume"))
        assertTrue(indicator("indicator" to "unknown").contains("not in the registry"))
        assertTrue(indicator("indicator" to "atr", "params" to "length=3").contains("no parameter 'length'"))
        assertTrue(factor("mean(volume, 5)").contains("exchange-reported volume"))
        assertTrue(factor("rank(close)").contains("several instruments"))
        assertTrue(factor("vwap - close").contains("exchange-reported volume"))
        val plain = facade(series(volume = true))
        assertTrue(plain.refused("quant_researcher", "CalculateFactor", market + ("formula" to "vwap - close")).contains("traded value"))
        assertTrue(plain.refused("quant_researcher", "CalculateFactor", market + ("formula" to "bought / volume")).contains("buyers took"))
        assertTrue(plain.refused("chart_intelligence_analyst", "CalculateIndicator", market + ("indicator" to "volume_delta")).contains("buyers took"))
        assertTrue(factor("delay(close, -1)").isNotBlank())
        assertTrue(facade(series(bars = 1), start).refused("market_structure_researcher", "GetMarketStructure", market).contains("no closed bar"))
    }

    @Test fun factorsAreFoundAndCalculated() {
        val s = series()
        val f = facade(s)
        val found = f.ok("quant_researcher", "FindFactors", mapOf("query" to "qlib158 kmid", "limit" to "5"))
        assertTrue(found.getValue("factors").startsWith("qlib158_kmid = "))
        assertEquals("0", f.ok("quant_researcher", "FindFactors", mapOf("query" to "nothing-like-this"))["matches"])
        val school = f.ok("quant_researcher", "FindFactors", mapOf("query" to "price action"))
        assertTrue("school1_path" in school.getValue("schoolStudies"))
        val path = f.ok("chart_intelligence_analyst", "CalculateFactor", market + ("formula" to "school1_path"))
        assertEquals("school1_path", path["factor"])
        assertTrue(path.getValue("lastValue").toDouble() in -1.0..1.0)
        val change = f.ok("chart_intelligence_analyst", "CalculateFactor", market + ("formula" to "close - delay(close, 5)"))
        val closes = s.candles.map { it.close }
        assertEquals(closes.last() - closes[closes.size - 6], change.getValue("lastValue").toDouble(), 1e-9)
        assertEquals("5", change["undefinedBars"])
        assertNotEquals("undefined", change["scoreOver60Bars"])
    }

    @Test fun researchToolsNeedCostsAndStopBeforeReservedData() {
        val s = series()
        val f = facade(s)
        val run = market + mapOf("strategyId" to "fot.base_trend", "slippagePct" to "0.02")
        val known = f.refused("quant_researcher", "RunBacktest", run + ("strategyId" to "none")).substringAfter("Known: ").substringBefore(",").trimEnd('.')
        val request = run + ("strategyId" to known)
        assertTrue(f.refused("quant_researcher", "RunBacktest", request - "slippagePct").contains("slippagePct"))
        val full = f.ok("quant_researcher", "RunBacktest", request)
        assertEquals("OK", full["status"])
        assertEquals("1200", full["bars"])
        val reserved = s.candles[900].openTimeEpochMs
        f.toolBackend.developmentLimit = { if (it == "set-1") reserved else null }
        val limited = f.ok("quant_researcher", "RunBacktest", request)
        assertEquals("900", limited["bars"])
        assertEquals(reserved.toString(), limited["asOfMs"])
        assertNotEquals(full["dataFingerprint"], limited["dataFingerprint"])
        val walk = f.ok("strategy_researcher", "RunWalkForward", request)
        assertEquals(reserved.toString(), walk["asOfMs"])
        assertTrue(walk.getValue("windows").toInt() >= 2)
        f.toolBackend.developmentLimit = { null }
        assertTrue(f.refused("strategy_researcher", "RunWalkForward", request).contains("Cannot verify"))
    }

    @Test fun aChangingStrategyIsTestedBeforeReservedBarsCountedAndRemembered() {
        val s = series(5_000)
        val f = facade(s)
        val file = java.io.File.createTempFile("trials", ".jsonl").also { it.delete() }
        val registry = TrialRegistry(file) { 1L }
        f.toolBackend.trials = { registry }
        val reserved = s.candles[4_600].openTimeEpochMs
        f.toolBackend.developmentLimit = { reserved }
        val request = market + mapOf("strategyId" to "research.base.trend_pullback", "slippagePct" to "0.01")
        val out = f.ok("strategy_researcher", "RunEvolvingWalkForward", request)
        assertEquals(reserved.toString(), out["asOfMs"])
        assertEquals("42", out["windows"])
        assertTrue(out["trials"], out.getValue("trials").substringBefore(' ').toInt() >= 1)
        assertTrue(out["reasons"], "approves nothing" in out.getValue("reasons"))
        val kept = f.memoryStore.all().single()
        assertEquals(reserved, kept.evidenceContext!!.dataToMs)
        assertTrue(kept.statement, "42 tests" in kept.statement)
        // The reserved bars change nothing, and the same study is stored once.
        val shorter = facade(s.copy(candles = s.candles.take(4_600)))
        val same = shorter.ok("strategy_researcher", "RunEvolvingWalkForward", request)
        assertEquals(out["compoundedTestReturnPct"], same["compoundedTestReturnPct"])
        assertEquals(out["versions"], same["versions"])
        f.ok("quant_researcher", "RunEvolvingWalkForward", request)
        assertEquals(1, f.memoryStore.all().size)
        f.ok("quant_researcher", "RunEvolvingWalkForward", request + ("window" to "ANCHORED"))
        assertEquals("another way to cut the windows is another study", 2, f.memoryStore.all().size)
        f.toolBackend.developmentLimit = { null }
        assertTrue(f.refused("strategy_researcher", "RunEvolvingWalkForward", request).contains("Cannot verify"))
        file.delete()
    }

    @Test fun binaryContractsNeedThePayoutOfTheOwnerAndStopBeforeReservedBars() {
        val s = series(3_000)
        val f = facade(s)
        val request = market + mapOf("strategyId" to "research.base.trend_pullback", "expiryBars" to "4", "payoutPct" to "80")
        assertTrue(f.refused("quant_researcher", "StudyBinaryContract", request - "payoutPct").contains("payoutPct"))
        assertTrue(f.refused("quant_researcher", "StudyBinaryContract", request + ("expiryBars" to "25")).contains("one day"))
        val reserved = s.candles[2_000].openTimeEpochMs
        f.toolBackend.developmentLimit = { reserved }
        val out = f.ok("quant_researcher", "StudyBinaryContract", request)
        assertEquals(reserved.toString(), out["asOfMs"])
        assertEquals(1 / 1.8, out.getValue("neededShare").toDouble(), 1e-12)
        assertTrue(out["note"], "no price of a broker" in out.getValue("note"))
    }

    @Test fun whatAToolTriesCountsForALaterTest() {
        val s = series(7_000)
        val file = java.io.File.createTempFile("trials", ".jsonl").also { it.delete() }
        val registry = TrialRegistry(file) { 1L }
        val f = facade(s)
        val none = f.ok("quant_researcher", "SearchFormulas", market + ("limit" to "40"))
        assertTrue(none["trials"], none.getValue("trials").contains("Not stored"))

        f.toolBackend.trials = { registry }
        // A plan for the same prices from another file and on another timeframe, as the research protocol counts it.
        val later = TrialMarket("COIN", "4H", s.candles[100].openTimeEpochMs, s.candles.last().openTimeEpochMs)
        fun count(family: QxRecipeFamily) = registry.count(QxRecipeCompiler.strategyId(family), "another-file", later).trials
        val search = f.ok("quant_researcher", "SearchFormulas", market + ("limit" to "40"))
        val tried = search.getValue("formulasTried").toInt()
        assertTrue("$tried", tried >= 20)
        assertEquals(tried, count(QxRecipeFamily.FACTOR_SCORE))
        assertEquals("the same search again is no new trial", search, f.ok("quant_researcher", "SearchFormulas", market + ("limit" to "40")))
        f.ok("quant_researcher", "StudyFormula", market + ("formula" to "close / delay(close, 7) - mean(close, 13) / close"))
        assertEquals(tried + 1, count(QxRecipeFamily.FACTOR_SCORE))
        assertEquals(0, count(QxRecipeFamily.LEVEL_BOUNCE))
        val levels = f.ok("quant_researcher", "StudyPriceLevels", market + ("slippagePct" to "0.02"))
        val levelTrials = levels["hypothesesTried"]?.toInt() ?: 0
        assertEquals(levelTrials, count(QxRecipeFamily.LEVEL_BOUNCE))

        // Whoever sees the result of a ready strategy can choose any strategy because of it.
        val known = f.refused("quant_researcher", "RunBacktest", market + mapOf("strategyId" to "none", "slippagePct" to "0.02")).substringAfter("Known: ").substringBefore(",").trimEnd('.')
        val run = market + mapOf("strategyId" to known, "slippagePct" to "0.02")
        f.ok("quant_researcher", "RunBacktest", run)
        f.ok("strategy_researcher", "RunReplay", run)
        assertEquals(tried + 2, count(QxRecipeFamily.FACTOR_SCORE))
        assertEquals(levelTrials + 1, count(QxRecipeFamily.LEVEL_BOUNCE))
        assertEquals("the strategy itself is the same trial", 1, registry.readEntries()!!.filter { it.family.startsWith("*#") }.map { it.configurationHash }.distinct().size)
    }

    @Test fun largeMovesAreStudiedOnTheVisibleSeriesAndEveryConditionCounts() {
        val s = series(7_000)
        val registry = TrialRegistry(java.io.File.createTempFile("trials", ".jsonl").also { it.delete() }) { 1L }
        val f = facade(s).also { it.toolBackend.trials = { registry } }
        val r = f.ok("quant_researcher", "StudyMoves", market)
        assertEquals("OK", r["status"])
        assertTrue(r.getValue("answer"), r.getValue("answer").startsWith("Large moves within 12 bars"))
        assertTrue(r.getValue("note").contains("does not show a cause"))
        val counted = registry.readEntries()!!.filter { it.family == "*#moves" }
        assertTrue("${counted.size}", counted.size >= 10)
        fun distinct() = registry.readEntries()!!.filter { it.family == "*#moves" }.map { it.configurationHash }.distinct().size
        val before = distinct()
        f.ok("quant_researcher", "StudyMoves", market)
        assertEquals("the same study again adds no trial", before, distinct())
        assertTrue(f.refused("quant_researcher", "StudyMoves", market + mapOf("largestPct" to "40")).isNotBlank())
        assertEquals("INSUFFICIENT_DATA", facade(series()).ok("quant_researcher", "StudyMoves")["status"])
    }

    @Test fun patternsAreCountedForEveryFamilyAndNeverDatedBeforeTheyWereKnown() {
        val s = series(7_000)
        val registry = TrialRegistry(java.io.File.createTempFile("trials", ".jsonl").also { it.delete() }) { 1L }
        val f = facade(s).also { it.toolBackend.trials = { registry } }
        val r = f.ok("quant_researcher", "StudyPatterns", market + mapOf("shapeBars" to "16", "compare" to "WARPED"))
        assertEquals("OK", r["status"])
        val now = s.candles.last().openTimeEpochMs + hour
        val similar = Regex("asOfMs=(\\d+)").findAll(r.getValue("similarToNow")).map { it.groupValues[1].toLong() }.toList()
        assertEquals(10, similar.size)
        assertTrue("their later moves had ended", similar.all { it + 13 * hour <= now })
        Regex("changedAtMs=(\\d+) firstKnownAtMs=(\\d+)").findAll(r.getValue("volatilityChanges")).forEach { assertTrue(it.groupValues[1].toLong() < it.groupValues[2].toLong()) }
        val tried = registry.readEntries()!!.size
        assertTrue("$tried", tried in 1..6)
        val later = TrialMarket("COIN", "1H", s.candles[100].openTimeEpochMs, s.candles.last().openTimeEpochMs)
        assertEquals(tried, registry.count(QxRecipeCompiler.strategyId(QxRecipeFamily.LEVEL_BOUNCE), "another-file", later).trials)
        // Three questions about the groups, and one for every shape that ran for the choice.
        val groups = f.ok("quant_researcher", "StudyPatterns", market + mapOf("shapeBars" to "16", "find" to "GROUPS"))
        assertEquals(8, groups.getValue("groups").lines().size)
        assertTrue(groups.getValue("now"), Regex("group [1-8], market state (trending up|trending down|range|transition), moves (calm|usual moves|strong moves).*").matches(groups.getValue("now")))
        assertEquals(tried + 3, registry.readEntries()!!.size)
        val telling = f.ok("quant_researcher", "StudyPatterns", market + mapOf("shapeBars" to "16", "find" to "TELLING"))
        assertTrue(telling.getValue("answer").startsWith("100 shapes were compared"))
        assertEquals(tried + 103, registry.count("other", "later", later).trials)
        // Patterns with a name: one trial for each that came often enough, and the same study again is no new trial.
        val named = market + mapOf("shapeBars" to "16", "find" to "NAMED", "slippagePct" to "0.02")
        val known = f.ok("quant_researcher", "StudyPatterns", named)
        val tested = known.getValue("patterns").lines()
        assertTrue(known.getValue("answer"), tested.size in 5..22 && known.getValue("answer").startsWith("${tested.size} patterns were tested."))
        assertTrue(tested.first(), tested.all { Regex("(NOT )?HELD: .*: earlier part [0-9.]+ % right in \\d+ cases, usual [0-9.]+ %; later part [0-9.]+ % right in \\d+ cases, usual [0-9.]+ %\\..* Chance \\+[0-9.]+, known \\d+ bars after the last corner\\.").matches(it) })
        assertEquals(tried + 103 + tested.size, registry.count("other", "later", later).trials)
        assertEquals(known, f.ok("quant_researcher", "StudyPatterns", named))
        // What is there now became known at a close of the last 16 bars, after its corners.
        val present = known.getValue("now").lines()
        val times = s.candles.map { it.openTimeEpochMs }.toSet()
        assertTrue(present.toString(), present.isNotEmpty())
        for (line in present) {
            val knownAt = Regex("knownAtMs=(\\d+)").find(line)!!.groupValues[1].toLong()
            val corners = Regex("(\\d{13}) at ").findAll(line.substringAfter("corners")).map { it.groupValues[1].toLong() }.toList()
            assertTrue(line, knownAt in now - 16 * hour + 1..now && corners.isNotEmpty() && corners.all { it in times && it < knownAt })
            assertTrue(line.substringBefore(",") + ":" in known.getValue("rules"))
        }
        assertTrue(f.refused("quant_researcher", "StudyPatterns", named - "slippagePct").contains("slippagePct"))
        assertEquals("INSUFFICIENT_DATA", facade(series()).ok("quant_researcher", "StudyPatterns", named)["status"])
        assertEquals("INSUFFICIENT_DATA", facade(series()).ok("quant_researcher", "StudyPatterns")["status"])
        assertTrue(f.refused("quant_researcher", "StudyPatterns", market + ("shapeBars" to "4")).isNotEmpty())
    }

    @Test fun theEventEngineFillsTheSameSignalsWithADelay() {
        val f = facade(series(3_000))
        val known = f.refused("strategy_researcher", "SimulateExecution", market + mapOf("strategyId" to "none", "slippagePct" to "0.02")).substringAfter("Known: ").substringBefore(",").trimEnd('.')
        val run = market + mapOf("strategyId" to known, "slippagePct" to "0.02", "commissionPct" to "0.1", "delayMs" to "0")
        val r = f.ok("strategy_researcher", "SimulateExecution", run)
        assertTrue(r.getValue("eventTrades").toInt() > 0)
        assertTrue(r.getValue("fidelity").startsWith("Fills come from bars"))
        // Without a delay both engines buy at the open of the next bar with the same costs.
        assertEquals("0.000", r.getValue("entries").substringBefore(" ").removePrefix("-"))
        val late = f.ok("strategy_researcher", "SimulateExecution", run + ("delayMs" to "5000"))
        assertNotEquals(r["entries"], late["entries"])
        assertEquals(r["candleNetPct"], late["candleNetPct"])
    }

    @Test fun aResultThatCannotBeCountedIsWithheld() {
        val folder = java.io.File.createTempFile("trials", "dir").also { it.delete(); it.mkdirs() }
        val f = facade(series(7_000)).also { it.toolBackend.trials = { TrialRegistry(folder) { 1L } } }
        assertTrue(f.refused("quant_researcher", "SearchFormulas", market + ("limit" to "20")).contains("withheld"))
        val known = f.refused("quant_researcher", "RunBacktest", market + mapOf("strategyId" to "none", "slippagePct" to "0.02")).substringAfter("Known: ").substringBefore(",").trimEnd('.')
        assertTrue(f.refused("quant_researcher", "RunBacktest", market + mapOf("strategyId" to known, "slippagePct" to "0.02")).contains("withheld"))
    }

    @Test fun aReplayGivesTheStateAfterTheLastClosedBar() {
        val s = series()
        val f = facade(s)
        val known = f.refused("strategy_researcher", "RunReplay", market + mapOf("strategyId" to "none", "slippagePct" to "0.02"))
            .substringAfter("Known: ").substringBefore(",").trimEnd('.')
        val request = market + mapOf("strategyId" to known, "slippagePct" to "0.02", "commissionPct" to "0.1", "bars" to "800")
        val replay = f.ok("strategy_researcher", "RunReplay", request)
        assertEquals("800", replay["bars"])
        assertEquals((s.candles.last().openTimeEpochMs + hour).toString(), replay["asOfMs"])
        val events = replay.getValue("lastEvents")
        assertTrue(events, events == "none" || events.lines().all { it.substringBefore(' ').toLong() <= s.candles.last().openTimeEpochMs })

        // The same bars in the backtest: it closes the open position on the last bar, the replay does not.
        val test = f.ok("strategy_researcher", "RunBacktest", request - "bars" + ("maxBars" to "800"))
        val open = if (replay["openPosition"] == "none") 0 else 1
        assertEquals(test.getValue("trades").toInt(), replay.getValue("closedTrades").toInt() + open)
        assertTrue(f.refused("strategy_researcher", "RunReplay", request - "slippagePct").contains("slippagePct"))
    }

    @Test fun aHypothesisRunsOnlyThroughAConnectedStore() {
        val f = facade(series())
        val request = mapOf("hypothesisId" to "h-1")
        assertTrue(f.refused("quant_researcher", "EvaluateHypothesis", request).contains("No hypothesis store"))

        val file = java.io.File.createTempFile("trials", ".jsonl").apply { delete(); deleteOnExit() }
        var registry = TrialRegistry(file) { 1L }
        val ran = ArrayList<Long>()
        val orchestrator = AutonomousOrchestrator().apply { onTried = { s, _, _ -> ran.add(s.candles.last().openTimeEpochMs) } }
        f.toolBackend.trials = { registry }
        f.toolBackend.hypotheses = StoredHypotheses(orchestrator, { ExecutionCosts(slippagePct = 0.02) }, { 1L })
        assertTrue(f.refused("quant_researcher", "EvaluateHypothesis", request).contains("'h-1'"))
        val list = f.ok("quant_researcher", "EvaluateHypothesis", emptyMap()).getValue("hypotheses").lines()
        assertEquals(orchestrator.hypothesisQueue().size, list.size)
        assertTrue("reading the list runs nothing", ran.isEmpty() && !file.exists())

        // It compares two strategies, so two trials count. The bars after the reserved time stay unread.
        val reserved = start + 1_000 * hour
        f.toolBackend.developmentLimit = { reserved }
        val stop = orchestrator.hypothesisQueue().first { it.templateId == "stop_loss_model_expectancy" }
        val run = mapOf("hypothesisId" to stop.id)
        assertTrue(f.ok("quant_researcher", "EvaluateHypothesis", run).getValue("verdict") in setOf("ACCEPTED", "REJECTED", "INCONCLUSIVE"))
        assertEquals(listOf(reserved - hour), ran)
        val seen = TrialMarket("COIN", "1H", start, start + 1_200 * hour)
        assertEquals(2, registry.count("other", "later", seen).trials)
        f.ok("quant_researcher", "EvaluateHypothesis", run)
        assertEquals("the same run again is no new trial", 2, registry.count("other", "later", seen).trials)
        // This one changes the management of the same strategy, so it counts by itself.
        f.ok("quant_researcher", "EvaluateHypothesis", mapOf("hypothesisId" to orchestrator.hypothesisQueue().first { it.templateId == "position_management_expectancy" }.id))
        assertEquals(3, registry.count("other", "later", seen).trials)

        val runs = ran.size
        file.writeText("damaged")
        registry = TrialRegistry(file) { 1L }
        assertTrue(f.refused("quant_researcher", "EvaluateHypothesis", run).contains("could not be counted"))
        assertEquals("nothing ran", runs, ran.size)
        f.toolBackend.developmentLimit = { null }
        assertTrue(f.refused("quant_researcher", "EvaluateHypothesis", run).contains("Cannot verify"))
    }

    @Test fun aTemplateDraftWaitsForTheOwner() {
        val f = facade(series())
        val input = mapOf("name" to "Slow trend", "indicators" to "ema(200), rsi, my.calm", "rationale" to "Two speeds.", "chartType" to "HOLLOW_CANDLES")
        fun draft(change: Map<String, String> = emptyMap()) = f.ok("chart_intelligence_analyst", "ProposeTemplateDraft", input + change)
        fun no(change: Map<String, String>) = f.refused("chart_intelligence_analyst", "ProposeTemplateDraft", input + change)
        assertTrue(no(emptyMap()).contains("No template drafts"))
        val os = TemplateOsService()
        f.toolBackend.templateDrafts = object : TemplateDrafts {
            override fun base(id: String?) = os.find(id ?: "builtin.clean_price_action")
            override fun open() = os.aiDrafts()
            override fun store(draft: AiTemplateDraft) = os.storeAiDraft(draft)
        }
        val templates = os.allTemplates()
        assertTrue("the formula is not stored", no(emptyMap()).contains("'my.calm'"))
        f.ok("quant_researcher", "SaveFormula", mapOf("name" to "calm", "formula" to "std(close, 20) / mean(close, 20)", "purpose" to "test"))
        val made = draft()
        assertEquals("DRAFT", made["status"])
        assertEquals("KNOWN", draft()["status"])
        val stored = os.aiDrafts().single()
        assertEquals(made["id"], stored.id)
        assertEquals(listOf("ema", "rsi"), stored.template.indicators.take(2).map { it.indicatorId })
        assertEquals(200.0, stored.template.indicators[0].params["period"])
        assertEquals("the default of the indicator", 14.0, stored.template.indicators[1].params["period"])
        assertTrue(stored.template.indicators[2].formula!!.contains("std"))
        assertEquals("no template changed", templates, os.allTemplates())

        assertTrue(no(mapOf("indicators" to "magic(3)")).contains("no indicator 'magic'"))
        assertTrue(no(mapOf("indicators" to "ema(0)")).contains("ema takes period"))
        assertTrue(no(mapOf("indicators" to "ema(20, 3, 4)")).contains("ema takes"))
        assertTrue(no(mapOf("indicators" to "ema(20), ema(20)")).contains("twice"))
        assertTrue(no(mapOf("indicators" to "ema(20); rm -rf")).contains("is no indicator"))
        assertTrue(no(mapOf("baseTemplateId" to "user.nothing")).contains("'user.nothing'"))
        assertEquals("no indicators", draft(mapOf("indicators" to "none"))["indicators"])
        repeat(18) { draft(mapOf("name" to "Draft $it")) }
        assertTrue(no(mapOf("name" to "One more")).contains("20 drafts wait"))
        // The owner makes a template of it; before that nobody can.
        val applied = os.applyAiDraft(stored.id, confirmed = true, nowMs = 5L) as TemplateOutcome.Ok
        assertEquals("Slow trend", applied.value.name)
        assertEquals(templates.size + 1, os.allTemplates().size)
    }

    @Test fun paperOrdersReachOnlyTheSessionOfTheOwner() {
        val f = facade(series())
        val exit = mapOf("positionId" to "p-1")
        assertTrue(f.refused("paper_trading_operator", "RequestPaperExit", exit).contains("No simulated paper session"))
        val asked = ArrayList<String>()
        f.toolBackend.paperOrders = object : PaperOrders {
            override fun exit(positionId: String, reason: String) = "closes $positionId".also { asked.add(it) }
            override fun cancel(orderId: String, reason: String): String = error("No pending simulated entry has the ID '$orderId'.")
        }
        assertEquals("closes p-1", f.ok("paper_trading_operator", "RequestPaperExit", exit)["detail"])
        assertTrue(f.refused("paper_trading_operator", "RequestPaperCancellation", mapOf("orderId" to "o-9")).contains("'o-9'"))
        assertTrue(f.call("quant_researcher", "RequestPaperExit", exit) is ToolResult.Failure)
        assertEquals(listOf("closes p-1"), asked)
    }

    @Test fun templateComparisonReadsOnlyEarlierEvaluations() {
        val f = facade(series())
        assertEquals("NO_EVALUATION", f.ok("strategy_researcher", "CompareTemplates")["status"])
    }
}
