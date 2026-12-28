package com.fot.core.p23.agent.factory

import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.p23.qx.researcher.SchoolLibrary

/**
 * Reads formulas that use names: an ID of the library, a formula that was stored on this phone, or one line of a stored
 * indicator such as my.band.upper. A name can stand alone or inside a longer formula. What is stored holds the whole
 * calculation, so it stays the same when a part gets a new version.
 */
class NamedFormulas(private val stored: (String) -> FactorExpression?) {
    private fun bundled(id: String) = if (id.startsWith("school1_")) SchoolLibrary.factors[id]?.expression else FactorLibrary.find(id)?.expression
    private fun named(id: String): FactorExpression? = bundled(id) ?: stored(id)

    fun read(text: String): FactorExpression = named(text.trim()) ?: FactorExpression.parse(written(text))

    /** [text] with the calculation in place of every name. */
    fun written(text: String): String = NAME.replace(text) { m ->
        if (m.value.startsWith(ArtifactFactory.PREFIX)) "(" + (stored(m.value) ?: throw IllegalArgumentException("Nothing is stored as ${m.value}. An indicator needs the name of one line too.")).text + ")"
        else bundled(m.value)?.let { "(${it.text})" } ?: m.value
    }

    private companion object { val NAME = Regex("\\bmy\\.[a-z0-9_]+(?:@[0-9]+)?(?:\\.[a-z0-9_]+)?|\\b[a-z][a-z0-9]*_[a-z0-9_]+") }
}
