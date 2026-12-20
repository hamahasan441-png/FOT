package com.fot.app.command

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.model.command.FotCommand
import com.fot.core.model.command.FotCommandCatalog
import com.fot.core.model.command.FotCommandRanker
import com.fot.core.model.command.RecentCommands
import java.io.File

/**
 * V5 N04 palette state: open/closed, query, keyboard selection, the shortcuts sheet and recent
 * commands. Recents are bounded to [RecentCommands.MAX] and kept in one small file next to the
 * other shell stores until N05's layout store exists. Only command IDs are stored.
 */
class CommandCenter(private val store: File? = null) {
    var paletteOpen by mutableStateOf(false)
        private set
    var shortcutsOpen by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var highlighted by mutableIntStateOf(0)
        private set

    private val recentList = RecentCommands(load())
    var recents: List<String> by mutableStateOf(recentList.items)
        private set

    fun openPalette() {
        shortcutsOpen = false
        query = ""
        highlighted = 0
        paletteOpen = true
    }

    fun closePalette() {
        paletteOpen = false
    }

    fun togglePalette() = if (paletteOpen) closePalette() else openPalette()

    fun openShortcuts() {
        paletteOpen = false
        shortcutsOpen = true
    }

    fun closeShortcuts() {
        shortcutsOpen = false
    }

    fun updateQuery(next: String) {
        query = next.take(MAX_QUERY)
        highlighted = 0
    }

    fun moveHighlight(delta: Int, size: Int) {
        if (size <= 0) { highlighted = 0; return }
        highlighted = (highlighted + delta).mod(size)
    }

    /** Ranked results: a typed Run Card ID first (validated), then the fuzzy-ranked catalog. */
    fun results(commands: List<FotCommand>, limit: Int = 50): List<FotCommand> {
        val dynamic = FotCommandCatalog.runCardCommand(query)
        val ranked = FotCommandRanker.rank(commands, query, recents, limit)
        return (listOfNotNull(dynamic) + ranked).take(limit)
    }

    fun recordSuccess(command: FotCommand) {
        if (!ID.matches(command.id)) return
        recents = recentList.record(command.id)
        save()
    }

    private fun load(): List<String> = runCatching {
        store?.takeIf { it.isFile }?.readLines()?.map { it.trim() }?.filter { ID.matches(it) }?.take(RecentCommands.MAX)
    }.getOrNull().orEmpty()

    private fun save() {
        val file = store ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(recents.joinToString("\n"))
            if (!tmp.renameTo(file)) { file.writeText(recents.joinToString("\n")); tmp.delete() }
        }
    }

    companion object {
        const val MAX_QUERY = 120
        private val ID = Regex("^[A-Za-z0-9][A-Za-z0-9:._-]{0,100}$")
    }
}
