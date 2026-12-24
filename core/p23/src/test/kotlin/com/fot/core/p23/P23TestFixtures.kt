package com.fot.core.p23

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.paper.PaperSessionSummary
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe

object P23TestFixtures {
    fun syntheticSeries(symbol: String = "EURUSD", timeframe: Timeframe = Timeframe.H1, count: Int = 240): MarketSeries {
        val instrument = SyntheticFixtures.instruments.firstOrNull { it.id.value == symbol } ?: SyntheticFixtures.eurusd
        val candles = SyntheticFixtures.candles(instrument, timeframe, count)
        return MarketSeries(
            symbol = symbol,
            timeframe = timeframe,
            candles = candles,
            feedId = "synthetic-demo-fixture",
            feedLabel = "Synthetic demo feed (test fixture)",
            isSynthetic = true,
            volumeSemantics = "Synthetic fixture volume (not market volume)",
            dataWarnings = listOf("Synthetic test fixture; never live."),
        )
    }

    fun withCandleGap(candles: List<Candle>): List<Candle> {
        // Remove one bar in the middle to create a clear gap.
        if (candles.size < 10) return candles
        val idx = candles.size / 2
        return candles.filterIndexed { i, _ -> i != idx }
    }

    /**
     * Stepped simulated paper-session summary. Timestamp and strategy identity come from the real
     * in-memory PaperTradingEngine; when [flatAccount] is true the account fields are reset to a
     * flat deterministic paper account so risk-boundary tests exercise one variable at a time.
     */
    fun paperSessionSummary(series: MarketSeries, nowMs: Long, flatAccount: Boolean = true): PaperSessionSummary {
        val orchestrator = AutonomousOrchestrator(clock = { nowMs })
        val engine = orchestrator.createPaperEngine(
            strategy = ResearchStrategyFactory.baseTrend(),
            series = series,
            templateId = "builtin.quant_flow",
            templateVersion = "v1",
        )
        while (engine.stepNext() != null) {
            // Step every bar so the summary timestamp equals the last processed bar close.
        }
        val raw = engine.summary()
        return if (!flatAccount) raw else raw.copy(
            initialEquity = 100_000.0,
            balance = 100_000.0,
            equity = 100_000.0,
            realizedPnl = 0.0,
            unrealizedPnl = 0.0,
            equityReturnPct = 0.0,
            highWaterMark = 100_000.0,
            maxDrawdownPct = 0.0,
            dailyPnlPct = 0.0,
            weeklyPnlPct = 0.0,
            openExposure = 0.0,
        )
    }
}
