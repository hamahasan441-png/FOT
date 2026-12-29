package com.fot.core.p23.qx.mission.levels

import com.fot.core.p23.quant.level.LevelModel
import kotlinx.serialization.Serializable
import kotlin.math.pow

@Serializable
data class ForecastCard(
    val training: UtcRange, val rows: Int, val calibrationRows: Int, val temperature: Double,
    val frequency: List<Double>, val calibrated: Boolean,
    val version: String = "level-ridge-ovr-1",
    val features: String = "distance, M5/M15/H1 body in frozen ATR, three-bar gap direction, H1 pivot",
)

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
            val end = range.until - LevelEvents.PURGE
            val rows = sample.events.filter { it.approach.at >= range.from && it.outcome != null &&
                sample.bars[it.end].openTimeEpochMs + LevelRequest.BAR <= end }
            val frequency = LevelOutcome.entries.map { k -> (rows.count { it.outcome == k } + 1.0) / (rows.size + 4.0) }
            val split = range.from + (end - range.from) * 4 / 5
            val train = rows.filter { sample.bars[it.end].openTimeEpochMs + LevelRequest.BAR <= split - LevelEvents.PURGE }
            val calibrate = rows.filter { it.approach.at >= split + LevelEvents.PURGE }
            fun fit(part: List<Observed>, event: LevelOutcome): LevelModel = LevelModel.fit(
                DoubleArray(part.size) { 0.5 }, part.map { it.approach.inputs() },
                BooleanArray(part.size) { part[it].outcome == event }, part.first().approach.inputs().size,
            )
            val binary = rows.filter { it.outcome == LevelOutcome.BOUNCE || it.outcome == LevelOutcome.BREAK }
            val old = if (binary.map { it.outcome }.distinct().size > 1) fit(binary, LevelOutcome.BOUNCE) else null
            // A sparse split abstains from model fitting. The four-outcome frequency remains a proper distribution.
            if (train.size < 30 || calibrate.size < 10 || train.map { it.outcome }.distinct().size < 2)
                return LevelForecast(ForecastCard(range, rows.size, 0, 1.0, frequency, false), emptyList(), old)
            val models = LevelOutcome.entries.map { fit(train, it) }
            val temperature = listOf(1.0, 0.75, 1.5, 2.0).minBy { t ->
                calibrate.sumOf { brier(predict(models, it.approach.inputs(), t), it.outcome!!.ordinal) }
            }
            return LevelForecast(ForecastCard(range, train.size, calibrate.size, temperature, frequency, true), models, old)
        }
    }
}
