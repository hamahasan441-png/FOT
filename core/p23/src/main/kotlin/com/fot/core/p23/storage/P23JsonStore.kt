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

    fun load(): StoreLoadResult<T> {
        if (!file.exists()) {
            if (!backup1.exists() && !backup2.exists()) return StoreLoadResult.Empty()
        }
        val primaryResult = if (file.exists()) readFile(file) else null
        if (primaryResult is StoreLoadResult.Loaded) return primaryResult
        if (primaryResult is StoreLoadResult.Corrupt && primaryResult.newerSchema) {
            blockedByNewerSchema = true
            return primaryResult
        }
        val backupResult = listOf(backup1, backup2).firstNotNullOfOrNull { backup ->
            if (backup.exists()) readFile(backup) else null
        }
        if (primaryResult is StoreLoadResult.Corrupt) {
            val quarantined = runCatching { quarantine(file) }.getOrNull()
            if (backupResult is StoreLoadResult.Loaded) {
                return backupResult.copy(recoveredFromBackup = true)
            }
            if (backupResult is StoreLoadResult.Corrupt) {
                runCatching { quarantine(backup1) }
                return StoreLoadResult.Corrupt("Primary and backup are corrupt. Primary: ${primaryResult.message}. Backup: ${backupResult.message}", quarantined?.absolutePath)
            }
            return primaryResult.copy(quarantineFile = quarantined?.absolutePath)
        }
        if (backupResult is StoreLoadResult.Loaded) return backupResult.copy(recoveredFromBackup = true)
        return backupResult ?: StoreLoadResult.Empty(hadFiles = file.exists() || backup1.exists() || backup2.exists())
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
    fun saveAs(value: T, version: Int): Boolean = synchronized(locks[file.absolutePath.hashCode() and 63]) {
        require(version in schemaVersion..maxSupportedSchemaVersion)
        lastSaveWarning = null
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
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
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
        val tmp = File(parent, file.name + ".tmp-" + System.nanoTime())
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        val verifyText = tmp.readText(Charsets.UTF_8)
        if (verifyText != text) {
            tmp.delete()
            lastSaveWarning = "Written temp file verification failed for ${file.name}; original file untouched."
            return false
        }
        if (file.exists()) {
            // Keep recoverable backups of the previous file without deleting valid older backup data.
            if (backup1.exists()) {
                Files.copy(backup1.toPath(), backup2.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            Files.copy(file.toPath(), backup1.toPath(), StandardCopyOption.REPLACE_EXISTING)
            try {
                FileChannel.open(backup1.toPath(), StandardOpenOption.WRITE).use { it.force(true) }
            } catch (_: Exception) {
                // fsync of backup is best-effort on filesystems that do not support it.
            }
        }
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            runCatching { Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }.getOrElse {
                tmp.delete()
                lastSaveWarning = "Atomic replacement failed for ${file.name}; previous file preserved."
                return false
            }
        }
        val readBack = readFile(file)
        if (readBack !is StoreLoadResult.Loaded) {
            lastSaveWarning = "Post-write verification failed for ${file.name}; previous backups preserved."
            return false
        }
        return true
    }

    fun quarantine(source: File = file): File? {
        if (!source.exists()) return null
        val dir = File(source.parentFile, "quarantine").apply { mkdirs() }
        val stamp = nowMs()
        val target = File(dir, "${source.name}.corrupt-$stamp")
        Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        source.delete()
        return target
    }
}
