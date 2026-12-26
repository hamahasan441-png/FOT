package com.fot.core.p23.omega

import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.autonomous.observer.FvgAnalyzer
import com.fot.core.autonomous.observer.StructureAnalyzer
import com.fot.core.indicators.SwingLevels
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.FuturesState
import com.fot.core.model.OtherBar
import com.fot.core.p23.quant.factor.FormulaSearch
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.quant.pattern.KnownPatterns
import com.fot.core.strategy.smc.SmcDetector
import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

/**
 * What was said about a time stays the same when more bars follow. Every calculator that research, the chart or a rule
 * reads is asked twice: once with the bars up to a time, and once with the whole history. All prices are made for the tests.
 */
class LaterBarsTest {
    private val bars = MadeMarkets.walk(1_400, seed = 21, size = { 0.002 * (1.4 + sin(it / 70.0)) })
    private val times = listOf(60, 137, 400, 811, 1_200, 1_399)

    /** The number of things that were compared, so a test cannot pass because nothing was found. */
    private fun <T> same(name: String, atLeast: Int, known: (T) -> Int, read: (Int) -> List<T>, plain: (T) -> Any? = { it }) {
        val whole = read(bars.size)
        for (t in times) assertEquals("$name at bar $t", whole.filter { known(it) < t }.map(plain), read(t).filter { known(it) < t }.map(plain))
        val compared = whole.count { known(it) < times.last() }
        assertTrue("$name: only $compared compared", compared >= atLeast)
    }

    /** Sixteen markets with every value that a formula can read, because some formulas rank markets against each other. */
    private val markets = List(16) { m ->
        val beside = MadeMarkets.walk(700, seed = 200 + m)
        MadeMarkets.walk(700, seed = 100 + m).mapIndexed { i, c ->
            c.copy(other = beside[i].let { OtherBar(it.high, it.low, it.close) }, tradedValue = c.volume * (c.high + c.low + c.close) / 3, futures = FuturesState(
                fundingRate = 0.0001 * sin(i / 9.0 + m), openInterest = 1_000 + 50 * sin(i / 31.0 + m), longShort = 1 + 0.3 * sin(i / 17.0 + m), topLongShort = 1 + 0.2 * sin(i / 23.0 + m)))
        }
    }

    private fun panel(until: Int): FactorPanel {
        val one = markets.mapIndexed { i, b -> FactorPanel.of("M$i", b.take(until), tradedVolume = true) }
        return FactorPanel(one.map { it.instruments.single() }, until, FactorField.entries.associateWith { f -> one.map { it.column(f).single() } })
    }

    @Test fun `every formula of the library keeps its past values`() {
        val whole = panel(700)
        val short = listOf(61, 300, 699).associateWith(::panel)
        val silent = ArrayList<String>()
        val formulas = FactorLibrary.ids.associateWith { FactorLibrary.find(it)!!.expression } + FormulaSearch.OTHER.associateWith(FactorExpression::parse)
        for ((id, expression) in formulas) {
            val all = FactorEngine.evaluate(expression, whole)
            if (all.none { row -> row.take(699).any { it.isFinite() } }) silent += "$id: ${expression.text}"
            for ((t, part) in short) FactorEngine.evaluate(expression, part).forEachIndexed { m, row ->
                val size = (all[m].take(t).filter { it.isFinite() }.maxOfOrNull { abs(it) } ?: 1.0).coerceAtLeast(1.0)
                assertArrayEquals("$id of market $m at bar $t", all[m].copyOf(t), row, 1e-9 * size)
            }
        }
        assertEquals("formulas without a value", emptyList<String>(), silent)
    }

    @Test fun `confirmed swings and breaks keep their place`() {
        same("swings", 50, { it.confirmedAt }, { SwingLevels.pivots(bars.take(it), 2, 2) })
        same("breaks", 10, { it.index }, { StructureAnalyzer.analyze(bars.take(it), bars.size).events })
        same("market state", 1_000, { it.first }, { t -> RegimeClassifier.classifySeries(bars.take(t)).withIndex().map { it.index to it.value } })
    }

    @Test fun `zones keep their edges and the bar that ended them`() {
        same("gaps", 20, { it.index }, { FvgAnalyzer.analyze(bars.take(it), bars.size).zones }, { listOf(it.index, it.zoneLow, it.zoneHigh) })
        same("ended gaps", 10, { it.invalidatedAtIndex }, { FvgAnalyzer.analyze(bars.take(it), bars.size).inverseZones })
        same("returns to a zone", 20, { it.touchIndex }, { t -> SmcDetector.findZoneReturns(bars.take(t)).sortedWith(compareBy({ it.touchIndex }, { it.madeIndex }, { it.fromIndex }, { it.kind })) })
    }

    @Test fun `named patterns are never added to or taken from the past`() {
        for (size in listOf(KnownPatterns.MIN_SIZE, 20, 50))
            same("patterns of $size bars", 10, { it.knownAt }, { t -> KnownPatterns.find(bars.take(t), size) }, { e -> listOf(e.kind, e.up, e.knownAt, e.points.map { it.bar to it.price }) })
    }

    @Test fun `a visit to a level keeps its values and its outcome`() {
        val features = LevelStudy.features(FactorPanel.fields(bars, tradedVolume = true))
        same("visits", 20, { it.endIndex }, { LevelStudy.visits(MadeMarkets.series(bars.take(it)), features).tests }, { v -> listOf(v.index, v.endIndex, v.support, v.level, v.chance, v.reversed) })
        val whole = LevelStudy.visits(MadeMarkets.series(bars), features).tests.associateBy { it.index }
        for (t in times) for (v in LevelStudy.visits(MadeMarkets.series(bars.take(t)), features).tests)
            assertArrayEquals("values of the visit at ${v.index}", whole.getValue(v.index).values, v.values, 1e-9)
    }
}
