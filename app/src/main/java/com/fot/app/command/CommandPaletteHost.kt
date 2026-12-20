package com.fot.app.command

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotCommandItem
import com.fot.core.designsystem.components.FotCommandPalette
import com.fot.core.designsystem.components.FotSheet
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.command.FotCommand
import com.fot.core.model.command.FotShortcuts

/** Shell-level keys (V5 N04). Returns true when the event was a palette or shortcuts-sheet key. */
object CommandKeys {
    /** Ctrl+K (or ⌘+K) toggles the palette. Handled in the preview pass, so it works from any focus. */
    fun isPaletteKey(event: KeyEvent): Boolean =
        event.type == KeyEventType.KeyDown && event.key == Key.K && (event.isCtrlPressed || event.isMetaPressed)

    /** "?" (Shift+/) opens the shortcuts sheet. Handled in the bubbling pass, so a focused text field keeps it. */
    fun isShortcutsKey(event: KeyEvent): Boolean =
        event.type == KeyEventType.KeyDown && event.key == Key.Slash && event.isShiftPressed && !event.isCtrlPressed && !event.isMetaPressed
}

/**
 * The palette overlay and the shortcuts sheet. [execute] runs a command and returns null on
 * success or the failure reason; on failure the palette stays open and [onFailure] shows it.
 */
@Composable
fun CommandPaletteHost(
    center: CommandCenter,
    commands: List<FotCommand>,
    execute: (FotCommand) -> String?,
    onFailure: (String) -> Unit,
) {
    val tokens = FotTheme.tokens
    if (center.paletteOpen) {
        val results = center.results(commands)
        val focus = remember { FocusRequester() }
        val listState = rememberLazyListState()
        fun run(command: FotCommand) {
            if (!command.enabled) {
                onFailure("${command.title}: ${command.status ?: "unavailable"}")
                return
            }
            val failure = execute(command)
            if (failure == null) {
                center.recordSuccess(command)
                if (center.paletteOpen) center.closePalette()
            } else {
                onFailure(failure)
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(tokens.colors.scrim)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { center.closePalette() }
                .semantics { contentDescription = "Close command palette" }
                .testTag("fot_command_scrim"),
            contentAlignment = Alignment.TopCenter,
        ) {
            FotCommandPalette(
                query = center.query,
                onQueryChange = center::updateQuery,
                items = results.map { it.toItem() },
                onSelect = { item -> results.firstOrNull { it.id == item.id }?.let(::run) },
                modifier = Modifier
                    .padding(top = tokens.space.space8, start = tokens.space.space4, end = tokens.space.space4)
                    .widthIn(max = tokens.layout.intelligencePanelWidth + tokens.layout.intelligencePanelWidth / 2)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
                preRanked = true,
                highlightedIndex = center.highlighted,
                listState = listState,
                searchModifier = Modifier
                    .focusRequester(focus)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.DirectionDown -> { center.moveHighlight(1, results.size); true }
                            Key.DirectionUp -> { center.moveHighlight(-1, results.size); true }
                            Key.Enter, Key.NumPadEnter -> { results.getOrNull(center.highlighted)?.let(::run); true }
                            Key.Escape -> { center.closePalette(); true }
                            else -> false
                        }
                    },
            )
        }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        LaunchedEffect(center.highlighted) { if (results.isNotEmpty()) listState.animateScrollToItem(center.highlighted.coerceIn(0, results.lastIndex)) }
    }
    if (center.shortcutsOpen) {
        FotSheet(onDismiss = center::closeShortcuts, title = "Keyboard shortcuts", testTag = "fot_shortcuts_sheet") {
            FotShortcuts.all.forEach { s ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = tokens.space.space2).testTag("fot_shortcut_row"),
                    horizontalArrangement = Arrangement.spacedBy(tokens.space.space4),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FotText(s.keys, style = tokens.type.numeric, color = tokens.colors.accent, modifier = Modifier.widthIn(min = tokens.space.space9 + tokens.space.space6))
                    Column(Modifier.weight(1f)) {
                        FotText(s.description, style = tokens.type.body)
                        FotText(s.scope, style = tokens.type.caption, color = tokens.colors.textMuted)
                    }
                }
            }
        }
    }
}

private fun FotCommand.toItem() = FotCommandItem(id = id, title = title, group = group, shortcut = shortcut, enabled = enabled, status = status)
