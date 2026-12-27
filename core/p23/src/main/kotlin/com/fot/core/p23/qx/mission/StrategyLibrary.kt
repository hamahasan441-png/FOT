package com.fot.core.p23.qx.mission

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.QxRecipeFamily

/** Identical parameters on different markets or bar intervals are separate research questions. */
data class StrategyKey(val instrument: String, val assetClass: AssetClass, val timeframe: Timeframe, val configuration: String)

enum class LibraryStatus(val label: String) {
    CONFIRMED("Confirmed"), MIXED("Mixed final tests"), REFUTED("Failed final test"),
    DEVELOPMENT("Development only"), REJECTED("Rejected"), UNDECIDED("Undecided"),
}

class StrategyTest(val missionId: String, val createdAtMs: Long, val data: MissionData, val rule: MissionCandidate, val finalTest: HoldoutUse?)

class SavedStrategy(val key: StrategyKey, val tests: List<StrategyTest>) {
    val confirmations = tests.count { it.finalTest?.outcome == HoldoutOutcome.CONFIRMED }
    val refutations = tests.count { it.finalTest?.outcome == HoldoutOutcome.NOT_CONFIRMED }
    val developmentTests = tests.distinctBy { it.rule.planId }
    val accepted = developmentTests.count { it.rule.verdict == "ACCEPTED" }
    val status = when {
        confirmations > 0 && refutations > 0 -> LibraryStatus.MIXED
        refutations > 0 -> LibraryStatus.REFUTED
        confirmations > 0 -> LibraryStatus.CONFIRMED
        accepted > 0 -> LibraryStatus.DEVELOPMENT
        tests.any { it.rule.verdict == "REJECTED" } -> LibraryStatus.REJECTED
        else -> LibraryStatus.UNDECIDED
    }
}

object StrategyLibrary {
    /** Read saved reports only. A copy of a plan cannot count as another successful validation. */
    fun collect(missions: List<ResearchMission>): List<SavedStrategy> {
        val groups = linkedMapOf<StrategyKey, MutableList<StrategyTest>>()
        for (m in missions.sortedWith(compareByDescending<ResearchMission> { it.createdAtMs }.thenBy { it.id })) {
            if (m.state != MissionState.COMPLETE) continue
            val data = m.data ?: continue
            for (rule in m.candidates) {
                if (!matches(rule, data)) continue
                val recipe = rule.draft.recipe
                if (recipe.errors().isNotEmpty()) continue
                val key = StrategyKey(data.instrument.uppercase(), data.assetClass, data.timeframe, recipe.configurationKey())
                val finalTest = m.holdout?.takeIf {
                    it.candidate == rule.number && rule.verdict == "ACCEPTED" &&
                        it.instrument == data.instrument && it.fromMs > data.developmentToMs &&
                        it.fromMs >= data.holdoutFromMs && it.fromMs <= it.toMs && it.toMs == data.lastMs
                }
                groups.getOrPut(key) { mutableListOf() } += StrategyTest(m.id, m.createdAtMs, data, rule, finalTest)
            }
        }
        return groups.map { (key, tests) ->
            // Keep a saved final decision over a duplicate that only has development results.
            val unique = tests.groupBy { it.rule.planId }.values.flatMap { copies ->
                val decided = copies.filter { it.finalTest?.outcome in decisions }.distinctBy { it.finalTest?.outcome }
                decided.ifEmpty { listOf(copies.firstOrNull { it.finalTest != null } ?: copies.first()) }
            }.sortedByDescending { it.createdAtMs }
            SavedStrategy(key, unique)
        }
    }

    private val decisions = setOf(HoldoutOutcome.CONFIRMED, HoldoutOutcome.NOT_CONFIRMED)

    internal fun matches(rule: MissionCandidate, data: MissionData): Boolean =
        rule.state == CandidateState.TESTED && !rule.planId.isNullOrBlank() &&
            rule.draft.datasetId == data.datasetId && rule.draft.symbol.equals(data.instrument, true) &&
            rule.draft.timeframe == data.timeframe
}

/** Only controlled labels and counts from earlier development checks may enter an authorized proposal. */
object DevelopmentLessons {
    private const val PREFIX = "Earlier development checks on this market and interval included "

    /** Show exactly what was recorded with the proposals, even when later missions have finished. */
    fun usedBy(mission: ResearchMission): String? =
        mission.log.firstOrNull { it.step == MissionStep.CANDIDATES }?.facts?.firstOrNull { it.startsWith(PREFIX) }

    internal fun summary(current: ResearchMission, history: List<ResearchMission>): String {
        val target = current.data ?: return ""
        if (current.question != null || target.developmentToMs >= target.holdoutFromMs) return ""
        val counts = mutableMapOf<Pair<QxRecipeFamily, FailureCause>, Int>()
        val plans = hashSetOf<String>()
        for (old in history) {
            if (old.id == current.id || old.state != MissionState.COMPLETE || old.createdAtMs >= current.createdAtMs ||
                old.log.lastOrNull()?.atMs?.let { it >= current.createdAtMs } == true) continue
            val data = old.data ?: continue
            if (data.assetClass != target.assetClass || data.timeframe != target.timeframe ||
                !data.instrument.equals(target.instrument, true) || data.developmentToMs !in data.fromMs..target.developmentToMs ||
                data.developmentToMs >= data.holdoutFromMs) continue
            for (rule in old.candidates) {
                if (!StrategyLibrary.matches(rule, data) || (rule.verdict != "REJECTED" && rule.verdict != "INCONCLUSIVE")) continue
                val family = rule.draft.recipe.family
                val critique = rule.critique ?: continue
                if (MissionTopic.of(family) !in current.goal.topics || !plans.add(rule.planId!!)) continue
                for (cause in (listOf(critique.cause) + critique.also).distinct()) {
                    val key = family to cause
                    counts[key] = (counts[key] ?: 0) + 1
                }
            }
        }
        if (counts.isEmpty()) return ""
        val top = counts.entries.sortedWith(compareByDescending<Map.Entry<Pair<QxRecipeFamily, FailureCause>, Int>> { it.value }
            .thenBy { it.key.first.name }.thenBy { it.key.second.name }).take(3)
        return PREFIX +
            top.joinToString(", ") { (key, n) -> "${key.first.name} ${key.second.name} ×$n" } + "."
    }
}
