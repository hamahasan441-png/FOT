package com.fot.core.p23.qx.evolution

import com.fot.core.autonomous.stats.ErrorBudget

/** A test on bars that no research had read. Its result may say "better", and that may be luck. */
interface NewBarsTest {
    /** What was tested. */
    val subject: String
    val outcome: ForwardOutcome
    /** What the [ErrorBudget] gave to all looks of this test together, or null for a test from before there was a budget. */
    val level: Double?
    val atMs: Long
}

/**
 * What all tests on new bars together took from the one [ErrorBudget] of this phone: rules of every market and level
 * models alike. Looks at the same subject up to its next success are one test. Nothing is stored here, everything is
 * read from the records of the tests, so a budget cannot be reset without losing them.
 */
class ErrorLedger(private vararg val sources: () -> List<NewBarsTest>?) {
    /** [found]: called better within the budget. [next]: how likely the next new test may be called better by luck. */
    class State(val tests: Int, val found: Int, val next: Double) {
        fun text(): String = (if (tests == 0) "Nothing was tested on new bars yet." else "${if (tests == 1) "1 test" else "$tests tests"} on new bars so far, $found called better.") +
            " All of them share one allowance for luck: the next one counts as better only when luck alone does as well in at most ${ForwardVerdict.share(ForwardVerdict.tail(1, next))} of cases. Every test makes that stricter, every success eases it."
    }

    /** [knownAt]: how many tests had begun when it was called better, or 0. */
    private class Run(val subject: String, val level: Double?, var knownAt: Int = 0)

    /** Null when a record cannot be read: then it is not known how much is left, and nothing may be tested. */
    private fun runs(): List<Run>? {
        val tests = sources.flatMap { it() ?: return null }.sortedBy { it.atMs }
        val all = ArrayList<Run>()
        val open = HashMap<String, Run>()
        for (t in tests) {
            val run = open[t.subject]?.takeIf { t.level != null && it.level == t.level } ?: Run(t.subject, t.level).also(all::add)
            if (t.outcome == ForwardOutcome.BETTER) { run.knownAt = all.size; open -= t.subject } else open[t.subject] = run
        }
        return all
    }

    private fun next(runs: List<Run>) = ErrorBudget.level(runs.size + 1, runs.filter { it.level != null && it.knownAt > 0 }.map { it.knownAt }.sorted())

    fun state(): State? = runs()?.let { runs -> State(runs.size, runs.count { it.level != null && it.knownAt > 0 }, next(runs)) }

    /** What the test of [subject] that is still undecided was given, or what a new one gets now. */
    fun level(subject: String): Double? = runs()?.let { runs -> runs.lastOrNull { it.subject == subject }?.takeIf { it.knownAt == 0 }?.level ?: next(runs) }
}
