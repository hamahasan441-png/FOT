package com.fot.services.gateway

import com.fot.core.p23.ai.BudgetPolicy
import java.util.concurrent.CountDownLatch
import kotlin.system.exitProcess

/**
 * Entry point for the FOT AI gateway. Configuration comes from environment variables only:
 *   OPENROUTER_API_KEY (secret, server-side only)
 *   FOT_GATEWAY_TOKEN (mandatory bearer token; required for every remote bind)
 *   FOT_GATEWAY_HOST (default 127.0.0.1), FOT_GATEWAY_PORT (default 8787)
 *   FOT_OPENROUTER_BASE_URL (default https://openrouter.ai/api/v1; HTTPS public host only)
 *   FOT_GATEWAY_MAX_REQUESTS (default 60), FOT_GATEWAY_MAX_COST_USD (default 1.0)
 *   FOT_GATEWAY_REQUESTS_PER_MINUTE (default 240), FOT_GATEWAY_BURST (default 60)
 *   FOT_GATEWAY_ALLOWED_ORIGINS (optional comma-separated browser origins)
 *   FOT_GATEWAY_ALLOW_UNAUTHENTICATED_LOOPBACK=true (explicit local-dev opt-in only)
 * No secret is logged. Startup performs no external network call. Remote deployment must terminate
 * TLS at an authenticated reverse proxy in front of the loopback listener.
 */
fun main() {
    val apiKey = System.getenv("OPENROUTER_API_KEY")?.trim()?.takeIf { it.isNotBlank() }
    val gatewayToken = System.getenv("FOT_GATEWAY_TOKEN")?.trim()?.takeIf { it.isNotBlank() }
    val host = System.getenv("FOT_GATEWAY_HOST")?.trim()?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
    val port = System.getenv("FOT_GATEWAY_PORT")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 8787
    val rawBaseUrl = System.getenv("FOT_OPENROUTER_BASE_URL")?.trim()?.takeIf { it.isNotBlank() } ?: "https://openrouter.ai/api/v1"
    val baseUrlProblem = GatewaySsrfGuard.validateBaseUrl(rawBaseUrl, allowLoopbackHttp = true)
    if (baseUrlProblem != null) {
        System.err.println("FOT AI gateway configuration error: $baseUrlProblem")
        exitProcess(1)
    }
    val maxRequests = System.getenv("FOT_GATEWAY_MAX_REQUESTS")?.toIntOrNull()?.takeIf { it > 0 } ?: 60
    val maxCost = System.getenv("FOT_GATEWAY_MAX_COST_USD")?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
    val rpm = System.getenv("FOT_GATEWAY_REQUESTS_PER_MINUTE")?.toIntOrNull()?.takeIf { it > 0 } ?: 240
    val burst = System.getenv("FOT_GATEWAY_BURST")?.toIntOrNull()?.takeIf { it > 0 } ?: 60
    val allowUnauthLoopback = System.getenv("FOT_GATEWAY_ALLOW_UNAUTHENTICATED_LOOPBACK")?.equals("true", ignoreCase = true) == true
    val allowedOrigins = System.getenv("FOT_GATEWAY_ALLOWED_ORIGINS")?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }?.toSet().orEmpty()
    val security = GatewaySecurityConfig(
        requestsPerMinute = rpm,
        burst = burst,
        allowUnauthenticatedLoopback = allowUnauthLoopback,
        allowedOrigins = allowedOrigins,
    )
    val service = try {
        GatewayService(apiKey = apiKey, baseUrl = rawBaseUrl, budgetPolicy = BudgetPolicy(maxRequestsPerWindow = maxRequests, maxCostUsdPerWindow = maxCost))
    } catch (error: GatewaySecurityException) {
        System.err.println("FOT AI gateway configuration error: ${error.message}")
        exitProcess(1)
    } catch (error: IllegalArgumentException) {
        System.err.println("FOT AI gateway configuration error: invalid upstream or budget configuration.")
        exitProcess(1)
    }
    val server = GatewayHttpServer(service, token = gatewayToken, security = security)
    try {
        server.start(host, port)
    } catch (error: GatewaySecurityException) {
        System.err.println("FOT AI gateway configuration error: ${error.message}")
        exitProcess(1)
    }
    val health = service.health()
    println("FOT AI gateway listening on http://$host:${server.boundPort} | gateway=${health.gateway} | openRouterStatus=${health.openRouterStatus} | tokenRequired=${gatewayToken != null} | modelsCached=${health.modelsCached}")
    Runtime.getRuntime().addShutdownHook(Thread { server.stop() })
    CountDownLatch(1).await()
}
