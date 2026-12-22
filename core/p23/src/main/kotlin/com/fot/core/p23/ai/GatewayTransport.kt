package com.fot.core.p23.ai

import com.fot.core.common.Secret
import com.fot.core.p23.common.IntegrationStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

@Serializable
data class GatewayHealthPayload(
    val gateway: String,
    val openRouterStatus: String,
    val modelsCached: Int,
    val detail: String,
    val serverTimeMs: Long,
)

@Serializable
data class GatewayErrorPayload(
    val code: String,
    val message: String,
    val errorType: String? = null,
    val httpStatus: Int? = null,
    val retryable: Boolean = false,
    val retryAfterMs: Long? = null,
)

@Serializable
data class GatewayModelsPayload(
    val status: String,
    val snapshot: ModelRegistrySnapshot? = null,
    val error: GatewayErrorPayload? = null,
)

@Serializable
data class GatewayExecutePayload(
    val status: String,
    val result: AiExecutionResult? = null,
    val error: GatewayErrorPayload? = null,
)

sealed interface RemoteCallResult<out T> {
    data class Success<T>(val value: T) : RemoteCallResult<T>
    data class Failure(
        val code: String,
        val message: String,
        val httpStatus: Int? = null,
        val retryable: Boolean = false,
        val errorType: String? = null,
        val retryAfterMs: Long? = null,
    ) : RemoteCallResult<Nothing>
}

interface AiGatewayClient {
    val configured: Boolean
    val baseUrl: String
    fun health(): RemoteCallResult<GatewayHealthPayload>
    fun listModels(): RemoteCallResult<GatewayModelsPayload>
    fun execute(request: AiExecutionRequest): RemoteCallResult<GatewayExecutePayload>
}

/**
 * Pure-JVM HTTP client for the FOT AI gateway. The client never holds an OpenRouter key; it can
 * hold only an optional in-memory gateway bearer token ([Secret]). Android callers must use an
 * HTTPS gateway URL (cleartext loopback is allowed only for local JVM tests).
 */
