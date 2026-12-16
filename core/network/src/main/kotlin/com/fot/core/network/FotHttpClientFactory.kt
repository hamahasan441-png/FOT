package com.fot.core.network

import com.fot.core.common.StructuredLogger
import okhttp3.ConnectionSpec
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Thrown when any layer tries to send a cleartext HTTP request. */
class CleartextBlockedException : IOException("Cleartext HTTP is blocked by FOT policy; HTTPS is required.")

/**
 * TLS-only guard. Rejects every non-HTTPS request before it reaches the network. Combined with
 * ConnectionSpec.MODERN_TLS and disabled redirects this prevents cleartext or downgrade paths.
 */
class TlsEnforcementInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.isHttps) throw CleartextBlockedException()
        return chain.proceed(request)
    }
}

/**
 * Privacy-aware request logging: method, path, host, status and duration only. Never logs
 * headers, query strings, request bodies or response bodies.
 */
class SafeRequestLoggingInterceptor(private val logger: StructuredLogger) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val started = System.nanoTime()
        return try {
            val response = chain.proceed(request)
            val durationMs = (System.nanoTime() - started) / 1_000_000
            logger.info(
                tag = "http",
                message = "HTTP ${request.method} ${request.url.encodedPath} -> ${response.code}",
                fields = mapOf("host" to request.url.host, "durationMs" to durationMs.toString()),
            )
            response
        } catch (io: IOException) {
            val durationMs = (System.nanoTime() - started) / 1_000_000
            logger.warn(
                tag = "http",
                message = "HTTP ${request.method} ${request.url.encodedPath} failed: ${io.javaClass.simpleName}",
                fields = mapOf("host" to request.url.host, "durationMs" to durationMs.toString()),
            )
            throw io
        }
    }
}

/** Builds the single OkHttp client used by FOT. TLS-only, no redirects, no transparent retries. */
object FotHttpClientFactory {
    fun create(
        logger: StructuredLogger,
        extraInterceptors: List<Interceptor> = emptyList(),
    ): OkHttpClient = OkHttpClient.Builder()
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        .followSslRedirects(false)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(ApiConfig.CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(ApiConfig.READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(ApiConfig.WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(ApiConfig.CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .addInterceptor(TlsEnforcementInterceptor())
        .apply { extraInterceptors.forEach { addInterceptor(it) } }
        .addInterceptor(SafeRequestLoggingInterceptor(logger))
        .build()
}

/** Retrofit factory. Refuses any non-HTTPS or non-`.invalid` default unless explicitly overridden in tests. */
object FotRetrofitFactory {
    fun create(
        baseUrl: String = ApiConfig.PLACEHOLDER_BASE_URL,
        client: OkHttpClient,
        json: kotlinx.serialization.json.Json = FotJson,
    ): FotApi {
        require(baseUrl.startsWith("https://")) { "FOT requires an HTTPS base URL (TLS-only policy)." }
        val retrofit = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
        return retrofit.create(FotApi::class.java)
    }
}
