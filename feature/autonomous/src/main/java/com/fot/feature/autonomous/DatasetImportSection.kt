package com.fot.feature.autonomous

import com.fot.core.designsystem.components.FotBulletList
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotPanelSection
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult

/**
 * Minimal V5 H01 import entry: pick a CSV with the system file picker, state its licence and
 * whether it is synthetic (both required, no default), then import into the dataset catalog. The
 * full catalog workspace is W01.
 */
@Composable
internal fun DatasetImportSection(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    val colors = FotTheme.tokens.colors
    val context = LocalContext.current
    var licence by remember { mutableStateOf<DatasetLicence?>(null) }
    var synthetic by remember { mutableStateOf<Boolean?>(null) }
    var eventLevel by remember { mutableStateOf(false) }
    var timeframe by remember { mutableStateOf(controller.activeSeries().timeframe) }
    var instrument by remember { mutableStateOf(controller.activeSeries().symbol) }
    var importing by remember { mutableStateOf(false) }
    val result = controller.lastDatasetImport
    LaunchedEffect(result) { importing = false }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val chosenLicence = licence
        val chosenSynthetic = synthetic
        if (uri == null || chosenLicence == null || chosenSynthetic == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        val size = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
        }.getOrNull()
        val request = CsvImportRequest(
            instrument = instrument.trim().uppercase(),
            assetClass = if (instrument.contains("BTC", true) || instrument.contains("ETH", true)) AssetClass.CRYPTO else AssetClass.FX,
            venue = "file",
            source = "file-import:${uri.lastPathSegment?.take(80) ?: "document"}",
            licence = chosenLicence,
            timeframe = if (eventLevel) null else timeframe,
            volumeSemantics = if (chosenSynthetic) DatasetVolumeSemantics.SYNTHETIC else DatasetVolumeSemantics.UNKNOWN,
            isSynthetic = chosenSynthetic,
        )
        importing = true
        runAction { controller.importDataset({ resolver.openInputStream(uri) }, size, request) }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Historical datasets (file import)",
        subtitle = "Import a CSV into an immutable, fingerprinted dataset with a licence record and a quality report. Rows are never dropped silently; rejected rows are counted and listed.",) {
        Column(modifier = Modifier.fillMaxWidth().testTag("dataset_import"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Licence (required)", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            QuantActionRow {
                DatasetLicence.entries.forEach { l ->
                    FotFilterChip(text = l.label, selected = licence == l, onClick = { licence = l }, testTag = "dataset_licence_${l.name}")
                }
            }
            Text("Data kind (required)", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            QuantActionRow {
                FotFilterChip(text = "Historical market data", selected = synthetic == false, onClick = { synthetic = false }, testTag = "dataset_kind_market")
                FotFilterChip(text = "Synthetic test data", selected = synthetic == true, onClick = { synthetic = true }, testTag = "dataset_kind_synthetic")
            }
            Text("Resolution", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            QuantActionRow {
                Timeframe.entries.forEach { tf ->
                    FotFilterChip(text = tf.label, selected = !eventLevel && timeframe == tf, onClick = { eventLevel = false; timeframe = tf }, testTag = "dataset_tf_${tf.name}")
                }
                FotFilterChip(text = "Quotes or trades", selected = eventLevel, onClick = { eventLevel = true }, testTag = "dataset_tf_event")
            }
            FotTextField(value = instrument, onValueChange = { instrument = it.take(24) }, label = "Instrument", modifier = Modifier.fillMaxWidth().testTag("dataset_instrument"))
            val ready = licence != null && synthetic != null && instrument.isNotBlank() && !importing
            FotButton(
                text = "Choose CSV file",
                onClick = { launcher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/octet-stream")) },
                enabled = ready,
                size = FotButtonSize.SMALL,
                testTag = "dataset_choose_file",
            )
            if (!ready && !importing) Text("Choose a licence and a data kind first.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            if (importing) FotInlineLoading("Importing and checking quality…")
            when (result) {
                null -> Unit
                is ImportResult.Rejected -> FotNoticeStrip(
                    text = "Import rejected (${result.code}): ${result.message}" + if (result.rowErrors.isNotEmpty()) " First row error: line ${result.rowErrors.first().line} ${result.rowErrors.first().code}." else "",
                    tone = FotTone.DANGER,
                    modifier = Modifier.testTag("dataset_import_rejected"),
                )
                is ImportResult.Success -> {
                    val m = result.manifest
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("dataset_import_success")) {
                        if (result.deduplicated) FotKeyValueRow("Status", "Already in catalog (same content)") else FotKeyValueRow("Status", "Imported")
                        FotKeyValueRow("Dataset", m.datasetId)
                        FotKeyValueRow("Instrument / resolution", "${m.instrument} · ${m.resolution.label}")
                        FotKeyValueRow("Records / rejected", "${m.recordCount} / ${m.rejectedRowCount}")
                        FotKeyValueRow("Quality", m.qualityReport.quality.label)
                        FotKeyValueRow("Volume", m.volumeSemantics.label)
                        FotKeyValueRow("Synthetic", if (m.isSynthetic) "Yes" else "No")
                        FotKeyValueRow("Licence", m.licence.label)
                        m.licenceWarning?.let { FotNoticeStrip(text = it, tone = FotTone.WARNING, modifier = Modifier.testTag("dataset_licence_warning")) }
                        if (m.qualityReport.issues.isNotEmpty()) FotBulletList(m.qualityReport.issues.take(6), color = colors.warning)
                    }
                }
            }
        }
    }
}
