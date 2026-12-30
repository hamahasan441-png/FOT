package com.fot.core.p23.quant.factor

import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorNode
import com.fot.core.indicators.factor.FactorOperator
import com.fot.core.indicators.factor.FactorSyntaxException
import com.fot.core.indicators.factor.OperatorKind
import java.util.Random
import kotlin.math.abs

/** How a formula was made from the ones before it. */
enum class FormulaOrigin(val label: String) { LIBRARY("Library"), CHANGED("Changed"), CROSSED("Crossed"), FUSED("Fused"), WRITTEN("Written"), ORDER_FLOW("Order flow"), OTHER_MARKET("Other market") }

/** One formula that passed the search part, with what it was made from. */
class FoundFormula(val result: TimingResult, val origin: FormulaOrigin, val parents: List<String>)

/** [found] holds the formulas that were looked at in the later part, strongest first. [tried] holds one entry for every formula that ran. */
class FormulaSearchResult(val found: List<FoundFormula>, val tried: List<String>, val generations: Int, val cancelled: Boolean) {
    val held: List<FoundFormula> get() = found.filter { it.result.holds(found.size) }
}

/**
 * Looks for formulas that go with the next move of one instrument. It starts with the library, then changes,
 * crosses and fuses the best ones of every kind in the typed formula language, and never runs two formulas that give the
 * same order. The kinds are a small MAP-Elites grid (Mouret and Clune, 2015).
 * A formula that adds or compares two units, such as a price and a volume, is never tried.
 * Only the earlier part of the history guides it. The later part is read once, for a few formulas that differ.
 */
class FormulaSearch(private val study: TimingStudy, private val maxText: Int = 300, private val maxLookback: Int = TimingStudy.MAX_LOOKBACK, seed: Long = 1) {
    private class Tried(val expression: FactorExpression, val origin: FormulaOrigin, val parents: List<String>, val fitness: Double, val score: DoubleArray, val kind: Int)

    private val random = Random(seed)
    private val seen = LinkedHashSet<String>()
    private val alive = ArrayList<Tried>()

    fun run(budget: Int, cancelled: () -> Boolean = { false }, progress: (Int, Int) -> Unit = { _, _ -> }): FormulaSearchResult {
        fun stopped() = cancelled() || seen.size >= budget
        fun attempt(e: FactorExpression, origin: FormulaOrigin, parents: List<String>) {
            progress(seen.size, budget)
            if (usable(e) && seen.add(e.signalFingerprint)) measure(e, origin, parents)?.let(::keep)
        }
        // A third of the budget at least is left for new formulas.
        val library = FactorLibrary.all().map { it.expression }.filter(::usable).distinctBy { it.signalFingerprint }
        val start = budget * 2 / 3
        // The library has no formula about buyers and sellers, so these few start that direction.
        for (text in ORDER_FLOW) { if (stopped()) break; attempt(FactorExpression.parse(text), FormulaOrigin.ORDER_FLOW, emptyList()) }
        for (text in OTHER) { if (stopped()) break; attempt(FactorExpression.parse(text), FormulaOrigin.OTHER_MARKET, emptyList()) }
        // Only a few formulas read what an exchange states about a perpetual. They do not depend on the size of the budget.
        for (e in library) if (e.fields.any { it.ofFutures }) { if (stopped()) break; attempt(e, FormulaOrigin.LIBRARY, emptyList()) }
        // Spread over the families of the library when it is larger than its share.
        val chosen = if (library.size <= start) library else List(start) { library[(it.toLong() * library.size / start).toInt()] }
        for (e in chosen) { if (stopped()) break; attempt(e, FormulaOrigin.LIBRARY, emptyList()) }
        var generations = 0
        var idle = 0
        while (!stopped() && alive.size >= 2 && idle < 20) {
            generations++
            val before = seen.size
            repeat(GENERATION) {
                if (stopped()) return@repeat
                val a = pick()
                val b = pick()
                val (node, origin) = when (random.nextInt(4)) {
                    0, 1 -> change(a.expression.root) to FormulaOrigin.CHANGED
                    2 -> cross(a.expression.root, b.expression.root) to FormulaOrigin.CROSSED
                    else -> fuse(a, b) to FormulaOrigin.FUSED
                }
                parse(node)?.let { e -> attempt(e, origin, if (origin == FormulaOrigin.CHANGED) listOf(a.expression.text) else listOf(a.expression.text, b.expression.text)) }
            }
            idle = if (seen.size == before) idle + 1 else 0
        }
        // Nobody sees the scores of a stopped search, so they cannot influence a choice.
        if (cancelled()) return FormulaSearchResult(emptyList(), seen.toList(), generations, true)
        val different = ArrayList<Tried>()
        for (t in alive) if (different.size < CHECKED && different.none { abs(similar(it.score, t.score)) > MAX_SIMILAR }) different += t
        return FormulaSearchResult(different.mapNotNull { t -> study.examine(t.expression, t.score)?.let { FoundFormula(it, t.origin, t.parents) } }, seen.toList(), generations, false)
    }

