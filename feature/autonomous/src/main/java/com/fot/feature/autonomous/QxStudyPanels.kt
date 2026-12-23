package com.fot.feature.autonomous

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fot.core.designsystem.components.*
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.qx.QxFactorStudy
import com.fot.core.p23.qx.QxSnapshotStudy
import com.fot.core.indicators.factor.FactorLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.Locale

private data class FactorEntry(
    val id: String, val family: String, val inputs: String, val extras: String, val sector: Boolean,
    val markets: String, val frequency: String, val warmup: Int, val themes: String,
)

private fun readFactors(text: String): List<FactorEntry> {
    val rows = JSONArray(text)
    return List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        fun list(name: String): String {
            val values = row.getJSONArray(name)
            return (0 until values.length()).joinToString(", ") { values.getString(it) }
        }
        FactorEntry(row.getString("id"), row.getString("family"), list("inputs"), list("extras"),
            row.getBoolean("sector"), list("markets"), list("frequency"), row.getInt("warmup"), list("themes"))
    }
}

private fun number(v: Double) = String.format(Locale.ROOT, "%.6g", v)

@Composable
internal fun QxFactorLibrary(study: QxSnapshotStudy?) {
    var open by remember { mutableStateOf(false) }
    FotButton(if (open) "Close factor library" else "Explore Alpha Zoo", onClick = { open = !open },
        variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "qx_open_zoo")
    if (!open) return
    val assets = LocalContext.current.assets
    var catalog by remember { mutableStateOf(emptyList<FactorEntry>()) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(assets) {
        try {
            catalog = withContext(Dispatchers.IO) {
                assets.open("qx/zoo/factors.json").bufferedReader().use { readFactors(it.readText()) }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
    }
    val colors = FotTheme.tokens.colors
    if (catalog.isEmpty()) {
        FotNotice(if (error) "Factor catalog unavailable." else "Loading factor catalog.", tone = colors.info)
        return
    }
    var query by remember { mutableStateOf("") }
    var localOnly by remember { mutableStateOf(true) }
    var page by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf("qlib158_klow") }
    val local = QxSnapshotStudy.factorIds
    val matches = remember(catalog, query, localOnly) {
        catalog.filter { (!localOnly || it.id in local) && (it.id.contains(query.trim(), true) ||
            it.family.contains(query.trim(), true) || it.themes.contains(query.trim(), true)) }
    }
    FotTextField(query, { query = it.take(80); page = 0 }, "Search factor ID, family or theme")
    FotButton(if (localOnly) "Browse entire catalog" else "Show factors with Android calculations",
        onClick = { localOnly = !localOnly; page = 0 }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
    FotKeyValueRow("Matches", "${matches.size} / ${catalog.size}")
    val first = page * 6
    val shown = matches.drop(first).take(6)
    shown.forEach { factor ->
        FotButton(factor.id, onClick = { chosen = factor.id }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL)
    }
    if (page > 0) FotButton("Previous factors", onClick = { page-- }, size = FotButtonSize.SMALL)
    if (first + shown.size < matches.size) FotButton("Next factors", onClick = { page++ }, size = FotButtonSize.SMALL)
    val selected = shown.firstOrNull { it.id == chosen } ?: shown.firstOrNull() ?: return
    FotKeyValueRow("Factor", selected.id)
    FotKeyValueRow("Declared inputs", listOf(selected.inputs, selected.extras, if (selected.sector) "sector" else "")
        .filter { it.isNotBlank() }.joinToString(", "), mono = false)
    FotKeyValueRow("Upstream scope", "${selected.frequency} · ${selected.markets} · warm-up ${selected.warmup} bars", mono = false)
    val factor = remember(selected.id) { FactorLibrary.find(selected.id) }
    if (factor != null) {
        FotKeyValueRow("Formula", factor.expression.text, mono = false)
        if (factor.needs.isNotEmpty()) FotKeyValueRow("Also needs", factor.needs.joinToString("; ") { it.text }, mono = false)
        val same = remember(selected.id) { FactorLibrary.sameCalculation(selected.id) }
        if (same.isNotEmpty()) FotKeyValueRow("Same calculation as", same.joinToString(", "))
        val like = remember(selected.id) { FactorLibrary.sameSignal(selected.id) - same.toSet() }
        if (like.isNotEmpty()) FotKeyValueRow("Same signal as", like.joinToString(", "))
    }
    val supported = selected.id in local
    val blocked = study?.factorBlockReason(selected.id)
    when {
        !supported -> FotNotice("Catalog entry. Android evaluation unavailable for this factor.", tone = colors.info)
        study == null -> FotNotice("Analyze a chart or catalog dataset to compute this factor.", tone = colors.info)
        blocked != null -> FotNotice(blocked, tone = colors.info)
        else -> {
            val report = study.review.report
            FotKeyValueRow("Last closed bar · ${report.symbol} ${report.timeframe.label}",
                study.factorValue(selected.id)?.let(::number) ?: "Undefined or insufficient history")
            FotKeyValueRow("Source / close UTC ms", "${report.source.kind.name} / ${report.lastClosedAtMs}", mono = false)
            FotNotice("Single-instrument measurement on the selected timeframe. Upstream daily equity benchmarks do not transfer to this chart.", tone = colors.info)
            var evaluate by remember(study, selected.id) { mutableStateOf(false) }
            FotButton(if (evaluate) "Hide forward-return study" else "Compare factor with subsequent returns",
                onClick = { evaluate = !evaluate }, size = FotButtonSize.SMALL, variant = FotButtonVariant.SECONDARY)
            if (evaluate) {
                val summary by produceState<QxFactorStudy.Result?>(null, study, selected.id) {
                    value = withContext(Dispatchers.Default) { QxFactorStudy.evaluate(selected.id, study) }
                }
                val result = summary
                if (result == null) {
                    FotNotice("Calculating closed-bar observations.", tone = colors.info)
                } else {
                    FotKeyValueRow("Paired samples · +3 bars", result.pairs.toString())
                    FotKeyValueRow("Spearman rank correlation", result.correlation?.let(::number) ?: "Unavailable")
                    FotNotice(result.detail, tone = colors.info)
                }
            }
        }
    }
}

@Composable
internal fun QxSupportSweepPanel(study: QxSnapshotStudy, requested: Boolean) {
    var show by remember(study, requested) { mutableStateOf(requested) }
    val report = study.review.report
    FotButton(if (show) "Close sweep study" else "Study support sweeps · ${report.symbol} ${report.timeframe.label}",
        onClick = { show = !show }, variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL,
        testTag = "qx_support_sweep_study")
    if (!show) return
    val result = remember(study) { study.supportSweeps() } ?: return
    val colors = FotTheme.tokens.colors
    FotKeyValueRow("Support sweep events", result.events.size.toString())
    FotNotice("A closed bar trades below an already confirmed swing low and closes above it. Returns start at the reclaim close. Overlapping events may share bars. Delta and big trades require trade records.", tone = colors.info)
    for (outcome in result.outcomes) {
        val value = outcome.percent?.let { number(it) + "%" } ?: "Unavailable"
        FotKeyValueRow("Mean close return · +${outcome.bars} bars", "$value · n=${outcome.samples}")
    }
    val event = result.events.lastOrNull() ?: return
    val bars = study.bars
    val bar = bars[event.barIndex]
    val closeTime = bar.openTimeEpochMs + report.timeframe.minutes * 60_000L
    FotKeyValueRow("Latest reclaim · UTC ms", closeTime.toString())
    FotKeyValueRow("Swing low / reclaim close", "${number(event.poolPrice)} / ${number(bar.close)}")
    FotKeyValueRow("Lower wick / open · qlib158_klow", study.factorValue("qlib158_klow", event.barIndex)?.let(::number) ?: "Undefined")
    val start = (event.barIndex - 8).coerceAtLeast(0)
    val end = (event.barIndex + 6).coerceAtMost(bars.lastIndex)
    val view = bars.subList(start, end + 1)
    val min = minOf(event.poolPrice, view.minOf { it.low })
    val max = maxOf(event.poolPrice, view.maxOf { it.high })
    val verticalRange = max - min
    if (verticalRange <= 0.0 || !verticalRange.isFinite()) return
    val space = FotTheme.tokens.space
    Canvas(Modifier.fillMaxWidth().height(space.space8 * 2).semantics {
        contentDescription = "Latest closed-bar support sweep at $closeTime UTC ms. Horizontal line is the confirmed swing low. Dot marks the reclaim close."
    }) {
        val step = size.width / view.size
        fun y(price: Double) = (0.95 - 0.90 * ((price - min) / verticalRange)).toFloat() * size.height
        drawLine(colors.warning, Offset(0f, y(event.poolPrice)), Offset(size.width, y(event.poolPrice)), 1.dp.toPx())
        view.forEachIndexed { index, candle ->
            val x = step * (index + 0.5f)
            drawLine(colors.info, Offset(x, y(candle.high)), Offset(x, y(candle.low)), 1.dp.toPx())
            drawLine(colors.info, Offset(x - step * 0.24f, y(candle.open)), Offset(x, y(candle.open)), 1.dp.toPx())
            drawLine(colors.info, Offset(x, y(candle.close)), Offset(x + step * 0.24f, y(candle.close)), 1.dp.toPx())
            if (index + start == event.barIndex) drawCircle(colors.warning, space.space2.toPx(), Offset(x, y(candle.close)))
        }
    }
}
