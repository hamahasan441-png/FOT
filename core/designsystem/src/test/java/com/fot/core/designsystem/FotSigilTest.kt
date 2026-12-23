package com.fot.core.designsystem

import com.fot.core.charts.activity.ActivityKind
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.designsystem.fx.FotSigil
import com.fot.core.designsystem.fx.at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FotSigilTest {
    @Test
    fun everyStepAndEveryDrawingToolHasItsOwnSign() {
        val used = ActivityKind.entries.map { FotSigil.valueOf(it.name) } + DrawingTool.entries.map(FotSigil::of)
        assertEquals(ActivityKind.entries.size + DrawingTool.entries.size, used.toSet().size)
        val pictures = FotSigil.entries.groupBy { s -> s.lines.joinToString { it.points.joinToString() } }
        assertTrue("two signs look the same: " + pictures.values.filter { it.size > 1 }, pictures.values.all { it.size == 1 })
    }

    @Test
    fun everySignStaysInItsBox() {
        for (s in FotSigil.entries) {
            assertNotEquals(s.name, 0, s.lines.size)
            for (line in s.lines) {
                assertTrue(s.name, line.length > 0f)
                assertTrue("${s.name} leaves its box", line.points.all { it in 0f..1f })
            }
        }
    }

    @Test
    fun aSignGoesToItsPlaceWithoutChangingItsShape() {
        val line = FotSigil.TRENDLINE.lines.first()
        val moved = FotSigil.TRENDLINE.at(10f, 20f, 40f).first()
        assertEquals(line.length * 40f, moved.length, 0.01f)
        assertEquals(10f + 40f * line.points[0], moved.points[0], 0.001f)
        assertEquals(20f + 40f * line.points[1], moved.points[1], 0.001f)
    }
}
