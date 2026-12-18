package com.fot.core.autonomous.execution

import com.fot.core.strategy.backtest.CostModel as LegacyCostModel

/**
 * V5 R01: [ExecutionCosts] is the single canonical cost model. Every other cost type maps onto it.
 *
 * Legacy `core:strategy` [LegacyCostModel] has only commission-per-trade and slippage; spread,
 * per-unit commission, swap and latency map to zero. Fill semantics are identical:
 * the legacy engine charges `2 x commissionPerTrade` per round trip and [ExecutionCosts.commission]
 * charges `commissionPerTrade` per fill (two fills); slippage direction is the same.
 */
fun LegacyCostModel.toExecutionCosts(): ExecutionCosts = ExecutionCosts(
    commissionPerTrade = commissionPerTrade,
    slippagePct = slippagePct,
)
