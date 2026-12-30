package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.execution.CatalogLoad
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.marketdata.MarketDataService
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.formulaFields
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider
import com.fot.core.p23.marketdata.catalog.DatasetCatalog
import com.fot.core.p23.quant.MarketChange
import com.fot.core.p23.quant.MarketChanges
import com.fot.core.p23.quant.level.LevelFeature
import com.fot.core.p23.quant.level.LevelModel
import com.fot.core.p23.quant.level.LevelModelParameters
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.quant.level.LevelTest
import com.fot.core.p23.qx.QxLevelResearch
import com.fot.core.p23.qx.StudyClaims
import com.fot.core.p23.qx.mission.ResearchGoal
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** One trained version of the small model that says how likely a visited level reverses the price. */
@Serializable
data class LevelModelVersion(
    override val id: String = "",
    /** Counts the versions of one market and bar length. */
    val number: Int,
    val symbol: String,
    val assetClass: AssetClass,
    val timeframe: Timeframe,
    val study: String,
    val datasetId: String,
    val fingerprint: String,
    val trainedFromMs: Long,
    /** Open time of the last bar it was trained on. */
    val trainedToMs: Long,
    /** The first bar that no research had read when it was trained. */
    val knownToMs: Long,
    val visits: Int,
    val exchangeVolume: Boolean,
    val model: LevelModelParameters,
    /** The average of the same visits on top of their chance: a baseline that never changes. */
    val average: LevelModelParameters,
    /** Log loss inside the study, on visits after the ones that each part was trained on. */
    val lossModel: Double,
    val lossChance: Double,
    val lossAverage: Double,
    /** It beat both baselines inside the study. Only then is it worth a test on new bars. */
    val better: Boolean,
    val parentId: String,
    override val atMs: Long,
) : Sealed<LevelModelVersion> {
    override val order: Long get() = number.toLong()
    override fun withId(id: String) = copy(id = id)
}

/** Predictions of about the same size: what the model said on average, and how often it came true. */
@Serializable
data class CalibrationGroup(val visits: Int, val predicted: Double, val happened: Double)

/** The predictions of a model on visits that no research had read. */
@Serializable
data class LevelModelTest(
    override val id: String = "",
    val modelId: String,
    /** The model in use at that time, or empty. */
    val opponentId: String,
    val look: Int,
    val datasetId: String,
    val fingerprint: String,
    val fromMs: Long,
    val toMs: Long,
    val visits: Int,
    val lossModel: Double,
    val lossChance: Double,
    val lossAverage: Double,
    val lossOpponent: Double?,
    /** Mean improvement over the strongest baseline, and its range. */
    val gain: Double,
    val low: Double,
    val high: Double,
    override val outcome: ForwardOutcome,
    val market: List<MarketChange> = emptyList(),
    override val atMs: Long,
    override val level: Double? = null,
    /** How likely chance alone gives such an improvement over the strongest baseline. */
    val chance: Double? = null,
    /** From the lowest predictions to the highest. Empty in tests of earlier versions and with too few visits. */
    val calibration: List<CalibrationGroup> = emptyList(),
) : Sealed<LevelModelTest>, NewBarsTest {
    /** Mean distance between what was predicted and what happened, or null when it was not measured. */
    val calibrationError: Double? get() = calibration.sumOf { it.visits }.takeIf { it > 0 }?.let { n -> calibration.sumOf { abs(it.predicted - it.happened) * it.visits } / n }
    override val subject: String get() = "level-model:$modelId"
    override val order: Long get() = toMs
    override fun withId(id: String) = copy(id = id)
}

fun levelModelTests(directory: File) = SealedRecords(File(directory, "tests"), LevelModelTest.serializer())

/** The owner chose a model for a market, or none with an empty [modelId]. The last choice counts. */
@Serializable
data class LevelModelChoice(override val id: String = "", val symbol: String, val timeframe: Timeframe, val modelId: String, val number: Long, override val atMs: Long) : Sealed<LevelModelChoice> {
    override val order: Long get() = number
    override fun withId(id: String) = copy(id = id)
}

