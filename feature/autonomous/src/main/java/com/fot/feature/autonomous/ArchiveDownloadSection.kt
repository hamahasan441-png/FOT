package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotFilterChip
import com.fot.core.designsystem.components.FotInlineLoading
import com.fot.core.designsystem.components.FotNoticeStrip
import com.fot.core.designsystem.components.FotPanelSection
import com.fot.core.designsystem.components.FotPanelStyle
import com.fot.core.designsystem.components.FotTextField
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.catalog.ImportResult
import com.fot.core.p23.marketdata.fetch.BinanceArchive
import com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome
import com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest
import com.fot.core.p23.marketdata.fetch.BinanceMarket

/**
 * Downloads real crypto candles from the public Binance archive to this phone (Phase 04). The owner
 * starts every download here and accepts the publisher's terms first. The researcher fetches by itself only what its
 * questions need, and only after the owner accepted the same terms there.
 */
@Composable
internal fun ArchiveDownloadSection(controller: AutonomousController) {
    val colors = FotTheme.tokens.colors
    val links = LocalUriHandler.current
    var market by remember { mutableStateOf(BinanceMarket.SPOT) }
    var timeframe by remember { mutableStateOf(Timeframe.H1) }
    var symbol by rememberSaveable { mutableStateOf("BTCUSDT") }
    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    var positions by remember { mutableStateOf(false) }
    var accepted by remember { mutableStateOf(false) }
    val suggested = controller.suggestedDownload
    LaunchedEffect(suggested) {
        val s = suggested ?: return@LaunchedEffect
        market = s.market; timeframe = s.timeframe; symbol = s.symbol; from = s.fromMonth; to = s.toMonth; positions = s.positions
        // The terms are for the owner to accept, each time that somebody else filled the form.
        accepted = false
    }
    val progress = controller.archiveProgress
    val unfinished = controller.unfinishedArchive

    FotPanelSection(
        style = FotPanelStyle.CARD,
        title = "Download crypto history",
        subtitle = "Files from the public Binance archive, checked against the published checksums and saved as a dataset on this phone. Volume is what this exchange executed, not the whole market.",
    ) {
        Column(modifier = Modifier.fillMaxWidth().testTag("archive_download"), verticalArrangement = Arrangement.spacedBy(FotTheme.tokens.space.space3)) {
            if (progress != null) {
                FotInlineLoading(label = progress.step + if (progress.monthsTotal > 0) " (${progress.monthsDone} of ${progress.monthsTotal})" else "", modifier = Modifier.testTag("archive_progress"))
                QuantActionButton("Cancel download", "archive_cancel", { it() }) { controller.cancelArchiveDownload() }
                return@Column
            }
            if (unfinished != null) {
                FotNoticeStrip(
                    text = "Unfinished: ${unfinished.symbol} ${unfinished.timeframe.label}, ${unfinished.fromMonth} to ${unfinished.toMonth}. Finished files are kept.",
                    tone = FotTone.INFO,
                    modifier = Modifier.testTag("archive_unfinished"),
                )
                QuantActionRow {
                    QuantActionButton("Continue download", "archive_continue", { it() }) { controller.startArchiveDownload(unfinished) }
                    QuantActionButton("Delete kept files", "archive_discard", { it() }) { controller.discardArchiveDownload() }
                }
            }
            if (suggested != null) FotNoticeStrip(text = "Master AI filled this form. Look at it, read the terms and start the download, or change it. Nothing was loaded.", tone = FotTone.INFO, modifier = Modifier.testTag("archive_suggested"))
            QuantActionRow {
                BinanceMarket.entries.forEach { m -> FotFilterChip(text = m.label, selected = market == m, onClick = { market = m }, testTag = "archive_market_${m.name}") }
            }
            if (market == BinanceMarket.USDM_PERPETUAL) {
                Text(
                    "The funding that was paid always comes with the candles: a backtest and a paper session charge it for every open position.",
                    color = colors.textSecondary, style = FotTheme.tokens.type.caption, modifier = Modifier.testTag("archive_funding"),
                )
                FotFilterChip(text = "Also open interest and long/short ratios", selected = positions, onClick = { positions = !positions }, testTag = "archive_positions")
                if (positions) Text(
                    "Two small downloads for every day. Most symbols have them from December 2021 on. Earlier days stay without them.",
                    color = colors.textSecondary, style = FotTheme.tokens.type.caption,
                )
            }
            QuantActionRow {
                Timeframe.entries.forEach { t -> FotFilterChip(text = t.label, selected = timeframe == t, onClick = { timeframe = t }, testTag = "archive_timeframe_${t.name}") }
            }
            FotTextField(value = symbol, onValueChange = { symbol = it.uppercase().take(20) }, label = "Symbol, for example BTCUSDT", singleLine = true, modifier = Modifier.fillMaxWidth().testTag("archive_symbol"))
            FotTextField(value = from, onValueChange = { from = it.take(7) }, label = "First month, for example 2024-01", singleLine = true, modifier = Modifier.fillMaxWidth().testTag("archive_from"))
            FotTextField(value = to, onValueChange = { to = it.take(7) }, label = "Last month, for example 2024-12", singleLine = true, modifier = Modifier.fillMaxWidth().testTag("archive_to"))
            Text(
                ARCHIVE_LICENCE,
                color = colors.textSecondary, style = FotTheme.tokens.type.caption,
            )
            QuantActionRow {
                FotFilterChip(text = "I accept the dataset terms", selected = accepted, onClick = { accepted = !accepted }, testTag = "archive_terms")
                QuantActionButton("Read the terms", "archive_terms_link", { it() }) { runCatching { links.openUri(BinanceArchive.TERMS_URL) } }
            }
            QuantActionButton("Download", "archive_start", { it() }) {
                controller.startArchiveDownload(BinanceArchiveRequest(symbol.trim(), timeframe, from.trim(), to.trim(), market, termsAccepted = accepted, positions = positions && market == BinanceMarket.USDM_PERPETUAL))
            }
            when (val outcome = controller.lastArchiveOutcome) {
                null -> Unit
                is BinanceArchiveOutcome.Failed -> FotNoticeStrip(text = outcome.message, tone = FotTone.WARNING, modifier = Modifier.testTag("archive_result"))
                is BinanceArchiveOutcome.Imported -> {
                    val result = outcome.result
                    FotNoticeStrip(
                        text = when (result) {
                            is ImportResult.Success -> (if (result.deduplicated) "This data is already in your datasets. " else "Saved ${result.manifest.recordCount} candles from ${outcome.months} month(s). ") + outcome.notes.joinToString(" ")
                            is ImportResult.Rejected -> "Not saved: ${result.message}"
                        },
                        tone = if (result is ImportResult.Success) FotTone.PRIMARY else FotTone.WARNING,
                        modifier = Modifier.testTag("archive_result"),
                    )
                }
            }
        }
    }
}

internal const val ARCHIVE_LICENCE = "The data is licensed for non-commercial use and your own personal trading. Do not share or sell it. Attribution: Binance Vision."
