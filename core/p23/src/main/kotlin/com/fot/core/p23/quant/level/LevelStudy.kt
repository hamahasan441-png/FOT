package com.fot.core.p23.quant.level

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.BlockBootstrap
import com.fot.core.autonomous.stats.StatMath
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.indicators.LevelVisit
import com.fot.core.indicators.SwingLevels
import com.fot.core.indicators.factor.FactorEngine
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorPanel
import com.fot.core.model.Candle
import com.fot.core.p23.quant.factor.FactorScore
import com.fot.core.p23.quant.factor.RankCorrelation
import com.fot.core.p23.quant.factor.RankIc
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/** What is known at the close of a bar that visits a level. */
enum class LevelFeature(
    val label: String,
    /** In the language of [FactorExpression], or null when it describes the level itself. */
    val formula: String? = null,
    /** The value changes its sign at a resistance, so one meaning holds for both sides. */
    val mirrored: Boolean = false,
) {
    APPROACH("Move away from the level in the last 5 bars", "(close - delay(close, 5)) / mean(high - low, 14)", true),
    TREND("Distance from the 50-bar mean", "(close - mean(close, 50)) / mean(high - low, 14)", true),
    REJECTION("Close away from the level inside the bar", "(close - low) / (high - low) - 0.5", true),
    VOLATILITY("Range of 14 bars against 100 bars", "mean(high - low, 14) / mean(high - low, 100)"),
    BAR_RANGE("Range of the visiting bar", "(high - low) / mean(high - low, 14)"),
    VOLUME("Volume against 20 bars", "volume / mean(volume, 20)"),
    BUYERS("Buyers against sellers in the visiting bar, for the level", "(2 * bought - volume) / mean(volume, 20)", true),
    BUYERS_BEFORE("Buyers against sellers in the last 5 bars, for the level", "sum(2 * bought - volume, 5) / sum(volume, 5)", true),
    PIERCE("How far the bar went through the level"),
    VISITS("Earlier visits to the level"),
    AGE("Age of the level"),
    ROUND_NUMBER("Distance of the level from a round number");

    /** What the feature reads from every bar. */
    val reads: Set<FactorField> by lazy { formula?.let { FactorExpression.parse(it).fields }.orEmpty() }
}

/** One visit with its outcome. Tests do not overlap in time. */
class LevelTest internal constructor(
    val index: Int, val endIndex: Int, val support: Boolean, val level: Double,
    /** Chance of a reversal when later prices have no memory: only the start between the two targets counts. */
    val chance: Double,
    val reversed: Boolean,
    internal val values: DoubleArray,
) {
    /** 1 − chance after a reversal, −chance after a break. Its mean is zero without memory in the prices. */
    val excess: Double get() = (if (reversed) 1.0 else 0.0) - chance
}

/** The latest visit whose outcome is not known yet. */
class OpenLevelVisit internal constructor(val index: Int, val support: Boolean, val level: Double, val chance: Double, internal val values: DoubleArray)

/** The visits of a series, with the reasons why some were left out. */
class LevelVisits internal constructor(val tests: List<LevelTest>, val leftOut: Map<String, Int>, val open: OpenLevelVisit?)

data class LevelShare(val tests: Int, val reversed: Double, val chance: Double, val tStat: Double) {
    val excess: Double get() = reversed - chance
    val pValue: Double get() = 2 * (1 - StatMath.normalCdf(abs(tStat)))
}

data class LevelFeatureResult(
    val feature: LevelFeature,
    /** Correlation of the rank of the feature with the excess, first part and later part. */
    val score: FactorScore,
    /** Median of the first part. A rule that uses the feature acts on the better side of it. */
    val threshold: Double,
    /** The later part on the better side of [threshold]; null with fewer than 20 tests. */
    val filtered: LevelShare?,
)

/** Tests of the walk-forward part, grouped by predicted chance. */
data class LevelBin(val tests: Int, val predicted: Double, val chance: Double, val reversed: Double)

data class LevelModelResult(
    val tests: Int,
    /** Mean log loss; lower is better. */
    val lossModel: Double, val lossChance: Double, val lossAverage: Double,
    /** 5 % quantile of the mean improvement over the better of both baselines, block bootstrap. */
    val improvementP05: Double?,
    val bins: List<LevelBin>,
) {
    val better: Boolean get() = improvementP05 != null && improvementP05 > 0
}

