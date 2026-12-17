package com.fot.core.p23

import com.fot.core.autonomous.execution.MarketSeries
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
}
