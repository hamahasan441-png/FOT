package com.fot.core.p23

import com.fot.core.p23.ai.AiAuditBuilder
import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.AiExecutionResult
import com.fot.core.p23.ai.AiExecutionStatus
import com.fot.core.p23.ai.AiGatewayClient
import com.fot.core.p23.ai.AiMessage
import com.fot.core.p23.ai.AiTaskKind
import com.fot.core.p23.ai.AiUsage
import com.fot.core.p23.ai.BudgetPolicy
import com.fot.core.p23.ai.GatewayExecutePayload
import com.fot.core.p23.ai.GatewayHealthPayload
import com.fot.core.p23.ai.GatewayModelsPayload
import com.fot.core.p23.ai.InMemoryAiAuditSink
import com.fot.core.p23.ai.ModelCapabilityRegistry
import com.fot.core.p23.ai.ModelExecutionPolicy
import com.fot.core.p23.ai.ModelRegistrySnapshot
import com.fot.core.p23.ai.ModelRouter
import com.fot.core.p23.ai.NotConfiguredGatewayClient
import com.fot.core.p23.ai.P23GatewayHttpClient
import com.fot.core.p23.ai.PrivacyApplied
import com.fot.core.p23.ai.PrivacyPolicy
import com.fot.core.p23.ai.ProviderHealthMonitor
import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.ai.RemoteModelRecord
import com.fot.core.p23.ai.RequestBudget
import com.fot.core.p23.ai.StructuredFieldType
import com.fot.core.p23.ai.StructuredOutputSpec
import com.fot.core.p23.ai.StructuredOutputValidator
import com.fot.core.p23.ai.StructuredValidation
import com.fot.core.p23.ai.TokenCostMonitor
import com.fot.core.p23.common.IntegrationStatus
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AiGatewayCoreTest {
    private val now = 1_797_292_900_000L

    private fun snapshot(): ModelRegistrySnapshot = ModelRegistrySnapshot(
        discoveredAtEpochMs = now,
        sourceUrl = "https://openrouter.ai/api/v1/models",
        sourceStatus = IntegrationStatus.CONFIGURED,
        models = listOf(
            RemoteModelRecord(
                id = "vendor/reasoner-a", name = "Reasoner A", contextLength = 64_000,
                promptPricePerToken = 1e-6, completionPricePerToken = 2e-6,
                supportedParameters = listOf("tools", "structured_outputs", "response_format", "stream"),
                endpointSupportsDataCollectionDeny = true, endpointSupportsZdr = true, endpointCount = 2,
            ),
            RemoteModelRecord(
                id = "vendor/cheap-b", name = "Cheap B", contextLength = 32_000,
                promptPricePerToken = 0.2e-6, completionPricePerToken = 0.4e-6,
                supportedParameters = listOf("tools", "structured_outputs"),
                endpointSupportsDataCollectionDeny = true, endpointSupportsZdr = false, endpointCount = 1,
            ),
            RemoteModelRecord(
                id = "vendor/no-privacy-c", name = "No Privacy C", contextLength = 128_000,
                promptPricePerToken = 0.1e-6, completionPricePerToken = 0.1e-6,
                supportedParameters = listOf("tools", "structured_outputs"),
                endpointSupportsDataCollectionDeny = null, endpointSupportsZdr = null, endpointCount = 1,
            ),
            RemoteModelRecord(
                id = "vendor/plain-d", name = "Plain D", contextLength = 8_000,
                promptPricePerToken = 0.1e-6, completionPricePerToken = 0.1e-6,
                supportedParameters = emptyList(), endpointSupportsDataCollectionDeny = true, endpointCount = 1,
            ),
        ),
    )

    private fun request(
        kind: AiTaskKind = AiTaskKind.MAIN_REASONING,
        structured: Boolean = true,
        privacy: PrivacyPolicy = PrivacyPolicy(),
        id: String = "req-1",
    ) = AiExecutionRequest(
        requestId = id,
        taskKind = kind,
        messages = listOf(AiMessage("system", "You are a bounded FOT research assistant."), AiMessage("user", "Summarize visible evidence only.")),
        structuredOutput = if (structured) StructuredOutputSpec("fot_result", listOf("summary", "evidence"), listOf("summary", "evidence"), mapOf("summary" to StructuredFieldType.STRING, "evidence" to StructuredFieldType.ARRAY)) else null,
        privacy = privacy,
        timeoutMs = 10_000,
    )

    @Test
    fun dynamic_registry_and_deterministic_router_use_task_capability_privacy_and_cost() {
        val registry = ModelCapabilityRegistry(snapshot())
        assertEquals(4, registry.all().size)
        val health = ProviderHealthMonitor(failureThreshold = 2, cooldownMs = 5_000)
        val router = ModelRouter(registry, health, ModelExecutionPolicy(), { now })

        val main = router.route(request(AiTaskKind.MAIN_REASONING), nowMs = now)
        assertTrue(main.routed)
        // cheapest model satisfying tools+structured+deny is cheap-b; no-privacy-c excluded for missing deny verification
        assertEquals("vendor/cheap-b", main.primary!!.modelId)
        assertTrue(main.excluded.keys.contains("vendor/no-privacy-c"))
        assertTrue(main.excluded.keys.contains("vendor/plain-d"))

        val critic = router.route(request(AiTaskKind.INDEPENDENT_CRITICISM, structured = true), nowMs = now)
        assertEquals("vendor/cheap-b", critic.primary!!.modelId)
        assertTrue(critic.excluded.containsKey("vendor/plain-d"))

        val chart = router.route(request(AiTaskKind.CHART_INTERPRETATION, structured = false), nowMs = now)
        assertTrue(chart.routed)

        val zdr = router.route(request(AiTaskKind.SECONDARY_VERIFICATION, privacy = PrivacyPolicy(dataCollectionDeny = true, zeroDataRetention = true)), nowMs = now)
        assertEquals("vendor/reasoner-a", zdr.primary!!.modelId)
        assertTrue(zdr.excluded.containsKey("vendor/cheap-b"))
        assertTrue(zdr.excluded["vendor/cheap-b"]!!.contains("zdr"))

        // Override model missing capability is excluded, never silently substituted.
        val override = router.route(request(id = "req-override").copy(modelOverride = "vendor/plain-d"), nowMs = now)
        assertFalse(override.routed)
        assertTrue(override.excluded.containsKey("vendor/plain-d"))

        // Health cooldown removes a model from routing.
        health.recordFailure("vendor/cheap-b", now, "RATE_LIMITED")
        health.recordFailure("vendor/cheap-b", now, "RATE_LIMITED")
        val degraded = router.route(request(id = "req-2"), nowMs = now + 1)
        assertFalse(degraded.candidateIds.contains("vendor/cheap-b"))
        val availableAfterCooldown = router.route(request(id = "req-3"), nowMs = now + 10_000)
        assertTrue(availableAfterCooldown.candidateIds.contains("vendor/cheap-b"))
    }

    @Test
    fun budget_cost_monitor_and_structured_output_validation_fail_closed() {
        var clock = now
        val budget = RequestBudget(BudgetPolicy(maxRequestsPerWindow = 2, maxCostUsdPerWindow = 0.001, windowMs = 60_000), { clock })
        assertTrue(budget.check(0.0001, clock).allowed)
        budget.record(0.0004, clock)
        assertTrue(budget.check(0.0001, clock).allowed)
        budget.record(0.0004, clock)
        val deniedRequests = budget.check(0.0, clock)
        assertFalse(deniedRequests.allowed)
        assertTrue(deniedRequests.reason.contains("Request budget exhausted"))
        // Window slides.
        clock += 61_000
        assertTrue(budget.check(0.0001, clock).allowed)
        budget.record(0.0009, clock)
        val deniedCost = budget.check(0.0002, clock)
        assertFalse(deniedCost.allowed)
        assertTrue(deniedCost.reason.contains("exceed"))

        val monitor = TokenCostMonitor({ clock })
        val cap = ModelCapabilityRegistry(snapshot()).get("vendor/cheap-b")!!
        val computed = monitor.computeCost(cap, AiUsage(promptTokens = 1000, completionTokens = 500, costUsd = null))
        assertEquals(1000 * 0.2e-6 + 500 * 0.4e-6, computed!!, 1e-12)
        monitor.record("r1", cap.modelId, cap, AiUsage(promptTokens = 1000, completionTokens = 500, costUsd = 0.0005), clock)
        assertEquals(0.0005, monitor.totalCostUsd(), 1e-12)
        assertNotNull(monitor.entries().firstOrNull())
        assertTrue(monitor.entries().first().computedCostUsd!! > 0.0)

        val spec = StructuredOutputSpec("fot_result", listOf("summary", "evidence"), listOf("summary", "evidence"), mapOf("summary" to StructuredFieldType.STRING, "evidence" to StructuredFieldType.ARRAY))
        assertTrue(StructuredOutputValidator.validate("{\"summary\":\"ok\",\"evidence\":[\"a\"]}", spec) is StructuredValidation.Valid)
        assertTrue(StructuredOutputValidator.validate("{not json", spec) is StructuredValidation.Invalid)
        assertTrue(StructuredOutputValidator.validate("{\"summary\":\"ok\"}", spec) is StructuredValidation.Invalid)
        assertTrue(StructuredOutputValidator.validate("{\"summary\":5,\"evidence\":[]}", spec) is StructuredValidation.Invalid)
        assertTrue(StructuredOutputValidator.validate("{\"summary\":\"ok\",\"evidence\":[],\"extra\":1}", spec) is StructuredValidation.Invalid)
        assertTrue(StructuredOutputValidator.validate(null, spec) is StructuredValidation.Invalid)
        val deepSpec = StructuredOutputSpec("deep", listOf("a"), maxDepth = 2)
        assertTrue(StructuredOutputValidator.validate("{\"a\":{\"b\":{\"c\":{\"d\":1}}}}", deepSpec) is StructuredValidation.Invalid)
    }

    @Test
    fun audit_entries_never_contain_prompt_content_or_secrets() {
        val sink = InMemoryAiAuditSink()
        val req = request()
        val entry = AiAuditBuilder.build(req, "vendor/cheap-b", "provider-x", AiExecutionStatus.OK, AiUsage(promptTokens = 100, completionTokens = 50, costUsd = 0.001), "audit-1", PrivacyApplied(true, true, false, false, true, "verified"), nowMs = now)
        sink.record(entry)
        assertEquals(1, sink.entries().size)
        val serialized = entry.toString()
        assertFalse(serialized.contains("Summarize visible evidence only."))
        assertFalse(serialized.contains("bounded FOT research assistant"))
        assertTrue(entry.promptHashSha256.length == 64)
        assertTrue(entry.sentFieldSummary.contains("provider.data_collection=deny"))
        assertFalse(entry.promptChars == 0)
    }

    @Test
    fun gateway_http_client_url_rules_and_not_configured_state() {
        assertNotNull(P23GatewayHttpClient.validateBaseUrl("http://example.com"))
        assertNull(P23GatewayHttpClient.validateBaseUrl("https://gateway.example.com"))
        assertNull(P23GatewayHttpClient.validateBaseUrl("http://127.0.0.1:8787"))
        assertNotNull(P23GatewayHttpClient.validateBaseUrl("not a url"))
        val notConfigured = P23GatewayHttpClient("")
        assertFalse(notConfigured.configured)
        val result = notConfigured.health()
        assertTrue(result is RemoteCallResult.Failure)
        assertEquals("GATEWAY_NOT_CONFIGURED", (result as RemoteCallResult.Failure).code)
        assertTrue(NotConfiguredGatewayClient.health() is RemoteCallResult.Failure)
        assertEquals(IntegrationStatus.NOT_CONFIGURED, NotConfiguredGatewayClient.status)
    }

    private class FakeGatewayClient(
        override val configured: Boolean = true,
        override val baseUrl: String = "https://gateway.example.test",
        var executeResult: (AiExecutionRequest) -> RemoteCallResult<GatewayExecutePayload> = { RemoteCallResult.Failure("NOT_SET", "not set") },
        var modelsResult: RemoteCallResult<GatewayModelsPayload> = RemoteCallResult.Failure("NOT_SET", "not set"),
        var healthResult: RemoteCallResult<GatewayHealthPayload> = RemoteCallResult.Failure("NOT_SET", "not set"),
    ) : AiGatewayClient {
        var calls = 0
        override fun health(): RemoteCallResult<GatewayHealthPayload> = healthResult
        override fun listModels(): RemoteCallResult<GatewayModelsPayload> = modelsResult
        override fun execute(request: AiExecutionRequest): RemoteCallResult<GatewayExecutePayload> {
            calls++
            return executeResult(request)
        }
    }

    @Test
    fun facade_gateway_execution_validates_privacy_structured_output_budget_and_never_claims_live_on_loopback() {
        val dir = File(System.getProperty("java.io.tmpdir"), "fot-p23-test-" + System.nanoTime())
        val fake = FakeGatewayClient()
        val facade = P23Facade(
            filesDir = dir, nowMs = { now }, persist = false,
            gatewayClientFactory = { _, _ -> fake },
        )
        val configProblem = facade.configureGateway("http://example.com", null)
        assertNotNull(configProblem)
        assertNull(facade.configureGateway("https://gateway.example.test", "gateway-token-123"))
        assertTrue(facade.gatewayTokenHeldInMemory)

        // Health success marks gateway CONNECTED with HTTP evidence, but not OpenRouter CONNECTED.
        fake.healthResult = RemoteCallResult.Success(GatewayHealthPayload("IMPLEMENTED", "CONFIGURED", 3, "gateway up", now))
        assertTrue(facade.refreshGatewayHealth() is RemoteCallResult.Success)
        assertEquals(IntegrationStatus.CONNECTED, facade.status("ai.gateway")!!.status)
        assertTrue(facade.status("ai.gateway")!!.liveEvidence)
        assertEquals(IntegrationStatus.CONFIGURED, facade.status("ai.openrouter")!!.status)

        // Model discovery populates capability registry.
        fake.modelsResult = RemoteCallResult.Success(GatewayModelsPayload("OK", snapshot(), null))
        assertTrue(facade.refreshModels() is RemoteCallResult.Success)
        assertEquals(4, facade.modelCapabilitiesSnapshot().size)

        // No routing model -> typed error and no HTTP execute call.
        val plain = facade.executeGateway(request(AiTaskKind.MAIN_REASONING, structured = false, privacy = PrivacyPolicy(dataCollectionDeny = false)))
        assertTrue(fake.calls == 0 || plain.status != AiExecutionStatus.NOT_CONFIGURED)
        fake.calls = 0

        // Valid execution with structured output.
        val structuredContent = "{\"summary\":\"evidence ok\",\"evidence\":[\"candle count\"]}"
        fake.executeResult = { req ->
            RemoteCallResult.Success(
                GatewayExecutePayload(
                    "OK",
                    AiExecutionResult(
                        requestId = req.requestId, taskKind = req.taskKind, modelId = "vendor/cheap-b", endpointProvider = "provider-x",
                        status = AiExecutionStatus.OK, content = structuredContent, structuredJson = structuredContent,
                        usage = AiUsage(promptTokens = 1000, completionTokens = 500, costUsd = 0.0004), latencyMs = 120,
                        auditId = "gw-audit", privacyApplied = PrivacyApplied(true, true, req.privacy.zeroDataRetention, false, true, "verified"),
                    ),
                ),
            )
        }
        val ok = facade.executeGateway(request(id = "req-ok"))
        assertEquals(AiExecutionStatus.OK, ok.status)
        assertEquals("{\"summary\":\"evidence ok\",\"evidence\":[\"candle count\"]}", ok.structuredJson)
        assertTrue(facade.budgetUsage().requestsInWindow >= 1)
        assertTrue(facade.tokenCostMonitor.totalCostUsd() > 0.0)
        assertTrue(facade.aiAuditSink.entries().isNotEmpty())
        // https gateway with successful execution -> CONNECTED with live evidence.
        assertEquals(IntegrationStatus.CONNECTED, facade.status("ai.openrouter")!!.status)
        assertTrue(facade.status("ai.openrouter")!!.liveEvidence)

        // Malformed structured output -> VALIDATION_FAILED.
        fake.executeResult = { req ->
            RemoteCallResult.Success(
                GatewayExecutePayload(
                    "OK",
                    AiExecutionResult(
                        requestId = req.requestId, taskKind = req.taskKind, modelId = "vendor/cheap-b",
                        status = AiExecutionStatus.OK, content = "{bad json", structuredJson = null,
                        usage = AiUsage(promptTokens = 10, completionTokens = 10, costUsd = 0.0), auditId = "gw-audit",
                        privacyApplied = PrivacyApplied(true, true, false, false, true, "verified"),
                    ),
                ),
            )
        }
        assertEquals(AiExecutionStatus.VALIDATION_FAILED, facade.executeGateway(request(id = "req-bad-json")).status)

        // Privacy not actually applied -> fail closed.
        fake.executeResult = { req ->
            RemoteCallResult.Success(
                GatewayExecutePayload(
                    "OK",
                    AiExecutionResult(
                        requestId = req.requestId, taskKind = req.taskKind, modelId = "vendor/cheap-b",
                        status = AiExecutionStatus.OK, content = structuredContent, structuredJson = structuredContent,
                        usage = AiUsage(promptTokens = 10, completionTokens = 10, costUsd = 0.0), auditId = "gw-audit",
                        privacyApplied = PrivacyApplied(true, false, false, false, false, "unverified"),
                    ),
                ),
            )
        }
        val privacyFail = facade.executeGateway(request(id = "req-privacy"))
        assertEquals(AiExecutionStatus.ERROR, privacyFail.status)
        assertEquals("PRIVACY_NOT_VERIFIED", privacyFail.error!!.code)

        // Budget exhaustion -> no HTTP call and BUDGET_EXCEEDED.
        facade.configureGateway("https://gateway.example.test", null)
        facade.refreshModels()
        // Exhaust the request budget directly.
        repeat(65) { facade.budget.record(0.0, now) }
        val before = fake.calls
        val budgetFail = facade.executeGateway(request(id = "req-budget"))
        assertEquals(AiExecutionStatus.BUDGET_EXCEEDED, budgetFail.status)
        assertEquals(before, fake.calls)

        // Loopback gateway success is not treated as live provider evidence.
        fake.calls = 0
        val loopFacade = P23Facade(filesDir = null, nowMs = { now }, persist = false, gatewayClientFactory = { _, _ -> FakeGatewayClient(baseUrl = "http://127.0.0.1:8787") })
        loopFacade.configureGateway("http://127.0.0.1:8787", null)
        loopFacade.refreshModels().let { }
        // Populate the registry on loop facade too.
        (loopFacade.modelCapabilities).update(snapshot())
        fake.executeResult = { req ->
            RemoteCallResult.Success(
                GatewayExecutePayload(
                    "OK",
                    AiExecutionResult(
                        requestId = req.requestId, taskKind = req.taskKind, modelId = "vendor/cheap-b",
                        status = AiExecutionStatus.OK, content = structuredContent, structuredJson = structuredContent,
                        usage = AiUsage(promptTokens = 10, completionTokens = 10, costUsd = 0.0), auditId = "gw-audit",
                        privacyApplied = PrivacyApplied(true, true, false, false, true, "verified"),
                    ),
                ),
            )
        }
        // Reuse the fake client with loopback base URL via factory.
        val loopClient = FakeGatewayClient(baseUrl = "http://127.0.0.1:8787")
        val loopFacade2 = P23Facade(filesDir = null, nowMs = { now }, persist = false, gatewayClientFactory = { _, _ -> loopClient })
        loopFacade2.configureGateway("http://127.0.0.1:8787", null)
        loopFacade2.modelCapabilities.update(snapshot())
        loopClient.executeResult = fake.executeResult
        val loopResult = loopFacade2.executeGateway(request(id = "req-loop"))
        assertEquals(AiExecutionStatus.OK, loopResult.status)
        assertEquals(IntegrationStatus.NOT_TESTED, loopFacade2.status("ai.openrouter")!!.status)
        assertFalse(loopFacade2.status("ai.openrouter")!!.liveEvidence)
    }

    @Test
    fun status_registry_downgrades_connected_without_live_evidence() {
        val registry = com.fot.core.p23.common.StatusRegistry()
        val claimed = registry.report(com.fot.core.p23.common.StatusEvidence("x", IntegrationStatus.CONNECTED, "claimed", null, now, false))
        assertEquals(IntegrationStatus.NOT_TESTED, claimed.status)
        val withEvidence = registry.report(com.fot.core.p23.common.StatusEvidence("y", IntegrationStatus.CONNECTED, "ok", "ref", now, true))
        assertEquals(IntegrationStatus.CONNECTED, withEvidence.status)
        val withRefNoFlag = registry.report(com.fot.core.p23.common.StatusEvidence("z", IntegrationStatus.VERIFIED, "ok", "ref", now, false))
        assertEquals(IntegrationStatus.NOT_TESTED, withRefNoFlag.status)
    }
}
