package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StateTransition
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.MarketDataNeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class ApprovedRuleLayerTest {
    private val hour = 3_600_000L
    private val start = 1_767_225_600_000L
    private val costs = ExecutionCosts()

    /** Rising prices with waves, so that the simple trend rule trades often. */
    private fun bars(n: Int) = (0 until n).map { i ->
        val mid = 100.0 * (1 + 0.0008 * i) + 3.0 * sin(i / 15.0) + 1.2 * sin(i / 2.3)
        val open = mid - 0.2 * sin(i / 3.0)
        Candle(start + i * hour, open, maxOf(open, mid) + 0.6, minOf(open, mid) - 0.6, mid, 1_000.0)
    }

    private fun series(n: Int) = MarketSeries("BTCUSDT", Timeframe.H1, bars(n), feedId = "binance-spot", feedLabel = "Binance Spot", isSynthetic = false)

    private fun version(knownTo: Long? = start + 600 * hour, state: PromotionState = PromotionState.PROMOTED, id: String = "a1b2c3d4e5f6", promotedAt: Long = start, needs: Set<MarketDataNeed>? = null): StrategyVersionRecord {
        val base = ResearchStrategyFactory.baseTrend()
        return StrategyVersionRecord(
            versionId = "rule.btcusdt.1h@$id", strategyId = "rule.btcusdt.1h", strategyVersion = id, name = "BTCUSDT 1H: trend",
            definition = needs?.let { base.copy(requiredMarketData = it) } ?: base, definitionHash = "", state = state, reasonForModification = "test", changeSummary = emptyList(),
            parametersNew = buildMap { put(StrategyEvolution.PLAN, "plan-$id"); knownTo?.let { put(StrategyEvolution.KNOWN_TO, it.toString()) } },
            stateHistory = listOf(StateTransition(PromotionState.HUMAN_APPROVAL, PromotionState.PROMOTED, "approved", atEpochMs = promotedAt)),
            rejectionOrQuarantineReason = if (state == PromotionState.REJECTED) "Worse on new bars." else null,
        )
    }

    private fun test(v: StrategyVersionRecord, outcome: ForwardOutcome, atBar: Int) = ForwardTest(
        strategyId = v.strategyId, versionId = v.versionId, opponentId = "", look = 1, datasetId = "d", fingerprint = "f",
        fromMs = start + (atBar - 100) * hour, toMs = start + atBar * hour, bars = 100, rMultiples = listOf(0.5), regimes = emptyMap(),
        returnPct = 0.0, opponentPct = 0.0, holdPct = 0.0, mean = 0.0, low = 0.0, high = 0.0, difference = 0.0, differenceLow = 0.0, differenceHigh = 0.0,
        outcome = outcome, reason = "", paper = PaperRun(0, 0.0, 0.0, 0, true, ""), atMs = start + atBar * hour,
    )

    private fun drawn(o: ApprovedRuleLayer.Outcome) = o as? ApprovedRuleLayer.Outcome.Drawn ?: throw AssertionError("$o")
    private fun stopped(o: ApprovedRuleLayer.Outcome) = (o as? ApprovedRuleLayer.Outcome.Stopped ?: throw AssertionError("$o")).reason
    private fun unavailable(o: ApprovedRuleLayer.Outcome) = (o as? ApprovedRuleLayer.Outcome.Unavailable ?: throw AssertionError("$o")).reason

    @Test fun `the approved rule shows only the trades of bars that its research never read, as its own engine makes them`() {
        val v = version()
        val s = series(1_500)
        val layer = drawn(ApprovedRuleLayer.layer(v, v.versionId, s, costs, emptyList(), null))
        assertEquals(start + 600 * hour, layer.fromMs)
        assertTrue("trades on new bars: ${layer.trades.size}", layer.trades.size >= 3)
        assertTrue(layer.trades.all { s.candles[it.entrySignalIndex].openTimeEpochMs >= layer.fromMs })
        // Not a new kind of test: the trades are those of the engine that tested the rule, with the same warm-up.
        val engine = BacktestLabEngine.run(BacktestLabRequest(v.definition, s, costs = costs, warmUpBars = StrategyEvolution.WARM_UP, startIndex = 600, generatedAtEpochMs = v.createdAtEpochMs))
        assertEquals(engine.trades, layer.trades)
        // A rule that read more bars shows fewer trades, never the ones that made it.
        val later = drawn(ApprovedRuleLayer.layer(version(knownTo = start + 1_000 * hour), v.versionId, s, costs, emptyList(), null))
        assertTrue(later.trades.size < layer.trades.size)
        assertTrue(later.trades.all { it.entryTimeMs >= start + 1_000 * hour })
    }

    @Test fun `a trade that the bars end in stays open, and a later bar never changes a finished trade`() {
        val v = version()
        val short = drawn(ApprovedRuleLayer.layer(v, v.versionId, series(1_200), costs, emptyList(), null))
        val long = drawn(ApprovedRuleLayer.layer(v, v.versionId, series(1_500), costs, emptyList(), null))
        val finished = short.trades.filter { it.exitReason != ApprovedRuleLayer.END_OF_DATA }
        assertTrue(finished.isNotEmpty())
        assertEquals("what was drawn at a bar stays as it was", finished, long.trades.take(finished.size))
        short.open?.let { assertEquals(short.trades.last(), it) }
        assertTrue(short.trades.dropLast(1).none { it.exitReason == ApprovedRuleLayer.END_OF_DATA })
    }

    @Test fun `the rule stops after a worse test on new bars and while its alarm stands`() {
        val v = version()
        val s = series(1_500)
        val worse = stopped(ApprovedRuleLayer.layer(v, v.versionId, s, costs, listOf(test(v, ForwardOutcome.BETTER, 700), test(v, ForwardOutcome.WORSE, 900)), null))
        assertTrue(worse, worse.contains("was worse than the simple trend rule") && worse.contains("roll back"))
        // An undecided test after it changes nothing; a better one brings the signals back.
        stopped(ApprovedRuleLayer.layer(v, v.versionId, s, costs, listOf(test(v, ForwardOutcome.WORSE, 900), test(v, ForwardOutcome.UNDECIDED, 1_000)), null))
        drawn(ApprovedRuleLayer.layer(v, v.versionId, s, costs, listOf(test(v, ForwardOutcome.WORSE, 900), test(v, ForwardOutcome.BETTER, 1_100)), null))
        // A test of another version says nothing about this one.
        drawn(ApprovedRuleLayer.layer(v, v.versionId, s, costs, listOf(test(version(id = "other000000"), ForwardOutcome.WORSE, 900)), null))
        val alarm = stopped(ApprovedRuleLayer.layer(v, v.versionId, s, costs, emptyList(), "CUSUM 5.1 above 4.0."))
        assertTrue(alarm, alarm.contains("CUSUM 5.1 above 4.0. Its signals come back"))
    }

    @Test fun `a version that is not the approved one any more says so and draws nothing`() {
        val s = series(1_500)
        val rejected = version(state = PromotionState.REJECTED)
        assertTrue(stopped(ApprovedRuleLayer.layer(rejected, rejected.versionId, s, costs, emptyList(), null)).contains("rejected: Worse on new bars."))
        val old = version()
        assertEquals("It is not the approved version any more.", stopped(ApprovedRuleLayer.layer(old, "rule.btcusdt.1h@newer0000000", s, costs, emptyList(), null)))
        val archived = version().copy(archived = true, archivedReason = "Replaced.")
        assertTrue(stopped(ApprovedRuleLayer.layer(archived, archived.versionId, s, costs, emptyList(), null)).contains("archived: Replaced."))
    }

    @Test fun `bars that cannot show the rule say why`() {
        val v = version()
        assertTrue(unavailable(ApprovedRuleLayer.layer(v, v.versionId, series(150), costs, emptyList(), null)).contains("needs ${StrategyEvolution.WARM_UP}"))
        val funding = version(needs = setOf(MarketDataNeed.OHLC, MarketDataNeed.FUNDING))
        assertTrue(unavailable(ApprovedRuleLayer.layer(funding, funding.versionId, series(1_500), costs, emptyList(), null)).contains("live bars of BTCUSDT do not have it"))
        val unknown = version(knownTo = null)
        assertTrue(unavailable(ApprovedRuleLayer.layer(unknown, unknown.versionId, series(1_500), costs, emptyList(), null)).startsWith("It is not known which bars"))
        // All bars older than what the research read: nothing new yet, and nothing old shown.
        val ahead = version(knownTo = start + 5_000 * hour)
        assertEquals(emptyList<Any>(), drawn(ApprovedRuleLayer.layer(ahead, ahead.versionId, series(1_500), costs, emptyList(), null)).trades)
    }

    @Test fun `the chart follows the approved version, or the one that stopped last`() {
        val first = version(id = "first0000000", promotedAt = start)
        val second = version(id = "second000000", promotedAt = start + hour)
        val candidate = version(id = "cand00000000", state = PromotionState.PAPER_FORWARD_TESTED).copy(stateHistory = emptyList())
        assertEquals(first, ApprovedRuleLayer.choose(listOf(first, second, candidate), first.versionId))
        assertEquals(second, ApprovedRuleLayer.choose(listOf(first, second, candidate), null))
        assertNull("a candidate never speaks on the chart", ApprovedRuleLayer.choose(listOf(candidate), null))
        assertNull("not a tested rule", ApprovedRuleLayer.choose(listOf(first.copy(parametersNew = emptyMap())), first.versionId))
    }
}
