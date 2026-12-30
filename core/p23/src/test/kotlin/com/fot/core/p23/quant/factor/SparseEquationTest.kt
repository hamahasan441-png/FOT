package com.fot.core.p23.quant.factor

import com.fot.core.model.Candle
import org.junit.Assert.*
import org.junit.Test

class SparseEquationTest {
    private val bars = List(480) { i ->
        // Vary the level independently of the planted candle body. Otherwise a constant
        // rolling standard deviation divided by an alternating close is a second perfect signal.
        val close = 100.0 + kotlin.math.sin(i * 0.751) + kotlin.math.cos(i * 0.232)
        val open = close * if (i % 2 == 0) 0.998 else 1.002
        Candle(i * 300_000L, open, close + 0.35, close - 0.35, close, 0.0)
    }
    private val points = (24..470).map { i ->
        EquationPoint(i, (i + 1) * 300_000L, (i + 2) * 300_000L, i % 2 == 0)
    }

    private fun fit(c: List<Candle> = bars, rows: List<EquationPoint> = points, budget: Int = 24) =
        SparseEquation.fit(c, rows, 280L * 300_000, 320L * 300_000, 384L * 300_000, budget, 7L)

    @Test fun plantedAssociationProducesABoundedFrozenResultAndCannotReadAFutureSuffix() {
        val model = fit()
        assertTrue(model.valid)
        assertTrue(model.trials.size <= 24)
        assertTrue(model.terms.size in 1..3)
        assertEquals("(close - open) / close", model.terms.first().expression)
        assertEquals(5, model.terms.first().nodes)
        assertTrue(model.selectedError!! < model.simpleError!!)
        assertTrue(model.trials.any { it.status.startsWith("Selected") })
        val test = points.filter { it.at > model.validationEnds }
        val score = SparseEquation.score(model, bars, test)
        assertEquals(test.size, score.n)
        assertTrue(score.brier!! < 0.001)
        assertTrue(score.frequencyBrier!! > 0.24)
        assertEquals(model, fit(bars.take(384)))
        assertEquals(model, fit(rows = points.map { if (it.knownAt > model.validationEnds) it.copy(target = !it.target) else it }))
        assertEquals(model, fit(rows = points.filter { it.knownAt <= model.trainingEnds || it.at >= model.validationStarts }))
        assertThrows(IllegalArgumentException::class.java) { SparseEquation.score(model, bars, points) }
        val changed = model.copy(terms = listOf(model.terms.first().copy(expression = "delay(close, -1)")))
        assertThrows(IllegalArgumentException::class.java) { SparseEquation.score(changed, bars, test) }
    }

    @Test fun abstainWhenUnstableOrUninformativeAndRespectTheOriginalTrialLimit() {
        val flat = bars.map { it.copy(open = 100.0, high = 100.0, low = 100.0, close = 100.0) }
        assertTrue(fit(c = flat).terms.isEmpty())
        assertTrue(fit(rows = points.map { it.copy(target = true) }).reason.contains("variation"))
        assertTrue(fit(rows = points.take(49)).reason.contains("48 training"))
        assertTrue(fit(budget = 0).trials.isEmpty())
        assertTrue(fit(budget = 1).trials.size <= 1)
        assertThrows(IllegalArgumentException::class.java) { fit(budget = 37) }
        val sham = fit(rows = points.mapIndexed { i, p -> p.copy(target = (i / 2) % 2 == 0) })
        assertTrue(sham.terms.isEmpty())
        assertEquals(FormulaSearch.equationTerms(5L), FormulaSearch.equationTerms(5L))
        assertNotEquals(FormulaSearch.equationTerms(5L), FormulaSearch.equationTerms(6L))
    }

    @Test fun unitLookaheadMissingFieldsAndNumericSafetyAreCheckedBeforeEvaluation() {
        for (bad in listOf("delay(close, -1)", "close + volume", "rank(close)", "open / (close - close)",
            "other_close / close", "close", "delay(close, 25) / open", "close / 0",
            "log(close)", "mean(mean(mean(mean(mean(mean(mean(close,2),2),2),2),2),2),2) / close")) {
            assertTrue(bad, runCatching { SparseEquation.check(bad) }.isFailure)
        }
        FormulaSearch.equationTerms(17).forEach { assertTrue(SparseEquation.check(it).first.lookback <= 24) }
    }
}
