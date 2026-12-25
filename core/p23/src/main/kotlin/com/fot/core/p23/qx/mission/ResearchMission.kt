package com.fot.core.p23.qx.mission

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.qx.QxAiDraft
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File

/** The order of the work. A mission that stops goes on with the first step that is not in its log. */
@Serializable
enum class MissionStep(val label: String) {
    GOAL("Understand the instruction"),
    DATA("Find the data"),
    QUALITY("Check the data"),
    RESERVE("Keep the last part for the end"),
    BEHAVIOUR("Measure how the market behaves"),
    KNOWLEDGE("Read what is already known"),
    STUDY("Study the topics"),
    CANDIDATES("Write rules to test"),
    TEST("Test the rules"),
    REFINE("Find why rules failed and try again"),
    HOLDOUT("Use the untouched data once"),
    LEARN("Save what was learned"),
    REPORT("Write the report"),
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
) {
    fun problem(): String? = when {
        maxCandidates !in 1..12 -> "Choose 1 to 12 rules."
        maxMinutes !in 1..600 -> "Choose 1 to 600 minutes."
        aiProposals !in 0..3 -> "Choose 0 to 3 AI proposals."
        else -> null
    }
}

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
)

@Serializable
enum class CandidateState { WAITING, TESTED, NOT_VALID, NOT_TESTED }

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
) {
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

private const val MAX_RESTARTS = 3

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
) {
    /** The owner did not stop this mission. Work that ended the app again and again is not started without the owner. */
    val goesOn: Boolean get() = state == MissionState.WAITS || state == MissionState.RUNNING && restarts < MAX_RESTARTS
    /** Nothing more comes unless the owner asks for it. */
    val over: Boolean get() = state.finished || state == MissionState.FAILED
    fun done(step: MissionStep) = log.any { it.step == step }
    val nextStep: MissionStep? get() = MissionStep.entries.firstOrNull { !done(it) }
    val accepted: List<MissionCandidate> get() = candidates.filter { it.verdict == "ACCEPTED" }
}

/** One file for each mission. A damaged file blocks new missions, because it may reserve data. */
class MissionStore(private val directory: File) {
    private val idPattern = Regex("^[a-f0-9-]{36}$")
    private fun store(id: String) = P23JsonStore(File(directory, "$id.json"), ResearchMission.serializer())

    @Synchronized fun ids(): List<String> = directory.listFiles().orEmpty().filter { it.isFile }.map { it.name.substringBefore(".json") }
        .filter { idPattern.matches(it) }.distinct().sorted()

    /** Null when the file is missing, damaged or only an older copy. */
    @Synchronized fun load(id: String): ResearchMission? {
        if (!idPattern.matches(id) || !store(id).file.isFile) return null
        val loaded = store(id).load() as? StoreLoadResult.Loaded ?: return null
        return loaded.value.takeIf { !loaded.recoveredFromBackup && it.id == id }
    }

    @Synchronized fun save(mission: ResearchMission) {
        val s = store(mission.id)
        check(idPattern.matches(mission.id) && s.save(mission)) { s.lastSaveWarning ?: "The mission could not be saved." }
    }

    /** All missions, newest first, or null when one cannot be read. */
    @Synchronized fun all(): List<ResearchMission>? {
        if (!directory.exists()) return emptyList()
        if (File(directory, "quarantine").listFiles().orEmpty().isNotEmpty()) return null
        return ids().map { load(it) ?: return null }.sortedWith(compareByDescending<ResearchMission> { it.createdAtMs }.thenBy { it.id })
    }

    /** First reserved time of [datasetId], [Long.MAX_VALUE] when no mission reserves it, or null when that cannot be checked. */
    fun developmentLimit(datasetId: String): Long? {
        val missions = all() ?: return null
        // A cancelled mission that never opened its data gives them back.
        return missions.filter { it.data?.datasetId == datasetId && it.data.holdoutFromMs > 0L && (it.state != MissionState.CANCELLED || it.holdout != null) }
            .minOfOrNull { it.data!!.holdoutFromMs } ?: Long.MAX_VALUE
    }
}
