package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.stats.TestSight
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.qx.mission.levels.LevelArchive
import com.fot.core.p23.qx.mission.levels.LevelRecord
import com.fot.core.p23.qx.mission.levels.LevelRequest
import com.fot.core.p23.qx.mission.levels.LevelRun
import com.fot.core.p23.omega.dna.DnaSearch
import com.fot.core.p23.omega.dna.MethodRecord
import com.fot.core.p23.omega.dna.SearchEnd
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.qx.WalkForwardTiming
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.OverlappingFileLockException

/** The order of the work. A mission that stops goes on with the first step that is not in its log. */
@Serializable
enum class MissionStep(val label: String, val phase: MissionPhase) {
    GOAL("Understand the instruction", MissionPhase.CREATED),
    DATA("Find the data", MissionPhase.DATA_VALIDATION),
    QUALITY("Check the data", MissionPhase.DATA_VALIDATION),
    RESERVE("Keep the last part for the end", MissionPhase.DATA_VALIDATION),
    BASELINE("Freeze what every rule is compared with", MissionPhase.BASELINE),
    BEHAVIOUR("Measure how the market behaves", MissionPhase.DISCOVERY),
    KNOWLEDGE("Read what is already known", MissionPhase.DISCOVERY),
    STUDY("Study the topics", MissionPhase.DISCOVERY),
    SEARCH("Search for strategies", MissionPhase.DISCOVERY),
    CANDIDATES("Write rules to test", MissionPhase.DISCOVERY),
    TEST("Test the rules", MissionPhase.EXPERIMENT),
    CRITIQUE("Find why rules failed", MissionPhase.CRITIQUE),
    REFINE("Change what can be better and try again", MissionPhase.EVOLUTION),
    HOLDOUT("Use the untouched data once", MissionPhase.VALIDATION),
    LEARN("Save what was learned", MissionPhase.FINAL_REPORT),
    REPORT("Write the report", MissionPhase.FINAL_REPORT),
}

/** The steps in larger parts, for a view that has no room for all of them. */
@Serializable
enum class MissionPhase(val label: String) {
    CREATED("Created"), DATA_VALIDATION("Data"), BASELINE("Baseline"), DISCOVERY("Discovery"), EXPERIMENT("Tests"), CRITIQUE("Critique"), EVOLUTION("Evolution"),
    VALIDATION("Validation"), FINAL_REPORT("Report"),
}

/** How a mission ended. Work that was done in full can still leave the question open. */
@Serializable
enum class MissionEnding(val label: String) {
    COMPLETE("Complete"),
    /** Every step was done, but the data does not decide. */
    INCONCLUSIVE("Inconclusive"),
    FAILED("Stopped by a problem"), CANCELLED("Cancelled"),
    /** Something outside of the mission is missing or not good enough. */
    BLOCKED("Blocked"),
}

@Serializable
enum class MissionState(val label: String, val finished: Boolean = false) {
    READY("Ready"), RUNNING("Running"), PAUSED("Paused"), NEEDS_DATA("Needs data"), NEEDS_ANSWER("Needs an answer"),
    /** The phone is hot, or its battery or storage is low. The mission goes on by itself. */
    WAITS("Waits for the phone"),
    COMPLETE("Complete", true), CANCELLED("Cancelled", true), FAILED("Stopped by a problem"),
}

