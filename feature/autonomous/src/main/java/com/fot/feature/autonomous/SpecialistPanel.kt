package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotDisclosure
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.QxBrainRegistry
import com.fot.core.p23.qx.QxDomain
import com.fot.core.p23.qx.QxSpecialists
import com.fot.core.p23.qx.SpecialistState

/** The 67 roles of Master AI: what each one works with, and which ones wait for data or have no engine. */
@Composable
internal fun SpecialistPanel() {
    val space = FotTheme.tokens.space
    var chosen by rememberSaveable { mutableStateOf<QxDomain?>(null) }
    val states = QxSpecialists.all.groupingBy { it.state }.eachCount()
    FotPanelSection(title = "Specialists", style = FotPanelStyle.CARD,
        subtitle = "Master AI and the research missions call only the roles that a task needs.") {
        SpecialistState.entries.forEach { FotKeyValueRow(it.label, "${states[it] ?: 0} of ${QxSpecialists.all.size}") }
        FotDisclosure("Show the roles", testTag = "specialists") {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(space.space2)) {
                QuantActionRow {
                    FotFilterChip("All", chosen == null, { chosen = null })
                    QxDomain.entries.forEach { d -> FotFilterChip(d.name.lowercase().replaceFirstChar(Char::uppercase), chosen == d, { chosen = d }, testTag = "specialists_${d.name.lowercase()}") }
                }
                QxBrainRegistry.all().filter { chosen == null || it.domain == chosen }.forEach { Role(it.id, it.name) }
            }
        }
    }
}

@Composable
private fun Role(id: String, name: String) {
    val tokens = FotTheme.tokens
    val work = QxSpecialists.of(id)
    Column(Modifier.fillMaxWidth().testTag("specialist_$id"), verticalArrangement = Arrangement.spacedBy(tokens.space.space1)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("$id $name", Modifier.weight(1f), style = tokens.type.body, color = tokens.colors.textPrimary)
            FotBadge(work.state.label, when (work.state) { SpecialistState.WORKING -> FotTone.INFO; SpecialistState.NEEDS_DATA -> FotTone.WARNING; SpecialistState.NONE -> FotTone.NEUTRAL })
        }
        val lines = listOfNotNull(
            QxSpecialists.capabilities.filter { id in it.roles }.joinToString { it.name }.ifEmpty { null },
            work.engines.joinToString { it.substringAfterLast('.') }.ifEmpty { null }?.let { "Engine: $it" },
            work.tools.joinToString().ifEmpty { null }?.let { "Tools: $it" },
            work.limit.ifEmpty { null })
        lines.forEach { Text(it, style = tokens.type.caption, color = tokens.colors.textSecondary) }
    }
}
