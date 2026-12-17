package com.fot.services.gateway

import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.GatewayErrorPayload
import com.fot.core.p23.ai.GatewayModelsPayload
import com.fot.core.p23.ai.RemoteCallResult
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Hardened JDK HttpServer exposing GET /health, GET /v1/models and POST /v1/execute.
 *
 * Security controls: mandatory bearer authentication (always for remote binds), fail-closed
 * startup without a token, bounded worker pool and queue with overload rejection, per-client
 * token-bucket rate limit, body size limit, Host/Origin validation, request timeouts, constant-time
 * token comparison, secret redaction and secret-free access audit records. No CORS, no directory
 * access, no debug endpoints and no request/response body logging.
 */
class GatewayHttpServer(
    private val service: GatewayService,
    private val token: String? = null,
    private val maxBodyBytes: Int = 262_144,
    private val security: GatewaySecurityConfig = GatewaySecurityConfig(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var server: HttpServer? = null
    private var executor: ThreadPoolExecutor? = null
    private var scheduler: ScheduledExecutorService? = null
    private val rateLimiter = GatewayRateLimiter(security.requestsPerMinute, security.burst, clock)
    private val activeHandlers = Semaphore(security.maxConcurrency)
    private val traceCounter = AtomicLong(1L)
    private val accessLog = ArrayList<GatewayAccessEntry>()
    private val workerIds = AtomicInteger(1)

    @Volatile
    private var serverLoopback: Boolean = true
    @Volatile
    private var boundHostHeader: String = "127.0.0.1"
    var boundPort: Int = -1
        private set
    val exposedPort: Int get() = boundPort

    fun start(host: String = "127.0.0.1", port: Int = 8787) {
        if (server != null) return
        val loopback = GatewayStartupGuard.validate(host, token, security)
        val http = HttpServer.create(InetSocketAddress(host, port), 0)
        val pool = ThreadPoolExecutor(
            security.maxConcurrency,
            security.maxConcurrency,
            30L,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(security.queueCapacity),
            ThreadFactory { r -> Thread(r, "fot-gateway-http-${workerIds.getAndIncrement()}").apply { isDaemon = true } },
            ThreadPoolExecutor.CallerRunsPolicy(),
        ).apply { allowCoreThreadTimeOut(true) }
        val timeoutScheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "fot-gateway-timeout").apply { isDaemon = true }
        }
        http.executor = pool
        http.createContext("/health") { ex -> dispatch(ex, "/health") { handleHealth(ex) } }
        http.createContext("/v1/models") { ex -> dispatch(ex, "/v1/models") { handleModels(ex) } }
        http.createContext("/v1/execute") { ex -> dispatch(ex, "/v1/execute") { handleExecute(ex) } }
        http.createContext("/") { ex -> dispatch(ex, ex.requestURI.path ?: "/") { send(ex, 404, errorJson("NOT_FOUND", "Unknown gateway path."), "NOT_FOUND") } }
        serverLoopback = loopback
        boundHostHeader = host.trim().trim('[', ']').lowercase()
        scheduler = timeoutScheduler
        executor = pool
        http.start()
        server = http
        boundPort = http.address.port
    }

    fun stop() {
        server?.stop(0)
        server = null
        executor?.shutdownNow()
        executor = null
        scheduler?.shutdownNow()
        scheduler = null
    }

    @Synchronized
    fun accessLog(): List<GatewayAccessEntry> = accessLog.toList()

    private data class TraceState(
        val traceId: String,
        val method: String,
        val path: String,
        val startedNanos: Long,
        val atMs: Long,
        val clientKey: String,
        var completed: Boolean = false,
        var status: Int = 500,
        var outcome: String = "ERROR",
    )

    private fun dispatch(ex: HttpExchange, path: String, handler: () -> Unit) {
        val startedNanos = System.nanoTime()
        val atMs = clock()
        val providedTrace = ex.requestHeaders.getFirst("X-Request-Id")?.takeIf { it.matches(Regex("[A-Za-z0-9._-]{1,64}")) }
        val traceId = providedTrace ?: "gw-${atMs.toString(36)}-${traceCounter.getAndIncrement()}-${UUID.randomUUID().toString().take(8)}"
        val clientKey = SecretRedactor.opaqueClientKey(ex.requestHeaders.getFirst("Authorization"), ex.remoteAddress?.address?.hostAddress)
        val trace = TraceState(traceId, ex.requestMethod ?: "GET", path, startedNanos, atMs, clientKey)
        ex.setAttribute(TRACE_ATTR, trace)
        ex.responseHeaders.set("X-Request-Id", traceId)
        ex.responseHeaders.set("Referrer-Policy", "no-referrer")
        var timedOut = false
        var watchdog: java.util.concurrent.ScheduledFuture<*>? = null
        val finished = AtomicBoolean(false)
        if (!activeHandlers.tryAcquire()) {
            runCatching { send(ex, 503, errorJson("OVERLOADED", "Gateway is at its bounded concurrency limit."), "OVERLOADED") }
            ex.close()
            recordTrace(trace)
            return
        }
        try {
            if (!validHost(ex) || !validOrigin(ex)) {
                runCatching { send(ex, 403, errorJson("FORBIDDEN_HOST_OR_ORIGIN", "Host or Origin is not allowed by gateway policy."), "FORBIDDEN") }
                return
            }
            if (!rateLimiter.tryAcquire(clientKey)) {
                ex.responseHeaders.set("Retry-After", "1")
                runCatching { send(ex, 429, errorJson("RATE_LIMITED", "Gateway rate limit exceeded."), "RATE_LIMITED") }
                return
            }
            val task = scheduler?.schedule({
                timedOut = true
                runCatching { ex.close() }
            }, security.requestTimeoutMs, TimeUnit.MILLISECONDS)
            watchdog = task
            handler()
            if (timedOut) {
                runCatching { send(ex, 408, errorJson("REQUEST_TIMEOUT", "Gateway request exceeded ${security.requestTimeoutMs} ms."), "TIMEOUT") }
            }
        } catch (error: Throwable) {
            // Never return exception text or upstream bodies; only a generic, redacted error.
            runCatching {
                if (!timedOut) send(ex, 500, errorJson("INTERNAL_ERROR", "Gateway request failed safely."), "ERROR")
            }
        } finally {
            watchdog?.cancel(false)
            runCatching { ex.close() }
            activeHandlers.release()
            recordTrace(trace)
        }
    }

    private fun recordTrace(trace: TraceState) {
        if (trace.completed) return
        trace.completed = true
        val entry = GatewayAccessEntry(
            traceId = trace.traceId,
            method = trace.method,
            path = trace.path,
            status = trace.status,
            outcome = trace.outcome,
            durationMs = ((System.nanoTime() - trace.startedNanos) / 1_000_000L).coerceAtLeast(0L),
            clientKey = trace.clientKey,
            atMs = trace.atMs,
        )
        synchronized(this) {
            accessLog.add(entry)
            if (accessLog.size > 1_000) accessLog.removeAt(0)
        }
    }

    private fun handleHealth(ex: HttpExchange) {
        if (ex.requestMethod != "GET") return send(ex, 405, errorJson("METHOD_NOT_ALLOWED", "Use GET /health."), "METHOD_NOT_ALLOWED")
        send(ex, 200, json.encodeToString(service.health()), "OK")
    }

    private fun handleModels(ex: HttpExchange) {
        if (ex.requestMethod != "GET") return send(ex, 405, errorJson("METHOD_NOT_ALLOWED", "Use GET /v1/models."), "METHOD_NOT_ALLOWED")
        if (!authorized(ex)) return send(ex, 401, errorJson("UNAUTHORIZED", "Missing or invalid gateway bearer token."), "UNAUTHORIZED")
        when (val call = service.discoverModels()) {
            is RemoteCallResult.Success -> send(ex, 200, json.encodeToString(call.value), "OK")
            is RemoteCallResult.Failure -> send(
                ex,
                200,
                json.encodeToString(GatewayModelsPayload(call.code, null, GatewayErrorPayload(call.code, call.message, call.errorType, call.httpStatus, call.retryable, call.retryAfterMs))),
                "UPSTREAM_ERROR",
            )
        }
    }

    private fun handleExecute(ex: HttpExchange) {
        if (ex.requestMethod != "POST") return send(ex, 405, errorJson("METHOD_NOT_ALLOWED", "Use POST /v1/execute."), "METHOD_NOT_ALLOWED")
        if (!authorized(ex)) return send(ex, 401, errorJson("UNAUTHORIZED", "Missing or invalid gateway bearer token."), "UNAUTHORIZED")
        val contentType = ex.requestHeaders.getFirst("Content-Type")?.lowercase().orEmpty()
        if (!contentType.startsWith("application/json")) {
            return send(ex, 415, errorJson("UNSUPPORTED_MEDIA_TYPE", "Content-Type must be application/json."), "UNSUPPORTED_MEDIA_TYPE")
        }
        val declared = ex.requestHeaders.getFirst("Content-Length")?.toLongOrNull()
        if (declared != null && (declared < 0L || declared > maxBodyBytes)) {
            return send(ex, 413, errorJson("PAYLOAD_TOO_LARGE", "Request body exceeds $maxBodyBytes bytes."), "PAYLOAD_TOO_LARGE")
        }
        val body = ex.requestBody.readNBytes(maxBodyBytes + 1)
        if (body.size > maxBodyBytes) {
            return send(ex, 413, errorJson("PAYLOAD_TOO_LARGE", "Request body exceeds $maxBodyBytes bytes."), "PAYLOAD_TOO_LARGE")
        }
        val text = body.toString(Charsets.UTF_8)
        val request = runCatching { json.decodeFromString(AiExecutionRequest.serializer(), text) }.getOrNull()
            ?: return send(ex, 400, errorJson("INVALID_REQUEST", "Body is not a valid AiExecutionRequest."), "INVALID_REQUEST")
        val payload = service.handleExecute(request)
        send(ex, 200, json.encodeToString(payload), "OK")
    }

    private fun authorized(ex: HttpExchange): Boolean {
        val expected = token?.trim()?.takeIf { it.isNotBlank() }
        if (expected == null) return serverLoopback && security.allowUnauthenticatedLoopback
        val header = ex.requestHeaders.getFirst("Authorization") ?: return false
        if (!header.startsWith("Bearer ")) return false
        val supplied = header.removePrefix("Bearer ").trim()
        if (supplied.isEmpty()) return false
        return MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), supplied.toByteArray(Charsets.UTF_8))
    }

    private fun validHost(ex: HttpExchange): Boolean {
        val host = safeHostHeader(ex.requestHeaders.getFirst("Host")) ?: return false
        if (host == boundHostHeader) return true
        if (security.allowedHosts.any { it.equals(host, ignoreCase = true) }) return true
        if (serverLoopback) {
            return host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "0:0:0:0:0:0:0:1"
        }
        if (boundHostHeader == "0.0.0.0" || boundHostHeader == "::") return true
        return false
    }

    private fun validOrigin(ex: HttpExchange): Boolean {
        val origins = ex.requestHeaders["Origin"] ?: return true
        if (origins.isEmpty()) return true
        if (security.allowedOrigins.isEmpty()) return false
        return origins.all { origin -> security.allowedOrigins.any { it.equals(origin, ignoreCase = true) } }
    }

    private fun send(ex: HttpExchange, status: Int, body: String, outcome: String = "OK") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.responseHeaders.set("Cache-Control", "no-store")
        ex.responseHeaders.set("X-Content-Type-Options", "nosniff")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
        recordSend(ex, status, outcome)
    }

    private fun recordSend(ex: HttpExchange, status: Int, outcome: String) {
        val trace = ex.getAttribute(TRACE_ATTR) as? TraceState ?: return
        trace.status = status
        trace.outcome = outcome
    }

    private fun errorJson(code: String, message: String): String =
        json.encodeToString(GatewayErrorPayload(code, SecretRedactor.redact(message)))

    companion object {
        private const val TRACE_ATTR = "fot.gateway.trace"
    }
}

