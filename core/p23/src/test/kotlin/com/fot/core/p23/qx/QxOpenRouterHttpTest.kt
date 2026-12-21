package com.fot.core.p23.qx

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

/** Intercept before DNS. No real network, credentials or provider account. */
class QxOpenRouterHttpTest {
    private val seen = mutableListOf<Request>()
    private fun transport(code: Int = 200, reply: (Request) -> String): QxOpenRouterHttp {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen += request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .body(reply(request).toResponseBody("application/json".toMediaType())).build()
        }.build()
        return QxOpenRouterHttp(client)
    }

    @Test fun metadataIsAnonymousAndOnlyOneShotChatHasAuthorization() {
        val http = transport { r ->
            when (r.url.encodedPath) {
                "/api/v1/models" -> """{"data":[{"id":"vendor/model","canonical_slug":"vendor/rev","architecture":{"output_modalities":["text"]}}]}"""
                "/api/v1/endpoints/zdr" -> """{"data":[]}"""
                else -> "{}"
            }
        }
        assertTrue(http.routes("vendor/model").isEmpty())
        http.complete(ByteArray(32) { 65 }, "{}")
        assertEquals(listOf("GET", "GET", "POST"), seen.map { it.method })
        assertTrue(seen.all { it.url.isHttps && it.url.host == "openrouter.ai" && it.url.query == null })
        assertTrue(seen.take(2).all { it.header("Authorization") == null })
        assertEquals("/api/v1/chat/completions", seen.last().url.encodedPath)
        assertEquals("Bearer " + "A".repeat(32), seen.last().header("Authorization"))
        assertTrue(seen.last().body!!.isOneShot())
    }

    @Test fun keyInspectionIsBoundedAndDiscardsBothCredentialAndProviderDetails() {
        fun check(code: Int, body: String, expected: QxKeyStatus) {
            val secret = ByteArray(32) { 70 }
            val client = transport(code) { body }
            assertEquals(expected, client.checkSavedKey(secret))
            assertTrue(secret.all { it.toInt() == 0 })
            val req = seen.last()
            assertEquals("GET", req.method)
            assertEquals("/api/v1/key", req.url.encodedPath)
            assertEquals("openrouter.ai", req.url.host)
            assertNull(req.body)
            assertEquals("Bearer " + "F".repeat(32), req.header("Authorization"))
        }
        check(200, """{"data":{"is_free_tier":false,"label":"private"}}""", QxKeyStatus.ACCEPTED)
        check(200, """{"data":{"is_free_tier":"true"}}""", QxKeyStatus.UNAVAILABLE)
        check(200, "x".repeat(32769), QxKeyStatus.UNAVAILABLE)
        check(401, "private provider message", QxKeyStatus.DENIED)
        check(429, "private provider message", QxKeyStatus.RATE_LIMITED)
    }

    @Test fun cancellationOversizeAndRedirectDoNotYieldContent() {
        val key = ByteArray(32) { 65 }
        val cancelled = transport { "{}" }
        cancelled.cancel()
        assertTrue(runCatching { cancelled.complete(key, "{}") }.isFailure)
        assertTrue(seen.isEmpty())
        val large = transport { "x".repeat(262145) }
        assertTrue(runCatching { large.complete(key, "{}") }.isFailure)
        val redirect = transport(307) { "private response" }
        val error = runCatching { redirect.complete(key, "{}") }.exceptionOrNull()
        assertEquals(307, (error as QxHttpFailure).status)
        assertNull(error.message)
        assertEquals(2, seen.size)
    }
}