class LevelStudyResult internal constructor(
    val tests: List<LevelTest>,
    val first: LevelShare, val later: LevelShare,
    val support: LevelShare?, val resistance: LevelShare?,
    /** Ordered by strength in the first part. */
    val features: List<LevelFeatureResult>,
    val model: LevelModelResult,
    /** Extra share of reversals that pays for the costs of a trade between the two targets. */
    val costShare: Double,
    /** Visits without a clear outcome, by reason. */
    val leftOut: Map<String, Int>,
    /** Hypotheses of this study: every feature and the overall share. */
    val tried: List<String>,
    /** The features of the model, in the order of its weights. */
    val modelFeatures: List<LevelFeature>,
) {
    /** The overall share differs from chance in the first part after correction, and the later part agrees. */
    val overallHolds: Boolean get() = minOf(1.0, first.pValue * tried.size) < 0.05 && first.excess * later.excess > 0 && later.pValue < 0.10
    val held: List<LevelFeatureResult> get() = features.filter { it.score.holds }
}

sealed interface LevelStudyOutcome {
    data class Unavailable(val reason: String) : LevelStudyOutcome
    data class Done(val result: LevelStudyResult) : LevelStudyOutcome
}

/**
 * Asks why price levels break or reverse. A test begins at the close of a bar that visits a known
 * level and holds it. It ends when the price is [TARGET_ATR] average ranges away from the level: on the
 * near side it reversed, on the other side it broke.
 *
 * A bar often closes away from the level it visited, so more than half of all visits reverse without
 * any effect of the level. Every number is therefore compared with that chance: for a fair price that
 * starts x from the level and stops at ±d, it is (d + x) / 2d, whatever the volatility does.
 */
object LevelStudy {
    const val VERSION = "level-study-1"
    const val TARGET_ATR = 2.0
    const val MAX_WAIT = 300
    const val MIN_TESTS = 120
    private const val FIRST_SHARE = 0.7
    private const val FOLDS = 5
    private const val SEED = 20_260_601L

    /** The features of bars that give [fields], in the order of every value array. */
    fun features(fields: Set<FactorField>): List<LevelFeature> = LevelFeature.entries.filter { fields.containsAll(it.reads) }

    private fun range(bars: List<Candle>) = IndicatorRegistry.compute("atr", IndicatorInput(bars, mapOf("period" to 14.0)))!!.output("atr")!!

