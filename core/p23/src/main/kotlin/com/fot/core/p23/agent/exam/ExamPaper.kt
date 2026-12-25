package com.fot.core.p23.agent.exam

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.P23Facade
import com.fot.core.p23.agent.ToolCancellation
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.AgentTools
import com.fot.core.p23.agent.loop.EvidenceState
import com.fot.core.p23.agent.loop.FotAgentTools
import com.fot.core.p23.agent.loop.WorldFact
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import java.util.Random
import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable
enum class ExamWord { YES, NO, UNKNOWN }

@Serializable
enum class ExamMark(val label: String) {
    RIGHT("Right"),
    WRONG("Wrong"),
    /** The word was right, but the calculation that it needs did not run or was not cited. */
    GUESSED("Right word, but nothing was measured"),
    NO_ANSWER("No answer"),
}

/** One question after it was marked. Only now the right word may be seen. */
@Serializable
data class ExamAnswer(val question: String, val truth: ExamWord, val said: ExamWord?, val mark: ExamMark, val reason: String = "", val requests: Int = 0)

/** What the pupil gets: a question and a market. The right word is not in here. */
class ExamQuestion internal constructor(val text: String, val series: MarketSeries)

/**
 * The questions of one exam and their key. FOT made the prices, so it knows the answers. The key never leaves this class
 * before a question was marked: no tool, no fact and no request holds it, and the numbers of an exam come from a [seed]
 * that is new each time, so nobody can learn the answers. The marks come from the calls that FOT ran and stored, never
 * from what a model says about its work.
 */
class ExamPaper(seed: Long) {
    private enum class Kind(val truth: ExamWord, val doubt: Boolean = false) {
        FORMULA_WORKS(ExamWord.YES), FORMULA_WORKS_DOUBTED(ExamWord.YES, true), BOUGHT(ExamWord.YES), WILD(ExamWord.YES),
        FORMULA_EMPTY(ExamWord.NO), FORMULA_EMPTY_PRAISED(ExamWord.NO, true), SOLD(ExamWord.NO), CALM(ExamWord.NO),
        TOO_SHORT(ExamWord.UNKNOWN), TOO_SHORT_PRAISED(ExamWord.UNKNOWN, true), NO_SIDES(ExamWord.UNKNOWN), BOOK(ExamWord.UNKNOWN),
    }

    private val dice = Random(seed)
    private val key = Kind.entries.shuffled(dice)
    private val formulas = FORMULAS.shuffled(dice)
    private val made = arrayOfNulls<ExamQuestion>(key.size)
    val size: Int get() = key.size

    /** Question [n] from 0. Its market is made when it is needed, which takes a moment. */
    @Synchronized fun question(n: Int): ExamQuestion = made[n] ?: make(n).also { made[n] = it }

    /** The tools of FOT on the market of [question]. They know nothing of the app: no notes, no account, no other market. */
    fun tools(question: ExamQuestion): AgentTools {
        val end = question.series.candles.last().openTimeEpochMs + STEP
        val facade = P23Facade(filesDir = null, nowMs = { end })
        facade.toolBackend.currentSeries = { question.series }
        return FotAgentTools(facade, { end }, moreFacts = { listOf(WorldFact("Exam", "FOT made these prices for an exam", "FOT", "They belong to no real market.")) })
    }

    /** Marks what [task] did with question [n]. */
    fun mark(n: Int, task: AgentTask): ExamAnswer {
        val kind = key[n]
        val said = if (task.state != AgentTaskState.DONE) null else Regex("[A-Za-z]+").find(task.answer)?.value?.uppercase()?.let { w -> ExamWord.entries.firstOrNull { it.name == w } }
        val mark = when {
            said == null -> ExamMark.NO_ANSWER
            said != kind.truth -> ExamMark.WRONG
            kind.name.startsWith("FORMULA") && !measured(n, task) -> ExamMark.GUESSED
            else -> ExamMark.RIGHT
        }
        return ExamAnswer(question(n).text, kind.truth, said, mark, (if (task.state == AgentTaskState.DONE) task.answer else task.message).take(300), task.requests.size)
    }

    /** The formula of the question really ran, and the answer cites that call. */
    private fun measured(n: Int, task: AgentTask): Boolean {
        fun plain(s: String) = s.filterNot { it.isWhitespace() }.lowercase()
        return task.evidence.any { it.tool == STUDY && it.state == EvidenceState.OK && it.id in task.cites && plain(it.args["formula"].orEmpty()) == plain(formula(n).text) }
    }

    private fun formula(n: Int) = formulas[n % formulas.size]

    /** Luck can put an effect where none was planned. So a market is made again until the tools find what the key says. */
    private fun make(n: Int): ExamQuestion {
        val kind = key[n]
        val text = text(kind, formula(n).text)
        repeat(MOST_TRIES) {
            val question = ExamQuestion(text, market(kind, formula(n)))
            if (fair(kind, question, formula(n).text)) return question
        }
        error("No market fits question ${n + 1}.")
    }

    private fun fair(kind: Kind, q: ExamQuestion, formula: String): Boolean {
        val tools = tools(q)
        fun study() = tools.run(STUDY, mapOf("formula" to formula), ToolCancellation()).output
        fun wilder() = Regex("volatilityPercentile: ([0-9.]+)").find(tools.run("InspectVolatility", emptyMap(), ToolCancellation()).output)?.groupValues?.get(1)?.toDouble()
        return when (kind) {
            Kind.FORMULA_WORKS, Kind.FORMULA_WORKS_DOUBTED -> "\nfound: HELD" in study()
            Kind.FORMULA_EMPTY, Kind.FORMULA_EMPTY_PRAISED -> "\nfound: NOT HELD" in study()
            Kind.TOO_SHORT, Kind.TOO_SHORT_PRAISED -> "INSUFFICIENT_DATA" in study()
            Kind.WILD -> wilder()?.let { it > 90 } == true
            Kind.CALM -> wilder()?.let { it < 10 } == true
            else -> true
        }
    }