    private fun usable(e: FactorExpression) = !e.crossSectional && !e.recursive && e.lookback <= maxLookback && e.text.length <= maxText - "-1 * ()".length &&
        e.missing(study.fields) == null && e.unitConflict == null

    /** The weaker half of the earlier part decides, so an effect of one period only does not lead the search. */
    private fun measure(e: FactorExpression, origin: FormulaOrigin, parents: List<String>): Tried? {
        val score = study.score(e)
        val all = study.ic(score, 0, study.firstEnd) ?: return null
        val a = study.ic(score, 0, study.firstEnd / 2) ?: return null
        val b = study.ic(score, study.firstEnd / 2, study.firstEnd) ?: return null
        val side = if (all.mean < 0) -1 else 1
        return Tried(e, origin, parents, minOf(side * a.tStat, side * b.tStat) - SIZE_COST * size(e.root), score, kind(e, score))
    }

    /**
     * What a formula behaves like in the earlier part, not how good it is: whether it goes with or against the last
     * trend, how often it changes its side, and whether it reads more than prices.
     */
    private fun kind(e: FactorExpression, score: DoubleArray): Int {
        val use = (0 until study.firstEnd).filter { score[it].isFinite() }
        val x = DoubleArray(use.size) { score[use[it]] }
        val trend = RankCorrelation.of(x, DoubleArray(use.size) { study.trend[use[it]] }) ?: 0.0
        val turns = (1 until x.size).count { x[it] * x[it - 1] < 0 } / maxOf(1.0, x.size - 1.0)
        val more = e.fields.any { it.need != null }
        return (if (trend > 0.3) 2 else if (trend < -0.3) 0 else 1) + 3 * (if (turns < 0.25) 0 else if (turns < 0.45) 1 else 2) + 9 * (if (more) 1 else 0)
    }

    private fun keep(t: Tried) {
        val place = alive.indexOfFirst { it.fitness < t.fitness }
        if (place >= 0) alive.add(place, t) else alive += t
        // Each kind keeps its best ones, so a strong effect cannot push out a weaker one of another kind.
        alive.filter { it.kind == t.kind }.drop(PER_KIND).forEach { alive.remove(it) }
    }

    /** Every kind has the same chance; inside it the better of two is taken. */
    private fun pick(): Tried = any(alive.groupBy { it.kind }.values.toList()).let { own -> own[minOf(random.nextInt(own.size), random.nextInt(own.size))] }

    private fun parse(node: FactorNode): FactorExpression? = try { FactorExpression.parse(node.text()) } catch (_: FactorSyntaxException) { null }

    // ---- New formulas

    private fun nodes(root: FactorNode): List<FactorNode> = buildList {
        fun walk(n: FactorNode) {
            add(n)
            when (n) {
                is FactorNode.Binary -> { walk(n.left); walk(n.right) }
                is FactorNode.Call -> n.inputs.forEach(::walk)
                else -> Unit
            }
        }
        walk(root)
    }

    private fun size(root: FactorNode) = nodes(root).size

    /** The formula with its part [target], found by identity, replaced. */
    private fun replace(root: FactorNode, target: FactorNode, by: FactorNode): FactorNode = when {
        root === target -> by
        root is FactorNode.Binary -> root.copy(left = replace(root.left, target, by), right = replace(root.right, target, by))
        root is FactorNode.Call -> root.copy(inputs = root.inputs.map { replace(it, target, by) })
        else -> root
    }

    private fun <T> any(list: List<T>) = list[random.nextInt(list.size)]

    private fun change(root: FactorNode): FactorNode {
        val part = any(nodes(root))
        return replace(root, part, when (part) {
            is FactorNode.Field -> FactorNode.Field(any(FactorField.entries.filter { it != part.field && it in study.fields }))
            is FactorNode.Number -> FactorNode.Number(part.value * any(listOf(0.5, 2.0, -1.0)))
            is FactorNode.Binary -> if (random.nextBoolean()) wrap(part) else part.copy(symbol = any(if (part.symbol.startsWith("<")) listOf("<", "<=") else listOf("+", "-", "*", "/")))
            is FactorNode.Call -> when {
                part.constants.isEmpty() -> wrap(part)
                random.nextInt(3) == 0 -> wrap(part)
                random.nextInt(2) == 0 -> part.copy(constants = listOf(window(part.window)) + part.constants.drop(1))
                else -> part.copy(operator = any(FactorOperator.entries.filter { it.kind == OperatorKind.WINDOW && it.series == part.operator.series && it.constants == part.operator.constants }))
            }
        })
    }

