package com.fot.core.p23.qx.mission.levels

import com.fot.core.p23.common.Hashing
import com.fot.core.p23.quant.factor.EquationFit
import com.fot.core.p23.quant.factor.EquationScore
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class LevelPrediction(
    val id: String, val source: String, val support: Boolean, val formed: Long, val activated: Long,
    val predictedAt: Long, val level: Double, val atr: Double, val regime: String,
    val inputs: List<Double>, val probabilities: List<Double>, val touchClose: Long?, val outcomeAt: Long,
    val outcome: LevelOutcome?, val censored: String,
    /** Null for price only. Empty list means unknown coverage at this prediction. */
    val calendar: List<com.fot.core.p23.marketdata.news.ReleaseNotice>? = null,
)

@Serializable
data class InnerTrial(
    val check: UtcRange, val rule: LevelRule, val days: Int, val trades: Int, val netR: Double,
    val model: ForecastCard, val incomplete: Boolean,
)

/** Evidence fixed before the first outer order. Only inner checks may select a rule. */
@Serializable
data class LevelChoice(
    val plan: String, val index: Int, val window: LevelFold, val trials: List<InnerTrial>,
    val rule: LevelRule, val card: ForecastCard, val reasons: Map<String, String>, val seal: String = "",
    val equation: EquationFit? = null,
    val forecast: FrozenForecast? = null,
) {
    private fun digest() = Hashing.sha256(Json.encodeToString(serializer(), copy(seal = "")))
    fun freeze() = copy(seal = digest())
    val intact get() = seal == digest() && trials.all { it.check.until <= window.test.from && it.model.training.until <= it.check.from } &&
        card.training == window.development && forecast != null && card.fitHash == forecast.digest && (equation == null || equation.valid && equation.validationEnds < window.test.from)
}

@Serializable
data class LevelLedger(val trades: List<LevelTrade>, val excluded: Map<String, Int>, val incomplete: Boolean)

@Serializable
data class LevelRecord(
    val mission: String, val synthetic: Boolean, val choice: LevelChoice, val days: List<Long>,
    val predictions: List<LevelPrediction>, val scores: ForecastStats, val ledgers: Map<String, LevelLedger>,
    val equation: EquationScore? = null,
) {
    val chosen get() = ledgers.getValue(choice.rule.name)
    val digest get() = Hashing.sha256(Json.encodeToString(serializer(), this))
    fun receipt() = LevelReceipt(choice.index, choice.seal, choice.rule, days.size, predictions.size, chosen.trades.size,
        chosen.trades.sumOf { it.r }, ledgers.values.any { it.incomplete }, digest, equation)
}

@Serializable
data class LevelReceipt(
    val index: Int, val choice: String, val rule: LevelRule, val days: Int, val events: Int, val trades: Int,
    val netR: Double, val incomplete: Boolean, val sha256: String, val equation: EquationScore? = null,
)

@Serializable
data class LevelVerdict(
    val outer: MeanInterval, val positiveWindows: Int, val stress: Map<String, Double>,
    val firstLosingCost: Double?, val comparisons: List<LevelComparison>, val regimes: Map<String, MeanInterval>,
    val forecast: ForecastStats, val failures: List<String>, val excluded: List<String>, val trials: Int,
    val replays: Int, val rejected: List<String>,
    val newsCounts: Map<String, Int> = emptyMap(),
) {
    val selected get() = comparisons.first()
    val passed get() = failures.isEmpty()
}

@Serializable
data class LevelFinal(
    val receipt: LevelReceipt, val primary: MeanInterval, val paired: MeanInterval,
    val oneAndHalfR: Double, val forecast: ForecastStats, val passed: Boolean,
)

/** The small index travels with the existing mission. Auditable outer ledgers are stored once per window. */
@Serializable
data class LevelRun(
    val plan: LevelPlan, val dataDigest: String = "", val quoteCount: Long = 0,
    val overlaps: Int = 0, val invalidated: Int = 0, val choices: List<LevelChoice> = emptyList(),
    val receipts: List<LevelReceipt> = emptyList(), val validation: LevelVerdict? = null,
    val finalChoice: LevelChoice? = null, val final: LevelFinal? = null,
) {
    /** One rule across its fixed inner checks is one selection trial. All attempts,
     * including unselected equations, are charged to the same search budget. */
    val usedTrials get() = (choices + listOfNotNull(finalChoice)).sumOf { c ->
        c.trials.map { it.rule }.distinct().size + (c.equation?.trials?.size ?: 0)
    }
    val testedRules get() = if (receipts.isEmpty()) 0 else plan.rules.size

    fun checkState() {
        check(plan.intact && plan.rules.firstOrNull() == LevelRule.RECLAIM && plan.rules.distinct() == plan.rules)
        check(receipts.size <= choices.size && choices.size - receipts.size <= 1 && choices.size <= plan.schedule.folds.size)
        choices.forEachIndexed { i, c ->
            check(c.intact && c.index == i && c.plan == plan.hash && c.window == plan.schedule.folds[i])
            check((c.equation?.trials?.size ?: 0) <= plan.equationBudget && plan.maximumTrials <= plan.budget.searchTrials)
            check(c.rule == LevelRule.ABSTAIN || c.rule in plan.rules)
            receipts.getOrNull(i)?.let { check(it.index == i && it.choice == c.seal && it.rule == c.rule) }
        }
        check(validation == null || receipts.size == plan.schedule.folds.size)
        finalChoice?.let { check(it.intact && it.plan == plan.hash && it.window.test == plan.schedule.reserve &&
            it.index == receipts.size && validation?.passed == true) }
        final?.let { check(it.receipt.choice == finalChoice?.seal) }
    }
}

/** No mutable 'best so far' file. An interrupted write either left the same record or no committed receipt.
 * A missing or recovered record after a receipt blocks the run. A replay may never replace a different score. */
internal class LevelArchive(private val directory: File) {
    private fun store(mission: String, index: Int): P23JsonStore<LevelRecord> {
        require(mission.matches(Regex("[0-9a-f-]{36}")) && index in 0..32)
        return P23JsonStore(File(directory, "levels/$mission/fold-$index.json"), LevelRecord.serializer())
    }

    fun read(id: String, receipt: LevelReceipt): LevelRecord {
        val s = store(id, receipt.index)
        val data = s.load() as? StoreLoadResult.Loaded
        check(data != null && !data.recoveredFromBackup && data.value.mission == id && data.value.receipt() == receipt) {
            "Saved walk-forward evidence is missing or damaged. No substitute was used."
        }
        return data.value
    }

    fun commit(record: LevelRecord, bytesLeft: Long): LevelReceipt {
        val receipt = record.receipt()
        val s = store(record.mission, receipt.index)
        check(File(s.file.parentFile, "quarantine").listFiles().isNullOrEmpty()) { "A fold is quarantined. Check the original evidence." }
        if (s.file.exists()) {
            read(record.mission, receipt)
            return receipt
        }
        val bytes = Json.encodeToString(LevelRecord.serializer(), record).toByteArray().size
        check(bytes + 4096L <= bytesLeft && bytes <= 12 * 1_048_576) { "Insufficient evidence storage. No completed record was replaced." }
        check(s.save(record)) { "Could not commit walk-forward evidence. Check free space and resume." }
        return receipt
    }
}
