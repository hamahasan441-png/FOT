package com.fot.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme

/** Screen header used by every screen: back action, title, subtitle and optional actions. */
@Composable
fun FotScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            FotIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                onClick = onBack,
                testTag = "back_button",
            )
        } else {
            Spacer(Modifier.width(FotSpacing.xs))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (actions != null) {
            Row(verticalAlignment = Alignment.CenterVertically) { actions() }
        } else {
            Spacer(Modifier.width(FotSpacing.xs))
        }
    }
}

/**
 * Standard screen container: canvas background, header, an optional demo strip and scrollable
 * body padding. Detail screens pass [onBack]; top-level destinations leave it null.
 */
@Composable
fun FotScreenScaffold(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    showDemoStrip: Boolean = true,
    statusInset: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = FotTheme.tokens.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .then(if (statusInset) Modifier.statusBarsPadding() else Modifier),
    ) {
        FotScreenHeader(title = title, subtitle = subtitle, onBack = onBack, actions = actions)
        if (showDemoStrip) {
            Box(modifier = Modifier.padding(horizontal = FotSpacing.md, vertical = 4.dp)) {
                FotDemoStrip()
            }
        }
        Spacer(Modifier.height(4.dp))
        content()
    }
}

/** Scrollable body column used inside FotScreenScaffold. */
@Composable
fun FotScrollBody(
    modifier: Modifier = Modifier,
    contentPadding: Int = 16,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(FotSpacing.sm),
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = contentPadding.dp, vertical = 4.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = verticalArrangement,
    ) {
        content()
    }
}
