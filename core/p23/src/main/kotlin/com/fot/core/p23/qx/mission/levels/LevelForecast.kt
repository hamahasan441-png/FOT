package com.fot.core.p23.qx.mission.levels

import com.fot.core.p23.quant.level.LevelModel
import com.fot.core.p23.quant.level.LevelModelParameters
import com.fot.core.p23.common.Hashing
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable
import kotlin.math.pow

@Serializable
data class ForecastCard(
    val training: UtcRange, val rows: Int, val calibrationRows: Int, val temperature: Double,
    val frequency: List<Double>, val calibrated: Boolean,
    val version: String = "level-ridge-ovr-1",
    val fitHash: String = "",
    val trainedThrough: Long? = null,
    val calibrationFrom: Long? = null,
    val features: String = "distance, M5/M15/H1 body in frozen ATR, three-bar gap direction, H1 pivot",
)

/** One copy per outer choice, in LevelOutcome order. Inner comparisons retain the digest.
 * Feature units and the label horizon are fixed by the plan. */
@Serializable
data class FrozenForecast(val classifiers: List<LevelModelParameters>, val binary: LevelModelParameters?) {
    val digest get() = Hashing.sha256(Json.encodeToString(serializer(), this))
}

@Serializable
data class CalibrationBin(val count: Int, val predicted: Double?, val observed: Double?)

@Serializable
data class ForecastStats(
    val outcomes: Map<String, Int>, val censored: Map<String, Int>, val count: Int, val touched: Int,
    val brier: Double?, val frequencyBrier: Double?, val touchBrier: Double?, val touchFrequencyBrier: Double?,
    val legacyResolved: Int, val legacyBinaryBrier: Double?, val calibration: List<CalibrationBin>,
    val withoutContextBrier: Double?, val shuffledBrier: Double?,
)

