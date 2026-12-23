package com.fot.core.p23.quant

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.observer.MarketObserver
import com.fot.core.autonomous.observer.ObserverRequest
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.common.format.PriceFormatter
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.factor.RankCorrelation
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.qx.QxAnalysisRequest
import com.fot.core.p23.qx.QxSnapshotStudy
import com.fot.core.p23.qx.QxSource
import com.fot.core.p23.qx.QxSourceKind
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.smc.SmcDetector
import com.fot.core.strategy.smc.SmcKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.Random
import kotlin.math.abs
import kotlin.math.exp

/**
 * About one live market in ten has a price step below 0.00001. The same candles at a millionth of the price must
 * give the same marks, answers and trades. A rule with a fixed smallest number would fail here.
 */
class PriceScaleTest {
    private val hour = 3_600_000L
    private val start = 1_704_067_200_000L

    /** Prices with two decimals, moved by [shift] decimals. */
    private fun candles(seed: Long, shift: Int): List<Candle> {
        val r = Random(seed)
        var last = 60.0
        fun price(v: Double) = BigDecimal(v).setScale(2, java.math.RoundingMode.HALF_UP).movePointLeft(shift).toDouble()
        return (0 until 600).map { i ->
            val open = last * (1 + 0.0004 * r.nextGaussian())
            val size = 0.004 * exp(0.6 * r.nextGaussian())
            val close = open * exp(size * r.nextGaussian())
            val high = maxOf(open, close) * (1 + size * abs(r.nextGaussian()))
            val low = minOf(open, close) * (1 - size * abs(r.nextGaussian()))
            last = close
            val volume = Math.rint(1_000 * exp(0.8 * r.nextGaussian()))
            Candle(start + i * hour, price(open), price(high), price(low), price(close), volume, Math.rint(volume * r.nextDouble()))
        }
    }

    private fun series(candles: List<Candle>) = MarketSeries("COINUSDT", Timeframe.H1, candles, feedId = "test", feedLabel = "Test", isSynthetic = false)
    private fun step(shift: Int) = BigDecimal("0.01").movePointLeft(shift)

    private fun <T> same(what: String, of: (List<Candle>, Int) -> List<T>) {
        var seen = 0
        for (seed in 1L..4L) {
            val large = of(candles(seed, 0), 0)
            val small = of(candles(seed, 6), 6)
            large.zip(small).forEachIndexed { i, (a, b) -> assertEquals("$what, series $seed, entry $i", a, b) }
            assertEquals("$what, series $seed", large.size, small.size)
            seen += large.size
        }
        assertTrue("$what found nothing to compare", seen > 0)
    }

    @Test fun `structure marks`() = same("structure") { c, _ -> SmcDetector.detect(c, SmcKind.entries.toSet()).map { listOf(it.kind, it.direction, it.fromIndex, it.toIndex, it.status) } }

    @Test fun `observations`() = same("observation") { c, shift ->
        MarketObserver().observe(ObserverRequest("COINUSDT", Timeframe.H1, c, tickSize = step(shift).toDouble(), nowEpochMs = c.last().openTimeEpochMs + hour)).observations
            .map { listOf(it.ruleId, it.category, it.polarity, it.barIndex, "%.6f".format(java.util.Locale.ROOT, it.confidence)) }
    }

    private fun study(c: List<Candle>) = QxSnapshotStudy.inspect(QxAnalysisRequest("scale", "COINUSDT", Timeframe.H1, c.last().openTimeEpochMs + hour,
        QxSource("fixture", "test", QxSourceKind.EXCHANGE_CLOSED_BARS, "test"), c, extendedMarketEvidence = true))

    @Test fun `answers of the roles`() = same("role") { c, _ -> study(c).review.report.results.map { listOf(it.roleId, it.status, it.direction) } }

    @Test fun `visits of levels`() = same("visit") { c, _ -> LevelStudy.visits(series(c), LevelStudy.features(emptySet())).tests.map { listOf(it.index, it.endIndex, it.support, it.reversed, "%.4f".format(java.util.Locale.ROOT, it.chance)) } }

    private val strategies: List<StrategyDefinition> = with(ResearchStrategyFactory) { listOf(baseTrend(), structureMomentumCandidate(), ictTemplateCandidate(), quantTemplateBaseline()) }
    private fun costs(shift: Int) = ExecutionCosts(spreadTicks = 1.0, tickSize = step(shift).toDouble(), slippagePct = 0.02, commissionPct = 0.1)

    @Test fun `trades of a backtest`() = same("trade") { c, shift ->
        strategies.flatMap { s ->
            val report = BacktestLabEngine.run(BacktestLabRequest(strategy = s, series = series(c), costs = costs(shift)))
            report.trades.map { listOf(s.id, it.direction, it.entryIndex, it.exitIndex, it.exitReason, "%.6f".format(java.util.Locale.ROOT, it.netPnl / 1_000)) }
        }
    }

