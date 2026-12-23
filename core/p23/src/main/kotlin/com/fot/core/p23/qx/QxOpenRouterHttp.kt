package com.fot.core.p23.qx

import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal interface QxDirectHttp {
    fun routes(model: String): List<QxRoute>
    fun complete(key: ByteArray, payload: String): String
    fun cancel()
}

/** The connection of an agent task: the same endpoints and rules, with tools. */
internal interface QxAgentHttp {
    fun agentRoutes(model: String): List<QxAgentRoute>
    fun complete(key: ByteArray, payload: String): String
    fun cancel()
}

internal class QxHttpFailure(val status: Int) : IOException()

/** One session per explicit preview. Metadata requests never carry credentials. */
internal class QxOpenRouterHttp(client: OkHttpClient = sharedClient, answerSeconds: Long = 30) : QxDirectHttp, QxAgentHttp {
    private val transport = client.newBuilder().callTimeout(answerSeconds, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    companion object {
        private const val ZDR = "https://openrouter.ai/api/v1/endpoints/zdr"
        private const val KEY_INFO = "https://openrouter.ai/api/v1/key"
        private const val CHAT = "https://openrouter.ai/api/v1/chat/completions"
        private val sharedClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).build()
    }
    private val current = AtomicReference<Call?>()
    private val cancelled = AtomicBoolean()

    override fun cancel() {
        cancelled.set(true)
        current.get()?.cancel()
    }

    private fun exchange(request: Request, limit: Long): String {
        val call = transport.newCall(request)
        check(current.compareAndSet(null, call))
        try {
            check(!cancelled.get())
            call.execute().use { response ->
                if (response.code != 200) throw QxHttpFailure(response.code)
                val body = checkNotNull(response.body)
                require(body.contentType()?.subtype == "json")
                val source = body.source()
                require(!source.request(limit + 1))
                return source.readUtf8()
            }
        } finally {
            current.compareAndSet(call, null)
        }
    }

    /** The public list of endpoints that keep no data, with the catalog name of [model]. */
    private fun <T> endpoints(model: String, use: (zdr: String, canonical: String) -> T): T {
        fun read(url: String) = exchange(Request.Builder().url(url)
            .header("Accept", "application/json").header("Cache-Control", "no-cache").get().build(), 8_388_608L)
        val canonical = QxDirectRequestContract.canonical(read(QxPublicModelCatalog.ENDPOINT), model)
        return use(read(ZDR), canonical)
    }

    override fun routes(model: String): List<QxRoute> = endpoints(model) { zdr, canonical -> QxDirectRequestContract.routes(zdr, model, canonical) }

    override fun agentRoutes(model: String): List<QxAgentRoute> = endpoints(model) { zdr, canonical -> QxAgentContract.routes(zdr, model, canonical) }

    fun checkSavedKey(key: ByteArray): QxKeyStatus {
        return try {
            require(key.size in 16..512 && key.all { it.toInt() in 33..126 })
            val request = Request.Builder().url(KEY_INFO).get()
                .header("Accept", "application/json").header("Cache-Control", "no-store")
                .header("Authorization", "Bearer " + String(key, Charsets.US_ASCII)).build()
            val root = Json.parseToJsonElement(exchange(request, 32_768L)).jsonObject
            val data = root["data"] as? JsonObject
            val tier = data?.get("is_free_tier")
            if ("error" !in root && (tier == JsonPrimitive(false) || tier == JsonPrimitive(true)))
                QxKeyStatus.ACCEPTED else QxKeyStatus.UNAVAILABLE
        } catch (e: QxHttpFailure) {
            when (e.status) {
                401, 403 -> QxKeyStatus.DENIED
                429 -> QxKeyStatus.RATE_LIMITED
                else -> QxKeyStatus.UNAVAILABLE
            }
        } catch (_: Exception) { QxKeyStatus.UNAVAILABLE }
        finally { key.fill(0) }
    }

    override fun complete(key: ByteArray, payload: String): String {
        val body = object : RequestBody() {
            override fun contentType() = "application/json; charset=utf-8".toMediaType()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) { sink.writeUtf8(payload) }
        }
        return exchange(Request.Builder().url(CHAT).post(body).header("Accept", "application/json")
            .header("Authorization", "Bearer " + String(key, Charsets.US_ASCII)).build(), 262_144L)
    }
}

enum class QxKeyStatus { ACCEPTED, DENIED, RATE_LIMITED, UNAVAILABLE }

/** Consumes and clears the credential bytes. Only call after the user selects the key check. */
fun checkQxSavedKey(key: ByteArray): QxKeyStatus = QxOpenRouterHttp().checkSavedKey(key)
