package com.fot.core.model.layout

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/**
 * V5 N05: the one schema-versioned layout store. It replaces the scattered layout files
 * (`p2_3_1/institutional_terminal.properties`, `terminal_session.json`) with one JSON document:
 * the last session (route and group), one string-map section per owner, named layouts per group
 * and a log of one-time migrations. It holds layout state only; no market data, signals, run
 * results or credentials are stored here.
 *
 * Integrity rules:
 * - writes are atomic (temp file, then move), and the previous good file is kept as `.bak`;
 * - a file over [maxBytes], or one that does not parse, is quarantined (copied to
 *   `quarantine/<name>.corrupt-<ms>`, the IntegrityGuardian pattern), then `.bak` is tried, then
 *   defaults are used, and [notice] says what happened;
 * - a file written by a newer schema is never overwritten: the store opens read-only on defaults
 *   (downgrade safety) until the newer app version is back;
 * - every mutation and write holds one lock; [shared] gives one instance per file per process so
 *   the terminal and institutional controllers never write over each other.
 *
 * Retention (D13-18) is UNDECIDED: nothing here deletes data on a schedule. Cloud sync is out of scope.
 */
class LayoutStore(
    val file: File,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val lock = Any()
    private var doc: LayoutDocument
    private val participants = LinkedHashMap<String, LayoutParticipant>()

    /** How the last load went. */
    var status: LayoutStoreStatus
        private set

    /** One user-facing sentence when the load was not clean; null otherwise. Never persisted. */
    var notice: String?
        private set

    /** True when a newer schema is on disk: nothing is written, so the newer app keeps its file. */
    val readOnly: Boolean get() = status == LayoutStoreStatus.NEWER_SCHEMA_READ_ONLY

    /** Files moved aside by this instance's load, for diagnostics and tests. */
    val quarantined: List<File> get() = synchronized(lock) { quarantinedFiles.toList() }
    private val quarantinedFiles = ArrayList<File>()

    init {
        val loaded = load()
        doc = loaded.first
        status = loaded.second
        notice = loaded.third
    }

    // ------------------------------------------------------------------ session

    fun session(): LayoutSession = synchronized(lock) { doc.session }

    /** Records the route on screen and its group. Routes are catalog routes, never typed text. */
    fun updateSession(route: String?, group: String?): Boolean = mutate { d ->
        val clean = route?.takeIf { it.length <= MAX_ROUTE_CHARS }
        if (d.session.route == clean && d.session.group == group) null
        else d.copy(session = LayoutSession(route = clean, group = group, savedAtEpochMs = nowMs()))
    }

    // ------------------------------------------------------------------ owner sections

    fun section(owner: String): Map<String, String>? = synchronized(lock) { doc.sections[owner] }

    fun putSection(owner: String, values: Map<String, String>): Boolean {
        if (!sectionWithinBounds(values)) {
            synchronized(lock) { notice = "Layout for $owner was too large to save; the previous layout is kept." }
            return false
        }
        return mutate { d -> if (d.sections[owner] == values) null else d.copy(sections = d.sections + (owner to LinkedHashMap(values))) }
    }

    fun removeSection(owner: String): Boolean = mutate { d -> if (owner !in d.sections) null else d.copy(sections = d.sections - owner) }

    // ------------------------------------------------------------------ migrations

    fun migrations(): List<LayoutMigration> = synchronized(lock) { doc.migrations }

    fun hasMigrated(source: String): Boolean = synchronized(lock) { doc.migrations.any { it.source == source } }

    /**
     * One-time import of a legacy file into [owner]'s section, logged in [migrations]. The legacy
     * file is renamed to `<name>.migrated-bak` (kept, never deleted). Returns false and changes
     * nothing when the store is read-only or the values are out of bounds.
     */
    fun migrateLegacy(owner: String, legacy: File, values: Map<String, String>, presets: Int): Boolean {
        val source = legacy.name
        if (readOnly || !sectionWithinBounds(values)) return false
        val backup = File(legacy.parentFile, legacy.name + MIGRATED_SUFFIX)
        val ok = mutate { d ->
            d.copy(
                sections = d.sections + (owner to LinkedHashMap(values)),
                migrations = (d.migrations + LayoutMigration(source, owner, values.size, presets, nowMs(), backup.name)).takeLast(MAX_MIGRATIONS),
            )
        }
        if (ok) {
            runCatching { Files.move(legacy.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        }
        return ok
    }

    // ------------------------------------------------------------------ named layouts

    fun layouts(group: String): List<NamedLayout> = synchronized(lock) { doc.layouts.filter { it.group == group }.sortedBy { it.name.lowercase() } }

    fun layout(group: String, name: String): NamedLayout? = synchronized(lock) { doc.layouts.firstOrNull { it.group == group && it.name == name } }

    /** Saves the current state of [group]'s participants (plus [extra]) under [name]. */
    fun saveLayout(group: String, name: String, overwrite: Boolean, extra: Map<String, Map<String, String>> = emptyMap()): LayoutSaveResult {
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > MAX_NAME_CHARS || clean.any { it.isISOControl() }) return LayoutSaveResult.INVALID_NAME
        if (readOnly) return LayoutSaveResult.READ_ONLY
        val sections = captureGroup(group) + extra
        if (sections.values.any { !sectionWithinBounds(it) }) return LayoutSaveResult.TOO_LARGE
        var result = LayoutSaveResult.SAVED
        val ok = mutate { d ->
            val existing = d.layouts.firstOrNull { it.group == group && it.name == clean }
            when {
                existing != null && !overwrite -> { result = LayoutSaveResult.EXISTS; null }
                existing == null && d.layouts.count { it.group == group } >= MAX_LAYOUTS_PER_GROUP -> { result = LayoutSaveResult.LIMIT; null }
                else -> {
                    if (existing != null) result = LayoutSaveResult.OVERWRITTEN
                    val entry = NamedLayout(group = group, name = clean, savedAtEpochMs = nowMs(), sections = sections)
                    d.copy(layouts = d.layouts.filterNot { it.group == group && it.name == clean } + entry)
                }
            }
        }
        return if (ok || result != LayoutSaveResult.SAVED && result != LayoutSaveResult.OVERWRITTEN) result else LayoutSaveResult.WRITE_FAILED
    }

    fun deleteLayout(group: String, name: String): Boolean = mutate { d ->
        if (d.layouts.none { it.group == group && it.name == name }) null else d.copy(layouts = d.layouts.filterNot { it.group == group && it.name == name })
    }

    /** Applies a named layout to [group]'s registered participants. Sections with no participant are ignored. */
    fun applyLayout(group: String, name: String): Boolean {
        val entry = layout(group, name) ?: return false
        participantsOf(group).forEach { p -> entry.sections[p.owner]?.let(p::apply) }
        return true
    }

    /** Resets every participant of [group] to its defaults. Data that is not layout (presets, tickets) is kept by the participant. */
    fun resetGroup(group: String): Int {
        val list = participantsOf(group)
        list.forEach { it.reset() }
        return list.size
    }

    // ------------------------------------------------------------------ participants (in memory)

    fun register(participant: LayoutParticipant) = synchronized(lock) { participants[participant.owner] = participant }

    fun participantsOf(group: String): List<LayoutParticipant> = synchronized(lock) { participants.values.filter { it.group == group } }

    fun captureGroup(group: String): Map<String, Map<String, String>> = participantsOf(group).associate { it.owner to it.capture() }

    fun dismissNotice() = synchronized(lock) { notice = null }

    // ------------------------------------------------------------------ IO

    private fun mutate(change: (LayoutDocument) -> LayoutDocument?): Boolean = synchronized(lock) {
        val next = change(doc) ?: return@synchronized true
        if (readOnly) return@synchronized false
        val stamped = next.copy(schemaVersion = SCHEMA_VERSION, savedAtEpochMs = nowMs())
        if (write(stamped)) {
            doc = stamped
            true
        } else {
            false
        }
    }

    private fun write(next: LayoutDocument, keepBackup: Boolean = true): Boolean {
        val bytes = json.encodeToString(LayoutDocument.serializer(), next).toByteArray(Charsets.UTF_8)
        if (bytes.size > maxBytes) {
            notice = "The layout store reached its size limit; the change was not saved."
            return false
        }
        return runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp-${Thread.currentThread().id}-${System.nanoTime()}")
            tmp.writeBytes(bytes)
            if (keepBackup && file.isFile) Files.copy(file.toPath(), backupFile().toPath(), StandardCopyOption.REPLACE_EXISTING)
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        }.getOrDefault(false)
    }

    private fun backupFile() = File(file.parentFile, file.name + ".bak")

    private fun load(): Triple<LayoutDocument, LayoutStoreStatus, String?> {
        if (!file.exists()) return Triple(LayoutDocument(), LayoutStoreStatus.CREATED, null)
        when (val main = read(file)) {
            is Read.Ok -> return Triple(main.doc, LayoutStoreStatus.OK, null)
            is Read.Newer -> return Triple(
                LayoutDocument(), LayoutStoreStatus.NEWER_SCHEMA_READ_ONLY,
                "Layouts were saved by a newer FOT version (schema ${main.version}). Defaults are shown and nothing is saved until that version is back.",
            )
            is Read.Bad -> {
                quarantine(file, main.reason)
                val bak = backupFile()
                val fromBackup = if (bak.isFile) read(bak) else null
                if (fromBackup is Read.Ok) {
                    write(fromBackup.doc, keepBackup = false) // the damaged main must not replace the good backup
                    return Triple(fromBackup.doc, LayoutStoreStatus.RECOVERED_FROM_BACKUP, "Saved layouts were damaged (${main.reason}); the last good copy was restored.")
                }
                return Triple(LayoutDocument(), LayoutStoreStatus.QUARANTINED_DEFAULTS, "Saved layouts were damaged (${main.reason}) and moved aside; defaults are in use.")
            }
        }
    }

    private sealed interface Read {
        data class Ok(val doc: LayoutDocument) : Read
        data class Newer(val version: Int) : Read
        data class Bad(val reason: String) : Read
    }

    private fun read(f: File): Read {
        val size = f.length()
        if (size > maxBytes) return Read.Bad("over ${maxBytes / 1024} KiB")
        val text = runCatching { f.readText(Charsets.UTF_8) }.getOrElse { return Read.Bad("unreadable") }
        val obj = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrElse { return Read.Bad("not valid JSON") }
        val version = obj["schemaVersion"]?.jsonPrimitive?.intOrNull ?: return Read.Bad("no schema version")
        if (version > SCHEMA_VERSION) return Read.Newer(version)
        if (version < 1) return Read.Bad("schema $version")
        val decoded = runCatching { json.decodeFromJsonElement(LayoutDocument.serializer(), obj) }.getOrElse { return Read.Bad("unexpected shape") }
        if (decoded.sections.values.any { !sectionWithinBounds(it) } || decoded.layouts.size > MAX_LAYOUTS_TOTAL) return Read.Bad("out of bounds")
        return Read.Ok(decoded.copy(layouts = currentGroups(decoded.layouts)))
    }

    /** Layouts saved under a group of the earlier navigation move to the screen that shows it now. A name that is taken gets a number. */
    private fun currentGroups(layouts: List<NamedLayout>): List<NamedLayout> {
        if (layouts.none { it.group in EARLIER_GROUPS }) return layouts
        val moved = layouts.filter { it.group !in EARLIER_GROUPS }.toMutableList()
        layouts.filter { it.group in EARLIER_GROUPS }.forEach { old ->
            val group = EARLIER_GROUPS.getValue(old.group)
            val name = generateSequence(1) { it + 1 }.map { n -> if (n == 1) old.name else "${old.name.take(MAX_NAME_CHARS - 4)} $n" }
                .first { candidate -> moved.none { it.group == group && it.name == candidate } }
            moved += old.copy(group = group, name = name)
        }
        return moved
    }

    private fun quarantine(f: File, reason: String) {
        val dir = File(f.parentFile, "quarantine")
        dir.mkdirs()
        val target = File(dir, "${f.name}.corrupt-${nowMs()}")
        if (runCatching { Files.copy(f.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }.isSuccess) {
            quarantinedFiles += target
            File(dir, "${target.name}.reason.txt").runCatching { writeText(reason) }
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1

        private val EARLIER_GROUPS = mapOf("HOME" to "TRADE", "INTELLIGENCE" to "RESEARCH", "STRATEGY" to "RESEARCH", "PORTFOLIO_RISK" to "RESEARCH", "MASTER_AI" to "RESEARCH", "MEMORY" to "RESEARCH")
        const val FILE_NAME = "layout/layout_store.json"
        const val MIGRATED_SUFFIX = ".migrated-bak"
        const val DEFAULT_MAX_BYTES: Long = 2L * 1024 * 1024
        const val MAX_SECTION_ENTRIES = 4096
        const val MAX_VALUE_CHARS = 256 * 1024
        const val MAX_NAME_CHARS = 40
        const val MAX_ROUTE_CHARS = 200
        const val MAX_LAYOUTS_PER_GROUP = 20
        const val MAX_LAYOUTS_TOTAL = 200
        const val MAX_MIGRATIONS = 50

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
        private val instances = ConcurrentHashMap<String, LayoutStore>()

        fun sectionWithinBounds(values: Map<String, String>): Boolean =
            values.size <= MAX_SECTION_ENTRIES && values.all { (k, v) -> k.length <= MAX_VALUE_CHARS && v.length <= MAX_VALUE_CHARS }

        /** The store under an app files directory (`files/fot`). */
        fun fileIn(filesDir: File): File = File(filesDir, FILE_NAME)

        /** One instance per file per process, so every writer shares one lock and one document. */
        fun shared(file: File): LayoutStore = instances.computeIfAbsent(file.absoluteFile.normalize().path) { LayoutStore(file) }

        /** Drops the per-process instances: the next [shared] call re-reads disk. Simulates process death in tests. */
        fun dropSharedInstances() = instances.clear()
    }
}

/** A component whose layout the store can capture, apply and reset (in memory, never persisted). */
interface LayoutParticipant {
    val owner: String
    /** A [com.fot.core.model.shell.FotNavGroup] name. */
    val group: String
    fun capture(): Map<String, String>
    fun apply(values: Map<String, String>)
    fun reset()
}

enum class LayoutStoreStatus { CREATED, OK, RECOVERED_FROM_BACKUP, QUARANTINED_DEFAULTS, NEWER_SCHEMA_READ_ONLY }

enum class LayoutSaveResult { SAVED, OVERWRITTEN, EXISTS, INVALID_NAME, LIMIT, TOO_LARGE, READ_ONLY, WRITE_FAILED }

@Serializable
data class LayoutSession(val route: String? = null, val group: String? = null, val savedAtEpochMs: Long = 0L)

@Serializable
data class NamedLayout(val group: String, val name: String, val savedAtEpochMs: Long, val sections: Map<String, Map<String, String>>)

@Serializable
data class LayoutMigration(val source: String, val section: String, val items: Int, val presets: Int, val atEpochMs: Long, val backup: String)

@Serializable
data class LayoutDocument(
    val schemaVersion: Int = LayoutStore.SCHEMA_VERSION,
    val savedAtEpochMs: Long = 0L,
    val session: LayoutSession = LayoutSession(),
    val sections: Map<String, Map<String, String>> = emptyMap(),
    val layouts: List<NamedLayout> = emptyList(),
    val migrations: List<LayoutMigration> = emptyList(),
)