    /** Every visit with an outcome. Each one uses only bars up to its own bar for its values. The bars must give what [features] read. */
    fun visits(series: MarketSeries, features: List<LevelFeature>): LevelVisits {
        val bars = series.candles
        val atr = range(bars)
        var pending: OpenLevelVisit? = null
        val panel = FactorPanel.of(series.symbol, bars, tradedVolume = features.any { FactorField.VOLUME in it.reads })
        val formulas = features.map { f -> f.formula?.let { FactorEngine.evaluate(FactorExpression.parse(it), panel).single() } }
        val leftOut = LinkedHashMap<String, Int>()
        val tests = ArrayList<LevelTest>()
        fun leave(reason: String) { leftOut.merge(reason, 1, Int::plus) }

        val visits = ArrayList<LevelVisit>()
        SwingLevels.walk(bars) { bar ->
            if (bar.supportVisit != null && bar.resistanceVisit != null) leave("support and resistance in one bar")
            else (bar.supportVisit ?: bar.resistanceVisit)?.let { visits += it }
        }
        var busyUntil = -1
        for (visit in visits) {
            val t = visit.index
            if (t <= busyUntil) { leave("during an earlier test"); continue }
            val range = atr[t]
            if (range == null || range <= 0) { leave("no average range yet"); continue }
            val side = if (visit.level.support) 1.0 else -1.0
            val target = TARGET_ATR * range
            val start = side * (bars[t].close - visit.level.price)
            if (start >= target) { leave("closed too far from the level"); continue }
            val values = DoubleArray(features.size) { k ->
                val f = features[k]
                val formula = formulas[k]
                when {
                    formula != null -> if (f.mirrored) side * formula[t] else formula[t]
                    f == LevelFeature.PIERCE -> side * (visit.level.price - if (visit.level.support) bars[t].low else bars[t].high) / range
                    f == LevelFeature.VISITS -> ln(1.0 + visit.visitsBefore)
                    f == LevelFeature.AGE -> ln((t - visit.level.formedAt).toDouble())
                    else -> roundNumberDistance(visit.level.price, range)
                }
            }
            if (values.any { !it.isFinite() }) { leave("a feature is not defined"); continue }
            var end = -1
            var reversed: Boolean? = null
            for (j in t + 1..minOf(t + MAX_WAIT, bars.lastIndex)) {
                val open = side * (bars[j].open - visit.level.price)
                val best = side * ((if (side > 0) bars[j].high else bars[j].low) - visit.level.price)
                val worst = side * ((if (side > 0) bars[j].low else bars[j].high) - visit.level.price)
                if (best < target && worst > -target) continue
                end = j
                reversed = when {
                    open >= target -> true
                    open <= -target -> false
                    best >= target && worst <= -target -> null
                    else -> best >= target
                }
                break
            }
            val chance = 0.5 + start / (2 * target)
            if (end < 0) {
                leave("no outcome yet")
                if (t + MAX_WAIT > bars.lastIndex) pending = OpenLevelVisit(t, visit.level.support, visit.level.price, chance, values)
                continue
            }
            busyUntil = end
            if (reversed == null) { leave("both targets in one bar"); continue }
            tests += LevelTest(t, end, visit.level.support, visit.level.price, chance, reversed, values)
        }
        return LevelVisits(tests, leftOut, pending)
    }

    fun run(series: MarketSeries, costs: ExecutionCosts, exchangeVolume: Boolean): LevelStudyOutcome {
        val features = features(FactorPanel.fields(series.candles, exchangeVolume))
        val found = visits(series, features)
        val tests = found.tests
        if (tests.size < MIN_TESTS) return LevelStudyOutcome.Unavailable("Only ${tests.size} visits to levels have a clear outcome. The study needs $MIN_TESTS, so import a longer history.")

        val cut = (tests.size * FIRST_SHARE).toInt()
        val first = tests.take(cut)
        // The first part ends before the later part starts, because tests do not overlap.
        val later = tests.drop(cut)
        val tried = features.map { "$VERSION|${it.name}" } + "$VERSION|OVERALL"
        val scored = features.mapIndexedNotNull { k, f -> score(f, k, first, later, tried.size) }.sortedByDescending { abs(it.score.selection.tStat) }
        val bars = series.candles
        val atr = range(bars)
        val costShares = tests.map { cost(costs, bars[it.index].close) / (2 * TARGET_ATR * atr[it.index]!!) }.sorted()
        return LevelStudyOutcome.Done(LevelStudyResult(tests, share(first)!!, share(later)!!, share(tests.filter { it.support }), share(tests.filterNot { it.support }),
            scored, walkForward(tests, features.size), costShares[costShares.size / 2], found.leftOut, tried, features))
    }

    /** Entry and exit together. */
    internal fun cost(c: ExecutionCosts, price: Double) =
        2 * price * (c.slippagePct + c.commissionPct) / 100 + 2 * c.commissionPerUnit + c.spreadTicks * c.tickSize

    /** 0 on a round number, 0.5 in the middle. Round means the coarsest usual step of at least five average ranges. */
    internal fun roundNumberDistance(price: Double, range: Double): Double {
        val power = 10.0.pow(floor(log10(5 * range)))
        val step = listOf(power, 5 * power, 10 * power).first { it >= 5 * range * (1 - 1e-9) }
        val units = price / step
        return abs(units - Math.rint(units))
    }

    private fun share(tests: List<LevelTest>, min: Int = 20): LevelShare? {
        if (tests.size < min) return null
        val mean = tests.sumOf { it.excess } / tests.size
        val sd = sqrt(tests.sumOf { (it.excess - mean) * (it.excess - mean) } / (tests.size - 1))
        return LevelShare(tests.size, tests.count { it.reversed }.toDouble() / tests.size, tests.sumOf { it.chance } / tests.size, if (sd == 0.0) 0.0 else mean / (sd / sqrt(tests.size.toDouble())))
    }

