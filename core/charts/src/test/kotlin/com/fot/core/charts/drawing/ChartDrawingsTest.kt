package com.fot.core.charts.drawing

import com.fot.core.charts.ChartViewport
import com.fot.core.charts.engine.ChartGeometry
import com.fot.core.charts.engine.ChartPlot
import com.fot.core.charts.engine.ChartTimePriceMapper
import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ChartDrawingsTest {
    private fun candles(n: Int = 80): List<Candle> = (0 until n).map { i ->
        val base = 100.0 + i * 0.25
        Candle(1_700_000_000_000L + i * 3_600_000L, base, base + 1.0, base - 0.8, base + 0.3, 500.0)
    }

    private fun editor(): DrawingEditor = DrawingEditor(clock = { 1_000L })

    @Test
    fun everyRequiredToolIsPresentWithAnchorRulesAndValidation() {
        val names = DrawingTool.entries.map { it.name }.toSet()
        assertEquals(
            setOf(
                "HORIZONTAL_LINE", "VERTICAL_LINE", "TRENDLINE", "EXTENDED_LINE", "RAY", "PATH", "PARALLEL_CHANNEL",
                "RECTANGLE", "PRICE_ZONE", "FIBONACCI_RETRACEMENT", "FIBONACCI_EXTENSION", "FIBONACCI_FAN",
                "TEXT_ANNOTATION", "LONG_POSITION", "SHORT_POSITION", "MEASUREMENT",
            ),
            names,
        )
        val ed = editor()
        DrawingTool.entries.forEach { tool ->
            val anchors = List(tool.requiredAnchors) { i ->
                when (tool) {
                    DrawingTool.LONG_POSITION -> when (i) { 0 -> DrawingAnchor(10_000L, 100.0); 1 -> DrawingAnchor(10_000L, 95.0); else -> DrawingAnchor(10_000L, 110.0) }
                    DrawingTool.SHORT_POSITION -> when (i) { 0 -> DrawingAnchor(10_000L, 100.0); 1 -> DrawingAnchor(10_000L, 105.0); else -> DrawingAnchor(10_000L, 90.0) }
                    else -> DrawingAnchor(10_000L + i * 3_600_000L, 100.0 + i * 0.5)
                }
            }
            val obj = ed.add(tool, anchors)
            assertNotNull("Tool ${tool.name} should be addable", obj)
            assertEquals(tool.requiredAnchors, obj!!.anchors.size)
        }
        // Too few anchors rejected.
        assertNull(ed.add(DrawingTool.TRENDLINE, listOf(DrawingAnchor(1_000L, 100.0))))
        // Bad price rejected.
        assertNull(ed.add(DrawingTool.HORIZONTAL_LINE, listOf(DrawingAnchor(1_000L, -5.0))))
        // Wrong long bracket ordering rejected.
        assertNull(ed.add(DrawingTool.LONG_POSITION, listOf(DrawingAnchor(1L, 100.0), DrawingAnchor(1L, 105.0), DrawingAnchor(1L, 90.0))))
        assertNull(ed.add(DrawingTool.SHORT_POSITION, listOf(DrawingAnchor(1L, 100.0), DrawingAnchor(1L, 95.0), DrawingAnchor(1L, 110.0))))
        val valid = DrawingObject("x", DrawingTool.RECTANGLE, listOf(DrawingAnchor(1L, 10.0), DrawingAnchor(2L, 11.0)))
        assertTrue(DrawingValidator.validate(valid).isEmpty())
        assertTrue(DrawingValidator.validate(valid.copy(style = DrawingStyle(colorToken = "nope"))).isNotEmpty())
        assertTrue(DrawingValidator.validate(valid.copy(label = "x".repeat(500))).isNotEmpty())
    }

    @Test
    fun editorSupportsSelectMoveResizeStyleLockHideDeleteDuplicateAndUndoRedo() {
        val ed = editor()
        val trend = ed.add(DrawingTool.TRENDLINE, listOf(DrawingAnchor(1_000L, 100.0), DrawingAnchor(4_000L, 104.0)), label = "Up")!!
        assertEquals(trend.id, ed.state.selectedId)
        assertTrue(ed.select(trend.id))
        assertFalse(ed.select("missing"))

        assertTrue(ed.move(trend.id, deltaTimeMs = 3_600_000L, deltaPrice = 2.0))
        var cur = ed.selected()!!
        assertEquals(3_601_000L, cur.anchors[0].timeMs)
        assertEquals(102.0, cur.anchors[0].price, 1e-9)
        assertEquals(4_000L + 3_600_000L, cur.anchors[1].timeMs)

        assertTrue(ed.moveAnchor(trend.id, 1, DrawingAnchor(7_200_000L, 108.0)))
        cur = ed.selected()!!
        assertEquals(DrawingAnchor(7_200_000L, 108.0), cur.anchors[1])
        assertFalse(ed.moveAnchor(trend.id, 9, DrawingAnchor(1L, 1.0)))

        assertTrue(ed.editStyle(trend.id, DrawingStyle(colorToken = "warning", lineWidth = 3f)))
        assertEquals("warning", ed.selected()!!.style.colorToken)
        assertTrue(ed.setLabel(trend.id, "Breakout line"))
        assertEquals("Breakout line", ed.selected()!!.label)

        // Lock blocks edits and deletion; unlock allows them again.
        assertTrue(ed.toggleLock(trend.id))
        assertTrue(ed.selected()!!.locked)
        assertFalse(ed.move(trend.id, 1_000L, 1.0))
        assertFalse(ed.editStyle(trend.id, DrawingStyle(colorToken = "danger")))
        assertFalse(ed.delete(trend.id))
        assertTrue(ed.toggleLock(trend.id))
        assertFalse(ed.selected()!!.locked)

        assertTrue(ed.toggleHidden(trend.id))
        assertTrue(ed.objects(includeHidden = false).isEmpty())
        assertTrue(ed.toggleHidden(trend.id))

        val dup = ed.duplicate(trend.id, groupKey = "pane_2")
        assertNotNull(dup)
        assertTrue(dup!!.id != trend.id)
        assertEquals("pane_2", dup.groupKey)
        assertEquals(2, ed.state.objects.size)

        // Undo/redo walks the history.
        assertTrue(ed.undo())
        assertEquals(1, ed.state.objects.size)
        assertTrue(ed.redo())
        assertEquals(2, ed.state.objects.size)
        assertTrue(ed.delete(trend.id))
        assertTrue(ed.delete(dup.id))
        assertTrue(ed.state.objects.isEmpty())
        assertFalse(ed.undo().not())

        // New edit after undo clears redo stack.
        ed.undo()
        assertTrue(ed.state.redoStack.isNotEmpty())
        ed.add(DrawingTool.HORIZONTAL_LINE, listOf(DrawingAnchor(5_000L, 101.0)))
        assertTrue(ed.state.redoStack.isEmpty())
        assertFalse(ed.redo())
    }

    @Test
    fun hitTestingAndFibonacciMeasurementPositionMathAreCorrect() {
        val series = candles()
        val plot = ChartPlot(0f, 0f, 800f, 400f)
        val geometry = ChartGeometry.build(series, ChartViewport(20, 40), plot)!!
        val mapper = ChartTimePriceMapper(geometry, 3_600_000L)
        val ed = editor()
        val a = DrawingAnchor(series[30].openTimeEpochMs, series[30].close)
        val b = DrawingAnchor(series[35].openTimeEpochMs, series[35].close)
        val trend = ed.add(DrawingTool.TRENDLINE, listOf(a, b), groupKey = "EURUSD|1H")!!
        val hLine = ed.add(DrawingTool.HORIZONTAL_LINE, listOf(a), groupKey = "EURUSD|1H")!!
        val rect = ed.add(DrawingTool.RECTANGLE, listOf(a, b), groupKey = "EURUSD|1H")!!

        val pA = mapper.xForAnchor(a.timeMs) to mapper.yForPrice(a.price)
        val pB = mapper.xForAnchor(b.timeMs) to mapper.yForPrice(b.price)
        // The topmost object sharing an anchor wins; test the trendline alone for its endpoint handle.
        val handle = DrawingHitTester.hitTest(listOf(trend), mapper, pB.first, pB.second, plot = plot)
        assertTrue(handle is DrawingHit.Handle && handle.objectId == trend.id && handle.anchorIndex == 1)
        val topmost = DrawingHitTester.hitTest(ed.state.objects, mapper, pB.first, pB.second, plot = plot)
        assertTrue(topmost is DrawingHit.Handle && topmost.objectId == rect.id)
        val midX = (pA.first + pB.first) / 2f
        val midY = (pA.second + pB.second) / 2f
        val bodyHit = DrawingHitTester.hitTest(ed.state.objects.filter { it.id == trend.id }, mapper, midX, midY, plot = plot)
        assertTrue(bodyHit is DrawingHit.Body && bodyHit.objectId == trend.id)
        val hY = mapper.yForPrice(hLine.anchors[0].price)
        val hHit = DrawingHitTester.hitTest(ed.state.objects.filter { it.id == hLine.id }, mapper, 700f, hY, plot = plot)
        assertTrue(hHit is DrawingHit.Body)
        val rectHit = DrawingHitTester.hitTest(ed.state.objects.filter { it.id == rect.id }, mapper, (pA.first + pB.first) / 2f, (pA.second + pB.second) / 2f, plot = plot)
        assertTrue(rectHit is DrawingHit.Body)
        assertNull(DrawingHitTester.hitTest(ed.state.objects, mapper, 5f, 5f, tolerancePx = 2f, plot = plot))
        // A path is hit on each of its lines, but not between two corners that no line joins.
        val corners = listOf(22 to 101.0, 30 to 112.0, 38 to 103.0, 46 to 110.0).map { (bar, price) -> DrawingAnchor(series[bar].openTimeEpochMs, price) }
        val path = ed.add(DrawingTool.PATH, corners)!!
        fun between(i: Int, j: Int) = Pair((mapper.xForAnchor(corners[i].timeMs) + mapper.xForAnchor(corners[j].timeMs)) / 2, (mapper.yForPrice(corners[i].price) + mapper.yForPrice(corners[j].price)) / 2)
        for (i in 0..2) between(i, i + 1).let { (x, y) -> assertTrue(DrawingHitTester.hitTest(listOf(path), mapper, x, y, plot = plot) is DrawingHit.Body) }
        between(0, 3).let { (x, y) -> assertNull(DrawingHitTester.hitTest(listOf(path), mapper, x, y, plot = plot)) }
        assertNull("eight corners are the limit", ed.add(DrawingTool.PATH, List(9) { DrawingAnchor(it * 3_600_000L, 100.0 + it) }))
        // Hidden drawings are not hit.
        ed.toggleHidden(trend.id)
        val hiddenHit = DrawingHitTester.hitTest(ed.state.objects.filter { it.id == trend.id }, mapper, pB.first, pB.second, plot = plot)
        assertNull(hiddenHit)

        // After zoom/scroll the drawing anchor still hit-tests at the new mapped coordinates.
        val g2 = ChartGeometry.build(series, ChartViewport(10, 60), plot)!!
        val m2 = ChartTimePriceMapper(g2, 3_600_000L)
        val moved = m2.xForAnchor(a.timeMs) to m2.yForPrice(a.price)
        assertFalse(moved == pA)
        val hit2 = DrawingHitTester.hitTest(listOf(hLine.copy(hidden = false)), m2, moved.first, moved.second, plot = plot)
        assertTrue(hit2 is DrawingHit.Handle)

        assertEquals(110.0, DrawingMath.fibLevelPrice(100.0, 110.0, 1.0), 1e-9)
        assertEquals(103.82, DrawingMath.fibLevelPrice(100.0, 110.0, 0.382), 1e-9)
        val measure = DrawingMath.measurement(DrawingAnchor(0L, 100.0), DrawingAnchor(3_600_000L, 102.0))
        assertEquals(2.0, measure.deltaPrice, 1e-9)
        assertEquals(2.0, measure.changePercent, 1e-9)
        assertEquals(3_600_000L, measure.durationMs)
        val longRr = DrawingMath.positionRiskReward(DrawingTool.LONG_POSITION, 100.0, 95.0, 115.0)!!
        assertEquals(5.0, longRr.riskPerUnit, 1e-9)
        assertEquals(15.0, longRr.rewardPerUnit, 1e-9)
        assertEquals(3.0, longRr.riskRewardRatio, 1e-9)
        val shortRr = DrawingMath.positionRiskReward(DrawingTool.SHORT_POSITION, 100.0, 104.0, 92.0)!!
        assertEquals(2.0, shortRr.riskRewardRatio, 1e-9)
        assertNull(DrawingMath.positionRiskReward(DrawingTool.LONG_POSITION, 100.0, 105.0, 115.0))
    }

    @Test
    fun aReplayKnowsOnlyWhatWasDrawnByThenOrEndsByThen() {
        val hour = 3_600_000L
        // A drawing of an earlier version of the app does not say what it is taken from: its last bar counts.
        val line = DrawingObject("a", DrawingTool.TRENDLINE, listOf(DrawingAnchor(20 * hour, 2.0), DrawingAnchor(10 * hour, 1.0)))
        assertTrue("both bars had ended", line.knownAt(21 * hour, hour))
        assertFalse("its last bar had not ended", line.knownAt(20 * hour, hour))
        assertFalse("drawn on daily bars, one hour of the day says nothing about its high", line.copy(seenUntilMs = 44 * hour).knownAt(21 * hour, hour))
        val plan = line.copy(seenUntilMs = 11 * hour)
        assertTrue("a plan of that time shows the future it expected", plan.knownAt(15 * hour, hour))
        assertFalse("before it was drawn nobody knew it", plan.knownAt(10 * hour, hour))

        val e = editor()
        val drawn = e.add(DrawingTool.HORIZONTAL_LINE, listOf(DrawingAnchor(hour, 1.0)), seenUntilMs = 5 * hour)!!
        assertEquals(5 * hour, drawn.seenUntilMs)
        assertTrue(e.moveAnchor(drawn.id, 0, DrawingAnchor(9 * hour, 1.0)) { it.last().timeMs + hour })
        assertEquals("moved later, with what was known then", 10 * hour, e.state.objects.single().seenUntilMs)
        assertTrue(e.move(drawn.id, hour, 0.5) { it.last().timeMs + hour })
        assertEquals(11 * hour, e.state.objects.single().seenUntilMs)
        assertTrue(e.undo())
        assertEquals(10 * hour, e.state.objects.single().seenUntilMs)
        assertTrue("a label changes nothing about it", e.setLabel(drawn.id, "x") && e.state.objects.single().seenUntilMs == 10 * hour)
    }

    @Test
    fun fileStorePersistsExportsImportsAndRejectsInvalidData() {
        val dir = Files.createTempDirectory("fot-drawings").toFile()
        val file = File(dir, "drawings.json")
        val store = FileDrawingStore(file)
        val ed = editor()
        val obj = ed.add(DrawingTool.HORIZONTAL_LINE, listOf(DrawingAnchor(1_700_000_000_000L, 101.5)), label = "Support", groupKey = "EURUSD|1H")!!
        assertTrue(store.saveGroup("EURUSD|1H", listOf(obj)))
        assertTrue(file.exists())

        // Reload from a new store instance.
        val reloaded = FileDrawingStore(file)
        assertEquals(listOf(obj), reloaded.loadGroup("EURUSD|1H"))
        assertEquals(emptyList<DrawingObject>(), reloaded.loadGroup("XAUUSD|4H"))

        val exported = store.exportGroup("EURUSD|1H")
        val imported = store.importGroup("XAUUSD|4H", exported)
        assertTrue(imported is DrawingImportResult.Ok)
        assertEquals(listOf(obj), store.loadGroup("XAUUSD|4H"))

        // Invalid JSON, unsupported schema and invalid anchors are rejected without partial writes.
        assertTrue(store.importGroup("XAUUSD|4H", "{not json") is DrawingImportResult.Error)
        // V5 C03: exports now carry schema 2 (DrawingFile.SCHEMA_VERSION), so the unsupported-version probe
        // replaces the current version string instead of the old literal 1; the assertion itself is unchanged.
        assertTrue(exported.contains("\"schemaVersion\":${DrawingFile.SCHEMA_VERSION}"))
        assertTrue(store.importGroup("XAUUSD|4H", exported.replace("\"schemaVersion\":${DrawingFile.SCHEMA_VERSION}", "\"schemaVersion\":9")) is DrawingImportResult.Error)
        val bad = exported.replace("\"price\":101.5", "\"price\":-3.0")
        assertTrue(store.importGroup("XAUUSD|4H", bad) is DrawingImportResult.Error)
        assertEquals(listOf(obj), store.loadGroup("XAUUSD|4H"))
        assertFalse(store.saveGroup("EURUSD|1H", listOf(obj.copy(anchors = emptyList()))))

        // Corrupt store file does not crash: it warns and returns empty groups.
        file.writeText("corrupt")
        val corrupt = FileDrawingStore(file)
        assertEquals(emptyMap<String, List<DrawingObject>>(), corrupt.loadGroups())
        assertNotNull(corrupt.lastLoadWarning)
        assertTrue(store.clearGroup("XAUUSD|4H"))
        val clean = FileDrawingStore(File(dir, "clean.json"))
        assertTrue(clean.clearGroup("none"))
        dir.deleteRecursively()
    }
}
