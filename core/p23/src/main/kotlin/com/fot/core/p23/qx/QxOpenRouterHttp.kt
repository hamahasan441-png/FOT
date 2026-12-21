package com.fot.core.p23.qx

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

internal class QxHttpFailure(val status: Int) : IOException()

/** One session per explicit preview. Metadata requests never carry credentials. */
internal class QxOpenRouterHttp(client: OkHttpClient = sharedClient) : QxDirectHttp {
    private val transport = client.newBuilder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    companion object {
        private const val ZDR = "https://openrouter.ai/api/v1/endpoints/zdr"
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

    override fun routes(model: String): List<QxRoute> {
        fun read(url: String) = exchange(Request.Builder().url(url)
            .header("Accept", "application/json").header("Cache-Control", "no-cache").get().build(), 8_388_608L)
        val canonical = QxDirectRequestContract.canonical(read(QxPublicModelCatalog.ENDPOINT), model)
        return QxDirectRequestContract.routes(read(ZDR), model, canonical)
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
