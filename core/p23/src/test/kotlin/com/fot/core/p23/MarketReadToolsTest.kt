package com.fot.core.p23

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.observer.StructureAnalyzer
import com.fot.core.autonomous.stats.TrialMarket
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCall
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
        f.toolBackend.evaluateHypothesis = { error("No stored hypothesis has the ID '$it'.") }
        assertTrue(f.refused("quant_researcher", "EvaluateHypothesis", request).contains("'h-1'"))
    }

    @Test fun templateComparisonReadsOnlyEarlierEvaluations() {
        val f = facade(series())
        assertEquals("NO_EVALUATION", f.ok("strategy_researcher", "CompareTemplates")["status"])
    }
}
