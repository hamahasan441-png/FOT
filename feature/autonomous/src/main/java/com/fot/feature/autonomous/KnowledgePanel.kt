package com.fot.feature.autonomous

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.agent.knowledge.KnowledgePack
import com.fot.core.p23.agent.knowledge.KnowledgeSubject

/** Search over the knowledge packs and the own research results, and the installed packs. */
@Composable
internal fun KnowledgePanel(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    val colors = FotTheme.tokens.colors
    val small = FotTheme.tokens.type.caption
    val resolver = LocalContext.current.contentResolver
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) runAction { controller.importKnowledgePack { resolver.openInputStream(uri) } }
    }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Knowledge", subtitle = "Search runs on this device. It ranks entries; a score is not a probability.") {
        Column(Modifier.fillMaxWidth().testTag("knowledge_panel")) {
            FotTextField(controller.knowledgeText, { controller.knowledgeText = it.take(200) }, "Search knowledge", testTag = "knowledge_search_input")
            V4FilterRow(listOf("ALL") + KnowledgeSubject.entries.map { it.name }, controller.knowledgeSubject, "knowledge_subject") { controller.knowledgeSubject = it }
            QuantActionButton("Search", "knowledge_search", runAction) { controller.searchKnowledge() }
            controller.knowledgeResult?.let { result ->
                val left = result.hidden.entries.joinToString { "${it.value} ${it.key}" }
                Text("${result.matching} found" + if (left.isEmpty()) "" else " · left out: $left", style = small, color = colors.textSecondary, modifier = Modifier.testTag("knowledge_count"))
                result.hits.forEachIndexed { i, hit ->
                    Column(Modifier.fillMaxWidth().padding(vertical = FotTheme.tokens.space.space2).testTag("knowledge_hit_$i")) {
                        Text(hit.title, style = FotTheme.tokens.type.bodyDense, color = colors.textPrimary)
                        Text("${hit.origin.label} · ${hit.subject.label} · ${hit.evidence} · known from ${KnowledgePack.day(hit.availableFromMs)}" +
                            if (hit.repeats > 0) " · repeated ${hit.repeats}×" else "", style = small, color = colors.textSecondary)
                        Text(hit.text, style = small, color = colors.textPrimary)
                        if (hit.limits.isNotBlank()) Text("Limits: ${hit.limits}", style = small, color = colors.textSecondary)
                        hit.warnings.forEach { Text(it, style = small, color = colors.warning) }
                        if (hit.contradictedBy.isNotEmpty()) Text("Opposite: ${hit.contradictedBy.joinToString()}", style = small, color = colors.warning)
                        hit.ownResults.forEach { Text("Own result: $it", style = small, color = colors.textPrimary) }
                        if (hit.sources.isNotEmpty()) Text("Source: ${hit.sources.joinToString("; ").take(400)}", style = small, color = colors.textMuted)
                        Text(hit.ref, style = small, color = colors.textMuted)
                    }
                }
            }
            val packs = remember(controller.revision) { controller.p23Facade.knowledgePacks.active() }
            packs.forEach { pack ->
                val own = pack.id == controller.p23Facade.knowledgePacks.builtIn.id
                var confirm by remember(pack.id, pack.version) { mutableStateOf(false) }
                Text("${pack.title} · version ${pack.version} · ${pack.items.size} entries · ${pack.publisher} · ${pack.licence}", style = small, color = colors.textSecondary,
                    modifier = Modifier.padding(top = FotTheme.tokens.space.space2).testTag("knowledge_pack_${pack.id}"))
                if (!own && !confirm) FotButton("Remove", onClick = { confirm = true }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "knowledge_remove_${pack.id}")
                if (!own && confirm) QuantActionButton("Remove '${pack.title}' from this device", "knowledge_remove_confirm_${pack.id}", runAction) { controller.removeKnowledgePack(pack.id) }
            }
            controller.p23Facade.knowledgePacks.problems.forEach { Text(it, style = small, color = colors.warning) }
            FotButton("Import a knowledge pack", onClick = { open.launch(arrayOf("application/json", "text/*", "application/octet-stream")) },
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "knowledge_import")
            Text("The text of an imported pack is never sent to an AI provider.", style = small, color = colors.textMuted)
        }
    }
}
