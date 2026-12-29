package com.fot.core.p23.agent.loop

import com.fot.core.p23.agent.ToolCapabilityState
import com.fot.core.p23.common.Hashing
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.Serializable

/** A typed snapshot of the owner's consent. It never contains a credential or a prompt. */
@Serializable
data class TaskAccess(
    val endpoint: String,
    val account: Boolean,
    val chartNames: Boolean,
    val phoneLimitUsd: String,
    val allowedTools: List<String>,
    val ownerNoteHash: String = "",
)

@Serializable
data class TaskMandate(
    val version: Int,
    val original: String,
    val access: TaskAccess,
    val evidence: String = "Only completed host calls on the named chart may support a claim. Cite their IDs.",
    val excluded: List<String> = listOf("orders", "owner consent", "holdout", "changing limits", "executable plugins"),
) {
    fun matches(task: AgentTask): Boolean = version == 1 && this == freeze(task, access)

    companion object {
        /** Include lengths. A user-supplied delimiter inside a goal or a name must never join two fields. */
        fun freeze(task: AgentTask, access: TaskAccess): TaskMandate {
            val l = task.limits
            val fields = listOf(task.id, task.questionId, task.createdMs, task.goal, task.model, l.requests,
                l.toolCalls, l.minutes, l.usd, access.endpoint, access.account, access.chartNames, access.phoneLimitUsd, access.ownerNoteHash) + access.allowedTools
            return TaskMandate(1, Hashing.sha256(fields.joinToString("") { "${it.toString().length}:$it" }), access)
        }
    }
}

@Serializable
enum class TaskFailure {
    TRANSIENT, PERMANENT, INVALID_DATA, POLICY, BUDGET, INTERRUPTED;

    companion object {
        fun from(category: String) = when (category) {
            "TIMEOUT", "SATURATION", "TRANSIENT" -> TRANSIENT
            "VALIDATION" -> INVALID_DATA
            "AUTHORIZATION" -> POLICY
            "RESOURCE_LIMIT" -> BUDGET
            "CANCELLATION" -> INTERRUPTED
            else -> PERMANENT
        }
    }
}

@Serializable
enum class PlanTrigger { ORIGINAL, OWNER, EVIDENCE, REJECTED, STALE, LIMIT, RECOVERY, TOOL_FAILURE }

/** A plan is an intention. Its dependencies and checks are enforced by the host, never by a "done" label. */
@Serializable
data class TaskRevision(
    val version: Int,
    val parent: Int?,
    val request: Int,
    val why: PlanTrigger,
    val steps: List<String>,
    val evidence: List<String>,
    val detail: String,
)

internal fun AgentTask.revise(why: PlanTrigger, detail: String, steps: List<String> = plan): AgentTask {
    val last = revisions.lastOrNull()
    if (last?.why == why && last.steps == steps && last.request == requests.size && last.detail == detail) return this
    val change = TaskRevision((last?.version ?: 0) + 1, last?.version, requests.size, why, steps,
        evidence.takeLast(AgentPrompts.MAX_STEPS).map { it.id }, detail.take(200))
    // At most one bounded record per tool, answer, check, owner reply or recovery. A malicious model
    // cannot grow this history indefinitely through repeated control calls or manual pauses.
    return copy(plan = steps, revisions = (revisions + change).takeLast(AgentLimits.MAX_CALLS + AgentLimits.MAX_REQUESTS * 4))
}

internal fun AgentTask.offerable(specs: List<AgentToolSpec>): List<AgentToolSpec> =
    mandate?.access?.let { access -> specs.filter { it.name in access.allowedTools } } ?: specs

/** A lost request retains the maximum agreed share until its cost can be reconciled in the phone ledger. */
internal fun AgentTask.reservationBeforeSend(): BigDecimal = if (mandate == null) BigDecimal.ZERO else
    limits.usd.toBigDecimal().divide(limits.requests.toBigDecimal(), 12, RoundingMode.UP)
        .min((limits.usd.toBigDecimal() - reservedUsd).max(BigDecimal.ZERO))

/** Ranked only after the backend has removed unauthorized, unavailable and unsafe operations. */
internal object CapabilityOrder {
    data class Pick(val spec: AgentToolSpec, val match: Int, val trust: Int, val evidenceIds: List<String>) {
        fun summary() = "${spec.name} (match $match, evidence ${spec.quality}, recent $trust, cost ${spec.cost}, ${spec.state}" +
            if (evidenceIds.isEmpty()) ")" else ", ${evidenceIds.joinToString()})"
    }

    private val boundary = Regex("[^\\p{L}\\p{N}]+")
    private val aliases = mapOf("تاقیکردنەوە" to "backtest", "ئاست" to "level", "نرخ" to "price",
        "داتا" to "data", "هێڵ" to "draw", "توێژینەوە" to "mission", "چارت" to "chart", "ئامانج" to "target")

    fun rank(query: String, offered: List<AgentToolSpec>, without: Set<String>, evidence: List<AgentEvidence>): List<Pick> {
        val words = query.take(2048).lowercase().split(boundary).map { aliases[it] ?: it }
            .filter { it.length > 2 && it !in without }.distinct()
        return offered.asSequence().filter { it.state == ToolCapabilityState.AVAILABLE || it.state == ToolCapabilityState.CONFIGURED }
            .mapNotNull { spec ->
                val name = spec.name.lowercase()
                val description = spec.description.lowercase()
                val fit = words.sumOf { w -> (if (w == name) 12 else if (w in name) 3 else 0) + (if (w in description) 1 else 0) }
                if (fit == 0) return@mapNotNull null
                val recent = evidence.filter { it.tool == spec.name }.takeLast(6)
                val success = recent.count { it.state == EvidenceState.OK }
                // Smoothed recent reliability. A tool without history starts neutral.
                val trust = (success + 1) * 10 / (recent.size + 2)
                Pick(spec, fit, trust, recent.map { it.id })
            }
            .sortedWith(compareByDescending<Pick> { it.match }
                .thenByDescending { it.spec.state == ToolCapabilityState.AVAILABLE }
                .thenByDescending { it.trust + it.spec.quality - it.spec.cost }.thenBy { it.spec.name })
            .take(4).toList()
    }
}
