package com.fot.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleStartEffect
import com.fot.feature.autonomous.LiveFeedController
import com.fot.feature.workspace.terminal.TerminalController

/** Runs the live feed only while the app is on the screen, for the series its panes show. */
@Composable
internal fun LiveFeedEffect(live: LiveFeedController, terminal: TerminalController) {
    val wanted by remember(live, terminal) { derivedStateOf { terminal.liveWanted() } }
    LaunchedEffect(live, wanted) { live.follow(wanted) }
    LifecycleStartEffect(live) {
        live.appVisible(true)
        onStopOrDispose { live.appVisible(false) }
    }
}
