package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotEmptyState
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.theme.currentFotWindowClass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme

/**
 * One row of the V5 H02 dataset picker: the shared chart series, the seeded synthetic demo, a catalog
 * dataset, or a quarantined dataset (shown, never selectable).
 */
data class DatasetChoice(
    val key: String,
    val name: String,
    val instrument: String,
    val resolution: String,
    val range: String,
    val licence: String,
    val isSynthetic: Boolean,
    /** What selecting this row picks; null on the chart row means "the shared chart series". */
    val source: DatasetSource?,
    /** Why this row cannot be used for research; null when it can. */
    val unavailableReason: String? = null,
    val quarantined: Boolean = false,
    /** Catalog dataset ID, shown under the name; null for the chart series and the synthetic demo. */
    val datasetId: String? = null,
) {
    val selectable: Boolean get() = unavailableReason == null

    companion object {
        const val CHART_KEY = "chart"
        const val SYNTHETIC_KEY = "synthetic-demo"

        /** Shown when the selected catalog dataset is no longer in the catalog. */
        fun missing(source: DatasetSource?): DatasetChoice = DatasetChoice(
            key = "missing",
            name = "Dataset no longer available",
            datasetId = (source as? DatasetSource.Catalog)?.datasetId,
            instrument = "—",
            resolution = "—",
            range = "—",
            licence = DatasetProvenance.LICENCE_UNKNOWN,
            isSynthetic = false,
            source = source,
            unavailableReason = "No longer in the catalog. A run reports the dataset as unavailable; nothing falls back to synthetic data.",
        )
    }
}

private fun licenceTone(licence: String): FotTone = when (licence) {
    DatasetProvenance.LICENCE_UNKNOWN -> FotTone.WARNING
    DatasetProvenance.LICENCE_SYNTHETIC -> FotTone.INFO
    else -> FotTone.NEUTRAL
}

/** Licence, SYNTHETIC and quarantine badges for one dataset. */
@Composable
internal fun DatasetBadges(licence: String, isSynthetic: Boolean, quarantined: Boolean = false) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        FotBadge(text = "Licence $licence", tone = licenceTone(licence), semanticLabel = "Licence $licence")
        if (isSynthetic) FotBadge(text = "SYNTHETIC", tone = FotTone.INFO, semanticLabel = "Synthetic data, never live")
        if (quarantined) FotBadge(text = "QUARANTINED", tone = FotTone.DANGER, semanticLabel = "Quarantined dataset")
    }
}

