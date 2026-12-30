package com.fot.core.p23.qx.mission.levels

import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.knowledge.ClaimDraft
import com.fot.core.p23.agent.knowledge.ClaimEvidenceContext
import com.fot.core.p23.agent.knowledge.KnowledgeLedger
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.agent.knowledge.KnowledgeTier
import com.fot.core.p23.agent.knowledge.LedgerResult
import com.fot.core.p23.marketdata.catalog.researchSymbol
import com.fot.core.p23.qx.mission.ResearchMission
import java.util.Locale

/** Explanations use the committed matched paths only. No proposal here can change a running rule. */
data class LevelDiagnosis(val issue: String, val impact: String, val nextStudy: String)

object LevelKnowledge {
    private fun n(v: Double?) = v?.let { String.format(Locale.ROOT, "%.5f", it) } ?: "unavailable"

    fun diagnose(run: LevelRun): List<LevelDiagnosis> = buildList {
        val v = run.validation ?: return@buildList
        val t = v.selected.metrics
        val f = v.forecast
        if (run.plan.coverage.warnings.isNotEmpty() || run.receipts.any { it.incomplete })
            add(LevelDiagnosis("Data integrity", "Missing or incomplete execution paths can change the sample.",
                "Check the source against an independently exported UTC range before a new study."))
        if (t.trades == 0) add(LevelDiagnosis("Abstention", "No rule qualified on sufficient inner data, or none could trade.",
            "Inspect each inner rejection and first-touch counts before proposing a different protocol."))
        if (v.outer.reason.isNotEmpty()) add(LevelDiagnosis("Insufficient independent days", v.outer.reason,
            "Wait for new eligible sessions. Keep the same minimum evidence."))
        if (t.trades > 0 && !v.outer.positive) add(LevelDiagnosis("Uncertain return",
            "The adjusted lower bound is ${n(v.outer.lower)} R per eligible day.",
            "Test a frozen procedure over later periods with no repeated training choices."))
        if (v.firstLosingCost != null) add(LevelDiagnosis("Trading friction",
            "On the tested cost grid the first non-positive net R is at ${n(v.firstLosingCost)}× spread and slippage.",
            "Measure the authorized feed's spread and delay during the same hours."))
        if (f.brier != null && f.frequencyBrier != null && f.brier >= f.frequencyBrier)
            add(LevelDiagnosis("Forecast error", "Brier ${n(f.brier)} did not improve on frequency ${n(f.frequencyBrier)}.",
                "Compare a simpler calibration against the same frequency rule using fresh training periods."))
        if (t.trades > 0 && !v.selected.pairedVsBaseline.positive) add(LevelDiagnosis("Unproven incremental effect",
            "The paired lower bound against the touch rule is ${n(v.selected.pairedVsBaseline.lower)} R/day.",
            "Preregister one difference and repeat only on later matched sessions."))
        if (t.trades > 0 && (t.bestDayShareOfGains ?: 0.0) >= 0.5) add(LevelDiagnosis("Concentration",
            "A single UTC day contributed at least half the sum of positive days.",
            "Compare independent months with and without that session as a sensitivity check."))
        if (t.trades > 0 && v.stress[LevelWalkForward.PLACEBO]?.let { it >= t.totalR } == true)
            add(LevelDiagnosis("Placebo", "Displaced levels matched or exceeded the selected net R.",
                "Retain the null that level location has no incremental effect. Test it on a new sample."))
    }

    /** Retrieval is descriptive and limited to evidence predating the first fit. Text is
     * never inserted into a rule, chart instruction, training matrix or model request. */
    internal fun earlier(m: ResearchMission, memory: ResearchMemoryStore): List<String> {
        val plan = checkNotNull(m.levelRun).plan
        if (plan.synthetic) return emptyList()
        val instrument = researchSymbol(checkNotNull(m.data).instrument)
        val eligible = memory.all().filter { entry ->
            val end = entry.evidenceContext?.dataToMs
            entry.runId != "mission:${m.id}" && entry.strategyVersion == plan.version &&
                entry.timeframe == "M5" && researchSymbol(entry.symbol) == instrument &&
                end != null && end <= plan.schedule.development.from && entry.evidenceRefs.isNotEmpty()
        }.sortedByDescending { it.evidenceContext?.dataToMs }
        return eligible.groupBy { it.category }.values.flatMap { it.take(2) }.take(8).map {
            "Prior ${it.category.label.lowercase()} · ${it.id} · ${it.runId} · through ${it.evidenceContext?.dataToMs}."
        }
    }

    /** Exactly one statistical claim per completed development procedure. A negative finding
     * concerns this procedure and sample only. The held-out ledger is not an input. */
    internal fun remember(m: ResearchMission, memory: ResearchMemoryStore, now: () -> Long): String {
        val run = checkNotNull(m.levelRun)
        val plan = run.plan
        val v = checkNotNull(run.validation)
        val d = checkNotNull(m.data)
        if (plan.synthetic) return "Synthetic study. No market claim entered scientific memory."
        check(memory.lastLoadWarning == null) { "Scientific memory could not be verified." }
        val id = "mission:${m.id}"
        val evidence = listOf(id, "protocol:${plan.hash}", "data:${run.dataDigest}", "signals-tried:${v.trials}") +
            run.receipts.map { "outer:${it.sha256}" }
        val earlier = memory.all().firstOrNull { it.runId == id }
        if (earlier != null) {
            check(earlier.evidenceRefs == evidence && earlier.strategyVersion == plan.version) { "A different finding exists for this study." }
            return "Saved scientific finding ${earlier.id}."
        }
        val issues = diagnose(run)
        val adverse = v.outer.upper?.let { it <= 0.0 } == true && v.selected.metrics.trades > 0
        val category = when {
            adverse -> ResearchMemoryCategory.REJECTED_HYPOTHESIS
            v.passed -> ResearchMemoryCategory.REGIME_SPECIFIC_FINDING
            else -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
        }
        val statement = buildString {
            append("${d.instrument} M5 first approach, ${plan.schedule.development.dates}, ${plan.request.prices.label}. ")
            append("Outer mean ${n(v.outer.mean)} R/day, 95% [${n(v.outer.lower)}, ${n(v.outer.upper)}], ${v.selected.metrics.trades} trades. ")
            append(if (v.passed) "Development screen passed only." else "No established advantage. ${v.failures.firstOrNull().orEmpty()}")
            issues.firstOrNull()?.let { append(" ${it.issue}. ${it.impact} ${it.nextStudy}") }
        }
        val draft = ClaimDraft(id, statement, category, listOf(d.datasetId), synthetic = false, licenceUnknown = false,
            symbol = d.instrument, timeframe = d.timeframe.label, strategyVersion = plan.version,
            limitations = listOf("${plan.feed} · ${plan.fingerprint}", "Development only. No causal inference or trading approval.",
                "${plan.request.prices.label} · fixed costs in ${plan.hash}"),
            evidenceContext = ClaimEvidenceContext(d.instrument, d.assetClass, d.timeframe.label, dataToMs = d.developmentToMs + LevelRequest.BAR),
            subject = if (adverse || !v.passed) KnowledgeSubject.NEGATIVE else KnowledgeSubject.STRATEGY)
        return when (val recorded = KnowledgeLedger(memory, now).record(draft, KnowledgeTier.T2_STATISTICAL_DISCOVERY, evidence, "research-mission", plan.fingerprint)) {
            is LedgerResult.Accepted -> "Saved scientific finding ${recorded.entry.id}."
            is LedgerResult.Rejected -> error("The evidence remains in the mission. Scientific memory refused ${recorded.code}.")
        }
    }
}
