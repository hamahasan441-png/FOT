package com.fot.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvDatasetImporter
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.qx.mission.MissionState
import com.fot.feature.autonomous.AutonomousController
import com.fot.feature.autonomous.QuantDestination
import com.fot.feature.autonomous.QuantOsScreen
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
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
import java.util.Random

/** From a rule that passed its tests to the approved version of its market, on the screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp-xhdpi")
class RuleVersionsUiTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val temp = TemporaryFolder()

    /** Test prices that return to 1000. A longer history starts with the shorter one. */
    private fun import(c: AutonomousController, bars: Int) {
        val random = Random(1)
        var price = 1_000.0
        val text = StringBuilder("timestamp,open,high,low,close,volume\n")
        for (i in 0 until bars) {
            val open = price
            var high = price
            var low = price
            repeat(12) { price += 0.5 * random.nextGaussian() - 0.01 * (price - 1_000.0); high = maxOf(high, price); low = minOf(low, price) }
            text.append("${1_600_000_000_000L - 1_600_000_000_000L % 300_000L + i * 300_000L},$open,$high,$low,$price,100\n")
        }
        val request = CsvImportRequest(instrument = "XAUUSD", assetClass = AssetClass.METAL, venue = "T", source = "test", licence = DatasetLicence.PUBLIC_TERMS, timeframe = Timeframe.M5,
            volumeSemantics = DatasetVolumeSemantics.TICK_COUNT, isSynthetic = false, instrumentType = InstrumentType.CFD)
        assertTrue(CsvDatasetImporter(c.datasetCatalog!!).import(text.toString().byteInputStream(), request) is ImportResult.Success)
    }

    private fun click(tag: String) = rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(timeoutMillis = 120_000) { ShadowLooper.idleMainLooper(); condition() }

    @Test
    fun aRuleBecomesTheApprovedVersionOnlyThroughNewBarsAndTheOwner() {
        val dir = temp.newFolder()
        val c = AutonomousController(filesDir = dir, terminal = TerminalController(filesDir = dir, persist = false), persist = true)
        import(c, 75_000)
        c.selectDestination(QuantDestination.DISCOVERY)
        rule.setContent { QuantOsScreen(controller = c) }
        rule.waitForIdle()
        rule.onNodeWithTag("mission_text").performTextInput("Research Gold M5 and discover why support levels break or reverse.")
        click("mission_rules_1")
        click("mission_start")
        waitUntil { !c.missionRunning && c.mission?.state?.finished == true }
        rule.waitForIdle()
        assertEquals(c.mission!!.message, MissionState.COMPLETE, c.mission!!.state)
        assertEquals(1, c.mission!!.candidates.count { it.verdict == "ACCEPTED" })

        click("candidate_admit")
        waitUntil { c.rules.working == null && c.rules.note != null }
        rule.waitForIdle()
        val v = c.rules.versions.single()
        assertEquals(c.rules.note!!.second, PromotionState.OUT_OF_SAMPLE_VALIDATED, v.state)
        assertEquals(0, rule.onAllNodesWithTag("candidate_admit").fetchSemanticsNodes().size)

        c.selectDestination(QuantDestination.STRATEGY_LAB)
        rule.waitForIdle()
        rule.onNodeWithTag("rules_rule.xauusd.5m").assertExists()
        click("rule_test_${v.strategyVersion}")
        waitUntil { c.rules.working == null && c.rules.note!!.first == v.versionId }
        rule.waitForIdle()
        rule.onNode(hasText("There are no new bars of XAUUSD 5m", substring = true)).assertExists()

        import(c, 100_000)
        click("rule_test_${v.strategyVersion}")
        waitUntil { c.rules.working == null && c.rules.tests.isNotEmpty() }
        rule.waitForIdle()
        assertEquals(c.rules.note!!.second, PromotionState.PAPER_FORWARD_TESTED, c.versionStore.find(v.versionId)!!.state)
        rule.onNodeWithTag("forward_test").assertExists()
        rule.onNode(hasText("Better on new bars", substring = true)).assertExists()
        assertNull("nothing is approved without the owner", c.versionStore.activeVersionId(v.strategyId))

        // Gold has no live feed, so the rule cannot run on live candles.
        click("rule_paper_${v.strategyVersion}")
        waitUntil { c.message?.contains("needs its market as a live chart") == true }

        click("quant_version_approve_${v.versionId}")
        waitUntil { c.versionStore.find(v.versionId)!!.state == PromotionState.HUMAN_APPROVAL }
        waitUntil { rule.onAllNodesWithTag("quant_version_promote_${v.versionId}").fetchSemanticsNodes().isNotEmpty() }
        click("quant_version_promote_${v.versionId}")
        waitUntil { rule.onAllNodesWithTag("governance_confirm_panel").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("governance_phrase").performTextInput("PROMOTE")
        rule.waitForIdle()
        click("governance_promote_confirm")
        waitUntil { c.versionStore.activeVersionId(v.strategyId) == v.versionId && c.pendingConfirmation == null }
        // The test on new bars is what the approved version is watched with.
        assertEquals(c.rules.tests.single().trades, c.reviewSignals(v.versionId)!!.first.tradesSeen)

        c.selectDestination(QuantDestination.LEARNING_CENTER)
        waitUntil { c.rules.family?.singleOrNull()?.version?.state == PromotionState.PROMOTED }
        rule.waitForIdle()
        rule.onAllNodesWithTag("family_rule").onFirst().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNode(hasText("1.5 x ATR(14)")).assertExists()
    }
}
