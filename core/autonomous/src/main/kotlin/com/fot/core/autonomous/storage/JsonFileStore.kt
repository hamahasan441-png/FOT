package com.fot.core.autonomous.storage

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Small, safe JSON persistence helper used by the P2.2 learning, strategy-version, experiment,
 * template-history and paper-trading stores. Writes go to a temp file and are renamed; a corrupt
 * or unsupported file is reported as a warning and the caller falls back to an empty state.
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

    fun load(fallback: () -> T): T {
        if (!file.exists()) return fallback()
        return runCatching {
            val decoded = json.decodeFromString(serializer, file.readText())
            if (!schemaSupported(decoded)) {
                lastLoadWarning = "${file.name}: ${schemaWarning(decoded)}; defaults used."
                fallback()
            } else {
                decoded
            }
        }.getOrElse { error ->
            lastLoadWarning = "${file.name} unreadable (${error.javaClass.simpleName}); defaults used."
            fallback()
        }
    }

    fun save(value: T): Boolean = runCatching {
        val parent = file.parentFile
        parent?.mkdirs()
        val temp = File(parent, file.name + ".tmp")
        temp.writeText(json.encodeToString(serializer, value))
        if (file.exists()) file.delete()
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
        lastPersistWarning = null
        true
    }.getOrElse { error ->
        lastPersistWarning = "${file.name} could not be written (${error.javaClass.simpleName})"
        false
    }

    val persistWarning: String? get() = lastPersistWarning
}

internal fun atomicWriteText(file: File, text: String): Boolean = runCatching {
    file.parentFile?.mkdirs()
    val temp = File(file.parentFile, file.name + ".tmp")
    temp.writeText(text)
    if (file.exists()) file.delete()
    if (!temp.renameTo(file)) {
        file.writeText(temp.readText())
        temp.delete()
    }
    true
}.getOrDefault(false)