    private fun score(feature: LevelFeature, k: Int, first: List<LevelTest>, later: List<LevelTest>, tried: Int): LevelFeatureResult? {
        // Score test of a logistic model with the chance as offset. Only the feature is ranked: the ranks of
        // the excess depend on the chance, and a feature that goes with the chance would look like an effect.
        fun correlation(part: List<LevelTest>): RankIc? {
            val rank = RankCorrelation.ranks(part.map { it.values[k] }.toDoubleArray())
            val center = (part.size - 1) / 2.0
            var product = 0.0
            var expected = 0.0
            var spread = 0.0
            var size = 0.0
            for ((i, t) in part.withIndex()) {
                val g = rank[i] - center
                product += g * t.excess
                expected += g * g * t.chance * (1 - t.chance)
                spread += g * g
                size += t.excess * t.excess
            }
            return if (expected == 0.0 || size == 0.0) null else RankIc(part.size, product / sqrt(spread * size), product / sqrt(expected))
        }
        val selection = correlation(first) ?: return null
        val check = correlation(later) ?: return null
        val threshold = first.map { it.values[k] }.sorted()[first.size / 2]
        val better = later.filter { if (selection.mean >= 0) it.values[k] > threshold else it.values[k] < threshold }
        return LevelFeatureResult(feature, FactorScore(feature.name, selection, check, minOf(1.0, selection.pValue * tried)), threshold, share(better))
    }

    /** Log loss of the prediction [p]; lower is better. */
    fun loss(p: Double, reversed: Boolean) = -ln((if (reversed) p else 1 - p).coerceIn(1e-9, 1.0))

    /** A model of all [tests], and the average of the same tests on top of their chance. */
    fun fit(tests: List<LevelTest>, features: Int): Pair<LevelModel, LevelModel> {
        val chance = tests.map { it.chance }.toDoubleArray()
        val values = tests.map { it.values }
        val reversed = tests.map { it.reversed }.toBooleanArray()
        return LevelModel.fit(chance, values, reversed, features) to LevelModel.fit(chance, values, reversed, 0)
    }

    /** Trains on the past only: the first half, then again before each of [FOLDS] later parts. */
    private fun walkForward(tests: List<LevelTest>, features: Int): LevelModelResult {
        class Case(val test: LevelTest, val predicted: Double, val average: Double)
        val start = tests.size / 2
        val cases = ArrayList<Case>()
        for (fold in 0 until FOLDS) {
            val from = start + (tests.size - start) * fold / FOLDS
            val to = start + (tests.size - start) * (fold + 1) / FOLDS
            if (from == to) continue
            // An outcome that was not known when the fold starts must not train the model.
            val past = tests.subList(0, from).filter { it.endIndex < tests[from].index }
            val (model, average) = fit(past, features)
            for (t in tests.subList(from, to)) cases += Case(t, model.probability(t.chance, t.values), average.probability(t.chance, t.values))
        }
        val lossModel = DoubleArray(cases.size) { loss(cases[it].predicted, cases[it].test.reversed) }
        val lossChance = DoubleArray(cases.size) { loss(cases[it].test.chance, cases[it].test.reversed) }
        val lossAverage = DoubleArray(cases.size) { loss(cases[it].average, cases[it].test.reversed) }
        val worst = listOf(lossChance, lossAverage).minOf { base ->
            BlockBootstrap.run(DoubleArray(cases.size) { base[it] - lossModel[it] }, 1_000, SEED).p05Total?.div(cases.size) ?: Double.NaN
        }
        val sorted = cases.sortedBy { it.predicted }
        val bins = List(5) { b -> sorted.subList(sorted.size * b / 5, sorted.size * (b + 1) / 5) }.filter { it.isNotEmpty() }.map { bin ->
            LevelBin(bin.size, bin.sumOf { it.predicted } / bin.size, bin.sumOf { it.test.chance } / bin.size, bin.count { it.test.reversed }.toDouble() / bin.size)
        }
        return LevelModelResult(cases.size, lossModel.average(), lossChance.average(), lossAverage.average(), worst.takeIf { it.isFinite() }, bins)
    }
}
