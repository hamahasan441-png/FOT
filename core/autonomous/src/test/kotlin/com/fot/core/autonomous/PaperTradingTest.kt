package com.fot.core.autonomous

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.paper.PaperDecisionAction
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperForwardEvaluator
import com.fot.core.autonomous.paper.PaperOrderState
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.paper.PaperTradingStore
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PaperTradingTest {
    private fun baseCandles(): List<Candle> = listOf(
        P22TestFixtures.candle(0, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(1, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(2, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(3, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(4, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0),
        P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0),
        P22TestFixtures.candle(7, 106.0, 117.0, 106.0, 116.0),
    )

    private fun engine(
        candles: List<Candle> = baseCandles(),
        strategy: StrategyDefinition = P22TestFixtures.simpleStrategy(),
        costs: ExecutionCosts = P22TestFixtures.zeroCosts(),
        riskPolicy: PaperRiskPolicy = PaperRiskPolicy(),
        positionManagement: PositionManagement = PositionManagement(),
        startIndex: Int = 0,
        onSnapshot: ((PaperEngineSnapshot) -> Boolean)? = null,
        restored: PaperEngineSnapshot? = null,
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
        startIndex = startIndex,
        feedLabel = "Synthetic demo feed",
        dataIsSynthetic = true,
        restored = restored,
        onSnapshot = onSnapshot,
    )

    @Test fun decision_order_fill_target_exit_journal_and_audit_are_complete_and_simulated_only() {
        val e = engine()
        assertEquals(8, e.runToEnd())

        val decisions = e.decisionsSnapshot()
        assertEquals(1, decisions.size)
        val d = decisions.first()
        assertEquals(PaperDecisionAction.ENTER, d.action)
        assertEquals("EURUSD", d.symbol)
        assertEquals("1H", d.timeframeLabel)
        assertEquals(Direction.LONG, d.direction)
        assertEquals(106.0, d.entry!!, 1e-9)
        assertEquals(100.7, d.stopLoss!!, 1e-9)
        assertEquals(116.6, d.takeProfit!!, 1e-9)
        assertEquals(1000.0 / 5.3, d.positionSize!!, 1e-6)
        assertEquals(2.0, d.riskRewardRatio!!, 1e-9)
        assertTrue(d.marketRegime.isNotBlank())
        assertTrue(d.supportingEvidence.isNotEmpty())
        assertTrue(d.counterEvidence.isNotEmpty())
        assertTrue(d.invalidation.isNotBlank())
        assertEquals(RiskState.PASS, d.riskStatus)
        assertEquals("test.exec.simple", d.strategyId)
        assertEquals("1.0.0", d.strategyVersion)
        assertEquals("builtin.quant_flow", d.templateId)
        assertEquals("v1", d.templateVersion)
        assertEquals(P22TestFixtures.BASE_TIME + 6 * P22TestFixtures.HOUR_MS, d.decisionTimestampMs)
        assertEquals(d.decisionTimestampMs, d.timestampMs)
        assertTrue(d.simulatedOnly)
        assertTrue(d.why.contains("ENTER"))

        val orders = e.ordersSnapshot()
        assertEquals(1, orders.size)
        val o = orders.first()
        assertEquals(PaperOrderState.FILLED, o.state)
        assertEquals(5, o.signalBarIndex)
        // dueBarIndex is 6 at creation; after the bar 6 fill it is advanced to the next bar (7) for partial remainder handling.
        assertEquals(7, o.dueBarIndex)
        assertEquals(RiskState.PASS, o.riskStatusAtDecision)
        assertEquals(d.positionSize!!, o.filledQuantity, 1e-6)
        assertTrue(o.simulatedOnly)

        val fills = e.fillsSnapshot()
        assertEquals(2, fills.size)
        val entryFill = fills.first { it.side == "ENTRY" }
        assertEquals(6, entryFill.barIndex)
        assertEquals(106.0, entryFill.price, 1e-9)
        assertEquals(d.positionSize!!, entryFill.quantity, 1e-6)
        val exitFill = fills.first { it.side == "EXIT" }
        assertEquals(7, exitFill.barIndex)
        assertEquals(116.6, exitFill.price, 1e-9)
        assertEquals("TAKE_PROFIT", exitFill.reason)

        val closed = e.closedTradesSnapshot()
        assertEquals(1, closed.size)
        val ct = closed.first()
        val t = ct.trade
        assertEquals("TAKE_PROFIT", t.exitReason)
        assertEquals(5, t.entrySignalIndex)
        assertEquals(6, t.entryIndex)
        assertEquals(7, t.exitIndex)
        assertEquals(2000.0, t.netPnl, 1e-6)
        assertEquals(2.0, t.rMultiple, 1e-6)
        assertEquals(1000.0, t.initialRiskAmount, 1e-6)
        assertTrue(t.entryRegime.isNotBlank())
        assertTrue(t.syntheticResearchOnly)
        assertTrue(t.entryReason.isNotBlank())
        assertEquals(RiskState.PASS, ct.riskStatusAtEntry)
        assertEquals("builtin.quant_flow", ct.templateId)
        assertEquals("v1", ct.templateVersion)
        assertTrue(ct.simulatedOnly)

        val journal = e.journalSnapshot()
        assertEquals(1, journal.size)
        val j = journal.first()
        assertEquals(t.id, j.tradeId)
        assertEquals("TAKE_PROFIT", j.exitReason)
        assertEquals(2000.0, j.netPnl, 1e-6)
        assertEquals(RiskState.PASS, j.riskStatusAtEntry)
        assertEquals("1.0.0", j.strategyVersion)
        assertEquals("builtin.quant_flow@v1", j.templateVersion)
        assertTrue(j.entryWhy.isNotBlank())
        assertTrue(j.supportingEvidence.isNotEmpty())
        assertTrue(j.simulatedOnly)

        val auditCategories = e.auditSnapshot().map { it.category }.toSet()
        assertTrue(auditCategories.containsAll(setOf("DECISION", "ORDER", "FILL", "TRADE_CLOSED")))
        assertTrue(e.auditSnapshot().all { it.simulatedOnly })

        val curve = e.equityCurveSnapshot()
        assertEquals(8, curve.size)
        assertEquals(102_000.0, curve.last().equity, 1e-6)
        assertEquals(102_000.0, curve.last().balance, 1e-6)

        val s = e.summary()
        assertEquals(1, s.closedTradeCount)
        assertEquals(1, s.enterDecisions)
        assertEquals(100.0, s.winRatePct!!, 1e-9)
        assertEquals(2.0, s.expectancyR!!, 1e-9)
        assertEquals(102_000.0, s.equity, 1e-6)
        assertTrue(s.simulatedOnly)
        assertTrue(s.note.contains("No real-money trading"))

        val snap = e.snapshot()
        assertEquals(8, snap.nextBarIndex)
        assertFalse(snap.paused)
        assertTrue(snap.dataIsSynthetic)
        assertEquals("Synthetic demo feed", snap.feedLabel)
        assertEquals(1, snap.closedTrades.size)
    }

    @Test fun pause_resume_and_cancel_pending_entry_control_the_autonomous_engine() {
        val e = engine()
        repeat(6) { assertNotNull(e.stepNext()) } // bars 0..5
        val pending = e.snapshot().pendingEntry
        assertNotNull(pending)
        assertEquals(PaperOrderState.PENDING, pending!!.state)
        assertEquals(6, pending.dueBarIndex)

        val paused = e.pause("test pause")
        assertTrue(paused.paused)
        assertNull("paused engine must not process bars", e.stepNext())
        assertEquals(0, e.runToEnd())
        assertEquals(6, e.nextBarIndex)

        val resumed = e.resume()
        assertFalse(resumed.paused)

        val cancelled = e.cancelPendingEntry("test cancel")
        assertNotNull(cancelled)
        assertEquals(PaperOrderState.CANCELLED, cancelled!!.state)
        assertTrue(e.ordersSnapshot().any { it.id == cancelled.id && it.state == PaperOrderState.CANCELLED })
        assertEquals(PaperDecisionAction.CANCEL, e.decisionsSnapshot().last().action)
        assertNull(e.snapshot().pendingEntry)

        // Stepping the fill bar must not fill the cancelled order.
        val step6 = e.stepNext()!!
        assertNull(step6.newFill)
        assertTrue(e.fillsSnapshot().isEmpty())
        assertTrue(e.closedTradesSnapshot().isEmpty())

        val audit = e.auditSnapshot()
        assertTrue(audit.any { it.category == "CONTROL" && it.message.contains("paused") })
        assertTrue(audit.any { it.category == "CONTROL" && it.message.contains("resumed") })
        assertTrue(audit.any { it.category == "CANCEL" })
    }

    @Test fun risk_engine_blocks_unsafe_paper_entries_and_unknown_is_never_pass() {
        // Minimum R/R above the strategy's 2R target -> BLOCKED -> AVOID, no order.
        val blocked = engine(riskPolicy = PaperRiskPolicy(minRiskReward = 3.0))
        blocked.runToEnd()
        val bd = blocked.decisionsSnapshot().first()
        assertEquals(PaperDecisionAction.AVOID, bd.action)
        assertEquals(RiskState.BLOCKED, bd.riskStatus)
        assertTrue(bd.riskReasons.any { it.contains("MIN_RISK_REWARD") })
        assertTrue(blocked.ordersSnapshot().isEmpty())
        assertTrue(blocked.fillsSnapshot().isEmpty())
        assertTrue(blocked.closedTradesSnapshot().isEmpty())
        assertTrue(blocked.summary().avoidDecisions >= 1)
        assertTrue((blocked.summary().riskStatesObserved["BLOCKED"] ?: 0) >= 1)
        assertTrue(blocked.decisionsSnapshot().all { it.action == PaperDecisionAction.AVOID && it.riskStatus == RiskState.BLOCKED })

        // Missing ATR history for an ATR stop -> UNKNOWN -> WAIT, never PASS, no order.
        val atrStrategy = P22TestFixtures.simpleStrategy().copy(stopRule = StopRule.AtrMultiple(multiplier = 2.0, atrPeriod = 14))
        val unknown = engine(strategy = atrStrategy)
        unknown.runToEnd()
        val ud = unknown.decisionsSnapshot().first()
        assertEquals(PaperDecisionAction.WAIT, ud.action)
        assertEquals(RiskState.UNKNOWN, ud.riskStatus)
        assertTrue(unknown.ordersSnapshot().isEmpty())
        assertTrue(unknown.fillsSnapshot().isEmpty())
        assertTrue(unknown.decisionsSnapshot().all { it.riskStatus == RiskState.UNKNOWN && it.action == PaperDecisionAction.WAIT })
    }

    @Test fun a_lost_week_stops_new_entries_until_monday_also_after_a_restart() {
        // The price falls through the stop every eight hours for three weeks, so every trade loses.
        val candles = List(24 * 21) { i -> if (i % 8 == 7) P22TestFixtures.candle(i, 110.0, 111.0, 100.0, 110.0) else P22TestFixtures.candle(i, 110.0, 111.0, 109.0, 110.0) }
        val policy = PaperRiskPolicy(maxDailyLossPct = 100.0, maxWeeklyLossPct = 3.0, maxDrawdownPct = 100.0, allowWarningEntries = true)
        // A decision is dated by the end of its bar, and the last bar of a week ends on Monday.
        fun week(ms: Long) = Math.floorDiv((ms - 1) / 86_400_000L + 3, 7L)
        val e = engine(candles = candles, riskPolicy = policy)
        e.runToEnd()
        val decisions = e.decisionsSnapshot()
        val entered = decisions.filter { it.action == PaperDecisionAction.ENTER }.groupBy { week(it.timestampMs) }
        val stopped = decisions.filter { d -> d.riskReasons.any { "MAX_WEEKLY_LOSS" in it } }.groupBy { week(it.timestampMs) }
        assertTrue("three whole weeks touch at least three calendar weeks", entered.size >= 3)
        assertTrue(stopped.size >= 2)
        for ((w, blocked) in stopped) {
            assertTrue("nothing is entered after the limit in the same week", entered.getValue(w).all { it.timestampMs < blocked.first().timestampMs })
            assertTrue(blocked.all { it.action == PaperDecisionAction.AVOID })
        }
        // Without the weekly limit it would have gone on losing.
        val free = engine(candles = candles, riskPolicy = policy.copy(maxWeeklyLossPct = 100.0)).also { it.runToEnd() }
        assertTrue(free.closedTradesSnapshot().size > e.closedTradesSnapshot().size)

        val first = engine(candles = candles, riskPolicy = policy)
        repeat(200) { first.stepNext() }
        val again = engine(candles = candles, riskPolicy = policy, restored = first.snapshot())
        assertTrue(again.warnings.toString(), again.warnings.isEmpty())
        again.runToEnd()
        assertEquals(decisions.map { it.action to it.timestampMs }, again.decisionsSnapshot().map { it.action to it.timestampMs })
        assertEquals(e.summary().equity, again.summary().equity, 1e-9)
        assertEquals(e.summary().weeklyPnlPct, again.summary().weeklyPnlPct, 1e-9)
        // A session from before the limit has no week. It loads and starts one at its next bar.
        val old = first.snapshot().let { it.copy(account = it.account.copy(weeklyWeekKey = null, weeklyStartEquity = null), riskPolicy = policy.copy(version = PaperRiskPolicy.DAILY_ONLY_VERSION)) }
        val opened = engine(candles = candles, riskPolicy = PaperRiskPolicy.migrate(old.riskPolicy).policy, restored = old)
        assertFalse(opened.restoreRejected)
        opened.stepNext()
        assertEquals(opened.snapshot().account.equity, opened.snapshot().account.weeklyStartEquity!!, 5_000.0)
    }

    @Test fun warning_risk_state_allows_or_waits_according_to_policy() {
        // 20% notional exposure is above 80% of a 22% limit -> WARNING (not BLOCKED).
        val permissive = engine(riskPolicy = PaperRiskPolicy(maxExposurePct = 22.0, allowWarningEntries = true))
        permissive.runToEnd()
        val d = permissive.decisionsSnapshot().first()
        assertEquals(PaperDecisionAction.ENTER, d.action)
        assertEquals(RiskState.WARNING, d.riskStatus)
        assertTrue(d.riskWarnings.any { it.contains("MAX_EXPOSURE") })
        assertEquals(RiskState.WARNING, permissive.ordersSnapshot().first().riskStatusAtDecision)
        assertEquals(1, permissive.closedTradesSnapshot().size)
        assertEquals(RiskState.WARNING, permissive.closedTradesSnapshot().first().riskStatusAtEntry)

        val strict = engine(riskPolicy = PaperRiskPolicy(maxExposurePct = 22.0, allowWarningEntries = false))
        strict.runToEnd()
        val sd = strict.decisionsSnapshot().first()
        assertEquals(PaperDecisionAction.WAIT, sd.action)
        assertEquals(RiskState.WARNING, sd.riskStatus)
        assertTrue(strict.ordersSnapshot().isEmpty())
        assertTrue(strict.fillsSnapshot().isEmpty())
        assertTrue(strict.summary().waitDecisions >= 1)
    }

    @Test fun partial_entry_fills_are_deterministic_and_complete_on_later_bars() {
        val partialCosts = ExecutionCosts(
            spreadTicks = 0.0,
            tickSize = 0.0001,
            slippagePct = 0.0,
            allowPartialFills = true,
            partialFillVolumeThreshold = 1000.0,
            maxFillFraction = 1.0,
        )
        val candles = listOf(
            P22TestFixtures.candle(0, 100.0, 101.0, 99.0, 100.0, volume = 1000.0),
            P22TestFixtures.candle(1, 100.0, 101.0, 99.0, 100.0, volume = 1000.0),
            P22TestFixtures.candle(2, 100.0, 101.0, 99.0, 100.0, volume = 1000.0),
            P22TestFixtures.candle(3, 100.0, 101.0, 99.0, 100.0, volume = 1000.0),
            P22TestFixtures.candle(4, 100.0, 101.0, 99.0, 100.0, volume = 1000.0),
            P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0, volume = 1000.0),
            P22TestFixtures.candle(6, 106.0, 107.0, 105.0, 106.0, volume = 500.0),
            P22TestFixtures.candle(7, 106.0, 107.0, 105.0, 106.0, volume = 1000.0),
            P22TestFixtures.candle(8, 106.0, 117.0, 106.0, 116.0, volume = 1000.0),
        )
        val e = engine(candles = candles, costs = partialCosts)
        repeat(7) { assertNotNull(e.stepNext()) } // bars 0..6
        val after6 = e.snapshot()
        val pos = after6.position
        assertNotNull(pos)
        assertEquals(PaperOrderState.PARTIALLY_FILLED, after6.pendingEntry?.state)
        val intended = pos!!.intendedQty
        assertEquals(intended * 0.5, pos.quantity, 1e-6)
        assertEquals(intended * 0.5, pos.remainingUnfilled, 1e-6)
        assertEquals(1, e.fillsSnapshot().size)
        assertEquals(0.5, e.fillsSnapshot().first().fractionOfOrder, 1e-9)

        assertNotNull(e.stepNext()) // bar 7: remainder fills at open
        assertEquals(PaperOrderState.FILLED, e.ordersSnapshot().first().state)
        assertEquals(2, e.fillsSnapshot().size)
        assertEquals(intended, e.snapshot().position!!.quantity, 1e-6)
        assertEquals(0.0, e.snapshot().position!!.remainingUnfilled, 1e-6)

        assertNotNull(e.stepNext()) // bar 8: target hit
        val closed = e.closedTradesSnapshot()
        assertEquals(1, closed.size)
        assertEquals("TAKE_PROFIT", closed.first().trade.exitReason)
        assertEquals(2000.0, closed.first().trade.netPnl, 1e-6)
        assertEquals(intended, closed.first().trade.quantity, 1e-6)
        assertEquals(3, e.fillsSnapshot().size)
    }

    @Test fun partial_exit_at_r_and_breakeven_protect_open_profit() {
        val pm = PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5, breakevenAtR = 1.0)
        val candles = listOf(
            P22TestFixtures.candle(0, 100.0, 101.0, 99.0, 100.0),
            P22TestFixtures.candle(1, 100.0, 101.0, 99.0, 100.0),
            P22TestFixtures.candle(2, 100.0, 101.0, 99.0, 100.0),
            P22TestFixtures.candle(3, 100.0, 101.0, 99.0, 100.0),
            P22TestFixtures.candle(4, 100.0, 101.0, 99.0, 100.0),
            P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0),
            P22TestFixtures.candle(6, 106.0, 106.5, 105.5, 106.0),
            P22TestFixtures.candle(7, 106.0, 112.0, 106.0, 111.5),
            P22TestFixtures.candle(8, 111.0, 111.5, 105.5, 105.5),
        )
        val e = engine(candles = candles, positionManagement = pm)
        e.runToEnd()
        val closed = e.closedTradesSnapshot()
        assertEquals(1, closed.size)
        val t = closed.first().trade
        assertEquals("STOP_LOSS", t.exitReason)
        assertTrue(t.partialExited)
        assertEquals(106.0, t.finalStopPrice, 1e-9)
        assertEquals(500.0, t.netPnl, 1e-6)
        assertEquals(0.5, t.rMultiple, 1e-6)
        assertEquals(1000.0, t.initialRiskAmount, 1e-6)
        assertEquals(3, e.fillsSnapshot().size)
        assertTrue(e.fillsSnapshot().any { it.side == "EXIT" && it.reason == "PARTIAL_EXIT_AT_R" && it.barIndex == 7 })
        assertTrue(e.auditSnapshot().any { it.category == "POSITION" && it.message.contains("breakeven") })
    }

    @Test fun atr_trailing_stop_moves_and_protects_a_winner() {
        val pm = PositionManagement(trailingStopAtrMultiple = 1.0, trailingStopAtrPeriod = 14)
        val candles = ArrayList<Candle>()
        for (i in 0 until 20) candles.add(P22TestFixtures.candle(i, 100.0, 101.0, 99.0, 100.0))
        candles.add(P22TestFixtures.candle(20, 100.0, 107.0, 100.0, 106.0))
        candles.add(P22TestFixtures.candle(21, 106.0, 107.0, 105.0, 106.0))
        candles.add(P22TestFixtures.candle(22, 106.0, 107.0, 103.0, 104.0))
        val e = engine(candles = candles, positionManagement = pm)
        repeat(22) { assertNotNull(e.stepNext()) } // bars 0..21
        val pos = e.snapshot().position
        assertNotNull(pos)
        assertTrue("trailing stop must move above the initial stop", pos!!.currentStop > pos.initialStop)
        assertTrue(e.auditSnapshot().any { it.category == "POSITION" && it.message.contains("Trailing stop moved") })

        assertNotNull(e.stepNext()) // bar 22 hits trailing stop
        val closed = e.closedTradesSnapshot()
        assertEquals(1, closed.size)
        assertEquals("STOP_LOSS", closed.first().trade.exitReason)
        assertTrue(closed.first().trade.finalStopPrice > closed.first().trade.initialStopPrice)
    }

    @Test fun paper_session_persists_restarts_resumes_and_handles_corrupt_or_newer_schema() {
        val dir = P22TestFixtures.tempDir("fot-paper")
        val file = File(dir, "paper_session.json")
        val store = PaperTradingStore(file)

        val e1 = engine(onSnapshot = { store.save(it) })
        repeat(6) { assertNotNull(e1.stepNext()) } // bars 0..5, pending order created
        val loaded = store.load()
        assertNull(loaded.warning)
        val snap = loaded.snapshot
        assertNotNull(snap)
        assertEquals(6, snap!!.nextBarIndex)
        assertNotNull(snap.pendingEntry)
        assertEquals(1, snap.decisions.size)
        assertEquals(1, snap.orders.size)

        // Restart from the persisted snapshot and continue with the same inputs.
        val e2 = engine(restored = snap, onSnapshot = { store.save(it) })
        assertEquals(6, e2.nextBarIndex)
        assertNotNull(e2.snapshot().pendingEntry)
        e2.runToEnd()
        assertEquals(1, e2.closedTradesSnapshot().size)
        assertEquals(1, e2.decisionsSnapshot().size)
        assertEquals(2, e2.fillsSnapshot().size)
        assertEquals(2000.0, e2.closedTradesSnapshot().first().trade.netPnl, 1e-6)

        val reloaded = store.load()
        assertNull(reloaded.warning)
        assertEquals(8, reloaded.snapshot!!.nextBarIndex)
        assertEquals(1, reloaded.snapshot!!.closedTrades.size)
        assertEquals(1, reloaded.snapshot!!.journal.size)
        assertEquals(8, reloaded.snapshot!!.equityCurve.size)

        // Newer unsupported schema -> safe fallback with warning, never silently loaded.
        val text = file.readText()
        assertTrue(text.contains("\"schemaVersion\":1"))
        file.writeText(text.replaceFirst("\"schemaVersion\":1", "\"schemaVersion\":2"))
        val schemaLoad = PaperTradingStore(file).load()
        assertNull(schemaLoad.snapshot)
        assertNotNull(schemaLoad.warning)
        assertTrue(schemaLoad.warning!!.contains("schema", ignoreCase = true))

        // Corrupt file -> the state before the last save, with a warning.
        file.writeText("{not json")
        val recovered = PaperTradingStore(file).load()
        assertTrue(recovered.warning!!.contains("before the last save"))
        assertTrue(recovered.snapshot!!.nextBarIndex < 8)

        // No readable state -> safe fallback with warning.
        File(file.path + ".bak").writeText("{not json")
        val corruptLoad = PaperTradingStore(file).load()
        assertNull(corruptLoad.snapshot)
        assertNotNull(corruptLoad.warning)

        // Missing file -> no snapshot and no warning.
        val missingLoad = PaperTradingStore(File(dir, "does_not_exist.json")).load()
        assertNull(missingLoad.snapshot)
        assertNull(missingLoad.warning)
    }

    @Test fun paper_forward_evaluator_reports_honest_pass_and_fail_outcomes() {
        val series = MarketSeries(
            symbol = "EURUSD",
            timeframe = Timeframe.H1,
            candles = baseCandles(),
            feedId = "synthetic-demo-fixture",
            feedLabel = "Synthetic demo feed",
            isSynthetic = true,
            volumeSemantics = "Synthetic fixture volume (not market volume)",
            dataWarnings = listOf("Synthetic demo fixture data; never LIVE."),
        )
        val result = PaperForwardEvaluator.run(
            strategy = P22TestFixtures.simpleStrategy(),
            series = series,
            startIndex = 5,
            initialEquity = 100_000.0,
            costs = P22TestFixtures.realisticCosts(),
            templateId = "builtin.quant_flow",
            templateVersion = "v1",
        )
        assertTrue(result.simulatedOnly)
        assertTrue(result.dataIsSynthetic)
        assertEquals(5, result.startIndex)
        assertEquals(7, result.endIndex)
        assertEquals(3, result.barsProcessed)
        assertEquals(1, result.tradeCount)
        assertEquals(1, result.tradeIds.size)
        assertTrue(result.passed)
        assertEquals("PASSED", result.verdict)
        assertTrue(result.equity > 100_000.0)
        assertTrue((result.expectancyR ?: 0.0) > 0.0)
        assertEquals(0, result.returnedByRiskBlock)
        assertEquals(1, result.riskStatesObserved["PASS"])
        assertTrue(result.note.contains("No real-money trading"))

        val flatSeries = series.copy(candles = (0 until 10).map { P22TestFixtures.candle(it, 100.0, 101.0, 99.0, 100.0) })
        val none = PaperForwardEvaluator.run(
            strategy = P22TestFixtures.simpleStrategy(),
            series = flatSeries,
            startIndex = 2,
            initialEquity = 100_000.0,
            costs = P22TestFixtures.realisticCosts(),
        )
        assertFalse(none.passed)
        assertEquals("FAILED", none.verdict)
        assertEquals(0, none.tradeCount)
        assertEquals(0, none.decisionCount)
        assertEquals(8, none.barsProcessed)
        assertEquals(9, none.endIndex)
        assertTrue(none.reason.contains("No closed simulated paper-forward trades"))
        assertTrue(none.simulatedOnly)
        assertTrue(none.dataIsSynthetic)
    }
}