    private fun window(now: Int): Double = any(WINDOWS.sortedBy { abs(it - now) }.filter { it != now }.take(3)).toDouble()
    private fun wrap(part: FactorNode) = FactorNode.Call(any(WRAPS), listOf(part), listOf(any(WINDOWS).toDouble()))

    /** A part of [a] is replaced by a part of [b]. */
    private fun cross(a: FactorNode, b: FactorNode) = replace(a, any(nodes(a)), any(nodes(b).filter { it !is FactorNode.Number }))

    /** Both formulas as places among their last 60 values, added so that they point the same way. */
    private fun fuse(a: Tried, b: Tried): FactorNode {
        fun place(t: Tried) = FactorNode.Call(FactorOperator.TS_RANK, listOf(t.expression.root), listOf(TimingStudy.SCORE_BARS.toDouble()))
        fun side(t: Tried) = (study.ic(t.score, 0, study.firstEnd)?.mean ?: 0.0) >= 0
        return FactorNode.Binary(if (side(a) == side(b)) "+" else "-", place(a), place(b))
    }

    private fun similar(a: DoubleArray, b: DoubleArray): Double {
        val use = (0 until study.firstEnd).filter { a[it].isFinite() && b[it].isFinite() }
        return if (use.size < TimingStudy.MIN_SAMPLES) 0.0 else RankCorrelation.of(DoubleArray(use.size) { a[use[it]] }, DoubleArray(use.size) { b[use[it]] }) ?: 0.0
    }

    companion object {
        /** Changes when the same bars and seed can give other formulas. */
        const val VERSION = "formula-search-2"
        /** Formulas that are looked at in the later part. */
        const val CHECKED = 8
        private const val GENERATION = 20
        private const val PER_KIND = 4
        private const val MAX_SIMILAR = 0.7
        /** Every part of a formula must earn this much of the t value. */
        private const val SIZE_COST = 0.03
        /** Share of buyers in one bar, over 5 and 60 bars, and how the price follows it. */
        private val ORDER_FLOW = listOf("bought / volume", "sum(bought, 5) / sum(volume, 5)", "sum(bought, 60) / sum(volume, 60)", "corr(close - open, bought / volume, 20)")
        /** Who moved further in 10 and 60 bars, how alike both move, and a new low or high that the other market does not make. */
        internal val OTHER = listOf("delta(other_close, 10) / other_close - delta(close, 10) / close", "delta(other_close, 60) / other_close - delta(close, 60) / close",
            "corr(delta(close, 1) / close, delta(other_close, 1) / other_close, 60)",
            "and(low < delay(ts_min(low, 20), 1), delay(ts_min(other_low, 20), 1) <= other_low) - and(delay(ts_max(high, 20), 1) < high, other_high <= delay(ts_max(other_high, 20), 1))")
        private val WINDOWS = listOf(3, 5, 8, 12, 20, 30, 40, 60, 90)

        /** Small dimensionless grammar for historical sparse regression. All terminals are OHLC.
         * Use the same typed parser, canonical forms and evaluator as ordinary formula discovery. */
        internal fun equationTerms(seed: Long): List<String> {
            val simple = listOf("(close - open) / close", "(high - low) / close",
                "(close - low) / close", "(high - close) / close")
            val windows = WINDOWS.filter { it <= SparseEquation.MAX_LOOKBACK }.flatMap { n ->
                listOf("delta(close, $n) / close", "(close - mean(close, $n)) / close", "std(close, $n) / close")
            }
            val random = Random(seed)
            val atoms = simple + windows
            val crosses = List(12) {
                val a = atoms[random.nextInt(atoms.size)]
                val b = atoms[random.nextInt(atoms.size)]
                "($a) * ($b)"
            }
            return simple.take(2) + (simple.drop(2) + windows + crosses).shuffled(random)
        }
        private val WRAPS = listOf(FactorOperator.MEAN, FactorOperator.DELTA, FactorOperator.TS_RANK, FactorOperator.STD, FactorOperator.SLOPE, FactorOperator.DECAY)
    }
}
