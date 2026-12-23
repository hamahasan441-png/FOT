package com.fot.core.p23.quant.pattern

import java.util.Random
import kotlin.math.sqrt

/**
 * Groups of shapes that look alike: k-means on shapes of [POINTS] points, compared by their correlation (spherical
 * k-means of Dhillon and Modha, 2001), started with the k-means++ rule of Arthur and Vassilvitskii (2007).
 * The same shapes give the same groups.
 */
internal class ShapeGroups private constructor(val centers: List<DoubleArray>) {
    fun nearest(shape: DoubleArray): Int = centers.indices.maxByOrNull { dot(centers[it], shape) }!!

    companion object {
        const val COUNT = 8
        const val POINTS = 8
        private const val ROUNDS = 100

        /** The shape in few points: the means of equal pieces, moved to mean 0 and scaled to length 1. */
        fun coarse(shape: DoubleArray): DoubleArray {
            require(shape.size >= POINTS)
            val out = DoubleArray(POINTS) { p ->
                // A bar on the border of two pieces counts for both by its share.
                val from = p * shape.size / POINTS.toDouble()
                val to = (p + 1) * shape.size / POINTS.toDouble()
                var sum = 0.0
                for (i in from.toInt()..minOf(shape.size - 1, to.toInt())) sum += shape[i] * maxOf(0.0, minOf(to, i + 1.0) - maxOf(from, i.toDouble()))
                sum / (to - from)
            }
            val mean = out.average()
            for (i in out.indices) out[i] -= mean
            return unit(out)
        }

        /** Shapes without a coarse shape are left out. Fewer different shapes than [COUNT] give fewer groups. */
        fun of(shapes: List<DoubleArray>, seed: Long, stop: () -> Boolean = { false }): ShapeGroups {
            val use = shapes.filter { s -> s.any { it != 0.0 } }
            require(use.isNotEmpty()) { "There is no shape to group." }
            val random = Random(seed)
            val centers = arrayListOf(use[random.nextInt(use.size)])
            val far = DoubleArray(use.size) { Double.POSITIVE_INFINITY }
            while (centers.size < COUNT) {
                for (i in use.indices) far[i] = minOf(far[i], maxOf(0.0, 1 - dot(use[i], centers.last())))
                val total = far.sum()
                if (total < 1e-9) break
                var left = random.nextDouble() * total
                centers += use[use.indices.firstOrNull { left -= far[it]; left <= 0 } ?: far.indices.maxByOrNull { far[it] }!!]
            }
            var now = ShapeGroups(centers)
            var before = IntArray(0)
            for (round in 0 until ROUNDS) {
                if (stop()) throw InterruptedException("Stopped.")
                val own = IntArray(use.size) { now.nearest(use[it]) }
                if (own.contentEquals(before)) break
                before = own
                val sums = List(centers.size) { DoubleArray(POINTS) }
                for (i in use.indices) for (p in 0 until POINTS) sums[own[i]][p] += use[i][p]
                now = ShapeGroups(sums.mapIndexed { g, s -> unit(s).takeIf { c -> c.any { it != 0.0 } } ?: now.centers[g] })
            }
            return now
        }

        private fun unit(v: DoubleArray): DoubleArray { val size = sqrt(dot(v, v)); return if (size < 1e-12) DoubleArray(v.size) else DoubleArray(v.size) { v[it] / size } }
        private fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }
    }
}
