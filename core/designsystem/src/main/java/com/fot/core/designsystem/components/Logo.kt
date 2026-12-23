package com.fot.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fot.core.designsystem.fx.fotMetal
import com.fot.core.designsystem.theme.FotTheme
import com.fot.core.designsystem.theme.SpaceGrotesk

/**
 * FOT "focus aperture" symbol from P1 D07 §7.1.2: three offset bars inside a broken bracket,
 * with one amber focus dot. Drawn in Compose so it stays vector-sharp at every size and in the
 * adaptive launcher icon (see app/src/main/res/drawable/ic_fot_foreground.xml).
 */
@Composable
fun FotLogoMark(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    framed: Boolean = true,
) {
    val colors = FotTheme.tokens.colors
    val fx = FotTheme.tokens.fx
    val metal: Brush = if (fx.lit) remember(fx) { Brush.verticalGradient(listOf(fx.goldBright, fx.gold, fx.goldDeep)) } else SolidColor(colors.accent)
    val amber = colors.warning
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "FOT logo" },
    ) {
        val w = this.size.width
        val h = this.size.height
        if (framed) {
            drawRoundRect(
                color = colors.surface,
                cornerRadius = CornerRadius(w * 0.22f, w * 0.22f),
                size = Size(w, h),
            )
            drawRoundRect(
                color = colors.borderStrong,
                cornerRadius = CornerRadius(w * 0.22f, w * 0.22f),
                size = Size(w, h),
                style = Stroke(width = w * 0.035f),
            )
        }
        val stroke = w * 0.085f
        // Broken square bracket around the bars (left side, with a gap at the vertical centre).
        val bx = w * 0.20f
        drawLine(metal, Offset(bx + w * 0.12f, h * 0.20f), Offset(bx, h * 0.20f), stroke, StrokeCap.Round)
        drawLine(metal, Offset(bx, h * 0.20f), Offset(bx, h * 0.43f), stroke, StrokeCap.Round)
        drawLine(metal, Offset(bx, h * 0.57f), Offset(bx, h * 0.80f), stroke, StrokeCap.Round)
        drawLine(metal, Offset(bx, h * 0.80f), Offset(bx + w * 0.12f, h * 0.80f), stroke, StrokeCap.Round)
        // Three offset horizontal bars: an abstract F inside the bracket.
        val barX = w * 0.36f
        val barW = w * 0.38f
        val barH = h * 0.095f
        drawRoundRect(metal, Offset(barX, h * 0.27f), Size(barW, barH), CornerRadius(barH, barH))
        drawRoundRect(metal, Offset(barX, h * 0.45f), Size(barW * 0.82f, barH), CornerRadius(barH, barH))
        drawRoundRect(metal, Offset(barX + barW * 0.18f, h * 0.63f), Size(barW * 0.82f, barH), CornerRadius(barH, barH))
        // Single amber dot = the current focus / decision point.
        drawCircle(amber, radius = w * 0.06f, center = Offset(w * 0.78f, h * 0.34f))
    }
}

@Composable
fun FotWordmark(
    modifier: Modifier = Modifier,
    showTagline: Boolean = false,
) {
    val colors = FotTheme.tokens.colors
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        FotLogoMark(size = 30.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = "FOT",
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = SpaceGrotesk,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (2.4).sp,
            ).fotMetal(),
        )
        if (showTagline) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Accountable Terminal",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
            )
        }
    }
}

@Suppress("unused")
private val unused: Color = Color.Transparent
