package com.fot.core.p23.agent.factory

import com.fot.core.indicators.IndicatorPane
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.indicators.factor.FormulaValues
import com.fot.core.indicators.factor.MadeFutures
import com.fot.core.indicators.factor.MadeOther
import com.fot.core.indicators.factor.FormulaIndicator
import com.fot.core.model.Candle
import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.agent.ResearchTools
import com.fot.core.p23.agent.ToolDescriptor
import com.fot.core.p23.agent.ToolPermission
import com.fot.core.p23.agent.ToolSchema
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import java.io.File
import java.util.Random
import kotlinx.serialization.Serializable

@Serializable enum class ArtifactKind(val label: String) { FORMULA("Formula"), WORKFLOW("Steps"), INDICATOR("Indicator") }
@Serializable enum class ArtifactState(val label: String) { READY("Ready"), RETIRED("Retired") }

/** One tool call of a workflow. It names no market, no costs and no permission; FOT adds them when it runs. */
@Serializable data class ArtifactStep(val tool: String, val args: Map<String, String> = emptyMap()) {
    val text: String get() = tool + if (args.isEmpty()) "" else args.entries.sortedBy { it.key }.joinToString(", ", " (", ")") { "${it.key}: ${it.value}" }
}

/**
 * Something that Master AI or the owner made from parts that FOT already has: a formula of the typed formula
 * language, an indicator of several such formulas, or a list of calls of existing tools. It holds no code. A version never changes; a new content under the
 * same name is a new version.
 */
@Serializable data class Artifact(
    val name: String,
    val version: Int,
    val kind: ArtifactKind,
    val purpose: String,
    val formula: String = "",
    val steps: List<ArtifactStep> = emptyList(),
    /** Market fields and tools that it cannot work without. */
    val needs: List<String> = emptyList(),
    /** "owner", the name of the AI model or "research mission". */
    val madeBy: String,
    /** The task it came from, or empty. */
    val taskId: String = "",
    val createdMs: Long,
    /** What was checked before it was stored. It says nothing about profit. */
    val checks: List<String>,
    val state: ArtifactState = ArtifactState.READY,
    val hash: String,
) {
    val id: String get() = "$name@$version"
    internal fun contentHash(): String = hash(kind, formula, steps)
    companion object { internal fun hash(kind: ArtifactKind, formula: String, steps: List<ArtifactStep>): String = Hashing.sha256(kind.name + "\n" + formula + "\n" + steps.joinToString("\n") { it.text }) }
}

@Serializable private class ArtifactFile(val schema: Int = 1, val items: List<Artifact> = emptyList())

/** Why nothing was stored, or the stored artifact. [known] is true when the same content was there before. */
sealed interface ArtifactResult {
    class Stored(val artifact: Artifact, val known: Boolean) : ArtifactResult
    class Refused(val reason: String) : ArtifactResult
}

/** Checks and keeps what was made. [file] null keeps it for this session only. */
class ArtifactFactory(file: File?, private val tools: () -> List<ToolDescriptor>, private val nowMs: () -> Long) {
    private val store = file?.let { P23JsonStore(it, ArtifactFile.serializer(), nowMs = nowMs) }
    private var items: List<Artifact> = emptyList()
    /** Set when the file could not be read or when entries were left out. The file then stays as it is until the next change. */
    var problem: String? = null
        private set
    /** Nothing may be written over a file that could not be read. */
    private var locked = false

    init {
        when (val r = store?.load()) {
            null, is StoreLoadResult.Empty -> Unit
            is StoreLoadResult.Loaded -> {
                // The file may have been changed outside of the app, so its content meets the same checks again.
                items = r.value.items.filter { it.hash == it.contentHash() && fault(it.kind, it.formula, it.steps) == null }
                if (items.size < r.value.items.size) problem = "${r.value.items.size - items.size} stored items did not pass their checks and are left out."
            }
            else -> { locked = true; problem = "The stored formulas and steps cannot be read." }
        }
    }

    @Synchronized fun all(): List<Artifact> = items.sortedByDescending { it.createdMs }

