package com.fot.app

import com.fot.core.charts.drawing.DrawingAnchor
import com.fot.core.charts.drawing.DrawingTool
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneLayout
import com.fot.core.charts.engine.ChartType
import com.fot.core.charts.orderflow.OrderFlowAvailability
import com.fot.core.charts.template.ChartLayers
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.intelligence.AiLayer
import com.fot.core.marketdata.MarketDataService
import com.fot.core.model.Timeframe
import com.fot.core.strategy.backtest.BacktestStatus
import com.fot.feature.workspace.terminal.TerminalController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TerminalControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun controller(dir: java.io.File = temp.newFolder()): TerminalController =
        TerminalController(filesDir = dir, persist = true)

    @Test
    fun focusAndWorkspaceModesShareOneChartStateAndRestoreAfterRestart() {
        val dir = temp.newFolder()
        val c = controller(dir)
        assertEquals(ChartMode.FOCUS, c.state.mode)
        c.updateActivePane(instrumentId = "XAUUSD", timeframeLabel = "4H", chartType = ChartType.HEIKIN_ASHI)
        c.setLayout(ChartPaneLayout.TWO_HORIZONTAL)
        c.addIndicator("ema")
        c.setMode(ChartMode.WORKSPACE)
        c.setActivePane(0)
        // Same state object and values across mode switch.
        assertEquals(ChartMode.WORKSPACE, c.state.mode)
        assertEquals("XAUUSD", c.state.activePane().instrumentId)
        assertEquals("4H", c.state.activePane().timeframeLabel)
        assertEquals(ChartType.HEIKIN_ASHI, c.state.activePane().chartType)
        assertEquals(ChartPaneLayout.TWO_HORIZONTAL, c.state.layout)
        assertEquals(listOf("ema"), c.state.activePane().indicators.map { it.indicatorId })
        c.setMode(ChartMode.FOCUS)
        assertEquals("XAUUSD", c.state.activePane().instrumentId)
        assertEquals(listOf("ema"), c.state.activePane().indicators.map { it.indicatorId })

        // Restart: a new controller restores the persisted session.
        c.setMode(ChartMode.WORKSPACE)
        val restored = controller(dir)
        assertEquals(ChartMode.WORKSPACE, restored.state.mode)
        assertEquals("XAUUSD", restored.state.activePane().instrumentId)
        assertEquals("4H", restored.state.activePane().timeframeLabel)
        assertEquals(ChartPaneLayout.TWO_HORIZONTAL, restored.state.layout)
        assertEquals(listOf("ema"), restored.state.activePane().indicators.map { it.indicatorId })
    }

    @Test
    fun syntheticMarketDataNeverClaimsLiveAndIsLabelled() {
        val c = controller()
        val pane = c.state.activePane()
        val snapshot = c.snapshotFor(pane)
        assertTrue(snapshot.isSynthetic)
        assertEquals("NOT CONFIGURED", snapshot.liveStatusLabel)
        assertEquals("SYNTHETIC DEMO FEED", snapshot.statusBadge)
        assertFalse(snapshot.statusBadge.contains("LIVE", ignoreCase = true))
        assertTrue(snapshot.candles.isNotEmpty())
        assertNull("Synthetic provider must not fabricate bid/ask", snapshot.quote)
        assertTrue(c.snapshotFor(pane.copy(instrumentId = "NAS100")).isSynthetic)
    }

    @Test
    fun indicatorsAddConfigureToggleAndRemoveOnActivePane() {
        val c = controller()
        c.addIndicator("ema")
        c.addIndicator("rsi")
        c.addIndicator("bollinger")
        val pane = c.state.activePane()
        assertEquals(listOf("ema", "rsi", "bollinger"), pane.indicators.map { it.indicatorId })
        val emaResult = c.indicatorResult(pane, pane.indicators.first { it.indicatorId == "ema" })
        assertNotNull(emaResult)
        assertTrue(emaResult!!.outputs.isNotEmpty())
        val rsiResult = c.indicatorResult(pane, pane.indicators.first { it.indicatorId == "rsi" })
        assertNotNull(rsiResult)
        assertEquals(240, rsiResult!!.outputs.first().values.size)
        assertNull("Warm-up values must stay null", rsiResult.outputs.first().values[0])

        c.updateIndicatorParam("rsi", "period", 21.0)
        assertEquals(21.0, c.state.activePane().indicators.first { it.indicatorId == "rsi" }.params["period"])

        c.toggleIndicatorVisible("rsi")
        assertFalse(c.state.activePane().indicators.first { it.indicatorId == "rsi" }.visible)
        c.setIndicatorVisible("rsi", true)
        assertTrue(c.state.activePane().indicators.first { it.indicatorId == "rsi" }.visible)

        // Indicators are independent per pane.
        c.setLayout(ChartPaneLayout.TWO_VERTICAL)
        c.setActivePane(1)
        c.addIndicator("atr")
        assertEquals(listOf("atr"), c.state.pane(1)!!.indicators.map { it.indicatorId })
        assertEquals(3, c.state.pane(0)!!.indicators.size)

        c.setActivePane(0)
        c.removeIndicator("bollinger")
        assertEquals(listOf("ema", "rsi"), c.state.activePane().indicators.map { it.indicatorId })
    }

    @Test
    fun aFormulaIsDrawnLikeAnIndicatorAndSurvivesARestart() {
        val dir = temp.newFolder()
        val c = controller(dir)
        assertNotNull("a wrong formula says why", c.addFormula("rank(close)"))
        assertTrue(c.state.activePane().indicators.isEmpty())
        assertNull(c.addFormula("close / mean(close, 20)"))
        assertNull("the same formula is drawn once", c.addFormula("close/mean(close,20)"))
        val line = c.state.activePane().indicators.single()
        c.updateIndicatorParam(line.indicatorId, "score_bars", 0.0)

        val back = controller(dir)
        val pane = back.state.activePane()
        val saved = pane.indicators.single()
        assertEquals("close / mean(close, 20)", saved.formula)
        val values = back.indicatorResult(pane, saved)!!.outputs.single().values
        val closes = back.candlesFor(0, pane).map { it.close }
        assertEquals(closes.last() / closes.takeLast(20).average(), values.last()!!, 1e-9)
        back.removeIndicator(saved.indicatorId)
        assertTrue(back.state.activePane().indicators.isEmpty())
    }

    @Test
    fun chartTypeTransformsAreAvailableForEveryChartType() {
        val c = controller()
        ChartType.entries.forEach { type ->
            c.updateActivePane(chartType = type)
            assertEquals(type, c.state.activePane().chartType)
        }
        c.updateActivePane(chartType = ChartType.HEIKIN_ASHI)
        c.addIndicator("ema")
        // Heikin-Ashi is flagged provisional by the transform.
        val transformed = com.fot.core.charts.engine.ChartSeriesTransforms.transform(c.candlesFor(0), ChartType.HEIKIN_ASHI)
        assertTrue(transformed.isProvisional)
        assertTrue(transformed.notes.isNotEmpty())
        val renko = com.fot.core.charts.engine.ChartSeriesTransforms.transform(c.candlesFor(0), ChartType.RENKO)
        assertTrue(renko.notes.any { it.contains("closing prices") || it.contains("closing") })
    }

    @Test
    fun aiAnalysisIsDeterministicStructuredTraceableAndNeverActionable() {
        val c = controller()
        val pane = c.state.activePane()
        val analysis = c.analysisFor(pane)
        val again = c.analysisFor(pane)
        assertEquals(analysis.analysisId, again.analysisId)
        assertEquals(analysis.finalDecision, again.finalDecision)
        assertTrue(analysis.finalDecision.name == "WAIT" || analysis.finalDecision.name == "NO_DECISION")
        assertFalse(analysis.actionableForLiveTrading)
        assertFalse(analysis.provenance.isAiModelOutput)
        assertTrue(analysis.provenance.isSyntheticInput)
        assertNull(analysis.confidence.estimatedWinProbability)
        assertNull(analysis.confidence.modelConfidence)
        assertTrue(analysis.provenance.providerLabel.contains("deterministic", ignoreCase = true) || analysis.provenance.providerLabel.contains("rules", ignoreCase = true))
        assertEquals(3, analysis.hypotheses.size)
        assertEquals(setOf("BULLISH", "BEARISH", "SIDEWAYS_NO_TRADE"), analysis.hypotheses.map { it.kind.name }.toSet())
        analysis.hypotheses.forEach { scenario ->
            assertTrue(scenario.thesis.isNotBlank())
            assertTrue(scenario.invalidation.description.isNotBlank())
            assertNull("Win probability requires calibration evidence", scenario.estimatedWinProbability)
        }
        assertTrue(analysis.roleRuns.size in 1..17)
        analysis.overlays.forEach { overlay ->
            assertEquals(analysis.analysisId, overlay.analysisId)
            assertTrue(overlay.expirationEpochMs > 0)
        }
        assertTrue(analysis.riskDecision.hasVetoAuthority)

        // AI overlay layers are off by default and toggle independently.
        assertFalse(c.aiLayerVisible(AiLayer.SCENARIO_REGIONS))
        assertFalse(c.aiLayerVisible(AiLayer.KEY_LEVELS))
        c.toggleLayer(ChartLayers.AI_SCENARIO_REGIONS)
        assertTrue(c.aiLayerVisible(AiLayer.SCENARIO_REGIONS))
        assertFalse(c.aiLayerVisible(AiLayer.KEY_LEVELS))
        c.toggleAiLayer(AiLayer.KEY_LEVELS)
        assertTrue(c.aiLayerVisible(AiLayer.KEY_LEVELS))
        c.toggleAiLayer(AiLayer.KEY_LEVELS)
        assertFalse(c.aiLayerVisible(AiLayer.KEY_LEVELS))
    }

    @Test
    fun smcAndOrderFlowAreHonestAboutCapabilitiesAndHeuristicLabels() {
        val c = controller()
        val pane = c.state.activePane()
        val smc = c.smcEvidenceFor(pane)
        assertTrue("Expected some deterministic SMC structure events", smc.isNotEmpty())
        smc.forEach { ev ->
            assertTrue(ev.ruleText.isNotBlank())
            assertTrue(ev.evidence.isNotEmpty())
            assertTrue(ev.timeframeNote.isNotBlank())
            assertTrue(ev.ruleId.isNotBlank())
        }
        val flow = c.orderFlowFor(pane)
        assertNotNull(flow)
        val caps = flow!!.capabilities.associateBy { it.id }
        assertEquals(OrderFlowAvailability.AVAILABLE_OHLCV_APPROXIMATION, caps.getValue("volume_profile").availability)
        assertTrue(caps.getValue("vwap").approximation)
        assertEquals(OrderFlowAvailability.NOT_AVAILABLE, caps.getValue("delta").availability)
        assertEquals(OrderFlowAvailability.NOT_AVAILABLE, caps.getValue("footprint").availability)
        assertEquals(OrderFlowAvailability.NOT_AVAILABLE, caps.getValue("market_depth").availability)
        assertNotNull(flow.profile)
        assertNotNull(flow.profile!!.pointOfControl)
        assertTrue(flow.approximationNote.contains("OHLCV", ignoreCase = true))
        assertTrue(c.volumeSemanticsLabel(pane).contains("Synthetic fixture volume"))
        assertTrue(flow.unavailableLayers.contains("Delta"))
    }

    @Test
    fun replayHidesFutureDataFromChartIndicatorsAndAnalysis() {
        val c = controller()
        val pane = c.state.activePane()
        val fullCount = c.candlesFor(0, pane).size
        assertEquals(240, fullCount)
        val fullAnalysis = c.analysisFor(pane)
        c.toggleReplay()
        val replayIndex = c.replayIndex
        assertNotNull(replayIndex)
        assertTrue(replayIndex!! < fullCount - 1)
        val replayCount = c.candlesFor(0, pane).size
        assertEquals(replayIndex + 1, replayCount)
        assertTrue(c.replayLabel().contains("future bars hidden"))
        val replayAnalysis = c.analysisFor(pane)
        assertEquals(replayIndex, replayAnalysis.provenance.candleEndIndex)
        assertNotEquals(fullAnalysis.provenance.candleEndIndex, replayAnalysis.provenance.candleEndIndex)
        assertNotEquals(fullAnalysis.analysisId, replayAnalysis.analysisId)

        val before = c.replayIndex
        c.stepReplay(-1)
        assertTrue(c.replayIndex!! < before!!)
        assertEquals(c.replayIndex!! + 1, c.candlesFor(0, pane).size)
        c.stepReplay(1)
        assertEquals(before, c.replayIndex)
        c.exitReplay()
        assertNull(c.replayIndex)
        assertEquals(fullCount, c.candlesFor(0, pane).size)
    }

    @Test
    fun aDrawingStaysOnTheInstrumentItWasMadeOn() {
        val dir = temp.newFolder()
        val c = controller(dir)
        val first = c.state.activePane().instrumentId
        val other = SyntheticFixtures.instruments.first { it.id.value != first }.id.value
        val bar = c.candlesFor(0)[200]
        val line = c.addDrawing(0, DrawingTool.HORIZONTAL_LINE, listOf(DrawingAnchor(bar.openTimeEpochMs, bar.low)))!!
        c.updateActivePane(instrumentId = other)
        assertTrue(c.drawingObjects(0).isEmpty())
        assertFalse("nothing changes that this chart does not show", c.deleteDrawingFromHere(line.id) || c.undoDrawing(0))
        c.updateActivePane(instrumentId = first)
        assertEquals(listOf(line.id), c.drawingObjects(0).map { it.id })
        assertTrue(c.undoDrawing(0) && c.drawingObjects(0).isEmpty() && c.redoDrawing(0))
        assertEquals("also after a restart", listOf(line.id), controller(dir).drawingObjects(0).map { it.id })
    }

    /** What the owner does: select it, then press Delete. */
    private fun TerminalController.deleteDrawingFromHere(id: String): Boolean { selectDrawing(0, id); return deleteSelectedDrawing(0) }

    @Test
    fun drawingsSelectMoveResizeLockUndoRedoPersistAndRespectSharedScope() {
        val dir = temp.newFolder()
        val c = controller(dir)
        val candles = c.candlesFor(0)
        val a = DrawingAnchor(candles[200].openTimeEpochMs, candles[200].low)
        val b = DrawingAnchor(candles[215].openTimeEpochMs, candles[215].high)
        val trend = c.addDrawing(0, DrawingTool.TRENDLINE, listOf(a, b))
        assertNotNull(trend)
        assertEquals(1, c.drawingObjects(0).size)
        assertEquals(trend!!.id, c.state.selectedDrawingId)
        assertNull("Active tool clears after placement", c.state.activeDrawingTool)

        val originalTime = trend.anchors[0].timeMs
        val originalPrice = trend.anchors[0].price
        assertTrue(c.nudgeSelectedDrawing(0, 2, 3))
        val moved = c.drawingById(0, trend.id)!!
        assertEquals(originalTime + 2 * c.barMs(), moved.anchors[0].timeMs)
        assertEquals(originalPrice + 3 * c.priceStep(), moved.anchors[0].price, 1e-12)

        assertTrue(c.nudgeSelectedAnchor(0, 1, -1, 1))
        val resized = c.drawingById(0, trend.id)!!
        // The whole drawing moved +3 price steps first; anchor 2 then moves +1 more.
        assertEquals(b.price + 4 * c.priceStep(), resized.anchors[1].price, 1e-12)

        assertTrue(c.setSelectedDrawingLabel(0, "Entry trend"))
        assertTrue(c.cycleSelectedDrawingColor(0))
        assertNotNull(c.drawingById(0, trend.id)!!.style.colorToken)

        assertTrue(c.toggleSelectedLock(0))
        assertFalse("Locked drawings must not move", c.nudgeSelectedDrawing(0, 1, 0))
        assertFalse("Locked drawings must not delete", c.deleteSelectedDrawing(0))
        assertTrue(c.toggleSelectedLock(0))

        assertTrue(c.duplicateSelectedDrawing(0))
        assertEquals(2, c.drawingObjects(0).size)
        assertTrue(c.undoDrawing(0))
        assertEquals(1, c.drawingObjects(0).size)
        assertTrue(c.redoDrawing(0))
        assertEquals(2, c.drawingObjects(0).size)
        c.selectDrawing(0, c.drawingObjects(0).last().id)
        assertTrue(c.toggleSelectedHidden(0))
        assertTrue(c.drawingById(0, c.state.selectedDrawingId)!!.hidden)
        assertTrue(c.deleteSelectedDrawing(0))
        assertEquals(1, c.drawingObjects(0).size)

        // Persistence across a restart.
        val restored = controller(dir)
        assertEquals(1, restored.drawingObjects(0).size)
        assertEquals(c.drawingObjects(0).first().anchors, restored.drawingObjects(0).first().anchors)

        // Independent drawings per pane when shared drawings are disabled.
        restored.toggleSharedDrawings()
        restored.setLayout(ChartPaneLayout.TWO_VERTICAL)
        restored.setActivePane(1)
        assertNotEquals(restored.drawingGroupKey(0), restored.drawingGroupKey(1))
    }

    @Test
    fun multiChartLinksLayoutCrosshairAndViewportBehave() {
        val c = controller()
        c.setLayout(ChartPaneLayout.FOUR)
        assertEquals(4, c.state.panes.size)
        c.setActivePane(1)
        assertTrue(c.state.linkedSymbol)
        c.updateActivePane(instrumentId = "NAS100")
        assertEquals(4, c.state.panes.count { it.instrumentId == "NAS100" })
        c.updateActivePane(timeframeLabel = "15M")
        assertEquals(4, c.state.panes.count { it.timeframeLabel == "15M" })
        // Independent chart type does not leak to other panes.
        c.updateActivePane(chartType = ChartType.LINE)
        assertEquals(ChartType.LINE, c.state.pane(1)!!.chartType)
        assertEquals(ChartType.CANDLESTICK, c.state.pane(0)!!.chartType)

        // Linked crosshair synchronizes across panes.
        c.setCrosshair(1, 42)
        assertEquals(42, c.crosshairForPane(0))
        assertEquals(42, c.crosshairForPane(3))
        // Independent crosshair when the link is off.
        c.toggleLinkCrosshair()
        c.setCrosshair(1, 17)
        assertEquals(17, c.crosshairForPane(1))
        assertNull(c.crosshairForPane(0))
        c.toggleLinkCrosshair()

        // Pan / zoom clamp within the series and keep the viewport valid.
        val pane = c.state.activePane()
        val total = c.candlesFor(1, pane).size
        val initial = c.viewportFor(1, pane, total)
        c.panViewport(1, pane, total, 400)
        assertEquals(total, c.viewportFor(1, pane, total).firstVisibleIndex + c.viewportFor(1, pane, total).visibleCount)
        c.panViewport(1, pane, total, -1000)
        assertEquals(0, c.viewportFor(1, pane, total).firstVisibleIndex)
        c.zoomViewport(1, pane, total, 0.5)
        assertTrue(c.viewportFor(1, pane, total).visibleCount < initial.visibleCount)
        c.resetViewport(1, pane, total)
        assertEquals(initial.visibleCount, c.viewportFor(1, pane, total).visibleCount)

        // The way back to the newest bar keeps the zoom. The first look brings the height of the prices back too.
        assertTrue(c.followsNewest(1, pane))
        c.zoomViewport(1, pane, total, 0.5)
        val zoomed = c.viewportFor(1, pane, total)
        c.panViewport(1, pane, total, -20)
        assertFalse(c.followsNewest(1, pane))
        val moves = c.movesByHand
        c.showNewest(1, pane)
        assertTrue(c.followsNewest(1, pane))
        assertEquals(zoomed.places, c.viewportFor(1, pane, total).places)
        assertEquals(total, c.viewportFor(1, pane, total).let { it.firstVisibleIndex + it.visibleCount })
        assertEquals("research that moves the chart by itself has to stop", moves + 1, c.movesByHand)
        c.adjustPriceStretch(1f)
        c.resetViewport(1, pane, total)
        assertEquals(1f, c.priceStretch)

        // Layout reduction keeps active index valid.
        c.setActivePane(3)
        c.setLayout(ChartPaneLayout.TWO_HORIZONTAL)
        assertEquals(2, c.state.panes.size)
        assertTrue(c.state.activePaneIndex in c.state.panes.indices)
    }

    @Test
    fun theNewestBarIsInViewAndAReplayKeepsTheZoom() {
        val c = controller()
        fun bars() = c.candlesFor(0)
        fun view() = c.viewportFor(0, c.state.activePane(), bars().size)
        fun atEnd() = view().let { it.firstVisibleIndex + it.visibleCount == bars().size }
        val all = bars()
        val wide = c.state.visibleBars
        assertEquals(wide, view().places)
        assertEquals(4, view().space)
        assertTrue("the chart opens with its newest bar", atEnd())

        c.zoomViewport(0, c.state.activePane(), all.size, 0.5)
        assertEquals(wide / 2, view().places)
        c.toggleReplay()
        repeat(3) { c.stepReplay(-1) }
        assertEquals(wide / 2, view().places)
        assertTrue(atEnd())
        // So early there are fewer bars than the view can hold. The zoom is not lost by that.
        assertNull(c.replayAt(MarketDataService.formatUtc(all[4].openTimeEpochMs + c.barMs())))
        assertEquals(5 to 4, view().visibleCount to view().space)
        c.stepReplay(30)
        assertEquals(35, view().visibleCount)
        c.exitReplay()
        assertEquals(wide / 2, view().places)
        assertTrue(atEnd())
        // A step of the replay leaves the past that the owner looked at.
        c.panViewport(0, c.state.activePane(), all.size, -100)
        assertFalse(atEnd())
        c.toggleReplay()
        assertTrue(atEnd() && view().places == wide / 2 && view().space == 4)
        // Another timeframe is another picture, and the first one is still as it was left.
        c.updateActivePane(timeframeLabel = Timeframe.D1.label)
        assertEquals(minOf(wide, bars().size + 4), view().places)
    }

    @Test
    fun aDrawingAfterTheLastBarHasRoomAndAReplayShowsOnlyWhatWasKnown() {
        val c = controller()
        val bars = c.candlesFor(0)
        val step = c.barMs()
        fun view() = c.candlesFor(0).size.let { c.viewportFor(0, c.state.activePane(), it) }
        fun replay(bar: Int) = assertNull(c.replayAt(MarketDataService.formatUtc(bars[bar].openTimeEpochMs + step)))
        fun at(bar: Int) = DrawingAnchor(if (bar < bars.size) bars[bar].openTimeEpochMs else bars.last().openTimeEpochMs + (bar - bars.lastIndex) * step, bars[bar.coerceAtMost(bars.lastIndex)].close)
        fun shown() = c.drawingObjects(0).map { it.id }

        val past = c.addDrawing(0, DrawingTool.TRENDLINE, listOf(at(20), at(60)))!!.id
        assertEquals("a drawing in the past needs no room", 4, view().space)
        val plan = c.addDrawing(0, DrawingTool.TRENDLINE, listOf(at(bars.lastIndex), at(bars.lastIndex + 30)))!!.id
        assertEquals(34, view().space)
        assertEquals("the bars stay in view", bars.size, view().firstVisibleIndex + view().visibleCount)
        assertEquals(c.state.visibleBars, view().places)

        replay(100)
        assertEquals("it was drawn with later bars", listOf(past), shown())
        assertTrue(c.replayLabel(), c.replayLabel().endsWith("1 later drawing hidden"))
        assertEquals(4, view().space)
        val then = c.addDrawing(0, DrawingTool.TRENDLINE, listOf(at(100), at(115)))!!.id
        assertEquals("a plan of that time shows its future", listOf(past, then), shown())
        assertEquals(19, view().space)
        c.stepReplay(5)
        assertEquals(listOf(past, then), shown())
        assertEquals("five of its bars have come", 14, view().space)
        replay(99)
        assertEquals(listOf(past), shown())
        replay(40)
        assertTrue(shown().isEmpty())
        // Moved after the replay, with what is known now.
        c.exitReplay()
        assertEquals(listOf(past, plan, then), shown())
        c.selectDrawing(0, then)
        assertTrue(c.nudgeSelectedAnchor(0, 1, 5, 0))
        replay(110)
        assertEquals(listOf(past), shown())
        replay(120)
        assertEquals(listOf(past, then), shown())
        // Without the layer nothing needs the room.
        c.exitReplay()
        c.toggleLayer(ChartLayers.DRAWINGS)
        assertEquals(4, view().space)
    }

    @Test
    fun layerVisibilityOrderingPersistsInSession() {
        val dir = temp.newFolder()
        val c = controller(dir)
        assertFalse(c.isLayerVisible(ChartLayers.SMC_EVIDENCE))
        c.toggleLayer(ChartLayers.SMC_EVIDENCE)
        assertTrue(c.isLayerVisible(ChartLayers.SMC_EVIDENCE))
        val firstBefore = c.layers.order.first()
        c.moveLayer(firstBefore, moveUp = false)
        assertNotEquals(firstBefore, c.layers.order.first())
        c.adjustPriceStretch(-0.5f)
        assertEquals(0.5f, c.priceStretch)

        val restored = controller(dir)
        assertTrue(restored.isLayerVisible(ChartLayers.SMC_EVIDENCE))
        assertEquals(c.layers.order, restored.layers.order)

        // Nothing gives market events, so there is no switch for them. Saved orders keep the place, and it stands in nobody's way.
        assertTrue(ChartLayers.MARKET_EVENTS in c.layers.order && ChartLayers.MARKET_EVENTS !in c.shownLayers)
        val last = c.shownLayers.takeLast(2)
        c.moveLayer(last[1], moveUp = true)
        assertEquals(last.reversed(), c.shownLayers.takeLast(2))
        assertEquals(ChartLayers.ids.toSet(), c.layers.order.toSet())
    }

    @Test
    fun templatesApplySavePersistEditBuiltInsAndRestoreDefaultsWithoutTouchingUserTemplates() {
        val dir = temp.newFolder()
        val c = controller(dir)
        assertEquals("Clean Price Action", c.templateName())
        val examples = c.templates()
        assertEquals(6, examples.count { it.isBuiltIn })
        assertEquals(setOf("Clean Price Action", "ICT Pro", "Quant Flow", "AI Intelligence", "Multi-Timeframe Analysis", "SNRZ Multi-Timeframe"), examples.filter { it.isBuiltIn }.map { it.name }.toSet())

        assertTrue(c.applyTemplateById("builtin.ict_pro"))
        assertEquals("builtin.ict_pro", c.state.templateId)
        assertEquals(ChartMode.WORKSPACE, c.state.mode)
        assertTrue(c.isLayerVisible(ChartLayers.SMC_EVIDENCE))
        assertTrue(c.state.activePane().indicators.isNotEmpty())

        // Edit built-in example (allowed) and persist.
        val edited = c.templateRepo.update("builtin.ict_pro") { it.copy(description = "Edited built-in description") }
        assertTrue(edited is TemplateOutcome.Ok)
        c.notifyTemplatesChanged()
        assertTrue(c.templateById("builtin.ict_pro")!!.description.contains("Edited"))

        // Save current chart as a user template.
        c.addIndicator("vwap")
        val savedOutcome = c.saveCurrentAsTemplate("My Desk Layout", "Saved from chart")
        assertTrue(savedOutcome is TemplateOutcome.Ok)
        val saved = (savedOutcome as TemplateOutcome.Ok).value
        assertFalse(saved.isBuiltIn)
        assertEquals("vwap", saved.indicators.last().indicatorId)
        assertTrue(saved.id.startsWith("user."))

        // Export / import round-trip with validation.
        val exported = c.templateRepo.exportTemplate(saved.id)
        assertTrue(exported is TemplateOutcome.Ok)
        val imported = c.templateRepo.importTemplate((exported as TemplateOutcome.Ok).value)
        assertTrue(imported is TemplateOutcome.Ok)
        assertTrue(c.templateRepo.importTemplate("{not valid json").let { it is TemplateOutcome.Error })

        // Delete with confirmation guard.
        assertTrue(c.templateRepo.delete(saved.id, confirmed = false) is TemplateOutcome.Error)
        assertTrue(c.templateRepo.delete(saved.id, confirmed = true) is TemplateOutcome.Ok)
        assertNull(c.templateById(saved.id))

        // Restart restores edits and user templates were never overwritten during restoreDefaults.
        c.saveCurrentAsTemplate("Kept User Template", "Must survive restore")
        val restored = controller(dir)
        assertTrue(restored.templateById("builtin.ict_pro")!!.description.contains("Edited"))
        assertNotNull(restored.templates().firstOrNull { it.name == "Kept User Template" })
        val restoredCount = restored.templateRepo.restoreDefaults()
        assertTrue(restoredCount >= 5)
        restored.notifyTemplatesChanged()
        assertFalse(restored.templateById("builtin.ict_pro")!!.description.contains("Edited"))
        assertNotNull("User template must survive restoreDefaults", restored.templates().firstOrNull { it.name == "Kept User Template" })
    }

    @Test
    fun terminalBacktestAndWalkForwardUseSharedExecutionKernel() {
        val c = controller()
        val pane = c.state.activePane()
        val strategy = c.strategyById("trend.ma_adx_pullback")!!
        c.runBacktest(strategy.id)
        assertNull(c.strategyError)
        val report = c.backtest!!.report
        assertEquals(com.fot.core.autonomous.execution.SharedExecutionResult.ENGINE_VERSION, report.engineVersion)
        val direct = com.fot.core.autonomous.execution.SharedExecutionEngine(
            strategy = strategy,
            candles = c.candlesFor(0, pane),
            symbol = pane.instrumentId,
            timeframeLabel = pane.timeframeLabel,
            config = com.fot.core.autonomous.execution.ExecutionConfig(
                initialEquity = 100_000.0,
                costs = com.fot.core.autonomous.execution.ExecutionCosts(commissionPerTrade = 5.0, slippagePct = 0.02),
                warmUpBars = 50,
                forceCloseAtEnd = true,
                strategyId = strategy.id,
                strategyVersion = strategy.version,
            ),
            timeframe = pane.timeframe(),
        ).run()
        assertEquals(direct.trades.size, report.trades.size)
        direct.trades.zip(report.trades).forEach { (a, b) ->
            assertEquals(a.entrySignalIndex, b.entrySignalIndex)
            assertEquals(a.entryIndex, b.entryIndex)
            assertEquals(a.exitIndex, b.exitIndex)
            assertEquals(a.entryPrice, b.entryPrice, 1e-12)
            assertEquals(a.exitPrice, b.exitPrice, 1e-12)
            assertEquals(a.initialStopPrice, b.stopPrice, 1e-12)
            assertEquals(a.targetPrice, b.targetPrice, 1e-12)
            assertEquals(a.quantity, b.quantity, 1e-12)
            assertEquals(a.initialRiskAmount, b.riskAmount, 1e-9)
            assertEquals(a.commission, b.commission, 1e-9)
            assertEquals(a.netPnl, b.netPnl, 1e-9)
            assertEquals(a.rMultiple, b.rMultiple, 1e-9)
        }
        val mapped = report.metrics!!
        assertEquals(report.trades.size, mapped.tradeCount)
        assertEquals(direct.barsEvaluated, mapped.sampleSize)
        assertEquals(
            direct.barsInMarket.toDouble() / direct.barsEvaluated * 100.0,
            mapped.exposurePct,
            1e-9,
        )
        assertEquals(
            (direct.finalEquity - direct.initialEquity) / direct.initialEquity * 100.0,
            mapped.totalReturnPct,
            1e-9,
        )
        c.runWalkForward(strategy.id)
        assertNull(c.strategyError)
        val wf = c.walkForward!!
        assertEquals(com.fot.core.autonomous.execution.SharedExecutionResult.ENGINE_VERSION, wf.engineVersion)
        assertTrue(wf.windows.isNotEmpty())
        wf.windows.forEach { w ->
            w.inSampleReports.values.forEach { assertEquals(direct.engineVersion, it.engineVersion) }
            w.outOfSampleReport?.let { assertEquals(com.fot.core.autonomous.execution.SharedExecutionResult.ENGINE_VERSION, it.engineVersion) }
        }
    }

    @Test
    fun strategyBacktestWalkForwardAndVisualBuilderSaveDraftVersions() {
        val c = controller()
        val catalog = c.strategies()
        assertEquals(15, catalog.size)
        assertTrue(catalog.all { it.syntheticResearchOnly })
        assertTrue(catalog.all { it.lifecycle == com.fot.core.strategy.model.StrategyLifecycle.DRAFT || it.lifecycle == com.fot.core.strategy.model.StrategyLifecycle.CANDIDATE || it.lifecycle == com.fot.core.strategy.model.StrategyLifecycle.BACKTEST })

        c.selectStrategy("trend.ma_adx_pullback")
        c.runBacktest("trend.ma_adx_pullback")
        assertNull(c.strategyError)
        val result = c.backtest
        assertNotNull(result)
        assertEquals(BacktestStatus.OK, result!!.report.status)
        assertTrue(result.report.lookAheadGuard)
        assertTrue(result.report.syntheticResearchOnly)
        assertTrue(result.report.note.isNotBlank())
        val metrics = result.report.metrics!!
        assertTrue(metrics.sampleSize > 0)
        assertEquals(result.report.trades.size, metrics.tradeCount)

        c.runWalkForward("trend.ma_adx_pullback")
        val wf = c.walkForward
        assertNotNull(wf)
        assertTrue(wf!!.windows.isNotEmpty())
        assertTrue(wf.lookAheadGuard)
        assertTrue(wf.syntheticResearchOnly)

        // Visual builder: no arbitrary code, typed rule tree, DRAFT + versioned.
        c.updateBuilderDraft { it.copy(name = "Builder RSI Reversion", indicatorId = "rsi", entryMode = "INDICATOR_BELOW", threshold = 35.0, stopPercent = 2.0, targetRR = 1.5, riskPercent = 0.5) }
        c.buildCustomStrategyFromDraft()
        assertEquals(1, c.customStrategies.size)
        val first = c.customStrategies.first()
        assertEquals("DRAFT", first.lifecycle.name)
        assertEquals("1.0.1", first.version)
        assertTrue(first.id.startsWith("user.builder."))
        assertTrue(c.builderMessage!!.contains("DRAFT"))
        assertNotNull(c.backtest)
        assertEquals(first.id, c.backtest!!.strategy.id)

        c.buildCustomStrategyFromDraft()
        assertEquals(2, c.customStrategies.size)
        val second = c.customStrategies.last()
        assertEquals("1.0.2", second.version)
        assertEquals(first.id, second.parentVersionId)
        assertNotEquals(first.id, second.id)
        assertEquals(3, c.backtestHistory.size) // catalog run + two builder versions

        // Built strategies remain DRAFT; promotion is not reachable in demo.
        assertTrue(c.customStrategies.all { it.lifecycle.name == "DRAFT" })
        assertTrue(c.customStrategies.all { it.ownerApproval == null })
    }
}
