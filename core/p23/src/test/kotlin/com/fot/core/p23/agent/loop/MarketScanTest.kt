package com.fot.core.p23.agent.loop

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentChart
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.ChartControl
import com.fot.core.p23.agent.ChartLook
import com.fot.core.p23.agent.ChartMarket
import com.fot.core.p23.agent.MarketScan
import com.fot.core.p23.agent.ScanRow
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.ToolCapabilityState
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.agent.factory.ArtifactResult
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** One condition on the last closed bar of several markets: right values, no later bar, and no name that is private. */
class MarketScanTest {
    @get:Rule val folder = TemporaryFolder()
    private val f by lazy { AgentFixtures(folder.root) }
    private val hour = 3_600_000L

    /** Markets whose closes are known. Bar i ends at start + (i + 1) hours. */
    private inner class Markets(val closes: Map<ChartMarket, List<Double>?>) : ChartControl {
        val asked = ArrayList<String>()
        override fun markets() = closes.keys.toList()
        override fun open(market: ChartMarket?, timeframe: Timeframe?, asOfMs: Long?) = AgentChart(f.series)
        override val views = emptyList<String>()
        override fun templates() = emptyList<String>()
        override fun show(look: ChartLook) = error("A scan never touches the chart.")
        override fun bars(market: ChartMarket, timeframe: Timeframe, count: Int, asOfMs: Long): MarketSeries {
            asked += market.key
            val prices = closes.getValue(market) ?: error("Live data is switched off.")
            val bars = prices.mapIndexed { i, close -> f.series.candles.first().copy(openTimeEpochMs = START + i * hour, open = close, high = close + 1, low = close - 1, close = close) }
            return MarketSeries(market.key, timeframe, bars, isSynthetic = market.listed, volumeSemantics = if (market.name.startsWith("Traded")) DatasetVolumeSemantics.EXCHANGE.label else "tick count")
        }
    }

    private fun listed(key: String) = ChartMarket(key, key, "built-in demo prices", listed = true)
    private fun own(key: String, name: String = key) = ChartMarket(key, name, "live")
    private fun scan(markets: Markets, condition: String, asOf: Long = 0, now: Long = START + 300 * hour, next: () -> Unit = {}): List<ScanRow> =
        MarketScan(markets, Timeframe.H1, asOf, now).run(FactorExpression.parse(condition), markets.markets(), next)

    @Test fun theLastClosedBarDecides() {
        val rises = own("RISES")
        val falls = own("FALLS")
        val jumped = own("JUMPED")
        val markets = Markets(mapOf(falls to List(300) { 500.0 - it }, rises to List(300) { 100.0 + it }, jumped to List(300) { if (it < 299) 100.0 - it % 3 else 200.0 }))
        val rows = scan(markets, "close > delay(ts_max(close, 20), 1)")
        assertEquals("a market that began to meet it stands first", listOf("JUMPED", "RISES", "FALLS"), rows.map { it.market.key })
        val (now, long, not) = rows
        assertTrue(now.met && long.met && !not.met)
        assertEquals(1 to 1, now.since to now.often)
        assertEquals("met on every bar since the first window was full", long.known to long.known, long.since to long.often)
        assertEquals(0, not.often)
        assertEquals("the last ${MarketScan.COMPARED} bars that have a value", MarketScan.COMPARED, rows.map { it.known }.distinct().single())
        assertEquals(START + 300 * hour, now.atMs)
        // A bar that still runs says nothing yet.
        val before = scan(markets, "close > delay(ts_max(close, 20), 1)", now = START + 300 * hour - 1).single { it.market == jumped }
        assertFalse(before.met)
        assertEquals(START + 299 * hour, before.atMs)
    }

    @Test fun aReplayHidesLaterBarsEverywhere() {
        val turned = own("TURNED")
        val invented = listed("INVENTED")
        val prices = List(300) { if (it < 200) 100.0 + it else 300.0 - 2 * (it - 200) }
        val markets = Markets(mapOf(turned to prices, invented to prices))
        val then = scan(markets, "close > delay(close, 1)", asOf = START + 200 * hour + 5)
        assertTrue("no market knows what came after the replay", then.all { it.met && it.atMs == START + 200 * hour && it.since == it.often })
        assertTrue(scan(markets, "close > delay(close, 1)").none { it.met })
        assertEquals("No bar had ended by then.", scan(markets, "close > delay(close, 1)", asOf = START + 5).map { it.problem }.distinct().single())
        assertTrue("a market that stopped long ago is named old", scan(markets, "close > 0", now = START + 900 * hour).single { it.market == turned }.old)
        assertFalse("invented prices follow no clock", scan(markets, "close > 0", now = START + 900 * hour).single { it.market == invented }.old)
    }

