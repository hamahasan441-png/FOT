package com.fot.core.autonomous

import com.fot.core.autonomous.observer.ConfirmationState
import com.fot.core.autonomous.observer.CrossAssetSeries
import com.fot.core.autonomous.observer.DataQualityAnalyzer
import com.fot.core.autonomous.observer.FeedCapabilities
import com.fot.core.autonomous.observer.FeedStatus
import com.fot.core.autonomous.observer.HigherTimeframeSeries
import com.fot.core.autonomous.observer.MarketObserver
import com.fot.core.autonomous.observer.Objectivity
import com.fot.core.autonomous.observer.ObservationCategory
import com.fot.core.autonomous.observer.ObserverRequest
import com.fot.core.autonomous.observer.TimeframeAggregator
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketObserverTest {
    private val series = P22TestFixtures.series(Timeframe.H1, 240)
    private val lastCloseMs = series.candles.last().openTimeEpochMs + 3_600_000L

    @Test fun volatilityAndVolumeUseThePriorTwentyBarsExcludingTheCurrentBar() {
        val bars = series.candles.mapIndexed { i, c ->
            c.copy(volume = when {
                i == series.candles.lastIndex -> 151.0
                i < series.candles.lastIndex - 20 -> 10000.0
                else -> 100.0
            })
        }
        fun observe(genuine: Boolean) = MarketObserver().observe(ObserverRequest(
            "EURUSD", Timeframe.H1, bars, nowEpochMs = lastCloseMs,
            feedCapabilities = FeedCapabilities(genuineVolume = genuine))).observations
        val observations = observe(true)
        assertTrue(observations.any { it.ruleId == "VOLUME_SPIKE" })
        assertTrue(observations.any { it.category == ObservationCategory.VOLATILITY &&
            it.confirmationState == ConfirmationState.CONFIRMED })
        assertFalse(observe(false).any { it.ruleId == "VOLUME_SPIKE" })
    }

    @Test fun observe_synthetic_series_never_reports_live_and_every_observation_has_required_fields() {
        val observer = MarketObserver()
        val report = observer.observe(ObserverRequest(symbol = "EURUSD", timeframe = Timeframe.H1, candles = series.candles, nowEpochMs = lastCloseMs))
        assertEquals("EURUSD", report.symbol)
        assertEquals("1H", report.timeframeLabel)
        assertEquals(FeedStatus.SYNTHETIC, report.feedStatus)
        assertTrue(report.dataIsSynthetic)
        assertFalse(report.externalAiUsed)
        assertTrue(report.lookAheadGuard)
        assertEquals(series.candles.lastIndex, report.barIndex)
        assertEquals(lastCloseMs, report.observedAtMs)
        assertTrue(report.observations.isNotEmpty())
        assertEquals(report.observations.size, report.objectiveCount + report.subjectiveCount)
        assertTrue(report.objectiveCount > 0)
        assertEquals(report.observations.count { it.objectivity == Objectivity.SUBJECTIVE_INTERPRETATION }, report.subjectiveCount)
        assertTrue(report.interpretiveDisclaimer.contains("not indisputable"))
        assertTrue(report.capabilityNotes.any { it.contains("NOT CONFIGURED") })

        report.observations.forEach { o ->
            assertEquals("EURUSD", o.symbol)
            assertEquals("1H", o.timeframeLabel)
            assertEquals(lastCloseMs, o.timestampMs)
            assertEquals(series.candles.lastIndex, o.barIndex)
            assertEquals("synthetic-demo-fixture", o.dataSource)
            assertEquals(FeedStatus.SYNTHETIC, o.feedStatus)
            assertTrue(o.id.isNotBlank())
            assertTrue(o.ruleId.isNotBlank())
            assertTrue(o.ruleDescription.isNotBlank())
            assertTrue(o.evidence.isNotEmpty())
            assertTrue(o.confidence in 0.0..1.0)
            assertTrue(o.confirmationState.isNotBlank())
            assertTrue(o.confirmationDetail.isNotBlank())
            assertTrue(o.invalidationCondition.isNotBlank())
            if (o.objectivity == Objectivity.SUBJECTIVE_INTERPRETATION) {
                assertTrue("subjective observations need an interpretive note", o.interpretiveNote.contains("not an indisputable market fact"))
            }
        }

        val categories = report.observations.map { it.category }.toSet()
        assertTrue(
            "expected core observation categories, got $categories",
            categories.containsAll(
                setOf(
                    ObservationCategory.REGIME, ObservationCategory.STRUCTURE, ObservationCategory.SPREAD_DATA_QUALITY,
                    ObservationCategory.SESSION, ObservationCategory.ORDER_FLOW, ObservationCategory.VOLUME,
                    ObservationCategory.MTF_ALIGNMENT, ObservationCategory.CROSS_ASSET,
                ),
            ),
        )
        val orderFlow = report.observations.first { it.category == ObservationCategory.ORDER_FLOW }
        assertEquals("ORDER_FLOW_NOT_CONFIGURED", orderFlow.ruleId)
        assertEquals(ConfirmationState.NOT_AVAILABLE, orderFlow.confirmationState)
        assertTrue(orderFlow.missingDataWarnings.isNotEmpty())
        assertEquals(0.0, orderFlow.confidence, 1e-9)
        assertEquals("MTF_NOT_CONFIGURED", report.observations.first { it.category == ObservationCategory.MTF_ALIGNMENT }.ruleId)
        assertEquals("CROSS_ASSET_NOT_CONFIGURED", report.observations.first { it.category == ObservationCategory.CROSS_ASSET }.ruleId)
        assertEquals("VOLUME_NOT_CONFIGURED", report.observations.first { it.category == ObservationCategory.VOLUME }.ruleId)
        val spread = report.observations.first { it.category == ObservationCategory.SPREAD_DATA_QUALITY && it.ruleId == "SPREAD_NOT_AVAILABLE" }
        assertEquals(ConfirmationState.NOT_AVAILABLE, spread.confirmationState)

        assertEquals("GOOD", report.dataQuality.status)
        assertFalse(report.dataQuality.staleAtObservedTime)
        assertTrue(report.dataQuality.warnings.any { it.contains("SYNTHETIC") })
        assertTrue(report.dataQuality.warnings.any { it.contains("not genuine market volume") })
        assertTrue(report.observations.any { it.ruleId == "DATA_QUALITY_GOOD" })
        assertEquals(report, observer.latest)
        assertEquals(listOf(report), observer.historySnapshot)
    }

    @Test fun higher_timeframe_cross_asset_spread_and_stale_data_are_reported_honestly() {
        val h4 = TimeframeAggregator.aggregate(series.candles, Timeframe.H1, Timeframe.H4)
        assertEquals(60, h4.size)
        val xau = SyntheticFixtures.candles(SyntheticFixtures.xauusd, Timeframe.H1, 240)
        val observer = MarketObserver()
        val report = observer.observe(
            ObserverRequest(
                symbol = "EURUSD",
                timeframe = Timeframe.H1,
                candles = series.candles,
                higherTimeframes = listOf(HigherTimeframeSeries("H4", Timeframe.H4, h4)),
                crossAssets = listOf(CrossAssetSeries("XAUUSD", xau, "Synthetic demo feed")),
                spreadTicks = 5.0,
                normalSpreadTicks = 2.0,
                tickSize = 0.0001,
                nowEpochMs = lastCloseMs,
            ),
        )
        val mtf = report.observations.filter { it.category == ObservationCategory.MTF_ALIGNMENT }
        assertEquals(1, mtf.size)
        assertTrue(mtf.first().ruleId.startsWith("MTF_"))
        assertFalse(mtf.first().ruleId.contains("NOT_CONFIGURED"))
        assertFalse(mtf.first().ruleId.contains("NOT_AVAILABLE"))
        assertTrue(mtf.first().evidence.any { it.startsWith("htfTrend=") })

        val cross = report.observations.filter { it.category == ObservationCategory.CROSS_ASSET }
        assertEquals(1, cross.size)
        assertEquals("CROSS_ASSET_CORRELATION_XAUUSD", cross.first().ruleId)
        assertTrue(cross.first().evidence.any { it.startsWith("correlation=") })
        assertTrue(cross.first().missingDataWarnings.any { it.contains("synthetic fixture data") })

        val wide = report.observations.first { it.ruleId == "SPREAD_WIDE" }
        assertTrue(wide.evidence.any { it.startsWith("spreadTicks=") })

        // Insufficient aligned cross-asset bars -> no correlation is invented.
        val report2 = observer.observe(
            ObserverRequest(
                symbol = "EURUSD",
                timeframe = Timeframe.H1,
                candles = series.candles,
                crossAssets = listOf(CrossAssetSeries("XAUUSD", xau.takeLast(10))),
                nowEpochMs = lastCloseMs,
            ),
        )
        assertTrue(report2.observations.any { it.ruleId == "CROSS_ASSET_INSUFFICIENT_XAUUSD" })

        // Stale observation time -> data quality warning and stale flag.
        val stale = observer.observe(
            ObserverRequest(symbol = "EURUSD", timeframe = Timeframe.H1, candles = series.candles, nowEpochMs = lastCloseMs + 6 * 3_600_000L),
        )
        assertTrue(stale.dataQuality.staleAtObservedTime)
        assertEquals("WARNING", stale.dataQuality.status)
        assertTrue(stale.observations.any { it.ruleId == "DATA_QUALITY_WARNING" })
        assertTrue(stale.missingDataWarnings.any { it.contains("stale", ignoreCase = true) })
    }

    @Test fun synthetic_feed_identity_can_never_be_labelled_live_and_empty_input_is_safe() {
        val observer = MarketObserver()
        val report = observer.observe(
            ObserverRequest(symbol = "EURUSD", timeframe = Timeframe.H1, candles = series.candles, feedStatus = FeedStatus.LIVE, nowEpochMs = lastCloseMs),
        )
        assertEquals("synthetic feed identity must downgrade LIVE", FeedStatus.SYNTHETIC, report.feedStatus)
        assertTrue(report.dataIsSynthetic)
        assertTrue(report.observations.all { it.feedStatus == FeedStatus.SYNTHETIC })
        assertTrue(report.missingDataWarnings.any { it.contains("LIVE was requested") })

        val empty = observer.observe(ObserverRequest(symbol = "EURUSD", timeframe = Timeframe.H1, candles = emptyList(), nowEpochMs = lastCloseMs))
        assertEquals(1, empty.observations.size)
        assertEquals("NO_DATA", empty.observations.first().ruleId)
        assertEquals(0.0, empty.observations.first().confidence, 1e-9)
        assertEquals("POOR", empty.dataQuality.status)
        assertTrue(empty.missingDataWarnings.isNotEmpty())
    }

    @Test fun observer_history_is_bounded() {
        val observer = MarketObserver(historyLimit = 4)
        val reports = (1..6).map { k ->
            observer.observe(
                ObserverRequest(symbol = "EURUSD", timeframe = Timeframe.H1, candles = series.candles.take(200 + k), nowEpochMs = lastCloseMs),
            )
        }
        assertEquals(4, observer.historySnapshot.size)
        assertEquals(reports.takeLast(4), observer.historySnapshot)
        assertEquals(reports.last(), observer.latest)
    }

    @Test fun data_quality_analyzer_detects_duplicates_gaps_staleness_and_bad_values() {
        val base = series.candles.take(60)
        val good = DataQualityAnalyzer.analyze(base, Timeframe.H1, base.last().openTimeEpochMs + 3_600_000L, FeedCapabilities(), FeedStatus.SYNTHETIC)
        assertEquals("GOOD", good.status)
        assertEquals(0, good.duplicateCount)
        assertEquals(0, good.gapCount)
        assertFalse(good.staleAtObservedTime)
        assertEquals("NOT_CONFIGURED", good.volumeReliability)

        val dup = base + base.last()
        val dupReport = DataQualityAnalyzer.analyze(dup, Timeframe.H1, null, FeedCapabilities(), FeedStatus.SYNTHETIC)
        assertEquals(1, dupReport.duplicateCount)
        assertEquals("POOR", dupReport.status)
        assertTrue(dupReport.warnings.any { it.contains("duplicate") })

        val gap = base.take(30) + base.drop(32)
        val gapReport = DataQualityAnalyzer.analyze(gap, Timeframe.H1, null, FeedCapabilities(), FeedStatus.SYNTHETIC)
        assertEquals(1, gapReport.gapCount)
        assertEquals("WARNING", gapReport.status)
        assertTrue(gapReport.gaps.isNotEmpty())
        assertEquals(2, gapReport.gaps.first().missingBarsEstimate)

        val stale = DataQualityAnalyzer.analyze(
            base, Timeframe.H1, base.last().openTimeEpochMs + 3_600_000L + 6 * 3_600_000L, FeedCapabilities(), FeedStatus.SYNTHETIC,
        )
        assertTrue(stale.staleAtObservedTime)
        assertEquals("WARNING", stale.status)

        val empty = DataQualityAnalyzer.analyze(emptyList(), Timeframe.H1, null, FeedCapabilities(), FeedStatus.SYNTHETIC)
        assertEquals("POOR", empty.status)
        assertEquals(0, empty.candleCount)
        assertTrue(empty.warnings.contains("No candles supplied."))

        val bad = base.take(10) + base[10].copy(open = -1.0, volume = 0.0)
        val badReport = DataQualityAnalyzer.analyze(bad, Timeframe.H1, null, FeedCapabilities(), FeedStatus.SYNTHETIC)
        assertTrue(badReport.nonPositivePriceCount >= 1)
        assertTrue(badReport.zeroVolumeCount >= 1)
        assertEquals("POOR", badReport.status)
    }
}
