package com.fot.core.p23.omega.engine

/** What the research of this phone knows about one market. The mission engine fills it from its saved records. */
data class ResearchState(
    val asOfMs: Long, val symbol: String, val timeframe: String,
    /** Every rule or formula that was ever tried here, also the rejected ones. */
    val trials: Int,
    val ideas: List<IdeaView>, val formulas: List<FormulaView>, val variants: List<VariantView>, val lessons: List<LessonView>,
    /** Every formula that was tried here. [formulas] names only the ones that a mission kept. */
    val formulasTried: Int = formulas.size,
)

enum class IdeaStatus(val label: String) { OPEN("Open"), RUNNING("Running"), SUPPORTED("Supported"), REFUTED("Refuted"), INCONCLUSIVE("Not decided") }
/** [value] is what a test of it may teach, from 0 to 1; see `ResearchDirector`. */
data class IdeaView(val id: String, val claim: String, val status: IdeaStatus, val value: Double)
/** [first] and [later] are the rank correlations with the next move on the first and the later part of the training data. */
data class FormulaView(val text: String, val size: Int, val first: Double, val later: Double, val held: Boolean)
data class VariantView(val id: String, val parents: List<String>, val change: String, val cell: String, val onFront: Boolean, val rejected: String?)
data class LessonView(val claim: String, val context: String, val reason: String, val again: String)

data class DiscoveryReading(val next: List<IdeaView>, val decided: Int, val trials: Int)
/** Which open question is worth the next experiment. */
object DiscoveryEngine : OmegaEngine<DiscoveryReading>(EngineId.DISCOVERY, 1, setOf(Need.RESEARCH), 0) {
    override fun compute(x: EngineInput): Computed<DiscoveryReading> {
        val r = x.research!!
        return Computed(DiscoveryReading(r.ideas.filter { it.status == IdeaStatus.OPEN }.sortedByDescending { it.value }.take(10), r.ideas.count { it.status in setOf(IdeaStatus.SUPPORTED, IdeaStatus.REFUTED) }, r.trials), emptyList(),
            "${r.trials} trials were counted. The more trials, the better the best one looks by luck alone.")
    }
}

data class FormulaReading(val held: List<FormulaView>, val tried: Int)
/** Formulas that also held on data that did not choose them. */
object FormulaEngine : OmegaEngine<FormulaReading>(EngineId.FORMULAS, 2, setOf(Need.RESEARCH), 0) {
    override fun compute(x: EngineInput): Computed<FormulaReading> {
        val f = x.research!!.formulas
        val tried = maxOf(x.research.formulasTried, f.size)
        return Computed(FormulaReading(f.filter { it.held }.sortedWith(compareBy({ it.size }, { -kotlin.math.abs(it.later) })), tried), emptyList(), if (tried == 0) "No formula was tried here." else "${f.count { it.held }} of $tried formulas held on the later part of the training data. The holdout has not seen them.")
    }
}

data class EvolutionReading(val front: List<VariantView>, val cells: Int, val rejected: Int)
/** The variants that no other one beats in every aim, and how different they are. */
object EvolutionEngine : OmegaEngine<EvolutionReading>(EngineId.EVOLUTION, 1, setOf(Need.RESEARCH), 0) {
    override fun compute(x: EngineInput): Computed<EvolutionReading> {
        val v = x.research!!.variants
        return Computed(EvolutionReading(v.filter { it.onFront }, v.filter { it.rejected == null }.map { it.cell }.distinct().size, v.count { it.rejected != null }), emptyList(), if (v.isEmpty()) "No variant was made here." else "The variants were compared on training data only.")
    }
}

data class LearningReading(val lessons: List<LessonView>)
/** What did not work in this market, and when it may be tried again. */
object LearningEngine : OmegaEngine<LearningReading>(EngineId.LEARNING, 1, setOf(Need.RESEARCH), 0) {
    override fun compute(x: EngineInput): Computed<LearningReading> = Computed(LearningReading(x.research!!.lessons), emptyList(), "A failure counts for its market and time, not for every market.")
}
