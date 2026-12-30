package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.mission.PhoneState
import com.fot.core.p23.qx.mission.PowerRules
import com.fot.core.p23.qx.mission.ResourceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** When long research waits for the phone, and how much storage market data may take. */
@Composable
internal fun PowerSection(controller: AutonomousController) {
    val tokens = FotTheme.tokens
    val power = controller.power
    val rules = power.rules
    var saved by remember { mutableStateOf(true) }
    var freed by remember { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf(false) }
    val phone by produceState(PhoneState(), power) {
        while (true) { value = withContext(Dispatchers.IO) { power.look() ?: PhoneState() }; delay(LOOK_MS) }
    }
    val sizes by produceState<Pair<Long, Long>?>(null, controller.revision, freed) {
        value = withContext(Dispatchers.IO) { controller.datasetCatalog?.let { it.sizeBytes() to it.removedBytes() } }
    }
    fun change(next: PowerRules) { saved = power.change(next) }

    FotPanelSection(title = "Power and storage", style = FotPanelStyle.CARD, testTag = "power_settings",
        subtitle = "A long research mission waits when the phone is hot, its battery is low or its storage is full. It goes on by itself.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(tokens.space.space2)) {
            FotKeyValueRow("This phone", listOfNotNull(phone.batteryPercent?.let { "$it %" }, if (phone.charging) "charging" else null, phone.heat.label, phone.freeBytes?.let { "${storageSize(it)} free" }).joinToString(" · "), mono = false)
            Text("How much of the phone FOT uses", style = tokens.type.label, color = tokens.colors.textSecondary)
            QuantActionRow {
                ResourceProfile.entries.forEach { p -> FotFilterChip(p.label, rules.profile == p, { change(rules.copy(profile = p)) }, testTag = "power_profile_${p.name.lowercase()}") }
            }
            QuantActionRow {
                FotFilterChip("Offer XAUUSD M5 level studies", rules.levelStudies, { change(rules.copy(levelStudies = !rules.levelStudies)) },
                    testTag = "power_level_studies")
            }
            FotText(rules.profile.about, style = tokens.type.caption, color = tokens.colors.textSecondary)
            if (power.pace != rules.profile) FotNotice("The phone is ${phone.heat.label}, so FOT works as in ${power.pace.label} until it has cooled down.", tone = tokens.colors.warning, testTag = "power_slowed")
            rules.hold(phone)?.let { FotNotice(it, tone = tokens.colors.warning, testTag = "power_hold") }
            Text("Wait for the charger below", style = tokens.type.label, color = tokens.colors.textSecondary)
            QuantActionRow {
                PowerRules.BATTERY_CHOICES.forEach { b -> FotFilterChip(if (b == 0) "Never" else "$b %", rules.minBattery == b, { change(rules.copy(minBattery = b)) }, testTag = "power_battery_$b") }
                FotFilterChip("Only while it charges", rules.onlyCharging, { change(rules.copy(onlyCharging = !rules.onlyCharging)) }, testTag = "power_charging")
            }
            QuantActionRow {
                FotFilterChip("Finish missions in the background", rules.inBackground, { change(rules.copy(inBackground = !rules.inBackground)) }, testTag = "power_background")
            }
            Text("Storage for market data", style = tokens.type.label, color = tokens.colors.textSecondary)
            sizes?.let { (all, _) ->
                FotMeter((all.toDouble() / rules.maxDatasetBytes).coerceIn(0.0, 1.0).toFloat())
                FotKeyValueRow("Used / allowed", "${storageSize(all)} / ${storageSize(rules.maxDatasetBytes)}")
            }
            QuantActionRow {
                PowerRules.DATASET_CHOICES.forEach { n -> FotFilterChip(storageSize(n), rules.maxDatasetBytes == n, { change(rules.copy(maxDatasetBytes = n)) }, testTag = "power_storage_${n / PowerRules.GB}") }
            }
            val removed = sizes?.second ?: 0L
            if (removed > 0L) {
                var sure by remember(removed) { mutableStateOf(false) }
                if (sure) FotNotice("Datasets that you removed earlier are deleted for good. This cannot be undone.", tone = tokens.colors.warning)
                FotButton(if (sure) "Yes, delete ${storageSize(removed)}" else "Delete removed datasets (${storageSize(removed)})", onClick = { if (sure) deleting = true else sure = true }, enabled = !deleting,
                    variant = if (sure) FotButtonVariant.DESTRUCTIVE else FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "power_delete_removed")
            }
            if (!saved) FotNotice("This choice could not be saved. It counts until the app ends.", tone = tokens.colors.warning)
        }
    }
    if (deleting) LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { controller.datasetCatalog?.deleteRemoved() }
        freed++
        deleting = false
        controller.revision++
    }
}

private const val LOOK_MS = 10_000L
internal fun storageSize(bytes: Long): String = when {
    bytes >= PowerRules.GB -> "${Math.round(bytes / 1e8) / 10.0} GB".replace(".0 ", " ")
    bytes in 1 until 1_000_000 -> "${(bytes + 999) / 1_000} KB"
    else -> "${Math.round(bytes / 1e6)} MB"
}
