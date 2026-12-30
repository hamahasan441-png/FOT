package com.fot.core.p23.omega.exam

import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.Verdict
import com.fot.core.p23.omega.engine.WorldModel
import com.fot.core.p23.omega.engine.WorldState
import java.util.Locale

/** The exam in short words. Every number in them comes from the report. */
object ExamWords {
    const val WHAT_IT_IS = "Every engine reads the past bar by bar, as on the chart, and later bars judge it. A finding must be seen in the earlier part, hold in the later part, and stay clear after the correction for all questions."
    const val LIMITS = "No proof is not a proof of the contrary: a small effect stays unseen in a short past. What helped in the past can stop to help."

    fun share(v: Double): String = String.format(Locale.ROOT, if (v < 0.01) "%.1f %%" else "%.0f %%", v * 100)
    private fun risk(v: Double) = String.format(Locale.ROOT, "%+.2f", v)

    fun engine(e: EngineId?): String = e?.label ?: "All votes together"

    /** What was measured for one engine. */
    fun measured(l: ExamLine): String? = when (l.question) {
        null -> null
        ExamQuestion.BAND -> l.later?.let { "${share(it)} of ${l.cases} later cases ended inside. The band says 90 %." }
        else -> l.later?.let {
            "Rank correlation ${String.format(Locale.ROOT, "%+.3f", l.first)} earlier and ${String.format(Locale.ROOT, "%+.3f", it)} later, in ${l.spoke} cases. Luck gives this in ${share(l.corrected ?: l.chance!!)}, after the correction."
        }
    }

    /** How the signals of the past ended. */
    fun signals(s: SignalScore): String {
        if (s.signals == 0) return "The rules gave no signal in this past."
        val ends = "${s.signals} signals: ${s.reachedTarget} reached the target first, ${s.reachedStop} the stop."
        if (!s.enough || s.chance == null) return "$ends At least ${SignalScore.MIN} are needed to judge them."
        return "$ends The mean is ${risk(s.mean!!)} times the risk, and ${risk(s.meanAfterCosts!!)} after costs. The same trades at random times gave ${risk(s.atRandom!!)} before costs, and ${share(s.corrected ?: s.chance)} of such tries did as well or better."
    }

    fun conclusion(s: SignalScore): String = when {
        !s.enough || s.chance == null -> "Too few signals to judge."
        s.helps -> "The signals of this past were better than luck usually gives, also after costs. That is no promise for the next ones."
        s.luck!! < SignalScore.LIMIT -> "The signals were better than random ones, but the costs took it away."
        else -> "No proof that the signals are better than random ones."
    }

    /** Whether a reading was tested here. [short] fits next to Buy or Sell. */
    class Standing(val proven: Boolean, val short: String, val text: String)

    /** Null when [w] has no side. */
    fun standing(j: Judgement?, w: WorldState): Standing? = if (w.verdict != Verdict.BUY && w.verdict != Verdict.SELL) null else standing(j, w.rules)

    /** What the exam says about signals of [rules]. */
    fun standing(j: Judgement?, rules: String): Standing {
        val r = j?.report ?: return Standing(false, "not tested", "These rules were not tested on this market yet. Research can test them on its past.")
        if (" with " in rules) return Standing(false, "not tested", "Found engines speak here as well. The exam knew only the built-in ones, so its signals say nothing about this one.")
        if (rules != WorldModel.VERSION) return Standing(false, "not tested", "Fewer engines speak now than in the exam, so its signals say nothing about this one.")
        val s = r.signals
        return if (s.helps) Standing(true, "held in the past", "${conclusion(s)} ${signals(s)}") else Standing(false, "unproven", "${conclusion(s)} ${signals(s)}")
    }

    /** The whole report in one line for Master AI. */
    fun line(r: ExamReport): String {
        fun names(v: ExamVerdict) = r.lines.filter { it.verdict == v }.joinToString { engine(it.engine) }.ifEmpty { "none" }
        return "${r.bars} bars, ${r.cases} cases. Engines with proof: ${names(ExamVerdict.HELPS)}. Pointed the wrong way: ${names(ExamVerdict.WRONG_WAY)}. No proof: ${names(ExamVerdict.NO_PROOF)}. ${signals(r.signals)} ${conclusion(r.signals)}"
    }
}
