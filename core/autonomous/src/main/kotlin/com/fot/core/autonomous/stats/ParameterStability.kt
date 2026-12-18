package com.fot.core.autonomous.stats

import kotlinx.serialization.Serializable

@Serializable
data class ParameterSurfaceResult(
    val chosenValue: Double?,
    val neighbourhoodMedian: Double?,
    /** (chosen − median) ÷ |median|. */
    val relativeExcess: Double?,
    val neighbours: Int,
    val fragile: Boolean?,
    val verdict: StatVerdict,
)

/**
 * Parameter-stability surface: performance at the chosen grid point against its neighbourhood at
 * ±1 and ±2 grid steps on every axis (Chebyshev distance ≤ 2, the chosen point excluded). The
 * point is FRAGILE when it beats the neighbourhood median by more than [StatPolicy.fragilityMargin]
 * (relative), i.e. it sits on an isolated peak rather than a plateau.
 */
object ParameterStabilitySurface {
    const val METHOD = "PARAMETER_STABILITY"

    /** [grid] maps grid coordinates (one index per parameter) to performance; null = not evaluated. */
    fun evaluate(grid: Map<List<Int>, Double?>, chosen: List<Int>, policy: StatPolicy = StatPolicy.DEFAULT, radius: Int = 2): ParameterSurfaceResult {
        val chosenValue = grid[chosen]
        val neighbours = grid.filter { (k, v) ->
            v != null && v.isFinite() && k != chosen && k.size == chosen.size &&
                k.indices.all { kotlin.math.abs(k[it] - chosen[it]) <= radius }
        }.values.map { it!! }.sorted().toDoubleArray()
        fun inconclusive(reason: String) = ParameterSurfaceResult(chosenValue, null, null, neighbours.size, null, StatVerdict.inconclusive(METHOD, policy, neighbours.size, reason))
        if (chosenValue == null || !chosenValue.isFinite()) return inconclusive("Chosen point was not evaluated.")
        if (neighbours.size < 2) return inconclusive("Fewer than 2 evaluated neighbours within ±$radius grid steps.")
        val median = StatMath.quantileSorted(neighbours, 0.5)
        if (median == 0.0) return inconclusive("Neighbourhood median is zero; relative excess undefined.")
        val excess = (chosenValue - median) / kotlin.math.abs(median)
        val fragile = excess > policy.fragilityMargin
        val verdict = StatVerdict(
            METHOD, if (fragile) StatOutcome.FAIL else StatOutcome.PASS, excess, policy.version, neighbours.size,
            if (fragile) "FRAGILE: chosen point beats its neighbourhood median by more than ${policy.fragilityMargin} (relative)."
            else "Chosen point sits on a plateau within ${policy.fragilityMargin} of its neighbourhood median.",
        )
        return ParameterSurfaceResult(chosenValue, median, excess, neighbours.size, fragile, verdict)
    }
}
