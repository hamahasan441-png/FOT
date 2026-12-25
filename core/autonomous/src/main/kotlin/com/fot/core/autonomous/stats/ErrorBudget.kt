package com.fot.core.autonomous.stats

import kotlin.math.pow

/**
 * One budget for the errors of all tests together, however many are still to come: LORD++ (Ramdas, Yang, Wainwright
 * and Jordan 2017), in the form for tests that are open at the same time (Zrnic, Ramdas and Jordan 2021). Every test
 * may be wrong less often than the one before it, and a discovery earns some of the budget back. Of all things that
 * are called better, at most [ERROR] are expected to be so by luck. With a fixed limit for each test, 200 useless
 * rules give about ten false discoveries; with this budget almost none.
 */
object ErrorBudget {
    const val ERROR = 0.05
    /** What there is to spend before the first discovery. */
    private const val START = ERROR / 2
    private const val POWER = 1.6
    /** The sum of j^-1.6 over all j, so that all shares together are 1. */
    private const val TOTAL = 2.2857656656801297

    private fun share(j: Int): Double = if (j < 1) 0.0 else j.toDouble().pow(-POWER) / TOTAL

    /**
     * How likely test [number] (from 1) may be called a discovery by luck. [found] holds, for each discovery that was
     * known when the test began, how many tests had begun by the time it was known, in the order they became known.
     */
    fun level(number: Int, found: List<Int> = emptyList()): Double {
        require(number >= 1 && found.all { it in 1 until number }) { "a discovery comes before the test" }
        val earned = found.withIndex().sumOf { (i, known) -> (if (i == 0) ERROR - START else ERROR) * share(number - known) }
        return share(number) * START + earned
    }
}
