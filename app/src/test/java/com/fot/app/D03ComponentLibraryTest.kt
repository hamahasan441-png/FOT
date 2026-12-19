package com.fot.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotColumnWidth
import com.fot.core.designsystem.components.FotCommandItem
import com.fot.core.designsystem.components.FotCommandPalette
import com.fot.core.designsystem.components.FotConfirmDialog
import com.fot.core.designsystem.components.FotConfirmPanel
import com.fot.core.designsystem.components.FotDataTable
import com.fot.core.designsystem.components.FotDecision
import com.fot.core.designsystem.components.FotDecisionCard
import com.fot.core.designsystem.components.FotDensity
import com.fot.core.designsystem.components.FotDialog
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotOverlayLayer
import com.fot.core.designsystem.components.FotOverlayStackingException
import com.fot.core.designsystem.components.FotProvenance
import com.fot.core.designsystem.components.FotProvenanceBadge
import com.fot.core.designsystem.components.FotRiskState
import com.fot.core.designsystem.components.FotRiskStateChip
import com.fot.core.designsystem.components.FotTableColumn
import com.fot.core.designsystem.components.FotTableSort
import com.fot.core.designsystem.components.FotSplitPane
import com.fot.core.designsystem.components.FotTabs
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTimeline
import com.fot.core.designsystem.components.FotToastHost
import com.fot.core.designsystem.components.FotToastQueue
import com.fot.core.designsystem.components.FotTooltip
import com.fot.core.designsystem.components.LocalFotDensity
import com.fot.core.designsystem.components.LocalFotOverlayLayer
import com.fot.core.designsystem.theme.FotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** V5 D03: shared component behaviour, states and 48 dp hit areas. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class D03ComponentLibraryTest {
    @get:Rule
    val rule = createComposeRule()

    // Hit area = touch bounds: minimumInteractiveComponentSize() extends the touch target to
    // 48 dp around a smaller visual (a 32 dp compact button) while reserving that layout space.
    private fun heightDp(tag: String): Float {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        return node.touchBoundsInRoot.height / rule.density.density
    }

    private fun widthDp(tag: String): Float {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        return node.touchBoundsInRoot.width / rule.density.density
    }

    @Test
    fun everyInteractiveComponentHasA48dpHitArea() {
        val toasts = FotToastQueue()
        rule.setContent {
            FotTheme {
                CompositionLocalProvider(LocalFotDensity provides FotDensity.DENSE) {
                    Column {
                        FotButton("Apply", onClick = {}, size = FotButtonSize.COMPACT, testTag = "compact_button")
                        FotIconButton(Icons.Filled.Settings, "Settings", onClick = {}, testTag = "icon_button")
                        FotTabs(listOf("One", "Two"), selectedIndex = 0, onSelect = {})
                        FotDisclosure("Raw details", testTag = "disclosure") { FotText("hidden") }
                        FotToastHost(toasts)
                        FotDataTable(
                            columns = listOf(FotTableColumn<Int>("n", "N", numeric = true, sortKey = { it }, cell = { it.toString() })),
                            rows = listOf(1, 2),
                            sort = null,
                            onSortChange = {},
                            modifier = Modifier.height(200.dp),
                        )
                        FotCommandPalette("", {}, listOf(FotCommandItem("go", "Go home")), onSelect = {})
                    }
                }
            }
        }
        rule.runOnIdle { toasts.show("Saved") }
        rule.waitForIdle()
        for (tag in listOf("compact_button", "icon_button", "fot_tab_0", "disclosure", "fot_toast_dismiss", "fot_table_header_n", "fot_command_go")) {
            assertTrue("$tag height ${heightDp(tag)} < 48dp", heightDp(tag) >= 47.5f)
        }
        assertTrue("compact button width < 48dp", widthDp("compact_button") >= 47.5f)
        assertTrue("icon button width < 48dp", widthDp("icon_button") >= 47.5f)
    }

    @Test
    fun dataTableComposesOnlyVisibleRowsOf10000AndSortsStably() {
        var composedCells = 0
        var sort by mutableStateOf<FotTableSort?>(null)
        val rows = (0 until 10_000).toList()
        rule.setContent {
            FotTheme {
                Box(Modifier.fillMaxSize()) {
                    FotDataTable(
                        columns = listOf(
                            FotTableColumn("id", "Id", numeric = true, width = FotColumnWidth.Fixed(80.dp), sortKey = { it }, renderer = { r ->
                                composedCells++
                                FotText(r.toString())
                            }),
                            FotTableColumn("parity", "Parity", sortKey = { it % 2 }, cell = { if (it % 2 == 0) "even" else "odd" }),
                        ),
                        rows = rows,
                        sort = sort,
                        onSortChange = { sort = it },
                        rowKey = { it },
                    )
                }
            }
        }
        rule.waitForIdle()
        assertTrue("composed $composedCells of 10,000 rows", composedCells in 1..200)
        rule.onNodeWithTag("fot_table_header_id").performClick()
        rule.waitForIdle()
        assertEquals(FotTableSort("id", true), sort)
        rule.onNodeWithTag("fot_table_header_id").performClick()
        rule.waitForIdle()
        assertEquals(FotTableSort("id", false), sort)
        rule.onNodeWithTag("fot_table_header_id")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Sorted descending"))
        rule.onNodeWithText("9999").assertExists()
        assertTrue("composed $composedCells after sorting", composedCells < 600)
    }

    @Test
    fun dataTableRendersEmptyAndErrorStates() {
        var error by mutableStateOf<String?>(null)
        rule.setContent {
            FotTheme {
                FotDataTable(columns = listOf(FotTableColumn<String>("a", "A", cell = { it })), rows = emptyList(), error = error, emptyText = "Nothing yet.")
            }
        }
        rule.onNodeWithTag("fot_table_empty").assertExists()
        rule.onNodeWithText("Nothing yet.").assertExists()
        rule.runOnIdle { error = "Could not load rows." }
        rule.waitForIdle()
        rule.onNodeWithTag("fot_table_error").assertExists()
        rule.onNodeWithTag("fot_table_empty").assertDoesNotExist()
    }

    @Test
    fun confirmPanelNeedsTheExactCaseSensitivePhrase() {
        // The typed-phrase gate is tested on FotConfirmPanel inline: Robolectric never goes idle
        // with a focused-capable text field inside a dialog window.
        var confirmed = false
        rule.setContent {
            FotTheme {
                FotConfirmPanel(
                    message = "Human approval is required.",
                    confirmLabel = "Promote",
                    onConfirm = { confirmed = true },
                    onDismiss = {},
                    requiredPhrase = "PROMOTE v3",
                    testTag = "confirm",
                )
            }
        }
        rule.onNodeWithTag("confirm_confirm").assertIsNotEnabled()
        rule.onNodeWithTag("confirm_phrase").performTextInput("promote v3")
        rule.onNodeWithTag("confirm_confirm").assertIsNotEnabled()
        rule.onNodeWithTag("confirm_phrase").performTextReplacement("PROMOTE v3 ")
        rule.onNodeWithTag("confirm_confirm").assertIsNotEnabled()
        rule.onNodeWithTag("confirm_phrase").performTextReplacement("PROMOTE v3")
        rule.onNodeWithTag("confirm_confirm").assertIsEnabled().performClick()
        assertTrue(confirmed)
    }

    @Test
    fun confirmDialogWithoutPhraseConfirmsAndCancels() {
        var confirmed = 0
        var dismissed = 0
        rule.setContent {
            FotTheme {
                FotConfirmDialog("Reset layout", "Restore the default panes?", "Reset", onConfirm = { confirmed++ }, onDismiss = { dismissed++ }, testTag = "reset")
            }
        }
        rule.onNodeWithText("Reset layout").assertExists()
        rule.onNodeWithTag("reset_confirm").assertIsEnabled().performClick()
        rule.onNodeWithTag("reset_cancel").performClick()
        assertEquals(1, confirmed)
        assertEquals(1, dismissed)
    }

    @Test
    fun dialogOverASheetIsRejected() {
        try {
            rule.setContent {
                FotTheme {
                    CompositionLocalProvider(LocalFotOverlayLayer provides FotOverlayLayer.SHEET) {
                        FotDialog("Not allowed", onDismiss = {}) { FotText("x") }
                    }
                }
            }
            rule.waitForIdle()
            fail("FotDialog inside a FotSheet must throw")
        } catch (e: Throwable) {
            var t: Throwable? = e
            while (t != null && t !is FotOverlayStackingException) t = t.cause
            assertTrue("expected FotOverlayStackingException, got $e", t is FotOverlayStackingException)
        }
    }

    @Test
    fun riskToastStaysUntilDismissedWhileInfoToastTimesOut() {
        val q = FotToastQueue()
        rule.mainClock.autoAdvance = false
        rule.setContent { FotTheme { FotToastHost(q) } }
        rule.runOnIdle { q.show("Saved"); Snapshot.sendApplyNotifications() }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithTag("fot_toast").assertExists()
        rule.mainClock.advanceTimeBy(5_000)
        rule.onNodeWithTag("fot_toast").assertDoesNotExist()
        rule.runOnIdle { q.show("Risk engine blocked the ticket", risk = true); Snapshot.sendApplyNotifications() }
        rule.mainClock.advanceTimeBy(60_000)
        rule.onNodeWithTag("fot_toast").assertExists()
        rule.onNodeWithTag("fot_toast_dismiss").performClick()
        rule.runOnIdle { Snapshot.sendApplyNotifications() }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithTag("fot_toast").assertDoesNotExist()
    }

    @Test
    fun badgesTooltipDecisionCardAndTimelineExposeTheirContent() {
        rule.setContent {
            FotTheme {
                Column {
                    FotProvenanceBadge(FotProvenance.SYNTHETIC)
                    FotRiskStateChip(FotRiskState.BLOCKED)
                    FotTooltip("Profit factor: gross profit / gross loss") { FotText("PF", modifier = Modifier) }
                    FotDecisionCard(FotDecision("WAIT", "No setup passes the risk gates.", blockers = listOf("Spread above limit"), rawDetails = "rule=spread<=1.2"))
                    FotTimeline(emptyList())
                }
            }
        }
        val synthetic = rule.onNodeWithTag("fot_provenance_synthetic").fetchSemanticsNode()
        assertTrue(synthetic.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString().contains("Synthetic"))
        rule.onNodeWithTag("fot_risk_blocked").assertExists()
        rule.onNodeWithText("Spread above limit", substring = true).assertExists()
        rule.onNodeWithText("rule=spread<=1.2").assertDoesNotExist()
        rule.onNodeWithTag("fot_decision_card_raw").performClick()
        rule.onNodeWithText("rule=spread<=1.2").assertExists()
        rule.onNodeWithTag("fot_timeline_empty").assertExists()
        rule.onNodeWithText("PF").performTouchInput { longClick() }
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("fot_tooltip").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun oneColumnTableWrapsLongCellsAtDoubleFontScaleAndSplitHandleIs48dp() {
        val long = "Walk-forward fold 7 rejected: out-of-sample Sharpe below the trial-adjusted threshold after costs"
        rule.setContent {
            FotTheme {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 2f)) {
                    Column {
                        FotDataTable(
                            columns = listOf(FotTableColumn<String>("reason", "Reason", cell = { it })),
                            rows = listOf(long),
                            modifier = Modifier.height(400.dp),
                        )
                        Box(Modifier.height(200.dp)) {
                            FotSplitPane(firstWidth = 200.dp, onFirstWidthChange = {}, first = { FotText("A") }, second = { FotText("B") })
                        }
                    }
                }
            }
        }
        rule.onNodeWithText(long).assertExists()
        val row = rule.onNodeWithTag("fot_table_row_0").fetchSemanticsNode()
        val oneLinePx = 2f * 14f * rule.density.density * 1.6f
        assertTrue("long cell did not wrap: row ${row.boundsInRoot.height}px", row.boundsInRoot.height > oneLinePx)
        assertTrue("split handle width ${widthDp("fot_split_handle")} < 48dp", widthDp("fot_split_handle") >= 47.5f)
    }
}
