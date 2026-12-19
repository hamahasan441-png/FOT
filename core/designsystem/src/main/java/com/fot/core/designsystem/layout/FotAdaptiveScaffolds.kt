package com.fot.core.designsystem.layout

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.designsystem.theme.FotWindowClass
import com.fot.core.designsystem.theme.currentFotWindowClass

/*
 * V5 D05 canonical layout scaffolds (`fot-v5/06 §4`, "Research layouts" and "Terminal layout"
 * columns). They decide only which panes are visible and how wide they are; content belongs to
 * the W packages. Every decision reads the window class, never a raw width.
 */

/** Which panes a scaffold shows for a window class. Pure, so the boundaries are unit-tested. */
enum class FotPaneArrangement { SINGLE, TWO_PANE, THREE_PANE }

object FotAdaptiveLayout {
    /** Supporting pane width: 280 dp on Medium, 320 dp default on Expanded and up (resizable 248–420, `06 §4`). */
    val SupportingPaneMin: Dp = 248.dp
    val SupportingPaneMax: Dp = 420.dp
    val MediumSupportingPane: Dp = 280.dp
    val DefaultSupportingPane: Dp = 320.dp
    val ListPaneWidth: Dp = 320.dp
    val WideListPaneWidth: Dp = 360.dp
    val InspectorPaneWidth: Dp = 320.dp

    /** List–detail: one pane on Compact (list → detail push), two panes from Medium. */
    fun listDetail(width: FotWidthClass): FotPaneArrangement =
        if (width == FotWidthClass.COMPACT) FotPaneArrangement.SINGLE else FotPaneArrangement.TWO_PANE

    /** Three-pane (list, detail, inspector): three from Large, two on Medium/Expanded, one on Compact. */
    fun threePane(width: FotWidthClass): FotPaneArrangement = when {
        width.atLeast(FotWidthClass.LARGE) -> FotPaneArrangement.THREE_PANE
        width.atLeast(FotWidthClass.MEDIUM) -> FotPaneArrangement.TWO_PANE
        else -> FotPaneArrangement.SINGLE
    }

    /** Supporting pane: hidden on Compact (callers use a bottom sheet), shown beside the main pane from Medium. */
    fun supportingPane(width: FotWidthClass): FotPaneArrangement =
        if (width == FotWidthClass.COMPACT) FotPaneArrangement.SINGLE else FotPaneArrangement.TWO_PANE

    /** Supporting pane width for a class, clamped to 248–420 dp for a user-resized [requested] width. */
    fun supportingPaneWidth(width: FotWidthClass, requested: Dp? = null): Dp {
        val base = requested ?: if (width == FotWidthClass.MEDIUM) MediumSupportingPane else DefaultSupportingPane
        return base.coerceIn(SupportingPaneMin, SupportingPaneMax)
    }

    fun listPaneWidth(width: FotWidthClass): Dp = if (width.atLeast(FotWidthClass.EXTRA_LARGE)) WideListPaneWidth else ListPaneWidth
}

/**
 * List–detail scaffold. Compact shows [detail] when [showDetail] is true, otherwise [list]. From
 * Medium the list sits beside the detail; [listVisible] lets Medium collapse the list.
 */
@Composable
fun FotListDetailScaffold(
    showDetail: Boolean,
    list: @Composable () -> Unit,
    detail: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    listVisible: Boolean = true,
    windowClass: FotWindowClass = currentFotWindowClass(),
) {
    when (FotAdaptiveLayout.listDetail(windowClass.width)) {
        FotPaneArrangement.SINGLE -> Box(modifier.fillMaxSize().testTag("fot_scaffold_single")) { if (showDetail) detail() else list() }
        else -> Row(modifier.fillMaxSize().testTag("fot_scaffold_list_detail")) {
            if (listVisible) Box(Modifier.width(FotAdaptiveLayout.listPaneWidth(windowClass.width)).fillMaxHeight().testTag("fot_pane_list")) { list() }
            Box(Modifier.weight(1f).fillMaxHeight().testTag("fot_pane_detail")) { detail() }
        }
    }
}

/**
 * Main + supporting pane (terminal: chart + analytics). Compact shows only [main]; callers put the
 * supporting content in a bottom sheet. From Medium the supporting pane sits on the trailing side.
 */
@Composable
fun FotSupportingPaneScaffold(
    main: @Composable () -> Unit,
    supporting: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    supportingVisible: Boolean = true,
    supportingWidth: Dp? = null,
    windowClass: FotWindowClass = currentFotWindowClass(),
) {
    val arrangement = FotAdaptiveLayout.supportingPane(windowClass.width)
    if (arrangement == FotPaneArrangement.SINGLE || !supportingVisible) {
        Box(modifier.fillMaxSize().testTag("fot_scaffold_single")) { main() }
        return
    }
    Row(modifier.fillMaxSize().testTag("fot_scaffold_supporting")) {
        Box(Modifier.weight(1f).fillMaxHeight().testTag("fot_pane_main")) { main() }
        Box(Modifier.width(FotAdaptiveLayout.supportingPaneWidth(windowClass.width, supportingWidth)).fillMaxHeight().testTag("fot_pane_supporting")) { supporting() }
    }
}

/**
 * Three-pane scaffold (list, detail, inspector). Large and up show all three; Medium/Expanded show
 * list + detail (the inspector is reached from the detail); Compact shows one pane.
 */
@Composable
fun FotThreePaneScaffold(
    showDetail: Boolean,
    list: @Composable () -> Unit,
    detail: @Composable () -> Unit,
    inspector: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    windowClass: FotWindowClass = currentFotWindowClass(),
) {
    when (FotAdaptiveLayout.threePane(windowClass.width)) {
        FotPaneArrangement.SINGLE -> Box(modifier.fillMaxSize().testTag("fot_scaffold_single")) { if (showDetail) detail() else list() }
        FotPaneArrangement.TWO_PANE -> FotListDetailScaffold(showDetail, list, detail, modifier, windowClass = windowClass)
        FotPaneArrangement.THREE_PANE -> Row(modifier.fillMaxSize().testTag("fot_scaffold_three_pane")) {
            Box(Modifier.width(FotAdaptiveLayout.listPaneWidth(windowClass.width)).fillMaxHeight().testTag("fot_pane_list")) { list() }
            Box(Modifier.weight(1f).fillMaxHeight().testTag("fot_pane_detail")) { detail() }
            Box(Modifier.width(FotAdaptiveLayout.InspectorPaneWidth).fillMaxHeight().testTag("fot_pane_inspector")) { inspector() }
        }
    }
}
