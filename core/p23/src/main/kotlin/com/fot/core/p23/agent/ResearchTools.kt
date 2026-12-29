package com.fot.core.p23.agent

import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.fetch.BinanceArchive
import com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest
import com.fot.core.p23.marketdata.fetch.BinanceMarket
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionCandidate
import com.fot.core.p23.qx.mission.MissionForm
import com.fot.core.p23.qx.mission.MissionReport
import com.fot.core.p23.qx.mission.MissionRunner
import com.fot.core.p23.qx.mission.ResearchGoal
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.TournamentReview

/**
 * The data and the missions of this phone, as Master AI sees them. It can write down a mission or a download for the owner.
 * It has no way to start, change or stop one, and none to open the reserved bars.
 */
interface ResearchDesk {
    /** Newest first, or null when one cannot be read. */
    fun missions(): List<ResearchMission>?
    fun datasets(): List<DatasetManifest>
    /** Saves a mission that waits for the owner. */
    fun propose(form: MissionForm, by: String): MissionRunner.Created
    /** Fills the form of a download. The owner accepts the terms and starts it. */
    fun suggest(request: BinanceArchiveRequest, by: String)
}

/** The typed calls about stored data and missions. */
internal class ResearchTools(private val desk: ResearchDesk, private val nowMs: Long, /** The dataset on the chart, or null. */ private val shown: String?) {
    fun run(call: AgentToolCall): Map<String, String> = when (call.toolName) {
        LIST -> list(call.input[ChartControlTools.OWN_NAMES].toBoolean())
        CREATE -> create(call.input, call.requestedBy, call.taskId)
        READ -> call.input["mission"]?.let { read(mission(it)) } ?: missions()
        COMPARE -> compare(mission(call.input.getValue("first")), mission(call.input.getValue("second")))
        DOWNLOAD -> download(call.input, call.requestedBy)
        else -> error("Tool ${call.toolName} is not about research.")
    }

    private fun list(named: Boolean): Map<String, String> {
        val all = desk.datasets()
        val visible = if (named) all else all.filter { it.datasetId == shown }
        return mapOf("status" to "OK", "datasets" to all.size.toString(), "stored" to visible.take(MAX_ROWS).joinToString("\n", transform = ::row).ifEmpty { if (all.isEmpty()) "none" else "not named" }) +
            (if (visible.size > MAX_ROWS) mapOf("more" to "${visible.size - MAX_ROWS} more are stored.") else emptyMap()) +
            (if (!named && visible.size < all.size) mapOf("limit" to "The owner did not allow FOT to name the own datasets here. The one on the chart can be used.") else emptyMap())
    }

    /** Names come from files of the owner, so they are cut and stay on one line. */
    private fun row(d: DatasetManifest): String {
        val q = d.qualityReport
        return "${d.datasetId}: ${plain(d.instrument, 40)} ${d.resolution.timeframe?.label ?: "no bars"}, ${day(d.timeRangeUtc.firstEventMs)} to ${day(d.timeRangeUtc.lastEventMs)}, ${d.recordCount} records, from ${plain(d.from, 90)}" +
            ". Quality ${q.quality.label.lowercase()}, ${q.gapCount} gaps, ${q.spikeCount} spikes. ${d.volumeSemantics.label}. " +
            (if (d.isSynthetic) "Made prices, no market. " else "") + (MissionRunner.refuses(d)?.let { "No mission: $it" } ?: "A mission can use it.")
    }

