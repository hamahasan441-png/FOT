package com.fot.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import com.fot.core.designsystem.theme.FotAppearance
import com.fot.core.designsystem.theme.FotTheme
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.robolectric.RuntimeEnvironment
import java.util.Locale

/**
 * V5 G01: committed Roborazzi baseline directory, relative to the `:app` module directory.
 * One constant for every capture site; `verifyRoborazziDebug` never auto-records a missing file.
 */
internal const val FOT_SCREENSHOT_BASELINE_DIR = "src/test/screenshots"

/**
 * V5 G01: anti-aliasing tolerance, expressed as the maximum fraction of changed pixels
 * (0.05%). Roborazzi's default `SimpleImageComparator(maxDistance = 0.007F)` filters
 * per-pixel noise; any real layout change changes more pixels than this threshold.
 * Documented in `fot-v5/delivery/G01_VISUAL_REGRESSION_GATE.md`.
 */
internal const val FOT_SCREENSHOT_CHANGE_THRESHOLD = 0.0005f

/** Renders a composable in the FOT theme and records/verifies a baseline screenshot. */
internal fun ComposeContentTestRule.captureFot(
    name: String,
    appearance: FotAppearance = FotAppearance.OBSIDIAN_DARK,
    content: @Composable () -> Unit,
) {
    setContent {
        FotTheme(appearance = appearance) {
            Box(modifier = Modifier.fillMaxSize().background(FotTheme.colors.canvas).graphicsLayer { translationX = 1f }) {
                content()
            }
        }
    }
    waitForIdle()
    onRoot().captureFotBaseline(name)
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
            Box(modifier = Modifier.fillMaxSize().background(FotTheme.colors.canvas).graphicsLayer { translationX = 1f }) {
                content()
            }
        }
    }
    waitForIdle()
    interaction()
    waitForIdle()
    onRoot().captureFotBaseline(name)
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.captureFotBaseline(name: String) {
    captureRoboImage(
        filePath = fotBaselinePath(name),
        roborazziOptions = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                changeThreshold = FOT_SCREENSHOT_CHANGE_THRESHOLD,
            ),
        ),
    )
}

/**
 * Baseline name contract (G01 §9):
 * `<test-class>__<scenario>__<window>__fs<scale>.png`, for example
 * `P21PhoneScreenshotsTest__p21_focus_phone__w412dp-h915dp__fs1.0.png`.
 */
internal fun fotBaselinePath(scenario: String): String {
    val testClass = callerTestClass()
    val window = currentWindowName()
    val fontScale = String.format(Locale.US, "fs%.1f", RuntimeEnvironment.getFontScale())
    return "$FOT_SCREENSHOT_BASELINE_DIR/${testClass}__${scenario}__${window}__$fontScale.png"
}

internal fun currentWindowName(): String {
    val qualifiers = RuntimeEnvironment.getQualifiers()
    val match = Regex("""(?:^|-)(w\d+dp)-(h\d+dp)(?:-|$)""").find(qualifiers)
    return if (match != null) "${match.groupValues[1]}-${match.groupValues[2]}" else qualifiers
}

private fun callerTestClass(): String {
    for (frame in Thread.currentThread().stackTrace) {
        val className = frame.className
        if (!className.startsWith("com.fot.app.")) continue
        val simpleName = className.substringAfterLast('.').substringBefore('$')
        if (simpleName.startsWith("ScreenshotMatrix")) continue
        if (simpleName == "ScreenshotSupportKt") continue
        if (simpleName.endsWith("Test")) return simpleName
    }
    error("captureFot must be called from a *Test class in com.fot.app")
}
