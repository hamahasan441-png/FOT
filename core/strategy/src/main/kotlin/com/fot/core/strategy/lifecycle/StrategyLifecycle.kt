package com.fot.core.strategy.lifecycle

import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.OwnerApproval
import com.fot.core.strategy.model.RiskValidationRecord
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.StrategyLifecycle
import com.fot.core.strategy.model.TestReportRef

sealed interface LifecycleResult {
    data class Transitioned(val strategy: StrategyDefinition) : LifecycleResult
    data class Rejected(val errors: List<String>, val strategy: StrategyDefinition) : LifecycleResult
}

/**
 * Strict strategy lifecycle controller.
 *
 * Forward path: DRAFT -> CANDIDATE -> BACKTEST -> WALK_FORWARD -> OUT_OF_SAMPLE ->
 * PAPER_FORWARD_TEST -> HUMAN_APPROVAL -> PROMOTED. From any non-terminal state, REJECTED
 * or ARCHIVED is allowed. PROMOTED snapshots cannot be edited or moved back to draft:
 * edits fork a new version in DRAFT.
 */
object StrategyLifecycleController {
    private val forward = listOf(
        StrategyLifecycle.DRAFT,
        StrategyLifecycle.CANDIDATE,
        StrategyLifecycle.BACKTEST,
        StrategyLifecycle.WALK_FORWARD,
        StrategyLifecycle.OUT_OF_SAMPLE,
        StrategyLifecycle.PAPER_FORWARD_TEST,
        StrategyLifecycle.HUMAN_APPROVAL,
        StrategyLifecycle.PROMOTED,
    )

    val forwardProgression: List<StrategyLifecycle> get() = forward

    fun allowedTransitions(from: StrategyLifecycle): Set<StrategyLifecycle> = when (from) {
        StrategyLifecycle.DRAFT -> setOf(StrategyLifecycle.CANDIDATE, StrategyLifecycle.REJECTED, StrategyLifecycle.ARCHIVED)
        StrategyLifecycle.CANDIDATE -> setOf(StrategyLifecycle.BACKTEST, StrategyLifecycle.REJECTED, StrategyLifecycle.ARCHIVED)
        StrategyLifecycle.BACKTEST -> setOf(StrategyLifecycle.WALK_FORWARD, StrategyLifecycle.REJECTED, StrategyLifecycle.ARCHIVED)
        StrategyLifecycle.WALK_FORWARD -> setOf(StrategyLifecycle.OUT_OF_SAMPLE, StrategyLifecycle.REJECTED, StrategyLifecycle.ARCHIVED)
        StrategyLifecycle.OUT_OF_SAMPLE -> setOf(StrategyLifecycle.PAPER_FORWARD_TEST, StrategyLifecycle.REJECTED, StrategyLifecycle.ARCHIVED)
        StrategyLifecycle.PAPER_FORWARD_TEST -> setOf(StrategyLifecycle.HUMAN_APPROVAL, StrategyLifecycle.REJECTED, StrategyLifecycle.ARCHIVED)
        StrategyLifecycle.HUMAN_APPROVAL -> setOf(StrategyLifecycle.PROMOTED, StrategyLifecycle.REJECTED, StrategyLifecycle.ARCHIVED)
        StrategyLifecycle.PROMOTED -> setOf(StrategyLifecycle.ARCHIVED)
        StrategyLifecycle.REJECTED -> setOf(StrategyLifecycle.ARCHIVED)
        StrategyLifecycle.ARCHIVED -> emptySet()
    }

