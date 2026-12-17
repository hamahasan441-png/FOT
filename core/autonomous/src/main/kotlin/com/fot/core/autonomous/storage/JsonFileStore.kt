package com.fot.core.autonomous.storage

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Small, safe JSON persistence helper used by the P2.2 learning, strategy-version, experiment,
 * template-history and paper-trading stores. Writes go to a temp file and are renamed; a corrupt
 * or unsupported file is reported as a warning, quarantined to a `.corrupt-*` backup and the
 * caller falls back to an empty state. Writes are blocked when the original file cannot be backed
 * up or has a newer unsupported schema, so uncertain data is never overwritten silently.
 */
internal class JsonFileStore<T>(
    private val file: File,
    private val serializer: KSerializer<T>,
    private val schemaSupported: (T) -> Boolean = { true },
    private val schemaWarning: (T) -> String = { "Unsupported schema" },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    var lastLoadWarning: String? = null
        private set
    private var lastPersistWarning: String? = null
    private var persistBlockedReason: String? = null

    fun load(fallback: () -> T): T {
        if (!file.exists()) {
            lastLoadWarning = null
            persistBlockedReason = null
            return fallback()
        }
        return runCatching {
            val decoded = json.decodeFromString(serializer, file.readText())
            if (!schemaSupported(decoded)) {
                val baseWarning = "${file.name}: ${schemaWarning(decoded)}; defaults used."
                val backupPath = quarantineFile()
                persistBlockedReason = "contains an unsupported schema; writes are blocked to protect the original file"
                lastLoadWarning = listOfNotNull(
                    baseWarning,
                    if (backupPath != null) "Original file backed up to $backupPath; writes are blocked to protect newer data."
                    else "Backup failed; writes are blocked to protect the original file.",
                ).joinToString(" ")
                fallback()
            } else {
                lastLoadWarning = null
                persistBlockedReason = null
                decoded
            }
        }.getOrElse { error ->
            val baseWarning = "${file.name} unreadable (${error.javaClass.simpleName}); defaults used."
            val backupPath = quarantineFile()
            lastLoadWarning = listOfNotNull(
                baseWarning,
                if (backupPath != null) "Original file backed up to $backupPath."
                else "Backup failed; writes are blocked to protect the original file.",
            ).joinToString(" ")
            fallback()
        }
    }

    /** Copies the unreadable/unsupported original to a unique `.corrupt-*` file before any write can replace it. */
    private fun quarantineFile(): String? {
        if (!file.isFile) {
            persistBlockedReason = "is not a regular file; writes are blocked to protect it"
            return null
        }
        val parent = file.parentFile
        val base = "${file.name}.corrupt-${System.currentTimeMillis()}"
        var backup = File(parent, base)
        var suffix = 1
        while (backup.exists()) backup = File(parent, "$base-${suffix++}")
        val ok = runCatching {
            file.copyTo(backup, overwrite = false)
            true
        }.getOrDefault(false)
        if (!ok) {
            persistBlockedReason = "could not be backed up; writes are blocked to protect the original file"
            return null
        }
        return backup.absolutePath
    }

    fun save(value: T): Boolean {
        lastPersistWarning = null
        val blocked = persistBlockedReason
        if (blocked != null) {
            lastPersistWarning = "${file.name} $blocked."
            return false
        }
        return runCatching {
            val parent = file.parentFile
            parent?.mkdirs()
            val temp = File(parent, file.name + ".tmp")
            temp.writeText(json.encodeToString(serializer, value))
            try {
                replaceFile(temp, file)
            } catch (_: Exception) {
                file.writeText(temp.readText())
                temp.delete()
            }
            lastPersistWarning = null
            true
        }.getOrElse { error ->
            lastPersistWarning = "${file.name} could not be written (${error.javaClass.simpleName})"
            false
        }
    }

    val persistWarning: String? get() = lastPersistWarning
}

private fun replaceFile(temp: File, file: File) {
    try {
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (_: Exception) {
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

internal fun atomicWriteText(file: File, text: String): Boolean = runCatching {
    file.parentFile?.mkdirs()
    val temp = File(file.parentFile, file.name + ".tmp")
    temp.writeText(text)
    try {
        replaceFile(temp, file)
    } catch (_: Exception) {
        file.writeText(temp.readText())
        temp.delete()
    }
    true
}.getOrDefault(false)
