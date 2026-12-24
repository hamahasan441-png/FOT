package com.fot.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.Composable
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
import com.fot.core.designsystem.fx.fotSurface
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.currentFotWindowClass

/**
 * Master AI over the screen that is on: the lower part of a phone, the right side of a wider window. What lies beside
 * it stays visible and usable, so the owner sees the chart while a task runs. [tall] fills a phone.
 */
@Composable
internal fun BoxScope.MasterAiSheet(tall: Boolean, onTall: (Boolean) -> Unit, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val t = FotTheme.tokens
    val beside = !currentFotWindowClass().isCompact
    BackHandler(onBack = onClose)
    Column(
        (if (beside) Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(BESIDE) else Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if (tall) 1f else LOWER_PART))
            .fotSurface(t.radius.sheet).fotCanvas()
            // Taps on the sheet must not reach the screen below.
            .pointerInput(Unit) { detectTapGestures {} }
            .imePadding().semantics { paneTitle = "Master AI" }.testTag("master_ai_sheet"),
    ) {
        Row(Modifier.fillMaxWidth().fotBar(lineAtBottom = true).padding(horizontal = t.space.space4), verticalAlignment = Alignment.CenterVertically) {
            FotText("Master AI", style = t.type.title, modifier = Modifier.weight(1f))
            if (!beside) FotIconButton(if (tall) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, if (tall) "Show the screen behind" else "Fill the screen", { onTall(!tall) }, tint = t.colors.textSecondary, testTag = "master_ai_tall")
            FotIconButton(Icons.Filled.Close, "Close Master AI", onClose, tint = t.colors.textSecondary, testTag = "master_ai_close")
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = t.space.space3, vertical = t.space.space2).testTag("master_ai_content"),
            verticalArrangement = Arrangement.spacedBy(t.space.space3),
            content = content,
        )
    }
}

private const val BESIDE = 0.42f
private const val LOWER_PART = 0.58f
