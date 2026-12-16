package com.fot.core.autonomous

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.paper.PaperDecisionAction
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperOrderState
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.paper.PaperTradingStore
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StrategyDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PaperHardeningTest {
    private fun flatBars(count: Int, volume: Double = 1_000.0): List<Candle> =
        (0 until count).map { P22TestFixtures.candle(it, 100.0, 101.0, 99.0, 100.0, volume = volume) }

    private fun partialCosts(): ExecutionCosts = ExecutionCosts(
        spreadTicks = 0.0,
        tickSize = 0.0001,
        slippagePct = 0.0,
        allowPartialFills = true,
        partialFillVolumeThreshold = 1_000.0,
        maxFillFraction = 1.0,
    )

    private fun engine(
        candles: List<Candle>,
        strategy: StrategyDefinition = P22TestFixtures.simpleStrategy(),
        costs: ExecutionCosts = P22TestFixtures.zeroCosts(),
        riskPolicy: PaperRiskPolicy = PaperRiskPolicy(),
        positionManagement: PositionManagement = PositionManagement(),
        restored: PaperEngineSnapshot? = null,
        onSnapshot: ((PaperEngineSnapshot) -> Unit)? = null,
    ): PaperTradingEngine = PaperTradingEngine(
        strategy = strategy,
        candles = candles,
        symbol = "EURUSD",
        timeframeLabel = "1H",
        timeframe = Timeframe.H1,
        templateId = "builtin.quant_flow",
        templateVersion = "v1",
        initialEquity = 100_000.0,
        costs = costs,
        positionManagement = positionManagement,
        riskPolicy = riskPolicy,
        startIndex = 0,
        feedLabel = "Synthetic demo feed",
        dataIsSynthetic = true,
        restored = restored,
        onSnapshot = onSnapshot,
    )

    private fun partialEntryCandles(exitBar: Candle): List<Candle> = listOf(
        P22TestFixtures.candle(0, 100.0, 101.0, 99.0, 100.0, volume = 1_000.0),
        P22TestFixtures.candle(1, 100.0, 101.0, 99.0, 100.0, volume = 1_000.0),
        P22TestFixtures.candle(2, 100.0, 101.0, 99.0, 100.0, volume = 1_000.0),
        P22TestFixtures.candle(3, 100.0, 101.0, 99.0, 100.0, volume = 1_000.0),
        P22TestFixtures.candle(4, 100.0, 101.0, 99.0, 100.0, volume = 1_000.0),
        P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0, volume = 1_000.0),
        P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0, volume = 500.0),
        P22TestFixtures.candle(7, 106.0, 107.0, 105.0, 106.0, volume = 1_000.0),
        exitBar,
    )

    private fun shared(
        candles: List<Candle>,
        costs: ExecutionCosts,
        positionManagement: PositionManagement = PositionManagement(),
    ) = SharedExecutionEngine(
        strategy = P22TestFixtures.simpleStrategy(),
        candles = candles,
        symbol = "EURUSD",
        timeframeLabel = "1H",
        config = ExecutionConfig(
            initialEquity = 100_000.0,
            costs = costs,
            startIndex = 0,
            warmUpBars = 0,
            positionManagement = positionManagement,
            forceCloseAtEnd = false,
            strategyId = "test.exec.simple",
            strategyVersion = "1.0.0",
        ),
        timeframe = Timeframe.H1,
    ).run()

    @Test fun partial_stop_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel() {
        val candles = partialEntryCandles(P22TestFixtures.candle(8, 106.0, 106.5, 100.0, 101.0, volume = 500.0)) +
            P22TestFixtures.candle(9, 105.0, 106.0, 104.0, 105.5, volume = 1_000.0)
        val costs = partialCosts()
        val e = engine(candles = candles, costs = costs)
        e.runToEnd()

        val closed = e.closedTradesSnapshot()
        assertEquals(1, closed.size)
        val t = closed.first().trade
        assertEquals("STOP_LOSS", t.exitReason)
        assertEquals(9, t.exitIndex)
        assertEquals(105.0, t.exitPrice, 1e-9)
        assertNull("remainder must be closed", e.snapshot().position)
        assertNull(e.snapshot().pendingExit)
        val exitFills = e.fillsSnapshot().filter { it.side == "EXIT" }
        assertEquals(2, exitFills.size)
        assertEquals(8, exitFills[0].barIndex)
        assertEquals(100.7, exitFills[0].price, 1e-9)
        assertEquals(9, exitFills[1].barIndex)
        assertEquals(105.0, exitFills[1].price, 1e-9)

        val sharedResult = shared(candles, costs)
        assertEquals(1, sharedResult.trades.size)
        val st = sharedResult.trades.first()
        assertEquals(st.exitReason, t.exitReason)
        assertEquals(st.exitIndex, t.exitIndex)
        assertEquals(st.exitPrice, t.exitPrice, 1e-9)
        assertEquals(st.quantity, t.quantity, 1e-6)
        assertEquals(st.initialRiskAmount, t.initialRiskAmount, 1e-6)
        assertEquals(st.netPnl, t.netPnl, 1e-6)
        assertEquals(st.rMultiple, t.rMultiple, 1e-9)
    }

    @Test fun partial_target_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel() {
        val candles = partialEntryCandles(P22TestFixtures.candle(8, 106.0, 117.0, 106.0, 116.0, volume = 500.0)) +
            P22TestFixtures.candle(9, 110.0, 111.0, 109.0, 110.5, volume = 1_000.0)
        val costs = partialCosts()
        val e = engine(candles = candles, costs = costs)
        e.runToEnd()

        val closed = e.closedTradesSnapshot()
        assertEquals(1, closed.size)
        val t = closed.first().trade
        assertEquals("TAKE_PROFIT", t.exitReason)
        assertEquals(9, t.exitIndex)
        assertEquals(110.0, t.exitPrice, 1e-9)
        assertNull(e.snapshot().position)
        val exitFills = e.fillsSnapshot().filter { it.side == "EXIT" }
        assertEquals(2, exitFills.size)
        assertEquals(116.6, exitFills[0].price, 1e-9)
        assertEquals(110.0, exitFills[1].price, 1e-9)

        val sharedResult = shared(candles, costs)
        assertEquals(1, sharedResult.trades.size)
        val st = sharedResult.trades.first()
        assertEquals(st.exitReason, t.exitReason)
        assertEquals(st.exitIndex, t.exitIndex)
        assertEquals(st.exitPrice, t.exitPrice, 1e-9)
        assertEquals(st.quantity, t.quantity, 1e-6)
        assertEquals(st.netPnl, t.netPnl, 1e-6)
        assertEquals(st.rMultiple, t.rMultiple, 1e-9)
    }

    @Test fun partial_fill_remainder_uses_bar_open_equity_not_future_bar_close() {
        val original = partialEntryCandles(P22TestFixtures.candle(8, 106.0, 107.0, 105.0, 106.0, volume = 1_000.0))
        val mutated = original.toMutableList().also {
            // Same bar 7 open/high/low, different close. At bar 7 open the engine must not use this close.
            it[7] = P22TestFixtures.candle(7, 106.0, 107.0, 105.0, 105.0, volume = 1_000.0)
        }
        val costs = partialCosts()
        val e1 = engine(candles = original, costs = costs)
        val e2 = engine(candles = mutated, costs = costs)
        repeat(8) {
            assertNotNull(e1.stepNext())
            assertNotNull(e2.stepNext())
        }
        val p1 = e1.snapshot().position
        val p2 = e2.snapshot().position
        assertNotNull(p1)
        assertNotNull(p2)
        assertEquals(p1!!.intendedQty, p1.quantity, 1e-6)
        assertEquals("bar 7 close must not change bar 7 open sizing", p1.quantity, p2!!.quantity, 1e-9)
        assertEquals(PaperOrderState.FILLED, e2.ordersSnapshot().first().state)
        assertEquals(e1.fillsSnapshot().map { it.quantity }, e2.fillsSnapshot().map { it.quantity })
    }

    @Test fun partial_fill_remainder_counts_existing_exposure() {
        val candles = partialEntryCandles(P22TestFixtures.candle(8, 106.0, 117.0, 106.0, 116.0, volume = 1_000.0))
        val e = engine(
            candles = candles,
            costs = partialCosts(),
            riskPolicy = PaperRiskPolicy(maxExposurePct = 25.0, allowWarningEntries = true),
        )
        repeat(7) { assertNotNull(e.stepNext()) } // bars 0..6: 50% entry fill
        val posAfter6 = e.snapshot().position
        assertNotNull(posAfter6)
        val halfQty = posAfter6!!.quantity
        assertNotNull(e.stepNext()) // bar 7: remainder re-check must include existing exposure
        val snap = e.snapshot()
        assertEquals(PaperOrderState.CANCELLED, e.ordersSnapshot().first().state)
        assertEquals("existing exposure must block the add-on", halfQty, snap.position!!.quantity, 1e-9)
        assertEquals(1, e.fillsSnapshot().count { it.side == "ENTRY" })
        assertTrue(e.decisionsSnapshot().last().action == PaperDecisionAction.CANCEL)
        assertEquals(RiskState.BLOCKED, e.decisionsSnapshot().last().riskStatus)
    }

    @Test fun paper_cost_estimates_can_block_an_entry() {
        val expensive = ExecutionCosts(
            spreadTicks = 0.0,
            tickSize = 0.0001,
            slippagePct = 0.0,
            commissionPerTrade = 2_000.0,
        )
        val candles = flatBars(5) + P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0) +
            P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0) +
            P22TestFixtures.candle(7, 106.0, 117.0, 106.0, 116.0)
        val e = engine(candles = candles, costs = expensive)
        e.runToEnd()
        val d = e.decisionsSnapshot().first()
        assertEquals(PaperDecisionAction.AVOID, d.action)
        assertEquals(RiskState.BLOCKED, d.riskStatus)
        assertTrue(d.riskReasons.any { it.contains("COST_RATIO") })
        assertTrue(e.ordersSnapshot().isEmpty())
        assertTrue(e.fillsSnapshot().isEmpty())
    }

    @Test fun restore_rejects_semantically_corrupt_or_mismatched_snapshots() {
        val candles = flatBars(5) + P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0) +
            P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0) +
            P22TestFixtures.candle(7, 106.0, 117.0, 106.0, 116.0)
        val e = engine(candles = candles)
        repeat(6) { assertNotNull(e.stepNext()) } // bars 0..5: pending order, no position
        val pendingSnap = e.snapshot()
        assertNotNull(pendingSnap.pendingEntry)
        assertNotNull(e.stepNext()) // bar 6: position open
        val openSnap = e.snapshot()
        assertNotNull(openSnap.position)

        val corrupt = listOf(
            "template mismatch" to pendingSnap.copy(templateId = "builtin.other"),
            "template version mismatch" to pendingSnap.copy(templateVersion = "v2"),
            "data source mismatch" to pendingSnap.copy(dataIsSynthetic = false),
            "initial equity mismatch" to pendingSnap.copy(account = pendingSnap.account.copy(initialEquity = 50_000.0)),
            "cost model mismatch" to pendingSnap.copy(costs = P22TestFixtures.realisticCosts()),
            "risk policy mismatch" to pendingSnap.copy(riskPolicy = PaperRiskPolicy(maxExposurePct = 500.0)),
            "duplicate decision ids" to pendingSnap.copy(decisions = pendingSnap.decisions + pendingSnap.decisions.first()),
            "counters behind records" to pendingSnap.copy(counters = pendingSnap.counters.copy(decision = 0)),
            "next bar out of range" to pendingSnap.copy(nextBarIndex = 999),
            "non-finite account" to pendingSnap.copy(account = pendingSnap.account.copy(equity = Double.NaN)),
            "invalid open position" to openSnap.copy(position = openSnap.position!!.copy(quantity = -1.0)),
            "zero quantity open position" to openSnap.copy(position = openSnap.position!!.copy(quantity = 0.0)),
            "invalid pending order" to pendingSnap.copy(pendingEntry = pendingSnap.pendingEntry!!.copy(quantity = 0.0)),
            "balance inconsistent with realized pnl" to pendingSnap.copy(account = pendingSnap.account.copy(balance = pendingSnap.account.balance + 1_000.0)),
            "equity inconsistent with balance and unrealized pnl" to openSnap.copy(account = openSnap.account.copy(equity = openSnap.account.equity + 500.0)),
            "high water mark below equity" to openSnap.copy(account = openSnap.account.copy(highWaterMark = openSnap.account.equity - 1.0)),
            "invalid daily start equity" to pendingSnap.copy(account = pendingSnap.account.copy(dailyStartEquity = 0.0)),
            "exposure without open position" to pendingSnap.copy(account = pendingSnap.account.copy(openExposure = 100.0)),
            "open position without exposure" to openSnap.copy(account = openSnap.account.copy(openExposure = 0.0)),
            "exposure inconsistent with open position" to openSnap.copy(account = openSnap.account.copy(openExposure = openSnap.account.openExposure + 1.0)),
        )
        corrupt.forEach { (label, snap) ->
            val restored = engine(candles = candles, restored = snap)
            assertTrue("$label must warn", restored.warnings.any { it.contains("rejected") })
            assertEquals("$label must start fresh", 0, restored.nextBarIndex)
            assertTrue("$label must not restore decisions", restored.decisionsSnapshot().isEmpty())
            assertNull("$label must not restore position", restored.snapshot().position)
        }

        val valid = engine(candles = candles, restored = pendingSnap)
        assertTrue(valid.warnings.isEmpty())
        assertEquals(6, valid.nextBarIndex)
        assertEquals(1, valid.decisionsSnapshot().size)
        assertNotNull(valid.snapshot().pendingEntry)
        assertEquals(PaperRiskPolicy(), valid.snapshot().riskPolicy)
        assertEquals(P22TestFixtures.zeroCosts(), valid.snapshot().costs)
        assertEquals(PositionManagement(), valid.snapshot().positionManagement)

        val validOpen = engine(candles = candles, restored = openSnap)
        assertTrue(validOpen.warnings.isEmpty())
        assertEquals(7, validOpen.nextBarIndex)
        assertNotNull(validOpen.snapshot().position)
        assertEquals(openSnap.account, validOpen.snapshot().account)
    }

    @Test fun restart_preserves_pause_pending_cancel_and_never_duplicates_events() {
        val dir = P22TestFixtures.tempDir("fot-paper-hardening")
        val file = File(dir, "paper_session.json")
        val store = PaperTradingStore(file)
        val candles = flatBars(5) + P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0) +
            P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0) +
            P22TestFixtures.candle(7, 106.0, 117.0, 106.0, 116.0)

        val e1 = engine(candles = candles, onSnapshot = { store.save(it) })
        repeat(6) { assertNotNull(e1.stepNext()) } // bars 0..5
        e1.pause("restart test")
        val loadedPaused = store.load()
        assertNull(loadedPaused.warning)
        assertTrue(loadedPaused.snapshot!!.paused)
        val e2 = engine(candles = candles, restored = loadedPaused.snapshot, onSnapshot = { store.save(it) })
        assertTrue(e2.summary().paused)
        assertNull("paused restored engine must not process bars", e2.stepNext())
        e2.resume()
        assertNotNull(e2.stepNext()) // bar 6 fill
        val afterFill = store.load().snapshot!!
        assertEquals(7, afterFill.nextBarIndex)
        assertEquals(1, afterFill.fills.size)
        assertEquals(1, afterFill.decisions.size)

        val e3 = engine(candles = candles, restored = afterFill, onSnapshot = { store.save(it) })
        assertEquals(7, e3.nextBarIndex)
        assertEquals(1, e3.fillsSnapshot().size)
        e3.runToEnd() // bar 7 target
        val finalSnap = store.load().snapshot!!
        assertEquals(8, finalSnap.nextBarIndex)
        assertEquals(1, finalSnap.closedTrades.size)
        assertEquals(2, finalSnap.fills.size)
        assertEquals(1, finalSnap.decisions.size)
        assertEquals(1, finalSnap.orders.size)
        assertEquals(8, finalSnap.equityCurve.size)
        assertEquals(102_000.0, finalSnap.account.equity, 1e-6)
        assertEquals(1, finalSnap.decisions.map { it.id }.toSet().size)
        assertEquals(1, finalSnap.orders.map { it.id }.toSet().size)
        assertEquals(2, finalSnap.fills.map { it.id }.toSet().size)
        assertEquals(1, finalSnap.closedTrades.map { it.trade.id }.toSet().size)
        assertEquals(1000.0 / 5.3, finalSnap.closedTrades.first().trade.quantity, 1e-6)
        assertEquals(1000.0, finalSnap.closedTrades.first().trade.initialRiskAmount, 1e-6)

        // Reloading the completed session must not process any bar again.
        val e4 = engine(candles = candles, restored = finalSnap, onSnapshot = { store.save(it) })
        assertNull(e4.stepNext())
        assertEquals(1, e4.decisionsSnapshot().size)
        assertEquals(2, e4.fillsSnapshot().size)
        assertEquals(1, e4.closedTradesSnapshot().size)

        // Pending order cancellation survives a restart.
        val e5 = engine(candles = candles, onSnapshot = { store.save(it) })
        repeat(6) { assertNotNull(e5.stepNext()) }
        val pendingSnap = store.load().snapshot!!
        val e6 = engine(candles = candles, restored = pendingSnap, onSnapshot = { store.save(it) })
        val cancelled = e6.cancelPendingEntry("cancel after restart")
        assertNotNull(cancelled)
        assertEquals(PaperOrderState.CANCELLED, cancelled!!.state)
        assertNotNull(e6.stepNext()) // bar 6 must not fill a cancelled order
        assertTrue(e6.fillsSnapshot().isEmpty())
        assertTrue(e6.closedTradesSnapshot().isEmpty())
        assertTrue(e6.decisionsSnapshot().any { it.action == PaperDecisionAction.CANCEL && it.riskPolicyVersion == PaperRiskPolicy.CURRENT_VERSION })
    }

    @Test fun paper_risk_policy_version_is_recorded_and_restored() {
        val candles = flatBars(5) + P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0) +
            P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0) +
            P22TestFixtures.candle(7, 106.0, 117.0, 106.0, 116.0)
        val e = engine(candles = candles)
        e.runToEnd()
        assertTrue(e.decisionsSnapshot().all { it.riskPolicyVersion == PaperRiskPolicy.CURRENT_VERSION })
        assertEquals(PaperRiskPolicy.CURRENT_VERSION, e.snapshot().riskPolicy!!.version)
        assertFalse(e.snapshot().riskPolicy!!.allowWarningEntries)
    }

    @Test fun paper_engine_rejects_unordered_or_invalid_candles_and_invalid_equity() {
        val candles = flatBars(3)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            engine(candles = listOf(candles[1], candles[0], candles[2]))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            engine(candles = listOf(P22TestFixtures.candle(0, 100.0, 99.0, 101.0, 100.0)))
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            PaperTradingEngine(
                strategy = P22TestFixtures.simpleStrategy(),
                candles = candles,
                symbol = "EURUSD",
                timeframeLabel = "1H",
                timeframe = Timeframe.H1,
                initialEquity = Double.POSITIVE_INFINITY,
            )
        }
    }
}
