package com.fot.core.p23

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.SharedStrategyEvaluator
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.research.ResearchExecutionRequest
import com.fot.core.p23.research.ResearchStatus
import com.fot.core.p23.research.ResearchWorkerTransport
import com.fot.core.p23.research.VectorBtAdapter
import com.fot.core.p23.research.VectorBtParityComparator
import com.fot.core.p23.research.VectorBtWorkerProvider
import com.fot.core.p23.research.WorkerTransportResult
import com.fot.core.strategy.model.StopRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/** The reference in `services/vectorbt_worker` is run for real and must count every trade as the backtest of the app does. */
class VectorBtWorkerParityTest {
    private val workerDir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "services/vectorbt_worker") }.first { it.isDirectory }

    private fun python(vararg args: String, input: String = "", timeoutMs: Int = 60_000): Pair<Int, String> {
        val out = File.createTempFile("fot-worker", ".json")
        val sent = File.createTempFile("fot-request", ".json").apply { writeText(input) }
        try {
            val process = ProcessBuilder("python3", "-B", *args).directory(workerDir).redirectInput(sent).redirectOutput(out).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            if (!process.waitFor(timeoutMs.toLong(), TimeUnit.MILLISECONDS)) { process.destroyForcibly(); error("The worker did not answer in time.") }
            return process.exitValue() to out.readText()
        } finally { out.delete(); sent.delete() }
    }

    private val transport = object : ResearchWorkerTransport {
        override fun run(requestJson: String, timeoutMs: Int): WorkerTransportResult {
            val (code, text) = python("-m", "vectorbt_worker.worker", "--mode", "mock", input = requestJson, timeoutMs = timeoutMs)
            return if (code == 0) WorkerTransportResult.Success(text) else WorkerTransportResult.Failure("EXIT_$code", text)
        }
    }

    @Test
    fun the_worker_counts_every_cost_as_the_backtest_does() {
        // A computer without Python skips this. The CI has it, so there it always runs.
        if (System.getenv("CI") == null) assumeTrue("python3 is not installed", runCatching { python("--version").first == 0 }.getOrDefault(false))
        val strategy = ResearchStrategyFactory.baseTrend()
        val series = P23TestFixtures.syntheticSeries(count = 600)
        val period = (strategy.stopRule as StopRule.AtrMultiple).atrPeriod
        val cases = mapOf(
            "free" to ExecutionCosts(slippagePct = 0.0),
            "slippage" to ExecutionCosts(slippagePct = 0.05),
            "spread" to ExecutionCosts(slippagePct = 0.0, spreadTicks = 2.0),
            "all" to ExecutionCosts(slippagePct = 0.02, spreadTicks = 1.5, commissionPerTrade = 1.0, commissionPerUnit = 0.00002, commissionPct = 0.01),
        )
        for ((name, costs) in cases) {
            val report = BacktestLabEngine.run(BacktestLabRequest(strategy = strategy, series = series, costs = costs))
            assertTrue("$name needs trades", report.trades.isNotEmpty())
            val provider = VectorBtWorkerProvider(
                transport,
                signalsProvider = { SharedStrategyEvaluator.evaluateSeries(strategy, series.candles) },
                atrProvider = { IndicatorRegistry.compute("atr", IndicatorInput(candles = series.candles, params = mapOf("period" to period.toDouble())))!!.output("atr") },
            )
            val dataset = VectorBtAdapter.toDataset(series.symbol, series.timeframe, series.candles, "synthetic-demo-fixture", "synthetic-demo-fixture", true, DataQualityState.SYNTHETIC, "test")
            val result = provider.execute(ResearchExecutionRequest("parity-$name", dataset, VectorBtAdapter.toConfiguration(strategy, costs = costs), requestedAtMs = 1L))
            assertEquals("$name ${result.errors}", ResearchStatus.OK, result.status)
            assertEquals(name, emptyList<String>(), VectorBtParityComparator.compare(report, result).differences.map { "${it.field}: FOT ${it.fotValue}, worker ${it.researchValue}" })
        }
    }
}
