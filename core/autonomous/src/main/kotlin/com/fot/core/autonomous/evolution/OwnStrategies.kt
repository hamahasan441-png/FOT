package com.fot.core.autonomous.evolution

import com.fot.core.autonomous.storage.JsonFileStore
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.StrategyLifecycle
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
internal data class OwnStrategiesFile(val schemaVersion: Int = OwnStrategies.SCHEMA_VERSION, val strategies: List<StrategyDefinition> = emptyList())

/** The strategies that the owner built or read from a file. They stay until the owner deletes them. */
class OwnStrategies(file: File?) {
    private val store = file?.let {
        JsonFileStore(it, OwnStrategiesFile.serializer(), { f -> f.schemaVersion in 1..SCHEMA_VERSION }, { f -> "Unsupported schema ${f.schemaVersion}" })
    }
    /** Rules that this version cannot run are not shown, and they stay in the file. */
    private val unusable: List<StrategyDefinition>
    private var list: List<StrategyDefinition>
    /** Why older strategies are missing, or null. */
    val problem: String?

    init {
        val (good, bad) = store?.load { OwnStrategiesFile() }?.strategies.orEmpty().partition { StrategyValidator.validate(it).isEmpty() }
        list = good
        unusable = bad
        problem = store?.lastLoadWarning ?: bad.takeIf { it.isNotEmpty() }?.let { b -> "Not shown, because this version cannot run them: ${b.joinToString { it.name }}. They stay in the file." }
    }

    @Synchronized fun all(): List<StrategyDefinition> = list

    /** Returns why [strategy] could not be kept, or null. A strategy that is there already is never replaced. */
    @Synchronized fun add(strategy: StrategyDefinition): String? = when {
        (list + unusable).any { it.id == strategy.id } -> "A strategy with the ID ${strategy.id} exists already."
        list.size >= MAX_KEPT -> "$MAX_KEPT strategies are kept. Delete one first."
        else -> keep(list + strategy)
    }

    @Synchronized fun delete(id: String): String? = keep(list.filterNot { it.id == id })

    private fun keep(next: List<StrategyDefinition>): String? {
        if (store != null && !store.save(OwnStrategiesFile(strategies = unusable + next))) return store.persistWarning ?: "The strategies could not be written."
        list = next
        return null
    }

    companion object {
        const val FILE_NAME = "own_strategies.json"
        const val SCHEMA_VERSION = 1
        const val MAX_KEPT = 200
    }
}

/**
 * One strategy as a file, for another phone or a copy. It holds rules and no proof: approval, tests and the state of a
 * strategy stay where they were earned, and a file that claims them is read as a draft.
 */
object StrategyFile {
    @Serializable
    private data class Content(val format: String, val formatVersion: Int, val strategy: StrategyDefinition)

    sealed interface Read {
        class Ok(val strategy: StrategyDefinition) : Read
        class Refused(val reason: String) : Read
    }

    const val MAX_CHARS = 256 * 1024
    private const val FORMAT = "fot-strategy"
    private const val VERSION = 1
    private const val MAX_NESTING = 40
    private val ID = Regex("[A-Za-z0-9._:@-]{1,120}")
    private val json = Json { encodeDefaults = true; prettyPrint = true }

    fun write(strategy: StrategyDefinition): String = json.encodeToString(Content.serializer(), Content(FORMAT, VERSION, draft(strategy)))

    /** The text of a file from outside. It stops at the largest size, so a wrong file cannot fill the memory. */
    fun text(input: java.io.InputStream): String {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        while (bytes.size() <= MAX_CHARS) { val n = input.read(buffer); if (n < 0) break; bytes.write(buffer, 0, n) }
        return bytes.toString("UTF-8")
    }

    fun read(text: String): Read {
        if (text.length > MAX_CHARS) return Read.Refused("The file is larger than a strategy can be.")
        if (nesting(text) > MAX_NESTING) return Read.Refused("The rules of the file are nested too deeply.")
        val content = runCatching { json.decodeFromString(Content.serializer(), text) }.getOrNull() ?: return Read.Refused("This is no strategy file of FOT, or it is damaged.")
        if (content.format != FORMAT) return Read.Refused("This is no strategy file of FOT.")
        if (content.formatVersion != VERSION) return Read.Refused("The file was written by a newer version of FOT.")
        val s = draft(content.strategy)
        if (!ID.matches(s.id) || s.version.length > 60 || s.name.length > 120 || s.name.any { it.isISOControl() }) return Read.Refused("The name, version or ID of the strategy is not allowed.")
        val errors = StrategyValidator.validate(s)
        return if (errors.isEmpty()) Read.Ok(s) else Read.Refused("The strategy is not valid: ${errors.take(3).joinToString("; ")}")
    }

    private fun draft(s: StrategyDefinition) = s.copy(lifecycle = StrategyLifecycle.DRAFT, ownerApproval = null, testReports = emptyList(), riskValidation = null, rollbackVersionId = null)

    private fun nesting(text: String): Int {
        var depth = 0
        var most = 0
        var quoted = false
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '\\' -> if (quoted) i++
                '"' -> quoted = !quoted
                '{', '[' -> if (!quoted) most = maxOf(most, ++depth)
                '}', ']' -> if (!quoted) depth--
            }
            i++
        }
        return most
    }
}
