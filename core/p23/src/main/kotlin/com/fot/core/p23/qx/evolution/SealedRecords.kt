package com.fot.core.p23.qx.evolution

import com.fot.core.p23.common.Hashing
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** A record that is written once and never changed. */
interface Sealed<T> {
    /** Hash of everything else. */
    val id: String
    val atMs: Long
    /** Puts records of the same moment in order. */
    val order: Long
    fun withId(id: String): T
}

/** One file for each record, named after the hash of its content. */
class SealedRecords<T : Sealed<T>>(private val directory: File, private val serializer: KSerializer<T>) {
    private val idPattern = Regex("^[a-f0-9]{64}$")
    private fun store(id: String) = P23JsonStore(File(directory, "$id.json"), serializer)
    private fun hash(value: T) = Hashing.sha256(Json.encodeToString(serializer, value.withId("")))

    /** All records in the order they were made, or null when one is damaged or changed. */
    @Synchronized fun all(): List<T>? {
        if (!directory.exists()) return emptyList()
        if (File(directory, "quarantine").listFiles().orEmpty().isNotEmpty()) return null
        val ids = (directory.listFiles() ?: return null).filter { it.isFile }.map { it.name.substringBefore(".json") }.filter(idPattern::matches).distinct()
        return ids.map { id ->
            val loaded = store(id).load() as? StoreLoadResult.Loaded ?: return null
            loaded.value.takeIf { it.id == id && hash(it) == id } ?: return null
        }.sortedWith(compareBy<T> { it.atMs }.thenBy { it.order }.thenBy { it.id })
    }

    /** Returns the saved record with its ID, or null when it could not be written or is already there. */
    @Synchronized fun add(value: T): T? {
        val sealed = value.withId(hash(value))
        return sealed.takeIf { !store(it.id).file.exists() && store(it.id).save(it) }
    }
}
