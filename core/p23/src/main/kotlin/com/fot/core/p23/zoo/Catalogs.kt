package com.fot.core.p23.zoo

import com.fot.core.autonomous.regime.AdxEmaRegimeModel
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.dna.Gene
import com.fot.core.p23.omega.dna.GeneKind
import com.fot.core.p23.omega.dna.Sides
import com.fot.core.p23.omega.dna.StrategyDna
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCatalog
import com.fot.core.p23.agent.ToolCapabilityReport
import com.fot.core.p23.agent.ToolCapabilityState
import com.fot.core.p23.agent.factory.Artifact
import com.fot.core.p23.agent.factory.ArtifactKind
import com.fot.core.p23.agent.factory.ArtifactState
import com.fot.core.p23.agent.knowledge.KnownThing
import com.fot.core.p23.quant.pattern.KnownPattern
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.QxBrainRegistry
import com.fot.core.p23.qx.QxRecipeCompiler
import com.fot.core.p23.qx.QxRecipeFamily
import com.fot.core.p23.qx.QxSpecialists
import com.fot.core.p23.qx.QxStrategyRecipe
import com.fot.core.p23.qx.evolution.LevelModelVersion
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.dsl.RuleShape
import com.fot.core.strategy.dsl.RuleText
import com.fot.core.strategy.model.StrategyDefinition

/** The catalogs of FOT. [what] says what one entry is, and when two names are one entry. */
enum class CatalogKind(val label: String, val what: String) {
    ALPHA("Alpha Zoo", "Formulas that may say something about the next move. Two are one entry when one is the other times a number, plus a number."),
    PATTERN("Pattern Zoo", "Shapes with a name that FOT finds and tests. Two are one entry when they are found on the same bars. Shapes without a name belong to one market and are searched there, so none is counted here."),
    STRATEGY("Strategy Zoo", "Rules with an entry, an exit, a stop and a target. Two are one entry when they trade on the same bars."),
    ALGORITHM("Algorithm Zoo", "The parts of FOT that do the work. A part counts once, however many roles of Master AI use it."),
    MODEL("Model Zoo", "Small models that run on this phone. Two are one entry when they say the same wherever both say something. The language model is chosen in Settings and is none of them."),
    INDICATOR("Indicator Library", "Lines for the chart. Two are one entry when they draw the same lines."),
    SKILL("Skill Library", "What Master AI can take on: a job with its tools and permissions, or steps that were stored."),
    TOOL("Tool Registry", "The calls that Master AI may ask for. FOT checks every one before it runs."),
    KNOWLEDGE("Knowledge Vault", "What knowledge packs and own research say. The same result on the same data is one entry."),
    NEGATIVE("Negative Knowledge", "What was tried and did not hold. Nobody has to try it again."),
}

/** One thing. [also] holds the other names under which it exists. */
class CatalogEntry(val id: String, val label: String, val detail: String, val also: List<String> = emptyList())

/** Every thing once. */
class Catalog(val kind: CatalogKind, val entries: List<CatalogEntry>) {
    val names: Int get() = entries.sumOf { 1 + it.also.size }

    fun search(text: String): List<CatalogEntry> = text.trim().let { t ->
        if (t.isEmpty()) entries else entries.filter { e -> e.id.contains(t, true) || e.label.contains(t, true) || e.detail.contains(t, true) || e.also.any { it.contains(t, true) } }
    }
}

/**
 * Counts what FOT really has. An entry is known by what it does, not by its name: a formula by its values, a rule by its
 * conditions, an indicator by its lines, a role by the code that works for it. The tests of these parts compare all
 * pairs, so a new name for an old thing is noticed.
 */
