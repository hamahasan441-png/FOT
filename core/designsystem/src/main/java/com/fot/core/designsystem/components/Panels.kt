package com.fot.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme
import java.util.Locale
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import com.fot.core.designsystem.fx.fotGlass
import com.fot.core.designsystem.theme.durationMs

/**
 * V5 D03 component density. Dense surfaces (the institutional terminal's analytics panels) provide
 * [FotDensity.DENSE] once; rows, sections and notices read it instead of keeping private copies.
 * Touch targets stay at least 48 dp in both densities.
 */
enum class FotDensity { COMFORTABLE, DENSE }

val LocalFotDensity = compositionLocalOf { FotDensity.COMFORTABLE }

private fun Modifier.tagged(tag: String?): Modifier = if (tag != null) testTag(tag) else this

/** Single-style text with ellipsis; defaults to the primary text colour and the label role. */
@Composable
fun FotText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    val tokens = FotTheme.tokens
    Text(
        text = text,
        modifier = modifier,
        color = if (color == Color.Unspecified) tokens.colors.textPrimary else color,
        style = style ?: tokens.type.label,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Full-width 1 dp divider. With light it begins as gold and ends in the dark. */
@Composable
fun FotHairline(modifier: Modifier = Modifier) {
    val t = FotTheme.tokens
    val line = if (t.fx.lit) Modifier.background(remember(t.fx) { Brush.horizontalGradient(listOf(t.fx.goldDeep.copy(alpha = 0.6f), t.fx.edgeTop.copy(alpha = 0.7f), t.fx.edgeBottom)) }) else Modifier.background(t.colors.borderSubtle)
    Box(modifier.fillMaxWidth().height(1.dp).then(line))
}

/** 1 dp vertical divider, for toolbars. */
@Composable
fun FotVerticalDivider(height: Dp, modifier: Modifier = Modifier) {
    Box(modifier.width(1.dp).height(height).background(FotTheme.tokens.colors.borderSubtle))
}

enum class FotPanelStyle {
    /** Flat section with an uppercase accent title and a hairline under it (dense panels). */
    FLAT,

    /** Section inside a [FotCard] (research screens). */
    CARD,
}

/**
 * Titled panel section. [trailing] is a short right-aligned note (counts, units); [subtitle] a
 * sentence under the title. The title is exposed as a heading for screen readers.
 */
@Composable
fun FotPanelSection(
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    subtitle: String? = null,
    style: FotPanelStyle = FotPanelStyle.FLAT,
    testTag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = FotTheme.tokens
    val space = tokens.space
    when (style) {
        FotPanelStyle.FLAT -> {
            Column(modifier.fillMaxWidth().tagged(testTag).padding(horizontal = space.space3, vertical = space.space2)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    FotText(
                        title.uppercase(Locale.US),
                        color = tokens.colors.accent,
                        style = tokens.type.caption,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    if (trailing != null) FotText(trailing, color = tokens.colors.textMuted, style = tokens.type.numericDense)
                }
                if (subtitle != null) FotText(subtitle, color = tokens.colors.textSecondary, style = tokens.type.label)
                Spacer(Modifier.height(space.space1))
                content()
            }
            FotHairline()
        }
        FotPanelStyle.CARD -> {
            FotCard(modifier = modifier.fillMaxWidth().tagged(testTag).padding(vertical = space.space2)) {
                Column(verticalArrangement = Arrangement.spacedBy(space.space2)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title.uppercase(Locale.US),
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.colors.accent,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelSmall, color = tokens.colors.textMuted)
                    }
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = tokens.colors.textSecondary)
                    }
                    content()
                }
            }
        }
    }
}

/** Inline notice box (warning by default). Long text wraps; it is never truncated. */
@Composable
fun FotNotice(
    text: String,
    modifier: Modifier = Modifier,
    tone: Color? = null,
    testTag: String? = null,
) {
    val tokens = FotTheme.tokens
    val tint = tone ?: tokens.colors.warning
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = tokens.space.space1)
            .fotGlass(tokens.radius.control, tint = tint.copy(alpha = 0.09f), edge = tint.copy(alpha = 0.45f))
            .tagged(testTag)
            .padding(horizontal = tokens.space.space3, vertical = tokens.space.space2),
    ) {
        FotText(text, color = tint, style = tokens.type.label)
    }
}

/** Bulleted lines in one colour. An empty list draws nothing. */
@Composable
fun FotBulletList(
    lines: List<String>,
    modifier: Modifier = Modifier,
    color: Color? = null,
    style: TextStyle? = null,
    bullet: String = "•",
) {
    if (lines.isEmpty()) return
    val tokens = FotTheme.tokens
    Column(modifier) {
        lines.forEach { line ->
            Text("$bullet $line", style = style ?: tokens.type.caption, color = color ?: tokens.colors.textSecondary)
        }
    }
}

/**
 * Expandable section ("Show raw details"). The header is a 48 dp button with an expanded /
 * collapsed state description.
 */
@Composable
fun FotDisclosure(
    title: String,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = false,
    testTag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = FotTheme.tokens
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val turn = animateFloatAsState(if (expanded) 180f else 0f, tween(tokens.motion.durationMs(tokens.motion.slowMs)), label = "disclosure")
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = FotSpacing.touchTarget)
                .clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse" else "Expand") { expanded = !expanded }
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                .tagged(testTag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FotText(title, color = tokens.colors.textSecondary, style = tokens.type.label, modifier = Modifier.weight(1f))
            Icon(
                Icons.Filled.ExpandMore,
                contentDescription = null,
                tint = tokens.colors.textSecondary,
                modifier = Modifier.size(tokens.space.space5).graphicsLayer { rotationZ = turn.value },
            )
        }
        if (expanded) Column(Modifier.padding(bottom = tokens.space.space2), content = content)
    }
}
