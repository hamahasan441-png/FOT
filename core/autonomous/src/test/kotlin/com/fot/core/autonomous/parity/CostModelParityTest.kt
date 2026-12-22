package com.fot.core.autonomous.parity

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.toExecutionCosts
import com.fot.core.model.Direction
import com.fot.core.strategy.backtest.CostModel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * V5 R01: the legacy core:strategy [CostModel] maps onto the canonical [ExecutionCosts] with
 * identical fills and round-trip commission. The legacy arithmetic is copied verbatim from
 * `BacktestEngine` (commit b61b08d).
 */
class CostModelParityTest {
    private val models = listOf(CostModel(), CostModel(0.0, 0.0), CostModel(2.5, 0.0), CostModel(0.0, 0.15), CostModel(7.0, 0.05))
    private val prices = listOf(0.0001, 1.0835, 100.0, 2_345.67, 64_000.0)

    @Test
    fun fillsMatchLegacyEngineExactly() {
        var cases = 0
        for (m in models) {
            val canonical = m.toExecutionCosts()
            for (price in prices) for (dir in listOf(Direction.LONG, Direction.SHORT)) for (isEntry in listOf(true, false)) {
                assertEquals("$m $price $dir entry=$isEntry", legacyFill(m, price, dir, isEntry), canonical.fillPrice(price, dir, isEntry), 0.0)
                cases++
            }
        }
        assertEquals(models.size * prices.size * 4, cases)
    }

    @Test
    fun roundTripCommissionMatchesLegacyEngine() {
        for (m in models) for (qty in listOf(0.0, 1.0, 12.5, 1_000.0)) {
            val canonical = m.toExecutionCosts()
            assertEquals(2.0 * m.commissionPerTrade, canonical.commission(qty, 100.0) * 2.0, 0.0)
        }
    }

    @Test
    fun unmappedCanonicalFieldsAreZero() {
        val c = CostModel(3.0, 0.1).toExecutionCosts()
        assertEquals(0.0, c.spreadTicks, 0.0)
        assertEquals(0.0, c.commissionPerUnit, 0.0)
        assertEquals(0.0, c.swapPerBar, 0.0)
        assertEquals(0.0, c.commissionPct, 0.0)
        assertEquals(0, c.latencyBars)
    }

    /** Verbatim pre-R01 legacy `BacktestEngine.fillPrice`. */
    private fun legacyFill(m: CostModel, raw: Double, direction: Direction, isEntry: Boolean): Double {
        val slippageRate = m.slippagePct / 100.0
        val paysHigher = (direction == Direction.LONG && isEntry) || (direction == Direction.SHORT && !isEntry)
        return if (paysHigher) raw * (1.0 + slippageRate) else raw * (1.0 - slippageRate)
    }
}