/** What the model in use says about a chart. */
sealed interface LevelAnswer {
    data class None(val reason: String) : LevelAnswer
    /** The latest visited level whose outcome is still open. [probability] and [chance] are those of a reversal. */
    class Open(val support: Boolean, val level: Double, val barsAgo: Int, val chance: Double, val probability: Double, val model: LevelModelVersion, val test: LevelModelTest) : LevelAnswer
}

/**
 * Keeps every trained level model, tests it on new bars against fixed baselines and against the model in
 * use, and lets the owner choose or go back. A model only informs. It opens no trade and changes no rule.
 */
class LevelModels(directory: File, private val catalog: DatasetCatalog, private val developmentLimit: (String) -> Long?, private val seenUntil: (symbol: String, datasetId: String) -> Long?,
    private val memory: ResearchMemoryStore, private val tests: SealedRecords<LevelModelTest> = levelModelTests(directory), private val budget: ErrorLedger = ErrorLedger(tests::all),
    private val boundedLimit: ((String, Long) -> Long?)? = null,
    private val nowMs: () -> Long = System::currentTimeMillis) {
    private val versions = SealedRecords(File(directory, "versions"), LevelModelVersion.serializer())
    private val choices = SealedRecords(File(directory, "choices"), LevelModelChoice.serializer())

    /** Everything that is stored. */
    class State(val versions: List<LevelModelVersion>, val tests: List<LevelModelTest>, val choices: List<LevelModelChoice>) {
        fun inUse(symbol: String, timeframe: Timeframe): LevelModelVersion? =
            choices.lastOrNull { ResearchGoal.plain(it.symbol) == ResearchGoal.plain(symbol) && it.timeframe == timeframe }?.let { c -> versions.firstOrNull { it.id == c.modelId } }
        fun test(modelId: String): LevelModelTest? = tests.lastOrNull { it.modelId == modelId }
        /** The model that was in use before the present one and may still be used, or null. */
        fun before(symbol: String, timeframe: Timeframe): LevelModelVersion? {
            val now = inUse(symbol, timeframe)?.id
            return choices.filter { ResearchGoal.plain(it.symbol) == ResearchGoal.plain(symbol) && it.timeframe == timeframe }.asReversed()
                .firstOrNull { it.modelId.isNotEmpty() && it.modelId != now && usable(it.modelId) }?.let { c -> versions.firstOrNull { it.id == c.modelId } }
        }
        /** It passed a test on new bars, and the last test did not say the opposite. */
        fun usable(modelId: String): Boolean = tests.any { it.modelId == modelId && it.outcome == ForwardOutcome.BETTER } && test(modelId)?.outcome != ForwardOutcome.WORSE
    }

    /** Null when a file is damaged. Then nothing is trained, tested or used. */
    fun state(): State? {
        return State(versions.all() ?: return null, tests.all() ?: return null, choices.all() ?: return null)
    }

    /** Trains a version on all visits of a finished study. Null when it is already there or cannot be stored. */
    @Synchronized fun learn(done: QxLevelResearch.Result.Done): LevelModelVersion? {
        val state = state() ?: return null
        val datasetId = done.series.datasetId ?: return null
        val manifest = catalog.get(datasetId) ?: return null
        val bars = done.series.candles
        val step = done.series.timeframe.minutes * 60_000L
        val same = state.versions.filter { ResearchGoal.plain(it.symbol) == ResearchGoal.plain(manifest.instrument) && it.timeframe == done.series.timeframe }
        val from = bars.first().openTimeEpochMs
        val to = bars.last().openTimeEpochMs
        if (same.any { it.study == LevelStudy.VERSION && it.fingerprint == manifest.fingerprint && it.trainedFromMs == from && it.trainedToMs == to }) return null
        val features = done.study.modelFeatures
        val (model, average) = LevelStudy.fit(done.study.tests, features.size)
        val m = done.study.model
        return versions.add(LevelModelVersion(number = (same.maxOfOrNull { it.number } ?: 0) + 1, symbol = manifest.instrument, assetClass = manifest.assetClass, timeframe = done.series.timeframe,
            study = LevelStudy.VERSION, datasetId = datasetId, fingerprint = manifest.fingerprint, trainedFromMs = from, trainedToMs = to,
            knownToMs = maxOf(to + step, seenUntil(manifest.instrument, datasetId) ?: return null), visits = done.study.tests.size, exchangeVolume = LevelFeature.VOLUME in features,
            model = model.parameters(features), average = average.parameters(emptyList()), lossModel = m.lossModel, lossChance = m.lossChance, lossAverage = m.lossAverage, better = m.better,
            parentId = same.lastOrNull()?.id.orEmpty(), atMs = nowMs()))
    }

    sealed interface Result {
        data class Done(val text: String) : Result
        data class Refused(val reason: String) : Result
    }

    @Synchronized fun test(modelId: String): Result {
        fun no(reason: String) = Result.Refused(reason)
        val state = state() ?: return no(DAMAGED)
        val v = state.versions.firstOrNull { it.id == modelId } ?: return no("This model is not on this phone.")
        if (!v.better) return no("This model did not beat chance inside its own study, so it is not tested on new bars.")
        val rival = state.inUse(v.symbol, v.timeframe)?.takeIf { it.id != modelId && it.model.features == v.model.features }
        fun known(x: LevelModelVersion) = maxOf(x.knownToMs, state.tests.lastOrNull { it.modelId == x.id && it.outcome == ForwardOutcome.BETTER }?.let { it.toMs + x.timeframe.minutes * 60_000L } ?: 0L)
        val from = maxOf(known(v), rival?.let(::known) ?: 0L)
        val features = features(v) ?: return no(OTHER_VERSION)
        val data = NewBars(catalog, developmentLimit).after(v.symbol, v.timeframe, from, WARM_UP, 1, features.flatMapTo(HashSet()) { it.reads }, boundedLimit = boundedLimit)
            ?: return no("There are no new bars of ${v.symbol} ${v.timeframe.label} after ${MarketDataService.formatUtc(from)}. Import a newer history of this market.")
        val models = listOf(v.model to features, v.average to emptyList()) + listOfNotNull(rival?.let { it.model to features })
        val (own, average) = models.map { (p, f) -> LevelModel.of(p, f) ?: return no(OTHER_VERSION) }.let { it[0] to it[1] }
        val other = rival?.let { LevelModel.of(it.model, features) }
        val visits = LevelStudy.visits(data.series, features).tests.filter { it.index >= data.first }
        val mine = state.tests.filter { it.modelId == modelId }.takeLastWhile { it.outcome != ForwardOutcome.BETTER }
        val fresh = visits.size - (mine.lastOrNull()?.takeIf { it.fromMs >= from }?.visits ?: 0)
        if (fresh < MIN_VISITS) return no("There are $fresh new visits to levels" + (if (mine.isEmpty()) "" else " since the last test") + ". A test needs $MIN_VISITS.")
        fun losses(p: (LevelTest) -> Double) = DoubleArray(visits.size) { LevelStudy.loss(p(visits[it]), visits[it].reversed) }
        val model = losses { own.probability(it) }
        val baselines = listOfNotNull(losses { it.chance }, losses { average.probability(it) }, other?.let { o -> losses { o.probability(it) } })
        val look = mine.size + 1
        val level = budget.level("level-model:$modelId") ?: return no("An earlier test cannot be read, so it is not known how much luck this one may have.")
        val ranges = baselines.map { base ->
            BlockBootstrap.meanTest(DoubleArray(visits.size) { base[it] - model[it] }, ForwardVerdict.tail(look), RUNS, SEED, StatPolicy.DEFAULT) ?: return no("There are too few visits.")
        }
        // The strongest baseline is the one it improves on least.
        val hardest = ranges.indices.minBy { ranges[it].low }
        val chance = ranges.maxOf { it.chance }
        val outcome = when {
            chance <= ForwardVerdict.tail(look, level) -> ForwardOutcome.BETTER
            ranges.any { it.high < 0 } -> ForwardOutcome.WORSE
            else -> ForwardOutcome.UNDECIDED
        }
        val candles = data.series.candles
        val recent = candles.subList(data.first, candles.size)
        val history = (CatalogSeriesProvider(catalog).loadRange(v.datasetId, v.trainedFromMs, v.trainedToMs) as? CatalogLoad.Found)?.series?.candles.orEmpty()
        val t = tests.add(LevelModelTest(modelId = modelId, opponentId = rival?.id.orEmpty(), look = look, datasetId = data.datasetId, fingerprint = data.fingerprint, fromMs = recent.first().openTimeEpochMs,
            toMs = recent.last().openTimeEpochMs, visits = visits.size, lossModel = model.average(), lossChance = baselines[0].average(), lossAverage = baselines[1].average(),
            lossOpponent = if (other != null) baselines[2].average() else null, gain = baselines[hardest].average() - model.average(), low = ranges[hardest].low, high = ranges[hardest].high, outcome = outcome,
            market = MarketChanges.compare(history, recent), atMs = nowMs(), level = level, chance = chance,
            calibration = calibration(visits.map { own.probability(it) to it.reversed }))) ?: return no("The test could not be saved, so its result does not count.")
        val text = describe(t, rival)
        StudyClaims(KnowledgeLedger(memory, nowMs), "level-model:${t.id}", "level-models", listOf(t.datasetId), v.symbol,
            ClaimEvidenceContext(v.symbol, v.assetClass, v.timeframe.label, sampleUnit = "level visits", dataToMs = t.toMs + v.timeframe.minutes * 60_000L), look, listOf("No costs are deducted."))
            .add("Level model ${v.number} of ${v.symbol} ${v.timeframe.label}: $text", when (outcome) {
                ForwardOutcome.BETTER -> ResearchMemoryCategory.VERIFIED_FINDING
                ForwardOutcome.WORSE -> ResearchMemoryCategory.REJECTED_HYPOTHESIS
                ForwardOutcome.UNDECIDED -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
            }, if (outcome == ForwardOutcome.WORSE) KnowledgeSubject.NEGATIVE else KnowledgeSubject.ALGORITHM, "level:model-${v.number}")
        return Result.Done(text)
    }

    /** The owner uses [modelId] from now on, or an earlier model again. */
    @Synchronized fun use(modelId: String): Result {
        val state = state() ?: return Result.Refused(DAMAGED)
        val v = state.versions.firstOrNull { it.id == modelId } ?: return Result.Refused("This model is not on this phone.")
        if (!state.usable(modelId)) return Result.Refused("Only a model that did better than chance on new bars can be used.")
        return choose(state, v.symbol, v.timeframe, modelId, "Model ${v.number} is used for ${v.symbol} ${v.timeframe.label} from now on.")
    }

    /** Back to the model that was in use before. The records of both stay. */
    @Synchronized fun back(symbol: String, timeframe: Timeframe): Result {
        val before = (state() ?: return Result.Refused(DAMAGED)).before(symbol, timeframe) ?: return Result.Refused("No earlier model of $symbol ${timeframe.label} can be used.")
        return use(before.id)
    }

    @Synchronized fun stop(symbol: String, timeframe: Timeframe): Result {
        val state = state() ?: return Result.Refused(DAMAGED)
        return choose(state, symbol, timeframe, "", "No level model is used for $symbol ${timeframe.label} any more.")
    }

    private fun choose(state: State, symbol: String, timeframe: Timeframe, modelId: String, text: String): Result =
        if (choices.add(LevelModelChoice(symbol = symbol, timeframe = timeframe, modelId = modelId, number = state.choices.size + 1L, atMs = nowMs())) != null) Result.Done(text)
        else Result.Refused("The choice could not be saved.")

    /** Reads only the bars it is given, so they must be closed. */
    fun forecast(series: MarketSeries): LevelAnswer {
        fun no(reason: String) = LevelAnswer.None(reason)
        if (series.isSynthetic) return no("The prices of this chart are not real.")
        val state = state() ?: return no(DAMAGED)
        val v = state.inUse(series.symbol, series.timeframe) ?: return no("No level model is in use for ${series.symbol} ${series.timeframe.label}.")
        val test = state.test(v.id)?.takeIf { state.usable(v.id) } ?: return no("Model ${v.number} failed its last test on new bars.")
        val features = features(v) ?: return no(OTHER_VERSION)
        val given = series.formulaFields
        features.flatMap { it.reads }.firstOrNull { it !in given }?.let { return no("Model ${v.number} needs ${it.need}, which this chart does not have.") }
        val model = LevelModel.of(v.model, features) ?: return no(OTHER_VERSION)
        val bars = series.candles.takeLast(FORECAST_BARS)
        val open = LevelStudy.visits(series.copy(candles = bars), features).open ?: return no("No visited level is open now.")
        return LevelAnswer.Open(open.support, open.level, bars.lastIndex - open.index, open.chance, model.probability(open), v, test)
    }

    companion object {
        const val MIN_VISITS = 60
        private const val DAMAGED = "A saved model record cannot be read, so no model is trained, tested or used."
        private const val OTHER_VERSION = "This model was made by another version of the app."

        /** The features that the model was fitted on, or null when this version does not know one of them. */
        private fun features(v: LevelModelVersion): List<LevelFeature>? =
            v.model.features.map { name -> LevelFeature.entries.firstOrNull { it.name == name } ?: return null }

        /** A level counts for 500 bars, and the features look back 100. */
        private const val WARM_UP = 700
        private const val FORECAST_BARS = 2_000
        private const val RUNS = 5_000
        private const val SEED = 20_261_201L

        /** Groups of equal size from the lowest prediction to the highest, so no group rests on a few visits only. */
        internal fun calibration(said: List<Pair<Double, Boolean>>): List<CalibrationGroup> {
            val groups = minOf(GROUPS, said.size / MIN_IN_GROUP)
            if (groups < 2) return emptyList()
            val sorted = said.sortedBy { it.first }
            return List(groups) { g -> sorted.subList(g * sorted.size / groups, (g + 1) * sorted.size / groups) }.map { part -> CalibrationGroup(part.size, part.sumOf { it.first } / part.size, part.count { it.second }.toDouble() / part.size) }
        }

        private const val GROUPS = 5
        private const val MIN_IN_GROUP = 20

        private fun describe(t: LevelModelTest, rival: LevelModelVersion?): String {
            val word = when (t.outcome) {
                ForwardOutcome.BETTER -> "Better than chance and better than every baseline on new bars."
                ForwardOutcome.WORSE -> "Worse than a baseline on new bars."
                ForwardOutcome.UNDECIDED -> "The new bars do not show whether it predicts better."
            }
            return word + String.format(Locale.ROOT, " Log loss on %d visits: model %.4f, chance %.4f, average %.4f", t.visits, t.lossModel, t.lossChance, t.lossAverage) +
                (if (rival != null) String.format(Locale.ROOT, ", model %d in use %.4f", rival.number, t.lossOpponent) else "") + "." +
                if (t.chance != null && t.level != null) " " + ForwardVerdict.luck(t.chance, ForwardVerdict.tail(t.look, t.level)) else ""
        }
    }
}
