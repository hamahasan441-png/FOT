package com.fot.benchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * V5 G02 baseline-profile generator for the same journeys as the benchmarks: startup, terminal
 * pan/zoom, workspace switch and Backtest Lab run-to-result.
 *
 * Run on a rootable AOSP emulator (Gradle Managed Device `pixel6Api35`):
 * `./gradlew :benchmark:pixel6Api35BenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile`
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generate() {
        baselineProfileRule.collect(packageName = FOT_PACKAGE) {
            pressHome()
            startActivityAndWait()
            waitForDescContains("Interactive chart")

            panZoomTerminal(gestures = 20)
            switchWorkspaceAndBack()

            openBacktestLab()
            runBacktestLabToResult()
            // Return to the terminal so the next profile iteration starts from the same state.
            device.findObject(By.text("← Chart"))?.click()
            device.waitForIdle()
        }
    }
}
