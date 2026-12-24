package com.fot.core.designsystem.fx

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.fot.core.charts.ink.InkPath

fun InkPath.toPath(): Path = Path().also { p ->
    p.moveTo(points[0], points[1])
    for (i in 2 until points.size step 2) p.lineTo(points[i], points[i + 1])
}

fun DrawScope.drawInk(path: InkPath, color: Color, width: Float, effect: PathEffect? = null) =
    drawPath(path.toPath(), color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect))
