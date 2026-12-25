package com.fot.core.p23.omega.ai

import java.io.EOFException
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/** The provider refused. [detail] is its own explanation without anything of the key, [waitMs] the time that it asks for. */
internal class AiHttpFailure(val status: Int, val detail: String, val waitMs: Long) : IOException()

internal interface AiHttp {
    /** Sends [body] once and gives every event of the answer to [event]. */
    fun stream(url: String, headers: List<Pair<String, String>>, body: String, event: (JsonObject) -> Unit)
    fun get(url: String, headers: List<Pair<String, String>>): JsonObject
    fun cancel()
}

/** HTTPS to the fixed addresses of the providers. No redirect, no second try, and a limit for size and time. */
internal class AiHttpClient(client: OkHttpClient = shared) : AiHttp {
    private val transport = client.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    private val current = AtomicReference<Call?>()
    private val cancelled = AtomicBoolean()

    override fun cancel() {
        cancelled.set(true)
        current.get()?.cancel()
    }

    private fun <T> exchange(request: Request, read: (Response) -> T): T {
        check(request.url.isHttps && request.url.host in HOSTS)
        val call = transport.newCall(request)
        check(current.compareAndSet(null, call))
        try {
            check(!cancelled.get())
            return call.execute().use { r -> if (r.code == 200) read(r) else throw failure(r) }
        } finally { current.compareAndSet(call, null) }
    }

    override fun stream(url: String, headers: List<Pair<String, String>>, body: String, event: (JsonObject) -> Unit) {
        val once = object : RequestBody() {
            override fun contentType() = "application/json; charset=utf-8".toMediaType()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) { sink.writeUtf8(body) }
        }
        exchange(request(url, headers).header("Accept", "text/event-stream").post(once).build()) { r ->
            val source = checkNotNull(r.body).also { require(it.contentType()?.subtype == "event-stream") }.source()
            val data = StringBuilder()
            var total = 0L
            fun give() {
                val text = data.toString()
                data.setLength(0)
                // Some providers end with a word instead of an object.
                if (text.isNotBlank() && text.trim() != "[DONE]") event(AiWire.parse(text))
            }
            while (true) {
                // An event without its closing line was cut off and is left out.
                val line = try { source.readUtf8LineStrict(MAX_STREAM) } catch (_: EOFException) { break }
                total += line.length
                require(total <= MAX_STREAM) { "The answer is too long." }
                if (line.isEmpty()) give()
                else if (line.startsWith("data:")) data.append(if (data.isEmpty()) "" else "\n").append(line.substring(5).removePrefix(" "))
            }
        }
    }

    override fun get(url: String, headers: List<Pair<String, String>>): JsonObject =
        exchange(request(url, headers).header("Accept", "application/json").header("Cache-Control", "no-store").get().build()) { r -> AiWire.parse(text(r, MAX_LIST)) }

    private fun request(url: String, headers: List<Pair<String, String>>) = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }

    private fun text(r: Response, limit: Long): String {
        val source = checkNotNull(r.body).source()
        require(!source.request(limit + 1))
        return source.readUtf8()
    }

    private fun failure(r: Response): AiHttpFailure {
        val e = runCatching { AiWire.parse(text(r, MAX_ERROR)) }.getOrNull()?.child("error")
        val asked = r.header("retry-after")?.trim()?.toDoubleOrNull() ?: e?.rows("details")?.firstNotNullOfOrNull { it.text("retryDelay") }?.removeSuffix("s")?.toDoubleOrNull()
        // A provider can repeat a part of the key when it refuses the key, so that text is not taken over.
        val detail = if (r.code == 401 || r.code == 403) "" else e?.text("message").orEmpty().filter { !it.isISOControl() }.take(200)
        return AiHttpFailure(r.code, detail, asked?.takeIf { it in 0.0..86_400.0 }?.let { (it * 1000).toLong() } ?: 0)
    }

    private companion object {
        val HOSTS = AiProvider.entries.map { it.host }.toSet()
        const val MAX_STREAM = 4_194_304L
        const val MAX_LIST = 4_194_304L
        const val MAX_ERROR = 65_536L
        // A model can think for minutes before the first word.
        val shared: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(150, TimeUnit.SECONDS).callTimeout(300, TimeUnit.SECONDS).build()
    }
}
