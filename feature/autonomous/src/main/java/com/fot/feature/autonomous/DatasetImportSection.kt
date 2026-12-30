package com.fot.feature.autonomous

import androidx.compose.runtime.saveable.rememberSaveable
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
import com.fot.core.model.InstrumentClassifier
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.CorporateActionAdjustment
import com.fot.core.p23.marketdata.catalog.CsvImportRequest
import com.fot.core.p23.marketdata.catalog.DatasetLicence
import com.fot.core.p23.marketdata.catalog.DatasetVolumeSemantics
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.InstrumentType
import com.fot.core.p23.marketdata.quotes.QuoteSave

/**
 * Builds the import request from the screen fields. Instrument is trimmed and uppercased, a blank
 * source revision becomes null, and the declared instrument type, asset class and volume meaning are
 * passed as chosen. Without a chosen asset class the symbol is classified; an unrecognised symbol
 * stays UNKNOWN and the screen asks for it. The semantics guard in the importer rejects conflicting
 * metadata.
 */
internal fun buildDatasetImportRequest(
    instrument: String,
    venue: String,
    source: String,
    licence: DatasetLicence,
    isSynthetic: Boolean,
    eventLevel: Boolean,
    timeframe: Timeframe,
    instrumentType: InstrumentType,
    sourceRevision: String,
    corporateActionAdjustment: CorporateActionAdjustment = CorporateActionAdjustment.UNKNOWN,
    assetClass: AssetClass? = null,
    volumeSemantics: DatasetVolumeSemantics = DatasetVolumeSemantics.UNKNOWN,
): CsvImportRequest {
    val symbol = instrument.trim().uppercase()
    val revision = sourceRevision.trim()
    return CsvImportRequest(
        instrument = symbol,
        assetClass = assetClass ?: detectAssetClass(symbol, instrumentType),
        venue = venue.trim(),
        source = source,
        licence = licence,
        timeframe = if (eventLevel) null else timeframe,
        volumeSemantics = if (isSynthetic) DatasetVolumeSemantics.SYNTHETIC else volumeSemantics,
        isSynthetic = isSynthetic,
        instrumentType = instrumentType,
        sourceRevision = revision.ifEmpty { null },
        corporateActionAdjustment = corporateActionAdjustment,
    )
}

/** The asset class the declared [instrumentType] or the [symbol] states; UNKNOWN when neither does. */
internal fun detectAssetClass(symbol: String, instrumentType: InstrumentType): AssetClass = when (instrumentType) {
    InstrumentType.EQUITY -> AssetClass.EQUITY
    InstrumentType.INDEX -> AssetClass.INDEX
    else -> InstrumentClassifier.classify(symbol, futures = instrumentType == InstrumentType.FUTURES)
}

/**
 * V5 H01 import entry: pick a CSV, a Parquet file or a ZIP with the system file picker, state its licence and
 * whether it is synthetic (both required, no default), then import into the dataset catalog. The
 * full catalog workspace is W01.
 */
