package com.fot.core.p23.storage

import com.fot.core.p23.common.Hashing
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

sealed interface StoreLoadResult<out T> {
    data class Loaded<T>(val value: T, val recoveredFromBackup: Boolean = false) : StoreLoadResult<T>
    data class Empty(val hadFiles: Boolean = false) : StoreLoadResult<Nothing>
    data class Corrupt(val message: String, val quarantineFile: String? = null, val newerSchema: Boolean = false) : StoreLoadResult<Nothing>
}

/**
 * Integrity-aware JSON store for P2.3:
 * - atomic write (temp file + fsync + verify + atomic move)
 * - envelope schema version, payload SHA-256, rotated recoverable backups
 * - corrupt file quarantine (never silently deleted)
 * - refuses to overwrite a newer unsupported schema version
 * - never reports success after failed persistence
 */
class P23JsonStore<T>(
    val file: File,
    private val serializer: KSerializer<T>,
    private val schemaVersion: Int = 1,
    private val maxSupportedSchemaVersion: Int = schemaVersion,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = false }
    var lastSaveWarning: String? = null
        private set
    var blockedByNewerSchema: Boolean = false
        private set

    private val backup1: File get() = File(file.parentFile, file.name + ".bak1")
    private val backup2: File get() = File(file.parentFile, file.name + ".bak2")

    private val lock get() = locks[file.absolutePath.hashCode() and 63]

    fun load(): StoreLoadResult<T> = synchronized(lock) {
        val primary = if (file.exists()) readFile(file) else null
        if (primary is StoreLoadResult.Loaded) return primary
        val damaged = mutableListOf<Pair<File, StoreLoadResult.Corrupt>>()
        if (primary is StoreLoadResult.Corrupt) damaged += file to primary
        var recovered: StoreLoadResult.Loaded<T>? = null
        for (backup in listOf(backup1, backup2)) {
            if (damaged.any { it.second.newerSchema } || !backup.exists()) continue
            when (val result = readFile(backup)) {
                is StoreLoadResult.Loaded -> { recovered = result; break }
                is StoreLoadResult.Corrupt -> damaged += backup to result
                else -> Unit
            }
        }
        // Never roll back past a version we do not understand, even on a backup-only restore.
        damaged.firstOrNull { it.second.newerSchema }?.let {
            blockedByNewerSchema = true
            return it.second
        }
        val first = damaged.firstOrNull()
        val path = damaged.mapNotNull { (source, _) -> runCatching { quarantine(source) }.getOrNull() }.firstOrNull()
        when {
            recovered != null -> recovered.copy(recoveredFromBackup = true)
            first != null -> first.second.copy(quarantineFile = path?.absolutePath)
            else -> StoreLoadResult.Empty()
        }
    }

    private fun readFile(source: File): StoreLoadResult<T> {
        val text = runCatching { source.readText(Charsets.UTF_8) }.getOrElse { return StoreLoadResult.Corrupt("Unreadable file: ${it.javaClass.simpleName}") }
        if (text.isBlank()) return StoreLoadResult.Corrupt("File is empty.")
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: return StoreLoadResult.Corrupt("Malformed JSON envelope.")
        val version = (root["schemaVersion"] as? JsonPrimitive)?.content?.toIntOrNull()
            ?: return StoreLoadResult.Corrupt("Missing schemaVersion.")
        if (version > maxSupportedSchemaVersion) {
            return StoreLoadResult.Corrupt("Schema version $version is newer than supported $maxSupportedSchemaVersion; refusing to read or overwrite.", newerSchema = true)
        }
        if (version < schemaVersion) {
            return StoreLoadResult.Corrupt("Schema version $version is older than expected $schemaVersion.")
        }
        val expectedHash = (root["payloadSha256"] as? JsonPrimitive)?.content
            ?: return StoreLoadResult.Corrupt("Missing payloadSha256.")
        val payload = root["payload"] ?: return StoreLoadResult.Corrupt("Missing payload.")
        val payloadText = payload.toString()
        val actualHash = Hashing.sha256(payloadText)
        if (actualHash != expectedHash) return StoreLoadResult.Corrupt("Payload hash mismatch (file may be corrupt or tampered).")
        val decoded = runCatching { json.decodeFromJsonElement(serializer, payload) }.getOrElse { return StoreLoadResult.Corrupt("Payload schema mismatch: ${it.message ?: "decode error"}") }
        return StoreLoadResult.Loaded(decoded)
    }

    fun save(value: T): Boolean = saveAs(value, schemaVersion)

    /** Upgrade only on a successful write. A fresh writer must also honour a newer envelope on disk. */
    fun saveAs(value: T, version: Int): Boolean = synchronized(lock) {
        require(version in schemaVersion..maxSupportedSchemaVersion)
        lastSaveWarning = null
        if (file.exists() && !file.isFile) {
            lastSaveWarning = "Storage path is not a regular file: ${file.name}"
            return false
        }
        val current = if (file.isFile) file else if (backup1.isFile) backup1 else backup2
        if (current.isFile) {
            val existing = runCatching {
                val prefix = current.bufferedReader().use { reader ->
                    val chars = CharArray(96)
                    String(chars, 0, reader.read(chars).coerceAtLeast(0))
                }
                heading.find(prefix)?.groupValues?.get(1)?.toIntOrNull() ?: run {
                    val root = json.parseToJsonElement(current.readText()) as JsonObject
                    (root["schemaVersion"] as JsonPrimitive).content.toInt()
                }
            }.getOrNull()
            if (existing == null) {
                lastSaveWarning = "Unreadable schema. Load and recover ${current.name} before saving."
                return false
            }
            if (existing > version) blockedByNewerSchema = true
        }
        if (blockedByNewerSchema) {
            lastSaveWarning = "Refusing to overwrite a newer unsupported schema file: ${file.name}"
            return false
        }
        return runCatching { saveInternal(value, version) }.getOrElse { error ->
            lastSaveWarning = "Persistence failed for ${file.name}: ${error.javaClass.simpleName}: ${error.message ?: "unknown error"}"
            false
        }
    }

    private companion object {
        val locks = Array(64) { Any() }
        val heading = Regex("""^\{"schemaVersion":([0-9]+),""")
    }

    private fun saveInternal(value: T, version: Int): Boolean {
        val parent = file.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            lastSaveWarning = "Could not create directory for ${file.name}"
            return false
        }
        val payloadText = json.encodeToString(serializer, value)
        val payloadElement = json.parseToJsonElement(payloadText)
        val envelope = buildJsonObject {
            put("schemaVersion", version)
            put("writtenAtEpochMs", nowMs())
            put("payloadSha256", Hashing.sha256(payloadElement.toString()))
            put("payload", payloadElement)
        }
        val text = json.encodeToString(JsonObject.serializer(), envelope)
        val tmp = temporary(file)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (tmp.readText(Charsets.UTF_8) != text) {
                lastSaveWarning = "Written temp file verification failed for ${file.name}. Original file untouched."
                return false
            }
            if (file.exists()) {
                // Both copies are staged. A full volume must not truncate an older good backup.
                if (backup1.isFile) backup(backup1, backup2)
                backup(file, backup1)
            }
            replace(tmp, file)
            syncParent(file)
            if (readFile(file) !is StoreLoadResult.Loaded) {
                lastSaveWarning = "Post-write verification failed for ${file.name}. Previous backups preserved."
                return false
            }
            return true
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun temporary(target: File) =
        File(target.parentFile, target.name + ".tmp-" + java.util.UUID.randomUUID())

    private fun backup(source: File, target: File) {
        val staged = temporary(target)
        try {
            Files.copy(source.toPath(), staged.toPath())
            FileChannel.open(staged.toPath(), StandardOpenOption.WRITE).use { it.force(true) }
            replace(staged, target)
        } finally {
            if (staged.exists()) staged.delete()
        }
    }

    private fun replace(staged: File, target: File) {
        try {
            Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            // Same-directory rename on Android. Never unlink the target first.
            if (!staged.renameTo(target)) throw e
        }
    }

    private fun syncParent(target: File) {
        // Directory handles are unsupported by some Android file providers.
        runCatching { FileChannel.open(target.parentFile.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }

    fun quarantine(source: File = file): File? = synchronized(lock) {
        if (!source.isFile) return null
        val dir = File(source.parentFile, "quarantine").apply { mkdirs() }
        val target = File(dir, "${source.name}.corrupt-${nowMs()}-${java.util.UUID.randomUUID()}")
        replace(source, target)
        syncParent(target)
        target
    }
}
