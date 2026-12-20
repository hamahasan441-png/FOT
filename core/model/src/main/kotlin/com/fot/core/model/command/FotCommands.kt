package com.fot.core.model.command

import com.fot.core.model.DestinationStatus
import com.fot.core.model.FotDestination
import com.fot.core.model.FotDestinations

/*
 * V5 N04 command registry (`fot-v5/05 §4`). Typed commands only: the palette never executes a free
 * navigation string. Commands that would cross the product boundary (live orders, broker
 * execution, promotion without approval) do not exist here.
 */

/** What a command does. The app shell maps each action to a controller or navigation call. */
sealed interface FotCommandAction {
    /** Open a catalog destination through its own route. */
    data class Navigate(val destinationId: String, val route: String) : FotCommandAction
    data class SetInstrument(val symbol: String) : FotCommandAction
    data class SetTimeframe(val label: String) : FotCommandAction
    data class ToggleChartLayer(val layerId: String) : FotCommandAction
    /** Simulated backtest of the active strategy on the current chart (research only). */
    data object RunBacktest : FotCommandAction
    /** Open a stored Run Card; [runId] has already passed [RunCardIds.parse]. */
    data class OpenRunCard(val runId: String) : FotCommandAction
    data object OpenSettings : FotCommandAction
    data object ShowShortcuts : FotCommandAction
    /** V5 N05: open the layout menu (save, apply, reset) of the group on screen. */
    data object OpenLayouts : FotCommandAction
}

data class FotCommand(
    val id: String,
    val title: String,
    val group: String,
    val action: FotCommandAction,
    val keywords: List<String> = emptyList(),
    val shortcut: String? = null,
    val enabled: Boolean = true,
    /** Shown instead of executing when [enabled] is false (e.g. "Planned · W01"). */
    val status: String? = null,
)

/** Keyboard shortcuts (`05 §4`). [scope] says where the shortcut is active. */
data class FotShortcut(val keys: String, val description: String, val scope: String)

object FotShortcuts {
    const val SCOPE_GLOBAL = "Everywhere"
    const val SCOPE_CHART = "Focused chart"
    const val SCOPE_TERMINAL = "Unified Terminal" // V5 N03 (was "Institutional Terminal")

    const val PALETTE = "Ctrl/⌘ K"
    const val SHORTCUTS = "?"
    const val CLOSE = "Esc"

    val all: List<FotShortcut> = listOf(
        FotShortcut(PALETTE, "Open the command palette", SCOPE_GLOBAL),
        FotShortcut(SHORTCUTS, "Show keyboard shortcuts", SCOPE_GLOBAL),
        FotShortcut(CLOSE, "Close the palette, sheet or dialog", SCOPE_GLOBAL),
        FotShortcut("← →", "Pan the chart", SCOPE_CHART),
        FotShortcut("+ −", "Zoom the chart", SCOPE_CHART),
        FotShortcut("Home / End", "Jump to the first / latest bar", SCOPE_CHART),
        FotShortcut("[ ]", "Previous / next workspace", SCOPE_TERMINAL),
        FotShortcut("R", "Toggle replay", SCOPE_TERMINAL),
        FotShortcut("↑ ↓ Enter", "Move through and run palette results", "Command palette"),
    )
}

/** Run Card IDs typed into the palette: validated, never used as a route. */
object RunCardIds {
    private val ID = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{2,63}$")
    private val PREFIX = Regex("^(?:run\\s*card[\\s:#]*|rc[\\s:#]+)", RegexOption.IGNORE_CASE)

    /** The Run Card ID in [query] ("run card v4-abc123", "rc: vbt-1f2e…", or a bare ID with a known prefix), or null. */
    fun parse(query: String): String? {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || trimmed.length > 80) return null
        val hadPrefix = PREFIX.find(trimmed) != null
        val candidate = if (hadPrefix) trimmed.replaceFirst(PREFIX, "").trim() else trimmed
        if (!ID.matches(candidate)) return null
        // A bare ID only counts when it looks like one FOT writes (vbt-, v4-, r04-, …), so ordinary words are not IDs.
        return candidate.takeIf { hadPrefix || KNOWN_PREFIXES.any { p -> candidate.startsWith(p) } }
    }

    val KNOWN_PREFIXES: List<String> = listOf("vbt-", "v4-", "r04-", "run-", "loop-")
}

/** Builds the typed command list from the catalog and the current chart context. */
object FotCommandCatalog {
    data class LayerRef(val id: String, val label: String)

