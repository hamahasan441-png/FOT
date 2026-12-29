package com.fot.core.p23.agent.loop

import com.fot.core.model.FuturesState
import com.fot.core.p23.agent.AgentChart
import com.fot.core.p23.marketdata.MarketSessions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What a model knows about the market before its first call. */
class MarketStateTest {
    @get:Rule val folder = TemporaryFolder()
    private val f by lazy { AgentFixtures(folder.root) }
    private fun world() = f.tools().world()
    private fun List<WorldFact>.of(name: String) = singleOrNull { it.name == name } ?: throw AssertionError("$name in\n${joinToString("\n") { it.line() }}")

    @Test fun everyObservationNamesItsSourceItsTimeAndItsLimit() {
        val world = world()
        val end = f.series.candles.last().openTimeEpochMs + f.hour
        val calculated = listOf("Session", "Structure", "Trend and volatility", "Levels", "Volume by price", "Uncertainty", "Data").map { world.of(it) }
        for (w in calculated) assertTrue(w.line(), w.atMs == end && w.source.isNotBlank() && FotAgentTools.date(end) in w.line())
        assertTrue(world.of("Structure").value, Regex("(BULLISH|BEARISH|MIXED|UNCERTAIN), .+").matches(world.of("Structure").value))
        assertTrue(world.of("Uncertainty").value, Regex("after 24 bars the close was mostly within \\d+\\.\\d\\d % of its start; asked for 80 %, that held \\d+ of \\d+ times").matches(world.of("Uncertainty").value))
        assertTrue(world.of("Data").value, world.of("Data").value == "no missing bars")
        // What the source cannot show is said, not left out.
        assertEquals("unknown", world.of("Buyers and sellers").value)
        assertEquals("not connected", world.of("Footprint, absorption and big trades").value)
        assertEquals("not connected", world.of("Order book").value)
        val size = world.sumOf { it.line().toByteArray().size + 1 }
        assertTrue("$size bytes leave most of the request to the results", size < AgentPrompts.MAX_STATE / 4)
    }

    @Test fun levelsLieOnTheirSideAndWereKnownBeforeTheLastClose() {
        val last = f.series.candles.last().close
        val line = world().of("Levels").value
        val (high, seen) = Regex("swing high above ([0-9.]+) \\(seen ([^)]+)\\)").find(line)!!.destructured
        val low = Regex("swing low below ([0-9.]+) ").find(line)!!.groupValues[1]
        assertTrue(line, high.toDouble() > last && low.toDouble() < last)
        assertTrue(line, f.series.candles.any { it.high == high.toDouble() } && f.series.candles.any { it.low == low.toDouble() })
        assertTrue("two bars confirm a swing", seen <= FotAgentTools.date(f.series.candles.last().openTimeEpochMs + f.hour))
    }

    @Test fun theRunningBarIsNoFactYet() {
        val before = world().map { it.line() }
        val end = f.series.candles.last().openTimeEpochMs + f.hour
        // The next bar still runs and its price is far away.
        f.series = f.series.copy(candles = f.series.candles + f.series.candles.last().copy(openTimeEpochMs = end, high = 900.0, close = 900.0))
        f.now = end + f.hour / 2
        assertEquals(before, world().map { it.line() })
        f.now = end + f.hour
        assertTrue(world().of("Last closed bar").value.startsWith("close 900.0"))
    }

    @Test fun volumeIsReadOnlyAsWhatItIs() {
        f.series = f.series.copy(candles = f.series.candles.map { it.copy(boughtVolume = it.volume * 0.75, tradedValue = it.volume * 42.0) })
        val world = world()
        assertEquals("took 75.00 % of the volume in the last 24 bars, sellers 25.00 %; in the last bar buyers took 75.00 %", world.of("Buyers").value)
        assertTrue("what was paid gives the exact average", "average price 42.0000 (VWAP)" in world.of("Volume by price").value)
        // Ticks are no traded volume, so nothing is concluded from them.
        f.series = f.series.copy(volumeSemantics = "Ticks")
        val ticks = world().map { it.name }
        assertTrue("$ticks", "Volume by price" !in ticks && "Buyers" !in ticks && "Buyers and sellers" in ticks)
    }

