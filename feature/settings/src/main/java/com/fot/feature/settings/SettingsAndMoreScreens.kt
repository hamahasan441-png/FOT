package com.fot.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.FotBadge
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotCard
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInstrumentSelector
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotStatefulScrollScreen
import com.fot.core.designsystem.components.FotTag
import com.fot.core.designsystem.components.FotTimeframeSelector
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.FotDataState
import com.fot.core.model.FotScreen
import com.fot.core.model.Instrument
import com.fot.core.model.Timeframe

/**
 * SCR-24 Settings. Non-secret preferences only (appearance, reduce motion, workspace layout,
 * default instrument/timeframe), identity & security summary and links to related screens.
 * Secret or credential storage is forbidden here by design (D10).
 */
@Composable
fun SettingsScreen(
    state: FotDataState = FotDataState.CONTENT,
    appearance: FotAppearance = FotAppearance.OBSIDIAN_DARK,
    onAppearanceChange: (FotAppearance) -> Unit = {},
    reduceMotion: Boolean = false,
    onReduceMotionChange: (Boolean) -> Unit = {},
    workspaceLayout: String = "AUTO",
    onWorkspaceLayoutChange: (String) -> Unit = {},
    defaultInstrument: Instrument = SyntheticFixtures.defaultInstrument,
    onDefaultInstrumentChange: (Instrument) -> Unit = {},
    defaultTimeframe: Timeframe = Timeframe.H1,
    onDefaultTimeframeChange: (Timeframe) -> Unit = {},
    onBack: (() -> Unit)? = null,
    onOpenAlerts: () -> Unit = {},
    onOpenBackupAudit: () -> Unit = {},
) {
    val colors = FotTheme.tokens.colors
    FotStatefulScrollScreen(
        title = "Settings",
        subtitle = "Appearance, workspace & identity",
        state = state,
        onBack = onBack,
        emptyTitle = "Settings unavailable",
        emptyMessage = "Local preferences could not be loaded. Defaults remain active and no secret data is affected.",
        unavailableReason = "Settings storage is unavailable. The app keeps safe defaults; no data is lost.",
        loadingLabels = listOf("Appearance", "Workspace defaults"),
        actions = { FotTag("P2 FOUNDATION") },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Preferences service is degraded — cached values shown. Changes may not persist until storage is available.", FotTone.WARNING)
        }

        // Identity & no-login.
        FotCard(modifier = Modifier.testTag("settings_identity_card")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Device identity & sign-in", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    FotBadge("NO LOGIN", FotTone.INFO)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Text(
                    "FOT has no email/password login. On first launch the app creates a non-exportable installation key in the Android Keystore. No secret is shown, logged or backed up.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Installation identity", "Generated on device (Android Keystore)")
                FotKeyValueRow("Key algorithm", "EC P-256 · hardware-backed when available")
                FotKeyValueRow("Registration", "LOCAL_MOCK · backend NOT_CONFIGURED (D13-08)", valueColor = colors.unknown, mono = false)
                FotKeyValueRow("Attestation", "Not configured — no backend endpoint")
                FotKeyValueRow("Sign out / password", "Not applicable — no account session", mono = false)
            }
        }

        PreferencesSections(
            appearance, onAppearanceChange, reduceMotion, onReduceMotionChange, workspaceLayout, onWorkspaceLayoutChange,
            defaultInstrument, onDefaultInstrumentChange, defaultTimeframe, onDefaultTimeframeChange,
        )

        // Storage boundary.
        FotCard(modifier = Modifier.testTag("settings_storage_boundary")) {
            Column {
                Text("What FOT stores on this device", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("DataStore (non-secret)", "Appearance, reduce motion, layout preference, default instrument & timeframe", mono = false)
                FotKeyValueRow("Room (Phase 2 schema)", "Local cache tables for plans, watchlist, outbox; synthetic data", mono = false)
                FotKeyValueRow("Android Keystore", "Installation key (non-exportable). Never in backup, logs or preferences", mono = false)
                FotKeyValueRow("Credentials / API keys", "Never stored in preferences, source, assets, logs or APK", valueColor = colors.unknown, mono = false)
                FotKeyValueRow("Backup & restore", "Cloud backup excluded — see Data Backup and Audit Center", mono = false)
            }
        }

        // Related screens.
        FotCard {
            Column(verticalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                Text("Related screens", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                    FotButton(text = "Notifications & Alerts", onClick = onOpenAlerts, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, modifier = Modifier.weight(1f))
                    FotButton(text = "Backup & Audit", onClick = onOpenBackupAudit, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, modifier = Modifier.weight(1f))
                }
                Text("Find Broker, AI provider and Data provider management under More.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        // About.
        FotCard {
            Column {
                Text("About FOT", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Version", "0.2.0-p2-foundation (demo build)")
                FotKeyValueRow("Environment", "Synthetic fixtures · backend NOT_CONFIGURED", mono = false)
                FotKeyValueRow("Network", "No backend calls · base URL .invalid placeholder", mono = false)
                FotKeyValueRow("Data", "DEMO / SYNTHETIC only — not investment advice", mono = false)
                FotKeyValueRow("Licences", "Open-source notices available in app assets")
            }
        }
        Text("Settings change local preferences only. No secret can be entered on this screen.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
    }
}

/** The preferences of this device: appearance, motion, layout and what the chart opens with. No secret is stored here. */
@Composable
fun PreferencesSections(
    appearance: FotAppearance,
    onAppearanceChange: (FotAppearance) -> Unit,
    reduceMotion: Boolean,
    onReduceMotionChange: (Boolean) -> Unit,
    workspaceLayout: String,
    onWorkspaceLayoutChange: (String) -> Unit,
    defaultInstrument: Instrument,
    onDefaultInstrumentChange: (Instrument) -> Unit,
    defaultTimeframe: Timeframe,
    onDefaultTimeframeChange: (Timeframe) -> Unit,
) {
    val colors = FotTheme.tokens.colors
    // Appearance.
    FotCard(modifier = Modifier.testTag("settings_appearance_card")) {
        Column {
            Text("Appearance", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Dark-first quantitative terminal. Contrast pairs are verified against WCAG AA in design-system tests.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            Spacer(Modifier.height(FotSpacing.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                FotAppearance.entries.forEach { option ->
                    FotFilterChip(
                        text = option.label,
                        selected = appearance == option,
                        onClick = { onAppearanceChange(option) },
                        modifier = Modifier.weight(1f),
                        testTag = "appearance_${option.name}",
                    )
                }
            }
            Spacer(Modifier.height(FotSpacing.xs))
            Text(
                if (appearance == FotAppearance.HIGH_CONTRAST) {
                    "High contrast is active: stronger borders, pure primary text and added status glyphs. Charts keep bull/bear fill and outline encoding."
                } else {
                    "Obsidian Terminal (dark) is active. A light theme is not part of the approved P1 visual direction (D07) and is not offered."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(FotSpacing.xs))
            ToggleRow(
                title = "Reduce motion",
                detail = "Disables non-essential transitions and animated loading shimmer. Essential state changes stay instant and visible.",
                checked = reduceMotion,
                onCheckedChange = onReduceMotionChange,
                testTag = "settings_reduce_motion",
            )
            Spacer(Modifier.height(FotSpacing.xs))
            FotKeyValueRow("Text size", "Follows Android system font scale (no app-only override)", mono = false)
            FotKeyValueRow("Touch targets", "48dp minimum on all interactive controls", mono = false)
            FotKeyValueRow("Colour meaning", "Always paired with text and icon glyphs", mono = false)
        }
    }

    // Workspace defaults.
    FotCard(modifier = Modifier.testTag("settings_workspace_card")) {
        Column {
            Text("Workspace defaults", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Layout preference", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                listOf("AUTO" to "Auto", "COMPACT" to "Phone", "EXPANDED" to "Wide").forEach { (value, label) ->
                    FotFilterChip(
                        text = label,
                        selected = workspaceLayout == value,
                        onClick = { onWorkspaceLayoutChange(value) },
                        modifier = Modifier.weight(1f),
                        testTag = "layout_pref_$value",
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "AUTO follows the window size class (phone <600dp, medium 600-839dp, expanded ≥840dp). Phone and Wide override it for review only. D13-13 device priority is UNDECIDED; no device class is locked.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(FotSpacing.sm))
            Text("Default instrument", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Spacer(Modifier.height(4.dp))
            FotInstrumentSelector(
                selected = defaultInstrument,
                instruments = SyntheticFixtures.instruments,
                onSelect = onDefaultInstrumentChange,
            )
            Spacer(Modifier.height(FotSpacing.xs))
            Text("Default timeframe", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Spacer(Modifier.height(4.dp))
            FotTimeframeSelector(
                timeframes = Timeframe.entries,
                selected = defaultTimeframe,
                onSelect = onDefaultTimeframeChange,
            )
            Spacer(Modifier.height(FotSpacing.xs))
            Text("The chart opens with these when no earlier session is saved.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    val colors = FotTheme.tokens.colors
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Spacer(Modifier.width(FotSpacing.xs))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .testTag(testTag)
                .semantics { contentDescription = "$title: ${if (checked) "on" else "off"}" },
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.textSecondary,
                uncheckedTrackColor = colors.surfaceRaised,
                uncheckedBorderColor = colors.borderStrong,
            ),
        )
    }
}

/**
 * SCR-25 Data Backup and Audit Center. Documents the backup exclusion posture, shows audit
 * event placeholders, retention state and disabled restore/export controls.
 */
@Composable
fun DataBackupAuditScreen(
    state: FotDataState = FotDataState.CONTENT,
    onBack: (() -> Unit)? = null,
) {
    val colors = FotTheme.tokens.colors
    FotStatefulScrollScreen(
        title = "Data Backup and Audit Center",
        subtitle = "Backup exclusions, integrity & audit trail",
        state = state,
        onBack = onBack,
        emptyTitle = "No backup configuration",
        emptyMessage = "Backup policy and audit ledger are configured with the Phase 2 foundation. No backup service is registered.",
        unavailableReason = "Backup & audit service UNAVAILABLE. Backend audit ledger is NOT_CONFIGURED (D13-08); backup service is not registered.",
        loadingLabels = listOf("Backup posture", "Integrity & retention", "Audit events"),
        actions = { FotBadge("D13-18 UNDECIDED", FotTone.UNKNOWN) },
    ) { degraded ->
        if (degraded) {
            FotNoticeStrip("Offline — cached backup posture shown. Backup, restore and audit export are disabled.", FotTone.WARNING)
        }

        FotCard(modifier = Modifier.testTag("backup_posture_card")) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Backup posture (Phase 2)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    FotBadge("DEVICE-LOCAL ONLY", FotTone.INFO)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Text(
                    "Android cloud backup and device-to-device transfer are disabled for FOT app data by backup rules. Keystore keys are non-exportable and never enter any backup. No cloud sync is configured (D13-09 UNDECIDED).",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Cloud backup", "DISABLED (all app data excluded)", valueColor = colors.info, mono = false)
                FotKeyValueRow("Device transfer", "DISABLED (all app data excluded)", valueColor = colors.info, mono = false)
                FotKeyValueRow("Keystore key export", "Impossible by Android design — never in backup", mono = false)
                FotKeyValueRow("Cloud sync (D13-09)", "UNDECIDED · not configured", valueColor = colors.unknown, mono = false)
            }
        }

        FotCard(modifier = Modifier.testTag("backup_never_list")) {
            Column {
                Text("Never backed up, never synced", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                listOf(
                    "Android Keystore installation key (hardware-backed where available)",
                    "Encrypted credential ciphertext and secure preferences files",
                    "Broker, AI-provider and data-provider secrets (none exist in Phase 2)",
                    "Session / registration tokens (local mock only)",
                    "Screen capture and clipboard exports of sensitive data (D13-14 UNDECIDED)",
                ).forEach { item ->
                    Row(modifier = Modifier.padding(vertical = 2.dp)) {
                        Text("•", style = MaterialTheme.typography.bodySmall, color = colors.accent)
                        Spacer(Modifier.width(6.dp))
                        Text(item, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(FotSpacing.xs))
                Text("Excluded in BackupRulesTest: manifest backup rules reference dataExtractionRules and fullBackupContent; all domains excluded.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
        }

        FotCard {
            Column {
                Text("Integrity & restore", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Local data integrity", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.weight(1f))
                    FotBadge("NOT VERIFIED", FotTone.UNKNOWN)
                }
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Backup service", "Not registered — no backup exists", mono = false)
                FotKeyValueRow("Restore", "Unavailable — nothing to restore", valueColor = colors.textSecondary, mono = false)
                FotKeyValueRow("Checksum / manifest", "No ledger exists in Phase 2", mono = false)
                FotKeyValueRow("Conflict detection", "Not available — no sync (D13-09)", mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                Row(horizontalArrangement = Arrangement.spacedBy(FotSpacing.xs)) {
                    FotButton(text = "Run backup audit", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                    FotButton(text = "Restore backup", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.weight(1f))
                }
                Text("Backup audit and restore are disabled: no backup service exists and no snapshot can be verified.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }

        FotCard(modifier = Modifier.testTag("audit_events_card")) {
            Column {
                Text("Audit events (local diagnostics preview)", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                AuditRow("15 Dec 2026 · 00:00 UTC", "App installed · installation key generated in Android Keystore", "LOCAL")
                AuditRow("15 Dec 2026 · 00:00 UTC", "Registration attempted via LOCAL_MOCK adapter · no network request", "LOCAL MOCK")
                AuditRow("15 Dec 2026 · 00:00 UTC", "Preferences loaded · appearance OBSIDIAN_DARK", "LOCAL")
                AuditRow("15 Dec 2026 · 00:00 UTC", "Outbox queue emptied · 0 pending items · no orders executed", "LOCAL")
                AuditRow("15 Dec 2026 · 00:00 UTC", "API client initialised · base URL backend.not-configured.invalid · 0 requests", "LOCAL")
                Spacer(Modifier.height(FotSpacing.xs))
                Text(
                    "Preview rows describe Phase 2 local behaviour. The canonical tamper-evident audit ledger requires the backend (D13-08 UNDECIDED) and is NOT_CONFIGURED.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }

        FotCard {
            Column {
                Text("Retention & export", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Spacer(Modifier.height(FotSpacing.xs))
                FotKeyValueRow("Retention policy", "UNDECIDED · D13-18", valueColor = colors.unknown, mono = false)
                FotKeyValueRow("Trade history retention", "Not defined", mono = false)
                FotKeyValueRow("Audit retention", "Not defined", mono = false)
                FotKeyValueRow("Diagnostics retention", "Not defined — in-memory only in Phase 2", mono = false)
                FotKeyValueRow("Right to deletion", "Not available — no account exists", mono = false)
                Spacer(Modifier.height(FotSpacing.xs))
                FotButton(text = "Export audit log", onClick = {}, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(FotSpacing.xs))
                FotButton(text = "Delete local data", onClick = {}, variant = FotButtonVariant.DESTRUCTIVE, size = FotButtonSize.SMALL, enabled = false, modifier = Modifier.fillMaxWidth())
                Text("Export and deletion are disabled: retention/export policy (D13-18) is UNDECIDED and no canonical ledger exists. Clearing app storage in OS settings resets the local install identity.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
        }
        Text("No sensitive content is included in logs, backups or audit previews. Keys and tokens are not present anywhere in the app.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
    }
}

@Composable
private fun AuditRow(time: String, event: String, source: String) {
    val colors = FotTheme.tokens.colors
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(time, style = MaterialTheme.typography.labelSmall, color = colors.accent)
            Spacer(Modifier.weight(1f))
            FotTag(source)
        }
        Text(event, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

/**
 * More hub. Lists every canonical screen with its ID and route so all 25 screens are reachable
 * from the shell in any orientation. Not one of the 25 canonical screens itself.
 */
@Composable
fun MoreScreen(
    onNavigate: (FotScreen) -> Unit = {},
    currentRoute: String? = null,
) {
    val colors = FotTheme.tokens.colors
    val groups = FotScreen.entries.groupBy { it.group }
    androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxWidth()) {
        Column {
            FotNoticeStrip("Phase 2 demo build — synthetic data only. Every screen below is reachable for review; controls for unbuilt engines are disabled with their reason.", FotTone.INFO)
            groups.forEach { (group, screens) ->
                Text(
                    text = group.name.replace('_', ' '),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accent,
                    modifier = Modifier.padding(top = FotSpacing.sm, bottom = 4.dp),
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surface,
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        screens.forEach { screen ->
                            Surface(
                                onClick = { onNavigate(screen) },
                                color = if (currentRoute == screen.route) colors.surfaceRaised else androidx.compose.ui.graphics.Color.Transparent,
                                modifier = Modifier.fillMaxWidth().testTag("more_screen_${screen.id}"),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(screen.id, style = MaterialTheme.typography.labelSmall, color = colors.accent, modifier = Modifier.width(52.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(screen.title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                        Text(
                                            "${screen.route} · ${if (screen.mockupFidelity.name == "HIGH") "High-fidelity" else "Mockup"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary,
                                        )
                                    }
                                    Text("›", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(FotSpacing.sm))
            Text(
                "FOT v0.2.0-p2-foundation · 25 canonical screens + More hub · no login · no live trading · no real market data",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(FotSpacing.xs))
        }
    }
}
