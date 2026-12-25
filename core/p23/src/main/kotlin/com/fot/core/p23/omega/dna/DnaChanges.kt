package com.fot.core.p23.omega.dna

import com.fot.core.indicators.factor.FactorField
import kotlinx.serialization.Serializable
import java.util.Random

/** The four kinds of work of a search. */
@Serializable
enum class SearchLoop(val label: String) { DETAIL("Numbers"), STRUCTURE("Parts"), DISCOVERY("New ideas"), CHOICE("Choice of the method") }

/** How a new strategy is made from known ones. */
@Serializable
enum class SearchMethod(val loop: SearchLoop, val label: String) {
    TUNE(SearchLoop.DETAIL, "Change numbers"),
    CHANGE(SearchLoop.STRUCTURE, "Change a part"),
    COMBINE(SearchLoop.STRUCTURE, "Combine two strategies"),
    SIMPLIFY(SearchLoop.STRUCTURE, "Take a part away"),
    DISCOVER(SearchLoop.DISCOVERY, "Try something new"),
}

/**
 * Makes new strategies. Every result obeys the grammar of [StrategyDna], and the same random numbers always give the same
 * strategies. [formulas] can be used as triggers, and the market gives [fields] besides prices.
 */
class DnaChanges(private val random: Random, fields: Set<FactorField>, private val formulas: List<String>) {
    private val usable = GeneKind.usable(fields).filter { it != GeneKind.FORMULA_EXTREME || formulas.isNotEmpty() }
    private val triggers = usable.filter { it.role == GeneRole.TRIGGER }
    fun triggers(): List<GeneKind> = triggers
    private val states = usable.filter { it.role == GeneRole.STATE }
    private val exits = usable.filter { it.role == GeneRole.EXIT }

    private fun <T> List<T>.any(): T = this[random.nextInt(size)]
    private fun chance(p: Double) = random.nextDouble() < p
    private fun GeneRange.any() = at(random.nextInt(steps + 1))
    /** A step of one to three places, mostly a short one. */
    private fun GeneRange.near(x: Double): Double { val by = 1 + minOf(random.nextInt(3), random.nextInt(3)); return at(index(x) + if (random.nextBoolean()) by else -by) }

    /** The first gene that obeys the grammar. The usual numbers always do. */
    private fun gene(kind: GeneKind): Gene {
        repeat(20) { Gene(kind, kind.ranges.map { it.any() }, if (kind == GeneKind.FORMULA_EXTREME) formulas.any() else "").let { if (it.errors().isEmpty()) return it } }
        return Gene(kind, kind.start, if (kind == GeneKind.FORMULA_EXTREME) formulas.first() else "")
    }

    fun make(method: SearchMethod, a: StrategyDna?, b: StrategyDna?): StrategyDna? {
        val dna = when (method) {
            SearchMethod.DISCOVER -> fresh(null)
            SearchMethod.TUNE -> tune(a ?: return null)
            SearchMethod.CHANGE -> change(a ?: return null)
            SearchMethod.COMBINE -> combine(a ?: return null, b ?: return null)
            SearchMethod.SIMPLIFY -> simpler(a ?: return null).takeIf { it.isNotEmpty() }?.any() ?: return null
        }
        return dna.takeIf { it.errors().isEmpty() }
    }

    /** A strategy that comes from no other one. */
    fun fresh(trigger: GeneKind?): StrategyDna {
        val filters = ArrayList<Gene>()
        repeat(random.nextInt(3)) { val k = states.any(); if (filters.none { it.kind == k }) filters += gene(k) }
        return StrategyDna(Sides.entries[random.nextInt(Sides.entries.size)], gene(trigger ?: triggers.any()), filters, if (chance(0.5)) gene(exits.any()) else null,
            targetR = StrategyDna.TARGET.any(), maxBars = StrategyDna.HOLD.any().toInt()).let { if (chance(0.4)) it.copy(structureBars = StrategyDna.STRUCTURE.any().toInt()) else it.copy(stopAtr = StrategyDna.STOP.any()) }
    }

    private fun tune(d: StrategyDna): StrategyDna {
        var x = d
        repeat(1 + random.nextInt(2)) {
            val genes = x.genes.sumOf { it.values.size }
            var i = random.nextInt(genes + 3)
            when {
                i < genes -> {
                    fun Gene.moved(): Gene { val at = i; i -= values.size; return if (at !in values.indices) this else copy(values = values.mapIndexed { n, v -> if (n == at) kind.ranges[n].near(v) else v }) }
                    x = x.copy(trigger = x.trigger.moved(), states = x.states.map { it.moved() }, exit = x.exit?.moved())
                }
                i == genes -> x = if (x.structureBars > 0) x.copy(structureBars = StrategyDna.STRUCTURE.near(x.structureBars.toDouble()).toInt()) else x.copy(stopAtr = StrategyDna.STOP.near(x.stopAtr))
                i == genes + 1 -> x = x.copy(targetR = StrategyDna.TARGET.near(x.targetR))
                else -> x = x.copy(maxBars = StrategyDna.HOLD.near(x.maxBars.toDouble()).toInt())
            }
        }
        return x
    }

    private fun change(d: StrategyDna): StrategyDna = when (random.nextInt(7)) {
        0, 1 -> { val left = states.filter { k -> d.states.none { it.kind == k } }
            if (d.states.size < StrategyDna.MAX_STATES && left.isNotEmpty()) d.copy(states = d.states + gene(left.any())) else simpler(d).firstOrNull() ?: d }
        2 -> if (d.states.isEmpty()) d.copy(states = listOf(gene(states.any()))) else { val i = random.nextInt(d.states.size); val rest = d.states.filterIndexed { n, _ -> n != i }
            d.copy(states = rest + gene(states.filter { k -> rest.none { it.kind == k } }.any())) }
        3 -> d.copy(trigger = gene(triggers.filter { it != d.trigger.kind || it == GeneKind.FORMULA_EXTREME }.any()))
        4 -> d.copy(exit = if (d.exit != null && chance(0.4)) null else gene(exits.any()))
        5 -> if (d.structureBars > 0) d.copy(structureBars = 0, stopAtr = StrategyDna.STOP.any()) else d.copy(structureBars = StrategyDna.STRUCTURE.any().toInt(), stopAtr = StrategyDna.STOP.start)
        else -> d.copy(sides = Sides.entries.filter { it != d.sides }.any())
    }

    /** When to trade from one parent and how to leave from the other, with some of the states of both. */
    private fun combine(a: StrategyDna, b: StrategyDna): StrategyDna {
        val pool = (a.states + b.states).distinctBy { it.kind }.filter { chance(0.6) }.take(StrategyDna.MAX_STATES)
        return StrategyDna(if (chance(0.5)) a.sides else b.sides, a.trigger, pool, b.exit, b.structureBars, b.stopAtr, b.targetR, b.maxBars)
    }

    companion object {
        /** [d] without one of its conditions, once for each of them. */
        fun simpler(d: StrategyDna): List<StrategyDna> = d.states.indices.map { i -> d.copy(states = d.states.filterIndexed { n, _ -> n != i }) } + listOfNotNull(d.exit?.let { d.copy(exit = null) })
    }
}
