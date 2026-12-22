package com.fot.core.autonomous.stats

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** One configuration tried within a hypothesis family. */
@Serializable
data class TrialEntry(
    val family: String,
    val configurationHash: String,
    val recordedAtMs: Long,
)

@Serializable
data class TrialRegistryHeader(val schemaVersion: Int, val format: String)

/** Trial count for a family; [verified] is false when the registry could not be written or read. */
data class TrialCount(val family: String, val trials: Int, val verified: Boolean, val reason: String?)

/**
 * Append-only registry of configurations tried per hypothesis family (family = strategy family +
 * hypothesis ID). It feeds the Deflated Sharpe Ratio and the multiple-testing adjustment.
 *
 * Storage: a JSON-lines file whose first line is a [TrialRegistryHeader] (`schemaVersion = 1`)
 * followed by one [TrialEntry] per line. Lines are only ever appended. The count for a family is
 * the number of distinct configuration hashes, so re-running the same configuration does not
 * inflate it. A failed write marks the count unverified; DSR is then INCONCLUSIVE.
 */
class TrialRegistry(private val file: File, private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var writeFailure: String? = null

    fun record(strategyFamily: String, hypothesisId: String, configurationHash: String): TrialCount =
        recordAll(strategyFamily, hypothesisId, listOf(configurationHash))

    /** Records every configuration of one search in a single write. */
    fun recordAll(strategyFamily: String, hypothesisId: String, configurationHashes: Collection<String>): TrialCount = synchronized(lock) {
        val family = family(strategyFamily, hypothesisId)
        val existing = readEntries()
        if (existing == null) return TrialCount(family, 0, false, writeFailure ?: "Trial registry unreadable.")
        val known = existing.filter { it.family == family }.mapTo(HashSet()) { it.configurationHash }
        val added = configurationHashes.distinct().filter { it !in known }
        if (added.isNotEmpty()) {
            try {
                file.parentFile?.mkdirs()
                if (!file.exists() || file.length() == 0L) {
                    file.writeText(json.encodeToString(TrialRegistryHeader(SCHEMA_VERSION, FORMAT)) + "\n")
                }
                val now = nowMs()
                file.appendText(added.joinToString("") { json.encodeToString(TrialEntry(family, it, now)) + "\n" })
            } catch (e: Exception) {
                writeFailure = "Trial registry write failed: ${e.javaClass.simpleName}."
                return TrialCount(family, known.size, false, writeFailure)
            }
        }
        return count(strategyFamily, hypothesisId)
    }

    fun count(strategyFamily: String, hypothesisId: String): TrialCount = synchronized(lock) {
        val family = family(strategyFamily, hypothesisId)
        val entries = readEntries() ?: return TrialCount(family, 0, false, "Trial registry unreadable.")
        val distinct = entries.filter { it.family == family }.map { it.configurationHash }.toSet().size
        val failure = writeFailure
        return TrialCount(family, distinct, failure == null, failure)
    }

    /** All entries, or null when the file exists but is not a schema-1 registry. */
    fun readEntries(): List<TrialEntry>? {
        if (!file.exists()) return emptyList()
        return try {
            val lines = file.readLines().filter { it.isNotBlank() }
            if (lines.isEmpty()) return emptyList()
            val header = json.decodeFromString<TrialRegistryHeader>(lines.first())
            if (header.schemaVersion != SCHEMA_VERSION) return null
            lines.drop(1).map { json.decodeFromString<TrialEntry>(it) }
        } catch (e: Exception) {
            null
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val FORMAT = "fot-trial-registry"
        fun family(strategyFamily: String, hypothesisId: String): String = "$strategyFamily#$hypothesisId"
    }
}