/** Set by the owner. A test that has started is finished before the time limit counts. */
@Serializable
data class MissionBudget(
    val maxCandidates: Int = 6,
    val maxMinutes: Int = 60,
    val aiProposals: Int = 0,
    /** Highest total of all reservations of this phone that the owner accepted, or empty for the gateway. */
    val aiCapUsd: String = "",
    /** Combined strategy search limit across discovery and refinement on development bars. */
    val searchTrials: Int = 160,
    /** What the mission may add to the storage of the app. */
    val maxStorageMb: Int = 200,
    /** Share of the selected time span reserved before discovering any rules. */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val holdoutPercent: Int = 20,
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val timing: WalkForwardTiming? = null,
) {
    fun problem(): String? = when {
        timing?.problem() != null -> timing.problem()
        holdoutPercent !in 10..50 -> "Choose 10 to 50 percent for the final test."
        maxCandidates !in 1..12 -> "Choose 1 to 12 rules."
        maxMinutes !in 1..600 -> "Choose 1 to 600 minutes."
        aiProposals !in 0..3 -> "Choose 0 to 3 AI proposals."
        searchTrials != 0 && searchTrials !in DnaSearch.MIN_TRIALS..MAX_SEARCH -> "Choose 0 or ${DnaSearch.MIN_TRIALS} to $MAX_SEARCH strategies for the search."
        maxStorageMb !in 10..2_000 -> "Choose 10 to 2000 MB of storage."
        else -> null
    }

    /** Only reserve a second round when it can meet the search engine's minimum. */
    internal val discoveryTrials: Int get() =
        if (maxCandidates >= 3 && searchTrials / 4 >= DnaSearch.MIN_TRIALS) searchTrials - searchTrials / 4 else searchTrials

    internal fun refinementTrials(alreadyTried: Int): Int =
        (searchTrials - alreadyTried.coerceAtLeast(0)).takeIf { it >= DnaSearch.MIN_TRIALS } ?: 0

    companion object { const val MAX_SEARCH = 2_000 }
}

/** What one search of the mission did. The trials themselves are in the [com.fot.core.p23.omega.dna.SearchStore]. */
@Serializable
data class SearchSummary(val round: Int, val trials: Int, val kinds: Int, val checked: Int, val held: Int, val end: SearchEnd, val methods: List<MethodRecord>)

@Serializable
data class MissionLogEntry(val step: MissionStep, val summary: String, val facts: List<String> = emptyList(), val atMs: Long)

/** The data of a mission. All times are open times of bars. The bars from [holdoutFromMs] on are not read before the last test. */
@Serializable
data class MissionData(
    val datasetId: String,
    val fingerprint: String,
    val instrument: String,
    val assetClass: AssetClass,
    val timeframe: Timeframe,
    val costs: ExecutionCosts,
    val fromMs: Long,
    val lastMs: Long,
    val developmentToMs: Long = 0L,
    val developmentBars: Int = 0,
    val holdoutFromMs: Long = 0L,
    val holdoutBars: Int = 0,
    /** Why the bars at the end are no independent test, or empty. */
    val holdoutProblem: String = "",
    /** The market that stands beside [instrument] in every bar, or empty. */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val other: String = "",
)

@Serializable
enum class CandidateState { WAITING, TESTED, NOT_VALID, NOT_TESTED }

/** What the owner chose in the form of a mission. The dates are the first and the last moment that may be read. */
@Serializable
data class MissionForm(
    val datasetId: String, val fromMs: Long, val toMs: Long, val idea: String = "",
    val budget: MissionBudget = MissionBudget(), val model: String = "", val tournament: Boolean = false,
    val levels: LevelRequest? = null, val requestId: String = "", val originalGoal: String = "",
    val parentMission: String = "", val taskId: String = "",
)

/** A retry carries the same caller-generated request id. Only the owner may start a changed version. */
@Serializable
data class MissionMandate(
    val form: MissionForm, val scheduledMs: Long?, val author: String, val version: Int = 1,
    val automaticRange: Boolean = false,
    val permissions: List<String> = listOf("read selected dataset", "historical validation", "save evidence"),
    val excluded: List<String> = listOf("live orders", "strategy activation", "change scope", "open reserve outside validation"),
    val evidence: List<String> = listOf("frozen baseline", "time-ordered tests", "costs", "reasoned verdict"),
    val hash: String = "",
) {
    fun freeze() = copy(hash = Hashing.sha256(json.encodeToString(serializer(), copy(hash = ""))))
    val intact get() = version == 1 && hash == freeze().hash
    private companion object { val json = Json { encodeDefaults = true } }
}

@Serializable
data class MissionCheck(val name: String, val outcome: String, val value: Double?, val reason: String)

