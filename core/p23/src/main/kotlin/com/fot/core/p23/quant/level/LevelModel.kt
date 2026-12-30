package com.fot.core.p23.quant.level

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/** Everything a fitted [LevelModel] consists of. [features] are names of [LevelFeature]. */
@Serializable
data class LevelModelParameters(val features: List<String>, val center: List<Double>, val scale: List<Double>, val intercept: Double, val weights: List<Double>)

/**
 * Logistic regression that starts from a known chance: logit(p) = logit(chance) + intercept + weights · z.
 * With zero weights it gives the chance back, and the penalty pulls the weights towards zero.
 */
class LevelModel private constructor(private val center: DoubleArray, private val scale: DoubleArray, val intercept: Double, val weights: DoubleArray) {
    fun probability(chance: Double, values: DoubleArray): Double {
        var x = logit(chance) + intercept
        for (k in weights.indices) x += weights[k] * (values[k] - center[k]) / scale[k]
        return logistic(x)
    }

    fun probability(test: LevelTest) = probability(test.chance, test.values)
    fun probability(visit: OpenLevelVisit) = probability(visit.chance, visit.values)

    fun parameters(features: List<LevelFeature>): LevelModelParameters = namedParameters(features.map { it.name })

    /** Other versioned level studies reuse this exact fit with their own feature names. */
    internal fun namedParameters(names: List<String>): LevelModelParameters {
        require(names.size == weights.size)
        return LevelModelParameters(names, center.toList(), scale.toList(), intercept, weights.toList())
    }

    companion object {
        /** Null when the parameters do not belong to the features that this version of the app computes. */
        fun of(p: LevelModelParameters, features: List<LevelFeature>): LevelModel? = fromNames(p, features.map { it.name })

        internal fun fromNames(p: LevelModelParameters, names: List<String>): LevelModel? {
            val sizes = setOf(p.features.size, p.center.size, p.scale.size, p.weights.size)
            if (p.features != names || sizes.size != 1) return null
            if ((p.center + p.scale + p.weights + p.intercept).any { !it.isFinite() } || p.scale.any { it <= 0 }) return null
            return LevelModel(p.center.toDoubleArray(), p.scale.toDoubleArray(), p.intercept, p.weights.toDoubleArray())
        }

        /** Fixed before any data was seen. It equals a prior standard deviation of 0.3 for every weight. */
        const val PENALTY = 1 / (0.3 * 0.3)
        private const val STEPS = 25

        private fun logit(p: Double) = ln(p / (1 - p))
        private fun logistic(x: Double) = 1 / (1 + exp(-x.coerceIn(-30.0, 30.0)))

        /** With no features this is the average of the training data on top of the chance. */
        fun fit(chance: DoubleArray, values: List<DoubleArray>, reversed: BooleanArray, features: Int): LevelModel {
            val n = chance.size
            require(n > 0 && values.size == n && reversed.size == n)
            val center = DoubleArray(features) { k -> values.sumOf { it[k] } / n }
            val scale = DoubleArray(features) { k -> sqrt(values.sumOf { (it[k] - center[k]) * (it[k] - center[k]) } / n).let { if (it > 1e-12) it else 1.0 } }
            val z = List(n) { i -> DoubleArray(features + 1) { k -> if (k == 0) 1.0 else (values[i][k - 1] - center[k - 1]) / scale[k - 1] } }
            val base = DoubleArray(n) { logit(chance[it]) }
            val b = DoubleArray(features + 1)
            for (step in 0 until STEPS) {
                val gradient = DoubleArray(features + 1) { k -> if (k == 0) 0.0 else -PENALTY * b[k] }
                val hessian = Array(features + 1) { r -> DoubleArray(features + 1) { c -> if (r == c) (if (r == 0) 1e-6 else PENALTY) else 0.0 } }
                for (i in 0 until n) {
                    var x = base[i]
                    for (k in b.indices) x += b[k] * z[i][k]
                    val p = logistic(x)
                    val w = p * (1 - p)
                    for (r in b.indices) {
                        gradient[r] += ((if (reversed[i]) 1.0 else 0.0) - p) * z[i][r]
                        for (c in 0..r) hessian[r][c] += w * z[i][r] * z[i][c]
                    }
                }
                for (r in b.indices) for (c in r + 1 until b.size) hessian[r][c] = hessian[c][r]
                val move = solve(hessian, gradient)
                // Training data with one outcome only has no finite intercept.
                for (k in b.indices) b[k] = (b[k] + move[k].coerceIn(-2.0, 2.0)).coerceIn(-8.0, 8.0)
                if (move.all { abs(it) < 1e-9 }) break
            }
            return LevelModel(center, scale, b[0], b.copyOfRange(1, b.size))
        }

        /** Gaussian elimination with row exchange; the matrix is positive definite. */
        private fun solve(a: Array<DoubleArray>, y: DoubleArray): DoubleArray {
            val n = y.size
            for (k in 0 until n) {
                val best = (k until n).maxByOrNull { abs(a[it][k]) }!!
                val row = a[k]; a[k] = a[best]; a[best] = row
                val value = y[k]; y[k] = y[best]; y[best] = value
                for (r in k + 1 until n) {
                    val f = a[r][k] / a[k][k]
                    for (c in k until n) a[r][c] -= f * a[k][c]
                    y[r] -= f * y[k]
                }
            }
            for (k in n - 1 downTo 0) {
                for (c in k + 1 until n) y[k] -= a[k][c] * y[c]
                y[k] /= a[k][k]
            }
            return y
        }
    }
}
