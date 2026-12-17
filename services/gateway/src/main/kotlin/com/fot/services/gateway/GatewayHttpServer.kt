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
import java.util.concurrent.Executors

/**
 * Minimal JDK HttpServer exposing GET /health, GET /v1/models and POST /v1/execute.
 * Optional bearer authentication is enforced when a gateway token is configured.
 * Request bodies are strictly bounded; no CORS, no directory access, no debug endpoints.
 */
class GatewayHttpServer(
    private val service: GatewayService,
    private val token: String? = null,
    private val maxBodyBytes: Int = 262_144,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var server: HttpServer? = null
    var boundPort: Int = -1
        private set

    fun start(host: String = "127.0.0.1", port: Int = 8787) {
        if (server != null) return
        val http = HttpServer.create(InetSocketAddress(host, port), 0)
        http.executor = Executors.newFixedThreadPool(4) { r -> Thread(r, "fot-gateway-http").apply { isDaemon = true } }
        http.createContext("/health") { ex -> handleHealth(ex) }
        http.createContext("/v1/models") { ex -> handleModels(ex) }
        http.createContext("/v1/execute") { ex -> handleExecute(ex) }
        http.createContext("/") { ex -> send(ex, 404, json.encodeToString(GatewayErrorPayload("NOT_FOUND", "Unknown gateway path."))) }
        http.start()
        server = http
        boundPort = http.address.port
    }

    fun stop() {
        server?.stop(0)
        server = null
    }

    private fun handleHealth(ex: HttpExchange) {
        try {
            if (ex.requestMethod != "GET") return send(ex, 405, json.encodeToString(GatewayErrorPayload("METHOD_NOT_ALLOWED", "Use GET /health.")))
            send(ex, 200, json.encodeToString(service.health()))
        } finally {
            ex.close()
        }
    }

    private fun handleModels(ex: HttpExchange) {
        try {
            if (ex.requestMethod != "GET") return send(ex, 405, json.encodeToString(GatewayErrorPayload("METHOD_NOT_ALLOWED", "Use GET /v1/models.")))
            if (!authorized(ex)) return send(ex, 401, json.encodeToString(GatewayErrorPayload("UNAUTHORIZED", "Missing or invalid gateway bearer token.")))
            when (val call = service.discoverModels()) {
                is RemoteCallResult.Success -> send(ex, 200, json.encodeToString(call.value))
                is RemoteCallResult.Failure -> send(
                    ex,
                    200,
                    json.encodeToString(GatewayModelsPayload(call.code, null, GatewayErrorPayload(call.code, call.message, call.errorType, call.httpStatus, call.retryable, call.retryAfterMs))),
                )
            }
        } finally {
            ex.close()
        }
    }

    private fun handleExecute(ex: HttpExchange) {
        try {
            if (ex.requestMethod != "POST") return send(ex, 405, json.encodeToString(GatewayErrorPayload("METHOD_NOT_ALLOWED", "Use POST /v1/execute.")))
            if (!authorized(ex)) return send(ex, 401, json.encodeToString(GatewayErrorPayload("UNAUTHORIZED", "Missing or invalid gateway bearer token.")))
            val declared = ex.requestHeaders.getFirst("Content-Length")?.toLongOrNull()
            if (declared != null && declared > maxBodyBytes) {
                return send(ex, 413, json.encodeToString(GatewayErrorPayload("PAYLOAD_TOO_LARGE", "Request body exceeds $maxBodyBytes bytes.")))
            }
            val body = ex.requestBody.readNBytes(maxBodyBytes + 1)
            if (body.size > maxBodyBytes) {
                return send(ex, 413, json.encodeToString(GatewayErrorPayload("PAYLOAD_TOO_LARGE", "Request body exceeds $maxBodyBytes bytes.")))
            }
            val text = body.toString(Charsets.UTF_8)
            val request = runCatching { json.decodeFromString(AiExecutionRequest.serializer(), text) }.getOrNull()
                ?: return send(ex, 400, json.encodeToString(GatewayErrorPayload("INVALID_REQUEST", "Body is not a valid AiExecutionRequest.")))
            val payload = service.handleExecute(request)
            send(ex, 200, json.encodeToString(payload))
        } finally {
            ex.close()
        }
    }

    private fun authorized(ex: HttpExchange): Boolean {
        val expected = token?.takeIf { it.isNotBlank() } ?: return true
        val provided = ex.requestHeaders.getFirst("Authorization") ?: return false
        if (!provided.startsWith("Bearer ")) return false
        val supplied = provided.removePrefix("Bearer ")
        return MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), supplied.toByteArray(Charsets.UTF_8))
    }

    private fun send(ex: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.responseHeaders.set("Cache-Control", "no-store")
        ex.responseHeaders.set("X-Content-Type-Options", "nosniff")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }
}
