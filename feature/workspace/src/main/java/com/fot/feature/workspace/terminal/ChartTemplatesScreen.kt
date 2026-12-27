package com.fot.feature.workspace.terminal

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.engine.IndicatorDisplayConfig
import com.fot.core.charts.engine.PriceScale
import com.fot.core.charts.template.ChartLayers
import com.fot.core.charts.template.ChartTemplate
import com.fot.core.charts.template.ChartTemplateDefaults
import com.fot.core.charts.template.ChartVisualSettings
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.charts.template.WorkspaceLayoutSettings
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotSectionHeader
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Timeframe

/**
 * Full chart template manager: create, edit, duplicate, rename, delete with confirmation, set
 * default, export/import with validation, restore defaults and schema migration. Templates are
 * persisted by [com.fot.core.charts.template.ChartTemplateRepository]; built-in examples stay
 * editable and user templates are never overwritten by upgrades.
 */
@Composable
fun ChartTemplatesScreen(
    controller: TerminalController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FotTheme.tokens.colors
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    var editingTemplate by remember { mutableStateOf<ChartTemplate?>(null) }
    var editingIsNew by remember { mutableStateOf(false) }
    var renameId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var exportJson by remember { mutableStateOf<String?>(null) }
    var importText by remember { mutableStateOf("") }
    var showImport by remember { mutableStateOf(false) }
    var createCounter by remember { mutableStateOf(0) }

    fun report(outcome: TemplateOutcome<*>, okMessage: String) {
        when (outcome) {
            is TemplateOutcome.Ok -> {
                message = okMessage
                messageIsError = false
            }
            is TemplateOutcome.Error -> {
                message = "${outcome.code}: ${outcome.message}"
                messageIsError = true
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(10.dp)
            .testTag("chart_templates_screen"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FotButton(text = "Back", onClick = onBack, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "templates_back")
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Chart Templates", color = colors.textPrimary, style = FotTheme.tokens.type.title, fontWeight = FontWeight.Bold)
                Text("Built-in editable examples, user templates and schema v${ChartTemplateDefaults.CURRENT_SCHEMA_VERSION} migration.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
            }
            FotButton(
                text = "New from current chart",
                onClick = {
                    val current = controller.templateById(controller.state.templateId)
                    createCounter += 1
                    val id = "user.my_template_$createCounter"
                    val base = ChartTemplateDefaults.captureFromState(
                        id = id,
                        name = "My template $createCounter",
                        description = "Created from the current chart configuration.",
                        state = controller.state,
                        layers = controller.layers,
                        workspace = controller.workspace.copy(mode = controller.state.mode),
                        visual = controller.visual,
                        nowMs = SyntheticFixtures.AS_OF_EPOCH_MS,
                    )
                    editingTemplate = base.copy(createdAtEpochMs = 0L)
                    editingIsNew = true
                },
                size = FotButtonSize.SMALL,
                testTag = "template_new_button",
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FotButton(
                text = "Restore default examples",
                onClick = {
                    val restored = controller.templateRepo.restoreDefaults()
                    controller.notifyTemplatesChanged()
                    controller.templateById(controller.state.templateId)?.let { controller.applyTemplate(it) }
                        ?: controller.applyTemplateById(controller.templateRepo.defaultTemplateId)
                    message = "Restored $restored built-in example templates. User templates were kept."
                    messageIsError = false
                },
                variant = FotButtonVariant.SECONDARY,
                size = FotButtonSize.SMALL,
                testTag = "template_restore_defaults",
            )
            FotButton(
                text = if (showImport) "Hide import" else "Import template JSON",
                onClick = { showImport = !showImport },
                variant = FotButtonVariant.SECONDARY,
                size = FotButtonSize.SMALL,
                testTag = "template_import_toggle",
            )
        }

        if (showImport) {
            TerminalCard(modifier = Modifier.fillMaxWidth().testTag("template_import_panel"), padding = 8.dp) {
                Text("Import template", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold)
                Text("Paste exported template JSON. Schema validation is applied before anything is saved; incompatible or extra fields are rejected.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                FotTextField(
                    value = importText,
                    onValueChange = { importText = it },
                    label = "Template JSON",
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    singleLine = false,
                    testTag = "template_import_input",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    FotButton(
                        text = "Validate & import",
                        onClick = {
                            when (val outcome = controller.templateRepo.importTemplate(importText)) {
                                is TemplateOutcome.Ok -> {
                                    controller.notifyTemplatesChanged()
                                    message = "Imported '${outcome.value.name}' (${outcome.value.id})."
                                    messageIsError = false
                                    importText = ""
                                }
                                is TemplateOutcome.Error -> report(outcome, "")
                            }
                        },
                        size = FotButtonSize.SMALL,
                        testTag = "template_import_button",
                    )
                    FotButton(text = "Clear", onClick = { importText = "" }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "template_import_clear")
                }
            }
        }

        message?.let { text ->
            Text(
                text,
                color = if (messageIsError) colors.negative else colors.accent,
                style = FotTheme.tokens.type.caption,
                modifier = Modifier.testTag("template_message"),
            )
        }

        if (editingTemplate != null) {
            TemplateEditor(
                controller = controller,
                initial = editingTemplate!!,
                isNew = editingIsNew,
                onCancel = { editingTemplate = null; editingIsNew = false },
                onSaved = { saved ->
                    controller.notifyTemplatesChanged()
                    if (saved.id == controller.state.templateId || editingIsNew) {
                        // Keep the active chart in sync with the edited template.
                        if (saved.id == controller.state.templateId) controller.applyTemplate(saved)
                    }
                    message = "Saved template '${saved.name}'."
                    messageIsError = false
                    editingTemplate = null
                    editingIsNew = false
                },
                onError = { error ->
                    message = "${error.code}: ${error.message}"
                    messageIsError = true
                },
            )
        }

        val templates = controller.templates()
        val defaultId = controller.templateRepo.defaultTemplateId
        val activeId = controller.state.templateId
        FotSectionHeader(title = "Templates (${templates.size})", eyebrow = "DEFAULT: ${templates.firstOrNull { it.id == defaultId }?.name ?: defaultId}")
        if (templates.isEmpty()) {
            Text("No templates available. Use Restore default examples.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
        }
        templates.forEach { template ->
            val isActive = template.id == activeId
            val isDefault = template.id == defaultId
            TerminalCard(
                modifier = Modifier.fillMaxWidth().testTag("template_card_${template.id}"),
                padding = 8.dp,
                borderColor = if (isActive) colors.accent.copy(alpha = 0.6f) else null,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(template.name, color = colors.textPrimary, style = FotTheme.tokens.type.label, fontWeight = FontWeight.SemiBold)
                        Text("${template.id} · schema v${template.schemaVersion}", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    }
                    if (template.isBuiltIn) FotBadge(text = "BUILT-IN", tone = FotTone.INFO)
                    if (isDefault) {
                        Spacer(Modifier.width(4.dp))
                        FotBadge(text = "DEFAULT", tone = FotTone.BULL, modifier = Modifier.testTag("template_default_badge_${template.id}"))
                    }
                    if (isActive) {
                        Spacer(Modifier.width(4.dp))
                        FotBadge(text = "ACTIVE", tone = FotTone.PRIMARY, modifier = Modifier.testTag("template_active_badge_${template.id}"))
                    }
                }
                Text(template.description.ifBlank { "No description" }, color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 2.dp))
                Text(
                    "${template.chart.defaultSymbol.ifBlank { "Market of the chart" }} ${template.chart.defaultTimeframe} · ${template.chart.chartType.label} · ${template.chart.layout.label} · ${template.workspace.mode.label} · ${template.indicators.size} indicators · ${template.layers.visibility.count { it.value }} layers on · visible ${template.chart.visibleHistoryBars} bars",
                    color = colors.textMuted,
                    style = FotTheme.tokens.type.caption,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FotButton(
                        text = "Apply",
                        onClick = {
                            controller.applyTemplate(template)
                            message = "Applied '${template.name}'. Focus/Workspace share this state."
                            messageIsError = false
                        },
                        size = FotButtonSize.SMALL,
                        testTag = "template_apply_${template.id}",
                    )
                    FotButton(text = "Edit", onClick = { editingTemplate = template; editingIsNew = false }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "template_edit_${template.id}")
                    FotButton(
                        text = "Duplicate",
                        onClick = {
                            val outcome = controller.templateRepo.duplicate(template.id, "${template.name} copy")
                            controller.notifyTemplatesChanged()
                            report(outcome, "Duplicated as '${(outcome as? TemplateOutcome.Ok)?.value?.name ?: ""}'.")
                        },
                        variant = FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        testTag = "template_duplicate_${template.id}",
                    )
                    FotButton(
                        text = "Rename",
                        onClick = { renameId = template.id; renameText = template.name },
                        variant = FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        testTag = "template_rename_${template.id}",
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FotButton(
                        text = if (isDefault) "Default ✓" else "Set default",
                        onClick = {
                            val outcome = controller.templateRepo.setDefault(template.id)
                            controller.notifyTemplatesChanged()
                            report(outcome, "'${template.name}' is now the default template for new sessions.")
                        },
                        variant = FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        enabled = !isDefault,
                        testTag = "template_set_default_${template.id}",
                    )
                    FotButton(
                        text = "Export",
                        onClick = {
                            when (val outcome = controller.templateRepo.exportTemplate(template.id)) {
                                is TemplateOutcome.Ok -> { exportJson = outcome.value; message = null }
                                is TemplateOutcome.Error -> report(outcome, "")
                            }
                        },
                        variant = FotButtonVariant.SECONDARY,
                        size = FotButtonSize.SMALL,
                        testTag = "template_export_${template.id}",
                    )
                    FotButton(
                        text = "Delete",
                        onClick = { deleteId = template.id },
                        variant = FotButtonVariant.DESTRUCTIVE,
                        size = FotButtonSize.SMALL,
                        enabled = !template.isBuiltIn,
                        testTag = "template_delete_${template.id}",
                    )
                    if (template.isBuiltIn) {
                        Text("Built-in examples cannot be deleted; edit them or restore defaults.", color = colors.textMuted, style = FotTheme.tokens.type.caption)
                    }
                }
                if (renameId == template.id) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                        FotTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            label = "New name",
                            modifier = Modifier.weight(1f),
                            testTag = "template_rename_input",
                        )
                        FotButton(
                            text = "Save name",
                            onClick = {
                                val outcome = controller.templateRepo.rename(template.id, renameText)
                                controller.notifyTemplatesChanged()
                                report(outcome, "Renamed to '${renameText.trim()}'.")
                                if (outcome is TemplateOutcome.Ok) {
                                    renameId = null
                                }
                            },
                            size = FotButtonSize.SMALL,
                            testTag = "template_rename_save",
                        )
                        FotButton(text = "Cancel", onClick = { renameId = null }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "template_rename_cancel")
                    }
                }
                if (deleteId == template.id) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp).testTag("template_delete_confirm_row")) {
                        Text("Delete '${template.name}'? This cannot be undone.", color = colors.warning, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f))
                        FotButton(
                            text = "Confirm delete",
                            onClick = {
                                val outcome = controller.templateRepo.delete(template.id, confirmed = true)
                                controller.notifyTemplatesChanged()
                                report(outcome, "Deleted '${template.name}'.")
                                if (outcome is TemplateOutcome.Ok) {
                                    deleteId = null
                                    if (controller.templateRepo.find(controller.state.templateId) == null) {
                                        controller.applyTemplateById(controller.templateRepo.defaultTemplateId)
                                    }
                                }
                            },
                            variant = FotButtonVariant.DESTRUCTIVE,
                            size = FotButtonSize.SMALL,
                            testTag = "template_delete_confirm",
                        )
                        FotButton(text = "Cancel", onClick = { deleteId = null }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "template_delete_cancel")
                    }
                }
            }
        }

        val exported = exportJson
        if (exported != null) {
            TerminalCard(modifier = Modifier.fillMaxWidth().testTag("template_export_panel"), padding = 8.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Exported template JSON (schema v${ChartTemplateDefaults.CURRENT_SCHEMA_VERSION})", color = colors.textPrimary, style = FotTheme.tokens.type.caption, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    FotButton(text = "Close", onClick = { exportJson = null }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "template_export_close")
                }
                Text(exported, color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()).testTag("template_export_text"))
            }
        }
        Text(
            "Templates persist across restarts in chart_templates.json. Older schema versions are migrated on load; unknown/corrupt files fall back to built-in examples without deleting user templates. ${controller.templateRepo.lastLoadWarning ?: ""}",
            color = colors.textMuted,
            style = FotTheme.tokens.type.caption,
        )
    }
}

