package com.fot.core.p23.omega.dna

/**
 * Reads a whole strategy from typed fields, as somebody writes it who is not the search: "AVERAGE_CROSS(20, 50)". The
 * numbers stand in the order of the part. Nothing is rounded or guessed: a value beside the grid is refused with the grid.
 */
object RuleSheet {
    private val PART = Regex("([A-Za-z_]+)\\s*(?:\\(([^()]*)\\))?")
    /** A comma between two parts, not one inside of brackets. */
    private val BETWEEN = Regex(",(?![^()]*\\))")

    class Refused(message: String) : IllegalArgumentException(message)

    /** Null [states] and [exit] leave them out. [structureBars] puts the stop behind so many bars and replaces [stopAtr]. */
    fun read(
        sides: String, trigger: String, states: String? = null, exit: String? = null, formula: String? = null,
        stopAtr: Double? = null, structureBars: Int? = null, targetR: Double? = null, holdBars: Int? = null, against: Boolean = false,
    ): StrategyDna {
        if (stopAtr != null && structureBars != null) throw Refused("Give stopAtr or structureBars, not both.")
        val start = part(trigger, GeneRole.TRIGGER, formula.orEmpty().trim())
        if (formula != null && start.kind != GeneKind.FORMULA_EXTREME) throw Refused("Only the trigger ${GeneKind.FORMULA_EXTREME.name} takes a formula.")
        val dna = StrategyDna(
            Sides.entries.firstOrNull { it.name == sides } ?: throw Refused("sides must be ${Sides.entries.joinToString { it.name }}."), start,
            states?.split(BETWEEN).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.map { part(it, GeneRole.STATE) },
            exit?.trim()?.takeIf { it.isNotEmpty() }?.let { part(it, GeneRole.EXIT) },
            structureBars ?: 0, stopAtr ?: StrategyDna.STOP.start, targetR ?: StrategyDna.TARGET.start, holdBars ?: StrategyDna.HOLD.start.toInt(), against,
        )
        dna.errors().let { if (it.isNotEmpty()) throw Refused(it.joinToString(" ")) }
        return dna
    }

    private fun part(text: String, role: GeneRole, formula: String = ""): Gene {
        val (name, numbers) = (PART.matchEntire(text.trim()) ?: throw Refused("'${text.trim().take(60)}' is no part. Write it like ${GeneKind.of(role).first().let { example(it) }}.")).destructured
        val kind = GeneKind.of(role).firstOrNull { it.name.equals(name, ignoreCase = true) } ?: throw Refused("'${name.take(40)}' is no ${role.name.lowercase()}. There are: ${GeneKind.of(role).joinToString { it.name }}.")
        val values = numbers.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (values.isEmpty()) return Gene(kind, formula = formula)
        if (values.size != kind.ranges.size) throw Refused("${line(kind)} takes ${kind.ranges.size} number${if (kind.ranges.size == 1) "" else "s"}, not ${values.size}.")
        return Gene(kind, values.map { it.toDoubleOrNull() ?: throw Refused("'${it.take(20)}' is no number.") }, formula)
    }

    private fun example(k: GeneKind) = k.name + k.start.joinToString(", ", "(", ")") { Gene.plain(it) }

    /** A part with what its numbers may be, for example AVERAGE_CROSS(fast 5-40, slow 20-200 by 5). */
    fun line(k: GeneKind): String = k.name + k.ranges.joinToString(", ", "(", ")") { r -> "${r.name} ${Gene.plain(r.min)}-${Gene.plain(r.max)}" + if (r.step == 1.0) "" else " by ${Gene.plain(r.step)}" }

    fun parts(role: GeneRole): String = GeneKind.of(role).joinToString { line(it) }
}
