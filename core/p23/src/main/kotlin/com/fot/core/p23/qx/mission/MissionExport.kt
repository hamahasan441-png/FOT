package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.research.ExperimentRecord
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.qx.QxReplayResult
import com.fot.core.p23.qx.QxReplayWindow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What came out of computing the trades of one rule again. */
@Serializable
enum class Rerun(val label: String) {
    SAME("The same trades as the stored test"),
    DIFFERENT("Other trades than the stored test"),
    NOT_COMPARED("There is no stored test to compare with"),
    NOT_POSSIBLE("The trades could not be computed"),
}

@Serializable
data class RuleRerun(val rule: Int, val planId: String, val result: Rerun, val trades: Int, val problem: String = "")

/** The list of a finished file: every entry with its SHA-256, and whether the tests gave the same trades again. */
@Serializable
data class ExportManifest(val format: String, val missionId: String, val writtenAtMs: Long, val reruns: List<RuleRerun>, val files: Map<String, String>)

sealed interface ExportResult {
    data class Done(val manifest: ExportManifest) : ExportResult
    data class Stopped(val reason: String) : ExportResult
}

/**
 * Everything that a mission has, as one ZIP with CSV, JSON and Markdown: its report, claims, tries, rules, trades, capital,
 * costs, data description and checksums. Ordinary rule trades are recomputed and compared with
 * the stored test. Level studies use verified outer records. No tick history or final ledger is exported.
 */