    fun build(
        instruments: List<String>,
        timeframes: List<String>,
        chartLayers: List<LayerRef>,
        destinations: List<FotDestination> = FotDestinations.all,
    ): List<FotCommand> {
        val out = ArrayList<FotCommand>(destinations.size + instruments.size + timeframes.size + chartLayers.size + 4)
        destinations.sortedBy { it.number }.forEach { d ->
            val route = d.route
            val navigable = route != null && '{' !in route
            val status = when {
                d.status == DestinationStatus.PLANNED -> "Planned${d.note.substringAfter("(", "").substringBefore(")", "").takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}"
                !navigable -> "No route yet · opens inside its host (N03)"
                else -> null
            }
            out.add(
                FotCommand(
                    id = "go:${d.id}",
                    title = "Go to ${d.title}",
                    group = d.group.label,
                    action = FotCommandAction.Navigate(d.id, route ?: ""),
                    keywords = listOf(d.id.replace('-', ' '), d.group.label) + d.legacyRoutes,
                    enabled = navigable && d.status != DestinationStatus.PLANNED,
                    status = status,
                ),
            )
        }
        instruments.forEach { s ->
            out.add(FotCommand("instrument:$s", "Set instrument $s", "Chart", FotCommandAction.SetInstrument(s), keywords = listOf("symbol", "instrument")))
        }
        timeframes.forEach { tf ->
            out.add(FotCommand("timeframe:$tf", "Set timeframe $tf", "Chart", FotCommandAction.SetTimeframe(tf), keywords = listOf("timeframe", "interval")))
        }
        chartLayers.forEach { l ->
            out.add(FotCommand("layer:${l.id}", "Toggle chart layer ${l.label}", "Chart", FotCommandAction.ToggleChartLayer(l.id), keywords = listOf("layer", "overlay", l.id)))
        }
        out.add(FotCommand("action:backtest", "Run backtest on current chart", "Research", FotCommandAction.RunBacktest, keywords = listOf("simulate", "test", "research")))
        out.add(FotCommand("action:settings", "Open settings", "System", FotCommandAction.OpenSettings, keywords = listOf("preferences", "configuration")))
        out.add(FotCommand("action:layouts", "Layouts: save, apply or reset", "System", FotCommandAction.OpenLayouts, keywords = listOf("layout", "workspace", "save", "reset", "restore")))
        out.add(FotCommand("action:shortcuts", "Show keyboard shortcuts", "System", FotCommandAction.ShowShortcuts, keywords = listOf("keys", "help"), shortcut = FotShortcuts.SHORTCUTS))
        return out
    }

    /** The dynamic "Open Run Card <id>" command for a query that parses as a Run Card ID. */
    fun runCardCommand(query: String): FotCommand? = RunCardIds.parse(query)?.let { id ->
        FotCommand("runcard:$id", "Open Run Card $id", "Research", FotCommandAction.OpenRunCard(id), keywords = listOf("run card"))
    }
}

/**
 * Fuzzy ranking. Higher is better: title prefix > word prefix > substring > keyword/group match >
 * in-order subsequence (fewer gaps first). Recent commands get a bonus, and lead an empty query.
 * Ties keep catalog order (stable). Allocation-light: one pass per command, no regex.
 */
object FotCommandRanker {
    fun rank(commands: List<FotCommand>, query: String, recents: List<String> = emptyList(), limit: Int = 50): List<FotCommand> {
        val q = query.trim().lowercase()
        val recentRank = HashMap<String, Int>(recents.size * 2)
        recents.forEachIndexed { i, id -> recentRank.putIfAbsent(id, i) }
        if (q.isEmpty()) {
            val recent = recents.mapNotNull { id -> commands.firstOrNull { it.id == id } }.distinctBy { it.id }
            val rest = commands.filter { it.id !in recentRank }
            return (recent + rest).take(limit)
        }
        val scored = ArrayList<Pair<Int, Int>>(commands.size)
        commands.forEachIndexed { index, c ->
            val s = score(c, q)
            if (s > 0) {
                val bonus = recentRank[c.id]?.let { 50 - it.coerceAtMost(40) } ?: 0
                val enabledBonus = if (c.enabled) 5 else 0
                scored.add((s + bonus + enabledBonus) to index)
            }
        }
        scored.sortWith(compareByDescending<Pair<Int, Int>> { it.first }.thenBy { it.second })
        val out = ArrayList<FotCommand>(minOf(limit, scored.size))
        for (p in scored) { if (out.size >= limit) break; out.add(commands[p.second]) }
        return out
    }

    fun score(c: FotCommand, q: String): Int {
        val title = c.title.lowercase()
        // "Go to " / "Set " / "Toggle chart layer " lead many titles; match the meaningful part too.
        val core = title.removePrefix("go to ").removePrefix("set instrument ").removePrefix("set timeframe ").removePrefix("toggle chart layer ")
        return when {
            core.startsWith(q) || title.startsWith(q) -> 1000 - core.length.coerceAtMost(200)
            wordPrefix(title, q) -> 800 - title.length.coerceAtMost(200)
            title.contains(q) -> 600 - title.indexOf(q).coerceAtMost(200)
            c.keywords.any { it.lowercase().contains(q) } || c.group.lowercase().contains(q) -> 400
            else -> subsequence(title, q)
        }
    }

    private fun wordPrefix(title: String, q: String): Boolean {
        var i = 0
        while (i < title.length) {
            if ((i == 0 || !title[i - 1].isLetterOrDigit()) && title.startsWith(q, i)) return true
            i++
        }
        return false
    }

    /** In-order subsequence match ("bt lab" → "backtesting laboratory"): 1..200, fewer gaps score higher. */
    private fun subsequence(title: String, q: String): Int {
        var ti = 0
        var gaps = 0
        var last = -1
        for (ch in q) {
            if (ch == ' ') continue
            var found = -1
            while (ti < title.length) {
                if (title[ti] == ch) { found = ti; ti++; break }
                ti++
            }
            if (found < 0) return 0
            if (last >= 0 && found != last + 1) gaps++
            last = found
        }
        return (200 - gaps * 20).coerceAtLeast(1)
    }
}

/** Most-recent-first command IDs, bounded (prompt §9: 20). */
class RecentCommands(initial: List<String> = emptyList(), val max: Int = MAX) {
    private val ids = ArrayList<String>(initial.distinct().take(max))

    val items: List<String> get() = ids.toList()

    fun record(id: String): List<String> {
        ids.remove(id)
        ids.add(0, id)
        while (ids.size > max) ids.removeAt(ids.lastIndex)
        return items
    }

    companion object {
        const val MAX = 20
    }
}
