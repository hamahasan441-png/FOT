package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.fot.core.autonomous.template.AiTemplateDraft
import com.fot.core.charts.template.ChartTemplate
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.v3.ResearchVerdict
import com.fot.core.p23.v3.TemplateFamily
import com.fot.core.p23.v3.TemplateFitStatus
import com.fot.core.p23.v3.TemplateLifecycle
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class V3IntelligenceUiTest {
    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(persist: Boolean = false): Pair<TerminalController, AutonomousController> {
        val dir = temp.newFolder()
        val terminal = TerminalController(filesDir = dir, persist = false)
        return terminal to AutonomousController(filesDir = dir, terminal = terminal, persist = persist)
    }

    @Test
    fun v3TemplateStudioFiltersPreviewsResolverAndExplicitActivation() {
        val (terminal, c) = controller()
        terminal.updateActivePane(instrumentId = "XAUUSD", timeframeLabel = "4H")
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()

        rule.onNodeWithTag("v3_unified_registry").assertExists()
        rule.onNodeWithTag("v3_catalog_filters").assertExists()
        val all = c.unifiedTemplates.all()
        assertTrue("Unified catalog must include legacy + institutional adapters", all.size >= 11)
        assertEquals(14, TemplateFamily.entries.size)
        assertEquals(setOf("builtin.clean_price_action", "builtin.ict_pro", "builtin.quant_flow", "builtin.ai_intelligence", "builtin.multi_timeframe"), all.filter { it.source == com.fot.core.p23.v3.TemplateSource.LEGACY_CHART }.map { it.id }.toSet())
        assertEquals(6, all.count { it.source == com.fot.core.p23.v3.TemplateSource.INSTITUTIONAL })
        assertEquals("builtin.clean_price_action", terminal.state.templateId)

        // Family + market filters combine and show an honest empty state.
        rule.onNodeWithTag("v3_family_crypto").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(TemplateFamily.CRYPTO, c.v3FamilyFilter)
        rule.onNodeWithTag("v3_tpl_adaptive-dual-hvn-big-trade-pro-crypto-full").assertExists()
        rule.onNodeWithTag("v3_market_forex").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(QuantMarketType.FOREX, c.v3MarketFilter)
        assertTrue(rule.onAllNodesWithText("No templates match these filters.", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("v3_family_all").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("v3_market_all").performScrollTo().performClick()
        rule.waitForIdle()
        assertNull(c.v3FamilyFilter)
        assertNull(c.v3MarketFilter)

        // Selecting an entry is preview only; chart state does not change.
        rule.onNodeWithTag("v3_select_builtin.ict_pro").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("builtin.ict_pro", c.v3SelectedTemplateId)
        assertEquals("builtin.clean_price_action", terminal.state.templateId)
        rule.onNodeWithTag("v3_template_detail").assertExists()
        rule.onNodeWithTag("v3_dependencies").assertExists()
        rule.onNodeWithTag("v3_parameters").assertExists()
        rule.onNodeWithTag("v3_validation_diagnostics").assertExists()
        assertTrue(rule.onAllNodesWithText("SmcDetector", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("INACTIVE on shared chart state", substring = true).fetchSemanticsNodes().isNotEmpty())

        fun settle() {
            rule.waitForIdle()
            ShadowLooper.idleMainLooper()
            Thread.sleep(200)
            ShadowLooper.idleMainLooper()
            rule.waitForIdle()
        }

        // Unconfirmed activation is refused before any UI action.
        assertFalse(c.activateV3SelectedTemplate(confirmed = false))
        assertEquals("builtin.clean_price_action", terminal.state.templateId)

        // Explicit confirmation on the UI button activates the legacy template through the shared chart state.
        val paperBefore = c.paperEngine?.snapshot()
        rule.onNodeWithTag("v3_activate_confirm").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 8_000) {
            ShadowLooper.idleMainLooper()
            terminal.state.templateId == "builtin.ict_pro"
        }
        settle()
        assertEquals("builtin.ict_pro", terminal.state.templateId)
        assertEquals(paperBefore, c.paperEngine?.snapshot())
        assertTrue(c.message!!.startsWith("Activated 'builtin.ict_pro'"))
        assertTrue(rule.onAllNodesWithText("ACTIVE on shared chart state", substring = true).fetchSemanticsNodes().isNotEmpty())

        // Resolver requires confirmation and stays UNKNOWN with no OOS evidence.
        rule.onNodeWithTag("v3_resolve").performScrollTo().performClick()
        rule.waitUntil(timeoutMillis = 10_000) {
            ShadowLooper.idleMainLooper()
            c.v3Resolution != null
        }
        settle()
        val resolution = c.v3Resolution!!
        assertTrue(resolution.explicitConfirmationRequired)
        assertFalse(resolution.autoApplied)
        assertNull(resolution.recommendedTemplateId)
        assertTrue(resolution.recommendations.none { it.fitStatus == TemplateFitStatus.COMPATIBLE })
        assertTrue(resolution.recommendations.filter { it.fitStatus == TemplateFitStatus.UNKNOWN }.all { it.suitabilityScore == null })
        assertTrue(resolution.unknownIds.isNotEmpty())
        rule.onNodeWithTag("v3_resolution").assertExists()
        assertTrue(rule.onAllNodesWithText("UNKNOWN", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("not probability of profit", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        // Resolution never changed the active chart template.
        assertEquals("builtin.ict_pro", terminal.state.templateId)

        // Export works; invalid import fails closed without creating or overwriting templates.
        rule.onNodeWithTag("v3_export").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(timeoutMillis = 5_000) {
            ShadowLooper.idleMainLooper()
            rule.onAllNodesWithText("Exported native ChartTemplate JSON", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        settle()
        rule.onNodeWithTag("v3_export_output").assertExists()
        val before = c.unifiedTemplates.all().size
        assertFalse(c.importV3Template("{broken json"))
        assertEquals(before, c.unifiedTemplates.all().size)
        assertTrue(c.message!!.startsWith("Import failed:"))
    }

    @Test
    fun v3InstitutionalPreviewNeverChangesChartAndActivationRequiresInstitutionalTerminal() {
        val (terminal, c) = controller()
        val before = terminal.state
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        c.selectV3Template("adaptive-dual-hvn-big-trade-pro-forex-full")
        rule.setContent { QuantOsScreen(controller = c, onBack = {}, onOpenInstitutionalTerminal = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("v3_template_detail").assertExists()
        rule.onNodeWithTag("v3_open_institutional").assertExists()
        assertTrue(rule.onAllNodesWithText("read-only catalog", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertFalse(c.activateV3SelectedTemplate(confirmed = true))
        assertEquals(before, terminal.state)
        assertTrue(c.message!!.contains("Institutional Terminal"))
        // Preview and validation never claim this preset is active on the shared chart.
        assertTrue(rule.onAllNodesWithText("INACTIVE on shared chart state", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun v3AiDraftLifecycleNeedsExplicitApprovalAndNeverOverwritesExistingTemplates() {
        val (terminal, c) = controller()
        val saved = terminal.saveCurrentAsTemplate("Personal Guard", "Do not overwrite")
        assertTrue(saved is TemplateOutcome.Ok)
        val personal = (saved as TemplateOutcome.Ok).value
        val draftTemplate = ChartTemplate(
            id = "ai.draft.v3ui", name = "V3 AI Draft Layout", description = "isolated draft",
            isBuiltIn = false,
        )
        val draft = AiTemplateDraft(
            id = "ai-draft-v3ui-1", name = "V3 AI Draft Layout", description = "isolated draft",
            baseTemplateId = "builtin.clean_price_action", template = draftTemplate,
            rationale = "deterministic test draft", createdAtEpochMs = 4_000L,
        )
        assertTrue(c.templateOs.storeAiDraft(draft) is TemplateOutcome.Ok)
        assertNull(c.templateOs.find("ai.draft.v3ui"))
        val entry = c.unifiedTemplates.find("ai.draft.v3ui")
        assertNotNull(entry)
        assertTrue(entry!!.isAiDraft)
        assertEquals(TemplateLifecycle.DRAFT, entry.lifecycle)

        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("v3_tpl_ai.draft.v3ui").performScrollTo()
        rule.onNodeWithTag("v3_select_ai.draft.v3ui").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("v3_draft_approve_confirm").performScrollTo()
        rule.onNodeWithTag("v3_draft_discard").assertExists()

        // Unconfirmed approval fails closed; draft activation is refused and never silently applied.
        assertFalse(c.approveV3Draft("ai.draft.v3ui", confirmed = false))
        assertFalse(c.activateV3SelectedTemplate(confirmed = true))
        assertNull(c.templateOs.find("ai.draft.v3ui"))
        assertEquals("Do not overwrite", c.templateOs.find(personal.id)!!.description)
        assertTrue(c.unifiedTemplates.find("ai.draft.v3ui")!!.isAiDraft)

        val userCountBefore = c.templateOs.userTemplates().size
        assertTrue(c.approveV3Draft("ai.draft.v3ui", confirmed = true))
        assertEquals(userCountBefore + 1, c.templateOs.userTemplates().size)
        assertEquals("Do not overwrite", c.templateOs.find(personal.id)!!.description)
        val approved = c.unifiedTemplates.find(c.v3SelectedTemplateId!!)
        assertNotNull(approved)
        assertFalse(approved!!.isAiDraft)
        assertTrue(approved.userOwned)
        assertTrue(c.templateOs.aiDrafts().first { it.id == draft.id }.status == "APPLIED")
    }

    @Test
    fun v3ResearchManifestAndVerdictStayHonestAndNeverAutoPromote() {
        val (_, c) = controller()
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        c.selectV3Template("adaptive-dual-hvn-big-trade-pro-forex-full")
        val report = c.runV3Research()
        assertNotNull(report)
        report!!
        assertTrue(report.manifest.isSynthetic)
        assertTrue(report.manifest.pointInTime)
        assertTrue(report.manifest.lookAheadGuard)
        assertFalse(report.autoPromotionApplied)
        assertEquals("adaptive-dual-hvn-big-trade-pro-forex-full", report.manifest.templateId)
        assertTrue(report.manifest.dataFingerprint.isNotBlank())
        assertTrue(report.manifest.configHash.isNotBlank())
        assertTrue(report.verdict == ResearchVerdict.INCONCLUSIVE || report.verdict == ResearchVerdict.INSUFFICIENT_DATA)
        assertTrue(report.verdictReasons.isNotEmpty())
        assertTrue(report.note.contains("No automatic strategy promotion"))
        assertTrue(report.monteCarlo.note.contains("not a forecast probability", ignoreCase = true))
        assertEquals(1, report.sensitivity.size)
        // No strategy version was created or promoted by research.
        assertTrue(c.versionStore.promotedVersions().isEmpty())

        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("v3_research_report").performScrollTo().assertExists()
        assertTrue(rule.onAllNodesWithText("Auto promotion", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    @Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
    fun v3TemplateStudioRendersOnPhoneWidthWithoutExactLiveLabelOrInlineDrafts() {
        val (_, c) = controller()
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        c.selectV3Template("builtin.quant_flow")
        rule.setContent { QuantOsScreen(controller = c, onBack = {}) }
        rule.waitForIdle()
        rule.onNodeWithTag("v3_unified_registry").assertExists()
        rule.onNodeWithTag("v3_catalog_filters").assertExists()
        rule.onNodeWithTag("v3_template_detail").performScrollTo().assertExists()
        rule.onNodeWithTag("v3_import_export").performScrollTo().assertExists()
        // Existing Template Studio sections survive on a phone-width layout.
        assertTrue(rule.onAllNodesWithText("AI DRAFT TEMPLATES (ISOLATED)", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("Built-in templates", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(rule.onAllNodesWithText("LIVE", substring = false).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun shot_v3TemplateStudioDesktop() {
        val (_, c) = controller()
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        c.selectV3Template("builtin.ict_pro")
        c.resolveV3Templates()
        rule.captureFot("v3_template_studio_desktop") { QuantOsScreen(controller = c, onBack = {}) }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
    fun shot_v3TemplateStudioPhone() {
        val (_, c) = controller()
        c.selectDestination(QuantDestination.TEMPLATE_STUDIO)
        c.selectV3Template("builtin.quant_flow")
        rule.captureFot("v3_template_studio_phone") { QuantOsScreen(controller = c, onBack = {}) }
    }
}