    /** [id] is "name@version", or a name for its newest version that is not retired. */
    @Synchronized fun find(id: String): Artifact? = if ('@' in id) items.firstOrNull { it.id == id } else items.filter { it.name == id && it.state == ArtifactState.READY }.maxByOrNull { it.version }

    /** One formula to calculate or to study: a stored one, or a line of a stored indicator such as my.band.upper. */
    fun formula(id: String): FactorExpression? {
        if (!id.startsWith(PREFIX)) return null
        find(id)?.let { a -> return if (a.kind == ArtifactKind.FORMULA) FactorExpression.parse(a.formula) else null }
        return find(id.substringBeforeLast('.'))?.takeIf { it.kind == ArtifactKind.INDICATOR }?.let { a -> FormulaIndicator.lines(a.formula).firstOrNull { it.name == id.substringAfterLast('.') }?.expression }
    }

    /** Formulas that may use the names of what is stored here. */
    val names = NamedFormulas(::formula)

    /** What a chart draws for a stored formula or indicator. */
    fun drawing(id: String): String? = if (!id.startsWith(PREFIX)) null else find(id)?.takeIf { it.kind != ArtifactKind.WORKFLOW }?.formula

    fun workflows(): List<Artifact> = all().filter { it.kind == ArtifactKind.WORKFLOW && it.state == ArtifactState.READY }

    /** The name that a calculation has already, in the library or here, or null. Scale, offset, sign and another way to write it make no other calculation. */
    fun nameOf(expression: FactorExpression): String? {
        val known = FactorLibrary.all().map { it.id to it.expression } + all().filter { it.kind == ArtifactKind.FORMULA }.map { it.id to FactorExpression.parse(it.formula) }
        return (known.firstOrNull { it.second.signalFingerprint == expression.signalFingerprint } ?: FormulaValues.find(expression, known) { it.second })?.first
    }

    /** [text] is one formula, or two to four named ones that make an indicator. */
    fun saveFormula(name: String, text: String, purpose: String, madeBy: String, taskId: String = ""): ArtifactResult {
        val lines = try { FormulaIndicator.lines(names.written(text)) } catch (e: IllegalArgumentException) { return ArtifactResult.Refused("The formula cannot be read: ${e.message}") }
        // Not a fault of what is stored already, so that nothing disappears from the owner's list.
        lines.firstNotNullOfOrNull { it.expression.unitConflict }?.let { return ArtifactResult.Refused("The formula adds or compares two units: $it") }
        if (lines.size > 1) return saveIndicator(name, lines, purpose, madeBy, taskId)
        val expression = lines.single().expression
        fault(ArtifactKind.FORMULA, expression.text, emptyList())?.let { return ArtifactResult.Refused(it) }
        // One calculation has one name. A copy under another name would look like a second, independent idea.
        nameOf(expression)?.takeIf { it.substringBefore('@') != named(name) }?.let { return ArtifactResult.Refused("This calculation exists already as $it.") }
        return add(name, ArtifactKind.FORMULA, purpose, expression.text, emptyList(), expression.fields.map { it.text }, madeBy, taskId,
            listOf("reads only the bar it is calculated for and earlier ones", "reaches back ${expression.lookback} bars", "changes from bar to bar"))
    }

    private fun saveIndicator(name: String, lines: List<FormulaIndicator.Line>, purpose: String, madeBy: String, taskId: String): ArtifactResult {
        val text = lines.joinToString("; ") { "${it.name} = ${it.expression.text}" }
        fault(ArtifactKind.INDICATOR, text, emptyList())?.let { return ArtifactResult.Refused(it) }
        val parts = lines.map { it.expression.fingerprint }.toSet()
        all().firstOrNull { a -> a.kind == ArtifactKind.INDICATOR && a.name != named(name) && FormulaIndicator.lines(a.formula).map { it.expression.fingerprint }.toSet() == parts }?.let { return ArtifactResult.Refused("This calculation exists already as ${it.id}.") }
        return add(name, ArtifactKind.INDICATOR, purpose, text, emptyList(), lines.flatMap { it.expression.fields }.distinct().map { it.text }, madeBy, taskId,
            listOf("every line reads only the bar it is calculated for and earlier ones", "reaches back ${lines.maxOf { it.expression.lookback }} bars", if (FormulaIndicator.of(text).metadata.pane == IndicatorPane.OVERLAY) "stands on the prices" else "stands in its own pane"))
    }

