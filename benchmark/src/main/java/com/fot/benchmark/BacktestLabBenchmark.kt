package com.fot.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** V5 G02 Backtest Lab run-to-result journey. Emulator results are labelled EMULATOR — NOT ACCEPTANCE. */
@RunWith(AndroidJUnit4::class)
class BacktestLabBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun backtestLabRunToResult() {
        benchmarkRule.measureRepeated(
            packageName = FOT_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.DEFAULT,
            startupMode = StartupMode.WARM,
            iterations = 10,
            setupBlock = {
                launchTerminal()
                openBacktestLab()
            },
            measureBlock = { runBacktestLabToResult() },
        )
    }
}
