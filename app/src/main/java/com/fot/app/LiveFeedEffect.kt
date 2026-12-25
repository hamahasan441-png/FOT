package com.fot.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleStartEffect
import com.fot.feature.autonomous.DeskController
import com.fot.feature.autonomous.LiveFeedController
import com.fot.feature.autonomous.OwnerAlerts
import com.fot.feature.workspace.terminal.TerminalController

/** Runs the live feed only while the app is on the screen, for the series its panes show. */
@Composable
internal fun LiveFeedEffect(live: LiveFeedController, terminal: TerminalController) {
    val wanted by remember(live, terminal) { derivedStateOf { terminal.liveWanted() } }
    // The series on the active pane is asked for more often, so a change of the pane counts too.
    val looked by remember(live, terminal) { derivedStateOf { terminal.liveOnChart() } }
    LaunchedEffect(live, wanted, looked) { live.follow(wanted) }
    LifecycleStartEffect(live) {
        live.appVisible(true)
        onStopOrDispose { live.appVisible(false) }
    }
}

/** Tells the messages of the phone that the app is open. Then the screen itself shows what is new. */
@Composable
internal fun AlertsEffect(alerts: OwnerAlerts, showChart: () -> Unit) {
    LifecycleStartEffect(alerts) {
        alerts.appVisible(true)
        onStopOrDispose { alerts.appVisible(false) }
    }
    LaunchedEffect(alerts, alerts.tapped) { if (alerts.tapped) { showChart(); alerts.opened() } }
}

/** Tells the paper desk that the app is open. Then it looks for new candles without a notification. */
@Composable
internal fun DeskEffect(desk: DeskController) {
    LifecycleStartEffect(desk) {
        desk.appVisible(true)
        onStopOrDispose { desk.appVisible(false) }
    }
}
