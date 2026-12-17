package com.fot.services.gateway

import com.fot.core.p23.ai.BudgetPolicy
import java.util.concurrent.CountDownLatch

/**
 * Entry point for the FOT AI gateway. Configuration comes from environment variables only:
 *   OPENROUTER_API_KEY (secret, server-side only)
 *   FOT_GATEWAY_TOKEN (optional bearer token required from clients)
 *   FOT_GATEWAY_HOST (default 127.0.0.1), FOT_GATEWAY_PORT (default 8787)
 *   FOT_OPENROUTER_BASE_URL (default https://openrouter.ai/api/v1)
 *   FOT_GATEWAY_MAX_REQUESTS (default 60), FOT_GATEWAY_MAX_COST_USD (default 1.0)
 * No secret is logged. Startup performs no external network call.
 */
fun main() {
    val apiKey = System.getenv("OPENROUTER_API_KEY")?.trim()?.takeIf { it.isNotBlank() }
    val gatewayToken = System.getenv("FOT_GATEWAY_TOKEN")?.trim()?.takeIf { it.isNotBlank() }
    val host = System.getenv("FOT_GATEWAY_HOST")?.trim()?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
    val port = System.getenv("FOT_GATEWAY_PORT")?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 8787
    val baseUrl = System.getenv("FOT_OPENROUTER_BASE_URL")?.trim()?.takeIf { it.startsWith("https://") } ?: "https://openrouter.ai/api/v1"
    val maxRequests = System.getenv("FOT_GATEWAY_MAX_REQUESTS")?.toIntOrNull()?.takeIf { it > 0 } ?: 60
    val maxCost = System.getenv("FOT_GATEWAY_MAX_COST_USD")?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
    val service = GatewayService(apiKey = apiKey, baseUrl = baseUrl, budgetPolicy = BudgetPolicy(maxRequestsPerWindow = maxRequests, maxCostUsdPerWindow = maxCost))
    val server = GatewayHttpServer(service, token = gatewayToken)
    server.start(host, port)
    val health = service.health()
    println("FOT AI gateway listening on http://$host:${server.boundPort} | gateway=${health.gateway} | openRouterStatus=${health.openRouterStatus} | tokenRequired=${gatewayToken != null} | modelsCached=${health.modelsCached}")
    Runtime.getRuntime().addShutdownHook(Thread { server.stop() })
    CountDownLatch(1).await()
}
