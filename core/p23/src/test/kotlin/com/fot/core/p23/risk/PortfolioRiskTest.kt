package com.fot.core.p23.risk

import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

class PortfolioRiskTest {
    private val day = 86_400_000L

    private fun bars(returns: List<Double>, firstDay: Int = 0): List<Candle> {
        var price = 100.0
        return (listOf(0.0) + returns).mapIndexed { i, r -> price *= 1 + r; Candle((firstDay + i) * day, price, price, price, price, 1.0) }
    }
    private fun moves(seed: Long, n: Int = 90, size: Double = 0.02) = Random(seed).let { g -> List(n) { size * g.nextGaussian() } }
    private fun known(vararg h: Holding, held: Boolean = false) = (PortfolioRisk.read(h.toList(), held) as PortfolioAnswer.Known).reading
    private fun refused(vararg h: Holding) = (PortfolioRisk.read(h.toList(), false) as PortfolioAnswer.None).reason

    @Test fun theSameMarketTwiceIsOneRisk() {
        val a = bars(moves(1))
        val r = known(Holding("A", 0.5, a), Holding("B", 0.5, a))
        assertEquals(1.0, r.bets, 1e-9)
        assertEquals(1.0, r.closest.third, 1e-9)
        assertEquals("half of each is as risky as one alone", r.holdings[0].volatility, r.volatility, 1e-12)
        assertEquals(r.volatility / sqrt(2.0), r.unrelated, 1e-12)
        r.holdings.forEach { assertEquals(0.5, it.riskShare, 1e-9) }
    }

    @Test fun theValuesFollowFromTheReturnsOfThePortfolio() {
        val a = moves(2); val b = moves(3, size = 0.05).mapIndexed { i, x -> x + 0.4 * a[i] }; val c = moves(4, size = 0.01)
        val r = known(Holding("A", 0.5, bars(a)), Holding("B", -0.2, bars(b)), Holding("C", 0.3, bars(c)))
        val total = a.indices.map { 0.5 * a[it] - 0.2 * b[it] + 0.3 * c[it] }
        val mean = total.average()
        assertEquals(sqrt(total.sumOf { (it - mean) * (it - mean) } / 89), r.volatility, 1e-10)
        assertEquals(total.min(), r.worstDay, 1e-10)
        assertEquals(1.0, r.holdings.sumOf { it.riskShare }, 1e-9)
        assertEquals("the amount stays the same", 1.0, r.holdings.sumOf { abs(it.evenWeight) }, 1e-9)
        val own = r.holdings.map { abs(it.evenWeight) * it.volatility }
        assertEquals("an even amount gives the same risk of its own", own.min(), own.max(), 1e-12)
        assertTrue("a short stays a short", r.holdings.single { it.symbol == "B" }.evenWeight < 0)
        assertEquals(90, r.days)
        assertEquals(90 * day, r.lastDayMs)
    }

    @Test fun oppositePositionsOffsetEachOther() {
        val a = moves(5); val b = moves(6, size = 0.004).mapIndexed { i, x -> x + a[i] }
        val r = known(Holding("A", 0.5, bars(a)), Holding("B", -0.5, bars(b)), held = true)
        assertTrue(r.held)
        assertTrue("${r.volatility} ${r.unrelated}", r.volatility < 0.3 * r.unrelated)
        assertEquals("never more than there are", 2.0, r.bets, 0.0)
        assertTrue("completely", "offset each other" in refused(Holding("A", 0.5, bars(a)), Holding("B", -0.5, bars(a))))
    }

    @Test fun onlyDaysThatAllMarketsHaveCount() {
        val a = bars(moves(7, 200)); val b = bars(moves(8, 80), firstDay = 120)
        val r = known(Holding("A", 0.5, a), Holding("B", 0.5, b.filterIndexed { i, _ -> i != 40 }))
        assertEquals(79, r.days)
        assertEquals(200 * day, r.lastDayMs)
        assertTrue("B has the fewest" in refused(Holding("A", 0.5, a), Holding("B", 0.5, b.takeLast(60))))
        assertTrue("0 days in common" in refused(Holding("A", 0.5, a), Holding("B", 0.5, bars(moves(9), firstDay = 900))))
        // Weekly bars of two markets are no days.
        assertTrue("too far apart" in refused(Holding("A", 0.5, a.map { it.copy(openTimeEpochMs = it.openTimeEpochMs * 7) }), Holding("B", 0.5, a.map { it.copy(openTimeEpochMs = it.openTimeEpochMs * 7) })))
    }

    @Test fun laterDaysAndTheOrderChangeNothing() {
        val a = bars(moves(10, 140)); val b = bars(moves(11, 140))
        val early = known(Holding("A", 0.7, a.take(100)), Holding("B", 0.3, b.take(100)))
        val same = known(Holding("B", 0.3, b.take(100)), Holding("A", 0.7, a.take(100)))
        assertEquals(early.volatility, same.volatility, 1e-15)
        assertEquals(early.holdings.map { it.symbol }, same.holdings.map { it.symbol })
        assertEquals(99 * day, early.lastDayMs)
    }

    @Test fun whatCannotBeMeasuredIsRefused() {
        val a = bars(moves(12)); val still = bars(List(90) { 0.0 })
        assertTrue("two different markets" in refused(Holding("A", 1.0, a)))
        assertTrue("two sessions on one market are one", "two different markets" in refused(Holding("A", 0.5, a), Holding("A", 0.5, a)))
        assertTrue("a closed position does not count", "two different markets" in refused(Holding("A", 0.5, a), Holding("B", 0.0, bars(moves(13)))))
        assertTrue("STILL did not move" in refused(Holding("A", 0.5, a), Holding("STILL", 0.5, still)))
        assertTrue("two different markets" in refused())
    }
}