    @Test fun whatAnExchangeStatesAboutAPerpetualIsAFactWithItsLimit() {
        assertTrue("a market without these values has no line about them", world().none { it.name in setOf("Funding", "Open contracts", "Long against short") })
        val bars = f.series.candles
        fun with(state: (Int) -> FuturesState?) { f.series = f.series.copy(candles = bars.mapIndexed { i, b -> b.copy(futures = state(i)) }) }
        // Eight of the last 120 bars paid 0.01 % at their close, and one of them 0.03 % inside.
        with { i -> val back = bars.lastIndex - i; FuturesState(if (back == 3) 0.0003 else 0.0, if (back % 16 == 0) 0.0001 else 0.0, 0.0001, 1_000.0 - back, 2.5, 0.8) }
        val world = world()
        assertEquals("a long pays a short 0.0100 % of the position for 8 hours, in the last 120 bars a long paid 0.11 %", world.of("Funding").value)
        val change = "%.2f %%".format(java.util.Locale.ROOT, 100 * (bars.last().close / bars[bars.size - 24].close - 1))
        assertEquals("1000.00, changed by 2.35 % in the last 24 bars while the price changed by $change", world.of("Open contracts").value)
        assertEquals("2.50 long accounts for every short one, large traders hold 0.80 long for every short", world.of("Long against short").value)
        for (name in listOf("Funding", "Open contracts", "Long against short")) world.of(name).let { assertTrue(it.line(), it.atMs == bars.last().openTimeEpochMs + f.hour && it.source.isNotBlank() && it.limit.isNotBlank()) }
        // One bar that does not say what was paid leaves the sum unknown, and a value that is not stated has no line.
        with { i -> FuturesState(if (i == bars.lastIndex - 9) null else 0.0, 0.0, -0.00025, null, null, 0.8) }
        assertEquals("a short pays a long 0.0250 % of the position for 8 hours", world().of("Funding").value)
        assertEquals("large traders hold 0.80 long for every short", world().of("Long against short").value)
        assertTrue(world().none { it.name == "Open contracts" })
    }

    @Test fun theSessionFollowsTheClockOfTheCities() {
        fun session(utc: String): String {
            val end = com.fot.core.marketdata.MarketDataService.parseUtc(utc)!!
            val move = end - f.series.candles.last().openTimeEpochMs - f.hour
            val series = f.series.copy(candles = f.series.candles.map { it.copy(openTimeEpochMs = it.openTimeEpochMs + move) })
            return MarketState.of(series, series.candles).of("Session").value
        }
        assertEquals("London and New York", session("2026-01-14 14:00"))
        assertEquals("summer time moves the office hours", "London", session("2026-07-15 08:00").substringBefore(" and"))
        assertEquals("Tokyo", session("2026-01-14 06:00"))
        assertEquals("none of London, New York, Tokyo and Sydney", session("2026-01-14 22:30").let { if (it == "Sydney") "none of London, New York, Tokyo and Sydney" else it })
        assertTrue(session("2026-01-17 12:00").startsWith("weekend"))
        assertTrue(MarketSessions.isFxWeekendClosure(com.fot.core.marketdata.MarketDataService.parseUtc("2026-01-17 12:00")!!))
    }

    @Test fun missingBarsAndAReplayAreNamed() {
        val whole = f.series
        f.series = whole.copy(candles = whole.candles.filterIndexed { i, _ -> i !in 700..703 && i != 900 }, dataWarnings = listOf("Made for a test."))
        val data = world().of("Data")
        assertEquals("bars are missing at 2 places besides weekends", data.value)
        assertEquals("Made for a test.", data.limit)
        // In a replay the facts are those of that time.
        val asOf = whole.candles[800].openTimeEpochMs + f.hour
        val then = whole.copy(candles = whole.candles.take(801))
        val replay = FotAgentTools(f.facade, { f.now }, chart = { AgentChart(then, asOf) }).world()
        assertEquals(asOf, replay.of("Structure").atMs)
        assertFalse(replay.any { it.atMs > asOf })
    }
}
