package com.fot.core.designsystem.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.fot.core.charts.ink.PenTime
import com.fot.core.designsystem.fx.FotSigil
import com.fot.core.designsystem.fx.FotSigilIcon
import com.fot.core.designsystem.fx.fotEdgeLight
import com.fot.core.designsystem.fx.fotGlass
import com.fot.core.designsystem.fx.fotPress
import com.fot.core.designsystem.fx.rememberFxOnce
import com.fot.core.designsystem.theme.FotTheme

/**
 * A tool as a tile of glass with its sign and a short name. When it is chosen, a light draws the sign and runs once
 * around the tile. [description] is the full name for a screen reader. [count] says how many things are behind the tile.
 */
@Composable
fun FotToolTile(sigil: FotSigil, label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, description: String = label, count: Int? = null, testTag: String? = null) {
    val t = FotTheme.tokens
    val source = remember { MutableInteractionSource() }
    val drawn = rememberFxOnce(selected, t.fx.time.revealMs)
    // A larger font needs a wider tile, or the name would be cut.
    val wide = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    Column(
        modifier.fotPress(source).width(t.fx.size.toolTile * wide).heightIn(min = t.space.touchTarget)
            .fotGlass(t.radius.panel, raised = selected, edge = if (selected) t.fx.gold else null)
            .fotEdgeLight(drawn, { if (selected) PenTime.light(drawn.value) else 0f }, t.radius.panel)
            .clip(RoundedCornerShape(t.radius.panel))
            .selectable(selected, source, ripple(), role = Role.Tab, onClick = onClick)
            .semantics { stateDescription = if (selected) "Selected" else "Not selected"; contentDescription = description }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .padding(horizontal = t.space.space1, vertical = t.space.space2),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(t.space.space1),
    ) {
        FotSigilIcon(sigil, if (selected) t.colors.accent else t.colors.textPrimary, glow = if (selected) 1f else 0f, run = if (selected) drawn else null)
        FotText(label, color = if (selected) t.colors.accent else t.colors.textSecondary, style = t.type.caption, maxLines = 1)
        if (count != null) FotText(count.toString(), color = if (selected) t.fx.gold else t.colors.textPrimary, style = t.type.numeric, maxLines = 1)
    }
}