    fun saveWorkflow(name: String, steps: List<ArtifactStep>, purpose: String, madeBy: String, taskId: String = ""): ArtifactResult {
        val fixed = steps.map { it.copy(args = it.args.toSortedMap()) }
        fault(ArtifactKind.WORKFLOW, "", fixed)?.let { return ArtifactResult.Refused(it) }
        return add(name, ArtifactKind.WORKFLOW, purpose, "", fixed, fixed.map { it.tool }.distinct(), madeBy, taskId,
            listOf("every step is an existing tool with allowed values", "same typed schema at storage and execution", "no step asks for an order"))
    }

    private fun named(name: String) = PREFIX + name.trim().lowercase().removePrefix(PREFIX)

    @Synchronized private fun add(name: String, kind: ArtifactKind, purpose: String, formula: String, steps: List<ArtifactStep>, needs: List<String>, madeBy: String, taskId: String, checks: List<String>): ArtifactResult {
        val full = named(name)
        if (!NAME.matches(full)) return ArtifactResult.Refused("A name has 3 to 40 small letters, digits or underscores.")
        if (purpose.isBlank()) return ArtifactResult.Refused("Say in one sentence what it is for.")
        val versions = items.filter { it.name == full }
        if (versions.any { it.kind != kind }) return ArtifactResult.Refused("$full is already the name of something else.")
        val hash = Artifact.hash(kind, formula, steps)
        versions.firstOrNull { it.hash == hash && it.formula == formula && it.steps == steps }?.let { return ArtifactResult.Stored(it, known = true) }
        if (items.count { it.state == ArtifactState.READY } >= MAX_READY || items.size >= MAX_ITEMS) return ArtifactResult.Refused("There is no room for more than $MAX_READY items. Retire one first.")
        val made = Artifact(full, (versions.maxOfOrNull { it.version } ?: 0) + 1, kind, purpose.trim().take(200), formula, steps, needs, madeBy, taskId, nowMs(), checks, hash = hash)
        return if (write(items + made)) ArtifactResult.Stored(made, known = false) else ArtifactResult.Refused("It cannot be stored on this phone.")
    }

    /** A retired item stays readable by its full ID, so old results can still be explained. */
    @Synchronized fun retire(id: String, retired: Boolean = true): Boolean =
        items.any { it.id == id } && write(items.map { if (it.id == id) it.copy(state = if (retired) ArtifactState.RETIRED else ArtifactState.READY) else it })

    private fun write(next: List<Artifact>): Boolean {
        if (locked || store?.save(ArtifactFile(items = next)) == false) return false
        items = next
        return true
    }

    /** The first reason why this content may not be used, or null. */
    private fun fault(kind: ArtifactKind, formula: String, steps: List<ArtifactStep>): String? = when (kind) {
        ArtifactKind.FORMULA -> {
            val x = try { FactorExpression.parse(formula) } catch (e: IllegalArgumentException) { null }
            when {
                steps.isNotEmpty() -> "A formula has no steps."
                x == null -> "The formula cannot be read."
                x.crossSectional -> "The formula compares several instruments. A chart shows one."
                x.lookback > TimingStudy.MAX_LOOKBACK -> "The formula reaches back more than ${TimingStudy.MAX_LOOKBACK} bars."
                else -> behaviour(x)
            }
        }
        ArtifactKind.INDICATOR -> {
            val lines = try { FormulaIndicator.of(formula).lines } catch (e: IllegalArgumentException) { emptyList() }
            when {
                steps.isNotEmpty() -> "An indicator has no steps."
                lines.size < 2 -> "The indicator cannot be read."
                lines.any { it.expression.lookback > TimingStudy.MAX_LOOKBACK } -> "A line reaches back more than ${TimingStudy.MAX_LOOKBACK} bars."
                else -> lines.firstNotNullOfOrNull { l -> behaviour(l.expression)?.let { "${l.name}: $it" } }
            }
        }
        ArtifactKind.WORKFLOW -> {
            val byName = tools().associateBy { it.name }
            when {
                formula.isNotEmpty() -> "Steps have no formula."
                steps.size !in 1..MAX_STEPS -> "A workflow has 1 to $MAX_STEPS steps."
                steps.distinct().size < steps.size -> "Two steps are the same."
                else -> steps.firstNotNullOfOrNull { step(it, byName[it.tool]) }
            }
        }
    }