object Catalogs {
    /** [artifacts], [strategies] and [models] are what this phone made, and [tools] says which calls can run on it. */
    fun read(tools: List<ToolCapabilityReport>, artifacts: List<Artifact>, known: List<KnownThing>, strategies: List<StrategyDefinition>, models: List<LevelModelVersion>): List<Catalog> {
        val own = artifacts.filter { it.state == ArtifactState.READY }
        return CatalogKind.entries.map { kind ->
            Catalog(kind, when (kind) {
                CatalogKind.ALPHA -> alphas(own.filter { it.kind == ArtifactKind.FORMULA })
                CatalogKind.PATTERN -> KnownPattern.entries.map { CatalogEntry(it.name, it.label, "${it.family.label}. ${it.rule}") }
                CatalogKind.STRATEGY -> strategies(strategies)
                CatalogKind.ALGORITHM -> algorithms()
                CatalogKind.MODEL -> MODELS + models.groupBy { it.model }.values.map { same ->
                    val m = same.first()
                    CatalogEntry(m.id, "Level model ${m.number} of ${m.symbol} ${m.timeframe.label}", "Trained on ${m.visits} visits to price levels. ${if (m.better) "It beat both baselines inside its study." else "It did not beat both baselines inside its study."}", same.drop(1).map { "Level model ${it.number} of ${it.symbol} ${it.timeframe.label}" })
                }
                CatalogKind.INDICATOR -> indicators() + stored(own, ArtifactKind.INDICATOR)
                CatalogKind.SKILL -> AgentSkills.all.groupBy { it.toolNames.toSet() to it.permissions }.values.map { same -> CatalogEntry(same[0].id, same[0].title, "${same[0].role} Tools: ${same[0].toolNames.joinToString()}.", same.drop(1).map { it.title }) } +
                    stored(own, ArtifactKind.WORKFLOW)
                CatalogKind.TOOL -> AgentToolCatalog.all.map { tool ->
                    val state = tools.firstOrNull { it.name == tool.name }?.state
                    CatalogEntry(tool.name, tool.name, tool.description + if (state == ToolCapabilityState.AVAILABLE || state == ToolCapabilityState.CONFIGURED) "" else " It cannot be used here.")
                }
                CatalogKind.KNOWLEDGE, CatalogKind.NEGATIVE -> known.filter { it.negative == (kind == CatalogKind.NEGATIVE) }
                    .map { k -> CatalogEntry(k.ref, k.title, "${k.text} ${k.evidence}." + if (k.repeats > 0) " The same came out ${k.repeats} more times." else "") }
            })
        }
    }

    /** A stored formula that says the same as one of the library is a further name for it. */
    private fun alphas(own: List<Artifact>): List<CatalogEntry> {
        val left = own.groupBy { FactorExpression.parse(it.formula).signalFingerprint }.toMutableMap()
        val library = FactorLibrary.signals.map { group ->
            val mine = group.map { it.expression.signalFingerprint }.distinct().flatMap { left.remove(it).orEmpty() }
            val needs = group[0].needs.joinToString("; ") { it.text }
            CatalogEntry(group[0].id, group[0].id, group[0].expression.text + if (needs.isEmpty()) "" else ". Needs $needs.", group.drop(1).map { it.id } + mine.map { it.id })
        }
        return library + left.values.map(::stored)
    }

    private fun stored(own: List<Artifact>, kind: ArtifactKind): List<CatalogEntry> = own.filter { it.kind == kind }.groupBy { it.hash }.values.map(::stored)

    private fun stored(same: List<Artifact>): CatalogEntry {
        val a = same.first()
        return CatalogEntry(a.id, a.id, "${a.purpose.trimEnd('.')}. Made by ${a.madeBy}. " + if (a.kind == ArtifactKind.WORKFLOW) a.steps.joinToString("; ") { it.text } else a.formula, same.drop(1).map { it.id })
    }

    private fun indicators(): List<CatalogEntry> = IndicatorRegistry.all.map { it.metadata }.filter { it.id !in IndicatorRegistry.special }
        .map { CatalogEntry(it.id, it.name, it.description, IndicatorRegistry.otherNames(it.id)) }

