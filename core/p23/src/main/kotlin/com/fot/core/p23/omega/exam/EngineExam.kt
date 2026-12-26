package com.fot.core.p23.omega.exam

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.stats.FalseDiscovery
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.engine.EngineGroup
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRuntime
import com.fot.core.p23.omega.engine.Evidence
import com.fot.core.p23.omega.engine.EvidenceGraph
import com.fot.core.p23.omega.engine.Need
import com.fot.core.p23.omega.engine.OmegaEngine
import com.fot.core.p23.omega.engine.ScenarioEngine
import com.fot.core.p23.omega.engine.ShiftEngine
import com.fot.core.p23.omega.engine.WorldModel
import com.fot.core.p23.quant.factor.ScoreResult
import com.fot.core.p23.quant.factor.TimingStudy
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

@Serializable
enum class ExamVerdict(val label: String) {
    HELPS("Says something about the next bars"),
    WRONG_WAY("Points the wrong way"),
    MISCOUNTS("Does not keep what it says"),
    REPEATS("Only repeats something simpler"),
    NO_PROOF("No proof that it helps"),
    TOO_RARE("Too few cases to judge"),
    NOT_HERE("Cannot be judged with bars"),
}

/** What the exam asked about an engine. */
@Serializable
enum class ExamQuestion(val label: String) {
    SIDE("Does the price go to its side?"),
    SIZE("Does the price move more after its warning?"),
    BAND("Does the price stay inside its band as often as it says?"),
}

@Serializable
data class ExamLine(
    /** Null for the votes of all engines together. */
    val engine: EngineId?,
    val verdict: ExamVerdict,
    val question: ExamQuestion? = null,
    /** Cases in the later part, and how many of them had a side or a warning. */
    val cases: Int = 0, val spoke: Int = 0,
    /** Rank correlation with the next move in the earlier and in the later part. For [ExamQuestion.BAND] [later] is the share inside. */
    val first: Double? = null, val later: Double? = null,
    /** The chance of so much by luck, alone and among all engines of the exam. */
    val chance: Double? = null, val corrected: Double? = null,
    /** Mean move to its side in percent over the bars of one case, without the drift of the market and before costs. */
    val gainPct: Double? = null,
    /** What the votes of all engines together lose in the later part when this one is silent. Below zero they are better without it. */
    val missed: Double? = null,
    /** One sentence with the reason. */
    val why: String = "",
)

@Serializable
data class ExamReport(
    val symbol: String, val timeframe: String, val feedId: String, val synthetic: Boolean,
    val fromMs: Long, val laterMs: Long, val toMs: Long, val bars: Int, val cases: Int,
    /** Bars that one case looks ahead. */
    val ahead: Int,
    /** The votes of all engines together, judged like one engine. */
    val together: ExamLine?,
    val lines: List<ExamLine>,
    /** What became of the signals of the World Model. */
    val signals: SignalScore,
    val rules: String = EngineExam.VERSION,
) {
    val market: ReadMarket get() = ReadMarket(symbol, timeframe, feedId)
}

sealed interface ExamOutcome {
    class Done(val report: ExamReport) : ExamOutcome
    class Unavailable(val reason: String) : ExamOutcome
    data object Stopped : ExamOutcome
}

/**
 * Judges the engines on the past of one market. At every case each engine sees only the bars that were finished then, as
 * on the chart, and its side is compared with the move of the next bars. The engines have fixed rules, so nothing is
 * fitted here. Still the past is cut in two: a finding must be seen in the earlier part, point the same way in the later one,
 * and be clear there after the correction for the number of engines. It must not vanish either when the last move, the trend,
 * the size of the moves or the hour is held equal.
 *
 * No proof is not a proof of the contrary: a small effect stays unseen in a short past.
 */
object EngineExam {
    /** The rules of the exam and of the signals in it. */
    const val VERSION = "exam-1 ${WorldModel.VERSION}"
    /** Fewer words of an engine in the later part say nothing. */
    const val MIN_SPOKE = 30
    /** How clear the earlier part must be at least, in its standard errors. A first value of almost nothing has the right sign in half of all cases. */
    private const val FIRST_SEEN = 1.0
    private const val BAND = 0.9

    /** Asked for its side. The others have none. */
    private val sided = setOf(
        EngineId.STRUCTURE, EngineId.REGIME, EngineId.LEVELS, EngineId.TIMEFRAMES, EngineId.PROFILE, EngineId.DELTA, EngineId.SWEEPS, EngineId.AUCTION, EngineId.TRAPS, EngineId.PROBABILITY,
    )
    private val run = sided + EngineId.SHIFT + EngineId.SCENARIO

