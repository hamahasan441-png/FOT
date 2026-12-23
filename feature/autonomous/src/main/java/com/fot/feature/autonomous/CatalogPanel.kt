package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotSearchField
import com.fot.core.designsystem.components.FotToolTile
import com.fot.core.designsystem.fx.FotSigil
import com.fot.core.designsystem.fx.fotArrive
import com.fot.core.designsystem.fx.fotMetal
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.zoo.Catalog
import com.fot.core.p23.zoo.CatalogEntry
import com.fot.core.p23.zoo.CatalogKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What FOT has, in ten catalogs. Every thing is there once. A second name for it stands beside it and is not counted. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CatalogPanel(controller: AutonomousController) {
    val t = FotTheme.tokens
    val models = controller.models
    LaunchedEffect(models) { models.load() }
    val all by produceState(emptyList<Catalog>(), controller.revision, controller.chat.tasks.artifactsRevision, models.state) {
        value = withContext(Dispatchers.Default) { controller.catalogs() }
    }
    var kind by rememberSaveable { mutableStateOf(CatalogKind.ALPHA) }
    var query by rememberSaveable { mutableStateOf("") }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Catalogs", testTag = "catalog_panel",
        subtitle = "What FOT has, every thing once. A second name for the same thing is not counted.") {
        val open = all.firstOrNull { it.kind == kind }
        if (open == null) { FotNotice("Comparing what is there.", tone = t.colors.info); return@FotPanelSection }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(t.space.space2), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            all.forEach { c ->
                FotToolTile(c.kind.sigil(), c.kind.short(), c.kind == kind, onClick = { kind = c.kind; query = "" }, description = "${c.kind.label}, ${c.entries.size} entries", count = c.entries.size, testTag = "catalog_${c.kind.name}")
            }
        }
        var most by remember(kind, query) { mutableIntStateOf(FIRST) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            Text(open.kind.label, style = t.type.section.fotMetal(), color = t.colors.textPrimary)
            Text(open.kind.what, style = t.type.caption, color = t.colors.textSecondary)
            Text("${open.entries.size} different" + if (open.names > open.entries.size) " under ${open.names} names" else "", style = t.type.numeric, color = t.colors.textPrimary, modifier = Modifier.testTag("catalog_count"))
            if (open.entries.isNotEmpty()) FotSearchField(query, { query = it.take(80) }, "Search ${open.kind.label}", onClear = { query = "" }, testTag = "catalog_search")
            val found = remember(open, query) { open.search(query) }
            if (found.isEmpty()) FotEmptyState(null, if (query.isBlank()) "Nothing is here yet." else "Nothing here fits these words.", compact = true)
            found.take(most).forEachIndexed { i, e -> androidx.compose.runtime.key(open.kind, e.id) { CatalogRow(e, i) } }
            if (found.size > most) FotButton("Show more of ${found.size}", onClick = { most += MORE }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "catalog_more")
        }
    }
}

@Composable
private fun CatalogRow(entry: CatalogEntry, order: Int) {
    val t = FotTheme.tokens
    Column(Modifier.fillMaxWidth().fotArrive(order).testTag("catalog_entry_$order"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
        Text(entry.label, style = t.type.body, color = t.colors.textPrimary)
        Text(entry.detail, style = t.type.caption, color = t.colors.textSecondary)
        if (entry.also.isNotEmpty()) Text("Same as ${entry.also.joinToString()}", style = t.type.caption, color = t.fx.gold)
    }
}

private fun CatalogKind.sigil(): FotSigil = when (this) {
    CatalogKind.ALPHA -> FotSigil.ALPHA
    CatalogKind.PATTERN -> FotSigil.PATTERNS
    CatalogKind.STRATEGY -> FotSigil.STRATEGY
    CatalogKind.ALGORITHM -> FotSigil.ALGORITHM
    CatalogKind.MODEL -> FotSigil.MODEL
    CatalogKind.INDICATOR -> FotSigil.INDICATOR
    CatalogKind.SKILL -> FotSigil.SKILL
    CatalogKind.TOOL -> FotSigil.TOOL
    CatalogKind.KNOWLEDGE -> FotSigil.KNOWLEDGE
    CatalogKind.NEGATIVE -> FotSigil.REFUTED
}

private fun CatalogKind.short(): String = when (this) {
    CatalogKind.ALPHA -> "Alphas"
    CatalogKind.PATTERN -> "Patterns"
    CatalogKind.STRATEGY -> "Strategies"
    CatalogKind.ALGORITHM -> "Algorithms"
    CatalogKind.MODEL -> "Models"
    CatalogKind.INDICATOR -> "Indicators"
    CatalogKind.SKILL -> "Skills"
    CatalogKind.TOOL -> "Tools"
    CatalogKind.KNOWLEDGE -> "Knowledge"
    CatalogKind.NEGATIVE -> "Refuted"
}

private const val FIRST = 6
private const val MORE = 24
