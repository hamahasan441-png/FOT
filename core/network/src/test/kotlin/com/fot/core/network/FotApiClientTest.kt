package com.fot.core.network

import com.fot.core.common.ErrorCategory
import com.fot.core.common.FixedClock
import com.fot.core.common.FotResult
import com.fot.core.common.InMemoryDiagnosticsSink
import com.fot.core.common.StructuredLogger
import com.fot.core.network.contract.DeviceRegistrationRequestDto
import com.fot.core.network.contract.DeviceRegistrationResponseDto
import com.fot.core.network.contract.RefreshRegistrationRequestDto
import com.fot.core.network.contract.RevokeRegistrationRequestDto
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.net.URI
import java.util.concurrent.TimeUnit

class FotApiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var sink: InMemoryDiagnosticsSink
    private lateinit var logger: StructuredLogger
    private lateinit var api: FotApi
    private val delays = mutableListOf<Long>()

    @Before
    fun setUp() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverCertificates = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientCertificates = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer()
        server.useHttps(serverCertificates.sslSocketFactory(), false)
        server.start()
        sink = InMemoryDiagnosticsSink()
        logger = StructuredLogger(sink, FixedClock)
        client = FotHttpClientFactory.create(logger).newBuilder()
            .sslSocketFactory(clientCertificates.sslSocketFactory(), clientCertificates.trustManager)
            .build()
        api = FotRetrofitFactory.create(server.url("/").toString(), client)
        delays.clear()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun clientWith(maxAttempts: Int = 2, delaySink: MutableList<Long> = delays): FotApiClient =
        FotApiClient(api = api, logger = logger, sleeper = { delaySink.add(it) }, maxSafeGetAttempts = maxAttempts)

    private fun jsonResponse(code: Int, body: String): MockResponse =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun errorEnvelope(code: String, message: String, correlationId: String? = null, retryable: Boolean = false): String =
        buildString {
            append("{\"error\":{\"code\":\"$code\",\"message\":\"$message\",\"retryable\":$retryable")
            if (correlationId != null) append(",\"correlationId\":\"$correlationId\"")
            append("}}")
        }

    private fun registrationRequest(): DeviceRegistrationRequestDto = DeviceRegistrationRequestDto(
        installId = "inst_abc123",
        appVersion = "0.2.0-phase2",
        publicKeySpkiHex = "3059301306072a8648ce3d0201",
        algorithm = "EC_P256",
        proofOfPossessionHex = "3045022100deadbeef",
    )

    @Test
    fun health_success_maps_typed_body() = runBlocking {
        server.enqueue(
            jsonResponse(
                200,
                """{"status":"ok","contractVersion":"v1","serverTimeEpochMs":1797292800000,"services":{"risk":"NOT_CONFIGURED"},"unknownField":1}""",
            ),
        )
        val result = clientWith().health()
        assertTrue(result is FotResult.Success)
        val body = (result as FotResult.Success).value
        assertEquals("ok", body.status)
        assertEquals("NOT_CONFIGURED", body.services["risk"])
        assertEquals(1, server.requestCount)
        assertEquals("/v1/health", server.takeRequest().path)
    }

    @Test
    fun safe_get_retries_retryable_5xx_with_backoff_then_succeeds() = runBlocking {
        server.enqueue(jsonResponse(500, errorEnvelope("INTERNAL", "Service temporarily unavailable.", retryable = true)))
        server.enqueue(jsonResponse(503, errorEnvelope("UPSTREAM", "Service temporarily unavailable.", retryable = true)))
        server.enqueue(jsonResponse(200, """{"status":"ok","contractVersion":"v1","serverTimeEpochMs":1}"""))
        val result = clientWith(maxAttempts = 3).health()
        assertTrue(result is FotResult.Success)
        assertEquals(3, server.requestCount)
        assertEquals(listOf(250L, 500L), delays)
    }

    @Test
    fun safe_get_does_not_retry_unauthorized() = runBlocking {
        server.enqueue(jsonResponse(401, errorEnvelope("INSTALLATION_REVOKED", "This installation was revoked.", correlationId = "corr-401", retryable = false)))
        val result = clientWith(maxAttempts = 3).health()
        assertTrue(result is FotResult.Failure)
        val error = (result as FotResult.Failure).error
        assertEquals(ErrorCategory.UNAUTHORIZED, error.category)
        assertEquals("INSTALLATION_REVOKED", error.code)
        assertEquals("This installation was revoked.", error.message)
        assertEquals("corr-401", error.correlationId)
        assertFalse(error.retryable)
        assertEquals(1, server.requestCount)
        assertTrue(delays.isEmpty())
    }

    @Test
    fun safe_get_rate_limited_exhausts_attempts_and_keeps_correlation_id() = runBlocking {
        server.enqueue(jsonResponse(429, errorEnvelope("RATE_LIMITED", "Too many requests.", correlationId = "corr-429", retryable = true)).setHeader("Retry-After", "2"))
        server.enqueue(jsonResponse(429, errorEnvelope("RATE_LIMITED", "Too many requests.", correlationId = "corr-429", retryable = true)))
        val result = clientWith(maxAttempts = 2).health()
        assertTrue(result is FotResult.Failure)
        val error = (result as FotResult.Failure).error
        assertEquals(ErrorCategory.RATE_LIMITED, error.category)
        assertTrue(error.retryable)
        assertEquals("corr-429", error.correlationId)
        assertEquals(2, server.requestCount)
        assertEquals(listOf(250L), delays)
    }

    @Test
    fun post_registration_is_never_retried() = runBlocking {
        server.enqueue(jsonResponse(500, errorEnvelope("INTERNAL", "Service temporarily unavailable.", retryable = true)))
        val result = clientWith(maxAttempts = 3).register(registrationRequest())
        assertTrue(result is FotResult.Failure)
        val error = (result as FotResult.Failure).error
        assertEquals(ErrorCategory.SERVER, error.category)
        assertTrue(error.retryable)
        assertEquals(1, server.requestCount)
        assertTrue(delays.isEmpty())
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/v1/installations/register", recorded.path)
        assertTrue(recorded.body.readUtf8().contains("inst_abc123"))
    }

    @Test
    fun post_registration_success_preserves_token_without_leaking_it_to_logs_or_toString() = runBlocking {
        server.enqueue(
            jsonResponse(
                201,
                """{"installId":"inst_abc123","registrationState":"REGISTERED","deviceToken":"tok_secret_value_123","refreshHandle":"ref_secret_value_456","tokenExpiresAtEpochMs":1799884800000,"serverTimeEpochMs":1797292800000,"contractVersion":"v1"}""",
            ),
        )
        val result = clientWith().register(registrationRequest())
        assertTrue(result is FotResult.Success)
        val dto = (result as FotResult.Success).value
        assertEquals("tok_secret_value_123", dto.deviceToken)
        assertEquals(1, server.requestCount)
        val printed = dto.toString()
        assertFalse(printed.contains("tok_secret_value_123"))
        assertFalse(printed.contains("ref_secret_value_456"))
        assertTrue(printed.contains("deviceToken=[REDACTED]"))
        val allLogs = sink.events().joinToString(" ") { event ->
            event.message + " " + event.fields.entries.joinToString(" ") { "${it.key}=${it.value}" }
        }
        assertFalse(allLogs.contains("tok_secret_value_123"))
        assertFalse(allLogs.contains("ref_secret_value_456"))
        assertFalse(allLogs.contains("deadbeef"))
        assertTrue(allLogs.contains("/v1/installations/register"))
    }

    @Test
    fun refresh_request_toString_redacts_refresh_handle() {
        val request = RefreshRegistrationRequestDto("inst_abc123", "ref_secret_value_456")
        assertFalse(request.toString().contains("ref_secret_value_456"))
        assertTrue(request.toString().contains("refreshHandle=[REDACTED]"))
    }

    @Test
    fun revoke_accepts_empty_204_response() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        val result = clientWith().revoke(RevokeRegistrationRequestDto("inst_abc123", "user_reset"))
        assertTrue(result is FotResult.Success)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun html_error_page_is_not_exposed_in_user_message() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(502).setBody("<html><body><h1>502 Bad Gateway</h1><script>x</script></body></html>"))
        val result = clientWith(maxAttempts = 1).health()
        assertTrue(result is FotResult.Failure)
        val error = (result as FotResult.Failure).error
        assertEquals(ErrorCategory.SERVER, error.category)
        assertEquals("HTTP_502", error.code)
        assertFalse(error.message.contains("<"))
        assertFalse(error.message.contains("html", ignoreCase = true))
    }

    @Test
    fun malformed_json_maps_to_parse_error_without_retry() = runBlocking {
        server.enqueue(jsonResponse(200, "{not-json"))
        val result = clientWith(maxAttempts = 3).health()
        assertTrue(result is FotResult.Failure)
        val error = (result as FotResult.Failure).error
        assertEquals(ErrorCategory.PARSE, error.category)
        assertFalse(error.retryable)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun timeout_maps_to_retryable_timeout_error() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val shortClient = client.newBuilder()
            .callTimeout(350, TimeUnit.MILLISECONDS)
            .readTimeout(350, TimeUnit.MILLISECONDS)
            .connectTimeout(350, TimeUnit.MILLISECONDS)
            .build()
        val shortApi = FotRetrofitFactory.create(server.url("/").toString(), shortClient)
        val apiClient = FotApiClient(api = shortApi, logger = logger, sleeper = { }, maxSafeGetAttempts = 1)
        val result = apiClient.health()
        assertTrue(result is FotResult.Failure)
        val error = (result as FotResult.Failure).error
        assertEquals(ErrorCategory.TIMEOUT, error.category)
        assertTrue(error.retryable)
    }

    @Test
    fun cleartext_request_is_blocked_before_it_reaches_the_network() = runBlocking {
        val plainServer = MockWebServer()
        plainServer.start()
        try {
            val plainApi = Retrofit.Builder()
                .baseUrl(plainServer.url("/"))
                .client(FotHttpClientFactory.create(logger))
                .addConverterFactory(FotJson.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(FotApi::class.java)
            val result = FotApiClient(api = plainApi, logger = logger, sleeper = { }, maxSafeGetAttempts = 3).health()
            assertTrue(result is FotResult.Failure)
            val error = (result as FotResult.Failure).error
            assertEquals(ErrorCategory.TLS, error.category)
            assertEquals("TLS_REQUIRED", error.code)
            assertFalse(error.retryable)
            assertEquals(0, plainServer.requestCount)
        } finally {
            plainServer.shutdown()
        }
    }

    @Test
    fun production_client_and_placeholder_configuration_are_tls_only() {
        val productionClient = FotHttpClientFactory.create(logger)
        assertEquals(listOf(ConnectionSpec.MODERN_TLS), productionClient.connectionSpecs)
        assertFalse(productionClient.followSslRedirects)
        assertFalse(productionClient.followRedirects)
        assertFalse(productionClient.retryOnConnectionFailure)
        assertEquals(ApiConfig.CONNECT_TIMEOUT_SECONDS * 1000, productionClient.connectTimeoutMillis.toLong())
        assertEquals(ApiConfig.READ_TIMEOUT_SECONDS * 1000, productionClient.readTimeoutMillis.toLong())
        assertEquals(ApiConfig.CALL_TIMEOUT_SECONDS * 1000, productionClient.callTimeoutMillis.toLong())
        assertTrue(ApiConfig.PLACEHOLDER_BASE_URL.startsWith("https://"))
        assertTrue(URI(ApiConfig.PLACEHOLDER_BASE_URL).host.endsWith(".invalid"))
        assertTrue(ApiConfig.isPlaceholder(ApiConfig.PLACEHOLDER_BASE_URL))
        assertTrue(ApiConfig.SAFE_METHODS.containsAll(setOf("GET", "HEAD")))
        assertFalse(ApiConfig.SAFE_METHODS.contains("POST"))
        try {
            FotRetrofitFactory.create("http://insecure.example/", productionClient)
            fail("Factory must reject non-HTTPS base URLs")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("HTTPS"))
        }
        assertNotNull(FotRetrofitFactory.create(ApiConfig.PLACEHOLDER_BASE_URL, productionClient))
    }

    @Test
    fun error_mapper_handles_untrusted_certificate_as_tls_error() {
        val mapper = ApiErrorMapper()
        val error = mapper.fromThrowable(javax.net.ssl.SSLHandshakeException("bad cert"))
        assertEquals(ErrorCategory.TLS, error.category)
        assertFalse(error.retryable)
        val dto = DeviceRegistrationResponseDto("inst_1", "REGISTERED", deviceToken = "secret-token", refreshHandle = "secret-refresh", serverTimeEpochMs = 1)
        assertFalse(dto.toString().contains("secret-token"))
        assertFalse(dto.toString().contains("secret-refresh"))
    }
}
