package com.fot.core.p23.qx

import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.ai.RemoteModelRecord
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Public metadata only. No credential, prompt, completion, or inferred privacy certification. */
data class QxPublicCatalogSnapshot(val fetchedAtMs: Long, val models: List<RemoteModelRecord>)

/** Fixed HTTPS destination; no redirects, retries or user-supplied URL. */
class QxPublicModelCatalog {
    private val http = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build()

    fun fetch(): RemoteCallResult<QxPublicCatalogSnapshot> {
        return try {
            http.newCall(Request.Builder().url(ENDPOINT).header("Accept", "application/json").get().build())
                .execute().use { response ->
                    if (!response.isSuccessful) return RemoteCallResult.Failure(
                        "HTTP_${response.code}", "Public model catalog unavailable.", response.code)
                    val body = response.body ?: return RemoteCallResult.Failure("EMPTY", "Empty model catalog.")
                    val source = body.source()
                    if (source.request(MAX_BYTES + 1)) return RemoteCallResult.Failure("SIZE_LIMIT", "Model catalog exceeds size limit.")
                    val models = parse(source.readUtf8())
                    RemoteCallResult.Success(QxPublicCatalogSnapshot(System.currentTimeMillis(), models))
                }
        } catch (_: Exception) {
            RemoteCallResult.Failure("CATALOG_UNAVAILABLE", "Could not read the public model catalog.")
        }
    }

    companion object {
        const val ENDPOINT = "https://openrouter.ai/api/v1/models"
        private const val MAX_BYTES = 8_388_608L
        private val idPattern = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._:-]+$")
        private val aliases = setOf("openrouter/auto", "openrouter/free")
        private val json = Json { ignoreUnknownKeys = true }

        internal fun parse(text: String): List<RemoteModelRecord> {
            require(text.length <= MAX_BYTES)
            val root = json.parseToJsonElement(text) as? JsonObject ?: error("Invalid catalog")
            val data = root["data"] as? JsonArray ?: error("Missing catalog")
            require(data.size <= 10_000)
            fun str(obj: JsonObject?, key: String): String? =
                (obj?.get(key) as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
            fun price(obj: JsonObject?, key: String): Double? =
                str(obj, key)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
            val records = data.mapNotNull { item ->
                val o = item as? JsonObject ?: return@mapNotNull null
                val id = str(o, "id") ?: return@mapNotNull null
                if (id.length > 200 || !idPattern.matches(id) || id in aliases ||
                    id.startsWith("openrouter/")) return@mapNotNull null
                val pricing = o["pricing"] as? JsonObject
                val arch = o["architecture"] as? JsonObject
                val outputs = (arch?.get("output_modalities") as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                if (outputs != null && "text" !in outputs) return@mapNotNull null
                val params = (o["supported_parameters"] as? JsonArray).orEmpty().mapNotNull {
                    (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.take(100)
                }.distinct().take(100)
                RemoteModelRecord(id = id, name = (str(o, "name") ?: id).take(200),
                    contextLength = str(o, "context_length")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                    promptPricePerToken = price(pricing, "prompt"), completionPricePerToken = price(pricing, "completion"),
                    supportedParameters = params, architectureModality = str(arch, "modality")?.take(100))
            }
            // Ambiguous duplicate IDs must not resolve to an arbitrary price/capability record.
            val duplicates = records.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
            return records.filterNot { it.id in duplicates }.sortedBy { it.id }.also { require(it.isNotEmpty()) }
        }
    }
}
