package com.fot.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** V5 G02 terminal journeys. Emulator results are labelled EMULATOR — NOT ACCEPTANCE. */
@RunWith(AndroidJUnit4::class)
class TerminalBenchmarks {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun terminalPanZoom100Gestures() {
        benchmarkRule.measureRepeated(
            packageName = FOT_PACKAGE,
            metrics = listOf(FrameTimingMetric(), TraceSectionMetric("FotChartDraw")),
            compilationMode = CompilationMode.DEFAULT,
            startupMode = StartupMode.WARM,
            iterations = 10,
            setupBlock = { launchTerminal() },
            measureBlock = { panZoomTerminal(gestures = 100) },
        )
    }

    @Test
    fun workspaceSwitch() {
        benchmarkRule.measureRepeated(
            packageName = FOT_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.DEFAULT,
            startupMode = StartupMode.WARM,
            iterations = 10,
            setupBlock = { launchTerminal() },
            measureBlock = { switchWorkspaceAndBack() },
        )
    }
}
