package com.fot.core.p23.agent.knowledge

import com.fot.core.model.AssetClass
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/** What a piece of knowledge is about. It says nothing about how good its evidence is. */
@Serializable
enum class KnowledgeSubject(val label: String) {
    MARKET("Market"), ALGORITHM("Algorithms"), FACTOR("Factors"), STRATEGY("Strategies"), MATHEMATICS("Mathematics"),
    FINANCIAL_REASONING("Financial reasoning"), MARKET_BEHAVIOR("Market behavior"), RESEARCH_METHOD("Research methods"),
    EXECUTION("Execution"), NEGATIVE("Negative results"), EVIDENCE("Evidence"), EVOLUTION("Evolution"),
}

/** How well a pack supports an item, as the pack states it. [weight] is a ranking policy, not a probability. */
@Serializable
enum class EvidenceGrade(val label: String, val weight: Double) {
    DEFINITION("Definition", 0.8), PEER_REVIEWED("Published study", 0.6), REPORT("Report", 0.4), UNVERIFIED("Unverified", 0.2),
}

@Serializable
data class KnowledgeItem(
    val id: String,
    val subject: KnowledgeSubject,
    val title: String,
    val text: String,
    val evidence: EvidenceGrade,
    val references: List<String> = emptyList(),
    /** First day (yyyy-MM-dd, UTC) on which this could be known. Research on earlier data does not see it. */
    val availableFrom: String,
    /** Last day on which it is valid; null = no end. */
    val expires: String? = null,
    val limits: String = "",
    val tags: List<String> = emptyList(),
    /** Empty = not limited to a kind of market. */
    val assetClasses: List<AssetClass> = emptyList(),
    val timeframes: List<String> = emptyList(),
    /** What in FOT it is about: `indicator:`, `factor:`, `strategy:` or `tool:` and an ID. */
    val about: List<String> = emptyList(),
    /** Items that say the opposite, as `packId#itemId`. */
    val contradicts: List<String> = emptyList(),
)

