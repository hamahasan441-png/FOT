package com.fot.services.gateway

import com.fot.core.common.Secret
import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.AiExecutionStatus
import com.fot.core.p23.ai.AiMessage
import com.fot.core.p23.ai.AiTaskKind
import com.fot.core.p23.ai.BudgetPolicy
import com.fot.core.p23.ai.P23GatewayHttpClient
import com.fot.core.p23.ai.PrivacyPolicy
import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.ai.StructuredFieldType
import com.fot.core.p23.ai.StructuredOutputSpec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class GatewayServiceTest {
    private lateinit var server: MockWebServer
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val apiKey = "sk-or-test-secret-key-do-not-log"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun baseUrl() = server.url("/api/v1").toString().trimEnd('/')

    private fun testClient(timeoutMs: Long = 2_000): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .build()

    private fun service(
        key: String? = apiKey,
        budget: BudgetPolicy = BudgetPolicy(maxRequestsPerWindow = 10, maxCostUsdPerWindow = 1.0),
        maxRetries: Int = 2,
        timeoutMs: Long = 2_000,
    ): GatewayService = GatewayService(
        apiKey = key,
        baseUrl = baseUrl(),
        budgetPolicy = budget,
        modelTtlMs = 600_000,
        maxRetries = maxRetries,
        maxEndpointLookups = 10,
        timeoutMs = timeoutMs,
        clock = { 1_797_292_900_000L },
        sleep = {},
        httpClient = testClient(timeoutMs),
    )

    private fun enqueueDiscovery(
        models: List<Pair<String, Double>> = listOf("acme/safe" to 1e-6),
        denyModels: Set<String> = setOf("acme/safe"),
        zdrModels: Set<String> = setOf("acme/safe"),
    ) {
        val data = models.joinToString(",") { (id, promptPrice) ->
            """{"id":"$id","name":"Model $id","context_length":64000,"pricing":{"prompt":"$promptPrice","completion":"${promptPrice * 2}"},"supported_parameters":["tools","structured_outputs","response"],"architecture":{"modality":"text->text"},"top_provider":{"name":"TopProvider"}}"""
        }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[$data]}"""))
        val zdr = zdrModels.joinToString(",") { """{"model_id":"$it"}""" }
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[$zdr]}"""))
        for ((id, _) in models) {
            val eps = ArrayList<String>()
            if (id in denyModels) eps.add("""{"name":"p-deny","data_collection":"deny","context_length":64000}""")
            if (id in zdrModels) eps.add("""{"name":"p-deny","zero_data_retention":true,"context_length":64000}""")
            if (eps.isEmpty()) eps.add("""{"name":"p-plain","context_length":64000}""")
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":{"endpoints":[${eps.joinToString(",")}]}}"""))
        }
    }

    private fun completionBody(model: String = "acme/safe", content: String = "{\"summary\":\"bounded evidence\",\"evidence\":[\"e1\"]}", provider: String = "p-deny"): String =
        """{"model":"$model","provider":"$provider","choices":[{"message":{"role":"assistant","content":${JsonPrimitive(content)}}}],"usage":{"prompt_tokens":100,"completion_tokens":20,"total_tokens":120,"cost":0.00012}}"""

    private fun structuredRequest(
        id: String = "req-1",
        privacy: PrivacyPolicy = PrivacyPolicy(dataCollectionDeny = true, zeroDataRetention = false, allowFallbacks = true, requireParameters = true),
        task: AiTaskKind = AiTaskKind.MAIN_REASONING,
    ) = AiExecutionRequest(
        requestId = id,
        taskKind = task,
        messages = listOf(AiMessage("system", "Bounded FOT assistant."), AiMessage("user", "Summarize visible synthetic evidence only.")),
        structuredOutput = StructuredOutputSpec("fot_result", listOf("summary", "evidence"), listOf("summary", "evidence"), mapOf("summary" to StructuredFieldType.STRING, "evidence" to StructuredFieldType.ARRAY)),
        privacy = privacy,
        maxOutputTokens = 100,
        timeoutMs = 5_000,
    )

    @Test
    fun not_configured_gateway_reports_honestly_and_makes_no_call() {
        val svc = service(key = null)
        assertEquals("NOT_CONFIGURED", svc.health().openRouterStatus)
        assertTrue(svc.discoverModels() is RemoteCallResult.Failure)
        val payload = svc.handleExecute(structuredRequest())
        assertEquals("NOT_CONFIGURED", payload.status)
        assertEquals(AiExecutionStatus.NOT_CONFIGURED, payload.result!!.status)
        assertEquals("PROVIDER_NOT_CONFIGURED", payload.error!!.code)
        assertEquals(0, server.requestCount)
        assertFalse(svc.health().detail.contains("sk-or"))
    }

    @Test
    fun dynamic_discovery_enriches_verified_privacy_flags_and_sends_auth_header_only() {
        enqueueDiscovery(listOf("acme/safe" to 1e-6, "acme/nopriv" to 0.5e-6), denyModels = setOf("acme/safe"), zdrModels = setOf("acme/safe"))
        val svc = service()
        val discovered = svc.discoverModels()
        assertTrue(discovered is RemoteCallResult.Success)
        val snapshot = (discovered as RemoteCallResult.Success).value.snapshot!!
        assertEquals(2, snapshot.models.size)
        val safe = snapshot.models.first { it.id == "acme/safe" }
        assertTrue(safe.endpointSupportsDataCollectionDeny == true)
        assertTrue(safe.endpointSupportsZdr == true)
        assertEquals(2, safe.endpointCount)
        val nopriv = snapshot.models.first { it.id == "acme/nopriv" }
        assertNull(nopriv.endpointSupportsDataCollectionDeny)
        assertNull(nopriv.endpointSupportsZdr)
        assertTrue(snapshot.note.contains("deny-verified=1"))
        assertTrue(snapshot.note.contains("zdr-verified=1"))
        assertEquals(2, svc.registry.count())
        assertEquals(4, server.requestCount)

        val req0 = server.takeRequest()
        assertEquals("/api/v1/models", req0.path)
        assertEquals("Bearer $apiKey", req0.getHeader("Authorization"))
        val req1 = server.takeRequest()
        assertEquals("/api/v1/endpoints/zdr", req1.path)
        val req2 = server.takeRequest()
        assertEquals("/api/v1/models/acme/safe/endpoints", req2.path)
        val req3 = server.takeRequest()
        assertEquals("/api/v1/models/acme/nopriv/endpoints", req3.path)

        val health = svc.health()
        assertEquals("CONFIGURED", health.openRouterStatus)
        assertEquals(2, health.modelsCached)
        assertFalse(health.detail.contains(apiKey))
        assertFalse(health.toString().contains(apiKey))
        // Cached discovery makes no additional requests.
        assertTrue(svc.discoverModels() is RemoteCallResult.Success)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun execute_success_sends_provider_privacy_and_structured_schema_and_records_cost_and_audit() {
        enqueueDiscovery(zdrModels = setOf("acme/safe"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(completionBody()))
        val svc = service()
        val request = structuredRequest(privacy = PrivacyPolicy(dataCollectionDeny = true, zeroDataRetention = true, allowFallbacks = false, requireParameters = true))
        val payload = svc.handleExecute(request)
        assertEquals("OK", payload.status)
        assertNull(payload.error)
        val result = payload.result!!
        assertEquals(AiExecutionStatus.OK, result.status)
        assertEquals("acme/safe", result.modelId)
        assertEquals("p-deny", result.endpointProvider)
        assertEquals("{\"summary\":\"bounded evidence\",\"evidence\":[\"e1\"]}", result.structuredJson)
        assertEquals(0.00012, result.usage.costUsd!!, 1e-12)
        assertEquals(100, result.usage.promptTokens)
        assertTrue(result.privacyApplied.dataCollectionDenyApplied)
        assertTrue(result.privacyApplied.zdrApplied)
        assertTrue(result.privacyApplied.verifiedEndpointSupport)
        assertTrue(result.warnings.any { it.contains("Structured output schema") })

        // Inspect the actual request body sent to OpenRouter.
        repeat(3) { server.takeRequest() } // discovery: models, zdr, endpoints
        val chat = server.takeRequest()
        assertEquals("/api/v1/chat/completions", chat.path)
        assertEquals("Bearer $apiKey", chat.getHeader("Authorization"))
        val bodyText = chat.body.readUtf8()
        assertFalse(bodyText.contains(apiKey))
        val body = json.parseToJsonElement(bodyText).jsonObject
        assertEquals("acme/safe", body["model"]!!.jsonPrimitive.content)
        assertEquals(100, body["max_tokens"]!!.jsonPrimitive.content.toInt())
        val provider = body["provider"]!!.jsonObject
        assertEquals("deny", provider["data_collection"]!!.jsonPrimitive.content)
        assertEquals(true, provider["zdr"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(false, provider["allow_fallbacks"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(true, provider["require_parameters"]!!.jsonPrimitive.content.toBoolean())
        val rf = body["response_format"]!!.jsonObject
        assertEquals("json_schema", rf["type"]!!.jsonPrimitive.content)
        val schema = rf["json_schema"]!!.jsonObject
        assertEquals("fot_result", schema["name"]!!.jsonPrimitive.content)
        assertEquals(true, schema["strict"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(2, schema["schema"]!!.jsonObject["required"]!!.jsonArray.size)

        assertEquals("CONNECTED", svc.health().openRouterStatus)
        assertEquals(1, svc.budget.usage().requestsInWindow)
        assertEquals(0.00012, svc.costMonitor.totalCostUsd(), 1e-12)
        val audit = svc.auditSink.entries().single()
        assertEquals("acme/safe", audit.modelId)
        assertEquals("OK", audit.status.name)
        assertFalse(audit.toString().contains("Summarize visible synthetic evidence only."))
        assertFalse(audit.toString().contains(apiKey))
        assertTrue(audit.sentFieldSummary.contains("provider.data_collection=deny"))
        assertTrue(audit.sentFieldSummary.contains("provider.zdr=true"))
    }

    @Test
    fun fallback_is_explicit_sent_as_models_array_and_reported_as_fallback_used() {
        enqueueDiscovery(listOf("acme/a" to 0.5e-6, "acme/b" to 2e-6), denyModels = setOf("acme/a", "acme/b"), zdrModels = emptySet())
        server.enqueue(MockResponse().setResponseCode(200).setBody(completionBody(model = "acme/b", provider = "p-deny")))
        val svc = service()
        val payload = svc.handleExecute(structuredRequest(privacy = PrivacyPolicy(dataCollectionDeny = true, allowFallbacks = true), id = "req-fallback"))
        val result = payload.result!!
        assertEquals(AiExecutionStatus.FALLBACK_USED, result.status)
        assertEquals("acme/b", result.modelId)
        assertEquals(listOf("acme/a", "acme/b"), result.fallbackChain)
        assertTrue(result.warnings.any { it.contains("fallback") })
        repeat(2 + 2) { server.takeRequest() } // models, zdr, two endpoints
        val body = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("acme/a", body["model"]!!.jsonPrimitive.content)
        val models = body["models"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("acme/a", "acme/b"), models)
        assertTrue(body["provider"]!!.jsonObject["allow_fallbacks"]!!.jsonPrimitive.content.toBoolean())
        val audit = svc.auditSink.entries().single()
        assertEquals("acme/a", audit.fallbackFrom)
        assertEquals(AiExecutionStatus.FALLBACK_USED, audit.status)
    }

    @Test
    fun privacy_unverified_or_unavailable_models_are_excluded_before_any_chat_call() {
        // Only model lacks verified deny support.
        enqueueDiscovery(listOf("acme/nopriv" to 0.1e-6), denyModels = emptySet(), zdrModels = emptySet())
        val svc = service()
        val payload = svc.handleExecute(structuredRequest(id = "req-priv"))
        val result = payload.result!!
        assertEquals(AiExecutionStatus.NOT_CONFIGURED, result.status)
        assertEquals("MODEL_NOT_AVAILABLE", result.error!!.code)
        assertTrue(result.error!!.message.contains("data_collection=deny"))
        assertEquals(3, server.requestCount) // discovery only, no chat/completions

        // ZDR requested while endpoint verifies deny but not zdr.
        enqueueDiscovery(listOf("acme/denyonly" to 0.1e-6), denyModels = setOf("acme/denyonly"), zdrModels = emptySet())
        val svc2 = service()
        val zdrPayload = svc2.handleExecute(structuredRequest(id = "req-zdr", privacy = PrivacyPolicy(dataCollectionDeny = true, zeroDataRetention = true)))
        assertEquals("MODEL_NOT_AVAILABLE", zdrPayload.result!!.error!!.code)
        assertTrue(zdrPayload.result!!.error!!.message.contains("zdr=true"))
        assertEquals(3, server.requestCount - 3)
    }

    @Test
    fun rate_limit_retries_are_bounded_and_auth_and_credit_failures_do_not_retry() {
        // 429 then success.
        enqueueDiscovery()
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "0").setBody("""{"error":{"message":"rate limited","metadata":{"error_type":"rate_limit"}}}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody(completionBody()))
        val svc = service()
        val ok = svc.handleExecute(structuredRequest(id = "r-429"))
        assertEquals(AiExecutionStatus.OK, ok.result!!.status)
        assertEquals(3 + 2, server.requestCount)

        // 401 never retried.
        enqueueDiscovery()
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"bad key"}}"""))
        val svc401 = service()
        val before401 = server.requestCount
        val auth = svc401.handleExecute(structuredRequest(id = "r-401"))
        assertEquals(AiExecutionStatus.AUTH_FAILED, auth.result!!.status)
        assertEquals("AUTH_FAILED", auth.result!!.error!!.code)
        assertEquals(401, auth.result!!.error!!.httpStatus)
        assertEquals(4, server.requestCount - before401)

        // 402 credits exhausted never retried.
        enqueueDiscovery()
        server.enqueue(MockResponse().setResponseCode(402).setBody("""{"error":{"message":"insufficient credits"}}"""))
        val svc402 = service()
        val before402 = server.requestCount
        val credits = svc402.handleExecute(structuredRequest(id = "r-402"))
        assertEquals(AiExecutionStatus.BUDGET_EXCEEDED, credits.result!!.status)
        assertEquals("INSUFFICIENT_CREDITS", credits.result!!.error!!.code)
        assertEquals(4, server.requestCount - before402)
    }

    @Test
    fun server_errors_retry_up_to_limit_then_return_unavailable_and_malformed_output_fails() {
        enqueueDiscovery()
        repeat(3) { server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"upstream down"}}""")) }
        val svc = service(maxRetries = 2)
        val unavailable = svc.handleExecute(structuredRequest(id = "r-503"))
        assertEquals(AiExecutionStatus.UNAVAILABLE, unavailable.result!!.status)
        assertEquals("HTTP_503", unavailable.result!!.error!!.code)
        assertEquals(3 + 3, server.requestCount)
        assertFalse(svc.health().openRouterStatus == "CONNECTED")

        enqueueDiscovery()
        server.enqueue(MockResponse().setResponseCode(200).setBody("not-json-at-all"))
        val svcMalformed = service()
        val malformed = svcMalformed.handleExecute(structuredRequest(id = "r-malformed"))
        assertEquals(AiExecutionStatus.ERROR, malformed.result!!.status)
        assertEquals("MALFORMED_RESPONSE", malformed.result!!.error!!.code)
    }

    @Test
    fun timeout_is_reported_and_never_retried_beyond_limit() {
        enqueueDiscovery()
        repeat(2) {
            server.enqueue(MockResponse().setResponseCode(200).setBody(completionBody()).setBodyDelay(3, TimeUnit.SECONDS).setHeadersDelay(3, TimeUnit.SECONDS))
        }
        val svc = service(maxRetries = 1, timeoutMs = 250)
        val payload = svc.handleExecute(structuredRequest(id = "r-timeout"))
        assertEquals(AiExecutionStatus.TIMEOUT, payload.result!!.status)
        assertEquals("TIMEOUT", payload.result!!.error!!.code)
        assertEquals(3 + 2, server.requestCount)
        assertEquals("CONFIGURED", svc.health().openRouterStatus)
    }

    @Test
    fun budget_exhaustion_blocks_second_request_without_network_call() {
        enqueueDiscovery(listOf("acme/a" to 0.5e-6, "acme/b" to 0.6e-6), denyModels = setOf("acme/a", "acme/b"), zdrModels = emptySet())
        server.enqueue(MockResponse().setResponseCode(200).setBody(completionBody(model = "acme/a")))
        // Second completion response would be used only if the budget check failed.
        server.enqueue(MockResponse().setResponseCode(200).setBody(completionBody(model = "acme/a")))
        val svc = service(budget = BudgetPolicy(maxRequestsPerWindow = 1, maxCostUsdPerWindow = 10.0))
        val first = svc.handleExecute(structuredRequest(privacy = PrivacyPolicy(dataCollectionDeny = true, allowFallbacks = false), id = "r-1"))
        assertEquals(AiExecutionStatus.OK, first.result!!.status)
        val afterFirst = server.requestCount
        val second = svc.handleExecute(structuredRequest(privacy = PrivacyPolicy(dataCollectionDeny = true, allowFallbacks = false), id = "r-2"))
        assertEquals(AiExecutionStatus.BUDGET_EXCEEDED, second.result!!.status)
        assertEquals("BUDGET_EXCEEDED", second.result!!.error!!.code)
        assertTrue(second.result!!.error!!.message.contains("Request budget exhausted"))
        assertEquals(afterFirst, server.requestCount)
    }

    @Test
    fun http_server_enforces_auth_body_limits_and_contract_with_android_client() {
        val svc = service(key = null)
        val gateway = GatewayHttpServer(svc, token = "tok-123", maxBodyBytes = 16_384)
        gateway.start("127.0.0.1", 0)
        val base = "http://127.0.0.1:${gateway.boundPort}"
        val http = testClient(5_000)
        try {
            http.newCall(Request.Builder().url("$base/health").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val obj = json.parseToJsonElement(resp.body!!.string()).jsonObject
                assertEquals("IMPLEMENTED", obj["gateway"]!!.jsonPrimitive.content)
                assertEquals("NOT_CONFIGURED", obj["openRouterStatus"]!!.jsonPrimitive.content)
            }
            http.newCall(Request.Builder().url("$base/v1/models").get().build()).execute().use { resp ->
                assertEquals(401, resp.code)
            }
            http.newCall(Request.Builder().url("$base/v1/models").header("Authorization", "Bearer wrong").get().build()).execute().use { resp ->
                assertEquals(401, resp.code)
            }
            http.newCall(Request.Builder().url("$base/v1/models").header("Authorization", "Bearer tok-123").get().build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val obj = json.parseToJsonElement(resp.body!!.string()).jsonObject
                assertEquals("PROVIDER_NOT_CONFIGURED", obj["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
            }
            http.newCall(Request.Builder().url("$base/v1/execute").post("{}".toRequestBody("application/json".toMediaType())).build()).execute().use { resp ->
                assertEquals(401, resp.code)
            }
            http.newCall(Request.Builder().url("$base/v1/execute").header("Authorization", "Bearer tok-123").post("{bad".toRequestBody("application/json".toMediaType())).build()).execute().use { resp ->
                assertEquals(400, resp.code)
                assertTrue(resp.body!!.string().contains("INVALID_REQUEST"))
            }
            val big = "x".repeat(17_000).toRequestBody("application/json".toMediaType())
            http.newCall(Request.Builder().url("$base/v1/execute").header("Authorization", "Bearer tok-123").post(big).build()).execute().use { resp ->
                assertEquals(413, resp.code)
            }
            val requestJson = json.encodeToString(AiExecutionRequest.serializer(), structuredRequest("http-1"))
            http.newCall(Request.Builder().url("$base/v1/execute").header("Authorization", "Bearer tok-123").post(requestJson.toRequestBody("application/json".toMediaType())).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val obj = json.parseToJsonElement(resp.body!!.string()).jsonObject
                assertEquals("NOT_CONFIGURED", obj["result"]!!.jsonObject["status"]!!.jsonPrimitive.content)
                assertFalse(obj.toString().contains(apiKey))
            }
            http.newCall(Request.Builder().url("$base/unknown").get().build()).execute().use { resp -> assertEquals(404, resp.code) }
            http.newCall(Request.Builder().url("$base/health").post("".toRequestBody()).build()).execute().use { resp -> assertEquals(405, resp.code) }

            // Contract test: Android-side P23GatewayHttpClient talks to the real gateway HTTP server (loopback, mock service).
            val client = P23GatewayHttpClient(base, Secret("tok-123"), testClient(5_000))
            val health = client.health()
            assertTrue(health is RemoteCallResult.Success)
            assertEquals("NOT_CONFIGURED", (health as RemoteCallResult.Success).value.openRouterStatus)
            val models = client.listModels()
            assertTrue(models is RemoteCallResult.Success)
            val payload = (models as RemoteCallResult.Success).value
            assertEquals("PROVIDER_NOT_CONFIGURED", payload.error!!.code)
            val exec = client.execute(structuredRequest("http-client-1"))
            assertTrue(exec is RemoteCallResult.Success)
            assertEquals(AiExecutionStatus.NOT_CONFIGURED, (exec as RemoteCallResult.Success).value.result!!.status)
            val noToken = P23GatewayHttpClient(base, null, testClient(5_000))
            val unauthorized = noToken.health()
            assertTrue(unauthorized is RemoteCallResult.Success) // /health is reachable without token
            val unauthorizedModels = noToken.listModels()
            assertTrue(unauthorizedModels is RemoteCallResult.Failure)
            assertEquals(401, (unauthorizedModels as RemoteCallResult.Failure).httpStatus)
        } finally {
            gateway.stop()
        }
    }
}