    private fun step(s: ArtifactStep, tool: ToolDescriptor?): String? {
        if (tool == null || !tool.simulationOnly || tool.sideEffect != "NONE" || !tool.idempotent ||
            tool.requiredPermission in FORBIDDEN || tool.name in ResearchTools.MAKES) return "${s.tool} cannot be a step."
        val fields = tool.inputFields.associateBy { it.name }
        for ((name, value) in s.args) {
            val f = fields[name]?.takeIf { name !in AgentToolCatalog.FILLED } ?: return "${s.tool}: '$name' cannot be set in a step."
            if (value.length > f.maxLength || value.any { it.isISOControl() }) return "${s.tool}: '$name' is too long or has control characters."
            if (f.allowedValues.isNotEmpty() && value !in f.allowedValues) return "${s.tool}: '$name' has a value that is not allowed."
            if (f.minNumber != null || f.maxNumber != null) value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= (f.minNumber ?: it) && it <= (f.maxNumber ?: it) } ?: return "${s.tool}: '$name' is out of range."
        }
        val external = tool.inputFields.filter { it.name !in AgentToolCatalog.FILLED }
        external.firstOrNull { it.required && it.name !in s.args }?.let { return "${s.tool} needs '${it.name}'." }
        return ToolSchema.problem(tool.copy(inputFields = external), s.args)?.let { "${s.tool}: $it" }
    }

    /** Calculates the formula on invented bars, once whole and once cut off: later bars must not change a value. */
    private fun behaviour(x: FactorExpression): String? {
        fun values(bars: List<Candle>) = FactorEngine.evaluate(x, FactorPanel.of("CHECK", bars, tradedVolume = true)).single()
        return try {
            val whole = values(TEST_BARS)
            val part = values(TEST_BARS.take(CUT))
            val known = whole.filter { it.isFinite() }
            when {
                (0 until CUT).any { whole[it] != part[it] && !(whole[it].isNaN() && part[it].isNaN()) } -> "The formula reads later bars."
                known.size < TEST_BARS.size / 4 -> "The formula has a value on too few bars."
                known.max() - known.min() <= 1e-12 * maxOf(1.0, kotlin.math.abs(known.max())) -> "The formula always gives the same value."
                else -> null
            }
        } catch (e: RuntimeException) { "The formula cannot be calculated: ${e.message}" }
    }

    companion object {
        const val PREFIX = "my."
        const val MAX_STEPS = 12
        const val MAX_READY = 200
        private const val MAX_ITEMS = 1_000
        private val NAME = Regex("my\\.[a-z0-9_]{3,40}")
        /** A stored list of steps can never ask for an order, change the chart or store something new. */
        private val FORBIDDEN = setOf(ToolPermission.PAPER_REQUEST, ToolPermission.PAPER_READ, ToolPermission.LEARNING_READ, ToolPermission.VECTORBT_RESEARCH, ToolPermission.TEMPLATE_PROPOSE, ToolPermission.CHART_PROPOSE, ToolPermission.ARTIFACT_WRITE)
        private const val CUT = 300
        private val TEST_BARS: List<Candle> by lazy {
            val r = Random(20_261_223L)
            val futures = MadeFutures(7L)
            val other = MadeOther(7L)
            var p = 100.0
            List(400) { i ->
                val open = p
                p *= Math.exp(0.01 * r.nextGaussian())
                val volume = 100.0 + r.nextInt(100)
                Candle(1_600_000_000_000L / 3_600_000 * 3_600_000 + i * 3_600_000L, open, maxOf(open, p) * (1 + 0.004 * r.nextDouble()), minOf(open, p) * (1 - 0.004 * r.nextDouble()), p, volume,
                    tradedValue = volume * (open + p) / 2, boughtVolume = volume * (0.3 + 0.4 * r.nextDouble()), futures = futures.next(), other = other.next())
            }
        }
    }
}