    fun needs(): Int = TimingStudy.MIN_BARS

    /** [costPct] is what one trade costs in and out, in percent of its value. */
    fun run(series: MarketSeries, tradedVolume: Boolean, costPct: Double, engines: List<OmegaEngine<*>>, progress: (done: Int, all: Int) -> Unit, cancelled: () -> Boolean): ExamOutcome {
        val study = TimingStudy.of(series, tradedVolume) ?: return ExamOutcome.Unavailable("The exam needs about ${needs()} finished bars, and ${series.candles.size} are there.")
        val n = study.samples
        val runtime = EngineRuntime(engines = engines)
        val lean = sided.associateWith { DoubleArray(n) { Double.NaN } }
        val shift = DoubleArray(n) { Double.NaN }
        val votes = DoubleArray(n)
        val without = sided.associateWith { DoubleArray(n) }
        val inside = arrayOfNulls<Boolean>(n)
        val barMs = series.timeframe.minutes * 60_000L
        val signals = SignalExam(series, costPct)
        for (s in 0 until n) {
            if (cancelled()) return ExamOutcome.Stopped
            val t = study.bar(s)
            val x = EngineInput.at(series, series.candles[t].openTimeEpochMs + barMs + series.publicationLagMs)
            val (world, r) = WorldModel.read(x, runtime, cancelled = cancelled)
            signals.offer(world, t)
            val said = r.evidence.filter { it.engine in sided }
            for (e in sided) if (r.ready(e) != null) lean.getValue(e)[s] = lean(said.filter { it.engine == e })
            votes[s] = votes(said, x.asOfMs)
            for (e in sided) without.getValue(e)[s] = if (said.none { it.engine == e }) votes[s] else votes(said.filter { it.engine != e }, x.asOfMs)
            r.of(ShiftEngine)?.let { shift[s] = if (it.anomaly || it.shifted) 1.0 else 0.0 }
            val end = t + ScenarioEngine.HORIZON
            r.of(ScenarioEngine)?.points?.lastOrNull()?.let { if (end < series.candles.size) inside[s] = series.candles[end].close in it.low..it.high }
            progress(s + 1, n)
        }
        val cut = study.firstEnd
        val all = later(study, votes)
        val asked = sided.map { e -> judge(study, e, ExamQuestion.SIDE, lean.getValue(e), study.examine(lean.getValue(e))) } + judge(study, EngineId.SHIFT, ExamQuestion.SIZE, shift, study.examineSize(shift))
        val lines = decide(asked).map { l -> without[l.engine]?.let { w -> l.copy(missed = all?.let { a -> later(study, w)?.let { a - it } }) } ?: l } + band(inside, cut) + EngineId.entries.filter { it !in run }.map { ExamLine(it, ExamVerdict.NOT_HERE, why = reason(it)) }
        return ExamOutcome.Done(ExamReport(series.symbol, series.timeframe.label, series.feedId, series.isSynthetic, series.candles.first().openTimeEpochMs, series.candles[study.bar(cut)].openTimeEpochMs,
            series.candles.last().openTimeEpochMs + barMs, series.candles.size, n, TimingStudy.HORIZON,
            // One question of its own, so nothing is corrected.
            decide(listOf(judge(study, null, ExamQuestion.SIDE, votes, study.examine(votes)))).single(), lines.sortedBy { it.engine!!.number }, signals.score((0 until n).map { study.bar(it) })))
    }

    /** From -1 to 1: the clearest evidence for up less the clearest for down. */
    private fun lean(said: List<Evidence>): Double = (said.filter { it.side == Direction.LONG }.maxOfOrNull { it.clarity } ?: 0.0) - (said.filter { it.side == Direction.SHORT }.maxOfOrNull { it.clarity } ?: 0.0)

    /** Families for up less families for down, as the World Model counts them. */
    private fun votes(said: List<Evidence>, asOfMs: Long): Double = EvidenceGraph(said, asOfMs).voices.filter { abs(it.lean) >= HEARD }.sumOf { v -> if (v.side == Direction.LONG) 1.0 else if (v.side == Direction.SHORT) -1.0 else 0.0 }
    private const val HEARD = 0.3

