package com.fot.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotIconButton
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.fx.fotBar
import com.fot.core.designsystem.fx.fotCanvas
import com.fot.core.designsystem.fx.fotMetal
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.currentFotWindowClass

/**
 * The Settings panel. It covers the screen that is open on a phone and stands beside it on wider
 * windows. The screen below keeps its state; Back, the close button or a tap beside the panel closes it.
 */
@Composable
internal fun SettingsPanel(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val t = FotTheme.tokens
    val compact = currentFotWindowClass().isCompact
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().background(t.colors.scrim)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close settings", onClick = onClose)
                .testTag("settings_scrim"),
        )
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(if (compact) 1f else WIDE_FRACTION)
                .fotCanvas()
                // Taps on the panel must not reach the screen below. A clickable would merge the panel into one node for a screen reader.
                .pointerInput(Unit) { detectTapGestures {} }
                .systemBarsPadding().semantics { paneTitle = "Settings" }.testTag("settings_panel"),
        ) {
            Row(Modifier.fillMaxWidth().fotBar(lineAtBottom = true).padding(horizontal = t.space.space4), verticalAlignment = Alignment.CenterVertically) {
                FotText("Settings", style = t.type.title.fotMetal(), modifier = Modifier.weight(1f))
                FotIconButton(Icons.Filled.Close, "Close settings", onClose, tint = t.colors.textSecondary, testTag = "settings_close")
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = t.space.space4, vertical = t.space.space3).testTag("settings_content"),
                verticalArrangement = Arrangement.spacedBy(t.space.space3),
                content = content,
            )
        }
    }
}

private const val WIDE_FRACTION = 0.5f
