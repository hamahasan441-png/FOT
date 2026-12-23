package com.fot.core.charts.ink

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A line through points of the screen ([points] holds x and y in turns), and the way of a light along it. */
class InkPath(val points: FloatArray) {
    /** Length of the line up to each point. */
    private val upTo = FloatArray(points.size / 2)

    init {
        require(points.size >= 4 && points.size % 2 == 0) { "A line needs two points" }
        for (i in 1 until upTo.size) upTo[i] = upTo[i - 1] + hypot(points[2 * i] - points[2 * i - 2], points[2 * i + 1] - points[2 * i - 1])
    }

    val length: Float get() = upTo.last()

    /** Where a light is after [part] (0 to 1) of the way. */
    fun x(part: Float): Float = segment(part) { i, k -> points[2 * i] + (points[2 * i + 2] - points[2 * i]) * k }
    fun y(part: Float): Float = segment(part) { i, k -> points[2 * i + 1] + (points[2 * i + 3] - points[2 * i + 1]) * k }

    /** The piece between two parts of the way, or null when there is none. The whole way is this line itself. */
    fun piece(from: Float, to: Float): InkPath? {
        val a = from.coerceIn(0f, 1f)
        val b = to.coerceIn(0f, 1f)
        if (a <= 0f && b >= 1f) return this
        if (b <= a || length <= 0f) return null
        val out = ArrayList<Float>(points.size)
        out += x(a); out += y(a)
        for (i in upTo.indices) if (upTo[i] > a * length && upTo[i] < b * length) { out += points[2 * i]; out += points[2 * i + 1] }
        out += x(b); out += y(b)
        return InkPath(out.toFloatArray())
    }

    private inline fun segment(part: Float, read: (Int, Float) -> Float): Float {
        val at = part.coerceIn(0f, 1f) * length
        var i = 0
        while (i < upTo.size - 2 && upTo[i + 1] < at) i++
        val step = upTo[i + 1] - upTo[i]
        return read(i, if (step > 0f) ((at - upTo[i]) / step).coerceIn(0f, 1f) else 0f)
    }

    companion object {
        fun of(vararg xy: Float) = InkPath(xy)

        /** Part of an ellipse from one angle to another, in degrees. 0 is at the right and 90 at the bottom. */
        fun arc(cx: Float, cy: Float, rx: Float, ry: Float, from: Float, to: Float): InkPath {
            val n = (kotlin.math.abs(to - from) / 9f).toInt().coerceAtLeast(2)
            return InkPath(FloatArray(2 * (n + 1)) { j ->
                val angle = (from + (to - from) * (j / 2) / n) * PI.toFloat() / 180f
                if (j % 2 == 0) cx + rx * cos(angle) else cy + ry * sin(angle)
            })
        }

        fun ring(cx: Float, cy: Float, r: Float, from: Float = -90f) = arc(cx, cy, r, r, from, from + 360f)

        /** The edge of a box with round corners, beginning in the middle of its top. A light runs around on it. */
        fun around(left: Float, top: Float, right: Float, bottom: Float, radius: Float): InkPath {
            val r = radius.coerceIn(0f, minOf(right - left, bottom - top).coerceAtLeast(0f) / 2f)
            val out = ArrayList<Float>()
            fun corner(cx: Float, cy: Float, from: Float) = arc(cx, cy, r, r, from, from + 90f).points.forEach { out += it }
            out += (left + right) / 2f; out += top
            corner(right - r, top + r, -90f)
            corner(right - r, bottom - r, 0f)
            corner(left + r, bottom - r, 90f)
            corner(left + r, top + r, 180f)
            out += (left + right) / 2f; out += top
            return InkPath(out.toFloatArray())
        }
    }
}
