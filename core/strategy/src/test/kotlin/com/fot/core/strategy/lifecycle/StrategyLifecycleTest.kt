package com.fot.core.strategy.lifecycle

import com.fot.core.strategy.TestFixtures
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.OwnerApproval
import com.fot.core.strategy.model.RiskValidationRecord
import com.fot.core.strategy.model.StrategyLifecycle
import com.fot.core.strategy.model.TestReportRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyLifecycleTest {
    private val now = 1_797_292_800_000L
    private val approval = OwnerApproval("owner-1", now, "approval-ref-1")
    private val riskPassed = RiskValidationRecord(true, "risk-policy-test", now, "unit test pass")
    private val reports = listOf(
        TestReportRef("rep-bt", "BACKTEST", now, "synthetic backtest"),
        TestReportRef("rep-wf", "WALK_FORWARD", now, "synthetic walk-forward"),
        TestReportRef("rep-oos", "OUT_OF_SAMPLE", now, "synthetic OOS"),
    )

    private fun transitioned(result: LifecycleResult) =
        (result as? LifecycleResult.Transitioned)?.strategy ?: error("Expected transition, got $result")

    private fun rejected(result: LifecycleResult) =
        (result as? LifecycleResult.Rejected) ?: error("Expected rejection, got $result")

    @Test
    fun strictForwardPathAndTerminalStatesAreEncoded() {
        assertEquals(
            setOf(StrategyLifecycle.CANDIDATE, StrategyLifecycle.REJECTED, StrategyLifecycle.ARCHIVED),
            StrategyLifecycleController.allowedTransitions(StrategyLifecycle.DRAFT),
        )
        assertEquals(
            setOf(StrategyLifecycle.PROMOTED, StrategyLifecycle.REJECTED, StrategyLifecycle.ARCHIVED),
            StrategyLifecycleController.allowedTransitions(StrategyLifecycle.HUMAN_APPROVAL),
        )
        assertEquals(setOf(StrategyLifecycle.ARCHIVED), StrategyLifecycleController.allowedTransitions(StrategyLifecycle.PROMOTED))
        assertTrue(StrategyLifecycleController.allowedTransitions(StrategyLifecycle.ARCHIVED).isEmpty())
        assertFalse(StrategyLifecycle.CANDIDATE in StrategyLifecycleController.allowedTransitions(StrategyLifecycle.DRAFT).let { setOf(StrategyLifecycle.BACKTEST, StrategyLifecycle.PROMOTED) })
    }

    @Test
    fun cannotSkipStagesOrJumpStraightToPromoted() {
        val draft = TestFixtures.simpleStrategy()
        val skip = rejected(StrategyLifecycleController.transition(draft, StrategyLifecycle.BACKTEST, now))
        assertTrue(skip.errors.any { it.contains("not allowed") })
        val jump = rejected(StrategyLifecycleController.transition(draft, StrategyLifecycle.PROMOTED, now))
        assertTrue(jump.errors.any { it.contains("not allowed") })
        assertEquals(StrategyLifecycle.DRAFT, jump.strategy.lifecycle)
    }

    @Test
    fun fullForwardPathSucceedsWithOwnerApprovalAndEvidence() {
        var s = TestFixtures.simpleStrategy()
        s = transitioned(StrategyLifecycleController.transition(s, StrategyLifecycle.CANDIDATE, now, reason = "promote to candidate"))
        s = transitioned(StrategyLifecycleController.transition(s, StrategyLifecycle.BACKTEST, now, testReports = reports.take(1)))
        s = transitioned(StrategyLifecycleController.transition(s, StrategyLifecycle.WALK_FORWARD, now, testReports = reports.take(2)))
        s = transitioned(StrategyLifecycleController.transition(s, StrategyLifecycle.OUT_OF_SAMPLE, now, testReports = reports))
        s = transitioned(StrategyLifecycleController.transition(s, StrategyLifecycle.PAPER_FORWARD_TEST, now, testReports = reports))
        s = transitioned(StrategyLifecycleController.transition(s, StrategyLifecycle.HUMAN_APPROVAL, now, testReports = reports, riskValidation = riskPassed, ownerApproval = approval))
        s = transitioned(
            StrategyLifecycleController.transition(
                s,
                StrategyLifecycle.PROMOTED,
                now,
                testReports = reports,
                riskValidation = riskPassed,
                ownerApproval = approval,
                rollbackVersionId = "test.price.breakout@v0.9.0",
            ),
        )
        assertEquals(StrategyLifecycle.PROMOTED, s.lifecycle)
        assertTrue(s.isPromoted)
        assertTrue(StrategyValidator.validate(s).isEmpty())
    }

    @Test
    fun humanApprovalRequiresExplicitOwnerApprovalRecord() {
        val atHuman = TestFixtures.simpleStrategy()
            .copy(lifecycle = StrategyLifecycle.HUMAN_APPROVAL, testReports = reports, riskValidation = riskPassed)
        val result = rejected(StrategyLifecycleController.transition(atHuman, StrategyLifecycle.PROMOTED, now, testReports = reports, riskValidation = riskPassed, ownerApproval = null, rollbackVersionId = "rb"))
        assertTrue(result.errors.any { it.contains("owner approval", ignoreCase = true) })

        val human = rejected(StrategyLifecycleController.transition(TestFixtures.simpleStrategy().copy(lifecycle = StrategyLifecycle.PAPER_FORWARD_TEST), StrategyLifecycle.HUMAN_APPROVAL, now, ownerApproval = null))
        assertTrue(human.errors.any { it.contains("HUMAN_APPROVAL") })
    }

    @Test
    fun promotionRequiresAllEvidenceRiskValidationOwnerApprovalAndRollback() {
        val atHuman = TestFixtures.simpleStrategy().copy(
            lifecycle = StrategyLifecycle.HUMAN_APPROVAL,
            testReports = reports,
            riskValidation = riskPassed,
            ownerApproval = approval,
        )
        val noReports = rejected(
            StrategyLifecycleController.transition(atHuman, StrategyLifecycle.PROMOTED, now, testReports = reports.take(1), riskValidation = riskPassed, ownerApproval = approval, rollbackVersionId = "rb"),
        )
        assertTrue(noReports.errors.any { it.contains("WALK_FORWARD") })
        assertTrue(noReports.errors.any { it.contains("OUT_OF_SAMPLE") })

        val failedRisk = rejected(
            StrategyLifecycleController.transition(atHuman, StrategyLifecycle.PROMOTED, now, testReports = reports, riskValidation = riskPassed.copy(passed = false), ownerApproval = approval, rollbackVersionId = "rb"),
        )
        assertTrue(failedRisk.errors.any { it.contains("passing risk validation") })

        val noApproval = rejected(
            StrategyLifecycleController.transition(atHuman, StrategyLifecycle.PROMOTED, now, testReports = reports, riskValidation = riskPassed, ownerApproval = null, rollbackVersionId = "rb"),
        )
        assertTrue(noApproval.errors.any { it.contains("owner approval", ignoreCase = true) })

        val noRollback = rejected(
            StrategyLifecycleController.transition(atHuman.copy(rollbackVersionId = null), StrategyLifecycle.PROMOTED, now, testReports = reports, riskValidation = riskPassed, ownerApproval = approval, rollbackVersionId = null),
        )
        assertTrue(noRollback.errors.any { it.contains("rollback", ignoreCase = true) })
        assertEquals(StrategyLifecycle.HUMAN_APPROVAL, noRollback.strategy.lifecycle)
    }

    @Test
    fun promotedStrategyIsImmutableAndMustForkANewVersion() {
        val promoted = TestFixtures.simpleStrategy().copy(
            lifecycle = StrategyLifecycle.PROMOTED,
            testReports = reports,
            riskValidation = riskPassed,
            ownerApproval = approval,
            rollbackVersionId = "rb",
        )
        val mutate = try {
            StrategyLifecycleController.edit(promoted) { it.copy(description = "silent mutation") }
            false
        } catch (e: IllegalStateException) {
            true
        }
        assertTrue(mutate)
        val back = rejected(StrategyLifecycleController.transition(promoted, StrategyLifecycle.DRAFT, now))
        assertTrue(back.errors.any { it.contains("immutable") })

        val fork = StrategyLifecycleController.forkVersion(promoted, "test.price.breakout.v2", "2.0.0", now + 10, name = "Forked test")
        assertEquals("test.price.breakout.v2", fork.id)
        assertEquals("2.0.0", fork.version)
        assertEquals(StrategyLifecycle.DRAFT, fork.lifecycle)
        assertEquals(promoted.id, fork.parentVersionId)
        assertEquals(promoted.id, fork.rollbackVersionId)
        assertTrue(fork.testReports.isEmpty())
        assertEquals(null, fork.riskValidation)
        assertEquals(null, fork.ownerApproval)
        assertEquals(StrategyLifecycle.PROMOTED, promoted.lifecycle)
    }

    @Test
    fun failedCandidatesCanBeRejectedOrArchived() {
        val draft = TestFixtures.simpleStrategy()
        val candidate = transitioned(StrategyLifecycleController.transition(draft, StrategyLifecycle.CANDIDATE, now))
        val rejectedState = transitioned(StrategyLifecycleController.transition(candidate, StrategyLifecycle.REJECTED, now, reason = "failed checks"))
        assertEquals(StrategyLifecycle.REJECTED, rejectedState.lifecycle)
        val archived = transitioned(StrategyLifecycleController.transition(rejectedState, StrategyLifecycle.ARCHIVED, now, reason = "cleanup"))
        assertEquals(StrategyLifecycle.ARCHIVED, archived.lifecycle)
        val invalid = rejected(StrategyLifecycleController.transition(draft, StrategyLifecycle.CANDIDATE, 0))
        assertNotNull(invalid.errors.firstOrNull())
    }

    @Test
    fun forkRequiresNewIdAndVersion() {
        val source = TestFixtures.simpleStrategy()
        val failures = listOf(
            runCatching { StrategyLifecycleController.forkVersion(source, source.id, "2.0.0", now) }.isFailure,
            runCatching { StrategyLifecycleController.forkVersion(source, "new.id", " ", now) }.isFailure,
        )
        assertTrue(failures.all { it })
    }
}