class MissionExport(
    private val missions: MissionStore,
    private val searches: (String) -> List<SavedSearch>,
    private val dataset: (String) -> DatasetManifest?,
    private val experiment: (String) -> ExperimentRecord?,
    private val nowMs: () -> Long,
    private val replay: (String, () -> Boolean) -> QxReplayResult,
) {
    private val json = Json { encodeDefaults = true; prettyPrint = true }

    /** Writes to [out] and closes it. [say] gets what is done now. A stopped file is not complete and has no manifest. */
    fun write(id: String, out: OutputStream, say: (String) -> Unit, interrupted: () -> Boolean): ExportResult {
        out.use {
            val m = missions.load(id) ?: return ExportResult.Stopped("The mission cannot be read.")
            val hashes = LinkedHashMap<String, String>()
            val reruns = ArrayList<RuleRerun>()
            val zip = ZipOutputStream(out.buffered())
            fun entry(name: String, fill: (Appendable) -> Unit) {
                val digest = MessageDigest.getInstance("SHA-256")
                zip.putNextEntry(ZipEntry(name).apply { time = m.createdAtMs })
                val chunk = StringBuilder()
                fun flush() { val b = chunk.toString().toByteArray(); digest.update(b); zip.write(b); chunk.setLength(0) }
                fill(object : Appendable {
                    override fun append(c: Char) = apply { chunk.append(c) }
                    override fun append(s: CharSequence?) = apply { chunk.append(s); if (chunk.length > CHUNK) flush() }
                    override fun append(s: CharSequence?, a: Int, b: Int) = apply { chunk.append(s, a, b) }
                })
                flush()
                zip.closeEntry()
                hashes[name] = digest.digest().joinToString("") { "%02x".format(it) }
            }
            say("Writing the report")
            val tries = searches(id)
            entry("README.md") { it.append(README) }
            if (m.data != null) entry("report.md") { it.append(m.report.ifEmpty { MissionReport.of(m).first }) }
            entry("mission.json") { it.append(json.encodeToString(ResearchMission.serializer(), m)) }
            m.baseline?.let { b -> entry("baseline.json") { it.append(json.encodeToString(MissionBaseline.serializer(), b)) } }
            m.data?.let { d -> dataset(d.datasetId) }?.let { d -> entry("dataset.json") { it.append(json.encodeToString(DatasetManifest.serializer(), d)) } }
            entry("hypotheses.json") { it.append(json.encodeToString(ListSerializer(Hypothesis.serializer()), HypothesisGraph.of(m, tries))) }
            entry("steps.csv") { o -> o.row("time_utc", "phase", "step", "summary"); m.log.forEach { o.row(time(it.atMs), it.step.phase.label, it.step.label, it.summary) } }
            if (tries.isNotEmpty()) {
                entry("searches.json") { it.append(json.encodeToString(ListSerializer(SavedSearch.serializer()), tries)) }
                entry("tries.csv") { o -> writeTries(o, tries) }
            }
            entry("rules.csv") { o ->
                o.row("rule", "strategy", "origin", "state", "verdict", "trades", "mean_r", "net_return_pct", "plan", "why")
                for (c in m.candidates) o.row(c.number, c.draft.recipe.summary(), c.origin, c.state.name, c.verdict, c.trades, c.expectancyR, c.netReturnPct, c.planId, c.critique?.text() ?: c.note)
            }
            m.levelRun?.let { study ->
                say("Verifying committed outer windows")
                val days = linkedSetOf<Long>()
                // Stream one verified window at a time, pinned to the snapshot in mission.json.
                for (receipt in study.receipts) {
                    if (interrupted()) return ExportResult.Stopped("Stopped. The file is not complete.")
                    val record = try { missions.levelArchive.read(id, receipt) } catch (_: IllegalStateException) {
                        return ExportResult.Stopped("Incomplete or damaged level evidence. No manifest was issued.")
                    }
                    days.addAll(record.days)
                    val folder = "levels/window-${record.choice.index + 1}"
                    entry("$folder/record.json") { out ->
                        out.append(Json.encodeToString(com.fot.core.p23.qx.mission.levels.LevelRecord.serializer(), record))
                    }
                    entry("$folder/trades.csv") { o ->
                        o.row("mission", "synthetic", "rule", "chosen", "event", "direction", "confirmation_ms", "order_ms",
                            "fill_ms", "exit_ms", "entry", "exit", "stop", "target", "quantity", "risk", "gross", "spread",
                            "slippage", "fees", "net", "net_r", "reason", "ambiguous")
                        for ((rule, ledger) in record.ledgers) for (t in ledger.trades) {
                            o.row(id, record.synthetic, rule, rule == record.choice.rule.name, t.event, t.direction, t.decisionMs,
                                t.orderMs, t.entryMs, t.exitMs, t.entry, t.exit, t.stop, t.target, t.quantity, t.risk, t.gross,
                                t.spread, t.slippage, t.fees, t.net, t.r, t.reason, t.ambiguous)
                        }
                    }
                }
                study.validation?.let { v ->
                    entry("levels/equity.csv") { o ->
                        o.row("utc_day", "net_r", "equity_r", "drawdown_r")
                        val metrics = v.selected.metrics
                        days.forEachIndexed { index, day ->
                            val equity = metrics.equity[index]
                            o.row(time(day), equity - (metrics.equity.getOrNull(index - 1) ?: 0.0), equity, -metrics.underwater[index])
                        }
                    }
                }
            }
            for (c in m.candidates) {
                val plan = c.planId?.takeIf { c.state == CandidateState.TESTED } ?: continue
                val folder = "rule-${c.number}"
                experiment(plan)?.let { x -> entry("$folder/experiment.json") { it.append(json.encodeToString(ExperimentRecord.serializer(), x)) } }
                say("Computing the trades of rule ${c.number}")
                val got = replay(plan, interrupted)
                if (interrupted()) return ExportResult.Stopped("Stopped. The file is not complete.")
                when (got) {
                    is QxReplayResult.Unavailable -> reruns += RuleRerun(c.number, plan, Rerun.NOT_POSSIBLE, 0, got.reason)
                    is QxReplayResult.Ready -> {
                        val run = got.replay
                        reruns += RuleRerun(c.number, plan, when (run.sameAsStored) { true -> Rerun.SAME; false -> Rerun.DIFFERENT; null -> Rerun.NOT_COMPARED }, run.trades)
                        entry("$folder/rule.csv") { o -> o.row("part", "text"); run.rule.forEach { (a, b) -> o.row(a, b) } }
                        entry("$folder/numbers.csv") { o -> o.row("number", "value", "how"); run.numbers.forEach { o.row(it.name, it.value, it.how) } }
                        entry("$folder/windows.csv") { o -> writeWindows(o, run.windows) }
                        entry("$folder/trades.csv") { o -> writeTrades(o, run.windows, run.timeframe.minutes * 60_000L) }
                        entry("$folder/equity.csv") { o -> writeEquity(o, run.windows) }
                    }
                }
            }
            say("Closing the file")
            val manifest = ExportManifest(FORMAT, id, nowMs(), reruns, LinkedHashMap(hashes))
            zip.putNextEntry(ZipEntry(MANIFEST).apply { time = m.createdAtMs })
            zip.write(json.encodeToString(ExportManifest.serializer(), manifest).toByteArray())
            zip.closeEntry()
            zip.finish()
            zip.flush()
            return ExportResult.Done(manifest)
        }
    }

    private fun writeTries(o: Appendable, searches: List<SavedSearch>) {
        o.row("search", "number", "method", "made_from", "strategy", "trades", "mean_r", "t", "robust_r", "max_fall_r", "profit_factor", "kept", "later_trades", "later_mean_r")
        for (s in searches) for (t in s.trials) o.row(s.round, t.number, t.method.name, t.parents.joinToString(" "), t.dna.summary(), t.score?.trades, t.score?.meanR, t.score?.t, t.score?.robust, t.score?.drawdownR, t.score?.profitFactor, t.kept, t.later?.trades, t.later?.meanR)
    }

    private fun writeWindows(o: Appendable, windows: List<QxReplayWindow>) {
        o.row("window", "learning_from_utc", "test_from_utc", "test_to_utc", "counted", "reason", "trades", "return_pct", "simple_rule_pct", "price_pct")
        for (w in windows) o.row(w.number, time(w.trainFromMs), time(w.fromMs), time(w.toMs), w.counted, w.reason, w.trades.size, w.returnPct, w.baselinePct, w.holdPct)
    }

    /** The signal bar opens at `signal_bar_utc` and confirms the signal when it closes. A test on bars sends the order at that moment, and `entry_utc` opens the bar that filled it. */
    private fun writeTrades(o: Appendable, windows: List<QxReplayWindow>, barMs: Long) {
        o.row("window", "counted", "trade", "direction", "signal_bar_utc", "confirmed_utc", "order_utc", "entry_utc", "exit_utc", "entry_price", "exit_price", "first_stop", "last_stop", "target", "quantity", "risk", "gross", "commission", "spread", "slippage", "swap", "net", "r", "exit_reason",
            "stop_and_target_in_one_bar", "worst_r", "best_r", "bars", "regime")
        for (w in windows) for (t: SimulatedTrade in w.trades) {
            val signal = t.entryContext["signalTimeMs"]?.toLongOrNull()
            val confirmed = signal?.let { time(it + barMs) }
            o.row(w.number, w.counted, t.id, t.direction.name, signal?.let(::time), confirmed, confirmed, time(t.entryTimeMs), time(t.exitTimeMs), t.entryPrice, t.exitPrice, t.initialStopPrice, t.finalStopPrice, t.targetPrice, t.quantity, t.initialRiskAmount,
                t.grossPnl, t.commission, t.spreadCost, t.slippageCost, t.swapCost, t.netPnl, t.rMultiple, t.exitReason, t.ambiguousIntrabar, t.maeR, t.mfeR, t.durationBars, t.entryRegime)
        }
    }

    private fun writeEquity(o: Appendable, windows: List<QxReplayWindow>) {
        o.row("window", "bar_utc", "capital")
        for (w in windows) for (i in 0 until minOf(w.barTimesMs.size, w.equity.size)) o.row(w.number, time(w.barTimesMs[i]), w.equity[i])
    }

    companion object {
        const val FORMAT = "fot-mission-export-1"
        const val MANIFEST = "manifest.json"
        private const val CHUNK = 32_768

        fun fileName(m: ResearchMission): String = "fot-research-" + (m.data?.let { "${it.instrument}-${it.timeframe.label}-" } ?: "").lowercase().replace(Regex("[^a-z0-9-]"), "") + time(m.createdAtMs).take(10) + ".zip"

        private fun time(ms: Long): String = Instant.ofEpochMilli(ms).toString()

        private fun Appendable.row(vararg cells: Any?) {
            cells.forEachIndexed { i, c -> if (i > 0) append(','); append(cell(c)) }
            append('\n')
        }

        /** A text that a spreadsheet would run as a formula gets a quote in front of it. Numbers stay numbers. */
        internal fun cell(value: Any?): String {
            if (value == null) return ""
            if (value is Number || value is Boolean) return value.toString()
            val text = value.toString().replace('\n', ' ').replace('\r', ' ').let { if (it.isNotEmpty() && it[0] in "=+-@\t") "'$it" else it }
            return if (text.any { it == ',' || it == '"' }) "\"" + text.replace("\"", "\"\"") + "\"" else text
        }

        private val README = """
            # Research of FOT

            Everything here is simulated on past prices. Nothing in it is a promise about future prices.

            - `report.md`: the result in words
            - `mission.json`: the instruction, budget, data, steps and rules
            - `baseline.json`: what every rule is compared with, frozen before the first study
            - `dataset.json`: where the prices come from, their licence, quality and fingerprint. The prices themselves are not in this file
            - `hypotheses.json`: the claims, what makes each one false, and what was found
            - `steps.csv`, `rules.csv`: the steps and the rules
            - `tries.csv`, `searches.json`: every strategy that a search tried, also the bad ones
            - `rule-N/trades.csv`, `equity.csv`, `windows.csv`, `rule.csv`: the test windows of rule N, computed again for this file
            - `rule-N/numbers.csv`: these windows together, with how each number was measured
            - `rule-N/experiment.json`: the stored test with its hash
            - Level study records contain frozen outer selections, predictions, trades and exclusion counts.
            - Level equity uses daily realized R and includes eligible days without trades. Sealed ledgers are excluded.
            - `manifest.json`: the SHA-256 of every file and whether the test gave the same trades again

            Times are in UTC. Each window starts again with the same capital. `r` is the result of a trade in units of its first risk.
        """.trimIndent() + "\n"
    }
}