    @Test fun aMarketWithoutAnAnswerSaysWhyAndTheOthersAreRead() {
        val markets = Markets(mapOf(own("OFF") to null, own("SHORT") to List(10) { 1.0 }, own("EMPTY") to emptyList(), own("TRADED", "Traded coin") to List(300) { 5.0 }, own("OTC") to List(300) { 5.0 }))
        val rows = scan(markets, "min(volume, mean(close, 20)) > 0").associateBy { it.market.key }
        assertTrue(rows.getValue("TRADED").met)
        assertEquals("Live data is switched off.", rows.getValue("OFF").problem)
        assertEquals("There are no bars.", rows.getValue("EMPTY").problem)
        assertTrue(rows.getValue("OTC").problem, "volume" in rows.getValue("OTC").problem && "does not give" in rows.getValue("OTC").problem)
        val short = scan(markets, "mean(close, 20) > 0").single { it.market.key == "SHORT" }
        assertTrue(short.problem, "there are 10" in short.problem && short.value == null && !short.met)
    }

    @Test fun aConditionMustFitOneMarketAtATime() {
        val markets = Markets(mapOf(own("A") to List(300) { 1.0 }))
        for ((condition, why) in listOf("rank(close) > 0" to "several instruments", "ts_max(ts_max(close, 400), 400) > 0" to "reaches back"))
            assertTrue(condition, why in assertFails { scan(markets, condition) })
        assertTrue("nothing was read for it", markets.asked.isEmpty())
        var left = 1
        assertEquals("stop", assertFails { scan(Markets(mapOf(own("A") to List(300) { 1.0 }, own("B") to List(300) { 1.0 })), "close > 0") { if (left-- == 0) error("stop") } })
    }

    private fun assertFails(block: () -> Unit): String = try { block(); throw AssertionError("nothing failed") } catch (e: IllegalStateException) { e.message.orEmpty() }

    private val mixed = mapOf(listed("DEMO") to List(300) { 10.0 }, own("SECRETUSD", "My secret coin") to List(300) { 20.0 }, own("ds-9", "file-of-mine.csv") to List(300) { 1.0 })
    private fun tools(names: Boolean, asOf: Long = 0) = FotAgentTools(f.facade, { f.now }, { false }, chart = { AgentChart(f.series, asOf) }, namesAllowed = { names })
    private fun ToolRun.done(): String { assertTrue(output, ok); return output }

    @Test fun theModelReadsNamesOfTheOwnerOnlyWhenAllowed() {
        val control = Markets(mixed).also { f.facade.toolBackend.chart = it }
        val args = mapOf("condition" to "close > 5")
        val quiet = tools(names = false).run("ScanMarkets", args, ToolCancellation()).done()
        assertTrue(quiet, "DEMO" in quiet && "2 markets of the owner" in quiet)
        for (own in listOf("SECRET", "secret", "ds-9", "file-of-mine")) assertFalse(quiet, own in quiet)
        assertEquals(listOf("DEMO"), control.asked.distinct())
        // The model cannot give itself the permission, and no field of the tool says that there is one.
        val tried = tools(names = false).run("ScanMarkets", args + ("ownNames" to "true") + ("asOfMs" to "5"), ToolCancellation()).done()
        assertEquals(quiet, tried)
        assertEquals(setOf("condition", "barSize", "markets"), tools(names = true).specs().single { it.name == "ScanMarkets" }.fields.map { it.name }.toSet())

        val all = tools(names = true).run("ScanMarkets", args, ToolCancellation()).done()
        assertTrue(all, "SECRETUSD (My secret coin, live): value 1" in all && "ds-9" in all && "leftOut" !in all)
        assertTrue("real prices first", all.indexOf("SECRETUSD") < all.indexOf("DEMO"))
        assertTrue(all, "Built-in markets have invented prices" in all && "what is, not what comes next" in all)
        // A market that the model names already is read, but a name that fits several does not bring out the others.
        assertTrue("SECRETUSD" in tools(names = false).run("ScanMarkets", args + ("markets" to "secretusd"), ToolCancellation()).done())
        val unknown = tools(names = false).run("ScanMarkets", args + ("markets" to "PLATINUM"), ToolCancellation())
        assertTrue(unknown.output, !unknown.ok && "DEMO" in unknown.output && "SECRET" !in unknown.output)
    }

