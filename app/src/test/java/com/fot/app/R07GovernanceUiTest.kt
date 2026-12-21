@file:OptIn(com.fot.core.autonomous.evolution.ConfirmationDialogOnly::class)

package com.fot.app

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.fot.core.autonomous.evolution.ConfirmationPurpose
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.HumanConfirmation
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.ParameterStabilitySurface
import com.fot.core.strategy.model.OwnerApproval
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** V5 R07: promotion by typed phrase, rollback by reason + two-step confirm, and review flags in the Strategy Lab. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class R07GovernanceUiTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private val now = System.currentTimeMillis()

    private fun controller(): AutonomousController {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        return AutonomousController(filesDir = dir, terminal = terminal, persist = false)
    }

    private fun approvedVersion(store: StrategyVersionStore, version: String): String {
        val base = ResearchStrategyFactory.baseTrend()
        val id = (store.createDraftVersion(base.copy(version = version), "R07 UI test", listOf("test"), nowMs = now) as VersionStoreResult.Ok).record.versionId
        fun ev(kind: String, verdict: String) = EvidenceRef(kind, "$kind-$version", "$kind passed", true, verdict, createdAtEpochMs = now)
        assertTrue(store.submitCandidate(id, now) is VersionStoreResult.Ok)
        assertTrue(store.recordBacktest(id, ev("BACKTEST", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordWalkForward(id, ev("WALK_FORWARD", "RESEARCH_SUPPORTED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordOutOfSample(id, ev("OUT_OF_SAMPLE", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordPaperForward(id, ev("PAPER_FORWARD", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordRiskReview(id, ev("RISK_VALIDATION", "PASSED"), now) is VersionStoreResult.Ok)
        assertTrue(store.recordCriticReview(id, ev("CRITIC_REVIEW", "APPROVE"), now) is VersionStoreResult.Ok)
        assertTrue(store.submitForHumanApproval(id, OwnerApproval("owner-1", now, "APPROVAL-$version"), now) is VersionStoreResult.Ok)
        return id
    }

    private fun promoted(store: StrategyVersionStore, version: String): String {
        val id = approvedVersion(store, version)
        val token = HumanConfirmation.issue(ConfirmationPurpose.PROMOTE, id, "owner-1", "PROMOTE", 1, now)!!
        assertTrue(store.promoteApprovedVersion(id, token, now) is VersionStoreResult.Ok)
        return id
    }

    private fun show(c: AutonomousController) {
        c.selectDestination(QuantDestination.STRATEGY_LAB)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
    }

    // The Strategy Lab is a long scroll pane; rows outside the Robolectric window report zero bounds, so
    // a touch click would miss. The button's own OnClick semantics action runs the same UI callback.
    private fun tap(tag: String) {
        rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    private fun exists(tag: String): Boolean {
        // Background results are published through the paused Robolectric main looper (see P22UiTest).
        ShadowLooper.idleMainLooper()
        return rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun rollbackNeedsAReasonAndTwoStepsThenChangesTheActiveVersion() {
        val c = controller()
        val v1 = promoted(c.versionStore, "5.0.0")
        val v2 = promoted(c.versionStore, "5.1.0")
        val strategyId = c.versionStore.find(v1)!!.strategyId
        assertEquals(v2, c.versionStore.activeVersionId(strategyId))
        show(c)

        tap("quant_version_rollback_$v1")
        rule.waitUntil(5_000) { exists("governance_confirm_panel") }
        rule.onNodeWithTag("governance_consequence", useUnmergedTree = true).assertExists()
        // No reason, no first step.
        rule.onNodeWithTag("governance_rollback_step1").assertIsNotEnabled()
        rule.onNodeWithTag("governance_reason").performTextInput("Paper results degraded after 5.1.0")
        rule.onNodeWithTag("governance_rollback_step1").assertIsEnabled(); tap("governance_rollback_step1")
        rule.waitForIdle()
        rule.onNodeWithTag("governance_rollback_step2_text", useUnmergedTree = true).assertExists()
        // Step one alone changes nothing.
        assertEquals(v2, c.versionStore.activeVersionId(strategyId))
        tap("governance_rollback_confirm")
        // The confirm runs on a background dispatcher; wait for the whole action (store write, then the
        // controller clearing the pending confirmation) before reading its results.
        rule.waitUntil(5_000) { c.versionStore.activeVersionId(strategyId) == v1 && c.pendingConfirmation == null }

        val record = c.versionStore.rollbackHistory().last()
        assertEquals(v1, record.toVersionId)
        assertEquals("Paper results degraded after 5.1.0", record.reason)
        assertNotNull(record.confirmation)
        assertEquals(ConfirmationPurpose.ROLLBACK, record.confirmation!!.purpose)
        assertNull(c.pendingConfirmation)
        rule.waitUntil(5_000) { !exists("governance_confirm_panel") }
    }

    @Test
    fun promotionNeedsTheTypedPhraseAndCancelLeavesEverythingUnchanged() {
        val c = controller()
        val id = approvedVersion(c.versionStore, "6.0.0")
        val strategyId = c.versionStore.find(id)!!.strategyId
        show(c)

        tap("quant_version_promote_$id")
        rule.waitUntil(5_000) { exists("governance_confirm_panel") }
        assertEquals(PromotionState.HUMAN_APPROVAL, c.versionStore.find(id)!!.state)
        tap("governance_cancel")
        rule.waitUntil(5_000) { !exists("governance_confirm_panel") }
        assertNull(c.versionStore.activeVersionId(strategyId))

        tap("quant_version_promote_$id")
        rule.waitUntil(5_000) { exists("governance_confirm_panel") }
        rule.onNodeWithTag("governance_promote_confirm").assertIsNotEnabled()
        rule.onNodeWithTag("governance_phrase").performTextInput("promote")
        rule.onNodeWithTag("governance_promote_confirm").assertIsNotEnabled()
        // The phrase is case-sensitive; cancel and reopen to start with an empty field.
        tap("governance_cancel")
        rule.waitUntil(5_000) { !exists("governance_confirm_panel") }
        assertNull(c.versionStore.activeVersionId(strategyId))
        tap("quant_version_promote_$id")
        rule.waitUntil(5_000) { exists("governance_confirm_panel") }
        rule.onNodeWithTag("governance_phrase").performTextInput("PROMOTE")
        rule.onNodeWithTag("governance_promote_confirm").assertIsEnabled(); tap("governance_promote_confirm")
        rule.waitUntil(5_000) { c.versionStore.activeVersionId(strategyId) == id && c.pendingConfirmation == null }
        val confirmation = c.versionStore.find(id)!!.confirmations.single()
        assertEquals(ConfirmationPurpose.PROMOTE, confirmation.purpose)
        assertEquals("local-user", confirmation.actorLabel)
    }

    @Test
    fun reviewFlagsShowEvidenceAndStartReviewCreatesOnlyADraft() {
        val c = controller()
        val id = promoted(c.versionStore, "7.0.0")
        val strategyId = c.versionStore.find(id)!!.strategyId
        val fragile = ParameterStabilitySurface.evaluate(mapOf(listOf(0) to 10.0, listOf(1) to 1.0, listOf(2) to 1.2, listOf(3) to 0.9), listOf(0))
        assertTrue(c.versionStore.attachResearchMetadata(id, null, fragile, now) is VersionStoreResult.Ok)
        show(c)

        rule.onNodeWithTag("strategy_review_$id").assertExists()
        // No OOS baseline: the monitor says it is inactive and why, instead of passing.
        rule.onNodeWithTag("strategy_monitor_status_$id", useUnmergedTree = true).assertExists()
        assertTrue(exists("strategy_flag_FRAGILE_PARAMETERS"))
        val before = c.versionStore.all().size
        tap("strategy_start_review_$id")
        rule.waitUntil(5_000) { c.versionStore.all().size == before + 1 }
        val draft = c.versionStore.all().last()
        assertEquals(PromotionState.DRAFT, draft.state)
        assertEquals(id, draft.parentVersionId)
        assertEquals(id, c.versionStore.activeVersionId(strategyId))
    }
}
