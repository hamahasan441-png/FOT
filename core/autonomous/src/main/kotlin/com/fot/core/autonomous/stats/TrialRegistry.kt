package com.fot.core.autonomous.stats

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** The prices that a configuration was tried on: one instrument, one timeframe, first to last bar. */
@Serializable
data class TrialMarket(val instrument: String, val timeframe: String, val fromMs: Long, val toMs: Long) {
    /** Both read the same prices. The timeframe does not matter: longer bars are made of the same trades. */
    fun sharesPricesWith(other: TrialMarket): Boolean =
        instrument.equals(other.instrument, true) && fromMs <= other.toMs && other.fromMs <= toMs

    fun covers(other: TrialMarket): Boolean = sharesPricesWith(other) && timeframe == other.timeframe && fromMs <= other.fromMs && toMs >= other.toMs
}

/** One configuration tried within a hypothesis family. [market] and [plan] are missing in entries of older versions. */
@Serializable
data class TrialEntry(
    val family: String,
    val configurationHash: String,
    val recordedAtMs: Long,
    val market: TrialMarket? = null,
    /** The frozen plan that was tested here. The count of this plan stops at this entry. */
    val plan: String? = null,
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
 *
 * A hypothesis ID can belong to one imported file. With a [TrialMarket] the count includes what the
 * same strategy family tried on other files that share prices of the instrument, so neither a new import of
 * the same prices nor another timeframe starts at zero. One configuration on two timeframes is two trials.
 *
 * Entries of the family [ANY] count for every strategy family. They belong to tools that show the result of
 * a ready strategy: whoever sees several of them can pick the best one and test it later. Their hypothesis belongs to
 * no file, so with a [TrialMarket] only the entries on its prices count.
 */
class TrialRegistry(private val file: File, private val nowMs: () -> Long = { System.currentTimeMillis() }) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var writeFailure: String? = null

    fun record(strategyFamily: String, hypothesisId: String, configurationHash: String): TrialCount =
        recordAll(strategyFamily, hypothesisId, listOf(configurationHash))

    /**
     * Records every configuration of one search in a single write. With a [plan] the count holds what was
     * tried up to the first test of that plan, so a repeated test gives the same result after other searches.
     */
    fun recordAll(strategyFamily: String, hypothesisId: String, configurationHashes: Collection<String>, market: TrialMarket? = null, plan: String? = null): TrialCount = synchronized(lock) {
        val family = family(strategyFamily, hypothesisId)
        val existing = readEntries() ?: return TrialCount(family, 0, false, writeFailure ?: "Trial registry unreadable.")
        val own = existing.filter { it.family == family }
        val known = own.filter { market == null || it.market?.covers(market) == true }.mapTo(HashSet()) { it.configurationHash }
        val now = nowMs()
        val added = configurationHashes.distinct().filter { it !in known }.mapTo(ArrayList()) { TrialEntry(family, it, now, market) }
        if (plan != null && configurationHashes.isNotEmpty() && own.none { it.plan == plan }) {
            val last = configurationHashes.last()
            added.removeAll { it.configurationHash == last }
            added += TrialEntry(family, last, now, market, plan)
        }
        if (added.isNotEmpty()) {
            try {
                file.parentFile?.mkdirs()
                if (!file.exists() || file.length() == 0L) {
                    file.writeText(json.encodeToString(TrialRegistryHeader(SCHEMA_VERSION, FORMAT)) + "\n")
                }
                file.appendText(added.joinToString("") { json.encodeToString(it) + "\n" })
            } catch (e: Exception) {
                writeFailure = "Trial registry write failed: ${e.javaClass.simpleName}."
                return TrialCount(family, distinct(existing, strategyFamily, family, market), false, writeFailure)
            }
        }
        return count(strategyFamily, hypothesisId, market, plan)
    }

    fun count(strategyFamily: String, hypothesisId: String, market: TrialMarket? = null, plan: String? = null): TrialCount = synchronized(lock) {
        val family = family(strategyFamily, hypothesisId)
        val entries = readEntries() ?: return TrialCount(family, 0, false, "Trial registry unreadable.")
        val tested = if (plan == null) -1 else entries.indexOfFirst { it.family == family && it.plan == plan }
        val trials = distinct(if (tested < 0) entries else entries.subList(0, tested + 1), strategyFamily, family, market)
        val failure = writeFailure
        return TrialCount(family, trials, failure == null, failure)
    }

    private fun distinct(entries: List<TrialEntry>, strategyFamily: String, family: String, market: TrialMarket?): Int {
        val counted = entries.filter {
            it.family == family && (strategyFamily != ANY || market == null || it.market == null) || market != null && it.market != null && it.market.sharesPricesWith(market) &&
                (it.family.startsWith("$strategyFamily#") || it.family.startsWith("$ANY#"))
        }
        val placed = counted.filter { it.market != null }
        val known = placed.mapTo(HashSet()) { it.configurationHash }
        // An entry of an older version has no market. It is the same trial as a later entry that has one.
        return placed.mapTo(HashSet()) { it.market!!.timeframe to it.configurationHash }.size +
            counted.filter { it.market == null }.mapTo(HashSet()) { it.configurationHash }.count { it !in known }
    }

    /** How many different configurations of each strategy family were tried on the instruments that [on] names, or null when the registry cannot be read. */
    fun tried(on: (String) -> Boolean): Map<String, Int>? = synchronized(lock) {
        readEntries()?.filter { e -> e.market?.let { on(it.instrument) } == true }?.groupBy { it.family.substringBefore('#') }
            ?.mapValues { (_, own) -> own.mapTo(HashSet()) { it.market!!.timeframe to it.configurationHash }.size }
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
        const val ANY = "*"
        fun family(strategyFamily: String, hypothesisId: String): String = "$strategyFamily#$hypothesisId"
    }
}