    @Test fun aScanOfAReplayKnowsNothingLater() {
        val rises = List(300) { if (it < 250) 1.0 else 100.0 }
        f.facade.toolBackend.chart = Markets(mapOf(listed("DEMO") to rises))
        val args = mapOf("condition" to "close > 5", "barSize" to "4H")
        assertTrue("met: DEMO" in tools(names = true).run("ScanMarkets", args, ToolCancellation()).done())
        val then = tools(names = true, asOf = START + 100 * hour).run("ScanMarkets", args, ToolCancellation()).done()
        assertTrue(then, "met: none" in then && "barSize: 4H" in then && "asOf: " + FotAgentTools.date(START + 100 * hour) in then)
    }

    @Test fun withoutAChartNoOtherMarketCanBeRead() {
        assertEquals(ToolCapabilityState.NOT_CONFIGURED, f.facade.toolCapabilities().single { it.name == "ScanMarkets" }.state)
        assertTrue(tools(names = true).specs().none { it.name == "ScanMarkets" })
    }

    @Test fun aScanReadsFortyMarketsAtMost() {
        val control = Markets((1..45).associate { listed("M$it") to List(300) { 10.0 } }).also { f.facade.toolBackend.chart = it }
        val out = tools(names = true).run("ScanMarkets", mapOf("condition" to "close > 5"), ToolCancellation()).done()
        assertEquals(MarketScan.MAX_MARKETS, control.asked.size)
        assertTrue(out, "5 more" in out)
    }

    @Test fun aStoredNameCanBeAPartOfAnything() {
        val made = f.facade.artifacts
        fun stored(r: ArtifactResult) = (r as? ArtifactResult.Stored)?.artifact ?: throw AssertionError((r as ArtifactResult.Refused).reason)
        stored(made.saveFormula("calm", "std(close, 20) / mean(close, 20)", "How calm the price is", "owner"))
        stored(made.saveFormula("band", "upper = ts_max(high, 20); lower = ts_min(low, 20)", "The range of 20 bars", "owner"))
        fun same(a: String, b: String) = assertEquals(FactorExpression.parse(b).root, made.names.read(a).root)
        same("my.calm < 0.01", "(std(close, 20) / mean(close, 20)) < 0.01")
        same("(close - my.band.lower) / (my.band.upper - my.band.lower)", "(close - ts_min(low, 20)) / (ts_max(high, 20) - ts_min(low, 20))")
        same("my.calm@1 + ts_max(close, 5)", "std(close, 20) / mean(close, 20) + ts_max(close, 5)")
        val five = FactorLibrary.find("qlib158_ma5")!!.expression.text
        same("qlib158_ma5", five)
        same("qlib158_ma5 < my.calm", "($five) < std(close, 20) / mean(close, 20)")
        assertEquals("my.nothing", Regex("my\\.\\w+").find(assertRefused { made.names.read("my.nothing + 1") })!!.value)
        assertTrue("an indicator has several lines", "one line" in assertRefused { made.names.read("my.band > 1") })

        // What is stored keeps its calculation when a part gets a new version.
        val calm = stored(made.saveFormula("very_calm", "my.calm < delay(my.calm, 20)", "Calmer than 20 bars ago", "owner"))
        assertFalse(calm.formula, "my." in calm.formula)
        stored(made.saveFormula("calm", "std(close, 50) / mean(close, 50)", "How calm the price is", "owner"))
        assertTrue("50" in made.names.read("my.calm").text && "50" !in made.formula("my.very_calm")!!.text)
        assertNull(made.problem)

        val r = f.facade.invokeTool(AgentToolCall("CalculateFactor", "quant_researcher", mapOf("symbol" to "COIN", "timeframe" to "1H", "formula" to "my.calm * 100"), requestedAtMs = f.now), ToolExecutionContext(ToolPermission.entries.toSet(), nowMs = f.now))
        assertTrue("a tool reads the same names", r is ToolResult.Success)
    }

    private fun assertRefused(block: () -> Unit): String = try { block(); throw AssertionError("nothing failed") } catch (e: IllegalArgumentException) { e.message.orEmpty() }

    private companion object { const val START = 1_600_000_000_000L - 1_600_000_000_000L % (24 * 3_600_000L) }
}