@Serializable
data class MissionCandidate(
    val number: Int,
    val origin: String,
    val draft: QxAiDraft,
    val refines: Int? = null,
    val state: CandidateState = CandidateState.WAITING,
    val planId: String? = null,
    /** ACCEPTED, REJECTED or INCONCLUSIVE. */
    val verdict: String = "",
    val trades: Int = 0,
    val expectancyR: Double? = null,
    val netReturnPct: Double? = null,
    val checks: List<MissionCheck> = emptyList(),
    val why: List<String> = emptyList(),
    val experimentId: String? = null,
    val claimId: String? = null,
    val dossierHash: String = "",
    val note: String = "",
    /** The chance that the entries beat random ones, from earlier tests on this phone; null when these predict nothing. */
    val chance: Double? = null,
    /** The plan on another market that this rule was taken from without a change, or empty. */
    val fromPlan: String = "",
    /** Why it failed and what that allows. Null before the critique and for a rule that passed. */
    val critique: MissionCritique? = null,
    /** What the test found besides its checks, for a rule that passed too. Nothing is decided with it. */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val notes: List<String> = emptyList(),
    /** What the test could see and what it leaves possible, for a rule that did not pass. Empty for older tests. */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val sight: String = "",
    /** The largest edge of a trade that is still possible, in R. Null for older tests and for too few trades. */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val possibleEdgeR: Double? = null,
) {
    /** True when an edge worth having may still be there. The test could not tell then, which is not the same as a no. */
    val couldNotTell: Boolean get() = possibleEdgeR != null && possibleEdgeR >= TestSight.WORTH_R

    /** Fifth percentile of totals in the development block bootstrap. */
    val bootstrapFloor: Double? get() = checks.firstOrNull { it.name == "BLOCK_BOOTSTRAP" }?.value

    fun passed(check: String) = checks.any { it.name == check && it.outcome == "PASS" }
}

@Serializable
enum class HoldoutOutcome(val label: String) { OPENED("Opened"), CONFIRMED("Confirmed"), NOT_CONFIRMED("Not confirmed"), UNCERTAIN("Uncertain") }

/** Saved before the bars are read, so an interrupted mission cannot choose another candidate. */
@Serializable
data class HoldoutUse(
    val candidate: Int,
    val instrument: String,
    val fromMs: Long,
    val toMs: Long,
    val outcome: HoldoutOutcome = HoldoutOutcome.OPENED,
    val trades: Int = 0,
    val netReturnPct: Double? = null,
    val baselineReturnPct: Double? = null,
    val holdReturnPct: Double? = null,
    val reason: String = "",
)

/** The place of a mission that waits for its turn. The owner gives it. */
@Serializable
enum class MissionTurn(val label: String) { FIRST("Before the others"), NORMAL("In its order"), LAST("After the others") }

/** Part of every question about a shorter history. */
internal const val GO_ON = "or go on with"