    /** Every rule that the app brings, with typical settings for the families that missions and Master AI fill in. */
    fun builtInStrategies(): List<StrategyDefinition> = with(ResearchStrategyFactory) {
        listOf(baseTrend(), stopModelCandidate(baseTrend()), structureMomentumCandidate()) + filters.map { withFilter(baseTrend(), it) } + StrategyCatalog.examples() + QxRecipeFamily.entries.map { family ->
            val score = family == QxRecipeFamily.FACTOR_SCORE
            // When the averages cross, RSI is above 50 nearly always. The condition says something from a higher value on.
            val rsi = when (family) { QxRecipeFamily.RSI_REVERSION -> 30; QxRecipeFamily.EMA_RSI_CONFIRM -> 60; else -> 50 }
            val recipe = if (family == QxRecipeFamily.DNA) QxStrategyRecipe.of(StrategyDna(Sides.BOTH, Gene(GeneKind.SWEEP), listOf(Gene(GeneKind.TREND_SIDE)), Gene(GeneKind.AVERAGE_LOST)), "A family of rules. A mission builds them from fixed parts.", "It may have no effect at all.")
                else QxStrategyRecipe(family, 20, 50, 14, rsi, 2.0, 2.0, "A family of rules. A mission or Master AI chooses the settings.", "It may have no effect at all.",
                formula = if (score) "delta(close, 5) / close" else "", scoreBars = if (score) 60 else 0, entryScore = if (score) 1.0 else 0.0)
            QxRecipeCompiler.compile(QxAiDraft("catalog", "CATALOG", Timeframe.H1, "fot", "catalog", recipe), AssetClass.METAL, 1L).copy(name = FAMILIES.getValue(family), version = "family")
        }
    }

    private fun strategies(own: List<StrategyDefinition>): List<CatalogEntry> =
        (builtInStrategies().map { it to it.name } + own.map { it to "${it.name}, version ${it.version}" }).groupBy { RuleShape.of(it.first) }.values.map { same ->
            val (s, name) = same.first()
            CatalogEntry("${s.id}@${s.version}", name, RuleText.parts(s).joinToString("; ") { (part, text) -> "$part: $text" }, same.drop(1).map { it.second })
        }

    private fun algorithms(): List<CatalogEntry> {
        val roles = LinkedHashMap<String, MutableList<String>>()
        for (work in QxSpecialists.all) for (engine in work.engines) roles.getOrPut(engine) { ArrayList() } += checkNotNull(QxBrainRegistry.get(work.roleId)).name
        return roles.map { (engine, names) -> CatalogEntry(engine, words(engine.substringAfterLast('.')), "Works for ${names.joinToString()}.") }
    }

    /** The name of a part in words: QxMasterCoordinator is "Master coordinator". */
    private fun words(name: String): String = name.removePrefix("Qx").split(Regex("(?<=[a-z])(?=[A-Z])"))
        .joinToString(" ") { w -> w.uppercase().takeIf { it in SHORT } ?: w.lowercase() }.replaceFirstChar(Char::uppercase)

    private val SHORT = setOf("ADX", "AI", "CFTC", "CSCV", "DOM", "EMA")

    private val FAMILIES = mapOf(
        QxRecipeFamily.EMA_CROSS to "Crossing of two averages", QxRecipeFamily.EMA_RSI_CONFIRM to "Crossing of two averages with RSI", QxRecipeFamily.RSI_REVERSION to "RSI comes back",
        QxRecipeFamily.FACTOR_SCORE to "A formula far from its mean", QxRecipeFamily.LEVEL_BOUNCE to "Visit to a support", QxRecipeFamily.DNA to "Built from parts",
    )

    // Not read from RegimeModels: the second form is in that list only after its first use.
    private val MODELS = listOf(
        CatalogEntry(AdxEmaRegimeModel.tag, "Market state", "Says from trend and strength of the last bars whether a market rises, falls or stays in a range. A second form adds how restless the market is and whether it leaves its range.",
            listOf("Market state with its details")),
        CatalogEntry("level-model", "Outcome of a visit to a level", "Logistic regression that starts from the known chance. It is trained for one market and bar length."),
        CatalogEntry("price-range", "Range of the next bars", "One of the earlier moves of the same length. Which one follows how often the last ranges held."),
    )
}
