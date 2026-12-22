package com.fot.core.p23.common

import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * Distinct integration states used across P2.3. A component is never CONNECTED merely because
 * configuration exists, and never VERIFIED merely because code is implemented. CONNECTED and
 * VERIFIED require recorded live-contract evidence.
 */
@Serializable
enum class IntegrationStatus(val label: String) {
    IMPLEMENTED("IMPLEMENTED"),
    CONFIGURED("CONFIGURED"),
    CONNECTED("CONNECTED"),
    VERIFIED("VERIFIED"),
    UNAVAILABLE("UNAVAILABLE"),
    NOT_CONFIGURED("NOT CONFIGURED"),
    NOT_TESTED("NOT TESTED"),
    BLOCKED("BLOCKED"),
    ACCEPTED_LIMITATION("ACCEPTED LIMITATION");

    val requiresLiveEvidence: Boolean get() = this == CONNECTED || this == VERIFIED
}

@Serializable
data class StatusEvidence(
    val component: String,
    val status: IntegrationStatus,
    val detail: String,
    val evidenceRef: String? = null,
    val observedAtEpochMs: Long = 0L,
    val liveEvidence: Boolean = false,
) {
    init {
        require(component.isNotBlank()) { "component must not be blank" }
    }
}

/**
 * Small status register. It enforces that CONNECTED/VERIFIED can only be recorded together with
 * explicit live evidence. Otherwise the status is downgraded to NOT_TESTED.
 */
class StatusRegistry(initial: List<StatusEvidence> = emptyList()) {
    private val entries = LinkedHashMap<String, StatusEvidence>()

    init {
        initial.forEach { put(it) }
    }

    @Synchronized
    fun report(evidence: StatusEvidence): StatusEvidence {
        val safe = if (evidence.status.requiresLiveEvidence && (!evidence.liveEvidence || evidence.evidenceRef.isNullOrBlank())) {
            evidence.copy(
                status = IntegrationStatus.NOT_TESTED,
                detail = evidence.detail + " [downgraded from ${evidence.status.label}: live evidence is missing]",
                liveEvidence = false,
            )
        } else evidence
        entries[safe.component] = safe
        return safe
    }

    private fun put(evidence: StatusEvidence) {
        report(evidence)
    }

    @Synchronized
    fun get(component: String): StatusEvidence? = entries[component]

    @Synchronized
    fun all(): List<StatusEvidence> = entries.values.toList()
}

object Hashing {
    fun sha256(text: String): String = sha256(text.toByteArray(Charsets.UTF_8))

    fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun hex(digest: ByteArray): String = digest.joinToString("") { "%02x".format(it) }

    fun sha256Hex(bytes: ByteArray): String = sha256(bytes)
}

object CanonicalJson {
    /** Stable key order for maps and no insignificant whitespace; used for hashes. */
    fun encode(value: kotlinx.serialization.json.JsonElement): String = when (value) {
        is kotlinx.serialization.json.JsonObject -> value.entries.sortedBy { it.key }.joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
            kotlinx.serialization.json.JsonPrimitive(k).toString() + ":" + encode(v)
        }
        is kotlinx.serialization.json.JsonArray -> value.joinToString(prefix = "[", postfix = "]", separator = ",") { encode(it) }
        else -> value.toString()
    }
}
