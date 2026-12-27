package com.fot.feature.autonomous

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.omega.snrz.SnrzWords

/** What the phone tells the owner while FOT is closed. Everything is off at first. */
@Composable
internal fun AlertsSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    val alerts = controller.alerts
    val rules = alerts.rules
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    // The owner can come back from the settings of the phone.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    fun permission() { if (!allowed && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) }

    FotPanelSection(title = "Messages while FOT is closed", style = FotPanelStyle.CARD, testTag = "alerts_settings",
        subtitle = "While FOT is open, the chart marks a new signal itself.") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            QuantActionRow {
                FotFilterChip("Research has ended", rules.missions, { if (!rules.missions) permission(); alerts.tellMissions(!rules.missions) }, testTag = "alerts_missions")
            }
            FotText("New confirmed signals", style = t.type.label, color = t.colors.textSecondary)
            rules.watched.forEach { w ->
                Row(Modifier.fillMaxWidth().testTag("alerts_watched_${w.series.instrument.id.value}_${w.series.timeframe.label}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
                    Column(Modifier.weight(1f)) {
                        FotText(w.series.label, style = t.type.body)
                        if (w.problem.isNotEmpty()) FotText("Last look: ${w.problem}", style = t.type.caption, color = t.colors.warning)
                    }
                    FotButton("Stop", { alerts.forget(w.series) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "alerts_stop_${w.series.instrument.id.value}_${w.series.timeframe.label}")
                }
            }
            val offered = alerts.offered()
            if (offered != null) FotButton("Watch ${offered.label}", { permission(); alerts.watch(offered) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "alerts_watch")
            else if (rules.watched.isEmpty()) FotText("Show a live market with bars of 15 minutes or longer on the chart. Then it can be watched from here.", style = t.type.caption, color = t.colors.textSecondary, modifier = Modifier.testTag("alerts_none"))
            FotText("SNRZ signals", style = t.type.label, color = t.colors.textSecondary)
            rules.snrz.forEach { w ->
                val tag = "${w.instrument.id.value}_${w.route.name}"
                Row(Modifier.fillMaxWidth().testTag("alerts_snrz_$tag"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(t.space.space2)) {
                    Column(Modifier.weight(1f)) {
                        FotText("${w.instrument.symbol} ${w.route.label}", style = t.type.body)
                        if (w.problem.isNotEmpty()) FotText("Last look: ${w.problem}", style = t.type.caption, color = t.colors.warning)
                    }
                    FotButton("Stop", { alerts.forgetSnrz(w) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "alerts_snrz_stop_$tag")
                }
            }
            val zones = alerts.offeredSnrz()
            if (zones != null) FotButton("Watch SNRZ ${zones.instrument.symbol} ${zones.route.label}", { permission(); alerts.watchSnrz(zones) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "alerts_snrz_watch")
            else if (rules.snrz.isEmpty()) FotText("Show a live market with the SNRZ template or layer on the chart. Then its signals can be watched from here.", style = t.type.caption, color = t.colors.textSecondary, modifier = Modifier.testTag("alerts_snrz_none"))
            if (rules.snrz.isNotEmpty()) FotText("${SnrzWords.STANDING} FOT reads several bar sizes for each market, so each look needs six small requests.", style = t.type.caption, color = t.colors.textSecondary)
            if (rules.looks) FotText("Android lets FOT look about every 15 minutes, and less often while the phone sleeps. A signal that is found later than one bar is saved without a message.", style = t.type.caption, color = t.colors.textSecondary)
            if (!allowed && (rules.missions || rules.looks)) {
                FotNotice("Android does not show messages of FOT now.", tone = t.colors.warning, testTag = "alerts_blocked")
                FotButton("Open the settings of the phone", { openNotificationSettings(context) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "alerts_open_settings")
            }
            alerts.message?.let { FotNotice(it, tone = t.colors.warning) }
        }
    }
}

private fun openNotificationSettings(context: Context) {
    val page = if (Build.VERSION.SDK_INT >= 26) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    runCatching { context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
