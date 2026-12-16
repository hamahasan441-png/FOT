package com.fot.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.github.takahirom.roborazzi.captureRoboImage

/** Renders a composable in the FOT theme and records a Roborazzi PNG under build/outputs/roborazzi. */
internal fun ComposeContentTestRule.captureFot(
    name: String,
    appearance: FotAppearance = FotAppearance.OBSIDIAN_DARK,
    content: @Composable () -> Unit,
) {
    setContent {
        FotTheme(appearance = appearance) {
            Box(modifier = Modifier.fillMaxSize().background(FotTheme.colors.canvas)) {
                content()
            }
        }
    }
    waitForIdle()
    onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
}

/** Same as [captureFot] but runs a UI interaction before the screenshot (tab switches etc.). */
internal fun ComposeContentTestRule.captureFotAfter(
    name: String,
    appearance: FotAppearance = FotAppearance.OBSIDIAN_DARK,
    interaction: ComposeContentTestRule.() -> Unit,
    content: @Composable () -> Unit,
) {
    setContent {
        FotTheme(appearance = appearance) {
            Box(modifier = Modifier.fillMaxSize().background(FotTheme.colors.canvas)) {
                content()
            }
        }
    }
    waitForIdle()
    interaction()
    waitForIdle()
    onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
}
