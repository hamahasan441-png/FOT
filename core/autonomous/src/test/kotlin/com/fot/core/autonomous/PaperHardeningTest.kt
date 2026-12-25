package com.fot.core.autonomous

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.paper.PaperDecisionAction
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperOrderState
import com.fot.core.autonomous.paper.PaperPendingExit
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.paper.PaperTradingStore
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
        onSnapshot: ((PaperEngineSnapshot) -> Boolean)? = null,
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

    @Test fun partial_fill_remainder_within_total_exposure_fills_and_matches_shared_kernel() {
        val candles = partialEntryCandles(P22TestFixtures.candle(8, 106.0, 117.0, 106.0, 116.0, volume = 1_000.0))
        val costs = partialCosts()
        val e = engine(
            candles = candles,
            costs = costs,
            riskPolicy = PaperRiskPolicy(maxExposurePct = 25.0, allowWarningEntries = true),
        )
        repeat(7) { assertNotNull(e.stepNext()) } // bars 0..6: 50% entry fill (10% exposure)
        val posAfter6 = e.snapshot().position
        assertNotNull(posAfter6)
        val halfQty = posAfter6!!.quantity
        assertNotNull(e.stepNext()) // bar 7: total 20% exposure is inside the 25% limit
        val snapAfter7 = e.snapshot()
        assertEquals(PaperOrderState.FILLED, e.ordersSnapshot().first().state)
        assertEquals(snapAfter7.position!!.intendedQty, snapAfter7.position!!.quantity, 1e-6)
        assertTrue(snapAfter7.position!!.quantity > halfQty)
        assertEquals(2, e.fillsSnapshot().count { it.side == "ENTRY" })
        assertFalse(e.decisionsSnapshot().any { it.action == PaperDecisionAction.CANCEL })
        e.runToEnd()

        val sharedResult = shared(candles, costs)
        assertEquals(1, sharedResult.trades.size)
        val st = sharedResult.trades.first()
        val t = e.closedTradesSnapshot().single().trade
        assertEquals(st.exitReason, t.exitReason)
        assertEquals(st.exitIndex, t.exitIndex)
        assertEquals(st.exitPrice, t.exitPrice, 1e-9)
        assertEquals(st.quantity, t.quantity, 1e-6)
        assertEquals(st.initialRiskAmount, t.initialRiskAmount, 1e-6)
        assertEquals(st.netPnl, t.netPnl, 1e-6)
        assertEquals(st.rMultiple, t.rMultiple, 1e-9)
    }

    @Test fun partial_fill_remainder_blocked_when_total_exposure_exceeds_limit() {
        val candles = partialEntryCandles(P22TestFixtures.candle(8, 106.0, 117.0, 106.0, 116.0, volume = 1_000.0))
        val costs = partialCosts()
        val source = engine(candles = candles, costs = costs)
        repeat(7) { assertNotNull(source.stepNext()) }
        val base = source.snapshot()
        val halfQty = base.position!!.quantity
        // Establish the partial-fill snapshot, then restore under a tighter custom legacy policy (15% limit).
        val policy = PaperRiskPolicy(maxExposurePct = 15.0, allowWarningEntries = true, version = PaperRiskPolicy.LEGACY_VERSION)
        val e = engine(
            candles = candles,
            costs = costs,
            riskPolicy = PaperRiskPolicy.migrate(policy).policy,
            restored = base.copy(riskPolicy = policy),
        )
        assertNotNull(e.stepNext())
        val snap = e.snapshot()
        assertEquals(PaperOrderState.CANCELLED, e.ordersSnapshot().first().state)
        assertEquals("total 20% exposure must exceed the 15% limit", halfQty, snap.position!!.quantity, 1e-9)
        assertEquals(1, e.fillsSnapshot().count { it.side == "ENTRY" })
        assertEquals(PaperDecisionAction.CANCEL, e.decisionsSnapshot().last().action)
        assertEquals(RiskState.BLOCKED, e.decisionsSnapshot().last().riskStatus)
        assertTrue(e.decisionsSnapshot().last().riskReasons.any { it.contains("MAX_EXPOSURE") })
    }

    @Test fun partial_fill_remainder_warning_respects_allow_warning_entries() {
        val candles = partialEntryCandles(P22TestFixtures.candle(8, 106.0, 117.0, 106.0, 116.0, volume = 1_000.0))
        val costs = partialCosts()
        val source = engine(candles = candles, costs = costs)
        repeat(7) { assertNotNull(source.stepNext()) }
        val base = source.snapshot()
        // Total 20% exposure against a 22% limit: above 80% of the limit -> WARNING, not BLOCKED.
        val strictPolicy = PaperRiskPolicy(maxExposurePct = 22.0, allowWarningEntries = false, version = PaperRiskPolicy.LEGACY_VERSION)
        val strict = engine(
            candles = candles,
            costs = costs,
            riskPolicy = PaperRiskPolicy.migrate(strictPolicy).policy,
            restored = base.copy(riskPolicy = strictPolicy),
        )
        assertNotNull(strict.stepNext())
        assertEquals(PaperOrderState.CANCELLED, strict.ordersSnapshot().first().state)
        assertEquals(RiskState.WARNING, strict.decisionsSnapshot().last().riskStatus)
        assertTrue(strict.decisionsSnapshot().last().riskReasons.any { it.contains("WARNING") })
        assertEquals(1, strict.fillsSnapshot().count { it.side == "ENTRY" })

        val permissivePolicy = PaperRiskPolicy(maxExposurePct = 22.0, allowWarningEntries = true, version = PaperRiskPolicy.LEGACY_VERSION)
        val permissive = engine(
            candles = candles,
            costs = costs,
            riskPolicy = PaperRiskPolicy.migrate(permissivePolicy).policy,
            restored = base.copy(riskPolicy = permissivePolicy),
        )
        assertNotNull(permissive.stepNext())
        assertEquals(PaperOrderState.FILLED, permissive.ordersSnapshot().first().state)
        assertEquals(2, permissive.fillsSnapshot().count { it.side == "ENTRY" })
    }

    @Test fun legacy_default_policy_snapshot_migrates_to_100_and_preserves_history() {
        val candles = flatBars(5) + P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0) +
            P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0) +
            P22TestFixtures.candle(7, 106.0, 117.0, 106.0, 116.0)
        val e = engine(candles = candles)
        repeat(7) { assertNotNull(e.stepNext()) }
        val openSnap = e.snapshot()
        assertNotNull(openSnap.position)
        val legacy = openSnap.copy(
            riskPolicy = PaperRiskPolicy(maxExposurePct = 1_000.0, version = PaperRiskPolicy.LEGACY_VERSION),
        )
        val restored = engine(candles = candles, restored = legacy)
        assertTrue(restored.warnings.isEmpty())
        assertEquals(PaperRiskPolicy.CURRENT_VERSION, restored.riskPolicy.version)
        assertEquals(100.0, restored.riskPolicy.maxExposurePct, 1e-9)
        assertEquals(PaperRiskPolicy.CURRENT_VERSION, restored.snapshot().riskPolicy!!.version)
        assertEquals(openSnap.nextBarIndex, restored.nextBarIndex)
        assertEquals(openSnap.decisions, restored.decisionsSnapshot())
        assertEquals(openSnap.position, restored.snapshot().position)
        assertEquals(openSnap.orders, restored.ordersSnapshot())
        assertEquals(openSnap.fills, restored.fillsSnapshot())
        assertEquals(openSnap.journal, restored.journalSnapshot())
        assertEquals(openSnap.equityCurve, restored.equityCurveSnapshot())
        val migration = restored.auditSnapshot().last { it.category == "MIGRATION" }
        assertTrue(migration.message.contains("1000.0% -> 100.0%"))
    }

    @Test fun custom_legacy_policy_is_preserved_and_audited() {
        val candles = flatBars(5) + P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0) +
            P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0) +
            P22TestFixtures.candle(7, 106.0, 117.0, 106.0, 116.0)
        val e = engine(candles = candles)
        repeat(7) { assertNotNull(e.stepNext()) }
        val legacyPolicy = PaperRiskPolicy(maxExposurePct = 500.0, version = PaperRiskPolicy.LEGACY_VERSION)
        val migrated = PaperRiskPolicy.migrate(legacyPolicy).policy
        val restored = engine(
            candles = candles,
            riskPolicy = migrated,
            restored = e.snapshot().copy(riskPolicy = legacyPolicy),
        )
        assertTrue(restored.warnings.isEmpty())
        assertEquals(500.0, restored.riskPolicy.maxExposurePct, 1e-9)
        assertEquals(PaperRiskPolicy.CURRENT_VERSION, restored.riskPolicy.version)
        val migration = restored.auditSnapshot().last { it.category == "MIGRATION" }
        assertTrue(migration.message.contains("custom thresholds preserved"))
        assertEquals(e.snapshot().position, restored.snapshot().position)
    }

    @Test fun restored_session_above_policy_warns_preserves_position_and_blocks_pending_remainder() {
        val candles = partialEntryCandles(P22TestFixtures.candle(8, 106.0, 107.0, 105.0, 106.0, volume = 1_000.0)).toMutableList()
        candles[7] = P22TestFixtures.candle(7, 106.0, 106.5, 105.8, 106.0, volume = 1_000.0)
        val costs = partialCosts()
        val e = engine(candles = candles, costs = costs)
        repeat(7) { assertNotNull(e.stepNext()) }
        val base = e.snapshot()
        val pos = base.position!!
        val order = base.pendingEntry!!
        val factor = 12.0
        val scaledPos = pos.copy(
            quantity = pos.quantity * factor,
            intendedQty = pos.intendedQty * factor,
            remainingUnfilled = pos.remainingUnfilled * factor,
            riskPerUnit = 0.5,
            currentStop = 105.5,
            plannedRiskAmount = pos.quantity * factor * 0.5,
        )
        val scaledOrder = order.copy(
            state = PaperOrderState.PARTIALLY_FILLED,
            quantity = scaledPos.intendedQty,
            filledQuantity = scaledPos.quantity,
        )
        val scaledExposure = scaledPos.quantity * candles[6].close
        val legacy = base.copy(
            riskPolicy = PaperRiskPolicy(maxExposurePct = 1_000.0, version = PaperRiskPolicy.LEGACY_VERSION),
            position = scaledPos,
            pendingEntry = scaledOrder,
            account = base.account.copy(openExposure = scaledExposure),
        )
        val restored = engine(candles = candles, costs = costs, restored = legacy)
        assertTrue(restored.warnings.any { it.contains("exceeds paper risk limit", ignoreCase = true) })
        assertEquals(scaledPos.quantity, restored.snapshot().position!!.quantity, 1e-9)
        assertEquals(base.decisions, restored.decisionsSnapshot())
        assertNotNull(restored.stepNext())
        val snap = restored.snapshot()
        assertEquals(PaperOrderState.CANCELLED, restored.ordersSnapshot().first().state)
        assertEquals(scaledPos.quantity, snap.position!!.quantity, 1e-9)
        assertEquals(PaperDecisionAction.CANCEL, restored.decisionsSnapshot().last().action)
        assertEquals(RiskState.BLOCKED, restored.decisionsSnapshot().last().riskStatus)
        assertTrue(restored.decisionsSnapshot().last().riskReasons.any { it.contains("MAX_EXPOSURE") })
    }

    @Test fun paper_max_drawdown_tracks_peak_to_trough_and_survives_recovery_and_restore() {
        val candles = flatBars(5) + P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0) +
            P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0) +
            P22TestFixtures.candle(7, 106.0, 108.2, 105.8, 108.0) +
            P22TestFixtures.candle(8, 108.0, 108.2, 100.8, 100.9) +
            P22TestFixtures.candle(9, 100.9, 108.2, 100.8, 108.0)
        val e = engine(candles = candles)
        e.runToEnd()
        val summary = e.summary()
        val curve = e.equityCurveSnapshot()
        val peak = curve.maxOf { it.equity }
        val troughAfterPeak = curve.dropWhile { it.equity < peak }.minOf { it.equity }
        val expectedMaxDd = (peak - troughAfterPeak) / peak * 100.0
        assertEquals(expectedMaxDd, summary.maxDrawdownPct, 1e-6)
        assertTrue(summary.maxDrawdownPct > 1.0)
        val lastPoint = curve.last()
        assertTrue("current drawdown after recovery is smaller than max drawdown", lastPoint.drawdownPct < summary.maxDrawdownPct)

        val restored = engine(candles = candles, restored = e.snapshot())
        assertEquals(summary.maxDrawdownPct, restored.summary().maxDrawdownPct, 1e-9)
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
            "account identity mismatch" to pendingSnap.copy(accountId = "other-account"),
            "blank account identity" to pendingSnap.copy(accountId = ""),
            "invalid pending order state" to pendingSnap.copy(pendingEntry = pendingSnap.pendingEntry!!.copy(state = PaperOrderState.FILLED)),
            "invalid pending order direction" to pendingSnap.copy(pendingEntry = pendingSnap.pendingEntry!!.copy(direction = Direction.NEUTRAL)),
            "invalid pending order bracket" to pendingSnap.copy(pendingEntry = pendingSnap.pendingEntry!!.copy(stopLoss = 120.0)),
            "pending exit without open position" to pendingSnap.copy(pendingExit = PaperPendingExit("STOP_LOSS", 7)),
            "balance inconsistent with realized pnl" to pendingSnap.copy(account = pendingSnap.account.copy(balance = pendingSnap.account.balance + 1_000.0)),
            "equity inconsistent with balance and unrealized pnl" to openSnap.copy(account = openSnap.account.copy(equity = openSnap.account.equity + 500.0)),
            "high water mark below equity" to openSnap.copy(account = openSnap.account.copy(highWaterMark = openSnap.account.equity - 1.0)),
            "invalid daily start equity" to pendingSnap.copy(account = pendingSnap.account.copy(dailyStartEquity = 0.0)),
            "invalid weekly start equity" to pendingSnap.copy(account = pendingSnap.account.copy(weeklyStartEquity = -1.0)),
            "a week without a start" to pendingSnap.copy(account = pendingSnap.account.copy(weeklyStartEquity = null)),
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

    @Test fun corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes() {
        val dir = P22TestFixtures.tempDir("fot-paper-store-quarantine")
        val file = File(dir, "paper_session.json")
        val valid = engine(candles = flatBars(2)).snapshot()
        val corruptText = "{not valid json"
        file.writeText(corruptText)

        val store = PaperTradingStore(file)
        val loadedCorrupt = store.load()
        assertNull(loadedCorrupt.snapshot)
        assertNotNull(loadedCorrupt.warning)
        assertTrue(loadedCorrupt.warning!!.contains("backed up", ignoreCase = true))
        val firstBackup = dir.listFiles().orEmpty().single { it.name.startsWith("paper_session.json.corrupt-") }
        assertEquals(corruptText, firstBackup.readText())
        // After a successful quarantine backup, a fresh snapshot may be saved without touching the backup.
        assertTrue(store.save(valid))
        assertEquals(corruptText, firstBackup.readText())
        assertEquals(1, PaperTradingStore(file).load().snapshot!!.schemaVersion)

        // A newer, unsupported schema is valid data from a future version: back it up and never overwrite it.
        val newerText = Json { encodeDefaults = true }.encodeToString(PaperEngineSnapshot.serializer(), valid.copy(schemaVersion = 2))
        file.writeText(newerText)
        val newerStore = PaperTradingStore(file)
        val loadedNewer = newerStore.load()
        assertNull(loadedNewer.snapshot)
        assertNotNull(loadedNewer.warning)
        val backups = dir.listFiles().orEmpty().filter { it.name.startsWith("paper_session.json.corrupt-") }
        assertEquals(2, backups.size)
        assertEquals(newerText, backups.first { it.readText() == newerText }.readText())
        assertFalse(newerStore.save(valid))
        assertEquals("newer schema file must not be overwritten", newerText, file.readText())
        assertNotNull(newerStore.lastPersistWarning)
        assertTrue(newerStore.lastPersistWarning!!.contains("blocked", ignoreCase = true))
        dir.deleteRecursively()
    }

    @Test fun new_engine_with_legacy_policy_records_explicit_migration_audit_and_missing_policy_note() {
        val e = engine(
            candles = flatBars(2),
            riskPolicy = PaperRiskPolicy(maxExposurePct = 1_000.0, version = PaperRiskPolicy.LEGACY_VERSION),
        )
        assertEquals(100.0, e.riskPolicy.maxExposurePct, 1e-9)
        val migration = e.auditSnapshot().singleOrNull { it.category == "MIGRATION" }
        assertNotNull("new legacy-policy engine must record migration audit", migration)
        assertTrue(migration!!.message.contains("1000.0% -> 100.0%"))

        // A pre-policy snapshot has no saved policy. Its migration audit must name the legacy default and effective value.
        val restored = engine(candles = flatBars(2), restored = e.snapshot().copy(riskPolicy = null))
        assertEquals(100.0, restored.riskPolicy.maxExposurePct, 1e-9)
        val note = restored.auditSnapshot().last { it.category == "MIGRATION" }.message
        assertTrue("missing-policy audit must mention the legacy 1000% default and effective exposure", note.contains("1000.0%") && note.contains("100.0%"))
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
