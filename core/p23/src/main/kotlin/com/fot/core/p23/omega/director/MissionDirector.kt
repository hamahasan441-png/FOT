package com.fot.core.p23.omega.director

import com.fot.core.p23.agent.loop.AgentRunner
import com.fot.core.p23.agent.loop.AgentTask
import com.fot.core.p23.agent.loop.AgentTaskState
import com.fot.core.p23.agent.loop.EvidenceState
import com.fot.core.p23.agent.loop.RequestState
import com.fot.core.p23.qx.mission.CandidateState
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStep
import com.fot.core.p23.qx.mission.MissionTurn
import com.fot.core.p23.qx.mission.ResearchMission

/** What a piece of work is for. One Master AI has these seven parts, and each part is code that exists, not another model. */
enum class MasterLayer(val label: String, val does: String) {
    PERCEPTION("Perception", "reads bars, trades, the order book and the engines"),
    REASONING("Reasoning", "weighs what was read and chooses the next step"),
    CREATION("Creation", "writes formulas, rules, templates and drawings"),
    EXPERIMENT("Experiment", "tests on data after costs"),
    CRITICISM("Criticism", "looks for reasons why a result is wrong"),
    LEARNING("Learning", "keeps what held and what failed"),
    GOVERNANCE("Governance", "holds limits, reserved bars and permissions"),
}

enum class WorkKind(val label: String) { MISSION("Mission"), TASK("Task of Master AI"), RESEARCHER("Researcher"), DOWNLOAD("Download") }

/** In the order in which the owner sees them. */
enum class WorkState(val label: String) { RUNS("Works"), NEEDS_OWNER("Needs you"), QUEUED("Has a place in the queue"), RESTS("Rests") }

/** One limit and how much of it is used. */
class WorkLimit(val name: String, val used: Double, val most: Double, val text: String) {
    val share: Float get() = if (most <= 0.0) 1f else (used / most).coerceIn(0.0, 1.0).toFloat()
}

/** One piece of work as it is stored. [now] is what it does or why it does nothing. */
class WorkItem(
    val id: String, val kind: WorkKind, val title: String, val state: WorkState, val now: String, val createdMs: Long, val layer: MasterLayer? = null, val turn: MissionTurn? = null,
    val limits: List<WorkLimit> = emptyList(),
    /** When the last step was saved. After a stop the work goes on from there. */
    val savedMs: Long? = null,
    /** How often it began again after it was cut off, and how often it may. */
    val again: Int = 0, val againMost: Int = 0,
)

/**
 * Keeps the work of FOT in one order: what runs, what waits for the owner, what has its turn later. It decides from saved
 * states only, so the order is the same after a restart. One mission runs at a time, and nothing starts that the owner did not start.
 */
object MissionDirector {
    fun layer(step: MissionStep): MasterLayer = when (step) {
        MissionStep.GOAL, MissionStep.KNOWLEDGE -> MasterLayer.REASONING
        MissionStep.DATA, MissionStep.QUALITY, MissionStep.BEHAVIOUR -> MasterLayer.PERCEPTION
        MissionStep.RESERVE, MissionStep.BASELINE -> MasterLayer.GOVERNANCE
        MissionStep.CANDIDATES, MissionStep.REFINE -> MasterLayer.CREATION
        MissionStep.STUDY, MissionStep.SEARCH, MissionStep.TEST, MissionStep.HOLDOUT -> MasterLayer.EXPERIMENT
        MissionStep.CRITIQUE -> MasterLayer.CRITICISM
        MissionStep.LEARN, MissionStep.REPORT -> MasterLayer.LEARNING
    }

    /** Every tool belongs to one part. Null for a tool that is not in the catalog. */
    fun layer(tool: String): MasterLayer? = TOOLS.entries.firstOrNull { tool in it.value }?.key

    internal val toolNames: Set<String> get() = TOOLS.values.flatten().toSet()

    fun layer(task: AgentTask): MasterLayer {
        task.evidence.lastOrNull { it.state == EvidenceState.STARTED }?.let { layer(it.tool) }?.let { return it }
        return if (task.requests.lastOrNull()?.let { it.state == RequestState.SENT && it.purpose == AgentRunner.REVIEW } == true) MasterLayer.CRITICISM else MasterLayer.REASONING
    }

    /** The mission whose turn it is when nothing else works, or null. The first one asked for goes first among equals. */
    fun next(all: List<ResearchMission>, nowMs: Long = System.currentTimeMillis()): ResearchMission? = all.filter { it.queued && (it.notBeforeMs ?: 0L) <= nowMs }.minWithOrNull(compareBy({ it.turn }, { it.createdAtMs }, { it.id }))