    /**
     * Attempts a transition. Evidence fields may be supplied with the call and are checked
     * for HUMAN_APPROVAL (approval required) and PROMOTED (all promotion prerequisites).
     */
    fun transition(
        strategy: StrategyDefinition,
        target: StrategyLifecycle,
        atEpochMs: Long,
        ownerApproval: OwnerApproval? = strategy.ownerApproval,
        rollbackVersionId: String? = strategy.rollbackVersionId,
        testReports: List<TestReportRef> = strategy.testReports,
        riskValidation: RiskValidationRecord? = strategy.riskValidation,
        reason: String = "",
    ): LifecycleResult {
        if (atEpochMs <= 0) return LifecycleResult.Rejected(listOf("Transition timestamp is required"), strategy)
        if (strategy.lifecycle == StrategyLifecycle.PROMOTED) {
            if (target == StrategyLifecycle.ARCHIVED) {
                return LifecycleResult.Transitioned(
                    strategy.copy(lifecycle = StrategyLifecycle.ARCHIVED, notes = appendNote(strategy.notes, reason, atEpochMs)),
                )
            }
            return LifecycleResult.Rejected(
                listOf("PROMOTED strategies are immutable snapshots; fork a new version before editing"),
                strategy,
            )
        }
        if (target !in allowedTransitions(strategy.lifecycle)) {
            return LifecycleResult.Rejected(
                listOf("Transition ${strategy.lifecycle} -> $target is not allowed"),
                strategy,
            )
        }
        val candidate = strategy.copy(
            lifecycle = target,
            testReports = testReports,
            riskValidation = if (target == StrategyLifecycle.PROMOTED || target == StrategyLifecycle.HUMAN_APPROVAL) riskValidation else riskValidation ?: strategy.riskValidation,
            ownerApproval = ownerApproval,
            rollbackVersionId = rollbackVersionId,
            notes = appendNote(strategy.notes, reason, atEpochMs),
        )
        val errors = ArrayList<String>()
        when (target) {
            StrategyLifecycle.HUMAN_APPROVAL -> {
                if (ownerApproval == null) {
                    errors.add("HUMAN_APPROVAL requires an explicit owner approval record")
                } else {
                    if (ownerApproval.approverId.isBlank()) errors.add("Owner approval requires an approver id")
                    if (ownerApproval.reference.isBlank()) errors.add("Owner approval requires a reference")
                    if (ownerApproval.approvedAtEpochMs <= 0) errors.add("Owner approval requires a timestamp")
                }
            }
            StrategyLifecycle.PROMOTED -> {
                errors.addAll(StrategyValidator.canPromote(candidate, ownerApproval, rollbackVersionId))
            }
            else -> Unit
        }
        if (errors.isNotEmpty()) return LifecycleResult.Rejected(errors, strategy)
        return LifecycleResult.Transitioned(candidate)
    }

    /**
     * Creates a new DRAFT version from any existing strategy without mutating the source.
     * Test evidence, risk validation and approval are cleared for the new version; the source
     * id is recorded as parent and rollback reference.
     */
    fun forkVersion(
        source: StrategyDefinition,
        newId: String,
        newVersion: String,
        atEpochMs: Long,
        name: String = source.name,
    ): StrategyDefinition {
        require(newId.isNotBlank()) { "newId must not be blank" }
        require(newId != source.id) { "A new version must use a new id" }
        require(newVersion.isNotBlank()) { "newVersion must not be blank" }
        return source.copy(
            id = newId,
            name = name,
            version = newVersion,
            lifecycle = StrategyLifecycle.DRAFT,
            createdAtEpochMs = atEpochMs,
            parentVersionId = source.id,
            rollbackVersionId = source.id,
            testReports = emptyList(),
            riskValidation = null,
            ownerApproval = null,
            notes = "",
        )
    }

    /** Guard for direct edits: promoted strategies are frozen snapshots. */
    fun edit(strategy: StrategyDefinition, transform: (StrategyDefinition) -> StrategyDefinition): StrategyDefinition {
        check(strategy.lifecycle != StrategyLifecycle.PROMOTED) {
            "PROMOTED strategy ${strategy.id} v${strategy.version} is immutable; fork a new version first"
        }
        return transform(strategy)
    }

    private fun appendNote(existing: String, reason: String, atEpochMs: Long): String {
        val entry = buildString {
            append(if (existing.isBlank()) "" else "$existing | ")
            append("@$atEpochMs")
            if (reason.isNotBlank()) append(": $reason")
        }
        return entry
    }
}
