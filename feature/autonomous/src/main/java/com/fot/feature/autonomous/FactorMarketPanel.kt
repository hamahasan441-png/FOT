package com.fot.feature.autonomous

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.fot.core.designsystem.components.FotButton
import com.fot.core.designsystem.components.FotButtonSize
import com.fot.core.designsystem.components.FotButtonVariant
import com.fot.core.designsystem.components.FotKeyValueRow
import com.fot.core.designsystem.components.FotNotice
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.p23.quant.factor.CrossSectionalStudy
import com.fot.core.p23.qx.QxFactorComparison
import com.fot.core.p23.qx.QxFactorTest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private sealed interface MarketState {
    data object Idle : MarketState
    data class Running(val done: Int, val total: Int) : MarketState
    data class Failed(val reason: String) : MarketState
    data class Done(val result: QxFactorComparison.Result.Done) : MarketState
}

private fun signed(v: Double) = String.format(Locale.ROOT, "%+.3f", v)

/**
 * Tests all factors across comparable imported datasets. Research only; nothing is promoted from here.
 * [onTest] receives an untested recipe for the walk-forward protocol.
 */
@Composable
internal fun FactorMarketPanel(
    datasetId: String?,
    onTest: (QxFactorTest) -> Unit,
    compare: (String, () -> Boolean, (Int, Int) -> Unit) -> QxFactorComparison.Result,
) {
    val scope = rememberCoroutineScope()
    val colors = FotTheme.tokens.colors
    var state by remember(datasetId) { mutableStateOf<MarketState>(MarketState.Idle) }
    var job by remember(datasetId) { mutableStateOf<Job?>(null) }
    var chosen by remember(datasetId) { mutableStateOf<String?>(null) }
    val running = state is MarketState.Running
    FotButton(
        text = if (running) "Stop the comparison" else "Compare factors across imported datasets",
        onClick = {
            if (running) {
                job?.cancel()
                state = MarketState.Idle
            } else if (datasetId != null) {
                state = MarketState.Running(0, 0)
                chosen = null
                job = scope.launch {
                    state = try {
                        val result = withContext(Dispatchers.Default) {
                            compare(datasetId, { !isActive }) { done, total ->
                                if (isActive) scope.launch { if (state is MarketState.Running) state = MarketState.Running(done, total) }
                            }
                        }
                        when (result) {
                            is QxFactorComparison.Result.Unavailable -> MarketState.Failed(result.reason)
                            is QxFactorComparison.Result.Done -> MarketState.Done(result)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        MarketState.Failed("The comparison failed. No result was produced.")
                    }
                }
            }
        },
        enabled = datasetId != null,
        variant = FotButtonVariant.SECONDARY,
        size = FotButtonSize.SMALL,
        testTag = "factor_market_run",
    )
    when (val s = state) {
        MarketState.Idle -> Unit
        is MarketState.Running -> FotNotice(if (s.total == 0) "Reading the datasets." else "Signal ${s.done + 1} of ${s.total}.", tone = colors.info)
        is MarketState.Failed -> FotNotice(s.reason, tone = colors.warning)
        is MarketState.Done -> {
            val market = s.result.market
            val screen = s.result.screen
            FotKeyValueRow("Instruments", market.panel.instruments.joinToString(", "), mono = false)
            FotKeyValueRow("Bars", market.panel.size.toString())
            FotKeyValueRow("Different signals tried", screen.signalsTried.toString())
            s.result.trials?.let {
                FotKeyValueRow("Trials counted for this dataset", if (it.verified) it.trials.toString() else "Not saved", mono = false)
                if (!it.verified) FotNotice("The trial count could not be saved. A later test will be inconclusive.", tone = colors.warning)
            }
            FotKeyValueRow("Passed both parts", screen.scores.count { it.holds }.toString())
            screen.scores.take(8).forEach { score ->
                FotKeyValueRow(score.id + if (score.holds) " · passed" else "",
                    "${signed(score.selection.mean)} then ${signed(score.check.mean)} · adjusted p ${String.format(Locale.ROOT, "%.3f", score.adjustedP)}", mono = false)
                val test = remember(s, score.id) { QxFactorComparison.test(market, screen, score) }
                if (test != null) FotButton("Test ${score.id} on ${test.draft.symbol}", onClick = { chosen = score.id; onTest(test) },
                    variant = FotButtonVariant.SECONDARY, size = FotButtonSize.SMALL, testTag = "factor_test_${score.id}")
            }
            chosen?.let { FotNotice("$it is in the Frozen research form below. Enter your costs, then save the plan.", tone = colors.info) }
            if (screen.scores.isEmpty()) FotNotice("Not enough history: each part needs ${CrossSectionalStudy.MIN_PERIODS} separate periods.", tone = colors.warning)
            else FotNotice("Mean rank correlation with the return from the next open over ${CrossSectionalStudy.HORIZON} bars: first 70% of the time, then the last 30%. The p-value counts every signal of this run. A test on one instrument asks another question: whether the formula times that instrument. No costs. Instruments that disappeared from the market are missing, so results can look better than they were.", tone = colors.info)
        }
    }
}