    private fun create(input: Map<String, String>, by: String, taskId: String): Map<String, String> {
        val all = desk.missions() ?: error(UNREADABLE)
        val waiting = all.count { it.waitsForOwner }
        val id = input["dataset"]?.trim() ?: shown ?: error("The chart shows no dataset. Name one with dataset, or ask the owner to import data.")
        val d = desk.datasets().firstOrNull { it.datasetId == id } ?: error("There is no dataset with this ID.")
        val from = input["from"]?.let(::chartTime) ?: d.timeRangeUtc.firstEventMs
        val to = input["to"]?.let { t -> chartTime(t).let { if (t.trim().length == 10) it + DAY_MS - 1 else it } } ?: d.timeRangeUtc.lastEventMs
        val usual = MissionBudget()
        // Requests to a model cost money, so only the owner can allow them.
        val budget = MissionBudget(input["rules"]?.toInt() ?: usual.maxCandidates, input["minutes"]?.toInt() ?: usual.maxMinutes, aiProposals = 0, searchTrials = input["tries"]?.toInt() ?: usual.searchTrials)
        val base = MissionForm(id, from, to, plain(input["idea"].orEmpty(), ResearchGoal.MAX_TEXT), budget, taskId = taskId)
        val key = if (taskId.isBlank()) "" else "proposal-" + com.fot.core.p23.common.Hashing.sha256(
            kotlinx.serialization.json.Json.encodeToString(MissionForm.serializer(), base))
        if (waiting >= MAX_WAITING && (key.isEmpty() || all.none { it.mandate?.form?.requestId == key }))
            error("$waiting proposed missions wait for the owner already. The owner starts or cancels them first.")
        val scope = ToolExecutionScope.current() ?: error("Storing needs an active tool execution scope.")
        return when (val made = scope.mutate { desk.propose(base.copy(requestId = key), by) }) {
            is MissionRunner.Created.Refused -> error(made.reason)
            is MissionRunner.Created.Saved -> made.mission.let { m ->
                mapOf("status" to (if (m.waitsForOwner) "WAITS_FOR_OWNER" else m.state.name), "mission" to m.id, "market" to "${plain(d.instrument, 40)} ${d.resolution.timeframe?.label}", "period" to "${day(from)} to ${day(to)}",
                    "budget" to "${budget.maxCandidates} rules, ${budget.maxMinutes} minutes, ${budget.searchTrials} strategies in the search, no AI request",
                    "note" to if (made.reused) "This task already proposed this exact mission. No second mission was saved." else "Nothing runs yet. The owner sees the mission in Research and starts it with one tap, or does not. FOT chooses the rules and the tests; you cannot change them.")
            }
        }
    }

    private fun missions(): Map<String, String> {
        val all = desk.missions() ?: error(UNREADABLE)
        return mapOf("status" to "LIST", "missions" to all.size.toString(), "newest" to all.take(MAX_MISSIONS).joinToString("\n") { "${it.id}: ${line(it)}" }.ifEmpty { "none" }, "note" to "Call again with one ID to read what it found.")
    }

    private fun line(m: ResearchMission) = "${market(m)}, made ${day(m.createdAtMs)}, ${state(m)}" + if (m.ending == null) "" else ". ${MissionReport.conclusion(m)}"
    private fun market(m: ResearchMission) = plain(m.data?.instrument ?: m.goal.market.orEmpty().ifEmpty { "no market yet" }, 40) + (m.data?.timeframe ?: m.goal.timeframe)?.let { " ${it.label}" }.orEmpty()
    private fun state(m: ResearchMission) = (m.ending?.label ?: m.state.label).lowercase() + (if (m.waitsForOwner) ", proposed by ${plain(m.proposedBy, 40)}, the owner did not start it" else "")