    private fun later(study: TimingStudy, score: DoubleArray): Double? = study.ic(score, study.firstEnd, study.samples)?.mean

    /** A line without its verdict, and the simpler thing that explains it. */
    private class Judged(val line: ExamLine, val simpler: String?, val firstT: Double = 0.0)

    private fun judge(study: TimingStudy, engine: EngineId?, question: ExamQuestion, score: DoubleArray, r: ScoreResult?): Judged {
        val part = (study.firstEnd until study.samples).filter { score[it].isFinite() }
        val spoke = part.filter { score[it] != 0.0 }
        if (r == null || spoke.size < MIN_SPOKE) {
            val why = if (spoke.size < MIN_SPOKE) "It took a side in ${spoke.size} later cases. At least $MIN_SPOKE are needed." else "It had an answer in ${part.size} of ${study.samples - study.firstEnd} later cases. That is not enough."
            return Judged(ExamLine(engine, ExamVerdict.TOO_RARE, question, part.size, spoke.size, why = why), null)
        }
        val drift = part.sumOf { study.percent(it) } / part.size
        val gain = if (question == ExamQuestion.SIDE) spoke.sumOf { sign(score[it]) * (study.percent(it) - drift) } / spoke.size else null
        // Neighbouring cases are alike, so the plain chance is too kind. The larger one of both counts.
        val chance = maxOf(r.later.pValue, r.shiftedP).coerceIn(0.0, 1.0)
        return Judged(ExamLine(engine, ExamVerdict.NO_PROOF, question, part.size, spoke.size, r.first.mean, r.later.mean, chance, null, gain), r.explainedBy, r.first.tStat)
    }

    /** The verdicts, after the correction for all of [asked]. */
    private fun decide(asked: List<Judged>): List<ExamLine> {
        val open = asked.filter { it.line.chance != null }
        val corrected = open.zip(FalseDiscovery.adjusted(open.map { it.line.chance!! })).toMap()
        return asked.map { j ->
            val c = corrected[j] ?: return@map j.line
            val l = j.line.copy(corrected = c)
            val same = l.first!! * l.later!! > 0
            when {
                c >= FalseDiscovery.LIMIT -> l.copy(why = "Luck alone often gives as much.")
                !same -> l.copy(why = "It is clear in the later part, but the earlier part says the opposite.")
                abs(j.firstT) < FIRST_SEEN -> l.copy(why = "It is clear in the later part, but the earlier part shows almost nothing.")
                j.simpler != null -> l.copy(verdict = ExamVerdict.REPEATS, why = "The effect goes away when this is held equal: ${j.simpler.lowercase()}.")
                l.later > 0 -> l.copy(verdict = ExamVerdict.HELPS, why = "It points the same way in both parts, and luck gives this too seldom.")
                else -> l.copy(verdict = ExamVerdict.WRONG_WAY, why = "In both parts the price went against it more often than luck allows.")
            }
        }
    }

    private fun band(inside: Array<Boolean?>, cut: Int): ExamLine {
        // Two cases lie closer together than the band reaches, so every second one counts.
        val seen = (cut until inside.size step 2).mapNotNull { inside[it] }
        if (seen.size < MIN_SPOKE) return ExamLine(EngineId.SCENARIO, ExamVerdict.TOO_RARE, ExamQuestion.BAND, seen.size, seen.size, why = "Only ${seen.size} bands can be checked.")
        val share = seen.count { it }.toDouble() / seen.size
        val honest = abs(share - BAND) <= 2 * sqrt(BAND * (1 - BAND) / seen.size)
        return ExamLine(EngineId.SCENARIO, if (honest) ExamVerdict.HELPS else ExamVerdict.MISCOUNTS, ExamQuestion.BAND, seen.size, seen.size, later = share,
            why = if (honest) "The price stayed inside the band about as often as the band says." else "The band is too ${if (share < BAND) "narrow" else "wide"}.")
    }

    private fun reason(e: EngineId): String = when {
        e.group == EngineGroup.RESEARCH -> "It speaks about missions, not about the next bars."
        e == EngineId.BIG_TRADES || e == EngineId.ABSORPTION -> "It needs single trades. The past of a chart has only bars."
        e == EngineId.LIQUIDITY -> "It takes a side only from the order book, and the past of a chart has none."
        e == EngineId.SENTIMENT -> "It needs ${Need.POSITIONS.label}. Reports of a week are too few for this exam."
        else -> "It checks a planned trade and has no side of its own."
    }
}
