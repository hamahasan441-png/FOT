package com.fot.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Spacing scale from P1 D07 §7.1.5: 4, 8, 12, 16, 24, 32, 48, 64 dp. */
object FotSpacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
    val xxl = 48.dp
    val huge = 64.dp

    /** Minimum Android touch target. */
    val touchTarget = 48.dp

    /** Glyph size inside a comfortable icon button. */
    val iconButtonGlyph = 22.dp

    /** Workspace reference dimensions (D07 §7.4). */
    val navRailWidth = 72.dp
    val watchlistWidth = 236.dp
    val intelligencePanelWidth = 360.dp
    val globalHeaderHeight = 56.dp
}

/** Radii from P1 D07 §7.1.5. */
object FotRadii {
    val compact = 6.dp
    val control = 8.dp
    val card = 12.dp
    val sheet = 20.dp
}

val FotShapes = Shapes(
    extraSmall = RoundedCornerShape(FotRadii.compact),
    small = RoundedCornerShape(FotRadii.compact),
    medium = RoundedCornerShape(FotRadii.control),
    large = RoundedCornerShape(FotRadii.card),
    extraLarge = RoundedCornerShape(FotRadii.sheet),
)

/** Layout classes without locking the final D13-13 device-priority decision. */
enum class FotLayoutClass(val label: String) {
    COMPACT_PHONE("Compact phone · <600dp"),
    MEDIUM_FOLDABLE("Medium foldable / small tablet · 600–1023dp"),
    EXPANDED_TABLET("Expanded tablet · ≥1024dp"),
}

object FotBreakpoints {
    const val MEDIUM_MIN_DP = 600
    const val EXPANDED_MIN_DP = 1024
    const val WORKSPACE_EXPANDED_MIN_DP = 1080
}

fun layoutClassForWidth(widthDp: Int): FotLayoutClass = when {
    widthDp >= FotBreakpoints.EXPANDED_MIN_DP -> FotLayoutClass.EXPANDED_TABLET
    widthDp >= FotBreakpoints.MEDIUM_MIN_DP -> FotLayoutClass.MEDIUM_FOLDABLE
    else -> FotLayoutClass.COMPACT_PHONE
}
