package com.fot.app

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ViewQuilt
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotConfirmDialog
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.fx.fotArrive
import com.fot.core.designsystem.fx.fotGlass
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.layout.LayoutSaveResult
import com.fot.core.model.layout.LayoutStore
import com.fot.core.model.shell.FotNavGroup

/** V5 N05: the shell's own section of a named layout: the route the layout was saved on. */
internal const val SHELL_LAYOUT_SECTION = "_shell"
internal const val SHELL_LAYOUT_ROUTE = "route"

/** V5 N05: the layout menu's UI state, held once at the app root (the menu and its prompts share it). */
@Stable
internal class LayoutMenuState {
    var open by mutableStateOf(false)
    var saving by mutableStateOf(false)
    var overwriteName by mutableStateOf<String?>(null)
    var confirmReset by mutableStateOf(false)
    var revision by mutableIntStateOf(0)
}

/** V5 N05: what the layout menu acts on: the store, the group on screen and the shell callbacks. */
internal class LayoutMenuContext(
    val store: LayoutStore,
    val group: FotNavGroup,
    val currentRoute: String?,
    val onNavigate: (String) -> Unit,
    val onMessage: (String, FotTone) -> Unit,
) {
    fun save(state: LayoutMenuState, name: String, overwrite: Boolean) {
        val extra = currentRoute?.let { mapOf(SHELL_LAYOUT_SECTION to mapOf(SHELL_LAYOUT_ROUTE to it)) } ?: emptyMap()
        val clean = name.trim()
        when (store.saveLayout(group.layoutKey, name, overwrite, extra)) {
            LayoutSaveResult.SAVED -> onMessage("Layout \"$clean\" saved for ${group.label}.", FotTone.INFO)
            LayoutSaveResult.OVERWRITTEN -> onMessage("Layout \"$clean\" replaced.", FotTone.INFO)
            LayoutSaveResult.EXISTS -> { state.saving = false; state.overwriteName = clean; return }
            LayoutSaveResult.INVALID_NAME -> { onMessage("A layout name needs 1–${LayoutStore.MAX_NAME_CHARS} characters.", FotTone.WARNING); return }
            LayoutSaveResult.LIMIT -> onMessage("${group.label} already has ${LayoutStore.MAX_LAYOUTS_PER_GROUP} layouts. Replace one instead.", FotTone.WARNING)
            LayoutSaveResult.TOO_LARGE -> onMessage("This layout is too large to save.", FotTone.WARNING)
            LayoutSaveResult.READ_ONLY -> onMessage("Layouts are read-only: they were saved by a newer FOT version.", FotTone.WARNING)
            LayoutSaveResult.WRITE_FAILED -> onMessage("The layout could not be written. Nothing changed.", FotTone.DANGER)
        }
        state.saving = false
        state.revision++
    }

    fun apply(state: LayoutMenuState, name: String) {
        state.open = false
        val layout = store.layout(group.layoutKey, name) ?: return
        store.applyLayout(group.layoutKey, name)
        layout.sections[SHELL_LAYOUT_SECTION]?.get(SHELL_LAYOUT_ROUTE)?.let { route -> if (route != currentRoute) onNavigate(route) }
        onMessage("Layout \"$name\" applied.", FotTone.INFO)
    }

    fun reset(state: LayoutMenuState) {
        state.confirmReset = false
        val count = store.resetGroup(group.layoutKey)
        if (currentRoute != group.landingRoute) onNavigate(group.landingRoute)
        onMessage(
            if (count > 0) "${group.label} layout reset to defaults." else "${group.label} opens on its landing page; it has no adjustable layout yet.",
            FotTone.INFO,
        )
    }
}

/**
 * V5 N05: the layout menu of the group on screen. On Medium and wider it is an icon in the shell's
 * top bar (the group header); on Compact the top bar has no room (N02 chrome budget), so the
 * palette's "Layouts" command opens it with no visible trigger. It lists the group's named layouts
 * (apply), saves the current one and resets the group. Presets, paper tickets and research results
 * are never touched.
 */