@Composable
private fun TemplateEditor(
    controller: TerminalController,
    initial: ChartTemplate,
    isNew: Boolean,
    onCancel: () -> Unit,
    onSaved: (ChartTemplate) -> Unit,
    onError: (TemplateOutcome.Error) -> Unit,
) {
    val colors = FotTheme.tokens.colors
    var edit by remember(initial.id) { mutableStateOf(initial) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var indicatorsExpanded by remember { mutableStateOf(false) }
    val durations = listOf(20, 40, 60, 90, 120, 160, 220, 300)

    fun update(transform: (ChartTemplate) -> ChartTemplate) { edit = transform(edit) }

    TerminalCard(modifier = Modifier.fillMaxWidth().testTag("template_editor"), padding = 8.dp, borderColor = colors.accent.copy(alpha = 0.5f)) {
        Text(
            if (isNew) "Create template" else "Edit template",
            color = colors.textPrimary,
            style = FotTheme.tokens.type.body,
            fontWeight = FontWeight.Bold,
        )
        FotTextField(value = edit.name, onValueChange = { value -> update { it.copy(name = value.take(48)) } }, label = "Template name", modifier = Modifier.fillMaxWidth().padding(top = 4.dp), testTag = "template_editor_name")
        FotTextField(value = edit.description, onValueChange = { value -> update { it.copy(description = value.take(160)) } }, label = "Description", modifier = Modifier.fillMaxWidth().padding(top = 4.dp), testTag = "template_editor_description")

        FotSectionHeader(title = "Chart configuration", eyebrow = "CHART")
        ChipRow("Chart type") {
            ChartType.entries.forEach { type ->
                FotFilterChip(text = type.label, selected = edit.chart.chartType == type, onClick = { update { t -> t.copy(chart = t.chart.copy(chartType = type)) } }, testTag = "template_editor_chart_type_${type.name}")
            }
        }
        ChipRow("Default symbol") {
            FotFilterChip(text = "Market of the chart", selected = edit.chart.defaultSymbol.isBlank(), onClick = { update { t -> t.copy(chart = t.chart.copy(defaultSymbol = "")) } }, testTag = "template_editor_symbol_chart")
            SyntheticFixtures.instruments.forEach { inst ->
                FotFilterChip(text = inst.symbol, selected = edit.chart.defaultSymbol == inst.id.value, onClick = { update { t -> t.copy(chart = t.chart.copy(defaultSymbol = inst.id.value)) } }, testTag = "template_editor_symbol_${inst.id.value}")
            }
        }
        ChipRow("Default timeframe") {
            Timeframe.entries.forEach { tf ->
                FotFilterChip(text = tf.label, selected = edit.chart.defaultTimeframe == tf.label, onClick = { update { t -> t.copy(chart = t.chart.copy(defaultTimeframe = tf.label)) } }, testTag = "template_editor_tf_${tf.label}")
            }
        }
        ChipRow("Layout") {
            ChartPaneLayout.entries.forEach { layout ->
                FotFilterChip(text = layout.label, selected = edit.chart.layout == layout, onClick = {
                    update { t ->
                        val tfs = if (t.chart.multiChartTimeframes.size >= layout.count) t.chart.multiChartTimeframes else t.chart.multiChartTimeframes + List(layout.count - t.chart.multiChartTimeframes.size) { t.chart.defaultTimeframe }
                        t.copy(chart = t.chart.copy(layout = layout, multiChartTimeframes = tfs))
                    }
                }, testTag = "template_editor_layout_${layout.name}")
            }
        }
        ChipRow("Price scale") {
            PriceScale.entries.forEach { scale ->
                FotFilterChip(text = scale.label, selected = edit.chart.priceScale == scale, onClick = { update { t -> t.copy(chart = t.chart.copy(priceScale = scale)) } }, testTag = "template_editor_price_scale_${scale.name}")
            }
        }
        ChipRow("Visible history bars") {
            durations.forEach { bars ->
                FotFilterChip(text = "$bars", selected = edit.chart.visibleHistoryBars == bars, onClick = { update { t -> t.copy(chart = t.chart.copy(visibleHistoryBars = bars)) } }, testTag = "template_editor_bars_$bars")
            }
        }
        ChipRow("Multi-chart links") {
            FotFilterChip(text = "Link symbol", selected = edit.chart.linkSymbol, onClick = { update { t -> t.copy(chart = t.chart.copy(linkSymbol = !t.chart.linkSymbol)) } }, testTag = "template_editor_link_symbol")
            FotFilterChip(text = "Link timeframe", selected = edit.chart.linkTimeframe, onClick = { update { t -> t.copy(chart = t.chart.copy(linkTimeframe = !t.chart.linkTimeframe)) } }, testTag = "template_editor_link_tf")
            FotFilterChip(text = "Link crosshair", selected = edit.chart.linkCrosshair, onClick = { update { t -> t.copy(chart = t.chart.copy(linkCrosshair = !t.chart.linkCrosshair)) } }, testTag = "template_editor_link_crosshair")
        }

        FotSectionHeader(title = "Visual appearance", eyebrow = "VISUAL")
        ChipRow("Panels") {
            FotFilterChip(text = "Grid", selected = edit.visual.showGrid, onClick = { update { t -> t.copy(visual = t.visual.copy(showGrid = !t.visual.showGrid)) } }, testTag = "template_editor_grid")
            FotFilterChip(text = "Axes", selected = edit.visual.showAxes, onClick = { update { t -> t.copy(visual = t.visual.copy(showAxes = !t.visual.showAxes)) } }, testTag = "template_editor_axes")
            FotFilterChip(text = "Price line", selected = edit.visual.showPriceLine, onClick = { update { t -> t.copy(visual = t.visual.copy(showPriceLine = !t.visual.showPriceLine)) } }, testTag = "template_editor_price_line")
            FotFilterChip(text = "Session shading", selected = edit.visual.showSessionShading, onClick = { update { t -> t.copy(visual = t.visual.copy(showSessionShading = !t.visual.showSessionShading)) } }, testTag = "template_editor_session_shading")
        }
        ChipRow("Background") {
            listOf("canvas", "surface").forEach { token ->
                FotFilterChip(text = token, selected = edit.visual.backgroundColorToken == token, onClick = { update { t -> t.copy(visual = t.visual.copy(backgroundColorToken = token)) } }, testTag = "template_editor_bg_$token")
            }
        }
        ChipRow("Bullish color") {
            listOf("bull", "primary", "info").forEach { token ->
                FotFilterChip(text = token, selected = edit.visual.bullColorToken == token, onClick = { update { t -> t.copy(visual = t.visual.copy(bullColorToken = token)) } }, testTag = "template_editor_bull_$token")
            }
        }
        ChipRow("Bearish color") {
            listOf("bear", "danger", "warning").forEach { token ->
                FotFilterChip(text = token, selected = edit.visual.bearColorToken == token, onClick = { update { t -> t.copy(visual = t.visual.copy(bearColorToken = token)) } }, testTag = "template_editor_bear_$token")
            }
        }
        ChipRow("Crosshair / text") {
            FotFilterChip(text = "Dashed", selected = edit.visual.crosshairStyle == "dashed", onClick = { update { t -> t.copy(visual = t.visual.copy(crosshairStyle = "dashed")) } }, testTag = "template_editor_crosshair_dashed")
            FotFilterChip(text = "Solid", selected = edit.visual.crosshairStyle == "solid", onClick = { update { t -> t.copy(visual = t.visual.copy(crosshairStyle = "solid")) } }, testTag = "template_editor_crosshair_solid")
            listOf(0.9f, 1.0f, 1.2f).forEach { scale ->
                FotFilterChip(text = "Text ${scale}x", selected = edit.visual.textScale == scale, onClick = { update { t -> t.copy(visual = t.visual.copy(textScale = scale)) } }, testTag = "template_editor_text_$scale")
            }
        }

        FotSectionHeader(title = "Indicators (${edit.indicators.size})", eyebrow = "INDICATORS")
        edit.indicators.forEach { cfg ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                Text("${cfg.indicatorId}${if (cfg.params.isNotEmpty()) " ${cfg.params}" else ""}", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f))
                FotFilterChip(
                    text = if (cfg.visible) "Shown" else "Hidden",
                    selected = cfg.visible,
                    onClick = { update { t -> t.copy(indicators = t.indicators.map { if (it.indicatorId == cfg.indicatorId) it.copy(visible = !it.visible) else it }) } },
                    testTag = "template_editor_indicator_toggle_${cfg.indicatorId}",
                )
                Spacer(Modifier.width(4.dp))
                FotButton(
                    text = "Remove",
                    onClick = { update { t -> t.copy(indicators = t.indicators.filterNot { it.indicatorId == cfg.indicatorId }) } },
                    variant = FotButtonVariant.GHOST,
                    size = FotButtonSize.SMALL,
                    testTag = "template_editor_indicator_remove_${cfg.indicatorId}",
                )
            }
        }
        FotButton(
            text = if (indicatorsExpanded) "Hide indicator library" else "Add indicator",
            onClick = { indicatorsExpanded = !indicatorsExpanded },
            variant = FotButtonVariant.SECONDARY,
            size = FotButtonSize.SMALL,
            testTag = "template_editor_add_indicator",
        )
        if (indicatorsExpanded) {
            Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                IndicatorRegistry.all.map { it.metadata }.forEach { meta ->
                    val added = edit.indicators.any { it.indicatorId == meta.id }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("${meta.name} · ${meta.category.name.lowercase()}", color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.weight(1f))
                        FotButton(
                            text = if (added) "Added" else "Add",
                            onClick = {
                                update { t ->
                                    t.copy(
                                        indicators = t.indicators + IndicatorDisplayConfig(
                                            indicatorId = meta.id,
                                            label = meta.name,
                                            params = meta.params.associate { it.key to it.defaultValue },
                                        ),
                                    )
                                }
                            },
                            variant = FotButtonVariant.SECONDARY,
                            size = FotButtonSize.SMALL,
                            enabled = !added,
                            testTag = "template_editor_add_${meta.id}",
                        )
                    }
                }
            }
        }

        FotSectionHeader(title = "Analytical layers", eyebrow = "LAYERS")
        ChartLayers.shown.forEach { layer ->
            val on = edit.layers.visibility[layer.id] ?: false
            FotFilterChip(
                text = layer.label,
                selected = on,
                onClick = { update { t -> t.copy(layers = t.layers.copy(visibility = t.layers.visibility + (layer.id to !on))) } },
                testTag = "template_editor_layer_${layer.id}",
            )
        }

        FotSectionHeader(title = "Workspace layout", eyebrow = "WORKSPACE")
        ChipRow("Mode") {
            com.fot.core.charts.engine.ChartMode.entries.forEach { mode ->
                FotFilterChip(text = mode.label, selected = edit.workspace.mode == mode, onClick = { update { t -> t.copy(workspace = t.workspace.copy(mode = mode)) } }, testTag = "template_editor_mode_${mode.name}")
            }
        }
        ChipRow("Left panel") {
            listOf("WATCHLIST", "INDICATORS", "STRATEGIES", "SMC", "NONE").forEach { id ->
                FotFilterChip(text = panelLabel(id), selected = edit.workspace.leftPanel == id, onClick = { update { t -> t.copy(workspace = t.workspace.copy(leftPanel = id)) } }, testTag = "template_editor_left_$id")
            }
        }
        ChipRow("Right panel") {
            listOf("AI_INTELLIGENCE", "INDICATORS", "STRATEGIES", "SMC", "ORDER_FLOW", "TRADE_PLANNING", "VIRTUAL_POSITIONS", "RISK_MONITOR", "MARKET_EVENTS", "NONE").forEach { id ->
                FotFilterChip(text = panelLabel(id), selected = edit.workspace.rightPanel == id, onClick = { update { t -> t.copy(workspace = t.workspace.copy(rightPanel = id)) } }, testTag = "template_editor_right_$id")
            }
        }
        ChipRow("Bottom panel") {
            listOf("NONE", "WATCHLIST", "INDICATORS", "STRATEGIES", "SMC", "ORDER_FLOW", "AI_INTELLIGENCE").forEach { id ->
                FotFilterChip(text = panelLabel(id), selected = edit.workspace.bottomPanel == id, onClick = { update { t -> t.copy(workspace = t.workspace.copy(bottomPanel = id)) } }, testTag = "template_editor_bottom_$id")
            }
        }
        ChipRow("Collapsed by default / panel width") {
            FotFilterChip(text = "Left collapsed", selected = edit.workspace.leftCollapsed, onClick = { update { t -> t.copy(workspace = t.workspace.copy(leftCollapsed = !t.workspace.leftCollapsed)) } }, testTag = "template_editor_left_collapsed")
            FotFilterChip(text = "Right collapsed", selected = edit.workspace.rightCollapsed, onClick = { update { t -> t.copy(workspace = t.workspace.copy(rightCollapsed = !t.workspace.rightCollapsed)) } }, testTag = "template_editor_right_collapsed")
            FotFilterChip(text = "Bottom collapsed", selected = edit.workspace.bottomCollapsed, onClick = { update { t -> t.copy(workspace = t.workspace.copy(bottomCollapsed = !t.workspace.bottomCollapsed)) } }, testTag = "template_editor_bottom_collapsed")
            listOf(200, 236, 260).forEach { width ->
                FotFilterChip(text = "Left ${width}dp", selected = edit.workspace.leftWidthDp == width, onClick = { update { t -> t.copy(workspace = t.workspace.copy(leftWidthDp = width)) } }, testTag = "template_editor_left_width_$width")
            }
            listOf(300, 360, 420).forEach { width ->
                FotFilterChip(text = "Right ${width}dp", selected = edit.workspace.rightWidthDp == width, onClick = { update { t -> t.copy(workspace = t.workspace.copy(rightWidthDp = width)) } }, testTag = "template_editor_right_width_$width")
            }
        }

        errorText?.let { Text(it, color = colors.negative, style = FotTheme.tokens.type.caption, modifier = Modifier.padding(top = 4.dp).testTag("template_editor_error")) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
            FotButton(
                text = if (isNew) "Create template" else "Save changes",
                onClick = {
                    var id = edit.id
                    if (isNew) {
                        var n = 1
                        while (controller.templateRepo.find(id) != null) {
                            n += 1
                            id = "user.my_template_${SyntheticFixtures.AS_OF_EPOCH_MS % 1000 + n}"
                        }
                    }
                    val toSave = edit.copy(
                        id = id,
                        name = edit.name.trim(),
                        isBuiltIn = if (isNew) false else initial.isBuiltIn,
                        workspace = edit.workspace.copy(mode = edit.workspace.mode, panelOrder = edit.workspace.panelOrder.ifEmpty { WorkspaceLayoutSettings().panelOrder }),
                    )
                    val errors = controller.templateRepo.validate(toSave)
                    if (toSave.name.isBlank()) {
                        errorText = "Template name must not be blank."
                    } else if (errors.isNotEmpty()) {
                        errorText = errors.joinToString("; ")
                    } else {
                        when (val outcome = controller.templateRepo.save(toSave, allowBuiltInEdit = !isNew)) {
                            is TemplateOutcome.Ok -> {
                                errorText = null
                                onSaved(outcome.value)
                            }
                            is TemplateOutcome.Error -> {
                                errorText = "${outcome.code}: ${outcome.message}"
                                onError(outcome)
                            }
                        }
                    }
                },
                size = FotButtonSize.SMALL,
                testTag = "template_editor_save",
            )
            FotButton(text = "Cancel", onClick = onCancel, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "template_editor_cancel")
        }
    }
}

@Composable
private fun ChipRow(label: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(top = 3.dp)) {
        Text(label, color = FotTheme.tokens.colors.textMuted, style = FotTheme.tokens.type.caption)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { content() }
    }
}