/** The same regularised FOT level model is fitted one-vs-rest. Only completed, purged targets train it. */
internal class LevelForecast private constructor(
    val card: ForecastCard, private val models: List<LevelModel>, private val legacy: LevelModel?,
) {
    fun snapshot() = FrozenForecast(models.map { it.namedParameters(NAMES) }, legacy?.namedParameters(NAMES))

    fun predict(row: Approach, removeContext: Boolean = false): List<Double> {
        if (models.isEmpty()) return card.frequency
        val x = row.inputs()
        if (removeContext) { x[2] = 0.0; x[3] = 0.0 }
        return predict(models, x, card.temperature)
    }

    private fun legacyProbability(a: Approach) = legacy?.probability(0.5, a.inputs())

    fun score(rows: List<Observed>, seed: Long): ForecastStats {
        val known = rows.filter { it.outcome != null }
        val predictions = known.map { predict(it.approach) }
        val touched = known.indices.filter { known[it].touch != null }
        val correct = known.map { it.outcome!!.ordinal }
        val shuffled = correct.shuffled(kotlin.random.Random(seed))
        val bins = (0..4).map { b ->
            val ids = predictions.indices.filter { i -> (predictions[i].max() * 5).toInt().coerceAtMost(4) == b }
            CalibrationBin(ids.size, ids.mean { predictions[it].max() },
                ids.mean { i -> if (predictions[i].indexOf(predictions[i].max()) == correct[i]) 1.0 else 0.0 })
        }
        val old = known.mapNotNull { r ->
            if (r.outcome != LevelOutcome.BOUNCE && r.outcome != LevelOutcome.BREAK) null else
                legacyProbability(r.approach)?.let { p -> (p - if (r.outcome == LevelOutcome.BOUNCE) 1.0 else 0.0).pow(2) }
        }
        return ForecastStats(
            LevelOutcome.entries.associate { outcome -> outcome.name to known.count { it.outcome == outcome } },
            rows.filter { it.outcome == null }.groupingBy { it.censored }.eachCount(), known.size, touched.size,
            known.indices.mean { brier(predictions[it], correct[it]) }, known.indices.mean { brier(card.frequency, correct[it]) },
            touched.mean { brier(predictions[it], correct[it], true) }, touched.mean { brier(card.frequency, correct[it], true) },
            old.size, old.takeIf { it.isNotEmpty() }?.average(), bins,
            known.indices.mean { brier(predict(known[it].approach, true), correct[it]) },
            known.indices.mean { brier(predictions[it], shuffled[it]) },
        )
    }

    companion object {
        private val NAMES = listOf("distance/ATR14", "M5 body/ATR14", "M15 body/ATR14", "H1 body/ATR14", "gap sign", "H1 pivot")

        fun restore(card: ForecastCard, saved: FrozenForecast): LevelForecast {
            require(saved.digest == card.fitHash && card.version == "level-ridge-ovr-1")
            require(saved.classifiers.size == if (card.calibrated) LevelOutcome.entries.size else 0)
            require(card.frequency.size == LevelOutcome.entries.size && card.frequency.all { it in 0.0..1.0 } &&
                kotlin.math.abs(card.frequency.sum() - 1.0) < 1e-8 && card.temperature in listOf(1.0, 0.75, 1.5, 2.0))
            fun model(p: LevelModelParameters) = requireNotNull(LevelModel.fromNames(p, NAMES))
            return LevelForecast(card, saved.classifiers.map(::model), saved.binary?.let(::model))
        }

        private inline fun Iterable<Int>.mean(of: (Int) -> Double) = map(of).takeIf { it.isNotEmpty() }?.average()
        private fun brier(p: List<Double>, y: Int, touch: Boolean = false): Double {
            val mass = if (touch) 1.0 - p[0] else 1.0
            return (if (touch) 1..3 else 0..3).sumOf { j -> (p[j] / mass - if (j == y) 1.0 else 0.0).pow(2) }
        }
        private fun predict(models: List<LevelModel>, x: DoubleArray, temperature: Double): List<Double> {
            val raw = models.map { it.probability(0.5, x).coerceIn(1e-6, 1.0 - 1e-6).pow(1.0 / temperature) }
            val mass = raw.sum()
            return raw.map { it / mass }
        }

        fun fit(sample: LevelSample, range: UtcRange): LevelForecast {
            val end = sample.before(range.until)
            val rows = sample.events.filter { it.approach.at >= range.from && it.outcome != null &&
                sample.bars[it.end].openTimeEpochMs + LevelRequest.BAR <= end }
            val frequency = LevelOutcome.entries.map { k -> (rows.count { it.outcome == k } + 1.0) / (rows.size + 4.0) }
            val split = if (end <= range.from) range.from else range.from + (end - range.from) * 4 / 5
            val trainUntil = sample.before(split)
            val calibrationFrom = sample.after(split)
            val train = rows.filter { sample.bars[it.end].openTimeEpochMs + LevelRequest.BAR <= trainUntil }
            val calibrate = rows.filter { it.approach.at >= calibrationFrom }
            fun fit(part: List<Observed>, event: LevelOutcome): LevelModel = LevelModel.fit(
                DoubleArray(part.size) { 0.5 }, part.map { it.approach.inputs() },
                BooleanArray(part.size) { part[it].outcome == event }, part.first().approach.inputs().size,
            )
            val binary = rows.filter { it.outcome == LevelOutcome.BOUNCE || it.outcome == LevelOutcome.BREAK }
            val old = if (binary.map { it.outcome }.distinct().size > 1) fit(binary, LevelOutcome.BOUNCE) else null
            fun frozen(card: ForecastCard, models: List<LevelModel>): LevelForecast {
                val saved = LevelForecast(card, models, old).snapshot()
                return restore(card.copy(fitHash = saved.digest, trainedThrough = if (card.calibrated) trainUntil else end,
                    calibrationFrom = calibrationFrom.takeIf { card.calibrated }), saved)
            }
            // A sparse split abstains from model fitting. The four-outcome frequency remains a proper distribution.
            if (train.size < 30 || calibrate.size < 10 || train.map { it.outcome }.distinct().size < 2)
                return frozen(ForecastCard(range, rows.size, 0, 1.0, frequency, false), emptyList())
            val models = LevelOutcome.entries.map { fit(train, it) }
            val temperature = listOf(1.0, 0.75, 1.5, 2.0).minBy { t ->
                calibrate.sumOf { brier(predict(models, it.approach.inputs(), t), it.outcome!!.ordinal) }
            }
            return frozen(ForecastCard(range, train.size, calibrate.size, temperature, frequency, true), models)
        }
    }
}
