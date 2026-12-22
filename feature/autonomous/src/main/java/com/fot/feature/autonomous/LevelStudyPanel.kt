package com.fot.feature.autonomous

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotMeter
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.quant.level.LevelShare
import com.fot.core.p23.qx.QxFactorTest
import com.fot.core.p23.qx.QxLevelResearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Asks why support and resistance break or reverse on one imported dataset. Research only.
 * [onTest] receives an untested recipe for the walk-forward protocol.
 */
@Composable
internal fun LevelStudyPanel(datasetId: String?, onTest: (QxFactorTest) -> Unit, study: (String) -> QxLevelResearch.Result) {
    val scope = rememberCoroutineScope()
    val colors = FotTheme.tokens.colors
    var running by remember(datasetId) { mutableStateOf(false) }
    var result by remember(datasetId) { mutableStateOf<QxLevelResearch.Result?>(null) }
    var chosen by remember(datasetId) { mutableStateOf(false) }
    FotButton(
        text = "Study why levels break or reverse",
        onClick = {
            if (datasetId != null && !running) {
                running = true
                result = null
                chosen = false
                scope.launch {
                    result = try {
                        withContext(Dispatchers.Default) { study(datasetId) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        QxLevelResearch.Result.Unavailable("The study failed. No result was produced.")
                    }
                    running = false
                }
            }
        },
        enabled = datasetId != null && !running,
        loading = running,
        variant = FotButtonVariant.SECONDARY,
        size = FotButtonSize.SMALL,
        testTag = "level_study_run",
    )
    when (val r = result) {
        null -> Unit
        is QxLevelResearch.Result.Unavailable -> FotNotice(r.reason, tone = colors.warning)
        is QxLevelResearch.Result.Done -> Column(Modifier.fillMaxWidth().testTag("level_study_result")) {
            val s = r.study
            fun text(share: LevelShare?) = if (share == null) "Too few visits" else "${QxLevelResearch.percent(share.reversed)} of ${share.tests} · chance ${QxLevelResearch.percent(share.chance)}"
            FotNotice(QxLevelResearch.answer(s), tone = if (s.overallHolds) colors.info else colors.warning)
            FotKeyValueRow("Support reversed", text(s.support), mono = false)
            FotKeyValueRow("Resistance reversed", text(s.resistance), mono = false)
            FotKeyValueRow("Costs need", "${QxLevelResearch.percent(s.costShare)} more reversals than chance", mono = false)
            FotKeyValueRow("Hypotheses tried", s.tried.size.toString())
            r.trials?.let {
                FotKeyValueRow("Trials counted for this dataset", if (it.verified) it.trials.toString() else "Not saved", mono = false)
                if (!it.verified) FotNotice("The trial count could not be saved. A later test will be inconclusive.", tone = colors.warning)
            }
            if (s.held.isEmpty()) FotNotice("No feature explained the outcome in both parts of the data.", tone = colors.info)
            s.held.forEach { f ->
                FotNotice(QxLevelResearch.line(f), tone = colors.info)
                val test = remember(r, f) { QxLevelResearch.test(r, f) }
                if (test != null) FotButton("Test support with: ${f.feature.label}", onClick = { chosen = true; onTest(test) },
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "level_test_${f.feature.name.lowercase()}")
            }
            FotNotice(QxLevelResearch.modelLine(s) + if (s.model.better) " It is saved under Memory, where it can be tested on newer bars." else "", tone = colors.info)
            // The model never saw these visits when it predicted them.
            s.model.bins.forEachIndexed { i, bin ->
                Text("Group ${i + 1}, ${bin.tests} visits: model ${QxLevelResearch.percent(bin.predicted)}, chance ${QxLevelResearch.percent(bin.chance)}, reversed ${QxLevelResearch.percent(bin.reversed)}",
                    style = FotTheme.tokens.type.caption, color = colors.textSecondary, modifier = Modifier.padding(top = FotTheme.tokens.space.space2).testTag("level_bin_$i"))
                FotMeter(bin.predicted.toFloat())
                FotMeter(bin.reversed.toFloat(), tone = if (bin.reversed >= bin.chance) FotTone.BULL else FotTone.DANGER)
            }
            val plain = remember(r) { QxLevelResearch.test(r) }
            if (plain != null) FotButton("Test buying at support that holds", onClick = { chosen = true; onTest(plain) },
                variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "level_test_plain")
            if (chosen) FotNotice("The rule is in the Frozen research form below. Enter your costs, then save the plan.", tone = colors.info)
            FotNotice("A visit starts at the close of a bar that reaches a known level and holds it. It ends two average ranges away from the level. " +
                "Such a bar often closes away from the level, so chance is above 50 %. Left out: ${s.leftOut.entries.joinToString { "${it.value} ${it.key}" }.ifBlank { "none" }}.", tone = colors.info)
        }
    }
}
