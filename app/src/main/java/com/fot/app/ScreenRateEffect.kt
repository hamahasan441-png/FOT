package com.fot.app

import android.app.Activity
import android.view.Display
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.fot.core.designsystem.perf.FotFrames
import com.fot.core.p23.qx.mission.ScreenRate
import com.fot.feature.autonomous.ResearchPower
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Asks the screen for the rate of the profile, and for less while the phone is warm. Android and the settings of the phone decide. */
@Composable
internal fun ScreenRateEffect(power: ResearchPower) {
    val activity = LocalActivity.current ?: return
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(activity, power.pace) { askForRate(activity, power.pace.screen) }
    LaunchedEffect(activity, power, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                withContext(Dispatchers.IO) { power.look() }
                FotFrames.meter.screenHz = ContextCompat.getDisplayOrDefault(activity).refreshRate
                delay(LOOK_MS)
            }
        }
    }
}

internal fun askForRate(activity: Activity, rate: ScreenRate) {
    val wanted = rate.of(rates(ContextCompat.getDisplayOrDefault(activity)))
    val window = activity.window
    if (window.attributes.preferredRefreshRate != wanted) window.attributes = window.attributes.apply { preferredRefreshRate = wanted }
}

/** What the screen can show without a change of its size in pixels. */
private fun rates(display: Display): List<Float> = display.mode.let { now ->
    display.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }.map { it.refreshRate }
}

private const val LOOK_MS = 15_000L