@Composable
private fun DatasetSummary(choice: DatasetChoice) {
    val colors = FotTheme.tokens.colors
    Text(choice.name, color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
    choice.datasetId?.let { Text(it, color = colors.textMuted, style = FotTheme.tokens.type.caption) }
    Text(
        "${choice.instrument} · ${choice.resolution} · ${choice.range}",
        style = FotTheme.tokens.type.caption,
        color = colors.textSecondary,
    )
    DatasetBadges(choice.licence, choice.isSynthetic, choice.quarantined)
    choice.unavailableReason?.let { Text(it, color = colors.warning, style = FotTheme.tokens.type.caption) }
}

/**
 * The single dataset control shared by Backtest Lab, walk-forward and dataset replay. It shows the
 * current dataset's name, instrument, resolution, range and badges; "Change dataset" opens the list
 * as a bottom sheet on Compact widths and inline otherwise.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DatasetPicker(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val choices = controller.datasetChoices()
    val current = controller.selectedDatasetChoice(choices)
    val compact = currentFotWindowClass().isCompact
    var open by remember { mutableStateOf(false) }
    val onPick: (DatasetChoice) -> Unit = { choice ->
        open = false
        runAction { controller.selectDataset(choice.source) }
    }

    Column(modifier = Modifier.fillMaxWidth().testTag("dataset_picker"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("Research dataset (Backtest Lab, walk-forward and replay)", color = FotTheme.tokens.colors.textSecondary, style = FotTheme.tokens.type.caption)
        DatasetSummary(current)
        FotButton(
            text = if (open && !compact) "Close dataset list" else "Change dataset",
            onClick = { open = !open },
            variant = FotButtonVariant.SECONDARY,
            size = FotButtonSize.SMALL,
            testTag = "dataset_picker_open",
        )
        (current.source as? DatasetSource.Catalog)?.takeIf { current.unavailableReason == null }?.let { source ->
            QuantActionButton("Show on the chart", "dataset_show_on_chart", runAction) { controller.showDatasetOnChart(source.datasetId) }
        }
        if (open && !compact) {
            DatasetChoiceList(choices, current.key, onPick)
        }
    }
    if (open && compact) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { open = false },
            sheetState = sheetState,
            containerColor = FotTheme.tokens.colors.surfaceRaised,
            contentColor = FotTheme.tokens.colors.textPrimary,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Choose a research dataset", color = FotTheme.tokens.colors.accent, style = MaterialTheme.typography.labelSmall)
                DatasetChoiceList(choices, current.key, onPick)
            }
        }
    }
}

/** The list body used both inline and inside the Compact bottom sheet. */
@Composable
fun DatasetChoiceList(choices: List<DatasetChoice>, selectedKey: String, onPick: (DatasetChoice) -> Unit) {
    val colors = FotTheme.tokens.colors
    Column(modifier = Modifier.fillMaxWidth().testTag("dataset_choice_list"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val catalogRows = choices.count { it.key != DatasetChoice.CHART_KEY && it.key != DatasetChoice.SYNTHETIC_KEY }
        choices.forEach { choice -> DatasetChoiceRow(choice, selected = choice.key == selectedKey, onPick = onPick) }
        if (catalogRows == 0) {
            Text(
                "The catalog is empty. Import a CSV in Research & Data to research on historical data.",
                color = colors.textMuted,
                style = FotTheme.tokens.type.caption,
                modifier = Modifier.testTag("dataset_catalog_empty"),
            )
        }
    }
}

@Composable
private fun DatasetChoiceRow(choice: DatasetChoice, selected: Boolean, onPick: (DatasetChoice) -> Unit) {
    val colors = FotTheme.tokens.colors
    val content: @Composable ColumnScope.() -> Unit = {
        if (selected) Text("SELECTED", color = colors.accent, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
        DatasetSummary(choice)
    }
    val tag = "dataset_choice_${choice.key}"
    val label = "${choice.name}, ${choice.instrument} ${choice.resolution}, licence ${choice.licence}" +
        (if (choice.isSynthetic) ", synthetic" else "") + (if (choice.quarantined) ", quarantined" else "")
    if (choice.selectable) {
        Surface(
            onClick = { onPick(choice) },
            color = if (selected) colors.surfaceOverlay else colors.surface,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = label },
        ) {
            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
        }
    } else {
        Surface(
            color = colors.surface,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = "$label, not available" },
        ) {
            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
        }
    }
}

/** Report header line for dataset provenance (name, ID, licence, fingerprint prefix, SYNTHETIC). */
@Composable
fun ProvenanceHeader(provenance: DatasetProvenance?) {
    if (provenance == null) return
    Column(modifier = Modifier.fillMaxWidth().testTag("report_provenance"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FotKeyValueRow("Dataset", provenance.name)
        FotKeyValueRow("Dataset ID", provenance.datasetId)
        FotKeyValueRow("Fingerprint", "v${provenance.fingerprintVersion} · ${provenance.fingerprintPrefix}")
        DatasetBadges(provenance.licence, provenance.isSynthetic)
    }
}

/**
 * Bar-by-bar replay of the selected dataset (V5 H02). Each step re-evaluates only the prefix up to the
 * current bar through the shared kernel, so no future bar is ever read.
 */
@Composable
internal fun DatasetReplaySection(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    controller.revision
    val colors = FotTheme.tokens.colors
    val snap = controller.datasetReplaySnapshot
    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Dataset Replay",
        subtitle = "Steps through the selected research dataset with the Base trend strategy. Only bars up to the current one are evaluated.",) {
        QuantActionRow {
            if (snap == null) {
                QuantActionButton("Open replay", "dataset_replay_open", runAction, FotButtonVariant.PRIMARY) { controller.openDatasetReplay() }
            } else {
                QuantActionButton("Back 10", "dataset_replay_back", runAction) { controller.stepDatasetReplay(-10) }
                QuantActionButton("Step 1", "dataset_replay_step", runAction) { controller.stepDatasetReplay(1) }
                QuantActionButton("Forward 10", "dataset_replay_forward", runAction) { controller.stepDatasetReplay(10) }
                QuantActionButton("Close replay", "dataset_replay_close", runAction) { controller.closeDatasetReplay() }
            }
        }
        if (snap == null) {
            FotEmptyState(null, "No dataset replay open. Choose a dataset above, then open the replay.", compact = true)
        } else {
            Column(modifier = Modifier.fillMaxWidth().testTag("dataset_replay_state"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ProvenanceHeader(controller.datasetReplay?.provenance)
                FotKeyValueRow("Bar", "${snap.currentIndex + 1} of ${snap.totalBars}")
                FotKeyValueRow("Status", snap.status.name, valueColor = if (snap.status.name == "OK") null else colors.negative)
                FotKeyValueRow("Signal at this bar", signalLabel(snap.signalAtCurrentBar))
                FotKeyValueRow("Closed simulated trades", snap.trades.size.toString())
                FotKeyValueRow("Open simulated position", snap.openPosition?.let { "${it.direction} from bar ${it.entryIndex + 1}" } ?: "none")
                FotKeyValueRow("Equity (simulated)", fmt(snap.currentEquity))
                snap.errors.firstOrNull()?.let { Text(it, color = colors.negative, style = FotTheme.tokens.type.caption) }
            }
        }
    }
}

private fun signalLabel(signal: com.fot.core.autonomous.execution.StrategySignal?): String = when {
    signal == null -> "none"
    signal.longEntry -> "long entry"
    signal.shortEntry -> "short entry"
    signal.exitLong || signal.exitShort -> "exit"
    signal.invalidationLong || signal.invalidationShort -> "invalidation"
    else -> "none"
}
