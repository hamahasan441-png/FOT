package com.fot.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInstrumentSelector
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotTimeframeSelector
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe

/** The preferences of this device: appearance, motion, layout and what the chart opens with. No secret is stored here. */
@Composable
fun PreferencesSections(
    appearance: FotAppearance,
    onAppearanceChange: (FotAppearance) -> Unit,
    reduceMotion: Boolean,
    onReduceMotionChange: (Boolean) -> Unit,
    workspaceLayout: String,
    onWorkspaceLayoutChange: (String) -> Unit,
    defaultInstrument: Instrument,
    onDefaultInstrumentChange: (Instrument) -> Unit,
    defaultTimeframe: Timeframe,
    onDefaultTimeframeChange: (Timeframe) -> Unit,
) {
    val colors = FotTheme.tokens.colors
    // Appearance.
    FotCard(modifier = Modifier.testTag("settings_appearance_card")) {
        Column {
            Text("Appearance", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Dark-first quantitative terminal. Contrast pairs are verified against WCAG AA in design-system tests.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                FotAppearance.entries.forEach { option ->
                    FotFilterChip(
                        text = option.label,
                        selected = appearance == option,
                        onClick = { onAppearanceChange(option) },
                        modifier = Modifier.weight(1f),
                        testTag = "appearance_${option.name}",
                    )
                }
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Text(
                if (appearance == FotAppearance.HIGH_CONTRAST) {
                    "High contrast is active: stronger borders, pure primary text and added status glyphs. Charts keep bull/bear fill and outline encoding."
                } else {
                    "Obsidian Terminal (dark) is active. A light theme is not part of the approved P1 visual direction (D07) and is not offered."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(FotSpacing.xs))
            ToggleRow(
                title = "Reduce motion",
                detail = "Disables non-essential transitions and animated loading shimmer. Essential state changes stay instant and visible.",
                checked = reduceMotion,
                onCheckedChange = onReduceMotionChange,
                testTag = "settings_reduce_motion",
            )
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Text size", "Follows Android system font scale (no app-only override)", mono = false)
            FotKeyValueRow("Touch targets", "48dp minimum on all interactive controls", mono = false)
            FotKeyValueRow("Colour meaning", "Always paired with text and icon glyphs", mono = false)
        }
    }

    // Workspace defaults.
    FotCard(modifier = Modifier.testTag("settings_workspace_card")) {
        Column {
            Text("Workspace defaults", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Layout preference", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xxs))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                listOf("AUTO" to "Auto", "COMPACT" to "Phone", "EXPANDED" to "Wide").forEach { (value, label) ->
                    FotFilterChip(
                        text = label,
                        selected = workspaceLayout == value,
                        onClick = { onWorkspaceLayoutChange(value) },
                        modifier = Modifier.weight(1f),
                        testTag = "layout_pref_$value",
                    )
                }
            }
            Spacer(Modifier.height(FotSpacing.xxs))
            Text(
                "AUTO follows the window size class (phone <600dp, medium 600-839dp, expanded ≥840dp). Phone and Wide override it for review only. D13-13 device priority is UNDECIDED; no device class is locked.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(FotSpacing.sm))
            Text("Default instrument", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xxs))
            FotInstrumentSelector(
                selected = defaultInstrument,
                instruments = SyntheticFixtures.instruments,
                onSelect = onDefaultInstrumentChange,
            )
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Default timeframe", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xxs))
            FotTimeframeSelector(
                timeframes = Timeframe.entries,
                selected = defaultTimeframe,
                onSelect = onDefaultTimeframeChange,
            )
            Spacer(Modifier.height(FotSpacing.xs))
            Text("The chart opens with these when no earlier session is saved.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    val colors = FotTheme.tokens.colors
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = FotSpacing.xxs), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Spacer(Modifier.width(FotSpacing.xs))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .testTag(testTag)
                .semantics { contentDescription = "$title: ${if (checked) "on" else "off"}" },
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.textSecondary,
                uncheckedTrackColor = colors.surfaceRaised,
                uncheckedBorderColor = colors.borderStrong,
            ),
        )
    }
}