@Serializable
data class ResearchMission(
    val id: String,
    val createdAtMs: Long,
    val goal: ResearchGoal,
    val budget: MissionBudget,
    /** The owner's model for proposals, or empty. */
    val model: String = "",
    /** A dataset that the owner chose, or empty. */
    val datasetId: String = "",
    val acceptShorter: Boolean = false,
    val state: MissionState = MissionState.READY,
    /** What the owner must do, or why the mission stopped. */
    val message: String = "",
    val data: MissionData? = null,
    val log: List<MissionLogEntry> = emptyList(),
    val candidates: List<MissionCandidate> = emptyList(),
    /** AI requests that were sent. A request whose answer was lost counts and is not repeated. */
    val aiRequests: Int = 0,
    val holdout: HoldoutUse? = null,
    val usedMs: Long = 0L,
    val report: String = "",
    val reportHash: String = "",
    /** How often the app ended during the same piece of work. */
    val restarts: Int = 0,
    val evidence: List<MissionEvidence> = emptyList(),
    /** What the owner saw before the evidence went on the chart, or empty. */
    val viewBefore: String = "",
    /** Set when FOT started this mission by itself. */
    val question: MissionQuestion? = null,
    /** Frozen before the first study. Null in missions of earlier versions. */
    val baseline: MissionBaseline? = null,
    val searches: List<SearchSummary> = emptyList(),
    /** Storage of all research when the mission began, for its own limit. */
    val storedAtStart: Long = -1L,
    /** The mission stopped because something outside of it is missing or not good enough, not because of an error. */
    val blocked: Boolean = false,
    /** Who wrote the mission down, when it was not the owner. The owner started it, else it never ran. */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val proposedBy: String = "",
    /** The owner wants it to start by itself when no other mission works. Null when it has no place in the queue. */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val turn: MissionTurn? = null,
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val suggestion: LabSuggestion? = null,
    /** Earliest automatic start requested by the owner, in UTC milliseconds. */
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val notBeforeMs: Long? = null,
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val tournament: Boolean = false,
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val mandate: MissionMandate? = null,
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault(EncodeDefault.Mode.NEVER) val levelRun: LevelRun? = null,
) {
    val levelRequest get() = mandate?.form?.levels
    val canSuggest: Boolean get() = levelRequest == null && !tournament && suggestion == null && question == null && !queued &&
        (state == MissionState.RUNNING || state == MissionState.PAUSED) && !done(MissionStep.CANDIDATES) &&
        holdout == null && budget.maxCandidates >= 3
    val hasFeedbackSlot: Boolean get() = budget.aiProposals >= 2 && budget.maxCandidates >= 3 && question == null

    /** Somebody else wrote it down, and the owner did not start it yet. */
    val waitsForOwner: Boolean get() = proposedBy.isNotEmpty() && state == MissionState.READY && data == null && log.isEmpty() && turn == null
    val queued: Boolean get() = turn != null && (state == MissionState.READY || state == MissionState.PAUSED)
    /** The owner did not stop this mission. Work that ended the app again and again is not started without the owner. */
    val goesOn: Boolean get() = state == MissionState.WAITS || state == MissionState.RUNNING && restarts < MAX_RESTARTS
    /** Nothing more comes unless the owner asks for it. */
    val over: Boolean get() = state.finished || state == MissionState.FAILED
    fun done(step: MissionStep) = log.any { it.step == step }
    val nextStep: MissionStep? get() = MissionStep.entries.firstOrNull { !done(it) }
    /** The data covers a part of the chosen time only, and the owner can say that this is enough. */
    val asksForShorter: Boolean get() = state == MissionState.NEEDS_ANSWER && data == null && GO_ON in message
    val accepted: List<MissionCandidate> get() = candidates.filter { it.verdict == "ACCEPTED" }

    /** The development ranking is frozen as soon as the final test opens. */
    val selectedRule: MissionCandidate? get() {
        val opened = holdout
        if (opened != null) return candidates.firstOrNull { it.number == opened.candidate }
        return accepted.maxWithOrNull(compareBy<MissionCandidate> { it.bootstrapFloor ?: Double.NEGATIVE_INFINITY }
            .thenByDescending { it.number })
    }

    /** Only completed missions with matching saved evidence belong in the confirmed list. */
    val confirmedRule: MissionCandidate? get() {
        if (state != MissionState.COMPLETE || holdout?.outcome != HoldoutOutcome.CONFIRMED) return null
        return selectedRule?.takeIf { it.state == CandidateState.TESTED && it.verdict == "ACCEPTED" }
    }

    /** Null while the mission can still go on. */
    val ending: MissionEnding? get() = when (state) {
        MissionState.COMPLETE -> if (decided) MissionEnding.COMPLETE else MissionEnding.INCONCLUSIVE
        MissionState.CANCELLED -> MissionEnding.CANCELLED
        MissionState.FAILED -> if (blocked) MissionEnding.BLOCKED else MissionEnding.FAILED
        else -> null
    }

    /** The untouched bars gave an answer, or there was something to test and every rule was refuted. */
    private val decided: Boolean get() = when {
        holdout != null -> holdout.outcome == HoldoutOutcome.CONFIRMED || holdout.outcome == HoldoutOutcome.NOT_CONFIRMED
        accepted.isNotEmpty() -> false
        candidates.none { it.state == CandidateState.TESTED } -> question != null && candidates.isEmpty()
        else -> candidates.filter { it.state == CandidateState.TESTED }.all { it.verdict == "REJECTED" }
    }

    companion object {
        /** So often work goes on by itself after the app was ended during the same step. */
        const val MAX_RESTARTS = 3
    }
}

