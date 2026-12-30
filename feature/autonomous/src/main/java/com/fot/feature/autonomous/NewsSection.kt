package com.fot.feature.autonomous

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.fot.core.common.format.TimeFormatter
import com.fot.core.common.noted
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotConfirmDialog
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.marketdata.news.CalendarEdition
import com.fot.core.p23.marketdata.news.EconomicCalendar
import com.fot.core.p23.marketdata.news.NewsEvent
import com.fot.core.p23.marketdata.news.NewsList
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors

/** Keeps the announcements of the owner. Files are read and written on a thread of its own. */
class NewsController internal constructor(file: File?, nowMs: () -> Long, private val publish: (() -> Unit) -> Unit) {
    val list = NewsList(file, nowMs)
    private val work by lazy { Executors.newSingleThreadExecutor { Thread(it, "fot-news").apply { isDaemon = true } } }

    var events: List<NewsEvent> by mutableStateOf(list.events)
        private set
    var message: String? by mutableStateOf(null)
        private set

    var edition: CalendarEdition? by mutableStateOf(null)
        private set

    init {
        if (file != null && File(file.parentFile, EconomicCalendar.FILE_NAME).exists()) {
            work.execute {
                val current = runCatching { list.history.snapshot()?.edition }
                publish {
                    edition = current.getOrNull()
                    if (current.isFailure) message = "Calendar unavailable. The original history needs review."
                }
            }
        }
    }

    fun readCalendar(open: () -> InputStream?) = act {
        val imported = list.history.importCsv(checkNotNull(open()) { "Calendar file unavailable." })
        publish { edition = imported.edition }
        "${imported.added} schedule revisions added. Only information known at decision time is eligible."
    }

    fun add(time: String, currency: String, title: String, done: () -> Unit) = act {
        val got = list.add(time, currency, title)
        if (got.problem == null) publish(done)
        got.problem ?: if (got.added == 0) "It is in the list already." else null
    }

    fun read(open: () -> InputStream?) = act {
        val got = list.read(checkNotNull(open()) { "The file could not be opened." })
        got.problem ?: listOfNotNull("${got.added} new announcement(s).", got.refused.takeIf { it.isNotEmpty() }?.let { "${it.size} line(s) were not understood. ${it.first()}" }).joinToString(" ")
    }

    fun remove(event: NewsEvent) = act { if (list.remove(event)) null else "The change could not be saved." }
    fun clear() = act { if (list.clear()) null else "The list could not be deleted." }

    private fun act(job: () -> String?) = work.execute {
        val said = runCatching(job).noted("List of news").getOrElse { "It did not work: ${it.message ?: it.javaClass.simpleName}" }
        publish { events = list.events; message = said }
    }
}

@Composable
internal fun NewsSection(controller: AutonomousController) {
    val t = FotTheme.tokens
    val news = controller.news
    val context = LocalContext.current
    var time by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var asks by remember { mutableStateOf(false) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> if (uri != null) news.read { context.contentResolver.openInputStream(uri) } }
    val history = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) news.readCalendar { context.contentResolver.openInputStream(uri) }
    }
    FotPanelSection(
        style = FotPanelStyle.CARD, title = "Scheduled news",
        subtitle = "FOT has no licensed calendar of news and makes none up. Write down the announcements that matter to you, or read them from a file. From 30 minutes before one until 15 minutes after it, the reading of the chart says No trade.",
    ) {
        Column(Modifier.fillMaxWidth().testTag("news"), verticalArrangement = Arrangement.spacedBy(t.space.space3)) {
            FotNotice("Historical calendar v1 · CPI, EMPLOYMENT, FOMC. Dates need UTC offsets. Use the event's local offset and IANA timezone. " +
                "Only known schedule revisions annotate price-level studies. Missing rows mean unknown coverage.\n${EconomicCalendar.HEADER}", tone = t.colors.info)
            news.edition?.let { e ->
                FotKeyValueRow("Versions saved", "${e.rows} rows · ${e.bytes} bytes last file")
                FotKeyValueRow("Calendar SHA-256", e.digest)
                FotKeyValueRow("Last file SHA-256", e.fileHash)
            }
            FotButton("Import historical calendar", onClick = { history.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) },
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "news_history_read")
            FotTextField(time, { time = it }, label = "Time in UTC, like 2026-12-31 13:30", testTag = "news_time")
            FotTextField(currency, { currency = it }, label = "Currency, like USD. Empty for every market", testTag = "news_currency")
            FotTextField(title, { title = it }, label = "Name", testTag = "news_title")
            QuantActionRow {
                FotButton("Add", onClick = { news.add(time, currency, title) { time = ""; title = "" } }, enabled = time.isNotBlank() && title.isNotBlank(), size = FotButtonSize.SMALL, testTag = "news_add")
                FotButton("Read a file", onClick = { open.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "news_file")
                if (news.events.isNotEmpty()) FotButton("Delete the list", onClick = { asks = true }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "news_clear")
            }
            FotNotice("A file has one announcement in each line: time,currency,title.")
            news.message?.let { FotNotice(it, testTag = "news_message") }
            val now = controller.terminal.realNowMs()
            val next = news.events.filter { it.atMs >= now }
            FotKeyValueRow("In the list", if (news.events.isEmpty()) "Nothing. The news filter says that it does not know." else "${news.events.size}, ${next.size} of them ahead", mono = false)
            next.take(SHOWN).forEach { e ->
                FotKeyValueRow(TimeFormatter.Utc.record(e.atMs), listOf(e.currency, e.title).filter { it.isNotEmpty() }.joinToString(", "), mono = false)
                FotButton("Take it out", onClick = { news.remove(e) }, variant = FotButtonVariant.GHOST, size = FotButtonSize.SMALL, testTag = "news_remove_${e.atMs}")
            }
        }
    }
    if (asks) FotConfirmDialog("Delete the list of news?", "All ${news.events.size} announcements go away. The filter then does not know any news.", "Delete the list", onConfirm = { asks = false; news.clear() }, onDismiss = { asks = false })
}

private const val SHOWN = 8
