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
import com.fot.core.p23.quant.factor.FactorMarket
import com.fot.core.p23.quant.factor.FactorScreen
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
    data class Done(val market: FactorMarket.Ready, val screen: FactorScreen) : MarketState
}

private fun signed(v: Double) = String.format(Locale.ROOT, "%+.3f", v)

/** Tests all factors across comparable imported datasets. Research only; nothing is promoted from here. */
@Composable
internal fun FactorMarketPanel(datasetId: String?, load: (String) -> FactorMarket) {
    val scope = rememberCoroutineScope()
    val colors = FotTheme.tokens.colors
    var state by remember(datasetId) { mutableStateOf<MarketState>(MarketState.Idle) }
    var job by remember(datasetId) { mutableStateOf<Job?>(null) }
    val running = state is MarketState.Running
    FotButton(
        text = if (running) "Stop the comparison" else "Compare factors across imported datasets",
        onClick = {
            if (running) {
                job?.cancel()
                state = MarketState.Idle
            } else if (datasetId != null) {
                state = MarketState.Running(0, 0)
                job = scope.launch {
                    state = try {
                        when (val market = withContext(Dispatchers.IO) { load(datasetId) }) {
                            is FactorMarket.Unavailable -> MarketState.Failed(market.reason)
                            is FactorMarket.Ready -> MarketState.Done(market, withContext(Dispatchers.Default) {
                                CrossSectionalStudy.screen(market, cancelled = { !isActive }) { done, total ->
                                    if (isActive) scope.launch { if (state is MarketState.Running) state = MarketState.Running(done, total) }
                                }
                            })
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
            val held = s.screen.scores.count { it.holds }
            FotKeyValueRow("Instruments", s.market.panel.instruments.joinToString(", "), mono = false)
            FotKeyValueRow("Bars", s.market.panel.size.toString())
            FotKeyValueRow("Different signals tried", s.screen.signalsTried.toString())
            FotKeyValueRow("Passed both parts", held.toString())
            s.screen.scores.take(8).forEach {
                FotKeyValueRow(it.id + if (it.holds) " · passed" else "",
                    "${signed(it.selection.mean)} then ${signed(it.check.mean)} · adjusted p ${String.format(Locale.ROOT, "%.3f", it.adjustedP)}", mono = false)
            }
            if (s.screen.scores.isEmpty()) FotNotice("Not enough history: each part needs ${CrossSectionalStudy.MIN_PERIODS} separate periods.", tone = colors.warning)
            else FotNotice("Mean rank correlation with the return from the next open over ${CrossSectionalStudy.HORIZON} bars: first 70% of the time, then the last 30%. The p-value counts every signal of this run, not earlier runs. No costs. Instruments that disappeared from the market are missing, so results can look better than they were.", tone = colors.info)
        }
    }
}