class P23GatewayHttpClient(
    rawBaseUrl: String,
    private val token: Secret<String>? = null,
    private val okHttpClient: OkHttpClient = defaultClient(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) : AiGatewayClient {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val normalizedBase: String = rawBaseUrl.trim().trimEnd('/')
    private val urlProblem: String? = validateBaseUrl(normalizedBase)

    override val configured: Boolean get() = normalizedBase.isNotBlank() && urlProblem == null
    override val baseUrl: String get() = normalizedBase
    val configurationProblem: String? get() = if (normalizedBase.isBlank()) "Gateway URL is not configured." else urlProblem

    override fun health(): RemoteCallResult<GatewayHealthPayload> = get("/health", GatewayHealthPayload.serializer())

    override fun listModels(): RemoteCallResult<GatewayModelsPayload> = get("/v1/models", GatewayModelsPayload.serializer())

    override fun execute(request: AiExecutionRequest): RemoteCallResult<GatewayExecutePayload> {
        if (!configured) return RemoteCallResult.Failure("GATEWAY_NOT_CONFIGURED", configurationProblem ?: "Gateway is not configured.")
        val bodyText = json.encodeToString(request)
        val builder = Request.Builder()
            .url(normalizedBase + "/v1/execute")
            .post(bodyText.toRequestBody(JSON_MEDIA))
        token?.let { builder.header("Authorization", "Bearer ${it.reveal()}") }
        val timeoutMs = (request.timeoutMs + 5_000L).coerceIn(2_000L, 120_000L)
        val client = okHttpClient.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        return runCall(client, builder.build()) { text ->
            val payload = json.decodeFromString(GatewayExecutePayload.serializer(), text)
            if (payload.result != null) RemoteCallResult.Success(payload)
            else RemoteCallResult.Failure(
                code = payload.error?.code ?: payload.status,
                message = payload.error?.message ?: "Gateway returned no execution result (${payload.status}).",
                httpStatus = payload.error?.httpStatus,
                retryable = payload.error?.retryable ?: false,
                errorType = payload.error?.errorType,
                retryAfterMs = payload.error?.retryAfterMs,
            )
        }
    }

    private fun <T> get(path: String, serializer: kotlinx.serialization.KSerializer<T>): RemoteCallResult<T> {
        if (!configured) return RemoteCallResult.Failure("GATEWAY_NOT_CONFIGURED", configurationProblem ?: "Gateway is not configured.")
        val builder = Request.Builder().url(normalizedBase + path).get()
        token?.let { builder.header("Authorization", "Bearer ${it.reveal()}") }
        return runCall(okHttpClient, builder.build()) { text ->
            RemoteCallResult.Success(json.decodeFromString(serializer, text))
        }
    }

    private fun <T> runCall(client: OkHttpClient, request: Request, parser: (String) -> RemoteCallResult<T>): RemoteCallResult<T> {
        return try {
            client.newCall(request).execute().use { response ->
                // A server that never ends its answer must not fill the memory of the phone.
                if (response.body?.source()?.request(MAX_ANSWER_BYTES + 1) == true) return RemoteCallResult.Failure("SIZE_LIMIT", "The gateway answer is larger than ${MAX_ANSWER_BYTES / 1_000_000} MB.", response.code)
                val text = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    runCatching { parser(text) }.getOrElse { RemoteCallResult.Failure("GATEWAY_BAD_RESPONSE", "Malformed gateway response: ${it.message}", response.code) }
                } else {
                    val parsed = runCatching { json.decodeFromString(GatewayErrorPayload.serializer(), text) }.getOrNull()
                    if (parsed != null) {
                        RemoteCallResult.Failure(parsed.code, parsed.message, parsed.httpStatus ?: response.code, parsed.retryable, parsed.errorType, parsed.retryAfterMs)
                    } else {
                        RemoteCallResult.Failure("HTTP_${response.code}", "Gateway request failed with HTTP ${response.code}.", response.code, retryable = response.code == 429 || response.code >= 500)
                    }
                }
            }
        } catch (timeout: SocketTimeoutException) {
            RemoteCallResult.Failure("TIMEOUT", "Gateway request timed out.", retryable = true)
        } catch (io: IOException) {
            RemoteCallResult.Failure("NETWORK_ERROR", "Gateway request failed: ${io.javaClass.simpleName}", retryable = true)
        }
    }

    companion object {
        const val MAX_ANSWER_BYTES = 4_000_000L
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            // The token and the research text go to the address that the owner typed and to no other.
            .followRedirects(false).followSslRedirects(false)
            .build()

        /** Android network security is TLS-only; loopback HTTP is allowed only for local JVM tests. */
        fun validateBaseUrl(url: String): String? {
            if (url.isBlank()) return "Gateway URL is empty."
            return try {
                val parsed = url.toHttpUrlOrNull() ?: return "Gateway URL is not a valid http(s) URL."
                if (parsed.isHttps) return null
                val host = parsed.host
                if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]") return null
                "Gateway URL must use HTTPS on Android. Cleartext HTTP is allowed only for loopback tests."
            } catch (e: IllegalArgumentException) {
                "Gateway URL is not a valid http(s) URL."
            }
        }
    }
}

/** Local default state when no gateway is configured. Reports NOT CONFIGURED and makes no call. */
object NotConfiguredGatewayClient : AiGatewayClient {
    override val configured: Boolean = false
    override val baseUrl: String = ""
    override fun health(): RemoteCallResult<GatewayHealthPayload> = RemoteCallResult.Failure("GATEWAY_NOT_CONFIGURED", "No FOT AI gateway URL is configured. OpenRouter key stays server-side.")
    override fun listModels(): RemoteCallResult<GatewayModelsPayload> = RemoteCallResult.Failure("GATEWAY_NOT_CONFIGURED", "No FOT AI gateway URL is configured.")
    override fun execute(request: AiExecutionRequest): RemoteCallResult<GatewayExecutePayload> = RemoteCallResult.Failure("GATEWAY_NOT_CONFIGURED", "No FOT AI gateway URL is configured.")
    val status: IntegrationStatus get() = IntegrationStatus.NOT_CONFIGURED
}