    private fun read(m: ResearchMission): Map<String, String> = buildMap {
        put("status", "OK"); put("mission", m.id); put("market", market(m)); put("state", state(m))
        put("idea", plain(m.goal.text, 400))
        if (m.message.isNotBlank()) put("message", plain(m.message, 300))
        m.data?.let { d ->
            put("development", "${day(d.fromMs)} to ${day(d.developmentToMs)}, ${d.developmentBars} bars")
            put("reserved", d.holdoutProblem.ifEmpty { "${day(d.holdoutFromMs)} to ${day(d.lastMs)}, ${d.holdoutBars} bars" })
            put("costs", MissionRunner.costText(d.costs) + " (assumed)")
        }
        if (m.levelRequest != null) {
            put("snapshot", plain(com.fot.core.p23.qx.mission.levels.LevelReport.snapshot(m), 1200))
            put("rules", m.levelRun?.plan?.rules?.joinToString { it.title } ?: "awaiting plan")
            put("developmentLessons", plain(m.levelRun?.validation?.failures?.joinToString(" ").orEmpty(), 900))
            put("steps", m.log.joinToString("\n") { "${it.step.label} · ${plain(it.summary, 180)}" })
            put("note", "Historical research only. No raw prices or trades from the reserve.")
            return@buildMap
        }
        if (m.ending != null) put("conclusion", MissionReport.conclusion(m)) else put("nextStep", m.nextStep?.label ?: "none")
        m.baseline?.let { b -> put("baseline", b.benchmarks.joinToString("; ") { "${it.name} ${MissionRunner.signed(it.netReturnPct)}, ${it.trades} trades" }) }
        if (m.searches.isNotEmpty()) put("searched", "${m.searches.sumOf { it.trials }} strategies in ${m.searches.size} searches. All of them count in the test for luck.")
        val causes = m.candidates.filter { it.state == CandidateState.TESTED }
            .mapNotNull { it.critique }.flatMap { (listOf(it.cause) + it.also).distinct() }
            .groupingBy { it }.eachCount()
        put("developmentLessons", causes.entries.sortedByDescending { it.value }.joinToString("\n") { (cause, count) ->
            "${cause.name} ($count): ${cause.lesson} Retest when ${cause.retestWhen}."
        }.ifEmpty { "No recorded development failures yet." })
        put("rules", m.candidates.joinToString("\n", transform = ::rule).ifEmpty { "none yet" })
        m.holdout?.let { h -> put("untouchedBars", "Rule ${h.candidate}: ${h.outcome.label.lowercase()}, ${h.trades} trades, ${MissionRunner.signed(h.netReturnPct)}; the baseline ${MissionRunner.signed(h.baselineReturnPct)}. ${plain(h.reason, 200)}") }
        if (m.tournament) m.log.firstOrNull { it.step == com.fot.core.p23.qx.mission.MissionStep.SEARCH }?.let {
            val memory = it.facts.filter { line -> line.startsWith("Market memory") || line.startsWith("Fresh development") || line.startsWith("Memory #") }
            put("tournament", plain((listOf(it.summary) + (it.facts - memory.toSet())).joinToString(" "), 2_000))
            if (memory.isNotEmpty()) put("marketMemory", plain(memory.joinToString(" "), 1_200))
            if (m.candidates.isNotEmpty()) put("robustness", plain(m.candidates.joinToString(" ", transform = TournamentReview::checks), 1_200))
        }
        put("steps", m.log.joinToString("\n") { "${it.step.label}: ${plain(it.summary, 240)}" }.ifEmpty { "none yet" })
        put("note", "Results of the past after assumed costs. A rule is confirmed only when the untouched bars agree.")
    }

    private fun rule(c: MissionCandidate): String = "${c.number}. ${plain(c.draft.recipe.summary(), 220)}: ${c.verdict.ifEmpty { c.state.name.replace('_', ' ') }.lowercase()}" +
        (if (c.state == CandidateState.TESTED) ", ${c.trades} trades, ${MissionRunner.signed(c.netReturnPct)}" else "") + (c.critique?.let { ". ${plain(it.text(), 260)}" } ?: "")

