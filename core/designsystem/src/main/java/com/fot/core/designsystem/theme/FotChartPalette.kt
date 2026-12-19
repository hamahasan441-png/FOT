package com.fot.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * V5 C01: the fixed-hex roles of the `06 §1.3` chart palette, in one place. Token instances read
 * them (the other chart roles derive from colour roles), so ask, VWAP and POC no longer share the
 * gold hue: POC keeps the accent, ask is lilac and VWAP is a warm off-white.
 */
object FotChartPalette {
    val background: Color = Color(0xFF080B0F)
    val grid: Color = Color(0xFF1B232C)
    val crosshair: Color = Color(0xFF7F8C99)
    val bid: Color = Color(0xFF3E8ED0)
    val ask: Color = Color(0xFFC9A0DC)
    val valueArea: Color = Color(0xFF6AA8E0)
    val cvd: Color = Color(0xFF7DD3FC)
    val vwap: Color = Color(0xFFE8E2D0)
    val sessionLevel: Color = Color(0xFF68737E)
    val structure: Color = Color(0xFF94A3B8)
    val approximation: Color = Color(0xFF5E6A77)
}
