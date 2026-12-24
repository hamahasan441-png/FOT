package com.fot.core.p23.quant.scenario

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Timeframe
import com.fot.core.p23.P23Facade
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.loop.FotAgentTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tool as Master AI calls it, on a live market of which the chart holds 500 bars. */
class ForecastToolTest {
    private val bars = walk(4_000, 33, 1_700_000_000_000L / HOUR * HOUR)
    private var count = 3_000
    private var delay = 0L
    private val now get() = bars[count].openTimeEpochMs + delay
    private val facade = P23Facade(filesDir = null, nowMs = { now }).also { f ->
        f.toolBackend.currentSeries = { MarketSeries("COINUSDT", Timeframe.H1, bars.subList(count - 500, count), feedId = "live", isSynthetic = false) }
        f.toolBackend.history = { s, n -> bars.filter { it.openTimeEpochMs <= s.candles.last().openTimeEpochMs }.takeLast(n) }
    }
    private val tools = FotAgentTools(facade, { now })
    private fun ask(vararg args: Pair<String, String>) = tools.run("ForecastScenarios", mapOf(*args), ToolCancellation())

    @Test
    fun masterAiReadsTheScenariosAndIsJudgedByLaterBars() {
        val first = ask("ahead" to "12", "upChance" to "60", "downChance" to "10", "reason" to "a swing low was taken")
        assertTrue(first.output, first.ok)
        for (word in listOf("chances: up first", "usualChances: up first", "Confirmed when the price reaches", "Wrong as soon as", "yourEstimate: RECORDED", "no trade signal")) assertTrue(word, word in first.output)
        assertTrue("nothing is judged yet", tools.world().none { it.name == "Record of filed forecasts" })
        count += 12
        assertEquals(2, facade.scenarios.ledger.settle("COINUSDT", "1H", "live", bars.take(count)))
        val fact = tools.world().single { it.name == "Record of filed forecasts" }.value
        assertTrue(fact, "FOT: 1 judged" in fact && "Master AI: 1 judged" in fact && "too few to judge" in fact)
    }

    @Test
    fun aWrongOrLateEstimateIsNotTaken() {
        assertFalse(ask("ahead" to "12", "upChance" to "60").ok)
        assertFalse(ask("ahead" to "12", "upChance" to "60", "downChance" to "60").ok)
        assertFalse(ask("ahead" to "1").ok)
        assertTrue(facade.scenarios.ledger.all().none { it.author != ForecastLedger.FOT })
        delay = HOUR / 2
        val late = ask("ahead" to "12", "upChance" to "60", "downChance" to "10")
        assertTrue(late.output, late.ok && "yourEstimate: NOT_RECORDED: too much of the running bar" in late.output)
    }
}