    fun of(m: ResearchMission, running: Boolean): WorkItem {
        val step = m.nextStep
        return WorkItem(m.id, WorkKind.MISSION, m.goal.text, when {
            running || m.state == MissionState.WAITS || m.state == MissionState.RUNNING && m.goesOn -> WorkState.RUNS
            m.queued -> WorkState.QUEUED
            m.waitsForOwner || m.state == MissionState.NEEDS_ANSWER || m.state == MissionState.NEEDS_DATA -> WorkState.NEEDS_OWNER
            else -> WorkState.RESTS
        }, when {
            running -> step?.label.orEmpty()
            m.waitsForOwner -> "${m.proposedBy} wrote it down. You start it or not."
            m.queued -> "It starts when its turn comes."
            m.message.isNotBlank() -> m.message
            else -> step?.let { "Next: ${it.label}" }.orEmpty()
        }, m.createdAtMs, step?.let(::layer), m.turn.takeIf { m.queued }, listOf(
            WorkLimit("Time", m.usedMs / 60_000.0, m.budget.maxMinutes.toDouble(), "${m.usedMs / 60_000} of ${m.budget.maxMinutes} minutes"),
            m.candidates.count { it.state != CandidateState.WAITING }.let { WorkLimit("Rules", it.toDouble(), m.budget.maxCandidates.toDouble(), "$it of ${m.budget.maxCandidates} tested") },
        ) + if (m.budget.aiProposals == 0) emptyList() else listOf(WorkLimit("AI requests", m.aiRequests.toDouble(), m.budget.aiProposals.toDouble(), "${m.aiRequests} of ${m.budget.aiProposals}")),
            m.log.lastOrNull()?.atMs, m.restarts, ResearchMission.MAX_RESTARTS)
    }

    fun of(t: AgentTask, running: Boolean): WorkItem = WorkItem(t.id, WorkKind.TASK, t.goal, when {
        running -> WorkState.RUNS
        t.state == AgentTaskState.ASKS -> WorkState.NEEDS_OWNER
        else -> WorkState.RESTS
    }, if (running) t.plan.firstOrNull().orEmpty() else t.message.ifEmpty { t.state.label }, t.createdMs, layer(t).takeIf { running }, limits = listOf(
        WorkLimit("Requests", t.requests.size.toDouble(), t.limits.requests.toDouble(), "${t.requests.size} of ${t.limits.requests}"),
        WorkLimit("Tool calls", t.evidence.size.toDouble(), t.limits.toolCalls.toDouble(), "${t.evidence.size} of ${t.limits.toolCalls}"),
        WorkLimit("Cost", t.reservedUsd.toDouble(), t.limits.usd.toDoubleOrNull() ?: 0.0, "USD ${t.reservedUsd.stripTrailingZeros().toPlainString()} of ${t.limits.usd} reserved"),
    ), savedMs = t.updatedMs)

    /** What runs first, then what needs the owner, then the queue in its order, then what rests, newest first. */
    fun order(items: List<WorkItem>): List<WorkItem> = items.sortedWith(compareBy({ it.state }, { it.turn ?: MissionTurn.NORMAL }, { if (it.state == WorkState.QUEUED) it.createdMs else -it.createdMs }, { it.id }))

    /** Governance is not a tool: limits, reserved bars and permissions hold for every call, and no call can change them. */
    private val TOOLS: Map<MasterLayer, Set<String>> = mapOf(
        MasterLayer.PERCEPTION to setOf("GetMarketSnapshot", "GetHistoricalCandles", "GetMarketStructure", "GetAvailableIndicators", "CalculateIndicator", "InspectLiquidity", "InspectVolatility", "InspectSpread", "GetOrderBook",
            "CalculateFactor", "InspectPositioning", "InspectOrderFlow", "ScanMarkets", "ReadEngines", "ReadSnrz", "ListData", "OpenChart", "ShowOnChart", "UndoChart"),
        MasterLayer.REASONING to setOf("CompareTimeframes", "ForecastLevel", "ForecastScenarios", "CompareTemplates", "FindFactors"),
        MasterLayer.CREATION to setOf("DrawOnChart", "RemoveDrawing", "SaveFormula", "ProposeTemplateDraft", "CreateMission", "SuggestDownload", "SearchFormulas"),
        MasterLayer.EXPERIMENT to setOf("RunBacktest", "RunVectorBTResearch", "RunWalkForward", "RunEvolvingWalkForward", "StudyBinaryContract", "RunReplay", "EvaluateHypothesis", "StudyPriceLevels", "StudyFormula", "StudyPatterns", "StudyMoves",
            "SimulateExecution", "TestRules"),
        MasterLayer.CRITICISM to setOf("CompareMissions"),
        MasterLayer.LEARNING to setOf("SearchKnowledge", "InspectLearningHistory", "ReadMission"),
        MasterLayer.GOVERNANCE to setOf("InspectRiskPolicy", "InspectPortfolio", "InspectPaperPosition", "RequestPaperEntry", "RequestPaperExit", "RequestPaperCancellation"),
    )
}
