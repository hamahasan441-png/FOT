package com.fot.core.p23.omega.dna

import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import kotlinx.serialization.Serializable
import java.io.File

/** Everything that one search has tried until now. [round] is 1 for the first search of a mission and 2 for the one after its tests. */
@Serializable
data class SavedSearch(val missionId: String, val round: Int, val version: String, val trials: List<DnaTrial> = emptyList(), val end: SearchEnd? = null, val methods: List<MethodRecord> = emptyList(), val chosen: List<Int> = emptyList())

/** The trials of the searches, one file for each round of each mission. The mission itself keeps only the result. */
class SearchStore(private val directory: File) {
    private val idPattern = Regex("^[a-f0-9-]{36}$")
    private fun store(id: String, round: Int) = P23JsonStore(File(directory, "$id-$round.json"), SavedSearch.serializer())

    /** Null when there is none or when it cannot be read. The search then begins again and gives the same trials. */
    @Synchronized fun load(id: String, round: Int): SavedSearch? {
        if (!idPattern.matches(id) || round !in 1..2) return null
        return (store(id, round).load() as? StoreLoadResult.Loaded)?.value?.takeIf { it.missionId == id && it.round == round && it.version == DnaSearch.VERSION }
    }

    @Synchronized fun save(search: SavedSearch) {
        val s = store(search.missionId, search.round)
        check(idPattern.matches(search.missionId) && s.save(search)) { s.lastSaveWarning ?: "The search could not be saved." }
    }
}