    private fun compare(a: ResearchMission, b: ResearchMission): Map<String, String> {
        if (a.id == b.id) error("Give two different missions.")
        val x = a.data; val y = b.data
        val apart = if (x == null || y == null) listOf("At least one of them has no data yet.") else listOfNotNull(
            if (x.instrument != y.instrument || x.timeframe != y.timeframe) "They are about different markets or bar sizes." else null,
            if (x.fingerprint != y.fingerprint) "They read different files." else null,
            if (x.fromMs != y.fromMs || x.developmentToMs != y.developmentToMs) "They cover different days." else null,
            if (x.costs != y.costs) "They assume different costs." else null)
        fun both(f: (ResearchMission) -> String) = "first: ${f(a)}\nsecond: ${f(b)}"
        return mapOf("status" to "OK", "first" to "${a.id}: ${market(a)}, ${state(a)}", "second" to "${b.id}: ${market(b)}, ${state(b)}",
            "comparable" to if (apart.isEmpty()) "Same bars and costs." else "NO. ${apart.joinToString(" ")} A difference of the results can come from that.",
            "conclusion" to both { if (it.ending == null) "not finished" else MissionReport.conclusion(it) },
            "baseline" to both { m -> m.baseline?.benchmarks?.joinToString("; ") { "${it.name} ${MissionRunner.signed(it.netReturnPct)}" } ?: "none" },
            "tried" to both { m -> "${m.searches.sumOf { it.trials }} strategies searched, ${m.candidates.count { it.state == CandidateState.TESTED }} rules tested, ${m.accepted.size} passed" },
            "bestRule" to both { m -> (m.accepted.firstOrNull() ?: m.candidates.filter { it.state == CandidateState.TESTED }.maxByOrNull { it.netReturnPct ?: Double.NEGATIVE_INFINITY })?.let(::rule) ?: "none" },
            "untouchedBars" to both { m -> m.holdout?.let { "${it.outcome.label.lowercase()}, ${it.trades} trades, ${MissionRunner.signed(it.netReturnPct)}" } ?: "not opened" },
            "note" to "The one that tried more looks better by luck alone. Only the test on untouched bars decides, and each stretch of them can be used once.")
    }

    private fun download(input: Map<String, String>, by: String): Map<String, String> {
        val market = BinanceMarket.valueOf(input["market"] ?: BinanceMarket.SPOT.name)
        val request = BinanceArchiveRequest(input.getValue("asset").trim().uppercase(), Timeframe.entries.first { it.label == input.getValue("barSize") }, input.getValue("from").trim(), input.getValue("to").trim(), market, positions = input["positions"].toBoolean())
        BinanceArchive.problem(request, nowMs)?.let { error(it) }
        (ToolExecutionScope.current() ?: error("Storing needs an active tool execution scope.")).mutate { desk.suggest(request, by) }
        return mapOf("status" to "WAITS_FOR_OWNER", "download" to "${request.symbol} ${request.timeframe.label}, ${request.fromMonth} to ${request.toMonth}, ${market.label}" + (if (request.positions) ", with positions" else ""),
            "source" to "the public archive of Binance", "note" to "Nothing is loaded yet. The form in Data is filled. The owner reads the terms of the publisher, accepts them and starts the download, or does not.")
    }

    /** The whole ID, or its first characters when only one mission begins like that. */
    private fun mission(id: String): ResearchMission {
        val asked = id.trim().lowercase()
        val fits = (desk.missions() ?: error(UNREADABLE)).filter { it.id == asked || asked.length >= MIN_ID && it.id.startsWith(asked) }
        return fits.singleOrNull() ?: error("No mission has the ID '${plain(id, 40)}'. A call without an ID lists them.")
    }

    private fun day(ms: Long) = KnowledgePack.day(ms)

    companion object {
        const val LIST = "ListData"
        const val CREATE = "CreateMission"
        const val READ = "ReadMission"
        const val COMPARE = "CompareMissions"
        const val DOWNLOAD = "SuggestDownload"
        val names = setOf(LIST, CREATE, READ, COMPARE, DOWNLOAD)
        /** They leave something for the owner to decide, so stored steps do not repeat them. */
        val MAKES = setOf(CREATE, DOWNLOAD)
        /** Proposals of a model that the owner did not answer yet. */
        const val MAX_WAITING = 3
        private const val MAX_ROWS = 20
        private const val MAX_MISSIONS = 10
        private const val MIN_ID = 6
        private const val DAY_MS = 86_400_000L
        private const val UNREADABLE = "A saved mission cannot be read, so none is shown and none is made."
        private val SPACES = Regex("[\\s\\p{Cntrl}]+")

        /** One line of at most [max] characters. */
        internal fun plain(text: String, max: Int): String = text.replace(SPACES, " ").trim().let { if (it.length <= max) it else it.take(max - 1) + "…" }
    }
}
