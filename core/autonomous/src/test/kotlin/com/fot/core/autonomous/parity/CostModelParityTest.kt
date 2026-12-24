package com.fot.core.autonomous.parity

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.Direction
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * V5 R01: [ExecutionCosts] with a commission and slippage only gives the fills and the round-trip
 * commission of the first backtest engine, which is gone. Its arithmetic is copied verbatim (commit b61b08d).
 */
class CostModelParityTest {
    private val models = listOf(ExecutionCosts(), costs(0.0, 0.0), costs(2.5, 0.0), costs(0.0, 0.15), costs(7.0, 0.05))
    private val prices = listOf(0.0001, 1.0835, 100.0, 2_345.67, 64_000.0)

    private fun costs(commissionPerTrade: Double, slippagePct: Double) = ExecutionCosts(commissionPerTrade = commissionPerTrade, slippagePct = slippagePct)

    @Test
    fun fillsMatchLegacyEngineExactly() {
        assertEquals("the default slippage of the first engine", 0.02, ExecutionCosts().slippagePct, 0.0)
        var cases = 0
        for (m in models) for (price in prices) for (dir in listOf(Direction.LONG, Direction.SHORT)) for (isEntry in listOf(true, false)) {
            assertEquals("$m $price $dir entry=$isEntry", legacyFill(m.slippagePct, price, dir, isEntry), m.fillPrice(price, dir, isEntry), 0.0)
            cases++
        }
        assertEquals(models.size * prices.size * 4, cases)
    }

    @Test
    fun roundTripCommissionMatchesLegacyEngine() {
        for (m in models) for (qty in listOf(0.0, 1.0, 12.5, 1_000.0)) {
            assertEquals(2.0 * m.commissionPerTrade, m.commission(qty, 100.0) * 2.0, 0.0)
        }
    }

    @Test
    fun costsThatAreNotGivenAreZero() {
        val c = costs(3.0, 0.1)
        assertEquals(0.0, c.spreadTicks, 0.0)
        assertEquals(0.0, c.commissionPerUnit, 0.0)
        assertEquals(0.0, c.swapPerBar, 0.0)
        assertEquals(0.0, c.commissionPct, 0.0)
        assertEquals(0, c.latencyBars)
    }

    /** Verbatim pre-R01 legacy `BacktestEngine.fillPrice`. */
    private fun legacyFill(slippagePct: Double, raw: Double, direction: Direction, isEntry: Boolean): Double {
        val slippageRate = slippagePct / 100.0
        val paysHigher = (direction == Direction.LONG && isEntry) || (direction == Direction.SHORT && !isEntry)
        return if (paysHigher) raw * (1.0 + slippageRate) else raw * (1.0 - slippageRate)
    }
}