    @Test fun `trades on paper`() = same("paper trade") { c, shift ->
        val engine = PaperTradingEngine(strategies.first(), c, "COINUSDT", "1H", Timeframe.H1, costs = costs(shift), startIndex = 100)
        engine.runToEnd()
        engine.closedTradesSnapshot().map { it.trade }.map { listOf(it.direction, it.entryIndex, it.exitIndex, it.exitReason, "%.6f".format(java.util.Locale.ROOT, it.netPnl / 1_000)) }
    }

    @Test fun `order flow and profiles`() = same("step") { c, shift ->
        val tick = step(shift)
        val data = InstitutionalReplayDataset(series(c), "COINUSDT", QuantMarketType.CRYPTO, QuantTimeframe.H1, tick, SessionCalendar.CRYPTO_UTC_24H)
        (200 until 600 step 40).map { i ->
            val s = InstitutionalReplayEngine.replayStep(data, i)
            fun up(v: BigDecimal?) = v?.movePointRight(shift)?.toDouble()?.let { "%.4f".format(java.util.Locale.ROOT, it) }
            listOf(up(s.profileA?.poc), up(s.profileA?.vah), up(s.profileB?.poc), s.structure.bias, s.orderFlow?.absorptionEvents?.size, s.orderFlow?.displacementEvents?.size, s.orderFlow?.liquiditySweeps?.size, s.orderFlow?.exhaustionEvents?.size, s.orderFlow?.failedAuctions?.size, s.bigTrade?.events?.size, s.decision?.action, s.decision?.dominantScenario)
        }
    }

    // A power of two keeps every rounding, so only a rule with a fixed number can differ.
    private val power = 1.0 / (1 shl 20)
    private val large = candles(1, 0).map { it.copy(tradedValue = it.volume * (it.high + it.low + 2 * it.close) / 4) }
    private val small = large.map { it.copy(open = it.open * power, high = it.high * power, low = it.low * power, close = it.close * power, tradedValue = it.tradedValue!! * power) }

    @Test
    fun `indicators change with the price or not at all`() {
        val wrong = ArrayList<String>()
        for (i in IndicatorRegistry.all) {
            val a = i.calculate(IndicatorInput(large)).outputs; val b = i.calculate(IndicatorInput(small)).outputs
            for ((x, y) in a.zip(b)) {
                val top = x.values.maxOfOrNull { abs(it ?: 0.0) } ?: 0.0
                fun fits(by: Double) = x.values.zip(y.values).all { (p, q) -> if (p == null || q == null) p == q else abs(p * by - q) <= 1e-9 * top * by }
                if (!fits(1.0) && !fits(power) && !fits(power * power)) wrong += "${i.metadata.id}.${x.key}: ${x.values.last()} and ${y.values.last()}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /**
     * Some published formulas compare a price with a fixed amount of money, or add a price to a number without a unit.
     * They were written for shares. FOT keeps them as they are, and a study tests them on the prices of the market itself.
     */
    @Test
    fun `only these factors rank the bars of a cheap market in another way`() {
        val a = FactorPanel.of("COIN", large, tradedVolume = true); val b = FactorPanel.of("COIN", small, tradedVolume = true)
        var compared = 0
        val other = FactorLibrary.all().filter { !it.expression.crossSectional && a.fields.containsAll(it.expression.fields) }.mapNotNull { f ->
            val x = FactorEngine.evaluate(f.expression, a).single(); val y = FactorEngine.evaluate(f.expression, b).single()
            val both = x.indices.filter { x[it].isFinite() && y[it].isFinite() }
            if (both.size < 20) return@mapNotNull null
            compared++
            val sameOrder = RankCorrelation.of(DoubleArray(both.size) { x[both[it]] }, DoubleArray(both.size) { y[both[it]] })
            f.id.takeIf { sameOrder != null && sameOrder < 0.9999 }
        }
        assertTrue("$compared", compared > 280)
        assertEquals(listOf("alpha101_046", "alpha101_049", "alpha101_051", "alpha101_101", "gtja191_026", "gtja191_086", "gtja191_122", "gtja191_154",
            "gtja191_164", "gtja191_173", "gtja191_191"), other)
    }

    @Test
    fun `texts name the price`() {
        val c = candles(1, 6)
        val mark = SmcDetector.detect(c, setOf(SmcKind.SWING_STRUCTURE)).last { it.priceLevels.isNotEmpty() }
        val price = PriceFormatter.text(mark.priceLevels.last())
        assertTrue(price, price.length > 9 && price.startsWith("0.0000"))
        assertTrue("$price in ${mark.evidence}", mark.evidence.any { price in it })
    }
}
