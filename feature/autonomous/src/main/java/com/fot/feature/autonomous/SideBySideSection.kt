package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotDropdown
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.catalog.SideBySide
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Makes one dataset of two, so that a mission can test rules that compare two markets, such as SMT divergence. */
@Composable
internal fun SideBySideSection(controller: AutonomousController, runAction: (() -> Unit) -> Unit) {
    val t = FotTheme.tokens
    val catalog = controller.datasetCatalog ?: return
    val all by produceState<List<DatasetManifest>?>(null, controller.lastDatasetImport, controller.lastSideBySide, controller.revision) {
        value = withContext(Dispatchers.IO) { catalog.list().filter { it.resolution.timeframe != null && it.other == null } }
    }
    var firstId by rememberSaveable { mutableStateOf("") }
    var otherId by rememberSaveable { mutableStateOf("") }
    val list = all.orEmpty()
    val first = list.firstOrNull { it.datasetId == firstId }
    // The second list has only what fits, except for a reason that the owner should read.
    val partners = first?.let { f -> list.filter { it.resolution.timeframe == f.resolution.timeframe && it.instrument != f.instrument } }.orEmpty()
    val other = partners.firstOrNull { it.datasetId == otherId }
    val problem = if (first != null && other != null) SideBySide(catalog).refuses(first, other) else null
    FotPanelSection(style = FotPanelStyle.CARD, title = "Two markets side by side", subtitle = "A rule can then compare them, for example a new low that the other market does not make (SMT).", testTag = "side_by_side") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            if (list.map { it.instrument }.distinct().size < 2) FotText(if (all == null) "Reading what is stored." else "Import bars of two markets first.", style = t.type.caption, color = t.colors.textSecondary)
            else {
                FotDropdown("Market to trade", first?.let(::name) ?: "Choose", list.map(::name), { firstId = list[it].datasetId; otherId = "" }, testTag = "side_first")
                FotDropdown("Market beside it", other?.let(::name) ?: "Choose", partners.map(::name), { otherId = partners[it].datasetId }, enabled = partners.isNotEmpty(), testTag = "side_other")
                if (first != null && partners.isEmpty()) FotText("There are no ${first.resolution.label} bars of another market.", style = t.type.caption, color = t.colors.textSecondary)
                problem?.let { FotNotice(it, tone = t.colors.warning, testTag = "side_problem") }
                FotButton(if (controller.sideBySideRunning) "Working…" else "Put side by side", onClick = { runAction { controller.putSideBySide(first!!.datasetId, other!!.datasetId) } },
                    enabled = first != null && other != null && problem == null && !controller.sideBySideRunning, size = FotButtonSize.SMALL, testTag = "side_make")
            }
            when (val r = controller.lastSideBySide) {
                null -> Unit
                is ImportResult.Rejected -> FotNotice(r.message, tone = t.colors.warning, testTag = "side_result")
                is ImportResult.Success -> {
                    val m = r.manifest
                    val o = m.other!!
                    FotNotice((if (r.deduplicated) "This dataset exists already" else "Saved") + ": ${m.recordCount} bars of ${m.instrument} ${m.resolution.label}, ${o.bars} of them with a bar of ${o.instrument}. Choose it in a mission.", tone = t.colors.textSecondary, testTag = "side_result")
                }
            }
        }
    }
}

private fun name(m: DatasetManifest) = "${m.instrument} ${m.resolution.label}, ${m.source}, ${MissionSource.day(m.timeRangeUtc.firstEventMs)} to ${MissionSource.day(m.timeRangeUtc.lastEventMs)}"
