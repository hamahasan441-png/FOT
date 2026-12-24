package com.fot.feature.autonomous

import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.theme.FotWidthClass
import com.fot.core.designsystem.theme.currentFotWindowClass
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotHairline
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.fx.fotBar

/**
 * V5 N03: the one Unified Terminal (`05 §1.2`, `05 §2` rows 2–9). One route (`terminal`), one chart
 * state owner ([InstitutionalTerminalController.terminal], the shared `TerminalController`) and one
 * workspace owner ([InstitutionalTerminalController]).
 *
 * Advanced Chart renders [advancedChart] (the multi-pane chart terminal, supplied by the app so this
 * module does not wire its navigation callbacks). Every other workspace renders the institutional
 * surface in unified mode. Medium and wider: a workspace strip on top. Compact: a selector in the
 * workspace's own header, so the app's bottom bar stays the only bottom bar.
 */
@Composable
fun UnifiedTerminalScreen(
    controller: InstitutionalTerminalController,
    autonomousController: AutonomousController?,
    /** The Advanced Chart content; it receives the selector to place in its header (null on Medium+, where the strip shows). */
    advancedChart: @Composable (workspaceSelector: (@Composable () -> Unit)?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val wide = currentFotWindowClass().width.atLeast(FotWidthClass.MEDIUM)
    val focus = remember { FocusRequester() }
    val selector: (@Composable () -> Unit)? = if (wide) null else ({ UnifiedWorkspaceSelector(controller) })
    Column(
        modifier.fillMaxSize()
            // `[` / `]` previous / next workspace, `R` replay (05 §4.1). Bubbling pass: text fields keep them.
            .onKeyEvent { ev -> unifiedTerminalShortcut(ev, controller) }
            .focusRequester(focus)
            .focusable()
            .testTag("unified_terminal"),
    ) {
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        controller.loadNotice?.let { notice ->
            Row(
                Modifier.fillMaxWidth().fotBar(lineAtBottom = true).padding(horizontal = T.space.space3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FotNotice(notice, modifier = Modifier.weight(1f), testTag = "unified_prefs_notice")
                FotButton("Dismiss", controller::dismissLoadNotice, variant = FotButtonVariant.GHOST, size = FotButtonSize.COMPACT, testTag = "unified_prefs_notice_dismiss")
            }
        }
        if (wide && !(controller.terminal.immersive && controller.unifiedWorkspace.institutional == null)) UnifiedWorkspaceStrip(controller)
        Box(Modifier.weight(1f).fillMaxWidth().testTag("unified_terminal_${controller.unifiedWorkspace.tag}")) {
            if (controller.unifiedWorkspace.institutional == null) {
                advancedChart(selector)
            } else {
                InstitutionalTerminalScreen(
                    controller = controller,
                    onBack = {},
                    autonomousController = autonomousController,
                    shellHosted = true,
                    unified = true,
                    workspaceSelector = selector,
                )
            }
        }
    }
}

/** V5 N03: the Medium+ workspace strip; one chip per unified workspace. */
@Composable
internal fun UnifiedWorkspaceStrip(controller: InstitutionalTerminalController) {
    Row(
        Modifier.fillMaxWidth().height(T.layout.workspaceStripHeight).fotBar(lineAtBottom = true)
            .horizontalScroll(rememberScrollState()).padding(horizontal = T.space.space3)
            .testTag("unified_workspace_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(T.space.space2),
    ) {
        UnifiedTerminalWorkspace.entries.forEach { ws ->
            FotButton(
                ws.label, onClick = { controller.selectUnifiedWorkspace(ws) }, selected = controller.unifiedWorkspace == ws,
                testTag = "unified_ws_${ws.tag}", size = FotButtonSize.COMPACT,
            )
        }
        FotText("PAPER / RESEARCH ONLY · NO LIVE ORDERS", color = T.colors.textMuted, style = T.type.numericDense, maxLines = 1)
    }
    FotHairline()
}

/** V5 N03: the Compact workspace selector (a menu of every unified workspace). */
@Composable
internal fun UnifiedWorkspaceSelector(controller: InstitutionalTerminalController) {
    var open by remember { mutableStateOf(false) }
    Box {
        FotButton("${controller.unifiedWorkspace.label} ▾", { open = true }, testTag = "unified_workspace_selector", size = FotButtonSize.COMPACT)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            UnifiedTerminalWorkspace.entries.forEach { ws ->
                DropdownMenuItem(
                    text = { FotText(if (ws == controller.unifiedWorkspace) "✓ ${ws.label}" else ws.label, style = T.type.label) },
                    onClick = {
                        open = false
                        controller.selectUnifiedWorkspace(ws)
                    },
                    modifier = Modifier.testTag("unified_ws_menu_${ws.tag}"),
                )
            }
        }
    }
}

/** V5 N03 terminal shortcuts over the unified workspaces; returns true when [ev] was one. */
internal fun unifiedTerminalShortcut(ev: KeyEvent, controller: InstitutionalTerminalController): Boolean {
    if (ev.type != KeyEventType.KeyDown) return false
    if (ev.isCtrlPressed || ev.isMetaPressed || ev.isAltPressed) return false
    val all = UnifiedTerminalWorkspace.entries
    val i = all.indexOf(controller.unifiedWorkspace).coerceAtLeast(0)
    when (ev.key) {
        Key.LeftBracket -> controller.selectUnifiedWorkspace(all[(i - 1).mod(all.size)])
        Key.RightBracket -> controller.selectUnifiedWorkspace(all[(i + 1).mod(all.size)])
        Key.R -> controller.terminal.toggleReplay()
        else -> return false
    }
    return true
}
