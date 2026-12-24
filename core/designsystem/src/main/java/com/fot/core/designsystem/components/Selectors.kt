package com.fot.core.designsystem.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.fx.fotSurface
import com.fot.core.designsystem.fx.fotAccentSurface
import com.fot.core.designsystem.fx.fotPress
import com.fot.core.designsystem.theme.FotRadii
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTextStyles
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.DataFreshness
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe

/** Filter chip with selected state. Minimum touch target comes from Material3 interaction sizing. */
@Composable
fun FotFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null,
) {
    val colors = FotTheme.tokens.colors
    val source = remember { MutableInteractionSource() }
    val pill = FotTheme.tokens.fx.size.pill
    Surface(
        onClick = onClick,
        interactionSource = source,
        modifier = modifier
            .fotPress(source)
            .heightIn(min = 40.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .semantics {
                role = Role.Tab
                stateDescription = if (selected) "Selected" else "Not selected"
            },
        shape = RoundedCornerShape(percent = 50),
        color = Color.Transparent,
    ) {
        Row(
            modifier = (if (selected) Modifier.fotAccentSurface(pill) else Modifier.fotSurface(pill, edge = colors.borderStrong)).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) colors.onAccent else colors.textPrimary,
                maxLines = 1,
            )
        }
    }
}

/** Compact dropdown used for filter and selector controls. */
@Composable
fun FotDropdown(
    label: String,
    value: String,
    options: List<String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    testTag: String? = null,
) {
    val colors = FotTheme.tokens.colors
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        if (label.isNotEmpty()) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Spacer(Modifier.height(4.dp))
        }
        Box {
            Surface(
                onClick = { if (enabled) expanded = true },
                enabled = enabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = FotSpacing.touchTarget)
                    .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
                    .semantics { role = Role.DropdownList },
                shape = RoundedCornerShape(FotRadii.control),
                color = Color.Transparent,
            ) {
                Row(
                    modifier = Modifier.fotSurface(FotRadii.control, raised = !enabled, edge = if (enabled) colors.borderStrong else colors.borderSubtle).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = value,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (enabled) colors.textPrimary else colors.textMuted,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        Icons.Filled.ArrowDropDown,
                        contentDescription = "Open $label menu",
                        tint = if (enabled) colors.textSecondary else colors.textMuted,
                    )
                }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEachIndexed { index, option ->
                    DropdownMenuItem(
                        text = { Text(option, style = MaterialTheme.typography.bodyMedium) },
                        onClick = {
                            expanded = false
                            onSelect(index)
                        },
                        modifier = Modifier.testTag("dropdown_item_$index"),
                    )
                }
            }
        }
    }
}

/** Instrument selector: symbol, asset-class chip and demo marker. */
@Composable
fun FotInstrumentSelector(
    selected: Instrument,
    instruments: List<Instrument>,
    onSelect: (Instrument) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = FotTheme.tokens.colors
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Surface(
            onClick = { if (enabled) expanded = true },
            enabled = enabled,
            modifier = Modifier
                .heightIn(min = FotSpacing.touchTarget)
                .testTag("instrument_selector")
                .semantics {
                    role = Role.DropdownList
                    contentDescription = "Instrument: ${selected.symbol}, ${selected.assetClass.label}. Opens selector."
                },
            shape = RoundedCornerShape(FotRadii.control),
            color = Color.Transparent,
        ) {
            Row(
                modifier = Modifier.fotSurface(FotRadii.control, edge = colors.borderStrong).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = selected.symbol,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.width(6.dp))
                FotTag(selected.assetClass.label, color = colors.info)
                Spacer(Modifier.width(2.dp))
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.textSecondary)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            instruments.forEach { instrument ->
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(instrument.symbol, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            FotTag(instrument.assetClass.label, color = colors.info)
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelect(instrument)
                    },
                    modifier = Modifier.testTag("instrument_option_${instrument.symbol}"),
                )
            }
        }
    }
}

/** Timeframe selector with 48dp touch targets and selected-state announcement. */
@Composable
fun FotTimeframeSelector(
    timeframes: List<Timeframe>,
    selected: Timeframe,
    onSelect: (Timeframe) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = FotTheme.tokens.colors
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        timeframes.forEach { tf ->
            val isSelected = tf == selected
            Surface(
                onClick = { if (enabled) onSelect(tf) },
                enabled = enabled,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { if (enabled) onSelect(tf) })
                    .testTag("timeframe_${tf.label}"),
                shape = RoundedCornerShape(FotRadii.compact),
                color = Color.Transparent,
            ) {
                Box(
                    modifier = Modifier.fotSurface(FotRadii.compact, raised = isSelected, tint = if (isSelected) colors.accentSubtle else null, edge = if (isSelected) colors.accent else null)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tf.label,
                        style = FotTextStyles.numericSmall,
                        color = when {
                            !enabled -> colors.textMuted
                            isSelected -> colors.accent
                            else -> colors.textSecondary
                        },
                    )
                }
            }
        }
    }
}

/** Freshness-aware compact watch row label, used above lists. */
@Composable
fun FotFreshnessRow(freshness: DataFreshness, asOf: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        FotFreshnessBadge(freshness)
        Spacer(Modifier.width(FotSpacing.xs))
        Text(asOf, style = MaterialTheme.typography.labelSmall, color = FotTheme.tokens.colors.textSecondary)
    }
}
