package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.storage.filesBelow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What one part of the app keeps on this phone. */
internal class StoredPart(val label: String, val bytes: Long) {
    companion object {
        private val PARTS = listOf("Datasets" to listOf("datasets"), "Bid and ask of ticks" to listOf("quotes"), "Files of downloads and imports" to listOf("archive-download", "dataset-import"),
            "Research, desk and conversations" to listOf("p2.2"))

        private fun size(f: File): Long = f.filesBelow().sumOf(File::length)

        /** The parts of [folder]. What is not named is in the last one, so the sum is everything. */
        fun of(folder: File): List<StoredPart> {
            val sizes = folder.listFiles().orEmpty().associate { it.name to size(it) }
            val named = PARTS.map { (label, names) -> StoredPart(label, names.sumOf { sizes[it] ?: 0L }) }
            return (named + StoredPart("Templates, drawings and the rest", sizes.values.sum() - named.sumOf { it.bytes })).filter { it.bytes > 0 }
        }
    }
}

/** What FOT keeps on this phone, and how the owner deletes it. */
@Composable
internal fun StorageSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    var changes by remember { mutableIntStateOf(0) }
    val phone = PhoneModels.of(LocalContext.current)
    val parts by produceState<List<StoredPart>?>(null, controller.revision, changes, phone.file) { value = withContext(Dispatchers.IO) { controller.storedParts() + listOfNotNull(phone.bytes().takeIf { it > 0 }?.let { StoredPart("AI model of this phone", it) }) } }
    val lists by produceState(0 to 0L, controller.revision, changes) { value = withContext(Dispatchers.IO) { controller.finishedLists() } }
    var sure by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var freed by remember { mutableStateOf<Long?>(null) }
    FotPanelSection(style = FotPanelStyle.CARD, title = "What FOT keeps on this phone", testTag = "stored_parts") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            if (parts == null) FotText("Reading what is stored.", style = t.type.caption, color = t.colors.textSecondary)
            parts?.forEach { FotKeyValueRow(it.label, storageSize(it.bytes)) }
            if (lists.first > 0) {
                if (sure) FotNotice("The lists of all strategies that these missions tried are deleted for good. The missions and their results stay, because later research must know which bars were already tested.", tone = t.colors.warning)
                FotButton(if (sure) "Yes, delete ${storageSize(lists.second)}" else "Delete the lists of ${lists.first} finished missions (${storageSize(lists.second)})", { if (sure) deleting = true else sure = true }, enabled = !deleting,
                    variant = if (sure) FotButtonVariant.DESTRUCTIVE else FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "delete_lists")
            }
            freed?.let { FotText("${storageSize(it)} were freed.", style = t.type.caption, color = t.colors.textSecondary, modifier = Modifier.testTag("lists_freed")) }
        }
    }
    if (deleting) LaunchedEffect(Unit) {
        freed = withContext(Dispatchers.IO) { controller.deleteFinishedLists() }
        deleting = false; sure = false; changes++
    }
    EraseSection(controller)
}

/** Deletes everything. The owner has to write the word, so that it cannot happen by a slip of the finger. */
@Composable
private fun EraseSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    var open by remember { mutableStateOf(false) }
    var word by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Delete everything", testTag = "erase",
        subtitle = "All data of FOT on this phone: markets, research, drawings, conversations, settings and saved keys.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            if (!open) FotButton("Delete everything of FOT", { open = true }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "erase_open")
            else {
                FotNotice("This cannot be undone. A backup that you saved outside of FOT stays where it is. The app closes at the end.", tone = t.colors.negative)
                FotTextField(word, { word = it.take(20); failed = false }, "Write $WORD to go on", testTag = "erase_word")
                QuantActionRow {
                    FotButton("Keep my data", { open = false; word = "" }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "erase_keep")
                    FotButton("Delete it all", { failed = !controller.eraseEverything() }, enabled = word.trim() == WORD, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, testTag = "erase_now")
                }
                if (failed) FotNotice("Android did not delete the data. It can be deleted in the settings of the phone, under Apps, FOT, Storage.", tone = t.colors.warning, testTag = "erase_failed")
            }
        }
    }
}

private const val WORD = "DELETE"