/** Optional branch requested during discovery. Only AI_TEXT may enter the model prompt. */
@Serializable
enum class LabBranch(val label: String) {
    SWEEP("Sweep"), BREAKOUT("Breakout"), REVERSION("Reversion"), AI_TEXT("Ask Master AI")
}

@Serializable
data class LabSuggestion(val kind: LabBranch, val text: String = "") {
    val title: String get() = if (kind == LabBranch.AI_TEXT) text else kind.label
    val origin: String get() = if (kind == LabBranch.AI_TEXT) "AI proposal: challenger" else "Lab branch"
}

/** One file for each mission. A damaged file blocks new missions, because it may reserve data. */
class MissionStore(private val directory: File) {
    private val idPattern = Regex("^[a-f0-9-]{36}$")
    private fun store(id: String) = P23JsonStore(File(directory, "$id.json"), ResearchMission.serializer(), maxSupportedSchemaVersion = 2)
    internal val levelArchive = LevelArchive(directory)
    internal val exposure = MissionExposure(directory)

    /** Only the ordinary imported chart records a view. Lab windows already have a frozen scope. */
    fun viewed(chart: com.fot.core.p23.marketdata.catalog.ChartDataset,
               source: com.fot.core.p23.marketdata.catalog.DatasetManifest): Boolean = runCatching {
        require(chart.datasetId == source.datasetId && chart.instrument.symbol == source.instrument &&
            chart.series.isSynthetic == source.isSynthetic && chart.series.timeframe == source.resolution.timeframe)
        exposure.viewed(chart, source.fingerprint, source.other?.instrument.orEmpty())
    }.isSuccess