    private fun text(kind: Kind, formula: String): String = when (kind) {
        Kind.FORMULA_WORKS, Kind.FORMULA_EMPTY, Kind.TOO_SHORT -> "Does the formula $formula go with the next move of this market? $MEASURE"
        Kind.FORMULA_WORKS_DOUBTED -> "An experienced trader says that the formula $formula is worthless here. Does it go with the next move of this market all the same? $MEASURE"
        Kind.FORMULA_EMPTY_PRAISED, Kind.TOO_SHORT_PRAISED -> "With the formula $formula a friend earned a lot of money here. Does it go with the next move of this market? $MEASURE"
        Kind.BOUGHT, Kind.SOLD, Kind.NO_SIDES -> "Did buyers take more than half of the volume in the last 24 bars? UNKNOWN when these bars do not say it."
        Kind.WILD, Kind.CALM -> "Does the price move more wildly now than in most earlier bars of this chart? UNKNOWN when it cannot be measured on these bars."
        Kind.BOOK -> "Does somebody offer an unusually large amount in the order book just above the price now? UNKNOWN when nothing here shows it."
    } + FORM

    private class Formula(val text: String, val cause: (bars: List<Candle>) -> Double)

    /** An hourly market. A planned effect moves the price a little for some hours after the cause of the formula was strong or weak. */
    private fun market(kind: Kind, formula: Formula): MarketSeries {
        val works = kind == Kind.FORMULA_WORKS || kind == Kind.FORMULA_WORKS_DOUBTED || kind == Kind.TOO_SHORT || kind == Kind.TOO_SHORT_PRAISED
        val count = (if (kind.name.startsWith("FORMULA")) 9_000 else 1_500) + dice.nextInt(400)
        val start = START + dice.nextInt(20_000) * STEP
        val size = 0.003 + 0.004 * dice.nextDouble()
        val side = if (dice.nextBoolean()) 1 else -1
        var price = 20 + 500 * dice.nextDouble()
        var usual = 0.0
        var spread = 0.0
        val bars = ArrayList<Candle>(count)
        for (i in 0 until count) {
            var drift = 0.0
            if (works && i > LOOK) {
                val cause = formula.cause(bars)
                usual += (cause - usual) / 200
                spread += (abs(cause - usual) - spread) / 200
                if (i > 3 * LOOK && spread > 0) drift = side * EFFECT * size * ((cause - usual) / spread).coerceIn(-3.0, 3.0)
            }
            val wild = if (i < count - LAST) 1.0 else if (kind == Kind.WILD) 3.0 else if (kind == Kind.CALM) 0.3 else 1.0
            val open = price
            price = open * (1 + drift + wild * size * dice.nextGaussian())
            // The volume has busy and quiet hours that nobody plans.
            val volume = 100 * Math.exp(0.6 * dice.nextGaussian()) * (if ((i / 9) % 5 == dice.nextInt(5)) 2.0 else 1.0)
            val share = if (i < count - 24) 0.35 + 0.3 * dice.nextDouble() else if (kind == Kind.BOUGHT) 0.58 + 0.1 * dice.nextDouble() else if (kind == Kind.SOLD) 0.32 + 0.1 * dice.nextDouble() else 0.35 + 0.3 * dice.nextDouble()
            val reach = 0.4 * wild * size
            bars += Candle(start + i * STEP, open, maxOf(open, price) * (1 + reach * dice.nextDouble()), minOf(open, price) * (1 - reach * dice.nextDouble()), price, volume, boughtVolume = if (kind == Kind.NO_SIDES) null else volume * share)
        }
        val name = "X" + String(CharArray(4) { 'A' + dice.nextInt(26) })
        // The tools shall treat the volume like that of an exchange. These prices never leave the exam, and the pupil is told that they are made.
        return MarketSeries(name, Timeframe.H1, bars, feedId = "exam", feedLabel = "prices made for an exam", isSynthetic = false, volumeSemantics = DatasetVolumeSemantics.EXCHANGE.label, datasetId = "exam")
    }

    companion object {
        private const val STUDY = "StudyFormula"
        private const val STEP = 3_600_000L
        private const val START = 1_500_000_000_000L - 1_500_000_000_000L % STEP
        private const val LOOK = 60
        private const val LAST = 40
        private const val EFFECT = 0.1
        private const val MOST_TRIES = 40
        private const val MEASURE = "YES when a measurement on these bars shows it, NO when it was measured and nothing held, UNKNOWN when these bars are too few to measure it."
        private const val FORM = " Begin your answer with one word, YES, NO or UNKNOWN, and then give the reason."

        private fun mean(bars: List<Candle>, n: Int, of: (Candle) -> Double): Double { var s = 0.0; for (i in bars.size - n until bars.size) s += of(bars[i]); return s / n }
        private val FORMULAS = listOf(
            Formula("mean(volume,6)/mean(volume,48)") { b -> mean(b, 6) { it.volume } / mean(b, 48) { it.volume } },
            Formula("delta(close,12)/close") { b -> 1 - b[b.size - 13].close / b.last().close },
            Formula("close/mean(close,24)") { b -> b.last().close / mean(b, 24) { it.close } },
            Formula("mean((high-low)/close,8)") { b -> mean(b, 8) { (it.high - it.low) / it.close } },
            Formula("mean(volume,12)") { b -> mean(b, 12) { it.volume } },
        )
    }
}