@Composable
internal fun DatasetImportSection(controller: AutonomousController, runAction: (() -> Unit) -> Unit, dukascopy: Boolean = false) {
    val colors = FotTheme.tokens.colors
    val context = LocalContext.current
    var licence by remember { mutableStateOf<DatasetLicence?>(null) }
    var synthetic by remember { mutableStateOf<Boolean?>(null) }
    var eventLevel by remember { mutableStateOf(false) }
    var timeframe by remember { mutableStateOf(controller.activeSeries().timeframe) }
    var instrument by remember { mutableStateOf(if (dukascopy) "XAUUSD" else controller.activeSeries().symbol) }
    var venue by rememberSaveable { mutableStateOf(if (dukascopy) "Dukascopy" else "file") }
    var instrumentType by remember { mutableStateOf(InstrumentType.UNKNOWN) }
    var corporateActionAdjustment by remember { mutableStateOf(CorporateActionAdjustment.UNKNOWN) }
    var sourceRevision by rememberSaveable { mutableStateOf("") }
    var chosenAssetClass by remember { mutableStateOf<AssetClass?>(null) }
    var volumeSemantics by remember { mutableStateOf(if (dukascopy) DatasetVolumeSemantics.QUOTED else DatasetVolumeSemantics.UNKNOWN) }
    val assetClass = chosenAssetClass ?: detectAssetClass(instrument, instrumentType)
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
        val request = buildDatasetImportRequest(
            instrument = instrument,
            venue = venue,
            source = "file-import:${uri.lastPathSegment?.take(80) ?: "document"}",
            licence = chosenLicence,
            isSynthetic = chosenSynthetic,
            eventLevel = eventLevel,
            timeframe = timeframe,
            instrumentType = instrumentType,
            sourceRevision = sourceRevision,
            corporateActionAdjustment = corporateActionAdjustment,
            assetClass = assetClass,
            volumeSemantics = volumeSemantics,
        )
        importing = true
        runAction { controller.importDataset({ resolver.openInputStream(uri) }, size, request) }
    }

    FotPanelSection( style = FotPanelStyle.CARD,
        title = "Historical datasets (file import)",
        subtitle = "Choose CSV, Parquet or ZIP. For Dukascopy BI5, keep the ZIP folders, for example XAUUSD/2024/00/31_ticks.bi5 (daily) or XAUUSD/2024/00/31/00h_ticks.bi5 (hourly). Month 00 is January. Check the symbol and select the bar interval.",) {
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
            Text("Instrument type", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            QuantActionRow {
                InstrumentType.entries.forEach { t ->
                    FotFilterChip(text = t.label, selected = instrumentType == t, onClick = { instrumentType = t }, testTag = "dataset_type_${t.name}")
                }
            }
            if (instrumentType == InstrumentType.FUTURES) Text("Futures: declare the exchange venue (for a futures-exchange venue the guard requires FUTURES) and bar data for a contract, not spot. Exchange volume is allowed only for futures.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            Text("Corporate-action adjustment", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            QuantActionRow {
                CorporateActionAdjustment.entries.forEach { a ->
                    FotFilterChip(text = a.label, selected = corporateActionAdjustment == a, onClick = { corporateActionAdjustment = a }, testTag = "dataset_corporate_action_${a.name}")
                }
            }
            if (corporateActionAdjustment == CorporateActionAdjustment.UNKNOWN && instrumentType == InstrumentType.EQUITY) Text("Equity data must state Adjusted prices or Unadjusted prices. The import is blocked until one is chosen.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            Text("Asset class", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
            QuantActionRow {
                AssetClass.entries.filter { it != AssetClass.UNKNOWN }.forEach { a ->
                    FotFilterChip(text = a.label, selected = assetClass == a, onClick = { chosenAssetClass = a }, testTag = "dataset_asset_${a.name}")
                }
            }
            if (synthetic != true) {
                Text("Meaning of the volume column", color = colors.textSecondary, style = FotTheme.tokens.type.caption)
                QuantActionRow {
                    DatasetVolumeSemantics.entries.filter { it != DatasetVolumeSemantics.SYNTHETIC }.forEach { v ->
                        FotFilterChip(text = v.label, selected = volumeSemantics == v, onClick = { volumeSemantics = v }, testTag = "dataset_volume_${v.name}")
                    }
                }
            }
            FotTextField(value = instrument, onValueChange = { instrument = it.take(24); chosenAssetClass = null }, label = "Instrument", modifier = Modifier.fillMaxWidth().testTag("dataset_instrument"))
            FotTextField(value = venue, onValueChange = { venue = it.take(40) }, label = "Venue", modifier = Modifier.fillMaxWidth().testTag("dataset_venue"))
            FotTextField(value = sourceRevision, onValueChange = { sourceRevision = it.take(128) }, label = "Source revision (optional)", modifier = Modifier.fillMaxWidth().testTag("dataset_source_revision"))
            val realTreatment = corporateActionAdjustment == CorporateActionAdjustment.ADJUSTED || corporateActionAdjustment == CorporateActionAdjustment.UNADJUSTED
            val adjustmentOk = when {
                synthetic == true -> !realTreatment
                synthetic == false && instrumentType == InstrumentType.EQUITY -> realTreatment
                else -> true
            }
            val ready = licence != null && synthetic != null && instrument.isNotBlank() && venue.isNotBlank() && assetClass != AssetClass.UNKNOWN && adjustmentOk && !importing
            FotButton(
                text = "Choose file",
                onClick = { launcher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/zip", "application/x-zip-compressed", "application/vnd.apache.parquet", "application/x-parquet", "application/octet-stream")) },
                enabled = ready,
                size = FotButtonSize.SMALL,
                testTag = "dataset_choose_file",
            )
            if (!ready && !importing) Text(
                when {
                    synthetic == true && !adjustmentOk -> "Synthetic data has no corporate actions: choose Not applicable or Adjustment status unknown."
                    synthetic == false && instrumentType == InstrumentType.EQUITY && !adjustmentOk -> "Equity imports must state Adjusted prices or Unadjusted prices for corporate actions."
                    assetClass == AssetClass.UNKNOWN && instrument.isNotBlank() -> "This symbol is not recognised. Choose its asset class."
                    else -> "Enter an instrument and a venue, and choose a licence and a data kind first."
                },
                color = colors.textMuted,
                style = FotTheme.tokens.type.caption,
            )
            if (importing) FotInlineLoading("Importing and checking quality…")
            controller.lastQuotes?.let { q ->
                FotNoticeStrip(
                    text = when (q) {
                        is QuoteSave.Saved -> "Bid and ask are kept: ${q.manifest.quotes} quotes of ${q.manifest.chunks.size} days for ${q.manifest.instrument}. New days: ${q.newDays}."
                        is QuoteSave.Refused -> "Bid and ask were not kept: ${q.message}"
                    },
                    tone = if (q is QuoteSave.Saved) FotTone.INFO else FotTone.WARNING,
                    modifier = Modifier.testTag("dataset_import_quotes"),
                )
            }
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
                        if (result.provenanceDifferences.isNotEmpty()) FotNoticeStrip(
                            text = "The catalog keeps the first import. This file states differently: " + result.provenanceDifferences.joinToString("; ") { "${it.field} (${it.offered}, stored ${it.stored})" } + ".",
                            tone = FotTone.WARNING,
                            modifier = Modifier.testTag("dataset_provenance_differs"),
                        )
                        FotKeyValueRow("Dataset", m.datasetId)
                        FotKeyValueRow("Instrument / resolution", "${m.instrument} · ${m.resolution.label}")
                        FotKeyValueRow("Asset class / type / venue", "${m.assetClass.label} · ${m.instrumentType.label} · ${m.venue}")
                        m.sourceRevision?.let { FotKeyValueRow("Source revision", it) }
                        if (m.corporateActionAdjustment != CorporateActionAdjustment.UNKNOWN) FotKeyValueRow("Corporate actions", m.corporateActionAdjustment.label)
                        FotKeyValueRow("Records / rejected", "${m.recordCount} / ${m.rejectedRowCount}")
                        FotKeyValueRow("Quality", m.qualityReport.quality.label)
                        FotKeyValueRow("Volume", m.volumeSemantics.label)
                        m.spreadStep?.let { FotKeyValueRow("Average spread", java.math.BigDecimal.valueOf(it).round(java.math.MathContext(4)).toPlainString()) }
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