/** A set of items from one source. A higher [version] replaces a lower one of the same [id]. */
@Serializable
data class KnowledgePack(
    val schema: Int,
    val id: String,
    val version: Int,
    val title: String,
    val publisher: String,
    val licence: String,
    val items: List<KnowledgeItem>,
) {
    fun ref(item: KnowledgeItem) = "$id@$version#${item.id}"

    fun errors(): List<String> = buildList {
        fun text(what: String, value: String, max: Int, required: Boolean = true) {
            if (required && value.isBlank()) add("$what is empty.")
            if (value.length > max) add("$what is longer than $max characters.")
            if (value.any { it.isISOControl() && it != '\n' }) add("$what has control characters.")
        }
        if (schema != SCHEMA) { add("Schema $schema is not supported; this app reads schema $SCHEMA."); return@buildList }
        if (!ID.matches(id)) add("The pack ID needs 1–64 lower-case letters, digits, dots, dashes or underscores.")
        if (version !in 1..1_000_000) add("The version must be 1 or higher.")
        text("The title", title, 160); text("The publisher", publisher, 160); text("The licence", licence, 160)
        if (items.isEmpty() || items.size > MAX_ITEMS) add("A pack has 1–$MAX_ITEMS items.")
        items.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys.take(3).forEach { add("Item '$it' occurs twice.") }
        items.take(MAX_ITEMS).forEach { item ->
            val name = "Item '${item.id.take(64)}'"
            if (!ID.matches(item.id)) add("$name: invalid ID.")
            text("$name title", item.title, 160); text("$name text", item.text, 1_200); text("$name limits", item.limits, 400, required = false)
            if (item.references.size > 10 || item.references.any { it.isBlank() || it.length > 400 }) add("$name: at most 10 references of 400 characters.")
            if (item.evidence == EvidenceGrade.PEER_REVIEWED && item.references.isEmpty()) add("$name: a published study needs a reference.")
            if (item.tags.size > 20 || item.tags.any { it.isBlank() || it.length > 60 }) add("$name: at most 20 tags of 60 characters.")
            if (item.about.size > 20 || item.about.any { !ABOUT.matches(it) }) add("$name: 'about' needs indicator:, factor:, strategy: or tool: and an ID.")
            if (item.contradicts.any { !ITEM_REF.matches(it) }) add("$name: 'contradicts' needs packId#itemId.")
            val from = dayMs(item.availableFrom)
            if (from == null) add("$name: availableFrom needs a date as yyyy-MM-dd.")
            if (item.expires != null && dayMs(item.expires).let { it == null || (from != null && it < from) }) add("$name: expires needs a date after availableFrom.")
        }
    }

    companion object {
        const val SCHEMA = 1
        const val MAX_ITEMS = 2_000
        private val ID = Regex("[a-z0-9][a-z0-9._-]{0,63}")
        private val ITEM_REF = Regex("[a-z0-9][a-z0-9._-]{0,63}#[a-z0-9][a-z0-9._-]{0,63}")
        private val ABOUT = Regex("(indicator|factor|strategy|tool):[A-Za-z0-9._-]{1,96}")
        private val json = Json { ignoreUnknownKeys = false }

        fun dayMs(day: String): Long? = try { LocalDate.parse(day).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() } catch (_: DateTimeParseException) { null }

        /** The UTC day of a time as yyyy-MM-dd. */
        fun day(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()

        /** Throws [SerializationException] or [IllegalArgumentException] when the text is not a pack. */
        fun parse(text: String): KnowledgePack = json.decodeFromString(serializer(), text)
    }
}

/**
 * The pack that comes with the app, and the packs that the owner imported. Older versions stay on
 * the device, so a reference in an old report can still be read; only the newest one is searched.
 * One instance per directory.
 */
class KnowledgePackStore(private val directory: File?) {
    sealed interface Result {
        data class Installed(val pack: KnowledgePack, val replaced: Int?) : Result
        data class Unchanged(val pack: KnowledgePack) : Result
        data class Rejected(val message: String) : Result
    }

    val builtIn: KnowledgePack = checkNotNull(KnowledgePackStore::class.java.getResourceAsStream(RESOURCE)) { "The built-in knowledge pack is missing." }
        .use { KnowledgePack.parse(it.readBytes().toString(Charsets.UTF_8)) }

    private val versions = HashMap<Pair<String, Int>, KnowledgePack>()

    /** Files that could not be read. They are not searched. */
    var problems: List<String> = emptyList()
        private set

    @Volatile var revision = 0
        private set

    init {
        problems = directory?.listFiles().orEmpty().filter { it.isFile && FILE.matches(it.name) }.sortedBy { it.name }.mapNotNull { file ->
            val loaded = P23JsonStore(file, KnowledgePack.serializer()).load()
            val pack = (loaded as? StoreLoadResult.Loaded)?.value
            if (pack == null || pack.errors().isNotEmpty() || file.name != fileName(pack)) return@mapNotNull "Knowledge pack ${file.name} cannot be read."
            versions[pack.id to pack.version] = pack
            null
        }
    }

    private fun fileName(pack: KnowledgePack) = "${pack.id}.v${pack.version}.json"

    @Synchronized
    fun imported(): List<KnowledgePack> = versions.values.groupBy { it.id }.values.map { all -> all.maxBy { it.version } }.sortedBy { it.id }

    fun active(): List<KnowledgePack> = listOf(builtIn) + imported()

    /** The item of a reference such as `fot-core@1#ema`, also of an older version. */
    @Synchronized
    fun find(ref: String): KnowledgeItem? {
        val id = ref.substringBefore('@')
        val version = ref.substringAfter('@', "").substringBefore('#').toIntOrNull() ?: return null
        val pack = if (id == builtIn.id) builtIn.takeIf { it.version == version } else versions[id to version]
        return pack?.items?.firstOrNull { it.id == ref.substringAfter('#', "") }
    }

    @Synchronized
    fun install(text: String): Result {
        if (text.length > MAX_BYTES) return Result.Rejected("The file is larger than ${MAX_BYTES / 1_000_000} MB.")
        val pack = try { KnowledgePack.parse(text) }
        catch (e: IllegalArgumentException) { return Result.Rejected("This is not a knowledge pack: ${e.message.orEmpty().lineSequence().first().take(200)}") }
        pack.errors().takeIf { it.isNotEmpty() }?.let { return Result.Rejected(it.take(3).joinToString(" ")) }
        if (pack.id == builtIn.id) return Result.Rejected("The ID '${pack.id}' belongs to the pack of the app.")
        val current = imported().firstOrNull { it.id == pack.id }
        if (current == pack) return Result.Unchanged(pack)
        if (current != null && pack.version <= current.version) return Result.Rejected("Version ${current.version} of '${pack.id}' is installed. A change needs a higher version.")
        if (current == null && imported().size >= MAX_PACKS) return Result.Rejected("At most $MAX_PACKS packs can be installed.")
        if (directory != null && !P23JsonStore(File(directory.apply { mkdirs() }, fileName(pack)), KnowledgePack.serializer()).save(pack))
            return Result.Rejected("The pack could not be saved.")
        versions[pack.id to pack.version] = pack
        revision++
        return Result.Installed(pack, current?.version)
    }

    /** Removes every version of an imported pack from the device. */
    @Synchronized
    fun remove(id: String): Boolean {
        val gone = versions.keys.filter { it.first == id }
        gone.forEach { key ->
            directory?.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(fileName(versions.getValue(key))) }.forEach { it.delete() }
            versions.remove(key)
        }
        if (gone.isNotEmpty()) revision++
        return gone.isNotEmpty()
    }

    companion object {
        const val MAX_PACKS = 20
        const val MAX_BYTES = 4_000_000
        private const val RESOURCE = "/knowledge/fot-core.json"
        private val FILE = Regex("[a-z0-9][a-z0-9._-]*\\.v[0-9]+\\.json")
    }
}
