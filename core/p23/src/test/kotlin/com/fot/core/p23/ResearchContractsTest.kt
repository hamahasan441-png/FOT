package com.fot.core.p23

import com.fot.core.model.FuturesState
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedStrategyEvaluator
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.p23.research.ResearchArtifact
import com.fot.core.p23.common.IntegrationStatus
import com.fot.core.p23.integrity.IntegrityGuardian
import com.fot.core.p23.research.ParityStatus
import com.fot.core.p23.research.QuantResearchProvider
import com.fot.core.p23.research.ResearchExecutionRequest
import com.fot.core.p23.research.ResearchExecutionResult
import com.fot.core.p23.research.ResearchMetrics
import com.fot.core.p23.research.ResearchRunManifest
import com.fot.core.p23.research.ResearchStatus
import com.fot.core.p23.research.ResearchTrade
import com.fot.core.p23.research.ResearchWorkerTransport
import com.fot.core.p23.research.UnconfiguredQuantResearchProvider
import com.fot.core.p23.research.VectorBtAdapter
import com.fot.core.p23.research.VectorBtParityComparator
import com.fot.core.p23.research.VectorBtTranslator
import com.fot.core.p23.research.VectorBtWorkerProvider
import com.fot.core.p23.research.VectorBtWorkerRequest
import com.fot.core.p23.research.VectorBtWorkerResponse
import com.fot.core.p23.research.VectorBtWorkerTrade
import com.fot.core.p23.research.WorkerTransportResult
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ResearchContractsTest {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val now = 1_797_292_900_000L
    private val series = P23TestFixtures.syntheticSeries(count = 260)
    private val strategy = ResearchStrategyFactory.baseTrend()

    private fun request(management: PositionManagement = PositionManagement(), costs: ExecutionCosts = ExecutionCosts(), endIndex: Int? = null): ResearchExecutionRequest {
        val dataset = VectorBtAdapter.toDataset(series.symbol, series.timeframe, series.candles, "synthetic-demo-fixture", "synthetic-demo-fixture", true, com.fot.core.p23.marketdata.DataQualityState.SYNTHETIC, "test")
        val config = VectorBtAdapter.toConfiguration(strategy, initialEquity = 100_000.0, costs = costs, warmUpBars = 50, positionManagement = management)
        return ResearchExecutionRequest("req-1", dataset, config, requestedAtMs = now)
    }

    private fun workerJson(response: VectorBtWorkerResponse) = json.encodeToString(response)

    private fun fotReport(): BacktestLabReport =
        BacktestLabEngine.run(BacktestLabRequest(strategy = strategy, series = series, generatedAtEpochMs = now))

    private fun researchResultFromReport(report: BacktestLabReport, status: ResearchStatus = ResearchStatus.OK): ResearchExecutionResult {
        val metrics = report.metrics
        val rm = ResearchMetrics(
            totalReturnPct = metrics?.totalReturnPct,
            netReturnPct = metrics?.netReturnPct,
            netProfit = metrics?.netProfit,
            grossProfit = metrics?.grossProfit,
            grossLoss = metrics?.grossLoss,
            maxDrawdownPct = metrics?.maxDrawdownPct,
            tradeCount = metrics?.tradeCount ?: 0,
            winRatePct = metrics?.winRatePct,
            profitFactor = metrics?.profitFactor,
            expectancyR = metrics?.expectancyR,
            sharpeRatio = metrics?.sharpeRatio,
            exposurePct = metrics?.exposurePct,
            feesTotal = metrics?.costAttribution?.total,
        )
        val trades = report.trades.map { t ->
            ResearchTrade(
                id = t.id, direction = t.direction, entryIndex = t.entryIndex, exitIndex = t.exitIndex,
                entryTimeMs = t.entryTimeMs, exitTimeMs = t.exitTimeMs, entryPrice = t.entryPrice, exitPrice = t.exitPrice,
                quantity = t.quantity, stopPrice = t.initialStopPrice, targetPrice = t.targetPrice,
                fees = t.commission, slippageCost = t.slippageCost, netPnl = t.netPnl, rMultiple = t.rMultiple, exitReason = t.exitReason,
            )
        }
        val manifest = ResearchRunManifest(
            runId = "vbt-test", requestId = "req-1", providerId = "mock", providerVersion = "1", datasetId = "ds",
            datasetFingerprint = "fp", strategyId = strategy.id, strategyVersion = strategy.version,
            engineVersion = "test", translatorVersion = VectorBtTranslator.VERSION, configHash = "cfg",
            startedAtMs = now, finishedAtMs = now, status = status, reproducibility = "test",
        )
        return ResearchExecutionResult(status = status, manifest = manifest, metrics = rm, trades = trades)
    }

    @Test
    fun translation_is_deterministic_and_flags_unsupported_execution_features() {
        val signals = SharedStrategyEvaluator.evaluateSeries(strategy, series.candles)
        val atr = series.candles.map { it.high - it.low }
        val translated1 = VectorBtTranslator.translate(request(), signals, atr)
        val translated2 = VectorBtTranslator.translate(request(), signals, atr)
        assertEquals(translated1, translated2)
        assertEquals(series.candles.size, translated1.close.size)
        assertTrue(translated1.stopFractionByBar.any { it != null })
        assertEquals("EURUSD", translated1.symbol)
        assertTrue(translated1.longEntrySignals.any { it })

        val unsupported = VectorBtTranslator.describeUnsupported(
            request(
                management = PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5, trailingStopAtrMultiple = 2.5, breakevenAtR = 1.0, maxBarsInTrade = 40),
                costs = ExecutionCosts(latencyBars = 1, swapPerBar = 0.1, allowPartialFills = true, spreadTicks = 1.0),
            ).configuration,
        )
        assertTrue(unsupported.contains("PARTIAL_EXITS_NOT_REPRESENTED"))
        assertTrue(unsupported.contains("TRAILING_STOP_NOT_REPRESENTED"))
        assertTrue(unsupported.contains("LATENCY_BARS_NOT_REPRESENTED"))
        assertTrue(unsupported.contains("SWAP_FINANCING_NOT_REPRESENTED"))
        assertTrue(unsupported.contains("PARTIAL_FILLS_NOT_REPRESENTED"))

        val provider = VectorBtWorkerProvider(transport = null, signalsProvider = { emptyList() }, clock = { now }, configured = false)
        assertEquals(IntegrationStatus.NOT_CONFIGURED, provider.status(now))
        val unsupportedResult = provider.supports(request(management = PositionManagement(trailingStopAtrMultiple = 2.0)))
        assertFalse(unsupportedResult.supported)
        assertTrue(unsupportedResult.unsupportedFeatures.contains("TRAILING_STOP_NOT_REPRESENTED"))
        // The worker does not know the funding of a perpetual, so its result is no check of a result that has it.
        fun state(funding: Double) = request().let { r -> r.copy(dataset = r.dataset.copy(candles = r.dataset.candles.map { it.copy(futures = FuturesState(0.0, funding)) })) }
        assertEquals(listOf("FUNDING_NOT_REPRESENTED"), provider.supports(state(0.0001)).unsupportedFeatures)
        assertEquals("a funding of zero changes nothing", emptyList<String>(), provider.supports(state(0.0)).unsupportedFeatures)

        val datasetFp1 = VectorBtAdapter.datasetFingerprint(series.candles, series.timeframe.minutes)
        val datasetFp2 = VectorBtAdapter.datasetFingerprint(series.candles, series.timeframe.minutes)
        assertEquals(datasetFp1, datasetFp2)
        val changed = series.candles.toMutableList().also { it[10] = it[10].copy(close = it[10].close + 1.0) }
        assertFalse(datasetFp1 == VectorBtAdapter.datasetFingerprint(changed, series.timeframe.minutes))
        val config = VectorBtAdapter.toConfiguration(strategy)
        val hash1 = VectorBtAdapter.configurationHash(config, datasetFp1)
        val hash2 = VectorBtAdapter.configurationHash(VectorBtAdapter.toConfiguration(strategy), datasetFp1)
        assertEquals(hash1, hash2)
    }

    @Test
    fun worker_provider_handles_ok_malformed_timeout_unsupported_and_not_configured() {
        val signals = SharedStrategyEvaluator.evaluateSeries(strategy, series.candles)
        val report = fotReport()

        fun responseJsonFromRequest(transform: (VectorBtWorkerRequest) -> VectorBtWorkerResponse): ResearchWorkerTransport = object : ResearchWorkerTransport {
            override fun run(requestJson: String, timeoutMs: Int): WorkerTransportResult {
                val req = json.decodeFromString(VectorBtWorkerRequest.serializer(), requestJson)
                return WorkerTransportResult.Success(workerJson(transform(req)))
            }
        }

        val okTransport = responseJsonFromRequest { req ->
            VectorBtWorkerResponse(
                status = "OK", engine = "fot-vectorbt-mock-reference", engineVersion = "1.0.0", requestId = req.requestId,
                metrics = researchResultFromReport(report).metrics,
                trades = report.trades.map { t ->
                    VectorBtWorkerTrade(t.entryIndex, t.exitIndex, if (t.direction == com.fot.core.model.Direction.SHORT) "short" else "long", t.entryPrice, t.exitPrice, t.quantity, t.commission, t.slippageCost, t.netPnl, t.rMultiple, t.exitReason)
                },
                warnings = listOf("mock worker response; deterministic test fixture"),
            )
        }
        val provider = VectorBtWorkerProvider(okTransport, signalsProvider = { signals }, clock = { now }, configured = true)
        val ok = provider.execute(request())
        assertEquals(ResearchStatus.OK, ok.status)
        assertNotNull(ok.metrics)
        assertEquals(report.trades.size, ok.trades.size)
        assertTrue(ok.artifacts.isNotEmpty())
        assertTrue(IntegrityGuardian(File(System.getProperty("java.io.tmpdir"), "fot-p23-q-" + System.nanoTime()), { now }).verifyArtifact(ok.artifacts.first()).passed)
        assertEquals(ok.manifest.artifactHashes[ok.artifacts.first().artifactId], ok.artifacts.first().sha256)
        assertEquals(IntegrationStatus.IMPLEMENTED, provider.status(now))

        // Unsupported configuration returns UNSUPPORTED and never calls transport.
        var transportCalls = 0
        val countingUnsupported = object : ResearchWorkerTransport {
            override fun run(requestJson: String, timeoutMs: Int): WorkerTransportResult { transportCalls++; return WorkerTransportResult.Failure("X", "should not be called") }
        }
        val unsupportedProvider = VectorBtWorkerProvider(countingUnsupported, signalsProvider = { signals }, clock = { now }, configured = true)
        val unsupported = unsupportedProvider.execute(request(management = PositionManagement(trailingStopAtrMultiple = 2.0)))
        assertEquals(ResearchStatus.UNSUPPORTED, unsupported.status)
        assertEquals(0, transportCalls)

        val malformedProvider = VectorBtWorkerProvider(object : ResearchWorkerTransport {
            override fun run(requestJson: String, timeoutMs: Int): WorkerTransportResult = WorkerTransportResult.Success("{not valid json")
        }, signalsProvider = { signals }, clock = { now }, configured = true)
        val malformed = malformedProvider.execute(request())
        assertEquals(ResearchStatus.FAILED, malformed.status)
        assertTrue(malformed.errors.first().contains("WORKER_MALFORMED_OUTPUT"))

        val timeoutProvider = VectorBtWorkerProvider(object : ResearchWorkerTransport {
            override fun run(requestJson: String, timeoutMs: Int): WorkerTransportResult = WorkerTransportResult.Failure("TIMEOUT", "worker timed out")
        }, signalsProvider = { signals }, clock = { now }, configured = true)
        assertEquals(ResearchStatus.TIMEOUT, timeoutProvider.execute(request()).status)

        val failedResponse = VectorBtWorkerProvider(responseJsonFromRequest { req -> VectorBtWorkerResponse(status = "FAILED", engine = "x", engineVersion = "1", requestId = req.requestId, errors = listOf("engine error")) }, signalsProvider = { signals }, clock = { now }, configured = true)
        assertEquals(ResearchStatus.FAILED, failedResponse.execute(request()).status)

        val unconfigured: QuantResearchProvider = UnconfiguredQuantResearchProvider()
        assertEquals(IntegrationStatus.NOT_CONFIGURED, unconfigured.status(now))
        assertEquals(ResearchStatus.NOT_CONFIGURED, unconfigured.execute(request()).status)
        assertFalse(unconfigured.supports(request()).supported == true)
    }

    @Test
    fun parity_comparator_matches_fails_on_mismatch_and_never_claims_unsupported_cases() {
        val report = fotReport()
        assertTrue(report.trades.isNotEmpty())
        val matching = researchResultFromReport(report)
        val match = VectorBtParityComparator.compare(report, matching)
        assertEquals(ParityStatus.MATCH, match.status)
        assertEquals(report.trades.size, match.comparedTrades)
        assertTrue(match.differences.isEmpty())
        assertTrue(match.comparedFields.contains("netPnl"))
        assertTrue(match.comparedFields.contains("maxDrawdown"))

        val tampered = matching.copy(
            trades = matching.trades.mapIndexed { i, t -> if (i == 0) t.copy(netPnl = t.netPnl + 100.0) else t },
            metrics = matching.metrics!!.copy(expectancyR = (matching.metrics!!.expectancyR ?: 0.0) + 5.0),
        )
        val mismatch = VectorBtParityComparator.compare(report, tampered)
        assertEquals(ParityStatus.MISMATCH, mismatch.status)
        assertTrue(mismatch.differences.any { it.field.endsWith("netPnl") })
        assertTrue(mismatch.differences.any { it.field == "metrics.expectancyR" })

        val unsupported = VectorBtParityComparator.compare(report, matching, unsupportedFeatures = listOf("TRAILING_STOP_NOT_REPRESENTED"))
        assertEquals(ParityStatus.UNSUPPORTED, unsupported.status)
        assertTrue(unsupported.notes.first().contains("Parity is not claimed"))

        val inconclusive = VectorBtParityComparator.compare(report, researchResultFromReport(report, ResearchStatus.INCONCLUSIVE))
        assertEquals(ParityStatus.INCONCLUSIVE, inconclusive.status)

        val notOk = VectorBtParityComparator.compare(report, researchResultFromReport(report, ResearchStatus.FAILED))
        assertEquals(ParityStatus.INCONCLUSIVE, notOk.status)

        val artifact = ResearchArtifact("a1", "kind", com.fot.core.p23.common.Hashing.sha256("{\"a\":1}"), "{\"a\":1}", 7)
        val qdir = File(System.getProperty("java.io.tmpdir"), "fot-p23-q-" + System.nanoTime())
        assertTrue(IntegrityGuardian(qdir, { now }).verifyArtifact(artifact).passed)
        assertFalse(IntegrityGuardian(qdir, { now }).verifyArtifact(artifact.copy(contentJson = "{\"a\":2}")).passed)
    }
}
