package com.fot.core.p23.omega.dna

import com.fot.core.p23.qx.mission.TournamentMemory
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import java.io.File

/**
 * Everything that one search has tried until now. [round] is 1 for the first search of a mission and 2 for the one after its tests.
 * [prior] is what the search knew about its methods before the first try. It is saved, so that a stopped search goes on in the same way.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SavedSearch(val missionId: String, val round: Int, val version: String, val trials: List<DnaTrial> = emptyList(), val end: SearchEnd? = null, val methods: List<MethodRecord> = emptyList(), val chosen: List<Int> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val prior: List<MethodRecord> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val memory: TournamentMemory? = null)

/** The trials of the searches, one file for each round of each mission. The mission itself keeps only the result. */
class SearchStore(private val directory: File) {
    private val idPattern = Regex("^[a-f0-9-]{36}$")
    private fun store(id: String, round: Int) = P23JsonStore(File(directory, "$id-$round.json"), SavedSearch.serializer())

    /** Null when there is none or when it cannot be read. The search then begins again and gives the same trials. */
    @Synchronized fun load(id: String, round: Int): SavedSearch? {
        if (!idPattern.matches(id) || round !in 1..2) return null
        return (store(id, round).load() as? StoreLoadResult.Loaded)?.value?.takeIf { it.missionId == id && it.round == round && it.version == DnaSearch.VERSION }
    }

    /** The searches of the mission [id], the first round first. */
    fun all(id: String): List<SavedSearch> = (1..2).mapNotNull { load(id, it) }

    private fun files(id: String): List<File> = if (!idPattern.matches(id)) emptyList() else directory.listFiles { f -> f.isFile && f.name.startsWith("$id-") }.orEmpty().toList()

    /** What the lists of the mission [id] take, with their older copies. */
    @Synchronized fun bytes(id: String): Long = files(id).sumOf(File::length)

    /** Deletes the lists of the mission [id]. The mission itself keeps its counts and results. Gives back what was freed. */
    @Synchronized fun delete(id: String): Long = files(id).sumOf { f -> f.length().let { n -> if (f.delete()) n else 0L } }

    @Synchronized fun save(search: SavedSearch) {
        val s = store(search.missionId, search.round)
        check(idPattern.matches(search.missionId) && s.save(search)) { s.lastSaveWarning ?: "The search could not be saved." }
    }
}
