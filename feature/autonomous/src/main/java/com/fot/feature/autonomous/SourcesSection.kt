package com.fot.feature.autonomous

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.fot.core.common.format.TimeFormatter
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotText
import com.fot.core.designsystem.theme.FotSpacing
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.Access
import com.fot.core.p23.marketdata.ProviderEntry
import com.fot.core.p23.marketdata.ProviderMatrix
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.marketdata.quotes.QuoteManifest
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What every source of market data can give, how far that was tried, and what arrives from it now. */
@Composable
internal fun SourcesSection(controller: AutonomousController) {
    val saved = savedQuotes(controller, 0).orEmpty()
    FotPanelSection(style = FotPanelStyle.CARD, title = "Data sources", subtitle = "What each source can give this app, and what is missing.", testTag = "data_sources") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space1)) {
            ProviderMatrix.entries.forEach { SourceRow(it, now(controller, it.id, saved)) }
        }
    }
}

@Composable
private fun SourceRow(p: ProviderEntry, now: String?) {
    val t = FotTheme.tokens
    var open by rememberSaveable(p.id) { mutableStateOf(false) }
    val best = p.functions.minBy { it.access.ordinal }.access
    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = FotSpacing.touchTarget)
                .clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open") { open = !open }
                .semantics { stateDescription = if (open) "Open" else "Closed" }
                .padding(vertical = t.space.space1).testTag("source_${p.id}"),
        ) {
            FotText(p.label, style = t.type.label)
            FotText("${p.markets}. ${best.label}." + now?.let { " $it" }.orEmpty(), style = t.type.caption, color = if (best == Access.WORKS) t.colors.textSecondary else t.colors.textMuted)
        }
        if (open) Column(Modifier.fillMaxWidth().padding(start = t.space.space3, bottom = t.space.space2).testTag("source_open_${p.id}"), verticalArrangement = Arrangement.spacedBy(t.space.space1)) {
            p.functions.groupBy { Triple(it.access, it.proof, it.reason) }.forEach { (why, all) ->
                FotText(all.joinToString { it.function.label } + ": ${why.first.label.replaceFirstChar(Char::lowercase)}. ${why.second.label}.", style = t.type.caption)
                FotText(why.third, style = t.type.caption, color = t.colors.textSecondary)
            }
            FotText("Volume: ${p.volume}", style = t.type.caption, color = t.colors.textSecondary)
            FotText("Terms: ${p.terms}", style = t.type.caption, color = t.colors.textSecondary)
        }
    }
}

/** What arrives from a source at this moment, or null when there is nothing to say. */
@Composable
private fun now(controller: AutonomousController, id: String, saved: List<QuoteManifest>): String? {
    val live = controller.live
    return when (id) {
        "binance-spot" -> if (live.settings.active) "On, ${live.settings.instruments.count { !LiveSources.isJForex(it) }} markets." else "Live prices are off."
        "jforex" -> if (live.settings.bridgeActive) "On, ${live.settings.instruments.count(LiveSources::isJForex)} markets." else "Off."
        "cftc" -> if (!controller.positions.enabled) "Off." else controller.positions.stored(controller.terminal.symbolOf(controller.terminal.state.activePane()))?.let { "Report of ${it.report.day}${if (it.old) ", outdated" else ""}." } ?: "On, no report for this market."
        "myfxbook" -> if (controller.crowd.signedIn != true) "Not signed in." else controller.crowd.stored(controller.terminal.symbolOf(controller.terminal.state.activePane())).lastOrNull()?.let { "Asked at ${TimeFormatter.Utc.record(it.knownMs)}." } ?: "Signed in, no numbers for this market."
        "dukascopy-files" -> saved.filter { !it.synthetic }.let { all -> if (all.isEmpty()) "No bid and ask saved." else "Bid and ask of ${all.size} ${if (all.size == 1) "market" else "markets"} saved." }
        else -> null
    }
}

/** The saved bid and ask of tick files: what they cover, whether they are whole, and a way to delete them. */
@Composable
internal fun QuotesSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    val archive = controller.quoteArchive ?: return
    var changes by remember { mutableIntStateOf(0) }
    val all = savedQuotes(controller, changes)
    var asked by remember { mutableStateOf<QuoteManifest?>(null) }
    var deleting by remember { mutableStateOf<QuoteManifest?>(null) }
    var checked by remember { mutableStateOf<Pair<QuoteManifest, List<Long>?>?>(null) }
    FotPanelSection(style = FotPanelStyle.CARD, title = "Saved bid and ask", subtitle = "Kept from imported tick files. Trades of a test can be filled at them.", testTag = "saved_quotes") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.space.space2)) {
            if (all == null) FotText("Reading what is stored.", style = t.type.caption, color = t.colors.textSecondary)
            else if (all.isEmpty()) FotText("Nothing is saved. Import a ZIP with BI5 tick files under Research, Data.", style = t.type.caption, color = t.colors.textSecondary)
            all?.forEach { m ->
                val tag = "${m.instrument}_${m.source}".filter { it.isLetterOrDigit() }.take(40)
                FotKeyValueRow(m.instrument + if (m.synthetic) " (test data)" else "", "${m.quotes} quotes, ${storageSize(m.bytes)}")
                m.chunks.firstOrNull()?.let { FotText("${m.chunks.size} days, ${day(it.firstMs)} to ${day(m.chunks.last().lastMs)}", style = t.type.caption, color = t.colors.textSecondary) }
                checked?.takeIf { it.first == m }?.let { (_, bad) ->
                    FotText(if (bad == null) "Checking…" else if (bad.isEmpty()) "Every day is whole." else "${bad.size} days are damaged or missing. Delete these quotes and import them again.", style = t.type.caption, color = if (bad.isNullOrEmpty()) t.colors.textSecondary else t.colors.warning)
                }
                QuantActionRow {
                    FotButton("Check", onClick = { checked = m to null }, size = FotButtonSize.SMALL, variant = FotButtonVariant.SECONDARY, testTag = "quotes_check_$tag")
                    FotButton(if (asked == m) "Yes, delete ${m.instrument}" else "Delete", onClick = { if (asked == m) deleting = m else asked = m }, size = FotButtonSize.SMALL,
                        variant = if (asked == m) FotButtonVariant.DESTRUCTIVE else FotButtonVariant.SECONDARY, testTag = "quotes_delete_$tag")
                }
                if (asked == m) FotNotice("The saved bid and ask of ${m.instrument} are deleted for good. The bars stay.", tone = t.colors.warning)
            }
        }
    }
    LaunchedEffect(checked?.first, checked?.second == null) {
        val (m, done) = checked ?: return@LaunchedEffect
        if (done == null) checked = m to withContext(Dispatchers.IO) { archive.damaged(m) }
    }
    LaunchedEffect(deleting) {
        val m = deleting ?: return@LaunchedEffect
        withContext(Dispatchers.IO) { archive.delete(m.instrument, m.source) }
        deleting = null
        asked = null
        changes++
    }
}

/** Null until the list was read. */
@Composable
private fun savedQuotes(controller: AutonomousController, changes: Int): List<QuoteManifest>? {
    val list by produceState<List<QuoteManifest>?>(null, controller.lastQuotes, changes) { value = withContext(Dispatchers.IO) { controller.quoteArchive?.all().orEmpty() } }
    return list
}

private fun day(ms: Long) = Instant.ofEpochMilli(ms).atOffset(ZoneOffset.UTC).toLocalDate().toString()