    /** JVM and operating system locks cover two controllers, a worker and two simultaneous callbacks.
     * The OS releases the lease at process death. Reading progress and signalling a pause never wait for it. */
    internal fun <T> exclusive(name: String, busy: () -> T, action: () -> T): T {
        require(name == "run" || name == "create")
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory)
        RandomAccessFile(File(directory, ".$name.lock"), "rw").use { file ->
            val lease = try { file.channel.tryLock() } catch (_: OverlappingFileLockException) { null }
            if (lease == null) return busy()
            lease.use { return action() }
        }
    }

    /** Explicitly excludes final prices and trades from charts, discovery exports and provider context. */
    fun levelRecords(id: String): List<LevelRecord> {
        val run = load(id)?.levelRun ?: return emptyList()
        run.checkState()
        return run.receipts.map { levelArchive.read(id, it) }
    }

    /** Reads one development ledger, including the immutable selection and its digest. */
    fun levelRecord(id: String, index: Int): LevelRecord {
        val run = checkNotNull(load(id)?.levelRun) { "The saved study is missing or damaged." }
        run.checkState()
        return levelArchive.read(id, requireNotNull(run.receipts.getOrNull(index)) { "No recorded outer test at this index." })
    }

    @Synchronized fun ids(): List<String> = directory.listFiles().orEmpty().filter { it.isFile && ".tmp-" !in it.name }.map { it.name.substringBefore(".json") }
        .filter { idPattern.matches(it) }.distinct().sorted()

    /** Null when the file is missing, damaged or only an older copy. */
    @Synchronized fun load(id: String): ResearchMission? {
        if (!idPattern.matches(id) || !store(id).file.isFile) return null
        val loaded = store(id).load() as? StoreLoadResult.Loaded ?: return null
        val m = loaded.value
        if (loaded.recoveredFromBackup || m.id != id || m.mandate?.intact == false) return null
        val run = m.levelRun
        if (run != null && (run.plan.missionId != id || m.levelRequest != run.plan.request ||
                runCatching { run.checkState() }.isFailure)) return null
        return m
    }

    @Synchronized fun save(mission: ResearchMission) {
        check(idPattern.matches(mission.id) && mission.mandate?.intact != false)
        val s = store(mission.id)
        val version = if (mission.mandate != null || mission.levelRun != null) 2 else 1
        synchronized(writes[mission.id.hashCode() and 31]) {
            val previous = if (s.file.exists()) checkNotNull(load(mission.id)) { "Damaged checkpoint. No earlier file was replaced." }
            else {
                check(!File(s.file.path + ".bak1").exists() && !File(s.file.path + ".bak2").exists() &&
                    File(directory, "quarantine").listFiles()?.none { it.name.startsWith(s.file.name) } != false) {
                    "Original checkpoint missing. No replacement was created."
                }
                null
            }
            check(previous?.mandate == null || previous.mandate == mission.mandate) { "A saved mandate cannot be replaced." }
            previous?.levelRun?.let { prior ->
                val now = checkNotNull(mission.levelRun)
                check(prior.plan == now.plan && prior.choices == now.choices.take(prior.choices.size) &&
                    prior.receipts == now.receipts.take(prior.receipts.size) &&
                    (prior.validation == null || prior.validation == now.validation) &&
                    (prior.finalChoice == null || prior.finalChoice == now.finalChoice) &&
                    (prior.final == null || prior.final == now.final)) { "The saved study cannot be rolled back." }
            }
            exposure.protect(mission, previous) {
                check(s.saveAs(mission, version)) { s.lastSaveWarning ?: "The mission could not be saved." }
            }
        }
    }

    private companion object { val writes = Array(32) { Any() } }

    // The disk copy is authoritative on restart. The map only bridges an in-flight
    // worker's older snapshot until its next checkpoint, without rereading a file on every trial.
    private val pending = mutableMapOf<String, LabSuggestion>()

    @Synchronized fun suggest(id: String, suggestion: LabSuggestion): Boolean {
        val current = load(id) ?: return false
        if (!current.canSuggest) return false
        if (suggestion.kind == LabBranch.AI_TEXT) {
            if (!current.hasFeedbackSlot || suggestion.text.isBlank() || suggestion.text.length > 240) return false
        } else if (suggestion.text.isNotEmpty()) return false
        save(current.copy(suggestion = suggestion))
        pending[id] = suggestion
        return true
    }

    @Synchronized internal fun checkpoint(next: ResearchMission): ResearchMission {
        val joined = pending[next.id]?.let { next.copy(suggestion = it) } ?: next
        save(joined)
        pending.remove(next.id)
        return joined
    }

    /** When [id] was saved the last time, or null. */
    fun savedAtMs(id: String): Long? = if (idPattern.matches(id)) store(id).file.lastModified().takeIf { it > 0L } else null

    /** All missions, newest first, or null when one cannot be read. */
    @Synchronized fun all(): List<ResearchMission>? {
        if (!directory.exists()) return emptyList()
        if (!directory.isDirectory || directory.listFiles() == null) return null
        val quarantine = File(directory, "quarantine")
        if (quarantine.exists() && quarantine.listFiles()?.isEmpty() != true || exposure.records() == null) return null
        return ids().map { load(it) ?: return null }.sortedWith(compareByDescending<ResearchMission> { it.createdAtMs }.thenBy { it.id })
    }

    /** First reserved time of [datasetId], [Long.MAX_VALUE] when no mission reserves it, or null when that cannot be checked. */
    fun developmentLimit(datasetId: String): Long? {
        val missions = all() ?: return null
        // A cancelled mission that never opened its data gives them back.
        // A mission about a part of the history gives the bars after its part back when it is over. What it read counts as seen.
        return missions.filter { it.data?.datasetId == datasetId && it.data.holdoutFromMs > 0L && (it.state != MissionState.CANCELLED || it.holdout != null) && !(it.goal.toMs != null && it.state.finished) }
            .minOfOrNull { it.data!!.holdoutFromMs } ?: Long.MAX_VALUE
    }
}