@Composable
internal fun LayoutMenu(state: LayoutMenuState, context: LayoutMenuContext, showTrigger: Boolean) {
    val group = context.group
    val layouts = remember(state.revision, state.open, group) { context.store.layouts(group.layoutKey) }
    Box {
        if (showTrigger) {
            FotIconButton(
                Icons.Filled.ViewQuilt,
                "Layouts for ${group.label}",
                { state.open = true },
                tint = FotTheme.tokens.colors.textSecondary,
                testTag = "layout_menu_button",
            )
        }
        DropdownMenu(expanded = state.open, onDismissRequest = { state.open = false }, modifier = Modifier.testTag("layout_menu")) {
            if (layouts.isEmpty()) {
                DropdownMenuItem(
                    text = { FotText("No saved layouts for ${group.label}", style = FotTheme.tokens.type.caption, color = FotTheme.tokens.colors.textMuted) },
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.testTag("layout_menu_empty"),
                )
            }
            layouts.forEach { layout ->
                DropdownMenuItem(
                    text = { FotText(layout.name, style = FotTheme.tokens.type.label) },
                    onClick = { context.apply(state, layout.name) },
                    modifier = Modifier.testTag("layout_menu_apply_${layout.name}"),
                )
            }
            DropdownMenuItem(
                text = { FotText("Save current layout…", style = FotTheme.tokens.type.label) },
                onClick = { state.open = false; state.saving = true },
                enabled = !context.store.readOnly,
                modifier = Modifier.testTag("layout_menu_save"),
            )
            DropdownMenuItem(
                text = { FotText("Reset layout", style = FotTheme.tokens.type.label) },
                onClick = { state.open = false; state.confirmReset = true },
                enabled = !context.store.readOnly,
                modifier = Modifier.testTag("layout_menu_reset"),
            )
        }
    }
}

/**
 * V5 N05: the menu's prompts, drawn at the app root. The name prompt is an in-tree overlay like the
 * command palette (a scrim and a card; Escape, Cancel or a scrim tap cancels); the overwrite and
 * reset questions are confirmation dialogs.
 */
@Composable
internal fun LayoutPrompts(state: LayoutMenuState, context: LayoutMenuContext?) {
    if (context == null) return
    val group = context.group
    val t = FotTheme.tokens
    if (state.saving) {
        var name by remember { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        Box(
            Modifier
                .fillMaxSize()
                .background(t.colors.scrim)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { state.saving = false }
                .semantics { contentDescription = "Cancel saving the layout" }
                .testTag("layout_save_scrim"),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .padding(top = t.space.space8, start = t.space.space4, end = t.space.space4)
                    .widthIn(max = t.layout.intelligencePanelWidth)
                    .fillMaxWidth()
                    .fotArrive().fotGlass(t.radius.panel, raised = true, edge = t.fx.gold.copy(alpha = 0.5f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                    .padding(t.space.space4)
                    .testTag("layout_save_dialog"),
                verticalArrangement = Arrangement.spacedBy(t.space.space3),
            ) {
                FotText("Save ${group.label} layout", style = t.type.title)
                FotTextField(
                    value = name,
                    onValueChange = { name = it.take(LayoutStore.MAX_NAME_CHARS) },
                    label = "Layout name",
                    testTag = "layout_save_name",
                    modifier = Modifier.focusRequester(focus).onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.Enter, Key.NumPadEnter -> { if (name.isNotBlank()) context.save(state, name, overwrite = false); true }
                            Key.Escape -> { state.saving = false; true }
                            else -> false
                        }
                    },
                )
                FotText(
                    "Saves panels, workspace and chart settings. Presets and paper tickets are not part of a layout.",
                    style = t.type.caption, color = t.colors.textMuted,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.space.space2, Alignment.End)) {
                    FotButton("CANCEL", { state.saving = false }, variant = FotButtonVariant.GHOST, testTag = "layout_save_cancel")
                    FotButton("Save", { context.save(state, name, overwrite = false) }, enabled = name.isNotBlank(), testTag = "layout_save_confirm")
                }
            }
        }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
    state.overwriteName?.let { name ->
        FotConfirmDialog(
            title = "Replace layout?",
            message = "A ${group.label} layout named \"$name\" already exists. Replace it with the current layout?",
            confirmLabel = "Replace",
            onConfirm = { state.overwriteName = null; context.save(state, name, overwrite = true) },
            onDismiss = { state.overwriteName = null },
            testTag = "layout_overwrite_confirm",
        )
    }
    if (state.confirmReset) {
        FotConfirmDialog(
            title = "Reset ${group.label} layout?",
            message = "Panels, workspace and chart settings go back to their defaults. Saved layouts, presets and paper tickets are kept.",
            confirmLabel = "Reset",
            onConfirm = { context.reset(state) },
            onDismiss = { state.confirmReset = false },
            destructive = true,
            testTag = "layout_reset_confirm",
        )
    }
}
