package com.fot.feature.autonomous

import com.fot.core.designsystem.theme.LocalFotTokens
import com.fot.core.common.format.MissingValue
import com.fot.core.common.format.PriceFormatter
import com.fot.core.common.format.TimeFormatter
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.designsystem.components.FotTone
import com.fot.core.designsystem.theme.FotTokens
import com.fot.core.p23.quant.InstitutionalWorkspace
import com.fot.core.p23.quant.QuantDataQuality
import java.math.BigDecimal

/**
 * V5 D02: the terminal renders from the app tokens (FOT Obsidian, or its high-contrast variant),
 * read from the composition like every other screen.
 */
internal val T: FotTokens
    @Composable @ReadOnlyComposable get() = LocalFotTokens.current

/** V5 D04: thin wrapper over [PriceFormatter]; missing/invalid values render as "—" (was "N/A"). */
internal fun fmtNum(value: Double?, digits: Int = 2, suffix: String = ""): String =
    if (MissingValue.isInvalid(value)) MissingValue.DASH else PriceFormatter.format(value, digits) + suffix

/** V5 D04: keeps the adaptive scale; scaling and the missing dash come from [PriceFormatter]. */
internal fun fmtBd(value: BigDecimal?, digits: Int = 2): String {
    if (value == null) return MissingValue.DASH
    // Price-like values (FX/metals) keep instrument-scale precision; volumes keep the requested scale.
    val abs = value.abs()
    return when {
        digits != 2 -> PriceFormatter.format(value, digits.coerceAtLeast(0))
        abs < BigDecimal("10") -> PriceFormatter.text(value)
        abs < BigDecimal("1000") -> PriceFormatter.format(value, 2)
        else -> PriceFormatter.format(value, 1)
    }
}

/** V5 D04: record-mode time (`2026-12-17 21:04 UTC`, `06 §7`); was `17 Dec 21:04:07 UTC` without a year. */
internal fun fmtTime(ms: Long): String = TimeFormatter.Utc.record(ms)

/** A traded or offered amount. Many trades of bitcoin are smaller than a thousandth. */
internal fun fmtSize(value: BigDecimal?): String {
    val abs = value?.abs() ?: return fmtBd(null)
    return fmtBd(value, when { abs.signum() == 0 || abs >= BigDecimal(1000) -> 0; abs < BigDecimal.ONE -> 5; abs < BigDecimal.TEN -> 3; else -> 1 })
}

/** V5 D04: tape/event time with seconds (`21:04:07 UTC`); replaces the old `fmtTime(..).takeLast(12)`. */
internal fun fmtClock(ms: Long): String = TimeFormatter.Utc.clock(ms)

internal fun qualityLabel(q: QuantDataQuality?): String = when (q) {
    QuantDataQuality.VERIFIED -> "VERIFIED"
    QuantDataQuality.GOOD -> "GOOD"
    QuantDataQuality.DEGRADED -> "DEGRADED"
    QuantDataQuality.UNKNOWN -> "UNKNOWN"
    QuantDataQuality.UNAVAILABLE -> "UNAVAILABLE"
    null -> "UNKNOWN"
}

internal fun qualityTone(q: QuantDataQuality?): FotTone = when (q) {
    QuantDataQuality.VERIFIED, QuantDataQuality.GOOD -> FotTone.BULL
    QuantDataQuality.DEGRADED -> FotTone.WARNING
    QuantDataQuality.UNAVAILABLE -> FotTone.DANGER
    else -> FotTone.UNKNOWN
}

internal fun actionTone(action: String): FotTone = when (action) {
    "ENTER_PAPER" -> FotTone.BULL
    "EXIT_PAPER" -> FotTone.INFO
    "WAIT" -> FotTone.WARNING
    "CANCEL", "ABSTAIN" -> FotTone.UNKNOWN
    else -> FotTone.NEUTRAL
}

internal fun riskTone(risk: RiskState?): FotTone = when (risk) {
    RiskState.PASS -> FotTone.BULL
    RiskState.WARNING -> FotTone.WARNING
    RiskState.BLOCKED -> FotTone.DANGER
    else -> FotTone.UNKNOWN
}

internal val InstitutionalRadiiControl: Dp
    @Composable @ReadOnlyComposable get() = T.radius.control
private val InstitutionalRadiiPanel: Dp
    @Composable @ReadOnlyComposable get() = T.radius.panel

internal fun parseHex(hex: String, fallback: Color): Color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

/** V5 N04 terminal shortcuts; returns true when [ev] was one. */
internal fun institutionalShortcut(ev: androidx.compose.ui.input.key.KeyEvent, controller: InstitutionalTerminalController): Boolean {
    if (ev.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return false
    if (ev.isCtrlPressed || ev.isMetaPressed || ev.isAltPressed) return false
    val all = InstitutionalWorkspace.entries
    val i = all.indexOf(controller.workspace).coerceAtLeast(0)
    when (ev.key) {
        androidx.compose.ui.input.key.Key.LeftBracket -> controller.selectWorkspace(all[(i - 1).mod(all.size)])
        androidx.compose.ui.input.key.Key.RightBracket -> controller.selectWorkspace(all[(i + 1).mod(all.size)])
        androidx.compose.ui.input.key.Key.R -> controller.terminal.toggleReplay()
        else -> return false
    }
    return true
}
