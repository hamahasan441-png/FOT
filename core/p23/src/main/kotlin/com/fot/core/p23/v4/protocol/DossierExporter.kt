package com.fot.core.p23.v4.protocol

import java.util.Locale

/** Human-readable Markdown for a [ResearchDossier]. Every number shown comes from the dossier; nothing is recomputed. */
object DossierExporter {
    fun toMarkdown(d: ResearchDossier): String = buildString {
        appendLine("# Research Dossier — ${d.hypothesisId}")
        appendLine()
        appendLine("> Simulated research only. No promotion. No statistic here is a probability of profit.")
        appendLine()
        appendLine("| Field | Value |")
        appendLine("|---|---|")
        row("Run", d.runId)
        row("Status", d.status.name)
        row("Protocol", d.protocolVersion)
        row("Spec hash", d.specHash)
        row("Strategy", d.strategyVersion)
        row("Statistical policy", d.policyVersion)
        row("Seed", d.seed.toString())
        row("Dataset", d.dataset?.label ?: "none")
        row("Dataset fingerprint", d.dataset?.fingerprint ?: "none")
        row("Tier cap", d.licenceCap ?: "none")
        row("Tier outcome", d.tierOutcome ?: "no claim recorded")
        row("Experiment", d.experimentId ?: "not recorded")
        row("Run Card", d.runCardHash ?: "not recorded")
        row("Draft version", d.draftVersionId ?: "none")
        row("Dossier hash", d.dossierHash)
        appendLine()
        appendLine("## Summary")
        appendLine()
        appendLine(d.summary)
        appendLine()
        appendLine("## Research question")
        appendLine()
        appendLine(d.researchQuestion)
        appendLine()
        appendLine("## Steps")
        appendLine()
        appendLine("| # | Step | Status | Reason | Record hash |")
        appendLine("|---|---|---|---|---|")
        for (s in d.steps) appendLine("| ${s.step} | ${cell(s.name)} | ${s.status.name} | ${cell(s.reason)} | `${s.recordHash.take(12)}` |")
        val missing = (d.steps.size + 1..ResearchProtocol.STEPS.size)
        for (n in missing) appendLine("| $n | ${cell(ResearchProtocol.STEPS[n - 1])} | NOT RUN | — | — |")
        appendLine()
        appendLine("## Verdicts")
        appendLine()
        if (d.verdicts.isEmpty()) appendLine("No verdicts were reached.") else {
            appendLine("| Step | Check | Outcome | Value | n | Policy | Reason |")
            appendLine("|---|---|---|---|---|---|---|")
            for (v in d.verdicts) appendLine("| ${v.step} | ${v.name} | ${v.outcome} | ${v.value?.let(::num) ?: "—"} | ${v.sampleSize ?: "—"} | ${cell(v.policyVersion)} | ${cell(v.reason)} |")
        }
        appendLine()
        appendLine("## Regimes")
        appendLine()
        if (d.regimeTable.isEmpty()) appendLine("No trades to compare across regimes.") else {
            appendLine("| Regime | Trades | Avg R | Note |")
            appendLine("|---|---|---|---|")
            for (r in d.regimeTable) appendLine("| ${r.regime} | ${r.trades} | ${r.avgR?.let(::num) ?: "insufficient sample"} | ${cell(r.note)} |")
        }
        appendLine()
        appendLine("## Attribution")
        appendLine()
        if (d.attribution.isEmpty()) appendLine("No attribution (no closed trades or step not reached).")
        else d.attribution.forEach { (k, v) -> appendLine("- $k: $v") }
        appendLine()
        appendLine("## Comparison with the knowledge ledger")
        appendLine()
        if (d.comparison.isEmpty()) appendLine("No related claims.")
        else d.comparison.forEach { appendLine("- ${it.claimId} (${it.tier ?: "no tier"}): ${it.relation} — ${it.statement}") }
        appendLine()
        list("Stop reasons", d.stopReasons, "None.")
        list("Downgrade reasons", d.downgradeReasons, "None.")
        list("Limitations", d.limitations, "None stated.")
    }

    private fun StringBuilder.row(k: String, v: String) { appendLine("| $k | ${cell(v)} |") }

    private fun StringBuilder.list(title: String, items: List<String>, empty: String) {
        appendLine("## $title")
        appendLine()
        if (items.isEmpty()) appendLine(empty) else items.forEach { appendLine("- $it") }
        appendLine()
    }

    private fun cell(s: String) = s.replace("|", "\\|").replace("\n", " ")
    private fun num(v: Double) = String.format(Locale.ROOT, "%.4f", v)
}
